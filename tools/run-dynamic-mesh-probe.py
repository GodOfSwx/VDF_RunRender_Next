#!/usr/bin/env python3
"""Render and verify the Dynamic Mesh subsystem (continuous tubular rods and fixed-grid cloth)."""
from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
import math
import struct
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REQUIRED_IMAGES = (
    "mesh_whip_start.png", "mesh_whip_curl.png",
    "mesh_cloth_start.png", "mesh_cloth_billow.png", "mesh_cloth_pause.png", "mesh_cloth_wire.png", "mesh_cloth_expired.png"
)
MIXED_BACKEND = "fake_benchmark_consumer"
MIXED_WORKLOAD_IDENTITY = {
    "name": "standard_mixed",
    "whipAsset": "vdfrunrender:test/mesh_whip",
    "clothAsset": "vdfrunrender:test/mesh_cloth",
    "whipAssetSha256": "d2f7efea6c4fbeba36561581a1c51c4daf913a2d45afca0592c4a01ba4815409",
    "clothAssetSha256": "50e1938b66dd3ee2c3a079faab99caf6aea62c4e9c5e9ba4a5771d4d11f2798b",
    "whipCount": 20,
    "clothCount": 10,
    "whipSeedBase": 1000,
    "clothSeedBase": 2000,
    "seedOrder": "run resets; rods ascending before cloths ascending; seed=base+index",
    "effectOrder": "advance/publish/submit rods by index, then cloths by index",
    "rootPlacement": "rod x=index*0.5; cloth x=index*2.0; y=z=0",
    "effectLifetimeSeconds": 500.0,
    "initialDirection": "0,0,1",
    "whipCameraEye": "0.0,-1.5,4.0",
    "whipCameraTarget": "0.0,-1.5,0.0",
    "clothCameraEye": "0.0,-1.0,3.5",
    "clothCameraTarget": "0.0,-1.0,0.0",
    "viewMatrix": "identity Matrix4f",
    "warmupInterpolationFraction": 0.5,
    "measuredInterpolationPattern": "(frameIndex % 60) / 60.0f",
    "renderCallOptions": "pass=Model.Blend.OPAQUE.ordinal() (2); quality=null; wire=false",
    "rodNodes": 24,
    "rodRadialSegments": 8,
    "clothRows": 17,
    "clothColumns": 17,
    "timeStepSeconds": 0.025,
    "warmupTicks": 300,
    "warmupFrames": 300,
    "measuredTicks": 500,
    "measuredFrames": 1000,
    "runCount": 3,
    "backend": MIXED_BACKEND,
    "renderPipeline": "vanilla",
    "boundaries": {
        "solve": "core.advance(dt) for every configured effect",
        "publish": "snapshotMeshInto(currentMesh) for every configured effect",
        "submit": "renderDynamicMeshes with BenchmarkConsumer for every configured effect",
    },
}
MIXED_SAMPLE_COUNTS = {"solve": 500, "publish": 500, "submit": 1000}
MIXED_METRIC_FIELDS = {
    "solve": ("solveMs", 3.0),
    "publish": ("publishMs", 1.0),
    "submit": ("submitMs", 2.0),
}
_spec = importlib.util.spec_from_file_location("trajectory_client", ROOT / "tools/run-trajectory-bending-probe.py")
CLIENT = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(CLIENT)


def save_image_diff(base_path: Path, cur_path: Path, diff_path: Path) -> int:
    w1, h1, px1 = parse_verified_png(base_path)
    w2, h2, px2 = parse_verified_png(cur_path)
    require((w1, h1) == (w2, h2), f"Dimensions mismatch: {(w1, h1)} vs {(w2, h2)}")
    diff_pixels = bytearray(w1 * h1 * 4)
    changed = 0
    for i in range(0, len(px1), 4):
        dr = abs(px1[i] - px2[i])
        dg = abs(px1[i+1] - px2[i+1])
        db = abs(px1[i+2] - px2[i+2])
        da = abs(px1[i+3] - px2[i+3])
        if dr > 0 or dg > 0 or db > 0 or da > 0:
            changed += 1
            diff_pixels[i] = min(255, dr * 10 + 50)
            diff_pixels[i+1] = min(255, dg * 10)
            diff_pixels[i+2] = min(255, db * 10)
            diff_pixels[i+3] = 255
        else:
            diff_pixels[i] = 0
            diff_pixels[i+1] = 0
            diff_pixels[i+2] = 0
            diff_pixels[i+3] = 255
    CLIENT.PNG.write_png_rgba(diff_path, w1, h1, diff_pixels)
    return changed






