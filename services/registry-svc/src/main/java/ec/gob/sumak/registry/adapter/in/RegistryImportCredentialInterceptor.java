package ec.gob.sumak.registry.adapter.in;

import ec.gob.sumak.support.BearerTokenInterceptor;
import ec.gob.sumak.support.ServiceCredentialServerInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authenticates the only caller of the import ingress (bff-admin) with its own credential, distinct
 * from the eligibility callers' one. With no credential configured every call is refused (fail
 * closed); the comparison is constant time and the token is never logged.
 */
final class RegistryImportCredentialInterceptor extends ServiceCredentialServerInterceptor {
  private static final Logger LOG =
      LoggerFactory.getLogger(RegistryImportCredentialInterceptor.class);

  RegistryImportCredentialInterceptor(String importToken) {
    super(
        LOG,
        new Keys(
            BearerTokenInterceptor.INBOUND_CORRELATION_ID, BearerTokenInterceptor.TRACE_HEADERS),
        importToken);
  }
}
