package ec.gob.sumak.votetally.adapter.in;

import ec.gob.sumak.contracts.votetally.v1.RegisterTallyRunRequest;
import ec.gob.sumak.contracts.votetally.v1.RegisterTallyRunResponse;
import ec.gob.sumak.contracts.votetally.v1.VoteTallyGrpc;
import ec.gob.sumak.support.GrpcCalls;
import ec.gob.sumak.votetally.adapter.VoteTallyTelemetry;
import ec.gob.sumak.votetally.application.RegisterTallyRunCommand;
import ec.gob.sumak.votetally.application.RegisterTallyRunService;
import io.grpc.stub.StreamObserver;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.votetally.v1.VoteTally}. The caller is authenticated by the
 * credential interceptor. Only identifiers and hashes are handled; the input hash is never logged.
 */
public final class VoteTallyGrpcService extends VoteTallyGrpc.VoteTallyImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(VoteTallyGrpcService.class);
  private static final String SERVICE = "sumak.votetally.v1.VoteTally";

  private final RegisterTallyRunService registration;
  private final GrpcCalls calls;

  public VoteTallyGrpcService(RegisterTallyRunService registration, VoteTallyTelemetry telemetry) {
    this.registration = registration;
    this.calls = new GrpcCalls(LOG, SERVICE, telemetry, GrpcErrorMapper::toStatus);
  }

  @Override
  public void registerTallyRun(
      RegisterTallyRunRequest request, StreamObserver<RegisterTallyRunResponse> out) {
    calls.handle(
        "RegisterTallyRun",
        out,
        () -> {
          var receipt =
              registration.register(
                  new RegisterTallyRunCommand(
                      uuid(request.getCommandId(), "command_id"),
                      uuid(request.getProcessRef(), "process_ref"),
                      request.getSealVersion(),
                      request.getInputSetHash(),
                      request.getAlgorithmVersion()));
          return RegisterTallyRunResponse.newBuilder()
              .setTallyRunId(receipt.tallyRunId().toString())
              .setStatus(receipt.status().name())
              .build();
        });
  }

  private static UUID uuid(String value, String field) {
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException(field + " is not a UUID", invalid);
    }
  }
}
