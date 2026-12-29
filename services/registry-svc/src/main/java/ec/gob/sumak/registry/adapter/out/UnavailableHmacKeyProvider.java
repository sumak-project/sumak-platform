package ec.gob.sumak.registry.adapter.out;

import ec.gob.sumak.registry.application.port.HmacKeyProvider;
import ec.gob.sumak.registry.application.port.HmacKeyUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Refuse-all key custody. The real adapter (pepper in Secrets Manager or KMS, ADR-0025) needs the
 * approved Terraform and is a separate ticket; until then every check answers PENDING, never ALLOW.
 */
public final class UnavailableHmacKeyProvider implements HmacKeyProvider {
  private static final Logger LOG = LoggerFactory.getLogger(UnavailableHmacKeyProvider.class);

  @Override
  public String documentHmac(String normalizedDocument) {
    LOG.atWarn()
        .addKeyValue("operation", "document_hmac")
        .addKeyValue("error_code", "KEY_CUSTODY_NOT_CONFIGURED")
        .log("document key custody is not configured");
    throw new HmacKeyUnavailableException();
  }
}
