#!/usr/bin/env python3
"""K2: run and verify the real-client authored-tear probe (plan §15.6).

The probe (MeshTearRenderProbe) drives a 9x9 pinned cloth with authored
tear_strain 1.5 under a fixed fixture force until physics exceeds the
threshold, then validates topology, captures, pause, checkpoints and the
legacy-law rejection. This verifier FAILS (non-zero exit) on any violation,
including missing metrics, no-op tears and false success.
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

REQUIRED_IMAGES = ("tear_pre.png", "tear_post.png", "tear_interp.png")


def require(condition: bool, message: str) -> None:
    """P3: explicit raise (never assert) so `python -O` cannot strip verification."""
    if not condition:
        raise ValueError(message)


def verify_result(out: Path, data: dict):
    require(data.get("success") is True, str(data.get("failure", "No successful probe result")))
    require(data.get("backend") == "CPU" and data.get("renderPipeline") == "vanilla", "Wrong probe backend/pipeline")

    metrics = data.get("metrics", {})
    captures = data.get("captures", {})

    # Tear actually happened through physics
    pre_v, post_v = metrics.get("preVertexCount"), metrics.get("postVertexCount")
    require(isinstance(pre_v, int) and pre_v == 81, f"preVertexCount must be 81, got {pre_v!r}")
    require(isinstance(post_v, int) and post_v > 81, f"Tear must duplicate vertices (81 -> more), got {post_v!r}")
    require(isinstance(metrics.get("ticksToTear"), int) and 0 <= metrics["ticksToTear"] < 60,
            f"ticksToTear invalid: {metrics.get('ticksToTear')!r}")
    require(metrics.get("preTopologyRevision", 0) < metrics.get("postTopologyRevision", -1),
            "Topology revision must advance across the sever")
    require(metrics.get("indicesAndBoundsValid") is True, "Index/bounds validation missing")

    # Control: authored 0 disables tearing under the same force
    require(metrics.get("controlVertexCount") == 81,
            f"Control cloth must not tear, got {metrics.get('controlVertexCount')!r}")

    # Pause stability + checkpoint continuation
    require(metrics.get("pauseStable") is True, "Pause did not hold state")
    require(metrics.get("postTearCheckpointContinuationExact") is True, "Post-tear continuation diverged")
    require(metrics.get("preTearVertexCountAfterRestore") == 81, "Pre-tear restore wrong topology")

    # Negative: old-law checkpoint rejected with the right code, state intact
    require(metrics.get("legacyCheckpointRejected") is True, "Schema-9 checkpoint was not rejected")

    # Cleanup
    require(metrics.get("managerActiveCountAfterDrain") == 0, "Manager retained slots after drain")

    # Captures: visible pre/post, and interpolated frame exists
    for name in ("tear_pre", "tear_post"):
        cap = captures.get(name, {})
        require(cap.get("visiblePixels", 0) > 0, f"{name} invisible")
        require(cap.get("profilerFrameFailed") is False, f"{name} frame failed")
    require("tear_interp" in captures, "Missing interpolated-frame capture")

    # Image files on disk, correct size
    for filename in REQUIRED_IMAGES:
        path = out / filename
        require(path.is_file() and path.stat().st_size > 500, f"Missing capture file: {filename}")
        width, height, pixels = CLIENT.PNG.parse_png(path)
        require((width, height) == (768, 512), f"Wrong capture size: {filename}")
        visible = CLIENT.PNG.count_visible_pixels(pixels)
        require(visible > 0, f"Expected visible pixels in {filename}, got 0")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--timeout", type=int, default=300)
    parser.add_argument("--verify-only", type=Path, metavar="REPORT_DIRECTORY",
                        help="Verify an existing result.json and captures without starting a client (P3)")
    args = parser.parse_args()
    if args.verify_only is not None:
        out = args.verify_only
        data = json.loads((out / "result.json").read_text(encoding="utf-8"))
    else:
        out = ROOT / "runtime/build/reports/mesh-tear-probe"
        data = CLIENT.run_client(out, "vdfrunrender.meshTearProbe", REQUIRED_IMAGES, args.timeout, "VfxTearProbe")
    verify_result(out, data)
    print(f"Mesh tear probe verified: {out}", flush=True)


if __name__ == "__main__":
    main()
