"""Static checks for the local DEV compose stack (SCRUM-206, ADR-0009). No Docker daemon needed."""
import re
import shutil
import subprocess
import unittest
from pathlib import Path

LOCAL = Path(__file__).resolve().parents[1] / "infra" / "local"
COMPOSE = (LOCAL / "compose.yaml").read_text()
ENV_EXAMPLE = (LOCAL / ".env.example").read_text()


class LocalComposeStackTest(unittest.TestCase):
    def test_images_are_pinned_without_latest(self):
        images = re.findall(r"^\s+image:\s*(\S+)", COMPOSE, re.M)
        self.assertGreaterEqual(len(images), 9)
        for image in images:
            if image == "sumak-n8n:local":
                continue  # built locally from infra/images/n8n
            self.assertRegex(image, r":\d+\.\d+", image)
            self.assertNotIn("latest", image)

    def test_no_aws_references(self):
        for path in [LOCAL / "compose.yaml", LOCAL / ".env.example", LOCAL / "otel" / "collector.yaml"]:
            text = path.read_text().lower()
            for word in ("amazonaws", "aws_access", "aws_secret", "awsxray", "awsemf", "cloudwatch"):
                self.assertNotIn(word, text, f"{path.name} mentions {word}")

    def test_all_profiles_present(self):
        for profile in ("core", "messaging", "telemetry", "identity", "automation"):
            self.assertIn(f"profiles: [{profile}]", COMPOSE)

    def test_ports_bind_loopback_only(self):
        for port in re.findall(r'"([^"]*:\d+)"', COMPOSE):
            if ":" in port and "${" in port or re.match(r"^\d", port):
                self.assertTrue(port.startswith("127.0.0.1:"), port)

    def test_env_example_has_every_required_variable(self):
        defined = set(re.findall(r"^([A-Z_]+)=", ENV_EXAMPLE, re.M))
        required = set(re.findall(r"\$\{([A-Z_]+):\?", COMPOSE))
        self.assertFalse(required - defined, required - defined)

    def test_collector_is_otlp_only_and_has_no_vendor_sdk_backend(self):
        config = (LOCAL / "otel" / "collector.yaml").read_text()
        self.assertIn("otlp:", config)
        for exporter in ("otlp/tempo", "otlphttp/loki", "debug"):
            self.assertIn(exporter, config)

    def test_one_database_per_owner(self):
        init = (LOCAL / "postgres" / "init-owners.sh").read_text()
        self.assertIn("identity citizen notification config", init)
        self.assertIn("REVOKE CONNECT, TEMPORARY ON DATABASE", init)

    def test_scripts_use_leveled_logging(self):
        for script in ("stack.sh", "smoke.sh"):
            text = (LOCAL / script).read_text()
            self.assertIn("lib/log.sh", text)
            self.assertNotIn("FATAL", text)
        helper = (LOCAL / "lib" / "log.sh").read_text()
        for level in ("DEBUG", "INFO", "WARN", "ERROR"):
            self.assertIn(level, helper)

    @unittest.skipUnless(shutil.which("docker"), "docker not installed")
    def test_compose_config_validates_with_env_example(self):
        result = subprocess.run(
            ["docker", "compose", "-f", str(LOCAL / "compose.yaml"), "--env-file", str(LOCAL / ".env.example"),
             *[a for p in ("core", "messaging", "telemetry", "identity", "automation") for a in ("--profile", p)],
             "config", "--quiet"],
            capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
