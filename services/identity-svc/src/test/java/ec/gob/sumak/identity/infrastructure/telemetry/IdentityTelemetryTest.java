package ec.gob.sumak.identity.infrastructure.telemetry;

import static ec.gob.sumak.identity.application.InstitutionalFakes.assignment;
import static ec.gob.sumak.identity.domain.InstitutionalRole.SUPER_ADMINISTRATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ec.gob.sumak.identity.application.AssignInstitutionalRolesCommand;
import ec.gob.sumak.identity.application.InstitutionalFakes;
import ec.gob.sumak.identity.application.LinkInstitutionalUserCommand;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusCommand;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusService;
import ec.gob.sumak.identity.application.port.AccountNotFoundException;
import ec.gob.sumak.identity.application.port.AuthorizationDeniedException;
import ec.gob.sumak.identity.application.port.IdempotencyConflictException;
import ec.gob.sumak.identity.application.port.IdentityAlreadyLinkedException;
import ec.gob.sumak.identity.application.port.IdentityOperation;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.OptimisticConcurrencyException;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.application.port.StaffSubjectNotProvisionedException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SCRUM-70: failures are observable and neither metrics, spans nor completion logs carry sensitive
 * values. Synthetic data only.
 */
class IdentityTelemetryTest {

  private static final String ISSUER = "https://issuer.example/oidc";
  private static final String SUBJECT = "synthetic.staff@example.org";
  private static final String UNKNOWN_SUBJECT = "synthetic-cedula-1710034065";
  private static final String SECRET =
      "Bearer opaque-bearer-abc123 password=Sup3r-Secret! subject=" + SUBJECT;
  private static final String[] SENSITIVE = {
    ISSUER, SUBJECT, UNKNOWN_SUBJECT, "1710034065", "opaque-bearer-abc123", "Sup3r-Secret!"
  };

  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final Recorder spans = new Recorder();
  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private ObservedIdentityOperationTelemetry telemetry;
  private LogCapture logs;
  private UUID admin;

  @BeforeEach
  void setUp() {
    var observations = ObservationRegistry.create();
    observations
        .observationConfig()
        .observationHandler(new DefaultMeterObservationHandler(meters))
        .observationHandler(spans);
    telemetry = new ObservedIdentityOperationTelemetry(observations);
    fakes.telemetry = telemetry;
    admin = fakes.accounts.add(AccountStatus.ACTIVE, 0, assignment(SUPER_ADMINISTRATOR));
    fakes.staffDirectory.provision(ISSUER, SUBJECT, "synthetic-staff-ref");
    logs = new LogCapture(ObservedIdentityOperationTelemetry.OBSERVATION_NAME);
  }

  @AfterEach
  void tearDown() {
    logs.close();
  }

  @Test
  void successfulLinkIsObservedWithoutSensitiveValues() {
    var result = fakes.linkService().link(link(admin, SUBJECT));

    assertObserved("LINK_INSTITUTIONAL_USER", "SUCCESS", "NONE", Level.INFO);
    assertNothingSensitive(result.accountRef().toString(), admin.toString());
  }

  @Test
  void unprovisionedLinkIsObservable() {
    assertThatThrownBy(() -> fakes.linkService().link(link(admin, UNKNOWN_SUBJECT)))
        .isInstanceOf(StaffSubjectNotProvisionedException.class);

    assertObserved("LINK_INSTITUTIONAL_USER", "FAILURE", "SUBJECT_NOT_PROVISIONED", Level.WARN);
    assertNothingSensitive(admin.toString());
  }

  @Test
  void deniedLinkIsObservable() {
    var actor = UUID.randomUUID();

    assertThatThrownBy(() -> fakes.linkService().link(link(actor, SUBJECT)))
        .isInstanceOf(AuthorizationDeniedException.class);

    assertObserved("LINK_INSTITUTIONAL_USER", "FAILURE", "AUTHORIZATION_DENIED", Level.WARN);
    assertNothingSensitive(actor.toString());
  }

  @Test
  void roleAssignmentFailureIsObservable() {
    var target = UUID.randomUUID();
    var command =
        new AssignInstitutionalRolesCommand(admin, target, List.of(), 0, UUID.randomUUID());

    assertThatThrownBy(() -> fakes.assignService().assign(command))
        .isInstanceOf(AccountNotFoundException.class);

    assertObserved("ASSIGN_INSTITUTIONAL_ROLES", "FAILURE", "ACCOUNT_NOT_FOUND", Level.WARN);
    assertNothingSensitive(admin.toString(), target.toString());
  }

