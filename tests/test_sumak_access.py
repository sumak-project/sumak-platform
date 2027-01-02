"""Unit tests for scripts/sumak/access.py (SCRUM-289). Everything mocked: no AWS, no tunnel, no network."""
from __future__ import annotations

import contextlib
import io
import json
import logging
import os
import shutil
import signal
import socket
import sys
import tempfile
import unittest
from unittest import mock
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO_ROOT / "scripts/sumak"))
import access  # noqa: E402
import environments  # noqa: E402

QA = environments.ENVIRONMENTS["qa"]
MASTER_ARN = "arn:aws:secretsmanager:us-east-1:111111111111:secret:rds!db-SECRETARN"


def use_private_runtime_dir(testcase) -> None:
    """Give one test its own memory directory, so PROD paths do not depend on the variables of the host."""
    directory = tempfile.mkdtemp(prefix="sumak-test.", dir="/dev/shm")
    testcase.addCleanup(shutil.rmtree, directory, ignore_errors=True)
    patcher = mock.patch.dict(os.environ, {"XDG_RUNTIME_DIR": directory})
    patcher.start()
    testcase.addCleanup(patcher.stop)


class FakeProc:
    def __init__(self, exits_immediately=False):
        self.pid = 999999
        self.returncode = 1 if exits_immediately else None
        self.terminated = False

    def poll(self):
        return self.returncode

    def terminate(self):
        self.terminated = True
        self.returncode = -15

    def wait(self, timeout=None):
        return self.returncode

    kill = terminate


class FakePopen:
    def __init__(self, procs=None):
        self.argvs = []
        self.procs = list(procs or [])
        self.created = []

    def __call__(self, argv, **kw):
        self.argvs.append(list(argv))
        p = self.procs.pop(0) if self.procs else FakeProc()
        self.created.append(p)
        return p


def aws_runner(calls=None):
    def run(argv, env, stdin_text=None):
        if calls is not None:
            calls.append(argv)
        if "ec2" in argv:
            return access.Result(0, json.dumps({"Reservations": [{"Instances": [{"InstanceId": "i-0abc"}]}]}), "")
        if "eks" in argv:
            return access.Result(0, json.dumps({"cluster": {"endpoint": "https://ABC.gr7.us-east-1.eks.amazonaws.com",
                                                            "certificateAuthority": {"data": "Q0E="}}}), "")
        if "rds" in argv:
            return access.Result(0, json.dumps({"DBInstances": [{"Endpoint": {"Address": "db.example.rds", "Port": 5432},
                                                                  "MasterUserSecret": {"SecretArn": MASTER_ARN}}]}), "")
        return access.Result(1, "", "unexpected")
    return run


