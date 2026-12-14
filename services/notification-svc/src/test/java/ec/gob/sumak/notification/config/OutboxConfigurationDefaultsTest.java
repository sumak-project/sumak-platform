package ec.gob.sumak.notification.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Local must promote to QA and PROD with zero edits: the application configuration holds no
 * environment-specific topic name and the outbox topic has no default (the relay fails fast).
 */
class OutboxConfigurationDefaultsTest {
  private static final Path YAML = Path.of("src", "main", "resources", "application.yml");

  @Test
  void theOutboxTopicAndRelayHaveNoEnvironmentSpecificDefaults() throws IOException {
    var yaml = Files.readString(YAML);

    assertThat(yaml).contains("topic: ${NOTIFICATION_OUTBOX_TOPIC:}");
    assertThat(yaml).contains("enabled: ${NOTIFICATION_OUTBOX_RELAY_ENABLED:false}");
    assertThat(yaml)
        .doesNotContainPattern(
            Pattern.compile("(?m)^[^#\\n]*\\b(dev|qa|prod)\\.sumak\\.[a-z_.-]+"));
  }
}
