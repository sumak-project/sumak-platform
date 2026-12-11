package ec.gob.sumak.identity.application;

/** Outcome counts of one import run; never carries identifiers. */
public record PreRegistrationSummary(int read, int created, int skipped) {}
