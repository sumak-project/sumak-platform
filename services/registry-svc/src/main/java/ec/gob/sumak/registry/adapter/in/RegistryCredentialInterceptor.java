package ec.gob.sumak.registry.adapter.in;

import ec.gob.sumak.support.BearerTokenInterceptor;
import ec.gob.sumak.support.ServiceCredentialServerInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authenticates the calling service (identity, vote-eligibility, incident) with the shared service
 * credential; with no credential configured every call is refused. The call context keys are the
 * shared ones read by {@code GrpcCalls}.
 */
final class RegistryCredentialInterceptor extends ServiceCredentialServerInterceptor {
  private static final Logger LOG = LoggerFactory.getLogger(RegistryCredentialInterceptor.class);

  RegistryCredentialInterceptor(String serviceToken) {
    super(
        LOG,
        new Keys(
            BearerTokenInterceptor.INBOUND_CORRELATION_ID, BearerTokenInterceptor.TRACE_HEADERS),
        serviceToken);
  }
}
