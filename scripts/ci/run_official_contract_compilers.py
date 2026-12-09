#!/usr/bin/env python3
"""Execute the pinned official compilers on every executable contract schema."""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Any

from check_official_contract_compilers import COMMIT_SHA, _load_manifest, _schema_inputs


GRAPHQL = "graphql"
BUF = "@bufbuild/buf"
ASYNCAPI = "@asyncapi/parser"
OPENAPI = "@readme/openapi-parser"
REQUIRED_TOOLS = (GRAPHQL, BUF, ASYNCAPI, OPENAPI)
ASYNCAPI_ROOT_KEY = re.compile(r"""^(["']?)asyncapi\1\s*:""", re.MULTILINE)
OPENAPI_ROOT_KEY = re.compile(r"""^(["']?)openapi\1\s*:""", re.MULTILINE)
PROTO_MODULE = Path("contracts/protobuf")
TIMEOUT_SECONDS = 120
OUTPUT_LIMIT = 20000


def _execute(command: list[str], cwd: Path) -> tuple[int | None, str]:
    try:
        result = subprocess.run(
            command,
            cwd=cwd,
            text=True,
            errors="replace",
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            timeout=TIMEOUT_SECONDS,
        )
    except (OSError, subprocess.TimeoutExpired) as error:
        return None, str(error)
    return result.returncode, result.stdout.strip()[-OUTPUT_LIMIT:]


def _installed_version(tool: dict[str, Any], directory: Path) -> str:
    """Return the version actually installed, or raise ValueError."""
    package = directory / "node_modules" / tool["name"] / "package.json"
    try:
        version = json.loads(package.read_text(encoding="utf-8"))["version"]
    except (OSError, KeyError, TypeError, json.JSONDecodeError) as error:
        raise ValueError(f"{tool['name']} is not installed: {error}") from error
    if tool["name"] == BUF:
        # The binary ships in a platform package, so ask the executable itself.
        status, output = _execute([*tool["command"][:-1], "--version"], directory)
        if status != 0:
            raise ValueError(f"{BUF} cannot be executed: {output}")
        version = output
    return version


def _classify(root: Path, path: Path) -> str | None:
    suffix = path.suffix.lower()
    if suffix in {".graphql", ".graphqls"}:
        return GRAPHQL
    if suffix == ".proto":
        # buf only reads lowercase ".proto" files inside the module directory.
        inside_module = path.relative_to(root).is_relative_to(PROTO_MODULE)
        return BUF if inside_module and path.suffix == ".proto" else None
    try:
        source = path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        return None
    if ASYNCAPI_ROOT_KEY.search(source):
        return ASYNCAPI
    return OPENAPI if OPENAPI_ROOT_KEY.search(source) else None


def _run_files(
    tool: dict[str, Any], directory: Path, root: Path, files: list[Path]
) -> list[dict[str, Any]]:
    runs = []
    for path in files:
        command = [*tool["command"], str(path)]
        status, output = _execute(command, directory)
        runs.append({
            "command": command,
            "inputs": [path.relative_to(root).as_posix()],
            "exitStatus": status,
            "output": output,
        })
    return runs