  @Test
  void statusChangeFailureIsObservable() {
    // The status service shares the port; its own rejection paths are covered by its unit test.
    var actor = UUID.randomUUID();
    var service =
        new SetInstitutionalUserStatusService(
            fakes.accounts,
            fakes.receipts,
            (eventId, type, schemaVersion, ref, version, occurredAt, payload) -> {},
            (eventId, accountId, kind, outcome, occurredAt, reasonCode) -> {},
            new IdentityTransaction() {
              @Override
              public <T> T required(Supplier<T> work) {
                return work.get();
              }
            },
            Clock.fixed(InstitutionalFakes.NOW, ZoneOffset.UTC),
            telemetry,
            fakes.sessions);
    var command =
        new SetInstitutionalUserStatusCommand(
            actor, admin, AccountStatus.SUSPENDED, "POLICY_REVIEW", 0, UUID.randomUUID());

    assertThatThrownBy(() -> service.setStatus(command))
        .isInstanceOf(AuthorizationDeniedException.class);

    assertObserved("SET_INSTITUTIONAL_USER_STATUS", "FAILURE", "AUTHORIZATION_DENIED", Level.WARN);
    assertNothingSensitive(actor.toString(), admin.toString());
  }

  @Test
  void unconfirmedSessionTerminationIsClassified() {
    UUID target = fakes.accounts.add(AccountStatus.ACTIVE, 1);
    var command =
        new SetInstitutionalUserStatusCommand(
            admin, target, AccountStatus.SUSPENDED, "POLICY_REVIEW", 1, UUID.randomUUID());
    fakes.sessions.failing = true;

    assertThatThrownBy(() -> fakes.statusService().setStatus(command))
        .isInstanceOf(ProviderSessionTerminationException.class);

    assertObserved(
        "SET_INSTITUTIONAL_USER_STATUS", "FAILURE", "SESSION_TERMINATION_FAILED", Level.WARN);
    assertNothingSensitive(admin.toString(), target.toString(), "synthetic-" + target);
  }

  @Test
  void queriesAreObserved() {
    fakes.myAdminIdentityService().get(admin);

    assertObserved("MY_ADMIN_IDENTITY", "SUCCESS", "NONE", Level.INFO);
    assertNothingSensitive(admin.toString());
  }

  static Stream<Arguments> failures() {
    var id = UUID.randomUUID();
    return Stream.of(
        Arguments.of(new AuthorizationDeniedException(SECRET), "AUTHORIZATION_DENIED"),
        Arguments.of(new AccountNotFoundException(id), "ACCOUNT_NOT_FOUND"),
        Arguments.of(new IdempotencyConflictException(SECRET), "IDEMPOTENCY_CONFLICT"),
        Arguments.of(new OptimisticConcurrencyException(SECRET), "VERSION_CONFLICT"),
        Arguments.of(new IdentityAlreadyLinkedException(), "IDENTITY_ALREADY_LINKED"),
        Arguments.of(new StaffSubjectNotProvisionedException(), "SUBJECT_NOT_PROVISIONED"),
        Arguments.of(new IllegalArgumentException(SECRET), "INVALID_REQUEST"),
        Arguments.of(new IllegalStateException(SECRET), "INVALID_STATE"),
        Arguments.of(new IllegalStateException(SECRET, new RuntimeException(SECRET)), "INTERNAL"),
        Arguments.of(new RuntimeException(SECRET), "INTERNAL"));
  }

  @ParameterizedTest
  @MethodSource("failures")
  void everyFailureTypeHasABoundedErrorCodeAndIsRethrownUntouched(
      RuntimeException failure, String code) {
    assertThatThrownBy(
            () ->
                telemetry.observe(
                    IdentityOperation.LINK_INSTITUTIONAL_USER,
                    () -> {
                      throw failure;
                    }))
        .isSameAs(failure);

    assertObserved(
        "LINK_INSTITUTIONAL_USER",
        "FAILURE",
        code,
        code.equals("INTERNAL") ? Level.ERROR : Level.WARN);
    assertNothingSensitive();
  }

