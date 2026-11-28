# ADR-0005: Pin and Execute Official Contract Compilers

- **Record status:** `RECORDED`
- **Decision approval:** pinning by ADR and CI execution directed by the user;
  PR review `PENDING`
- **Decision date:** 2026-11-28
- **Jira:** SCRUM-144
- **Decision owner:** SUMAK platform architecture
- **Compilation of repository schemas in CI:** `NOT_RUN`

## Context

The contract gate requires reviewed, exactly pinned official compilers. The
original contract package under `docs/11_Contratos/` (archive and
`validacion/COMPILADORES.md`) that should define them is absent from the working
tree, so the original tool list and versions cannot be recovered. The existing
guard checks prerequisites only and never executes a compiler.

## Decision

Replace the unrecoverable list with the following npm packages. Versions are the
latest stable releases found in the npm registry on the decision date that
support the Node.js 20 line used by PR validation.

| Schema input | Package | Version | Check performed |
| --- | --- | --- | --- |
| `.graphql`, `.graphqls` | `graphql` | `16.15.0` | SDL and type-system validation (`buildSchema`, `validateSchema`) |
| `.proto` under `contracts/protobuf/` | `@bufbuild/buf` | `1.75.0` | `buf build` of exactly the discovered files |
| `.yaml`, `.yml` with a root `asyncapi` key | `@asyncapi/parser` | `3.6.6` | Specification and schema validation; any error diagnostic fails |

`graphql` 17 is excluded because it requires Node.js 22 or later.

- `contracts/executable/validacion/compiler-manifest.json` declares the
  versions and commands; `package.json` pins them and `package-lock.json` locks
  every transitive package with integrity hashes.
- CI installs with `npm ci --ignore-scripts`, so no dependency lifecycle script
  runs. The `buf` launcher still resolves the platform binary from its locked
  optional dependency, and the runner executes `buf --version` to prove it.
- `scripts/ci/run_official_contract_compilers.py` uses the same discovery and
  exclusions as the guard. It fails on a compile error, a missing or extra tool,
  a version different from the manifest, no schema inputs, or a schema input it
  cannot classify. Its evidence records commit, versions, commands, inputs, exit
  status and output. A tool without inputs is recorded as `NOT_RUN`.
- The guard is unchanged in scope: its evidence still reports
  `compilerExecution: NOT_RUN`. Only the runner reports execution.

A version change requires updating the manifest, `package.json`, the lockfile
and this decision (or a superseding ADR) in a reviewed PR.

## Limits

- No breaking-change or N/N-1 compatibility check is implemented for any
  protocol, and no Protobuf or GraphQL lint rules run. Compatibility baselines
  are not read or refreshed.
- No OpenAPI compiler is pinned because no OpenAPI schema exists. An OpenAPI
  YAML file fails the runner until a compiler is reviewed and added.
- Discovery inherits the guard's suffixes: `.json` schema documents are not
  discovered.
- Each GraphQL file is compiled on its own; schemas split across files fail.
- `graphql` SDL validation does not type-check argument values passed to custom
  directives.
- `@asyncapi/parser` resolves external `$ref` targets, including HTTP URLs, so a
  document with remote references is not hermetic.
- No code generation or consumer compatibility is verified.
- Compilation runs when path routing reports `contract_changed`. The routing
  configuration does not list `contracts/events/`, so a change limited to that
  directory does not trigger it.
- The npm lockfile is not part of the Gradle-only dependency vulnerability
  workflow.

## Validation record

| Evidence | Status | Notes |
| --- | --- | --- |
| Real compiler execution on test fixtures | Required in PR CI | `tests/test_official_contract_compiler_execution.py`; it cannot be skipped on GitHub Actions. |
| Compilation of repository schemas in PR CI | `NOT_RUN` | This change contains no executable schema inputs. |
| Compatibility or breaking-change validation | `NOT_RUN` | Not implemented. |

A successful compilation is not owner approval of a contract, runtime evidence,
or a promotion-gate waiver.
