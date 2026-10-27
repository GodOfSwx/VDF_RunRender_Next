#!/usr/bin/env python3
"""Launch and verify three real-client fluid_drop performance sessions."""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import subprocess
import importlib.util as _ilu
_spec=_ilu.spec_from_file_location('launcher_common', __import__('pathlib').Path(__file__).resolve().parents[1]/'tools'/'launcher_common.py')
_lc=_ilu.module_from_spec(_spec);_spec.loader.exec_module(_lc)
import sys
import time
from datetime import datetime, timezone
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
REPORT_ROOT = ROOT / "runtime/build/reports/fluid-drop-performance"
MODDEV = ROOT / "runtime/build/moddev"
ASSET_REL = Path("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/fluid_drop.vdf.json")
CPU_BACKEND_CLASS_REL = Path("dev/archetype/vfx/core/compute/CpuFallbackComputeBackend.class")
BANDS = ("early_0_25_to_2", "middle_2_to_6", "late_6_to_9_5")
MIN_FRAMES = 1_000
MIN_TICKS = 500
MIN_FRAME_SAMPLES_PER_BAND = 50
MIN_TICK_SAMPLES_PER_BAND = 20
MIN_GPU_SAMPLES_PER_BAND = 50
REFERENCE_MIN_AGE = 0.25
REFERENCE_MAX_AGE = 9.5
REFERENCE_MAX_AGE_GAP = 0.25
REFERENCE_MAX_BYTES = 8 * 1024 * 1024
REFERENCE_MAX_ROWS = 16_384
FIXTURE_HEIGHT_ABOVE_FLOOR = 600
FIXTURE_ENVIRONMENT = {
    "dayTime": 6_000,
    "daylightCycle": False,
    "weatherCycle": False,
    "raining": False,
    "thundering": False,
}
REFERENCE_ROW_SCHEMA = ["lifecycleIndex", "effectAge", "eyeX", "eyeY", "eyeZ", "yaw", "pitch"]
REPORT_PATH_SCHEMA = ["effectAge", "ageBandIndex", "performanceSample", "eyeX", "eyeY", "eyeZ", "yaw", "pitch"]


class InvalidRun(RuntimeError):
    pass


def _finite(value: Any) -> bool:
    return isinstance(value, (int, float)) and math.isfinite(value)


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def hash_class_directory(root: Path) -> str:
    """Hash the names and bytes of compiled Core classes deterministically."""
    if not root.is_dir():
        raise InvalidRun(f"Core class directory does not exist: {root}")
    files = sorted(root.rglob("*.class"), key=lambda path: path.relative_to(root).as_posix())
    if not files:
        raise InvalidRun(f"Core class directory contains no .class files: {root}")
    digest = hashlib.sha256()
    for path in files:
        relative = path.relative_to(root).as_posix().encode("utf-8")
        digest.update(len(relative).to_bytes(4, "big"))
        digest.update(relative)
        with path.open("rb") as stream:
            for block in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(block)
    return digest.hexdigest()


def hash_core_class_file(root: Path, relative: Path = CPU_BACKEND_CLASS_REL) -> str:
    path = root / relative
    if not path.is_file():
        raise InvalidRun(f"Selected Core class file is missing: {path}")
    return _sha256(path)


