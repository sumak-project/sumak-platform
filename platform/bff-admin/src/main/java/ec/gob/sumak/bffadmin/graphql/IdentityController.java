package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.graphql.IdentityRequests.AssignInput;
import ec.gob.sumak.bffadmin.graphql.IdentityRequests.LinkInput;
import ec.gob.sumak.bffadmin.graphql.IdentityRequests.StatusInput;
import ec.gob.sumak.bffadmin.identity.CallContext;
import ec.gob.sumak.bffadmin.identity.IdentityBackend;
import java.util.function.Supplier;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;
import reactor.core.publisher.Mono;

/**
 * The five Identity operations. A rejected caller fails before its arguments are mapped and never
 * reaches the backend.
 */
@Controller
class IdentityController {
  private final IdentityBackend backend;

  IdentityController(IdentityBackend backend) {
    this.backend = backend;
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
    return authenticated(caller, () -> IdentityRequests.users(status, role, cursor, first))
        .flatMap(request -> backend.institutionalUsers(caller, request))
        .map(IdentityViews::connection);
  }

  @MutationMapping
  Mono<IdentityViews.InstitutionalUser> linkInstitutionalUser(
      @Argument LinkInput input, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return authenticated(caller, () -> IdentityRequests.link(input))
        .flatMap(request -> backend.linkInstitutionalUser(caller, request))
        .map(IdentityViews::user);
  }

  @MutationMapping
  Mono<IdentityViews.InstitutionalUser> assignInstitutionalRoles(
      @Argument AssignInput input, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return authenticated(caller, () -> IdentityRequests.assign(input))
        .flatMap(request -> backend.assignInstitutionalRoles(caller, request))
        .map(IdentityViews::user);
  }

  @MutationMapping
  Mono<IdentityViews.InstitutionalUser> setInstitutionalUserStatus(
      @Argument StatusInput input, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return authenticated(caller, () -> IdentityRequests.statusChange(input))
        .flatMap(request -> backend.setInstitutionalUserStatus(caller, request))
        .map(IdentityViews::user);
  }

  private static <T> Mono<T> authenticated(CallContext caller, Supplier<T> request) {
    return Mono.fromSupplier(
        () -> {
          caller.requireAuthenticated();
          return request.get();
        });
  }
}
