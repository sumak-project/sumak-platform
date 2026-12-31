package ec.gob.sumak.bffadmin.voting;

import com.google.common.util.concurrent.ListenableFuture;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.bffadmin.backend.ResilientCalls;
import ec.gob.sumak.contracts.voteeligibility.v1.AddVoteOptionRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.CloseVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.CreateVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.CreateVoteProcessResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.GetVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.ListVoteProcessesRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.ListVoteProcessesResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.OpenVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.OpenVoteProcessResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.UpdateVoteOptionRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.UpdateVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionCommandResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessAdminGrpc;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessAdminGrpc.VoteProcessAdminFutureStub;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessCommandResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessView;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Client of {@code sumak.voteeligibility.v1.VoteProcessAdmin}, authenticated with a service token.
 * vote-eligibility-svc trusts that credential, so the callers (the GraphQL controller and {@link
 * VotingAdminGate}) decide who may read drafts and who may change anything. Every command carries a
 * client {@code command_id} that the service deduplicates, which is why commands share the circuit
 * breaker and the single retry on {@code UNAVAILABLE} with the reads. Without a token no channel is
 * opened and every operation answers {@code UNAVAILABLE}. The ballot casting services are not
 * reachable from here.
 */
public final class VotingBackend implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(VotingBackend.class);

  private final GrpcClient client;
  private final ResilientCalls resilience;

  VotingBackend(
      String target,
      String serviceToken,
      Duration queryDeadline,
      Duration commandDeadline,
      OpenTelemetry telemetry,
      ResilienceTelemetry resilienceTelemetry) {
    if (serviceToken == null || serviceToken.isBlank()) {
      this.client = null;
      LOG.atWarn()
          .addKeyValue("operation", "configure_voting_backend")
          .log("voting service token not configured; its operations are unavailable");
    } else {
      this.client =
          new GrpcClient(
              "voting", target, queryDeadline, commandDeadline, telemetry, serviceToken.strip());
    }
    this.resilience = new ResilientCalls("voting", resilienceTelemetry);
  }

  public Mono<ListVoteProcessesResponse> list(
      CallContext caller, ListVoteProcessesRequest request) {
    return call(false, "LIST_VOTE_PROCESSES", caller, stub -> stub.listVoteProcesses(request));
  }

  public Mono<VoteProcessView> get(CallContext caller, GetVoteProcessRequest request) {
    return call(false, "GET_VOTE_PROCESS", caller, stub -> stub.getVoteProcess(request));
  }

  public Mono<CreateVoteProcessResponse> create(
      CallContext caller, CreateVoteProcessRequest request) {
    return call(true, "CREATE_VOTE_PROCESS", caller, stub -> stub.createVoteProcess(request));
  }

  public Mono<VoteProcessCommandResponse> update(
      CallContext caller, UpdateVoteProcessRequest request) {
    return call(true, "UPDATE_VOTE_PROCESS", caller, stub -> stub.updateVoteProcess(request));
  }

  public Mono<OpenVoteProcessResponse> open(CallContext caller, OpenVoteProcessRequest request) {
    return call(true, "OPEN_VOTE_PROCESS", caller, stub -> stub.openVoteProcess(request));
  }

  public Mono<VoteProcessCommandResponse> close(
      CallContext caller, CloseVoteProcessRequest request) {
    return call(true, "CLOSE_VOTE_PROCESS", caller, stub -> stub.closeVoteProcess(request));
  }

  public Mono<VoteOptionCommandResponse> addOption(
      CallContext caller, AddVoteOptionRequest request) {
    return call(true, "ADD_VOTE_OPTION", caller, stub -> stub.addVoteOption(request));
  }

  public Mono<VoteOptionCommandResponse> updateOption(
      CallContext caller, UpdateVoteOptionRequest request) {
    return call(true, "UPDATE_VOTE_OPTION", caller, stub -> stub.updateVoteOption(request));
  }

  private <T> Mono<T> call(
      boolean command,
      String operation,
      CallContext caller,
      Function<VoteProcessAdminFutureStub, ListenableFuture<T>> invocation) {
    if (client == null) {
      LOG.atWarn()
          .addKeyValue("operation", operation)
          .addKeyValue("correlation_id", caller.correlationId())
          .addKeyValue("error_code", ApiError.Code.UNAVAILABLE.name())
          .log("voting backend not configured");
      return Mono.error(new ApiError(ApiError.Code.UNAVAILABLE));
    }
    return resilience.idempotent(
        caller,
        () ->
            command
                ? client.command(operation, caller, VoteProcessAdminGrpc::newFutureStub, invocation)
                : client.query(operation, caller, VoteProcessAdminGrpc::newFutureStub, invocation));
  }

  @Override
  public void close() {
    if (client != null) {
      client.close();
    }
  }
}
