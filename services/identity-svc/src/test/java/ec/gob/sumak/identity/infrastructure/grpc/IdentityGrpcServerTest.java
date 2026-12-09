package ec.gob.sumak.identity.infrastructure.grpc;

import static ec.gob.sumak.contracts.auth.v1.InstitutionalRole.INSTITUTIONAL_ROLE_CITIZEN;
import static ec.gob.sumak.contracts.auth.v1.InstitutionalRole.INSTITUTIONAL_ROLE_SUPER_ADMINISTRATOR;
import static ec.gob.sumak.contracts.auth.v1.InstitutionalRole.INSTITUTIONAL_ROLE_UNSPECIFIED;
import static ec.gob.sumak.contracts.auth.v1.InstitutionalRole.INSTITUTIONAL_ROLE_WORKS_AND_FINANCE_ADMINISTRATOR;
import static ec.gob.sumak.contracts.auth.v1.InstitutionalUserStatus.INSTITUTIONAL_USER_STATUS_ACTIVE;
import static ec.gob.sumak.contracts.auth.v1.InstitutionalUserStatus.INSTITUTIONAL_USER_STATUS_PENDING;
import static ec.gob.sumak.contracts.auth.v1.InstitutionalUserStatus.INSTITUTIONAL_USER_STATUS_SUSPENDED;
import static ec.gob.sumak.contracts.auth.v1.InstitutionalUserStatus.INSTITUTIONAL_USER_STATUS_UNSPECIFIED;
import static ec.gob.sumak.identity.application.InstitutionalFakes.NOW;
import static ec.gob.sumak.identity.application.InstitutionalFakes.assignment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Timestamp;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.auth.v1.AssignInstitutionalRolesRequest;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc.IdentityServiceBlockingStub;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersRequest;
import ec.gob.sumak.contracts.auth.v1.LinkInstitutionalUserRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.contracts.auth.v1.RoleAssignment;
import ec.gob.sumak.contracts.auth.v1.SetInstitutionalUserStatusRequest;
import ec.gob.sumak.identity.application.AuthenticateCallerService;
import ec.gob.sumak.identity.application.InstitutionalFakes;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.OidcIdentity;
import io.grpc.Context;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse.ServingStatus;
import io.grpc.health.v1.HealthGrpc;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.MetadataUtils;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/**
 * Contract of the gRPC adapter over a real in-process server and the real application services with
 * in-memory ports. Synthetic data only.
 */
class IdentityGrpcServerTest {
  private static final String ADMIN_TOKEN = "synthetic-admin-token";
  private static final String ISSUER = "https://issuer.example/oidc";
  private static final String SUBJECT = "synthetic-staff-123";

  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private final Map<String, OidcIdentity> tokens = new HashMap<>();
  private final List<String> presented = new ArrayList<>();
  private final ExecutorService serverExecutor = Executors.newSingleThreadExecutor();
  private Runnable duringAuthentication = () -> {};

  private IdentityGrpcServer server;
  private ManagedChannel channel;
  private UUID admin;

  @BeforeEach
  void setUp() {
    admin =
        fakes.accounts.add(
            AccountStatus.ACTIVE, 4, assignment(InstitutionalRole.SUPER_ADMINISTRATOR));
    tokens.put(ADMIN_TOKEN, fakes.accounts.get(admin).oidcIdentity());
    fakes.staffDirectory.provision(ISSUER, SUBJECT, "staff-ref-1");

    var authentication =
        new AuthenticateCallerService(
            token -> {
              presented.add(token);
              duringAuthentication.run();
              var identity = tokens.get(token);
              if (identity == null) {
                throw new AuthenticationFailedException(Reason.INVALID_CREDENTIALS);
              }
              return identity;
            },
            fakes.accounts,
            new IdentityTransaction() {
              @Override
              public <T> T required(Supplier<T> work) {
                return work.get();
              }
            },
            reason -> {});
    var service =
        new IdentityGrpcService(
            authentication,
            fakes.myAdminIdentityService(),
            fakes.listService(),
            fakes.linkService(),
            fakes.assignService(),
            fakes.statusService());
    String name = InProcessServerBuilder.generateName();
    server =
        new IdentityGrpcServer(
            InProcessServerBuilder.forName(name).executor(serverExecutor),
            service,
            Duration.ofMillis(200));
    server.start();
    channel = InProcessChannelBuilder.forName(name).build();
  }

