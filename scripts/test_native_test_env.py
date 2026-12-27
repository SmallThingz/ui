# SPDX-License-Identifier: Apache-2.0
"""Pure environment-plan tests: no Qt process, DBus daemon or compositor."""
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from native_test_env import build_launch, main


class NativeTestEnvTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="q-")
        self.root = Path(self.temp.name) / "fixture"
        self.root.mkdir(mode=0o700)
        self.args = ["/inputs/fixture", "argument with spaces", "--flag", "$HOME"]

    def tearDown(self):
        self.temp.cleanup()

    def test_exact_clean_environment_and_argv(self):
        stale = {name: "host" for name in (
            "HOME", "TMPDIR", "XDG_RUNTIME_DIR", "XDG_CONFIG_DIRS", "XDG_DATA_DIRS",
            "DISPLAY", "WAYLAND_DISPLAY", "DBUS_SESSION_BUS_ADDRESS",
            "DBUS_SYSTEM_BUS_ADDRESS", "QT_QPA_PLATFORMTHEME", "GTK_THEME",
            "QT_PLUGIN_PATH", "LD_LIBRARY_PATH", "LD_PRELOAD", "PULSE_SERVER",
            "SSH_AUTH_SOCK", "MYTED_CRASH_FIXTURE", "MYTERM_PRIVATE_TEST_BUS")}
        with patch.dict(os.environ, stale):
            argv, env = build_launch(self.root, self.args, scale="1.25",
                                     flags=["MYTED_SMOKE"])
        self.assertEqual(argv, self.args)
        self.assertEqual(env, {
            "PATH": "/usr/bin:/bin", "LC_ALL": "C.UTF-8", "TZ": "UTC",
            "HOME": str(self.root/"home"), "TMPDIR": str(self.root/"tmp"),
            "XDG_RUNTIME_DIR": str(self.root/"runtime"),
            "XDG_CONFIG_HOME": str(self.root/"config"),
            "XDG_CACHE_HOME": str(self.root/"cache"),
            "XDG_DATA_HOME": str(self.root/"data"),
            "XDG_STATE_HOME": str(self.root/"state"),
            "QT_QPA_PLATFORM": "offscreen", "QT_SCALE_FACTOR": "1.25",
            "DBUS_SESSION_BUS_ADDRESS": "unix:path="+str(self.root/"runtime/no-session-bus"),
            "DBUS_SYSTEM_BUS_ADDRESS": "unix:path="+str(self.root/"runtime/no-system-bus"),
            "MYTED_SMOKE": "1"})
        old = os.stat(self.root/"state")
        self.assertEqual(build_launch(self.root, self.args, scale="1.25",
                                     flags=["MYTED_SMOKE"]), (argv, env))
        self.assertEqual(os.stat(self.root/"state").st_ino, old.st_ino)
        self.assertEqual(os.stat(self.root/"state").st_mtime_ns, old.st_mtime_ns)

    def test_private_bus_profile(self):
        argv, env = build_launch(self.root, self.args, profile="term-private-bus")
        self.assertEqual(argv, ["/usr/bin/dbus-run-session", "--", *self.args])
        self.assertEqual(env["MYTERM_PRIVATE_TEST_BUS"], "1")
        self.assertIn("no-system-bus", env["DBUS_SYSTEM_BUS_ADDRESS"])

    def test_invalid_root_mode_symlink_and_child(self):
        self.root.chmod(0o755)
        with self.assertRaises(ValueError):
            build_launch(self.root, self.args)
        self.root.chmod(0o700)
        alias = self.root.parent/"alias"
        alias.symlink_to(self.root, target_is_directory=True)
        with self.assertRaises(ValueError):
            build_launch(alias, self.args)
        (self.root/"home").symlink_to(self.root.parent, target_is_directory=True)
        with self.assertRaises(ValueError):
            build_launch(self.root, self.args)
        self.assertFalse((self.root/"runtime").exists())
        (self.root/"home").unlink()
        (self.root/"home").mkdir(mode=0o700)
        (self.root/"home").chmod(0o755)
        with self.assertRaises(ValueError):
            build_launch(self.root, self.args)

    def test_reject_dbus_address_delimiters_and_non_ascii_root(self):
        for name in ("a;b", "a,b", "a%b", "a=b", "a b", "aé", "a\nb"):
            with self.subTest(name=name):
                unsafe = self.root.parent / name
                unsafe.mkdir(mode=0o700)
                with self.assertRaises(ValueError):
                    build_launch(unsafe, self.args)
                self.assertEqual(list(unsafe.iterdir()), [])
        # Refuse overlong Unix-socket paths before creating directories.
        long_root = self.root.parent / ("a" * 110)
        long_root.mkdir(mode=0o700)
        with self.assertRaises(ValueError):
            build_launch(long_root, self.args)
        self.assertEqual(list(long_root.iterdir()), [])

    def test_reject_isolation_overrides_invalid_argv_and_flags(self):
        for flags in (["HOME"], ["QT_QPA_PLATFORM"], ["LD_PRELOAD"],
                      ["MYTED_UNKNOWN"], ["MYTERM_PRIVATE_TEST_BUS"],
                      ["MYTED_SMOKE", "MYTED_SMOKE"]):
            with self.subTest(flags=flags), self.assertRaises(ValueError):
                build_launch(self.root, self.args, flags=flags)
        for argv in ([], ["fixture"], ["/inputs/fixture", "\0"], [5]):
            with self.subTest(argv=argv), self.assertRaises(ValueError):
                build_launch(self.root, argv)
        with self.assertRaises(ValueError):
            build_launch(self.root, self.args, profile="wayland")
        with self.assertRaises(ValueError):
            build_launch(self.root, self.args, scale="999")
        with self.assertRaises(ValueError):
            build_launch(self.root, self.args, profile="term-private-bus", flags=["MYTED_SMOKE"])

    def test_output_and_absent_socket_contract(self):
        with self.assertRaises(ValueError):
            build_launch(self.root, self.args, screenshot=self.root.parent/"outside")
        screenshot = self.root/"dialog.png"
        _, env = build_launch(self.root, self.args, screenshot=screenshot)
        self.assertEqual(env["MYTED_DIALOG_SCREENSHOT"], str(screenshot))
        screenshot.write_bytes(b"old")
        with self.assertRaises(ValueError):
            build_launch(self.root, self.args, screenshot=screenshot)
        (self.root/"runtime/no-session-bus").symlink_to(self.root/"missing")
        with self.assertRaises(ValueError):
            build_launch(self.root, self.args)

    def test_cli_uses_exact_env_without_executing(self):
        args = ["native_test_env.py", "--root", str(self.root), "--scale", "2",
                "--flag", "MYTED_SMOKE", "--", *self.args]
        with patch("sys.argv", args), patch("os.execve") as execute:
            main()
        expected_argv, expected_env = build_launch(self.root, self.args, scale="2",
                                                   flags=["MYTED_SMOKE"])
        execute.assert_called_once_with(expected_argv[0], expected_argv, expected_env)

    def test_restrictive_umask_does_not_change_mode(self):
        old = os.umask(0o777)
        try:
            build_launch(self.root, self.args)
        finally:
            os.umask(old)
        for child in self.root.iterdir():
            self.assertEqual(child.stat().st_mode & 0o777, 0o700)


if __name__ == "__main__":
    unittest.main()
