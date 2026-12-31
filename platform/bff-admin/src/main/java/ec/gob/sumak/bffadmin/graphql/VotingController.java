package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.voting.VotingAdminGate;
import ec.gob.sumak.bffadmin.voting.VotingBackend;
import java.util.List;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;
import reactor.core.publisher.Mono;

/**
 * Voting content operations. A rejected caller fails before its arguments are mapped and never
 * reaches a backend. Reading OPEN and CLOSED processes is open to every authenticated caller (the
 * citizen app); reading DRAFT and every mutation first passes {@link VotingAdminGate}, because
 * vote-eligibility-svc trusts the service credential and does not know the caller.
 */
@Controller
class VotingController {
  private final VotingBackend backend;
  private final VotingAdminGate gate;

  VotingController(VotingBackend backend, VotingAdminGate gate) {
    this.backend = backend;
    this.gate = gate;
  }

  @QueryMapping
  Mono<List<VotingViews.Process>> votingProcesses(
      @Argument String status, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> VotingRequests.list(status))
        .flatMap(
            request -> {
              boolean drafts = "DRAFT".equals(status);
              var read =
                  Mono.defer(() -> backend.list(caller, request))
                      .map(
                          response ->
                              response.getProcessesList().stream()
                                  // Without a status, drafts stay out of the citizen listing.
                                  .filter(p -> status != null || !"DRAFT".equals(p.getStatus()))
                                  .map(VotingViews::process)
                                  .toList());
              return drafts ? gate.require(caller).then(read) : read;
            });
  }

  @QueryMapping
  Mono<VotingViews.Process> votingProcess(
      @Argument String id, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> VotingRequests.get(id))
        .flatMap(request -> backend.get(caller, request))
        .flatMap(
            view ->
                "DRAFT".equals(view.getStatus())
                    ? gate.require(caller).thenReturn(view)
                    : Mono.just(view))
        .map(VotingViews::process);
  }

  @MutationMapping
  Mono<VotingViews.ProcessCommand> createVotingProcess(
      @Argument VotingRequests.CreateInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> VotingRequests.create(input))
        .flatMap(request -> backend.create(caller, request))
        .map(VotingViews::created);
  }

  @MutationMapping
  Mono<VotingViews.ProcessCommand> updateVotingProcess(
      @Argument VotingRequests.UpdateInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> VotingRequests.update(input))
        .flatMap(request -> backend.update(caller, request))
        .map(VotingViews::command);
  }

  @MutationMapping
  Mono<VotingViews.OptionCommand> addVotingOption(
      @Argument VotingRequests.AddOptionInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> VotingRequests.addOption(input))
        .flatMap(request -> backend.addOption(caller, request))
        .map(VotingViews::command);
  }

  @MutationMapping
  Mono<VotingViews.OptionCommand> updateVotingOption(
      @Argument VotingRequests.UpdateOptionInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> VotingRequests.updateOption(input))
        .flatMap(request -> backend.updateOption(caller, request))
        .map(VotingViews::command);
  }

  @MutationMapping
  Mono<VotingViews.ProcessCommand> openVotingProcess(
      @Argument VotingRequests.CommandInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> VotingRequests.open(input))
        .flatMap(request -> backend.open(caller, request))
        .map(VotingViews::command);
  }

  @MutationMapping
  Mono<VotingViews.ProcessCommand> closeVotingProcess(
      @Argument VotingRequests.CommandInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return admin(caller, () -> VotingRequests.close(input))
        .flatMap(request -> backend.close(caller, request))
        .map(VotingViews::command);
  }

  /** Authenticates, maps the arguments, then requires the voting administration role. */
  private <T> Mono<T> admin(CallContext caller, java.util.function.Supplier<T> request) {
    return Authenticated.request(caller, request)
        .flatMap(mapped -> gate.require(caller).thenReturn(mapped));
  }
}
