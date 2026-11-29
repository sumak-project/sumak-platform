package ec.gob.sumak.config.application.port;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** The account Identity answered for and its active institutional roles. */
public record Caller(UUID accountRef, List<RoleGrant> roles) {
  public Caller {
    Objects.requireNonNull(accountRef, "accountRef");
    roles = List.copyOf(roles);
  }
}
