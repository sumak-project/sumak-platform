package ec.gob.sumak.citizen.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.citizen.domain.ProfileStatus;
import ec.gob.sumak.citizen.logging.LogCapture;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/** Envelope shape, sorted keys, string versions and the no-PII guarantee of the payloads. */
class ProfileEventRecorderTest {
  private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
  private static final UUID CITIZEN = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID EVENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final Pattern KEY = Pattern.compile("\"([A-Za-z]+)\":");

  private final InMemoryStores stores = new InMemoryStores();
  private final ProfileEventRecorder recorder =
      new ProfileEventRecorder(stores, Clock.fixed(NOW, ZoneOffset.UTC), "qa", () -> EVENT);

  private static List<String> keys(String json) {
    var keys = new ArrayList<String>();
    var matcher = KEY.matcher(json);
    while (matcher.find()) {
      keys.add(matcher.group(1));
    }
    return keys;
  }

  @Test
  void completedEnvelopeHasSortedKeysStringVersionAndNoOtherField() {
    recorder.completed(CITIZEN, ProfileStatus.ACTIVE, 3);

    var event = stores.outbox.getFirst();
    assertThat(event.eventType()).isEqualTo("CitizenProfileCompleted");
    assertThat(event.aggregateRef()).isEqualTo(CITIZEN);
    assertThat(event.aggregateVersion()).isEqualTo(3);
    assertThat(keys(event.envelope()))
        .containsExactly(
            "aggregateRef",
            "aggregateType",
            "aggregateVersion",
            "audience",
            "environment",
            "eventId",
            "eventType",
            "occurredAt",
            "payload",
            "citizenRef",
            "status",
            "version",
            "producer",
            "schemaVersion");
    assertThat(event.envelope())
        .contains("\"aggregateVersion\":\"3\"")
        .contains("\"schemaVersion\":1")
        .contains("\"producer\":\"citizen-profile-svc\"")
        .contains("\"aggregateType\":\"citizen_profile\"")
        .contains("\"audience\":\"restricted\"")
        .contains("\"environment\":\"qa\"")
        .contains("\"occurredAt\":\"2026-12-06T10:00:00Z\"")
        .contains("\"payload\":{\"citizenRef\":\"" + CITIZEN + "\",\"status\":\"ACTIVE\"")
        .contains("\"version\":\"3\"}");
  }

  @Test
  void updatedCarriesOnlySortedDistinctFieldNamesNeverValues() {
    recorder.updated(CITIZEN, List.of("status", "language", "status"), 2);

    var envelope = stores.outbox.getFirst().envelope();
    assertThat(envelope).contains("\"changedFieldCodes\":[\"language\",\"status\"]");
    assertThat(keys(envelope)).contains("changedFieldCodes", "citizenRef", "version");
  }

  @Test
  void consentChangedPayloadHasOnlyReferencesPurposeAndDecision() {
    var consent = UUID.fromString("33333333-3333-3333-3333-333333333333");

    recorder.consentChanged(CITIZEN, "NOTIFICATIONS", false, consent, 4);

    var envelope = stores.outbox.getFirst().envelope();
    assertThat(envelope)
        .contains(
            "\"payload\":{\"citizenRef\":\""
                + CITIZEN
                + "\",\"consentRef\":\""
                + consent
                + "\",\"granted\":false,\"purpose\":\"NOTIFICATIONS\",\"version\":\"4\"}");
  }

  @Test
  void noPayloadContainsPersonalDataFieldNames() {
    recorder.completed(CITIZEN, ProfileStatus.PENDING, 1);
    recorder.updated(CITIZEN, List.of("status"), 2);
    recorder.consentChanged(CITIZEN, "NOTIFICATIONS", true, UUID.randomUUID(), 3);

    for (var event : stores.outbox) {
      assertThat(event.envelope().toLowerCase())
          .doesNotContain(
              "cedula",
              "displayname",
              "display_name",
              "email",
              "phone",
              "address",
              "token",
              "accountref",
              "account_ref",
              "photo",
              "gps");
    }
  }

  @Test
  void correlationIdIsIncludedOnlyWhenTheMdcHoldsAUuid() {
    MDC.put("correlation_id", "not-a-uuid");
    try {
      recorder.completed(CITIZEN, ProfileStatus.ACTIVE, 1);
      assertThat(stores.outbox.getFirst().envelope()).doesNotContain("correlationId");
      stores.outbox.clear();

      MDC.put("correlation_id", "44444444-4444-4444-4444-444444444444");
      recorder.completed(CITIZEN, ProfileStatus.ACTIVE, 1);
      assertThat(stores.outbox.getFirst().envelope())
          .contains(
              "\"audience\":\"restricted\",\"correlationId\":\"44444444-4444-4444-4444-444444444444\"");
    } finally {
      MDC.remove("correlation_id");
    }
  }

  @Test
  void rejectsInvalidFieldCodesPurposeAndVersions() {
    assertThatThrownBy(() -> recorder.updated(CITIZEN, List.of(), 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> recorder.updated(CITIZEN, List.of("Jane Doe"), 1))
        .isInstanceOf(IllegalArgumentException.class);
    var tooMany = new ArrayList<String>();
    for (int i = 0; i < 101; i++) {
      tooMany.add("field" + i);
    }
    assertThatThrownBy(() -> recorder.updated(CITIZEN, tooMany, 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> recorder.consentChanged(CITIZEN, "a b", true, EVENT, 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> recorder.completed(CITIZEN, ProfileStatus.ACTIVE, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(stores.outbox).isEmpty();
  }

  @Test
  void duplicateEventIsWarnedAndNotAppendedTwice() {
    try (var logs = new LogCapture()) {
      recorder.completed(CITIZEN, ProfileStatus.ACTIVE, 1);
      recorder.completed(CITIZEN, ProfileStatus.ACTIVE, 1);

      assertThat(stores.outbox).hasSize(1);
      assertThat(logs.output())
          .contains("OUTBOX_EVENT_ALREADY_RECORDED")
          .doesNotContain("citizenRef");
    }
  }
}
