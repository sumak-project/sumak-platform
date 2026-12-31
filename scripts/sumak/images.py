#!/usr/bin/env python3
"""`sumak images <env>`: build and push every deployable image BY DIGEST to the env ECR (SCRUM-287).

Registry: <account-id>.dkr.ecr.us-east-1.amazonaws.com/sumak/<env>/<name> (repositories are created by the
ecr and ecr-platform Terraform roots). Per image: build (or pull the pinned upstream mirror), scan
HIGH,CRITICAL with trivy, push, read the registry digest; `.sumak/digests-<env>.json` maps name -> sha256.
Needs the docker socket (see infra/tools/README.md). Python>=3.9 stdlib only; no secret is logged.
"""
from __future__ import annotations
import json
import logging
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Callable, Dict, List, NamedTuple, Optional, Sequence

LOG = logging.getLogger("sumak.images")
REGION = "us-east-1"
PLATFORM = "linux/amd64"  # EKS nodes are x86_64; explicit so the digest does not depend on the host arch
# QA exposes only AMQP. Keep the development management image separate.
DEV_RABBITMQ_UPSTREAM = ("rabbitmq:4.1.4-management-alpine@"
                         "sha256:5cbd7145b0306399ad68422c3350b6cbd1bb95704b39f5896480e5b6d4238a04")
DIGEST_RE = re.compile(r"digest:\s*(sha256:[0-9a-f]{64})")
DIGEST_VALUE_RE = re.compile(r"^sha256:[0-9a-f]{64}$")
ENVIRONMENTS = ("dev", "qa", "prod")


class ImagesError(Exception):
    """Fatal configuration or execution error."""


class Result(NamedTuple):
    returncode: int
    stdout: str
    stderr: str


# runner(argv, env, stdin_text) -> Result; argv never carries secrets (the password goes via stdin).
Runner = Callable[[List[str], Dict[str, str], Optional[str]], Result]


class ImageSpec(NamedTuple):
    name: str
    dockerfile: str = ""   # repo-relative; "" for a mirror
    context: str = "."     # repo-relative build context
    mirror_of: str = ""    # pinned upstream reference for mirrors


# Decided list of 10 + the rabbitmq mirror (incident-svc, geo-svc, budget-svc, media-svc, works-svc, registry-svc and the three vote services are not in the PROD inventory). n8n images (shared non-prod n8n), admin-desktop and mobile are excluded.
# api-gateway bundles apps/admin-web (its Dockerfile copies it), so its context is the repo root.
IMAGES = (
    ImageSpec("identity-svc", "services/identity-svc/Dockerfile"),
    ImageSpec("config-svc", "services/config-svc/Dockerfile"),
    ImageSpec("citizen-profile-svc", "services/citizen-profile-svc/Dockerfile"),
    ImageSpec("notification-svc", "services/notification-svc/Dockerfile"),
    ImageSpec("incident-svc", "services/incident-svc/Dockerfile"),
    ImageSpec("geo-svc", "services/geo-svc/Dockerfile"),
    ImageSpec("budget-svc", "services/budget-svc/Dockerfile"),
    ImageSpec("works-svc", "services/works-svc/Dockerfile"),
    ImageSpec("media-svc", "services/media-svc/Dockerfile"),
    ImageSpec("registry-svc", "services/registry-svc/Dockerfile"),
    ImageSpec("vote-eligibility-svc", "services/vote-eligibility-svc/Dockerfile"),
    ImageSpec("vote-ballot-svc", "services/vote-ballot-svc/Dockerfile"),
    ImageSpec("vote-tally-svc", "services/vote-tally-svc/Dockerfile"),
    ImageSpec("engagement-svc", "services/engagement-svc/Dockerfile"),
    ImageSpec("bff-admin", "platform/bff-admin/Dockerfile"),
    ImageSpec("api-gateway", "platform/api-gateway/Dockerfile"),
    ImageSpec("kafka", "infra/images/kafka/Dockerfile", "infra/images/kafka"),
    ImageSpec("keycloak", "infra/images/keycloak/Dockerfile"),
    ImageSpec("rabbitmq", "infra/images/rabbitmq/Dockerfile", "infra/images/rabbitmq"),
)
IMAGE_NAMES = tuple(i.name for i in IMAGES)
# n8n host images (SCRUM-300): only built when named; `up` builds them right before the n8n Terraform root.
N8N_IMAGES = tuple(ImageSpec(n, "infra/images/" + n + "/Dockerfile", "infra/images/" + n)
                   for n in ("n8n", "n8n-postgres", "n8n-nginx"))
