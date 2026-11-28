"""Regression contract for the runner that executes the official compilers."""

import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = ROOT / ".github/workflows/pr-validation.yml"
RUNNER = ROOT / "scripts/ci/run_official_contract_compilers.py"
VALIDATION = Path("contracts/executable/validacion")
INSTALLED = ROOT / VALIDATION / "node_modules"

GRAPHQL = "contracts/graphql/fixture.graphqls"
PROTO = "contracts/protobuf/fixture/v1/fixture.proto"
ASYNCAPI = "contracts/events/fixture.asyncapi.yaml"
OPENAPI = "contracts/openapi-webhooks/fixture.openapi.yaml"
VALID = {
    GRAPHQL: (
        "scalar DateTime\n"
        "directive @scoped(name: String!) on FIELD_DEFINITION\n"
        'type Query { now: DateTime! @scoped(name: "fixture") }\n'
    ),
    PROTO: (
        'syntax = "proto3";\npackage fixture.v1;\n'
        'import "google/protobuf/timestamp.proto";\n'
        "message Fixture { google.protobuf.Timestamp at = 1; }\n"
    ),
    ASYNCAPI: "asyncapi: 3.0.0\ninfo:\n  title: Fixture\n  version: 1.0.0\n",
    # Uses a local "#/components/..." $ref, which the hermetic compiler accepts.
    OPENAPI: (
        "openapi: 3.1.0\ninfo:\n  title: Fixture\n  version: 1.0.0\n"
        "paths:\n  /fixture:\n    post:\n      responses:\n        '200':\n"
        "          description: ok\n          content:\n            application/json:\n"
        "              schema:\n                $ref: '#/components/schemas/Fixture'\n"
        "components:\n  schemas:\n    Fixture:\n      type: object\n"
    ),
}


def run(root, commit="a" * 40):
    evidence = root / "evidence.json"
    result = subprocess.run(
        [sys.executable, str(RUNNER), "--root", str(root), "--evidence", str(evidence)],
        text=True, capture_output=True,
        env={**os.environ, "GITHUB_SHA": commit},
    )
    return result, json.loads(evidence.read_text(encoding="utf-8"))


def write_fixture(root, schemas, installed=True):
    directory = root / VALIDATION
    directory.mkdir(parents=True)
    for name in ("compiler-manifest.json", "compile.cjs"):
        shutil.copy(ROOT / VALIDATION / name, directory / name)
    if installed:
        (directory / "node_modules").symlink_to(INSTALLED, target_is_directory=True)
    for name, source in schemas.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source, encoding="utf-8")


