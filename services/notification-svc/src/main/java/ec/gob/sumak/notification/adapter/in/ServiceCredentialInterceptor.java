package ec.gob.sumak.notification.adapter.in;

import ec.gob.sumak.support.ServiceCredentialServerInterceptor;
import io.grpc.Context;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Authenticates the calling service (the BFF); see {@link ServiceCredentialServerInterceptor}. */
final class ServiceCredentialInterceptor extends ServiceCredentialServerInterceptor {
  private static final Logger LOG = LoggerFactory.getLogger(ServiceCredentialInterceptor.class);
  static final Context.Key<String> INBOUND_CORRELATION_ID =
      Context.key("notification.correlation-id");
  static final Context.Key<Map<String, String>> TRACE_HEADERS =
      Context.key("notification.trace-headers");

  ServiceCredentialInterceptor(String serviceToken) {
    super(LOG, new Keys(INBOUND_CORRELATION_ID, TRACE_HEADERS), serviceToken);
  }
}