N8N_IMAGE_NAMES = tuple(i.name for i in N8N_IMAGES)


def _log(level: int, operation: str, message: str, **fields) -> None:
    """One JSON log line (level, service, operation, message, error_code...); never secrets."""
    if LOG.isEnabledFor(level):
        rec = {"level": {logging.WARNING: "WARN"}.get(level, logging.getLevelName(level)), "service": "sumak-cli",
               "operation": operation, "message": message}
        rec.update(fields)
        LOG.log(level, json.dumps(rec, sort_keys=True))


def _setup_logging() -> None:
    if not LOG.handlers:
        h = logging.StreamHandler(sys.stderr)
        h.setFormatter(logging.Formatter("%(message)s"))
        LOG.addHandler(h)
        LOG.propagate = False
    LOG.setLevel(logging.DEBUG if os.environ.get("SUMAK_LOG_LEVEL", "").upper() == "DEBUG" else logging.INFO)


def default_runner(argv: List[str], env: Dict[str, str], stdin_text: Optional[str] = None) -> Result:
    c = subprocess.run(argv, env=env, input=stdin_text, stdin=None if stdin_text is not None else subprocess.DEVNULL,
                       capture_output=True, text=True, check=False)
    return Result(c.returncode, c.stdout or "", c.stderr or "")


def registry_host(account_id: str) -> str:
    return account_id + ".dkr.ecr." + REGION + ".amazonaws.com"


def repository_name(environment: str, name: str) -> str:
    return "sumak/" + environment + "/" + name


def release_names(environment: str) -> Sequence[str]:
    if environment != "prod":
        return IMAGE_NAMES
    path = Path(__file__).resolve().parents[2] / "config/release/prod-images.json"
    try:
        names = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as exc:
        raise ImagesError("cannot read PROD image inventory") from exc
    if (not isinstance(names, list) or len(names) != 7
            or any(n not in IMAGE_NAMES or n in ("notification-svc", "rabbitmq") for n in names)
            or len(set(names)) != len(names)):
        raise ImagesError("invalid PROD image inventory")
    return tuple(names)


def select_images(only: Optional[str], environment: str = "qa") -> List[ImageSpec]:
    allowed = release_names(environment)
    inventory = IMAGES
    if environment == "dev":
        inventory = tuple(i._replace(mirror_of=DEV_RABBITMQ_UPSTREAM) if i.name == "rabbitmq" else i for i in IMAGES)
    if not only:
        return [i for i in inventory if i.name in allowed]
    known = tuple(allowed) + N8N_IMAGE_NAMES
    wanted = [n.strip() for n in only.split(",") if n.strip()]
    unknown = [n for n in wanted if n not in known]
    if unknown or not wanted:
        raise ImagesError("unknown image(s): " + ",".join(unknown or [only]) + " (known: " + ", ".join(known) + ")")
    return [i for i in inventory + N8N_IMAGES if i.name in wanted]


def digests_path(repo_root: str, environment: str) -> str:
    return os.path.join(repo_root, ".sumak", "digests-" + environment + ".json")


def plan_lines(environment: str, account_id: str, specs: Sequence[ImageSpec]) -> List[str]:
    host = registry_host(account_id)
    lines = []
    for s in specs:
        src = ("mirror " + s.mirror_of) if s.mirror_of else ("build " + s.dockerfile + " (context " + s.context + ")")
        lines.append(s.name + ": " + src + " -> " + host + "/" + repository_name(environment, s.name))
    return lines


