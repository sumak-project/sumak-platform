package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.DeliveryStore.Status;
import ec.gob.sumak.notification.application.port.DeviceStore;
import ec.gob.sumak.notification.application.port.FcmDeliveryStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** In-memory FCM devices and deliveries for unit tests: synthetic data only. */
public final class InMemoryFcm implements DeviceStore, FcmDeliveryStore {
  private record Row(UUID recipient, String key, String token, boolean active) {}

  private final Map<UUID, Row> devices = new LinkedHashMap<>();
  public final Map<UUID, Delivery> deliveries = new LinkedHashMap<>();
  public final Map<UUID, Status> statuses = new LinkedHashMap<>();
  public final Map<UUID, String> reasons = new LinkedHashMap<>();

  /** Adds an active device and returns its id. */
  public UUID addDevice(UUID recipient, String key, String token) {
    var id = UUID.randomUUID();
    devices.put(id, new Row(recipient, key, token, true));
    return id;
  }

  public boolean isActive(UUID deviceId) {
    return devices.get(deviceId).active();
  }

  @Override
  public UpsertResult upsert(
      UUID id, UUID recipientRef, String deviceKey, String platform, String token) {
    var current = devices.get(id);
    boolean same = current != null && current.active() && current.token().equals(token);
    devices.put(id, new Row(recipientRef, deviceKey, token, true));
    return same ? UpsertResult.UNCHANGED : UpsertResult.REGISTERED;
  }

  @Override
  public boolean revoke(UUID recipientRef, String deviceKey) {
    for (var entry : devices.entrySet()) {
      var row = entry.getValue();
      if (row.recipient().equals(recipientRef) && row.key().equals(deviceKey) && row.active()) {
        devices.put(entry.getKey(), new Row(row.recipient(), row.key(), row.token(), false));
        return true;
      }
    }
    return false;
  }

  @Override
  public int revokeAll(UUID recipientRef) {
    int count = 0;
    for (var id : new ArrayList<>(devices.keySet())) {
      var row = devices.get(id);
      if (row.recipient().equals(recipientRef) && row.active()) {
        devices.put(id, new Row(row.recipient(), row.key(), row.token(), false));
        count++;
      }
    }
    return count;
  }

  @Override
  public void disable(UUID deviceId) {
    var row = devices.get(deviceId);
    devices.put(deviceId, new Row(row.recipient(), row.key(), row.token(), false));
  }

  @Override
  public List<Device> activeDevices(UUID recipientRef) {
    return activeDeviceIds(recipientRef).stream()
        .map(id -> new Device(id, devices.get(id).token()))
        .toList();
  }

  @Override
  public List<UUID> activeDeviceIds(UUID recipientRef) {
    return devices.entrySet().stream()
        .filter(e -> e.getValue().recipient().equals(recipientRef) && e.getValue().active())
        .map(Map.Entry::getKey)
        .toList();
  }

  @Override
  public Optional<String> activeToken(UUID deviceId) {
    return Optional.ofNullable(devices.get(deviceId)).filter(Row::active).map(Row::token);
  }

  @Override
  public boolean insertPending(Delivery delivery) {
    boolean exists =
        deliveries.values().stream()
            .anyMatch(
                d ->
                    d.eventRef().equals(delivery.eventRef())
                        && d.destinationRef().equals(delivery.destinationRef()));
    if (exists) {
      return false;
    }
    deliveries.put(delivery.id(), delivery);
    statuses.put(delivery.id(), Status.PENDING);
    return true;
  }

  @Override
  public Optional<Delivery> claim(UUID deliveryId) {
    if (statuses.get(deliveryId) != Status.PENDING) {
      return Optional.empty();
    }
    var c = deliveries.get(deliveryId);
    var claimed =
        new Delivery(
            c.id(),
            c.eventRef(),
            c.recipientRef(),
            c.destinationRef(),
            c.templateCode(),
            c.variables(),
            c.attempts() + 1);
    deliveries.put(deliveryId, claimed);
    statuses.put(deliveryId, Status.UNKNOWN);
    reasons.put(deliveryId, "IN_FLIGHT");
    return Optional.of(claimed);
  }

  @Override
  public void finish(UUID deliveryId, Status status, String reasonCode) {
    statuses.put(deliveryId, status);
    reasons.put(deliveryId, reasonCode);
  }

  @Override
  public List<UUID> stalePending(Instant before, int limit) {
    return statuses.entrySet().stream()
        .filter(e -> e.getValue() == Status.PENDING)
        .map(Map.Entry::getKey)
        .limit(limit)
        .toList();
  }
}
