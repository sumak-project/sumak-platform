package ec.gob.sumak.notification.adapter.out;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Trust restricted to the certificates of one PEM file, so an endpoint reached by IP or CNAME with
 * a self-signed certificate is trusted without a public authority. Neither the path nor the
 * certificate is logged.
 */
final class PinnedTrust {
  private static final Logger LOG = LoggerFactory.getLogger(PinnedTrust.class);

  private PinnedTrust() {}

  static SSLContext contextFor(String file) {
    try (var in = Files.newInputStream(Path.of(file))) {
      var certificates = CertificateFactory.getInstance("X.509").generateCertificates(in);
      if (certificates.isEmpty()) {
        throw new IllegalArgumentException("the trusted webhook certificate file is empty");
      }
      var store = KeyStore.getInstance(KeyStore.getDefaultType());
      store.load(null, null);
      var index = 0;
      for (var certificate : certificates) {
        store.setCertificateEntry("pinned-" + index++, certificate);
      }
      var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      trust.init(store);
      var context = SSLContext.getInstance("TLS");
      context.init(null, trust.getTrustManagers(), null);
      return context;
    } catch (IllegalArgumentException invalid) {
      throw invalid;
    } catch (IOException | GeneralSecurityException | RuntimeException unreadable) {
      LOG.atError()
          .addKeyValue("operation", "webhook_configure")
          .addKeyValue("error_code", "TRUSTED_CERTIFICATE_UNREADABLE")
          .log(
              "cannot load the trusted webhook certificate: {}",
              unreadable.getClass().getSimpleName());
      throw new IllegalArgumentException("the trusted webhook certificate cannot be loaded");
    }
  }
}
