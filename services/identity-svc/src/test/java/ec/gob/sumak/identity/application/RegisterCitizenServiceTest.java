package ec.gob.sumak.identity.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RegisterCitizenServiceTest {
  private final StaffReference references =
      new StaffReference("synthetic-reference-key-0123456789".getBytes());
  private final Set<String> reservedReferences = new HashSet<>();
  private final Set<CitizenRegistration> created = new HashSet<>();
  private final RegisterCitizenService service =
      new RegisterCitizenService(
          references,
          reservedReferences::contains,
          registration -> {
            created.add(registration);
            return true;
          });

  @Test
  void rejectsPreRegisteredStaffBeforeCallingProvider() {
    var registration = registration();
    reservedReferences.add(references.of(registration.cedula()));

    assertThat(service.register(registration)).isFalse();
    assertThat(created).isEmpty();
  }

  @Test
  void registersOrdinaryCitizenThroughProvider() {
    var registration = registration();
    assertThat(service.register(registration)).isTrue();
    assertThat(created).containsExactly(registration);
  }

  @Test
  void rejectsWeakPasswordWithoutLookingUpOrCreatingAccount() {
    var invalid =
        new CitizenRegistration(
            "cmd-1", "9900000001", "Ana", "Example", "ana@example.test", "weakpassword");

    assertThat(service.register(invalid)).isFalse();
    assertThat(created).isEmpty();
  }

  private static CitizenRegistration registration() {
    return new CitizenRegistration(
        "command-1", "9999999901", "Ana", "Example", "ana@example.test", "StrongPass1!");
  }
}
