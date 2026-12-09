package ec.gob.sumak.notification.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.application.port.DeviceStore.UpsertResult;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/** Real PostgreSQL: migration V5 (FCM devices) through the production adapters. */
class DeviceStoreIT {
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static PostgresDeviceStore devices;
  private static PostgresEventStore telegram;

  @BeforeAll
  static void start() throws SQLException {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    NotificationDatabase.bootstrapRoles(postgres);
    NotificationDatabase.migrate(postgres);
    jdbc = new JdbcTemplate(NotificationDatabase.runtimeDataSource(postgres));
    devices = new PostgresDeviceStore(jdbc);
    telegram = new PostgresEventStore(jdbc);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static UpsertResult upsert(UUID recipient, String key, String platform, String token) {
    return devices.upsert(UUID.randomUUID(), recipient, key, platform, token);
  }

  @Test
  void upsertRegistersThenKeepsThenRotates() {
    var r = UUID.randomUUID();
    assertThat(upsert(r, "device-aaaa", "WEB", "token-1")).isEqualTo(UpsertResult.REGISTERED);
    assertThat(upsert(r, "device-aaaa", "WEB", "token-1")).isEqualTo(UpsertResult.UNCHANGED);
    assertThat(upsert(r, "device-aaaa", "WEB", "token-2")).isEqualTo(UpsertResult.REGISTERED);
    assertThat(devices.activeDevices(r)).extracting("token").containsExactly("token-2");
  }

  @Test
  void aRecipientCanHaveSeveralDevicesInCreationOrder() {
    var r = UUID.randomUUID();
    upsert(r, "device-first", "WEB", "t-first");
    upsert(r, "device-second", "ANDROID", "t-second");
    assertThat(devices.activeDevices(r)).extracting("token").containsExactly("t-first", "t-second");
  }

  @Test
  void revokeDisablesOneDeviceAndReactivationWorks() {
    var r = UUID.randomUUID();
    upsert(r, "device-one1", "WEB", "t-1");
    upsert(r, "device-two2", "IOS", "t-2");
    assertThat(devices.revoke(r, "device-one1")).isTrue();
    assertThat(devices.revoke(r, "device-one1")).isFalse();
    assertThat(devices.activeDevices(r)).extracting("token").containsExactly("t-2");
    assertThat(upsert(r, "device-one1", "WEB", "t-1")).isEqualTo(UpsertResult.REGISTERED);
    assertThat(devices.activeDevices(r)).hasSize(2);
  }

  @Test
  void revokeAllAndDisable() {
    var r = UUID.randomUUID();
    upsert(r, "device-one1", "WEB", "t-1");
    upsert(r, "device-two2", "IOS", "t-2");
    upsert(r, "device-tre3", "ANDROID", "t-3");
    var first = devices.activeDevices(r).get(0);
    devices.disable(first.id());
    assertThat(devices.activeDevices(r)).hasSize(2);
    assertThat(devices.revokeAll(r)).isEqualTo(2);
    assertThat(devices.revokeAll(r)).isZero();
    assertThat(devices.activeDevices(r)).isEmpty();
  }

  @Test
  void devicesOfOtherRecipientsAreUntouched() {
    var a = UUID.randomUUID();
    var b = UUID.randomUUID();
    upsert(a, "device-same", "WEB", "t-a");
    upsert(b, "device-same", "WEB", "t-b");
    devices.revokeAll(a);
    assertThat(devices.activeDevices(b)).extracting("token").containsExactly("t-b");
  }

  @Test
  void telegramStaysOnePerRecipientAndCoexistsWithDevices() {
    var r = UUID.randomUUID();
    var hash = "a".repeat(64);
    assertThat(telegram.upsert(UUID.randomUUID(), r, hash, "111"))
        .isEqualTo(ec.gob.sumak.notification.application.port.DestinationStore.UpsertResult.LINKED);
    assertThat(telegram.upsert(UUID.randomUUID(), r, hash, "111"))
        .isEqualTo(
            ec.gob.sumak.notification.application.port.DestinationStore.UpsertResult.UNCHANGED);
    assertThat(telegram.upsert(UUID.randomUUID(), r, hash, "222"))
        .isEqualTo(ec.gob.sumak.notification.application.port.DestinationStore.UpsertResult.LINKED);
    upsert(r, "device-with-tg", "WEB", "t-1");
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM notification_destination"
                    + " WHERE recipient_ref = ? AND channel = 'TELEGRAM'",
                Integer.class,
                r))
        .isEqualTo(1);
    assertThat(telegram.activeChatId(r)).contains("222");
    assertThat(devices.activeDevices(r)).hasSize(1);
  }

  @Test
  void checkConstraintsRejectMalformedRows() {
    var r = UUID.randomUUID();
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO notification_destination (id, recipient_ref, channel, platform,"
                        + " chat_id, active) VALUES (?, ?, 'FCM', 'WEB', 'x', TRUE)",
                    UUID.randomUUID(),
                    r))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO notification_destination (id, recipient_ref, channel, device_key,"
                        + " platform, chat_id, active) VALUES (?, ?, 'FCM', 'dev-12345', 'PALM',"
                        + " 'x', TRUE)",
                    UUID.randomUUID(),
                    r))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO notification_destination (id, recipient_ref, channel, chat_id,"
                        + " active) VALUES (?, ?, 'FCM', 'x', TRUE)",
                    UUID.randomUUID(),
                    r))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void fcmTemplatesExistForTheNineCodes() {
    var codes =
        List.of(
            "IDENTITY_LINKED",
            "ROLE_ASSIGNMENT_CHANGED",
            "ACCOUNT_SUSPENDED",
            "PROFILE_COMPLETED",
            "PROFILE_UPDATED",
            "CONSENT_CHANGED",
            "CONFIG_RULE_PUBLISHED",
            "LOGIN_SUCCEEDED",
            "LOGOUT_SUCCEEDED");
    for (String code : codes) {
      assertThat(
              jdbc.queryForObject(
                  "SELECT count(*) FROM notification_template"
                      + " WHERE code = ? AND channel = 'FCM' AND language = 'es' AND active",
                  Integer.class,
                  code))
          .as(code)
          .isEqualTo(1);
    }
  }
}
