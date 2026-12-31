package ec.gob.sumak.bffadmin.support;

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
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessCommandResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessView;
import io.grpc.stub.StreamObserver;

/** Loopback stand-in for vote-eligibility-svc (VoteProcessAdmin). */
public final class FakeVotingServer extends FakeGrpcServer {
  public FakeVotingServer() {
    start(new Service());
  }

  private final class Service extends VoteProcessAdminGrpc.VoteProcessAdminImplBase {
    @Override
    public void listVoteProcesses(
        ListVoteProcessesRequest request, StreamObserver<ListVoteProcessesResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void getVoteProcess(
        GetVoteProcessRequest request, StreamObserver<VoteProcessView> observer) {
      answer(request, observer);
    }

    @Override
    public void createVoteProcess(
        CreateVoteProcessRequest request, StreamObserver<CreateVoteProcessResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void updateVoteProcess(
        UpdateVoteProcessRequest request, StreamObserver<VoteProcessCommandResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void openVoteProcess(
        OpenVoteProcessRequest request, StreamObserver<OpenVoteProcessResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void closeVoteProcess(
        CloseVoteProcessRequest request, StreamObserver<VoteProcessCommandResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void addVoteOption(
        AddVoteOptionRequest request, StreamObserver<VoteOptionCommandResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void updateVoteOption(
        UpdateVoteOptionRequest request, StreamObserver<VoteOptionCommandResponse> observer) {
      answer(request, observer);
    }
  }
}
