package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.schema.GraphQLAppliedDirective;
import graphql.schema.GraphQLFieldDefinition;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.graphql.execution.GraphQlSource;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "SUMAK_ENV=qa")
class QaRegistrationSurfaceTest extends ComponentTest {
  @Autowired GraphQlSource graphQl;

  @Test
  void registrationIsTheOnlyUnscopedMutation() {
    List<GraphQLFieldDefinition> mutations =
        graphQl.schema().getMutationType().getFieldDefinitions();

    assertThat(mutations)
        .extracting(GraphQLFieldDefinition::getName)
        .contains("registerCitizen")
        .contains("registerMyDevice");
    assertThat(
            mutations.stream()
                .filter(field -> field.getAppliedDirective("requiresAction") == null)
                .filter(field -> field.getAppliedDirective("requiresInstitutionalScope") == null)
                .map(GraphQLFieldDefinition::getName))
        .containsExactly("registerCitizen");
    assertThat(
            mutations.stream()
                .filter(field -> field.getName().equals("registerCitizen"))
                .flatMap(field -> field.getAppliedDirectives().stream())
                .map(GraphQLAppliedDirective::getName))
        .doesNotContain("requiresInstitutionalScope");
  }
}
