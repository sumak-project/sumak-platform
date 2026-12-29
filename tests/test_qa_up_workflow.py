"""Contract for .github/workflows/qa-up.yml: Firebase/FCM/Telegram inputs reach `sumak up qa` safely."""
import pathlib
import re
import unittest

WORKFLOW = (pathlib.Path(__file__).resolve().parents[1] / ".github/workflows/qa-up.yml").read_text()
FIREBASE = ("API_KEY", "AUTH_DOMAIN", "PROJECT_ID", "MESSAGING_SENDER_ID", "APP_ID", "VAPID_KEY")


class QaUpWorkflowTest(unittest.TestCase):
    def test_firebase_web_identifiers_come_only_from_qa_secrets(self):
        for name in FIREBASE:
            self.assertIn(f"SUMAK_FIREBASE_{name}: ${{{{ secrets.SUMAK_QA_FIREBASE_{name} }}}}", WORKFLOW)

    def test_fcm_credential_is_written_to_a_private_runner_file_and_never_printed(self):
        self.assertIn("secrets.SUMAK_QA_FCM_CREDENTIAL", WORKFLOW)
        self.assertIn("NOTIFICATION_FCM_CREDENTIAL_HOST_FILE", WORKFLOW)
        self.assertIn("RUNNER_TEMP", WORKFLOW)
        step = WORKFLOW.split("Write FCM credential", 1)[1].split("- name:", 1)[0]
        self.assertIn("umask 077", step)
        self.assertNotRegex(step, r"echo\s+\"?\$FCM")

    def test_telegram_bot_username_is_passed_for_the_link(self):
        self.assertIn("NOTIFICATION_TELEGRAM_BOT_USERNAME: ${{ secrets.SUMAK_QA_TELEGRAM_BOT_USERNAME }}", WORKFLOW)

    def test_only_qa_secrets_are_referenced(self):
        for secret in re.findall(r"secrets\.([A-Z0-9_]+)", WORKFLOW):
            if secret != "GITHUB_TOKEN":
                self.assertTrue(secret.startswith("SUMAK_QA_"), secret)


if __name__ == "__main__":
    unittest.main()
