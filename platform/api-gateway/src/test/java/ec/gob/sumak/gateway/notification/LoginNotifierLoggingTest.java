package ec.gob.sumak.gateway.notification;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.gateway.support.FakeUpstream;
import ec.gob.sumak.gateway.support.LogCapture;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Asynchronous notifier logs keep the correlation id, use fixed codes and hide the endpoint. */
class LoginNotifierLoggingTest {

  @Test
  void aFailedDeliveryIsAWarnWithTheCorrelationIdAndNoEndpointOrCredential() throws Exception {
    String credential = "cred" + "ential=" + "synthetic-secret-1";
    try (var logs = new LogCapture();
        var notifier =
            new LoginNotifier(
                URI.create("http://127.0.0.1:1/hook-path"),
                credential,
                "synthetic-hmac-2",
                Duration.ZERO,
                Clock.systemUTC())) {
      notifier.loginSucceeded("notify-corr-12345");
      for (int i = 0; i < 100 && !logs.output().contains("NOTIFY_"); i++) {
        Thread.sleep(50);
      }

      // The asynchronous log of another test can arrive late: only this delivery's lines count.
      assertThat(logs.lines())
          .filteredOn(line -> line.contains("notify-corr-12345"))
          .singleElement()
          .asString()
          .contains(
              "\"level\":\"WARN\"",
              "\"correlation_id\":\"notify-corr-12345\"",
              "\"operation\":\"login_notification\"",
              "\"error_code\":\"NOTIFY_NETWORK_ERROR\"");
      assertThat(logs.output())
          .doesNotContain("127.0.0.1")
          .doesNotContain("hook-path")
          .doesNotContain("synthetic-secret-1")
          .doesNotContain("synthetic-hmac-2");
    }
  }

  @Test
  void theCorrelationIdIsForwardedToTheReceiver() throws Exception {
    try (var receiver = new FakeUpstream("n8n");
        var notifier =
            new LoginNotifier(
                URI.create(receiver.uri()), "c", "k", Duration.ZERO, Clock.systemUTC())) {
      notifier.loginSucceeded("forward-corr-12345");
      for (int i = 0; i < 100 && receiver.requests().isEmpty(); i++) {
        Thread.sleep(50);
      }

      assertThat(receiver.requests()).hasSize(1);
      assertThat(receiver.requests().getFirst().headers().get("X-Correlation-Id"))
          .containsExactly("forward-corr-12345");
    }
  }
}
