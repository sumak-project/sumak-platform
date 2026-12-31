package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.engagement.EngagementAdminGate;
import ec.gob.sumak.bffadmin.engagement.EngagementBackend;
import java.util.function.Supplier;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;
import reactor.core.publisher.Mono;

/**
 * Engagement (news) operations. A rejected caller fails before its arguments are mapped and never
 * reaches a backend. Reading PUBLISHED news is open to every authenticated caller (the citizen app)
 * and uses the published-only RPCs; reading other statuses and every mutation first passes {@link
 * EngagementAdminGate}, because engagement-svc trusts the service credential and does not know the
 * caller.
 */
@Controller
class EngagementController {
  private final EngagementBackend backend;
  private final EngagementAdminGate gate;

  EngagementController(EngagementBackend backend, EngagementAdminGate gate) {
    this.backend = backend;
    this.gate = gate;
  }

  @QueryMapping
  Mono<EngagementViews.Page> news(
      @Argument int pageSize,
      @Argument String pageToken,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(
            caller, () -> EngagementRequests.listPublished(pageSize, pageToken))
        .flatMap(request -> backend.listPublished(caller, request))
        .map(EngagementViews::page);
  }

  @QueryMapping
  Mono<EngagementViews.Article> newsArticle(
      @Argument String id, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> EngagementRequests.get(id))
        .flatMap(request -> backend.getPublished(caller, request))
        .map(EngagementViews::article);
  }

  @QueryMapping
  Mono<EngagementViews.Page> managedNews(
      @Argument String status,
      @Argument int pageSize,
      @Argument String pageToken,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> EngagementRequests.list(status, pageSize, pageToken))
        .flatMap(request -> backend.list(caller, request))
        .map(EngagementViews::page);
  }

  @QueryMapping
  Mono<EngagementViews.Article> managedNewsArticle(
      @Argument String id, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> EngagementRequests.get(id))
        .flatMap(request -> backend.get(caller, request))
        .map(EngagementViews::article);
  }

  @MutationMapping
  Mono<EngagementViews.Command> createNews(
      @Argument EngagementRequests.CreateInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> EngagementRequests.create(input))
        .flatMap(request -> backend.create(caller, request))
        .map(EngagementViews::command);
  }

  @MutationMapping
  Mono<EngagementViews.Command> updateNews(
      @Argument EngagementRequests.UpdateInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> EngagementRequests.update(input))
        .flatMap(request -> backend.update(caller, request))
        .map(EngagementViews::command);
  }

  @MutationMapping
  Mono<EngagementViews.Command> publishNews(
      @Argument EngagementRequests.CommandInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> EngagementRequests.publish(input))
        .flatMap(request -> backend.publish(caller, request))
        .map(EngagementViews::command);
  }

  @MutationMapping
  Mono<EngagementViews.Command> archiveNews(
      @Argument EngagementRequests.CommandInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> EngagementRequests.archive(input))
        .flatMap(request -> backend.archive(caller, request))
        .map(EngagementViews::command);
  }

  /** Authenticates, maps the arguments, then requires the engagement administration role. */
  private <T> Mono<T> admin(CallContext caller, Supplier<T> request) {
    return Authenticated.request(caller, request)
        .flatMap(mapped -> gate.require(caller).thenReturn(mapped));
  }
}
