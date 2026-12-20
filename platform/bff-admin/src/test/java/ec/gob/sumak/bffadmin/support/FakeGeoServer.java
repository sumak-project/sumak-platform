package ec.gob.sumak.bffadmin.support;

import ec.gob.sumak.contracts.geo.v1.GeoServiceGrpc;
import ec.gob.sumak.contracts.geo.v1.ListParishesRequest;
import ec.gob.sumak.contracts.geo.v1.ListParishesResponse;
import io.grpc.stub.StreamObserver;

/** Loopback stand-in for geo-svc. */
public final class FakeGeoServer extends FakeGrpcServer {
  public FakeGeoServer() {
    start(new Service());
  }

  private final class Service extends GeoServiceGrpc.GeoServiceImplBase {
    @Override
    public void listParishes(
        ListParishesRequest request, StreamObserver<ListParishesResponse> observer) {
      answer(request, observer);
    }
  }
}
