package ec.gob.sumak.registry.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Static guard of the V2 migration; runs without Docker. The PostgreSQL behavior is in the IT. */
class RegistryValidationSchemaTest {
  private static String sql() throws IOException {
    try (var in =
        RegistryValidationSchemaTest.class
            .getClassLoader()
            .getResourceAsStream("db/migration/V2__create_registry_validation.sql")) {
      assertThat(in).as("V2 migration on the classpath").isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
    }
  }

  @Test
  void declaresTheTableUniquenessAndChecks() throws IOException {
    var sql = sql();
    assertThat(sql).contains("CREATE TABLE registry_validation (");
    assertThat(sql).contains("UNIQUE (request_key)");
    assertThat(sql).contains("REFERENCES registry_record (id)");
    assertThat(sql).contains("purpose IN ('REGISTRATION', 'VOTE', 'INCIDENT')");
    assertThat(sql).contains("decision IN ('ALLOW', 'DENY', 'PENDING')");
    assertThat(sql)
        .contains("decision <> 'ALLOW' OR (registry_id IS NOT NULL AND expires_at IS NOT NULL)");
    assertThat(sql).doesNotContain("ON DELETE CASCADE");
  }

  @Test
  void isAppendOnly() throws IOException {
    var sql = sql();
    assertThat(sql).contains("BEFORE UPDATE OR DELETE ON registry_validation");
    assertThat(sql).contains("RAISE EXCEPTION");
  }
}
