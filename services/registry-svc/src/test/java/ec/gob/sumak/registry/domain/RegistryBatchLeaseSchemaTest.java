package ec.gob.sumak.registry.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Static guard of the V3 migration; runs without Docker. PostgreSQL behavior is in the IT. */
class RegistryBatchLeaseSchemaTest {
  private static String sql() throws IOException {
    try (var in =
        RegistryBatchLeaseSchemaTest.class
            .getClassLoader()
            .getResourceAsStream("db/migration/V3__add_batch_lease_and_record_key_id.sql")) {
      assertThat(in).as("V3 migration on the classpath").isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
    }
  }

  @Test
  void addsNullableKeyColumnsToRecords() throws IOException {
    var sql = sql();
    assertThat(sql).contains("ALTER TABLE registry_record ADD COLUMN key_id VARCHAR(80)");
    assertThat(sql).contains("ADD COLUMN cipher_version SMALLINT");
    assertThat(sql).doesNotContain("key_id VARCHAR(80) NOT NULL");
  }

  @Test
  void addsLeaseColumnsToBatches() throws IOException {
    var sql = sql();
    assertThat(sql).contains("ALTER TABLE registry_import_batch");
    assertThat(sql).contains("ADD COLUMN claimed_by VARCHAR(80)");
    assertThat(sql).contains("ADD COLUMN lease_until TIMESTAMPTZ");
    assertThat(sql).contains("ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0");
    assertThat(sql).contains("ADD COLUMN reject_reason VARCHAR(40)");
  }

  @Test
  void isForwardOnly() throws IOException {
    assertThat(sql()).doesNotContain("DROP ").doesNotContain("CREATE TABLE");
  }
}
