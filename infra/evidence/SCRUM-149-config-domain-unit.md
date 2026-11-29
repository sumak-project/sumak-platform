# SCRUM-149: Config domain unit tests

Local run on 2026-11-29. Synthetic fixtures; no database, network, n8n or credentials.

| Field | Value |
|---|---|
| Source SHA | `a0d5f30129e8519d13e1793719b80898e245ea9b` (PR branch commit, before squash merge) |
| Tools | OpenJDK 21.0.13, Gradle 8.14.3, JUnit Jupiter and AssertJ |
| Suite | `:services:config-svc:test` (excludes `*IT`) |

| Command | Result |
|---|---|
| `./gradlew clean :services:config-svc:test --rerun-tasks --no-daemon` | PASS, exit 0: 202 tests in 16 classes; 0 failures, 0 errors, 0 skipped |
| `./gradlew :services:config-svc:check -x spotlessCheck --rerun-tasks --no-daemon` | PASS, exit 0: `test` 202, `integrationTest` 69; 0 failures, 0 errors, 0 skipped |
| `python3 -m unittest discover -s tests` | PASS: 196 run, 1 skipped |

| Domain behavior | Classes (tests) | Negative coverage |
|---|---|---|
| Parameter values | `ParameterValueTest` (28) | missing, blank, unsupported text, invalid or empty integer sets |
| Parameter and revision invariants | `ConfigurationInvariantsTest` (9) | invalid text, version, interval, supersession start |
| Queries and thresholds | `ConfigurationQueryServiceTest` (9), `AgeThresholdQueryServiceTest` (13) | nothing in force, invalid keys and stored values |
| Update decisions | `UpdateAgeThresholdsServiceTest` (22), `AgeBoundsTest` (5) | incomplete first publication, out of bounds, no bounds, past date, stale or wrong-typed base version, command conflict, invalid command |
| Publication command | `PublishConfigurationRuleCommandTest` (6) | invalid command input |

Limits: persistence, transport contract, architecture and lifecycle evidence belong
to SCRUM-93, 92, 90 and 95. Spotless is excluded from the local `check` (it fails
inside a Git worktree); CI runs it. QA and AWS execution: `NOT_RUN`.
