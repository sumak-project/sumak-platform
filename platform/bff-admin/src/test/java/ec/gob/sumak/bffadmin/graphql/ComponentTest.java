package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.support.FakeBudgetServer;
import ec.gob.sumak.bffadmin.support.FakeConfigServer;
import ec.gob.sumak.bffadmin.support.FakeEngagementServer;
import ec.gob.sumak.bffadmin.support.FakeGeoServer;
import ec.gob.sumak.bffadmin.support.FakeIdentityServer;
import ec.gob.sumak.bffadmin.support.FakeIncidentServer;
import ec.gob.sumak.bffadmin.support.FakeMediaServer;
import ec.gob.sumak.bffadmin.support.FakeNotificationServer;
import ec.gob.sumak.bffadmin.support.FakeVotingServer;
import ec.gob.sumak.bffadmin.support.FakeWorksServer;
import ec.gob.sumak.bffadmin.support.LocalIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The application over HTTP, loopback fake identity-svc and config-svc and a loopback issuer,
 * shared by all component tests of the JVM.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class ComponentTest {
  static final FakeIdentityServer IDENTITY = new FakeIdentityServer();
  static final FakeConfigServer CONFIG = new FakeConfigServer();
  static final FakeNotificationServer NOTIFICATION = new FakeNotificationServer();
  static final String SERVICE_TOKEN = "synthetic-notification-" + "service-token";
  static final FakeIncidentServer INCIDENT = new FakeIncidentServer();
  static final FakeGeoServer GEO = new FakeGeoServer();
  static final FakeBudgetServer BUDGET = new FakeBudgetServer();
  static final FakeWorksServer WORKS_SERVER = new FakeWorksServer();
  static final FakeMediaServer MEDIA = new FakeMediaServer();
  static final FakeVotingServer VOTING = new FakeVotingServer();
  static final FakeEngagementServer ENGAGEMENT = new FakeEngagementServer();
  static final String ENGAGEMENT_TOKEN = "synthetic-engagement-" + "service-token";
  static final String VOTING_TOKEN = "synthetic-voting-" + "service-token";
  static final String INCIDENT_TOKEN = "synthetic-incident-" + "service-token";
  static final String GEO_TOKEN = "synthetic-geo-" + "service-token";
  static final LocalIssuer ISSUER = new LocalIssuer();

  @LocalServerPort int port;
  GraphQlTestClient client;

  @DynamicPropertySource
  static void backends(DynamicPropertyRegistry properties) {
    properties.add("sumak.bff-admin.identity.grpc.target", IDENTITY::target);
    properties.add("sumak.bff-admin.identity.grpc.query-deadline", () -> "PT1S");
    properties.add("sumak.bff-admin.config.grpc.target", CONFIG::target);
    properties.add("sumak.bff-admin.config.grpc.query-deadline", () -> "PT1S");
    properties.add("sumak.bff-admin.notification.grpc.target", NOTIFICATION::target);
    properties.add("sumak.bff-admin.notification.grpc.service-token", () -> SERVICE_TOKEN);
    properties.add("sumak.bff-admin.notification.grpc.query-deadline", () -> "PT1S");
    properties.add("sumak.bff-admin.incident.grpc.target", INCIDENT::target);
    properties.add("sumak.bff-admin.incident.grpc.service-token", () -> INCIDENT_TOKEN);
    properties.add("sumak.bff-admin.incident.grpc.query-deadline", () -> "PT1S");
    properties.add("sumak.bff-admin.geo.grpc.target", GEO::target);
    properties.add("sumak.bff-admin.geo.grpc.service-token", () -> GEO_TOKEN);
    properties.add("sumak.bff-admin.geo.grpc.query-deadline", () -> "PT1S");
    properties.add("sumak.bff-admin.budget.grpc.target", BUDGET::target);
    properties.add("sumak.bff-admin.budget.grpc.query-deadline", () -> "PT1S");
    properties.add("sumak.bff-admin.works.grpc.target", WORKS_SERVER::target);
    properties.add("sumak.bff-admin.works.grpc.query-deadline", () -> "PT1S");
    properties.add("sumak.bff-admin.media.grpc.target", MEDIA::target);
    properties.add("sumak.bff-admin.media.grpc.query-deadline", () -> "PT1S");
    properties.add("sumak.bff-admin.voting.grpc.target", VOTING::target);
    properties.add("sumak.bff-admin.voting.grpc.service-token", () -> VOTING_TOKEN);
    properties.add("sumak.bff-admin.voting.grpc.query-deadline", () -> "PT1S");
    properties.add("sumak.bff-admin.engagement.grpc.target", ENGAGEMENT::target);
    properties.add("sumak.bff-admin.engagement.grpc.service-token", () -> ENGAGEMENT_TOKEN);
    properties.add("sumak.bff-admin.engagement.grpc.query-deadline", () -> "PT1S");
    properties.add("sumak.bff-admin.oidc.issuer", () -> LocalIssuer.ISSUER);
    properties.add("sumak.bff-admin.oidc.audience", () -> LocalIssuer.AUDIENCE);
    properties.add("sumak.bff-admin.oidc.jwks-uri", () -> ISSUER.jwksUri().toString());
    properties.add("sumak.bff-admin.oidc.allow-http-jwks", () -> "true");
  }

  @BeforeEach
  void connect() {
    IDENTITY.reset();
    CONFIG.reset();
    NOTIFICATION.reset();
    INCIDENT.reset();
    GEO.reset();
    BUDGET.reset();
    WORKS_SERVER.reset();
    MEDIA.reset();
    VOTING.reset();
    ENGAGEMENT.reset();
    client = new GraphQlTestClient(port);
  }
}
