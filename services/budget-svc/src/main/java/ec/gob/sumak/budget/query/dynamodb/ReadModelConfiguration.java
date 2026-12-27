package ec.gob.sumak.budget.query.dynamodb;

import ec.gob.sumak.budget.query.BudgetPublishedProjector;
import ec.gob.sumak.budget.query.ProjectBudgetPublishedService;
import ec.gob.sumak.budget.query.PublishedBudgetReadService;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClientBuilder;

/**
 * Wires the read model. Table, region and endpoint come only from the environment; credentials from
 * the SDK default chain (the pod role in AWS, never a key in the code). The endpoint is set only
 * for a local DynamoDB; in AWS it stays empty.
 */
@Configuration(proxyBeanMethods = false)
@Profile("query & !migration")
@ConditionalOnProperty(name = "sumak.budget.read.enabled", havingValue = "true")
class ReadModelConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(ReadModelConfiguration.class);

  @Bean(destroyMethod = "close")
  DynamoDbClient budgetReadDynamoDb(
      @Value("${sumak.budget.read.dynamodb.region}") String region,
      @Value("${sumak.budget.read.dynamodb.endpoint:}") String endpoint,
      @Value("${sumak.budget.read.dynamodb.call-timeout:PT3S}") Duration callTimeout,
      @Value("${sumak.budget.read.dynamodb.attempt-timeout:PT1S}") Duration attemptTimeout) {
    DynamoDbClientBuilder builder =
        DynamoDbClient.builder()
            .region(Region.of(region))
            .overrideConfiguration(
                ClientOverrideConfiguration.builder()
                    .apiCallTimeout(callTimeout)
                    .apiCallAttemptTimeout(attemptTimeout)
                    .build());
    if (!endpoint.isBlank()) {
      builder.endpointOverride(URI.create(endpoint));
    }
    LOG.atInfo()
        .addKeyValue("operation", "read_store_init")
        .log(
            "DynamoDB client configured region={} custom_endpoint={}", region, !endpoint.isBlank());
    return builder.build();
  }

  @Bean
  DynamoBudgetReadModel budgetReadModel(
      DynamoDbClient budgetReadDynamoDb,
      @Value("${sumak.budget.read.dynamodb.table}") String table) {
    LOG.atInfo().addKeyValue("operation", "read_store_init").log("Read model table={}", table);
    return new DynamoBudgetReadModel(budgetReadDynamoDb, table);
  }

  @Bean
  BudgetPublishedProjector budgetPublishedProjector(DynamoBudgetReadModel model) {
    return new ProjectBudgetPublishedService(model, Clock.systemUTC());
  }

  @Bean
  PublishedBudgetReadService publishedBudgetReadService(DynamoBudgetReadModel model) {
    return new PublishedBudgetReadService(model);
  }
}
