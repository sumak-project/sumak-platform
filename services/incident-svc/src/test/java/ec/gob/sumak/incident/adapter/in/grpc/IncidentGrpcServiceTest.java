package ec.gob.sumak.incident.adapter.in.grpc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ec.gob.sumak.contracts.incident.v1.GeoPoint;
import ec.gob.sumak.contracts.incident.v1.GetIncidentRequest;
import ec.gob.sumak.contracts.incident.v1.IncidentServiceGrpc;
import ec.gob.sumak.contracts.incident.v1.IncidentStatus;
import ec.gob.sumak.contracts.incident.v1.MyIncidentsRequest;
import ec.gob.sumak.contracts.incident.v1.ReportIncidentRequest;
import ec.gob.sumak.incident.adapter.IncidentTelemetry;
import ec.gob.sumak.incident.application.InMemoryIncidents;
import ec.gob.sumak.incident.application.IncidentQueryService;
import ec.gob.sumak.incident.application.ReportIncidentService;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.MetadataUtils;
import java.io.IOException;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Contract and security behaviour of sumak.incident.v1.IncidentService. */
class IncidentGrpcServiceTest {
  private static final String TOKEN = "synthetic-service-token";
  private static final double LATITUDE = -0.253187;

  private final InMemoryIncidents store = new InMemoryIncidents();
  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final String account = UUID.randomUUID().toString();
  private io.grpc.Server server;
  private ManagedChannel channel;

  @BeforeEach
  void start() throws IOException {
    var service =
        new IncidentGrpcService(
            new ReportIncidentService(store, store, store, store, Clock.systemUTC()),
            new IncidentQueryService(store),
            IncidentTelemetry.noop());
    var name = InProcessServerBuilder.generateName();
    server =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(
                ServerInterceptors.intercept(service, new ServiceCredentialInterceptor(TOKEN)))
            .build()
            .start();
    channel = InProcessChannelBuilder.forName(name).directExecutor().build();
    var root = (Logger) LoggerFactory.getLogger("ec.gob.sumak");
    root.setLevel(Level.DEBUG);
    logs.start();
    root.addAppender(logs);
  }

  @AfterEach
  void stop() {
    ((Logger) LoggerFactory.getLogger("ec.gob.sumak")).detachAppender(logs);
    channel.shutdownNow();
    server.shutdownNow();
  }

  private IncidentServiceGrpc.IncidentServiceBlockingStub client(String token) {
    var headers = new Metadata();
    headers.put(ServiceCredentialInterceptor.AUTHORIZATION, "Bearer " + token);
    return IncidentServiceGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
  }

  private ReportIncidentRequest.Builder report() {
    return ReportIncidentRequest.newBuilder()
        .setAccountRef(account)
        .setCategory("ROAD")
        .setSummary("synthetic summary")
        .setDescription("synthetic description")
        .setLocation(
            GeoPoint.newBuilder()
                .setLatitude(LATITUDE)
                .setLongitude(-79.175421)
                .setAccuracyMeters(5))
        .setClientOperationId(UUID.randomUUID().toString())
        .setCommandId(UUID.randomUUID().toString());
  }

  private static Status.Code code(Throwable failure) {
    return ((StatusRuntimeException) failure).getStatus().getCode();
  }

  @Test
  void reportThenReadAndList() {
    var accepted = client(TOKEN).reportIncident(report().build());
    assertThat(accepted.getStatus()).isEqualTo(IncidentStatus.INCIDENT_STATUS_VALIDATING);
    assertThat(accepted.getVersion()).isEqualTo(1);

    var read =
        client(TOKEN)
            .getIncident(
                GetIncidentRequest.newBuilder()
                    .setAccountRef(account)
                    .setIncidentRef(accepted.getIncidentRef())
                    .build())
            .getIncident();
    assertThat(read.getSummary()).isEqualTo("synthetic summary");
    assertThat(read.getParishRef()).isEmpty();
    assertThat(
            client(TOKEN)
                .myIncidents(MyIncidentsRequest.newBuilder().setAccountRef(account).build())
                .getItemsList())
        .containsExactly(read);
  }

