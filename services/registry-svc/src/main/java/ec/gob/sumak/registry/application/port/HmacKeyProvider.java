package ec.gob.sumak.registry.application.port;

/** Custody of the document HMAC key: the key never leaves the adapter. */
public interface HmacKeyProvider {
  /** Lowercase hexadecimal HMAC-SHA-256 of the normalized document. */
  String documentHmac(String normalizedDocument);
}
