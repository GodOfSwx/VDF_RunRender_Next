#!/usr/bin/env python3
"""K2: run and verify the real-client authored-tear probe (plan §15.6).

The probe (MeshTearRenderProbe) drives a 9x9 pinned cloth with authored
tear_strain 1.5 under a fixed fixture force until physics exceeds the
threshold, then records topology, actual geometry, captures, pause/resume,
restore and continuation evidence. This verifier FAILS (non-zero exit) on any
violation, including a stale success-only report, a no-op tear, mismatched
digests, a missing unrestored continuation oracle, or capture/PNG inconsistency.

Verification raises explicitly (never `assert`) so `python -O` cannot strip it.
"""
from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
import math
import struct
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
_spec = importlib.util.spec_from_file_location("trajectory_client", ROOT / "tools/run-trajectory-bending-probe.py")
CLIENT = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(CLIENT)

REQUIRED_IMAGES = ("tear_pre.png", "tear_post.png", "tear_interp.png", "tear_restored_pre.png",
                   "tear_wire_pre.png", "tear_wire_post.png",
                   "phase_before.png", "phase_transition_0.png", "phase_transition_1.png")
EVIDENCE_SCHEMA = "mesh-tear-probe/3"
DT = 0.025
PRE_VERTICES = 81
PRE_TRIANGLES = 128
MAX_TEAR_TICKS = 60
HORIZONS = (1, 4, 12)
CAPTURE_ORDER = (("tear_pre", 1.0), ("tear_post", 1.0), ("tear_interp", 0.5),
                 ("tear_restored_pre", 1.0))
SUBMISSION_ORDER = (("pre", 1.0), ("post", 1.0), ("interp", 0.5))


def require(condition: bool, message: str) -> None:
    """Explicit raise (never assert) so `python -O` cannot strip verification."""
    if not condition:
        raise ValueError(message)


def integer(value, path: str, minimum: int | None = None) -> int:
    require(isinstance(value, int) and not isinstance(value, bool),
            f"{path} must be an int (bool is not accepted), got {value!r}")
    if minimum is not None:
        require(value >= minimum, f"{path} must be >= {minimum}, got {value!r}")
    return value


def number(value, path: str) -> float:
    require(isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value),
            f"{path} must be a finite number, got {value!r}")
    return float(value)


def flag(value, path: str, expected: bool = True) -> None:
    require(value is expected, f"{path} must be exactly {expected}, got {value!r}")


def digest(value, path: str) -> str:
    require(isinstance(value, str) and len(value) == 64
            and all(char in "0123456789abcdef" for char in value),
            f"{path} must be a lowercase 64-char SHA-256, got {value!r}")
    return value


def f32(value, path: str) -> float:
    """The exact float32 cast Java applies to the published double coordinate."""
    number(value, path)
    return struct.unpack("f", struct.pack("f", value))[0]


def geometry_checks(checks, label: str, vertices: int, triangles: int) -> None:
    require(isinstance(checks, dict), f"{label}.geometryChecks must be an object")
    require(integer(checks.get("vertices"), f"{label}.geometryChecks.vertices") == vertices,
            f"{label}.geometryChecks.vertices must equal {vertices}, got {checks.get('vertices')!r}")
    require(integer(checks.get("triangles"), f"{label}.geometryChecks.triangles") == triangles,
            f"{label}.geometryChecks.triangles must equal {triangles}, got {checks.get('triangles')!r}")
    require(triangles > 0, f"{label} must publish live triangles")
    for key in ("triangleCountPositive", "indicesValid", "boundsFinite",
                "allVertexFloatsFinite", "positionsContained"):
        flag(checks.get(key), f"{label}.geometryChecks.{key}")
    for axis in ("X", "Y", "Z"):
        low = number(checks.get(f"min{axis}"), f"{label}.geometryChecks.min{axis}")
        high = number(checks.get(f"max{axis}"), f"{label}.geometryChecks.max{axis}")
        require(low <= high, f"{label}.geometryChecks has inverted {axis} bounds")
        flow = number(checks.get(f"floatMin{axis}"), f"{label}.geometryChecks.floatMin{axis}")
        fhigh = number(checks.get(f"floatMax{axis}"), f"{label}.geometryChecks.floatMax{axis}")
        # The JSON float fields are float32 values round-tripped through decimal text;
        # compare at float32 precision (the stored type), not the parsed double spelling.
        require(f32(flow, f"{label}.floatMin{axis}") == f32(low, f"{label}.min{axis}"),
                f"{label}.geometryChecks.floatMin{axis} is not the float cast of min{axis}")
        require(f32(fhigh, f"{label}.floatMax{axis}") == f32(high, f"{label}.max{axis}"),
                f"{label}.geometryChecks.floatMax{axis} is not the float cast of max{axis}")
        require(f32(flow, f"{label}.floatMin{axis}") <= f32(fhigh, f"{label}.floatMax{axis}"),
                f"{label}.geometryChecks has inverted float {axis} bounds")


