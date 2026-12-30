package ec.gob.sumak.voteeligibility.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * The wire shape of VoteProcessPrepared (docs/11_Contratos/01: processRef, ruleVersion, hash,
 * version).
 */
class VoteProcessPreparedEventTest {
  @Test
  void payloadIsValidJsonWithOnlyProcessLevelFields() {
    var process = UUID.randomUUID();
    var rule = UUID.randomUUID();
    var eventId = UUID.randomUUID();
    var at = Instant.parse("2026-12-30T10:00:00Z");

    var event = VoteProcessPreparedEvent.of(eventId, process, rule, "f".repeat(64), 2L, at);

    assertThat(event.eventType()).isEqualTo("VoteProcessPrepared");
    assertThat(event.aggregateType()).isEqualTo("VoteProcess");
    assertThat(event.aggregateRef()).isEqualTo(process);
    assertThat(event.aggregateVersion()).isEqualTo(2L);
    assertThat(event.schemaVersion()).isEqualTo(1);
    var json = JsonMapper.builder().build().readTree(event.payload());
    var names = new java.util.HashSet<String>();
    json.propertyNames().forEach(names::add);
    assertThat(names)
        .isEqualTo(
            Set.of(
                "eventId",
                "occurredAt",
                "aggregateId",
                "aggregateVersion",
                "processRef",
                "ruleVersion",
                "snapshotHash",
                "version"));
    assertThat(json.get("processRef").asString()).isEqualTo(process.toString());
    assertThat(json.get("ruleVersion").asString()).isEqualTo(rule.toString());
    assertThat(json.get("version").asLong()).isEqualTo(2L);
    assertThat(json.get("occurredAt").asString()).isEqualTo(at.toString());
  }
}
