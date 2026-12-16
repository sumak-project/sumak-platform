package ec.gob.sumak.gateway.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.gateway.support.FakeUpstream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class LoginNotifierTest {
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-30T05:00:00.750Z"), ZoneOffset.UTC);

  @Test
  void sendsOnlyTheTimeWithASignatureOverTheExactBody() throws Exception {
    try (var receiver = new FakeUpstream("n8n");
        var notifier = notifier(receiver.uri(), Duration.ZERO)) {
      notifier.loginSucceeded();

      var received = await(receiver, 1).getFirst();
      String body = new String(received.body(), StandardCharsets.UTF_8);
      assertThat(body)
          .matches(
              "\\{\"deliveryId\":\"[0-9a-f-]{36}\",\"destinationRef\":\"SPRINT1_TEST_CHAT\","
                  + "\"templateCode\":\"LOGIN_SUCCEEDED\","
                  + "\"variables\":\\{\"occurredAt\":\"2026-11-30T05:00:00Z\"},"
                  + "\"sentAt\":\"2026-11-30T05:00:00Z\",\"nonce\":\"[0-9a-f]{32}\"}");
      var mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec("test-key".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      assertThat(received.headers().getFirst("X-Sumak-Signature"))
          .isEqualTo("v1=" + HexFormat.of().formatHex(mac.doFinal(received.body())));
      assertThat(received.headers().getFirst("X-Sumak-Credential")).isEqualTo("test-credential");
    }
  }

  @Test
  void sendsAtMostOnePerInterval() throws Exception {
    try (var receiver = new FakeUpstream("n8n");
        var notifier = notifier(receiver.uri(), Duration.ofMinutes(1))) {
      notifier.loginSucceeded();
      notifier.loginSucceeded();
      notifier.loginSucceeded();

      await(receiver, 1);
      Thread.sleep(300);
      assertThat(receiver.requests()).hasSize(1);
    }
  }

  @Test
  void anUnreachableReceiverNeverReachesTheCaller() {
    try (var notifier = notifier("http://localhost:1", Duration.ZERO)) {
      assertThatCode(notifier::loginSucceeded).doesNotThrowAnyException();
    }
  }

  @Test
  void isDisabledWithoutAnySetting() {
    try (var notifier = LoginNotifier.configured("", "", "", Duration.ZERO)) {
      assertThat(notifier.enabled()).isFalse();
      notifier.loginSucceeded();
    }
  }

  @Test
  void rejectsUnusableSettingsWithoutRepeatingThem() {
    assertThatThrownBy(
            () -> LoginNotifier.configured("https://n8n.invalid/x", "a", "", Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> LoginNotifier.configured("https://n8n.invalid/x", "a", "a", Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> LoginNotifier.configured("http://n8n.invalid/x", "a", "b", Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("n8n.invalid");
    assertThatThrownBy(() -> LoginNotifier.configured("https://a b", "a", "b", Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("a b");
    assertThatThrownBy(
            () ->
                LoginNotifier.configured("https://n8n.invalid/x", "a", "b", Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
    try (var notifier =
        LoginNotifier.configured("https://n8n.invalid/x", "a", "b", Duration.ZERO)) {
      assertThat(notifier.enabled()).isTrue();
    }
  }

  private static LoginNotifier notifier(String url, Duration minInterval) {
    return new LoginNotifier(URI.create(url), "test-credential", "test-key", minInterval, CLOCK);
  }

  private static java.util.List<FakeUpstream.Received> await(FakeUpstream receiver, int count)
      throws InterruptedException {
    for (int i = 0; i < 100 && receiver.requests().size() < count; i++) {
      Thread.sleep(50);
    }
    assertThat(receiver.requests()).hasSize(count);
    return receiver.requests();
  }
}
