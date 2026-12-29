package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.EnumDescriptor;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import ec.gob.sumak.contracts.auth.v1.AccountSummary;
import ec.gob.sumak.contracts.auth.v1.AssignInstitutionalRolesRequest;
import ec.gob.sumak.contracts.auth.v1.InstitutionalRole;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUser;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUserStatus;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersRequest;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersResponse;
import ec.gob.sumak.contracts.auth.v1.LinkInstitutionalUserRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import ec.gob.sumak.contracts.auth.v1.RoleAssignment;
import ec.gob.sumak.contracts.auth.v1.SetInstitutionalUserStatusRequest;
import ec.gob.sumak.contracts.config.v1.AgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.AgeThresholdsResponse;
import ec.gob.sumak.contracts.config.v1.ConfigurationRequest;
import ec.gob.sumak.contracts.config.v1.ConfigurationState;
import ec.gob.sumak.contracts.config.v1.Feature;
import ec.gob.sumak.contracts.config.v1.FeatureAvailabilityRequest;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsResponse;
import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLEnumValueDefinition;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLList;
import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLType;
import graphql.schema.GraphQLTypeUtil;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.graphql.execution.GraphQlSource;

/**
 * SCRUM-73: the loaded GraphQL schema and the generated Protobuf descriptors describe the same
 * data. Names match as camelCase to snake_case; a field added on one side only fails.
 *
 * <p>Documented exceptions: every request message has {@code context} (call metadata set by the
 * BFF, never a client argument); the {@code institutionalUsers} page is a connection in GraphQL
 * ({@code edges.node} is {@code users}, {@code pageInfo} holds {@code end_cursor} and {@code
 * has_next_page}, and {@code edges.cursor} has no wire field); enum values carry a prefix and an
 * {@code UNSPECIFIED} zero value only in Protobuf; GraphQL {@code Int} carries {@code int64}
 * versions (narrowed by the BFF); {@code keys} is a repeated string. Nullability is not compared.
 */
class ProtobufParityTest extends ComponentTest {
  /** Proto request field without a GraphQL counterpart. */
  private static final Set<String> REQUEST_ONLY = Set.of("context");

  @Autowired GraphQlSource graphQl;

  @Test
  void enumValuesAreEqual() {
    assertEnum("InstitutionalRole", InstitutionalRole.getDescriptor(), "INSTITUTIONAL_ROLE_");
    assertEnum(
        "InstitutionalUserStatus",
        InstitutionalUserStatus.getDescriptor(),
        "INSTITUTIONAL_USER_STATUS_");
  }

  @Test
  void outputTypesMatchTheirMessages() {
    assertObject("RoleAssignment", RoleAssignment.getDescriptor());
    assertObject("InstitutionalUser", InstitutionalUser.getDescriptor());
    assertObject("AccountSummary", AccountSummary.getDescriptor());
    assertObject("AdminIdentity", MyAdminIdentityResponse.getDescriptor());
  }

  @Test
  void mutationInputsMatchTheirRequests() {
    assertInput(
        "LinkInstitutionalUserInput", LinkInstitutionalUserRequest.getDescriptor(), REQUEST_ONLY);
    assertInput(
        "AssignInstitutionalRolesInput",
        AssignInstitutionalRolesRequest.getDescriptor(),
        REQUEST_ONLY);
    assertInput(
        "SetInstitutionalUserStatusInput",
        SetInstitutionalUserStatusRequest.getDescriptor(),
        REQUEST_ONLY);
    assertInput("RoleScopeInput", RoleAssignment.getDescriptor(), Set.of());
  }

  @Test
  void queryArgumentsAndPageMatchTheirMessages() {
    var query = graphQl.schema().getQueryType();
    var arguments = new LinkedHashMap<String, GraphQLType>();
    query
        .getFieldDefinition("institutionalUsers")
        .getArguments()
        .forEach(argument -> arguments.put(argument.getName(), argument.getType()));
    assertFields(arguments, InstitutionalUsersRequest.getDescriptor(), REQUEST_ONLY);
    assertThat(query.getFieldDefinition("myAdminIdentity").getArguments()).isEmpty();
    assertFields(Map.of(), MyAdminIdentityRequest.getDescriptor(), REQUEST_ONLY);

    var page = new LinkedHashMap<>(outputFields("PageInfo"));
    var edge = outputFields("AccountSummaryEdge");
    assertThat(edge).containsOnlyKeys("cursor", "node");
    assertThat(outputFields("AccountSummaryConnection")).containsOnlyKeys("edges", "pageInfo");
    page.put("users", GraphQLList.list(edge.get("node")));
    assertFields(page, InstitutionalUsersResponse.getDescriptor(), Set.of());
  }

  @Test
  void configurationContractMatchesItsMessages() {
    assertEnum("ConfigurationState", ConfigurationState.getDescriptor(), "CONFIGURATION_STATE_");
    assertObject(
        "ParameterVersion", ec.gob.sumak.contracts.config.v1.ParameterVersion.getDescriptor());
    assertObject("AgeThresholds", AgeThresholdsResponse.getDescriptor());
    assertObject("AgeThresholdsUpdate", UpdateAgeThresholdsResponse.getDescriptor());
    assertObject("FeatureAvailability", Feature.getDescriptor());
    assertInput(
        "UpdateAgeThresholdsInput", UpdateAgeThresholdsRequest.getDescriptor(), REQUEST_ONLY);
    assertArguments("configuration", ConfigurationRequest.getDescriptor());
    assertArguments("ageThresholds", AgeThresholdsRequest.getDescriptor());
    assertArguments("featureAvailability", FeatureAvailabilityRequest.getDescriptor());
  }

