package ec.gob.sumak.identity.infrastructure.persistence;

import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.InstitutionalUserDirectory;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Selects one bounded page of ids, then loads each account through the repository. */
public final class JdbcInstitutionalUserDirectory implements InstitutionalUserDirectory {
  private static final String FIND_IDS =
      """
      SELECT a.id
      FROM identity_account a
      WHERE a.channel = 'STAFF'
        AND (CAST(? AS VARCHAR) IS NULL OR a.status = ?)
        AND (CAST(? AS UUID) IS NULL OR a.id > ?)
        AND (CAST(? AS VARCHAR) IS NULL OR (a.status = 'ACTIVE' AND EXISTS (
              SELECT 1 FROM role_assignment r
              WHERE r.account_id = a.id
                AND r.role_code = ?
                AND r.revoked_at IS NULL
                AND r.valid_from <= ?
                AND (r.valid_until IS NULL OR r.valid_until > ?))))
      ORDER BY a.id
      LIMIT ?
      """;

  private final JdbcIdentityTransaction transactions;
  private final IdentityAccountRepository accounts;

  public JdbcInstitutionalUserDirectory(
      JdbcIdentityTransaction transactions, IdentityAccountRepository accounts) {
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.accounts = Objects.requireNonNull(accounts, "accounts");
  }

  @Override
  public List<IdentityAccount> findStaff(
      AccountStatus status, InstitutionalRole role, Instant now, UUID afterAccountId, int limit) {
    var ids = new ArrayList<UUID>();
    try (var statement = transactions.connection().prepareStatement(FIND_IDS)) {
      String statusName = status == null ? null : status.name();
      String roleName = role == null ? null : role.name();
      var instant = Timestamp.from(Objects.requireNonNull(now, "now"));
      statement.setString(1, statusName);
      statement.setString(2, statusName);
      statement.setObject(3, afterAccountId, java.sql.Types.OTHER);
      statement.setObject(4, afterAccountId, java.sql.Types.OTHER);
      statement.setString(5, roleName);
      statement.setString(6, roleName);
      statement.setTimestamp(7, instant);
      statement.setTimestamp(8, instant);
      statement.setInt(9, limit);
      try (var result = statement.executeQuery()) {
        while (result.next()) {
          ids.add(result.getObject("id", UUID.class));
        }
      }
    } catch (SQLException failure) {
      throw new IllegalStateException("failed to list institutional accounts", failure);
    }
    return ids.stream().map(id -> accounts.findById(id).orElseThrow()).toList();
  }
}
