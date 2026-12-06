# SUMAK logical API gateway

The Java/Spring edge component and the only public entry: ALB -> api-gateway ->
Keycloak (token) and bff-admin (GraphQL). It also
serves the built admin web (`apps/admin-web`).

## Public surface

| Operation | Upstream | Authentication |
|---|---|---|
| `POST /graphql` | bff-admin | valid JWT access token; `Authorization` forwarded unchanged |
| `POST /realms/{realm}/protocol/openid-connect/token` | Keycloak | anonymous at the gateway |
| `GET`/`HEAD` `/`, `/index.html`, `/assets/<built file>`, `/app-config.json` | local files and `{"realm": ...}` | anonymous |
| `GET /health`, `/health/live`, `/health/ready`, `/health/startup`, `/version` | local | anonymous |

Everything else is denied (`401`, or `400` from the request firewall). Routes
match method and raw path exactly: no trailing slash, query, path parameter or
encoded variant. Only `Authorization`, `Content-Type`, `Content-Length`,
`Accept`, `Accept-Encoding` and `User-Agent` reach an upstream, so no client
forwarding header does. Gateway failures have an empty body: `408`, `413`, `502`
(upstream unreachable), `503` (key set unreadable), `504`, `500`. Upstream
responses pass through. There is no CORS; rate limiting belongs to AWS WAF.

Tokens are checked like in bff-admin: signature, allowed asymmetric algorithm,
issuer, audience, subject, expiry, not-before and access-token type.

A token operation answered with `200` also sends one best-effort
[login notification](../../integration/n8n/README.md#login-notification-scrum-169)
without any user data.

## Configuration

| Variable | Default |
|---|---|
| `GATEWAY_BFF_ADMIN_URI` (`http(s)://host[:port]`) | empty: no GraphQL route |
| `GATEWAY_KEYCLOAK_URI`, `GATEWAY_KEYCLOAK_REALM` | empty: no token route. A partial set or realm `master` fails startup |
| `GATEWAY_OIDC_ISSUER`, `_AUDIENCE`, `_JWKS_URI` | empty: every token is rejected. A partial set fails startup |
| `GATEWAY_OIDC_ALGORITHMS` | `RS256` (asymmetric only) |
| `GATEWAY_OIDC_CLOCK_SKEW` | `PT30S` (max 2 min) |
| `GATEWAY_OIDC_ALLOW_HTTP_JWKS` | `false`; `true` for an in-cluster HTTP key set |
| `GATEWAY_WEB_ROOT` (the image sets `/app/web`) | empty: no web. Requires the Keycloak realm and an `index.html`, else startup fails |
| `GATEWAY_MAX_REQUEST_BYTES` | `65536` |
| `GATEWAY_CONNECT_TIMEOUT_MILLIS` | `2000` |
| `GATEWAY_RESPONSE_TIMEOUT` (also bounds reading the request body) | `PT10S` |
| `SUMAK_NOTIFY_WEBHOOK_URL` (HTTPS), `_CREDENTIAL`, `_HMAC_KEY` | empty: no login notification. A partial set fails startup |
| `GATEWAY_LOGIN_NOTIFICATION_MIN_INTERVAL` | `PT5S` |
| `APP_VERSION` | `unknown` |
| `SUMAK_ENV` (log `environment` field) | `dev` |
| `SUMAK_LOG_LEVEL` (`ec.gob.sumak` loggers: `DEBUG`/`INFO`/`WARN`/`ERROR`) | `INFO` |
| `SERVER_PORT` | `8080` |

Server TLS uses the standard `SERVER_SSL_*` properties. The image `HEALTHCHECK`
calls plain HTTP, so it reports unhealthy when TLS is enabled.

## Logging

Structured JSON on stdout per the repository logging standard
(`libs/sumak-logging`, `AGENTS.md` "Logging standard"; `service=api-gateway`).

- The gateway is the entry point of `correlation_id`: a well-formed inbound
  `x-correlation-id` is kept, otherwise a UUID is generated. The id is returned
  in every response (also `401` and gateway errors), forwarded to bff-admin and
  Keycloak, and sent to the n8n login webhook. A malformed value is never
  echoed or logged.
- `INFO` request started/completed with `operation` (`graphql`, `token_exchange`,
  `management`, `web_asset`, `unmatched`) and `duration_ms` (to response commit);
  probes are `DEBUG`. `WARN` for authentication rejections (`AUTH_REJECTED`),
  oversized or slow bodies and failed notifications. `ERROR` with `error_code`
  (`UPSTREAM_UNREACHABLE`, `KEYSET_UNAVAILABLE`, `UPSTREAM_TIMEOUT`,
  `GATEWAY_INTERNAL_ERROR`, `UPSTREAM_5xx`).
- Never logged: paths, queries, headers, JWTs, bodies, webhook URL or secrets.
- Operations: filter by `correlation_id` to follow a request across services;
  raise detail in DEV with `SUMAK_LOG_LEVEL=DEBUG`. There is no WebSocket path
  in the gateway yet; add logging with the first one.

## Tracing (OpenTelemetry, SCRUM-192, ADR-0008)

- Library: `:libs:sumak-observability`. The gateway speaks OTLP only; set
  `OTEL_EXPORTER_OTLP_ENDPOINT` (and optionally `OTEL_EXPORTER_OTLP_PROTOCOL`,
  `OTEL_TRACES_SAMPLER_ARG`, `SUMAK_ENV`, `APP_VERSION`). Without an endpoint
  spans exist only for log correlation. Sampling defaults to 100%.
- One `SERVER` span per request (`gateway <operation>`, a new trace: a client
  `traceparent` is never continued at the public edge) and one `CLIENT` span per
  upstream call (`proxy <route-id>`). `trace_id` and `span_id` appear in every
  gateway log line of the request.
- The upstream receives the W3C `traceparent` of the gateway's client span next
  to `x-correlation-id`. The gateway has no gRPC hop today (HTTP to bff-admin
  and Keycloak); gRPC metadata propagation belongs to the services behind it.
- Attributes are fixed values only (operation, route id, method, status,
  `correlation_id`, `error_code`); never paths, queries, hosts, headers, tokens
  or bodies.
- Runtime behavior against a Collector is `NOT_RUN` (SCRUM-193).

## Image

Build from the repository root:

```bash
docker build -f platform/api-gateway/Dockerfile -t sumak/api-gateway:local .
```

## Local validation

```bash
./gradlew :platform:api-gateway:check
helm lint infra/helm/service \
  --values config/dev/api-gateway-values.yaml
helm template api-gateway infra/helm/service \
  --namespace sumak-dev \
  --values config/dev/api-gateway-values.yaml
```

The DEV image repository and digest are intentionally non-runnable
placeholders. An approved immutable image is required before deployment.
The public entry (ALB and AWS WAF, DEV and QA) is described in
`architecture/decisions/ADR-0007-api-gateway-single-entry.md`. Public DNS, a
publicly trusted certificate and WSS validation are pending; local checks do not
establish deployment readiness.
