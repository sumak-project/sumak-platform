package ec.gob.sumak.voteeligibility.adapter.in;

import ec.gob.sumak.support.BearerTokenInterceptor;
import ec.gob.sumak.support.ServiceCredentialServerInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authenticates the calling service (bff-admin) with the service credential; with no credential
 * configured every call is refused (fail closed). The comparison is constant time and the token is
 * never logged. The caller identity is not forwarded to the use case.
 */
final class VoteEligibilityCredentialInterceptor extends ServiceCredentialServerInterceptor {
  private static final Logger LOG =
      LoggerFactory.getLogger(VoteEligibilityCredentialInterceptor.class);

  VoteEligibilityCredentialInterceptor(String serviceToken) {
    super(
        LOG,
        new Keys(
            BearerTokenInterceptor.INBOUND_CORRELATION_ID, BearerTokenInterceptor.TRACE_HEADERS),
        serviceToken);
  }
}
