package ec.gob.sumak.budget.query.dynamodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.budget.query.ApplyOutcome;
import ec.gob.sumak.budget.query.BudgetPublishedFact;
import ec.gob.sumak.budget.query.EventIntegrityException;
import ec.gob.sumak.budget.query.ProjectBudgetPublishedService;
import ec.gob.sumak.budget.query.PublishedBudgetReadService;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * Real DynamoDB semantics (conditional transactions, key order). Uses DynamoDB Local in a
 * Testcontainers container, or the endpoint in {@code BUDGET_TEST_DYNAMODB_ENDPOINT}; without
 * either the tests are skipped, never reported as passed.
 */
class DynamoBudgetReadModelIT {
  private static final String TABLE = "sumak_budget_read";
  private static GenericContainer<?> container;
  private static DynamoDbClient client;
  private static DynamoBudgetReadModel model;

  @BeforeAll
  static void connect() {
    String endpoint = System.getenv("BUDGET_TEST_DYNAMODB_ENDPOINT");
    if (endpoint == null || endpoint.isBlank()) {
      Assumptions.assumeTrue(
          dockerAvailable(), "NOT_RUN: no Docker and no BUDGET_TEST_DYNAMODB_ENDPOINT");
      container =
          new GenericContainer<>("amazon/dynamodb-local:3.3.2")
              .withCommand("-jar", "DynamoDBLocal.jar", "-inMemory", "-sharedDb")
              .withExposedPorts(8000);
      container.start();
      endpoint = "http://" + container.getHost() + ":" + container.getMappedPort(8000);
    }
    client =
        DynamoDbClient.builder()
            .endpointOverride(URI.create(endpoint))
            .region(Region.US_EAST_1)
            // Local emulator only: any value is accepted, none is a real credential.
            .credentialsProvider(
                StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")))
            .build();
    client.createTable(
        CreateTableRequest.builder()
            .tableName(TABLE)
            .billingMode(BillingMode.PAY_PER_REQUEST)
            .attributeDefinitions(
                AttributeDefinition.builder()
                    .attributeName("PK")
                    .attributeType(ScalarAttributeType.S)
                    .build(),
                AttributeDefinition.builder()
                    .attributeName("SK")
                    .attributeType(ScalarAttributeType.S)
                    .build())
            .keySchema(
                KeySchemaElement.builder().attributeName("PK").keyType(KeyType.HASH).build(),
                KeySchemaElement.builder().attributeName("SK").keyType(KeyType.RANGE).build())
            .build());
    model = new DynamoBudgetReadModel(client, TABLE);
  }

  private static boolean dockerAvailable() {
    try {
      return DockerClientFactory.instance().isDockerAvailable();
    } catch (RuntimeException | LinkageError unusable) {
      return false;
    }
  }

  @AfterAll
  static void disconnect() {
    if (client != null) {
      client.close();
    }
    if (container != null) {
      container.stop();
    }
  }

  private static BudgetPublishedFact fact(
      UUID eventId, int year, long publicationVersion, long aggregateVersion, String digest) {
    return new BudgetPublishedFact(
        eventId,
        Instant.parse("2026-12-01T10:00:00Z"),
        aggregateVersion,
        UUID.randomUUID(),
        year,
        publicationVersion,
        Instant.parse("2026-12-01T09:59:00Z"),
        digest);
  }

  private static final Instant NOW = Instant.parse("2026-12-02T00:00:00Z");

  @Test
  void projectsAndReadsBack() {
    var fact = fact(UUID.randomUUID(), 2031, 1, 1, "d1");

    assertThat(model.apply(fact, NOW)).isEqualTo(ApplyOutcome.APPLIED);

    var read = model.find(2031, 1).orElseThrow();
    assertThat(read.budgetVersionRef()).isEqualTo(fact.budgetVersionRef());
    assertThat(read.sourceEventId()).isEqualTo(fact.eventId());
    assertThat(read.projectionUpdatedAt()).isEqualTo(NOW);
  }

  @Test
  void replayingTheSameEventIdHasNoSecondEffect() {
    var fact = fact(UUID.randomUUID(), 2032, 1, 1, "d1");
    model.apply(fact, NOW);
    var before = model.find(2032, 1).orElseThrow();

    assertThat(model.apply(fact, NOW.plusSeconds(60))).isEqualTo(ApplyOutcome.DUPLICATE);

    assertThat(model.find(2032, 1)).contains(before);
  }

  @Test
  void theSameEventIdWithAnotherDigestIsRefused() {
    UUID id = UUID.randomUUID();
    model.apply(fact(id, 2033, 1, 1, "original"), NOW);

    assertThatThrownBy(() -> model.apply(fact(id, 2033, 1, 1, "tampered"), NOW))
        .isInstanceOf(EventIntegrityException.class);
  }

  @Test
  void anOlderFactIsStaleAndRememberedAndANewerOneWins() {
    model.apply(fact(UUID.randomUUID(), 2034, 1, 5, "new"), NOW);
    UUID late = UUID.randomUUID();
    var older = fact(late, 2034, 1, 4, "old");

    assertThat(model.apply(older, NOW)).isEqualTo(ApplyOutcome.STALE);
    assertThat(model.find(2034, 1).orElseThrow().sourceVersion()).isEqualTo(5);
    assertThat(model.apply(older, NOW)).isEqualTo(ApplyOutcome.DUPLICATE);

    assertThat(model.apply(fact(UUID.randomUUID(), 2034, 1, 6, "newer"), NOW))
        .isEqualTo(ApplyOutcome.APPLIED);
    assertThat(model.find(2034, 1).orElseThrow().sourceVersion()).isEqualTo(6);
  }

  @Test
  void versionsComeBackInNumericOrder() {
    for (long version : new long[] {10, 2, 1}) {
      model.apply(fact(UUID.randomUUID(), 2035, version, 1, "d" + version), NOW);
    }

    var reads = new PublishedBudgetReadService(model);

    assertThat(reads.byYear(2035)).extracting("publicationVersion").containsExactly(1L, 2L, 10L);
    assertThat(reads.latest(2035).orElseThrow().publicationVersion()).isEqualTo(10);
    assertThat(reads.byYear(2036)).isEmpty();
  }

  @Test
  void concurrentDeliveriesOfOneEventApplyExactlyOnce() throws Exception {
    var fact = fact(UUID.randomUUID(), 2037, 1, 1, "d");
    var pool = Executors.newFixedThreadPool(8);
    try {
      List<Callable<ApplyOutcome>> calls = new ArrayList<>();
      for (int i = 0; i < 8; i++) {
        calls.add(() -> model.apply(fact, NOW));
      }
      var outcomes =
          pool.invokeAll(calls).stream()
              .map(
                  f -> {
                    try {
                      return f.get();
                    } catch (Exception failure) {
                      throw new IllegalStateException(failure);
                    }
                  })
              .toList();
      assertThat(outcomes).filteredOn(o -> o == ApplyOutcome.APPLIED).hasSize(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void theServiceIsIdempotentOverTheRealStore() {
    var service =
        new ProjectBudgetPublishedService(model, Clock.fixed(NOW, java.time.ZoneOffset.UTC));
    var fact = fact(UUID.randomUUID(), 2038, 1, 1, "d");

    assertThat(service.project(fact)).isEqualTo(ApplyOutcome.APPLIED);
    assertThat(service.project(fact)).isEqualTo(ApplyOutcome.DUPLICATE);
  }
}
