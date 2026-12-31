package ec.gob.sumak.engagement.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Static checks of the V2 migration and the meetings seed (PostgreSQL behaviour is in the IT). */
class MeetingSchemaTest {
  private static String resource(String path) throws IOException {
    try (var in = MeetingSchemaTest.class.getClassLoader().getResourceAsStream(path)) {
      assertThat(in).as(path).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test
  void v2CreatesTheMeetingTablesWithTheirInvariants() throws IOException {
    var sql = resource("db/migration/V2__create_meetings_schema.sql");
    for (var table : new String[] {"meeting", "meeting_acta_block", "meeting_attendance"}) {
      assertThat(sql).contains("CREATE TABLE " + table + " ");
    }
    assertThat(sql).contains("status IN ('DRAFT', 'PUBLISHED', 'CANCELLED')");
    assertThat(sql).contains("status <> 'PUBLISHED' OR published_at IS NOT NULL");
    assertThat(sql).contains("PRIMARY KEY (meeting_id, attendee_ref)");
    assertThat(sql).contains("UNIQUE (meeting_id, position)");
    assertThat(sql).contains("attendance_count >= 0");
  }

  @Test
  void v2StoresNoCitizenDataAndHasNoCrossOwnerForeignKeys() throws IOException {
    var sql = resource("db/migration/V2__create_meetings_schema.sql");
    assertThat(sql.toLowerCase())
        .doesNotContain("cedula")
        .doesNotContain("latitude")
        .doesNotContain("gps")
        .doesNotContain("full_name");
    // Only the two in-service foreign keys, both to meeting; the media file is a plain UUID.
    assertThat(sql.split("REFERENCES", -1).length - 1).isEqualTo(2);
    assertThat(sql.split("REFERENCES meeting \\(id\\)", -1).length - 1).isEqualTo(2);
  }

  @Test
  void theMeetingSeedIsOptInSyntheticAndIdempotent() throws IOException {
    assertThat(
            MeetingSchemaTest.class
                .getClassLoader()
                .getResource("db/migration/R__seed_synthetic_meetings.sql"))
        .isNull();
    var seed = resource("db/seed/R__seed_synthetic_meetings.sql");
    assertThat(seed).contains("SYNTHETIC").contains("ON CONFLICT (id) DO NOTHING");
    assertThat(seed.split("INSERT INTO meeting", -1).length - 1).isEqualTo(1);
    assertThat(seed).contains("Asamblea del Presupuesto Participativo");
    assertThat(seed).contains("Taller de Priorización de Obras 2027");
    assertThat(seed).contains("Rendición de Cuentas 2026");
  }
}