  @Test
  void callsWithoutTheServiceCredentialAreRefused() {
    assertThatThrownBy(() -> client("wrong").reportIncident(report().build()))
        .satisfies(e -> assertThat(code(e)).isEqualTo(Status.Code.UNAUTHENTICATED));
    assertThat(store.incidents).isEmpty();
  }

  @Test
  void anotherAccountGetsNotFound() {
    var accepted = client(TOKEN).reportIncident(report().build());
    var request =
        GetIncidentRequest.newBuilder()
            .setAccountRef(UUID.randomUUID().toString())
            .setIncidentRef(accepted.getIncidentRef())
            .build();

    assertThatThrownBy(() -> client(TOKEN).getIncident(request))
        .satisfies(e -> assertThat(code(e)).isEqualTo(Status.Code.NOT_FOUND));
  }

  @Test
  void invalidAndConflictingRequestsMapToStatusCodes() {
    var original = report().build();
    client(TOKEN).reportIncident(original);

    assertThatThrownBy(() -> client(TOKEN).reportIncident(report().clearLocation().build()))
        .satisfies(e -> assertThat(code(e)).isEqualTo(Status.Code.INVALID_ARGUMENT));
    assertThatThrownBy(() -> client(TOKEN).reportIncident(report().setAccountRef("nobody").build()))
        .satisfies(e -> assertThat(code(e)).isEqualTo(Status.Code.INVALID_ARGUMENT));
    assertThatThrownBy(
            () -> client(TOKEN).reportIncident(original.toBuilder().setSummary("changed").build()))
        .satisfies(e -> assertThat(code(e)).isEqualTo(Status.Code.ALREADY_EXISTS));
  }

  @Test
  void mediaReferencesRoundTripAndInvalidOnesAreRejected() {
    var first = UUID.randomUUID().toString();
    var second = UUID.randomUUID().toString();
    var accepted =
        client(TOKEN).reportIncident(report().addMediaIds(first).addMediaIds(second).build());
    var read =
        client(TOKEN)
            .getIncident(
                GetIncidentRequest.newBuilder()
                    .setAccountRef(account)
                    .setIncidentRef(accepted.getIncidentRef())
                    .build())
            .getIncident();
    assertThat(read.getMediaIdsList()).containsExactly(first, second);

    assertThatThrownBy(() -> client(TOKEN).reportIncident(report().addMediaIds("nope").build()))
        .satisfies(e -> assertThat(code(e)).isEqualTo(Status.Code.INVALID_ARGUMENT));
    var six = report();
    for (int i = 0; i < 6; i++) {
      six.addMediaIds(UUID.randomUUID().toString());
    }
    assertThatThrownBy(() -> client(TOKEN).reportIncident(six.build()))
        .satisfies(e -> assertThat(code(e)).isEqualTo(Status.Code.INVALID_ARGUMENT));
    var original = report().addMediaIds(first).build();
    client(TOKEN).reportIncident(original);
    assertThatThrownBy(
            () ->
                client(TOKEN)
                    .reportIncident(
                        original.toBuilder().clearMediaIds().addMediaIds(second).build()))
        .satisfies(e -> assertThat(code(e)).isEqualTo(Status.Code.ALREADY_EXISTS));
  }

  @Test
  void logsCarryNoCoordinatesTextOrAccount() {
    client(TOKEN).reportIncident(report().build());

    assertThat(logs.list).isNotEmpty();
    assertThat(logs.list)
        .allSatisfy(
            event ->
                assertThat(event.getFormattedMessage() + event.getKeyValuePairs())
                    .doesNotContain("0.253187", "79.175421", "synthetic", account));
  }
}
