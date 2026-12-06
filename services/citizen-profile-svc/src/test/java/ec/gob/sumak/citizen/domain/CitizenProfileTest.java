package ec.gob.sumak.citizen.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CitizenProfileTest {
  private static final Instant T0 = Instant.parse("2026-12-06T10:00:00Z");
  private static final Instant T1 = T0.plusSeconds(60);

  private static CitizenProfile pending() {
    return CitizenProfile.register(
        UUID.randomUUID(), UUID.randomUUID(), ProfileStatus.PENDING, 1, T0);
  }

  @Test
  void registerStartsAtVersionOneWithDefaultLanguage() {
    var profile = pending();
    assertThat(profile.rowVersion()).isEqualTo(1);
    assertThat(profile.identityVersion()).isEqualTo(1);
    assertThat(profile.language()).isEqualTo("es");
    assertThat(profile.expectedNextIdentityVersion()).isEqualTo(2);
  }

  @Test
  void movesForwardPendingActiveSuspendedAndBumpsRowVersion() {
    var active = pending().applyIdentityVersion(ProfileStatus.ACTIVE, 2, T1);
    var suspended = active.applyIdentityVersion(ProfileStatus.SUSPENDED, 3, T1);
    assertThat(active.status()).isEqualTo(ProfileStatus.ACTIVE);
    assertThat(suspended.status()).isEqualTo(ProfileStatus.SUSPENDED);
    assertThat(suspended.rowVersion()).isEqualTo(3);
    assertThat(suspended.createdAt()).isEqualTo(T0);
    assertThat(suspended.updatedAt()).isEqualTo(T1);
  }

  @Test
  void sameStatusWithNextVersionIsAllowed() {
    assertThat(pending().applyIdentityVersion(ProfileStatus.PENDING, 2, T1).identityVersion())
        .isEqualTo(2);
  }

  @Test
  void backwardsTransitionIsRefused() {
    var active = pending().applyIdentityVersion(ProfileStatus.ACTIVE, 2, T1);
    assertThatThrownBy(() -> active.applyIdentityVersion(ProfileStatus.PENDING, 3, T1))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void versionThatIsNotTheSuccessorIsRefused() {
    var profile = pending();
    assertThatThrownBy(() -> profile.applyIdentityVersion(ProfileStatus.ACTIVE, 3, T1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> profile.applyIdentityVersion(ProfileStatus.ACTIVE, 1, T1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void contractStatusMapsOrIsRejected() {
    assertThat(ProfileStatus.fromContract("ACTIVE")).isEqualTo(ProfileStatus.ACTIVE);
    assertThatThrownBy(() -> ProfileStatus.fromContract("DELETED"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ProfileStatus.fromContract(null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
