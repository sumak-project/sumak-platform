package ec.gob.sumak.geo.contract;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.geo.Samples;
import ec.gob.sumak.geo.adapter.in.kafka.KafkaTopics;
import ec.gob.sumak.geo.adapter.out.kafka.KafkaValidationPublisher;
import ec.gob.sumak.geo.application.InMemoryGeo;
import ec.gob.sumak.geo.application.IncidentReport;
import ec.gob.sumak.geo.domain.GeoPoint;
import ec.gob.sumak.geo.domain.RejectionReason;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.json.JsonMapper;

/** Producer and consumer checks against the versioned AsyncAPI files. */
class GeoContractTest {
  private static final Path EVENTS = Path.of("..", "..", "contracts", "events");

  @Test
  void producedResultsHaveExactlyTheContractFields() throws IOException {
    var geo = new InMemoryGeo();
    var service = geo.service();
    service.validate(report());
    geo.covered = false;
    service.validate(report());
    var contract = load("geo-v1.asyncapi.yaml");

    for (var event : geo.events) {
      var body = JsonMapper.builder().build().readTree(event.envelope());
      List<String> required = new ArrayList<>(required(contract, "EventEnvelope"));
      required.addAll(extension(contract, event.eventType()));
      assertThat(body.propertyNames()).containsExactlyInAnyOrderElementsOf(required);
    }
  }

  @Test
  void rejectionReasonsMatchTheContract() throws IOException {
    var schema = map(load("geo-v1.asyncapi.yaml"), "components", "schemas", "LocationRejected");
    var part = (Map<?, ?>) ((List<?>) schema.get("allOf")).get(1);
    var reason = map(part, "properties", "reasonCode");

    assertThat((List<?>) reason.get("enum"))
        .map(Object::toString)
        .containsExactlyInAnyOrder(
            java.util.Arrays.stream(RejectionReason.values())
                .map(Enum::name)
                .toArray(String[]::new));
  }

  @Test
  void topicsAreTheEnvironmentPrefixedContractAddresses() throws IOException {
    var geo = load("geo-v1.asyncapi.yaml");
    var incident = load("incident-v1.asyncapi.yaml");
    var topics = KafkaTopics.forEnvironment("qa");

    assertThat(topics.source()).isEqualTo("qa." + address(incident, "incidentReported"));
    assertThat(topics.deadLetter())
        .isEqualTo("qa." + address(incident, "incidentReportedDeadLetter"));
    assertThat(KafkaValidationPublisher.topicFor("qa", "LocationValidated"))
        .isEqualTo("qa." + address(geo, "locationValidated"));
    assertThat(KafkaValidationPublisher.topicFor("qa", "LocationRejected"))
        .isEqualTo("qa." + address(geo, "locationRejected"));
  }

  @Test
  void consumerSampleCarriesEveryRequiredContractField() throws IOException {
    var contract = load("incident-v1.asyncapi.yaml");
    var body =
        JsonMapper.builder()
            .build()
            .readTree(
                new String(
                    Samples.incidentReported(UUID.randomUUID(), UUID.randomUUID()),
                    StandardCharsets.UTF_8));
    List<String> required = new ArrayList<>(required(contract, "EventEnvelope"));
    required.addAll(extension(contract, "IncidentReported"));

    assertThat(body.propertyNames()).containsExactlyInAnyOrderElementsOf(required);
    assertThat(body.get("location").propertyNames())
        .containsExactlyInAnyOrder("latitude", "longitude", "accuracyMeters");
  }

  private static IncidentReport report() {
    return new IncidentReport(
        UUID.randomUUID(), UUID.randomUUID(), 1, new GeoPoint(0.05, -78.28, 5), "digest");
  }

  private static Map<?, ?> load(String file) throws IOException {
    return new Yaml().load(Files.readString(EVENTS.resolve(file)));
  }

  private static Map<?, ?> map(Map<?, ?> root, String... keys) {
    Map<?, ?> node = root;
    for (String key : keys) {
      node = (Map<?, ?>) node.get(key);
    }
    return node;
  }

  private static String address(Map<?, ?> contract, String channel) {
    return (String) map(contract, "channels", channel).get("address");
  }

  private static List<String> required(Map<?, ?> contract, String schema) {
    return strings(map(contract, "components", "schemas", schema).get("required"));
  }

  private static List<String> extension(Map<?, ?> contract, String schema) {
    var parts = (List<?>) map(contract, "components", "schemas", schema).get("allOf");
    return strings(((Map<?, ?>) parts.get(1)).get("required"));
  }

  private static List<String> strings(Object list) {
    return ((List<?>) list).stream().map(Object::toString).toList();
  }
}
