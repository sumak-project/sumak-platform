package ec.gob.sumak.voteeligibility.adapter.out;

import com.google.protobuf.ByteString;
import com.google.protobuf.Timestamp;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.ballot.v1.BallotOption;
import ec.gob.sumak.contracts.ballot.v1.InstallBallotSnapshotRequest;
import ec.gob.sumak.contracts.ballot.v1.RequestContext;
import ec.gob.sumak.contracts.ballot.v1.VoteBallotGrpc;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.voteeligibility.application.port.BallotInstallRequest;
import ec.gob.sumak.voteeligibility.application.port.BallotRejectedException;
import ec.gob.sumak.voteeligibility.application.port.BallotSnapshotInstaller;
import ec.gob.sumak.voteeligibility.application.port.BallotUnavailableException;
import io.grpc.Channel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.MetadataUtils;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client of {@code sumak.ballot.v1.VoteBallot/InstallBallotSnapshot} with the dedicated service
 * credential (ADR-0008, ADR-0013). It sends process-level data only: no citizen identity, subject
 * or IP. Only the correlation id is forwarded; no trace context, because the urna must not
 * correlate a trace id. The token is never logged. A refusal of the urna ({@code INVALID_ARGUMENT},
 * {@code FAILED_PRECONDITION}) becomes a {@link BallotRejectedException} with the urna's fixed
 * reason code; any other failure is {@link BallotUnavailableException} (the remote cause is
 * dropped). The caller wraps this adapter in the resilience decorator.
 */
final class GrpcBallotSnapshotInstaller implements BallotSnapshotInstaller {
  private static final Logger LOG = LoggerFactory.getLogger(GrpcBallotSnapshotInstaller.class);
  private static final String OPERATION = "ballot_install_snapshot";
  private static final Pattern REASON = Pattern.compile("[A-Z][A-Z0-9_]{0,39}");
  private static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
  private static final Metadata.Key<String> CORRELATION =
      Metadata.Key.of(CorrelationId.HEADER, Metadata.ASCII_STRING_MARSHALLER);

  private final Channel channel;
  private final String serviceToken;
  private final Duration timeout;

  GrpcBallotSnapshotInstaller(Channel channel, String serviceToken, Duration timeout) {
    this.channel = Objects.requireNonNull(channel, "channel");
    this.serviceToken = Objects.requireNonNull(serviceToken, "serviceToken");
    this.timeout = Objects.requireNonNull(timeout, "timeout");
    if (timeout.isZero() || timeout.isNegative()) {
      throw new IllegalArgumentException("timeout must be positive");
    }
  }

  @Override
  public void install(BallotInstallRequest request) {
    var headers = new Metadata();
    headers.put(AUTHORIZATION, "Bearer " + serviceToken);
    var correlationId = CorrelationId.current();
    if (correlationId != null) {
      headers.put(CORRELATION, correlationId);
    }
    try {
      var response =
          VoteBallotGrpc.newBlockingStub(channel)
              .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
              .withDeadlineAfter(timeout.toMillis(), TimeUnit.MILLISECONDS)
              .installBallotSnapshot(message(request, correlationId));
      if (!response.getAccepted()) {
        LOG.atWarn()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", "NOT_ACCEPTED")
            .log("Ballot did not accept the snapshot of vote process {}", request.processRef());
        throw new BallotRejectedException("NOT_ACCEPTED");
      }
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .log(
              "Ballot accepted the snapshot of vote process {} in state {}",
              request.processRef(),
              response.getState());
    } catch (StatusRuntimeException failure) {
      throw translate(failure, request);
    }
  }

  private static InstallBallotSnapshotRequest message(
      BallotInstallRequest request, String correlationId) {
    var builder =
        InstallBallotSnapshotRequest.newBuilder()
            .setCommandId(request.commandId().toString())
            .setProcessRef(request.processRef().toString())
            .setSignedSnapshot(ByteString.copyFrom(request.snapshot().signedSnapshot()))
            .setSnapshotHash(request.snapshot().snapshotHash())
            .setPublicKey(ByteString.copyFrom(request.snapshot().publicKey()))
            .setOpensAt(timestamp(request.opensAt()))
            .setClosesAt(timestamp(request.closesAt()))
            .setProtocolVersion(request.protocolVersion())
            .setRuleVersion(request.ruleVersion());
    if (correlationId != null) {
      builder.setContext(RequestContext.newBuilder().setRequestId(correlationId));
    }
    for (var option : request.options()) {
      var ballotOption = BallotOption.newBuilder().setOptionRef(option.optionRef().toString());
      if (option.territoryRef() != null) {
        ballotOption.setTerritoryRef(option.territoryRef().toString());
      }
      builder.addOptions(ballotOption);
    }
    return builder.build();
  }

  private static Timestamp timestamp(Instant instant) {
    return Timestamp.newBuilder()
        .setSeconds(instant.getEpochSecond())
        .setNanos(instant.getNano())
        .build();
  }

  /** The remote cause is dropped on purpose: remote details must not reach callers or logs. */
  private static RuntimeException translate(
      StatusRuntimeException failure, BallotInstallRequest request) {
    var code = failure.getStatus().getCode();
    if (code == Status.Code.INVALID_ARGUMENT || code == Status.Code.FAILED_PRECONDITION) {
      var reason = reason(failure, code);
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", reason)
          .log("Ballot rejected the snapshot of vote process {}", request.processRef());
      return new BallotRejectedException(reason);
    }
    LOG.atError()
        .addKeyValue("operation", OPERATION)
        .addKeyValue("error_code", "BALLOT_UNAVAILABLE")
        .log("Ballot call failed with status {}", code);
    return new BallotUnavailableException();
  }

  private static String reason(StatusRuntimeException failure, Status.Code code) {
    var status = StatusProto.fromThrowable(failure);
    if (status != null) {
      for (var detail : status.getDetailsList()) {
        if (detail.is(ErrorInfo.class)) {
          try {
            var reason = detail.unpack(ErrorInfo.class).getReason();
            if (REASON.matcher(reason).matches()) {
              return reason;
            }
          } catch (com.google.protobuf.InvalidProtocolBufferException malformed) {
            break;
          }
        }
      }
    }
    return code == Status.Code.INVALID_ARGUMENT ? "INVALID_REQUEST" : "REJECTED";
  }
}
