package ec.gob.sumak.identity.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.identity.IdentityServiceApplication;
import ec.gob.sumak.identity.application.LinkInstitutionalUserService;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration gate: boots the whole service against real PostgreSQL (requires Docker). Each test
 * owns its container, so the database outage cannot affect other tests. Synthetic data only.
 */
@Testcontainers
class IdentityServiceWiringIT {

  private static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

  @Test
  void startsMigratesWiresServiceAndExposesTechnicalEndpoints() throws Exception {
    try (PostgreSQLContainer<?> postgres = startPostgres();
        ConfigurableApplicationContext context = startApplication(postgres)) {
      Flyway flyway = context.getBean(Flyway.class);
      assertThat(flyway.info().applied()).hasSize(3);
      assertThat(flyway.info().pending()).isEmpty();
      assertThat(context.getBean(LinkInstitutionalUserService.class)).isNotNull();

      for (String path :
          new String[] {"/health/live", "/health/ready", "/health/startup", "/version"}) {
        assertThat(get(context, path).statusCode()).as(path).isEqualTo(200);
      }
    }
  }

  @Test
  void databaseOutageFailsReadinessButNotLiveness() throws Exception {
    try (PostgreSQLContainer<?> postgres = startPostgres();
        ConfigurableApplicationContext context = startApplication(postgres)) {
      assertThat(get(context, "/health/ready").statusCode()).isEqualTo(200);

      postgres.stop();

      assertThat(get(context, "/health/ready").statusCode()).isEqualTo(503);
      assertThat(get(context, "/health/live").statusCode()).isEqualTo(200);
    }
  }

  private static PostgreSQLContainer<?> startPostgres() {
    PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    postgres.start();
    return postgres;
  }

  private static ConfigurableApplicationContext startApplication(PostgreSQLContainer<?> postgres) {
    return SpringApplication.run(
        IdentityServiceApplication.class,
        "--server.port=0",
        "--IDENTITY_DB_URL=" + postgres.getJdbcUrl(),
        "--IDENTITY_DB_USERNAME=" + postgres.getUsername(),
        "--IDENTITY_DB_PASSWORD=" + postgres.getPassword());
  }

  private static HttpResponse<String> get(ConfigurableApplicationContext context, String path)
      throws IOException, InterruptedException {
    String port = context.getEnvironment().getRequiredProperty("local.server.port");
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .timeout(Duration.ofSeconds(15))
            .GET()
            .build();
    return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
  }
}