  @Test
  void errorsAreObservedAsInternal() {
    var failure = new AssertionError(SECRET);

    assertThatThrownBy(
            () ->
                telemetry.observe(
                    IdentityOperation.MY_ADMIN_IDENTITY,
                    () -> {
                      throw failure;
                    }))
        .isSameAs(failure);

    assertObserved("MY_ADMIN_IDENTITY", "FAILURE", "INTERNAL", Level.ERROR);
    assertNothingSensitive();
  }

  @ParameterizedTest
  @EnumSource(ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason.class)
  void authenticationFailuresAreCountedAndLogged(
      ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason reason) {
    var authentication = new AuthenticationFailureTelemetry(meters);
    try (var capture = new LogCapture("identity.authentication")) {
      authentication.record(reason);
      authentication.record(reason);

      var counter =
          meters
              .get(AuthenticationFailureTelemetry.METER_NAME)
              .tag("reason", reason.name())
              .counter();
      assertThat(counter.count()).isEqualTo(2);
      assertThat(counter.getId().getTags()).containsExactly(Tag.of("reason", reason.name()));
      assertThat(capture.events()).hasSize(2).allMatch(event -> event.getLevel() == Level.WARN);
      // The reason is a structured key-value for the log pipeline, not a standard JSON field.
      assertThat(capture.events())
          .allSatisfy(
              event ->
                  assertThat(event.getKeyValuePairs())
                      .anyMatch(
                          pair -> pair.key.equals("reason") && reason.name().equals(pair.value)));
      assertThat(capture.lines())
          .allSatisfy(
              line -> assertThat(line).contains("\"error_code\":\"AUTHENTICATION_FAILED\""));
    }
  }

  private LinkInstitutionalUserCommand link(UUID actor, String subject) {
    return new LinkInstitutionalUserCommand(
        actor,
        ISSUER,
        subject,
        WORKS_AND_FINANCE_ADMINISTRATOR,
        InstitutionalScope.parse("GLOBAL"),
        0,
        UUID.randomUUID());
  }

  private void assertObserved(String operation, String outcome, String code, Level level) {
    assertThat(
            meters
                .get(ObservedIdentityOperationTelemetry.OBSERVATION_NAME)
                .tags("operation", operation, "outcome", outcome, "error_code", code)
                .timer()
                .count())
        .isEqualTo(1);
    assertThat(spans.stopped).hasSize(1);
    assertThat(logs.events()).singleElement().matches(event -> event.getLevel() == level);
    assertThat(logs.lines())
        .singleElement()
        .asString()
        .contains(
            "\"message\":\"identity operation completed\"",
            "\"operation\":\"" + operation + "\"",
            "\"error_code\":\"" + code + "\"",
            "\"duration_ms\":")
        .doesNotContain("exception_types");
  }

  /** Checks every exported surface for sensitive values and per-request identifiers. */
  private void assertNothingSensitive(String... identifiers) {
    var exported = new ArrayList<String>(logs.lines());
    for (Meter meter : meters.getMeters()) {
      exported.add(meter.getId().getName());
      meter.getId().getTags().forEach(tag -> exported.add(tag.getKey() + "=" + tag.getValue()));
    }
    var context = spans.stopped.get(0);
    exported.add(context.getName());
    exported.add(context.getContextualName());
    context.getAllKeyValues().forEach(pair -> exported.add(pair.getKey() + "=" + pair.getValue()));

    assertThat(context.getError()).isNull();
    assertThat(spans.errors).isZero();
    assertThat(context.getAllKeyValues())
        .extracting(pair -> pair.getKey())
        .containsExactlyInAnyOrder("operation", "outcome", "error_code");
    assertThat(exported)
        .allSatisfy(
            value -> {
              assertThat(value).doesNotContain(SENSITIVE);
              if (identifiers.length > 0) {
                assertThat(value).doesNotContain(identifiers);
              }
            });
  }

  private static final class Recorder implements ObservationHandler<Observation.Context> {
    private final List<Observation.Context> stopped = new ArrayList<>();
    private int errors;

    @Override
    public void onError(Observation.Context context) {
      errors++;
    }

    @Override
    public void onStop(Observation.Context context) {
      stopped.add(context);
    }

    @Override
    public boolean supportsContext(Observation.Context context) {
      return true;
    }
  }
}
