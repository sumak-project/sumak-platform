package ec.gob.sumak.identity.security;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static ec.gob.sumak.identity.application.InstitutionalFakes.NOW;
import static ec.gob.sumak.identity.application.InstitutionalFakes.assignment;
import static ec.gob.sumak.identity.domain.InstitutionalRole.SUPER_ADMINISTRATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import ec.gob.sumak.identity.application.InstitutionalFakes;
import ec.gob.sumak.identity.application.LinkInstitutionalUserCommand;
import ec.gob.sumak.identity.application.port.AuthorizationDeniedException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Security gate for institutional subject linking. Synthetic data only. */
class SubjectLinkDenialTest {

  private static final String ISSUER = "https://issuer.example/oidc";
  private static final String SUBJECT = "synthetic-staff-123";

  private final InstitutionalFakes fakes = new InstitutionalFakes();

  @Test
  void onlyAnActiveSuperAdministratorMayLink() {
    fakes.staffDirectory.provision(ISSUER, SUBJECT, "staff-ref-1");
    var accounts = fakes.accounts;
    List<UUID> denied =
        List.of(
            UUID.randomUUID(),
            accounts.add(AccountStatus.ACTIVE, 0),
            accounts.add(AccountStatus.ACTIVE, 0, assignment(WORKS_AND_FINANCE_ADMINISTRATOR)),
            accounts.add(AccountStatus.PENDING, 0, assignment(SUPER_ADMINISTRATOR)),
            accounts.add(AccountStatus.SUSPENDED, 1, assignment(SUPER_ADMINISTRATOR)),
            accounts.add(
                AccountStatus.ACTIVE,
                0,
                assignment(SUPER_ADMINISTRATOR, NOW.minusSeconds(60), NOW, null)),
            accounts.add(
                AccountStatus.ACTIVE,
                0,
                assignment(SUPER_ADMINISTRATOR, NOW.plusSeconds(60), null, null)),
            accounts.add(
                AccountStatus.ACTIVE,
                0,
                assignment(SUPER_ADMINISTRATOR, NOW.minusSeconds(60), null, NOW)));
    int seeded = accounts.size();

    for (UUID actor : denied) {
      assertThatThrownBy(() -> fakes.linkService().link(command(actor)))
          .isInstanceOf(AuthorizationDeniedException.class)
          .hasMessageNotContaining(SUBJECT);
    }

    assertThat(accounts.size()).isEqualTo(seeded);
    assertThat(fakes.staffDirectory.calls).isZero();
    assertThat(fakes.receipts.queries).isZero();
    assertThat(fakes.receipts.results).isEmpty();
    assertThat(fakes.personLinks.stored).isEmpty();
    assertThat(fakes.events).isEmpty();
    assertThat(fakes.securityEvents).isEmpty();
  }

  @Test
  void replayByAnActorWhoLostTheRoleIsDenied() {
    fakes.staffDirectory.provision(ISSUER, SUBJECT, "staff-ref-1");
    UUID admin = fakes.accounts.add(AccountStatus.ACTIVE, 0, assignment(SUPER_ADMINISTRATOR));
    var command = command(admin);
    fakes.linkService().link(command);
    var actor = fakes.accounts.get(admin);
    actor.replaceAssignments(List.of(), NOW);
    fakes.accounts.save(actor, 0);
    int queries = fakes.receipts.queries;

    assertThatThrownBy(() -> fakes.linkService().link(command))
        .isInstanceOf(AuthorizationDeniedException.class);

    assertThat(fakes.receipts.queries).isEqualTo(queries);
    assertThat(fakes.events).hasSize(1);
    assertThat(fakes.securityEvents).hasSize(1);
  }

  @Test
  void requestAndProofCarryNoPasswordTokenOrNationalId() {
    assertThat(componentNames(LinkInstitutionalUserCommand.class))
        .containsExactly(
            "actorAccountId",
            "issuer",
            "staffSubject",
            "initialRole",
            "scope",
            "expectedVersion",
            "commandId");
    assertThat(componentNames(StaffSubjectProof.class))
        .containsExactly("staffDirectoryRef", "proofRef", "method", "verifiedAt");
  }

  @Test
  void onlyAdaptersMayLogAndNeverThroughAnotherApi() {
    var classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("ec.gob.sumak.identity");

    // SCRUM-185: adapters log through SLF4J (structured JSON encoder); the core stays pure.
    noClasses()
        .that()
        .resideInAnyPackage("ec.gob.sumak.identity.domain..", "ec.gob.sumak.identity.application..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("org.slf4j..", "ch.qos.logback..")
        .check(classes);
    noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "java.util.logging..", "org.apache.logging..", "org.apache.commons.logging..")
        .check(classes);
    // The logging package never sees commands or domain objects, which carry subjects.
    noClasses()
        .that()
        .resideInAPackage("ec.gob.sumak.identity.infrastructure.telemetry..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("ec.gob.sumak.identity.domain..", "ec.gob.sumak.identity.application")
        .check(classes);
    noClasses()
        .should()
        .accessField(System.class, "out")
        .orShould()
        .accessField(System.class, "err")
        .check(classes);
  }

  private static List<String> componentNames(Class<? extends Record> type) {
    return Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).toList();
  }

  private static LinkInstitutionalUserCommand command(UUID actor) {
    return new LinkInstitutionalUserCommand(
        actor,
        ISSUER,
        SUBJECT,
        WORKS_AND_FINANCE_ADMINISTRATOR,
        InstitutionalScope.parse("GLOBAL"),
        0,
        UUID.randomUUID());
  }
}