def side(side_data, path: str) -> dict:
    require(isinstance(side_data, dict), f"{path} must be an object")
    effect_time = number(side_data.get("effectTime"), f"{path}.effectTime")
    core = digest(side_data.get("coreExportSha256"), f"{path}.coreExportSha256")
    current = digest(side_data.get("currentMeshSha256"), f"{path}.currentMeshSha256")
    previous = digest(side_data.get("previousMeshSha256"), f"{path}.previousMeshSha256")
    return {
        "effectTime": effect_time,
        "core": core,
        "current": current,
        "previous": previous,
        "vertices": integer(side_data.get("currentVertexCount"), f"{path}.currentVertexCount"),
        "triangles": integer(side_data.get("currentTriangleCount"), f"{path}.currentTriangleCount"),
    }


def verify_capture_submissions(captures: dict, metrics: dict) -> None:
    """The ACTUAL per-capture submission must be the topology its frame recorded.

    verify_captures only required a positive count here, so a capture that submitted
    the wrong number of mesh vertices still verified. Triangle fill submits 3 vertices
    per live triangle and DEBUG_LINES wire submits 6.
    """
    for name, triangle_key in (("tear_pre", "preTriangleCount"), ("tear_post", "postTriangleCount")):
        triangles = integer(metrics.get(triangle_key), f"metrics.{triangle_key}", 1)
        submitted = integer(captures[name].get("submittedVertices"),
                            f"captures.{name}.submittedVertices", 1)
        require(submitted == triangles * 3,
                f"captures.{name}.submittedVertices must be 3*metrics.{triangle_key} "
                f"({triangles * 3}), got {submitted!r}")

    # Phase captures render one frame of the new visit; its topology is the recorded
    # phase triangle count, so every capture must submit exactly 3 vertices each.
    phase = metrics.get("phaseVisit")
    require(isinstance(phase, dict), "missing phaseVisit self-loop evidence")
    phase_triangles = integer(phase.get("triangleCount"), "phaseVisit.triangleCount", 1)
    for name in ("phase_before", "phase_transition_0", "phase_transition_1"):
        submitted = integer(captures[name].get("submittedVertices"),
                            f"captures.{name}.submittedVertices", 1)
        require(submitted == phase_triangles * 3,
                f"captures.{name}.submittedVertices must be 3*metrics.phaseVisit.triangleCount "
                f"({phase_triangles * 3}), got {submitted!r}")


def verify_captures(out: Path, data: dict, metrics: dict) -> None:
    captures = data.get("captures")
    require(isinstance(captures, dict), "captures must be an object")
    expected_times = {
        "tear_pre": number(metrics.get("preEffectTime"), "metrics.preEffectTime"),
        "tear_post": number(metrics.get("checkpointEffectTime"), "metrics.checkpointEffectTime"),
        "tear_interp": number(metrics.get("checkpointEffectTime"), "metrics.checkpointEffectTime"),
        "tear_restored_pre": number(metrics.get("preEffectTime"), "metrics.preEffectTime"),
        "tear_wire_pre": number(metrics.get("preEffectTime"), "metrics.preEffectTime"),
        "tear_wire_post": number(metrics.get("checkpointEffectTime"), "metrics.checkpointEffectTime"),
        "phase_before": number(metrics["phaseVisit"].get("oldTime"), "metrics.phaseVisit.oldTime")
        if isinstance(metrics.get("phaseVisit"), dict) else 0.0,
        "phase_transition_0": number(metrics["phaseVisit"].get("transitionTime"),
                                     "metrics.phaseVisit.transitionTime")
        if isinstance(metrics.get("phaseVisit"), dict) else 0.0,
        "phase_transition_1": number(metrics["phaseVisit"].get("transitionTime"),
                                     "metrics.phaseVisit.transitionTime")
        if isinstance(metrics.get("phaseVisit"), dict) else 0.0,
    }
    expected_fractions = {
        "tear_pre": 1.0, "tear_post": 1.0, "tear_interp": 0.5, "tear_restored_pre": 1.0,
        "tear_wire_pre": 1.0, "tear_wire_post": 1.0,
        "phase_before": 1.0, "phase_transition_0": 0.0, "phase_transition_1": 1.0,
    }
    decoded_images = {}
    for name in expected_times:
        capture = captures.get(name)
        require(isinstance(capture, dict), f"Missing capture metadata: {name}")
        effect_time = number(capture.get("effectTime"), f"captures.{name}.effectTime")
        require(effect_time == expected_times[name],
                f"{name} effectTime {effect_time!r} does not match expected {expected_times[name]!r}")
        require(number(capture.get("fraction"), f"captures.{name}.fraction") == expected_fractions[name],
                f"{name} fraction must be {expected_fractions[name]}")
        visible = integer(capture.get("visiblePixels"), f"captures.{name}.visiblePixels", 1)
        integer(capture.get("submittedVertices"), f"captures.{name}.submittedVertices", 1)
        flag(capture.get("profilerFrameFailed"), f"captures.{name}.profilerFrameFailed", False)
        recorded = digest(capture.get("pngSha256"), f"captures.{name}.pngSha256")

        path = out / f"{name}.png"
        require(path.is_file() and path.stat().st_size > 500, f"Missing capture file: {name}.png")
        require(hashlib.sha256(path.read_bytes()).hexdigest() == recorded,
                f"{name}.png bytes do not match the recorded digest")
        width, height, pixels = CLIENT.PNG.parse_png(path)
        require((width, height) == (768, 512), f"Wrong capture size for {name}.png: {(width, height)!r}")
        decoded = CLIENT.PNG.count_visible_pixels(pixels)
        require(decoded == visible,
                f"{name}.png decoded visible pixels {decoded} != metadata {visible}")
        decoded_images[name] = pixels

    for filename in REQUIRED_IMAGES:
        require((out / filename).is_file(), f"Missing capture file: {filename}")

    verify_capture_submissions(captures, metrics)
    verify_wire_captures(captures, decoded_images, metrics)
    verify_phase_captures(captures, decoded_images, metrics)

    # Decoded content, not compressed bytes: the authored tear must visibly change
    # the pre/post image for this fixed fixture, the restored-pre render must be the
    # pre-tear state again, and interp==post is allowed because the topology
    # transition selects the current mesh.
    pre = decoded_images["tear_pre"]
    post = decoded_images["tear_post"]
    require(pre != post, "tear_pre and tear_post decoded RGBA are identical: no visible tear, stale image possible")
    require(decoded_images["tear_restored_pre"] == pre,
            "tear_restored_pre decoded RGBA does not match tear_pre for the same fixture/time")
    require(decoded_images["tear_interp"] == post,
            "tear_interp decoded RGBA does not match tear_post under the topology transition")


