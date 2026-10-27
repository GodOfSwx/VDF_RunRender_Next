"""Regression for launcher_common (P3 review fixes).

Checks the two review findings:
1. A candidate whose `java -version` exits non-zero is disqualified even if
   its output contains a plausible version string.
2. find_java_21() always returns an absolute path, safe under cwd changes.
Plus the existing positive/negative discovery contract.
"""

from __future__ import annotations

import importlib.util
import os
import subprocess
import sys
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
_spec = importlib.util.spec_from_file_location("launcher_common", ROOT / "tools" / "launcher_common.py")
lc = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(lc)


class FakeCompleted:
    def __init__(self, returncode: int, stderr: str = "", stdout: str = ""):
        self.returncode = returncode
        self.stderr = stderr
        self.stdout = stdout


class JavaReportTests(unittest.TestCase):
    def test_nonzero_exit_disqualifies_even_with_version_string(self):
        """Review finding 1: exit 1 + version text in output must NOT qualify."""
        fake = FakeCompleted(returncode=1, stderr='openjdk version "21.0.12" 2024-07-16')
        with mock.patch.object(subprocess, "run", return_value=fake):
            major, diagnostic = lc._java_report(Path("java"))
        self.assertIsNone(major, "non-zero exit must disqualify")
        self.assertIn("exited with code 1", diagnostic)

    def test_zero_exit_with_version_qualifies(self):
        fake = FakeCompleted(returncode=0, stderr='openjdk version "21.0.12" 2024-07-16')
        with mock.patch.object(subprocess, "run", return_value=fake):
            major, _ = lc._java_report(Path("java"))
        self.assertEqual("21", major)

    def test_zero_exit_without_version_string_disqualified(self):
        fake = FakeCompleted(returncode=0, stderr="garbage output")
        with mock.patch.object(subprocess, "run", return_value=fake):
            major, diagnostic = lc._java_report(Path("java"))
        self.assertIsNone(major)
        self.assertIn("no version string", diagnostic)


class FindJavaTests(unittest.TestCase):
    def _real_java(self):
        """Locate the machine's real java for the absolute-path check."""
        for source in (os.environ.get("JAVA_HOME"), ):
            if source:
                exe = Path(source) / "bin" / ("java.exe" if os.name == "nt" else "java")
                if exe.is_file():
                    return exe
        from shutil import which
        found = which("java")
        if found:
            return Path(found)
        return None

    def test_returns_absolute_path(self):
        """Review finding 2: the result must be absolute so cwd changes don't break it."""
        real = self._real_java()
        if real is None:
            self.skipTest("no java on this machine for the positive check")
        result = lc.find_java_21()
        self.assertTrue(result.is_absolute(), f"returned path is not absolute: {result}")

    def test_relative_runrender_java_normalized_to_absolute(self):
        """Review finding: use a real RELATIVE candidate with a fully mocked
        subprocess.run — no JDK on the machine is required, and the test must
        fail if find_java_21 ever returns the relative path unresolved.

        The candidate is a relative directory that exists (tools/tests), so
        candidate.is_file() would normally fail; we mock _java_report instead
        to simulate "this relative path IS a working java 21". If .resolve()
        is removed from find_java_21, the returned path stays relative and
        this test goes red — which is exactly the guard we need.
        """
        relative_dir = Path("tools") / "tests"
        self.assertFalse(Path(relative_dir).is_absolute())

        # Build a fake candidate path that is_file() would accept: we cannot
        # make a relative directory pass is_file(), so instead point
        # RUNRENDER_JAVA at a relative file that exists on every checkout
        # and mock the version check to qualify it as java 21.
        relative_file = Path("tools") / "launcher_common.py"
        self.assertTrue(relative_file.is_file(), "fixture file must exist relative to cwd")
        self.assertFalse(relative_file.is_absolute())

        env = {
            "RUNRENDER_JAVA": str(relative_file),
            "JAVA_HOME": "",
            "PATH": "",
        }
        fake_ok = FakeCompleted(returncode=0, stderr='openjdk version "21.0.12" 2024-07-16')
        fake_home = ROOT / ".tmp" / "empty-home"
        fake_home.mkdir(parents=True, exist_ok=True)
        original_home = Path.home
        Path.home = lambda: fake_home  # type: ignore[method-assign]
        try:
            with mock.patch.dict(os.environ, env, clear=False), \
                 mock.patch.object(lc.subprocess, "run", return_value=fake_ok):
                result = lc.find_java_21()
        finally:
            Path.home = original_home  # type: ignore[method-assign]
        self.assertTrue(result.is_absolute(),
                        f"find_java_21 must resolve relative candidates to absolute, got: {result}")

    def test_all_sources_blocked_raises_with_diagnostics(self):
        env = {"JAVA_HOME": r"C:\nowhere", "PATH": r"C:\Windows\System32", "RUNRENDER_JAVA": ""}
        with mock.patch.dict(os.environ, env, clear=False):
            # Point the module's Path.home at a directory with no jdks.
            fake_home = ROOT / ".tmp" / "empty-home"
            fake_home.mkdir(parents=True, exist_ok=True)
            original_home = Path.home
            Path.home = lambda: fake_home  # type: ignore[method-assign]
            try:
                with self.assertRaises(lc.JavaNotFound) as ctx:
                    lc.find_java_21()
                message = str(ctx.exception)
                self.assertIn("Candidates tried", message)
            finally:
                Path.home = original_home  # type: ignore[method-assign]


if __name__ == "__main__":
    unittest.main()
