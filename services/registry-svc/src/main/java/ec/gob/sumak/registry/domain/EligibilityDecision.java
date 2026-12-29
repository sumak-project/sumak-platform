package ec.gob.sumak.registry.domain;

/** Outcome of a check. ALLOW is only ever the result of positive evidence, never a default. */
public enum EligibilityDecision {
  ALLOW,
  DENY,
  PENDING
}
