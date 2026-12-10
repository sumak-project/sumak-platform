package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SCRUM-69: only exact CORS origins start. */
class CorsOriginPolicyTest {

  @ParameterizedTest
  @ValueSource(strings = {"*", "https://*.synthetic.example", "https://synthetic.example/path"})
  void inexactOriginsFailStartup(String origin) {
    assertThatThrownBy(() -> new GraphQlConfiguration.CorsOriginPolicy(List.of(origin)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
