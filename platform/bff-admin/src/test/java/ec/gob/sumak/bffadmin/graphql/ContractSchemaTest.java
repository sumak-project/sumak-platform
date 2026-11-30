package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import graphql.schema.idl.SchemaParser;
import java.util.List;
import org.junit.jupiter.api.Test;

/** SCRUM-81: shared declarations are joined only when they agree. */
class ContractSchemaTest {
  private static final String FIRST = "scalar DateTime type Query { first: DateTime }";

  @Test
  void repeatedRootFieldsAndDeclarationsBecomeOneSchema() {
    var merged =
        ContractSchema.merge(
            List.of(FIRST, "\"described\" scalar DateTime type Query { second: DateTime }"));

    var registry = new SchemaParser().parse(merged);
    assertThat(registry.objectTypeExtensions()).containsOnlyKeys("Query");
    assertThat(registry.scalars()).containsKey("DateTime");
  }

  @Test
  void differentDeclarationsFail() {
    assertThatThrownBy(
            () ->
                ContractSchema.merge(
                    List.of(
                        "directive @a(name: String!) on FIELD_DEFINITION",
                        "directive @a(name: String) on FIELD_DEFINITION")))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aRepeatedDomainTypeOrRootFieldFailsToLoad() {
    for (String second :
        List.of("type Query { first: DateTime }", "type A { b: Int } type A { c: Int }")) {
      assertThatThrownBy(
              () -> {
                var registry =
                    new SchemaParser().parse(ContractSchema.merge(List.of(FIRST, second)));
                new graphql.schema.idl.SchemaGenerator()
                    .makeExecutableSchema(
                        registry,
                        graphql.schema.idl.RuntimeWiring.newRuntimeWiring()
                            .scalar(DateTimeScalar.TYPE)
                            .build());
              })
          .isInstanceOf(graphql.schema.idl.errors.SchemaProblem.class);
    }
  }
}
