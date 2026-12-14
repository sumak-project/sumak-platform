package ec.gob.sumak.identity.infrastructure.config;

import ec.gob.sumak.identity.application.AssignInstitutionalRolesService;
import ec.gob.sumak.identity.application.AuthenticateCallerService;
import ec.gob.sumak.identity.application.LinkInstitutionalUserService;
import ec.gob.sumak.identity.application.ListInstitutionalUsersService;
import ec.gob.sumak.identity.application.MyAdminIdentityService;
import ec.gob.sumak.identity.application.RegisterCitizenService;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusService;
import ec.gob.sumak.identity.application.StaffReference;
import ec.gob.sumak.identity.application.port.CitizenProvider;
import ec.gob.sumak.identity.application.port.IdentityPersonLinkRepository;
import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.infrastructure.grpc.CitizenRegistrationGrpcService;
import ec.gob.sumak.identity.infrastructure.grpc.IdentityGrpcServer;
import ec.gob.sumak.identity.infrastructure.grpc.IdentityGrpcService;
import ec.gob.sumak.observability.SumakObservability;
import io.grpc.ServerBuilder;
import java.nio.charset.StandardCharsets;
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
      SumakObservability observability,
      IdentityProviderSessions sessions,
      IdentityTransaction transactions,
      IdentityPersonLinkRepository links,
      @Value("${SUMAK_ENV:}") String environment,
      @Value("${SUMAK_LOCAL_REGISTRATION:false}") boolean local,
      @Value("${sumak.identity.gad.reference-key:}") String key) {
    var builder = ServerBuilder.forPort(port);
    if (("qa".equals(environment) || (local && "dev".equals(environment)))
        && !key.isBlank()
        && sessions instanceof CitizenProvider provider) {
      builder.addService(
          new CitizenRegistrationGrpcService(
                  new RegisterCitizenService(
                      new StaffReference(key.getBytes(StandardCharsets.UTF_8)),
                      ref -> transactions.required(() -> links.existsByStaffDirectoryRef(ref)),
                      provider))
              .traced(observability));
    }
    return new IdentityGrpcServer(builder, service, shutdownGrace, observability);
  }
}
