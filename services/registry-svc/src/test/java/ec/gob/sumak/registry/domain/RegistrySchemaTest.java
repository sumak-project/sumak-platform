package ec.gob.sumak.registry.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Static guard of the V1 migration; runs without Docker. The PostgreSQL behavior is in the IT. */
class RegistrySchemaTest {
  private static String sql() throws IOException {
    try (var in =
        RegistrySchemaTest.class
            .getClassLoader()
            .getResourceAsStream("db/migration/V1__create_registry_schema.sql")) {
      assertThat(in).as("V1 migration on the classpath").isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
    }
  }

  @Test
  void createsTheFiveTablesAndNotValidation() throws IOException {
    var sql = sql();
    for (var table :
        new String[] {
          "registry_import_batch",
          "registry_record",
          "outbox_event",
          "inbox_event",
          "idempotency_record"
        }) {
      assertThat(sql).contains("CREATE TABLE " + table + " (");
    }
    assertThat(sql).doesNotContain("registry_validation");
  }

  @Test
  void declaresUniquenessAndChecks() throws IOException {
    var sql = sql();
    assertThat(sql).contains("UNIQUE (source_system, external_key)");
    assertThat(sql).contains("UNIQUE (batch_id, document_hmac)");
    assertThat(sql)
        .contains("row_count >= 0")
        .contains("accepted_count >= 0")
        .contains("rejected_count >= 0");
    assertThat(sql).contains("accepted_count + rejected_count <= row_count");
    assertThat(sql).contains("valid_until IS NULL OR valid_until >= valid_from");
    assertThat(sql).contains("REFERENCES registry_import_batch (id)");
    assertThat(sql).doesNotContain("ON DELETE CASCADE");
  }
}
