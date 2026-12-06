package ec.gob.sumak.identity.infrastructure.config;

import ec.gob.sumak.identity.application.AssignInstitutionalRolesService;
import ec.gob.sumak.identity.application.AuthenticateCallerService;
import ec.gob.sumak.identity.application.LinkInstitutionalUserService;
import ec.gob.sumak.identity.application.ListInstitutionalUsersService;
import ec.gob.sumak.identity.application.MyAdminIdentityService;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusService;
import ec.gob.sumak.identity.infrastructure.grpc.IdentityGrpcServer;
import ec.gob.sumak.identity.infrastructure.grpc.IdentityGrpcService;
import ec.gob.sumak.observability.SumakObservability;
import io.grpc.ServerBuilder;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Exposes the use cases through gRPC. */
@Configuration(proxyBeanMethods = false)
class GrpcConfiguration {

  @Bean
  IdentityGrpcService identityGrpcService(
      AuthenticateCallerService authentication,
      MyAdminIdentityService myAdminIdentity,
      ListInstitutionalUsersService listUsers,
      LinkInstitutionalUserService linkUser,
      AssignInstitutionalRolesService assignRoles,
      SetInstitutionalUserStatusService setStatus) {
    return new IdentityGrpcService(
        authentication, myAdminIdentity, listUsers, linkUser, assignRoles, setStatus);
  }

  @Bean
  @ConditionalOnProperty(
      name = "sumak.identity.grpc.enabled",
      havingValue = "true",
      matchIfMissing = true)
  IdentityGrpcServer identityGrpcServer(
      IdentityGrpcService service,
      @Value("${sumak.identity.grpc.port:9090}") int port,
      @Value("${sumak.identity.grpc.shutdown-grace:PT10S}") Duration shutdownGrace,
      SumakObservability observability) {
    return new IdentityGrpcServer(
        ServerBuilder.forPort(port), service, shutdownGrace, observability);
  }
}
