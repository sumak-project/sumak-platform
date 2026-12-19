package ec.gob.sumak.geo.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.geo.application.ValidateIncidentLocationService.Outcome;
import ec.gob.sumak.geo.domain.GeoPoint;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ValidateIncidentLocationServiceTest {
  private final InMemoryGeo geo = new InMemoryGeo();
  private final IncidentReport report =
      new IncidentReport(
          UUID.randomUUID(), UUID.randomUUID(), 4, new GeoPoint(0.05, -78.28, 8), "a");

  @Test
  void validLocationIsRecordedForTheIncidentVersion() {
    assertThat(geo.service().validate(report)).isEqualTo(Outcome.VALIDATED);

    assertThat(geo.events)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.eventType()).isEqualTo("LocationValidated");
              assertThat(event.aggregateRef()).isEqualTo(report.incidentRef());
              assertThat(event.aggregateVersion()).isEqualTo(4);
              assertThat(event.envelope()).contains(geo.parish.ref().toString());
            });
  }

  @Test
  void outsideLocationIsRejected() {
    geo.covered = false;

    assertThat(geo.service().validate(report)).isEqualTo(Outcome.REJECTED);
    assertThat(geo.events)
        .singleElement()
        .satisfies(event -> assertThat(event.envelope()).contains("OUTSIDE_TERRITORY"));
  }

  @Test
  void redeliveryHasNoSecondEffect() {
    var service = geo.service();
    service.validate(report);

    assertThat(service.validate(report)).isEqualTo(Outcome.DUPLICATE);
    assertThat(geo.events).hasSize(1);
  }

  @Test
  void reusedEventIdWithOtherContentIsAnIntegrityError() {
    var service = geo.service();
    service.validate(report);
    var forged =
        new IncidentReport(
            report.eventId(), report.incidentRef(), 4, report.point(), "other-digest");

    assertThatThrownBy(() -> service.validate(forged)).isInstanceOf(EventIntegrityException.class);
    assertThat(geo.events).hasSize(1);
  }
}
