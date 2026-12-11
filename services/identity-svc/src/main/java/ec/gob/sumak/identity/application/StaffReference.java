package ec.gob.sumak.identity.application;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Opaque, stable reference of a staff member derived from the national identifier with a keyed
 * hash, so identity can match the same person later without ever storing the identifier.
 */
public final class StaffReference {
  static final String PREFIX = "gad:";
  private static final String ALGORITHM = "HmacSHA256";

  private final byte[] key;

  public StaffReference(byte[] key) {
    Objects.requireNonNull(key, "key");
    if (key.length < 16) {
      throw new IllegalArgumentException("staff reference key must have at least 16 bytes");
    }
    this.key = key.clone();
  }

  public String of(String nationalId) {
    Objects.requireNonNull(nationalId, "nationalId");
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(new SecretKeySpec(key, ALGORITHM));
      return PREFIX
          + HexFormat.of().formatHex(mac.doFinal(nationalId.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException | InvalidKeyException failure) {
      throw new IllegalStateException("HMAC-SHA256 is unavailable", failure);
    }
  }
}