def _run_buf(
    tool: dict[str, Any], directory: Path, root: Path, files: list[Path]
) -> list[dict[str, Any]]:
    # Build one isolated module holding exactly the discovered files, then prove
    # from the produced image that none of them was skipped.
    with tempfile.TemporaryDirectory() as temporary:
        module = Path(temporary) / "module"
        names = []
        for path in files:
            name = path.relative_to(root / PROTO_MODULE)
            (module / name).parent.mkdir(parents=True, exist_ok=True)
            (module / name).write_bytes(path.read_bytes())
            names.append(name.as_posix())
        image = Path(temporary) / "image.json"
        command = [
            *tool["command"], str(module),
            "--config", '{"version":"v2"}', "--output", str(image),
        ]
        status, output = _execute(command, directory)
        if status == 0:
            try:
                built = {
                    item["name"]
                    for item in json.loads(image.read_text(encoding="utf-8"))["file"]
                }
            except (OSError, KeyError, TypeError, json.JSONDecodeError) as error:
                status, output = None, f"cannot read the built image: {error}"
            else:
                skipped = sorted(set(names) - built)
                if skipped:
                    status, output = None, f"inputs missing from the image: {skipped}"
    return [{
        "command": command,
        "inputs": [path.relative_to(root).as_posix() for path in files],
        "exitStatus": status,
        "output": output,
    }]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path.cwd())
    parser.add_argument(
        "--manifest",
        type=Path,
        default=Path("contracts/executable/validacion/compiler-manifest.json"),
        help="tool commands run from the manifest directory",
    )
    parser.add_argument("--evidence", type=Path)
    args = parser.parse_args()

    root = args.root.resolve()
    manifest = (root / args.manifest).resolve()
    directory = manifest.parent
    errors: list[str] = []
    if not manifest.is_relative_to(root):
        errors.append("official compiler manifest must be inside the repository root")
    commit = os.environ.get("GITHUB_SHA", "")
    if not COMMIT_SHA.fullmatch(commit):
        errors.append("GITHUB_SHA must be a full lowercase 40-character Git SHA")

    declared = _load_manifest(manifest, errors) if not errors else []
    tools = {tool["name"]: tool for tool in declared}
    if not errors and sorted(tool["name"] for tool in declared) != sorted(REQUIRED_TOOLS):
        errors.append(
            "official compiler manifest must declare exactly: " + ", ".join(REQUIRED_TOOLS)
        )

    observed: dict[str, str] = {}
    if not errors:
        for name in REQUIRED_TOOLS:
            try:
                observed[name] = _installed_version(tools[name], directory)
            except ValueError as error:
                errors.append(str(error))
                continue
            if observed[name] != tools[name]["version"]:
                errors.append(
                    f"{name} version {observed[name]} differs from manifest "
                    f"{tools[name]['version']}"
                )
    ready = not errors

    schemas = _schema_inputs(root)
    if not schemas:
        errors.append("no executable contract schema inputs are present")
    inputs: dict[str, list[Path]] = {name: [] for name in REQUIRED_TOOLS}
    for path in schemas:
        name = _classify(root, path)
        if name is None:
            errors.append(
                f"no official compiler for schema input {path.relative_to(root).as_posix()}"
            )
        else:
            inputs[name].append(path)

    results = []
    for name in REQUIRED_TOOLS:
        runs: list[dict[str, Any]] = []
        if ready and inputs[name]:
            run = _run_buf if name == BUF else _run_files
            runs = run(tools[name], directory, root, inputs[name])
        failed = [item for item in runs if item["exitStatus"] != 0]
        for item in failed:
            errors.append(f"{name} failed on {', '.join(item['inputs'])}")
        results.append({
            "name": name,
            "declaredVersion": tools.get(name, {}).get("version"),
            "observedVersion": observed.get(name),
            "result": "FAIL" if failed else "PASS" if runs else "NOT_RUN",
            "inputCount": len(inputs[name]),
            "runs": runs,
        })

    status = "FAIL" if errors else "PASS"
    executed = any(item["runs"] for item in results)
    if args.evidence:
        document = {
            "schemaVersion": 1,
            "sourceCommit": commit,
            "status": status,
            "compilerExecution": "EXECUTED" if executed else "NOT_RUN",
            "command": "scripts/ci/run_official_contract_compilers.py",
            "executableSchemaCount": len(schemas),
            "tools": results,
            "reasons": errors,
        }
        args.evidence.parent.mkdir(parents=True, exist_ok=True)
        args.evidence.write_text(
            json.dumps(document, indent=2, sort_keys=True) + "\n", encoding="utf-8"
        )

    for result in results:
        print(
            f"{result['name']} {result['observedVersion']}: {result['result']} "
            f"({result['inputCount']} input(s))"
        )
        for item in result["runs"]:
            if item["exitStatus"] != 0:
                print(item["output"])
    print(f"{status}: official contract compilation of {len(schemas)} schema input(s)")
    for error in errors:
        print(f"- {error}")
    return 0 if status == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
