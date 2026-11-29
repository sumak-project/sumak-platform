package ec.gob.sumak.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.identity.application.OutboxRelayService;
import ec.gob.sumak.identity.application.port.EventPublisher;
import ec.gob.sumak.identity.application.port.OutboxMessage;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.json.JsonMapper;

/**
 * Integration gate: outbox leases keep relays apart and the facts of one account ordered. Run as
 * the runtime role. Synthetic data only.
 */
@Testcontainers
@Timeout(120)
class IdentityOutboxIT {

  private static final Instant OCCURRED_AT = Instant.parse("2026-05-01T08:00:00.123456Z");
  private static final Instant NOW = Instant.parse("2026-05-02T08:00:00.000001Z");
  private static final Duration LEASE = Duration.ofMinutes(2);
  private static final Duration TICK = Duration.ofNanos(1_000);

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static IdentityDatabase database;
  private static JdbcIdentityTransaction transactions;
  private static JdbcOutboxStore outbox;

  @BeforeAll
  static void migrateAndConnectAsRuntime() throws Exception {
    database = IdentityDatabase.prepare(POSTGRES);
    transactions = new JdbcIdentityTransaction(database.runtimeDataSource());
    outbox = new JdbcOutboxStore(database.runtimeDataSource());
  }

  /** Leasing spans all accounts, so each test starts with an empty outbox. */
  @BeforeEach
  void emptyOutbox() throws SQLException {
    database.execute("DELETE FROM outbox_event");
  }

  @Test
  void leasedMessageCarriesTheStoredRow() throws SQLException {
    var account = UUID.randomUUID();
    append(account, 1, OCCURRED_AT);

    var leased = outbox.lease(10, NOW, NOW.plus(LEASE));

    assertThat(leased)
        .containsExactly(
            new OutboxMessage(
                UUID.fromString(database.select("SELECT id::text FROM outbox_event").getFirst()),
                account,
                "IdentityLinked",
                database.select("SELECT payload::text FROM outbox_event").getFirst(),
                0,
                NOW.plus(LEASE)));
    assertThat(
            database.select(
                "SELECT concat_ws('|', aggregate_type, destination, state, attempts) "
                    + "FROM outbox_event"))
        .containsExactly("identity_account|KAFKA|PENDING|0");
  }

  @Test
  void rowsForAnotherDestinationAreNeverLeased() throws SQLException {
    append(UUID.randomUUID(), 1, OCCURRED_AT);
    database.execute("UPDATE outbox_event SET destination = 'RABBIT'");

    assertThat(outbox.lease(10, NOW, NOW.plus(LEASE))).isEmpty();
  }

  @Test
  void onlyTheLowestPendingVersionOfEachAccountIsLeased() throws SQLException {
    var first = new UUID(0, 1);
    var second = new UUID(0, 2);
    publish(first, 1);
    publish(first, 2);
    publish(first, 3);
    publish(second, 1);

    var leased = outbox.lease(10, NOW, NOW.plus(LEASE));

    assertThat(leased).extracting(OutboxMessage::key).containsExactly(first, second);
    assertThat(leased).extracting(this::version).containsOnly("1");
    // later versions stay blocked while the first one is merely leased
    assertThat(outbox.lease(10, NOW, NOW.plus(LEASE))).isEmpty();

    outbox.markPublished(leased.getFirst(), NOW.plusSeconds(1));

    assertThat(
            database.count(
                "SELECT count(*) FROM outbox_event WHERE state = 'PUBLISHED' "
                    + "AND lease_until IS NULL AND next_attempt_at IS NULL AND published_at = '"
                    + NOW.plusSeconds(1)
                    + "'"))
        .isEqualTo(1);
    var next = outbox.lease(10, NOW.plusSeconds(1), NOW.plus(LEASE));
    assertThat(next).extracting(OutboxMessage::key).containsExactly(first);
    assertThat(next).extracting(this::version).containsExactly("2");
  }

