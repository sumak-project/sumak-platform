package ec.gob.sumak.bffadmin.support;

import ec.gob.sumak.contracts.incident.v1.GetIncidentRequest;
import ec.gob.sumak.contracts.incident.v1.GetIncidentResponse;
import ec.gob.sumak.contracts.incident.v1.IncidentServiceGrpc;
import ec.gob.sumak.contracts.incident.v1.MyIncidentsRequest;
import ec.gob.sumak.contracts.incident.v1.MyIncidentsResponse;
import ec.gob.sumak.contracts.incident.v1.ReportIncidentRequest;
import ec.gob.sumak.contracts.incident.v1.ReportIncidentResponse;
import io.grpc.stub.StreamObserver;

/** Loopback stand-in for incident-svc. */
public final class FakeIncidentServer extends FakeGrpcServer {
  public FakeIncidentServer() {
    start(new Service());
  }

  private final class Service extends IncidentServiceGrpc.IncidentServiceImplBase {
    @Override
    public void reportIncident(
        ReportIncidentRequest request, StreamObserver<ReportIncidentResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void getIncident(
        GetIncidentRequest request, StreamObserver<GetIncidentResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void myIncidents(
        MyIncidentsRequest request, StreamObserver<MyIncidentsResponse> observer) {
      answer(request, observer);
    }
  }
}
