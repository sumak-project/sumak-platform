package ec.gob.sumak.registry.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.registry.application.EligibilityFixtures.Direct;
import ec.gob.sumak.registry.application.EligibilityFixtures.FakeHmac;
import ec.gob.sumak.registry.application.EligibilityFixtures.Idempotency;
import ec.gob.sumak.registry.application.EligibilityFixtures.Records;
import ec.gob.sumak.registry.application.EligibilityFixtures.Validations;
import ec.gob.sumak.registry.domain.EligibilityDecision;
import ec.gob.sumak.registry.domain.InvalidRegistryDataException;
import ec.gob.sumak.registry.domain.NormalizedDocument;
import ec.gob.sumak.registry.domain.Purpose;
import ec.gob.sumak.registry.domain.RegistryRecord;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Fail-closed and idempotency behaviour of CheckEligibility (synthetic data only). */
class CheckEligibilityServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
  private static final String DOC = "0000000001";
  private final Records records = new Records();
  private final Validations validations = new Validations();
  private final Idempotency idempotency = new Idempotency();
  private final FakeHmac hmac = new FakeHmac();
  private final UUID rule = UUID.randomUUID();
  private final CheckEligibilityService service =
      new CheckEligibilityService(
          records,
          validations,
          idempotency,
          hmac,
          new Direct(),
          Clock.fixed(NOW, ZoneOffset.UTC),
          Duration.ofMinutes(5));

  private RegistryRecord enroll(String document, LocalDate from, LocalDate until) {
    var record =
        RegistryRecord.create(
            UUID.randomUUID(),
            UUID.randomUUID(),
            hmac.documentHmac(NormalizedDocument.of(document).value()),
            new byte[] {1},
            new byte[] {2},
            LocalDate.parse("1990-01-01"),
            UUID.randomUUID(),
            from,
            until,
            NOW);
    records.addAll(java.util.List.of(record));
    return record;
  }

  private CheckEligibilityCommand command(UUID key, String proof) {
    return new CheckEligibilityCommand(DOC, Purpose.VOTE, rule, proof, key);
  }

  @Test
  void activeRecordWithTitularidadIsAllowedWithBoundedExpiry() {
    enroll(DOC, LocalDate.parse("2026-01-01"), null);
    var result = service.check(command(UUID.randomUUID(), "proof-1"));
    assertThat(result.decision()).isEqualTo(EligibilityDecision.ALLOW);
    assertThat(result.expiresAt()).contains(NOW.plus(Duration.ofMinutes(5)));
    assertThat(result.validationRef()).isPresent();
    assertThat(validations.byId).hasSize(1);
  }

  @Test
  void unknownDocumentIsDenied() {
    var result = service.check(command(UUID.randomUUID(), "proof-1"));
    assertThat(result.decision()).isEqualTo(EligibilityDecision.DENY);
    assertThat(result.expiresAt()).isEmpty();
  }

  @Test
  void inactiveOrOutOfWindowRecordIsDenied() {
    enroll(DOC, LocalDate.parse("2026-12-30"), null);
    assertThat(service.check(command(UUID.randomUUID(), "p")).decision())
        .isEqualTo(EligibilityDecision.DENY);
    records.byHmac.clear();
    enroll(DOC, LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-28"));
    assertThat(service.check(command(UUID.randomUUID(), "p")).decision())
        .isEqualTo(EligibilityDecision.DENY);
  }

  @Test
  void missingTitularidadIsDeniedEvenWithAnActiveRecord() {
    enroll(DOC, LocalDate.parse("2026-01-01"), null);
    assertThat(service.check(command(UUID.randomUUID(), null)).decision())
        .isEqualTo(EligibilityDecision.DENY);
    assertThat(service.check(command(UUID.randomUUID(), "  ")).decision())
        .isEqualTo(EligibilityDecision.DENY);
  }

  @Test
  void nilRuleRefIsDeniedWithoutStoringAValidation() {
    enroll(DOC, LocalDate.parse("2026-01-01"), null);
    var nil = new UUID(0L, 0L);
    var result =
        service.check(
            new CheckEligibilityCommand(DOC, Purpose.VOTE, nil, "proof-1", UUID.randomUUID()));
    assertThat(result.decision()).isEqualTo(EligibilityDecision.DENY);
    assertThat(result.validationRef()).isEmpty();
    assertThat(result.expiresAt()).isEmpty();
    assertThat(validations.byId).isEmpty();
  }

  @Test
  void missingProofIsCheckedBeforeRuleRefAndStillStored() {
    enroll(DOC, LocalDate.parse("2026-01-01"), null);
    var nil = new UUID(0L, 0L);
    var result =
        service.check(new CheckEligibilityCommand(DOC, Purpose.VOTE, nil, " ", UUID.randomUUID()));
    assertThat(result.decision()).isEqualTo(EligibilityDecision.DENY);
    assertThat(validations.byId).hasSize(1);
  }

  @Test
  void padronUnavailableIsPendingAndNeverAllow() {
    enroll(DOC, LocalDate.parse("2026-01-01"), null);
    records.down = true;
    var result = service.check(command(UUID.randomUUID(), "proof-1"));
    assertThat(result.decision()).isEqualTo(EligibilityDecision.PENDING);
    assertThat(result.expiresAt()).isEmpty();
    assertThat(validations.byId).isEmpty();
  }

  @Test
  void keyCustodyUnavailableIsPending() {
    enroll(DOC, LocalDate.parse("2026-01-01"), null);
    hmac.unavailable = true;
    assertThat(service.check(command(UUID.randomUUID(), "proof-1")).decision())
        .isEqualTo(EligibilityDecision.PENDING);
  }

  @Test
  void failureToPersistTheDecisionNeverReturnsAllow() {
    enroll(DOC, LocalDate.parse("2026-01-01"), null);
    validations.failOnAdd = true;
    assertThat(service.check(command(UUID.randomUUID(), "proof-1")).decision())
        .isEqualTo(EligibilityDecision.PENDING);
  }

  @Test
  void sameKeyAndSameContentReplaysTheStoredResult() {
    enroll(DOC, LocalDate.parse("2026-01-01"), null);
    var key = UUID.randomUUID();
    var first = service.check(command(key, "proof-1"));
    records.byHmac.clear(); // the padron changed: a replay must not re-evaluate
    var second = service.check(command(key, "proof-1"));
    assertThat(second).isEqualTo(first);
    assertThat(validations.byId).hasSize(1);
  }

  @Test
  void sameKeyWithDifferentContentIsAConflict() {
    enroll(DOC, LocalDate.parse("2026-01-01"), null);
    var key = UUID.randomUUID();
    service.check(command(key, "proof-1"));
    assertThatThrownBy(() -> service.check(command(key, "proof-2")))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThatThrownBy(
            () ->
                service.check(
                    new CheckEligibilityCommand("0000000002", Purpose.VOTE, rule, "proof-1", key)))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void documentIsNormalizedBeforeLookup() {
    enroll(DOC, LocalDate.parse("2026-01-01"), null);
    var spaced =
        new CheckEligibilityCommand(" 000-000 0001", Purpose.VOTE, rule, "p", UUID.randomUUID());
    assertThat(service.check(spaced).decision()).isEqualTo(EligibilityDecision.ALLOW);
  }

  @Test
  void invalidDocumentIsRejectedAsInvalidRequest() {
    assertThatThrownBy(
            () ->
                service.check(
                    new CheckEligibilityCommand("12", Purpose.VOTE, rule, "p", UUID.randomUUID())))
        .isInstanceOf(InvalidRegistryDataException.class);
  }

  @Test
  void commandToStringNeverExposesTheDocument() {
    assertThat(command(UUID.randomUUID(), "p").toString()).doesNotContain(DOC);
  }
}
