package ec.gob.sumak.identity.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.port.OutboxMessage;
import ec.gob.sumak.identity.contract.AsyncApiContract;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** SCRUM-227: the publisher routes the identity facts to the channel of kafka.asyncapi.json. */
class KafkaEventPublisherContractTest {
  private static final Instant NOW = Instant.parse("2026-12-06T00:00:00Z");

  @ParameterizedTest
  @CsvSource({"IdentityLinked, dev", "RoleAssignmentChanged, qa", "AccountSuspended, prod"})
  void everyFactIsPublishedToTheContractChannelOfItsEnvironment(String type, String environment) {
    var producer =
        new MockProducer<String, String>(
            true, null, new StringSerializer(), new StringSerializer());
    var publisher =
        new KafkaEventPublisher(producer, io.opentelemetry.api.OpenTelemetry.noop(), environment);
    var key = UUID.randomUUID();

    publisher.publish(new OutboxMessage(UUID.randomUUID(), key, type, "{}", 0, NOW));

    var sent = producer.history().getFirst();
    assertThat(sent.topic())
        .isEqualTo(AsyncApiContract.channelAddress(type).replace("{environment}", environment));
    assertThat(sent.key()).isEqualTo(key.toString());
  }

  @Test
  void facts_of_the_contract_share_one_channel_and_unknown_types_have_none() {
    assertThat(KafkaEventPublisher.EVENT_TYPES)
        .allSatisfy(
            type ->
                assertThat(AsyncApiContract.channelAddress(type))
                    .isEqualTo("{environment}.sumak.identity.restricted.v1"));
    var publisher =
        new KafkaEventPublisher(
            new MockProducer<>(true, null, new StringSerializer(), new StringSerializer()),
            io.opentelemetry.api.OpenTelemetry.noop(),
            "dev");

    assertThatThrownBy(
            () ->
                publisher.publish(
                    new OutboxMessage(UUID.randomUUID(), UUID.randomUUID(), "Other", "{}", 0, NOW)))
        .isInstanceOf(ec.gob.sumak.identity.application.port.EventPublicationException.class);
  }
}
