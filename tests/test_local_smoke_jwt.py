"""SCRUM-394: the local smoke reads the Keycloak `sub` through a padding-safe JWT helper. No Docker needed."""
import base64
import json
import os
import re
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

LOCAL = Path(__file__).resolve().parents[1] / "infra" / "local"
HELPER = LOCAL / "lib" / "jwt.sh"
SMOKE = (LOCAL / "smoke.sh").read_text()
SUB = "11111111-2222-3333-4444-555555555555"

# A decoder as strict as old coreutils builds: wrong padding yields no output at all.
STRICT_BASE64 = """#!/usr/bin/env python3
import base64, sys
data = sys.stdin.buffer.read().strip()
try:
    sys.stdout.buffer.write(base64.b64decode(data, validate=True))
except Exception:
    sys.exit(1)
"""


def token(padding_chars: int) -> str:
    claims = {"exp": 1, "sub": SUB, "preferred_username": "demo" + "x" * padding_chars}
    payload = base64.urlsafe_b64encode(json.dumps(claims, separators=(",", ":")).encode()).rstrip(b"=")
    return "e30." + payload.decode() + ".sig"


def run_helper(jwt: str, strict: bool, claim: str = "sub"):
    with tempfile.TemporaryDirectory() as tmp:
        env = dict(os.environ)
        if strict:
            shim = Path(tmp) / "base64"
            shim.write_text(STRICT_BASE64)
            shim.chmod(shim.stat().st_mode | stat.S_IXUSR)
            env["PATH"] = tmp + os.pathsep + env["PATH"]
        script = f'source "{HELPER}"; jwt_claim "$1" "$2"'
        return subprocess.run(["bash", "-c", script, "_", jwt, claim], env=env, capture_output=True, text=True)


class LocalSmokeJwtTest(unittest.TestCase):
    def test_helper_exists(self):
        self.assertTrue(HELPER.is_file(), "infra/local/lib/jwt.sh is missing")

    def test_reads_sub_for_every_base64_padding_residue(self):
        seen = set()
        for extra in range(8):
            jwt = token(extra)
            seen.add(len(jwt.split(".")[1]) % 4)
            for strict in (False, True):
                result = run_helper(jwt, strict)
                self.assertEqual(result.stdout.strip(), SUB, f"extra={extra} strict={strict}: {result.stderr}")
        self.assertEqual(seen, {0, 2, 3}, "the test tokens must cover every valid residue")

    def test_unreadable_token_returns_failure_and_logs_without_the_token(self):
        result = run_helper("not-a-jwt", strict=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(result.stdout.strip(), "")
        self.assertNotIn("not-a-jwt", result.stderr)

    def test_missing_claim_returns_failure(self):
        self.assertNotEqual(run_helper(token(0), strict=False, claim="absent").returncode, 0)

    def test_smoke_uses_the_helper_for_both_notification_checks(self):
        self.assertIn("lib/jwt.sh", SMOKE)
        self.assertNotRegex(SMOKE, r"printf '%s==|\"=\"=\"|printf '%s%s' \"\$p\" \"==\"")
        self.assertGreaterEqual(len(re.findall(r"jwt_claim ", SMOKE)), 2)


if __name__ == "__main__":
    unittest.main()
