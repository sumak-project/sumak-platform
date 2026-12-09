package ec.gob.sumak.identity.application.port;

import java.util.UUID;

public final class AccountNotFoundException extends RuntimeException {
  public AccountNotFoundException(UUID accountId) {
    super("identity account %s does not exist".formatted(accountId));
  }
}
