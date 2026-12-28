package ec.gob.sumak.media.adapter.in;

import ec.gob.sumak.media.adapter.MediaTelemetry;
import ec.gob.sumak.media.application.AuthorizeMediaAccessService;
import ec.gob.sumak.media.application.ConfirmMediaUploadService;
import ec.gob.sumak.media.application.CreateUploadIntentService;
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
  MediaGrpcService mediaGrpcService(
      AuthorizeMediaAccessService access,
      CreateUploadIntentService creation,
      ConfirmMediaUploadService confirmation,
      MediaTelemetry telemetry) {
    return new MediaGrpcService(access, creation, confirmation, telemetry);
  }

  @Bean
  @ConditionalOnProperty(
      name = "sumak.media.grpc.enabled",
      havingValue = "true",
      matchIfMissing = true)
  MediaGrpcServer mediaGrpcServer(
      MediaGrpcService service,
      @Value("${sumak.media.grpc.port:9090}") int port,
      @Value("${sumak.media.grpc.shutdown-grace:PT10S}") Duration shutdownGrace) {
    return new MediaGrpcServer(ServerBuilder.forPort(port), service, shutdownGrace);
  }
}
