package ec.gob.sumak.media.adapter.out.s3;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Object-store settings, all injected from the environment. {@code buckets} maps a bucket class to
 * a bucket name; {@code endpoint} is set only for an S3-compatible local store; {@code sse} is
 * empty (bucket default encryption), {@code AES256} or {@code aws:kms}.
 */
record S3Settings(
    String region,
    String endpoint,
    boolean pathStyle,
    Map<String, String> buckets,
    String sse,
    String kmsKeyId,
    Duration downloadTtl,
    Duration operationTimeout,
    int failureThreshold,
    Duration openDuration) {

  S3Settings {
    Objects.requireNonNull(region, "region");
    Objects.requireNonNull(buckets, "buckets");
    endpoint = endpoint == null ? "" : endpoint.strip();
    sse = sse == null ? "" : sse.strip();
    kmsKeyId = kmsKeyId == null ? "" : kmsKeyId.strip();
    if (!sse.isEmpty() && !sse.equals("AES256") && !sse.equals("aws:kms")) {
      throw new IllegalArgumentException("sse must be empty, AES256 or aws:kms");
    }
    if (buckets.isEmpty()) {
      throw new IllegalArgumentException("at least one bucket must be configured");
    }
    buckets = Map.copyOf(buckets);
  }

  /** Parses {@code CLASS=bucket,CLASS2=bucket2}. */
  static Map<String, String> parseBuckets(String value) {
    var result = new LinkedHashMap<String, String>();
    if (value == null || value.isBlank()) {
      return result;
    }
    for (var entry : value.split(",")) {
      var parts = entry.strip().split("=", 2);
      if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
        throw new IllegalArgumentException("buckets must be CLASS=bucket pairs");
      }
      result.put(parts[0].strip(), parts[1].strip());
    }
    return result;
  }
}
