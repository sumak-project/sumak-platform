# ADR-0006: Pin the OpenAPI Compiler for Webhook Contracts

- **Record status:** `RECORDED`
- **Decision approval:** PR review `PENDING`
- **Decision date:** 2026-11-28
- **Jira:** SCRUM-114
- **Decision owner:** SUMAK platform architecture
- **Extends:** ADR-0005

## Context

ADR-0005 pinned no OpenAPI compiler. SCRUM-114 adds the first OpenAPI
document, for an HTTP webhook, and requires it to be validated.

## Decision

| Schema input | Package | Version | Check performed |
| --- | --- | --- | --- |
| `.yaml`, `.yml` with a root `openapi` key | `@readme/openapi-parser` | `10.0.0` | Specification and schema validation; non-local `$ref` is rejected |

Version `11.0.0` is excluded because it requires Node.js 22.19 or later and PR
validation runs Node.js 20. The manifest, lockfile, installation and evidence
rules of ADR-0005 apply unchanged. The peer package `openapi-types` is locked by
`package-lock.json`.

## Limits

- OpenAPI is allowed only for webhook and technical HTTP interfaces, not
  business REST.
- No lint, breaking-change or code generation check is implemented.
- The reference check is textual and covers `$ref` keys written in the document.
