package ec.gob.sumak.works.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.works.application.port.WorkChanged;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The stored WorkChanged payload and topic against {@code contracts/events/works-v1.asyncapi.yaml}.
 */
class WorkChangedContractTest {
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

  @Test
  void payloadAndTopicMatchTheContract() throws Exception {
    store.add(
        new WorkChanged(
            UUID.randomUUID(),
            Instant.parse("2026-12-31T10:00:00Z"),
            UUID.randomUUID(),
            3,
            UUID.randomUUID(),
            "PROGRESS_UPDATED",
            "IN_PROGRESS",
            new BigDecimal("45.00"),
            new BigDecimal("60.00")));
    Map<?, ?> payload =
        JsonMapper.builder().build().readValue((String) inserts.getLast()[6], Map.class);
    var contract = Files.readString(Path.of("../../contracts/events/works-v1.asyncapi.yaml"));

    assertThat(contract).contains("address: " + KafkaEventPublisher.CHANGED_TOPIC);
    payload.keySet().forEach(field -> assertThat(contract).contains(field + ":"));
    assertThat(java.util.Arrays.asList(inserts.getLast())).contains("WorkChanged");
    assertThat(payload.get("change")).isEqualTo("PROGRESS_UPDATED");
  }
}
