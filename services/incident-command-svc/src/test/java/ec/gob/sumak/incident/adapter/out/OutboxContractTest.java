package ec.gob.sumak.incident.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.incident.domain.GeoPoint;
import ec.gob.sumak.incident.domain.Incident;
import ec.gob.sumak.incident.domain.IncidentStatus;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.json.JsonMapper;

/** Producer side of contracts/events/incident-v1: required fields, limits and topics. */
class OutboxContractTest {
  private static final Path CONTRACT = Path.of("../../contracts/events/incident-v1.asyncapi.yaml");

  private final List<String> envelopes = new ArrayList<>();
  private final PostgresOutboxStore outbox =
      new PostgresOutboxStore(
          new JdbcTemplate() {
            @Override
            public int update(String sql, Object... args) {
              envelopes.add((String) args[6]);
              return 1;
            }
          });

  private static Incident incident() {
    var now = Instant.parse("2026-12-19T12:00:00Z");
    return new Incident(
        UUID.randomUUID(),
        UUID.randomUUID(),
        null,
        "ROAD",
        "synthetic summary",
        "synthetic description",
        null,
        IncidentStatus.VALIDATING,
        null,
        UUID.randomUUID(),
        1,
        now,
        now);
  }

  @SuppressWarnings("unchecked")
  private static <T> T at(Object node, String... path) {
    for (String key : path) {
      node = ((Map<String, Object>) node).get(key);
    }
    return (T) node;
  }

  private static List<String> required(String schema) throws IOException {
    Object document = new Yaml().load(Files.readString(CONTRACT));
    Map<String, Object> schemas = at(document, "components", "schemas");
    var names = new ArrayList<String>(at(schemas, "EventEnvelope", "required"));
    List<Map<String, Object>> parts = at(schemas, schema, "allOf");
    names.addAll(at(parts.get(1), "required"));
    return names;
  }

  private static Map<?, ?> json(String envelope) {
    return JsonMapper.builder().build().readValue(envelope, Map.class);
  }

  @Test
  void incidentReportedCarriesTheRequiredFieldsAndThePoint() throws IOException {
    outbox.incidentReported(incident(), new GeoPoint(-0.25, -79.17, 8));

    var body = json(envelopes.get(0));
    assertThat(body.keySet().stream().map(String::valueOf))
        .containsExactlyInAnyOrderElementsOf(required("IncidentReported"));
    assertThat(((Map<?, ?>) body.get("location")).keySet().stream().map(String::valueOf))
        .containsExactlyInAnyOrder("latitude", "longitude", "accuracyMeters");
  }

  @Test
  void statusChangedCarriesNoPointAndAReasonOnlyWhenRejected() throws IOException {
    outbox.statusChanged(incident().accept(UUID.randomUUID(), Instant.now()));
    outbox.statusChanged(incident().reject("OUTSIDE_TERRITORY", Instant.now()));

    assertThat(json(envelopes.get(0)).keySet().stream().map(String::valueOf))
        .containsExactlyInAnyOrderElementsOf(required("IncidentStatusChanged"));
    assertThat(envelopes.get(0)).contains("\"status\":\"ACCEPTED\"").doesNotContain("latitude");
    assertThat(envelopes.get(1))
        .contains("\"status\":\"REJECTED\"", "\"reasonCode\":\"OUTSIDE_TERRITORY\"")
        .doesNotContain("latitude");
  }

  @Test
  void defaultTopicsMatchTheContractAddresses() throws IOException {
    var application = Files.readString(Path.of("src/main/resources/application.yml"));
    Object document = new Yaml().load(Files.readString(CONTRACT));
    for (String channel : new String[] {"incidentReported", "incidentStatusChanged"}) {
      assertThat(application).contains((String) at(document, "channels", channel, "address"));
    }
  }
}
