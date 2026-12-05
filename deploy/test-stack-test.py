"""Run with python3 deploy/test-stack-test.py."""

from importlib.machinery import SourceFileLoader
from importlib.util import module_from_spec, spec_from_loader
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch


loader = SourceFileLoader("test_stack", str(Path(__file__).with_name("test-stack")))
stack = module_from_spec(spec_from_loader(loader.name, loader))
loader.exec_module(stack)


class TestIntegrations(unittest.TestCase):
    def test_incomplete_or_duplicate_secret_files_are_refused(self):
        with TemporaryDirectory() as root:
            directory = Path(root) / "integrations"
            directory.mkdir()
            path = directory / "bunq.env"
            with patch.object(stack, "ROOT", Path(root)):
                self.assertEqual(stack.credentials("bunq", stack.BUNQ), {})
                path.touch(mode=0o600)
                path.write_text("NORDTAL_STEWARD_BUNQ_API_KEY=sandbox_fixture\n")
                with self.assertRaisesRegex(ValueError, "missing NORDTAL_STEWARD_BUNQ_ACCOUNT_ID"):
                    stack.credentials("bunq", stack.BUNQ)
                with path.open("a") as file:
                    file.write("NORDTAL_STEWARD_BUNQ_ACCOUNT_ID=123\n")
                self.assertEqual(set(stack.credentials("bunq", stack.BUNQ)), stack.BUNQ)
                with path.open("a") as file:
                    file.write("NORDTAL_STEWARD_BUNQ_ACCOUNT_ID=456\n")
                with self.assertRaisesRegex(ValueError, "invalid assignment"):
                    stack.credentials("bunq", stack.BUNQ)


if __name__ == "__main__":
    unittest.main()
