#!/usr/bin/env python3
"""Capture and verify real-client trajectories under existing attract/repel fields."""
from __future__ import annotations

import argparse
import importlib.util
import json
import math
import os
from pathlib import Path
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
STAGES = ("entering", "bending", "leaving", "stream", "fade", "expired")
REQUIRED_IMAGES = tuple(f"trajectory_{stage}.png" for stage in STAGES) + (
    "trajectory_zero_force.png", "trajectory_center_below.png")
_spec = importlib.util.spec_from_file_location("trajectory_png", ROOT / "tools/run-fluid-traits-probe.py")
PNG = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(PNG)


def finite(value):
    return isinstance(value, (int, float)) and math.isfinite(value)


def verify_result(out: Path, data: dict):
    if not (data.get("success") is True):
        raise AssertionError(data.get("failure", "No successful probe result"))
    if not (data.get("backend") == "CPU"):
        raise AssertionError("Expected the explicitly selected CPU backend")
    if not (data.get("renderPipeline") == "vanilla"):
        raise AssertionError("Expected the vanilla render pipeline")
    captures = data.get("captures", {})
    for stage in STAGES[:-1]:
        capture = captures.get(stage, {})
        if not (capture.get("visiblePixels", 0) > 0):
            raise AssertionError(f"{stage} has no visible effect")
        if not (capture.get("submittedVertices", 0) > 0):
            raise AssertionError(f"{stage} submitted no geometry")
        if not (capture.get("profilerFrameFailed") is False):
            raise AssertionError(f"{stage} render frame failed")
    for stage in ("entering", "leaving"):
        for name in ("reference", "attract", "repel"):
            lane = captures.get(stage, {}).get("lanes", {}).get(name, {})
            if not (all(finite(lane.get(key)) for key in ("age", "x", "y", "z", "deflectionY"))):
                raise AssertionError(f"Missing finite {stage}/{name} simulation telemetry")
    early = captures["entering"]["lanes"]
    if not (all(abs(lane["deflectionY"]) < 1e-4 for lane in early.values())):
        raise AssertionError("A trajectory bent before entering its bounded field")
    leaving = captures["leaving"]["lanes"]
    if not (abs(leaving["reference"]["deflectionY"]) < 1e-4):
        raise AssertionError("Reference trajectory bent")
    if not (leaving["attract"]["deflectionY"] > .2):
        raise AssertionError("Attraction did not bend toward its center")
    if not (leaving["repel"]["deflectionY"] < -.2):
        raise AssertionError("Repulsion did not bend away from its center")
    if not (all(lane["x"] > 1 for lane in leaving.values())):
        raise AssertionError("A trajectory stopped before crossing the field")
    if not (captures["leaving"].get("submittedRibbons", 0) > 0):
        raise AssertionError("No trajectory trails were actually submitted")
    if not (data.get("continuity", {}).get("pausedStateStable") is True):
        raise AssertionError("Pause changed the trajectory state")
    lifecycle = data.get("lifecycle", {})
    if not (lifecycle.get("coreStatus") == "COMPLETED"):
        raise AssertionError("Core did not complete naturally")
    if not (lifecycle.get("managerActiveCount") == 0):
        raise AssertionError("Manager retained the expired comparison")
    if not (lifecycle.get("managerFailureCount") == 0):
        raise AssertionError("Runtime reported a playback failure")
    expired = captures.get("expired", {})
    if not (expired.get("particleCount") == 0 and expired.get("submittedVertices") == 0):
        raise AssertionError("Expired geometry remained")
    for case in ("zeroForce", "centerBelow"):
        capture = data.get("parameterChecks", {}).get(case, {})
        if not (capture.get("visiblePixels", 0) > 0 and capture.get("submittedVertices", 0) > 0):
            raise AssertionError(f"{case}: no rendered parameter scenario")
        if not (capture.get("profilerFrameFailed") is False):
            raise AssertionError(f"{case}: render frame failed")
        lanes = capture.get("lanes", {})
        for lane in ("reference", "attract", "repel"):
            if not (all(finite(lanes.get(lane, {}).get(key)) for key in ("age", "x", "y", "z", "deflectionY"))):
                raise AssertionError(f"{case}: missing finite lane telemetry for {lane}")
        if not (abs(lanes["reference"]["deflectionY"]) < 1e-4):
            raise AssertionError(f"{case}: reference bent")
        if case == "zeroForce":
            if not (all(abs(lanes[lane]["deflectionY"]) < 1e-4 for lane in lanes)):
                raise AssertionError("zeroForce: strength zero was ignored")
        else:
            if not (lanes["attract"]["deflectionY"] < -.2 and lanes["repel"]["deflectionY"] > .2):
                raise AssertionError("centerBelow: changing center did not reverse the bend")
        life = capture.get("lifecycle", {})
        if not (life.get("coreStatus") == "COMPLETED" and life.get("managerActiveCount") == 0 \
            and life.get("managerFailureCount") == 0):
            raise AssertionError(f"{case}: parameter scenario did not finish naturally")
    for name in REQUIRED_IMAGES:
        path = out / name
        if not (path.is_file() and path.stat().st_size > 500):
            raise AssertionError(f"Missing client capture: {name}")
        width, height, pixels = PNG.parse_png(path)
        if not ((width, height) == (768, 512)):
            raise AssertionError(f"Invalid capture size: {name}")
        visible = PNG.count_visible_pixels(pixels)
        if name == "trajectory_expired.png":
            if not (visible == 0 and expired.get("visiblePixels") == 0):
                raise AssertionError("Expired image was not empty")
        else:
            if not (visible > 0):
                raise AssertionError(f"Empty decoded client capture: {name}")


