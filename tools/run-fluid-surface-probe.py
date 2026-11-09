#!/usr/bin/env python3
"""Launch and verify the real-client continuous fluid surface render probe."""

from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
import math
import os
from pathlib import Path
import subprocess
import importlib.util as _ilu
_spec=_ilu.spec_from_file_location('launcher_common', __import__('pathlib').Path(__file__).resolve().parents[1]/'tools'/'launcher_common.py')
_lc=_ilu.module_from_spec(_spec);_spec.loader.exec_module(_lc)
import time


REQUIRED_IMAGES = (
    "fluid_surface_early.png",
    "fluid_surface_fall.png",
    "fluid_surface_impact.png",
    "fluid_surface_splash.png",
    "fluid_surface_droplets.png",
    "fluid_surface_fade.png",
    "fluid_surface_expired.png",
)

FLUID_TRAIT_PROBE_SPEC = importlib.util.spec_from_file_location(
    "fluid_traits_probe_for_surface", Path(__file__).resolve().with_name("run-fluid-traits-probe.py")
)
FLUID_TRAIT_PROBE = importlib.util.module_from_spec(FLUID_TRAIT_PROBE_SPEC)
FLUID_TRAIT_PROBE_SPEC.loader.exec_module(FLUID_TRAIT_PROBE)


def verify_asset(root: Path) -> dict:
    asset_path = root / "src/next/resources/assets/vdfrunrender/vdf/audit/liquid_surface_mesh_water.vdf.json"
    asset = json.loads(asset_path.read_text(encoding="utf-8"))
    if not (asset.get("id") == "vdfrunrender:audit/liquid_surface_mesh_water"):
        raise AssertionError()
    components = asset.get("components")
    if not (isinstance(components, list) and len(components) == 1):
        raise AssertionError()
    simulation = components[0]["emission"]["particle_simulation"]
    fluid = simulation["fluid"]
    surface = fluid["surface"]
    if not (simulation["capacity"] <= 128):
        raise AssertionError()
    if not (simulation["simulation_space"] == "WORLD"):
        raise AssertionError()
    if not (fluid["solver"] == "WCSPH"):
        raise AssertionError()
    if not (8 <= surface["resolution"] <= 32):
        raise AssertionError()
    if not (0.001 <= surface["iso_level"] <= 20):
        raise AssertionError()
    if not (128 <= surface["max_triangles"] <= 16384):
        raise AssertionError()
    if not (simulation["size_over_life"]["keys"]):
        raise AssertionError()
    minimum_size = min(float(key["value"]) for key in simulation["size_over_life"]["keys"])
    radius = float(asset["geometries"][0]["radius"])
    if not (minimum_size * radius >= float(fluid["smoothing_radius"])):
        raise AssertionError("Fluid carrier collision radius must contain the mesh support")
    return asset


