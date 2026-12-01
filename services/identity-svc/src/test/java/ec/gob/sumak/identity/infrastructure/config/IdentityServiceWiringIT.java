package ec.gob.sumak.identity.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.identity.IdentityServiceApplication;
import ec.gob.sumak.identity.application.AuthenticateCallerService;
import ec.gob.sumak.identity.application.AuthenticatedCaller;
import ec.gob.sumak.identity.application.LinkInstitutionalUserCommand;
import ec.gob.sumak.identity.application.LinkInstitutionalUserService;
import ec.gob.sumak.identity.application.MyAdminIdentityService;
import ec.gob.sumak.identity.application.OutboxRelayService;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason;
import ec.gob.sumak.identity.application.port.AuthorizationDeniedException;
import ec.gob.sumak.identity.application.port.EventPublisher;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityOperationTelemetry;
import ec.gob.sumak.identity.application.port.IdentityProvider;
import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.OutboxStore;
import ec.gob.sumak.identity.application.port.StaffDirectory;
import ec.gob.sumak.identity.application.port.StaffSubjectNotProvisionedException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.RoleAssignment;
import ec.gob.sumak.identity.infrastructure.directory.UnavailableStaffDirectory;
import ec.gob.sumak.identity.infrastructure.grpc.IdentityGrpcServer;
import ec.gob.sumak.identity.infrastructure.oidc.OidcIdentityProvider;
import ec.gob.sumak.identity.infrastructure.oidc.UnavailableIdentityProvider;
import ec.gob.sumak.identity.infrastructure.oidc.UnavailableIdentityProviderSessions;
import ec.gob.sumak.identity.infrastructure.telemetry.AuthenticationFailureTelemetry;
import ec.gob.sumak.identity.infrastructure.telemetry.ObservedIdentityOperationTelemetry;
import ec.gob.sumak.identity.security.LocalIssuer;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.health.v1.HealthGrpc;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration gate: boots the whole service against real PostgreSQL (requires Docker). Each test
 * owns its container, so the database outage cannot affect other tests. Synthetic data only.
 */
@Testcontainers
class IdentityServiceWiringIT {

  private static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

  @Test
  void startsMigratesWiresServiceAndExposesTechnicalEndpoints() throws Exception {
    try (PostgreSQLContainer<?> postgres = startPostgres();
        ConfigurableApplicationContext context = startApplication(postgres)) {
      Flyway flyway = context.getBean(Flyway.class);
      assertThat(flyway.info().applied()).hasSize(3);
      assertThat(flyway.info().pending()).isEmpty();
      assertThat(context.getBean(LinkInstitutionalUserService.class)).isNotNull();
      // the outbox relay is off by default, so no Kafka bean exists without a broker
      assertThat(context.getBeanNamesForType(OutboxRelayService.class)).isEmpty();
      assertThat(context.getBeanNamesForType(EventPublisher.class)).isEmpty();
      assertThat(context.getBeanNamesForType(OutboxStore.class)).isEmpty();

      for (String path :
          new String[] {"/health/live", "/health/ready", "/health/startup", "/version"}) {
        assertThat(get(context, path).statusCode()).as(path).isEqualTo(200);
      }
      var liveHeaders = get(context, "/health/live").headers();
      assertThat(liveHeaders.firstValue("X-Content-Type-Options")).contains("nosniff");
      assertThat(liveHeaders.firstValue("Cross-Origin-Resource-Policy")).contains("same-origin");
    }
  }

