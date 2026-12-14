package ec.gob.sumak.citizen.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.messaging.ConsumedRecords;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdentityLinkedParserTest {
  private static final UUID EVENT = UUID.fromString("00000000-0000-4000-8000-000000000001");
  private static final UUID ACCOUNT = UUID.fromString("00000000-0000-4000-8000-0000000000a1");

  @Test
  void parsesTheContractEnvelopeAndDigestsTheRawBytes() throws Exception {
    byte[] raw = IdentityEnvelopes.linked(EVENT, ACCOUNT, "CITIZEN", "PENDING", 1);

    var event = IdentityLinkedParser.parse(raw).event().orElseThrow();

    assertThat(event.eventId()).isEqualTo(EVENT);
    assertThat(event.accountRef()).isEqualTo(ACCOUNT);
    assertThat(event.status()).isEqualTo("PENDING");
    assertThat(event.aggregateVersion()).isEqualTo(1);
    assertThat(event.digest()).isEqualTo(ConsumedRecords.sha256(raw)).hasSize(64);
  }

  @Test
  void otherIdentityFactsOnTheSharedTopicAreSkipped() throws Exception {
    byte[] raw =
        IdentityEnvelopes.json(EVENT, "AccountSuspended", ACCOUNT, "CITIZEN", "SUSPENDED", 2);

    var parsed = IdentityLinkedParser.parse(raw);

    assertThat(parsed.eventType()).isEqualTo("AccountSuspended");
    assertThat(parsed.event()).isEmpty();
  }

  @Test
  void differentBytesGiveADifferentDigest() throws Exception {
    var first =
        IdentityLinkedParser.parse(
            IdentityEnvelopes.linked(EVENT, ACCOUNT, "CITIZEN", "PENDING", 1));
    var second =
        IdentityLinkedParser.parse(
            IdentityEnvelopes.linked(EVENT, ACCOUNT, "CITIZEN", "ACTIVE", 1));

    assertThat(first.event().orElseThrow().digest())
        .isNotEqualTo(second.event().orElseThrow().digest());
  }

  @Test
  void malformedRecordsAreRejectedWithoutEchoingTheirContent() {
    String secret = "SECRET-VALUE-0000";
    for (byte[] raw :
        new byte[][] {
          null,
          new byte[0],
          "not json".getBytes(StandardCharsets.UTF_8),
          "[1]".getBytes(StandardCharsets.UTF_8),
          ("{\"eventType\":\"IdentityLinked\",\"eventId\":\"" + secret + "\",\"payload\":{}}")
              .getBytes(StandardCharsets.UTF_8),
          ("{\"eventType\":\"IdentityLinked\"}").getBytes(StandardCharsets.UTF_8),
        }) {
      assertThatThrownBy(() -> IdentityLinkedParser.parse(raw))
          .isInstanceOf(MalformedEventException.class)
          .message()
          .doesNotContain(secret);
    }
  }

  @Test
  void aggregateRefMustMatchTheAccountRef() {
    String raw =
        new String(
                IdentityEnvelopes.linked(EVENT, ACCOUNT, "CITIZEN", "PENDING", 1),
                StandardCharsets.UTF_8)
            .replaceFirst(
                "\"aggregateRef\":\"[^\"]+\"",
                "\"aggregateRef\":\"00000000-0000-4000-8000-0000000000b2\"");

    assertThatThrownBy(() -> IdentityLinkedParser.parse(raw.getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(MalformedEventException.class);
  }

  @Test
  void aVersionThatIsNotANumberIsMalformed() {
    String raw =
        new String(
                IdentityEnvelopes.linked(EVENT, ACCOUNT, "CITIZEN", "PENDING", 1),
                StandardCharsets.UTF_8)
            .replace("\"aggregateVersion\":\"1\"", "\"aggregateVersion\":\"x\"");

    assertThatThrownBy(() -> IdentityLinkedParser.parse(raw.getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(MalformedEventException.class);
  }
}
