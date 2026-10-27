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
    assert data.get("success") is True, data.get("failure", "No successful probe result")
    assert data.get("backend") == "CPU", "Expected the explicitly selected CPU backend"
    assert data.get("renderPipeline") == "vanilla", "Expected the vanilla render pipeline"
    captures = data.get("captures", {})
    for stage in STAGES[:-1]:
        capture = captures.get(stage, {})
        assert capture.get("visiblePixels", 0) > 0, f"{stage} has no visible effect"
        assert capture.get("submittedVertices", 0) > 0, f"{stage} submitted no geometry"
        assert capture.get("profilerFrameFailed") is False, f"{stage} render frame failed"
    for stage in ("entering", "leaving"):
        for name in ("reference", "attract", "repel"):
            lane = captures.get(stage, {}).get("lanes", {}).get(name, {})
            assert all(finite(lane.get(key)) for key in ("age", "x", "y", "z", "deflectionY")), (
                f"Missing finite {stage}/{name} simulation telemetry"
            )
    early = captures["entering"]["lanes"]
    assert all(abs(lane["deflectionY"]) < 1e-4 for lane in early.values()), (
        "A trajectory bent before entering its bounded field"
    )
    leaving = captures["leaving"]["lanes"]
    assert abs(leaving["reference"]["deflectionY"]) < 1e-4, "Reference trajectory bent"
    assert leaving["attract"]["deflectionY"] > .2, "Attraction did not bend toward its center"
    assert leaving["repel"]["deflectionY"] < -.2, "Repulsion did not bend away from its center"
    assert all(lane["x"] > 1 for lane in leaving.values()), "A trajectory stopped before crossing the field"
    assert captures["leaving"].get("submittedRibbons", 0) > 0, "No trajectory trails were actually submitted"
    assert data.get("continuity", {}).get("pausedStateStable") is True, "Pause changed the trajectory state"
    lifecycle = data.get("lifecycle", {})
    assert lifecycle.get("coreStatus") == "COMPLETED", "Core did not complete naturally"
    assert lifecycle.get("managerActiveCount") == 0, "Manager retained the expired comparison"
    assert lifecycle.get("managerFailureCount") == 0, "Runtime reported a playback failure"
    expired = captures.get("expired", {})
    assert expired.get("particleCount") == 0 and expired.get("submittedVertices") == 0, "Expired geometry remained"
    for case in ("zeroForce", "centerBelow"):
        capture = data.get("parameterChecks", {}).get(case, {})
        assert capture.get("visiblePixels", 0) > 0 and capture.get("submittedVertices", 0) > 0, (
            f"{case}: no rendered parameter scenario"
        )
        assert capture.get("profilerFrameFailed") is False, f"{case}: render frame failed"
        lanes = capture.get("lanes", {})
        for lane in ("reference", "attract", "repel"):
            assert all(finite(lanes.get(lane, {}).get(key)) for key in ("age", "x", "y", "z", "deflectionY")), (
                f"{case}: missing finite lane telemetry for {lane}"
            )
        assert abs(lanes["reference"]["deflectionY"]) < 1e-4, f"{case}: reference bent"
        if case == "zeroForce":
            assert all(abs(lanes[lane]["deflectionY"]) < 1e-4 for lane in lanes), (
                "zeroForce: strength zero was ignored"
            )
        else:
            assert lanes["attract"]["deflectionY"] < -.2 and lanes["repel"]["deflectionY"] > .2, (
                "centerBelow: changing center did not reverse the bend"
            )
        life = capture.get("lifecycle", {})
        assert life.get("coreStatus") == "COMPLETED" and life.get("managerActiveCount") == 0 \
            and life.get("managerFailureCount") == 0, f"{case}: parameter scenario did not finish naturally"
    for name in REQUIRED_IMAGES:
        path = out / name
        assert path.is_file() and path.stat().st_size > 500, f"Missing client capture: {name}"
        width, height, pixels = PNG.parse_png(path)
        assert (width, height) == (768, 512), f"Invalid capture size: {name}"
        visible = PNG.count_visible_pixels(pixels)
        if name == "trajectory_expired.png":
            assert visible == 0 and expired.get("visiblePixels") == 0, "Expired image was not empty"
        else:
            assert visible > 0, f"Empty decoded client capture: {name}"


def run_client(out: Path, property_name: str, required_images: tuple, timeout: int, username: str):
    """Run one isolated real client using the prepared development launch files."""
    out.mkdir(parents=True, exist_ok=True)
    for name in ("result.json", "client.log", *required_images):
        (out / name).unlink(missing_ok=True)
    moddev = ROOT / "runtime/build/moddev"
    required = [moddev / name for name in ("clientRunClasspath.txt", "clientRunVmArgs.txt", "clientRunProgramArgs.txt")]
    assert all(path.is_file() for path in required), "Prepare the development client launch artifacts first"
    # P3: checked JDK-21 discovery replaces the machine-specific hardcoded path.
    import importlib.util as _il
    _spec = _il.spec_from_file_location("launcher_common", ROOT / "tools/launcher_common.py")
    _lc = _il.module_from_spec(_spec); _spec.loader.exec_module(_lc)
    java = _lc.find_java_21()
    assert java.is_file(), "Java 21 is unavailable"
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
            assert process.returncode == 0, f"Client exited {process.returncode}; inspect {out / 'client.log'}"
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
