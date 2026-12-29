package ec.gob.sumak.votetally.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Static guard of the V1 migration; runs without Docker. PostgreSQL behavior is in the ITs. */
class VoteTallySchemaTest {
  private static String sql() throws IOException {
    try (var in =
        VoteTallySchemaTest.class
            .getClassLoader()
            .getResourceAsStream("db/migration/V1__create_vote_tally_schema.sql")) {
      assertThat(in).as("V1 migration on the classpath").isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
    }
  }

  @Test
  void createsTheFourTablesOnly() throws IOException {
    var sql = sql();
    for (var table :
        new String[] {
          "vote_tally_run", "vote_results_view", "outbox_event", "idempotency_record"
        }) {
      assertThat(sql).contains("CREATE TABLE " + table + " (");
    }
    assertThat(sql).doesNotContain("inbox_event").doesNotContain("vote_close_report");
  }

  @Test
  void declaresUniquenessAndChecks() throws IOException {
    var sql = sql();
    assertThat(sql)
        .contains("UNIQUE (process_ref, seal_version, algorithm_version)")
        .contains("PRIMARY KEY (scope_key, operation, command_id)")
        .contains("UNIQUE (tally_run_id, option_ref, territory_key)")
        .contains("votes <= weighted_points")
        .contains("weighted_points <= 3 * votes")
        .contains("ballot_count >= 0")
        .contains("'PENDING', 'RUNNING', 'VERIFIED', 'FAILED', 'PUBLISHED'");
  }

  @Test
  void storesNoVoterOrBallotData() throws IOException {
    var sql = sql().toLowerCase();
    for (var forbidden : new String[] {"citizen", "voter", "token", "cedula", "credential"}) {
      assertThat(sql).as(forbidden).doesNotContain(forbidden);
    }
  }
}