def require(condition: bool, message: str) -> None:
    """P3: explicit raise (never assert) so `python -O` cannot strip verification."""
    if not condition:
        raise ValueError(message)


def parse_verified_png(path: Path):
    """Check PNG structure/CRC explicitly before using the legacy assert parser."""
    data = Path(path).read_bytes()
    require(data[:8] == b"\x89PNG\r\n\x1a\n", f"Invalid PNG signature in {path}")
    require(len(data) >= 8 + 12, f"Truncated PNG in {path}")

    pos = 8
    chunk_index = 0
    width = height = bit_depth = color_type = None
    idat = bytearray()
    saw_ihdr = saw_idat = saw_iend = False
    while pos < len(data):
        require(pos + 12 <= len(data), f"Truncated PNG chunk header in {path}")
        length = struct.unpack_from(">I", data, pos)[0]
        chunk_type = data[pos + 4:pos + 8]
        payload_start = pos + 8
        payload_end = payload_start + length
        chunk_end = payload_end + 4
        require(chunk_end <= len(data), f"Truncated PNG {chunk_type!r} chunk in {path}")
        payload = data[payload_start:payload_end]
        expected_crc = struct.unpack_from(">I", data, payload_end)[0]
        actual_crc = zlib.crc32(chunk_type + payload) & 0xFFFFFFFF
        require(actual_crc == expected_crc, f"Invalid PNG CRC for {chunk_type!r} in {path}")

        if chunk_index == 0:
            require(chunk_type == b"IHDR" and length == 13, f"PNG IHDR must be first in {path}")
        if chunk_type == b"IHDR":
            require(not saw_ihdr and chunk_index == 0 and length == 13, f"Invalid PNG IHDR in {path}")
            width, height, bit_depth, color_type, compression, filter_method, interlace = struct.unpack(">IIBBBBB", payload)
            require(width > 0 and height > 0, f"Invalid PNG dimensions in {path}")
            require(bit_depth == 8 and color_type in (0, 2, 6), f"Unsupported PNG pixel format in {path}")
            require(compression == 0 and filter_method == 0 and interlace == 0,
                    f"Unsupported PNG encoding in {path}")
            saw_ihdr = True
        elif chunk_type == b"IDAT":
            require(saw_ihdr and not saw_iend, f"PNG IDAT is out of order in {path}")
            idat.extend(payload)
            saw_idat = True
        elif chunk_type == b"IEND":
            require(saw_ihdr and saw_idat and length == 0, f"Invalid PNG IEND in {path}")
            saw_iend = True
            require(chunk_end == len(data), f"Trailing bytes after PNG IEND in {path}")
            pos = chunk_end
            break
        else:
            require(saw_ihdr and not saw_iend, f"PNG chunk {chunk_type!r} is out of order in {path}")
            require(bool(chunk_type[0] & 0x20), f"Unsupported critical PNG chunk {chunk_type!r} in {path}")

        pos = chunk_end
        chunk_index += 1

    require(saw_ihdr and saw_idat and saw_iend, f"Incomplete PNG in {path}")
    bytes_per_pixel = 4 if color_type == 6 else (3 if color_type == 2 else 1)
    try:
        raw = zlib.decompress(bytes(idat))
    except zlib.error as exc:
        raise ValueError(f"Invalid PNG image data in {path}: {exc}") from exc
    stride = 1 + width * bytes_per_pixel
    require(len(raw) == stride * height, f"Invalid PNG scanline length in {path}")
    require(all(raw[row * stride] <= 4 for row in range(height)), f"Invalid PNG filter byte in {path}")
    try:
        parsed_width, parsed_height, pixels = CLIENT.PNG.parse_png(path)
    except Exception as exc:
        raise ValueError(f"Could not decode PNG {path}: {exc}") from exc
    require((parsed_width, parsed_height) == (width, height), f"PNG decoded dimensions changed in {path}")
    require(len(pixels) == width * height * 4, f"Invalid decoded PNG pixel length in {path}")
    return parsed_width, parsed_height, pixels


