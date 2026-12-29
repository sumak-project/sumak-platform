package ec.gob.sumak.registry.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Wiring rules of the Secrets Manager source that need no AWS call. */
class AwsSecretSourceTest {
  @Test
  void blankSecretIdIsRejected() {
    assertThatThrownBy(() -> AwsSecretSource.requireSecretId("  "))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void secretIdIsStripped() {
    assertThat(AwsSecretSource.requireSecretId(" sumak/registry/pepper "))
        .isEqualTo("sumak/registry/pepper");
  }
}
