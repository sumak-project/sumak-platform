package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.application.port.CitizenProvider;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Registers citizens only when their national identifier is not reserved for staff. */
public final class RegisterCitizenService {
  private static final Pattern CEDULA = Pattern.compile("[0-9]{10}");
  private static final Pattern PASSWORD =
      Pattern.compile("(?s)(?=.*[a-z])(?=.*[A-Z])(?=.*[0-9])(?=.*[^A-Za-z0-9]).{12,128}");

  private static final Pattern WHITESPACE = Pattern.compile("\\s");

  private final StaffReference references;
  private final Predicate<String> reserved;
  private final CitizenProvider provider;

  public RegisterCitizenService(
      StaffReference references, Predicate<String> reserved, CitizenProvider provider) {
    this.references = Objects.requireNonNull(references, "references");
    this.reserved = Objects.requireNonNull(reserved, "reserved");
    this.provider = Objects.requireNonNull(provider, "provider");
  }

  public boolean register(CitizenRegistration registration) {
    if (registration == null
        || blank(registration.commandId())
        || registration.cedula() == null
        || !CEDULA.matcher(registration.cedula()).matches()
        || blank(registration.firstNames())
        || blank(registration.lastNames())
        || blank(registration.email())
        || registration.email().length() > 254
        || !validEmail(registration.email())
        || registration.firstNames().length() > 100
        || registration.lastNames().length() > 100
        || registration.password() == null
        || !PASSWORD.matcher(registration.password()).matches()) {
      return false;
    }
    if (reserved.test(references.of(registration.cedula()))) {
      return false;
    }
    return provider.create(registration);
  }

  /** No whitespace, one {@code @} with text before it, and a dot inside the domain; linear time. */
  private static boolean validEmail(String email) {
    int at = email.indexOf('@');
    if (at < 1 || at != email.lastIndexOf('@') || WHITESPACE.matcher(email).find()) {
      return false;
    }
    int dot = email.indexOf('.', at + 2);
    return dot > 0 && dot < email.length() - 1;
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }
}
