package ec.gob.sumak.registry.adapter.in;

import ec.gob.sumak.registry.adapter.RegistryTelemetry;
import ec.gob.sumak.registry.application.CheckEligibilityService;
import ec.gob.sumak.registry.application.RequestRegistryImportService;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Exposes the use case through gRPC. The one-off migration never opens the listener. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class GrpcServerConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(GrpcServerConfiguration.class);

  @Bean
  RegistryEligibilityGrpcService registryEligibilityGrpcService(
      CheckEligibilityService eligibility, RegistryTelemetry telemetry) {
    return new RegistryEligibilityGrpcService(eligibility, telemetry);
  }

  @Bean
  RegistryImportGrpcService registryImportGrpcService(
      RequestRegistryImportService imports, RegistryTelemetry telemetry) {
    return new RegistryImportGrpcService(imports, telemetry);
  }

  @Bean
  @ConditionalOnProperty(
      name = "sumak.registry.grpc.enabled",
      havingValue = "true",
      matchIfMissing = true)
  RegistryGrpcServer registryGrpcServer(
      RegistryEligibilityGrpcService service,
      RegistryImportGrpcService importService,
      @Value("${sumak.registry.grpc.port:9090}") int port,
      @Value("${sumak.registry.grpc.shutdown-grace:PT10S}") Duration shutdownGrace,
      @Value("${sumak.registry.grpc.service-token:}") String serviceToken,
      @Value("${sumak.registry.grpc.import-token:}") String importToken) {
    if (serviceToken.isBlank()) {
      LOG.atWarn()
          .addKeyValue("operation", "grpc_server_config")
          .addKeyValue("error_code", "SERVICE_TOKEN_MISSING")
          .log("No service credential configured: every gRPC call will be refused");
    }
    if (importToken.isBlank()) {
      LOG.atWarn()
          .addKeyValue("operation", "grpc_server_config")
          .addKeyValue("error_code", "IMPORT_TOKEN_MISSING")
          .log("No import credential configured: every import call will be refused");
    }
    return new RegistryGrpcServer(
        ServerBuilder.forPort(port),
        service,
        new RegistryCredentialInterceptor(serviceToken),
        importService,
        new RegistryImportCredentialInterceptor(importToken),
        shutdownGrace);
  }
}
