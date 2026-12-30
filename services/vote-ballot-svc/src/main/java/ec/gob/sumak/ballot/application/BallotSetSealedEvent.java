package ec.gob.sumak.ballot.application;

import ec.gob.sumak.ballot.application.port.BallotEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * The BallotSetSealed fact (docs/11_Contratos/01): process reference, seal version, manifest hash
 * and ballot count. No ballot, token, actor or vote timestamp. The JSON is built from UUIDs, a hex
 * digest and numbers, so nothing needs escaping.
 */
final class BallotSetSealedEvent {
  static final String TYPE = "BallotSetSealed";
  static final String AGGREGATE = "BallotProcess";
  static final int SCHEMA_VERSION = 1;

  private BallotSetSealedEvent() {}

  static BallotEvent of(
      UUID eventId,
      UUID processRef,
      int sealVersion,
      String manifestHash,
      long ballotCount,
      Instant occurredAt) {
    var payload =
        ("{\"eventId\":\"%s\",\"occurredAt\":\"%s\",\"aggregateId\":\"%s\","
                + "\"aggregateVersion\":%d,\"processRef\":\"%s\",\"sealVersion\":%d,"
                + "\"manifestHash\":\"%s\",\"ballotCount\":%d}")
            .formatted(
                eventId,
                occurredAt,
                processRef,
                sealVersion,
                processRef,
                sealVersion,
                manifestHash,
                ballotCount);
    return new BallotEvent(
        eventId, AGGREGATE, processRef, sealVersion, TYPE, SCHEMA_VERSION, payload, occurredAt);
  }
}