def verify_wire_captures(captures: dict, decoded_images: dict, metrics: dict) -> None:
    """Wire captures are vanilla DEBUG_LINES evidence; the exact edge oracle is separate."""
    for name, key, triangle_key in (("tear_wire_pre", "wireBeforeTear", "preTriangleCount"),
                                    ("tear_wire_post", "wireAfterTear", "postTriangleCount")):
        capture = captures.get(name)
        require(isinstance(capture, dict), f"Missing wire capture metadata: {name}")
        require(capture.get("mode") == "wireframe", f"captures.{name}.mode must be wireframe")
        live_triangles = integer(capture.get("liveTriangles"), f"captures.{name}.liveTriangles", 1)
        # The capture's live topology must be the frame the metrics recorded, and its
        # ACTUAL submission (not only the expected count) must be 6 line vertices each.
        metrics_triangles = integer(metrics.get(triangle_key), f"metrics.{triangle_key}")
        require(live_triangles == metrics_triangles,
                f"captures.{name}.liveTriangles must equal metrics.{triangle_key}")
        submitted_vertices = integer(capture.get("submittedVertices"),
                                     f"captures.{name}.submittedVertices", 1)
        require(submitted_vertices == live_triangles * 6,
                f"captures.{name}.submittedVertices must be 6*{live_triangles} line vertices")
        require(integer(capture.get("expectedSubmittedVertices"),
                        f"captures.{name}.expectedSubmittedVertices") == live_triangles * 6,
                f"captures.{name}.expectedSubmittedVertices must be 6*{live_triangles} line vertices")
        flag(capture.get("profilerFrameFailed"), f"captures.{name}.profilerFrameFailed", False)
        digest(capture.get("pngSha256"), f"captures.{name}.pngSha256")

        wire = metrics.get(key)
        require(isinstance(wire, dict), f"missing {key} ordered wire evidence")
        require(wire.get("label") == ("pre" if name == "tear_wire_pre" else "post"),
                f"{key}.label does not match its capture")
        require(number(wire.get("fraction"), f"{key}.fraction") == 1.0, f"{key}.fraction must be 1.0")
        flag(wire.get("placementZero"), f"{key}.placementZero")
        flag(wire.get("matchesPublishedEdges"), f"{key}.matchesPublishedEdges")
        flag(wire.get("allFinite"), f"{key}.allFinite")
        triangles = integer(wire.get("liveTriangles"), f"{key}.liveTriangles", 1)
        require(triangles == live_triangles, f"{key}.liveTriangles must match its capture")
        expected_vertices = triangles * 6
        require(integer(wire.get("expectedVertices"), f"{key}.expectedVertices") == expected_vertices,
                f"{key}.expectedVertices must be 6*{triangles}")
        require(integer(wire.get("vertexCount"), f"{key}.vertexCount") == expected_vertices,
                f"{key}.vertexCount must be exactly 6 vertices per live triangle")
        # The independent ordered-edge oracle and the actual submission must agree.
        require(digest(wire.get("actualWirePositionsSha256"), f"{key}.actualWirePositionsSha256")
                == digest(wire.get("expectedWirePositionsSha256"), f"{key}.expectedWirePositionsSha256"),
                f"{key}: submitted wire stream differs from the ordered published edge endpoints")
        # Wire drawn through vanilla must actually cover visible pixels.
        require(len(decoded_images[name]) > 0, f"{name} decoded no pixels")


