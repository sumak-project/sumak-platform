# Executable contract package

This package validates the approved v1 protocol policy and deterministically
links the migration matrix, generated catalog, and compatibility baseline. It
does not generate schemas for operations whose target evidence is `PENDING`.

The approved split is GraphQL for clients, gRPC for internal synchronous calls,
Kafka for facts and replay, RabbitMQ for work, WSS for notifications, and HTTP
only for authorized webhooks and technical interfaces.

## Checks

Requires Python 3.10+ and Node.js 20+:

```sh
python3 contracts/catalog/api-migration/generate_matrix.py --check
python3 contracts/executable/tools/generar.py --check
python3 contracts/executable/tools/integraciones.py
python3 contracts/executable/tools/trazabilidad.py
python3 contracts/executable/tools/compatibilidad.py
node contracts/executable/tools/validar.cjs
python3 contracts/executable/tools/revisar_estructura.py
```

A zero-exit `PENDING` result means the check executed successfully, not that an
operation is implemented or compatible. The current catalog has 162 pending
operations and zero executable schemas generated from it.

Never refresh `catalogo/schemas-baseline.json` automatically. Baseline changes
require explicit versioning review.

## Official compiler prerequisite gate

PR validation runs the deterministic checks above and then calls:

```sh
GITHUB_SHA=<40-character-commit-sha> \
python3 scripts/ci/check_official_contract_compilers.py \
  --root . \
  --manifest contracts/executable/validacion/compiler-manifest.json \
  --evidence <output-path>
```

The guard is read-only. It requires at least one executable schema and a
reviewed manifest whose compiler entries contain a name, exact semantic
version, and command array. Valid prerequisites produce
`PREREQUISITES_VALID` with `compilerExecution: NOT_RUN`; they do not produce
`PASS`. Missing, malformed, or unpinned inputs produce `BLOCKED_CONTRACT` and
a nonzero exit status.

The guard never regenerates generated outputs or refreshes compatibility and
Protobuf baselines.

## Official compiler execution

`validacion/` holds the compiler manifest, the exact npm pins, the lockfile and
the GraphQL/AsyncAPI entry point. The versions and their limits are recorded in
[ADR-0005](../../architecture/decisions/ADR-0005-official-contract-compiler-pins.md);
the original archive and its `validacion/COMPILADORES.md` are not present in
this working tree.

Requires Node.js 20+. From the repository root:

```sh
npm ci --ignore-scripts --prefix contracts/executable/validacion

GITHUB_SHA="$(git rev-parse HEAD)" \
python3 scripts/ci/run_official_contract_compilers.py \
  --root . \
  --evidence <output-path>
```

The runner compiles every `.graphql`, `.graphqls`, `.proto`, `.yaml` and `.yml`
file under `contracts/`, except `catalog/`, `catalogo/`, `generated/` and
`node_modules/` directories. `.proto` files must be under
`contracts/protobuf/`, which is their import root; YAML files must be AsyncAPI
documents. It returns `PASS` and exit status 0 only if the installed versions
match the manifest and every input compiles. Otherwise it returns `FAIL`,
including when there are no inputs or a file has no pinned compiler.
Compilation is not a compatibility or breaking-change check.

The package tests in `contracts/executable/tests` reject any schema-suffixed
file below this package, installed dependencies included. Run them before
installing, or remove `validacion/node_modules/` first, as CI ordering does.

PR validation always installs the pins, because `tests/` executes the real
compilers on fixtures. It runs the guard and then the runner on repository
schemas only when path routing reports a contract change, and uploads both
evidence files.
