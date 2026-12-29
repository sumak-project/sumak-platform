package ec.gob.sumak.registry.adapter.out;

/** Reads the raw custody secret (a JSON document) from the secret store. Idempotent read. */
@FunctionalInterface
interface SecretSource {
  /** The secret text, or null when the store has none. Never logged by callers. */
  String fetch();
}
