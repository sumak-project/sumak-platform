package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.application.port.VoteEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * The VoteProcessPrepared fact (docs/11_Contratos/01): process reference, rule version, snapshot
 * hash and version. Process level only; no voter, credential or location data. The JSON is built
 * from UUIDs, a hex digest and numbers, so nothing needs escaping.
 */
final class VoteProcessPreparedEvent {
  static final String TYPE = "VoteProcessPrepared";
  static final String AGGREGATE = "VoteProcess";
  static final int SCHEMA_VERSION = 1;

  private VoteProcessPreparedEvent() {}

  static VoteEvent of(
      UUID eventId,
      UUID processRef,
      UUID ruleVersion,
      String snapshotHash,
      long version,
      Instant occurredAt) {
    var payload =
        "{\"eventId\":\"%s\",\"occurredAt\":\"%s\",\"aggregateId\":\"%s\",\"aggregateVersion\":%d,"
                .formatted(eventId, occurredAt, processRef, version)
            + "\"processRef\":\"%s\",\"ruleVersion\":\"%s\",\"snapshotHash\":\"%s\",\"version\":%d}"
                .formatted(processRef, ruleVersion, snapshotHash, version);
    return new VoteEvent(
        eventId, AGGREGATE, processRef, version, TYPE, SCHEMA_VERSION, payload, occurredAt);
  }
}
