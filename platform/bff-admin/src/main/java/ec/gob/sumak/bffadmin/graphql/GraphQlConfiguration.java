package ec.gob.sumak.bffadmin.graphql;

import graphql.analysis.FieldComplexityCalculator;
import graphql.analysis.MaxQueryComplexityInstrumentation;
import graphql.analysis.MaxQueryDepthInstrumentation;
import graphql.execution.instrumentation.Instrumentation;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.graphql.autoconfigure.GraphQlSourceBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;

@Configuration(proxyBeanMethods = false)
class GraphQlConfiguration {
  /** Cost of a root field, which is one backend call. */
  private static final int OPERATION_COST = 100;

  /** Replaces the default schema location: the contracts must be merged before they load. */
  @Bean
  GraphQlSourceBuilderCustomizer contractSchema(
      @Value("${SUMAK_ENV:}") String environment,
      @Value("${SUMAK_LOCAL_REGISTRATION:false}") boolean local) {
    var schema =
        ContractSchema.load("qa".equals(environment) || (local && "dev".equals(environment)));
    return builder -> builder.schemaResources(schema);
  }

  @Bean
  RuntimeWiringConfigurer scalars() {
    return wiring -> wiring.scalar(DateTimeScalar.TYPE);
  }

  @Bean
  Instrumentation depthLimit(@Value("${sumak.bff-admin.graphql.max-depth}") int maxDepth) {
    return new MaxQueryDepthInstrumentation(maxDepth);
  }

  @Bean
  Instrumentation complexityLimit(
      @Value("${sumak.bff-admin.graphql.max-complexity}") int maxComplexity) {
    return new MaxQueryComplexityInstrumentation(maxComplexity, complexity());
  }

  /**
   * One per field; a root field adds the operation cost and a list of accounts multiplies its
   * selection by the requested page size.
   */
  private static FieldComplexityCalculator complexity() {
    var roots = List.of("Query", "Mutation");
    return (field, children) -> {
      if (!roots.contains(field.getParentType().getName())) {
        return 1 + children;
      }
      int items = 1;
      if (field.getArguments().get("first") instanceof Integer first) {
        // Out of range values are rejected by the resolver; they must not lower or overflow cost.
        items = Math.max(1, Math.min(first, IdentityRequests.MAX_PAGE_SIZE));
      }
      return OPERATION_COST + items * children;
    };
  }

  @Bean
  CorsOriginPolicy corsOriginPolicy(
      @Value("${spring.graphql.cors.allowed-origins:}") List<String> origins) {
    return new CorsOriginPolicy(origins);
  }

  /** Fails startup on a wildcard or anything that is not an exact origin. */
  record CorsOriginPolicy(List<String> origins) {
    CorsOriginPolicy {
      if (!origins.stream().allMatch(origin -> origin.matches("https?://[^/*\\s]+"))) {
        throw new IllegalArgumentException("CORS accepts exact origins only");
      }
    }
  }
}
