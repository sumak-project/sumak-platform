package ec.gob.sumak.bffadmin.backend;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.logging.CorrelationId;
import io.grpc.Deadline;
import io.opentelemetry.context.Context;

/**
 * Caller of one HTTP request. A rejected caller has no token, so no backend call can be built for
 * it. The deadline bounds all backend calls of the request together.
 */
public final class CallContext {
  private final String accessToken;
  private final ApiError.Code rejection;
  private final String requestId;
  private final Deadline deadline;
  private final String correlationId;
  private final Context trace;

  private CallContext(
      String accessToken,
      ApiError.Code rejection,
      String requestId,
      Deadline deadline,
      String correlationId,
      Context trace) {
    this.trace = trace;
    this.correlationId = correlationId;
    this.accessToken = accessToken;
    this.rejection = rejection;
    this.requestId = requestId;
    this.deadline = deadline;
  }

  public static CallContext accepted(
      String accessToken, String requestId, Deadline deadline, String correlationId) {
    return new CallContext(accessToken, null, requestId, deadline, correlationId, Context.root());
  }

  public static CallContext accepted(String accessToken, String requestId, Deadline deadline) {
    return accepted(accessToken, requestId, deadline, CorrelationId.generate());
  }

  public static CallContext rejected(
      ApiError.Code reason, String requestId, Deadline deadline, String correlationId) {
    return new CallContext(null, reason, requestId, deadline, correlationId, Context.root());
  }

  /** Same caller whose backend calls become children of the span held by {@code trace}. */
  public CallContext withTrace(Context trace) {
    return new CallContext(accessToken, rejection, requestId, deadline, correlationId, trace);
  }

  /** Parent of the client spans of the backend calls; the root context when untraced. */
  Context trace() {
    return trace;
  }

  /** Raises the reason a rejected caller was rejected. */
  public void requireAuthenticated() {
    if (accessToken == null) {
      throw new ApiError(rejection);
    }
  }

  String requireAccessToken() {
    requireAuthenticated();
    return accessToken;
  }

  /** Id propagated to the backends in {@code x-correlation-id} and to every log line. */
  public String correlationId() {
    return correlationId;
  }

  public String requestId() {
    return requestId;
  }

  Deadline deadline() {
    return deadline;
  }

  /** Never prints the token. */
  @Override
  public String toString() {
    return "CallContext";
  }
}
