import base64
import re
import unittest

from scripts.qa.browser_edge import render


class BrowserEdgeRenderTests(unittest.TestCase):
    def render_valid(self):
        return render(
            "https://qa.example.com",
            "hooks.qa.example.com",
            "sumak-qa-123.us-east-1.elb.amazonaws.com",
            "qa.example.com",
        )

    def test_renders_shell_with_embedded_nginx_configuration(self):
        result = render(
            "https://qa.portal.example.org",
            "hooks.qa.example.org",
            "sumak-qa-123.eu-west-1.elb.amazonaws.com",
            "qa.example.org",
        )

        self.assertIn("set -eu", result)
        self.assertIn("base64 -d", result)
        encoded = re.search(r"echo '([A-Za-z0-9+/=]+)' \| base64 -d", result).group(1)
        nginx = base64.b64decode(encoded).decode()
        self.assertIn("listen 8443 ssl;", nginx)
        self.assertIn("ssl_protocols TLSv1.2 TLSv1.3;", nginx)
        self.assertIn("server_name qa.portal.example.org;", nginx)
        self.assertIn("set $gateway sumak-qa-123.eu-west-1.elb.amazonaws.com;", nginx)
        self.assertIn("proxy_ssl_name qa.example.org;", nginx)
        self.assertIn("proxy_ssl_verify on;", nginx)
        self.assertIn("access_log off;", nginx)
        self.assertIn("https://qa.portal.example.org", result)
        self.assertNotIn("EIP", result)

    def test_requires_https_qa_origin(self):
        for origin in ("http://qa.example.com", "https://example.com", "https://dev.qa.example.com"):
            with self.subTest(origin=origin), self.assertRaises(ValueError):
                render(origin, "hooks.qa.example.com", "sumak-qa-123.us-east-1.elb.amazonaws.com", "qa.example.com")

    def test_requires_webhook_hostname(self):
        for webhook in ("https://hooks.qa.example.com", "hooks.qa.example.com; id", "-bad.example.com"):
            with self.subTest(webhook=webhook), self.assertRaises(ValueError):
                render("https://qa.example.com", webhook, "sumak-qa-123.us-east-1.elb.amazonaws.com", "qa.example.com")

    def test_requires_qa_alb_in_expected_region(self):
        for alb in ("sumak-prod-123.us-east-1.elb.amazonaws.com", "sumak-qa-x.us-east-1.elb.amazonaws.com",
                    "sumak-qa-123.bad_region.elb.amazonaws.com", "sumak-qa-123.elb.amazonaws.com"):
            with self.subTest(alb=alb), self.assertRaises(ValueError):
                render("https://qa.example.com", "hooks.qa.example.com", alb, "qa.example.com")

    def test_requires_certificate_hostname(self):
        for certificate in ("https://qa.example.com", "qa.example.com; id", "*.example.com"):
            with self.subTest(certificate=certificate), self.assertRaises(ValueError):
                render("https://qa.example.com", "hooks.qa.example.com",
                       "sumak-qa-123.us-east-1.elb.amazonaws.com", certificate)

    def test_rejects_shell_injection_in_inputs(self):
        cases = (
            ("https://qa.example.com';id", "hooks.qa.example.com", "qa.example.com"),
            ("https://qa.example.com", "hooks.qa.example.com;id", "qa.example.com"),
            ("https://qa.example.com", "hooks.qa.example.com", "qa.example.com;id"),
        )
        for origin, webhook, certificate in cases:
            with self.subTest(origin=origin, webhook=webhook, certificate=certificate), self.assertRaises(ValueError):
                render(origin, webhook, "sumak-qa-123.us-east-1.elb.amazonaws.com", certificate)


if __name__ == "__main__":
    unittest.main()
