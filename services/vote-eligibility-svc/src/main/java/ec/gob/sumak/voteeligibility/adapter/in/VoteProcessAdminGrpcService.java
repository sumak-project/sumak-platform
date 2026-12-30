package ec.gob.sumak.voteeligibility.adapter.in;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.voteeligibility.v1.CreateVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.CreateVoteProcessResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.OpenVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.OpenVoteProcessResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionInput;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessAdminGrpc;
import ec.gob.sumak.support.GrpcCalls;
import ec.gob.sumak.voteeligibility.adapter.VoteEligibilityTelemetry;
import ec.gob.sumak.voteeligibility.application.CreateVoteProcessCommand;
import ec.gob.sumak.voteeligibility.application.CreateVoteProcessService;
import ec.gob.sumak.voteeligibility.application.OpenVoteProcessCommand;
import ec.gob.sumak.voteeligibility.application.OpenVoteProcessService;
import io.grpc.stub.StreamObserver;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.voteeligibility.v1.VoteProcessAdmin} (CreateVoteProcess and
 * OpenVoteProcess). The caller is authenticated by the credential interceptor. Only identifiers and
 * labels are handled; titles and labels are never logged. Malformed UUIDs and timestamps are {@code
 * INVALID_ARGUMENT}.
 */
public final class VoteProcessAdminGrpcService
    extends VoteProcessAdminGrpc.VoteProcessAdminImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(VoteProcessAdminGrpcService.class);
  private static final String SERVICE = "sumak.voteeligibility.v1.VoteProcessAdmin";

  private final CreateVoteProcessService creation;
  private final OpenVoteProcessService opening;
  private final GrpcCalls calls;

  public VoteProcessAdminGrpcService(
      CreateVoteProcessService creation,
      OpenVoteProcessService opening,
      VoteEligibilityTelemetry telemetry) {
    this.creation = creation;
    this.opening = opening;
    this.calls = new GrpcCalls(LOG, SERVICE, telemetry, GrpcErrorMapper::toStatus);
  }

  @Override
  public void createVoteProcess(
      CreateVoteProcessRequest request, StreamObserver<CreateVoteProcessResponse> out) {
    calls.handle(
        "CreateVoteProcess",
        out,
        () -> {
          var receipt = creation.create(command(request));
          return CreateVoteProcessResponse.newBuilder()
              .setProcessId(receipt.processId().toString())
              .setStatus(receipt.status().name())
              .setRowVersion(receipt.rowVersion())
              .build();
        });
  }

  @Override
  public void openVoteProcess(
      OpenVoteProcessRequest request, StreamObserver<OpenVoteProcessResponse> out) {
    calls.handle(
        "OpenVoteProcess",
        out,
        () -> {
          var receipt =
              opening.open(
                  new OpenVoteProcessCommand(
                      uuid(request.getCommandId(), "command_id"),
                      uuid(request.getProcessId(), "process_id"),
                      request.getExpectedVersion()));
          return OpenVoteProcessResponse.newBuilder()
              .setProcessId(receipt.processId().toString())
              .setStatus(receipt.status().name())
              .setRowVersion(receipt.rowVersion())
              .setSnapshotHash(receipt.snapshotHash())
              .build();
        });
  }

  private static CreateVoteProcessCommand command(CreateVoteProcessRequest request) {
    if (!request.hasOpensAt() || !request.hasClosesAt()) {
      throw new IllegalArgumentException("opens_at and closes_at are required");
    }
    var options =
        request.getOptionsList().stream().map(VoteProcessAdminGrpcService::option).toList();
    return new CreateVoteProcessCommand(
        uuid(request.getCommandId(), "command_id"),
        request.getTitle(),
        instant(request.getOpensAt()),
        instant(request.getClosesAt()),
        uuid(request.getRuleRef(), "rule_ref"),
        request.getProtocolVersion(),
        optionalUuid(request.getTerritoryVersionRef(), "territory_version_ref"),
        options);
  }

  private static CreateVoteProcessCommand.OptionDraft option(VoteOptionInput input) {
    return new CreateVoteProcessCommand.OptionDraft(
        uuid(input.getProgramRef(), "program_ref"),
        optionalUuid(input.getParishRef(), "parish_ref"),
        input.getDisplayLabel());
  }

  private static Instant instant(Timestamp timestamp) {
    try {
      return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    } catch (java.time.DateTimeException invalid) {
      throw new IllegalArgumentException("timestamp is out of range", invalid);
    }
  }

  private static UUID optionalUuid(String value, String field) {
    return value.isEmpty() ? null : uuid(value, field);
  }

  private static UUID uuid(String value, String field) {
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException(field + " is not a UUID", invalid);
    }
  }
}
