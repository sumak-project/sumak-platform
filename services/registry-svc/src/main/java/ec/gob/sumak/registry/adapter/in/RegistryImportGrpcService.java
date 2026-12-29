package ec.gob.sumak.registry.adapter.in;

import ec.gob.sumak.contracts.registry.v1.RegistryImportGrpc;
import ec.gob.sumak.contracts.registry.v1.RequestRegistryImportRequest;
import ec.gob.sumak.contracts.registry.v1.RequestRegistryImportResponse;
import ec.gob.sumak.registry.adapter.RegistryTelemetry;
import ec.gob.sumak.registry.application.RequestRegistryImportCommand;
import ec.gob.sumak.registry.application.RequestRegistryImportService;
import ec.gob.sumak.support.GrpcCalls;
import io.grpc.stub.StreamObserver;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.registry.v1.RegistryImport}. The caller is authenticated by the
 * import credential interceptor. Only identifiers are handled: the media reference and the digest
 * are handed to the use case and never logged.
 */
public final class RegistryImportGrpcService extends RegistryImportGrpc.RegistryImportImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(RegistryImportGrpcService.class);
  private static final String SERVICE = "sumak.registry.v1.RegistryImport";

  private final RequestRegistryImportService imports;
  private final GrpcCalls calls;

  public RegistryImportGrpcService(
      RequestRegistryImportService imports, RegistryTelemetry telemetry) {
    this.imports = imports;
    this.calls = new GrpcCalls(LOG, SERVICE, telemetry, GrpcErrorMapper::toStatus);
  }

  @Override
  public void requestRegistryImport(
      RequestRegistryImportRequest request, StreamObserver<RequestRegistryImportResponse> out) {
    calls.handle(
        "RequestRegistryImport",
        out,
        () -> {
          var receipt =
              imports.request(
                  new RequestRegistryImportCommand(
                      uuid(request.getCommandId(), "command_id"),
                      uuid(request.getMediaRef(), "media_ref"),
                      request.getDigest()));
          return RequestRegistryImportResponse.newBuilder()
              .setBatchId(receipt.batchId().toString())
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
