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
    if not (data.get("success") is True):
        raise AssertionError(data.get("failure", "No successful probe result"))
    if not (data.get("backend") == "CPU" and data.get("renderPipeline") == "vanilla"):
        raise AssertionError("Wrong probe backend/pipeline")
    captures = data.get("captures", {})
    for stage in STAGES[:-1]:
        capture = captures.get(stage, {})
        if not (capture.get("visiblePixels", 0) > 0 and capture.get("submittedVertices", 0) > 0):
            raise AssertionError(f"{stage}: no rendered effect")
        if not (capture.get("profilerFrameFailed") is False):
            raise AssertionError(f"{stage}: render frame failed")
    gather = captures["gather"].get("metrics", {})
    charge = captures["charge"].get("metrics", {})
    release = captures.get("release", {}).get("metrics", {})
    if not (gather.get("gatherCount", 0) == charge.get("gatherCount") == 32):
        raise AssertionError("Gather cohort changed before charge")
    for metrics in (gather, charge):
        if not (all(CLIENT.finite(metrics.get(key)) for key in ("meanGatherRadius", "chargeScale"))):
            raise AssertionError("Missing gather/charge metrics")
        if not (metrics.get("launchPresent") is False):
            raise AssertionError("Launch appeared before the charge ended")
    if not (charge["meanGatherRadius"] < .85 * gather["meanGatherRadius"]):
        raise AssertionError("Attraction did not contract the cohort")
    if not (charge["chargeScale"] > 1.5 * gather["chargeScale"] > 0):
        raise AssertionError("Charge orb did not grow")

    if not (release.get("launchPresent") is True):
        raise AssertionError("Launch head missing at release")
    if not (release.get("gatherCount", 0) == 0):
        raise AssertionError("Gather particles lingered at release")
    if not (release.get("launchZ", 1.0) == 0.0):
        raise AssertionError("Launch head did not start at origin at release")

    launch = captures["launch"].get("metrics", {})
    flight = captures["flight"].get("metrics", {})
    if not (launch.get("gatherCount", 0) == 0):
        raise AssertionError("Gather particles lingered into launch phase")
    if not (flight.get("gatherCount", 0) == 0):
        raise AssertionError("Gather particles lingered into flight phase")
    if not (launch.get("launchPresent") is True and flight.get("launchPresent") is True):
        raise AssertionError("Launch head is missing")
    if not (CLIENT.finite(launch.get("launchZ")) and CLIENT.finite(flight.get("launchZ"))):
        raise AssertionError("Missing launch position")
    if not (flight["launchZ"] > launch["launchZ"] + 1 and launch["launchZ"] > 0):
        raise AssertionError("Head did not launch along +Z")
    if not (flight.get("launchTrailPoints", 0) > 1 and captures["flight"].get("submittedRibbons", 0) > 0):
        raise AssertionError("Launch trail was not recorded and submitted")
    continuity = data.get("continuity", {})
    if not (continuity.get("compressionScaleContracted") is True):
        raise AssertionError("Core compression pulse did not contract scale")
    if not (continuity.get("handoffCoincident") is True):
        raise AssertionError("Handoff was not cleanly coincident in position/scale")
    if not (continuity.get("handoffPosDeltaX", 1.0) < 1e-4):
        raise AssertionError("Handoff X deviated")
    if not (continuity.get("handoffPosDeltaY", 1.0) < 1e-4):
        raise AssertionError("Handoff Y deviated")
    if not (continuity.get("handoffPosDeltaZ", 1.0) < 1e-4):
        raise AssertionError("Handoff Z deviated")
    if not (continuity.get("handoffScaleDelta", 1.0) < 0.02):
        raise AssertionError("Handoff scale deviated")
    if not (continuity.get("gatherCohortExpiredAfterRelease") is True):
        raise AssertionError("Gather cohort did not expire after release")
    if not (continuity.get("pausedStateStable") is True):
        raise AssertionError("Pause changed the effect")
    lifecycle = data.get("lifecycle", {})
    if not (lifecycle.get("coreStatus") == "COMPLETED" and lifecycle.get("managerActiveCount") == 0 \
        and lifecycle.get("managerFailureCount") == 0):
        raise AssertionError("Effect did not finish naturally")
    expired = captures.get("expired", {})
    if not (expired.get("particleCount") == 0 and expired.get("submittedVertices") == 0 \
        and expired.get("visiblePixels") == 0):
        raise AssertionError("Expired effect retained geometry")
    for stage, filename in zip(STAGES, REQUIRED_IMAGES):
        path = out / filename
        if not (path.is_file() and path.stat().st_size > 500):
            raise AssertionError(f"Missing client capture: {filename}")
        width, height, pixels = CLIENT.PNG.parse_png(path)
        if not ((width, height) == (768, 512)):
            raise AssertionError(f"Wrong capture size: {filename}")
        visible = CLIENT.PNG.count_visible_pixels(pixels)
        if not (visible == 0 if stage == "expired" else visible > 0):
            raise AssertionError(f"Unexpected capture pixels: {filename}")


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