  @Test
  void leaseTakesTheOldestEventsUpToTheLimit() throws SQLException {
    var rules = new ArrayList<UUID>();
    for (int index = 0; index < 3; index++) {
      var account = UUID.randomUUID();
      append(account, 1, OCCURRED_AT.plusSeconds(10 - index));
      rules.add(account);
    }

    assertThat(outbox.lease(2, NOW, NOW.plus(LEASE)))
        .extracting(OutboxMessage::key)
        .containsExactly(rules.get(2), rules.get(1));
    assertThat(outbox.lease(2, NOW, NOW.plus(LEASE)))
        .extracting(OutboxMessage::key)
        .containsExactly(rules.get(0));
  }

  @Test
  void leasedEventIsNotLeasedAgainUntilTheLeaseExpires() throws SQLException {
    publish(UUID.randomUUID(), 1);
    var leased = outbox.lease(10, NOW, NOW.plus(LEASE)).getFirst();
    var expiry = leased.leaseUntil();

    assertThat(outbox.lease(10, expiry.minus(TICK), expiry.plus(LEASE))).isEmpty();
    var again = outbox.lease(10, expiry, expiry.plus(LEASE));

    assertThat(again)
        .containsExactly(
            new OutboxMessage(
                leased.eventId(),
                leased.key(),
                leased.eventType(),
                leased.payload(),
                0,
                expiry.plus(LEASE)));
  }

  @Test
  void rescheduleDelaysTheEventAndHoldsBackLaterVersions() throws SQLException {
    var account = UUID.randomUUID();
    publish(account, 1);
    publish(account, 2);
    var leased = outbox.lease(10, NOW, NOW.plus(LEASE)).getFirst();
    var nextAttempt = NOW.plusSeconds(10);

    outbox.reschedule(leased, nextAttempt);

    assertThat(
            database.count(
                "SELECT count(*) FROM outbox_event WHERE aggregate_version = 1 "
                    + "AND state = 'PENDING' AND attempts = 1 AND lease_until IS NULL "
                    + "AND published_at IS NULL AND next_attempt_at = '"
                    + nextAttempt
                    + "'"))
        .isEqualTo(1);
    assertThat(outbox.lease(10, nextAttempt.minus(TICK), nextAttempt.plus(LEASE))).isEmpty();
    assertThat(outbox.lease(10, nextAttempt, nextAttempt.plus(LEASE)))
        .singleElement()
        .satisfies(
            retried -> {
              assertThat(retried.eventId()).isEqualTo(leased.eventId());
              assertThat(retried.payload()).isEqualTo(leased.payload());
              assertThat(retried.attempts()).isEqualTo(1);
            });
  }

  @Test
  void rescheduleUnderALostLeaseIsIgnored() throws SQLException {
    publish(UUID.randomUUID(), 1);
    var stale = outbox.lease(10, NOW, NOW.plus(LEASE)).getFirst();
    var current = outbox.lease(10, stale.leaseUntil(), stale.leaseUntil().plus(LEASE)).getFirst();
    var before = database.select("SELECT to_jsonb(o)::text FROM outbox_event o");

    outbox.reschedule(stale, NOW.plusSeconds(3_600));

    assertThat(database.select("SELECT to_jsonb(o)::text FROM outbox_event o")).isEqualTo(before);
    outbox.reschedule(current, NOW.plusSeconds(3_600));
    assertThat(database.count("SELECT count(*) FROM outbox_event WHERE attempts = 1")).isEqualTo(1);
  }

  @Test
  void rescheduleAfterPublicationIsIgnored() throws SQLException {
    publish(UUID.randomUUID(), 1);
    var leased = outbox.lease(10, NOW, NOW.plus(LEASE)).getFirst();
    outbox.markPublished(leased, NOW);
    var before = database.select("SELECT to_jsonb(o)::text FROM outbox_event o");

    outbox.reschedule(leased, NOW.plusSeconds(1));

    assertThat(database.select("SELECT to_jsonb(o)::text FROM outbox_event o")).isEqualTo(before);
    assertThat(outbox.lease(10, NOW.plus(LEASE), NOW.plus(LEASE).plus(LEASE))).isEmpty();
  }

