package ec.gob.sumak.identity.security;

import static ec.gob.sumak.identity.security.LocalIssuer.AUDIENCE;
import static ec.gob.sumak.identity.security.LocalIssuer.ISSUER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.infrastructure.oidc.OidcIdentityProvider;
import ec.gob.sumak.identity.infrastructure.oidc.OidcSettings;
import ec.gob.sumak.identity.infrastructure.oidc.UnavailableIdentityProvider;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;

/** SCRUM-63 — access-token validation against a synthetic local issuer. */
class AccessTokenValidationTest {
  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final Duration SKEW = Duration.ofSeconds(30);
  private static final String SUBJECT = "synthetic-subject-7f3a";
  private static final int MAX_TOKEN_LENGTH = 16 * 1024;

  private LocalIssuer issuer;
  private OidcIdentityProvider provider;

  @BeforeEach
  void start() {
    issuer = new LocalIssuer();
    provider = provider(SKEW);
  }

  @AfterEach
  void stop() {
    issuer.close();
  }

  @Test
  void acceptsKeycloakAccessTokenAndReturnsIssuerAndSubject() {
    assertThat(provider.authenticate(issuer.sign(claims())))
        .isEqualTo(new OidcIdentity(ISSUER, SUBJECT));
  }

  @Test
  void acceptsRfc9068HeaderTypeWithoutTypeClaim() {
    var header = issuer.header().type(new JOSEObjectType("at+jwt")).build();

    var token = LocalIssuer.sign(header, claims().claim("typ", null).build(), issuer.key());

    assertThat(provider.authenticate(token).subject()).isEqualTo(SUBJECT);
  }

  @Test
  void acceptsAudienceListThatContainsTheServiceAndIgnoresRoleClaims() {
    var token =
        issuer.sign(
            claims()
                .audience(List.of("synthetic-other", AUDIENCE))
                .claim("roles", List.of("SUPER_ADMINISTRATOR")));

    assertThat(provider.authenticate(token)).isEqualTo(new OidcIdentity(ISSUER, SUBJECT));
  }

  @ParameterizedTest
  @ValueSource(strings = {"ID", "Refresh", "bearer", ""})
  void rejectsTokensThatAreNotAccessTokens(String type) {
    assertRejected(issuer.sign(claims().claim("typ", type)), Reason.INVALID_CREDENTIALS);
  }

