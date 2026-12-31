package ec.gob.sumak.engagement.adapter.in;

import ec.gob.sumak.engagement.adapter.EngagementTelemetry;
import ec.gob.sumak.engagement.application.ConfirmAttendanceService;
import ec.gob.sumak.engagement.application.CreateMeetingService;
import ec.gob.sumak.engagement.application.CreateNewsService;
import ec.gob.sumak.engagement.application.ManageMeetingActaService;
import ec.gob.sumak.engagement.application.ManageMeetingService;
import ec.gob.sumak.engagement.application.ManageNewsService;
import ec.gob.sumak.engagement.application.MeetingQueryService;
import ec.gob.sumak.engagement.application.NewsQueryService;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Exposes the use cases through gRPC. The one-off migration never opens the listener. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class GrpcServerConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(GrpcServerConfiguration.class);

  @Bean
  EngagementGrpcService engagementGrpcService(
      CreateNewsService creation,
      ManageNewsService management,
      NewsQueryService queries,
      CreateMeetingService meetingCreation,
      ManageMeetingService meetingManagement,
      ManageMeetingActaService meetingActas,
      MeetingQueryService meetingQueries,
      ConfirmAttendanceService attendance,
      EngagementTelemetry telemetry) {
    return new EngagementGrpcService(
        creation,
        management,
        queries,
        new MeetingServices(
            meetingCreation, meetingManagement, meetingActas, meetingQueries, attendance),
        telemetry);
  }

  @Bean
  @ConditionalOnProperty(
      name = "sumak.engagement.grpc.enabled",
      havingValue = "true",
      matchIfMissing = true)
  EngagementGrpcServer engagementGrpcServer(
      EngagementGrpcService service,
      @Value("${sumak.engagement.grpc.port:9090}") int port,
      @Value("${sumak.engagement.grpc.shutdown-grace:PT10S}") Duration shutdownGrace,
      @Value("${sumak.engagement.grpc.service-token:}") String serviceToken) {
    if (serviceToken.isBlank()) {
      LOG.atWarn()
          .addKeyValue("operation", "grpc_server_config")
          .addKeyValue("error_code", "SERVICE_TOKEN_MISSING")
          .log("No service credential configured: every gRPC call will be refused");
    }
    return new EngagementGrpcServer(
        ServerBuilder.forPort(port),
        service,
        new EngagementCredentialInterceptor(serviceToken),
        shutdownGrace);
  }
}