  @Test
  void rowLockedByAnotherTransactionIsSkippedWithoutWaiting() throws SQLException {
    var locked = UUID.randomUUID();
    var free = UUID.randomUUID();
    publish(locked, 1);
    publish(free, 1);

    try (Connection holder = database.asRuntime();
        Statement s = holder.createStatement()) {
      holder.setAutoCommit(false);
      assertThat(
              query(
                  s,
                  "SELECT id FROM outbox_event WHERE aggregate_ref = '" + locked + "' FOR UPDATE"))
          .hasSize(1);

      assertThat(outbox.lease(10, NOW, NOW.plus(LEASE)))
          .extracting(OutboxMessage::key)
          .containsExactly(free);
      holder.rollback();
    }
  }

  @Test
  void relayDoesNotReceiveAnEventAnotherRelayIsDelivering() throws Exception {
    publish(UUID.randomUUID(), 1);
    var sending = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var secondSent = new ArrayList<OutboxMessage>();
    var executor = Executors.newSingleThreadExecutor();
    try {
      var first =
          executor.submit(
              () ->
                  relay(
                          message -> {
                            sending.countDown();
                            await(release);
                          })
                      .relayBatch());
      assertThat(sending.await(30, TimeUnit.SECONDS)).isTrue();

      assertThat(relay(secondSent::add).relayBatch()).isZero();

      release.countDown();
      assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(1);
      assertThat(secondSent).isEmpty();
    } finally {
      release.countDown();
      executor.shutdownNow();
    }
  }

  @Test
  void concurrentLeasesNeverShareAnEvent() throws Exception {
    int rules = 40;
    int relays = 8;
    for (int index = 0; index < rules; index++) {
      publish(UUID.randomUUID(), 1);
    }
    var start = new CountDownLatch(1);
    var executor = Executors.newFixedThreadPool(relays);
    try {
      var futures = new ArrayList<Future<List<UUID>>>();
      for (int index = 0; index < relays; index++) {
        futures.add(
            executor.submit(
                () -> {
                  await(start);
                  var taken = new ArrayList<UUID>();
                  List<OutboxMessage> batch;
                  do {
                    batch = outbox.lease(3, NOW, NOW.plus(LEASE));
                    batch.forEach(message -> taken.add(message.eventId()));
                  } while (!batch.isEmpty());
                  return taken;
                }));
      }
      start.countDown();
      var all = new ArrayList<UUID>();
      for (var future : futures) {
        all.addAll(future.get(60, TimeUnit.SECONDS));
      }
      assertThat(all).hasSize(rules).doesNotHaveDuplicates();
    } finally {
      executor.shutdownNow();
    }
  }

  private static OutboxRelayService relay(EventPublisher publisher) {
    return new OutboxRelayService(outbox, publisher, Clock.fixed(NOW, ZoneOffset.UTC), 10, LEASE);
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(30, TimeUnit.SECONDS)) {
        throw new IllegalStateException("latch was not released");
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(interrupted);
    }
  }

  private String version(OutboxMessage message) {
    return JsonMapper.builder()
        .build()
        .readTree(message.payload())
        .get("aggregateVersion")
        .asString();
  }

  private static void publish(UUID account, long version) {
    append(account, version, OCCURRED_AT.plusSeconds(version));
  }

  private static void append(UUID account, long version, Instant occurredAt) {
    var events = new JdbcIdentityEventOutbox(transactions);
    transactions.required(
        () -> {
          events.append(
              UUID.randomUUID(),
              "IdentityLinked",
              1,
              account,
              version,
              occurredAt,
              Map.of("accountRef", account.toString()));
          return null;
        });
  }

  private static List<String> query(Statement statement, String sql) throws SQLException {
    try (var result = statement.executeQuery(sql)) {
      var values = new ArrayList<String>();
      while (result.next()) {
        values.add(result.getString(1));
      }
      return values;
    }
  }
}
