package ec.gob.sumak.ballot.adapter.in;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.ballot.application.InstallBallotSnapshotCommand;
import ec.gob.sumak.ballot.application.InstallBallotSnapshotService;
import ec.gob.sumak.ballot.domain.BallotOptionSnapshot;
import ec.gob.sumak.contracts.ballot.v1.InstallBallotSnapshotRequest;
import ec.gob.sumak.contracts.ballot.v1.InstallBallotSnapshotResponse;
import ec.gob.sumak.contracts.ballot.v1.VoteBallotGrpc;
import ec.gob.sumak.logging.CorrelationId;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.ballot.v1.VoteBallot}. The caller is authenticated by the
 * credential interceptor. Keys, signatures and hashes are handed to the use case and never logged;
 * only the correlation id is propagated (no trace context, ADR-0008).
 */
public final class BallotGrpcService extends VoteBallotGrpc.VoteBallotImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(BallotGrpcService.class);
  private static final String OPERATION = "InstallBallotSnapshot";

  private final InstallBallotSnapshotService install;

  public BallotGrpcService(InstallBallotSnapshotService install) {
    this.install = install;
  }

  @Override
  public void installBallotSnapshot(
      InstallBallotSnapshotRequest request, StreamObserver<InstallBallotSnapshotResponse> out) {
    try (var scope = CorrelationId.open(BallotCredentialInterceptor.INBOUND_CORRELATION_ID.get())) {
      long started = System.nanoTime();
      LOG.atDebug().addKeyValue("operation", OPERATION).log("gRPC call started");
      try {
        var receipt = install.install(toCommand(request));
        var response =
            InstallBallotSnapshotResponse.newBuilder()
                .setAccepted(receipt.accepted())
                .setSnapshotHash(receipt.snapshotHash())
                .setState(receipt.state().name())
                .build();
        LOG.atInfo()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("duration_ms", millisSince(started))
            .log("gRPC call completed");
        out.onNext(response);
        out.onCompleted();
      } catch (RuntimeException failure) {
        var status = GrpcErrorMapper.toStatus(failure);
        var code = status.getStatus().getCode();
        if (code == Status.Code.INTERNAL || code == Status.Code.UNAVAILABLE) {
          LOG.atError()
              .addKeyValue("operation", OPERATION)
              .addKeyValue("error_code", code.name())
              .addKeyValue("duration_ms", millisSince(started))
              .log("gRPC call failed: {}", failure.getClass().getName());
        } else {
          LOG.atWarn()
              .addKeyValue("operation", OPERATION)
              .addKeyValue("error_code", code.name())
              .addKeyValue("duration_ms", millisSince(started))
              .log("gRPC call rejected");
        }
        out.onError(status);
      }
    }
  }

  private static InstallBallotSnapshotCommand toCommand(InstallBallotSnapshotRequest request) {
    if (!request.hasOpensAt() || !request.hasClosesAt()) {
      throw new IllegalArgumentException("opens_at and closes_at are required");
    }
    return new InstallBallotSnapshotCommand(
        uuid(request.getCommandId(), "command_id"),
        uuid(request.getProcessRef(), "process_ref"),
        request.getRuleVersion(),
        request.getProtocolVersion(),
        request.getPublicKey().toByteArray(),
        request.getSnapshotHash(),
        request.getSignedSnapshot().toByteArray(),
        instant(request.getOpensAt()),
        instant(request.getClosesAt()),
        request.getOptionsList().stream()
            .map(
                option ->
                    new BallotOptionSnapshot(
                        uuid(option.getOptionRef(), "option_ref"),
                        option.getTerritoryRef().isEmpty()
                            ? null
                            : uuid(option.getTerritoryRef(), "territory_ref")))
            .toList());
  }

  private static Instant instant(Timestamp timestamp) {
    return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
  }

  private static UUID uuid(String value, String field) {
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException(field + " is not a UUID", invalid);
    }
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
