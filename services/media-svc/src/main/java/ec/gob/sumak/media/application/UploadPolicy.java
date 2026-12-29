package ec.gob.sumak.media.application;

import ec.gob.sumak.media.domain.ResourceKind;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Size and type limits per resource kind (RF-MEDIA-04). The values are configuration, not code:
 * {@code KIND:content/type=bytes,...}.
 */
public final class UploadPolicy {
  /** RF-MEDIA-04: a citizen attaches at most five photos to one incident. */
  public static final int MAX_INCIDENT_PHOTOS = 5;

  private final Map<ResourceKind, Map<String, Long>> limits;

  private UploadPolicy(Map<ResourceKind, Map<String, Long>> limits) {
    this.limits = limits;
  }

  /**
   * @throws IllegalArgumentException if an entry is malformed, names an unknown kind or has a
   *     non-positive limit
   */
  public static UploadPolicy parse(String spec) {
    var limits = new EnumMap<ResourceKind, Map<String, Long>>(ResourceKind.class);
    for (var entry : spec.split(",")) {
      var trimmed = entry.trim();
      if (trimmed.isEmpty()) {
        continue;
      }
      int colon = trimmed.indexOf(':');
      int equals = trimmed.lastIndexOf('=');
      if (colon < 1 || equals < colon + 2) {
        throw new IllegalArgumentException("upload limit entry is malformed");
      }
      var kind = ResourceKind.valueOf(trimmed.substring(0, colon));
      var type = trimmed.substring(colon + 1, equals).toLowerCase(Locale.ROOT);
      long max = Long.parseLong(trimmed.substring(equals + 1));
      if (max <= 0) {
        throw new IllegalArgumentException("upload limit must be positive");
      }
      limits.computeIfAbsent(kind, k -> new HashMap<>()).put(type, max);
    }
    return new UploadPolicy(limits);
  }

  public Optional<Long> limitFor(ResourceKind kind, String contentType) {
    return Optional.ofNullable(limits.getOrDefault(kind, Map.of()).get(normalize(contentType)));
  }

  /**
   * @throws UploadNotAllowedException if the type is not allowed for the kind or the size is out of
   *     range
   */
  public void validate(ResourceKind kind, String contentType, long sizeBytes) {
    var max = limitFor(kind, contentType);
    if (max.isEmpty() || sizeBytes <= 0 || sizeBytes > max.get()) {
      throw new UploadNotAllowedException();
    }
  }

  /** Whether {@code count} files of this kind may belong to one resource. */
  public boolean withinCount(ResourceKind kind, int count) {
    return kind != ResourceKind.INCIDENT || count <= MAX_INCIDENT_PHOTOS;
  }

  private static String normalize(String contentType) {
    return contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
  }
}
