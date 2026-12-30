package ec.gob.sumak.ballot.application;

/** The process already has a snapshot with another hash; snapshots are immutable. */
public class SnapshotConflictException extends RuntimeException {
  public SnapshotConflictException() {
    super("snapshot conflict");
  }
}