  @Test
  void mediaContractMatchesItsMessages() {
    assertInput(
        "CreateUploadIntentInput",
        ec.gob.sumak.contracts.media.v1.CreateUploadIntentRequest.getDescriptor(),
        REQUEST_ONLY);
    assertInput(
        "ConfirmMediaUploadInput",
        ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadRequest.getDescriptor(),
        REQUEST_ONLY);
    // headers is a map on the wire and a list of name/value pairs in GraphQL.
    assertThat(outputFields("UploadIntent").keySet())
        .extracting(ProtobufParityTest::snakeCase)
        .containsExactlyInAnyOrderElementsOf(
            ec.gob.sumak.contracts.media.v1.CreateUploadIntentResponse.getDescriptor()
                .getFields()
                .stream()
                .map(FieldDescriptor::getName)
                .toList());
    assertThat(outputFields("UploadHeader")).containsOnlyKeys("name", "value");
    // The media version stays internal: the client confirms by intent, not by version.
    var confirmed =
        ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadResponse.getDescriptor()
            .getFields()
            .stream()
            .map(FieldDescriptor::getName)
            .filter(name -> !name.equals("version"))
            .toList();
    assertThat(outputFields("MediaUploadConfirmation").keySet())
        .extracting(ProtobufParityTest::snakeCase)
        .containsExactlyInAnyOrderElementsOf(confirmed);
    assertEnumValues("MediaResourceKind", Set.of("INCIDENT"));
  }

  private void assertEnumValues(String type, Set<String> expected) {
    assertThat(((GraphQLEnumType) graphQl.schema().getType(type)).getValues())
        .extracting(GraphQLEnumValueDefinition::getName)
        .containsExactlyInAnyOrderElementsOf(expected);
  }

  private void assertArguments(String query, Descriptor request) {
    var arguments = new LinkedHashMap<String, GraphQLType>();
    graphQl
        .schema()
        .getQueryType()
        .getFieldDefinition(query)
        .getArguments()
        .forEach(argument -> arguments.put(argument.getName(), argument.getType()));
    assertFields(arguments, request, REQUEST_ONLY);
  }

  private void assertEnum(String type, EnumDescriptor descriptor, String prefix) {
    var contract = (GraphQLEnumType) graphQl.schema().getType(type);
    assertThat(descriptor.findValueByNumber(0).getName()).isEqualTo(prefix + "UNSPECIFIED");
    assertThat(descriptor.getValues())
        .filteredOn(value -> value.getNumber() != 0)
        .extracting(EnumValueDescriptor::getName)
        .containsExactlyInAnyOrderElementsOf(
            contract.getValues().stream()
                .map(GraphQLEnumValueDefinition::getName)
                .map(prefix::concat)
                .toList());
  }

  private void assertObject(String type, Descriptor message) {
    assertFields(outputFields(type), message, Set.of());
  }

  private Map<String, GraphQLType> outputFields(String type) {
    var fields = new LinkedHashMap<String, GraphQLType>();
    ((GraphQLObjectType) graphQl.schema().getType(type))
        .getFieldDefinitions()
        .forEach(field -> fields.put(field.getName(), field.getType()));
    return fields;
  }

  private void assertInput(String type, Descriptor message, Set<String> protoOnly) {
    var fields = new LinkedHashMap<String, GraphQLType>();
    ((GraphQLInputObjectType) graphQl.schema().getType(type))
        .getFieldDefinitions()
        .forEach(field -> fields.put(field.getName(), field.getType()));
    assertFields(fields, message, protoOnly);
  }

  private static void assertFields(
      Map<String, GraphQLType> fields, Descriptor message, Set<String> protoOnly) {
    var wire = new LinkedHashMap<String, FieldDescriptor>();
    message.getFields().forEach(field -> wire.put(field.getName(), field));
    assertThat(wire.keySet()).as(message.getName()).containsAll(protoOnly);
    wire.keySet().removeAll(protoOnly);

    assertThat(fields.keySet().stream().map(ProtobufParityTest::snakeCase).toList())
        .as(message.getName())
        .containsExactlyInAnyOrderElementsOf(wire.keySet());
    fields.forEach(
        (name, type) ->
            assertKind(message.getName() + "." + name, type, wire.get(snakeCase(name))));
  }

  private static void assertKind(String path, GraphQLType type, FieldDescriptor field) {
    var nullable = GraphQLTypeUtil.unwrapNonNull(type);
    assertThat(field.isRepeated())
        .as("%s is a list", path)
        .isEqualTo(GraphQLTypeUtil.isList(nullable));
    String name = ((GraphQLNamedType) GraphQLTypeUtil.unwrapAll(type)).getName();
    String wire =
        switch (field.getJavaType()) {
          case MESSAGE -> field.getMessageType().getFullName();
          case ENUM -> field.getEnumType().getName();
          default -> field.getType().name();
        };
    var expected =
        switch (name) {
          case "ID", "String" -> Set.of("STRING");
          case "Int" -> Set.of("INT32", "INT64");
          case "Boolean" -> Set.of("BOOL");
          case "DateTime" -> Set.of("google.protobuf.Timestamp");
          case "MediaResourceKind" -> Set.of("STRING");
          case "RoleAssignment", "RoleScopeInput" -> Set.of("sumak.auth.v1.RoleAssignment");
          case "AccountSummary" -> Set.of("sumak.auth.v1.AccountSummary");
          default -> Set.of(name);
        };
    assertThat(wire).as(path).isIn(expected);
  }

  private static String snakeCase(String name) {
    return name.replaceAll("([A-Z])", "_$1").toLowerCase(java.util.Locale.ROOT);
  }
}
