#!/usr/bin/env python3
"""Port nhóm Dễ: run and verify the real-client BasicGeometryRenderProbe.

Renders PYRAMID/CONE/ANNULUS/ARC_BLADE/RING_SHELL through the real
BasicRenderBackend (vanilla pipeline, CPU backend) and verifies captures,
visibility, submitted vertices and frame health. Fails (exit != 0) on any
missing capture, invisible geometry, zero submitted vertices or a failed frame.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
_spec = importlib.util.spec_from_file_location("trajectory_client", ROOT / "tools/run-trajectory-bending-probe.py")
CLIENT = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(CLIENT)

REQUIRED_IMAGES = (
    "geometry_pyramid.png", "geometry_cone.png", "geometry_annulus.png",
    "geometry_arc_blade.png", "geometry_ring_shell.png",
)
CASES = ("pyramid", "cone", "annulus", "arc_blade", "ring_shell")
# Independent contract for the fixed fixtures in BasicGeometryRenderProbe.
# Values are (selected detail, colored vertices), not numbers supplied by a report.
EXPECTED = {"pyramid": (0, 20), "cone": (12, 96), "annulus": (32, 128),
            "arc_blade": (0, 576), "ring_shell": (0, 768)}


def require(condition: bool, message: str):
    if not condition:
        raise ValueError(message)


def verify_result(out: Path, data: dict):
    require(isinstance(data, dict), "Probe report must be an object")
    require(data.get("success") is True, data.get("failure", "No successful probe result"))
    require(data.get("backend") == "CPU" and data.get("renderPipeline") == "vanilla", "Wrong backend/pipeline")
    require(data.get("qualityMode") == "AUTO", "Expected quality AUTO")
    captures = data.get("captures", {})
    require(isinstance(captures, dict), "Missing capture objects")
    for case in CASES:
        cap = captures.get(case, {})
        require(isinstance(cap, dict), f"{case}: missing capture object")
        for field in ("visiblePixels", "submittedVertices", "expectedVertices", "selectedDetail", "reservedVertices"):
            require(type(cap.get(field)) is int, f"{case}: {field} must be an integer, excluding boolean")
        detail, count = EXPECTED[case]
        require(cap["visiblePixels"] > 0, f"{case}: invisible geometry")
        require(cap["selectedDetail"] == detail, f"{case}: incorrect selected detail")
        require(cap["expectedVertices"] == count, f"{case}: incorrect expected vertices")
        require(cap["submittedVertices"] == count, f"{case}: incorrect submitted vertices")
        require(cap["reservedVertices"] == count, f"{case}: incorrect reserved vertices")
        require(cap.get("admitted") is True, f"{case}: component not admitted")
        require(cap.get("profilerFrameFailed") is False, f"{case}: render frame failed")
    for filename in REQUIRED_IMAGES:
        path = out / filename
        require(path.is_file() and path.stat().st_size > 500, f"Missing capture: {filename}")
        try:
            width, height, pixels = CLIENT.PNG.parse_png(path)
            visible = CLIENT.PNG.count_visible_pixels(pixels)
        except Exception as failure:
            raise ValueError(f"Invalid capture: {filename}") from failure
        require((width, height) == (768, 512), f"Wrong capture size: {filename}")
        require(visible > 0, f"Expected visible pixels in {filename}, got 0")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--timeout", type=int, default=300)
    parser.add_argument("--verify-only", type=Path, metavar="REPORT_DIRECTORY",
                        help="Verify an existing result.json and captures without starting a client")
    args = parser.parse_args()
    if args.verify_only is not None:
        out = args.verify_only
        data = json.loads((out / "result.json").read_text(encoding="utf-8"))
    else:
        out = ROOT / "runtime/build/reports/basic-geometry-probe"
        data = CLIENT.run_client(out, "vdfrunrender.basicGeometryProbe", REQUIRED_IMAGES, args.timeout, "VfxGeomProbe")
    verify_result(out, data)
    print(f"Basic geometry probe verified: {out}", flush=True)


if __name__ == "__main__":
    main()
