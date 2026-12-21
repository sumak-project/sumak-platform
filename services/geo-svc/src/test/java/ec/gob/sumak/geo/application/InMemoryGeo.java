package ec.gob.sumak.geo.application;

import ec.gob.sumak.geo.application.port.EventInbox;
import ec.gob.sumak.geo.application.port.TerritoryReader;
import ec.gob.sumak.geo.application.port.UnitOfWork;
import ec.gob.sumak.geo.application.port.ValidationOutbox;
import ec.gob.sumak.geo.domain.GeoPoint;
import ec.gob.sumak.geo.domain.Parish;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** In-memory ports for unit tests. */
public final class InMemoryGeo
    implements UnitOfWork, EventInbox, TerritoryReader, ValidationOutbox {
  public final Parish parish =
      new Parish(UUID.randomUUID(), "SYN-PARISH-01", "Synthetic Parish", 3);
  public final List<OutboxEvent> events = new ArrayList<>();
  private final Map<UUID, String> digests = new HashMap<>();
  public boolean covered = true;
  public RuntimeException failure;

  public ValidateIncidentLocationService service() {
    var clock = Clock.fixed(Instant.parse("2026-12-19T12:00:00Z"), ZoneOffset.UTC);
    return new ValidateIncidentLocationService(
        this, this, this, this, new ValidateIncidentLocationService.Rules(clock, 100));
  }

  @Override
  public <T> T inTransaction(Supplier<T> work) {
    return work.get();
  }

  @Override
  public Registration register(UUID eventId, String eventType, String payloadDigest) {
    if (failure != null) {
      throw failure;
    }
    String known = digests.putIfAbsent(eventId, payloadDigest);
    if (known == null) {
      return Registration.RECORDED;
    }
    return known.equals(payloadDigest) ? Registration.DUPLICATE : Registration.DIGEST_MISMATCH;
  }

  @Override
  public Optional<Parish> parishCovering(GeoPoint point) {
    return covered ? Optional.of(parish) : Optional.empty();
  }

  @Override
  public List<Parish> activeParishes() {
    if (failure != null) {
      throw failure;
    }
    return List.of(parish);
  }

  @Override
  public boolean append(OutboxEvent event) {
    return events.add(event);
  }
}
