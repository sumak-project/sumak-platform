"""Static checks: every deployable image is scanned; these do not build images."""
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = (ROOT / ".github/workflows/security-scanning.yml").read_text(encoding="utf-8")
SCAN = WORKFLOW.split("\n  image-scan:\n", 1)[1].split("\n  image-scan-gate:\n", 1)[0]


class ImageScanWorkflowTest(unittest.TestCase):
    def test_inventory_covers_every_deployable_dockerfile_location(self):
        self.assertIn(
            "files=(services/*/Dockerfile platform/*/Dockerfile infra/images/*/Dockerfile)",
            WORKFLOW,
        )

    def test_scan_blocks_on_high_and_critical_including_unfixed(self):
        for setting in (
            r"scan-type: image",
            r"severity: HIGH,CRITICAL",
            r'exit-code: "1"',
            r"ignore-unfixed: false",
        ):
            with self.subTest(setting=setting):
                self.assertRegex(SCAN, rf"(?m)^\s+{re.escape(setting)}$")
        blocking_step = SCAN.split("- name: List the findings that do not block", 1)[0]
        self.assertNotIn('exit-code: "0"', blocking_step)
        self.assertNotIn("continue-on-error", SCAN)
        self.assertNotIn("trivyignores", SCAN)

    def test_only_the_n8n_libraries_are_excepted(self):
        self.assertEqual(WORKFLOW.count("blocking=os,library"), 1)
        self.assertEqual(
            re.findall(r'\[\[ "\$file" == (\S+) \]\] && blocking=os$', WORKFLOW, re.M),
            ["infra/images/n8n/Dockerfile"],
        )

    def test_a_stable_gate_name_fails_when_any_image_fails(self):
        gate = WORKFLOW.split("\n  image-scan-gate:\n", 1)[1].split("\n  secret-scan:\n", 1)[0]
        self.assertIn("name: Image scan gate", gate)
        self.assertIn("needs: [image-inventory, image-scan]", gate)
        self.assertIn("if: always()", gate)
        self.assertIn('[[ "$SCAN" == success ]]', gate)

    def test_java_runtime_images_apply_published_os_fixes(self):
        dockerfiles = [
            *ROOT.glob("services/*/Dockerfile"),
            *ROOT.glob("platform/*/Dockerfile"),
        ]
        self.assertTrue(dockerfiles)
        for dockerfile in dockerfiles:
            with self.subTest(dockerfile=dockerfile.parent.name):
                runtime = dockerfile.read_text(encoding="utf-8").split(" AS runtime\n", 1)[1]
                self.assertRegex(runtime, r"(?m)^RUN apk upgrade --no-cache\b")


if __name__ == "__main__":
    unittest.main()
