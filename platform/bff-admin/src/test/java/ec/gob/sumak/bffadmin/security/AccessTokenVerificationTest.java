package ec.gob.sumak.bffadmin.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.support.LocalIssuer;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** SCRUM-69: access-token validation with a runtime-generated key. */
class AccessTokenVerificationTest {
  private final LocalIssuer issuer = new LocalIssuer();
  private final OidcConfiguration configuration = new OidcConfiguration();

  @AfterEach
  void stop() {
    issuer.close();
  }

  @Test
  void acceptsASignedAccessToken() {
    assertThatCode(() -> configured().verify(issuer.accessToken())).doesNotThrowAnyException();
  }

  @Test
  void rejectsEveryInvalidToken() throws JOSEException {
    var past = new Date(System.currentTimeMillis() - 120_000);
    var future = new Date(System.currentTimeMillis() + 120_000);
    var hmac = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), LocalIssuer.accessClaims().build());
    hmac.sign(new MACSigner("synthetic-".repeat(4)));
    var invalid =
        List.of(
            "",
            "synthetic",
            "x".repeat(20_000),
            issuer.sign(LocalIssuer.accessClaims().issuer("https://other.example")),
            issuer.sign(LocalIssuer.accessClaims().audience("other")),
            issuer.sign(LocalIssuer.accessClaims().expirationTime(past)),
            issuer.sign(LocalIssuer.accessClaims().expirationTime(null)),
            issuer.sign(LocalIssuer.accessClaims().notBeforeTime(future)),
            issuer.sign(LocalIssuer.accessClaims().subject(null)),
            issuer.sign(LocalIssuer.accessClaims().claim("typ", "ID")),
            LocalIssuer.sign(
                issuer.header().build(),
                LocalIssuer.accessClaims().build(),
                LocalIssuer.newKey("synthetic-key")),
            new PlainJWT(LocalIssuer.accessClaims().build()).serialize(),
            hmac.serialize());
    var verifier = configured();

    for (String token : invalid) {
      assertRejected(verifier, token, ApiError.Code.UNAUTHENTICATED);
    }
  }

  @Test
  void rejectsAnAlgorithmOutsideTheAllowlist() {
    var verifier = verifier(LocalIssuer.ISSUER, new String[] {"RS512"}, true);

    assertRejected(verifier, issuer.accessToken(), ApiError.Code.UNAUTHENTICATED);
  }

  @Test
  void anUnreachableKeySetFailsClosedAsUnavailable() {
    issuer.respondWith(503);

    assertRejected(configured(), issuer.accessToken(), ApiError.Code.UNAVAILABLE);
  }

  @Test
  void unconfiguredRejectsEveryToken() {
    var verifier =
        configuration.accessTokenVerifier(
            "", "", "", new String[] {"RS256"}, Duration.ofSeconds(30), false);

    assertRejected(verifier, issuer.accessToken(), ApiError.Code.UNAUTHENTICATED);
  }

  @Test
  void partialOrUnsafeSettingsFailStartup() {
    String[] rs256 = {"RS256"};
    assertThatThrownBy(() -> verifier("", rs256, true))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> verifier(LocalIssuer.ISSUER, rs256, false))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> verifier(LocalIssuer.ISSUER, new String[] {"HS256"}, true))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private AccessTokenVerifier configured() {
    return verifier(LocalIssuer.ISSUER, new String[] {"RS256"}, true);
  }

  private AccessTokenVerifier verifier(String name, String[] algorithms, boolean allowHttp) {
    return configuration.accessTokenVerifier(
        name,
        LocalIssuer.AUDIENCE,
        issuer.jwksUri().toString(),
        algorithms,
        Duration.ofSeconds(30),
        allowHttp);
  }

  private static void assertRejected(
      AccessTokenVerifier verifier, String token, ApiError.Code code) {
    assertThatThrownBy(() -> verifier.verify(token))
        .isInstanceOfSatisfying(
            ApiError.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.code()).isEqualTo(code))
        .hasNoCause();
  }
}
