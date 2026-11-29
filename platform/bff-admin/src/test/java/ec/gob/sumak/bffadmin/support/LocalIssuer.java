package ec.gob.sumak.bffadmin.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

/**
 * Synthetic loopback issuer: an RSA key generated at runtime and its public key set over HTTP. No
 * key or token is ever stored.
 */
public final class LocalIssuer implements AutoCloseable {
  public static final String ISSUER = "https://issuer.example/realms/synthetic";
  public static final String AUDIENCE = "bff-admin-synthetic";

  private final RSAKey key = newKey("synthetic-key");
  private final HttpServer server;
  private volatile int status = 200;

  public LocalIssuer() {
    try {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    } catch (IOException failure) {
      throw new IllegalStateException(failure);
    }
    byte[] keys = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
    server.createContext(
        "/jwks",
        exchange -> {
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, keys.length);
          try (var out = exchange.getResponseBody()) {
            out.write(keys);
          }
        });
    server.start();
  }

  public static RSAKey newKey(String keyId) {
    try {
      return new RSAKeyGenerator(2048).keyID(keyId).keyUse(KeyUse.SIGNATURE).generate();
    } catch (JOSEException failure) {
      throw new IllegalStateException(failure);
    }
  }

  public URI jwksUri() {
    return URI.create("http://localhost:" + server.getAddress().getPort() + "/jwks");
  }

  public void respondWith(int status) {
    this.status = status;
  }

  /** Claims of a valid access token, issued relative to now. */
  public static JWTClaimsSet.Builder accessClaims() {
    Instant now = Instant.now();
    return new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .audience(AUDIENCE)
        .subject("synthetic-subject")
        .issueTime(Date.from(now.minusSeconds(600)))
        .expirationTime(Date.from(now.plusSeconds(300)))
        .claim("typ", "Bearer");
  }

  public JWSHeader.Builder header() {
    return new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).keyID(key.getKeyID());
  }

  public String accessToken() {
    return sign(accessClaims());
  }

  public String sign(JWTClaimsSet.Builder claims) {
    return sign(header().build(), claims.build(), key);
  }

  public static String sign(JWSHeader header, JWTClaimsSet claims, RSAKey signingKey) {
    try {
      var token = new SignedJWT(header, claims);
      token.sign(new RSASSASigner(signingKey));
      return token.serialize();
    } catch (JOSEException failure) {
      throw new IllegalStateException(failure);
    }
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
