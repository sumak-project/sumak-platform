package ec.gob.sumak.identity.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

  @ParameterizedTest
  @ValueSource(
      strings = {
        "ana",
        "@example.test",
        "ana@",
        "ana@example",
        "ana@.test",
        "ana@example.",
        "ana@@example.test",
        "ana@exa@mple.test",
        "an a@example.test",
        "ana@example.test\n"
      })
  void rejectsMalformedEmail(String email) {
    assertThat(service.register(withEmail(email))).isFalse();
    assertThat(created).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"a@b.c", "a@..b", "a@b..", "ana.maria+x@mail.example.test"})
  void acceptsEmailWithDotInsideDomain(String email) {
    assertThat(service.register(withEmail(email))).isTrue();
  }

  private static CitizenRegistration withEmail(String email) {
    return new CitizenRegistration(
        "command-1", "9999999901", "Ana", "Example", email, "StrongPass1!");
  }

  private static CitizenRegistration registration() {
    return new CitizenRegistration(
        "command-1", "9999999901", "Ana", "Example", "ana@example.test", "StrongPass1!");
  }
}
