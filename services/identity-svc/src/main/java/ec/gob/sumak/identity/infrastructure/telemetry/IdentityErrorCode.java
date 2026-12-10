package ec.gob.sumak.identity.infrastructure.telemetry;

/** Bounded failure classification used by logs, metric labels and span attributes. */
public enum IdentityErrorCode {
  NONE,
  AUTHORIZATION_DENIED,
  ACCOUNT_NOT_FOUND,
  IDEMPOTENCY_CONFLICT,
  VERSION_CONFLICT,
  IDENTITY_ALREADY_LINKED,
  SUBJECT_NOT_PROVISIONED,
  INVALID_REQUEST,
  INVALID_STATE,
  SESSION_TERMINATION_FAILED,
  INTERNAL
}
