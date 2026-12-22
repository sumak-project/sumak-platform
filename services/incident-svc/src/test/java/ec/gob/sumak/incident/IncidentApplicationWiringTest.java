package ec.gob.sumak.incident;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.incident.application.LocationResultService;
import ec.gob.sumak.incident.application.OutboxRelayService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** The whole context wires with consumer and relay on; no database or broker is reachable. */
class IncidentApplicationWiringTest {
  @Test
  void contextStartsWithEveryAdapter() {
    try (var context =
        new SpringApplicationBuilder(IncidentServiceApplication.class)
            .run(
                "--server.port=0",
                "--spring.datasource.url=jdbc:postgresql://localhost:1/none",
                "--spring.datasource.username=synthetic",
                "--spring.datasource.password=synthetic",
                "--sumak.incident.grpc.port=0",
                "--sumak.incident.grpc.service-token=synthetic",
                "--sumak.incident.kafka.bootstrap-servers=localhost:1",
                "--sumak.incident.outbox.relay.enabled=true",
                "--sumak.incident.outbox.kafka.bootstrap-servers=localhost:1")) {
      assertThat(context.getBean(LocationResultService.class)).isNotNull();
      assertThat(context.getBean(OutboxRelayService.class)).isNotNull();
    }
  }
}