def verify_phase_captures(captures: dict, decoded_images: dict, metrics: dict) -> None:
    phase = metrics.get("phaseVisit")
    require(isinstance(phase, dict), "missing phaseVisit self-loop evidence")
    old_visit = integer(phase.get("oldVisit"), "phaseVisit.oldVisit")
    new_visit = integer(phase.get("newVisit"), "phaseVisit.newVisit")
    require(old_visit != new_visit,
            f"phaseVisit.oldVisit and newVisit must differ (both {old_visit!r}): no cross-visit transition")
    require(integer(phase.get("primedVisit"), "phaseVisit.primedVisit") == old_visit,
            "phaseVisit.primedVisit must be the old visit the shared renderer cached")
    require(integer(phase.get("previousPublishedVisit"),
                    "phaseVisit.previousPublishedVisit") == old_visit,
            "phaseVisit.previousPublishedVisit must still be the old visit")
    require(integer(phase.get("currentPublishedVisit"),
                    "phaseVisit.currentPublishedVisit") == new_visit,
            "phaseVisit.currentPublishedVisit must follow the new effect visit")
    vertices = integer(phase.get("vertexCount"), "phaseVisit.vertexCount", 1)
    triangles = integer(phase.get("triangleCount"), "phaseVisit.triangleCount", 1)
    require(integer(phase.get("previousTopologyRevision"),
                    "phaseVisit.previousTopologyRevision")
            == integer(phase.get("currentTopologyRevision"), "phaseVisit.currentTopologyRevision"),
            "cross-visit precondition: topology revisions must be numerically repeated")
    flag(phase.get("poseDiffers"), "phaseVisit.poseDiffers")
    require(number(phase.get("poseDelta"), "phaseVisit.poseDelta") > 1e-3,
            "phaseVisit.poseDelta must prove the previous geometry really differs")
    old_time = number(phase.get("oldTime"), "phaseVisit.oldTime")
    transition_time = number(phase.get("transitionTime"), "phaseVisit.transitionTime")
    require(transition_time > old_time, "phaseVisit.transitionTime must be after oldTime")

    fractions = phase.get("fractions")
    require(isinstance(fractions, dict), "phaseVisit.fractions must be an object")
    signatures = set()
    for fraction, path in ((0.0, "0.0"), (0.5, "0.5"), (1.0, "1.0")):
        entry = fractions.get(path)
        require(isinstance(entry, dict), f"phaseVisit.fractions[{path}] is missing")
        require(number(entry.get("fraction"), f"phaseVisit.fractions[{path}].fraction") == fraction,
                f"phaseVisit.fractions[{path}].fraction must be {fraction}")
        flag(entry.get("matchesCurrentVisit"), f"phaseVisit.fractions[{path}].matchesCurrentVisit")
        flag(entry.get("allFinite"), f"phaseVisit.fractions[{path}].allFinite")
        require(integer(entry.get("expectedVertices"), f"phaseVisit.fractions[{path}].expectedVertices")
                == triangles * 3, f"phaseVisit.fractions[{path}] expected 3 vertices per live triangle")
        require(integer(entry.get("vertexCount"), f"phaseVisit.fractions[{path}].vertexCount")
                == triangles * 3, f"phaseVisit.fractions[{path}] must submit 3 vertices per live triangle")
        actual = digest(entry.get("actualPositionsSha256"),
                        f"phaseVisit.fractions[{path}].actualPositionsSha256")
        expected = digest(entry.get("expectedPositionsSha256"),
                          f"phaseVisit.fractions[{path}].expectedPositionsSha256")
        require(actual == expected,
                f"phaseVisit.fractions[{path}] submitted stream differs from the current visit")
        signatures.add(actual)
    # Every fraction must render the SAME current visit, never a blend with the old one.
    require(len(signatures) == 1,
            "phase transition fractions 0/0.5/1 must render the same current-visit positions")

    before = captures.get("phase_before")
    require(isinstance(before, dict), "Missing capture metadata: phase_before")
    # A cross-visit renderer must not still be drawing the primed old visit at either
    # captured fraction; the before image is a different state and must not be reused.
    transition_pixels = decoded_images["phase_transition_0"]
    require(transition_pixels == decoded_images["phase_transition_1"],
            "phase_transition_0 and phase_transition_1 decoded RGBA must be identical "
            "(both render the current visit)")
    before_pixels = decoded_images["phase_before"]
    require(before_pixels != transition_pixels,
            "phase_before decoded RGBA must differ from the transition frame "
            "(the primed old visit is not the new visit)")
    require(digest(phase.get("phaseBeforeCurrentMeshSha256"),
                   "phaseVisit.phaseBeforeCurrentMeshSha256")
            != digest(phase.get("transitionCurrentMeshSha256"),
                      "phaseVisit.transitionCurrentMeshSha256"),
            "phaseVisit: recorded old and transition current meshes must differ")



