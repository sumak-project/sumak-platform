package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.domain.IdentityChannel;
import java.util.Objects;
import java.util.UUID;

/** The authenticated principal: the internal opaque account id and its channel. */
public record AuthenticatedCaller(UUID accountId, IdentityChannel channel) {
  public AuthenticatedCaller {
    Objects.requireNonNull(accountId, "accountId");
    Objects.requireNonNull(channel, "channel");
  }
}
