package ec.gob.sumak.works.adapter.in;

import ec.gob.sumak.works.adapter.WorksTelemetry;
import ec.gob.sumak.works.application.AuthorizeWorksAccessService;
import ec.gob.sumak.works.application.ManageWorkService;
import ec.gob.sumak.works.application.PublishWorkService;
import ec.gob.sumak.works.application.PublishedWorksQueryService;
import ec.gob.sumak.works.application.RegisterPaymentVoucherService;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Exposes the use cases through gRPC. The one-off migration never opens the listener. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class GrpcServerConfiguration {

  @Bean
  WorksGrpcService worksGrpcService(
      AuthorizeWorksAccessService access,
      PublishWorkService publication,
      PublishedWorksQueryService works,
      RegisterPaymentVoucherService vouchers,
      ManageWorkService management,
      WorksTelemetry telemetry) {
    return new WorksGrpcService(access, publication, works, vouchers, management, telemetry);
  }

  @Bean
  @ConditionalOnProperty(
      name = "sumak.works.grpc.enabled",
      havingValue = "true",
      matchIfMissing = true)
  WorksGrpcServer worksGrpcServer(
      WorksGrpcService service,
      @Value("${sumak.works.grpc.port:9090}") int port,
      @Value("${sumak.works.grpc.shutdown-grace:PT10S}") Duration shutdownGrace) {
    return new WorksGrpcServer(ServerBuilder.forPort(port), service, shutdownGrace);
  }
}
