package ec.gob.sumak.identity.infrastructure.oidc;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;

class OidcIdentityProviderLoginNameTest {
  private static final String ISSUER = "http://127.0.0.1/realms/synthetic";
  private static final String AUDIENCE = "sumak-identity";
  private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

  private final RSAKey signingKey = new RSAKeyGeneratorFixture().key();
  private StubJwks jwks;
  private OidcIdentityProvider provider;

  @BeforeEach
  void setUp() throws Exception {
    jwks = new StubJwks(signingKey.toPublicJWK().toJSONString());
    jwks.start();
    var settings =
        new OidcSettings(
            ISSUER,
            AUDIENCE,
            URI.create(jwks.url()),
            Set.of(SignatureAlgorithm.RS256),
            Duration.ZERO,
            true);
    provider = new OidcIdentityProvider(settings, Clock.fixed(NOW, java.time.ZoneOffset.UTC));
  }

  @AfterEach
  void tearDown() throws Exception {
    jwks.close();
  }

  @Test
  void acceptsVerifiedStaffDirectoryRoleAndReturnsLoginName() throws Exception {
    assertThat(provider.loginName(token(Set.of("STAFF_DIRECTORY")))).contains("9900000001");
  }

  @Test
  void citizenRoleVetoesMixedStaffAndCitizenClaims() throws Exception {
    assertThat(provider.loginName(token(Set.of("STAFF_DIRECTORY", "CITIZEN")))).isEmpty();
  }

  @Test
  void rejectsCitizenOnlyRoles() throws Exception {
    assertThat(provider.loginName(token(Set.of("CITIZEN")))).isEmpty();
  }

  @Test
  void rejectsMissingRealmRoles() throws Exception {
    assertThat(provider.loginName(token(Set.of()))).isEmpty();
  }

  private String token(Set<String> roles) throws Exception {
    var claims =
        new JWTClaimsSet.Builder()
            .issuer(ISSUER)
            .subject("synthetic-staff-subject")
            .audience(AUDIENCE)
            .issueTime(Date.from(NOW.minusSeconds(5)))
            .notBeforeTime(Date.from(NOW.minusSeconds(5)))
            .expirationTime(Date.from(NOW.plusSeconds(300)))
            .claim("typ", "Bearer")
            .claim("preferred_username", "9900000001")
            .claim(
                "realm_access",
                roles.isEmpty()
                    ? java.util.Map.of()
                    : java.util.Map.of("roles", roles.stream().toList()))
            .build();
    var jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(signingKey.getKeyID())
                .type(com.nimbusds.jose.JOSEObjectType.JWT)
                .build(),
            claims);
    jwt.sign(new RSASSASigner(signingKey));
    return jwt.serialize();
  }

  /** Keeps RSA key generation isolated to this test fixture. */
  private static final class RSAKeyGeneratorFixture {
    private RSAKey key() {
      try {
        return new com.nimbusds.jose.jwk.gen.RSAKeyGenerator(2048)
            .keyID("synthetic-test-key")
            .generate();
      } catch (com.nimbusds.jose.JOSEException failure) {
        throw new IllegalStateException(failure);
      }
    }
  }

  /** Minimal local JWKS endpoint; no external identity provider is contacted. */
  private static final class StubJwks implements AutoCloseable {
    private final com.sun.net.httpserver.HttpServer server;
    private final String body;

    private StubJwks(String publicKey) throws Exception {
      this.body = "{\"keys\":[" + publicKey + "]}";
      server = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/jwks",
          exchange -> {
            byte[] response = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) {
              output.write(response);
            }
          });
    }

    private void start() {
      server.start();
    }

    private String url() {
      return "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks";
    }

    @Override
    public void close() {
      server.stop(0);
    }
  }
}
