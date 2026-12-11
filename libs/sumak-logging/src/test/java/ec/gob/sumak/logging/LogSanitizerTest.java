package ec.gob.sumak.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class LogSanitizerTest {
  private static final String JWT =
      "eyJhbGciOi" + "JIUzI1NiJ9.eyJzdWIiOiJzeW50aGV0aWMifQ.c2lnbmF0dXJlLXN5bnRoZXRpYw";

  @Test
  void redactsEachSensitiveCategory() {
    Map<String, String> samples =
        Map.ofEntries(
            Map.entry("jwt", "token " + JWT + " end"),
            Map.entry("bearer", "Authorization: Bearer abc.def-123"),
            Map.entry("cedula", "citizen 0102030405 found"),
            Map.entry("password", "password" + "=SyntheticPass1"),
            Map.entry("secret", "client_" + "secret: synthetic-secret-value"),
            Map.entry("apikey", "api_key" + "=SYNTHETICKEY"),
            Map.entry(
                "presigned", "GET https://bucket.s3.amazonaws.com/o?X-Amz-Signature=abcdef0123"),
            Map.entry("coords", "at -0.180653, -78.467834 now"),
            Map.entry("latlong", "lat=-0.180653 lng=-78.467834"),
            Map.entry("ballot", "ballot=OPTION-A-SYNTHETIC"),
            Map.entry("vote", "vote: candidate-42"),
            Map.entry("akia", "key AKIA" + "ABCDEFGHIJKLMNOP used"));
    samples.forEach(
        (name, input) -> {
          String out = LogSanitizer.sanitize(input);
          assertThat(out).as(name).contains(LogSanitizer.MASK);
          assertThat(out)
              .as(name)
              .doesNotContain(
                  "eyJ",
                  "0102030405",
                  "SyntheticPass1",
                  "synthetic-secret-value",
                  "SYNTHETICKEY",
                  "abcdef0123",
                  "-0.180653",
                  "-78.467834",
                  "OPTION-A-SYNTHETIC",
                  "candidate-42",
                  "AKIA" + "ABCDEFGHIJKLMNOP",
                  "abc.def-123");
        });
  }

  @Test
  void redactsPrivateKeyBlock() {
    String out =
        LogSanitizer.sanitize(
            "-----BEGIN " + "PRIVATE KEY-----\nMIIsynthetic\n-----END " + "PRIVATE KEY----- tail");
    assertThat(out).doesNotContain("MIIsynthetic");
  }

  @Test
  void keepsHarmlessTextAndHandlesNull() {
    assertThat(LogSanitizer.sanitize("user linked in 42 ms")).isEqualTo("user linked in 42 ms");
    assertThat(LogSanitizer.sanitize(null)).isNull();
  }

  @Test
  void truncatesLongMessagesAfterRedaction() {
    assertThat(LogSanitizer.sanitize("a".repeat(10_000))).hasSize(4000);
  }
}
