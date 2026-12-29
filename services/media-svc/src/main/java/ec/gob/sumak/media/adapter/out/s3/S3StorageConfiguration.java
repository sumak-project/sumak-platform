package ec.gob.sumak.media.adapter.out.s3;

import ec.gob.sumak.media.application.port.StorageGateway;
import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.OperationTimeoutException;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import ec.gob.sumak.resilience.RetryConfig;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Wires the S3 adapter only when {@code sumak.media.storage.s3.buckets} is set; otherwise the
 * refuse-all gateway stays. Credentials come from the SDK default chain (pod role in AWS, never a
 * key in code); the endpoint is set only for an S3-compatible local store.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression("'${sumak.media.storage.s3.buckets:}'.trim() != ''")
class S3StorageConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(S3StorageConfiguration.class);

  @Bean
  S3Settings s3Settings(
      @Value("${sumak.media.storage.s3.buckets}") String buckets,
      @Value("${sumak.media.storage.s3.region}") String region,
      @Value("${sumak.media.storage.s3.endpoint:}") String endpoint,
      @Value("${sumak.media.storage.s3.path-style:false}") boolean pathStyle,
      @Value("${sumak.media.storage.s3.sse:}") String sse,
      @Value("${sumak.media.storage.s3.kms-key-id:}") String kmsKeyId,
      @Value("${sumak.media.storage.s3.download-ttl:PT300S}") Duration downloadTtl,
      @Value("${sumak.media.storage.s3.timeout:PT3S}") Duration timeout,
      @Value("${sumak.media.storage.s3.failure-threshold:5}") int failureThreshold,
      @Value("${sumak.media.storage.s3.open-duration:PT30S}") Duration openDuration) {
    return new S3Settings(
        region,
        endpoint,
        pathStyle,
        S3Settings.parseBuckets(buckets),
        sse,
        kmsKeyId,
        downloadTtl,
        timeout,
        failureThreshold,
        openDuration);
  }

  @Bean(destroyMethod = "close")
  S3Client mediaS3Client(S3Settings settings) {
    var builder =
        S3Client.builder()
            .region(Region.of(settings.region()))
            .serviceConfiguration(
                S3Configuration.builder().pathStyleAccessEnabled(settings.pathStyle()).build())
            .overrideConfiguration(
                ClientOverrideConfiguration.builder()
                    .apiCallTimeout(settings.operationTimeout())
                    .apiCallAttemptTimeout(settings.operationTimeout())
                    .build());
    if (!settings.endpoint().isEmpty()) {
      builder.endpointOverride(URI.create(settings.endpoint()));
    }
    LOG.atInfo()
        .addKeyValue("operation", "storage_init")
        .log(
            "S3 client configured region={} custom_endpoint={} path_style={} bucket_classes={}",
            settings.region(),
            !settings.endpoint().isEmpty(),
            settings.pathStyle(),
            settings.buckets().keySet());
    return builder.build();
  }

  @Bean(destroyMethod = "close")
  S3Presigner mediaS3Presigner(S3Settings settings) {
    var builder =
        S3Presigner.builder()
            .region(Region.of(settings.region()))
            .serviceConfiguration(
                S3Configuration.builder().pathStyleAccessEnabled(settings.pathStyle()).build());
    if (!settings.endpoint().isEmpty()) {
      builder.endpointOverride(URI.create(settings.endpoint()));
    }
    return builder.build();
  }

  @Bean
  StorageGateway storageGateway(
      S3Client mediaS3Client,
      S3Presigner mediaS3Presigner,
      S3Settings settings,
      SumakObservability observability) {
    var telemetry = ResilienceTelemetry.of(observability);
    var reads =
        ResiliencePipeline.builder("media-s3-read", Idempotency.IDEMPOTENT)
            .telemetry(telemetry)
            .retry(
                new RetryConfig(
                    2,
                    Duration.ofMillis(100),
                    2.0,
                    Duration.ofSeconds(1),
                    S3StorageConfiguration::isStoreFailure))
            .circuitBreaker(breaker(settings))
            .timeout(settings.operationTimeout().plusSeconds(1))
            .build();
    var writes =
        ResiliencePipeline.builder("media-s3-write", Idempotency.NON_IDEMPOTENT)
            .telemetry(telemetry)
            .circuitBreaker(breaker(settings))
            .timeout(settings.operationTimeout().plusSeconds(1))
            .build();
    return new S3StorageGateway(
        mediaS3Client, mediaS3Presigner, settings, Clock.systemUTC(), reads, writes);
  }

  private static CircuitBreakerConfig breaker(S3Settings settings) {
    return new CircuitBreakerConfig(
        settings.failureThreshold(),
        settings.openDuration(),
        1,
        S3StorageConfiguration::isStoreFailure);
  }

  /** Infrastructure failures only; a 4xx answer is the store's decision, not an outage. */
  static boolean isStoreFailure(Throwable failure) {
    if (failure instanceof OperationTimeoutException) {
      return true;
    }
    if (failure instanceof software.amazon.awssdk.services.s3.model.S3Exception s3) {
      return s3.statusCode() >= 500;
    }
    return failure instanceof SdkException;
  }
}
