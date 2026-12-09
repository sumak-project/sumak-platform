"""Static packaging contract checks; these do not build or run an OCI image."""
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
SERVICE = ROOT / "services/identity-svc"
DOCKERFILE = SERVICE / "Dockerfile"


class IdentityServiceOciContractTest(unittest.TestCase):
    def test_dockerfile_pins_builder_and_runtime_base_images_by_digest(self):
        dockerfile = DOCKERFILE.read_text(encoding="utf-8")
        for image in ("BUILDER_IMAGE", "RUNTIME_IMAGE"):
            self.assertRegex(
                dockerfile,
                rf"(?m)^ARG {image}=[^@\s]+@sha256:[0-9a-f]{{64}}$",
                f"{image} must be digest-pinned",
            )
        self.assertRegex(dockerfile, r"(?m)^FROM\s+\$\{BUILDER_IMAGE\}\s+AS\s+builder$")
        self.assertRegex(dockerfile, r"(?m)^FROM\s+\$\{RUNTIME_IMAGE\}\s+AS\s+runtime$")

    def test_dockerfile_runs_as_uid_10001_and_declares_all_health_probes(self):
        dockerfile = DOCKERFILE.read_text(encoding="utf-8")
        self.assertRegex(
            dockerfile,
            r"(?m)^RUN addgroup -S -g 10001 sumak\s+\\\n"
            r"\s+&& adduser -S -D -H -u 10001 -G sumak sumak$",
        )
        self.assertRegex(dockerfile, r"(?m)^USER 10001:10001$")
        self.assertRegex(dockerfile, r"(?m)^HEALTHCHECK\s+(?!NONE\b).+")
        for endpoint in ("/health/live", "/health/ready", "/health/startup"):
            self.assertIn(endpoint, dockerfile)


if __name__ == "__main__":
    unittest.main()
