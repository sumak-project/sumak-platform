package ec.gob.sumak.notification.application;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** Name-based UUID version 5 (RFC 4122, SHA-1) in a fixed namespace of this service. */
public final class NameBasedUuid {
  private static final UUID NAMESPACE = UUID.fromString("6f0c6f6e-5a3b-4e43-9a52-4e6f74696679");

  private NameBasedUuid() {}

  public static UUID of(String name) {
    try {
      var sha1 = MessageDigest.getInstance("SHA-1");
      sha1.update(
          ByteBuffer.allocate(16)
              .putLong(NAMESPACE.getMostSignificantBits())
              .putLong(NAMESPACE.getLeastSignificantBits())
              .array());
      byte[] hash = sha1.digest(name.getBytes(StandardCharsets.UTF_8));
      hash[6] = (byte) ((hash[6] & 0x0f) | 0x50);
      hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
      var buffer = ByteBuffer.wrap(hash, 0, 16);
      return new UUID(buffer.getLong(), buffer.getLong());
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-1 is required by the platform", impossible);
    }
  }
}
