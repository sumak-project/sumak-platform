package ec.gob.sumak.media.adapter.out.s3;

import ec.gob.sumak.media.application.port.StorageGateway;
import ec.gob.sumak.media.application.port.StorageUnavailableException;
import ec.gob.sumak.resilience.ResilienceException;
import ec.gob.sumak.resilience.ResiliencePipeline;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

/**
 * S3 implementation of {@link StorageGateway}. Presigned URLs are computed locally and returned as
 * opaque targets: they are never logged or stored, and the object key is not logged either. The
 * signed PUT binds the content type, the exact length and the SHA-256 (so S3 itself rejects a
 * different body); {@code inspect} reads the stored checksum back with a HEAD. Network calls (HEAD,
 * DELETE) go through the resilience pipelines; a missing object is an answer, not a failure.
 */
final class S3StorageGateway implements StorageGateway {
  private static final Logger LOG = LoggerFactory.getLogger(S3StorageGateway.class);
  private static final Duration MIN_TTL = Duration.ofSeconds(1);
  private static final Duration MAX_TTL = Duration.ofDays(7);

  private final S3Client client;
  private final S3Presigner presigner;
  private final S3Settings settings;
  private final Clock clock;
  private final ResiliencePipeline reads;
  private final ResiliencePipeline writes;

  S3StorageGateway(
      S3Client client,
      S3Presigner presigner,
      S3Settings settings,
      Clock clock,
      ResiliencePipeline reads,
      ResiliencePipeline writes) {
    this.client = client;
    this.presigner = presigner;
    this.settings = settings;
    this.clock = clock;
    this.reads = reads;
    this.writes = writes;
  }

  @Override
  public UploadTarget issueUploadTarget(UploadSpec spec) {
    var bucket = bucket(spec.bucketClass(), "storage_issue_upload_target");
    try {
      var put =
          PutObjectRequest.builder()
              .bucket(bucket)
              .key(spec.objectKey())
              .contentType(spec.contentType())
              .contentLength(spec.sizeBytes())
              .checksumSHA256(toBase64(spec.sha256()));
      applyEncryption(put);
      var presigned =
          presigner.presignPutObject(
              PutObjectPresignRequest.builder()
                  .signatureDuration(ttl(spec.expiresAt()))
                  .putObjectRequest(put.build())
                  .build());
      LOG.atInfo()
          .addKeyValue("operation", "storage_issue_upload_target")
          .log("upload target issued for bucket class {}", spec.bucketClass());
      return new UploadTarget(presigned.url().toString(), clientHeaders(presigned.signedHeaders()));
    } catch (SdkException | IllegalArgumentException e) {
      throw unavailable("storage_issue_upload_target", e);
    }
  }

  @Override
  public DownloadTarget issueDownloadTarget(
      String bucketClass, String objectKey, Instant expiresAt) {
    var bucket = bucket(bucketClass, "storage_issue_download_target");
    try {
      var presigned =
          presigner.presignGetObject(
              GetObjectPresignRequest.builder()
                  .signatureDuration(ttl(expiresAt))
                  .getObjectRequest(
                      GetObjectRequest.builder().bucket(bucket).key(objectKey).build())
                  .build());
      LOG.atInfo()
          .addKeyValue("operation", "storage_issue_download_target")
          .log("download target issued for bucket class {}", bucketClass);
      return new DownloadTarget(presigned.url().toString());
    } catch (SdkException e) {
      throw unavailable("storage_issue_download_target", e);
    }
  }

