package ec.gob.sumak.citizen.application;

/** Inbound port of the IdentityLinked consumer: adapters call this, never the concrete service. */
public interface IdentityLinkedUseCase {
  /** Idempotent: applying the same event again has no second effect. */
  ApplyOutcome apply(IdentityLinkedEvent event);
}