class _Ctx(NamedTuple):
    repo_root: str
    environment: str
    host: str
    aws_env: Dict[str, str]
    docker_env: Dict[str, str]
    runner: Runner
    emit: Callable[[str], None]
    secrets: Sequence[str]
    scan: bool
    allow_vulnerable: bool


def _redact(msg: str, secrets: Sequence[str]) -> str:
    for s in secrets:
        if s:
            msg = msg.replace(s, "[REDACTED]")
    return msg


def _run(ctx: _Ctx, argv: List[str], what: str, env: Optional[Dict[str, str]] = None,
         stdin_text: Optional[str] = None) -> Result:
    try:
        res = ctx.runner(argv, dict(env if env is not None else ctx.docker_env), stdin_text)
    except Exception as exc:  # tool missing, etc.
        raise ImagesError(what + ": failed to execute " + argv[0] + " (" + type(exc).__name__ + ")")
    return res


def _login(ctx: _Ctx, profile: str) -> None:
    _log(logging.INFO, "ecr_login", "logging in to ECR", registry=ctx.host)
    pw = _run(ctx, ["aws", "--profile", profile, "--region", REGION, "ecr", "get-login-password"],
              "ecr get-login-password", env=ctx.aws_env)
    if pw.returncode != 0 or not pw.stdout.strip():
        _log(logging.ERROR, "ecr_login", "get-login-password failed", error_code="ecr_login_failed")
        raise ImagesError("aws ecr get-login-password failed (status " + str(pw.returncode) + ")")
    password = pw.stdout.strip()
    ctx.secrets.append(password)  # type: ignore[attr-defined]  # shared list: redacted from later output
    res = _run(ctx, ["docker", "login", "--username", "AWS", "--password-stdin", ctx.host], "docker login",
               stdin_text=password)
    if res.returncode != 0:
        _log(logging.ERROR, "ecr_login", "docker login failed", error_code="docker_login_failed")
        raise ImagesError("docker login failed (status " + str(res.returncode) + ")")
    ctx.emit("OK logged in to " + ctx.host)


def _local_tag(spec: ImageSpec) -> str:
    return "sumak-build/" + spec.name + ":local"


def _prepare(ctx: _Ctx, spec: ImageSpec) -> None:
    """Build, or pull the pinned mirror, leaving the local tag in place."""
    local = _local_tag(spec)
    if spec.mirror_of:
        _log(logging.INFO, "pull_mirror", "pulling pinned upstream", image=spec.name, source=spec.mirror_of)
        res = _run(ctx, ["docker", "pull", "--platform", PLATFORM, spec.mirror_of], "docker pull")
        if res.returncode == 0:
            res = _run(ctx, ["docker", "tag", spec.mirror_of, local], "docker tag")
    else:
        _log(logging.INFO, "build", "building image", image=spec.name, dockerfile=spec.dockerfile)
        # Optimized Keycloak fixes its database provider at build time.
        args = ["--build-arg", "KC_DB=postgres"] if ctx.environment == "qa" and spec.name == "keycloak" else []
        # Rebuild the runtime stage every time so `apk upgrade` picks up fresh OS fixes
        # instead of a stale cached layer that trivy then rejects.
        dockerfile = os.path.join(ctx.repo_root, spec.dockerfile)
        if os.path.isfile(dockerfile):
            with open(dockerfile, encoding="utf-8") as handle:
                if " AS runtime" in handle.read():
                    args = [*args, "--no-cache-filter", "runtime"]
        res = _run(ctx, ["docker", "buildx", "build", "--load", "--platform", PLATFORM, *args, "--file",
                         os.path.join(ctx.repo_root, spec.dockerfile), "--tag", local,
                         os.path.join(ctx.repo_root, spec.context)], "docker build")
    if res.returncode != 0:
        _log(logging.ERROR, "build", "image preparation failed", image=spec.name, error_code="build_failed")
        raise ImagesError(spec.name + ": build/pull failed (status " + str(res.returncode) + ")")


