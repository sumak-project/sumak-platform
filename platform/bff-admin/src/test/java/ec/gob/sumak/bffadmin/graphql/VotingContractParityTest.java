package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import ec.gob.sumak.contracts.voteeligibility.v1.AddVoteOptionRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.CloseVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.CreateVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.ListVoteProcessesRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.OpenVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.OptionContent;
import ec.gob.sumak.contracts.voteeligibility.v1.ProcessContent;
import ec.gob.sumak.contracts.voteeligibility.v1.UpdateVoteOptionRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.UpdateVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionCommandResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionInput;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionView;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessCommandResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessView;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProjectInput;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProjectView;
import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLType;
import graphql.schema.GraphQLTypeUtil;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.graphql.execution.GraphQlSource;

/**
 * SCRUM-438: the voting content GraphQL contract and the VoteProcessAdmin Protobuf messages
 * describe the same data. Names match as camelCase to snake_case, repeated fields are lists and
 * nested messages map to the paired GraphQL type. Documented exceptions: enums (status, tint,
 * duration unit) are strings on the wire; {@code Int} carries {@code int32} and {@code int64};
 * {@code votingProcess(id)} is {@code process_id}; {@code openVotingProcess} also returns only the
 * process command (the snapshot hash stays internal). Nullability is not compared.
 */
class VotingContractParityTest extends ComponentTest {
  private static final Map<String, List<Descriptor>> PAIRS =
      Map.ofEntries(
          Map.entry("VotingProcess", List.of(VoteProcessView.getDescriptor())),
          Map.entry("VotingProcessContent", List.of(ProcessContent.getDescriptor())),
          Map.entry("VotingOption", List.of(VoteOptionView.getDescriptor())),
          Map.entry("VotingOptionContent", List.of(OptionContent.getDescriptor())),
          Map.entry("VotingProject", List.of(VoteProjectView.getDescriptor())),
          Map.entry("VotingProcessCommand", List.of(VoteProcessCommandResponse.getDescriptor())),
          Map.entry("VotingOptionCommand", List.of(VoteOptionCommandResponse.getDescriptor())),
          Map.entry("CreateVotingProcessInput", List.of(CreateVoteProcessRequest.getDescriptor())),
          Map.entry("VotingProcessContentInput", List.of(ProcessContent.getDescriptor())),
          Map.entry("VotingOptionInput", List.of(VoteOptionInput.getDescriptor())),
          Map.entry("VotingOptionContentInput", List.of(OptionContent.getDescriptor())),
          Map.entry("VotingProjectInput", List.of(VoteProjectInput.getDescriptor())),
          Map.entry("UpdateVotingProcessInput", List.of(UpdateVoteProcessRequest.getDescriptor())),
          Map.entry("AddVotingOptionInput", List.of(AddVoteOptionRequest.getDescriptor())),
          Map.entry("UpdateVotingOptionInput", List.of(UpdateVoteOptionRequest.getDescriptor())),
          Map.entry(
              "VotingProcessCommandInput",
              List.of(
                  OpenVoteProcessRequest.getDescriptor(),
                  CloseVoteProcessRequest.getDescriptor())));

  @Autowired GraphQlSource graphQl;

  @Test
  void everyVotingTypeMatchesItsMessages() {
    PAIRS.forEach(
        (type, messages) -> messages.forEach(message -> assertFields(type, fields(type), message)));
  }

  @Test
  void queryArgumentsMatchTheirRequests() {
    var list = new LinkedHashMap<String, GraphQLType>();
    graphQl
        .schema()
        .getQueryType()
        .getFieldDefinition("votingProcesses")
        .getArguments()
        .forEach(argument -> list.put(argument.getName(), argument.getType()));
    assertFields("votingProcesses", list, ListVoteProcessesRequest.getDescriptor());
    assertThat(graphQl.schema().getQueryType().getFieldDefinition("votingProcess").getArguments())
        .extracting(argument -> argument.getName())
        .containsExactly("id");
  }

  @Test
  void everyAdministrationMutationHasItsRpc() {
    var mutations =
        graphQl.schema().getMutationType().getFieldDefinitions().stream()
            .map(field -> field.getName())
            .toList();
    assertThat(mutations)
        .contains(
            "createVotingProcess",
            "updateVotingProcess",
            "addVotingOption",
            "updateVotingOption",
            "openVotingProcess",
            "closeVotingProcess");
  }

  @Test
  void enumValuesMatchTheServiceVocabulary() {
    assertEnum("VotingProcessStatus", Set.of("DRAFT", "OPEN", "CLOSED"));
    assertEnum("ProgramTint", Set.of("BLUE", "PINK", "TEAL", "GREEN", "ORANGE", "PURPLE"));
    assertEnum("DurationUnit", Set.of("MONTHS", "WEEKS"));
  }

  private void assertEnum(String type, Set<String> expected) {
    assertThat(
            ((GraphQLEnumType) graphQl.schema().getType(type))
                .getValues().stream().map(value -> value.getName()).toList())
        .containsExactlyInAnyOrderElementsOf(expected);
  }

  private Map<String, GraphQLType> fields(String type) {
    var fields = new LinkedHashMap<String, GraphQLType>();
    var named = graphQl.schema().getType(type);
    if (named instanceof GraphQLObjectType object) {
      object.getFieldDefinitions().forEach(field -> fields.put(field.getName(), field.getType()));
    } else {
      ((GraphQLInputObjectType) named)
          .getFieldDefinitions()
          .forEach(field -> fields.put(field.getName(), field.getType()));
    }
    return fields;
  }

  private static void assertFields(
      String path, Map<String, GraphQLType> fields, Descriptor message) {
    var wire = new LinkedHashMap<String, FieldDescriptor>();
    message.getFields().forEach(field -> wire.put(field.getName(), field));
    assertThat(fields.keySet().stream().map(VotingContractParityTest::snakeCase).toList())
        .as(path + " vs " + message.getName())
        .containsExactlyInAnyOrderElementsOf(wire.keySet());
    fields.forEach(
        (name, type) -> {
          var field = wire.get(snakeCase(name));
          assertThat(field.isRepeated())
              .as("%s.%s is a list", path, name)
              .isEqualTo(GraphQLTypeUtil.isList(GraphQLTypeUtil.unwrapNonNull(type)));
          var graphqlName = ((GraphQLNamedType) GraphQLTypeUtil.unwrapAll(type)).getName();
          if (field.getJavaType() == FieldDescriptor.JavaType.MESSAGE
              && !field.getMessageType().getFullName().equals("google.protobuf.Timestamp")) {
            assertThat(PAIRS.get(graphqlName))
                .as("%s.%s nested type %s", path, name, graphqlName)
                .contains(field.getMessageType());
          } else {
            var expected =
                switch (graphqlName) {
                  case "ID", "String", "VotingProcessStatus", "ProgramTint", "DurationUnit" ->
                      Set.of("STRING");
                  case "Int" -> Set.of("INT32", "INT64");
                  case "Boolean" -> Set.of("BOOL");
                  case "DateTime" -> Set.of("MESSAGE");
                  default -> Set.of(graphqlName);
                };
            assertThat(field.getType().name()).as("%s.%s", path, name).isIn(expected);
          }
        });
  }

  private static String snakeCase(String name) {
    return name.replaceAll("([A-Z])", "_$1").toLowerCase(java.util.Locale.ROOT);
  }
}
