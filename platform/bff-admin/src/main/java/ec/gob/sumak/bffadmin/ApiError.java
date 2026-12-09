package ec.gob.sumak.bffadmin;

/** Failure reported to clients as {@code extensions.code} only; it never carries detail. */
public final class ApiError extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public enum Code {
    UNAUTHENTICATED,
    FORBIDDEN,
    NOT_FOUND,
    VALIDATION_FAILED,
    CONFLICT,
    PRECONDITION_FAILED,
    RATE_LIMITED,
    UNAVAILABLE,
    DEADLINE_EXCEEDED,
    INTERNAL
  }

  private final Code code;

  public ApiError(Code code) {
    super(code.name(), null, false, false);
    this.code = code;
  }

  public Code code() {
    return code;
  }
}
