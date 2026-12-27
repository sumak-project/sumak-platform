package ec.gob.sumak.budget.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.budget.application.port.BudgetPublished;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** The stored payload and topic against {@code contracts/events/budget-v1.asyncapi.yaml}. */
class BudgetPublishedContractTest {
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

  private Map<?, ?> payload() {
    var at = Instant.parse("2026-12-27T10:00:00Z");
    store.add(new BudgetPublished(UUID.randomUUID(), at, UUID.randomUUID(), 2, 2026, 1, at));
    return JsonMapper.builder().build().readValue((String) inserts.getLast()[6], Map.class);
  }

  @Test
  void payloadCarriesExactlyTheContractFields() {
    assertThat(payload().keySet().stream().map(String::valueOf))
        .containsExactlyInAnyOrder(
            "eventId",
            "occurredAt",
            "aggregateId",
            "aggregateVersion",
            "budgetVersionRef",
            "year",
            "publicationVersion",
            "asOf");
  }

  @Test
  void topicAndFieldsAreDeclaredByTheContract() throws Exception {
    var contract = Files.readString(Path.of("../../contracts/events/budget-v1.asyncapi.yaml"));

    assertThat(contract).contains("address: " + KafkaEventPublisher.TOPIC);
    payload().keySet().forEach(field -> assertThat(contract).contains(field + ":"));
  }
}