def verify_result(out_dir: Path, data: dict) -> None:
    if not (data.get("success") is True):
        raise AssertionError(data.get("failure", "Probe did not report success"))
    if not (data.get("backend") == "CPU"):
        raise AssertionError("Probe must select and report the deterministic CPU backend")
    if not (data.get("renderPipeline") == "vanilla_position_color"):
        raise AssertionError("Surface must use the vanilla position/color render type")
    settings = data.get("surfaceSettings")
    if not (isinstance(settings, dict)):
        raise AssertionError("Missing surface settings telemetry")
    if not (8 <= settings.get("resolution", 0) <= 32):
        raise AssertionError()
    if not (128 <= settings.get("triangleBudget", 0) <= 16384):
        raise AssertionError()
    schedule = data.get("captureScheduleSeconds")
    if not (isinstance(schedule, dict)):
        raise AssertionError("Missing authored capture schedule")
    for stage, target_seconds in (("early", 0.20), ("fall", 0.50), ("splash", 0.90),
                                  ("droplets", 1.30), ("fade", 2.00), ("expiry", 2.60)):
        if not (math.isclose(schedule.get(stage, math.nan), target_seconds, abs_tol=1e-9)):
            raise AssertionError(f"{stage} capture schedule changed")
    camera = data.get("camera")
    if not (isinstance(camera, dict) and len(camera.get("eye", ())) == 3 \
        and len(camera.get("target", ())) == 3):
        raise AssertionError("Missing fixed camera telemetry")
    eye, target = camera["eye"], camera["target"]
    if not (all(isinstance(value, (int, float)) and math.isfinite(value) for value in (*eye, *target))):
        raise AssertionError()
    if not (all(math.isclose(eye[i] - target[i], offset, abs_tol=1e-5)
               for i, offset in enumerate((-6.5, 3.7, 5.0)))):
        raise AssertionError("Captures did not use the fixed camera offset")

    captures = data.get("captures")
    if not (isinstance(captures, dict)):
        raise AssertionError("Missing mesh capture telemetry")
    for stage in ("early", "fall", "impact", "splash", "droplets", "fade"):
        stage_data = captures.get(stage)
        if not (isinstance(stage_data, dict)):
            raise AssertionError(f"Missing {stage} capture telemetry")
        if not (stage_data.get("particleCount", 0) > 0):
            raise AssertionError(f"{stage} has no simulated particles")
        if not (stage_data.get("vertexCount", 0) > 0):
            raise AssertionError(f"{stage} has no continuous mesh")
        if not (stage_data.get("submittedVertices") == stage_data.get("vertexCount")):
            raise AssertionError(f"{stage} profiler did not confirm submission of the generated mesh vertices")
        if not (stage_data.get("profilerFrameFailed") is False):
            raise AssertionError(f"{stage} render profiler marked the frame failed")
        if not (stage_data.get("triangleCount", 0) == stage_data["vertexCount"] // 3):
            raise AssertionError()
        if not (stage_data.get("truncated") is False):
            raise AssertionError(f"{stage} exhausted the mesh triangle budget")
        bounds = stage_data.get("bounds")
        if not (isinstance(bounds, dict) and bounds.get("empty") is False):
            raise AssertionError(f"{stage} has empty surface bounds")
        for axis in "XYZ":
            span = bounds.get("span" + axis)
            if not (isinstance(span, (int, float)) and math.isfinite(span) and span > 0):
                raise AssertionError(f"{stage} has invalid {axis} extent")

    # Before contact the mesh should read as one sphere. After contact it should
    # produce measurable upward-moving carriers and visible separate droplet islands.
    for stage in ("early", "fall"):
        coherent = captures[stage]
        share = coherent.get("largestConnectedShare")
        if not (isinstance(share, (int, float)) and math.isfinite(share) and share >= 0.90):
            raise AssertionError(f"Pre-impact {stage} mesh broke up before it hit the floor")
    splash = captures["splash"]
    if not (splash.get("airborneParticleCount", 0) > 8):
        raise AssertionError("Splash has too few airborne particles")
    if not (splash.get("upwardAirborneParticleCount", 0) > 8):
        raise AssertionError("Splash has no meaningful upward motion")
    if not (splash["upwardAirborneParticleCount"] <= splash["airborneParticleCount"] <= splash["particleCount"]):
        raise AssertionError()
    droplets = captures["droplets"]
    if not (droplets.get("connectedComponents", 0) >= 3):
        raise AssertionError("Droplet capture has fewer than three disconnected mesh islands")
    broken_stages = (splash, droplets)
    if not (any(stage.get("connectedComponents", 0) >= 3
               and isinstance(stage.get("largestConnectedShare"), (int, float))
               and stage["largestConnectedShare"] <= 0.85 for stage in broken_stages)):
        raise AssertionError("Neither splash nor droplets formed a meaningfully disconnected surface mesh")
    if not (droplets.get("visiblePixels", 0) > 0):
        raise AssertionError("Droplet islands are not visible in the client capture")
    early_alpha = captures["early"].get("alpha")
    fade_alpha = captures["fade"].get("alpha")
    if not (isinstance(early_alpha, (int, float)) and isinstance(fade_alpha, (int, float)) \
        and 0 <= fade_alpha < early_alpha):
        raise AssertionError("The later liquid capture did not fade relative to the initial sphere")
    expired = captures.get("expired")
    if not (isinstance(expired, dict)):
        raise AssertionError("Missing expired capture telemetry")
    if not (expired.get("particleCount") == 0):
        raise AssertionError()
    if not (expired.get("vertexCount") == 0):
        raise AssertionError()
    if not (expired.get("submittedVertices") == 0):
        raise AssertionError()
    if not (expired.get("triangleCount") == 0):
        raise AssertionError()
    if not (expired.get("bounds", {}).get("empty") is True):
        raise AssertionError()
    lifecycle = data.get("lifecycle")
    if not (isinstance(lifecycle, dict)):
        raise AssertionError("Missing manager/Core lifecycle telemetry")
    if not (lifecycle.get("coreStatus") == "COMPLETED"):
        raise AssertionError("Effect did not complete naturally")
    if not (lifecycle.get("isFinished") is True):
        raise AssertionError("Effect did not finish naturally")
    if not (lifecycle.get("particleCount") == 0):
        raise AssertionError()
    if not (lifecycle.get("managerActiveCount") == 0):
        raise AssertionError()
    if not (lifecycle.get("managerFailureCount") == 0):
        raise AssertionError(lifecycle.get("managerLastFailure"))
    if not (data.get("naturalDrainTicks", 0) < 400):
        raise AssertionError("Natural completion drain exhausted its safety limit")

    continuity = data.get("continuity")
    if not (isinstance(continuity, dict) and continuity.get("pausedStateStable") is True):
        raise AssertionError()
    if not (continuity.get("interpolatedShapeChanges") is True):
        raise AssertionError("Subtick interpolation produced no changing mesh")
    clearance = data.get("collisionClearance")
    if not (isinstance(clearance, dict)):
        raise AssertionError("Missing mesh-to-ground contact check")
    if not (isinstance(clearance.get("samples"), int) and clearance["samples"] > 0):
        raise AssertionError()
    floor_y, mesh_y = clearance.get("groundY"), clearance.get("minMeshYAtImpact")
    if not (isinstance(floor_y, (int, float)) and math.isfinite(floor_y)):
        raise AssertionError()
    if not (isinstance(mesh_y, (int, float)) and math.isfinite(mesh_y)):
        raise AssertionError()
    if not (math.isclose(target[1], floor_y + 1.0, abs_tol=1e-5)):
        raise AssertionError("Camera target moved away from the fixed ground-relative aim point")
    expected_airborne_y = floor_y + settings["carrierRadius"] + 0.1
    if not (math.isclose(splash.get("airborneThresholdY", math.nan), expected_airborne_y, abs_tol=1e-5)):
        raise AssertionError("Airborne particle count does not use the grounded carrier radius threshold")
    measured_clearance = mesh_y - floor_y
    claimed_clearance = clearance.get("minClearance")
    if not (isinstance(claimed_clearance, (int, float)) and math.isfinite(claimed_clearance)):
        raise AssertionError()
    if not (math.isclose(claimed_clearance, measured_clearance, abs_tol=1e-5)):
        raise AssertionError("Reported ground clearance does not match world mesh bounds")
    if not (measured_clearance >= -1e-4):
        raise AssertionError(f"Rendered liquid surface penetrated floor by {-measured_clearance:.6f} blocks")
    if not (clearance.get("penetrated") is False):
        raise AssertionError("Rendered liquid surface passed through the test floor")

    hashes = {}
    for name in REQUIRED_IMAGES:
        path = out_dir / name
        if not (path.is_file() and path.stat().st_size > 500):
            raise AssertionError(f"Missing or empty client capture {name}")
        image = path.read_bytes()
        if not (image[:8] == b"\x89PNG\r\n\x1a\n"):
            raise AssertionError(f"Invalid PNG capture {name}")
        if not (image[12:16] == b"IHDR" and int.from_bytes(image[16:20], "big") == 768 \
            and int.from_bytes(image[20:24], "big") == 512):
            raise AssertionError(f"Unexpected capture size for {name}")
        width, height, pixels = FLUID_TRAIT_PROBE.parse_png(path)
        if not ((width, height) == (768, 512)):
            raise AssertionError()
        decoded_visible = FLUID_TRAIT_PROBE.count_visible_pixels(pixels)
        digest = hashlib.sha256(image).hexdigest()
        hashes[name] = digest
        if "expired" in name:
            if not (expired.get("visiblePixels") == 0 and decoded_visible == 0):
                raise AssertionError()
        else:
            if not (stage_data_visible(captures, name) > 0 and decoded_visible > 0):
                raise AssertionError(f"Client capture {name} has no visible mesh")
    if not (len(set(hashes[name] for name in REQUIRED_IMAGES[:-1])) > 1):
        raise AssertionError("Active fluid frames did not deform")


def stage_data_visible(captures: dict, filename: str) -> int:
    stage = filename.removeprefix("fluid_surface_").removesuffix(".png")
    value = captures.get(stage, {}).get("visiblePixels")
    if not (isinstance(value, int) and value > 0):
        raise AssertionError(f"Missing visible pixel count for {stage}")
    return value


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", default="runtime/build/reports/fluid-surface-probe")
    parser.add_argument("--timeout", type=int, default=180)
    args = parser.parse_args()

    root = Path(__file__).resolve().parents[1]
    verify_asset(root)
    out_dir = (root / args.output).resolve()
    expected_dir = (root / "runtime/build/reports/fluid-surface-probe").resolve()
    if out_dir != expected_dir:
        parser.error("--output must use runtime/build/reports/fluid-surface-probe")
    out_dir.mkdir(parents=True, exist_ok=True)
    for filename in ("result.json", "client.log", "fluid_surface_spread.png", *REQUIRED_IMAGES):
        (out_dir / filename).unlink(missing_ok=True)

    moddev = root / "runtime/build/moddev"
    java = _lc.find_java_21()  # P3: checked JDK-21 discovery
    required = ("clientRunClasspath.txt", "clientRunVmArgs.txt", "clientRunProgramArgs.txt")
    missing = [name for name in required if not (moddev / name).is_file()]
    if missing:
        raise RuntimeError("Missing prepared client launch artifacts: " + ", ".join(missing)
                           + ". Run the project preparation/build tasks first.")

    client_args = (moddev / "clientRunProgramArgs.txt").read_text(encoding="utf-8")
    if "--quickPlaySingleplayer" not in client_args:
        client_args += "\n--quickPlaySingleplayer\nprobe-world\n--username\nVfxSurfaceProbe\n--width\n640\n--height\n480\n"
    args_file = out_dir / "client-args.txt"
    args_file.write_text(client_args, encoding="utf-8")
    client_dir = root / "run-world-probe"
    client_dir.mkdir(exist_ok=True)
    folders = ";".join("vdfrunrender%%" + str(root / part) for part in (
        "runtime/build/classes/java/main",
        "runtime/build/resources/main",
        "runtime/build/generated/coreClasses",
        "runtime/build/classes/java/probe",
    ))
    env = os.environ.copy()
    temp = str(root / ".tmp").replace("\\", "/")
    env["JAVA_TOOL_OPTIONS"] = f"-Djdk.net.unixdomain.tmpdir={temp} -Djava.io.tmpdir={temp}"
    command = [
        str(java),
        "@" + str(moddev / "clientRunClasspath.txt"),
        "@" + str(moddev / "clientRunVmArgs.txt"),
        "-Xmx1200M",
        "-Dvdfrunrender.fluidSurfaceProbe=true",
        f"-Dvdfrunrender.fluidSurfaceProbe.output={str(out_dir).replace(chr(92), '/')}",
        "-Dvdfrunrender.fluidSurfaceProbe.seed=831742",
        "-Dfml.modFolders=" + folders,
        "net.neoforged.devlaunch.Main",
        "@" + str(args_file),
    ]

    print("Starting Minecraft fluid surface mesh probe…", flush=True)
    with (out_dir / "client.log").open("w", encoding="utf-8") as log:
        process = subprocess.Popen(command, cwd=client_dir, env=env, stdout=log, stderr=subprocess.STDOUT,
                                   creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        try:
            start = time.monotonic()
            while process.poll() is None:
                if time.monotonic() - start > args.timeout:
                    process.terminate()
                    raise RuntimeError(f"Fluid surface client probe timed out after {args.timeout}s")
                time.sleep(1)
            if process.returncode != 0:
                raise RuntimeError(f"Minecraft client exited with status {process.returncode}; inspect {out_dir / 'client.log'}")
        finally:
            if process.poll() is None:
                process.terminate()
    result_path = out_dir / "result.json"
    if not result_path.is_file():
        raise RuntimeError(f"Probe produced no result file; inspect {out_dir / 'client.log'}")
    verify_result(out_dir, json.loads(result_path.read_text(encoding="utf-8")))
    print(f"Fluid surface mesh probe verified: {out_dir}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

