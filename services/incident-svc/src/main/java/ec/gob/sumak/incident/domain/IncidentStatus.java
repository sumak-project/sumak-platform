package ec.gob.sumak.incident.domain;

/** Lifecycle of an incident (contracts/protobuf/incident/v1). */
public enum IncidentStatus {
  VALIDATING,
  PENDING,
  IN_REVIEW,
  ASSIGNED,
  RESOLVED,
  REJECTED
}
