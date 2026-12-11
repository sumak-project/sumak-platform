"""Static packaging contract checks; these do not build or run an OCI image."""
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
REFERENCE = ROOT / "services/identity-svc/Dockerfile"
MODULES = ("api-gateway", "bff-admin")


def read(module):
    return (ROOT / "platform" / module / "Dockerfile").read_text(encoding="utf-8")


def base_images(dockerfile):
    return re.findall(r"(?m)^ARG (?:BUILDER|RUNTIME)_IMAGE=\S+$", dockerfile)


class PlatformOciContractTest(unittest.TestCase):
    def test_base_images_are_digest_pinned_and_equal_to_the_service_ones(self):
        expected = base_images(REFERENCE.read_text(encoding="utf-8"))
        self.assertEqual(len(expected), 2)
        for module in MODULES:
            with self.subTest(module=module):
                dockerfile = read(module)
                for image in base_images(dockerfile):
                    self.assertRegex(image, r"^ARG \w+=[^@\s]+@sha256:[0-9a-f]{64}$")
                self.assertEqual(base_images(dockerfile), expected)
                self.assertRegex(dockerfile, r"(?m)^FROM\s+\$\{BUILDER_IMAGE\}\s+AS\s+builder$")
                self.assertRegex(dockerfile, r"(?m)^FROM\s+\$\{RUNTIME_IMAGE\}\s+AS\s+runtime$")

    def test_runtime_is_patched_non_root_and_declares_all_health_probes(self):
        for module in MODULES:
            with self.subTest(module=module):
                dockerfile = read(module)
                self.assertRegex(
                    dockerfile,
                    r"(?m)^RUN apk upgrade --no-cache \\\n"
                    r"    && apk add --no-cache \"zlib>=1\.4-r0\" \"expat>=2\.11\.0-r0\"$",
                )
                self.assertRegex(
                    dockerfile, r"adduser -S -D -H -u 10001 -G sumak sumak"
                )
                self.assertRegex(dockerfile, r"(?m)^USER 10001:10001$")
                self.assertRegex(dockerfile, r"(?m)^HEALTHCHECK\s+(?!NONE\b).+")
                for endpoint in ("/health/live", "/health/ready", "/health/startup"):
                    self.assertIn(endpoint, dockerfile)

    def test_each_image_builds_only_its_own_module(self):
        for module in MODULES:
            with self.subTest(module=module):
                dockerfile = read(module)
                self.assertIn(f":platform:{module}:bootJar", dockerfile)
                self.assertIn(f'ENTRYPOINT ["java", "-jar", "/app/{module}.jar"]', dockerfile)

    def test_bff_build_receives_the_versioned_contracts(self):
        self.assertRegex(read("bff-admin"), r"(?m)^COPY contracts \./contracts$")


if __name__ == "__main__":
    unittest.main()
