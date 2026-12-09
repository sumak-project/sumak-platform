package ec.gob.sumak.identity.infrastructure.persistence;

import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public final class JdbcIdentitySecurityEventLog implements IdentitySecurityEventLog {
  private static final String INSERT =
      """
      INSERT INTO identity_security_event (
          id, account_id, kind, outcome, occurred_at, reason_code
      ) VALUES (?, ?, ?, ?, ?, ?)
      """;

  private final JdbcIdentityTransaction transactions;

  public JdbcIdentitySecurityEventLog(JdbcIdentityTransaction transactions) {
    this.transactions = Objects.requireNonNull(transactions, "transactions");
  }

  @Override
  public void append(
      UUID eventId,
      UUID accountId,
      String kind,
      String outcome,
      Instant occurredAt,
      String reasonCode) {
    try (var statement = transactions.connection().prepareStatement(INSERT)) {
      statement.setObject(1, Objects.requireNonNull(eventId, "eventId"));
      statement.setObject(2, Objects.requireNonNull(accountId, "accountId"));
      statement.setString(3, Objects.requireNonNull(kind, "kind"));
      statement.setString(4, Objects.requireNonNull(outcome, "outcome"));
      statement.setTimestamp(5, Timestamp.from(Objects.requireNonNull(occurredAt, "occurredAt")));
      statement.setString(6, reasonCode);
      statement.executeUpdate();
    } catch (SQLException failure) {
      throw new IllegalStateException("failed to append identity security event", failure);
    }
  }
}
