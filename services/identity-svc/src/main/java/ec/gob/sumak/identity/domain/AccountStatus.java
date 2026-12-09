package ec.gob.sumak.identity.domain;

public enum AccountStatus {
  /** Imported from the institutional registry; no OIDC subject until the first login. */
  PRE_REGISTERED,
  PENDING,
  ACTIVE,
  SUSPENDED
}
