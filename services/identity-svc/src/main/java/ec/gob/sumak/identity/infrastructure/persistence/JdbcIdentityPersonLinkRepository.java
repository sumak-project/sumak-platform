package ec.gob.sumak.identity.infrastructure.persistence;

import ec.gob.sumak.identity.application.port.IdentityPersonLinkRepository;
import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class JdbcIdentityPersonLinkRepository implements IdentityPersonLinkRepository {
  private static final String EXISTS =
      """
            SELECT 1 FROM identity_person_link WHERE staff_directory_ref = ?
            """;
  private static final String FIND_ACCOUNT =
      """
            SELECT account_id FROM identity_person_link WHERE staff_directory_ref = ?
            """;
  private static final String INSERT =
      """
            INSERT INTO identity_person_link (
                account_id, staff_directory_ref, proof_ref, verified_at, method
            ) VALUES (?, ?, ?, ?, ?)
            """;

  private final JdbcIdentityTransaction transactions;

  public JdbcIdentityPersonLinkRepository(JdbcIdentityTransaction transactions) {
    this.transactions = Objects.requireNonNull(transactions, "transactions");
  }

  @Override
  public boolean existsByStaffDirectoryRef(String staffDirectoryRef) {
    try (var statement = transactions.connection().prepareStatement(EXISTS)) {
      statement.setString(1, Objects.requireNonNull(staffDirectoryRef, "staffDirectoryRef"));
      try (var result = statement.executeQuery()) {
        return result.next();
      }
    } catch (SQLException failure) {
      throw new IllegalStateException("failed to check staff link", failure);
    }
  }

  @Override
  public Optional<UUID> findAccountIdByStaffDirectoryRef(String staffDirectoryRef) {
    try (var statement = transactions.connection().prepareStatement(FIND_ACCOUNT)) {
      statement.setString(1, Objects.requireNonNull(staffDirectoryRef, "staffDirectoryRef"));
      try (var result = statement.executeQuery()) {
        return result.next()
            ? Optional.of(result.getObject("account_id", UUID.class))
            : Optional.empty();
      }
    } catch (SQLException failure) {
      throw new IllegalStateException("failed to find staff link", failure);
    }
  }

  @Override
  public void addStaffLink(UUID accountId, StaffSubjectProof proof) {
    Objects.requireNonNull(accountId, "accountId");
    Objects.requireNonNull(proof, "proof");
    try (var statement = transactions.connection().prepareStatement(INSERT)) {
      statement.setObject(1, accountId);
      statement.setString(2, proof.staffDirectoryRef());
      statement.setString(3, proof.proofRef());
      statement.setTimestamp(4, Timestamp.from(proof.verifiedAt()));
      statement.setString(5, proof.method());
      statement.executeUpdate();
    } catch (SQLException failure) {
      throw new IllegalStateException("failed to insert staff link", failure);
    }
  }
}