class AccessTests(unittest.TestCase):
    def test_default_runner_uses_private_qa_input_file_and_cleans_it_up(self):
        argv = ["aws", "--profile", "sumak-qa", "--cli-input-json", access.STDIN_URI]
        seen = {}

        def run(command, **kwargs):
            path = command[-1].removeprefix("file://")
            seen.update(path=path, mode=os.stat(path).st_mode & 0o777, content=Path(path).read_text())
            return access.subprocess.CompletedProcess(command, 0, "ok", "")

        with mock.patch.object(access.subprocess, "run", side_effect=run):
            result = access.default_runner(argv, {}, '{"synthetic": true}')

        self.assertEqual(result, access.Result(0, "ok", ""))
        self.assertEqual(seen["mode"], 0o600)
        self.assertEqual(seen["content"], '{"synthetic": true}')
        self.assertFalse(os.path.exists(seen["path"]))

    def test_default_runner_cleans_private_input_file_when_subprocess_raises(self):
        argv = ["aws", "--profile", "sumak-qa", "--cli-input-json", access.STDIN_URI]
        captured = {}

        def fail(command, **kwargs):
            captured["path"] = command[-1].removeprefix("file://")
            raise OSError("synthetic subprocess failure")

        with mock.patch.object(access.subprocess, "run", side_effect=fail):
            with self.assertRaisesRegex(OSError, "synthetic subprocess failure"):
                access.default_runner(argv, {}, '{"synthetic": true}')

        self.assertTrue(captured["path"])
        self.assertFalse(os.path.exists(captured["path"]))

    def test_default_runner_non_qa_does_not_use_temporary_input_file(self):
        argv = ["aws", "--profile", "sumak-dev", "--cli-input-json", access.STDIN_URI]
        captured = {}

        def run(command, **kwargs):
            captured.update(command=list(command), **kwargs)
            return access.subprocess.CompletedProcess(command, 0, "", "")

        with mock.patch.object(access.subprocess, "run", side_effect=run):
            result = access.default_runner(argv, {}, '{"synthetic": true}')

        self.assertEqual(result.returncode, 0)
        self.assertEqual(captured["command"], argv)
        self.assertEqual(captured["input"], '{"synthetic": true}')

    def test_prod_runner_uses_private_tmpfs_regular_file_and_cleans_after_success(self):
        argv = ["aws", "--profile", "sumak-prod-core", "--cli-input-json", access.STDIN_URI]
        captured = {}

        def run(command, **kwargs):
            path = command[-1].removeprefix("file://")
            captured.update(path=path, mode=os.stat(path).st_mode & 0o777,
                            regular=Path(path).is_file(), content=Path(path).read_text())
            return access.subprocess.CompletedProcess(command, 0, "ok", "")

        with mock.patch.object(access, "production_tmpfs", return_value="/dev/shm"), \
                mock.patch.object(access.subprocess, "run", side_effect=run):
            result = access.default_runner(argv, {}, '{"synthetic": true}')

        self.assertEqual(result, access.Result(0, "ok", ""))
        self.assertTrue(captured["path"].startswith("/dev/shm/"))
        self.assertTrue(captured["regular"])
        self.assertEqual(captured["mode"], 0o600)
        self.assertEqual(captured["content"], '{"synthetic": true}')
        self.assertFalse(os.path.exists(captured["path"]))

    def test_prod_runner_cleans_tmpfs_file_when_subprocess_raises(self):
        argv = ["aws", "--profile", "sumak-prod-core", "--cli-input-json", access.STDIN_URI]
        captured = {}

        def fail(command, **kwargs):
            captured["path"] = command[-1].removeprefix("file://")
            raise OSError("synthetic subprocess failure")

        with mock.patch.object(access, "production_tmpfs", return_value="/dev/shm"), \
                mock.patch.object(access.subprocess, "run", side_effect=fail):
            with self.assertRaisesRegex(OSError, "synthetic subprocess failure"):
                access.default_runner(argv, {}, '{"synthetic": true}')

        self.assertTrue(captured["path"].startswith("/dev/shm/"))
        self.assertFalse(os.path.exists(captured["path"]))

    def test_prod_runner_propagates_tmpfs_access_error_without_running_subprocess(self):
        argv = ["aws", "--profile", "sumak-prod-core", "--cli-input-json", access.STDIN_URI]
        with mock.patch.object(access, "production_tmpfs", side_effect=access.AccessError("tmpfs unavailable")), \
                mock.patch.object(access.subprocess, "run") as subprocess_run:
            with self.assertRaisesRegex(access.AccessError, "tmpfs unavailable"):
                access.default_runner(argv, {}, '{"synthetic": true}')
        subprocess_run.assert_not_called()

    def test_free_port_is_dynamic_and_bindable(self):
        a = access.pick_free_port()
        self.assertGreater(a, 0)
        s = socket.socket()
        s.bind(("127.0.0.1", a))  # still free right after selection
        s.close()
        ports = {access.pick_free_port() for _ in range(5)}
        self.assertTrue(all(1024 <= p <= 65535 for p in ports))

    def test_tunnel_uses_chosen_port_and_closes_on_normal_exit(self):
        popen = FakePopen()
        with access.ssm_tunnel("sumak-qa", {}, "i-0abc", "host.internal", 443, "eks", popen=popen,
                               port_factory=lambda: 41234, probe=lambda p: True, sleep=lambda s: None) as port:
            self.assertEqual(port, 41234)
            self.assertFalse(popen.created[0].terminated)
        argv = popen.argvs[0]
        self.assertIn("host=host.internal,portNumber=443,localPortNumber=41234", argv)
        self.assertIn("i-0abc", argv)
        self.assertTrue(popen.created[0].terminated)

    def test_tunnel_closed_on_exception(self):
        popen = FakePopen()
        with self.assertRaises(RuntimeError):
            with access.ssm_tunnel("p", {}, "i-1", "h", 443, "x", popen=popen, port_factory=lambda: 4000,
                                   probe=lambda p: True, sleep=lambda s: None):
                raise RuntimeError("boom")
        self.assertTrue(popen.created[0].terminated)

    def test_tunnel_closed_on_keyboard_interrupt(self):
        popen = FakePopen()
        with self.assertRaises(KeyboardInterrupt):
            with access.ssm_tunnel("p", {}, "i-1", "h", 443, "x", popen=popen, port_factory=lambda: 4000,
                                   probe=lambda p: True, sleep=lambda s: None):
                raise KeyboardInterrupt()
        self.assertTrue(popen.created[0].terminated)

    def test_retry_with_new_port_when_session_exits_early(self):
        popen = FakePopen([FakeProc(exits_immediately=True), FakeProc()])
        ports = iter([5001, 5002])
        with access.ssm_tunnel("p", {}, "i-1", "h", 443, "x", popen=popen, port_factory=lambda: next(ports),
                               probe=lambda p: True, sleep=lambda s: None) as port:
            self.assertEqual(port, 5002)
        self.assertEqual(len(popen.argvs), 2)

    def test_gives_up_after_attempts_and_never_leaves_process(self):
        popen = FakePopen([FakeProc(True), FakeProc(True), FakeProc(True)])
        with self.assertRaises(access.AccessError):
            with access.ssm_tunnel("p", {}, "i-1", "h", 443, "x", popen=popen, port_factory=lambda: 1, probe=lambda p: False,
                                   sleep=lambda s: None):
                pass
        self.assertEqual(len(popen.argvs), 3)

    def test_timeout_terminates_process(self):
        popen = FakePopen([FakeProc()])
        t = iter(range(0, 1000, 10))
        with self.assertRaises(access.AccessError):
            with access.ssm_tunnel("p", {}, "i-1", "h", 443, "x", popen=popen, port_factory=lambda: 1, probe=lambda p: False,
                                   sleep=lambda s: None, clock=lambda: next(t), timeout=30, attempts=1):
                pass
        self.assertTrue(popen.created[0].terminated)

    def test_bastion_looked_up_by_name_tag(self):
        calls = []
        iid = access.find_bastion(aws_runner(calls), {}, "sumak-qa", QA.bastion_name_tag)
        self.assertEqual(iid, "i-0abc")
        self.assertIn("Name=tag:Name,Values=sumak-qa-bastion", calls[0])

    def test_bastion_ambiguous_is_error(self):
        def run(argv, env):
            return access.Result(0, json.dumps({"Reservations": []}), "")
        with self.assertRaises(access.AccessError):
            access.find_bastion(run, {}, "p", "x")

    def test_kubeconfig_only_under_sumak_and_tls_server_name(self):
        with tempfile.TemporaryDirectory() as root:
            popen = FakePopen()
            seen = {}
            with access.eks_access(QA, root, {}, aws_runner(), popen=popen, port_factory=lambda: 43210,
                                   probe=lambda p: True, sleep=lambda s: None) as info:
                path = info["kubeconfig"]
                self.assertEqual(path, os.path.join(root, ".sumak", "kube", "qa", "config"))
                self.assertEqual(oct(os.stat(path).st_mode & 0o777), "0o600")
                cfg = json.loads(Path(path).read_text())
                seen = cfg["clusters"][0]["cluster"]
                self.assertEqual(info["endpoint"], "127.0.0.1:43210")
                text = Path(path).read_text()
                self.assertNotIn("token", text.replace("get-token", ""))
            self.assertEqual(seen["server"], "https://127.0.0.1:43210")
            self.assertEqual(seen["tls-server-name"], "ABC.gr7.us-east-1.eks.amazonaws.com")
            self.assertFalse(os.path.exists(path))  # removed on exit: the port is dynamic
            self.assertTrue(popen.created[0].terminated)

    def test_run_access_prints_only_local_endpoint_and_closes_on_ctrl_c(self):
        out = []
        popen = FakePopen()

        def wait():
            raise KeyboardInterrupt()
        with tempfile.TemporaryDirectory() as root:
            rc = access.run_access(QA, "rds", root, {}, aws_runner(), emit=out.append, wait=wait, popen=popen,
                                   port_factory=lambda: 45555, probe=lambda p: True, sleep=lambda s: None)
        self.assertEqual(rc, 0)
        text = "\n".join(out)
        self.assertIn("127.0.0.1:45555", text)
        self.assertNotIn("db.example.rds", text)
        self.assertNotIn("SECRETARN", text)
        self.assertTrue(popen.created[0].terminated)

    def test_logs_are_json_without_secrets_or_hosts_of_secrets(self):
        buf = io.StringIO()
        h = logging.StreamHandler(buf)
        access.LOG.addHandler(h)
        access.LOG.setLevel(logging.DEBUG)
        try:
            with access.rds_access(QA, {}, aws_runner(), popen=FakePopen(), port_factory=lambda: 4100,
                                   probe=lambda p: True, sleep=lambda s: None):
                pass
        finally:
            access.LOG.removeHandler(h)
        lines = [l for l in buf.getvalue().splitlines() if l]
        self.assertTrue(lines)
        for l in lines:
            rec = json.loads(l)
            self.assertIn(rec["level"], {"DEBUG", "INFO", "WARN", "ERROR"})
            self.assertEqual(rec["service"], "sumak-cli")
        self.assertNotIn("SECRETARN", buf.getvalue())
        self.assertNotIn("secretsmanager", buf.getvalue())