def _finite_number(value) -> bool:
    """Accept JSON numbers only; bool is an int subclass in Python."""
    if type(value) is int:
        return True
    return type(value) is float and math.isfinite(value)


def _canonical_workload_identity(identity: dict) -> str:
    boundaries = identity["boundaries"]
    fields = (
        ("name", identity["name"]),
        ("whipAsset", identity["whipAsset"]),
        ("clothAsset", identity["clothAsset"]),
        ("whipAssetSha256", identity["whipAssetSha256"]),
        ("clothAssetSha256", identity["clothAssetSha256"]),
        ("whipCount", identity["whipCount"]),
        ("clothCount", identity["clothCount"]),
        ("whipSeedBase", identity["whipSeedBase"]),
        ("clothSeedBase", identity["clothSeedBase"]),
        ("seedOrder", identity["seedOrder"]),
        ("effectOrder", identity["effectOrder"]),
        ("rootPlacement", identity["rootPlacement"]),
        ("effectLifetimeSeconds", identity["effectLifetimeSeconds"]),
        ("initialDirection", identity["initialDirection"]),
        ("whipCameraEye", identity["whipCameraEye"]),
        ("whipCameraTarget", identity["whipCameraTarget"]),
        ("clothCameraEye", identity["clothCameraEye"]),
        ("clothCameraTarget", identity["clothCameraTarget"]),
        ("viewMatrix", identity["viewMatrix"]),
        ("warmupInterpolationFraction", identity["warmupInterpolationFraction"]),
        ("measuredInterpolationPattern", identity["measuredInterpolationPattern"]),
        ("renderCallOptions", identity["renderCallOptions"]),
        ("rodNodes", identity["rodNodes"]),
        ("rodRadialSegments", identity["rodRadialSegments"]),
        ("clothRows", identity["clothRows"]),
        ("clothColumns", identity["clothColumns"]),
        ("timeStepSeconds", identity["timeStepSeconds"]),
        ("warmupTicks", identity["warmupTicks"]),
        ("warmupFrames", identity["warmupFrames"]),
        ("measuredTicks", identity["measuredTicks"]),
        ("measuredFrames", identity["measuredFrames"]),
        ("runCount", identity["runCount"]),
        ("backend", identity["backend"]),
        ("renderPipeline", identity["renderPipeline"]),
        ("solveBoundary", boundaries["solve"]),
        ("publishBoundary", boundaries["publish"]),
        ("submitBoundary", boundaries["submit"]),
    )
    return "\n".join(f"{key}={value}" for key, value in fields)


def _is_exact_integer(value, expected: int) -> bool:
    return type(value) is int and value == expected


def _is_positive_integer(value) -> bool:
    return type(value) is int and value > 0


def verify_benchmark_consumer_allocation(data: dict) -> None:
    require(data.get("allocationCounterAvailable") is True,
            "BenchmarkConsumer allocation counter unavailable; zero allocation is not verified")
    steady_alloc = data.get("benchmarkConsumerSteadyStateHeapAllocationsBytes")
    require(_is_exact_integer(steady_alloc, 0),
            f"BenchmarkConsumer steady-state heap allocation must be 0 bytes, got {steady_alloc}")


