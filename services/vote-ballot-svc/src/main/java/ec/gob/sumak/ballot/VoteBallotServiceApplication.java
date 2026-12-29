package ec.gob.sumak.ballot;

import ec.gob.sumak.ballot.adapter.UrnaObservabilityGuard;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class VoteBallotServiceApplication {

  public static void main(String[] args) {
    // ADR-0008: refuse to start when an OpenTelemetry exporter is injected into the urna.
    UrnaObservabilityGuard.verify(System.getenv());
    SpringApplication.run(VoteBallotServiceApplication.class, args);
  }
}
