package ec.gob.sumak.bffadmin.support;

import ec.gob.sumak.contracts.config.v1.AgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.AgeThresholdsResponse;
import ec.gob.sumak.contracts.config.v1.ConfigServiceGrpc;
import ec.gob.sumak.contracts.config.v1.ConfigurationRequest;
import ec.gob.sumak.contracts.config.v1.ConfigurationResponse;
import ec.gob.sumak.contracts.config.v1.FeatureAvailabilityRequest;
import ec.gob.sumak.contracts.config.v1.FeatureAvailabilityResponse;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsResponse;
import io.grpc.stub.StreamObserver;

/** Loopback stand-in for config-svc. */
public final class FakeConfigServer extends FakeGrpcServer {
  public FakeConfigServer() {
    start(new Service());
  }

  private final class Service extends ConfigServiceGrpc.ConfigServiceImplBase {
    @Override
    public void configuration(
        ConfigurationRequest request, StreamObserver<ConfigurationResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void ageThresholds(
        AgeThresholdsRequest request, StreamObserver<AgeThresholdsResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void updateAgeThresholds(
        UpdateAgeThresholdsRequest request, StreamObserver<UpdateAgeThresholdsResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void featureAvailability(
        FeatureAvailabilityRequest request, StreamObserver<FeatureAvailabilityResponse> observer) {
      answer(request, observer);
    }
  }
}
