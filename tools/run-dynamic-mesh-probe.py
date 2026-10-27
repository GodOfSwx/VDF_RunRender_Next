#!/usr/bin/env python3
"""Render and verify the Dynamic Mesh subsystem (continuous tubular rods and fixed-grid cloth)."""
from __future__ import annotations

import argparse
import importlib.util
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REQUIRED_IMAGES = (
    "mesh_whip_start.png", "mesh_whip_curl.png",
    "mesh_cloth_start.png", "mesh_cloth_billow.png", "mesh_cloth_pause.png", "mesh_cloth_wire.png", "mesh_cloth_expired.png"
)
_spec = importlib.util.spec_from_file_location("trajectory_client", ROOT / "tools/run-trajectory-bending-probe.py")
CLIENT = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(CLIENT)


def save_image_diff(base_path: Path, cur_path: Path, diff_path: Path) -> int:
    w1, h1, px1 = CLIENT.PNG.parse_png(base_path)
    w2, h2, px2 = CLIENT.PNG.parse_png(cur_path)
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



def require(condition: bool, message: str) -> None:
    """P3: explicit raise (never assert) so `python -O` cannot strip verification."""
    if not condition:
        raise ValueError(message)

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
    require(captures.get("whip_start", {}).get("visiblePixels", 0) > 0, "Whip start invisible")
    require(captures.get("whip_curl", {}).get("visiblePixels", 0) > 0, "Whip curl invisible")

    # Cloth verification
    require(metrics.get("clothVertexCount") == 289, f"Wrong cloth vertices: {metrics.get('clothVertexCount')}")
    require(metrics.get("clothTriangleCount") == 512, f"Wrong cloth triangles: {metrics.get('clothTriangleCount')}")
    require(metrics.get("clothCull") is False, "Cloth must have double-sided rendering (cull=false)")
    require(captures.get("cloth_start", {}).get("visiblePixels", 0) > 0, "Cloth start invisible")
    require(captures.get("cloth_billow", {}).get("visiblePixels", 0) > 0, "Cloth billow invisible")
    require(captures.get("cloth_pause", {}).get("visiblePixels", 0) > 0, "Cloth pause invisible")
    require(captures.get("cloth_wire", {}).get("visiblePixels", 0) > 0, "Cloth wire invisible")
    require(captures.get("cloth_wire", {}).get("submittedVertices") == 512 * 6, "Cloth wire must submit 6 vertices/triangle")

    # Continuity & lifecycle
    require(continuity.get("pauseStable") is True, "Cloth advanced while paused")
    require(continuity.get("managerActiveCountAfterDrain") == 0, "Cloth retained manager slots after drain")
    require(captures.get("cloth_expired", {}).get("visiblePixels") == 0, "Expired cloth had visible pixels")
    require(captures.get("cloth_expired", {}).get("submittedVertices") == 0, "Expired cloth submitted vertices")

    # Steady-state allocation validation
    steady_alloc = data.get("steadyStateHeapAllocationsBytes")
    require(steady_alloc == 0, f"Steady-state mesh heap allocation must be 0 bytes, got {steady_alloc}")

    # Workloads verification (Section 6.1)
    workloads = data.get("workloads", {})
    require("single" in workloads, "Missing 'single' workload telemetry")
    require("standard_mixed" in workloads, "Missing 'standard_mixed' workload telemetry")

    mixed = workloads["standard_mixed"]
    require(mixed.get("clothCount") == 10 and mixed.get("whipCount") == 20, "Standard mixed count mismatch")
    require(12000 <= mixed.get("activeTriangles", 0) <= 13500, f"Unexpected triangle count: {mixed.get('activeTriangles')}")
    require(36000 <= mixed.get("activeCorners", 0) <= 40000, f"Unexpected corner count: {mixed.get('activeCorners')}")
    for metric in ("solveMsP95", "publishMsP95", "submitMsP95"):
        value = mixed.get(metric)
        require(isinstance(value, (int, float)) and value > 0 and value == value and value != float("inf"),
            f"Invalid {metric}: {value!r} (missing/NaN/invalid metrics are hard failures)")
    print(f"[WORKLOAD MIXED] solveMsP95={mixed['solveMsP95']:.3f}ms (target <= 3.0ms), "
          f"publishMsP95={mixed['publishMsP95']:.3f}ms (target <= 1.0ms), "
          f"submitMsP95={mixed['submitMsP95']:.3f}ms (target <= 2.0ms)", flush=True)
    # H1: performance budgets are HARD gates — a mixed scene exceeding the
    # solve/publish/submit budget fails the probe with a non-zero exit. The
    # correctness gates above stay independent from performance.
    require(mixed["solveMsP95"] <= 3.0,
        f"Solve p95 exceeded 3.0 ms budget: {mixed['solveMsP95']} ms — performance FAIL")
    require(mixed["publishMsP95"] <= 1.0,
        f"Publish p95 exceeded 1.0 ms budget: {mixed['publishMsP95']} ms — performance FAIL")
    require(mixed["submitMsP95"] <= 2.0,
        f"Submit p95 exceeded 2.0 ms budget: {mixed['submitMsP95']} ms — performance FAIL")

    # Image file validation
    for filename in REQUIRED_IMAGES:
        path = out / filename
        require(path.is_file() and path.stat().st_size > 500, f"Missing client capture: {filename}")
        width, height, pixels = CLIENT.PNG.parse_png(path)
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