class PinAndWiringTest(unittest.TestCase):
    def test_manifest_package_and_lockfile_pin_the_same_exact_versions(self):
        def load(name):
            return json.loads((ROOT / VALIDATION / name).read_text(encoding="utf-8"))

        pins = {
            tool["name"]: tool["version"]
            for tool in load("compiler-manifest.json")["tools"]
        }
        lock = load("package-lock.json")["packages"]
        self.assertEqual(pins, load("package.json")["dependencies"])
        self.assertEqual(pins, lock[""]["dependencies"])
        for name, version in pins.items():
            with self.subTest(tool=name):
                self.assertRegex(version, r"^\d+\.\d+\.\d+$")
                self.assertEqual(version, lock[f"node_modules/{name}"]["version"])
                self.assertTrue(lock[f"node_modules/{name}"]["integrity"])

    def test_workflow_installs_then_executes_and_gates_on_the_real_outcome(self):
        workflow = WORKFLOW.read_text(encoding="utf-8")
        order = [
            workflow.index(marker)
            for marker in (
                "id: contract_checks",
                "id: official_compiler_checks",
                "run: npm ci --ignore-scripts",
                "id: official_compiler_execution",
                "name: Upload official compiler evidence",
                "name: Test quality gate policy",
            )
        ]
        self.assertEqual(sorted(order), order)
        for text in (
            "scripts/ci/run_official_contract_compilers.py",
            "${{ runner.temp }}/official-contract-compiler-execution.json",
            "COMPILER_EXECUTION_OUTCOME: ${{ steps.official_compiler_execution.outcome }}",
            '"$COMPILER_EXECUTION_OUTCOME" != "success"',
            '"$COMPILER_EXECUTION_OUTCOME" != "skipped"',
        ):
            with self.subTest(text=text):
                self.assertIn(text, workflow)
        self.assertNotIn("continue-on-error: true", workflow)

    def test_uninstalled_tools_fail_without_execution(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            write_fixture(root, VALID, installed=False)
            result, evidence = run(root)
            self.assertEqual(1, result.returncode, result.stdout)
            self.assertEqual("FAIL", evidence["status"])
            self.assertEqual("NOT_RUN", evidence["compilerExecution"])
            self.assertIn("is not installed", " ".join(evidence["reasons"]))


class RealCompilerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not INSTALLED.is_dir():
            message = f"run `npm ci --ignore-scripts` in {VALIDATION}"
            # CI must never skip the real execution.
            if os.environ.get("GITHUB_ACTIONS") == "true":
                raise AssertionError(message)
            raise unittest.SkipTest(message)

    def check(self, schemas, mutate=None, **kwargs):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            write_fixture(root, schemas)
            if mutate:
                mutate(root)
            result, evidence = run(root, **kwargs)
        self.assertEqual(
            result.returncode == 0, evidence["status"] == "PASS", result.stdout
        )
        return result, evidence

    def assert_fails(self, schemas, reason, **kwargs):
        result, evidence = self.check(schemas, **kwargs)
        self.assertEqual(1, result.returncode, result.stdout)
        self.assertIn(reason, " ".join(evidence["reasons"]))
        return evidence

    def test_valid_schemas_compile_and_evidence_records_each_execution(self):
        result, evidence = self.check(VALID)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertEqual("a" * 40, evidence["sourceCommit"])
        self.assertEqual("EXECUTED", evidence["compilerExecution"])
        self.assertEqual(4, len(evidence["tools"]))
        for tool in evidence["tools"]:
            with self.subTest(tool=tool["name"]):
                self.assertEqual("PASS", tool["result"])
                self.assertEqual(tool["declaredVersion"], tool["observedVersion"])
                self.assertEqual([0], [item["exitStatus"] for item in tool["runs"]])
                self.assertTrue(tool["runs"][0]["command"])

    def test_tool_without_inputs_is_reported_not_run(self):
        result, evidence = self.check({GRAPHQL: VALID[GRAPHQL]})
        self.assertEqual(0, result.returncode, result.stdout)
        self.assertEqual(
            ["PASS", "NOT_RUN", "NOT_RUN", "NOT_RUN"],
            [tool["result"] for tool in evidence["tools"]],
        )

    def test_every_compile_error_fails(self):
        cases = (
            (GRAPHQL, "type Query { value: Missing }\n"),
            (GRAPHQL, "type Query { value: String @undeclared }\n"),
            (GRAPHQL, "type Orphan { value: String }\ninterface I { a: Int }\n"
                      "type Query implements I { b: Int }\n"),
            (PROTO, 'syntax = "proto3";\nmessage A { Missing value = 1; }\n'),
            (PROTO, 'syntax = "proto3";\nimport "absent.proto";\n'),
            (ASYNCAPI, "asyncapi: 3.0.0\ninfo:\n  title: Missing version\n"),
            (ASYNCAPI, VALID[ASYNCAPI] + "channels:\n  a:\n    messages:\n      m:\n"
                       "        $ref: '#/components/messages/Absent'\n"),
            (OPENAPI, "openapi: 3.1.0\npaths: {}\n"),
            (OPENAPI, "openapi: 3.1.0\ninfo:\n  title: Fixture\n  version: 1.0.0\n"
                      "paths:\n  /fixture:\n    get:\n      responses:\n        '200':\n"
                      "          $ref: 'https://example.com/response.yaml'\n"),
        )
        for name, source in cases:
            with self.subTest(source=source):
                evidence = self.assert_fails({**VALID, name: source}, "failed on")
                failed = [t for t in evidence["tools"] if t["result"] == "FAIL"]
                self.assertEqual(1, len(failed))
                self.assertNotEqual(0, failed[0]["runs"][0]["exitStatus"])
                self.assertTrue(failed[0]["runs"][0]["output"])

    def test_unclassifiable_schema_fails(self):
        for name, source in (
            ("contracts/openapi-webhooks/unknown.yaml", "title: unknown\n"),
            ("contracts/events/unknown.yml", "title: unknown\n"),
            ("contracts/events/misplaced.proto", 'syntax = "proto3";\n'),
        ):
            with self.subTest(name=name):
                self.assert_fails(
                    {**VALID, name: source}, f"no official compiler for schema input {name}"
                )

    def test_excluded_directories_are_not_inputs(self):
        _, evidence = self.check(
            {**VALID, "contracts/executable/generated/ignored.yaml": "broken: ["}
        )
        self.assertEqual("PASS", evidence["status"])
        self.assertEqual(4, evidence["executableSchemaCount"])

    def test_no_schema_inputs_fail(self):
        evidence = self.assert_fails({}, "no executable contract schema inputs")
        self.assertEqual("NOT_RUN", evidence["compilerExecution"])

    def test_missing_commit_fails(self):
        self.assert_fails(VALID, "GITHUB_SHA", commit="")

    def test_version_difference_or_incomplete_manifest_fails(self):
        def rewrite(change):
            def mutate(root):
                path = root / VALIDATION / "compiler-manifest.json"
                document = json.loads(path.read_text(encoding="utf-8"))
                change(document["tools"])
                path.write_text(json.dumps(document), encoding="utf-8")
            return mutate

        for index in range(4):
            with self.subTest(tool=index):
                evidence = self.assert_fails(
                    VALID, "differs from manifest",
                    mutate=rewrite(lambda tools: tools[index].update(version="0.0.1")),
                )
                self.assertEqual("NOT_RUN", evidence["compilerExecution"])
        self.assert_fails(
            VALID, "must declare exactly", mutate=rewrite(lambda tools: tools.pop())
        )


if __name__ == "__main__":
    unittest.main()
