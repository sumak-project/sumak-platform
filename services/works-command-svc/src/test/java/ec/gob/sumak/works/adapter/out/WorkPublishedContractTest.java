package ec.gob.sumak.works.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.works.application.port.WorkPublished;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** The stored payload and topic against {@code contracts/events/works-v1.asyncapi.yaml}. */
class WorkPublishedContractTest {
  private final ArrayList<Object[]> inserts = new ArrayList<>();
  private final PostgresOutboxStore store =
      new PostgresOutboxStore(
          new JdbcTemplate() {
            @Override
            public int update(String sql, Object... args) {
              inserts.add(args);
              return 1;
            }
          });

  private Map<?, ?> payload(UUID incident) {
    store.add(
        new WorkPublished(
            UUID.randomUUID(),
            Instant.parse("2026-12-19T10:00:00Z"),
            UUID.randomUUID(),
            2,
            UUID.randomUUID(),
            1,
            incident));
    return JsonMapper.builder().build().readValue((String) inserts.getLast()[6], Map.class);
  }

  @Test
  void payloadCarriesExactlyTheContractFields() {
    assertThat(payload(null).keySet().stream().map(String::valueOf))
        .containsExactlyInAnyOrder(
            "eventId",
            "occurredAt",
            "aggregateId",
            "aggregateVersion",
            "workRef",
            "parishRef",
            "publicationVersion");
    assertThat(payload(UUID.randomUUID()).containsKey("incidentRef")).isTrue();
  }

  @Test
  void topicAndFieldsAreDeclaredByTheContract() throws Exception {
    var contract = Files.readString(Path.of("../../contracts/events/works-v1.asyncapi.yaml"));

    assertThat(contract).contains("address: " + KafkaEventPublisher.TOPIC);
    payload(UUID.randomUUID())
        .keySet()
        .forEach(field -> assertThat(contract).contains(field + ":"));
  }
}