def _sample_summary(samples: list) -> dict:
    ordered = sorted(samples)
    p50 = ordered[len(ordered) // 2]
    p95 = ordered[math.ceil(0.95 * len(ordered)) - 1]
    return {"p50": p50, "p95": p95, "max": ordered[-1]}


def verify_mixed_workload(data: dict) -> None:
    """Validate raw per-run K1 telemetry and gate each independent run."""
    workloads = data.get("workloads") if isinstance(data, dict) else None
    require(isinstance(workloads, dict), "Missing workload telemetry")
    mixed = workloads.get("standard_mixed")
    require(isinstance(mixed, dict), "Missing 'standard_mixed' workload telemetry")

    require(mixed.get("workloadIdentity") == MIXED_WORKLOAD_IDENTITY,
            "Standard mixed workload identity mismatch")
    identity = mixed["workloadIdentity"]
    expected_hash = hashlib.sha256(_canonical_workload_identity(identity).encode("utf-8")).hexdigest()
    workload_hash = mixed.get("workloadHash")
    require(type(workload_hash) is str and workload_hash == expected_hash,
            "Standard mixed workload hash does not match its identity")
    require(mixed.get("backend") == MIXED_BACKEND and mixed.get("renderPipeline") == "vanilla",
            "Wrong standard mixed workload backend/pipeline; expected fake BenchmarkConsumer and vanilla")

    expected_counts = {
        "whipCount": 20,
        "clothCount": 10,
        "activeVertices": 7210,
        "activeTriangles": 12480,
        "activeCorners": 37440,
    }
    for field, expected in expected_counts.items():
        require(_is_exact_integer(mixed.get(field), expected),
                f"Standard mixed {field} mismatch: expected {expected}, got {mixed.get(field)!r}")

    runs = mixed.get("runs")
    require(isinstance(runs, list) and len(runs) == 3,
            "Standard mixed workload must contain exactly 3 independent runs")
    require(_is_exact_integer(mixed.get("runCount"), 3),
            f"Standard mixed runCount mismatch: expected 3, got {mixed.get('runCount')!r}")
    for field, expected in (
        ("warmupTicksPerRun", 300), ("warmupFramesPerRun", 300),
        ("measuredTicksPerRun", 500), ("measuredFramesPerRun", 1000),
    ):
        require(_is_exact_integer(mixed.get(field), expected),
                f"Standard mixed {field} mismatch: expected {expected}, got {mixed.get(field)!r}")
    run_ids = [run.get("id") if isinstance(run, dict) else None for run in runs]
    require(run_ids == ["run-1", "run-2", "run-3"],
            f"Standard mixed run IDs must be ['run-1', 'run-2', 'run-3'], got {run_ids!r}")

    all_stats = {metric: [] for metric in MIXED_METRIC_FIELDS}
    for run in runs:
        run_id = run["id"]
        require(run.get("backend") == MIXED_BACKEND and run.get("renderPipeline") == "vanilla",
                f"{run_id} has wrong backend/pipeline; expected fake BenchmarkConsumer and vanilla")
        require(run.get("workloadHash") == workload_hash,
                f"{run_id} workload hash does not match standard mixed identity")
        for field, expected in (
            ("warmupTicks", 300), ("warmupFrames", 300),
            ("measuredTicks", 500), ("measuredFrames", 1000),
            ("simulationTicksPerEffect", 800),
        ):
            require(_is_exact_integer(run.get(field), expected),
                    f"{run_id} {field} mismatch: expected {expected}, got {run.get(field)!r}")
        for field, expected in (
            ("effectAgeSecondsBeforeMeasurement", 7.5),
            ("effectAgeSecondsAfterMeasurement", 20.0),
        ):
            value = run.get(field)
            require(_finite_number(value) and value == expected,
                    f"{run_id} {field} mismatch: expected {expected}, got {value!r}")

        counts = run.get("sampleCounts")
        require(isinstance(counts, dict), f"{run_id} is missing sample counts")
        samples_by_field = run.get("samples")
        require(isinstance(samples_by_field, dict), f"{run_id} is missing raw samples")
        for metric, (sample_field, budget) in MIXED_METRIC_FIELDS.items():
            expected_count = MIXED_SAMPLE_COUNTS[metric]
            require(_is_exact_integer(counts.get(metric), expected_count),
                    f"{run_id} {metric} sample count mismatch: expected {expected_count}, got {counts.get(metric)!r}")
            samples = samples_by_field.get(sample_field)
            require(isinstance(samples, list) and len(samples) == expected_count,
                    f"{run_id} missing/short {sample_field} raw samples: expected {expected_count}")
            require(all(_finite_number(value) and value > 0 for value in samples),
                    f"{run_id} has invalid {sample_field} samples (missing/boolean/NaN/Infinity/non-positive)")

            summary = _sample_summary(samples)
            all_stats[metric].append(summary)
            for stat_name, stat_value in summary.items():
                report_field = f"{sample_field}{stat_name.title()}"
                reported = run.get(report_field)
                require(_finite_number(reported) and reported > 0 and reported == stat_value,
                        f"{run_id} {report_field} does not match raw samples")
            require(summary["p95"] <= budget,
                    f"{run_id} {metric} p95 exceeded {budget:.1f} ms budget: {summary['p95']} ms — performance FAIL")

        for field, expected in expected_counts.items():
            require(_is_exact_integer(run.get(field), expected),
                    f"{run_id} {field} mismatch: expected {expected}, got {run.get(field)!r}")
        expected_submitted_vertices = expected_counts["activeCorners"] * 1000
        require(_is_exact_integer(run.get("submittedVertices"), expected_submitted_vertices),
                f"{run_id} BenchmarkConsumer submittedVertices mismatch: expected {expected_submitted_vertices}, "
                f"got {run.get('submittedVertices')!r}")

    # Aggregate fields remain presentation-only. Check they faithfully summarize
    # the three runs, while all performance decisions above use each run's p95.
    for metric, (sample_field, _) in MIXED_METRIC_FIELDS.items():
        p95s = sorted(stats["p95"] for stats in all_stats[metric])
        p50s = sorted(stats["p50"] for stats in all_stats[metric])
        maxima = [stats["max"] for stats in all_stats[metric]]
        expected_aggregates = {
            f"{sample_field}P95": p95s[1],
            f"{sample_field}Median": p50s[1],
            f"{sample_field}Max": max(maxima),
        }
        for field, expected in expected_aggregates.items():
            reported = mixed.get(field)
            require(_finite_number(reported) and reported > 0 and reported == expected,
                    f"Invalid aggregate {field}: expected {expected}, got {reported!r}")


def verify_result(out: Path, data: dict, baseline_dir: Path | None = None):
    require(data.get("success") is True, data.get("failure", "No successful probe result"))
    require(data.get("backend") == "CPU" and data.get("renderPipeline") == "vanilla", "Wrong probe backend/pipeline")
    captures = data.get("captures", {})
    metrics = data.get("metrics", {})
    continuity = data.get("continuity", {})

    # Whip verification
    require(metrics.get("whipVertexCount") == 216, f"Wrong whip vertices: {metrics.get('whipVertexCount')}")
    require(metrics.get("whipTriangleCount") == 368, f"Wrong whip triangles: {metrics.get('whipTriangleCount')}")
    require(metrics.get("whipCull") is True, "Whip must have backface culling enabled")
    require(_is_positive_integer(captures.get("whip_start", {}).get("visiblePixels")), "Whip start invisible")
    require(_is_positive_integer(captures.get("whip_curl", {}).get("visiblePixels")), "Whip curl invisible")

    # Cloth verification
    require(metrics.get("clothVertexCount") == 289, f"Wrong cloth vertices: {metrics.get('clothVertexCount')}")
    require(metrics.get("clothTriangleCount") == 512, f"Wrong cloth triangles: {metrics.get('clothTriangleCount')}")
    require(metrics.get("clothCull") is False, "Cloth must have double-sided rendering (cull=false)")
    require(_is_positive_integer(captures.get("cloth_start", {}).get("visiblePixels")), "Cloth start invisible")
    require(_is_positive_integer(captures.get("cloth_billow", {}).get("visiblePixels")), "Cloth billow invisible")
    require(_is_positive_integer(captures.get("cloth_pause", {}).get("visiblePixels")), "Cloth pause invisible")
    require(_is_positive_integer(captures.get("cloth_wire", {}).get("visiblePixels")), "Cloth wire invisible")
    require(_is_exact_integer(captures.get("cloth_wire", {}).get("submittedVertices"), 512 * 6),
            "Cloth wire must submit 6 vertices/triangle")

    # Continuity & lifecycle
    require(continuity.get("pauseStable") is True, "Cloth advanced while paused")
    require(_is_exact_integer(continuity.get("managerActiveCountAfterDrain"), 0),
            "Cloth retained manager slots after drain")
    require(_is_exact_integer(captures.get("cloth_expired", {}).get("visiblePixels"), 0),
            "Expired cloth had visible pixels")
    require(_is_exact_integer(captures.get("cloth_expired", {}).get("submittedVertices"), 0),
            "Expired cloth submitted vertices")

    # Steady-state allocation validation
    verify_benchmark_consumer_allocation(data)

    # Workloads verification (Section 6.1)
    workloads = data.get("workloads", {})
    require("single" in workloads, "Missing 'single' workload telemetry")
    verify_mixed_workload(data)
    for run in data["workloads"]["standard_mixed"]["runs"]:
        print(f"[WORKLOAD MIXED] {run['id']}: "
              f"solveP95={run['solveMsP95']:.3f}ms (<=3.0), "
              f"publishP95={run['publishMsP95']:.3f}ms (<=1.0), "
              f"submitP95={run['submitMsP95']:.3f}ms (<=2.0)", flush=True)

    # Image file validation
    for filename in REQUIRED_IMAGES:
        path = out / filename
        require(path.is_file() and path.stat().st_size > 500, f"Missing client capture: {filename}")
        width, height, pixels = parse_verified_png(path)
        require((width, height) == (768, 512), f"Wrong capture size: {filename}")
        visible = CLIENT.PNG.count_visible_pixels(pixels)
        if filename == "mesh_cloth_expired.png":
            require(visible == 0, f"Expected 0 visible pixels in {filename}, got {visible}")
        else:
            require(visible > 0, f"Expected visible pixels in {filename}, got 0")

    # Optional baseline image comparison
    if baseline_dir and baseline_dir.is_dir():
        failed_images = []
        for filename in REQUIRED_IMAGES:
            base_img = baseline_dir / filename
            cur_img = out / filename
            if base_img.is_file():
                diff_path = out / f"diff-{filename}"
                diff_count = save_image_diff(base_img, cur_img, diff_path)
                if diff_count > 0:
                    print(f"Image comparison {filename}: DIFFERENT ({diff_count} pixels, saved {diff_path})", flush=True)
                    failed_images.append((filename, diff_count, diff_path))
                else:
                    if diff_path.is_file():
                        diff_path.unlink()
        require(not failed_images, f"Baseline comparison failed on {len(failed_images)} images: {failed_images}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--timeout", type=int, default=180)
    parser.add_argument("--baseline", default=None, help="Optional baseline directory to compare against")
    parser.add_argument("--verify-only", type=Path, metavar="REPORT_DIRECTORY",
                        help="Verify an existing result.json and captures without starting a client (P3)")
    args = parser.parse_args()
    if args.verify_only is not None:
        out = args.verify_only
        data = json.loads((out / "result.json").read_text(encoding="utf-8"))
    else:
        out = ROOT / "runtime/build/reports/dynamic-mesh-probe"
        data = CLIENT.run_client(out, "vdfrunrender.dynamicMeshProbe", REQUIRED_IMAGES, args.timeout, "VfxMeshProbe")
    baseline_path = Path(args.baseline) if args.baseline else None
    verify_result(out, data, baseline_path)
    print(f"Dynamic mesh probe verified: {out}", flush=True)


if __name__ == "__main__":
    main()
