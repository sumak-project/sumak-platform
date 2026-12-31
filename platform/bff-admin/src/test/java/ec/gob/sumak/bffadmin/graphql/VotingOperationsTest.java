package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.auth.v1.InstitutionalRole;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import ec.gob.sumak.contracts.auth.v1.RoleAssignment;
import ec.gob.sumak.contracts.voteeligibility.v1.CloseVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.CreateVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.CreateVoteProcessResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.ListVoteProcessesRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.ListVoteProcessesResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.OptionContent;
import ec.gob.sumak.contracts.voteeligibility.v1.ProcessContent;
import ec.gob.sumak.contracts.voteeligibility.v1.UpdateVoteOptionRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionCommandResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionView;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessCommandResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessView;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProjectView;
import io.grpc.Status;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;

/** Voting content operations: citizen reads, admin gate, service token, mapping and limits. */
// A fresh context per test keeps the circuit breaker of one test out of the next.
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class VotingOperationsTest extends ComponentTest {
  private static final String REF = "dddddddd-dddd-dddd-dddd-dddddddddddd";
  private static final String PROCESS_FIELDS =
      "processId title content { titleKi descriptionEs descriptionKi } opensAt closesAt status "
          + "rowVersion options { optionId programRef parishRef displayLabel enabled position "
          + "content { labelKi descriptionEs descriptionKi icon tint audioSeconds } "
          + "projects { projectId nameEs nameKi durationValue durationUnit costUsd } }";
  private static final String LIST =
      "query($status: VotingProcessStatus) { votingProcesses(status: $status) { "
          + PROCESS_FIELDS
          + " } }";
  private static final String GET =
      "query($id: ID!) { votingProcess(id: $id) { " + PROCESS_FIELDS + " } }";
  private static final String CLOSE =
      "mutation($input: VotingProcessCommandInput!) "
          + "{ closeVotingProcess(input: $input) { processId status rowVersion } }";
  private static final String CREATE =
      "mutation($input: CreateVotingProcessInput!) "
          + "{ createVotingProcess(input: $input) { processId status rowVersion } }";
  private static final String UPDATE_OPTION =
      "mutation($input: UpdateVotingOptionInput!) "
          + "{ updateVotingOption(input: $input) { processId optionId status rowVersion } }";

  private static VoteProcessView.Builder process(String status, boolean disabledOption) {
    var process =
        VoteProcessView.newBuilder()
            .setProcessId(REF)
            .setTitle("Presupuesto Participativo 2027")
            .setContent(ProcessContent.newBuilder().setDescriptionEs("Priorice proyectos"))
            .setOpensAt(Timestamp.newBuilder().setSeconds(1_767_225_600L))
            .setClosesAt(Timestamp.newBuilder().setSeconds(1_768_000_000L))
            .setStatus(status)
            .setRowVersion(3)
            .addOptions(
                VoteOptionView.newBuilder()
                    .setOptionId(REF)
                    .setProgramRef(REF)
                    .setDisplayLabel("Vialidad y Transporte")
                    .setEnabled(true)
                    .setPosition(1)
                    .setContent(
                        OptionContent.newBuilder()
                            .setIcon("car")
                            .setTint("BLUE")
                            .setAudioSeconds(105))
                    .addProjects(
                        VoteProjectView.newBuilder()
                            .setProjectId(REF)
                            .setNameEs("Bacheo")
                            .setDurationValue("3.0")
                            .setDurationUnit("WEEKS")
                            .setCostUsd("40000.00")));
    if (disabledOption) {
      process.addOptions(
          VoteOptionView.newBuilder()
              .setOptionId(REF)
              .setProgramRef(REF)
              .setDisplayLabel("Hidden")
              .setEnabled(false));
    }
    return process;
  }

  private static MyAdminIdentityResponse citizen() {
    return MyAdminIdentityResponse.newBuilder()
        .setAccountRef(Operations.ACCOUNT)
        .addRoles(
            RoleAssignment.newBuilder()
                .setRole(InstitutionalRole.INSTITUTIONAL_ROLE_CITIZEN)
                .setScope("GLOBAL"))
        .build();
  }

  private static Map<String, Object> closeInput() {
    return Map.of(
        "input", Map.of("commandId", Operations.COMMAND, "processId", REF, "expectedVersion", 3));
  }

  @Test
  void aCitizenReadsOpenProcessesWithEveryMobileFieldAndNoDisabledOption() {
    VOTING.respond(
        ListVoteProcessesResponse.newBuilder().addProcesses(process("OPEN", true)).build());

    var response = client.post(ISSUER.accessToken(), LIST, Map.of("status", "OPEN"));

    assertThat(response.errors()).isEmpty();
    var text = response.data().get("votingProcesses").toString();
    assertThat(text)
        .contains("Presupuesto Participativo 2027", "descriptionEs=Priorice proyectos")
        .contains("icon=car", "tint=BLUE", "audioSeconds=105")
        .contains("nameEs=Bacheo", "durationValue=3.0", "durationUnit=WEEKS", "costUsd=40000.00")
        .contains("closesAt=2026-01-")
        .doesNotContain("Hidden");
    var call = VOTING.calls().get(0);
    assertThat(call.authorization()).isEqualTo("Bearer " + VOTING_TOKEN);
    assertThat(((ListVoteProcessesRequest) call.request()).getStatus()).isEqualTo("OPEN");
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void withoutAStatusDraftsStayOutOfTheCitizenListing() {
    VOTING.respond(
        ListVoteProcessesResponse.newBuilder()
            .addProcesses(process("DRAFT", false))
            .addProcesses(process("CLOSED", false))
            .build());

    var response = client.post(ISSUER.accessToken(), LIST, Map.of());

    assertThat(response.errors()).isEmpty();
    var text = response.data().get("votingProcesses").toString();
    assertThat(text).contains("status=CLOSED").doesNotContain("status=DRAFT");
  }

  @Test
  void draftsNeedTheAdministrationRole() {
    IDENTITY.respond(citizen());
    VOTING.respond(
        ListVoteProcessesResponse.newBuilder().addProcesses(process("DRAFT", false)).build());

    var response = client.post(ISSUER.accessToken(), LIST, Map.of("status", "DRAFT"));

    assertThat(response.errors().toString()).contains("FORBIDDEN");
    assertThat(VOTING.calls()).isEmpty();

    IDENTITY.respond(Operations.me(1));
    var allowed = client.post(ISSUER.accessToken(), LIST, Map.of("status", "DRAFT"));
    assertThat(allowed.errors()).isEmpty();
    assertThat(allowed.data().get("votingProcesses").toString()).contains("status=DRAFT");
  }

  @Test
  void aDraftProcessByIdNeedsTheAdministrationRole() {
    IDENTITY.respond(citizen());
    VOTING.respond(process("DRAFT", true).build());

    var denied = client.post(ISSUER.accessToken(), GET, Map.of("id", REF));
    assertThat(denied.errors().toString()).contains("FORBIDDEN");

    IDENTITY.respond(Operations.me(1));
    var admin = client.post(ISSUER.accessToken(), GET, Map.of("id", REF));
    assertThat(admin.errors()).isEmpty();
    assertThat(admin.data().get("votingProcess").toString()).contains("Hidden");
  }

  @Test
  void mutationsNeedTheAdministrationRoleAndNeverReachTheBackendWithout() {
    IDENTITY.respond(citizen());

    var response = client.post(ISSUER.accessToken(), CLOSE, closeInput());

    assertThat(response.errors().toString()).contains("FORBIDDEN");
    assertThat(VOTING.calls()).isEmpty();
  }

  @Test
  void anAdministratorClosesAProcessWithItsCommandId() {
    IDENTITY.respond(Operations.me(1));
    VOTING.respond(
        VoteProcessCommandResponse.newBuilder()
            .setProcessId(REF)
            .setStatus("CLOSED")
            .setRowVersion(4)
            .build());

    var response = client.post(ISSUER.accessToken(), CLOSE, closeInput());

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("closeVotingProcess").toString())
        .contains("status=CLOSED", "rowVersion=4");
    var request = (CloseVoteProcessRequest) VOTING.calls().get(0).request();
    assertThat(request.getCommandId()).isEqualTo(Operations.COMMAND);
    assertThat(request.getExpectedVersion()).isEqualTo(3);
    assertThat(VOTING.calls().get(0).authorization()).isEqualTo("Bearer " + VOTING_TOKEN);
  }

  @Test
  void createMapsEveryFieldIncludingProjects() {
    IDENTITY.respond(Operations.me(1));
    VOTING.respond(
        CreateVoteProcessResponse.newBuilder()
            .setProcessId(REF)
            .setStatus("DRAFT")
            .setRowVersion(1)
            .build());
    var input =
        Map.of(
            "commandId",
            Operations.COMMAND,
            "title",
            "Presupuesto 2028",
            "opensAt",
            "2028-01-01T00:00:00Z",
            "closesAt",
            "2028-01-10T00:00:00Z",
            "ruleRef",
            REF,
            "protocolVersion",
            "blind-v0",
            "content",
            Map.of("titleKi", "2028 Kullki", "descriptionEs", "Descripción"),
            "options",
            List.of(
                Map.of(
                    "programRef",
                    REF,
                    "displayLabel",
                    "Salud",
                    "position",
                    2,
                    "content",
                    Map.of("icon", "pulse", "tint", "PINK", "audioSeconds", 130),
                    "projects",
                    List.of(
                        Map.of(
                            "nameEs", "Brigadas",
                            "durationValue", "12.0",
                            "durationUnit", "MONTHS",
                            "costUsd", "60000.00")))));

    var response = client.post(ISSUER.accessToken(), CREATE, Map.of("input", input));

    assertThat(response.errors()).isEmpty();
    var request = (CreateVoteProcessRequest) VOTING.calls().get(0).request();
    assertThat(request.getTitle()).isEqualTo("Presupuesto 2028");
    assertThat(request.getContent().getTitleKi()).isEqualTo("2028 Kullki");
    var option = request.getOptions(0);
    assertThat(option.getContent().getTint()).isEqualTo("PINK");
    assertThat(option.getContent().getAudioSeconds()).isEqualTo(130);
    assertThat(option.getProjects(0).getDurationUnit()).isEqualTo("MONTHS");
    assertThat(option.getProjects(0).getCostUsd()).isEqualTo("60000.00");
  }

  @Test
  void updateOptionSendsTheCompleteProjectList() {
    IDENTITY.respond(Operations.me(1));
    VOTING.respond(
        VoteOptionCommandResponse.newBuilder()
            .setProcessId(REF)
            .setOptionId(REF)
            .setStatus("DRAFT")
            .setRowVersion(5)
            .build());
    var input =
        Map.of(
            "commandId",
            Operations.COMMAND,
            "processId",
            REF,
            "optionId",
            REF,
            "expectedVersion",
            4,
            "displayLabel",
            "Salud",
            "enabled",
            true,
            "projects",
            List.of());

    var response = client.post(ISSUER.accessToken(), UPDATE_OPTION, Map.of("input", input));

    assertThat(response.errors()).isEmpty();
    var request = (UpdateVoteOptionRequest) VOTING.calls().get(0).request();
    assertThat(request.getProjectsList()).isEmpty();
    assertThat(request.getExpectedVersion()).isEqualTo(4);
  }

  @Test
  void malformedArgumentsNeverReachTheBackend() {
    IDENTITY.respond(Operations.me(1));
    Map<String, Object> badVersion =
        Map.of(
            "input",
            Map.of("commandId", Operations.COMMAND, "processId", REF, "expectedVersion", 0));
    Map<String, Object> badId =
        Map.of("input", Map.of("commandId", "nope", "processId", REF, "expectedVersion", 1));

    assertThat(client.post(ISSUER.accessToken(), CLOSE, badVersion).errors().toString())
        .contains("VALIDATION_FAILED");
    assertThat(client.post(ISSUER.accessToken(), CLOSE, badId).errors().toString())
        .contains("VALIDATION_FAILED");
    assertThat(client.post(ISSUER.accessToken(), GET, Map.of("id", "nope")).errors().toString())
        .contains("VALIDATION_FAILED");
    assertThat(VOTING.calls()).isEmpty();
  }

  @Test
  void anonymousCallersNeverReachTheBackend() {
    var read = client.post(null, LIST, Map.of());
    var write = client.post(null, CLOSE, closeInput());

    assertThat(read.errors().toString()).contains("UNAUTHENTICATED");
    assertThat(write.errors().toString()).contains("UNAUTHENTICATED");
    assertThat(VOTING.calls()).isEmpty();
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void aBackendRejectionIsMappedWithoutLeakingItsDetail() {
    IDENTITY.respond(Operations.me(1));
    VOTING.fail(Status.FAILED_PRECONDITION);

    var response = client.post(ISSUER.accessToken(), CLOSE, closeInput());

    assertThat(response.errors().toString())
        .contains("PRECONDITION_FAILED")
        .doesNotContain("secret-backend-detail");
  }
}
