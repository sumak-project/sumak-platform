package ec.gob.sumak.voteeligibility.application.port;

/**
 * Outbound port to the urna (InstallBallotSnapshot). It is idempotent on the command id and on the
 * process, so a retry is safe.
 *
 * @throws BallotRejectedException the urna answered and refused the snapshot
 * @throws BallotUnavailableException the urna could not be reached or answered with a failure
 */
public interface BallotSnapshotInstaller {
  void install(BallotInstallRequest request);
}