def _scan(ctx: _Ctx, spec: ImageSpec) -> bool:
    """True if the image may be pushed."""
    if not ctx.scan:
        _log(logging.WARN, "scan", "vulnerability scan SKIPPED (--skip-scan)", image=spec.name, error_code="scan_skipped")
        return True
    scope = []
    if spec.name == "n8n":  # ADR-0020 (temporary waiver): only the libraries bundled by n8n do not block
        _log(logging.WARN, "scan", "n8n library findings are waived (ADR-0020); only OS findings block", image=spec.name,
             error_code="waived_with_adr")
        scope = ["--pkg-types", "os"]
    res = _run(ctx, ["trivy", "image", "--scanners", "vuln", *scope, "--severity", "HIGH,CRITICAL", "--exit-code", "1",
                     "--no-progress", "--quiet", _local_tag(spec)], "trivy")
    if res.returncode == 0:
        _log(logging.INFO, "scan", "no HIGH/CRITICAL findings", image=spec.name)
        return True
    if ctx.allow_vulnerable:
        _log(logging.WARN, "scan", "HIGH/CRITICAL findings; pushing anyway (--allow-vulnerable)", image=spec.name,
             error_code="vulnerable_allowed")
        return True
    _log(logging.ERROR, "scan", "HIGH/CRITICAL findings; push refused", image=spec.name, error_code="scan_failed")
    ctx.emit("BLOCKED " + spec.name + ": trivy found HIGH/CRITICAL findings; not pushed")
    tail = _redact((res.stdout or "").strip()[-2000:], ctx.secrets)
    if tail:
        ctx.emit(tail)
    return False


def _push(ctx: _Ctx, spec: ImageSpec) -> str:
    local = _local_tag(spec)
    img = _run(ctx, ["docker", "image", "inspect", "--format", "{{.Id}}", local], "docker inspect")
    image_id = img.stdout.strip().replace("sha256:", "")
    if img.returncode != 0 or not image_id:
        raise ImagesError(spec.name + ": cannot inspect local image")
    # Tag derived from the image id: same content -> same tag -> same digest (idempotent, immutable-tag safe).
    ref = ctx.host + "/" + repository_name(ctx.environment, spec.name) + ":img-" + image_id[:12]
    tag = _run(ctx, ["docker", "tag", local, ref], "docker tag")
    if tag.returncode != 0:
        raise ImagesError(spec.name + ": docker tag failed")
    _log(logging.INFO, "push", "pushing image", image=spec.name, repository=repository_name(ctx.environment, spec.name))
    push = _run(ctx, ["docker", "push", ref], "docker push")
    if push.returncode != 0:
        _log(logging.ERROR, "push", "push failed", image=spec.name, error_code="push_failed")
        raise ImagesError(spec.name + ": docker push failed (status " + str(push.returncode) + ")")
    m = DIGEST_RE.search(push.stdout + "\n" + push.stderr)
    if m:
        return m.group(1)
    ins = _run(ctx, ["docker", "inspect", "--format", "{{index .RepoDigests 0}}", ref], "docker inspect")
    d = ins.stdout.strip().rpartition("@")[2]
    if ins.returncode != 0 or not DIGEST_VALUE_RE.match(d):
        raise ImagesError(spec.name + ": registry digest not found after push")
    return d


def _write_digests(repo_root: str, environment: str, new: Dict[str, str]) -> str:
    path = digests_path(repo_root, environment)
    current: Dict[str, str] = {}
    if os.path.exists(path):
        try:
            with open(path, "r", encoding="utf-8") as fh:
                loaded = json.load(fh)
            if isinstance(loaded, dict):
                current = {k: v for k, v in loaded.items() if isinstance(v, str)}
        except (OSError, ValueError):
            _log(logging.WARN, "digests", "existing digest file unreadable; rewriting", error_code="digests_unreadable")
    current.update(new)
    if environment == "prod":
        current.pop("notification-svc", None)
        current.pop("rabbitmq", None)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(current, fh, indent=2, sort_keys=True)
        fh.write("\n")
    return path