  @Override
  public Optional<StoredObject> inspect(String bucketClass, String objectKey) {
    var bucket = bucket(bucketClass, "storage_inspect");
    try {
      var head =
          reads.execute(
              () -> {
                try {
                  return Optional.of(
                      client.headObject(
                          HeadObjectRequest.builder()
                              .bucket(bucket)
                              .key(objectKey)
                              .checksumMode(ChecksumMode.ENABLED)
                              .build()));
                } catch (S3Exception e) {
                  if (e.statusCode() == 404) {
                    return Optional.<HeadObjectResponse>empty();
                  }
                  throw e;
                }
              });
      if (head.isEmpty()) {
        LOG.atInfo()
            .addKeyValue("operation", "storage_inspect")
            .log("object not found in bucket class {}", bucketClass);
        return Optional.empty();
      }
      var h = head.get();
      var sha = h.checksumSHA256() == null ? "" : toHex(h.checksumSHA256());
      if (sha.isEmpty()) {
        LOG.atWarn()
            .addKeyValue("operation", "storage_inspect")
            .addKeyValue("error_code", "CHECKSUM_ABSENT")
            .log("stored object has no SHA-256 checksum, it cannot match");
      }
      var version = h.versionId() != null ? h.versionId() : stripQuotes(h.eTag());
      LOG.atDebug()
          .addKeyValue("operation", "storage_inspect")
          .log("object inspected size={}", h.contentLength());
      return Optional.of(new StoredObject(h.contentLength(), sha, h.contentType(), version));
    } catch (SdkException | ResilienceException e) {
      throw unavailable("storage_inspect", e);
    }
  }

  @Override
  public void abort(String bucketClass, String objectKey) {
    var bucket = bucket(bucketClass, "storage_abort");
    try {
      writes.run(
          () ->
              client.deleteObject(
                  DeleteObjectRequest.builder().bucket(bucket).key(objectKey).build()));
      LOG.atInfo()
          .addKeyValue("operation", "storage_abort")
          .log("orphan object removed from bucket class {}", bucketClass);
    } catch (SdkException | ResilienceException e) {
      throw unavailable("storage_abort", e);
    }
  }

  /**
   * The signed headers the client must repeat. {@code host} and {@code content-length} are set by
   * the HTTP client itself.
   */
  private static Map<String, String> clientHeaders(Map<String, List<String>> signed) {
    var headers = new TreeMap<String, String>();
    signed.forEach(
        (name, values) -> {
          var lower = name.toLowerCase(Locale.ROOT);
          if (!lower.equals("host") && !lower.equals("content-length")) {
            headers.put(lower, String.join(",", values));
          }
        });
    return headers;
  }

  private void applyEncryption(PutObjectRequest.Builder put) {
    if (settings.sse().isEmpty()) {
      return;
    }
    put.serverSideEncryption(ServerSideEncryption.fromValue(settings.sse()));
    if (!settings.kmsKeyId().isEmpty()) {
      put.ssekmsKeyId(settings.kmsKeyId());
    }
  }

  private String bucket(String bucketClass, String operation) {
    var bucket = settings.buckets().get(bucketClass);
    if (bucket == null) {
      LOG.atError()
          .addKeyValue("operation", operation)
          .addKeyValue("error_code", "BUCKET_NOT_CONFIGURED")
          .log("no bucket configured for bucket class {}", bucketClass);
      throw new StorageUnavailableException();
    }
    return bucket;
  }

  private Duration ttl(Instant expiresAt) {
    var ttl = Duration.between(clock.instant(), expiresAt);
    if (ttl.compareTo(MIN_TTL) < 0) {
      return MIN_TTL;
    }
    return ttl.compareTo(MAX_TTL) > 0 ? MAX_TTL : ttl;
  }

  private static StorageUnavailableException unavailable(String operation, Exception cause) {
    // Only the exception class is logged: SDK messages may carry endpoints or request details.
    LOG.atError()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", "STORAGE_UNAVAILABLE")
        .log("object store call failed: {}", cause.getClass().getSimpleName());
    return new StorageUnavailableException();
  }

  private static String toBase64(String hex) {
    return Base64.getEncoder().encodeToString(HexFormat.of().parseHex(hex));
  }

  private static String toHex(String base64) {
    return HexFormat.of().formatHex(Base64.getDecoder().decode(base64));
  }

  private static String stripQuotes(String etag) {
    return etag == null ? "" : etag.replace("\"", "");
  }
}
