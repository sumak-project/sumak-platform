package ec.gob.sumak.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.domain.AccountStatus;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SCRUM-61 — command validation. */
class SetInstitutionalUserStatusCommandTest {

  private static final UUID ID = UUID.randomUUID();

  @Test
  void acceptsActiveAndSuspendedWithVersionZeroAndMaximumLengthReason() {
    assertThat(command(AccountStatus.ACTIVE, "A", 0).reasonCode()).isEqualTo("A");
    assertThat(command(AccountStatus.SUSPENDED, "A".repeat(48), 0).expectedVersion()).isZero();
  }

  @Test
  void rejectsPending() {
    assertThatThrownBy(() -> command(AccountStatus.PENDING, "REVIEW", 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("PENDING");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        " ",
        "review",
        "1REVIEW",
        "_REVIEW",
        "REVIEW CASE",
        "REVIEW-CASE",
        "person@example.org",
        "REVIEW\n",
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
      })
  void rejectsMalformedReasonCode(String reasonCode) {
    assertThatThrownBy(() -> command(AccountStatus.SUSPENDED, reasonCode, 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("reasonCode");
  }

  @Test
  void rejectsNegativeVersion() {
    assertThatThrownBy(() -> command(AccountStatus.SUSPENDED, "REVIEW", -1))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("expectedVersion");
  }

  @Test
  void rejectsNullComponents() {
    var status = AccountStatus.ACTIVE;
    assertThatThrownBy(() -> new SetInstitutionalUserStatusCommand(null, ID, status, "R", 0, ID))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new SetInstitutionalUserStatusCommand(ID, null, status, "R", 0, ID))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new SetInstitutionalUserStatusCommand(ID, ID, null, "R", 0, ID))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new SetInstitutionalUserStatusCommand(ID, ID, status, null, 0, ID))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new SetInstitutionalUserStatusCommand(ID, ID, status, "R", 0, null))
        .isInstanceOf(NullPointerException.class);
  }

  private static SetInstitutionalUserStatusCommand command(
      AccountStatus status, String reasonCode, long version) {
    return new SetInstitutionalUserStatusCommand(ID, ID, status, reasonCode, version, ID);
  }
}
