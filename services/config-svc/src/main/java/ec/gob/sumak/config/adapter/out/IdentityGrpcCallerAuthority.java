package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.port.Caller;
import ec.gob.sumak.config.application.port.CallerAuthority;
import ec.gob.sumak.config.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.config.application.port.CallerRejectedException;
import ec.gob.sumak.config.application.port.CallerRejectedException.Reason;
import ec.gob.sumak.config.application.port.InstitutionalRole;
import ec.gob.sumak.config.application.port.RoleGrant;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.contracts.auth.v1.RoleAssignment;
import ec.gob.sumak.logging.CorrelationId;
import io.grpc.Channel;
import io.grpc.Metadata;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Asks {@code sumak.auth.v1.IdentityService/MyAdminIdentity} with the caller's own token, so
 * Identity validates it and answers only for its subject. Nothing is cached. The call ends at the
 * earlier of the configured timeout and the deadline of the inbound call.
 */
final class IdentityGrpcCallerAuthority implements CallerAuthority {
  private static final Logger LOG = LoggerFactory.getLogger(IdentityGrpcCallerAuthority.class);
  private static final Metadata.Key<String> CORRELATION =
      Metadata.Key.of(CorrelationId.HEADER, Metadata.ASCII_STRING_MARSHALLER);
  private static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
  private static final String ROLE_PREFIX = "INSTITUTIONAL_ROLE_";

  private final Channel channel;
  private final Duration timeout;

  IdentityGrpcCallerAuthority(Channel channel, Duration timeout) {
    this.channel = Objects.requireNonNull(channel, "channel");
    this.timeout = Objects.requireNonNull(timeout, "timeout");
    if (timeout.isZero() || timeout.isNegative()) {
      throw new IllegalArgumentException("timeout must be positive");
    }
  }

  @Override
  public Caller authenticate(String accessToken) {
    var headers = new Metadata();
    headers.put(AUTHORIZATION, "Bearer " + accessToken);
    var correlationId = CorrelationId.current();
    if (correlationId != null) {
      headers.put(CORRELATION, correlationId);
    }
    // The cause is dropped on purpose: remote details must not reach our callers or logs.
    try {
      var identity =
          IdentityServiceGrpc.newBlockingStub(channel)
              .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
              .withDeadlineAfter(timeout.toMillis(), TimeUnit.MILLISECONDS)
              .myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance());
      return new Caller(
          accountRef(identity.getAccountRef()),
          identity.getRolesList().stream().flatMap(IdentityGrpcCallerAuthority::grant).toList());
    } catch (StatusRuntimeException failure) {
      var code = failure.getStatus().getCode();
      switch (code) {
        case UNAUTHENTICATED, PERMISSION_DENIED ->
            LOG.atWarn()
                .addKeyValue("operation", "identity_my_admin_identity")
                .addKeyValue("error_code", code.name())
                .log("Identity rejected the caller token");
        default ->
            LOG.atError()
                .addKeyValue("operation", "identity_my_admin_identity")
                .addKeyValue("error_code", "IDENTITY_UNAVAILABLE")
                .log("Identity call failed with status {}", code);
      }
      throw switch (code) {
        case UNAUTHENTICATED -> new CallerRejectedException(Reason.UNAUTHENTICATED);
        case PERMISSION_DENIED -> new CallerRejectedException(Reason.PERMISSION_DENIED);
        default -> new CallerAuthorityUnavailableException();
      };
    }
  }

  /** Without a usable account there is no one to record as responsible. */
  private static UUID accountRef(String value) {
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException malformed) {
      throw new CallerAuthorityUnavailableException();
    }
  }

  /** Citizen, unknown or unscoped assignments grant nothing here. */
  private static Stream<RoleGrant> grant(RoleAssignment assignment) {
    if (assignment.getScope().isBlank()) {
      return Stream.empty();
    }
    return Stream.of(InstitutionalRole.values())
        .filter(role -> (ROLE_PREFIX + role.name()).equals(assignment.getRole().name()))
        .map(role -> new RoleGrant(role, assignment.getScope()));
  }
}
