package ec.gob.sumak.works.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.works.application.port.PaymentVoucherRegistered;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The stored payload and topic against what budget-svc reads (documented in its README: key
 * certificateRef, topic sumak.works.payment-voucher-registered.v1, amount as an exact decimal).
 */
class PaymentVoucherRegisteredContractTest {
  private final ArrayList<Object[]> inserts = new ArrayList<>();
  private final PostgresVoucherOutbox outbox =
      new PostgresVoucherOutbox(
          new JdbcTemplate() {
            @Override
            public int update(String sql, Object... args) {
              inserts.add(args);
              return 1;
            }
          });
  private final UUID certificate = UUID.randomUUID();

  private Map<?, ?> payload() {
    outbox.add(
        new PaymentVoucherRegistered(
            UUID.randomUUID(),
            Instant.parse("2026-12-27T10:00:00Z"),
            certificate,
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            new BigDecimal("125.50"),
            1));
    return JsonMapper.builder().build().readValue((String) inserts.getLast()[6], Map.class);
  }

  @Test
  void payloadCarriesTheFieldsTheBudgetParserReads() {
    var payload = payload();

    assertThat(payload.keySet().stream().map(String::valueOf))
        .containsExactlyInAnyOrder(
            "eventId",
            "occurredAt",
            "aggregateId",
            "aggregateVersion",
            "certificateRef",
            "workRef",
            "lineRef",
            "requestRef",
            "claimedAmount",
            "state",
            "version");
    assertThat(payload.get("claimedAmount")).isEqualTo("125.50");
    assertThat(payload.get("aggregateId")).isEqualTo(certificate.toString());
    assertThat(payload.get("state")).isEqualTo("PENDING_FUNDS");
  }

  @Test
  void theOutboxKeyIsTheCertificateAndTheTopicIsTheOneTheBudgetConsumes() {
    payload();

    assertThat(inserts.getLast()).contains(certificate);
    assertThat(KafkaEventPublisher.VOUCHER_TOPIC)
        .isEqualTo("sumak.works.payment-voucher-registered.v1");
    assertThat(PostgresVoucherOutbox.EVENT_TYPE).isEqualTo("PaymentVoucherRegistered");
  }
}