class PrivateTmpfsTests(unittest.TestCase):
    """Secrets only go to a memory directory owned by this user and closed to everybody else."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.private = os.path.realpath(self.tmp.name)
        os.chmod(self.private, 0o700)
        self.mounts = os.path.join(self.private, "mountinfo")

    def _check(self, *mounts, runtime_dir=None):
        with open(self.mounts, "w", encoding="utf-8") as handle:
            handle.write("".join("1 0 0:1 / %s rw - %s src rw\n" % (point, kind) for point, kind in mounts))
        with mock.patch.object(access, "MOUNTINFO", self.mounts), \
                mock.patch.dict(os.environ, {"XDG_RUNTIME_DIR": runtime_dir or self.private}), \
                mock.patch.object(access.tempfile, "gettempdir", return_value="/nonexistent"):
            return access.private_tmpfs()

    def test_private_directory_on_tmpfs_is_accepted(self):
        self.assertEqual(self._check(("/", "ext4"), (self.private, "tmpfs")), self.private)

    def test_directory_on_disk_is_rejected(self):
        self.assertIsNone(self._check(("/", "ext4")))

    def test_a_later_mount_hides_an_earlier_tmpfs(self):
        self.assertIsNone(self._check((self.private, "tmpfs"), (self.private, "ext4")))

    def test_directory_open_to_others_is_rejected(self):
        os.chmod(self.private, 0o1777)
        self.assertIsNone(self._check(("/", "tmpfs")))

    def test_link_to_a_private_directory_is_rejected(self):
        link = self.private + "-link"
        os.symlink(self.private, link)
        self.addCleanup(os.remove, link)
        self.assertIsNone(self._check(("/", "tmpfs"), runtime_dir=link))

    def test_production_fails_closed_without_a_private_tmpfs(self):
        with mock.patch.object(access, "private_tmpfs", return_value=None):
            with self.assertRaisesRegex(access.AccessError, "private tmpfs"):
                access.production_tmpfs()


class WebOriginTests(unittest.TestCase):
    def test_accepts_environment_token_as_first_label_or_suffix(self):
        for env, origin in (("qa", "https://qa.distribuidauce.org"), ("qa", "https://alomotolenninqa1.distribuidauce.org"),
                            ("prod", "https://alomotolenninprod1.distribuidauce.org"), ("prod", "https://prod.example.org")):
            with self.subTest(origin=origin), self.assertLogs(access.LOG, level="INFO"):
                self.assertTrue(access.valid_web_origin(origin, env))

    def test_rejects_other_hosts_paths_ports_case_and_wrong_environment(self):
        for env, origin in (("qa", "https://example.com"), ("qa", "https://evil.example.com"), ("qa", "https://dev.qa.example.com"),
                            ("qa", "http://qa.example.com"), ("qa", "https://qa.example.com/x"), ("qa", "https://qa.example.com:8443"),
                            ("qa", "https://Qa.example.com"), ("qa", "https://alomotolenninprod1.distribuidauce.org"),
                            ("prod", "https://alomotolenninqa1.distribuidauce.org"), ("dev", "https://dev.example.com")):
            with self.subTest(origin=origin, env=env), self.assertLogs(access.LOG, level="WARNING"):
                self.assertFalse(access.valid_web_origin(origin, env))


if __name__ == "__main__":
    unittest.main()
