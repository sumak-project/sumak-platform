package ec.gob.sumak.incident.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.incident.domain.GeoPoint;
import ec.gob.sumak.incident.domain.Incident;
import ec.gob.sumak.incident.domain.IncidentStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IncidentServicesTest {
  private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  private final InMemoryIncidents store = new InMemoryIncidents();
  private final ReportIncidentService reports =
      new ReportIncidentService(store, store, store, store, CLOCK);
  private final IncidentQueryService queries = new IncidentQueryService(store);
  private final LocationResultService results =
      new LocationResultService(store, store, store, store, CLOCK);
  private final UUID account = UUID.randomUUID();

  private ReportIncidentCommand command(UUID clientOperation, UUID commandId, String summary) {
    return new ReportIncidentCommand(
        account,
        "ROAD",
        summary,
        "synthetic description",
        new GeoPoint(-0.25, -79.17, 8),
        null,
        clientOperation,
        commandId,
        List.of());
  }

  private ReportIncidentCommand withMedia(UUID operation, UUID commandId, List<UUID> media) {
    return new ReportIncidentCommand(
        account,
        "ROAD",
        "pothole",
        "synthetic description",
        new GeoPoint(-0.25, -79.17, 8),
        null,
        operation,
        commandId,
        media);
  }

  private Incident report() {
    return reports.report(command(UUID.randomUUID(), UUID.randomUUID(), "pothole"));
  }

  private LocationResult validated(Incident incident, UUID eventId, String digest) {
    return new LocationResult(
        eventId, LocationResult.VALIDATED, incident.id(), 1, UUID.randomUUID(), null, digest);
  }

  @Test
  void reportIsStoredAsValidatingAndEmitsOneFact() {
    var incident = report();

    assertThat(incident.status()).isEqualTo(IncidentStatus.VALIDATING);
    assertThat(incident.version()).isEqualTo(1);
    assertThat(incident.parishRef()).isNull();
    assertThat(store.reported).containsExactly(incident);
    assertThat(store.history).hasSize(1);
  }

  @Test
  void repeatedCommandOrClientOperationReturnsTheFirstIncident() {
    var operation = UUID.randomUUID();
    var commandId = UUID.randomUUID();
    var first = reports.report(command(operation, commandId, "pothole"));

    assertThat(reports.report(command(operation, commandId, "pothole"))).isEqualTo(first);
    var otherCommand = UUID.randomUUID();
    assertThat(reports.report(command(operation, otherCommand, "pothole"))).isEqualTo(first);
    assertThat(reports.report(command(operation, otherCommand, "pothole"))).isEqualTo(first);
    assertThat(store.incidents).hasSize(1);
    assertThat(store.reported).hasSize(1);
  }

  @Test
  void reusedKeysWithOtherContentConflict() {
    var operation = UUID.randomUUID();
    var commandId = UUID.randomUUID();
    reports.report(command(operation, commandId, "pothole"));

    assertThatThrownBy(() -> reports.report(command(operation, commandId, "other")))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThatThrownBy(() -> reports.report(command(operation, UUID.randomUUID(), "other")))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void invalidInputIsRejectedWithoutEchoingIt() {
    assertThatThrownBy(() -> new GeoPoint(91.5, 0, 1)).hasMessage("latitude is out of range");
    assertThatThrownBy(() -> new GeoPoint(0, Double.NaN, 1))
        .hasMessage("longitude is out of range");
    assertThatThrownBy(() -> new GeoPoint(0, 0, -1)).hasMessage("accuracy is out of range");
    assertThatThrownBy(
            () -> reports.report(command(UUID.randomUUID(), UUID.randomUUID(), "x".repeat(241))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new GeoPoint(-0.25, -79.17, 8).toString()).doesNotContain("79");
    assertThat(report().toString()).doesNotContain("pothole", account.toString());
  }

  @Test
  void onlyTheOwnerReadsAnIncident() {
    var incident = report();

    assertThat(queries.get(account, incident.id())).isEqualTo(incident);
    assertThatThrownBy(() -> queries.get(UUID.randomUUID(), incident.id()))
        .isInstanceOf(IncidentNotFoundException.class);
    assertThat(queries.myIncidents(UUID.randomUUID(), 0, "").items()).isEmpty();
  }

  @Test
  void pagesWalkEveryIncidentOnce() {
    for (int i = 0; i < 5; i++) {
      report();
    }
    var seen = new ArrayList<UUID>();
    var cursor = "";
    do {
      var page = queries.myIncidents(account, 2, cursor);
      page.items().forEach(item -> seen.add(item.id()));
      cursor = page.nextCursor();
    } while (!cursor.isEmpty());

    assertThat(seen).hasSize(5).doesNotHaveDuplicates();
    assertThatThrownBy(() -> queries.myIncidents(account, 51, ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> queries.myIncidents(account, 1, "bm90LWEtY3Vyc29y"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void validatedLocationMovesToPendingOnce() {
    var incident = report();
    var result = validated(incident, UUID.randomUUID(), "a");

    assertThat(results.apply(result)).isEqualTo(LocationResultService.Outcome.APPLIED);
    assertThat(results.apply(result)).isEqualTo(LocationResultService.Outcome.DUPLICATE);
    assertThat(results.apply(validated(incident, result.eventId(), "b")))
        .isEqualTo(LocationResultService.Outcome.DIGEST_MISMATCH);
    assertThat(results.apply(validated(incident, UUID.randomUUID(), "c")))
        .isEqualTo(LocationResultService.Outcome.IGNORED);

    var stored = queries.get(account, incident.id());
    assertThat(stored.status()).isEqualTo(IncidentStatus.PENDING);
    assertThat(stored.parishRef()).isEqualTo(result.parishRef());
    assertThat(stored.version()).isEqualTo(2);
    assertThat(store.statusChanges).containsExactly(stored);
  }

  @Test
  void rejectedLocationIsTerminal() {
    var incident = report();
    results.apply(
        new LocationResult(
            UUID.randomUUID(),
            LocationResult.REJECTED,
            incident.id(),
            1,
            null,
            "OUTSIDE_TERRITORY",
            "a"));

    var stored = queries.get(account, incident.id());
    assertThat(stored.status()).isEqualTo(IncidentStatus.REJECTED);
    assertThat(stored.reasonCode()).isEqualTo("OUTSIDE_TERRITORY");
    assertThatThrownBy(() -> stored.accept(UUID.randomUUID(), NOW))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void unknownIncidentOrVersionIsRejected() {
    var incident = report();
    var wrongVersion =
        new LocationResult(
            UUID.randomUUID(),
            LocationResult.VALIDATED,
            incident.id(),
            7,
            UUID.randomUUID(),
            null,
            "a");
    var unknown =
        new LocationResult(
            UUID.randomUUID(),
            LocationResult.VALIDATED,
            UUID.randomUUID(),
            1,
            UUID.randomUUID(),
            null,
            "a");

    assertThatThrownBy(() -> results.apply(wrongVersion))
        .isInstanceOf(EventRejectedException.class);
    assertThatThrownBy(() -> results.apply(unknown)).isInstanceOf(EventRejectedException.class);
    assertThat(store.statusChanges).isEmpty();
  }

  @Test
  void reportsStillValidatingAfterTheWindowAreCounted() {
    report();
    var later = Clock.fixed(NOW.plus(Duration.ofHours(25)), ZoneOffset.UTC);

    assertThat(new StaleValidationService(store, Duration.ofHours(24), CLOCK).check()).isZero();
    assertThat(new StaleValidationService(store, Duration.ofHours(24), later).check()).isEqualTo(1);
  }

  @Test
  void mediaReferencesAreStoredAndReplaysReturnThemUnchanged() {
    var media = List.of(UUID.randomUUID(), UUID.randomUUID());
    var operation = UUID.randomUUID();
    var commandId = UUID.randomUUID();
    var first = reports.report(withMedia(operation, commandId, media));

    assertThat(first.mediaIds()).containsExactlyElementsOf(media);
    assertThat(reports.report(withMedia(operation, commandId, media))).isEqualTo(first);
    assertThat(queries.get(account, first.id()).mediaIds()).containsExactlyElementsOf(media);
    assertThat(store.reported).hasSize(1);
  }

  @Test
  void replayWithDifferentMediaIsAnIdempotencyConflict() {
    var operation = UUID.randomUUID();
    var commandId = UUID.randomUUID();
    reports.report(withMedia(operation, commandId, List.of(UUID.randomUUID())));

    assertThatThrownBy(
            () -> reports.report(withMedia(operation, commandId, List.of(UUID.randomUUID()))))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThatThrownBy(() -> reports.report(withMedia(operation, UUID.randomUUID(), List.of())))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void sixMediaReferencesAreRejectedBeforeAnythingIsStored() {
    var six = new ArrayList<UUID>();
    for (int i = 0; i < 6; i++) {
      six.add(UUID.randomUUID());
    }
    assertThatThrownBy(() -> reports.report(withMedia(UUID.randomUUID(), UUID.randomUUID(), six)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(store.incidents).isEmpty();
  }
}
