package ec.gob.sumak.bffadmin.backend;

import ec.gob.sumak.bffadmin.ApiError;
import io.grpc.Deadline;

/**
 * Caller of one HTTP request. A rejected caller has no token, so no backend call can be built for
 * it. The deadline bounds all backend calls of the request together.
 */
public final class CallContext {
  private final String accessToken;
  private final ApiError.Code rejection;
  private final String requestId;
  private final Deadline deadline;

  private CallContext(
      String accessToken, ApiError.Code rejection, String requestId, Deadline deadline) {
    this.accessToken = accessToken;
    this.rejection = rejection;
    this.requestId = requestId;
    this.deadline = deadline;
  }

  public static CallContext accepted(String accessToken, String requestId, Deadline deadline) {
    return new CallContext(accessToken, null, requestId, deadline);
  }

  public static CallContext rejected(ApiError.Code reason, String requestId, Deadline deadline) {
    return new CallContext(null, reason, requestId, deadline);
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
