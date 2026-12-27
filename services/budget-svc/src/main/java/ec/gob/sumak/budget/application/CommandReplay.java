package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.port.CommandLog;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Idempotency of one write command: replay of the stored answer and recording of the first one. */
final class CommandReplay {
  private static final Logger LOG = LoggerFactory.getLogger(CommandReplay.class);

  private final CommandLog commands;
  private final String operation;

  CommandReplay(CommandLog commands, String operation) {
    this.commands = commands;
    this.operation = operation;
  }

  /** The stored answer when the command id was already used with the same request. */
  Optional<CommandResult> replayOf(UUID actor, UUID commandId, String digest) {
    var prior = commands.find(actor, operation, commandId);
    if (prior.isEmpty()) {
      return Optional.empty();
    }
    var entry = prior.get();
    if (!entry.requestDigest().equals(digest)) {
      throw new IdempotencyConflictException();
    }
    LOG.atInfo().addKeyValue("operation", operation).log("command {} replayed", commandId);
    return Optional.of(new CommandResult(entry.resourceRef(), entry.version(), entry.sequence()));
  }

  CommandResult remember(UUID actor, UUID commandId, String digest, CommandResult result) {
    if (!commands.record(
        actor,
        operation,
        commandId,
        new CommandLog.Entry(digest, result.resourceRef(), result.version(), result.sequence()))) {
      throw new IdempotencyConflictException();
    }
    return result;
  }

  /** SHA-256 of the request fields, so a reused command id with another request is detected. */
  static String digest(Object... fields) {
    var canonical = Stream.of(fields).map(String::valueOf).collect(Collectors.joining("|"));
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException("SHA-256 is unavailable", missing);
    }
  }
}