def verify_pins(metrics: dict, pre_vertices: int, post_vertices: int) -> None:
    """Original authored TOP_EDGE identities stay bit-fixed while the body moves/tears."""
    pins = metrics.get("topEdgePins")
    require(isinstance(pins, dict), "missing topEdgePins evidence")
    count = integer(pins.get("pinCount"), "topEdgePins.pinCount", 1)
    indices = pins.get("pinnedIndices")
    require(isinstance(indices, list) and len(indices) == count,
            "topEdgePins.pinnedIndices must list exactly pinCount indices")
    require(len(set(indices)) == count, "topEdgePins.pinnedIndices must be distinct")
    for index in indices:
        require(isinstance(index, int) and not isinstance(index, bool)
                and 0 <= index < min(pre_vertices, post_vertices),
                f"topEdgePins pinned index {index!r} outside the authored activation mesh")
    before_bits = digest(pins.get("beforePinnedBitsSha256"), "topEdgePins.beforePinnedBitsSha256")
    before_positions = pins.get("beforePinnedPositions")
    require(isinstance(before_positions, list) and len(before_positions) == count * 3,
            "topEdgePins.beforePinnedPositions must have 3 coordinates per pin")
    for value in before_positions:
        number(value, "topEdgePins.beforePinnedPositions[]")

    after = metrics.get("topEdgePinsAfterTear")
    require(isinstance(after, dict), "missing topEdgePinsAfterTear evidence")
    require(integer(after.get("pinCount"), "topEdgePinsAfterTear.pinCount") == count,
            "topEdgePinsAfterTear.pinCount must match the activation pin count")
    after_bits = digest(after.get("afterPinnedBitsSha256"), "topEdgePinsAfterTear.afterPinnedBitsSha256")
    require(after_bits == before_bits,
            "TOP_EDGE pinned coordinates drifted across the real tear (raw float bits differ)")
    flag(after.get("pinnedBitsMatch"), "topEdgePinsAfterTear.pinnedBitsMatch")
    after_positions = after.get("afterPinnedPositions")
    require(isinstance(after_positions, list) and len(after_positions) == count * 3,
            "topEdgePinsAfterTear.afterPinnedPositions must have 3 coordinates per pin")
    for before, after_value in zip(before_positions, after_positions):
        require(f32(before, "pinned before") == f32(after_value, "pinned after"),
                "TOP_EDGE pinned coordinates drifted across the real tear")
    flag(after.get("bodyMovedAndTore"), "topEdgePinsAfterTear.bodyMovedAndTore")
    require(number(after.get("maxNonPinnedMove"), "topEdgePinsAfterTear.maxNonPinnedMove") > 1e-2,
            "non-pinned body must actually move across the real tear")
    before_edges = integer(metrics.get("preCrackEdges"), "metrics.preCrackEdges", 0)
    after_edges = integer(metrics.get("postCrackEdges"), "metrics.postCrackEdges", 0)
    require(integer(after.get("singleUseEdgesBefore"),
                    "topEdgePinsAfterTear.singleUseEdgesBefore") == before_edges,
            "topEdgePinsAfterTear.singleUseEdgesBefore must match metrics.preCrackEdges")
    require(integer(after.get("singleUseEdgesAfter"),
                    "topEdgePinsAfterTear.singleUseEdgesAfter") == after_edges,
            "topEdgePinsAfterTear.singleUseEdgesAfter must match metrics.postCrackEdges")
    require(after_edges > before_edges,
            f"real tear must expose new crack-boundary edges ({before_edges} -> {after_edges})")


