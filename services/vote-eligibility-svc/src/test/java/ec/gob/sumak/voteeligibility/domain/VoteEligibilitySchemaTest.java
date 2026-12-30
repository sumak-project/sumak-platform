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
}