  @Test
  void servesGrpcOnTheNetworkWithOpenHealthAndAuthenticatedBusinessCalls() throws Exception {
    try (PostgreSQLContainer<?> postgres = startPostgres();
        ConfigurableApplicationContext context = startApplication(postgres)) {
      var server = context.getBean(IdentityGrpcServer.class);
      assertThat(server.isRunning()).isTrue();
      var channel =
          ManagedChannelBuilder.forAddress("localhost", server.port()).usePlaintext().build();
      try {
        var health =
            HealthGrpc.newBlockingStub(channel)
                .withDeadlineAfter(15, TimeUnit.SECONDS)
                .check(HealthCheckRequest.getDefaultInstance());
        assertThat(health.getStatus()).isEqualTo(ServingStatus.SERVING);

        var identity =
            IdentityServiceGrpc.newBlockingStub(channel).withDeadlineAfter(15, TimeUnit.SECONDS);
        assertThatThrownBy(
                () -> identity.myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance()))
            .isInstanceOfSatisfying(
                StatusRuntimeException.class,
                failure ->
                    assertThat(failure.getStatus().getCode())
                        .isEqualTo(Status.Code.UNAUTHENTICATED));
      } finally {
        channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
      }
    }
  }

  @Test
  void defaultWiringFailsClosedWhenLinkingBecauseNoDirectoryIsApproved() throws Exception {
    try (PostgreSQLContainer<?> postgres = startPostgres();
        ConfigurableApplicationContext context = startApplication(postgres)) {
      assertThat(context.getBean(StaffDirectory.class))
          .isInstanceOf(UnavailableStaffDirectory.class);
      var accounts = context.getBean(IdentityAccountRepository.class);
      var admin = UUID.randomUUID();
      var role =
          new RoleAssignment(
              UUID.randomUUID(),
              InstitutionalRole.SUPER_ADMINISTRATOR,
              "GLOBAL",
              "GLOBAL",
              Instant.now().minusSeconds(60),
              null,
              null,
              "synthetic-granter");
      context
          .getBean(IdentityTransaction.class)
          .required(
              () -> {
                accounts.save(
                    IdentityAccount.restore(
                        admin,
                        new OidcIdentity("https://issuer.example", "synthetic-admin"),
                        IdentityChannel.STAFF,
                        AccountStatus.ACTIVE,
                        IdentityAccount.INITIAL_VERSION,
                        List.of(role)),
                    -1);
                return null;
              });
      var command =
          new LinkInstitutionalUserCommand(
              admin,
              "https://issuer.example",
              "synthetic-staff",
              InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR,
              InstitutionalScope.parse("GLOBAL"),
              0,
              UUID.randomUUID());

      assertThatThrownBy(() -> context.getBean(LinkInstitutionalUserService.class).link(command))
          .isInstanceOf(StaffSubjectNotProvisionedException.class);

      try (var connection = context.getBean(DataSource.class).getConnection();
          var statement = connection.createStatement();
          var result =
              statement.executeQuery(
                  "SELECT concat_ws('|', (SELECT count(*) FROM identity_account), (SELECT"
                      + " count(*) FROM identity_person_link), (SELECT count(*) FROM"
                      + " identity_security_event), (SELECT count(*) FROM outbox_event), (SELECT"
                      + " count(*) FROM idempotency_record))")) {
        assertThat(result.next()).isTrue();
        assertThat(result.getString(1)).isEqualTo("1|0|0|0|0");
      }
    }
  }

  @Test
  void unconfiguredOidcWiresAuthenticationThatRejectsEveryTokenAndCountsIt() throws Exception {
    try (PostgreSQLContainer<?> postgres = startPostgres();
        ConfigurableApplicationContext context = startApplication(postgres)) {
      assertThat(context.getBean(IdentityProvider.class))
          .isInstanceOf(UnavailableIdentityProvider.class);
      assertThat(context.getBean(IdentityProviderSessions.class))
          .isInstanceOf(UnavailableIdentityProviderSessions.class);

      assertThatThrownBy(
              () ->
                  context.getBean(AuthenticateCallerService.class).authenticate("synthetic-token"))
          .isInstanceOfSatisfying(
              AuthenticationFailedException.class,
              failure -> assertThat(failure.reason()).isEqualTo(Reason.PROVIDER_UNAVAILABLE));

      assertThat(
              context
                  .getBean(MeterRegistry.class)
                  .get(AuthenticationFailureTelemetry.METER_NAME)
                  .tag("reason", Reason.PROVIDER_UNAVAILABLE.name())
                  .counter()
                  .count())
          .isEqualTo(1);
    }
  }

  @Test
  void configuredOidcAuthenticatesASignedTokenAgainstTheStoredAccount() throws Exception {
    try (var issuer = new LocalIssuer();
        PostgreSQLContainer<?> postgres = startPostgres();
        ConfigurableApplicationContext context =
            startApplication(
                postgres,
                "--IDENTITY_OIDC_ISSUER=" + LocalIssuer.ISSUER,
                "--IDENTITY_OIDC_AUDIENCE=" + LocalIssuer.AUDIENCE,
                "--IDENTITY_OIDC_JWKS_URI=" + issuer.jwksUri(),
                "--IDENTITY_OIDC_ALGORITHMS=RS256,ES256",
                "--IDENTITY_OIDC_CLOCK_SKEW=PT10S",
                "--IDENTITY_OIDC_ALLOW_HTTP_JWKS=true")) {
      assertThat(context.getBean(IdentityProvider.class)).isInstanceOf(OidcIdentityProvider.class);
      var accounts = context.getBean(IdentityAccountRepository.class);
      var id = UUID.randomUUID();
      context
          .getBean(IdentityTransaction.class)
          .required(
              () -> {
                accounts.save(
                    IdentityAccount.restore(
                        id,
                        new OidcIdentity(LocalIssuer.ISSUER, "synthetic-caller"),
                        IdentityChannel.CITIZEN,
                        AccountStatus.ACTIVE,
                        IdentityAccount.INITIAL_VERSION,
                        List.of()),
                    -1);
                return null;
              });
      var token = issuer.sign(LocalIssuer.accessClaims("synthetic-caller", Instant.now()));

      assertThat(context.getBean(AuthenticateCallerService.class).authenticate(token))
          .isEqualTo(new AuthenticatedCaller(id, IdentityChannel.CITIZEN));
    }
  }

  @Test
  void partialOidcSettingsFailStartup() throws Exception {
    try (PostgreSQLContainer<?> postgres = startPostgres()) {
      assertThatThrownBy(
              () -> startApplication(postgres, "--IDENTITY_OIDC_ISSUER=" + LocalIssuer.ISSUER))
          .hasRootCauseInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void databaseOutageFailsReadinessButNotLiveness() throws Exception {
    try (PostgreSQLContainer<?> postgres = startPostgres();
        ConfigurableApplicationContext context = startApplication(postgres)) {
      assertThat(get(context, "/health/ready").statusCode()).isEqualTo(200);

      postgres.stop();

      assertThat(get(context, "/health/ready").statusCode()).isEqualTo(503);
      assertThat(get(context, "/health/live").statusCode()).isEqualTo(200);
    }
  }

  @Test
  void observesOperationsWithTimerAndTracerCorrelatedJsonLog() throws Exception {
    var captured = new ByteArrayOutputStream();
    PrintStream original = System.out;
    try (PostgreSQLContainer<?> postgres = startPostgres()) {
      System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
      String traceId;
      try (ConfigurableApplicationContext context = startApplication(postgres)) {
        assertThat(context.getBean(IdentityOperationTelemetry.class))
            .isInstanceOf(ObservedIdentityOperationTelemetry.class);
        var tracer = context.getBean(Tracer.class);
        var span = tracer.nextSpan().name("synthetic-request").start();
        var actor = UUID.randomUUID();
        try (var scope = tracer.withSpan(span)) {
          traceId = span.context().traceId();
          assertThatThrownBy(() -> context.getBean(MyAdminIdentityService.class).get(actor))
              .isInstanceOf(AuthorizationDeniedException.class);
        } finally {
          span.end();
        }

        var timer =
            context
                .getBean(MeterRegistry.class)
                .get(ObservedIdentityOperationTelemetry.OBSERVATION_NAME)
                .tags(
                    "operation",
                    "MY_ADMIN_IDENTITY",
                    "outcome",
                    "FAILURE",
                    "error_code",
                    "AUTHORIZATION_DENIED")
                .timer();
        assertThat(timer.count()).isEqualTo(1);
        assertThat(context.getBean(AuthenticationFailureTelemetry.class)).isNotNull();
      } finally {
        System.setOut(original);
      }

      assertThat(traceId).matches("[0-9a-f]{32}").isNotEqualTo("0".repeat(32));
      assertThat(captured.toString(StandardCharsets.UTF_8).lines())
          .filteredOn(line -> line.contains("identity operation completed"))
          .singleElement()
          .asString()
          .startsWith("{")
          .contains(
              "\"trace_id\":\"" + traceId + "\"",
              "\"span_id\":",
              "\"operation\":\"MY_ADMIN_IDENTITY\"",
              "\"error_code\":\"AUTHORIZATION_DENIED\"");
    }
  }

  private static PostgreSQLContainer<?> startPostgres() {
    PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    postgres.start();
    return postgres;
  }

  private static ConfigurableApplicationContext startApplication(
      PostgreSQLContainer<?> postgres, String... settings) {
    var arguments =
        Stream.concat(
            Stream.of(
                "--server.port=0",
                "--sumak.identity.grpc.port=0",
                "--IDENTITY_DB_URL=" + postgres.getJdbcUrl(),
                "--IDENTITY_DB_USERNAME=" + postgres.getUsername(),
                "--IDENTITY_DB_PASSWORD=" + postgres.getPassword()),
            Stream.of(settings));
    return SpringApplication.run(
        IdentityServiceApplication.class, arguments.toArray(String[]::new));
  }

  private static HttpResponse<String> get(ConfigurableApplicationContext context, String path)
      throws IOException, InterruptedException {
    String port = context.getEnvironment().getRequiredProperty("local.server.port");
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .timeout(Duration.ofSeconds(15))
            .GET()
            .build();
    return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
  }
}
