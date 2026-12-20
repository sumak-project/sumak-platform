package ec.gob.sumak.bffadmin.graphql;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.backend.CallContext;
import java.time.Instant;
import java.util.UUID;

/** Conversions between GraphQL values and Protobuf fields shared by every contract. */
final class Wire {
  private Wire() {}

  static Timestamp timestamp(Instant instant) {
    return Timestamp.newBuilder()
        .setSeconds(instant.getEpochSecond())
        .setNanos(instant.getNano())
        .build();
  }

  static Instant instant(Timestamp source) {
    return Instant.ofEpochSecond(source.getSeconds(), source.getNanos());
  }

  /** The contracts expose 64-bit versions as a 32-bit GraphQL Int. */
  static int version(long version) {
    if (version < Integer.MIN_VALUE || version > Integer.MAX_VALUE) {
      throw new ApiError(ApiError.Code.INTERNAL);
    }
    return (int) version;
  }

  /**
   * The {@code sub} of the verified token as the account or recipient reference; a subject that is
   * not a UUID is refused.
   */
  static String subject(CallContext caller) {
    String subject = caller.claim("sub");
    return uuid(subject == null ? "" : subject);
  }

  static String uuid(String text) {
    try {
      // fromString also accepts abbreviated groups.
      if (UUID.fromString(text).toString().equalsIgnoreCase(text)) {
        return text;
      }
    } catch (IllegalArgumentException invalid) {
      // Rejected below; the parser message quotes the value.
    }
    throw new ApiError(ApiError.Code.VALIDATION_FAILED);
  }
}
