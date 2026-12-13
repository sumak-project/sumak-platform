"""Unit tests for scripts/sumak/images.py and `sumak images` (SCRUM-287). Everything mocked; no docker, no AWS."""
from __future__ import annotations

import contextlib
import importlib.util
import io
import json
import logging
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO_ROOT / "scripts/sumak"))
import images  # noqa: E402

SPEC = importlib.util.spec_from_file_location("sumak_cli_img", REPO_ROOT / "scripts/sumak/cli.py")
cli = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = cli
SPEC.loader.exec_module(cli)

ACCOUNT = "183172833766"
PASSWORD = "ecr-password-SECRET-EXAMPLE"
DIGEST = "sha256:" + "a" * 64


class FakeRunner:
    def __init__(self, scan_fail=(), push_fail=()):
        self.calls = []
        self.stdin = []
        self.scan_fail = set(scan_fail)
        self.push_fail = set(push_fail)

    def __call__(self, argv, env, stdin_text=None):
        self.calls.append(list(argv))
        self.stdin.append(stdin_text)
        if argv[0] == "aws":
            return images.Result(0, PASSWORD + "\n", "")
        if argv[:2] == ["docker", "image"]:
            return images.Result(0, "sha256:" + "b" * 64 + "\n", "")
        if argv[0] == "trivy":
            name = argv[-1].split("/")[1].split(":")[0]
            return images.Result(1 if name in self.scan_fail else 0, "HIGH CVE-X\n" if name in self.scan_fail else "", "")
        if argv[:2] == ["docker", "push"]:
            name = argv[2].split("/")[-1].split(":")[0]
            if name in self.push_fail:
                return images.Result(1, "", "denied")
            return images.Result(0, "latest: digest: " + DIGEST + " size: 1\n", "")
        return images.Result(0, "", "")

    def names(self, prefix):
        return [c for c in self.calls if c[:len(prefix)] == prefix]


def run(root, runner, **kw):
    out = []
    kw.setdefault("emit", out.append)
    code = images.run_images("qa", ACCOUNT, "sumak-qa", {"PATH": os.environ.get("PATH", "")}, str(root),
                             runner=runner, **kw)
    return code, out


def run_prod(root, runner, **kw):
    out = []
    kw.setdefault("emit", out.append)
    code = images.run_images(
        "prod", ACCOUNT, "sumak-prod-core", {"PATH": os.environ.get("PATH", "")},
        str(root), runner=runner, **kw
    )
    return code, out


class ImagesTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

    def test_image_list_and_paths_exist_on_disk(self):
        self.assertEqual(len(images.IMAGES), 9)
        for s in images.IMAGES:
            if s.mirror_of:
                self.assertIn("@sha256:", s.mirror_of)
                continue
            self.assertTrue((REPO_ROOT / s.dockerfile).is_file(), s.dockerfile)
            self.assertTrue((REPO_ROOT / s.context).is_dir(), s.context)
        self.assertNotIn("n8n", " ".join(images.IMAGE_NAMES))

    def test_repository_names_match_terraform_ecr_roots(self):
        def tf_text(env, account):
            base = REPO_ROOT / "infra/accounts" / account / "us-east-1" / env
            return "".join((base / r / "main.tf").read_text() for r in ("ecr", "ecr-platform"))
        qa = tf_text("qa", "sumak-qa")
        for name in images.IMAGE_NAMES:
            self.assertIn('"' + images.repository_name("qa", name) + '"', qa, name)
        inventory = set(json.loads((REPO_ROOT / "config/release/prod-images.json").read_text()))
        prod = tf_text("prod", "sumak-prod-core")
        for name in inventory:
            self.assertIn('"' + images.repository_name("prod", name) + '"', prod, name)

    def test_registry_name_per_env(self):
        self.assertEqual(images.registry_host(ACCOUNT), ACCOUNT + ".dkr.ecr.us-east-1.amazonaws.com")
        self.assertEqual(images.repository_name("prod", "kafka"), "sumak/prod/kafka")

    def test_digest_file_written_and_merged_and_login_via_stdin(self):
        r = FakeRunner()
        code, _ = run(self.root, r, skip_scan=True)
        self.assertEqual(code, 0)
        data = json.loads((self.root / ".sumak/digests-qa.json").read_text())
        self.assertEqual(sorted(data), sorted(images.IMAGE_NAMES))
        self.assertTrue(all(v == DIGEST for v in data.values()))
        login = r.names(["docker", "login"])[0]
        self.assertNotIn(PASSWORD, " ".join(login))
        self.assertIn("--password-stdin", login)
        self.assertIn(PASSWORD, [s for s in r.stdin if s][0])
        # QA publishes the complete image set in one invocation.
        self.assertEqual(sorted(data), sorted(images.IMAGE_NAMES))

    def test_dry_run_makes_no_calls(self):
        r = FakeRunner()
        code, out = run(self.root, r, dry_run=True)
        self.assertEqual((code, r.calls), (0, []))
        self.assertTrue(any("sumak/qa/api-gateway" in line for line in out))
        self.assertFalse((self.root / ".sumak").exists())

    def test_scan_failure_blocks_push(self):
        r = FakeRunner(scan_fail=["kafka"])
        with self.assertLogs("sumak.images", level="DEBUG") as logs:
            code, out = run(self.root, r, only="kafka,config-svc")
        self.assertEqual(code, 1)
        pushed = [c[2] for c in r.names(["docker", "push"])]
        self.assertTrue(any("config-svc" in p for p in pushed))
        self.assertFalse(any("/kafka:" in p for p in pushed))
        data = json.loads((self.root / ".sumak/digests-qa.json").read_text())
        self.assertEqual(list(data), ["config-svc"])
        self.assertTrue(any('"error_code": "scan_failed"' in m for m in logs.output))

    def test_allow_vulnerable_pushes_with_warning(self):
        r = FakeRunner(scan_fail=["kafka"])
        with self.assertLogs("sumak.images", level="WARNING") as logs:
            code, _ = run(self.root, r, only="kafka", allow_vulnerable=True)
        self.assertEqual(code, 0)
        self.assertTrue(any("WARN" in m for m in logs.output))

    def test_only_filter_and_unknown(self):
        self.assertEqual([s.name for s in images.select_images("kafka, keycloak")], ["kafka", "keycloak"])
        with self.assertRaises(images.ImagesError):
            images.select_images("kafka,nope")
        r = FakeRunner()
        run(self.root, r, only="keycloak", skip_scan=True)
        self.assertEqual(len(r.names(["docker", "push"])), 1)

    def test_keycloak_database_build_arg_is_qa_only(self):
        qa = FakeRunner()
        run(self.root, qa, only="keycloak", skip_scan=True)
        qa_build = next(c for c in qa.names(["docker", "buildx", "build"]))
        self.assertIn("--build-arg", qa_build)
        self.assertIn("KC_DB=postgres", qa_build)

        prod = FakeRunner()
        run_prod(self.root, prod, only="keycloak", skip_scan=True)
        prod_build = next(c for c in prod.names(["docker", "buildx", "build"]))
        self.assertFalse(any(arg == "KC_DB=postgres" for arg in prod_build))

    def test_mirror_pulls_pinned_reference(self):
        r = FakeRunner()
        run(self.root, r, only="rabbitmq", skip_scan=True)
        self.assertIn(["docker", "pull", "--platform", images.PLATFORM, images.RABBITMQ_UPSTREAM], r.calls)

    def test_rabbitmq_upstream_is_qa_only_and_dev_pin_is_preserved(self):
        self.assertEqual(images.select_images("rabbitmq", "qa")[0].mirror_of, images.RABBITMQ_UPSTREAM)
        self.assertEqual(images.select_images("rabbitmq", "dev")[0].mirror_of, images.DEV_RABBITMQ_UPSTREAM)

    def test_otel_collector_is_explicit_qa_only_pinned_mirror(self):
        selected = images.select_images("otel-collector", "qa")
        self.assertEqual(len(selected), 1)
        self.assertEqual(selected[0].name, "otel-collector")
        self.assertEqual(
            selected[0].mirror_of,
            "otel/opentelemetry-collector-contrib:0.167.0@"
            "sha256:cdae41ea60d3fda9039c190dfa63a520258087b16cfaef4aae5e4777ba739a5f",
        )
        self.assertNotIn("otel-collector", [s.name for s in images.select_images(None, "qa")])
        for environment in ("dev", "prod"):
            with self.subTest(environment=environment):
                with self.assertRaises(images.ImagesError):
                    images.select_images("otel-collector", environment)

    def test_qa_otel_collector_rejects_scan_bypasses_before_any_runner_call(self):
        for options in ({"skip_scan": True}, {"allow_vulnerable": True}):
            with self.subTest(options=options):
                runner = FakeRunner()
                with self.assertRaisesRegex(images.ImagesError, "clean HIGH/CRITICAL scan"):
                    run(self.root, runner, only="otel-collector", **options)
                self.assertEqual(runner.calls, [])

    def test_dirty_tree_refused_unless_allowed(self):
        r = FakeRunner()
        with self.assertRaises(images.ImagesError):
            run(self.root, r, tree_dirty=True)
        self.assertEqual(r.calls, [])
        code, _ = run(self.root, r, tree_dirty=True, allow_dirty=True, skip_scan=True, only="kafka")
        self.assertEqual(code, 0)

    def test_no_secret_in_logs_or_output(self):
        r = FakeRunner(push_fail=["kafka"])
        buf = io.StringIO()
        handler = logging.StreamHandler(buf)
        images.LOG.addHandler(handler)
        self.addCleanup(images.LOG.removeHandler, handler)
        code, out = run(self.root, r, only="kafka,keycloak", skip_scan=True)
        self.assertEqual(code, 1)
        blob = buf.getvalue() + "\n".join(out)
        self.assertNotIn(PASSWORD, blob)
        for line in buf.getvalue().splitlines():
            if line.startswith("{"):
                rec = json.loads(line)
                self.assertTrue({"level", "service", "operation", "message"} <= set(rec))
                self.assertIn(rec["level"], {"DEBUG", "INFO", "WARN", "ERROR"})

    def test_prod_inventory_and_qa_full_release(self):
        inventory = json.loads((REPO_ROOT / "config/release/prod-images.json").read_text())
        self.assertEqual(set(inventory), {"identity-svc", "config-svc", "citizen-profile-svc", "bff-admin", "api-gateway", "keycloak", "kafka"})

    def test_prod_rejects_qa_only_images_and_preserves_existing_digests(self):
        digest_file = self.root / ".sumak/digests-prod.json"
        digest_file.parent.mkdir()
        retained = {"identity-svc": DIGEST, "api-gateway": "sha256:" + "c" * 64}
        digest_file.write_text(json.dumps(retained))

        for selection in ("notification-svc", "rabbitmq", "kafka,notification-svc,rabbitmq"):
            with self.subTest(selection=selection):
                runner = FakeRunner()
                with self.assertRaises(images.ImagesError):
                    run_prod(self.root, runner, only=selection)
                self.assertEqual(runner.calls, [])
                self.assertEqual(json.loads(digest_file.read_text()), retained)

    def test_cli_dry_run_subcommand_no_credentials_needed(self):
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            code = cli.main(["--credentials", str(self.root / "missing.env"), "images", "prod", "--dry-run"])
        self.assertEqual(code, 0)
        self.assertIn("sumak/prod/kafka", buf.getvalue())
        self.assertIn("sumak/prod/api-gateway", buf.getvalue())

    def test_wrapper_mounts_socket_only_for_images_and_up(self):
        text = (REPO_ROOT / "sumak").read_text()
        self.assertEqual(text.count("NEEDS_DOCKER_SOCKET=1"), 2)  # images and up (up runs the images phase)
        self.assertIn("images)", text)

    def test_prod_up_persists_credentials_in_tmpfs_and_does_not_pipe_to_docker(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bin_dir = root / "bin"
            bin_dir.mkdir()
            record, stdin_record, home_record = root / "args", root / "stdin", root / "home"
            docker = bin_dir / "docker"
            docker.write_text(
                "#!/bin/sh\n"
                "if [ \"$1\" = build ]; then exit 0; fi\n"
                "printf '%s\\n' \"$@\" > \"$DOCKER_ARGS_RECORD\"\n"
                "if [ \"$1\" = run ]; then cat > \"$DOCKER_STDIN_RECORD\"; fi\n"
                "HOST_HOME=$(printf '%s\\n' \"$@\" | sed -n 's#^\\([^:]*\\):/home/sumak:rw$#\\1#p')\n"
                "printf '%s\\n' \"$HOST_HOME\" > \"$DOCKER_HOME_RECORD\"\n"
                "if [ -f \"$HOST_HOME/session.env\" ]; then\n"
                "  stat -c '%a' \"$HOST_HOME/session.env\" >> \"$DOCKER_HOME_RECORD\"\n"
                "  grep -Fxq 'SUMAK_PROD_ADMIN_USERNAME=synthetic' \"$HOST_HOME/session.env\" && "
                "grep -Fxq 'SUMAK_PROD_ADMIN_PASSWORD=synthetic-secret' \"$HOST_HOME/session.env\"\n"
                "  printf 'content-match=%s\\n' \"$?\" >> \"$DOCKER_HOME_RECORD\"\n"
                "fi\n"
                "exit 0\n"
            )
            docker.chmod(0o755)
            (bin_dir / "findmnt").write_text("#!/bin/sh\nprintf 'tmpfs\\n'\n")
            (bin_dir / "findmnt").chmod(0o755)
            sock_path = root / "docker.sock"
            import socket
            sock = socket.socket(socket.AF_UNIX)
            try:
                sock.bind(str(sock_path))
                env = dict(os.environ, PATH=str(bin_dir) + os.pathsep + os.environ["PATH"],
                           DOCKER_SOCKET_PATH=str(sock_path), DOCKER_ARGS_RECORD=str(record),
                           DOCKER_STDIN_RECORD=str(stdin_record), DOCKER_HOME_RECORD=str(home_record),
                           SUMAK_DEPLOY_STDIN="1")
                credentials = "SUMAK_PROD_ADMIN_USERNAME=synthetic\nSUMAK_PROD_ADMIN_PASSWORD=synthetic-secret\n"
                result = subprocess.run(
                    [str(REPO_ROOT / "sumak"), "up", "prod", "--dry-run"],
                    input=credentials, text=True, capture_output=True, env=env, cwd=REPO_ROOT,
                )
            finally:
                sock.close()

            self.assertEqual(result.returncode, 0, result.stderr)
            args = record.read_text().splitlines()
            self.assertIn("SUMAK_CREDENTIALS_FILE=/home/sumak/session.env", args)
            self.assertNotIn("-i", args)
            self.assertNotIn(credentials, "\n".join(args))
            self.assertEqual(stdin_record.read_text(), "")
            observed = home_record.read_text()
            host_home, *details = observed.splitlines()
            self.assertTrue(host_home.startswith("/dev/shm/sumak."))
            self.assertEqual(details[0], "600")
            self.assertEqual(details[1], "content-match=0")
            self.assertNotIn("synthetic-secret", observed)
            session_file = Path(host_home) / "session.env"
            # The wrapper's EXIT trap removes TMPHOME immediately after docker returns.
            self.assertFalse(session_file.exists())
            self.assertFalse(Path(host_home).exists())


if __name__ == "__main__":
    unittest.main()
