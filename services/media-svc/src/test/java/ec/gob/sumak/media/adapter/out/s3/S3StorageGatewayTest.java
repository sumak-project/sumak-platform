package ec.gob.sumak.media.adapter.out.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ec.gob.sumak.media.application.port.StorageGateway.UploadSpec;
import ec.gob.sumak.media.application.port.StorageUnavailableException;
import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.ResiliencePipeline;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** Unit tests with a scripted S3 client; the presigner is real but signs offline. */
class S3StorageGatewayTest {
  private static final Instant NOW = Instant.parse("2026-12-28T10:00:00Z");
  private static final String SHA = "ab".repeat(32);
  private static final String KEY = "incident/3f2b8f6e-0000-4000-8000-000000000001";

  private final List<Object> requests = new ArrayList<>();
  private Function<Object, Object> answer = r -> null;

  private S3Client client() {
    return (S3Client)
        Proxy.newProxyInstance(
            S3Client.class.getClassLoader(),
            new Class<?>[] {S3Client.class},
            (proxy, method, args) -> {
              if (method.getName().equals("close")) {
                return null;
              }
              requests.add(args[0]);
              try {
                return answer.apply(args[0]);
              } catch (RuntimeException e) {
                throw e;
              }
            });
  }

  private S3StorageGateway gateway(String sse) {
    var settings =
        new S3Settings(
            "us-east-1",
            "http://127.0.0.1:9000",
            true,
            Map.of("PRIVATE", "sumak-media-private"),
            sse,
            "",
            Duration.ofSeconds(300),
            Duration.ofSeconds(2),
            2,
            Duration.ofSeconds(30));
    var presigner =
        S3Presigner.builder()
            .region(Region.US_EAST_1)
            .credentialsProvider(
                StaticCredentialsProvider.create(
                    AwsBasicCredentials.create("AKIAEXAMPLE", "secret")))
            .endpointOverride(URI.create(settings.endpoint()))
            .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
            .build();
    var breaker =
        new CircuitBreakerConfig(
            settings.failureThreshold(),
            settings.openDuration(),
            1,
            S3StorageConfiguration::isStoreFailure);
    var reads =
        ResiliencePipeline.builder("media-s3-read", Idempotency.IDEMPOTENT)
            .circuitBreaker(breaker)
            .timeout(Duration.ofSeconds(2))
            .build();
    var writes =
        ResiliencePipeline.builder("media-s3-write", Idempotency.NON_IDEMPOTENT)
            .circuitBreaker(breaker)
            .timeout(Duration.ofSeconds(2))
            .build();
    return new S3StorageGateway(
        client(), presigner, settings, Clock.fixed(NOW, ZoneOffset.UTC), reads, writes);
  }

  private static UploadSpec spec(String bucketClass) {
    return new UploadSpec(
        bucketClass, KEY, "image/jpeg", 2048, SHA, NOW.plus(Duration.ofSeconds(300)));
  }

  private static S3Exception status(int code) {
    return (S3Exception) S3Exception.builder().statusCode(code).message("boom endpoint").build();
  }

  @Test
  void uploadTargetSignsTypeLengthChecksumAndExpiry() {
    var target = gateway("").issueUploadTarget(spec("PRIVATE"));
    var url = target.value();

    assertThat(url).startsWith("http://127.0.0.1:9000/sumak-media-private/" + KEY);
    assertThat(url).contains("X-Amz-Expires=300");
    var signed = url.substring(url.indexOf("X-Amz-SignedHeaders=")).toLowerCase();
    assertThat(signed).contains("content-type").contains("x-amz-checksum-sha256");
    assertThat(url).doesNotContain("x-amz-server-side-encryption");
  }

  @Test
  void uploadTargetExposesTheSignedHeadersTheClientMustSend() {
    var headers = gateway("AES256").issueUploadTarget(spec("PRIVATE")).headers();

    assertThat(headers)
        .containsEntry("content-type", "image/jpeg")
        .containsKey("x-amz-checksum-sha256")
        .containsKey("x-amz-server-side-encryption")
        .doesNotContainKey("host");
  }

  @Test
  void configuredEncryptionIsSigned() {
    var url = gateway("AES256").issueUploadTarget(spec("PRIVATE")).value().toLowerCase();

    assertThat(url).contains("x-amz-server-side-encryption");
  }

  @Test
  void targetsAreRedactedInToString() {
    var gw = gateway("");
    var upload = gw.issueUploadTarget(spec("PRIVATE"));
    var download = gw.issueDownloadTarget("PRIVATE", KEY, NOW.plusSeconds(60));

    assertThat(upload.toString()).isEqualTo("UploadTarget[redacted]").doesNotContain("http");
    assertThat(download.toString()).isEqualTo("DownloadTarget[redacted]").doesNotContain("http");
  }

  @Test
  void downloadTargetExpiresWhenRequested() {
    var target = gateway("").issueDownloadTarget("PRIVATE", KEY, NOW.plusSeconds(120));

    assertThat(target.value()).contains("X-Amz-Expires=120").contains("/sumak-media-private/");
  }

  @Test
  void unknownBucketClassIsRefused() {
    var gw = gateway("");

    assertThatThrownBy(() -> gw.issueUploadTarget(spec("PUBLIC")))
        .isInstanceOf(StorageUnavailableException.class);
    assertThatThrownBy(() -> gw.inspect("PUBLIC", KEY))
        .isInstanceOf(StorageUnavailableException.class);
  }

