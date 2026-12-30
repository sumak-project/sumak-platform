package ec.gob.sumak.voteeligibility.application.port;

import java.util.Objects;

/** The urna refused the snapshot. {@code reason} is a fixed code of the urna, never a value. */
public class BallotRejectedException extends RuntimeException {
  private final String reason;

  public BallotRejectedException(String reason) {
    super("ballot rejected the snapshot: " + reason);
    this.reason = Objects.requireNonNull(reason, "reason");
  }

  public String reason() {
    return reason;
  }
}
