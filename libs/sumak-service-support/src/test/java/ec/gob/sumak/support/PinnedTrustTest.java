package ec.gob.sumak.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Base64;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class PinnedTrustTest {
  private static final Logger LOG = LoggerFactory.getLogger(PinnedTrustTest.class);

  @TempDir Path directory;

  private Path write(String content) throws IOException {
    return Files.writeString(directory.resolve("trusted.pem"), content);
  }

  /** Any public root of the JDK serves as a certificate; no key material is stored here. */
  private static String aCertificate() throws GeneralSecurityException {
    var factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    factory.init((KeyStore) null);
    var trust = (X509TrustManager) factory.getTrustManagers()[0];
    return "-----BEGIN CERTIFICATE-----\n"
        + Base64.getMimeEncoder().encodeToString(trust.getAcceptedIssuers()[0].getEncoded())
        + "\n-----END CERTIFICATE-----\n";
  }

  @Test
  void buildsATlsContextFromAPemFile() throws Exception {
    var file = write(aCertificate());

    assertThat(PinnedTrust.contextFor(LOG, file.toString()).getProtocol()).isEqualTo("TLS");
  }

  @Test
  void refusesAnEmptyMissingOrMalformedFile() throws IOException {
    var empty = write("").toString();
    assertThatThrownBy(() -> PinnedTrust.contextFor(LOG, empty))
        .isInstanceOf(IllegalArgumentException.class);
    var missing = directory.resolve("absent.pem").toString();
    assertThatThrownBy(() -> PinnedTrust.contextFor(LOG, missing))
        .isInstanceOf(IllegalArgumentException.class);
    var malformed = write("-----BEGIN CERTIFICATE-----\nnot base64\n").toString();
    assertThatThrownBy(() -> PinnedTrust.contextFor(LOG, malformed))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
