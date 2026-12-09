import importlib.util
import json
import os
import pathlib
import stat
import unittest
from unittest import mock

SCRIPT = (
    pathlib.Path(__file__).resolve().parents[1]
    / "integration/n8n/scripts/set_dev_telegram_secrets.py"
)
spec = importlib.util.spec_from_file_location("set_dev_telegram_secrets", SCRIPT)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class PutSecretTest(unittest.TestCase):
    def test_value_goes_through_a_private_file_that_is_removed(self):
        seen = {}

        def fake_run(command, **_):
            path = pathlib.Path(command[-1].removeprefix("file://"))
            seen["command"] = command
            seen["path"] = path
            seen["mode"] = stat.S_IMODE(os.stat(path).st_mode)
            seen["request"] = json.loads(path.read_text(encoding="utf-8"))

        with mock.patch.object(module.subprocess, "run", fake_run):
            module.put_secret("profile", "/name", "synthetic-value")

        self.assertNotIn("synthetic-value", " ".join(seen["command"]))
        self.assertEqual("synthetic-value", seen["request"]["Value"])
        self.assertEqual("SecureString", seen["request"]["Type"])
        self.assertEqual(0o600, seen["mode"])
        self.assertFalse(seen["path"].exists())


if __name__ == "__main__":
    unittest.main()
