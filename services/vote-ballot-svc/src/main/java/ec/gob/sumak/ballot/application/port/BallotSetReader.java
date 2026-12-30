package ec.gob.sumak.ballot.application.port;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * Read side of the accepted ballots of a process. Streams the anonymous commitments in a stable
 * order (by ballot id) without keeping the set in memory. No identity exists in the set.
 */
public interface BallotSetReader {
  void forEachDigest(UUID processId, Consumer<byte[]> sink);
}
