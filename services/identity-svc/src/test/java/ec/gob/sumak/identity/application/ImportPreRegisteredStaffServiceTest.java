package ec.gob.sumak.identity.application;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.StaffRegistry;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityChannel;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class ImportPreRegisteredStaffServiceTest {

  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private final List<InstitutionalFakes.SecurityEvent> events = new ArrayList<>();
  private final StaffReference references = new StaffReference(new byte[24]);

  private ImportPreRegisteredStaffService service(List<String> nationalIds) {
    StaffRegistry registry = () -> nationalIds;
    IdentitySecurityEventLog log =
        (eventId, accountId, kind, outcome, occurredAt, reasonCode) ->
            events.add(
                new InstitutionalFakes.SecurityEvent(
                    eventId, accountId, kind, outcome, occurredAt, reasonCode));
    IdentityTransaction transaction =
        new IdentityTransaction() {
          @Override
          public <T> T required(Supplier<T> work) {
            return work.get();
          }
        };
    return new ImportPreRegisteredStaffService(
        registry,
        references,
        fakes.accounts,
        fakes.personLinks,
        log,
        transaction,
        Clock.fixed(InstitutionalFakes.NOW, ZoneOffset.UTC),
        InstitutionalFakes.passThroughTelemetry());
  }

  private static List<String> ids(int count) {
    return java.util.stream.IntStream.range(0, count)
        .mapToObj(i -> String.format("99%08d", i))
        .toList();
  }

  @Test
  void createsOnePreRegisteredStaffAccountPerEntryAndCountsThem() {
    var summary = service(ids(30)).importAll();

    assertThat(summary).isEqualTo(new PreRegistrationSummary(30, 30, 0));
    assertThat(fakes.accounts.size()).isEqualTo(30);
    assertThat(fakes.personLinks.stored).hasSize(30);
    assertThat(events).hasSize(30);
    fakes.personLinks.stored.forEach(
        (accountId, proof) -> {
          var account = fakes.accounts.get(accountId);
          assertThat(account.status()).isEqualTo(AccountStatus.PRE_REGISTERED);
          assertThat(account.channel()).isEqualTo(IdentityChannel.STAFF);
          assertThat(account.hasOidcIdentity()).isFalse();
          assertThat(proof.staffDirectoryRef()).matches("gad:[0-9a-f]{64}");
        });
    assertThat(fakes.accounts.expectedVersions).containsOnly(-1L);
    assertThat(events)
        .allSatisfy(
            event -> {
              assertThat(event.kind()).isEqualTo("STAFF_PRE_REGISTERED");
              assertThat(event.outcome()).isEqualTo("SUCCESS");
              assertThat(event.reasonCode()).isNull();
            });
  }

  @Test
  void secondRunIsIdempotentAndCreatesNothing() {
    var service = service(ids(30));
    service.importAll();

    var second = service.importAll();

    assertThat(second).isEqualTo(new PreRegistrationSummary(30, 0, 30));
    assertThat(fakes.accounts.size()).isEqualTo(30);
    assertThat(events).hasSize(30);
  }

  @Test
  void newRegistryEntriesAreCreatedWhileKnownOnesAreSkipped() {
    service(ids(5)).importAll();

    var summary = service(ids(8)).importAll();

    assertThat(summary).isEqualTo(new PreRegistrationSummary(8, 3, 5));
    assertThat(fakes.accounts.size()).isEqualTo(8);
  }

  @Test
  void duplicateNationalIdsAreReadOnce() {
    var summary = service(List.of("9900000001", "9900000001", "9900000002")).importAll();

    assertThat(summary).isEqualTo(new PreRegistrationSummary(2, 2, 0));
    assertThat(fakes.accounts.size()).isEqualTo(2);
  }

  @Test
  void emptyRegistryCreatesNothing() {
    var summary = service(List.of()).importAll();

    assertThat(summary).isEqualTo(new PreRegistrationSummary(0, 0, 0));
    assertThat(fakes.accounts.size()).isZero();
    assertThat(events).isEmpty();
  }

  @Test
  void accountIdIsDerivedFromTheReferenceSoItIsDeterministic() {
    service(List.of("9900000001")).importAll();
    var first = fakes.personLinks.stored.keySet().iterator().next();

    var other = new InstitutionalFakes();
    var otherService =
        new ImportPreRegisteredStaffService(
            () -> List.of("9900000001"),
            references,
            other.accounts,
            other.personLinks,
            (a, b, c, d, e, f) -> {},
            new IdentityTransaction() {
              @Override
              public <T> T required(Supplier<T> work) {
                return work.get();
              }
            },
            Clock.fixed(InstitutionalFakes.NOW, ZoneOffset.UTC),
            InstitutionalFakes.passThroughTelemetry());
    otherService.importAll();

    assertThat(other.personLinks.stored.keySet()).containsExactly(first);
  }

  @Test
  void noNationalIdReachesTheAccountLinkOrSecurityEvent() {
    var nationalIds = ids(5);
    service(nationalIds).importAll();

    var captured = new StringBuilder();
    fakes.personLinks.stored.forEach(
        (id, proof) ->
            captured
                .append(id)
                .append(proof.staffDirectoryRef())
                .append(proof.proofRef())
                .append(proof.method()));
    events.forEach(event -> captured.append(event));
    fakes
        .personLinks
        .stored
        .keySet()
        .forEach(id -> captured.append(fakes.accounts.get(id).status()));

    nationalIds.forEach(nationalId -> assertThat(captured.toString()).doesNotContain(nationalId));
  }

  @Test
  void linkRecordsTheGadRegistryMethodAndClockTime() {
    service(List.of("9900000001")).importAll();

    var proof = fakes.personLinks.stored.values().iterator().next();

    assertThat(proof.method()).isEqualTo("gad-registry");
    assertThat(proof.proofRef()).isEqualTo("gad-registry");
    assertThat(proof.verifiedAt()).isEqualTo(InstitutionalFakes.NOW);
  }
}
