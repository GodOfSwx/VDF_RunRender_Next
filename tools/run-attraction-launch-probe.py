#!/usr/bin/env python3
"""Render and verify the Core attraction, charge, and directional launch example."""
from __future__ import annotations

import argparse
import importlib.util
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
STAGES = ("gather", "charge", "release", "launch", "flight", "expired")
REQUIRED_IMAGES = tuple(f"attraction_launch_{stage}.png" for stage in STAGES)
_spec = importlib.util.spec_from_file_location("trajectory_client", ROOT / "tools/run-trajectory-bending-probe.py")
CLIENT = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(CLIENT)


def verify_result(out: Path, data: dict):
    assert data.get("success") is True, data.get("failure", "No successful probe result")
    assert data.get("backend") == "CPU" and data.get("renderPipeline") == "vanilla", "Wrong probe backend/pipeline"
    captures = data.get("captures", {})
    for stage in STAGES[:-1]:
        capture = captures.get(stage, {})
        assert capture.get("visiblePixels", 0) > 0 and capture.get("submittedVertices", 0) > 0, (
            f"{stage}: no rendered effect"
        )
        assert capture.get("profilerFrameFailed") is False, f"{stage}: render frame failed"
    gather = captures["gather"].get("metrics", {})
    charge = captures["charge"].get("metrics", {})
    release = captures.get("release", {}).get("metrics", {})
    assert gather.get("gatherCount", 0) == charge.get("gatherCount") == 32, "Gather cohort changed before charge"
    for metrics in (gather, charge):
        assert all(CLIENT.finite(metrics.get(key)) for key in ("meanGatherRadius", "chargeScale")), "Missing gather/charge metrics"
        assert metrics.get("launchPresent") is False, "Launch appeared before the charge ended"
    assert charge["meanGatherRadius"] < .85 * gather["meanGatherRadius"], "Attraction did not contract the cohort"
    assert charge["chargeScale"] > 1.5 * gather["chargeScale"] > 0, "Charge orb did not grow"

    assert release.get("launchPresent") is True, "Launch head missing at release"
    assert release.get("gatherCount", 0) == 0, "Gather particles lingered at release"
    assert release.get("launchZ", 1.0) == 0.0, "Launch head did not start at origin at release"

    launch = captures["launch"].get("metrics", {})
    flight = captures["flight"].get("metrics", {})
    assert launch.get("gatherCount", 0) == 0, "Gather particles lingered into launch phase"
    assert flight.get("gatherCount", 0) == 0, "Gather particles lingered into flight phase"
    assert launch.get("launchPresent") is True and flight.get("launchPresent") is True, "Launch head is missing"
    assert CLIENT.finite(launch.get("launchZ")) and CLIENT.finite(flight.get("launchZ")), "Missing launch position"
    assert flight["launchZ"] > launch["launchZ"] + 1 and launch["launchZ"] > 0, "Head did not launch along +Z"
    assert flight.get("launchTrailPoints", 0) > 1 and captures["flight"].get("submittedRibbons", 0) > 0, (
        "Launch trail was not recorded and submitted"
    )
    continuity = data.get("continuity", {})
    assert continuity.get("compressionScaleContracted") is True, "Core compression pulse did not contract scale"
    assert continuity.get("handoffCoincident") is True, "Handoff was not cleanly coincident in position/scale"
    assert continuity.get("handoffPosDeltaX", 1.0) < 1e-4, "Handoff X deviated"
    assert continuity.get("handoffPosDeltaY", 1.0) < 1e-4, "Handoff Y deviated"
    assert continuity.get("handoffPosDeltaZ", 1.0) < 1e-4, "Handoff Z deviated"
    assert continuity.get("handoffScaleDelta", 1.0) < 0.02, "Handoff scale deviated"
    assert continuity.get("gatherCohortExpiredAfterRelease") is True, "Gather cohort did not expire after release"
    assert continuity.get("pausedStateStable") is True, "Pause changed the effect"
    lifecycle = data.get("lifecycle", {})
    assert lifecycle.get("coreStatus") == "COMPLETED" and lifecycle.get("managerActiveCount") == 0 \
        and lifecycle.get("managerFailureCount") == 0, "Effect did not finish naturally"
    expired = captures.get("expired", {})
    assert expired.get("particleCount") == 0 and expired.get("submittedVertices") == 0 \
        and expired.get("visiblePixels") == 0, "Expired effect retained geometry"
    for stage, filename in zip(STAGES, REQUIRED_IMAGES):
        path = out / filename
        assert path.is_file() and path.stat().st_size > 500, f"Missing client capture: {filename}"
        width, height, pixels = CLIENT.PNG.parse_png(path)
        assert (width, height) == (768, 512), f"Wrong capture size: {filename}"
        visible = CLIENT.PNG.count_visible_pixels(pixels)
        assert visible == 0 if stage == "expired" else visible > 0, f"Unexpected capture pixels: {filename}"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--timeout", type=int, default=180)
    args = parser.parse_args()
    out = ROOT / "runtime/build/reports/attraction-launch-probe"
    data = CLIENT.run_client(out, "vdfrunrender.attractionLaunchProbe", REQUIRED_IMAGES, args.timeout, "VfxGatherProbe")
    verify_result(out, data)
    print(f"Attraction launch probe verified: {out}", flush=True)


if __name__ == "__main__":
    main()