def _preflight_world(preflight_path: Path, world_level_sha256: str) -> dict[str, Any]:
    try:
        preflight = json.loads(preflight_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise InvalidRun(f"Could not read runtime world preflight {preflight_path}: {exc}") from exc
    dimension = preflight.get("worldDimension")
    spawn = preflight.get("worldSpawn")
    floor = preflight.get("floorY")
    height_above_floor = preflight.get("placementHeightAboveFloor")
    origin = preflight.get("placementOrigin")
    fixture_environment = preflight.get("fixtureEnvironment")
    if not isinstance(dimension, str) or not dimension:
        raise InvalidRun("Runtime preflight has no world dimension")
    if not isinstance(spawn, list) or len(spawn) != 3 or not all(isinstance(value, int) for value in spawn):
        raise InvalidRun("Runtime preflight has no valid shared world spawn")
    if not isinstance(floor, int) or height_above_floor != FIXTURE_HEIGHT_ABOVE_FLOOR:
        raise InvalidRun("Runtime preflight has no valid floor-relative fixture placement")
    if not isinstance(origin, list) or len(origin) != 3 or not all(_finite(value) for value in origin):
        raise InvalidRun("Runtime preflight has no valid fixed placement origin")
    if abs(origin[0] - (spawn[0] + 0.5)) > 1e-9 or abs(origin[2] - (spawn[2] + 0.5)) > 1e-9 \
            or abs(origin[1] - (floor + height_above_floor)) > 1e-9:
        raise InvalidRun("Runtime fixture origin does not match its shared-spawn floor-relative placement")
    _validate_fixture_environment(fixture_environment, "Runtime preflight")
    return {
        "levelDatSha256": world_level_sha256,
        "dimension": dimension,
        "sharedSpawn": spawn,
        "floorY": floor,
        "placementHeightAboveFloor": height_above_floor,
        "placementOrigin": origin,
        "fixtureEnvironment": fixture_environment,
    }


def _validate_fixture_environment(value: Any, label: str) -> None:
    if not isinstance(value, dict):
        raise InvalidRun(f"{label} has no actual fixed fixture environment metadata")
    for field, expected in FIXTURE_ENVIRONMENT.items():
        if value.get(field) != expected or type(value.get(field)) is not type(expected):
            raise InvalidRun(f"{label} fixture environment {field}={value.get(field)!r}; expected {expected!r}")


def _camera_rows_for_reference(path_data: Any) -> list[list[float | int]]:
    if not isinstance(path_data, dict) or path_data.get("rowSchema") != REPORT_PATH_SCHEMA:
        raise InvalidRun("Cannot export a reference from an unknown camera-path report schema")
    rows = path_data.get("rows")
    if not isinstance(rows, list) or not rows:
        raise InvalidRun("Cannot export a reference without active camera-path rows")

    lifecycles: list[list[list[float | int]]] = [[]]
    previous_age: float | None = None
    for row in rows:
        if not isinstance(row, list) or len(row) != 8 or not all(_finite(value) for value in row[:1] + row[3:]):
            raise InvalidRun("Cannot export a reference from malformed camera-path data")
        age = float(row[0])
        if previous_age is not None and age < previous_age - 0.05:
            lifecycles.append([])
        previous_age = age
        if row[2] is True:
            lifecycles[-1].append(row)

    chosen: list[list[float | int]] | None = None
    for lifecycle in lifecycles:
        if not lifecycle:
            continue
        ages = [float(row[0]) for row in lifecycle]
        if min(ages) <= REFERENCE_MIN_AGE + 0.05 and max(ages) >= REFERENCE_MAX_AGE - 0.05:
            chosen = lifecycle
            break
    if chosen is None:
        raise InvalidRun("Smoke camera path has no complete lifecycle covering effect ages 0.25 through 9.5 seconds")

    # Multiple rendered frames may share one simulation age. Keep one stable knot per age.
    by_age: dict[float, list[float | int]] = {}
    for row in chosen:
        age = float(row[0])
        if REFERENCE_MIN_AGE - 1e-6 <= age <= REFERENCE_MAX_AGE + 1e-6:
            by_age[age] = [age, float(row[3]), float(row[4]), float(row[5]), float(row[6]), float(row[7])]
    knots = [by_age[age] for age in sorted(by_age)]
    if len(knots) < 32:
        raise InvalidRun(f"Reference camera trajectory is too sparse ({len(knots)} unique age knots)")
    ages = [float(row[0]) for row in knots]
    if ages[0] > REFERENCE_MIN_AGE + 0.05 or ages[-1] < REFERENCE_MAX_AGE - 0.05:
        raise InvalidRun("Reference camera trajectory does not cover both lifecycle age boundaries")
    if any(right - left > REFERENCE_MAX_AGE_GAP for left, right in zip(ages, ages[1:])):
        raise InvalidRun("Reference camera trajectory has a gap larger than 0.25 seconds")
    return [[0, *row] for row in knots]


def export_camera_reference(result: dict[str, Any], *, output: Path, asset_sha256: str,
                            core_class_sha256: str, source_core: str,
                            world: dict[str, Any], session: str) -> dict[str, Any]:
    rows = _camera_rows_for_reference(result.get("path"))
    document = {
        "schemaVersion": 1,
        "source": {
            "variant": result.get("variant"),
            "session": session,
            "sourceClassSha256": core_class_sha256,
            "sourceCore": source_core,
            "assetSha256": asset_sha256,
            "resultSha256": hashlib.sha256(json.dumps(result, sort_keys=True, separators=(",", ":")).encode("utf-8")).hexdigest(),
        },
        "assetSha256": asset_sha256,
        "world": world,
        "trajectory": {
            "rowSchema": REFERENCE_ROW_SCHEMA,
            "rows": rows,
            "ageRangeSeconds": [float(rows[0][1]), float(rows[-1][1])],
        },
        "interpolation": "linear-by-effect-age; shortest-angle interpolation for yaw",
    }
    output.parent.mkdir(parents=True, exist_ok=True)
    encoded = json.dumps(document, indent=2, allow_nan=False).encode("utf-8")
    if len(encoded) > REFERENCE_MAX_BYTES:
        raise InvalidRun(f"Reference camera JSON exceeds the {REFERENCE_MAX_BYTES}-byte safety limit")
    output.write_bytes(encoded)
    validate_camera_reference(output, expected_asset_sha256=asset_sha256,
                              expected_world_level_sha256=world["levelDatSha256"])
    return document


def validate_camera_reference(path: Path, *, expected_asset_sha256: str,
                              expected_world_level_sha256: str,
                              expected_source_class_sha256: str | None = None) -> dict[str, Any]:
    try:
        if path.stat().st_size > REFERENCE_MAX_BYTES:
            raise InvalidRun(f"Camera reference exceeds the {REFERENCE_MAX_BYTES}-byte safety limit")
        document = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise InvalidRun(f"Could not read camera reference {path}: {exc}") from exc
    if not isinstance(document, dict) or document.get("schemaVersion") != 1:
        raise InvalidRun("Unsupported camera reference schema")
    source = document.get("source")
    if not isinstance(source, dict) or source.get("variant") not in {"baseline", "candidate"}:
        raise InvalidRun("Camera reference is missing its source run identity")
    for field in ("sourceClassSha256", "assetSha256", "resultSha256"):
        value = source.get(field)
        if not isinstance(value, str) or len(value) != 64 or any(char not in "0123456789abcdef" for char in value.lower()):
            raise InvalidRun(f"Camera reference has invalid source {field}")
    if document.get("assetSha256") != expected_asset_sha256 or source.get("assetSha256") != expected_asset_sha256:
        raise InvalidRun("Camera reference was generated from a different authored asset")
    if expected_source_class_sha256 and source.get("sourceClassSha256") != expected_source_class_sha256:
        raise InvalidRun("Camera reference source Core class tree differs from the selected baseline Core directory")
    world = document.get("world")
    if not isinstance(world, dict) or world.get("levelDatSha256") != expected_world_level_sha256:
        raise InvalidRun("Camera reference does not belong to the prepared fixed world")
    if not isinstance(world.get("dimension"), str) or not world["dimension"]:
        raise InvalidRun("Camera reference has no world dimension")
    spawn = world.get("sharedSpawn")
    floor = world.get("floorY")
    height_above_floor = world.get("placementHeightAboveFloor")
    origin = world.get("placementOrigin")
    if not isinstance(spawn, list) or len(spawn) != 3 or not all(isinstance(value, int) for value in spawn):
        raise InvalidRun("Camera reference has invalid shared spawn metadata")
    if not isinstance(floor, int) or height_above_floor != FIXTURE_HEIGHT_ABOVE_FLOOR:
        raise InvalidRun("Camera reference has invalid floor-relative fixture placement metadata")
    if not isinstance(origin, list) or len(origin) != 3 or not all(_finite(value) for value in origin):
        raise InvalidRun("Camera reference has invalid placement origin metadata")
    if abs(origin[0] - (spawn[0] + 0.5)) > 1e-9 or abs(origin[2] - (spawn[2] + 0.5)) > 1e-9 \
            or abs(origin[1] - (floor + height_above_floor)) > 1e-9:
        raise InvalidRun("Camera reference origin does not match its floor-relative fixture placement")
    _validate_fixture_environment(world.get("fixtureEnvironment"), "Camera reference")
    trajectory = document.get("trajectory")
    if not isinstance(trajectory, dict) or trajectory.get("rowSchema") != REFERENCE_ROW_SCHEMA:
        raise InvalidRun("Camera reference has an unknown trajectory row schema")
    rows = trajectory.get("rows")
    if not isinstance(rows, list) or not 32 <= len(rows) <= REFERENCE_MAX_ROWS:
        raise InvalidRun("Camera reference trajectory row count is outside safe bounds")
    ages: list[float] = []
    for row in rows:
        if not isinstance(row, list) or len(row) != len(REFERENCE_ROW_SCHEMA) or row[0] != 0:
            raise InvalidRun("Camera reference trajectory contains a malformed lifecycle row")
        if not _finite(row[1]) or not all(_finite(value) for value in row[2:]):
            raise InvalidRun("Camera reference trajectory contains non-finite values")
        age = float(row[1])
        if age < REFERENCE_MIN_AGE - 1e-6 or age > REFERENCE_MAX_AGE + 1e-6:
            raise InvalidRun("Camera reference trajectory age is outside [0.25, 9.5]")
        ages.append(age)
    if any(right <= left for left, right in zip(ages, ages[1:])):
        raise InvalidRun("Camera reference ages must be strictly increasing with duplicate knots removed")
    if ages[0] > REFERENCE_MIN_AGE + 0.05 or ages[-1] < REFERENCE_MAX_AGE - 0.05:
        raise InvalidRun("Camera reference does not cover the complete effect-age band")
    if any(right - left > REFERENCE_MAX_AGE_GAP for left, right in zip(ages, ages[1:])):
        raise InvalidRun("Camera reference has missing effect-age coverage")
    reported_range = trajectory.get("ageRangeSeconds")
    if not isinstance(reported_range, list) or len(reported_range) != 2 \
            or not all(_finite(value) for value in reported_range) \
            or abs(reported_range[0] - ages[0]) > 1e-6 or abs(reported_range[1] - ages[-1]) > 1e-6:
        raise InvalidRun("Camera reference ageRangeSeconds does not match its rows")
    return document


def verify_reference_matches_preflight(reference: dict[str, Any], preflight: dict[str, Any]) -> None:
    reference_world = reference["world"]
    if reference_world["dimension"] != preflight["dimension"]:
        raise InvalidRun("Runtime world dimension differs from the immutable camera reference")
    if reference_world["sharedSpawn"] != preflight["sharedSpawn"]:
        raise InvalidRun("Runtime shared spawn differs from the immutable camera reference")
    if reference_world["floorY"] != preflight["floorY"]:
        raise InvalidRun("Runtime floor height differs from the immutable camera reference")
    if reference_world["placementHeightAboveFloor"] != preflight["placementHeightAboveFloor"]:
        raise InvalidRun("Runtime fixture height differs from the immutable camera reference")
    if any(abs(a - b) > 1e-9 for a, b in zip(reference_world["placementOrigin"], preflight["placementOrigin"])):
        raise InvalidRun("Runtime effect placement origin differs from the immutable camera reference")
    if reference_world["fixtureEnvironment"] != preflight["fixtureEnvironment"]:
        raise InvalidRun("Runtime fixed fixture environment differs from the immutable camera reference")


def verify_asset(root: Path = ROOT) -> dict[str, Any]:
    path = root / ASSET_REL
    try:
        asset = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise InvalidRun(f"Could not read the authored fluid_drop asset: {exc}") from exc
    components = asset.get("components")
    if asset.get("id") != "vdfrunrender:audit/fluid_drop" or not isinstance(components, list) or len(components) != 1:
        raise InvalidRun("Expected the authored vdfrunrender:audit/fluid_drop asset with exactly one component")
    emission = components[0].get("emission", {})
    simulation = emission.get("particle_simulation", {})
    motion = emission.get("motion", {})
    fluid = simulation.get("fluid", {})
    if components[0].get("id") != "fluid_emitter" or emission.get("burst_count") != 512 \
            or simulation.get("capacity") != 512 or motion.get("seed") != 1024 \
            or not isinstance(fluid, dict) or fluid.get("solver", "WCSPH") != "WCSPH":
        raise InvalidRun("fluid_drop workload changed: expected one WCSPH 512 particle emitter, authored seed 1024")
    return {"asset": asset, "sha256": _sha256(path), "path": str(path)}


def _read_sample(metric: Any, label: str, minimum: int) -> None:
    if not isinstance(metric, dict):
        raise InvalidRun(f"Missing {label} summary")
    if not isinstance(metric.get("samples"), int) or metric["samples"] < minimum:
        raise InvalidRun(f"{label} has fewer than {minimum} samples")
    if not isinstance(metric.get("capacity"), int) or metric["capacity"] < metric["samples"]:
        raise InvalidRun(f"{label} has invalid bounded sample storage capacity")
    if metric.get("droppedSamples") != 0:
        raise InvalidRun(f"{label} dropped measurement samples")
    for field in ("p50Ms", "p95Ms", "maxMs"):
        if not _finite(metric.get(field)) or metric[field] < 0:
            raise InvalidRun(f"{label} has invalid {field}")


def verify_result(report_path: Path, *, expected_session: str | None = None,
                  variant: str = "candidate", check_images: bool = True,
                  allow_candidate_failure: bool = False) -> dict[str, Any]:
    try:
        result = json.loads(report_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise InvalidRun(f"Could not read client result {report_path}: {exc}") from exc
    if result.get("schemaVersion") != 1:
        raise InvalidRun("Unexpected or missing client report schemaVersion")
    if result.get("variant", variant) != variant:
        raise InvalidRun(f"Report variant mismatch: expected {variant}, got {result.get('variant')}")
    if result.get("measurementComplete") is not True or result.get("measurementStatus") != "COMPLETE":
        details = result.get("failure") or result.get("measurementFailures") or result.get("status")
        raise InvalidRun(f"Client measurement is incomplete: {details}")
    if variant == "baseline":
        if result.get("status") != "BASELINE_RECORDED" or result.get("success") is not False:
            raise InvalidRun("Baseline reports must be recorded explicitly as BASELINE_RECORDED, never PASS")
    elif result.get("status") not in {"PASS", "FAIL"}:
        raise InvalidRun(f"Candidate report has invalid performance status: {result.get('status')}")
    if expected_session and result.get("session") != expected_session:
        raise InvalidRun(f"Session id mismatch: expected {expected_session}, got {result.get('session')}")

    measurement = result.get("measurement")
    if not isinstance(measurement, dict):
        raise InvalidRun("Missing measurement contract")
    if measurement.get("fluidDropSeed") != 1024 or measurement.get("runtimeInstanceSeed") != 0:
        raise InvalidRun("The authored/runtime seed contract changed")
    if measurement.get("cameraPathDroppedRows") != 0:
        raise InvalidRun("The active camera path dropped required rows")
    if measurement.get("controlReplayClock") != "effect-age-client-ticks":
        raise InvalidRun("Stopped-control camera replay is not driven by effect age on client ticks")
    if type(measurement.get("controlReplayTicksPerCycle")) is not int \
            or measurement["controlReplayTicksPerCycle"] != 200:
        raise InvalidRun("Stopped-control replay does not use the fixed 200-tick lifecycle")
    tick_seconds = measurement.get("controlReplayTickSeconds")
    if isinstance(tick_seconds, bool) or not _finite(tick_seconds) or abs(tick_seconds - 0.05) > 1e-12:
        raise InvalidRun("Stopped-control replay tick interval differs from the production 0.05-second tick")
    age_interval = measurement.get("controlReplayAgeIntervalSeconds")
    if not isinstance(age_interval, list) or len(age_interval) != 2 \
            or any(isinstance(value, bool) or not _finite(value) for value in age_interval) \
            or age_interval != [0.0, 10.0]:
        raise InvalidRun("Stopped-control replay is missing its complete 0-to-10-second age interval")
    camera_age_interval = measurement.get("controlReplayCameraPathAgeIntervalSeconds")
    if not isinstance(camera_age_interval, list) or len(camera_age_interval) != 2 \
            or any(isinstance(value, bool) or not _finite(value) for value in camera_age_interval) \
            or camera_age_interval[0] > 0.30 or camera_age_interval[1] < 9.45 \
            or camera_age_interval[0] >= camera_age_interval[1]:
        raise InvalidRun("Stopped-control camera path does not cover the complete fluid lifecycle age interval")
    if measurement.get("fixtureHeightAboveFloor") != FIXTURE_HEIGHT_ABOVE_FLOOR:
        raise InvalidRun("The fixed floor-relative fixture placement changed")
    _validate_fixture_environment(measurement.get("fixtureEnvironment"), "Client result")
    if not isinstance(measurement.get("preallocatedMeasurementBufferBytes"), int) \
            or measurement["preallocatedMeasurementBufferBytes"] <= 0:
        raise InvalidRun("The bounded probe measurement-buffer footprint was not reported")
    if measurement.get("qualityForcedFull") is not True:
        raise InvalidRun("Production RenderQuality was not locked to full quality")
    camera_isolation = measurement.get("cameraIsolation")
    expected_camera_isolation = {
        "mode": "detached_client_only_armor_stand",
        "detached": True,
        "addedToLevel": False,
        "playerMovedByCamera": False,
        "safePlayerAnchor": True,
        "restoredOnCleanup": True,
    }
    if camera_isolation != expected_camera_isolation:
        raise InvalidRun("The client-only camera was not isolated from the player and world entity list")
    if measurement.get("activeLifecycleStarts", 0) < 3 or measurement.get("activeNaturalCompletions", 0) < 2:
        raise InvalidRun("Fewer than two completed full fluid_drop lifecycles were observed")
    if measurement.get("activeTicksObserved", 0) < MIN_TICKS or measurement.get("controlTicksObserved", 0) < MIN_TICKS:
        raise InvalidRun("Active/stopped-control tick minimum was not met")

    active = result.get("active")
    control = result.get("stoppedControl")
    if not isinstance(active, dict) or not isinstance(control, dict):
        raise InvalidRun("Missing active or stopped-control measurements")
    if active.get("measuredFrames", 0) < MIN_FRAMES or control.get("measuredFrames", 0) < MIN_FRAMES:
        raise InvalidRun("Active/stopped-control frame minimum was not met")
    if active.get("measuredTicks", 0) < MIN_TICKS or control.get("measuredTicks", 0) < MIN_TICKS:
        raise InvalidRun("Active/stopped-control runtime tick minimum was not met")
    if active.get("diagnosticFailures", 0) or control.get("diagnosticFailures", 0):
        raise InvalidRun("Renderer frame diagnostics rejected one or more active submissions")
    for name, mode_data in (("active", active), ("stopped-control", control)):
        invalid_frames = mode_data.get("invalidFrames")
        untimed_boundary_misses = mode_data.get("untimedFrameBoundaryMisses")
        if not isinstance(invalid_frames, int) or invalid_frames < 0:
            raise InvalidRun(f"{name} timed-frame invalid count is missing or malformed")
        if not isinstance(untimed_boundary_misses, int) or untimed_boundary_misses < 0:
            raise InvalidRun(f"{name} untimed boundary-miss count is missing or malformed")
    if active.get("invalidFrames", 0) or control.get("invalidFrames", 0):
        raise InvalidRun("The client recorded invalid measurement frames")

    derived_performance_failures: list[str] = []
    for mode_name, mode_data in (("active", active), ("stoppedControl", control)):
        groups = mode_data.get("ageBands")
        if not isinstance(groups, dict):
            raise InvalidRun(f"Missing {mode_name} age bands")
        for band in BANDS:
            values = groups.get(band)
            if not isinstance(values, dict):
                raise InvalidRun(f"Missing {mode_name} age band {band}")
            age = values.get("ageSeconds")
            if not isinstance(age, list) or len(age) != 2 or not all(_finite(value) for value in age):
                raise InvalidRun(f"Missing valid effect age range for {mode_name}/{band}")
            expected_ranges = ((0.25, 2.0), (2.0, 6.0), (6.0, 9.5))
            low, high = expected_ranges[BANDS.index(band)]
            if age[0] < low - 1e-6 or age[1] > high + 1e-6:
                raise InvalidRun(f"{mode_name}/{band} contains effect ages outside its contract")
            count = values.get("liveParticleCount", {})
            expected_live = 512 if mode_name == "active" else 0
            if count.get("min") != expected_live or count.get("max") != expected_live:
                raise InvalidRun(f"{mode_name}/{band} did not retain the required particle count")
            frame_min = MIN_FRAME_SAMPLES_PER_BAND
            _read_sample(values.get("frameInterval"), f"{mode_name}/{band} full frame", frame_min)
            _read_sample(values.get("tickFrameIntervals"), f"{mode_name}/{band} frame interval with local tick", 0)
            _read_sample(values.get("renderOnlyFrameIntervals"), f"{mode_name}/{band} render-only frame interval", 0)
            if values["tickFrameIntervals"]["samples"] + values["renderOnlyFrameIntervals"]["samples"] \
                    != values["frameInterval"]["samples"]:
                raise InvalidRun(f"{mode_name}/{band} frame intervals do not partition into tick and render-only samples")
            _read_sample(values.get("afterLevelCallbackCpu"), f"{mode_name}/{band} AFTER_LEVEL CPU", frame_min)
            _read_sample(values.get("afterLevelCallbackGpu"), f"{mode_name}/{band} AFTER_LEVEL GPU", MIN_GPU_SAMPLES_PER_BAND)
            _read_sample(values.get("runtimeLocalTick"), f"{mode_name}/{band} LOCAL_TICK", MIN_TICK_SAMPLES_PER_BAND)
            _read_sample(values.get("clientTickHeap"), f"{mode_name}/{band} tick allocation", MIN_TICK_SAMPLES_PER_BAND)
            _read_sample(values.get("afterLevelCallbackHeap"), f"{mode_name}/{band} render allocation", frame_min)
            prefix = "active" if mode_name == "active" else "control"
            if values["runtimeLocalTick"]["p95Ms"] > 6.0:
                derived_performance_failures.append(f"{band} {prefix} runtime LOCAL_TICK p95 exceeds 6 ms")
            if values["afterLevelCallbackCpu"]["p95Ms"] > 1.0:
                derived_performance_failures.append(f"{band} {prefix} AFTER_LEVEL CPU p95 exceeds 1 ms")
            if values["afterLevelCallbackGpu"]["p95Ms"] > 1.0:
                derived_performance_failures.append(f"{band} {prefix} AFTER_LEVEL GPU p95 exceeds 1 ms")
            frame_budget = 16.67 if mode_name == "active" else 10.0
            if values["frameInterval"]["p95Ms"] > frame_budget:
                label = "full active frame" if mode_name == "active" else "stopped-control frame"
                derived_performance_failures.append(f"{band} {label} p95 exceeds {frame_budget:g} ms")
            if not isinstance(values.get("missingGpuFrames"), int) or values["missingGpuFrames"] < 0:
                raise InvalidRun(f"{mode_name}/{band} has an invalid GPU query loss count")
            if mode_name == "active" and values.get("submittedVerifiedFrames", 0) < values["frameInterval"]["samples"]:
                raise InvalidRun(f"{mode_name}/{band} did not verify 512 submitted particles for every measured frame")

    expected_performance_status = "FAIL" if derived_performance_failures else "PASS"
    if result.get("performanceStatus") != expected_performance_status:
        raise InvalidRun("Client performanceStatus disagrees with the reported timing metrics")
    if variant == "baseline":
        if result.get("performanceFailures") != derived_performance_failures:
            raise InvalidRun("Baseline performanceFailures do not match the measured timing budgets")
    elif expected_performance_status == "PASS":
        if result.get("success") is not True or result.get("status") != "PASS":
            raise InvalidRun("Candidate timing metrics pass but the client did not report PASS")
    else:
        if result.get("success") is not False or result.get("status") != "FAIL":
            raise InvalidRun("Candidate timing metrics fail but the client did not report FAIL")
        if not allow_candidate_failure:
            raise InvalidRun(f"Candidate performance gates failed: {derived_performance_failures}")

    submission = result.get("submissionValidation")
    if not isinstance(submission, dict) or submission.get("activeFramesRejected") != 0 \
            or submission.get("activeFramesWith512Submitted", 0) < active["measuredFrames"]:
        raise InvalidRun("The production renderer did not verify all timed 512-particle submissions")
    if result.get("threadAllocationCounter") == "UNAVAILABLE":
        raise InvalidRun("Exact ThreadMXBean allocation measurement is unavailable")
    class_evidence = result.get("cpuFallbackBackendClass")
    if not isinstance(class_evidence, dict) or class_evidence.get("verified") is not True \
            or class_evidence.get("expectedClassFileSha256") != class_evidence.get("loadedResourceSha256") \
            or not class_evidence.get("resourceUrl") or not class_evidence.get("codeSourceUrl"):
        raise InvalidRun("Loaded Core CPU backend class provenance was not verified")
    backend = result.get("backend")
    if not isinstance(backend, dict) or backend.get("actualFluidExecution") not in {"CPU_FALLBACK", "CPU_DIRECT", "GPU"}:
        raise InvalidRun("Actual fluid execution backend was not observable")
    environment = result.get("environment")
    if not isinstance(environment, dict) or not environment.get("glRenderer") or not environment.get("javaVersion"):
        raise InvalidRun("Missing actual client GL/JVM identity")
    if environment.get("vsync") is not False or environment.get("framerateLimit") != 260:
        raise InvalidRun("Client frame pacing was not uncapped with VSync off")

    path_data = result.get("path")
    rows = path_data.get("rows") if isinstance(path_data, dict) else None
    if not isinstance(rows, list) or len(rows) < MIN_FRAMES:
        raise InvalidRun("The active camera path does not cover the required frame set")
    schema = path_data.get("rowSchema")
    if schema != ["effectAge", "ageBandIndex", "performanceSample", "eyeX", "eyeY", "eyeZ", "yaw", "pitch"]:
        raise InvalidRun("Unexpected active camera path row schema")
    measured_rows = 0
    band_rows = [0, 0, 0]
    for row in rows:
        if not isinstance(row, list) or len(row) != 8 or not all(_finite(value) for value in row[:1] + row[3:]):
            raise InvalidRun("Camera path contains a malformed/non-finite row")
        if row[2] is True:
            measured_rows += 1
            if row[1] not in (0, 1, 2):
                raise InvalidRun("Measured camera-path row is outside the authored age bands")
            band_rows[int(row[1])] += 1
    if measured_rows < MIN_FRAMES or min(band_rows) < MIN_FRAME_SAMPLES_PER_BAND:
        raise InvalidRun("Camera path is missing enough measured frames in one or more age bands")

    if check_images:
        for name in ("fluid_drop_world_active.png", "fluid_drop_world_stopped.png"):
            image = report_path.parent / name
            try:
                if image.read_bytes()[:8] != b"\x89PNG\r\n\x1a\n" or image.stat().st_size < 512:
                    raise InvalidRun(f"Capture is not a valid non-empty PNG: {image}")
            except OSError as exc:
                raise InvalidRun(f"Missing client screenshot {image}: {exc}") from exc
    return result


def _escape_argfile(value: str) -> str:
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"') + '"'


def build_classpath_argfile(*, core_classes: Path | None, output: Path) -> Path:
    source = MODDEV / "clientRunClasspath.txt"
    if not source.is_file():
        raise InvalidRun(f"Missing prepared ModDev classpath file: {source}")
    lines = source.read_text(encoding="utf-8").splitlines()
    try:
        index = lines.index("-classpath")
        raw = lines[index + 1].strip()
    except (ValueError, IndexError) as exc:
        raise InvalidRun("clientRunClasspath.txt has no -classpath entry") from exc
    if len(raw) >= 2 and raw[0] == raw[-1] == '"':
        raw = raw[1:-1]
    raw = raw.replace("\\\\", "\\")
    embedded = (ROOT / "runtime/build/generated/coreClasses").resolve()
    selected_core = (core_classes or embedded).resolve()
    entries: list[str] = []
    seen: set[str] = set()
    for item in raw.split(";"):
        if not item:
            continue
        path = Path(item)
        if path.resolve() == embedded:
            path = selected_core
        key = str(path.resolve()).casefold()
        if key not in seen:
            entries.append(str(path.resolve()))
            seen.add(key)
    for relative in ("runtime/build/classes/java/main", "runtime/build/resources/main"):
        path = (ROOT / relative).resolve()
        key = str(path).casefold()
        if key not in seen:
            entries.append(str(path))
            seen.add(key)
    for path in (selected_core, (ROOT / "runtime/build/classes/java/probe").resolve()):
        key = str(path).casefold()
        if key not in seen:
            entries.append(str(path))
            seen.add(key)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text("-classpath\n" + _escape_argfile(";".join(entries)) + "\n", encoding="utf-8")
    if selected_core != embedded and sum(Path(entry).resolve() == selected_core for entry in entries) != 1:
        raise InvalidRun("Baseline Core classes were not substituted exactly once in the Java classpath")
    if selected_core != embedded and any(Path(entry).resolve() == embedded for entry in entries):
        raise InvalidRun("Classpath contains both baseline and embedded Core classes")
    return output


def build_mod_folders(core_classes: Path | None) -> str:
    embedded = (ROOT / "runtime/build/generated/coreClasses").resolve()
    selected_core = (core_classes or embedded).resolve()
    folders = [
        ROOT / "runtime/build/classes/java/main",
        ROOT / "runtime/build/resources/main",
        selected_core,
        ROOT / "runtime/build/classes/java/probe",
    ]
    normalized = [path.resolve() for path in folders]
    if len([path for path in normalized if path == selected_core]) != 1:
        raise InvalidRun("fml.modFolders must contain exactly one selected Core directory")
    if selected_core != embedded and embedded in normalized:
        raise InvalidRun("fml.modFolders contains both baseline and embedded Core classes")
    return ";".join("vdfrunrender%%" + str(path) for path in normalized)


def prepare_probe_world(world_template: Path, game_dir: Path) -> dict[str, Any]:
    source = world_template.resolve()
    source_level = source / "level.dat"
    if not source.is_dir() or not source_level.is_file():
        raise InvalidRun(f"Prepared probe world is missing or has no level.dat: {source}")
    world_dir = game_dir.resolve() / "saves" / "probe-world"
    if world_dir.exists():
        raise InvalidRun(f"Refusing to reuse an existing session world: {world_dir}")
    world_dir.parent.mkdir(parents=True, exist_ok=True)
    try:
        shutil.copytree(source, world_dir, ignore=shutil.ignore_patterns("session.lock"))
    except OSError as exc:
        raise InvalidRun(f"Could not copy the prepared probe world into the session directory: {exc}") from exc
    copied_level = world_dir / "level.dat"
    if not copied_level.is_file() or _sha256(source_level) != _sha256(copied_level):
        raise InvalidRun("Copied probe world failed level.dat validation")
    return {
        "template": str(source),
        "sessionWorld": str(world_dir),
        "levelDatSha256": _sha256(copied_level),
        "sessionLockCopied": False,
    }


def prepare_probe_client_settings(settings_template: Path, game_dir: Path) -> dict[str, Any]:
    source = settings_template.resolve()
    if not source.is_file():
        raise InvalidRun(f"Prepared client options are missing: {source}")
    try:
        lines = source.read_text(encoding="utf-8").splitlines()
    except OSError as exc:
        raise InvalidRun(f"Could not read prepared client options {source}: {exc}") from exc
    settings: dict[str, str] = {}
    for line in lines:
        if not line or line.startswith("#") or ":" not in line:
            continue
        key, value = line.split(":", 1)
        settings[key] = value
    required = {
        "onboardAccessibility": "false",
        "tutorialStep": "none",
        "enableVsync": "false",
        "maxFps": "260",
        "fullscreen": "false",
        "renderDistance": "10",
        "simulationDistance": "10",
    }
    mismatch = {key: (settings.get(key), expected) for key, expected in required.items()
                if settings.get(key) != expected}
    if mismatch:
        raise InvalidRun(f"Prepared options do not satisfy unattended probe settings: {mismatch}")
    game_dir.mkdir(parents=True, exist_ok=True)
    destination = game_dir / "options.txt"
    if destination.exists():
        raise InvalidRun(f"Refusing to reuse existing client settings: {destination}")
    shutil.copyfile(source, destination)
    if _sha256(source) != _sha256(destination):
        raise InvalidRun("Copied client options failed SHA-256 verification")
    return {
        "template": str(source),
        "sessionOptions": str(destination),
        "optionsSha256": _sha256(destination),
        "onboardAccessibility": settings["onboardAccessibility"],
        "tutorialStep": settings["tutorialStep"],
        "enableVsync": settings["enableVsync"],
        "maxFps": int(settings["maxFps"]),
        "renderDistance": int(settings["renderDistance"]),
        "simulationDistance": int(settings["simulationDistance"]),
    }


def _program_arguments_file(path: Path, session: str) -> Path:
    source = MODDEV / "clientRunProgramArgs.txt"
    if not source.is_file():
        raise InvalidRun(f"Missing prepared ModDev program args: {source}")
    lines = source.read_text(encoding="utf-8").splitlines()

    def set_flag(flag: str, value: str) -> None:
        for index, line in enumerate(lines):
            if line.strip() == flag:
                if index + 1 == len(lines):
                    lines.append(value)
                else:
                    lines[index + 1] = value
                return
        lines.extend((flag, value))

    set_flag("--quickPlaySingleplayer", "probe-world")
    set_flag("--username", f"VfxFluidDrop{session[-2:]}")
    set_flag("--width", "1280")
    set_flag("--height", "800")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return path


def _find_java(explicit: str | None) -> Path:
    if explicit:
        result = Path(explicit).resolve()
    elif os.environ.get("JAVA_HOME"):
        result = Path(os.environ["JAVA_HOME"]) / "bin/java.exe"
    else:
        located = shutil.which("java")
        result = Path(located) if located else _lc.find_java_21()  # P3: checked discovery
    if not result.is_file():
        raise InvalidRun(f"Java executable not found: {result}; pass --java or set JAVA_HOME")
    return result


def _timeout_diagnostic(output: Path, log: Path) -> str:
    preflight = output / "preflight.json"
    if preflight.is_file():
        try:
            state = json.loads(preflight.read_text(encoding="utf-8"))
            focus = f"windowFocusedAtSetup={state.get('windowFocusedAtSetup', 'unrecorded')}, windowFocusRequired={state.get('windowFocusRequired', 'unrecorded')}"
        except (OSError, json.JSONDecodeError):
            focus = "preflight exists but could not be decoded"
        phase = f"Probe world initialized (preflight present; {focus}), but no complete result was written."
    else:
        phase = "Probe never reached world initialization (no preflight written); inspect QuickPlay, onboarding, options and world-load logs."
    try:
        tail = "\n".join(log.read_text(encoding="utf-8", errors="replace").splitlines()[-20:])
    except OSError:
        tail = "Client log is unavailable."
    return f"{phase} Focus is diagnostic only; the probe has no focus requirement. Recent client log:\n{tail}"


def _launch_one(java: Path, output: Path, session: str, core_classes: Path | None, timeout: float,
                variant: str, world_template: Path, *, asset_sha256: str,
                core_class_sha256: str, cpu_backend_class_sha256: str, settings_template: Path,
                reference_path: Path | None,
                reference_document: dict[str, Any] | None) -> Path:
    output.mkdir(parents=True, exist_ok=True)
    classpath_file = build_classpath_argfile(core_classes=core_classes, output=output / "classpath.args")
    program_file = _program_arguments_file(output / "program.args", session)
    vm_args = MODDEV / "clientRunVmArgs.txt"
    if not vm_args.is_file():
        raise InvalidRun(f"Missing prepared ModDev JVM args: {vm_args}")
    mod_folders = build_mod_folders(core_classes)
    game_dir = output / "game"
    world_identity = prepare_probe_world(world_template, game_dir)
    (output / "world-copy-manifest.json").write_text(json.dumps(world_identity, indent=2), encoding="utf-8")
    settings_identity = prepare_probe_client_settings(settings_template, game_dir)
    (output / "client-settings-manifest.json").write_text(json.dumps(settings_identity, indent=2), encoding="utf-8")
    reference_sha256 = _sha256(reference_path) if reference_path else None
    command = [
        str(java), f"@{classpath_file}", f"@{vm_args}", "-Xmx3G",
        "-Dvdfrunrender.fluidDropPerformanceProbe=true",
        f"-Dvdfrunrender.fluidDropPerformanceProbe.output={output}",
        f"-Dvdfrunrender.fluidDropPerformanceProbe.session={session}",
        f"-Dvdfrunrender.fluidDropPerformanceProbe.variant={variant}",
        f"-Dvdfrunrender.fluidDropPerformanceProbe.assetSha256={asset_sha256}",
        f"-Dvdfrunrender.fluidDropPerformanceProbe.coreClassSha256={core_class_sha256}",
        f"-Dvdfrunrender.fluidDropPerformanceProbe.cpuBackendClassSha256={cpu_backend_class_sha256}",
        f"-Dvdfrunrender.fluidDropPerformanceProbe.worldLevelDatSha256={world_identity['levelDatSha256']}",
        f"-Dfml.modFolders={mod_folders}",
    ]
    if reference_path:
        command.extend((f"-Dvdfrunrender.fluidDropPerformanceProbe.reference={reference_path.resolve()}",
                        f"-Dvdfrunrender.fluidDropPerformanceProbe.referenceSha256={reference_sha256}"))
    command.extend(("net.neoforged.devlaunch.Main", f"@{program_file}"))
    env = os.environ.copy()
    temp = ROOT / ".tmp"
    temp.mkdir(parents=True, exist_ok=True)
    java_options = env.get("JAVA_TOOL_OPTIONS", "").strip()
    env["JAVA_TOOL_OPTIONS"] = (java_options + " " if java_options else "") + f"-Djava.io.tmpdir={temp} -Djdk.net.unixdomain.tmpdir={temp}"
    log = output / "client-process.log"
    with log.open("w", encoding="utf-8") as stream:
        kwargs: dict[str, Any] = {"cwd": game_dir, "env": env,
                                  "stdout": stream, "stderr": subprocess.STDOUT}
        if os.name == "nt":
            kwargs["creationflags"] = subprocess.CREATE_NO_WINDOW
        process = subprocess.Popen(command, **kwargs)
        print(f"{session}: Minecraft PID {process.pid}; report directory {output}", flush=True)
        started = time.monotonic()
        while process.poll() is None:
            if time.monotonic() - started > timeout:
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                detail = _timeout_diagnostic(output, log)
                raise InvalidRun(f"{session} client exceeded {timeout:.0f}s; see {log}. {detail}")
            time.sleep(1)
        if process.returncode != 0:
            raise InvalidRun(f"{session} client exited {process.returncode}; see {log}")
    result = output / "result.json"
    result_data = verify_result(result, expected_session=session, variant=variant, allow_candidate_failure=True)
    class_evidence = result_data["cpuFallbackBackendClass"]
    if class_evidence["expectedClassFileSha256"] != cpu_backend_class_sha256 \
            or class_evidence["loadedResourceSha256"] != cpu_backend_class_sha256:
        raise InvalidRun("Loaded Core CPU backend bytecode differs from the selected class directory")
    preflight_path = output / "preflight.json"
    preflight_world = _preflight_world(preflight_path, world_identity["levelDatSha256"])
    if result_data["measurement"].get("fixtureEnvironment") != preflight_world["fixtureEnvironment"]:
        raise InvalidRun("Client result fixed fixture environment differs from the authoritative world preflight")
    preflight_data = json.loads(preflight_path.read_text(encoding="utf-8"))
    if preflight_data.get("cpuFallbackBackendClass") != class_evidence:
        raise InvalidRun("Preflight and result disagree about the loaded Core CPU backend bytecode origin")
    preflight_data["launcherProvenance"] = {
        "assetSha256": asset_sha256,
        "coreClassSha256": core_class_sha256,
        "cpuBackendClassSha256": cpu_backend_class_sha256,
        "worldLevelDatSha256": world_identity["levelDatSha256"],
        "clientSettingsSha256": settings_identity["optionsSha256"],
        "referenceCameraPathSha256": reference_sha256,
        "referenceCameraPath": str(reference_path.resolve()) if reference_path else None,
        "onboardAccessibility": settings_identity["onboardAccessibility"],
        "tutorialStep": settings_identity["tutorialStep"],
    }
    preflight_path.write_text(json.dumps(preflight_data, indent=2, allow_nan=False), encoding="utf-8")
    if reference_path:
        if reference_document is None:
            raise InvalidRun("Reference import was requested but the validated document is missing")
        if _sha256(reference_path) != reference_sha256:
            raise InvalidRun("Camera reference changed while the client was running")
        verify_reference_matches_preflight(reference_document, preflight_world)
        reference_meta = result_data.get("cameraReference")
        if not isinstance(reference_meta, dict) or reference_meta.get("loaded") is not True \
                or reference_meta.get("sha256") != reference_sha256:
            raise InvalidRun("Client did not confirm loading the exact immutable camera reference")
        if reference_meta.get("ageBasedInterpolation") is not True:
            raise InvalidRun("Client did not confirm effect-age-based camera interpolation")
    return result


def aggregate(reports: list[dict[str, Any]], variant: str, asset_hash: str, core_classes: Path | None,
              core_class_sha256: str | None = None, reference_sha256: str | None = None) -> dict[str, Any]:
    if not reports or len(reports) > 3:
        raise InvalidRun(f"Expected one to three independent client sessions, got {len(reports)}")
    performance_status = "FAIL" if any(report.get("performanceStatus") == "FAIL" for report in reports) else "PASS"
    expected_status = "BASELINE_RECORDED" if variant == "baseline" else performance_status
    env_fields = ("javaVersion", "os", "glVendor", "glRenderer", "glVersion", "framebuffer", "vsync", "framerateLimit")
    reference_env = reports[0]["environment"]
    for report in reports[1:]:
        for field in env_fields:
            if report["environment"].get(field) != reference_env.get(field):
                raise InvalidRun(f"Client sessions used different {field} settings")
    by_band: dict[str, Any] = {}
    for band in BANDS:
        by_band[band] = {
            "activeP95Ms": [report["active"]["ageBands"][band]["frameInterval"]["p95Ms"] for report in reports],
            "controlP95Ms": [report["stoppedControl"]["ageBands"][band]["frameInterval"]["p95Ms"] for report in reports],
            "activeSamples": [report["active"]["ageBands"][band]["frameInterval"]["samples"] for report in reports],
            "controlSamples": [report["stoppedControl"]["ageBands"][band]["frameInterval"]["samples"] for report in reports],
        }
    return {
        "schemaVersion": 1, "status": expected_status if len(reports) == 3 else "NOT_VERIFIED",
        "success": variant != "baseline" and len(reports) == 3 and performance_status == "PASS", "variant": variant,
        "measurementComplete": True, "performanceStatus": performance_status,
        "independentSessionsRequired": 3,
        "assetSha256": asset_hash, "coreClasses": str(core_classes.resolve()) if core_classes else "embedded candidate Core",
        "coreClassSha256": core_class_sha256, "referenceCameraPathSha256": reference_sha256,
        "independentSessions": len(reports), "environment": reference_env, "ageBandFrameP95": by_band,
        "sessions": reports,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--variant", choices=("baseline", "candidate"), default="candidate")
    parser.add_argument("--core-classes", type=Path, help="Substitute this Core folder for runtime/build/generated/coreClasses (baseline runs)")
    parser.add_argument("--output-root", type=Path, help="Output directory; defaults to a unique reports folder")
    parser.add_argument("--java", help="Path to the Java 21 executable")
    parser.add_argument("--session-timeout", type=float, default=360.0)
    parser.add_argument("--world-template", type=Path,
                        help="Prepared world directory; defaults to run-world-probe/saves/probe-world")
    parser.add_argument("--settings-template", type=Path,
                        help="Prepared unattended Minecraft options.txt; defaults to run-world-probe/options.txt")
    parser.add_argument("--reference-path", type=Path,
                        help="Load the immutable age-based camera trajectory for final baseline/candidate sessions")
    parser.add_argument("--reference-core-classes", type=Path,
                        help="Selected baseline Core directory that produced the imported reference (candidate final runs)")
    parser.add_argument("--export-reference", type=Path,
                        help="Write the smoke camera trajectory here (default: output-root/camera-reference.json)")
    parser.add_argument("--sessions", type=int, choices=(1, 3), default=3,
                        help="Run one explicit smoke session or the required three independent sessions")
    parser.add_argument("--verify-report", type=Path, help="Verify an existing result.json without starting Minecraft")
    args = parser.parse_args(argv)
    try:
        workload = verify_asset()
        if args.verify_report:
            report = verify_result(args.verify_report.resolve(), variant=args.variant)
            print(f"PASS: verified {report['session']} against {workload['sha256']}")
            return 0
        if args.variant == "baseline" and not args.core_classes:
            raise InvalidRun("Baseline mode requires --core-classes so embedded candidate Core is replaced")
        core_classes = args.core_classes.resolve() if args.core_classes else None
        if core_classes and not core_classes.is_dir():
            raise InvalidRun(f"Core class directory does not exist: {core_classes}")
        selected_core = core_classes or (ROOT / "runtime/build/generated/coreClasses")
        core_class_sha256 = hash_class_directory(selected_core)
        cpu_backend_class_sha256 = hash_core_class_file(selected_core)
        reference_source_class_sha256 = None
        if args.reference_core_classes:
            reference_core = args.reference_core_classes.resolve()
            reference_source_class_sha256 = hash_class_directory(reference_core)
        java = _find_java(args.java)
        world_template = args.world_template.resolve() if args.world_template else ROOT / "run-world-probe/saves/probe-world"
        if not world_template.is_dir() or not (world_template / "level.dat").is_file():
            raise InvalidRun(f"Prepared probe world with level.dat is required: {world_template}")
        settings_template = args.settings_template.resolve() if args.settings_template else ROOT / "run-world-probe/options.txt"
        if not settings_template.is_file():
            raise InvalidRun(f"Prepared unattended client options are required: {settings_template}")
        timestamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
        output_root = args.output_root.resolve() if args.output_root else REPORT_ROOT / f"{args.variant}-{timestamp}"
        output_root.mkdir(parents=True, exist_ok=True)
        if args.sessions == 3 and not args.reference_path:
            raise InvalidRun("Final three-session runs require --reference-path from the completed smoke")
        if args.sessions == 3 and args.variant == "candidate" and not reference_source_class_sha256:
            raise InvalidRun("Final candidate sessions require --reference-core-classes for the baseline camera reference")
        if args.sessions == 3 and args.variant == "baseline" and reference_source_class_sha256 \
                and reference_source_class_sha256 != core_class_sha256:
            raise InvalidRun("Baseline reference Core directory differs from the selected baseline Core")
        expected_reference_source_class_sha256 = (
            core_class_sha256 if args.sessions == 3 and args.variant == "baseline"
            else reference_source_class_sha256
        )
        if args.sessions == 3 and args.export_reference:
            raise InvalidRun("--export-reference is only valid for one-session smoke runs")
        reference_path = args.reference_path.resolve() if args.reference_path else None
        reference_document = None
        reference_sha256 = None
        world_level_sha256 = _sha256(world_template / "level.dat")
        if reference_path:
            reference_document = validate_camera_reference(reference_path,
                                                           expected_asset_sha256=workload["sha256"],
                                                           expected_world_level_sha256=world_level_sha256,
                                                           expected_source_class_sha256=(core_class_sha256 if args.variant == "baseline"
                                                                                          else expected_reference_source_class_sha256))
            reference_sha256 = _sha256(reference_path)
        export_reference_path = None
        if args.sessions == 1 and not reference_path:
            export_reference_path = args.export_reference.resolve() if args.export_reference else output_root / "camera-reference.json"
        (output_root / "manifest.json").write_text(json.dumps({
            "schemaVersion": 1, "variant": args.variant, "startedAtUtc": timestamp,
            "assetSha256": workload["sha256"], "coreClasses": str(core_classes) if core_classes else "embedded candidate Core",
            "sessionsRequired": 3, "sessionsRequested": args.sessions,
            "framesPerSession": MIN_FRAMES, "ticksPerSession": MIN_TICKS,
            "worldTemplate": str(world_template.resolve()), "worldLevelDatSha256": _sha256(world_template / "level.dat"),
            "settingsTemplate": str(settings_template.resolve()), "settingsTemplateSha256": _sha256(settings_template),
            "clientOptionsRequired": {"onboardAccessibility": False, "tutorialStep": "none", "vsync": False,
                                      "maxFps": 260, "fullscreen": False, "renderDistance": 10,
                                      "simulationDistance": 10},
            "coreClassSha256": core_class_sha256,
            "cpuBackendClassSha256": cpu_backend_class_sha256,
            "referenceSourceCoreClassSha256": expected_reference_source_class_sha256,
            "referenceCameraPath": str(reference_path) if reference_path else None,
            "referenceCameraPathSha256": reference_sha256,
            "exportReferencePath": str(export_reference_path) if export_reference_path else None,
            "ageBands": {"early_0_25_to_2": [0.25, 2.0], "middle_2_to_6": [2.0, 6.0], "late_6_to_9_5": [6.0, 9.5]},
        }, indent=2), encoding="utf-8")
        reports: list[dict[str, Any]] = []
        for index in range(1, args.sessions + 1):
            session = f"session-{index:02d}"
            result_path = _launch_one(java, output_root / session, session, core_classes, args.session_timeout,
                                      args.variant, world_template, asset_sha256=workload["sha256"],
                                      core_class_sha256=core_class_sha256,
                                      cpu_backend_class_sha256=cpu_backend_class_sha256,
                                      settings_template=settings_template,
                                      reference_path=reference_path,
                                      reference_document=reference_document)
            report = json.loads(result_path.read_text(encoding="utf-8"))
            reports.append(report)
            if export_reference_path:
                preflight_path = result_path.parent / "preflight.json"
                world = _preflight_world(preflight_path, _sha256(world_template / "level.dat"))
                export_camera_reference(report, output=export_reference_path, asset_sha256=workload["sha256"],
                                        core_class_sha256=core_class_sha256, source_core=str(selected_core.resolve()),
                                        world=world, session=session)
                reference_sha256 = _sha256(export_reference_path)
        summary = aggregate(reports, args.variant, workload["sha256"], core_classes,
                            core_class_sha256, reference_sha256)
        (output_root / "aggregate.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
        if args.sessions < 3:
            print(f"NOT VERIFIED: one smoke session recorded; three independent sessions are required. Aggregate {output_root / 'aggregate.json'}")
            return 2
        if args.variant == "baseline":
            print(f"BASELINE_RECORDED: three complete real-client sessions; performanceStatus={summary['performanceStatus']}; aggregate {output_root / 'aggregate.json'}")
            return 0
        if summary["status"] != "PASS":
            raise InvalidRun(f"Candidate aggregate did not pass: {summary['performanceStatus']}")
        print(f"PASS: three verified real-client sessions; aggregate {output_root / 'aggregate.json'}")
        return 0
    except InvalidRun as exc:
        print(f"NOT VERIFIED: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
