"""Shared probe-launcher helpers (P3, ARCHITECTURE_DEBT_REPAIR_PLAN).

Java discovery replaces per-machine hardcoded JDK paths: every probe finds a
JDK 21 through the same ordered, checked sequence —

1. $RUNRENDER_JAVA (a path to a java executable)
2. $JAVA_HOME
3. $PATH lookup of `java`
4. Gradle-managed JDKs under ~/.gradle/jdks

Each candidate is executed with `-version` and must report exactly major 21;
otherwise the search continues and the failure message names every candidate
tried and its version (or error). Timeout/process/output handling is explicit.
"""

from __future__ import annotations

import os
import shutil
import subprocess
from pathlib import Path


class JavaNotFound(RuntimeError):
    """Raised when no checked JDK 21 is available; message lists every candidate tried."""


def _java_report(executable: Path) -> tuple[str | None, str]:
    """Runs `java -version`; returns (major-version-string-or-None, diagnostic).

    P3 review fixes: a non-zero exit code disqualifies the candidate even if
    the output happens to contain a version string, and the returned path is
    always absolute so launchers that change cwd stay correct.
    """
    try:
        completed = subprocess.run(
            [str(executable), "-version"],
            capture_output=True, text=True, timeout=30,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )
    except (OSError, subprocess.TimeoutExpired) as error:
        return None, f"{executable}: {error}"
    if completed.returncode != 0:
        return None, f"{executable}: java -version exited with code {completed.returncode}"
    output = (completed.stderr or "") + (completed.stdout or "")
    # OpenJDK format: openjdk version "21.0.x" ...
    for line in output.splitlines():
        if "version" in line and '"' in line:
            version = line.split('"')[1] if '"' in line else ""
            major = version.split(".")[0].split("-")[0]
            return major, f"{executable}: version {version}"
    return None, f"{executable}: no version string in output: {output.strip()[:120]}"


def find_java_21() -> Path:
    """Returns a checked JDK 21 executable path (always absolute), or raises JavaNotFound."""
    candidates: list[Path] = []

    override = os.environ.get("RUNRENDER_JAVA")
    if override:
        candidates.append(Path(override))

    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        candidates.append(Path(java_home) / "bin" / ("java.exe" if os.name == "nt" else "java"))

    on_path = shutil.which("java")
    if on_path:
        candidates.append(Path(on_path))

    gradle_jdks = Path.home() / ".gradle" / "jdks"
    if gradle_jdks.is_dir():
        for jdk in sorted(gradle_jdks.iterdir()):
            exe = jdk / "bin" / ("java.exe" if os.name == "nt" else "java")
            if exe.is_file():
                candidates.append(exe)

    tried: list[str] = []
    for candidate in candidates:
        if not candidate.is_file():
            tried.append(f"{candidate}: not a file")
            continue
        major, diagnostic = _java_report(candidate)
        if major == "21":
            # Always absolute: launchers may subprocess.run(cwd=...) without
            # inheriting our working directory for path resolution.
            return candidate.resolve()
        tried.append(diagnostic + ("" if major else ""))

    raise JavaNotFound(
        "No checked JDK 21 found. Candidates tried:\n  " + "\n  ".join(tried)
        if tried else "No Java candidates found (set JAVA_HOME or RUNRENDER_JAVA)."
    )
