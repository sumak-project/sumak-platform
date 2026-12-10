package ec.gob.sumak.gateway.notification;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.gateway.routing.PublicRoutes;
import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

/** Only a token operation answered with 200 is a login. */
class LoginNotificationRoutingTest {
  private static final String TOKEN = "/realms/sumak-test/protocol/openid-connect/token";
  private final AtomicInteger notifications = new AtomicInteger();
  private final LoginNotifier notifier =
      new LoginNotifier(
          URI.create("http://localhost:1"),
          "test-credential",
          "test-key",
          java.time.Duration.ZERO,
          new CountingClock(notifications));
  private final LoginNotificationFilter filter =
      new LoginNotificationFilter(
          new PublicRoutes("http://localhost:1", "http://localhost:1", "sumak-test"), notifier);

  @Test
  void reportsASuccessfulTokenRequest() {
    run(TOKEN, HttpStatus.OK);

    assertThat(notifications).hasValue(1);
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 401, 403, 429, 500, 502})
  void ignoresARejectedTokenRequest(int status) {
    run(TOKEN, HttpStatus.valueOf(status));

    assertThat(notifications).hasValue(0);
  }

  @Test
  void ignoresOtherOperations() {
    run("/graphql", HttpStatus.OK);

    assertThat(notifications).hasValue(0);
  }

  @Test
  void ignoresAnUpstreamFailure() {
    var exchange = MockServerWebExchange.from(MockServerHttpRequest.post(TOKEN));

    filter
        .filter(exchange, any -> Mono.error(new IllegalStateException("down")))
        .onErrorComplete()
        .block();

    assertThat(notifications).hasValue(0);
  }

  private void run(String path, HttpStatus status) {
    var exchange = MockServerWebExchange.from(MockServerHttpRequest.post(path));
    filter
        .filter(
            exchange,
            forwarded -> {
              forwarded.getResponse().setStatusCode(status);
              return Mono.empty();
            })
        .block();
  }

  /** The notifier reads the time once per delivery, which counts the attempts. */
  private static final class CountingClock extends java.time.Clock {
    private final AtomicInteger reads;

    CountingClock(AtomicInteger reads) {
      this.reads = reads;
    }

    @Override
    public java.time.Instant instant() {
      reads.incrementAndGet();
      return java.time.Instant.parse("2026-11-30T05:00:00Z");
    }

    @Override
    public java.time.ZoneId getZone() {
      return java.time.ZoneOffset.UTC;
    }

    @Override
    public java.time.Clock withZone(java.time.ZoneId zone) {
      return this;
    }
  }
}
