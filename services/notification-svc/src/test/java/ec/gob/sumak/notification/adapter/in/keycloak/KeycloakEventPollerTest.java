package ec.gob.sumak.notification.adapter.in.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import ec.gob.sumak.notification.application.DomainEvent;
import ec.gob.sumak.notification.logging.LogCapture;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class KeycloakEventPollerTest {
  private static final String SECRET = "synthetic-client-secret";
  private final Instant now = Instant.parse("2026-12-07T10:00:00Z");
  private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
  private final UUID user = UUID.randomUUID();
  private final AtomicReference<String> eventsJson = new AtomicReference<>("[]");
  private final AtomicReference<String> eventsQuery = new AtomicReference<>();
  private final AtomicReference<String> authorization = new AtomicReference<>();
  private final AtomicReference<String> tokenForm = new AtomicReference<>();
  private final AtomicInteger tokenCalls = new AtomicInteger();
  private final AtomicInteger eventsStatus = new AtomicInteger(200);
  private HttpServer server;

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/realms/sumak/protocol/openid-connect/token",
        exchange -> {
          tokenCalls.incrementAndGet();
          tokenForm.set(
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          reply(exchange, 200, "{\"access_token\":\"synthetic-token\",\"expires_in\":300}");
        });
    server.createContext(
        "/admin/realms/sumak/events",
        exchange -> {
          eventsQuery.set(exchange.getRequestURI().getRawQuery());
          authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
          reply(exchange, eventsStatus.get(), eventsJson.get());
        });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private static void reply(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
      throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  private KeycloakEventsClient client(boolean allowHttp) {
    return new KeycloakEventsClient(
        "http://127.0.0.1:" + server.getAddress().getPort(),
        "sumak",
        "notification-svc",
        SECRET,
        allowHttp,
        clock);
  }

  private KeycloakEventPoller poller(List<DomainEvent> sink) {
    return new KeycloakEventPoller(
        client(true), sink::add, Duration.ofSeconds(5), Duration.ofMinutes(5), clock);
  }

  private String event(String type, Instant at, String userId) {
    return "{\"time\":"
        + at.toEpochMilli()
        + ",\"type\":\""
        + type
        + "\",\"userId\":\""
        + userId
        + "\",\"ipAddress\":\"203.0.113.9\",\"details\":{}}";
  }

  @Test
  void loginAndLogoutBecomeEventsWithStableIdsAndNoDuplicates() {
    eventsJson.set(
        "["
            + event("LOGOUT", now.minusSeconds(10), user.toString())
            + ","
            + event("LOGIN", now.minusSeconds(60), user.toString())
            + ","
            + event("LOGIN", now.minus(Duration.ofHours(2)), user.toString())
            + "]");
    var sink = new ArrayList<DomainEvent>();
    var poller = poller(sink);
    assertThat(poller.pollOnce()).isEqualTo(2);
    assertThat(poller.pollOnce()).isZero();
    assertThat(sink)
        .extracting(DomainEvent::eventType)
        .containsExactly("KeycloakLogin", "KeycloakLogout");
    assertThat(sink).extracting(DomainEvent::aggregateRef).containsOnly(user);
    assertThat(sink.get(0).eventId()).isNotEqualTo(sink.get(1).eventId());

    // A restarted poller computes the same ids, so the processor's inbox dedupes them.
    var again = new ArrayList<DomainEvent>();
    poller(again).pollOnce();
    assertThat(again)
        .extracting(DomainEvent::eventId)
        .containsExactlyElementsOf(sink.stream().map(DomainEvent::eventId).toList());
  }

  @Test
  void aLogoutWithTheSessionReplacedReasonIsNotALogout() {
    eventsJson.set(
        "["
            + "{\"time\":"
            + now.minusSeconds(5).toEpochMilli()
            + ",\"type\":\"LOGOUT\",\"userId\":\""
            + user
            + "\",\"details\":{\"reason\":\"session_replaced\"}},"
            + event("LOGOUT", now.minusSeconds(30), user.toString())
            + "]");
    var sink = new ArrayList<DomainEvent>();
    assertThat(poller(sink).pollOnce()).isEqualTo(2);
    assertThat(sink)
        .extracting(DomainEvent::eventType)
        .containsExactly("KeycloakLogout", "KeycloakSessionReplaced");
  }

  @Test
  void aReasonOnALoginIsIgnored() {
    eventsJson.set(
        "[{\"time\":"
            + now.minusSeconds(5).toEpochMilli()
            + ",\"type\":\"LOGIN\",\"userId\":\""
            + user
            + "\",\"details\":{\"reason\":\"session_replaced\"}}]");
    var sink = new ArrayList<DomainEvent>();
    poller(sink).pollOnce();
    assertThat(sink).extracting(DomainEvent::eventType).containsExactly("KeycloakLogin");
  }

  @Test
  void requestsTheRightEndpointWithAServiceTokenAndReusesIt() {
    var sink = new ArrayList<DomainEvent>();
    var poller = poller(sink);
    poller.pollOnce();
    poller.pollOnce();
    assertThat(eventsQuery.get())
        .contains("type=LOGIN")
        .contains("type=LOGOUT")
        .contains("dateFrom=2026-12-07");
    assertThat(authorization.get()).isEqualTo("Bearer synthetic-token");
    assertThat(tokenForm.get()).contains("grant_type=client_credentials");
    assertThat(tokenCalls.get()).isEqualTo(1);
  }

  @Test
  void nonUuidUsersAndFailuresAreSkippedWithoutLeakingData() {
    eventsJson.set("[" + event("LOGIN", now.minusSeconds(5), "not-a-uuid") + "]");
    var sink = new ArrayList<DomainEvent>();
    try (var logs = new LogCapture()) {
      assertThat(poller(sink).pollOnce()).isZero();
      eventsStatus.set(500);
      assertThat(poller(sink).pollOnce()).isZero();
      assertThat(logs.output())
          .contains("\"level\":\"WARN\"")
          .doesNotContain(SECRET)
          .doesNotContain("synthetic-token")
          .doesNotContain("203.0.113.9")
          .doesNotContain("not-a-uuid");
    }
    assertThat(sink).isEmpty();
  }

  @Test
  void aFailingSinkDoesNotStopTheOtherEventsAndIsRetriedNextPoll() {
    eventsJson.set(
        "["
            + event("LOGIN", now.minusSeconds(30), user.toString())
            + ","
            + event("LOGOUT", now.minusSeconds(20), user.toString())
            + "]");
    var calls = new AtomicInteger();
    var delivered = new ArrayList<DomainEvent>();
    var poller =
        new KeycloakEventPoller(
            client(true),
            event -> {
              if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("db down");
              }
              delivered.add(event);
            },
            Duration.ofSeconds(5),
            Duration.ofMinutes(5),
            clock);
    assertThat(poller.pollOnce()).isEqualTo(1);
    assertThat(poller.pollOnce()).isEqualTo(1);
    assertThat(delivered).hasSize(2);
  }

  @Test
  void httpIsRefusedUnlessExplicitlyAllowed() {
    assertThatThrownBy(() -> client(false)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new KeycloakEventsClient("https://kc.example", "r", "", "s", false, clock))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
