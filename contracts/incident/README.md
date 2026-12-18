# Incident, geo and works contract slice v1

Design freeze selected by `SCRUM-334`. See
[ADR-0022](../../architecture/decisions/ADR-0022-event-based-incident-location-validation.md).

## Frozen surface

- GraphQL: `reportIncident`, `incident`, `myIncidents`, `publishWork`, `works`.
- gRPC: `sumak.incident.v1`, `sumak.works.v1`, and `sumak.geo.v1.ListParishes`.
- Kafka facts: `IncidentReported`, `LocationValidated`, `LocationRejected`,
  `IncidentStatusChanged`, `WorkPublished`.

## Flow

1. `incident-svc` stores the report as `VALIDATING` and emits `IncidentReported`.
2. `geo-svc` answers with `LocationValidated` or `LocationRejected`.
3. `incident-svc` moves to `PENDING` or `REJECTED` and emits
   `IncidentStatusChanged` (`ACCEPTED` or `REJECTED`); only this fact notifies
   the citizen.
4. Publishing a work emits `WorkPublished`. An incident never creates a work.

## Privacy rules

- Only `IncidentReported` carries the point and accuracy. Its topic and dead
  letter topic are restricted to `geo-svc` with 24 hour retention.
- The point is never logged, traced, or copied to another event.
- The producer outbox must delete the published row within the same 24 hours.

## Not covered

- Creating works, media attachments, assignment, later status transitions,
  work withdrawal, and territory publication.

## Evidence status

Design decision only; no service, topic, or ACL exists. Retention is declared in
AsyncAPI and is not enforced by any infrastructure. Breaking-change and lint
checks are `NOT_RUN`.
