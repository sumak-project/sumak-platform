package ec.gob.sumak.media.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.media.application.ConfirmMediaUploadCommand;
import ec.gob.sumak.media.application.ConfirmMediaUploadService;
import ec.gob.sumak.media.application.CreateUploadIntentCommand;
import ec.gob.sumak.media.application.CreateUploadIntentService;
import ec.gob.sumak.media.application.IntentNotActiveException;
import ec.gob.sumak.media.application.UploadPolicy;
import ec.gob.sumak.media.application.port.Caller;
import ec.gob.sumak.media.application.port.InstitutionalRole;
import ec.gob.sumak.media.application.port.RoleGrant;
import ec.gob.sumak.media.application.port.StorageGateway;
import ec.gob.sumak.media.domain.MediaStatus;
import ec.gob.sumak.media.domain.ResourceKind;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/** The write model over real PostgreSQL with the runtime role. */
class MediaWriteIT {
  private static final String SHA = "b".repeat(64);
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static CreateUploadIntentService creation;
  private static ConfirmMediaUploadService confirmation;
  private static final Caller OPERATOR =
      new Caller(
          UUID.randomUUID(),
          List.of(new RoleGrant(InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR, "GLOBAL")));

  @BeforeAll
  static void start() throws Exception {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    MediaDatabase.prepare(postgres);
    var dataSource = MediaDatabase.runtimeDataSource(postgres);
    jdbc = new JdbcTemplate(dataSource);
    var store = new PostgresMediaStore(jdbc);
    var outbox = new PostgresOutboxStore(jdbc);
    var unit =
        new TransactionalUnitOfWork(
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    StorageGateway storage =
        new StorageGateway() {
          @Override
          public UploadTarget issueUploadTarget(UploadSpec spec) {
            return new UploadTarget("opaque");
          }

          @Override
          public Optional<StoredObject> inspect(String bucketClass, String objectKey) {
            return Optional.of(new StoredObject(2048, SHA, "image/jpeg", "ver-9"));
          }

          @Override
          public DownloadTarget issueDownloadTarget(
              String bucketClass, String objectKey, java.time.Instant expiresAt) {
            throw new UnsupportedOperationException();
          }

          @Override
          public void abort(String bucketClass, String objectKey) {}
        };
    creation =
        new CreateUploadIntentService(
            store,
            store,
            storage,
            unit,
            Clock.systemUTC(),
            UploadPolicy.parse("INCIDENT:image/jpeg=5242880"),
            Duration.ofSeconds(300));
    confirmation =
        new ConfirmMediaUploadService(
            store, store, storage, outbox, unit, Clock.systemUTC(), UUID::randomUUID);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static int count(String table) {
    return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
  }

  private static CreateUploadIntentCommand create(UUID id) {
    return new CreateUploadIntentCommand(ResourceKind.INCIDENT, "image/jpeg", 2048, SHA, id);
  }

  @Test
  void createCommitsMediaIntentAndCommandAndReplaysOnce() {
    var command = create(UUID.randomUUID());
    var before = count("media_object");

    var first = creation.create(command, OPERATOR);
    var replay = creation.create(command, OPERATOR);

    assertThat(replay.intentId()).isEqualTo(first.intentId());
    assertThat(count("media_object")).isEqualTo(before + 1);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM media_object WHERE id = ?", String.class, first.mediaId()))
        .isEqualTo("PENDING");
    assertThat(
            jdbc.queryForObject(
                "SELECT object_key FROM media_object WHERE id = ?", String.class, first.mediaId()))
        .doesNotContain("opaque")
        .startsWith("incident/");
  }

  @Test
  void confirmCommitsStateCommandAndOutboxEventAndConfirmsOnce() {
    var created = creation.create(create(UUID.randomUUID()), OPERATOR);
    var command = new ConfirmMediaUploadCommand(created.intentId(), SHA, UUID.randomUUID());
    var events = count("outbox_event");

    var first = confirmation.confirm(command, OPERATOR);
    var replay = confirmation.confirm(command, OPERATOR);

    assertThat(first.status()).isEqualTo(MediaStatus.QUARANTINED);
    assertThat(replay).isEqualTo(first);
    assertThat(count("outbox_event")).isEqualTo(events + 1);
    assertThat(
            jdbc.queryForMap(
                "SELECT state, event_type, payload::text AS payload FROM outbox_event"
                    + " WHERE aggregate_ref = ?",
                created.mediaId()))
        .containsEntry("state", "PENDING")
        .containsEntry("event_type", "MediaUploadConfirmed")
        .satisfies(row -> assertThat((String) row.get("payload")).doesNotContain("opaque"));
    assertThat(
            jdbc.queryForMap(
                "SELECT status, object_version FROM media_object WHERE id = ?", created.mediaId()))
        .containsEntry("status", "QUARANTINED")
        .containsEntry("object_version", "ver-9");
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM media_upload_intent WHERE id = ?",
                String.class,
                created.intentId()))
        .isEqualTo("CONFIRMED");
  }

  @Test
  void concurrentConfirmationsWithDifferentCommandsConfirmOnce() throws Exception {
    var created = creation.create(create(UUID.randomUUID()), OPERATOR);
    var events = count("outbox_event");
    var pool = Executors.newFixedThreadPool(4);
    try {
      var calls = new ArrayList<Callable<Boolean>>();
      for (int i = 0; i < 4; i++) {
        calls.add(
            () -> {
              try {
                confirmation.confirm(
                    new ConfirmMediaUploadCommand(created.intentId(), SHA, UUID.randomUUID()),
                    OPERATOR);
                return true;
              } catch (IntentNotActiveException late) {
                return false;
              }
            });
      }
      var wins = 0;
      for (var result : pool.invokeAll(calls)) {
        if (result.get()) {
          wins++;
        }
      }
      assertThat(wins).isEqualTo(1);
      assertThat(count("outbox_event")).isEqualTo(events + 1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void theRuntimeRoleCannotChangeTheSchema() {
    assertThatThrownBy(() -> jdbc.execute("DROP TABLE media_variant"))
        .hasRootCauseMessage("ERROR: must be owner of table media_variant");
  }

  @Test
  void theFutureTablesExist() {
    assertThat(count("media_variant")).isZero();
    assertThat(count("media_access_grant")).isZero();
    assertThat(count("inbox_event")).isZero();
  }
}
