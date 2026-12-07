package ec.gob.sumak.config.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import ec.gob.sumak.config.adapter.ConfigTelemetry;
import ec.gob.sumak.config.application.port.ConfigRuleNotification;
import ec.gob.sumak.config.application.port.NotificationGateway.Outcome;
import ec.gob.sumak.config.logging.LogCapture;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Pinned-certificate TLS of the webhook sender against a loopback {@link HttpsServer}. The
 * self-signed certificates are generated at test time; no key material is committed.
 */
@Timeout(60)
class SignedWebhookGatewayPinnedTlsTest {

  private static final String CREDENTIAL = "synthetic-credential";
  private static final String HMAC_KEY = "synthetic-hmac-key";
  private static final String PASSWORD = "synthetic-store-pass";
  private static final Instant SENT_AT = Instant.parse("2026-05-01T08:00:01Z");
  private static final UUID EVENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final ConfigRuleNotification NOTIFICATION =
      new ConfigRuleNotification(
          EVENT,
          PostgresNotificationDeliveryStore.deliveryId(EVENT),
          "SPRINT1_TEST_CHAT",
          "AGE_THRESHOLDS",
          2,
          Instant.parse("2026-06-01T05:00:00Z"),
          Instant.parse("2026-05-01T08:00:00Z"));

  @TempDir static Path certificates;

  private static Identity localhost;
  private static Identity otherLocalhost;
  private static Identity otherHost;

  private final List<String> credentials = new CopyOnWriteArrayList<>();
  private final List<String> signatures = new CopyOnWriteArrayList<>();
  private HttpsServer server;

  private record Identity(Path keyStore, Path pem) {}