  @Test
  void rejectsIdTokenWithoutAnyAccessTokenType() {
    var token = issuer.sign(claims().claim("typ", null).claim("nonce", "synthetic-nonce"));

    assertRejected(token, Reason.INVALID_CREDENTIALS);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(
      strings = {"https://issuer.example/realms/other", "https://issuer.example/realms/synthetic/"})
  void rejectsWrongOrMissingIssuer(String value) {
    assertRejected(issuer.sign(claims().issuer(value)), Reason.INVALID_CREDENTIALS);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"config-svc-synthetic", "IDENTITY-SVC-SYNTHETIC"})
  void rejectsWrongOrMissingAudience(String value) {
    assertRejected(issuer.sign(claims().audience(value)), Reason.INVALID_CREDENTIALS);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "   "})
  void rejectsMissingOrBlankSubject(String value) {
    assertRejected(issuer.sign(claims().subject(value)), Reason.INVALID_CREDENTIALS);
  }

  @Test
  void rejectsTokenWithoutExpiry() {
    assertRejected(issuer.sign(claims().expirationTime(null)), Reason.INVALID_CREDENTIALS);
  }

  @Test
  void expiryIsToleratedOnlyInsideTheClockSkew() {
    assertThat(provider.authenticate(issuer.sign(expiring(NOW.minus(SKEW).plusSeconds(1)))))
        .isNotNull();
    assertRejected(issuer.sign(expiring(NOW.minus(SKEW))), Reason.EXPIRED_CREDENTIALS);
    assertRejected(issuer.sign(expiring(NOW.minusSeconds(301))), Reason.EXPIRED_CREDENTIALS);
  }

  @Test
  void zeroSkewExpiresAtTheExpiryInstant() {
    var strict = provider(Duration.ZERO);

    assertRejected(strict, issuer.sign(expiring(NOW)), Reason.EXPIRED_CREDENTIALS);
    assertThat(strict.authenticate(issuer.sign(expiring(NOW.plusSeconds(1))))).isNotNull();
  }

  @Test
  void expiredTokenWithAnotherDefectIsInvalidRatherThanExpired() {
    var token = issuer.sign(expiring(NOW.minusSeconds(301)).audience("synthetic-other"));

    assertRejected(token, Reason.INVALID_CREDENTIALS);
  }

  @Test
  void expiredTokenWithForeignSignatureIsInvalid() {
    var token =
        LocalIssuer.sign(
            issuer.header().build(),
            expiring(NOW.minusSeconds(301)).build(),
            LocalIssuer.newKey(issuer.key().getKeyID()));

    assertRejected(token, Reason.INVALID_CREDENTIALS);
  }

  @Test
  void notBeforeIsToleratedOnlyInsideTheClockSkew() {
    var atLimit = claims().notBeforeTime(Date.from(NOW.plus(SKEW)));
    var beyond = claims().notBeforeTime(Date.from(NOW.plus(SKEW).plusSeconds(1)));

    assertThat(provider.authenticate(issuer.sign(atLimit))).isNotNull();
    assertRejected(issuer.sign(beyond), Reason.INVALID_CREDENTIALS);
  }

  @Test
  void rejectsSignatureFromAnotherKeyWithTheSameKeyId() {
    var token =
        LocalIssuer.sign(
            issuer.header().build(), claims().build(), LocalIssuer.newKey(issuer.key().getKeyID()));

    assertRejected(token, Reason.INVALID_CREDENTIALS);
  }

  @Test
  void rejectsUnknownKeyId() {
    var foreign = LocalIssuer.newKey("synthetic-unknown-key");
    var header = issuer.header().keyID(foreign.getKeyID()).build();

    assertRejected(LocalIssuer.sign(header, claims().build(), foreign), Reason.INVALID_CREDENTIALS);
  }

  @Test
  void ignoresKeyEmbeddedInTheTokenHeader() {
    var foreign = LocalIssuer.newKey("synthetic-embedded-key");
    var header = issuer.header().keyID(foreign.getKeyID()).jwk(foreign.toPublicJWK()).build();

    assertRejected(LocalIssuer.sign(header, claims().build(), foreign), Reason.INVALID_CREDENTIALS);
  }

  @Test
  void rejectsTamperedPayload() {
    String[] parts = issuer.sign(claims()).split("\\.");
    String forged =
        Base64URL.encode(claims().subject("synthetic-attacker").build().toString()).toString();

    assertRejected(parts[0] + "." + forged + "." + parts[2], Reason.INVALID_CREDENTIALS);
  }

  @Test
  void rejectsStrippedSignature() {
    String token = issuer.sign(claims());

    assertRejected(token.substring(0, token.lastIndexOf('.') + 1), Reason.INVALID_CREDENTIALS);
  }

  @Test
  void rejectsUnsignedAlgorithmNone() {
    assertRejected(new PlainJWT(claims().build()).serialize(), Reason.INVALID_CREDENTIALS);
  }

  @Test
  void rejectsHmacSignedWithThePublicKey() throws JOSEException {
    var header = new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(issuer.key().getKeyID()).build();
    var token = new SignedJWT(header, claims().build());
    token.sign(new MACSigner(issuer.key().toRSAPublicKey().getEncoded()));

    assertRejected(token.serialize(), Reason.INVALID_CREDENTIALS);
  }

  @Test
  void rejectsAsymmetricAlgorithmOutsideTheAllowlist() {
    var header = new JWSHeader.Builder(JWSAlgorithm.RS384).keyID(issuer.key().getKeyID()).build();

    assertRejected(
        LocalIssuer.sign(header, claims().build(), issuer.key()), Reason.INVALID_CREDENTIALS);
  }

  @ParameterizedTest
  @ValueSource(strings = {"synthetic", "a.b", "a.b.c", "....", "not a token", "e30.e30.e30"})
  void rejectsMalformedTokens(String token) {
    assertRejected(token, Reason.INVALID_CREDENTIALS);
  }

  @Test
  void rejectsOversizedTokenBeforeReadingTheKeySet() {
    var token = issuer.sign(claims().claim("padding", "x".repeat(MAX_TOKEN_LENGTH)));
    assertThat(token.length()).isGreaterThan(MAX_TOKEN_LENGTH);

    assertRejected(token, Reason.INVALID_CREDENTIALS);
    assertThat(issuer.requests()).isZero();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"  "})
  void reportsMissingCredentials(String token) {
    assertRejected(token, Reason.MISSING_CREDENTIALS);
    assertThat(issuer.requests()).isZero();
  }

  @Test
  void unreachableKeySetRejectsAsUnavailable() {
    var token = issuer.sign(claims());
    issuer.close();

    assertRejected(token, Reason.PROVIDER_UNAVAILABLE);
  }

  @ParameterizedTest
  @ValueSource(ints = {404, 500, 503})
  void keySetHttpErrorRejectsAsUnavailable(int status) {
    issuer.respond(status, "{\"error\":\"synthetic\"}");

    assertRejected(issuer.sign(claims()), Reason.PROVIDER_UNAVAILABLE);
  }

  @Test
  void unreadableKeySetRejectsAsUnavailable() {
    issuer.respond(200, "synthetic-not-json");

    assertRejected(issuer.sign(claims()), Reason.PROVIDER_UNAVAILABLE);
  }

  @Test
  void recoversOnceTheKeySetIsReadableAgain() {
    var token = issuer.sign(claims());
    var jwks = new com.nimbusds.jose.jwk.JWKSet(issuer.key().toPublicJWK()).toString();
    issuer.respond(500, "{}");
    assertRejected(token, Reason.PROVIDER_UNAVAILABLE);

    issuer.respond(200, jwks);

    assertThat(provider.authenticate(token).subject()).isEqualTo(SUBJECT);
  }

  @Test
  void repeatedUnknownKeyIdStaysInvalidWhileReloadsAreRateLimited() {
    var foreign = LocalIssuer.newKey("synthetic-unknown-key");
    var header = issuer.header().keyID(foreign.getKeyID()).build();
    var token =
        LocalIssuer.sign(
            header, claims().issuer("https://issuer.example/realms/other").build(), foreign);

    for (int attempt = 0; attempt < 6; attempt++) {
      assertRejected(token, Reason.INVALID_CREDENTIALS);
    }

    assertThat(issuer.requests()).isBetween(1, 3);
    assertThat(provider.authenticate(issuer.sign(claims())).subject()).isEqualTo(SUBJECT);
  }

  @Test
  void repeatedKeySetFailureStaysUnavailableWhileReloadsAreRateLimited() {
    var token = issuer.sign(claims());
    issuer.respond(500, "{}");

    for (int attempt = 0; attempt < 6; attempt++) {
      assertRejected(token, Reason.PROVIDER_UNAVAILABLE);
    }

    assertThat(issuer.requests()).isBetween(1, 3);
  }

  @Test
  void failedReloadForUnknownKeyIdStaysUnavailableOnRepeats() {
    provider.authenticate(issuer.sign(claims()));
    issuer.respond(500, "{}");
    var foreign = LocalIssuer.newKey("synthetic-unknown-key");
    var header = issuer.header().keyID(foreign.getKeyID()).build();
    var token = LocalIssuer.sign(header, claims().build(), foreign);

    for (int attempt = 0; attempt < 6; attempt++) {
      assertRejected(token, Reason.PROVIDER_UNAVAILABLE);
    }

    assertThat(provider.authenticate(issuer.sign(claims())).subject()).isEqualTo(SUBJECT);
  }

  @Test
  void unconfiguredProviderRejectsEvenAWellSignedToken() {
    var failure =
        catchThrowableOfType(
            AuthenticationFailedException.class,
            () -> new UnavailableIdentityProvider().authenticate(issuer.sign(claims())));

    assertSanitized(failure, Reason.PROVIDER_UNAVAILABLE);
  }

  private OidcIdentityProvider provider(Duration skew) {
    var settings =
        new OidcSettings(
            ISSUER, AUDIENCE, issuer.jwksUri(), Set.of(SignatureAlgorithm.RS256), skew, true);
    return new OidcIdentityProvider(settings, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static JWTClaimsSet.Builder claims() {
    return LocalIssuer.accessClaims(SUBJECT, NOW);
  }

  private static JWTClaimsSet.Builder expiring(Instant expiry) {
    return claims().expirationTime(Date.from(expiry));
  }

  private void assertRejected(String token, Reason reason) {
    assertRejected(provider, token, reason);
  }

  private static void assertRejected(OidcIdentityProvider target, String token, Reason reason) {
    var failure =
        catchThrowableOfType(AuthenticationFailedException.class, () -> target.authenticate(token));

    assertSanitized(failure, reason);
  }

  /** The message is fixed per reason, so it cannot carry token content. */
  private static void assertSanitized(AuthenticationFailedException failure, Reason reason) {
    assertThat(failure).isNotNull();
    assertThat(failure.reason()).isEqualTo(reason);
    assertThat(failure).hasMessage("authentication failed: " + reason).hasNoCause();
    assertThat(failure.getSuppressed()).isEmpty();
  }
}
