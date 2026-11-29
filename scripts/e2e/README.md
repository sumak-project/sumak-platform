# Identity and Config end-to-end gRPC suite

`run_e2e.py` exercises the deployed `identity-svc` and `config-svc` (gRPC to
PostgreSQL) on DEV or QA. PROD is not accepted. GraphQL/BFF is out of the sprint
scope.

## Run

Requirements: Python 3.10+, `grpcurl` on `PATH` (or `GRPCURL=<path>`) or Docker,
valid AWS lab credentials, and `~/.sumak/kubeconfig-<env>`.

```bash
export AWS_CONFIG_FILE=~/.aws/config-claude AWS_SHARED_CREDENTIALS_FILE=~/.aws/credentials-claude
~/.sumak/tunnel.sh dev          # separate terminal; add `qa` in another one
python3 scripts/e2e/run_e2e.py --env dev --foreign-env qa --mutate --expired \
  --report /tmp/e2e-dev.json
```

| Option | Effect |
| --- | --- |
| (none) | Health, reads and commands that must be rejected |
| `--mutate` | Also changes synthetic records (below) |
| `--foreign-env qa` | Rejects a token of the other environment (needs its tunnel) |
| `--expired` | Waits about 6 minutes, then rejects an expired token |
| `--report FILE` | Sanitized JSON: revision, digests, results, mutations |

The demo password is read from the `keycloak-secrets` secret, or from
`SUMAK_DEMO_PASSWORD_<ENV>`. Tokens and passwords are never printed or stored.
Exit code: 0 no failures, 1 at least one `FAIL`, 2 login blocked. `BLOCKED` and
`NOT_RUN` rows are not passes.

## What `--mutate` changes

- `demo-works-admin` account: suspend, reactivate, revoke all roles, restore the
  previous roles. Its version grows by 4 per run; audit and outbox rows remain.
  Do not use that user while the suite runs.
- `AGE_THRESHOLDS`: publishes `voteAge + 1` for a two-second window about 25 s
  ahead, then publishes the previous values (two revisions per run). With no
  rule yet, it first publishes 16/18/14. History cannot be deleted. Where the
  Telegram webhook is enabled (DEV), publications send notifications.
- Run only one mutating execution per environment at a time.

If a run is interrupted, run it again: check that `demo-works-admin` is `ACTIVE`
with its role and that the thresholds are the expected ones.

## Not covered

- Successful `LinkInstitutionalUser`: the deployed staff directory fails closed.
- Wrong-scope denial: scopes are not enforced for Super Administrator.
- GraphQL, BFF, load and DAST.

## Postman (resumen en español)

1. Abre el túnel: `~/.sumak/tunnel.sh dev` (o `qa`).
2. Token: `POST http://127.0.0.1:18082/realms/sumak-dev/protocol/openid-connect/token`,
   `x-www-form-urlencoded`: `grant_type=password`, `client_id=sumak-dev-cli`,
   `username=demo-superadmin` (o `demo-works-admin` para probar falta de rol),
   `password` según `~/.sumak/ACCESO.md`. En QA: puerto 28082 y `sumak-qa`.
3. gRPC sin TLS: identity `127.0.0.1:19090`, config `127.0.0.1:19091` (QA 29090 y
   29091). Importa los `.proto` desde `contracts/protobuf`. Metadata:
   `authorization` = `Bearer <access_token>` (dura 5 minutos).
4. Casos para repetir a mano:

| Caso | Método y mensaje | Resultado esperado |
| --- | --- | --- |
| Sin token | `MyAdminIdentity` `{}` sin metadata | `UNAUTHENTICATED` |
| Sin rol | `InstitutionalUsers` `{"first": 10}` con `demo-works-admin` | `PERMISSION_DENIED` |
| Entrada inválida | `InstitutionalUsers` `{"first": 0}` | `INVALID_ARGUMENT` |
| Versión atrasada | `UpdateAgeThresholds` con `expected_version` incorrecta | `ABORTED VERSION_CONFLICT` |
| Repetición | mismo comando y `command_id` dos veces | misma respuesta, sin nueva versión |
| `command_id` reutilizado | mismo `command_id`, otro contenido | `FAILED_PRECONDITION IDEMPOTENCY_CONFLICT` |

Ejemplo de `UpdateAgeThresholds` (cambia datos; `effective_from` futura,
`expected_version` = `ruleVersion` de `AgeThresholds`):

```json
{"vote_age": 18, "effective_from": "2026-12-31T00:00:00Z", "expected_version": 5,
 "command_id": "11111111-1111-4111-8111-111111111111"}
```

Una fecha futura lejana obliga a que las siguientes publicaciones (también las de
la suite) sean posteriores a ella; para pruebas usa fechas de pocos minutos.
