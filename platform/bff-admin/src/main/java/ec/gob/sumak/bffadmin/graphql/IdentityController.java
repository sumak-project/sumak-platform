package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.graphql.IdentityRequests.AssignInput;
import ec.gob.sumak.bffadmin.graphql.IdentityRequests.LinkInput;
import ec.gob.sumak.bffadmin.graphql.IdentityRequests.StatusInput;
import ec.gob.sumak.bffadmin.identity.IdentityBackend;
import ec.gob.sumak.contracts.auth.v1.RegisterCitizenRequest;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;
import reactor.core.publisher.Mono;

/**
 * Institutional operations require verified credentials. Synthetic registration is the sole public
 * mutation; Identity independently gates it by environment and staff reservation.
 */
@Controller
class IdentityController {
  private final IdentityBackend backend;

  IdentityController(IdentityBackend backend) {
    this.backend = backend;
  }

  record Registration(
      String commandId,
      String cedula,
      String firstNames,
      String lastNames,
      String email,
      String password) {
    @Override
    public String toString() {
      return "Registration[redacted]";
    }
  }

  @MutationMapping
  Mono<Boolean> registerCitizen(
      @Argument Registration input, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return backend.registerCitizen(
        caller,
        RegisterCitizenRequest.newBuilder()
            .setCommandId(input.commandId())
            .setCedula(input.cedula())
            .setFirstNames(input.firstNames())
            .setLastNames(input.lastNames())
            .setEmail(input.email())
            .setPassword(input.password()));
  }

  @QueryMapping
  Mono<IdentityViews.AdminIdentity> myAdminIdentity(
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return backend.myAdminIdentity(caller).map(IdentityViews::adminIdentity);
  }

  @QueryMapping
  Mono<IdentityViews.AccountSummaryConnection> institutionalUsers(
      @Argument String status,
      @Argument String role,
      @Argument String cursor,
      @Argument int first,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> IdentityRequests.users(status, role, cursor, first))
        .flatMap(request -> backend.institutionalUsers(caller, request))
        .map(IdentityViews::connection);
  }

  @MutationMapping
  Mono<IdentityViews.InstitutionalUser> linkInstitutionalUser(
      @Argument LinkInput input, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> IdentityRequests.link(input))
        .flatMap(request -> backend.linkInstitutionalUser(caller, request))
        .map(IdentityViews::user);
  }

  @MutationMapping
  Mono<IdentityViews.InstitutionalUser> assignInstitutionalRoles(
      @Argument AssignInput input, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> IdentityRequests.assign(input))
        .flatMap(request -> backend.assignInstitutionalRoles(caller, request))
        .map(IdentityViews::user);
  }

  @MutationMapping
  Mono<IdentityViews.InstitutionalUser> setInstitutionalUserStatus(
      @Argument StatusInput input, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> IdentityRequests.statusChange(input))
        .flatMap(request -> backend.setInstitutionalUserStatus(caller, request))
        .map(IdentityViews::user);
  }
}
