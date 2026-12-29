package ec.gob.sumak.registry.adapter.out;

import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.registry.application.port.HmacKeyProvider;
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
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.exception.SdkServiceException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;

/**
 * Wires the Secrets Manager pepper custody only when {@code sumak.registry.key-custody.secret-id}
 * (env {@code REGISTRY_PEPPER_SECRET_ID}) is set; otherwise {@link UnavailableHmacKeyProvider}
 * stays. Credentials come from the SDK default chain (pod role in AWS, never a key in code); the
 * endpoint override exists only for a local Secrets Manager-compatible store.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
@ConditionalOnExpression("'${sumak.registry.key-custody.secret-id:}'.trim() != ''")
class KeyCustodyConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(KeyCustodyConfiguration.class);

  @Bean(destroyMethod = "close")
  SecretsManagerClient registrySecretsManagerClient(
      @Value("${sumak.registry.key-custody.region}") String region,
      @Value("${sumak.registry.key-custody.endpoint:}") String endpoint,
      @Value("${sumak.registry.key-custody.timeout:PT2S}") Duration timeout) {
    var builder =
        SecretsManagerClient.builder()
            .region(Region.of(region))
            .overrideConfiguration(c -> c.apiCallTimeout(timeout).apiCallAttemptTimeout(timeout));
    if (!endpoint.isBlank()) {
      builder.endpointOverride(URI.create(endpoint.strip()));
    }
    LOG.atInfo()
        .addKeyValue("operation", "key_custody_init")
        .log(
            "Secrets Manager client configured region={} custom_endpoint={}",
            region,
            !endpoint.isBlank());
    return builder.build();
  }

  @Bean
  HmacKeyProvider hmacKeyProvider(
      SecretsManagerClient registrySecretsManagerClient,
      SumakObservability observability,
      @Value("${sumak.registry.key-custody.secret-id}") String secretId,
      @Value("${sumak.registry.key-custody.timeout:PT2S}") Duration timeout,
      @Value("${sumak.registry.key-custody.cache-ttl:PT5M}") Duration cacheTtl,
      @Value("${sumak.registry.key-custody.failure-threshold:5}") int failureThreshold,
      @Value("${sumak.registry.key-custody.open-duration:PT30S}") Duration openDuration) {
    var pipeline =
        ResiliencePipeline.builder("registry-pepper-read", Idempotency.IDEMPOTENT)
            .telemetry(ResilienceTelemetry.of(observability))
            .retry(
                new RetryConfig(
                    2,
                    Duration.ofMillis(100),
                    2.0,
                    Duration.ofSeconds(1),
                    KeyCustodyConfiguration::isTransient))
            .circuitBreaker(
                new CircuitBreakerConfig(
                    failureThreshold, openDuration, 1, KeyCustodyConfiguration::isTransient))
            .timeout(timeout.plusSeconds(1))
            .build();
    LOG.atInfo()
        .addKeyValue("operation", "key_custody_init")
        .log("Secrets Manager HMAC key custody enabled cache_ttl={}", cacheTtl);
    return new SecretsManagerHmacKeyProvider(
        new AwsSecretSource(registrySecretsManagerClient, secretId),
        pipeline,
        Clock.systemUTC(),
        cacheTtl);
  }

  /** Infrastructure failures only; a 4xx (missing secret, no permission) is not retried. */
  static boolean isTransient(Throwable failure) {
    if (failure instanceof OperationTimeoutException) {
      return true;
    }
    if (failure instanceof SdkServiceException service) {
      return service.statusCode() >= 500 || service.isThrottlingException();
    }
    return failure instanceof SdkException;
  }
}
