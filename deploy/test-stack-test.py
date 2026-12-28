"""Run with python3 deploy/test-stack-test.py."""

from importlib.machinery import SourceFileLoader
from importlib.util import module_from_spec, spec_from_loader
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import MagicMock, patch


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


class TestDockerEnvironment(unittest.TestCase):
    def test_rootless_docker_host_derives_socket_and_skips_default_context(self):
        env = {
            "HOME": "/home/agent",
            "PATH": "/usr/bin",
            "DOCKER_HOST": "unix:///run/user/1001/docker.sock",
            "XDG_RUNTIME_DIR": "/run/user/1001",
            "DOCKER_CONTEXT": "stale",
        }
        completed = MagicMock(stdout="")
        with patch.dict(stack.os.environ, env, clear=True), patch.object(
            stack.subprocess, "run", return_value=completed
        ) as mocked:
            stack.compose("ps")

        args, kwargs = mocked.call_args
        self.assertEqual(args[0][:2], ("docker", "compose"))
        self.assertNotIn("--context", args[0])
        self.assertEqual(kwargs["env"]["DOCKER_HOST"], "unix:///run/user/1001/docker.sock")
        self.assertEqual(kwargs["env"]["XDG_RUNTIME_DIR"], "/run/user/1001")
        self.assertEqual(kwargs["env"]["DOCKER_SOCK"], "/run/user/1001/docker.sock")
        self.assertNotIn("DOCKER_CONTEXT", kwargs["env"])

    def test_unset_docker_host_keeps_default_context_and_fallback_socket(self):
        env = {"HOME": "/home/agent", "PATH": "/usr/bin", "XDG_RUNTIME_DIR": "/run/user/1001"}
        completed = MagicMock(stdout="")
        with patch.dict(stack.os.environ, env, clear=True), patch.object(
            stack.subprocess, "run", return_value=completed
        ) as mocked:
            stack.compose("ps")

        args, kwargs = mocked.call_args
        self.assertEqual(args[0][:4], ("docker", "--context", "default", "compose"))
        self.assertEqual(kwargs["env"]["DOCKER_CONTEXT"], "default")
        self.assertEqual(kwargs["env"]["XDG_RUNTIME_DIR"], "/run/user/1001")
        self.assertNotIn("DOCKER_HOST", kwargs["env"])
        self.assertNotIn("DOCKER_SOCK", kwargs["env"])

    def test_non_unix_docker_host_skips_default_context_without_setting_socket(self):
        env = {"HOME": "/home/agent", "PATH": "/usr/bin", "DOCKER_HOST": "tcp://127.0.0.1:2375"}
        completed = MagicMock(stdout="")
        with patch.dict(stack.os.environ, env, clear=True), patch.object(
            stack.subprocess, "run", return_value=completed
        ) as mocked:
            stack.compose("ps")

        args, kwargs = mocked.call_args
        self.assertEqual(args[0][:2], ("docker", "compose"))
        self.assertEqual(kwargs["env"]["DOCKER_HOST"], "tcp://127.0.0.1:2375")
        self.assertNotIn("DOCKER_CONTEXT", kwargs["env"])
        self.assertNotIn("DOCKER_SOCK", kwargs["env"])

    def test_configure_writes_docker_sock_only_for_unix_docker_host(self):
        with TemporaryDirectory() as root:
            root_path = Path(root)
            config_dir = root_path / "config"
            config_dir.mkdir()
            (root_path / "integrations").mkdir()
            (config_dir / "base.env").write_text("POSTGRES_PASSWORD=secret\n")
            env_file = config_dir / "stack.env"

            with (
                patch.object(stack, "ROOT", root_path),
                patch.object(stack, "CONFIG", config_dir),
                patch.object(stack, "ENV", env_file),
                patch.object(stack, "network", return_value=("100.64.0.1", "worker.tail.ts.net")),
            ):
                with patch.dict(
                    stack.os.environ,
                    {"DOCKER_HOST": "unix:///run/user/1001/docker.sock"},
                    clear=True,
                ):
                    stack.configure()
                self.assertIn("DOCKER_SOCK=/run/user/1001/docker.sock", env_file.read_text().splitlines())

                with patch.dict(stack.os.environ, {}, clear=True):
                    stack.configure()
                self.assertFalse(
                    any(line.startswith("DOCKER_SOCK=") for line in env_file.read_text().splitlines())
                )


if __name__ == "__main__":
    unittest.main()
