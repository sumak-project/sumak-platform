package ec.gob.sumak.identity.infrastructure.grpc;

import ec.gob.sumak.contracts.auth.v1.CitizenRegistrationServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.RegisterCitizenRequest;
import ec.gob.sumak.contracts.auth.v1.RegisterCitizenResponse;
import ec.gob.sumak.identity.application.CitizenRegistration;
import ec.gob.sumak.identity.application.RegisterCitizenService;
import ec.gob.sumak.observability.SumakObservability;
import io.grpc.ServerInterceptors;
import io.grpc.ServerServiceDefinition;
import io.grpc.stub.StreamObserver;
import java.util.UUID;
import org.slf4j.LoggerFactory;

/** Synthetic registration has a separate anonymous endpoint and per-instance budget. */
public final class CitizenRegistrationGrpcService
    extends CitizenRegistrationServiceGrpc.CitizenRegistrationServiceImplBase {
  private static final org.slf4j.Logger LOG =
      LoggerFactory.getLogger(CitizenRegistrationGrpcService.class);
  private final RegisterCitizenService registration;
  private long windowStart = System.nanoTime();
  private int attempts;

  public CitizenRegistrationGrpcService(RegisterCitizenService registration) {
    this.registration = registration;
  }

  public ServerServiceDefinition traced(SumakObservability observability) {
    return ServerInterceptors.intercept(
        this, new TracingInterceptor(observability), new CorrelationIdInterceptor());
  }

  private synchronized boolean permit() {
    long now = System.nanoTime();
    if (now - windowStart >= 60_000_000_000L) {
      windowStart = now;
      attempts = 0;
    }
    if (attempts >= 20) return false;
    attempts++;
    return true;
  }

  @Override
  public void registerCitizen(
      RegisterCitizenRequest request, StreamObserver<RegisterCitizenResponse> observer) {
    boolean created = false;
    try {
      created =
          permit()
              && registration.register(
                  new CitizenRegistration(
                      UUID.fromString(request.getCommandId()).toString(),
                      request.getCedula(),
                      request.getFirstNames(),
                      request.getLastNames(),
                      request.getEmail(),
                      request.getPassword()));
    } catch (IllegalArgumentException invalid) {
      LOG.debug("Invalid registration input");
    } catch (RuntimeException failure) {
      LOG.error("Citizen registration unavailable");
    }
    if (created) LOG.info("Citizen registration completed");
    else LOG.warn("Citizen registration refused");
    observer.onNext(RegisterCitizenResponse.newBuilder().setRegistered(created).build());
    observer.onCompleted();
  }
}
