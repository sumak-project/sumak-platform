"""Regression tests for QA identity GAD-key discovery; all external commands are mocked."""
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch


SCRIPT = Path(__file__).resolve().parents[1] / "scripts/qa/deploy_qa_service.sh"
DIGEST = "sha256:" + "a" * 64


class IdentityGadKeyDiscoveryTest(unittest.TestCase):
    def run_deploy(self, secrets):
        with tempfile.TemporaryDirectory() as directory:
            bindir = Path(directory)
            (bindir / "aws").write_text(
                "#!/bin/bash\n"
                "if [[ \"$*\" == *'sts get-caller-identity'* ]]; then echo 183172833766; "
                "else echo '{}'; fi\n"
            )
            (bindir / "aws").chmod(0o755)
            kubectl = bindir / "kubectl"
            kubectl.write_text("""#!/bin/bash
printf '%s\\n' "$*" >> "$MOCK_CALLS"
if [[ "$1 $2 $3" == "get secrets" ]]; then
  printf '%s\\n' "$MOCK_SECRET_NAMES"
  exit 0
fi
if [[ "$1 $2 $3" == "get deployment kafka" ]]; then exit 1; fi
exit 0
""")
            kubectl.chmod(0o755)
            calls_file = bindir / "calls"
            env = {
                "PATH": f"{bindir}:/usr/bin:/bin",
                "DB_HOST": "qa-db.invalid",
                "SUMAK_QA_WEB_ORIGIN": "https://qa.184-192-217-29.sslip.io",
                "MOCK_CALLS": str(calls_file),
                "MOCK_SECRET_NAMES": secrets,
            }
            result = subprocess.run(
                ["bash", str(SCRIPT), "identity", DIGEST],
                env=env, text=True, capture_output=True,
            )
            calls = calls_file.read_text().splitlines() if calls_file.exists() else []
        return result, calls

    def test_missing_key_fails_before_any_mutation(self):
        result, calls = self.run_deploy("")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("expected one existing QA identity GAD reference Secret", result.stderr)
        self.assertFalse(any("apply" in call or "create" in call or "patch" in call for call in calls))

    def test_ambiguous_keys_fail_before_any_mutation(self):
        result, calls = self.run_deploy("identity-svc-db\nother-key\n")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("expected one existing QA identity GAD reference Secret", result.stderr)
        self.assertFalse(any("apply" in call or "create" in call or "patch" in call for call in calls))

    def test_unique_key_source_is_forwarded_into_destination_secret(self):
        result, calls = self.run_deploy("identity-gad-reference\n")
        self.assertNotEqual(result.returncode, 0)  # Halted by mocked first mutation boundary.
        discovery = next(i for i, call in enumerate(calls) if call.startswith("get secrets "))
        self.assertEqual(discovery, 0)
        script = SCRIPT.read_text()
        self.assertIn('copy_keys+=("$gad_source:SUMAK_IDENTITY_GAD_REFERENCE_KEY:SUMAK_IDENTITY_GAD_REFERENCE_KEY")', script)
        self.assertIn('kubectl get secret "$source_secret" --namespace "$namespace" -o json', script)
        self.assertIn('kubectl patch secret "$release-db"', script)


if __name__ == "__main__":
    unittest.main()
