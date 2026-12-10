package ec.gob.sumak.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class StaffReferenceTest {

  private static final byte[] KEY = randomKey();
  private static final String NATIONAL_ID = "0000000001";

  @Test
  void referenceIsPrefixPlus64LowercaseHexAndNeverContainsTheNationalId() {
    var reference = new StaffReference(KEY).of(NATIONAL_ID);

    assertThat(reference).matches("gad:[0-9a-f]{64}").doesNotContain(NATIONAL_ID);
  }

  @Test
  void referenceIsStableAndDependsOnKeyAndInput() {
    var reference = new StaffReference(KEY);
    var otherKey = new StaffReference(randomKey());

    assertThat(reference.of(NATIONAL_ID)).isEqualTo(new StaffReference(KEY).of(NATIONAL_ID));
    assertThat(reference.of(NATIONAL_ID)).isNotEqualTo(reference.of("0000000002"));
    assertThat(reference.of(NATIONAL_ID)).isNotEqualTo(otherKey.of(NATIONAL_ID));
  }

  @Test
  void keyShorterThan16BytesIsRejected() {
    assertThatThrownBy(() -> new StaffReference(new byte[15]))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new StaffReference(new byte[16]).of(NATIONAL_ID)).startsWith("gad:");
  }

  @Test
  void nullKeyAndNullInputAreRejected() {
    assertThatThrownBy(() -> new StaffReference(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new StaffReference(KEY).of(null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void keyIsDefensivelyCopied() {
    var key = KEY.clone();
    var reference = new StaffReference(key);
    var before = reference.of(NATIONAL_ID);
    java.util.Arrays.fill(key, (byte) 0);

    assertThat(reference.of(NATIONAL_ID)).isEqualTo(before);
  }

  /** Keys are generated per run so that no key-like literal lives in the repository. */
  private static byte[] randomKey() {
    var bytes = new byte[24];
    new java.security.SecureRandom().nextBytes(bytes);
    return bytes;
  }
}
