package ec.gob.sumak.config.persistence;

import static ec.gob.sumak.config.persistence.ConfigDatabase.query;
import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.config.adapter.out.PostgresConfigurationParameterRepository;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationPublicationStore;
import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.application.port.StaleConfigurationVersionException;
import ec.gob.sumak.config.domain.ConfigurationParameter;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.config.domain.ParameterValueType;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration gate: publications that really overlap on PostgreSQL commit at most once. Overlap is
 * forced by holding the parameter row lock until both writers wait for a lock. Synthetic data only.
 */
@Testcontainers
@Timeout(120)
class ConfigPublicationConcurrencyIT {

  private static final Instant FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant PUBLISHED_AT = Instant.parse("2026-05-01T08:00:00Z");
  private static final UUID ACTOR = UUID.fromString("99999999-9999-9999-9999-999999999999");
  private static final Duration LIMIT = Duration.ofSeconds(30);

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  @BeforeAll
  static void migrate() throws Exception {
    ConfigDatabase.bootstrapRoles(POSTGRES);
    ConfigDatabase.migrate(POSTGRES);
  }

  @ParameterizedTest(name = "prior revisions: {0}, default isolation: {1}")
  @CsvSource({"0, read committed", "1, read committed", "0, serializable", "1, serializable"})
  void competingWritersCommitExactlyOnce(int priorRevisions, String isolation) throws Exception {
    var key = register("synthetic.race." + priorRevisions + "." + isolation.replace(' ', '-'));
    var store = store(isolation);
    var prior =
        priorRevisions == 0
            ? null
            : store.publish(command(key, 0, 1, FROM.minusSeconds(60)), PUBLISHED_AT);
    var priorRowVersion = prior == null ? 0 : rowVersion(prior.revisionId());
    var commands =
        List.of(
            command(key, priorRevisions, 2, FROM),
            command(key, priorRevisions, 3, FROM.plusSeconds(60)));

    var attempts = publishOverlapping(store, key, commands);

    var winners = attempts.stream().filter(attempt -> attempt.failure() == null).toList();
    var losers = attempts.stream().filter(attempt -> attempt.failure() != null).toList();
    assertThat(winners).as("attempts: %s", attempts).hasSize(1);
    assertThat(losers).hasSize(1);
    var winner = winners.getFirst();
    var loser = losers.getFirst();
    assertThat(loser.failure())
        .isInstanceOfSatisfying(
            StaleConfigurationVersionException.class,
            stale -> {
              assertThat(stale.expectedVersion()).isEqualTo(priorRevisions);
              assertThat(stale.actualVersion()).isEqualTo(priorRevisions + 1);
            });
    assertThat(winner.result().revisionId()).isEqualTo(winner.command().revisionId());
    assertThat(winner.result().value()).isEqualTo(winner.command().value());
    assertThat(winner.result().version()).isEqualTo(priorRevisions + 1);
    if (prior == null) {
      assertThat(store.history(key)).containsExactly(winner.result());
    } else {
      assertThat(store.history(key))
          .containsExactly(prior.supersededAt(winner.result().effectiveFrom()), winner.result());
      assertThat(rowVersion(prior.revisionId())).isEqualTo(priorRowVersion + 1);
    }
    assertThat(receipts(winner.command()))
        .containsExactly("COMPLETED " + winner.result().revisionId());
    assertThat(receipts(loser.command())).isEmpty();
  }

  @ParameterizedTest(name = "default isolation: {0}")
  @ValueSource(strings = {"read committed", "serializable"})
  void sameCommandSubmittedTwicePublishesOnce(String isolation) throws Exception {
    var key = register("synthetic.twin." + isolation.replace(' ', '-'));
    var store = store(isolation);
    var command = command(key, 0, 1, FROM);
    // a retry may carry a new server-generated revision id
    var retry =
        new PublishConfigurationRuleCommand(
            command.commandId(),
            ACTOR,
            UUID.randomUUID(),
            key,
            0,
            command.value(),
            command.effectiveFrom());

    var attempts = publishOverlapping(store, key, List.of(command, retry));

    assertThat(attempts).extracting(Attempt::failure).containsOnlyNulls();
    var result = attempts.getFirst().result();
    assertThat(attempts.getLast().result()).isEqualTo(result);
    assertThat(store.history(key)).containsExactly(result);
    assertThat(receipts(command)).containsExactly("COMPLETED " + result.revisionId());
  }

  private record Attempt(
      PublishConfigurationRuleCommand command,
      ConfigurationRuleRevision result,
      Throwable failure) {}

