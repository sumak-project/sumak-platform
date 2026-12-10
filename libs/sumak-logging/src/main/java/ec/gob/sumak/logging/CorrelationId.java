package ec.gob.sumak.logging;

import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/**
 * Transport-agnostic helper for the {@code correlation_id} MDC entry. HTTP filters, gRPC
 * interceptors, event consumers and jobs call {@link #open(String)} with the inbound id (or null)
 * and close the returned scope when the unit of work ends.
 */
public final class CorrelationId {
  public static final String MDC_KEY = "correlation_id";

  /** HTTP/gRPC metadata header name used to propagate the id. */
  public static final String HEADER = "x-correlation-id";

  private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._-]{8,64}");

  private CorrelationId() {}

  public static String generate() {
    return UUID.randomUUID().toString();
  }

  /** Returns the inbound id when well-formed; otherwise a new one (never trusts arbitrary text). */
  public static String resolve(String inbound) {
    return inbound != null && VALID.matcher(inbound).matches() ? inbound : generate();
  }

  public static String current() {
    return MDC.get(MDC_KEY);
  }

  public static void clear() {
    MDC.remove(MDC_KEY);
  }

  /** Sets the MDC entry and restores the previous value when closed. */
  public static Scope open(String inbound) {
    String previous = MDC.get(MDC_KEY);
    String id = resolve(inbound);
    MDC.put(MDC_KEY, id);
    return new Scope(id, previous);
  }

  public static final class Scope implements AutoCloseable {
    private final String id;
    private final String previous;

    private Scope(String id, String previous) {
      this.id = id;
      this.previous = previous;
    }

    public String id() {
      return id;
    }

    @Override
    public void close() {
      if (previous == null) {
        MDC.remove(MDC_KEY);
      } else {
        MDC.put(MDC_KEY, previous);
      }
    }
  }
}
