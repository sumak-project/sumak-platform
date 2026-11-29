package ec.gob.sumak.identity.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlMapFactoryBean;
import org.springframework.core.io.FileSystemResource;

/** SCRUM-73: the publisher routes exactly the facts and addresses of the AsyncAPI contract. */
class KafkaEventPublisherContractTest {
  private static final Path CONTRACT = Path.of("../../contracts/events/identity-v1.asyncapi.yaml");

  private static Map<?, ?> contract;

  @BeforeAll
  static void loadContract() {
    var yaml = new YamlMapFactoryBean();
    yaml.setResources(new FileSystemResource(CONTRACT));
    contract = yaml.getObject();
  }

  @Test
  void topicsAreTheChannelAddressesOfTheContractMessages() {
    var addresses = new HashMap<String, String>();
    map(contract.get("channels"))
        .values()
        .forEach(
            channel ->
                map(map(channel).get("messages"))
                    .forEach(
                        (message, reference) -> {
                          assertThat(map(reference).get("$ref"))
                              .isEqualTo("#/components/messages/" + message);
                          assertThat(
                                  addresses.put(
                                      (String) message, (String) map(channel).get("address")))
                              .as("single channel of %s", message)
                              .isNull();
                        }));

    assertThat(KafkaEventPublisher.TOPICS).isEqualTo(addresses);
    var messages = map(map(contract.get("components")).get("messages"));
    assertThat(messages.keySet()).isEqualTo(addresses.keySet());
    messages.forEach((key, message) -> assertThat(map(message).get("name")).isEqualTo(key));
  }

  @Test
  void everyChannelHasOneSendOperation() {
    var sent =
        map(contract.get("operations")).values().stream()
            .filter(operation -> "send".equals(map(operation).get("action")))
            .map(operation -> (String) map(map(operation).get("channel")).get("$ref"))
            .toList();

    assertThat(sent)
        .containsExactlyInAnyOrderElementsOf(
            map(contract.get("channels")).keySet().stream()
                .map(channel -> "#/channels/" + channel)
                .toList());
    // An operation that listed messages could leave one of its channel without a publisher.
    assertThat(map(contract.get("operations")).values())
        .allSatisfy(operation -> assertThat(map(operation).containsKey("messages")).isFalse());
  }

  private static Map<?, ?> map(Object value) {
    assertThat(value).isInstanceOf(Map.class);
    return (Map<?, ?>) value;
  }
}
