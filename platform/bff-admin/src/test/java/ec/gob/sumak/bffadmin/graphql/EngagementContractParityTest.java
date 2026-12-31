package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import ec.gob.sumak.contracts.engagement.v1.ActaBlockContent;
import ec.gob.sumak.contracts.engagement.v1.ActaContent;
import ec.gob.sumak.contracts.engagement.v1.ArchiveNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.AttendanceResponse;
import ec.gob.sumak.contracts.engagement.v1.ConfirmMeetingAttendanceRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.GetPublishedMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.ListMeetingsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListMeetingsResponse;
import ec.gob.sumak.contracts.engagement.v1.ListNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListNewsResponse;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedMeetingsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.LocalizedText;
import ec.gob.sumak.contracts.engagement.v1.MeetingCommandRequest;
import ec.gob.sumak.contracts.engagement.v1.MeetingCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.MeetingContent;
import ec.gob.sumak.contracts.engagement.v1.MeetingView;
import ec.gob.sumak.contracts.engagement.v1.NewsBlockContent;
import ec.gob.sumak.contracts.engagement.v1.NewsCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.NewsContent;
import ec.gob.sumak.contracts.engagement.v1.NewsView;
import ec.gob.sumak.contracts.engagement.v1.PublishNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.SetMeetingActaRequest;
import ec.gob.sumak.contracts.engagement.v1.UpdateMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.UpdateNewsRequest;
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
 * SCRUM-440: the engagement GraphQL contract and the EngagementService Protobuf messages describe
 * the same data. Names match as camelCase to snake_case, repeated fields are lists and nested
 * messages map to the paired GraphQL type. Documented exceptions: enums (status, block kind) are
 * strings on the wire (block kind in lowercase); {@code Int} carries {@code int32} and {@code
 * int64}; {@code newsArticle(id)} is {@code news_id}. Nullability is not compared.
 */
class EngagementContractParityTest extends ComponentTest {
  private static final Map<String, List<Descriptor>> PAIRS =
      Map.ofEntries(
          Map.entry("NewsArticle", List.of(NewsView.getDescriptor())),
          Map.entry("NewsContent", List.of(NewsContent.getDescriptor())),
          Map.entry("NewsContentInput", List.of(NewsContent.getDescriptor())),
          Map.entry("LocalizedText", List.of(LocalizedText.getDescriptor())),
          Map.entry("LocalizedTextInput", List.of(LocalizedText.getDescriptor())),
          Map.entry("NewsBlock", List.of(NewsBlockContent.getDescriptor())),
          Map.entry("NewsBlockInput", List.of(NewsBlockContent.getDescriptor())),
          Map.entry("NewsPage", List.of(ListNewsResponse.getDescriptor())),
          Map.entry("NewsCommand", List.of(NewsCommandResponse.getDescriptor())),
          Map.entry("CreateNewsInput", List.of(CreateNewsRequest.getDescriptor())),
          Map.entry("UpdateNewsInput", List.of(UpdateNewsRequest.getDescriptor())),
          Map.entry(
              "NewsCommandInput",
              List.of(PublishNewsRequest.getDescriptor(), ArchiveNewsRequest.getDescriptor())),
          Map.entry("Meeting", List.of(MeetingView.getDescriptor())),
          Map.entry("MeetingContent", List.of(MeetingContent.getDescriptor())),
          Map.entry("MeetingContentInput", List.of(MeetingContent.getDescriptor())),
          Map.entry("Acta", List.of(ActaContent.getDescriptor())),
          Map.entry("ActaInput", List.of(ActaContent.getDescriptor())),
          Map.entry("ActaBlock", List.of(ActaBlockContent.getDescriptor())),
          Map.entry("ActaBlockInput", List.of(ActaBlockContent.getDescriptor())),
          Map.entry("MeetingPage", List.of(ListMeetingsResponse.getDescriptor())),
          Map.entry("MeetingCommand", List.of(MeetingCommandResponse.getDescriptor())),
          Map.entry("MeetingAttendance", List.of(AttendanceResponse.getDescriptor())),
          Map.entry("CreateMeetingInput", List.of(CreateMeetingRequest.getDescriptor())),
          Map.entry("UpdateMeetingInput", List.of(UpdateMeetingRequest.getDescriptor())),
          Map.entry("SetMeetingActaInput", List.of(SetMeetingActaRequest.getDescriptor())),
          Map.entry("MeetingCommandInput", List.of(MeetingCommandRequest.getDescriptor())));

