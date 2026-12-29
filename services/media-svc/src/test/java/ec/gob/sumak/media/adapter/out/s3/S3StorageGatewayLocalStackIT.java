package ec.gob.sumak.media.adapter.out.s3;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.media.application.port.StorageGateway.UploadSpec;
import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.ResiliencePipeline;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** Real presigned PUT/GET, HEAD verification and abort against an S3-compatible container. */
class S3StorageGatewayLocalStackIT {
  private static final String BUCKET = "sumak-media-test";
  private static LocalStackContainer s3local;
  private static S3Client client;
  private static S3StorageGateway gateway;
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @BeforeAll
  static void start() {
    s3local =
        new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8.1"))
            .withServices(LocalStackContainer.Service.S3)
            .withEnv("S3_SKIP_SIGNATURE_VALIDATION", "0");
    s3local.start();
    var credentials =
        StaticCredentialsProvider.create(
            AwsBasicCredentials.create(s3local.getAccessKey(), s3local.getSecretKey()));
    var endpoint = URI.create(s3local.getEndpoint().toString());
    var path = S3Configuration.builder().pathStyleAccessEnabled(true).build();
    client =
        S3Client.builder()
            .region(Region.US_EAST_1)
            .credentialsProvider(credentials)
            .endpointOverride(endpoint)
            .serviceConfiguration(path)
            .build();
    client.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build());
    var presigner =
        S3Presigner.builder()
            .region(Region.US_EAST_1)
            .credentialsProvider(credentials)
            .endpointOverride(endpoint)
            .serviceConfiguration(path)
            .build();
    var settings =
        new S3Settings(
            "us-east-1",
            s3local.getEndpoint().toString(),
            true,
            Map.of("PRIVATE", BUCKET),
            "",
            "",
            Duration.ofSeconds(300),
            Duration.ofSeconds(5),
            3,
            Duration.ofSeconds(10));
    var breaker =
        new CircuitBreakerConfig(
            3, Duration.ofSeconds(10), 1, S3StorageConfiguration::isStoreFailure);
    gateway =
        new S3StorageGateway(
            client,
            presigner,
            settings,
            Clock.systemUTC(),
            ResiliencePipeline.builder("media-s3-read", Idempotency.IDEMPOTENT)
                .circuitBreaker(breaker)
                .timeout(Duration.ofSeconds(6))
                .build(),
            ResiliencePipeline.builder("media-s3-write", Idempotency.NON_IDEMPOTENT)
                .circuitBreaker(breaker)
                .timeout(Duration.ofSeconds(6))
                .build());
  }

  @AfterAll
  static void stop() {
    client.close();
    s3local.stop();
  }

  private static String sha(byte[] body) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
  }

  private static int put(String url, byte[] body, String type, String sha) throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create(url))
            .header("Content-Type", type)
            .header(
                "x-amz-checksum-sha256",
                Base64.getEncoder().encodeToString(HexFormat.of().parseHex(sha)))
            .PUT(HttpRequest.BodyPublishers.ofByteArray(body))
            .build();
    return HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
  }

  private static UploadSpec spec(String key, byte[] body, String sha) {
    return new UploadSpec(
        "PRIVATE", key, "image/jpeg", body.length, sha, java.time.Instant.now().plusSeconds(300));
  }

  @Test
  void uploadVerifyDownloadAndAbort() throws Exception {
    var key = "incident/" + UUID.randomUUID();
    var body = "synthetic image bytes".getBytes();
    var digest = sha(body);

    assertThat(gateway.inspect("PRIVATE", key)).isEmpty();

    var target = gateway.issueUploadTarget(spec(key, body, digest));
    assertThat(put(target.value(), body, "image/jpeg", digest)).isEqualTo(200);

    var stored = gateway.inspect("PRIVATE", key).orElseThrow();
    assertThat(stored.sizeBytes()).isEqualTo(body.length);
    assertThat(stored.sha256()).isEqualTo(digest);
    assertThat(stored.contentType()).isEqualTo("image/jpeg");

    var download =
        gateway.issueDownloadTarget("PRIVATE", key, java.time.Instant.now().plusSeconds(60));
    var response =
        HTTP.send(
            HttpRequest.newBuilder(URI.create(download.value())).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray());
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).isEqualTo(body);

    gateway.abort("PRIVATE", key);
    assertThat(gateway.inspect("PRIVATE", key)).isEmpty();
    gateway.abort("PRIVATE", key);
  }

  @Test
  void aBodyWithAnotherChecksumIsRejectedByTheStore() throws Exception {
    var key = "incident/" + UUID.randomUUID();
    var declared = "declared bytes".getBytes();
    var target = gateway.issueUploadTarget(spec(key, declared, sha(declared)));

    var other = "different bytes".getBytes();
    assertThat(put(target.value(), other, "image/jpeg", sha(declared))).isGreaterThanOrEqualTo(400);
    assertThat(gateway.inspect("PRIVATE", key)).isEmpty();
  }

  @Test
  void anExpiredTargetIsRefusedByTheStore() throws Exception {
    var key = "incident/" + UUID.randomUUID();
    var body = "late".getBytes();
    var expiring =
        new UploadSpec(
            "PRIVATE",
            key,
            "image/jpeg",
            body.length,
            sha(body),
            java.time.Instant.now().plusSeconds(1));
    var target = gateway.issueUploadTarget(expiring);

    Thread.sleep(2500);

    assertThat(put(target.value(), body, "image/jpeg", sha(body))).isEqualTo(403);
  }
}