  @BeforeAll
  static void generate() throws Exception {
    localhost = identity("localhost-a", "dns:localhost,ip:127.0.0.1");
    otherLocalhost = identity("localhost-b", "dns:localhost,ip:127.0.0.1");
    otherHost = identity("other-host", "dns:other.example");
  }

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop(0);
    }
  }

  @Test
  void aPinnedCertificateMatchingTheServerDeliversAndKeepsTheHeaders() throws Exception {
    start(localhost);

    try (var gateway = gateway(localhost.pem().toString())) {
      assertThat(gateway.send(NOTIFICATION, SENT_AT).outcome()).isEqualTo(Outcome.SENT);
    }

    assertThat(credentials).containsExactly(CREDENTIAL);
    assertThat(signatures).singleElement().asString().matches("v1=[0-9a-f]{64}");
  }

  @Test
  void withoutAPinTheSelfSignedServerIsRejectedAndNeverReceivesTheRequest() throws Exception {
    start(localhost);

    for (var blank : new String[] {"", "  ", null}) {
      try (var gateway = gateway(blank)) {
        var attempt = gateway.send(NOTIFICATION, SENT_AT);

        assertThat(attempt.outcome()).isEqualTo(Outcome.RETRY_UNCERTAIN);
        assertThat(attempt.reason()).isEqualTo("NETWORK_ERROR");
      }
    }
    assertThat(credentials).isEmpty();
  }

  @Test
  void pinningADifferentCertificateThanTheOneServedIsRejected() throws Exception {
    start(localhost);

    try (var gateway = gateway(otherLocalhost.pem().toString())) {
      var attempt = gateway.send(NOTIFICATION, SENT_AT);

      assertThat(attempt.outcome()).isEqualTo(Outcome.RETRY_UNCERTAIN);
      assertThat(attempt.reason()).isEqualTo("NETWORK_ERROR");
    }
    assertThat(credentials).isEmpty();
  }

  @Test
  void aPinnedCertificateWhoseNamesLackTheUrlHostIsRejected() throws Exception {
    start(otherHost);

    try (var gateway = gateway(otherHost.pem().toString())) {
      var attempt = gateway.send(NOTIFICATION, SENT_AT);

      assertThat(attempt.outcome()).isEqualTo(Outcome.RETRY_UNCERTAIN);
      assertThat(attempt.reason()).isEqualTo("NETWORK_ERROR");
    }
    assertThat(credentials).isEmpty();
  }

  @Test
  void aMissingEmptyOrNonPemFileIsRejectedWithoutEchoingThePath() throws Exception {
    start(localhost);
    var missing = certificates.resolve("synthetic-missing.pem");
    var empty = Files.writeString(certificates.resolve("synthetic-empty.pem"), "");
    var garbage =
        Files.writeString(certificates.resolve("synthetic-garbage.pem"), "this is not a PEM");

    for (var file : List.of(missing, empty, garbage)) {
      assertThatThrownBy(() -> gateway(file.toString()))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageNotContaining(file.toString())
          .hasMessageNotContaining(file.getFileName().toString())
          .hasNoCause();
    }
  }

  @Test
  void httpsStaysMandatoryEvenWithAPin() {
    var pem = localhost.pem().toString();

    assertThatThrownBy(
            () ->
                SignedWebhookGateway.secure(
                    "http://127.0.0.1:1/secret-path",
                    CREDENTIAL,
                    HMAC_KEY,
                    pem,
                    ConfigTelemetry.noop()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("secret-path")
        .hasMessageNotContaining(pem);
  }

  @Test
  void nothingLoggedRevealsThePinPathTheCredentialOrTheKey() throws Exception {
    start(localhost);
    var garbage =
        Files.writeString(certificates.resolve("synthetic-log-guard.pem"), "this is not a PEM");

    try (var capture = new LogCapture()) {
      try (var gateway = gateway(localhost.pem().toString())) {
        gateway.send(NOTIFICATION, SENT_AT);
      }
      try (var gateway = gateway(null)) {
        gateway.send(NOTIFICATION, SENT_AT);
      }
      assertThatThrownBy(() -> gateway(garbage.toString()))
          .isInstanceOf(IllegalArgumentException.class);

      assertThat(capture.output())
          .contains("\"operation\":\"webhook_configure\"")
          .contains("pinned certificate")
          .contains("TRUSTED_CERTIFICATE_UNREADABLE")
          .doesNotContain(certificates.toString())
          .doesNotContain(localhost.pem().getFileName().toString())
          .doesNotContain(garbage.getFileName().toString())
          .doesNotContain("BEGIN CERTIFICATE")
          .doesNotContain(CREDENTIAL)
          .doesNotContain(HMAC_KEY)
          .doesNotContain(PASSWORD)
          .doesNotContain("SPRINT1_TEST_CHAT");
    }
  }

  private SignedWebhookGateway gateway(String trustedCertificateFile) {
    return SignedWebhookGateway.secure(
        "https://127.0.0.1:" + server.getAddress().getPort() + "/hooks/v1/notify-telegram",
        CREDENTIAL,
        HMAC_KEY,
        trustedCertificateFile,
        ConfigTelemetry.noop());
  }

  private void start(Identity identity) throws Exception {
    var store = KeyStore.getInstance("PKCS12");
    try (InputStream in = Files.newInputStream(identity.keyStore())) {
      store.load(in, PASSWORD.toCharArray());
    }
    var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    keys.init(store, PASSWORD.toCharArray());
    var context = SSLContext.getInstance("TLS");
    context.init(keys.getKeyManagers(), null, null);
    server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.setHttpsConfigurator(new HttpsConfigurator(context));
    server.createContext(
        "/hooks/v1/notify-telegram",
        exchange -> {
          exchange.getRequestBody().readAllBytes();
          credentials.add(exchange.getRequestHeaders().getFirst("X-Sumak-Credential"));
          signatures.add(exchange.getRequestHeaders().getFirst("X-Sumak-Signature"));
          var bytes =
              ("{\"deliveryId\":\""
                      + NOTIFICATION.deliveryId()
                      + "\",\"outcome\":\"SENT\",\"duplicate\":false}")
                  .getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
  }

  private static Identity identity(String alias, String san) throws Exception {
    var keyStore = certificates.resolve(alias + ".p12");
    var pem = certificates.resolve(alias + ".pem");
    keytool(
        "-genkeypair",
        "-alias",
        alias,
        "-keyalg",
        "RSA",
        "-keysize",
        "2048",
        "-dname",
        "CN=" + alias,
        "-ext",
        "san=" + san,
        "-validity",
        "2",
        "-storetype",
        "PKCS12",
        "-keystore",
        keyStore.toString(),
        "-storepass",
        PASSWORD);
    keytool(
        "-exportcert",
        "-rfc",
        "-alias",
        alias,
        "-keystore",
        keyStore.toString(),
        "-storepass",
        PASSWORD,
        "-file",
        pem.toString());
    return new Identity(keyStore, pem);
  }

  private static void keytool(String... arguments) throws IOException, InterruptedException {
    var executable =
        Path.of(System.getProperty("java.home"), "bin", "keytool").toAbsolutePath().toString();
    var command = new java.util.ArrayList<String>();
    command.add(executable);
    command.addAll(List.of(arguments));
    var process = new ProcessBuilder(command).redirectErrorStream(true).start();
    var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    if (!process.waitFor(30, TimeUnit.SECONDS) || process.exitValue() != 0) {
      throw new GeneralSecurityExceptionUnchecked("keytool failed: " + output);
    }
  }

  private static final class GeneralSecurityExceptionUnchecked extends IllegalStateException {
    GeneralSecurityExceptionUnchecked(String message) {
      super(message);
    }
  }
}
