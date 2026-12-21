package ec.gob.sumak.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class JdbcInboxTest {
  @Container
  private static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:16-alpine");

  private static final String DIGEST = "a".repeat(64);

  private static JdbcTemplate jdbc;

  private static final class StoreFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;

    StoreFailure(Throwable cause) {
      super("inbox operation failed", cause);
    }
  }

  @BeforeAll
  static void createTable() {
    jdbc =
        new JdbcTemplate(
            new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    jdbc.execute(
        """
        CREATE TABLE inbox_event (
          event_id UUID PRIMARY KEY,
          event_type VARCHAR(64) NOT NULL,
          payload_digest CHAR(64) NOT NULL,
          received_at TIMESTAMPTZ NOT NULL
        )
        """);
  }

  private final JdbcInbox inbox = new JdbcInbox(jdbc, StoreFailure::new);

  @Test
  void recordsOnceAndDetectsRepeats() {
    UUID eventId = UUID.randomUUID();

    assertThat(inbox.register(eventId, "Changed", DIGEST))
        .isEqualTo(JdbcInbox.Registration.RECORDED);
    assertThat(inbox.register(eventId, "Changed", DIGEST))
        .isEqualTo(JdbcInbox.Registration.DUPLICATE);
    assertThat(inbox.register(eventId, "Changed", "b".repeat(64)))
        .isEqualTo(JdbcInbox.Registration.DIGEST_MISMATCH);
    assertThat(
            jdbc.queryForObject(
                "SELECT payload_digest FROM inbox_event WHERE event_id = ?",
                String.class,
                eventId))
        .isEqualTo(DIGEST);
  }

  @Test
  void storeFailuresUseTheServiceException() {
    JdbcInbox broken =
        new JdbcInbox(
            new JdbcTemplate(
                new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), "wrong")),
            StoreFailure::new);

    assertThatThrownBy(() -> broken.register(UUID.randomUUID(), "Changed", DIGEST))
        .isInstanceOf(StoreFailure.class)
        .hasMessage("inbox operation failed");
  }
}
