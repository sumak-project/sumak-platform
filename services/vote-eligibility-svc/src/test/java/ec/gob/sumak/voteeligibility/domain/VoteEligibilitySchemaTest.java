package ec.gob.sumak.voteeligibility.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Static checks of the V1 migration text (the PostgreSQL behaviour is covered by the IT). */
class VoteEligibilitySchemaTest {
  private static String v1() throws IOException {
    try (var in =
        VoteEligibilitySchemaTest.class
            .getClassLoader()
            .getResourceAsStream("db/migration/V1__create_vote_eligibility_schema.sql")) {
      assertThat(in).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test
  void createsTheSlice1Tables() throws IOException {
    var sql = v1();
    for (var table :
        new String[] {
          "vote_process", "vote_option", "outbox_event", "inbox_event", "idempotency_record"
        }) {
      assertThat(sql).contains("CREATE TABLE " + table + " ");
    }
  }

  @Test
  void enforcesTheInvariantsInTheDatabase() throws IOException {
    var sql = v1();
    assertThat(sql).contains("CHECK (closes_at > opens_at)");
    assertThat(sql).contains("UNIQUE (process_id, program_ref)");
    assertThat(sql).contains("status IN ('DRAFT', 'OPEN', 'CLOSED')");
  }

  @Test
  void storesNoVoterData() throws IOException {
    assertThat(v1().toLowerCase())
        .doesNotContain("cedula")
        .doesNotContain("document")
        .doesNotContain("pseudonym")
        .doesNotContain("latitude")
        .doesNotContain("gps")
        .doesNotContain("birth");
  }

  @Test
  void hasNoCrossOwnerForeignKeys() throws IOException {
    var sql = v1();
    var references = sql.split("REFERENCES", -1).length - 1;
    assertThat(references).isEqualTo(1); // vote_option -> vote_process only
    assertThat(sql).contains("REFERENCES vote_process (id)");
  }

  private static String v2() throws IOException {
    try (var in =
        VoteEligibilitySchemaTest.class
            .getClassLoader()
            .getResourceAsStream("db/migration/V2__add_vote_process_snapshot_hash.sql")) {
      assertThat(in).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test
  void v2AddsTheSnapshotHashAndRequiresItOnceOpen() throws IOException {
    var sql = v2();
    assertThat(sql).contains("ALTER TABLE vote_process");
    assertThat(sql).contains("snapshot_hash CHAR(64)");
    assertThat(sql).contains("status = 'DRAFT' OR snapshot_hash IS NOT NULL");
    assertThat(sql).contains("snapshot_hash ~ '^[0-9a-f]{64}$'");
    assertThat(sql.toLowerCase()).doesNotContain("references");
  }

  private static String resource(String path) throws IOException {
    try (var in = VoteEligibilitySchemaTest.class.getClassLoader().getResourceAsStream(path)) {
      assertThat(in).as(path).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test
  void v3AddsPresentationColumnsAndTheProjectTable() throws IOException {
    var sql = resource("db/migration/V3__add_vote_content_presentation.sql");
    assertThat(sql).contains("ALTER TABLE vote_option").contains("ALTER TABLE vote_process");
    assertThat(sql).contains("CREATE TABLE vote_option_project ");
    assertThat(sql).contains("name_es").contains("name_ki").contains("label_ki");
    assertThat(sql).contains("tint IN ('BLUE', 'PINK', 'TEAL', 'GREEN', 'ORANGE', 'PURPLE')");
    assertThat(sql).contains("duration_unit IN ('MONTHS', 'WEEKS')");
    assertThat(sql.split("REFERENCES", -1).length - 1)
        .isEqualTo(1); // only option_id -> vote_option
    assertThat(sql.toLowerCase()).doesNotContain("cedula").doesNotContain("gps");
  }

  @Test
  void theSyntheticSeedLivesOutsideTheDefaultMigrationLocation() throws IOException {
    var seed = resource("db/seed/R__seed_synthetic_vote_content.sql");
    assertThat(seed).contains("SYNTHETIC").contains("ON CONFLICT (id) DO NOTHING");
    assertThat(seed).contains("INSERT INTO vote_option_project");
    assertThat(
            VoteEligibilitySchemaTest.class
                .getClassLoader()
                .getResource("db/migration/R__seed_synthetic_vote_content.sql"))
        .isNull();
  }
}