  @Autowired GraphQlSource graphQl;

  @Test
  void everyEngagementTypeMatchesItsMessages() {
    PAIRS.forEach(
        (type, messages) -> messages.forEach(message -> assertFields(type, fields(type), message)));
  }

  @Test
  void queryArgumentsMatchTheirRequests() {
    assertArguments("news", ListPublishedNewsRequest.getDescriptor());
    assertArguments("managedNews", ListNewsRequest.getDescriptor());
    for (var query : List.of("newsArticle", "managedNewsArticle")) {
      assertThat(graphQl.schema().getQueryType().getFieldDefinition(query).getArguments())
          .extracting(argument -> argument.getName())
          .containsExactly("id");
    }
  }

  @Test
  void meetingQueryArgumentsMatchTheirRequestsExceptTheCallerReference() {
    // attendee_ref is never an argument: bff-admin takes it from the verified token subject.
    assertArguments("meetings", ListPublishedMeetingsRequest.getDescriptor(), "attendee_ref");
    assertArguments("managedMeetings", ListMeetingsRequest.getDescriptor());
    for (var query : List.of("meeting", "managedMeeting")) {
      assertThat(graphQl.schema().getQueryType().getFieldDefinition(query).getArguments())
          .extracting(argument -> argument.getName())
          .containsExactly("id");
    }
    assertThat(GetPublishedMeetingRequest.getDescriptor().getFields())
        .extracting(FieldDescriptor::getName)
        .containsExactly("meeting_id", "attendee_ref");
    assertThat(
            graphQl
                .schema()
                .getMutationType()
                .getFieldDefinition("confirmMeetingAttendance")
                .getArguments())
        .extracting(argument -> argument.getName())
        .containsExactly("meetingId");
    assertThat(ConfirmMeetingAttendanceRequest.getDescriptor().getFields())
        .extracting(FieldDescriptor::getName)
        .containsExactly("meeting_id", "attendee_ref");
  }

  @Test
  void everyMeetingMutationHasItsRpc() {
    var mutations =
        graphQl.schema().getMutationType().getFieldDefinitions().stream()
            .map(field -> field.getName())
            .toList();
    assertThat(mutations)
        .contains(
            "createMeeting",
            "updateMeeting",
            "publishMeeting",
            "cancelMeeting",
            "setMeetingActa",
            "publishMeetingActa",
            "confirmMeetingAttendance");
  }

  @Test
  void everyAdministrationMutationHasItsRpc() {
    var mutations =
        graphQl.schema().getMutationType().getFieldDefinitions().stream()
            .map(field -> field.getName())
            .toList();
    assertThat(mutations).contains("createNews", "updateNews", "publishNews", "archiveNews");
  }

  @Test
  void enumValuesMatchTheServiceVocabulary() {
    assertEnum("NewsStatus", Set.of("DRAFT", "PUBLISHED", "ARCHIVED"));
    assertEnum("NewsBlockKind", Set.of("PARAGRAPH", "QUOTE", "HEADING", "BULLET"));
    assertEnum("MeetingStatus", Set.of("DRAFT", "PUBLISHED", "CANCELLED"));
    assertEnum("ActaBlockKind", Set.of("PARAGRAPH", "QUOTE", "HEADING", "BULLET"));
  }

  private void assertArguments(String query, Descriptor request, String... notArguments) {
    var list = new LinkedHashMap<String, GraphQLType>();
    graphQl
        .schema()
        .getQueryType()
        .getFieldDefinition(query)
        .getArguments()
        .forEach(argument -> list.put(argument.getName(), argument.getType()));
    assertFields(query, list, request, notArguments);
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
      String path, Map<String, GraphQLType> fields, Descriptor message, String... skipped) {
    var wire = new LinkedHashMap<String, FieldDescriptor>();
    var skip = Set.of(skipped);
    message.getFields().stream()
        .filter(field -> !skip.contains(field.getName()))
        .forEach(field -> wire.put(field.getName(), field));
    assertThat(fields.keySet().stream().map(EngagementContractParityTest::snakeCase).toList())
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
                  case "ID",
                          "String",
                          "NewsStatus",
                          "NewsBlockKind",
                          "MeetingStatus",
                          "ActaBlockKind" ->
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