  /** Releases the parameter row only once every publisher is blocked inside PostgreSQL. */
  private static List<Attempt> publishOverlapping(
      PostgresConfigurationPublicationStore store,
      String key,
      List<PublishConfigurationRuleCommand> commands)
      throws Exception {
    var executor = Executors.newFixedThreadPool(commands.size());
    try {
      var futures = new ArrayList<Future<ConfigurationRuleRevision>>();
      try (Connection holder = ConfigDatabase.asRuntime(POSTGRES);
          Statement lock = holder.createStatement()) {
        holder.setAutoCommit(false);
        assertThat(
                query(
                    lock,
                    "SELECT id FROM configuration_parameter WHERE key = '" + key + "' FOR UPDATE"))
            .hasSize(1);
        for (var command : commands) {
          futures.add(executor.submit(() -> store.publish(command, PUBLISHED_AT.plusSeconds(1))));
        }
        awaitBlocked(futures);
        holder.rollback();
      }
      var attempts = new ArrayList<Attempt>();
      for (int index = 0; index < commands.size(); index++) {
        attempts.add(attempt(commands.get(index), futures.get(index)));
      }
      return attempts;
    } finally {
      executor.shutdownNow();
    }
  }

  private static void awaitBlocked(List<Future<ConfigurationRuleRevision>> futures)
      throws Exception {
    var deadline = System.nanoTime() + LIMIT.toNanos();
    try (Connection admin = ConfigDatabase.asAdmin(POSTGRES);
        Statement s = admin.createStatement()) {
      var sql =
          "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() "
              + "AND usename = '"
              + ConfigDatabase.RUNTIME_USER
              + "' AND wait_event_type = 'Lock'";
      while (Integer.parseInt(query(s, sql).getFirst()) < futures.size()) {
        assertThat(futures)
            .as("publisher ended while the row was locked")
            .noneMatch(Future::isDone);
        assertThat(System.nanoTime()).as("publishers did not block in time").isLessThan(deadline);
        Thread.sleep(10); // polling interval only; the condition above synchronizes
      }
    }
  }

  private static Attempt attempt(
      PublishConfigurationRuleCommand command, Future<ConfigurationRuleRevision> future)
      throws InterruptedException, TimeoutException {
    try {
      return new Attempt(command, future.get(LIMIT.toSeconds(), TimeUnit.SECONDS), null);
    } catch (ExecutionException failure) {
      return new Attempt(command, null, failure.getCause());
    }
  }

  /** Runtime-role publisher whose sessions start with the given default isolation. */
  private static PostgresConfigurationPublicationStore store(String isolation) throws SQLException {
    var options =
        "-c%20lock_timeout%3D30s%20-c%20default_transaction_isolation%3D"
            + isolation.replace(" ", "%5C%20");
    var dataSource =
        new DriverManagerDataSource(
            ConfigDatabase.url(POSTGRES) + "?socketTimeout=40&options=" + options,
            ConfigDatabase.RUNTIME_USER,
            ConfigDatabase.RUNTIME_PASSWORD);
    try (var connection = dataSource.getConnection();
        var s = connection.createStatement()) {
      assertThat(query(s, "SHOW transaction_isolation")).containsExactly(isolation);
    }
    return new PostgresConfigurationPublicationStore(dataSource);
  }

  private static String register(String key) {
    var dataSource =
        new DriverManagerDataSource(
            ConfigDatabase.url(POSTGRES),
            ConfigDatabase.RUNTIME_USER,
            ConfigDatabase.RUNTIME_PASSWORD);
    new PostgresConfigurationParameterRepository(dataSource)
        .register(
            new ConfigurationParameter(
                UUID.randomUUID(), key, "synthetic", ParameterValueType.INTEGER, true));
    return key;
  }

  private static PublishConfigurationRuleCommand command(
      String key, long expectedVersion, long value, Instant effectiveFrom) {
    return new PublishConfigurationRuleCommand(
        UUID.randomUUID(),
        ACTOR,
        UUID.randomUUID(),
        key,
        expectedVersion,
        new ParameterValue.IntegerValue(value),
        effectiveFrom);
  }

  private static List<String> receipts(PublishConfigurationRuleCommand command)
      throws SQLException {
    return select(
        "SELECT status || ' ' || resource_ref FROM idempotency_record WHERE command_id = '"
            + command.commandId()
            + "'");
  }

  private static long rowVersion(UUID revisionId) throws SQLException {
    return Long.parseLong(
        select("SELECT row_version FROM configuration_revision WHERE id = '" + revisionId + "'")
            .getFirst());
  }

  private static List<String> select(String sql) throws SQLException {
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      return query(s, sql);
    }
  }
}
