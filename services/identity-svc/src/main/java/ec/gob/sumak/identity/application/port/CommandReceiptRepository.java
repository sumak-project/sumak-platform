package ec.gob.sumak.identity.application.port;

import ec.gob.sumak.identity.application.CommandClaim;
import ec.gob.sumak.identity.application.CommandKey;
import java.util.UUID;

public interface CommandReceiptRepository {
  /** Acquires the command key, or returns the result of an identical earlier command. */
  CommandClaim claim(CommandKey key, String requestDigest);

  void complete(CommandKey key, String requestDigest, UUID resourceRef);
}
