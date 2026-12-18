# ADR-0022: Validate incident locations by events

Accepted 2026-12-18 (user decision) ·
[SCRUM-334](https://sumak-project.atlassian.net/browse/SCRUM-334) · Implementation: `pendiente`

## Context

The documented design has `incident-svc` call `geo.ValidateLocation` by gRPC
before storing a report, so reporting fails whenever `geo-svc` or the path to it
is down.

## Decision

For incident reporting only, replace that call with a choreography:
`IncidentReported` to `geo-svc`, then `LocationValidated` or `LocationRejected`
back. The incident is stored as `validando` and becomes `pendiente` or
`rechazada`. Other `ValidateLocation` consumers do not change.

`IncidentReported` is the only event with the GPS point. Its topic and dead
letter topic are restricted to `geo-svc` and keep data for 24 hours; the point is
never logged or traced, and the producer outbox row is removed in the same window.

## Trade-off

- Gain: reports are accepted while `geo-svc` is unavailable.
- Cost: the citizen gets no immediate answer about an out-of-area point; there is
  a new intermediate state; GPS now rests for a short time in a broker and an
  outbox, which a synchronous call avoided.
- A report that stays in `validando` for more than 24 hours can no longer be
  recovered from the topic. The service slice must alert on it and define a
  timeout or republication before production use.

## Relation to other records

- [ADR-0010](ADR-0010-saga-outbox-idempotency.md): this is a choreographed saga;
  both sides need outbox, inbox and idempotent handlers. No compensation is
  needed because rejection is a terminal state.
- [ADR-0016](ADR-0016-reference-data-replication-instead-of-sync-calls.md)
  (`Proposed`): it suggests a local copy of the territory inside `incident-svc`.
  This record removes the synchronous call differently, keeping spatial rules in
  `geo-svc`. It supersedes that proposal's territory row for incident reporting
  only, and does not approve the rest of ADR-0016.

## Validation

Contract tests only. Runtime behavior is `NOT_RUN`.
