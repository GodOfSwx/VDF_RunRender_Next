#!/usr/bin/env python3
"""G2 (GLM-HANDOFF-PLAN): run and verify the geometry-plane render probe.

Renders ANNULUS / ARC_BLADE / RING_SHELL in all three planes (XY / XZ / YZ)
through instances admitted by the NORMAL path (registry validate → manager
playDefinition) and drawn by the real BasicRenderBackend via SceneRenderProbe.

Verification uses an INDEPENDENT oracle table (topology §4.1 formulas), not
values the report supplies for itself. Visual acceptance of plane orientation
is a separate review step; this tool checks admission, counts, budget
reservation, frame health and capture integrity only.

``--verify-only`` re-verifies an existing report directory without starting
a client, deleting anything, or looking for Java. Importing this module has
no side effects.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

_spec = importlib.util.spec_from_file_location("trajectory_client", ROOT / "tools/run-trajectory-bending-probe.py")
CLIENT = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(CLIENT)
PNG = CLIENT.PNG  # shared PNG parser used by the other probe launchers

GEOMETRIES = ("annulus", "arc", "shell")
PLANES = ("XY", "XZ", "YZ")
CASES = tuple(f"{g}_{p}" for g in GEOMETRIES for p in PLANES)
REQUIRED_IMAGES = tuple(f"geometry_plane_{c}.png" for c in CASES)

# Independent oracle (G2 step 2). Counts derive from the fixed §4.1 topology:
#   annulus S=32 → 32 quads → 128 color vertices (detail 32)
#   arc: R=1, W=0.5, start 30°, sweep 210°, S=24, B=2, taper 0.15/0, thickness 0.05
#        solid caps: start tapered (Cs=0), end full width (Ce=1) →
#        2SB + 2S + B·1 = 96 + 48 + 2 = 146 quads → 584 vertices (detail 0)
#   shell: TORUS R=1, W=0.5, H=0.3, ring 16 × profile 4 → 64 quads → 256 (detail 0)
# Camera directions face each plane head-on to avoid viewing thin edges.
FIXTURES = {
    "annulus_XY": {"detail": 32, "vertices": 128},
    "annulus_XZ": {"detail": 32, "vertices": 128},
    "annulus_YZ": {"detail": 32, "vertices": 128},
    "arc_XY": {"detail": 0, "vertices": 584},
    "arc_XZ": {"detail": 0, "vertices": 584},
    "arc_YZ": {"detail": 0, "vertices": 584},
    "shell_XY": {"detail": 0, "vertices": 256},
    "shell_XZ": {"detail": 0, "vertices": 256},
    "shell_YZ": {"detail": 0, "vertices": 256},
}


def require(condition, message: str) -> None:
    """Explicit raise only — `python -O` must never strip verification."""
    if not condition:
        raise ValueError(message)


def _integer(value) -> bool:
    return type(value) is int


def verify_result(out: Path, data: dict) -> None:
    require(isinstance(data, dict), "Probe report must be an object")
    require(data.get("success") is True, str(data.get("failure", "No successful probe result")))
    require(data.get("backend") == "CPU", f"Wrong backend: {data.get('backend')!r}")
    require(data.get("renderPipeline") == "vanilla", f"Wrong pipeline: {data.get('renderPipeline')!r}")
    require(data.get("qualityMode") == "AUTO", f"Expected quality AUTO: {data.get('qualityMode')!r}")
    require(isinstance(data.get("runId"), str) and data["runId"], "Report must carry a runId")
    cases = data.get("cases", {})
    require(isinstance(cases, dict), "Missing cases object")
    require(set(cases.keys()) == set(CASES),
            f"case set mismatch: missing={sorted(set(CASES) - set(cases))} "
            f"extra={sorted(set(cases) - set(CASES))} — a report must carry exactly the 9 case/plane entries, no duplicates")

    for case in CASES:
        entry = cases[case]
        require(isinstance(entry, dict), f"{case}: missing case object")
        geometry, plane = case.rsplit("_", 1)
        # Report kinds come straight from Java: ANNULUS / ARC_BLADE / RING_SHELL.
        expected_kind = "ARC_BLADE" if geometry == "arc" else "RING_SHELL" if geometry == "shell" else "ANNULUS"
        require(entry.get("geometry") == expected_kind,
                f"{case}: wrong geometry kind {entry.get('geometry')!r} (expected {expected_kind})")
        require(entry.get("plane") == plane, f"{case}: wrong plane {entry.get('plane')!r}")
        require(entry.get("seed") == 499, f"{case}: seed must be 499, got {entry.get('seed')!r}")
        require(entry.get("admitted") is True, f"{case}: not admitted by AUTO quality")
        require(entry.get("profilerFrameFailed") is False, f"{case}: render frame failed")

        for field in ("visiblePixels", "submittedVertices", "reservedVertices", "selectedDetail"):
            require(_integer(entry.get(field)), f"{case}: {field} must be a real int, excluding boolean")

        oracle = FIXTURES[case]
        require(entry["selectedDetail"] == oracle["detail"],
                f"{case}: selectedDetail {entry['selectedDetail']} != oracle {oracle['detail']}")
        require(entry["submittedVertices"] == oracle["vertices"],
                f"{case}: submittedVertices {entry['submittedVertices']} != oracle {oracle['vertices']}")
        require(entry["reservedVertices"] == oracle["vertices"],
                f"{case}: reservedVertices {entry['reservedVertices']} under-reserved vs oracle {oracle['vertices']}")
        require(entry["visiblePixels"] > 0, f"{case}: invisible geometry (visiblePixels=0)")

        camera = entry.get("camera")
        require(isinstance(camera, list) and len(camera) == 3
                and all(math.isfinite(c) for c in camera), f"{case}: camera must be a finite [x,y,z]")

    # Captures on disk: present, structurally valid PNG, non-uniform content.
    for case in CASES:
        name = f"geometry_plane_{case}.png"
        path = out / name
        require(path.is_file(), f"Missing capture: {name}")
        require(path.stat().st_size > 500, f"Capture too small: {name}")
        # Explicit signature check BEFORE the shared parser: that parser guards
        # its signature with a bare assert, which `python -O` strips — a wrong
        # signature would then decode garbage as "valid". This require() holds
        # in every interpreter mode.
        require(path.read_bytes()[:8] == b"\x89PNG\r\n\x1a\n",
                f"Invalid PNG signature in capture: {name}")
        try:
            width, height, pixels = PNG.parse_png(path)
        except Exception as failure:
            raise ValueError(f"Invalid or undecodable capture (png decode): {name}") from failure
        require((width, height) == (768, 512), f"Wrong capture size: {name}")
        visible = PNG.count_visible_pixels(pixels)
        require(visible > 0, f"No visible pixels in decoded capture: {name} (content is blank)")


def fresh_run_directory() -> Path:
    """A UNIQUE, exclusively-created run directory. ``tempfile.mkdtemp`` is
    atomic at the filesystem level, so two launches — even frozen to the same
    clock second — can never share or pre-delete each other's evidence."""
    import tempfile
    parent = ROOT / "runtime/build/reports/geometry-plane-probe"
    parent.mkdir(parents=True, exist_ok=True)
    run = Path(tempfile.mkdtemp(prefix="run-", dir=parent))
    return run


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--timeout", type=int, default=300)
    parser.add_argument("--verify-only", type=Path, metavar="REPORT_DIRECTORY",
                        help="Verify an existing report without starting a client")
    args = parser.parse_args()

    if args.verify_only is not None:
        out = args.verify_only
        data = json.loads((out / "result.json").read_text(encoding="utf-8"))
    else:
        out = fresh_run_directory()
        data = CLIENT.run_client(out, "vdfrunrender.geometryPlaneProbe", REQUIRED_IMAGES, args.timeout, "VfxPlaneProbe")
    verify_result(out, data)
    print(f"Geometry plane probe verified: {out}", flush=True)


if __name__ == "__main__":
    main()