  @AfterEach
  void tearDown() throws InterruptedException {
    channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    server.stop();
    serverExecutor.shutdownNow();
  }

  // Happy paths

  @Test
  void myAdminIdentityReturnsTheCallersRolesActionsScopesAndVersion() {
    var response = admin().myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance());

    assertThat(presented).containsExactly(ADMIN_TOKEN);
    assertThat(response.getAccountRef()).isEqualTo(admin.toString());
    assertThat(response.getVersion()).isEqualTo(4);
    assertThat(response.getScopesList()).containsExactly("GLOBAL");
    assertThat(response.getEffectiveActionsList())
        .containsExactly(
            "identity.users.read",
            "identity.users.link",
            "identity.users.status.write",
            "identity.roles.assign");
    assertThat(response.getRolesList())
        .containsExactly(
            RoleAssignment.newBuilder()
                .setRole(INSTITUTIONAL_ROLE_SUPER_ADMINISTRATOR)
                .setScope("GLOBAL")
                .setValidFrom(timestamp(NOW.getEpochSecond() - 3600, 0))
                .build());
  }

  @Test
  void theActorIsTheOwnerOfTheTokenAndTheSchemeIsCaseInsensitive() {
    UUID other =
        fakes.accounts.add(
            AccountStatus.ACTIVE, 7, assignment(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR));
    tokens.put("synthetic-other-token", fakes.accounts.get(other).oidcIdentity());

    var response =
        withAuthorization("bEaReR synthetic-other-token")
            .myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance());

    assertThat(response.getAccountRef()).isEqualTo(other.toString());
    assertThat(response.getVersion()).isEqualTo(7);
    assertThat(response.getEffectiveActionsList()).isEmpty();
  }

  @Test
  void institutionalUsersMapsFiltersSummariesAndPagination() {
    UUID staff =
        fakes.accounts.add(
            AccountStatus.ACTIVE, 2, assignment(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR));

    var filtered =
        admin()
            .institutionalUsers(
                InstitutionalUsersRequest.newBuilder()
                    .setStatus(INSTITUTIONAL_USER_STATUS_ACTIVE)
                    .setRole(INSTITUTIONAL_ROLE_WORKS_AND_FINANCE_ADMINISTRATOR)
                    .setFirst(10)
                    .build());

    assertThat(filtered.getHasNextPage()).isFalse();
    assertThat(filtered.getEndCursor()).isNotEmpty();
    assertThat(filtered.getUsersList())
        .singleElement()
        .satisfies(
            user -> {
              var identity = fakes.accounts.get(staff).oidcIdentity();
              assertThat(user.getAccountRef()).isEqualTo(staff.toString());
              assertThat(user.getIssuer()).isEqualTo(identity.issuer());
              assertThat(user.getStaffSubject()).isEqualTo(identity.subject());
              assertThat(user.getStatus()).isEqualTo(INSTITUTIONAL_USER_STATUS_ACTIVE);
              assertThat(user.getVersion()).isEqualTo(2);
              assertThat(user.getRolesList())
                  .extracting(RoleAssignment::getRole)
                  .containsExactly(INSTITUTIONAL_ROLE_WORKS_AND_FINANCE_ADMINISTRATOR);
            });

    var first = admin().institutionalUsers(page("", 1));
    var second = admin().institutionalUsers(page(first.getEndCursor(), 1));

    assertThat(first.getHasNextPage()).isTrue();
    assertThat(second.getHasNextPage()).isFalse();
    assertThat(List.of(first.getUsers(0).getAccountRef(), second.getUsers(0).getAccountRef()))
        .containsExactlyInAnyOrder(admin.toString(), staff.toString());
  }

  @Test
  void anEmptyPageHasNoCursor() {
    var response =
        admin()
            .institutionalUsers(
                InstitutionalUsersRequest.newBuilder()
                    .setStatus(INSTITUTIONAL_USER_STATUS_PENDING)
                    .setFirst(10)
                    .build());

    assertThat(response.getUsersList()).isEmpty();
    assertThat(response.getEndCursor()).isEmpty();
    assertThat(response.getHasNextPage()).isFalse();
  }

  @Test
  void linkInstitutionalUserCreatesAPendingAccountForTheActor() {
    var user = admin().linkInstitutionalUser(link(UUID.randomUUID()).build());

    var saved = fakes.accounts.get(UUID.fromString(user.getAccountRef()));
    assertThat(saved.oidcIdentity()).isEqualTo(new OidcIdentity(ISSUER, SUBJECT));
    assertThat(saved.assignments().get(0).grantedByRef()).isEqualTo(admin.toString());
    assertThat(user.getStatus()).isEqualTo(INSTITUTIONAL_USER_STATUS_PENDING);
    assertThat(user.getVersion()).isEqualTo(1);
    assertThat(user.getRolesList())
        .containsExactly(
            RoleAssignment.newBuilder()
                .setRole(INSTITUTIONAL_ROLE_WORKS_AND_FINANCE_ADMINISTRATOR)
                .setScope("WORKS:w-1")
                .setValidFrom(timestamp(NOW.getEpochSecond(), 0))
                .build());
  }

  @Test
  void assignInstitutionalRolesMapsPeriodsWithMicrosecondPrecision() {
    UUID target = fakes.accounts.add(AccountStatus.ACTIVE, 3);
    long from = NOW.getEpochSecond() - 60;
    long until = NOW.getEpochSecond() + 3600;

    var user =
        admin()
            .assignInstitutionalRoles(
                assign(target, 3)
                    .addAssignments(
                        RoleAssignment.newBuilder()
                            .setRole(INSTITUTIONAL_ROLE_WORKS_AND_FINANCE_ADMINISTRATOR)
                            .setScope("GEO:g-1")
                            .setValidFrom(timestamp(from, 123_456_789))
                            .setValidUntil(timestamp(until, 999_999_999)))
                    .addAssignments(
                        RoleAssignment.newBuilder()
                            .setRole(INSTITUTIONAL_ROLE_SUPER_ADMINISTRATOR)
                            .setScope("GLOBAL"))
                    .build());

    assertThat(user.getAccountRef()).isEqualTo(target.toString());
    assertThat(user.getStatus()).isEqualTo(INSTITUTIONAL_USER_STATUS_ACTIVE);
    assertThat(user.getVersion()).isEqualTo(4);
    assertThat(user.getRolesList())
        .containsExactly(
            RoleAssignment.newBuilder()
                .setRole(INSTITUTIONAL_ROLE_WORKS_AND_FINANCE_ADMINISTRATOR)
                .setScope("GEO:g-1")
                .setValidFrom(timestamp(from, 123_456_000))
                .setValidUntil(timestamp(until, 999_999_000))
                .build(),
            RoleAssignment.newBuilder()
                .setRole(INSTITUTIONAL_ROLE_SUPER_ADMINISTRATOR)
                .setScope("GLOBAL")
                .setValidFrom(timestamp(NOW.getEpochSecond(), 0))
                .build());
    assertThat(fakes.accounts.get(target).version()).isEqualTo(4);
  }

  @Test
  void setInstitutionalUserStatusReturnsStatusRolesAndVersion() {
    UUID target =
        fakes.accounts.add(
            AccountStatus.ACTIVE, 2, assignment(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR));

    var user = admin().setInstitutionalUserStatus(suspend(target, 2).build());

    assertThat(user.getAccountRef()).isEqualTo(target.toString());
    assertThat(user.getStatus()).isEqualTo(INSTITUTIONAL_USER_STATUS_SUSPENDED);
    assertThat(user.getVersion()).isEqualTo(3);
    assertThat(user.getRolesList())
        .extracting(RoleAssignment::getRole)
        .containsExactly(INSTITUTIONAL_ROLE_WORKS_AND_FINANCE_ADMINISTRATOR);
    assertThat(fakes.securityEvents)
        .singleElement()
        .satisfies(event -> assertThat(event.reasonCode()).isEqualTo("SYNTHETIC_REASON"));
  }

  // Authentication and authorization

  @ParameterizedTest
  @ValueSource(strings = {"", "Bearer ", "Basic synthetic-admin-token", "synthetic-admin-token"})
  void aMissingTokenIsUnauthenticated(String header) {
    var stub = header.isEmpty() ? anonymous() : withAuthorization(header);

    assertFailure(
        () -> stub.myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance()),
        Code.UNAUTHENTICATED,
        "UNAUTHENTICATED");
    assertThat(presented).isEmpty();
  }

  @Test
  void anInvalidTokenIsUnauthenticatedOnEveryRpcAndChangesNothing() {
    var stub = withAuthorization("Bearer synthetic-forged-token");
    UUID target = fakes.accounts.add(AccountStatus.ACTIVE, 1);

    for (Runnable call : allRpcs(stub, target)) {
      assertFailure(call, Code.UNAUTHENTICATED, "UNAUTHENTICATED");
    }
    assertNothingChanged();
  }

  @ParameterizedTest
  @EnumSource(Reason.class)
  void authenticationReasonsAreNotDisclosed(Reason reason) {
    duringAuthentication =
        () -> {
          throw new AuthenticationFailedException(reason);
        };
    boolean unavailable = reason == Reason.PROVIDER_UNAVAILABLE;

    assertFailure(
        () -> admin().myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance()),
        unavailable ? Code.UNAVAILABLE : Code.UNAUTHENTICATED,
        unavailable ? "AUTHENTICATION_UNAVAILABLE" : "UNAUTHENTICATED");
  }

  @Test
  void aCallerWithoutSuperAdministratorIsDeniedOnEveryAdministrationRpc() {
    UUID caller =
        fakes.accounts.add(
            AccountStatus.ACTIVE, 1, assignment(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR));
    tokens.put("synthetic-staff-token", fakes.accounts.get(caller).oidcIdentity());
    UUID target = fakes.accounts.add(AccountStatus.ACTIVE, 1);
    var calls = allRpcs(withAuthorization("Bearer synthetic-staff-token"), target);

    // The first RPC reads the caller's own identity, which any active staff account may do.
    for (Runnable call : calls.subList(1, calls.size())) {
      assertFailure(call, Code.PERMISSION_DENIED, "AUTHORIZATION_DENIED");
    }
    assertNothingChanged();
  }

  @Test
  void aCitizenCannotReadAnAdminIdentity() {
    UUID citizen = UUID.randomUUID();
    fakes.accounts.put(citizen, IdentityChannel.CITIZEN, AccountStatus.ACTIVE, 1, List.of());
    tokens.put("synthetic-citizen-token", fakes.accounts.get(citizen).oidcIdentity());

    assertFailure(
        () ->
            withAuthorization("Bearer synthetic-citizen-token")
                .myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance()),
        Code.PERMISSION_DENIED,
        "AUTHORIZATION_DENIED");
  }

  // Error mapping

  @Test
  void anUnknownAccountIsNotFound() {
    UUID unknown = UUID.randomUUID();

    assertFailure(
        () -> admin().assignInstitutionalRoles(assign(unknown, 0).build()),
        Code.NOT_FOUND,
        "ACCOUNT_NOT_FOUND",
        unknown.toString());
    assertFailure(
        () -> admin().setInstitutionalUserStatus(suspend(unknown, 0).build()),
        Code.NOT_FOUND,
        "ACCOUNT_NOT_FOUND",
        unknown.toString());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "not-a-uuid", "1-1-1-1-1"})
  void aMalformedUuidIsInvalid(String text) {
    UUID target = fakes.accounts.add(AccountStatus.ACTIVE, 1);

    assertInvalid(() -> admin().linkInstitutionalUser(link(null).setCommandId(text).build()));
    assertInvalid(
        () -> admin().assignInstitutionalRoles(assign(target, 1).setUserId(text).build()));
    assertInvalid(
        () -> admin().assignInstitutionalRoles(assign(target, 1).setCommandId(text).build()));
    assertInvalid(
        () -> admin().setInstitutionalUserStatus(suspend(target, 1).setUserId(text).build()));
    assertInvalid(
        () -> admin().setInstitutionalUserStatus(suspend(target, 1).setCommandId(text).build()));
    assertNothingChanged();
  }

  @Test
  void unspecifiedOrUnknownEnumsAreInvalid() {
    UUID target = fakes.accounts.add(AccountStatus.ACTIVE, 1);
    var id = UUID.randomUUID();

    assertInvalid(
        () ->
            admin()
                .linkInstitutionalUser(
                    link(id).setInitialRole(INSTITUTIONAL_ROLE_UNSPECIFIED).build()));
    assertInvalid(() -> admin().linkInstitutionalUser(link(id).setInitialRoleValue(99).build()));
    assertInvalid(
        () ->
            admin()
                .linkInstitutionalUser(
                    link(id).setInitialRole(INSTITUTIONAL_ROLE_CITIZEN).build()));
    assertInvalid(
        () ->
            admin()
                .assignInstitutionalRoles(
                    assign(target, 1).addAssignments(role("GLOBAL").clearRole()).build()));
    assertInvalid(
        () ->
            admin()
                .setInstitutionalUserStatus(
                    suspend(target, 1).setStatus(INSTITUTIONAL_USER_STATUS_UNSPECIFIED).build()));
    assertInvalid(
        () -> admin().setInstitutionalUserStatus(suspend(target, 1).setStatusValue(99).build()));
    assertInvalid(
        () ->
            admin()
                .institutionalUsers(
                    InstitutionalUsersRequest.newBuilder().setStatusValue(99).setFirst(1).build()));
    assertInvalid(
        () ->
            admin()
                .institutionalUsers(
                    InstitutionalUsersRequest.newBuilder().setRoleValue(99).setFirst(1).build()));
    assertNothingChanged();
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "global", "OTHER:x", "WORKS:", "WORKS: padded"})
  void aBadScopeIsInvalid(String scope) {
    UUID target = fakes.accounts.add(AccountStatus.ACTIVE, 1);

    assertInvalid(
        () -> admin().linkInstitutionalUser(link(UUID.randomUUID()).setScope(scope).build()));
    assertInvalid(
        () ->
            admin()
                .assignInstitutionalRoles(assign(target, 1).addAssignments(role(scope)).build()));
    assertNothingChanged();
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1, 101})
  void aPageSizeOutOfRangeIsInvalid(int first) {
    assertInvalid(() -> admin().institutionalUsers(page("", first)));
  }

  @Test
  void aForeignCursorIsInvalid() {
    assertInvalid(() -> admin().institutionalUsers(page("not-a-cursor", 1)));
  }

  @Test
  void aBadTimestampIsInvalid() {
    UUID target = fakes.accounts.add(AccountStatus.ACTIVE, 1);
    var bad =
        List.of(
            timestamp(253_402_300_800L, 0),
            timestamp(-62_135_596_801L, 0),
            timestamp(Long.MAX_VALUE, 0),
            timestamp(NOW.getEpochSecond(), -1),
            timestamp(NOW.getEpochSecond(), 1_000_000_000));

    for (Timestamp value : bad) {
      assertInvalid(
          () ->
              admin()
                  .assignInstitutionalRoles(
                      assign(target, 1)
                          .addAssignments(role("GLOBAL").setValidFrom(value))
                          .build()));
      assertInvalid(
          () ->
              admin()
                  .assignInstitutionalRoles(
                      assign(target, 1)
                          .addAssignments(role("GLOBAL").setValidUntil(value))
                          .build()));
    }
    // A period that ends before it starts.
    assertInvalid(
        () ->
            admin()
                .assignInstitutionalRoles(
                    assign(target, 1)
                        .addAssignments(
                            role("GLOBAL").setValidUntil(timestamp(NOW.getEpochSecond() - 10, 0)))
                        .build()));
    assertNothingChanged();
  }

  @Test
  void aStaleVersionIsAborted() {
    UUID target = fakes.accounts.add(AccountStatus.ACTIVE, 5);

    assertFailure(
        () -> admin().assignInstitutionalRoles(assign(target, 4).build()),
        Code.ABORTED,
        "VERSION_CONFLICT",
        target.toString());
    assertFailure(
        () -> admin().setInstitutionalUserStatus(suspend(target, 4).build()),
        Code.ABORTED,
        "VERSION_CONFLICT",
        target.toString());
    assertNothingChanged();
  }

  @Test
  void reusingACommandIdWithAnotherRequestIsAFailedPrecondition() {
    UUID target = fakes.accounts.add(AccountStatus.ACTIVE, 1);
    var command = suspend(target, 1);
    var original = admin().setInstitutionalUserStatus(command.build());

    assertThat(admin().setInstitutionalUserStatus(command.build())).isEqualTo(original);
    assertFailure(
        () ->
            admin()
                .setInstitutionalUserStatus(command.setReason("ANOTHER_SYNTHETIC_REASON").build()),
        Code.FAILED_PRECONDITION,
        "IDEMPOTENCY_CONFLICT",
        target.toString(),
        command.getCommandId());
  }

  @Test
  void linkingAnAlreadyLinkedSubjectAlreadyExists() {
    admin().linkInstitutionalUser(link(UUID.randomUUID()).build());

    assertFailure(
        () -> admin().linkInstitutionalUser(link(UUID.randomUUID()).build()),
        Code.ALREADY_EXISTS,
        "IDENTITY_ALREADY_LINKED",
        SUBJECT,
        ISSUER);
  }

  @Test
  void anUnprovisionedSubjectAndAnInvalidTransitionAreFailedPreconditions() {
    fakes.staffDirectory.clear();
    UUID target = fakes.accounts.add(AccountStatus.PENDING, 0);

    assertFailure(
        () -> admin().linkInstitutionalUser(link(UUID.randomUUID()).build()),
        Code.FAILED_PRECONDITION,
        "SUBJECT_NOT_PROVISIONED",
        SUBJECT);
    assertFailure(
        () -> admin().setInstitutionalUserStatus(suspend(target, 0).build()),
        Code.FAILED_PRECONDITION,
        "INVALID_STATE",
        target.toString());
  }

  @Test
  void aSessionTerminationFailureIsUnavailable() {
    fakes.sessions.failing = true;
    UUID target = fakes.accounts.add(AccountStatus.ACTIVE, 1);

    assertFailure(
        () -> admin().setInstitutionalUserStatus(suspend(target, 1).build()),
        Code.UNAVAILABLE,
        "SESSION_TERMINATION_FAILED",
        target.toString());
  }

  @Test
  void anUnexpectedFailureIsInternalAndItsMessageNeitherLeavesNorIsLogged() {
    var secret = "synthetic-secret-" + UUID.randomUUID();
    var logger = (Logger) LoggerFactory.getLogger("identity.grpc");
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      for (RuntimeException failure :
          List.of(
              new RuntimeException(secret),
              new IllegalStateException(secret, new RuntimeException(secret)))) {
        duringAuthentication =
            () -> {
              throw failure;
            };
        assertFailure(
            () -> admin().myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance()),
            Code.INTERNAL,
            "INTERNAL",
            secret);
      }
    } finally {
      logger.detachAppender(appender);
    }
    assertThat(appender.list)
        .hasSize(2)
        .allSatisfy(
            event -> {
              assertThat(event.getFormattedMessage()).isEqualTo("identity grpc call failed");
              assertThat(event.getThrowableProxy()).isNull();
              assertThat(String.valueOf(event.getKeyValuePairs())).doesNotContain(secret);
            });
  }

  // Deadlines

  @Test
  void anExpiredDeadlineIsDeadlineExceeded() {
    assertThatThrownBy(
            () ->
                admin()
                    .withDeadlineAfter(-1, TimeUnit.SECONDS)
                    .myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> assertThat(failure.getStatus().getCode()).isEqualTo(Code.DEADLINE_EXCEEDED));
    assertThat(presented).isEmpty();
  }

  @Test
  void aCommandDoesNotRunWhenTheDeadlineExpiresDuringAuthentication() throws Exception {
    UUID target = fakes.accounts.add(AccountStatus.ACTIVE, 1);
    var authenticated = new CompletableFuture<Boolean>();
    duringAuthentication =
        () -> {
          long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
          while (!Context.current().isCancelled() && System.nanoTime() < giveUp) {
            Thread.onSpinWait();
          }
          authenticated.complete(Context.current().isCancelled());
        };

    assertThatThrownBy(
            () ->
                admin()
                    .withDeadlineAfter(500, TimeUnit.MILLISECONDS)
                    .setInstitutionalUserStatus(suspend(target, 1).build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> assertThat(failure.getStatus().getCode()).isEqualTo(Code.DEADLINE_EXCEEDED));
    assertThat(authenticated.get(10, TimeUnit.SECONDS)).isTrue();
    // The single server thread runs this only after the handler has returned.
    serverExecutor.submit(() -> {}).get(10, TimeUnit.SECONDS);

    assertThat(presented).containsExactly(ADMIN_TOKEN);
    assertNothingChanged();
    assertThat(fakes.receipts.queries).isZero();
    assertThat(fakes.sessions.terminated).isEmpty();
  }

  // Health and lifecycle

  @ParameterizedTest
  @ValueSource(strings = {"", "sumak.auth.v1.IdentityService"})
  void healthReportsServingWithoutAToken(String service) {
    assertThat(health(service)).isEqualTo(ServingStatus.SERVING);
    assertThat(presented).isEmpty();
  }

  @Test
  void stopShutsTheServerDownAndIsRepeatable() {
    assertThat(server.isRunning()).isTrue();

    server.stop();
    server.stop();

    assertThat(server.isRunning()).isFalse();
    assertThatThrownBy(server::port).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> health(""))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> assertThat(failure.getStatus().getCode()).isEqualTo(Code.UNAVAILABLE));
  }

  @Test
  void aRestartedServerReportsServingAgain() {
    server.stop();
    server.start();
    channel.resetConnectBackoff();

    assertThat(health("")).isEqualTo(ServingStatus.SERVING);
    assertThat(health("sumak.auth.v1.IdentityService")).isEqualTo(ServingStatus.SERVING);
  }

  @Test
  void stopForcesACallThatOutlivesTheGracePeriod() throws Exception {
    var entered = new CountDownLatch(1);
    duringAuthentication =
        () -> {
          entered.countDown();
          try {
            new CountDownLatch(1).await();
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
        };
    var pending =
        IdentityServiceGrpc.newFutureStub(channel)
            .withInterceptors(authorization("Bearer " + ADMIN_TOKEN))
            .myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance());
    assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

    server.stop();

    assertThat(server.isRunning()).isFalse();
    assertThatThrownBy(() -> pending.get(5, TimeUnit.SECONDS))
        .hasCauseInstanceOf(StatusRuntimeException.class);
  }

  // Support

  private ServingStatus health(String service) {
    return HealthGrpc.newBlockingStub(channel)
        .withDeadlineAfter(5, TimeUnit.SECONDS)
        .check(HealthCheckRequest.newBuilder().setService(service).build())
        .getStatus();
  }

  private IdentityServiceBlockingStub anonymous() {
    return IdentityServiceGrpc.newBlockingStub(channel);
  }

  private IdentityServiceBlockingStub admin() {
    return withAuthorization("Bearer " + ADMIN_TOKEN);
  }

  private IdentityServiceBlockingStub withAuthorization(String header) {
    return anonymous().withInterceptors(authorization(header));
  }

  private static io.grpc.ClientInterceptor authorization(String header) {
    var metadata = new Metadata();
    metadata.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), header);
    return MetadataUtils.newAttachHeadersInterceptor(metadata);
  }

  /** The five RPCs with valid requests; MyAdminIdentity comes first. */
  private List<Runnable> allRpcs(IdentityServiceBlockingStub stub, UUID target) {
    return List.of(
        () -> stub.myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance()),
        () -> stub.institutionalUsers(page("", 10)),
        () -> stub.linkInstitutionalUser(link(UUID.randomUUID()).build()),
        () -> stub.assignInstitutionalRoles(assign(target, 1).build()),
        () -> stub.setInstitutionalUserStatus(suspend(target, 1).build()));
  }

  private void assertNothingChanged() {
    assertThat(fakes.accounts.expectedVersions).isEmpty();
    assertThat(fakes.events).isEmpty();
    assertThat(fakes.securityEvents).isEmpty();
    assertThat(fakes.receipts.results).isEmpty();
  }

  private static void assertInvalid(Runnable call) {
    assertFailure(call, Code.INVALID_ARGUMENT, "INVALID_REQUEST");
  }

  /** Only the fixed reason may leave the service, in the status and in the trailers. */
  private static void assertFailure(Runnable call, Code code, String reason, String... secrets) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> {
              assertThat(failure.getStatus().getCode()).isEqualTo(code);
              assertThat(failure.getStatus().getDescription()).isEqualTo(reason);
              assertThat(failure.getTrailers().keys()).containsExactly("grpc-status-details-bin");
              var status = StatusProto.fromThrowable(failure);
              assertThat(status.getMessage()).isEqualTo(reason);
              assertThat(status.getDetailsList()).hasSize(1);
              assertThat(errorInfo(status))
                  .isEqualTo(
                      ErrorInfo.newBuilder().setDomain("identity.sumak").setReason(reason).build());
              if (secrets.length > 0) {
                assertThat(status.toByteString().toStringUtf8()).doesNotContain(secrets);
              }
            });
  }

  private static ErrorInfo errorInfo(com.google.rpc.Status status) {
    try {
      return status.getDetails(0).unpack(ErrorInfo.class);
    } catch (InvalidProtocolBufferException malformed) {
      throw new AssertionError(malformed);
    }
  }

  private static InstitutionalUsersRequest page(String cursor, int first) {
    return InstitutionalUsersRequest.newBuilder().setCursor(cursor).setFirst(first).build();
  }

  private static LinkInstitutionalUserRequest.Builder link(UUID commandId) {
    return LinkInstitutionalUserRequest.newBuilder()
        .setIssuer(ISSUER)
        .setStaffSubject(SUBJECT)
        .setInitialRole(INSTITUTIONAL_ROLE_WORKS_AND_FINANCE_ADMINISTRATOR)
        .setScope("WORKS:w-1")
        .setCommandId(String.valueOf(commandId));
  }

  private static AssignInstitutionalRolesRequest.Builder assign(UUID target, long version) {
    return AssignInstitutionalRolesRequest.newBuilder()
        .setUserId(target.toString())
        .setExpectedVersion(version)
        .setCommandId(UUID.randomUUID().toString());
  }

  private static SetInstitutionalUserStatusRequest.Builder suspend(UUID target, long version) {
    return SetInstitutionalUserStatusRequest.newBuilder()
        .setUserId(target.toString())
        .setStatus(INSTITUTIONAL_USER_STATUS_SUSPENDED)
        .setReason("SYNTHETIC_REASON")
        .setExpectedVersion(version)
        .setCommandId(UUID.randomUUID().toString());
  }

  private static RoleAssignment.Builder role(String scope) {
    return RoleAssignment.newBuilder()
        .setRole(INSTITUTIONAL_ROLE_SUPER_ADMINISTRATOR)
        .setScope(scope);
  }

  private static Timestamp timestamp(long seconds, int nanos) {
    return Timestamp.newBuilder().setSeconds(seconds).setNanos(nanos).build();
  }
}
