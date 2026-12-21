package ec.gob.sumak.incident.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class IncidentTopicsTest {
  @Test
  void topicsCarryTheEnvironmentPrefixThatGeoUses() {
    assertThat(IncidentTopics.qualify("QA", "sumak.incident.incident-reported.v1"))
        .isEqualTo("qa.sumak.incident.incident-reported.v1");
    assertThat(IncidentTopics.qualify("prod", "sumak.geo.location-validated.v1"))
        .isEqualTo("prod.sumak.geo.location-validated.v1");
    assertThat(IncidentTopics.qualify("local", "sumak.geo.location-rejected.v1"))
        .isEqualTo("dev.sumak.geo.location-rejected.v1");
  }
}
