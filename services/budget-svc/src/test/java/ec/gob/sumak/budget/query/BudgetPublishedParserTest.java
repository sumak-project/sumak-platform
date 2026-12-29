package ec.gob.sumak.budget.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BudgetPublishedParserTest {
  static final UUID EVENT = UUID.fromString("11111111-1111-4111-8111-111111111111");
  static final UUID VERSION = UUID.fromString("22222222-2222-4222-8222-222222222222");

  static String json(UUID aggregateId, String year, String publicationVersion) {
    return """
        {"eventId":"%s","occurredAt":"2026-12-01T10:00:00Z","aggregateId":"%s","aggregateVersion":3,
         "budgetVersionRef":"%s","year":%s,"publicationVersion":%s,"asOf":"2026-12-01T09:59:00Z"}
        """
        .formatted(EVENT, aggregateId, VERSION, year, publicationVersion);
  }

  static byte[] bytes(String json) {
    return json.getBytes(StandardCharsets.UTF_8);
  }

  @Test
  void readsAValidEvent() throws Exception {
    byte[] raw = bytes(json(VERSION, "2027", "2"));

    BudgetPublishedFact fact = BudgetPublishedParser.parse(raw);

    assertThat(fact.eventId()).isEqualTo(EVENT);
    assertThat(fact.budgetVersionRef()).isEqualTo(VERSION);
    assertThat(fact.year()).isEqualTo(2027);
    assertThat(fact.publicationVersion()).isEqualTo(2);
    assertThat(fact.aggregateVersion()).isEqualTo(3);
    assertThat(fact.publishedAt()).isEqualTo(Instant.parse("2026-12-01T09:59:00Z"));
    assertThat(fact.digest()).hasSize(64);
  }

  @Test
  void theDigestFollowsTheBytes() throws Exception {
    var first = BudgetPublishedParser.parse(bytes(json(VERSION, "2027", "2")));
    var second = BudgetPublishedParser.parse(bytes(json(VERSION, "2027", "2") + " "));
    assertThat(first.digest()).isNotEqualTo(second.digest());
  }

  @Test
  void rejectsAnAggregateThatIsNotTheBudgetVersion() {
    byte[] raw = bytes(json(UUID.randomUUID(), "2027", "2"));
    assertThatThrownBy(() -> BudgetPublishedParser.parse(raw))
        .isInstanceOf(MalformedEventException.class);
  }

  @Test
  void rejectsAYearOutsideTheContractRange() {
    assertThatThrownBy(() -> BudgetPublishedParser.parse(bytes(json(VERSION, "1999", "2"))))
        .isInstanceOf(MalformedEventException.class);
    assertThatThrownBy(() -> BudgetPublishedParser.parse(bytes(json(VERSION, "2101", "2"))))
        .isInstanceOf(MalformedEventException.class);
  }

  @Test
  void rejectsANonPositivePublicationVersion() {
    assertThatThrownBy(() -> BudgetPublishedParser.parse(bytes(json(VERSION, "2027", "0"))))
        .isInstanceOf(MalformedEventException.class);
  }

  @Test
  void rejectsEmptyNonJsonAndNonObjectRecords() {
    assertThatThrownBy(() -> BudgetPublishedParser.parse(new byte[0]))
        .isInstanceOf(MalformedEventException.class);
    assertThatThrownBy(() -> BudgetPublishedParser.parse(bytes("not json")))
        .isInstanceOf(MalformedEventException.class);
    assertThatThrownBy(() -> BudgetPublishedParser.parse(bytes("[1]")))
        .isInstanceOf(MalformedEventException.class);
  }

  @Test
  void rejectsAMissingFieldWithoutEchoingTheValue() {
    String broken = json(VERSION, "2027", "2").replace("\"eventId\"", "\"other\"");
    assertThatThrownBy(() -> BudgetPublishedParser.parse(bytes(broken)))
        .isInstanceOf(MalformedEventException.class)
        .hasMessageContaining("eventId");
  }
}
