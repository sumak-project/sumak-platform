package ec.gob.sumak.notification.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.application.EventNotificationMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.json.JsonMapper;

/**
 * The consumer against the published contract ({@code contracts/events/incident-v1}): the fields it
 * requires and the statuses it allows are read from the contract, not restated here.
 */
class IncidentStatusChangedContractTest {
  private static final Path CONTRACT = Path.of("../../contracts/events/incident-v1.asyncapi.yaml");
  private static final UUID RECIPIENT = UUID.randomUUID();

  @SuppressWarnings("unchecked")
  private static <T> T at(Object node, String... path) {
    for (String key : path) {
      node = ((Map<String, Object>) node).get(key);
    }
    return (T) node;
  }

  private static Map<String, Object> schemas() throws IOException {
    Object document = new Yaml().load(Files.readString(CONTRACT));
    return at(document, "components", "schemas");
  }

  private static Map<String, Object> specific() throws IOException {
    List<Map<String, Object>> parts = at(schemas(), "IncidentStatusChanged", "allOf");
    return parts.get(1);
  }

  private static List<String> required() throws IOException {
    var names = new ArrayList<String>(at(schemas(), "EventEnvelope", "required"));
    names.addAll(at(specific(), "required"));
    return names;
  }

  private static Map<String, Object> envelope(String status) {
    var body = new LinkedHashMap<String, Object>();
    body.put("eventId", UUID.randomUUID().toString());
    body.put("occurredAt", "2026-12-19T12:00:00Z");
    body.put("aggregateId", UUID.randomUUID().toString());
    body.put("aggregateVersion", 2);
    body.put("incidentRef", body.get("aggregateId"));
    body.put("recipientRef", RECIPIENT.toString());
    body.put("status", status);
    return body;
  }

  private static byte[] bytes(Map<String, Object> body) {
    return JsonMapper.builder().build().writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
  }

  @Test
  void everyContractStatusIsMappedToANoticeForTheRecipient()
      throws IOException, MalformedEventException {
    List<String> statuses = at(specific(), "properties", "status", "enum");
    for (String status : statuses) {
      var body = envelope(status);
      assertThat(body.keySet()).containsExactlyInAnyOrderElementsOf(required());

      var event = EventEnvelopeParser.parse(bytes(body)).event().orElseThrow();
      var plan = new EventNotificationMapper().map(event).orElseThrow();

      assertThat(plan.templateCode()).isEqualTo("INCIDENT_STATUS_CHANGED");
      assertThat(plan.recipientRef()).isEqualTo(RECIPIENT);
      assertThat(plan.variables())
          .containsExactlyInAnyOrderEntriesOf(
              Map.of("occurred_at", "2026-12-19T12:00:00Z", "status", status));
    }
  }

  @Test
  void aMissingRequiredFieldIsMalformed() throws IOException {
    for (String field : required()) {
      var body = envelope("ACCEPTED");
      body.remove(field);
      assertThatThrownBy(() -> EventEnvelopeParser.parse(bytes(body)))
          .as(field)
          .isInstanceOf(MalformedEventException.class);
    }
  }

  @Test
  void invalidValuesAreMalformed() {
    Map.<String, Object>of(
            "status",
            "PENDING",
            "recipientRef",
            "someone",
            "incidentRef",
            "x",
            "aggregateVersion",
            0)
        .forEach(
            (field, value) -> {
              var body = envelope("ACCEPTED");
              body.put(field, value);
              assertThatThrownBy(() -> EventEnvelopeParser.parse(bytes(body)))
                  .as(field)
                  .isInstanceOf(MalformedEventException.class);
            });
  }
}