  @Test
  void inspectReturnsSizeChecksumAndVersion() {
    var base64 = Base64.getEncoder().encodeToString(HexFormat.of().parseHex(SHA));
    answer =
        r ->
            HeadObjectResponse.builder()
                .contentLength(2048L)
                .checksumSHA256(base64)
                .contentType("image/jpeg")
                .versionId("v-1")
                .build();

    var stored = gateway("").inspect("PRIVATE", KEY).orElseThrow();

    assertThat(stored.sizeBytes()).isEqualTo(2048);
    assertThat(stored.sha256()).isEqualTo(SHA);
    assertThat(stored.contentType()).isEqualTo("image/jpeg");
    assertThat(stored.objectVersion()).isEqualTo("v-1");
    var head = (HeadObjectRequest) requests.get(0);
    assertThat(head.bucket()).isEqualTo("sumak-media-private");
    assertThat(head.checksumModeAsString()).isEqualTo("ENABLED");
  }

  @Test
  void inspectFallsBackToEtagAndEmptyChecksum() {
    answer =
        r ->
            HeadObjectResponse.builder()
                .contentLength(1L)
                .contentType("a/b")
                .eTag("\"e1\"")
                .build();

    var stored = gateway("").inspect("PRIVATE", KEY).orElseThrow();

    assertThat(stored.sha256()).isEmpty();
    assertThat(stored.objectVersion()).isEqualTo("e1");
  }

  @Test
  void missingObjectIsEmptyAndDoesNotTripTheBreaker() {
    answer =
        r -> {
          throw status(404);
        };
    var gw = gateway("");

    for (int i = 0; i < 5; i++) {
      assertThat(gw.inspect("PRIVATE", KEY)).isEmpty();
    }
  }

  @Test
  void serverErrorsBecomeUnavailableAndOpenTheCircuit() {
    answer =
        r -> {
          throw status(503);
        };
    var gw = gateway("");

    for (int i = 0; i < 4; i++) {
      assertThatThrownBy(() -> gw.inspect("PRIVATE", KEY))
          .isInstanceOf(StorageUnavailableException.class)
          .hasMessageNotContaining("boom");
    }
    var before = requests.size();
    assertThatThrownBy(() -> gw.inspect("PRIVATE", KEY))
        .isInstanceOf(StorageUnavailableException.class);
    assertThat(requests).hasSize(before);
  }

  @Test
  void abortDeletesTheObjectOnce() {
    answer = r -> DeleteObjectResponse.builder().build();

    gateway("").abort("PRIVATE", KEY);

    var delete = (DeleteObjectRequest) requests.get(0);
    assertThat(delete.bucket()).isEqualTo("sumak-media-private");
    assertThat(delete.key()).isEqualTo(KEY);
    assertThat(requests).hasSize(1);
  }

  @Test
  void abortFailureIsUnavailableAndNotRetried() {
    answer =
        r -> {
          throw status(500);
        };

    assertThatThrownBy(() -> gateway("").abort("PRIVATE", KEY))
        .isInstanceOf(StorageUnavailableException.class);
    assertThat(requests).hasSize(1);
  }

  @Test
  void logsNeverCarryUrlsKeysOrSdkMessages() {
    var logger = (Logger) LoggerFactory.getLogger(S3StorageGateway.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    var previous = logger.getLevel();
    logger.setLevel(ch.qos.logback.classic.Level.DEBUG);
    try {
      var gw = gateway("");
      var upload = gw.issueUploadTarget(spec("PRIVATE"));
      gw.issueDownloadTarget("PRIVATE", KEY, NOW.plusSeconds(60));
      answer = r -> HeadObjectResponse.builder().contentLength(1L).contentType("a/b").build();
      gw.inspect("PRIVATE", KEY);
      answer =
          r -> {
            throw status(503);
          };
      assertThatThrownBy(() -> gw.inspect("PRIVATE", KEY));
      assertThatThrownBy(() -> gw.abort("PRIVATE", KEY));
      assertThat(appender.list).isNotEmpty();
      for (var event : appender.list) {
        var text = event.getFormattedMessage() + event.getKeyValuePairs();
        assertThat(text)
            .doesNotContain("X-Amz")
            .doesNotContain("http")
            .doesNotContain(KEY)
            .doesNotContain("AKIAEXAMPLE")
            .doesNotContain("boom")
            .doesNotContain(upload.value());
        assertThat(event.getThrowableProxy()).isNull();
      }
    } finally {
      logger.detachAppender(appender);
      logger.setLevel(previous);
    }
  }

  @Test
  void settingsParseBucketsAndValidateEncryption() {
    assertThat(S3Settings.parseBuckets("PRIVATE=a, PUBLIC_APPROVED=b"))
        .containsEntry("PRIVATE", "a")
        .containsEntry("PUBLIC_APPROVED", "b");
    assertThat(S3Settings.parseBuckets("")).isEmpty();
    assertThatThrownBy(() -> S3Settings.parseBuckets("PRIVATE"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new S3Settings(
                    "r",
                    "",
                    false,
                    Map.of("P", "b"),
                    "DES",
                    "",
                    Duration.ZERO,
                    Duration.ZERO,
                    1,
                    Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
