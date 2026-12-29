package ec.gob.sumak.votetally.adapter.in;

import ec.gob.sumak.support.BearerTokenInterceptor;
import ec.gob.sumak.support.ServiceCredentialServerInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authenticates the calling service with the service credential; with no credential configured
 * every call is refused (fail closed). The comparison is constant time and the token is never
 * logged.
 */
final class VoteTallyCredentialInterceptor extends ServiceCredentialServerInterceptor {
  private static final Logger LOG = LoggerFactory.getLogger(VoteTallyCredentialInterceptor.class);

  VoteTallyCredentialInterceptor(String serviceToken) {
    super(
        LOG,
        new Keys(
            BearerTokenInterceptor.INBOUND_CORRELATION_ID, BearerTokenInterceptor.TRACE_HEADERS),
        serviceToken);
  }
}
