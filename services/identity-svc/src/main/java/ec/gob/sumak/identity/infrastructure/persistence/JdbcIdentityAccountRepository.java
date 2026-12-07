package ec.gob.sumak.identity.infrastructure.persistence;

import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.OptimisticConcurrencyException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.RoleAssignment;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class JdbcIdentityAccountRepository implements IdentityAccountRepository {
  private static final String FIND =
      """
            SELECT id, issuer, subject, channel, status, row_version
            FROM identity_account
            WHERE id = ?
            """;
  private static final String FIND_BY_OIDC_IDENTITY =
      """
            SELECT id, issuer, subject, channel, status, row_version
            FROM identity_account
            WHERE issuer = ? AND subject = ?
            """;
  private static final String EXISTS =
      """
            SELECT 1 FROM identity_account WHERE issuer = ? AND subject = ?
            """;
  private static final String INSERT =
      """
            INSERT INTO identity_account (
                id, issuer, subject, channel, status, row_version
            ) VALUES (?, ?, ?, ?, ?, ?)
            """;
  private static final String UPDATE =
      """
            UPDATE identity_account
            SET issuer = ?,
                subject = ?,
                channel = ?,
                status = ?,
                row_version = ?,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = ? AND row_version = ?
            """;
  private static final String FIND_ASSIGNMENTS =
      """
            SELECT id, role_code, scope_type, scope_ref, valid_from, valid_until,
                   revoked_at, granted_by_ref
            FROM role_assignment
            WHERE account_id = ?
            ORDER BY created_at, id
            """;
  private static final String UPSERT_ASSIGNMENT =
      """
            INSERT INTO role_assignment (
                id, account_id, role_code, scope_type, scope_ref, valid_from,
                valid_until, revoked_at, granted_by_ref
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE SET
                valid_until = EXCLUDED.valid_until,
                revoked_at = EXCLUDED.revoked_at,
                updated_at = CURRENT_TIMESTAMP,
                row_version = role_assignment.row_version + 1
            """;

  private final JdbcIdentityTransaction transactions;

  public JdbcIdentityAccountRepository(JdbcIdentityTransaction transactions) {
    this.transactions = Objects.requireNonNull(transactions, "transactions");
  }

  @Override
  public Optional<IdentityAccount> findById(UUID accountId) {
    try (var statement = transactions.connection().prepareStatement(FIND)) {
      statement.setObject(1, Objects.requireNonNull(accountId, "accountId"));
      try (var result = statement.executeQuery()) {
        return result.next() ? Optional.of(toAccount(result)) : Optional.empty();
      }
    } catch (SQLException failure) {
      throw persistenceFailure("read identity account", failure);
    }
  }

  @Override
  public Optional<IdentityAccount> findByOidcIdentity(OidcIdentity identity) {
    Objects.requireNonNull(identity, "identity");
    try (var statement = transactions.connection().prepareStatement(FIND_BY_OIDC_IDENTITY)) {
      statement.setString(1, identity.issuer());
      statement.setString(2, identity.subject());
      try (var result = statement.executeQuery()) {
        return result.next() ? Optional.of(toAccount(result)) : Optional.empty();
      }
    } catch (SQLException failure) {
      throw persistenceFailure("find account by OIDC identity", failure);
    }
  }

  @Override
  public boolean existsByOidcIdentity(OidcIdentity identity) {
    Objects.requireNonNull(identity, "identity");
    try (var statement = transactions.connection().prepareStatement(EXISTS)) {
      statement.setString(1, identity.issuer());
      statement.setString(2, identity.subject());
      try (var result = statement.executeQuery()) {
        return result.next();
      }
    } catch (SQLException failure) {
      throw persistenceFailure("check OIDC identity", failure);
    }
  }

  @Override
  public void save(IdentityAccount account, long expectedVersion) {
    Objects.requireNonNull(account, "account");
    if (expectedVersion == -1) {
      insert(account);
      return;
    }
    if (expectedVersion < 0 || account.version() != expectedVersion + 1) {
      throw new IllegalArgumentException(
          "updated account version must immediately follow expectedVersion");
    }
    update(account, expectedVersion);
  }

  private void insert(IdentityAccount account) {
    if (account.version() != IdentityAccount.INITIAL_VERSION) {
      throw new IllegalArgumentException("new identity account must start at version 1");
    }
    try (var statement = transactions.connection().prepareStatement(INSERT)) {
      statement.setObject(1, account.id());
      statement.setString(2, issuerOf(account));
      statement.setString(3, subjectOf(account));
      statement.setString(4, account.channel().name());
      statement.setString(5, account.status().name());
      statement.setLong(6, account.version());
      statement.executeUpdate();
      saveAssignments(account);
    } catch (SQLException failure) {
      throw persistenceFailure("insert identity account", failure);
    }
  }

  private void update(IdentityAccount account, long expectedVersion) {
    try (var statement = transactions.connection().prepareStatement(UPDATE)) {
      statement.setString(1, issuerOf(account));
      statement.setString(2, subjectOf(account));
      statement.setString(3, account.channel().name());
      statement.setString(4, account.status().name());
      statement.setLong(5, account.version());
      statement.setObject(6, account.id());
      statement.setLong(7, expectedVersion);
      if (statement.executeUpdate() != 1) {
        throw new OptimisticConcurrencyException(account.id(), expectedVersion);
      }
      saveAssignments(account);
    } catch (SQLException failure) {
      throw persistenceFailure("update identity account", failure);
    }
  }

  private static String issuerOf(IdentityAccount account) {
    return account.hasOidcIdentity() ? account.oidcIdentity().issuer() : null;
  }

  private static String subjectOf(IdentityAccount account) {
    return account.hasOidcIdentity() ? account.oidcIdentity().subject() : null;
  }

  private IdentityAccount toAccount(ResultSet result) throws SQLException {
    UUID accountId = result.getObject("id", UUID.class);
    return IdentityAccount.restore(
        accountId,
        result.getString("subject") == null
            ? null
            : new OidcIdentity(result.getString("issuer"), result.getString("subject")),
        IdentityChannel.valueOf(result.getString("channel")),
        AccountStatus.valueOf(result.getString("status")),
        result.getLong("row_version"),
        findAssignments(accountId));
  }

  private List<RoleAssignment> findAssignments(UUID accountId) throws SQLException {
    try (var statement = transactions.connection().prepareStatement(FIND_ASSIGNMENTS)) {
      statement.setObject(1, accountId);
      try (var result = statement.executeQuery()) {
        var assignments = new java.util.ArrayList<RoleAssignment>();
        while (result.next()) {
          assignments.add(
              new RoleAssignment(
                  result.getObject("id", UUID.class),
                  InstitutionalRole.valueOf(result.getString("role_code")),
                  result.getString("scope_type"),
                  result.getString("scope_ref"),
                  result.getTimestamp("valid_from").toInstant(),
                  result.getTimestamp("valid_until") == null
                      ? null
                      : result.getTimestamp("valid_until").toInstant(),
                  result.getTimestamp("revoked_at") == null
                      ? null
                      : result.getTimestamp("revoked_at").toInstant(),
                  result.getString("granted_by_ref")));
        }
        return assignments;
      }
    }
  }

  private void saveAssignments(IdentityAccount account) throws SQLException {
    for (var assignment : account.assignments()) {
      try (var statement = transactions.connection().prepareStatement(UPSERT_ASSIGNMENT)) {
        statement.setObject(1, assignment.id());
        statement.setObject(2, account.id());
        statement.setString(3, assignment.role().name());
        statement.setString(4, assignment.scopeType());
        statement.setString(5, assignment.scopeRef());
        statement.setTimestamp(6, java.sql.Timestamp.from(assignment.validFrom()));
        statement.setTimestamp(
            7,
            assignment.validUntil() == null
                ? null
                : java.sql.Timestamp.from(assignment.validUntil()));
        statement.setTimestamp(
            8,
            assignment.revokedAt() == null
                ? null
                : java.sql.Timestamp.from(assignment.revokedAt()));
        statement.setString(9, assignment.grantedByRef());
        statement.executeUpdate();
      }
    }
  }

  private static IllegalStateException persistenceFailure(String operation, SQLException failure) {
    return new IllegalStateException("failed to " + operation, failure);
  }
}
