package ec.gob.sumak.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.application.port.DeviceStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.logging.LogCapture;
import ec.gob.sumak.resilience.Policy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class DeviceDestinationServiceTest {
  private static final String DEVICE = "device-key-1";
  private static final String TOKEN = "synthetic-fcm-token-AAAA1111:BBBB2222";
  private final InMemoryStores stores = new InMemoryStores();
  private final FakeDevices devices = new FakeDevices();
  private final Policy direct =
      new Policy() {
        @Override
        public <T> T execute(Supplier<T> operation) {
          return operation.get();
        }
      };
  private final DeviceDestinationService service =
      new DeviceDestinationService(stores, devices, stores, direct);
  private final UUID recipient = UUID.randomUUID();

  @Test
  void registerIsIdempotentByCommandId() {
    var command = UUID.randomUUID();
    assertThat(service.register("s", recipient, DEVICE, "WEB", TOKEN, command))
        .isEqualTo("REGISTERED");
    assertThat(service.register("s", recipient, DEVICE, "WEB", TOKEN, command))
        .isEqualTo("UNCHANGED");
    assertThat(devices.activeDevices(recipient)).hasSize(1);
  }

  @Test
  void reusingACommandWithAnotherTokenConflicts() {
    var command = UUID.randomUUID();
    service.register("s", recipient, DEVICE, "WEB", TOKEN, command);
    assertThatThrownBy(
            () -> service.register("s", recipient, DEVICE, "WEB", TOKEN + "-other", command))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void invalidInputIsRejectedWithoutEchoingIt() {
    try (var logs = new LogCapture()) {
      var cmd = UUID.randomUUID();
      assertThatThrownBy(() -> service.register("s", recipient, "bad key!", "WEB", TOKEN, cmd))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> service.register("s", recipient, DEVICE, "PALM", TOKEN, cmd))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> service.register("s", recipient, DEVICE, "WEB", "short", cmd))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> service.register("s", recipient, null, "WEB", TOKEN, cmd))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> service.register("s", recipient, DEVICE, null, TOKEN, cmd))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> service.register("s", recipient, DEVICE, "WEB", null, cmd))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> service.register("s", null, DEVICE, "WEB", TOKEN, cmd))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> service.register("s", recipient, DEVICE, "WEB", TOKEN, null))
          .isInstanceOf(IllegalArgumentException.class);
      assertThat(logs.output()).doesNotContain("bad key!").doesNotContain("short");
    }
    assertThat(devices.activeDevices(recipient)).isEmpty();
  }

  @Test
  void revokeReportsRevokedThenNotRegistered() {
    service.register("s", recipient, DEVICE, "ANDROID", TOKEN, UUID.randomUUID());
    assertThat(service.revoke(recipient, DEVICE)).isEqualTo("REVOKED");
    assertThat(service.revoke(recipient, DEVICE)).isEqualTo("NOT_REGISTERED");
    assertThatThrownBy(() -> service.revoke(recipient, "bad key!"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void revokeAllReturnsTheCount() {
    service.register("s", recipient, DEVICE, "WEB", TOKEN, UUID.randomUUID());
    service.register("s", recipient, "device-key-2", "IOS", TOKEN + "2", UUID.randomUUID());
    assertThat(service.revokeAll(recipient)).isEqualTo(2);
    assertThat(service.revokeAll(recipient)).isZero();
    assertThatThrownBy(() -> service.revokeAll(null)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void storeFailureIsReportedAsUnavailable() {
    stores.failNext(1);
    assertThatThrownBy(
            () -> service.register("s", recipient, DEVICE, "WEB", TOKEN, UUID.randomUUID()))
        .isInstanceOf(NotificationUnavailableException.class);
    devices.fail = true;
    assertThatThrownBy(() -> service.revoke(recipient, DEVICE))
        .isInstanceOf(NotificationUnavailableException.class);
    assertThatThrownBy(() -> service.revokeAll(recipient))
        .isInstanceOf(NotificationUnavailableException.class);
  }

  @Test
  void theTokenIsNeverLogged() {
    try (var logs = new LogCapture()) {
      service.register("s", recipient, DEVICE, "WEB", TOKEN, UUID.randomUUID());
      service.revoke(recipient, DEVICE);
      service.revokeAll(recipient);
      assertThatThrownBy(
              () ->
                  service.register("s", recipient, DEVICE, "WEB", TOKEN, reuse(service, recipient)))
          .isInstanceOf(IdempotencyConflictException.class);
      devices.fail = true;
      assertThatThrownBy(() -> service.revokeAll(recipient))
          .isInstanceOf(NotificationUnavailableException.class);
      assertThat(logs.output())
          .isNotBlank()
          .doesNotContain(TOKEN)
          .doesNotContain("AAAA1111")
          .doesNotContain(recipient.toString());
    }
  }

  /** Registers a command with another token and returns its id, so reusing it conflicts. */
  private UUID reuse(DeviceDestinationService target, UUID owner) {
    var command = UUID.randomUUID();
    target.register("s", owner, "device-key-3", "WEB", TOKEN + "-first", command);
    return command;
  }

  private static final class FakeDevices implements DeviceStore {
    private final Map<String, String> tokens = new LinkedHashMap<>();
    private final Map<String, Boolean> active = new LinkedHashMap<>();
    boolean fail;

    private void check() {
      if (fail) {
        throw new NotificationStoreException("down", new RuntimeException());
      }
    }

    @Override
    public UpsertResult upsert(
        UUID id, UUID recipientRef, String deviceKey, String platform, String token) {
      check();
      var key = recipientRef + "|" + deviceKey;
      boolean same = token.equals(tokens.get(key)) && Boolean.TRUE.equals(active.get(key));
      tokens.put(key, token);
      active.put(key, true);
      return same ? UpsertResult.UNCHANGED : UpsertResult.REGISTERED;
    }

    @Override
    public boolean revoke(UUID recipientRef, String deviceKey) {
      check();
      return active.replace(recipientRef + "|" + deviceKey, true, false);
    }

    @Override
    public int revokeAll(UUID recipientRef) {
      check();
      int count = 0;
      for (var entry : active.entrySet()) {
        if (entry.getKey().startsWith(recipientRef + "|") && entry.getValue()) {
          entry.setValue(false);
          count++;
        }
      }
      return count;
    }

    @Override
    public void disable(UUID deviceId) {
      check();
    }

    @Override
    public List<Device> activeDevices(UUID recipientRef) {
      var result = new ArrayList<Device>();
      active.forEach(
          (key, on) -> {
            if (on && key.startsWith(recipientRef + "|")) {
              result.add(new Device(UUID.randomUUID(), tokens.get(key)));
            }
          });
      return result;
    }

    @Override
    public List<UUID> activeDeviceIds(UUID recipientRef) {
      return activeDevices(recipientRef).stream().map(Device::id).toList();
    }

    @Override
    public java.util.Optional<String> activeToken(UUID deviceId) {
      return java.util.Optional.empty();
    }
  }
}