def run_client(out: Path, property_name: str, required_images: tuple, timeout: int, username: str):
    """Run one isolated real client using the prepared development launch files."""
    out.mkdir(parents=True, exist_ok=True)
    for name in ("result.json", "client.log", *required_images):
        (out / name).unlink(missing_ok=True)
    moddev = ROOT / "runtime/build/moddev"
    required = [moddev / name for name in ("clientRunClasspath.txt", "clientRunVmArgs.txt", "clientRunProgramArgs.txt")]
    if not (all(path.is_file() for path in required)):
        raise AssertionError("Prepare the development client launch artifacts first")
    # P3: checked JDK-21 discovery replaces the machine-specific hardcoded path.
    import importlib.util as _il
    _spec = _il.spec_from_file_location("launcher_common", ROOT / "tools/launcher_common.py")
    _lc = _il.module_from_spec(_spec); _spec.loader.exec_module(_lc)
    java = _lc.find_java_21()
    if not (java.is_file()):
        raise AssertionError("Java 21 is unavailable")
    program_args = required[2].read_text(encoding="utf-8")
    if "--quickPlaySingleplayer" not in program_args:
        program_args += f"\n--quickPlaySingleplayer\nprobe-world\n--username\n{username}\n--width\n640\n--height\n480\n"
    args_file = out / "client-args.txt"
    args_file.write_text(program_args, encoding="utf-8")
    folders = ";".join("vdfrunrender%%" + str(ROOT / part) for part in (
        "runtime/build/classes/java/main", "runtime/build/resources/main",
        "runtime/build/generated/coreClasses", "runtime/build/classes/java/probe"))
    env = os.environ.copy()
    temp = (ROOT / ".tmp").as_posix()
    env["JAVA_TOOL_OPTIONS"] = f"-Djdk.net.unixdomain.tmpdir={temp} -Djava.io.tmpdir={temp}"
    command = [str(java), "@" + str(required[0]), "@" + str(required[1]), "-Xmx1200M",
               "-D" + property_name + "=true",
               "-D" + property_name + ".output=" + out.as_posix(),
               "-Dfml.modFolders=" + folders, "net.neoforged.devlaunch.Main", "@" + str(args_file)]
    client_dir = ROOT / "run-world-probe"
    client_dir.mkdir(exist_ok=True)
    print(f"Starting real-client {property_name}…", flush=True)
    with (out / "client.log").open("w", encoding="utf-8") as log:
        process = subprocess.Popen(command, cwd=client_dir, env=env, stdout=log, stderr=subprocess.STDOUT,
                                   creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        try:
            started = time.monotonic()
            while process.poll() is None:
                if time.monotonic() - started > timeout:
                    raise RuntimeError(f"Client exceeded {timeout}s; inspect {out / 'client.log'}")
                time.sleep(1)
            if not (process.returncode == 0):
                raise AssertionError(f"Client exited {process.returncode}; inspect {out / 'client.log'}")
        finally:
            if process.poll() is None:
                process.terminate()
                process.wait(timeout=15)
    return json.loads((out / "result.json").read_text(encoding="utf-8"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--timeout", type=int, default=180)
    args = parser.parse_args()
    out = ROOT / "runtime/build/reports/trajectory-bending-probe"
    data = run_client(out, "vdfrunrender.trajectoryBendingProbe", REQUIRED_IMAGES, args.timeout, "VfxTrajProbe")
    verify_result(out, data)
    print(f"Trajectory bending probe verified: {out}", flush=True)


if __name__ == "__main__":
    main()
