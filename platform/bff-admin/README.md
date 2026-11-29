# Admin BFF

GraphQL backend for the administration client. It exposes
`contracts/graphql/identity-v1.graphqls` (packaged at build time, never copied)
and calls `sumak.auth.v1.IdentityService` over gRPC
(`contracts/protobuf/identity`). It has no database, domain rules or business
REST, and no dependency on identity-svc code.

## Operations

`POST /graphql` with `Authorization: Bearer <access token>`.

| Operation | RPC | Default deadline |
|---|---|---|
| `myAdminIdentity` | `MyAdminIdentity` | 2 s |
| `institutionalUsers` | `InstitutionalUsers` | 2 s |
| `linkInstitutionalUser` | `LinkInstitutionalUser` | 5 s |
| `assignInstitutionalRoles` | `AssignInstitutionalRoles` | 5 s |
| `setInstitutionalUserStatus` | `SetInstitutionalUserStatus` | 5 s |

The BFF verifies the token (signature, algorithm allowlist, issuer, audience,
`exp`, `nbf`, access-token type), forwards it as `authorization` metadata and
sets a generated `RequestContext.request_id`. **identity-svc authorizes every
action**; `@requiresAction` and `@requiresInstitutionalScope` are not enforced
here. All calls of one HTTP request share a 5 s budget. There are no retries.
After `DEADLINE_EXCEEDED` or `UNAVAILABLE` a command outcome is unknown: replay
it with the same `commandId`.

## Run locally

```bash
./gradlew :platform:bff-admin:bootRun
```

Health: `/health`, `/health/live`, `/health/ready` (process readiness only; it
does not probe identity-svc or the OIDC provider).

| Variable | Default |
|---|---|
| `BFF_ADMIN_PORT` | `8080` (identity-svc also defaults to 8080; change one locally) |
| `BFF_ADMIN_OIDC_ISSUER`, `_AUDIENCE`, `_JWKS_URI` | empty: every token is rejected. A partial set fails startup |
| `BFF_ADMIN_OIDC_ALGORITHMS` | `RS256` (asymmetric only) |
| `BFF_ADMIN_OIDC_CLOCK_SKEW` | `PT30S` (max 2 min) |
| `BFF_ADMIN_OIDC_ALLOW_HTTP_JWKS` | `false` |
| `BFF_ADMIN_IDENTITY_GRPC_TARGET` | `localhost:9090` |
| `BFF_ADMIN_IDENTITY_GRPC_QUERY_DEADLINE` | `PT2S` (max 5 s) |
| `BFF_ADMIN_IDENTITY_GRPC_COMMAND_DEADLINE` | `PT5S` (max 5 s) |
| `BFF_ADMIN_GRAPHQL_MAX_DEPTH` | `8` |
| `BFF_ADMIN_GRAPHQL_MAX_COMPLEXITY` | `2000` |
| `BFF_ADMIN_GRAPHQL_MAX_REQUEST_BYTES` | `65536` |
| `BFF_ADMIN_GRAPHQL_INTROSPECTION_ENABLED` | `false` |
| `BFF_ADMIN_CORS_ALLOWED_ORIGINS` | empty: CORS off. Comma-separated exact origins |

## Errors

Every error carries only a code (`message` and `extensions.code`) and, when
known, its path. Backend text, input values and identifiers are not returned.
All operations are non-null, so a failed response has `data: null`.

| Cause | `extensions.code` |
|---|---|
| Missing or invalid token (no backend call), `UNAUTHENTICATED` | `UNAUTHENTICATED` |
| `PERMISSION_DENIED` | `FORBIDDEN` |
| `NOT_FOUND` | `NOT_FOUND` |
| `INVALID_ARGUMENT`; invalid document, variable, ID, DateTime or page size; limit exceeded | `VALIDATION_FAILED` |
| `ABORTED`, `ALREADY_EXISTS` | `CONFLICT` |
| `FAILED_PRECONDITION` | `PRECONDITION_FAILED` |
| `RESOURCE_EXHAUSTED` | `RATE_LIMITED` |
| `UNAVAILABLE`; OIDC key set unreachable | `UNAVAILABLE` |
| `DEADLINE_EXCEEDED` | `DEADLINE_EXCEEDED` |
| Any other status; a `version` beyond 32-bit `Int`; an unrepresentable value | `INTERNAL` |

## Limits

- Depth 8. Complexity 2000: each operation costs 100, each other field 1, and
  `institutionalUsers` multiplies its selection by `first`. One full page of 100
  fits; two do not. At most 19 minimal aliased operations fit.
- `first` is 1 to 100, the identity-svc bound. `DateTime` needs an offset, years
  0001 to 9999.
- Body over 64 KiB returns HTTP `413`.
- Introspection, GraphiQL and the schema endpoint are off.

## Limitations

- Bearer tokens only; the cookie session (and with it CSRF protection) is
  deferred.
- The gRPC channel is plaintext, so the token is readable on that network path.
  It must stay inside a trusted network until TLS or mTLS is added.
- The gRPC response has no per-edge cursor. Resume a listing from
  `pageInfo.endCursor` only. The last `edges.cursor` equals it; the others are
  `-`, which identity-svc rejects. A per-user cursor needs an additive protobuf
  change.
- Mutations in one document run serially. If a later one fails, `data` is null
  although earlier ones were applied; send one mutation per request.
- Persisted operations, rate limiting, metrics and tracing are not implemented.
- No container image or DEV deployment. Runtime against a real identity-svc and
  OIDC provider: `NOT_RUN`.

## Validation

```bash
./gradlew :platform:bff-admin:check
python3 -m unittest discover -s tests -v
```

Component tests run over HTTP against a loopback fake gRPC server and issuer
with tokens signed by a key generated at runtime. Synthetic data only.