def verify_result(out: Path, data: dict) -> None:
    require(isinstance(data, dict), "Probe result must be a JSON object")
    require(data.get("success") is True, str(data.get("failure", "No successful probe result")))
    require(data.get("evidenceSchema") == EVIDENCE_SCHEMA,
            f"Unsupported evidence schema {data.get('evidenceSchema')!r}; expected {EVIDENCE_SCHEMA!r}")
    require(data.get("backend") == "CPU", "Wrong probe backend")
    require(data.get("renderPipeline") == "vanilla", "Wrong render pipeline")

    metrics = data.get("metrics")
    require(isinstance(metrics, dict), "metrics must be an object")
    require(number(metrics.get("fixedDtSeconds"), "metrics.fixedDtSeconds") == DT, f"fixed dt must be {DT}")
    require(metrics.get("continuationHorizonsTicks") == list(HORIZONS),
            f"continuation horizons must be {list(HORIZONS)}")

    # ---- Pre-tear immutable copy, saved before any tick ----
    pre_vertices = integer(metrics.get("preVertexCount"), "metrics.preVertexCount")
    pre_triangles = integer(metrics.get("preTriangleCount"), "metrics.preTriangleCount")
    require(pre_vertices == PRE_VERTICES, f"preVertexCount must be {PRE_VERTICES}, got {pre_vertices!r}")
    require(pre_triangles == PRE_TRIANGLES, f"preTriangleCount must be {PRE_TRIANGLES}, got {pre_triangles!r}")
    pre_revision = integer(metrics.get("preTopologyRevision"), "metrics.preTopologyRevision")
    pre_time = number(metrics.get("preEffectTime"), "metrics.preEffectTime")
    pre_mesh = metrics.get("preMesh")
    require(isinstance(pre_mesh, dict), "missing immutable pre-tear mesh copy")
    require(number(pre_mesh.get("effectTime"), "metrics.preMesh.effectTime") == pre_time,
            "preMesh.effectTime must match the saved pre-tear time")
    digest(pre_mesh.get("currentMeshSha256"), "metrics.preMesh.currentMeshSha256")
    digest(pre_mesh.get("previousMeshSha256"), "metrics.preMesh.previousMeshSha256")
    geometry_checks(metrics.get("preGeometryChecks"), "pre", pre_vertices, pre_triangles)
    digest(metrics.get("preCheckpointCoreSha256"), "metrics.preCheckpointCoreSha256")

    # ---- Real physics tear ----
    ticks = integer(metrics.get("ticksToTear"), "metrics.ticksToTear")
    require(1 <= ticks <= MAX_TEAR_TICKS,
            f"ticksToTear must be within 1..{MAX_TEAR_TICKS}, got {ticks!r}")
    require(pre_time == 0.0, f"preEffectTime must be 0.0 for the fresh fixture, got {pre_time!r}")
    post_vertices = integer(metrics.get("postVertexCount"), "metrics.postVertexCount")
    post_triangles = integer(metrics.get("postTriangleCount"), "metrics.postTriangleCount")
    require(post_vertices > PRE_VERTICES,
            f"Tear must duplicate vertices ({PRE_VERTICES} -> more), got {post_vertices!r}")
    require(post_triangles > 0, "Torn cloth must keep live triangles")
    post_revision = integer(metrics.get("postTopologyRevision"), "metrics.postTopologyRevision")
    require(post_revision > pre_revision, "Topology revision must advance across the sever")
    checkpoint_time = number(metrics.get("checkpointEffectTime"), "metrics.checkpointEffectTime")
    require(abs(checkpoint_time - ticks * DT) <= 1e-12,
            f"checkpointEffectTime {checkpoint_time!r} is not the fixed-tick age {ticks * DT!r}")
    digest(metrics.get("postCheckpointCoreSha256"), "metrics.postCheckpointCoreSha256")
    post_mesh = metrics.get("postMesh")
    require(isinstance(post_mesh, dict), "missing immutable post-tear mesh copy")
    require(number(post_mesh.get("effectTime"), "metrics.postMesh.effectTime") == checkpoint_time,
            "postMesh.effectTime must match the checkpoint time")
    digest(post_mesh.get("currentMeshSha256"), "metrics.postMesh.currentMeshSha256")
    digest(post_mesh.get("previousMeshSha256"), "metrics.postMesh.previousMeshSha256")
    geometry_checks(metrics.get("postGeometryChecks"), "post", post_vertices, post_triangles)

    verify_pins(metrics, pre_vertices, post_vertices)

    # ---- Submitted triangles use the published indices ----
    submission = metrics.get("submission")
    require(isinstance(submission, list) and len(submission) == 3, "submission evidence must have 3 entries")
    expected_triangle_counts = {"pre": pre_triangles, "post": post_triangles, "interp": post_triangles}
    for entry, (label, fraction) in zip(submission, SUBMISSION_ORDER):
        require(isinstance(entry, dict), f"submission[{label}] must be an object")
        require(entry.get("label") == label, f"submission label {entry.get('label')!r} != {label!r}")
        require(number(entry.get("fraction"), f"submission.{label}.fraction") == fraction,
                f"submission {label} fraction must be {fraction}")
        triangles = expected_triangle_counts[label]
        require(integer(entry.get("expectedVertices"), f"submission.{label}.expectedVertices") == triangles * 3,
                f"submission {label} expectedVertices must be {triangles * 3}")
        require(integer(entry.get("vertexCount"), f"submission.{label}.vertexCount") == triangles * 3,
                f"submission {label} must submit {triangles * 3} vertices")
        for key in ("triangleIndexExpanded", "rawBitsMatch", "allFinite",
                    "placementZero", "currentGeometrySelected"):
            flag(entry.get(key), f"submission.{label}.{key}")
        same_geometry = entry.get("sameGeometryPair")
        topology_selects_current = entry.get("topologySelectsCurrent")
        require(isinstance(same_geometry, bool) and isinstance(topology_selects_current, bool),
                f"submission {label} must report boolean fixture-condition evidence")
        require(fraction == 1.0 or same_geometry or topology_selects_current,
                f"submission {label} fraction {fraction} needs identical geometry or a topology transition")
        digest(entry.get("submittedPositionsSha256"), f"submission.{label}.submittedPositionsSha256")

    # ---- Restore republishes the checkpoint buffers ----
    restore = metrics.get("restoreAtCheckpoint")
    require(isinstance(restore, dict), "missing restore buffer evidence")
    for key in ("coreExportEqual", "currentMeshEqual", "restoredPreviousCollapsed"):
        flag(restore.get(key), f"restoreAtCheckpoint.{key}")
    flag(restore.get("continuousInstanceRestored"), "restoreAtCheckpoint.continuousInstanceRestored", False)
    flag(restore.get("comparatorInstanceRestored"), "restoreAtCheckpoint.comparatorInstanceRestored")

    oracle = metrics.get("oracle")
    require(isinstance(oracle, dict), "missing unrestored continuation oracle evidence")
    for key in ("unrestoredContinuous", "comparatorRestoredFromCheckpoint", "distinctInstances"):
        flag(oracle.get(key), f"oracle.{key}")

    # ---- Unrestored continuation vs restored comparator at matched ticks ----
    continuation = metrics.get("continuation")
    require(isinstance(continuation, list) and len(continuation) == len(HORIZONS),
            f"continuation evidence must have {len(HORIZONS)} entries")
    for record, horizon in zip(continuation, HORIZONS):
        require(isinstance(record, dict), f"continuation[{horizon}] must be an object")
        require(integer(record.get("horizonTicks"), f"continuation[{horizon}].horizonTicks") == horizon,
                f"continuation horizon must be {horizon}")
        # The probe advances both instances to each absolute horizon in turn, so the
        # elapsed fixed-tick count equals the horizon itself.
        require(integer(record.get("elapsedTicks"), f"continuation[{horizon}].elapsedTicks") == horizon,
                f"continuation[{horizon}] elapsedTicks must be {horizon}")
        for key in ("coreExportEqual", "currentMeshEqual", "previousMeshEqual"):
            flag(record.get(key), f"continuation[{horizon}].{key}")
        continuous = side(record.get("continuous"), f"continuation[{horizon}].continuous")
        restored = side(record.get("restored"), f"continuation[{horizon}].restored")
        expected_time = checkpoint_time + horizon * DT
        require(abs(continuous["effectTime"] - expected_time) <= 1e-12,
                f"continuous clock at {horizon} ticks is {continuous['effectTime']!r}, expected {expected_time!r}")
        require(continuous["effectTime"] == restored["effectTime"],
                f"continuous/restored clocks differ at {horizon} ticks")
        require(continuous["core"] == restored["core"],
                f"Core checkpoint digests differ at {horizon} ticks")
        require(continuous["current"] == restored["current"],
                f"current mesh digests differ at {horizon} ticks")
        require(continuous["previous"] == restored["previous"],
                f"previous mesh digests differ at {horizon} ticks")
        require(continuous["vertices"] == restored["vertices"] and continuous["vertices"] > PRE_VERTICES,
                f"continuation must keep the torn vertex count at {horizon} ticks")
        require(continuous["triangles"] == restored["triangles"] and continuous["triangles"] > 0,
                f"continuation must keep live triangles at {horizon} ticks")
        if horizon == HORIZONS[0]:
            # One tick after the checkpoint the continuous instance's previous frame is
            # exactly the mesh published at checkpoint time; this anchors the oracle.
            require(continuous["previous"] == post_mesh["currentMeshSha256"],
                    "continuation is not anchored to the saved post-tear checkpoint mesh")
        geometry_checks(record.get("geometryChecks"), f"continuation[{horizon}]",
                        continuous["vertices"], continuous["triangles"])

    # ---- Pre-tear restore matches both saved buffers ----
    pre_restore = metrics.get("preTearRestore")
    require(isinstance(pre_restore, dict), "missing pre-tear restore evidence")
    require(abs(number(pre_restore.get("effectTime"), "preTearRestore.effectTime") - pre_time) <= 1e-12,
            "pre-tear restore clock does not match the saved pre-tear time")
    require(integer(pre_restore.get("vertexCount"), "preTearRestore.vertexCount") == PRE_VERTICES,
            "pre-tear restore vertex count must be 81")
    require(integer(pre_restore.get("triangleCount"), "preTearRestore.triangleCount") == PRE_TRIANGLES,
            "pre-tear restore triangle count must be 128")
    flag(pre_restore.get("currentMeshMatches"), "preTearRestore.currentMeshMatches")
    flag(pre_restore.get("previousMeshMatches"), "preTearRestore.previousMeshMatches")
    digest(pre_restore.get("currentMeshSignatureSha256"), "preTearRestore.currentMeshSignatureSha256")
    digest(pre_restore.get("previousMeshSignatureSha256"), "preTearRestore.previousMeshSignatureSha256")
    # The saved pre-tear mesh is the same geometry the restored instance must republish.
    require(pre_restore.get("currentMeshSignatureSha256") == pre_mesh["currentMeshSha256"],
            "pre-tear restore current mesh digest differs from the saved pre-tear copy")
    require(pre_restore.get("previousMeshSignatureSha256") == pre_mesh["previousMeshSha256"],
            "pre-tear restore previous mesh digest differs from the saved pre-tear copy")

    # ---- Restore of the ORIGINAL continuous instance after the oracle comparisons ----
    restore_original = metrics.get("restoreOriginal")
    require(isinstance(restore_original, dict), "missing original-instance restore evidence")
    require(abs(number(restore_original.get("restoredEffectTime"),
                      "restoreOriginal.restoredEffectTime") - pre_time) <= 1e-12,
            "original-instance restore did not return to the pre-tear time")
    require(number(restore_original.get("timeBeforeRestore"),
                   "restoreOriginal.timeBeforeRestore") >= checkpoint_time,
            "original-instance restore must run after the checkpoint age")
    for key in ("coreJsonMatchesCheckpoint", "currentMeshMatches", "previousMeshMatches", "tornMeshReplaced"):
        flag(restore_original.get(key), f"restoreOriginal.{key}")
    require(digest(restore_original.get("restoredCoreSha256"), "restoreOriginal.restoredCoreSha256")
            == digest(metrics.get("preCheckpointCoreSha256"), "metrics.preCheckpointCoreSha256"),
            "original-instance restored Core digest differs from the saved pre-tear checkpoint")
    require(digest(restore_original.get("restoredCurrentMeshSha256"),
                   "restoreOriginal.restoredCurrentMeshSha256") == pre_mesh["currentMeshSha256"],
            "original-instance restored current mesh digest differs from the saved pre-tear mesh")
    require(digest(restore_original.get("restoredPreviousMeshSha256"),
                   "restoreOriginal.restoredPreviousMeshSha256") == pre_mesh["previousMeshSha256"],
            "original-instance restored previous mesh digest differs from the saved pre-tear mesh")

    # ---- Pause captured after setPaused(true), then frozen; exact resume ----
    pause = metrics.get("pause")
    require(isinstance(pause, dict), "missing pause evidence")
    time_before = number(pause.get("timeBeforePause"), "pause.timeBeforePause")
    paused_time = number(pause.get("pausedEffectTime"), "pause.pausedEffectTime")
    frozen_time = number(pause.get("afterPausedTicksEffectTime"), "pause.afterPausedTicksEffectTime")
    resumed_time = number(pause.get("resumedEffectTime"), "pause.resumedEffectTime")
    require(paused_time == time_before, "setPaused(true) must not advance the effect clock")
    require(frozen_time == paused_time, "manager ticks while paused must not advance the clock")
    require(abs(resumed_time - (paused_time + DT)) <= 1e-12,
            "one host tick after resume must advance exactly one fixed tick")
    require(integer(pause.get("pausedVertexCount"), "pause.pausedVertexCount") > PRE_VERTICES,
            "paused cloth must still carry the torn vertex count")
    require(integer(pause.get("pausedTriangleCount"), "pause.pausedTriangleCount") > 0,
            "paused cloth must still carry live triangles")
    digest(pause.get("pausedCurrentMeshSha256"), "pause.pausedCurrentMeshSha256")
    digest(pause.get("pausedPreviousMeshSha256"), "pause.pausedPreviousMeshSha256")
    flag(pause.get("pausedGeometryStable"), "pause.pausedGeometryStable")
    flag(pause.get("resumeAdvancedExactlyOneTick"), "pause.resumeAdvancedExactlyOneTick")

    # ---- Disabled control must not tear under the same force ----
    control = metrics.get("control")
    require(isinstance(control, dict), "missing disabled-tear control evidence")
    require(number(control.get("tearStrain"), "control.tearStrain") == 0.0,
            "control tear strain must be disabled (0)")
    require(integer(control.get("vertexCount"), "control.vertexCount") == PRE_VERTICES,
            f"Control cloth must not tear, got {control.get('vertexCount')!r}")
    require(integer(control.get("triangleCount"), "control.triangleCount") == PRE_TRIANGLES,
            "Control cloth must keep its original triangles")
    control_before = integer(control.get("topologyRevisionBefore"), "control.topologyRevisionBefore")
    control_after = integer(control.get("topologyRevisionAfter"), "control.topologyRevisionAfter")
    require(control_before == control_after, "Control (tear disabled) must not change topology")
    flag(control.get("tearDisabled"), "control.tearDisabled")
    geometry_checks(control.get("geometryChecks"), "control", PRE_VERTICES, PRE_TRIANGLES)

    # ---- Legacy serialized checkpoint rejection is Core-only evidence ----
    legacy = metrics.get("legacyRejection")
    require(isinstance(legacy, dict), "missing legacy checkpoint rejection evidence")
    flag(legacy.get("rejected"), "legacyRejection.rejected")
    require(legacy.get("code") == "CORE_CHECKPOINT_REVISION",
            f"legacy rejection code must be CORE_CHECKPOINT_REVISION, got {legacy.get('code')!r}")
    flag(legacy.get("statePreserved"), "legacyRejection.statePreserved")
    require(legacy.get("scope") == "core-serialized-checkpoint-only",
            "legacy rejection scope must stay Core-only; it does not test Runtime resync")

    # ---- Bounded stop/drain ----
    drain = metrics.get("stopDrain")
    require(isinstance(drain, dict), "missing stop/drain evidence")
    drain_ticks = integer(drain.get("drainTicks"), "stopDrain.drainTicks")
    require(0 <= drain_ticks < 64, f"manager drain must stay bounded, got {drain_ticks!r} ticks")
    require(integer(drain.get("managerActiveCountAfterDrain"),
                    "stopDrain.managerActiveCountAfterDrain") == 0, "Manager retained slots after drain")
    require(integer(drain.get("managerFailureCount"), "stopDrain.managerFailureCount") == 0,
            "Runtime reported playback failures during the probe")
    flag(drain.get("clothFinished"), "stopDrain.clothFinished")

    verify_captures(out, data, metrics)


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
        # Every launch gets its own fresh child directory. The client helper unlinks
        # result.json/captures in whatever directory it is given, so pointing it at the
        # shared parent would delete a previously preserved report and its PNGs.
        parent = ROOT / "runtime/build/reports/mesh-tear-probe"
        parent.mkdir(parents=True, exist_ok=True)
        out = Path(tempfile.mkdtemp(prefix="run-", dir=parent))
        print(f"Mesh tear probe report directory: {out}", flush=True)
        data = CLIENT.run_client(out, "vdfrunrender.meshTearProbe", REQUIRED_IMAGES, args.timeout, "VfxTearProbe")
    verify_result(out, data)
    print(f"Mesh tear probe verified: {out}", flush=True)


if __name__ == "__main__":
    main()