def run_images(environment: str, account_id: str, aws_profile: str, aws_env: Dict[str, str], repo_root: str,
               only: Optional[str] = None, dry_run: bool = False, skip_scan: bool = False,
               allow_vulnerable: bool = False, allow_dirty: bool = False, tree_dirty: bool = False,
               runner: Runner = default_runner, emit: Callable[[str], None] = print,
               secrets: Sequence[str] = ()) -> int:
    _setup_logging()
    if environment not in ENVIRONMENTS:
        raise ImagesError("unknown environment: " + environment)
    specs = select_images(only, environment)
    secret_list: List[str] = list(secrets)
    _log(logging.INFO, "images", "start", environment=environment, images=",".join(s.name for s in specs),
         dry_run=dry_run)
    ctx_emit = lambda m: emit(_redact(m, secret_list))  # noqa: E731
    if dry_run:
        ctx_emit("sumak images " + environment + " (dry-run, no docker/aws calls; scan " +
                 ("SKIPPED" if skip_scan else "on") + ")")
        for line in plan_lines(environment, account_id, specs):
            ctx_emit("PLAN " + line)
        ctx_emit("PLAN digests -> .sumak/digests-" + environment + ".json")
        return 0
    if tree_dirty and not allow_dirty:
        _log(logging.ERROR, "images", "working tree has tracked changes", error_code="dirty_tree")
        raise ImagesError("working tree has uncommitted tracked changes; images must come from a clean checkout "
                          "(commit/stash, or pass --allow-dirty)")
    if tree_dirty:
        _log(logging.WARN, "images", "building from a dirty tree (--allow-dirty)", error_code="dirty_tree_allowed")
    if skip_scan:
        _log(logging.WARN, "scan", "--skip-scan: images will NOT be scanned", error_code="scan_skipped")
        ctx_emit("WARNING: --skip-scan: images are NOT scanned for vulnerabilities")
    if allow_vulnerable:
        _log(logging.WARN, "scan", "--allow-vulnerable: findings will not block the push", error_code="vulnerable_allowed")
        ctx_emit("WARNING: --allow-vulnerable: HIGH/CRITICAL findings will NOT block the push")
    docker_cfg = tempfile.mkdtemp(prefix="sumak-docker-")  # login state is ephemeral
    try:
        os.chmod(docker_cfg, 0o700)
        denv = {k: v for k, v in aws_env.items() if not k.startswith("AWS_")}
        denv["DOCKER_CONFIG"] = docker_cfg
        denv["TRIVY_CACHE_DIR"] = os.path.join(repo_root, ".sumak", "trivy-cache")
        ctx = _Ctx(repo_root, environment, registry_host(account_id), aws_env, denv, runner, ctx_emit,
                   secret_list, not skip_scan, allow_vulnerable)
        if not skip_scan and shutil.which("trivy", path=denv.get("PATH", os.defpath)) is None \
                and runner is default_runner:
            raise ImagesError("trivy not found on PATH; rebuild the tool image or pass --skip-scan")
        _login(ctx, aws_profile)
        done: Dict[str, str] = {}
        failed: List[str] = []
        for spec in specs:
            try:
                _prepare(ctx, spec)
                if not _scan(ctx, spec):
                    failed.append(spec.name)
                    continue
                done[spec.name] = _push(ctx, spec)
                _log(logging.INFO, "push", "image pushed", image=spec.name, digest=done[spec.name])
                ctx_emit("OK " + spec.name + " " + done[spec.name])
            except ImagesError as exc:
                ctx_emit("FAILED " + _redact(str(exc), secret_list))
                failed.append(spec.name)
        if done:
            ctx_emit("digests written: " + _write_digests(repo_root, environment, done))
        if failed:
            _log(logging.ERROR, "images", "finished with failures", error_code="images_failed", failed=",".join(failed))
            ctx_emit("sumak images " + environment + ": FAILED: " + ", ".join(failed))
            return 1
        _log(logging.INFO, "images", "finished", environment=environment, pushed=len(done))
        ctx_emit("sumak images " + environment + ": OK (" + str(len(done)) + " images)")
        return 0
    finally:
        shutil.rmtree(docker_cfg, ignore_errors=True)
