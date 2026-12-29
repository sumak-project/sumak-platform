package ec.gob.sumak.registry.adapter.in;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.registry.v1.CheckEligibilityRequest;
import ec.gob.sumak.contracts.registry.v1.CheckEligibilityResponse;
import ec.gob.sumak.contracts.registry.v1.RegistryEligibilityGrpc;
import ec.gob.sumak.registry.adapter.RegistryTelemetry;
import ec.gob.sumak.registry.application.CheckEligibilityCommand;
import ec.gob.sumak.registry.application.CheckEligibilityService;
import ec.gob.sumak.registry.domain.Purpose;
import ec.gob.sumak.support.GrpcCalls;
import io.grpc.stub.StreamObserver;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.registry.v1.RegistryEligibility}. The caller is authenticated by
 * the credential interceptor. The document in the request is only handed to the use case; it is
 * never logged, traced or echoed.
 */
public final class RegistryEligibilityGrpcService
    extends RegistryEligibilityGrpc.RegistryEligibilityImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(RegistryEligibilityGrpcService.class);
  private static final String SERVICE = "sumak.registry.v1.RegistryEligibility";

  private final CheckEligibilityService eligibility;
  private final GrpcCalls calls;

  public RegistryEligibilityGrpcService(
      CheckEligibilityService eligibility, RegistryTelemetry telemetry) {
    this.eligibility = eligibility;
    this.calls = new GrpcCalls(LOG, SERVICE, telemetry, GrpcErrorMapper::toStatus);
  }

  @Override
  public void checkEligibility(
      CheckEligibilityRequest request, StreamObserver<CheckEligibilityResponse> observer) {
    calls.handle(
        "CheckEligibility",
        observer,
        () -> {
          var result =
              eligibility.check(
                  new CheckEligibilityCommand(
                      request.getDocument(),
                      purpose(request.getPurpose()),
                      uuid(request.getRuleRef(), "rule_ref"),
                      request.getProofRef(),
                      uuid(request.getRequestKey(), "request_key")));
          var response =
              CheckEligibilityResponse.newBuilder().setDecision(result.decision().name());
          result.validationRef().ifPresent(ref -> response.setValidationRef(ref.toString()));
          result
              .expiresAt()
              .ifPresent(
                  at ->
                      response.setExpiresAt(
                          Timestamp.newBuilder()
                              .setSeconds(at.getEpochSecond())
                              .setNanos(at.getNano())));
          return response.build();
        });
  }

  private static Purpose purpose(String value) {
    try {
      return Purpose.valueOf(value);
    } catch (IllegalArgumentException unknown) {
      throw new IllegalArgumentException("purpose is not known", unknown);
    }
  }

  private static UUID uuid(String value, String field) {
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException(field + " is not a UUID", invalid);
    }
  }
}
