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

  @Test
  void changeDetailsWithNothingNewKeepsTheVersion() {
    var parish = UUID.randomUUID();
    var profile = pending().changeDetails(parish, "en", T1).profile();

    var same = profile.changeDetails(parish, "en", T1.plusSeconds(1));
    var untouched = profile.changeDetails(null, null, T1.plusSeconds(1));

    assertThat(same.changed()).isFalse();
    assertThat(same.profile()).isSameAs(profile);
    assertThat(untouched.changed()).isFalse();
    assertThat(untouched.changedFieldCodes()).isEmpty();
    assertThat(untouched.profile().rowVersion()).isEqualTo(profile.rowVersion());
  }

  @Test
  void changeDetailsBumpsTheVersionAndListsOnlyTheChangedCodes() {
    var profile = pending();
    var parish = UUID.randomUUID();

    var parishOnly = profile.changeDetails(parish, null, T1);
    assertThat(parishOnly.changedFieldCodes()).containsExactly("parishRef");
    assertThat(parishOnly.profile().parishRef()).isEqualTo(parish);
    assertThat(parishOnly.profile().language()).isEqualTo("es");
    assertThat(parishOnly.profile().rowVersion()).isEqualTo(2);
    assertThat(parishOnly.profile().updatedAt()).isEqualTo(T1);

    var both = profile.changeDetails(parish, "qu", T1);
    assertThat(both.changedFieldCodes()).containsExactly("parishRef", "language");
    assertThat(both.profile().language()).isEqualTo("qu");
    assertThat(both.profile().rowVersion()).isEqualTo(2);
    assertThat(both.profile().identityVersion()).isEqualTo(1);

    var languageOnly = profile.changeDetails(null, "en", T1);
    assertThat(languageOnly.changedFieldCodes()).containsExactly("language");
  }

  @Test
  void changeDetailsRefusesAnUnsupportedLanguage() {
    var profile = pending();
    assertThatThrownBy(() -> profile.changeDetails(null, "fr", T1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> profile.changeDetails(null, "", T1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void changeDetailsRefusesASuspendedProfile() {
    var suspended =
        pending()
            .applyIdentityVersion(ProfileStatus.ACTIVE, 2, T1)
            .applyIdentityVersion(ProfileStatus.SUSPENDED, 3, T1);
    assertThatThrownBy(() -> suspended.changeDetails(UUID.randomUUID(), "en", T1))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void advancedOnlyBumpsRowVersionAndUpdatedAt() {
    var parish = UUID.randomUUID();
    var profile =
        pending()
            .applyIdentityVersion(ProfileStatus.ACTIVE, 2, T0)
            .changeDetails(parish, "qu", T0)
            .profile();

    var next = profile.advanced(T1);

    assertThat(next.rowVersion()).isEqualTo(profile.rowVersion() + 1);
    assertThat(next.updatedAt()).isEqualTo(T1);
    assertThat(next.id()).isEqualTo(profile.id());
    assertThat(next.accountRef()).isEqualTo(profile.accountRef());
    assertThat(next.status()).isEqualTo(ProfileStatus.ACTIVE);
    assertThat(next.language()).isEqualTo("qu");
    assertThat(next.parishRef()).isEqualTo(parish);
    assertThat(next.identityVersion()).isEqualTo(profile.identityVersion());
    assertThat(next.createdAt()).isEqualTo(profile.createdAt());
  }

  @Test
  void advancedIsAllowedOnASuspendedProfile() {
    var suspended =
        pending()
            .applyIdentityVersion(ProfileStatus.ACTIVE, 2, T1)
            .applyIdentityVersion(ProfileStatus.SUSPENDED, 3, T1);
    assertThat(suspended.advanced(T1).status()).isEqualTo(ProfileStatus.SUSPENDED);
  }
}
