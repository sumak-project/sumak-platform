"""AGENTS.md and the PR template must carry the binding engineering standards (ADR-0024)."""
import pathlib
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1]


class EngineeringStandardsTest(unittest.TestCase):
    def test_agents_md_has_the_binding_section(self):
        text = (ROOT / "AGENTS.md").read_text()
        self.assertIn("## Engineering standards (mandatory, everywhere)", text)
        for term in ("TDD", "SOLID", "outbox", "idempotency", "CQRS", "libs/sumak-resilience", "ADR-0024"):
            self.assertIn(term, text)

    def test_pr_template_asks_for_patterns_applied(self):
        text = (ROOT / ".github/pull_request_template.md").read_text()
        self.assertIn("## Patterns applied", text)
        self.assertIn("failing test first", text)

    def test_adr_exists_and_is_accepted_with_known_gaps(self):
        text = (ROOT / "architecture/decisions/ADR-0024-binding-engineering-standards.md").read_text()
        self.assertIn("**Record status:** `Accepted`", text)
        self.assertIn("Known gaps", text)


if __name__ == "__main__":
    unittest.main()
