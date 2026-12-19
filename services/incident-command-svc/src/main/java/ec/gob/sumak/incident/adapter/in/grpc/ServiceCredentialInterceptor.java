package ec.gob.sumak.incident.adapter.in.grpc;

import ec.gob.sumak.support.ServiceCredentialServerInterceptor;
import io.grpc.Context;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Only holders of the service credential (the BFF) may call; it supplies account_ref. */
final class ServiceCredentialInterceptor extends ServiceCredentialServerInterceptor {
  private static final Logger LOG = LoggerFactory.getLogger(ServiceCredentialInterceptor.class);

  static final Context.Key<String> INBOUND_CORRELATION_ID = Context.key("incident.correlation-id");
  static final Context.Key<Map<String, String>> TRACE_HEADERS =
      Context.key("incident.trace-headers");

  ServiceCredentialInterceptor(String serviceToken) {
    super(LOG, new Keys(INBOUND_CORRELATION_ID, TRACE_HEADERS), serviceToken);
  }
}
