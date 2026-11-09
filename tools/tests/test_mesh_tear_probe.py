from __future__ import annotations

import copy
import importlib.util
import io
import json
import shutil
import struct
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest import mock


ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("mesh_tear_probe", ROOT / "tools/run-mesh-tear-probe.py")
PROBE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(PROBE)
SCRIPT = ROOT / "tools/run-mesh-tear-probe.py"

CORE_HASH = "1" * 64
CURRENT_HASH = "2" * 64
PREVIOUS_HASH = "3" * 64
POSITIONS_HASH = "4" * 64


def geometry(vertices: int, triangles: int, low: float = -1.0, high: float = 1.0) -> dict:
    def f32(value: float) -> float:
        return struct.unpack("f", struct.pack("f", value))[0]

    return {
        "vertices": vertices,
        "triangles": triangles,
        "triangleCountPositive": triangles > 0,
        "indicesValid": True,
        "boundsFinite": True,
        "allVertexFloatsFinite": True,
        "positionsContained": True,
        "minX": low, "minY": low, "minZ": low,
        "maxX": high, "maxY": high, "maxZ": high,
        "floatMinX": f32(low), "floatMinY": f32(low), "floatMinZ": f32(low),
        "floatMaxX": f32(high), "floatMaxY": f32(high), "floatMaxZ": f32(high),
    }


# Serialized by the JVM in
# runtime/build/reports/mesh-tear-probe/20261107-0735-k2final/result.json
# (metrics.postGeometryChecks). Java publishes the double bounds and their float
# casts as JSON decimal text; Python parses "1.0415012" / "-2.2600257" as doubles,
# which are NOT equal to the double->float32 cast of the published doubles even
# though both narrow to the SAME float32. That mismatch was the real native
# verification failure: "post.geometryChecks.floatMaxX is not the float cast of
# maxX". The values below are the report's, not fabricated ones.
NATIVE_POST_GEOMETRY_CHECKS = {
    "vertices": 97,
    "triangles": 128,
    "triangleCountPositive": True,
    "indicesValid": True,
    "boundsFinite": True,
    "allVertexFloatsFinite": True,
    "positionsContained": True,
    "minX": -1.0, "minY": -2.2600256360910205, "minZ": 0.0,
    "maxX": 1.0415011748596539, "maxY": 0.0, "maxZ": 0.0,
    "floatMinX": -1.0, "floatMinY": -2.2600257, "floatMinZ": 0.0,
    "floatMaxX": 1.0415012, "floatMaxY": 0.0, "floatMaxZ": 0.0,
}


def float32_bits(value: float) -> int:
    return struct.unpack("<I", struct.pack("<f", value))[0]


def next_float32_up(value: float) -> float:
    """Exactly one float32 ULP upward, by IEEE bits (not a double nextafter)."""
    return struct.unpack("<f", struct.pack("<I", float32_bits(value) + 1))[0]


def write_images(out: Path, checkpoint_time: float = 0.025) -> dict:
    captures = {}
    expected_times = {"tear_pre": 0.0, "tear_post": checkpoint_time, "tear_interp": checkpoint_time,
                      "tear_restored_pre": 0.0}
    # The pre-tear render and the restored-pre render are the same fixture frame; the
    # torn frame is deliberately a different silhouette so content comparisons bite.
    shapes = {
        "tear_pre": (100, 120),
        "tear_post": (300, 320),
        "tear_interp": (300, 320),
        "tear_restored_pre": (100, 120),
    }
    for name, fraction in PROBE.CAPTURE_ORDER:
        pixels = bytearray([10, 15, 23, 255]) * (768 * 512)
        first_row, last_row = shapes[name]
        for row in range(first_row, last_row, 2):
            offset = (row * 768 + 220) * 4
            pixels[offset:offset + 240] = bytes((80, 180, 255, 255)) * 60
        PROBE.CLIENT.PNG.write_png_rgba(out / f"{name}.png", 768, 512, pixels)
        visible = PROBE.CLIENT.PNG.count_visible_pixels(pixels)
        assert visible > 0, visible
        captures[name] = {
            "effectTime": expected_times[name],
            "fraction": fraction,
            "visiblePixels": visible,
            "submittedVertices": 384,
            "profilerFrameFailed": False,
            "pngSha256": PROBE.hashlib.sha256(
                (out / f"{name}.png").read_bytes()).hexdigest(),
        }
    return captures


def write_extra_images(out: Path, checkpoint_time: float = 0.025) -> dict:
    """Wire and phase captures; distinct synthetic frames so content comparisons bite."""
    captures = {}
    # Wire: thin evenly spaced scan lines, clearly not the fill silhouettes above.
    for name, time in (("tear_wire_pre", 0.0), ("tear_wire_post", checkpoint_time)):
        pixels = bytearray([10, 15, 23, 255]) * (768 * 512)
        for row in range(40, 460, 6):
            offset = (row * 768 + 60) * 4
            pixels[offset:offset + 640] = bytes((255, 255, 255, 255)) * 160
        PROBE.CLIENT.PNG.write_png_rgba(out / f"{name}.png", 768, 512, pixels)
        captures[name] = {
            "mode": "wireframe",
            "effectTime": time,
            "fraction": 1.0,
            "visiblePixels": PROBE.CLIENT.PNG.count_visible_pixels(pixels),
            "liveTriangles": 128,
            "expectedSubmittedVertices": 128 * 6,
            "submittedVertices": 128 * 6,
            "profilerFrameFailed": False,
            "pngSha256": PROBE.hashlib.sha256((out / f"{name}.png").read_bytes()).hexdigest(),
        }
    # Phase: the primed old visit (left block) against the new visit (right block).
    # Both transition captures are byte-identical; the before capture is different.
    phase_frames = {"phase_before": (60, 160), "phase_transition_0": (400, 500),
                    "phase_transition_1": (400, 500)}
    for name, (first_col, last_col) in phase_frames.items():
        pixels = bytearray([10, 15, 23, 255]) * (768 * 512)
        for row in range(120, 380, 2):
            offset = (row * 768 + first_col) * 4
            pixels[offset:offset + (last_col - first_col) * 4] = (
                bytes((120, 220, 140, 255)) * (last_col - first_col))
        PROBE.CLIENT.PNG.write_png_rgba(out / f"{name}.png", 768, 512, pixels)
        captures[name] = {
            "effectTime": 0.13 if name == "phase_before" else 0.22,
            "fraction": 1.0 if name == "phase_before" else (0.0 if name.endswith("_0") else 1.0),
            "visiblePixels": PROBE.CLIENT.PNG.count_visible_pixels(pixels),
            # phaseVisit.triangleCount is 18, so each phase frame submits 18*3 triangles.
            "submittedVertices": 54,
            "profilerFrameFailed": False,
            "pngSha256": PROBE.hashlib.sha256((out / f"{name}.png").read_bytes()).hexdigest(),
        }
    return captures


def valid_report(out: Path) -> dict:
    checkpoint_time = 0.025
    captures = write_images(out, checkpoint_time)
    captures.update(write_extra_images(out, checkpoint_time))
    pre_geometry = geometry(81, 128)
    post_geometry = geometry(97, 128)
    submission = []
    for label, fraction, triangles in (("pre", 1.0, 128), ("post", 1.0, 128), ("interp", 0.5, 128)):
        submission.append({
            "label": label,
            "fraction": fraction,
            "vertexCount": triangles * 3,
            "expectedVertices": triangles * 3,
            "placementZero": True,
            "currentGeometrySelected": True,
            "sameGeometryPair": label != "interp",
            "topologySelectsCurrent": label == "interp",
            "triangleIndexExpanded": True,
            "rawBitsMatch": True,
            "allFinite": True,
            "submittedPositionsSha256": POSITIONS_HASH,
        })
    continuation = []
    for horizon in PROBE.HORIZONS:
        effect_time = checkpoint_time + horizon * PROBE.DT
        side = {
            "effectTime": effect_time,
            "coreExportSha256": CORE_HASH,
            "currentMeshSha256": CURRENT_HASH,
            "previousMeshSha256": PREVIOUS_HASH,
            "currentVertexCount": 97,
            "currentTriangleCount": 128,
            "currentTopologyRevision": 3 + horizon,
        }
        # One tick after the checkpoint both instances' previous frame is the checkpoint
        # mesh itself, so the synthetic fixture models that anchor explicitly.
        previous_hash = CURRENT_HASH if horizon == 1 else PREVIOUS_HASH
        continuation.append({
            "horizonTicks": horizon,
            "elapsedTicks": horizon,
            "continuous": dict(side, previousMeshSha256=previous_hash),
            "restored": dict(side, previousMeshSha256=previous_hash),
            "coreExportEqual": True,
            "currentMeshEqual": True,
            "previousMeshEqual": True,
            "geometryChecks": geometry(97, 128),
        })
    return {
        "evidenceSchema": "mesh-tear-probe/3",
        "success": True,
        "backend": "CPU",
        "renderPipeline": "vanilla",
        "captures": captures,
        "metrics": {
            "fixedDtSeconds": 0.025,
            "continuationHorizonsTicks": [1, 4, 12],
            "preVertexCount": 81,
            "preTriangleCount": 128,
            "preTopologyRevision": 1,
            "preEffectTime": 0.0,
            "preCrackEdges": 7,
            "postCrackEdges": 13,
            "topEdgePins": {
                "pinCount": 9,
                "pinnedIndices": [0, 1, 2, 3, 4, 5, 6, 7, 8],
                "beforePinnedBitsSha256": "5" * 64,
                "beforePinnedPositions": [-1.0, 0.0, 0.0, -0.75, 0.0, 0.0, -0.5, 0.0, 0.0,
                                          -0.25, 0.0, 0.0, 0.0, 0.0, 0.0, 0.25, 0.0, 0.0,
                                          0.5, 0.0, 0.0, 0.75, 0.0, 0.0, 1.0, 0.0, 0.0],
                "mapping": "authored TOP_EDGE grid row 0 identities; duplicates are not claimed",
            },
            "topEdgePinsAfterTear": {
                "pinCount": 9,
                "pinnedBitsMatch": True,
                "afterPinnedBitsSha256": "5" * 64,
                "afterPinnedPositions": [-1.0, 0.0, 0.0, -0.75, 0.0, 0.0, -0.5, 0.0, 0.0,
                                         -0.25, 0.0, 0.0, 0.0, 0.0, 0.0, 0.25, 0.0, 0.0,
                                         0.5, 0.0, 0.0, 0.75, 0.0, 0.0, 1.0, 0.0, 0.0],
                "maxNonPinnedMove": 0.42,
                "singleUseEdgesBefore": 7,
                "singleUseEdgesAfter": 13,
                "bodyMovedAndTore": True,
            },
            "wireBeforeTear": {
                "label": "pre", "fraction": 1.0, "placementZero": True,
                "vertexCount": 768, "expectedVertices": 768, "liveTriangles": 128,
                "matchesPublishedEdges": True, "allFinite": True, "publishedVertices": 81,
                "actualWirePositionsSha256": "6" * 64,
                "expectedWirePositionsSha256": "6" * 64,
            },
            "wireAfterTear": {
                "label": "post", "fraction": 1.0, "placementZero": True,
                "vertexCount": 768, "expectedVertices": 768, "liveTriangles": 128,
                "matchesPublishedEdges": True, "allFinite": True, "publishedVertices": 97,
                "actualWirePositionsSha256": "7" * 64,
                "expectedWirePositionsSha256": "7" * 64,
            },
            "phaseVisit": {
                "oldVisit": 0, "newVisit": 1, "primedVisit": 0,
                "previousPublishedVisit": 0, "currentPublishedVisit": 1,
                "vertexCount": 16, "triangleCount": 18,
                "previousTopologyRevision": 1, "currentTopologyRevision": 1,
                "oldTime": 0.13, "transitionTime": 0.22,
                "oldPoseSha256": "8" * 64, "currentPoseSha256": "9" * 64,
                "poseDelta": 0.031, "poseDiffers": True,
                "phaseBeforeCurrentMeshSha256": "a" * 64,
                "transitionCurrentMeshSha256": "b" * 64,
                "fractions": {
                    "0.0": {"fraction": 0.0, "vertexCount": 54, "expectedVertices": 54,
                            "matchesCurrentVisit": True, "allFinite": True,
                            "actualPositionsSha256": "c" * 64,
                            "expectedPositionsSha256": "c" * 64},
                    "0.5": {"fraction": 0.5, "vertexCount": 54, "expectedVertices": 54,
                            "matchesCurrentVisit": True, "allFinite": True,
                            "actualPositionsSha256": "c" * 64,
                            "expectedPositionsSha256": "c" * 64},
                    "1.0": {"fraction": 1.0, "vertexCount": 54, "expectedVertices": 54,
                            "matchesCurrentVisit": True, "allFinite": True,
                            "actualPositionsSha256": "c" * 64,
                            "expectedPositionsSha256": "c" * 64},
                },
            },
            "preMesh": {
                "effectTime": 0.0,
                "currentMeshSha256": CURRENT_HASH,
                "previousMeshSha256": PREVIOUS_HASH,
            },
            "preGeometryChecks": pre_geometry,
            "preCheckpointCoreSha256": CORE_HASH,
            "ticksToTear": 1,
            "postVertexCount": 97,
            "postTriangleCount": 128,
            "postTopologyRevision": 2,
            "checkpointEffectTime": checkpoint_time,
            "postCheckpointCoreSha256": CORE_HASH,
            "postMesh": {
                "effectTime": checkpoint_time,
                "currentMeshSha256": CURRENT_HASH,
                "previousMeshSha256": PREVIOUS_HASH,
            },
            "postGeometryChecks": post_geometry,
            "submission": submission,
            "restoreAtCheckpoint": {
                "coreExportEqual": True,
                "currentMeshEqual": True,
                "restoredPreviousCollapsed": True,
                "continuousInstanceRestored": False,
                "comparatorInstanceRestored": True,
            },
            "oracle": {
                "unrestoredContinuous": True,
                "comparatorRestoredFromCheckpoint": True,
                "distinctInstances": True,
            },
            "continuation": continuation,
            "preTearRestore": {
                "effectTime": 0.0,
                "vertexCount": 81,
                "triangleCount": 128,
                "currentMeshMatches": True,
                "previousMeshMatches": True,
                "currentMeshSignatureSha256": CURRENT_HASH,
                "previousMeshSignatureSha256": PREVIOUS_HASH,
            },
            "restoreOriginal": {
                "timeBeforeRestore": checkpoint_time + PROBE.DT,
                "restoredEffectTime": 0.0,
                "coreJsonMatchesCheckpoint": True,
                "currentMeshMatches": True,
                "previousMeshMatches": True,
                "tornMeshReplaced": True,
                "restoredCoreSha256": CORE_HASH,
                "restoredCurrentMeshSha256": CURRENT_HASH,
                "restoredPreviousMeshSha256": PREVIOUS_HASH,
                "preCheckpointCoreSha256": CORE_HASH,
            },
            "pause": {
                "timeBeforePause": checkpoint_time,
                "pausedEffectTime": checkpoint_time,
                "afterPausedTicksEffectTime": checkpoint_time,
                "resumedEffectTime": checkpoint_time + PROBE.DT,
                "pausedVertexCount": 97,
                "pausedTriangleCount": 128,
                "pausedCurrentMeshSha256": CURRENT_HASH,
                "pausedPreviousMeshSha256": PREVIOUS_HASH,
                "pausedGeometryStable": True,
                "resumeAdvancedExactlyOneTick": True,
            },
            "control": {
                "tearStrain": 0.0,
                "vertexCount": 81,
                "triangleCount": 128,
                "topologyRevisionBefore": 1,
                "topologyRevisionAfter": 1,
                "tearDisabled": True,
                "geometryChecks": geometry(81, 128),
            },
            "legacyRejection": {
                "rejected": True,
                "code": "CORE_CHECKPOINT_REVISION",
                "statePreserved": True,
                "scope": "core-serialized-checkpoint-only",
            },
            "stopDrain": {
                "drainTicks": 5,
                "managerActiveCountAfterDrain": 0,
                "managerFailureCount": 0,
                "clothFinished": True,
            },
        },
    }


class MeshTearProbeVerifierTest(unittest.TestCase):
    def setUp(self):
        (ROOT / ".tmp").mkdir(exist_ok=True)
        self.directory = tempfile.TemporaryDirectory(dir=ROOT / ".tmp")
        self.out = Path(self.directory.name)
        self.report = valid_report(self.out)
        (self.out / "result.json").write_text(json.dumps(self.report), encoding="utf-8")

    def tearDown(self):
        self.directory.cleanup()

    def verify(self, mutate=None):
        data = copy.deepcopy(self.report)
        if mutate is not None:
            mutate(data)
        PROBE.verify_result(self.out, data)

    def test_valid_fixture_passes_with_real_decoded_captures(self):
        self.verify()

    def test_old_success_only_and_unknown_schema_reports_are_rejected(self):
        with self.assertRaisesRegex(ValueError, "schema"):
            PROBE.verify_result(self.out, {
                "success": True, "backend": "CPU", "renderPipeline": "vanilla",
            })
        with self.assertRaisesRegex(ValueError, "schema"):
            self.verify(lambda data: data.update(evidenceSchema="mesh-tear-probe/1"))

    def test_success_flag_alone_cannot_carry_the_result(self):
        for mutate in (
            lambda data: data.update(success="true"),
            lambda data: data.pop("metrics"),
            lambda data: data.update(backend="GPU"),
            lambda data: data.update(renderPipeline="custom"),
        ):
            with self.subTest(mutate=mutate), self.assertRaises(ValueError):
                self.verify(mutate)

    def test_missing_or_denied_continuation_oracle_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "oracle"):
            self.verify(lambda data: data["metrics"].pop("oracle"))
        with self.assertRaisesRegex(ValueError, "oracle.unrestoredContinuous"):
            self.verify(lambda data: data["metrics"]["oracle"].update(unrestoredContinuous=False))
        with self.assertRaisesRegex(ValueError, "oracle.distinctInstances"):
            self.verify(lambda data: data["metrics"]["oracle"].update(distinctInstances=False))
        with self.assertRaisesRegex(ValueError, "continuation"):
            self.verify(lambda data: data["metrics"].update(continuation=[]))

    def test_missing_restore_buffer_evidence_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "restore buffer"):
            self.verify(lambda data: data["metrics"].pop("restoreAtCheckpoint"))
        with self.assertRaisesRegex(ValueError, "restoreAtCheckpoint.currentMeshEqual"):
            self.verify(lambda data: data["metrics"]["restoreAtCheckpoint"].update(currentMeshEqual=False))
        with self.assertRaisesRegex(ValueError, "restoreAtCheckpoint.continuousInstanceRestored"):
            self.verify(lambda data: data["metrics"]["restoreAtCheckpoint"].update(continuousInstanceRestored=True))

    def test_noop_tear_and_unchanged_topology_are_rejected(self):
        with self.assertRaisesRegex(ValueError, "duplicate vertices"):
            self.verify(lambda data: data["metrics"].update(postVertexCount=81))
        with self.assertRaisesRegex(ValueError, "Topology revision"):
            self.verify(lambda data: data["metrics"].update(postTopologyRevision=1))
        with self.assertRaisesRegex(ValueError, "ticksToTear"):
            self.verify(lambda data: data["metrics"].update(ticksToTear=0))
        with self.assertRaisesRegex(ValueError, "ticksToTear"):
            self.verify(lambda data: data["metrics"].update(ticksToTear=61))
        with self.assertRaisesRegex(ValueError, "ticksToTear"):
            self.verify(lambda data: data["metrics"].update(ticksToTear=True))
        with self.assertRaisesRegex(ValueError, "live triangles"):
            self.verify(lambda data: data["metrics"].update(postTriangleCount=0))
        def shifted_start(data):
            data["metrics"].update(preEffectTime=0.025)
            data["metrics"]["preMesh"]["effectTime"] = 0.025
            data["captures"]["tear_pre"]["effectTime"] = 0.025
            data["captures"]["tear_restored_pre"]["effectTime"] = 0.025

        with self.assertRaisesRegex(ValueError, "preEffectTime"):
            self.verify(shifted_start)

    def test_tear_at_the_inclusive_tick_limit_is_accepted(self):
        checkpoint_time = 60 * PROBE.DT

        def mutate(data):
            metrics = data["metrics"]
            metrics.update(ticksToTear=60, checkpointEffectTime=checkpoint_time)
            metrics["postMesh"]["effectTime"] = checkpoint_time
            metrics["restoreOriginal"]["timeBeforeRestore"] = checkpoint_time + PROBE.DT
            for record in metrics["continuation"]:
                for side in ("continuous", "restored"):
                    record[side]["effectTime"] = checkpoint_time + record["horizonTicks"] * PROBE.DT
            for name in ("tear_post", "tear_interp", "tear_wire_post"):
                data["captures"][name]["effectTime"] = checkpoint_time

        self.verify(mutate)

    def test_boolean_values_are_not_accepted_as_counts(self):
        for path, value in (
            (("metrics", "preVertexCount"), True),
            (("metrics", "postVertexCount"), True),
            (("metrics", "ticksToTear"), True),
            (("metrics", "continuation", 0, "continuous", "currentVertexCount"), True),
            (("captures", "tear_pre", "visiblePixels"), True),
            (("metrics", "stopDrain", "managerActiveCountAfterDrain"), False),
        ):
            def mutate(data, path=path, value=value):
                cursor = data
                for part in path[:-1]:
                    cursor = cursor[part]
                cursor[path[-1]] = value
            with self.subTest(path=path), self.assertRaisesRegex(ValueError, "int|visiblePixels"):
                self.verify(mutate)

    def test_non_finite_or_inconsistent_times_are_rejected(self):
        with self.assertRaisesRegex(ValueError, "finite"):
            self.verify(lambda data: data["metrics"].update(checkpointEffectTime=float("nan")))
        with self.assertRaisesRegex(ValueError, "finite"):
            self.verify(lambda data: data["metrics"]["pause"].update(pausedEffectTime=float("inf")))
        with self.assertRaisesRegex(ValueError, "fixed-tick age"):
            self.verify(lambda data: data["metrics"].update(checkpointEffectTime=0.5))
        with self.assertRaisesRegex(ValueError, "clock"):
            self.verify(lambda data: data["metrics"]["continuation"][0]["continuous"].update(effectTime=9.0))
        with self.assertRaisesRegex(ValueError, "fixed dt"):
            self.verify(lambda data: data["metrics"].update(fixedDtSeconds=0.05))

    def test_pause_claims_must_hold_and_resume_exactly(self):
        with self.assertRaisesRegex(ValueError, "setPaused"):
            self.verify(lambda data: data["metrics"]["pause"].update(pausedEffectTime=0.5))
        with self.assertRaisesRegex(ValueError, "while paused"):
            self.verify(lambda data: data["metrics"]["pause"].update(afterPausedTicksEffectTime=0.5))
        with self.assertRaisesRegex(ValueError, "resume"):
            self.verify(lambda data: data["metrics"]["pause"].update(resumedEffectTime=0.5))
        with self.assertRaisesRegex(ValueError, "resumeAdvancedExactlyOneTick"):
            self.verify(lambda data: data["metrics"]["pause"].update(resumeAdvancedExactlyOneTick=False))

    def test_invalid_indices_bounds_or_containment_claims_are_rejected(self):
        cases = (
            ("indicesValid", False, "indicesValid"),
            ("boundsFinite", False, "boundsFinite"),
            ("positionsContained", False, "positionsContained"),
            ("allVertexFloatsFinite", False, "allVertexFloatsFinite"),
            ("floatMinX", -2.0, "float cast"),
            ("minX", 2.0, "inverted"),
        )
        for key, value, message in cases:
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, message):
                self.verify(lambda data, key=key, value=value:
                            data["metrics"]["postGeometryChecks"].update({key: value}))
        with self.assertRaisesRegex(ValueError, "triangles"):
            self.verify(lambda data: data["metrics"]["postGeometryChecks"].update(triangles=0))

    def test_native_serialized_float32_bounds_are_accepted_at_float32_precision(self):
        # Regression for the real native failure: the JVM's decimal float spellings
        # parse as doubles that differ from the double->float32 cast of the published
        # bounds, yet both narrow to the same float32. The verifier must accept the
        # native report's own geometry evidence.
        recorded_high = NATIVE_POST_GEOMETRY_CHECKS["floatMaxX"]
        recorded_low = NATIVE_POST_GEOMETRY_CHECKS["floatMinY"]
        double_high = NATIVE_POST_GEOMETRY_CHECKS["maxX"]
        double_low = NATIVE_POST_GEOMETRY_CHECKS["minY"]
        # Pin the discrepancy this test exists for: a direct double comparison of the
        # recorded spelling against the float cast of the double is false.
        self.assertNotEqual(recorded_high, PROBE.f32(double_high, "maxX"))
        self.assertNotEqual(recorded_low, PROBE.f32(double_low, "minY"))
        # ... while both narrow to the same float32.
        self.assertEqual(PROBE.f32(recorded_high, "floatMaxX"),
                         PROBE.f32(double_high, "maxX"))
        self.assertEqual(PROBE.f32(recorded_low, "floatMinY"),
                         PROBE.f32(double_low, "minY"))
        PROBE.geometry_checks(dict(NATIVE_POST_GEOMETRY_CHECKS), "post", 97, 128)

    def test_native_float32_bound_one_ulp_off_is_still_rejected(self):
        drifted = dict(NATIVE_POST_GEOMETRY_CHECKS)
        recorded = drifted["floatMaxX"]
        drifted["floatMaxX"] = next_float32_up(recorded)
        # Exactly one float32 ULP (IEEE bits + 1), not a double nextafter step.
        self.assertEqual(float32_bits(drifted["floatMaxX"]), float32_bits(recorded) + 1)
        self.assertGreater(drifted["floatMaxX"], recorded)
        with self.assertRaisesRegex(ValueError, r"floatMaxX is not the float cast of maxX"):
            PROBE.geometry_checks(drifted, "post", 97, 128)
        # No epsilon/tolerance widening: NaN, Inf and bool are still refused.
        for bad in (float("nan"), float("inf"), True):
            with self.subTest(bad=bad), self.assertRaisesRegex(ValueError, "finite number"):
                PROBE.geometry_checks(dict(NATIVE_POST_GEOMETRY_CHECKS, floatMaxX=bad),
                                      "post", 97, 128)

    def test_mismatched_core_or_geometry_digests_are_rejected(self):
        with self.assertRaisesRegex(ValueError, "Core checkpoint digests"):
            self.verify(lambda data: data["metrics"]["continuation"][1]["restored"].update(coreExportSha256="5" * 64))
        with self.assertRaisesRegex(ValueError, "current mesh digests"):
            self.verify(lambda data: data["metrics"]["continuation"][2]["restored"].update(currentMeshSha256="5" * 64))
        with self.assertRaisesRegex(ValueError, "previous mesh digests"):
            self.verify(lambda data: data["metrics"]["continuation"][0]["restored"].update(previousMeshSha256="5" * 64))
        with self.assertRaisesRegex(ValueError, "SHA-256"):
            self.verify(lambda data: data["metrics"].update(preCheckpointCoreSha256="not-a-digest"))
        with self.assertRaisesRegex(ValueError, "vertex count"):
            self.verify(lambda data: data["metrics"]["continuation"][0]["continuous"].update(currentVertexCount=81))
        with self.assertRaisesRegex(ValueError, "anchored"):
            self.verify(lambda data: [
                side.update(previousMeshSha256="7" * 64)
                for side in (data["metrics"]["continuation"][0]["continuous"],
                             data["metrics"]["continuation"][0]["restored"])])
        with self.assertRaisesRegex(ValueError, "post-tear mesh copy"):
            self.verify(lambda data: data["metrics"].pop("postMesh"))

    def test_capture_metadata_must_match_decoded_png_content(self):
        with self.assertRaisesRegex(ValueError, "Missing capture metadata"):
            self.verify(lambda data: data["captures"].pop("tear_interp"))
        with self.assertRaisesRegex(ValueError, "decoded visible pixels"):
            self.verify(lambda data: data["captures"]["tear_post"].update(
                visiblePixels=data["captures"]["tear_post"]["visiblePixels"] + 1))
        with self.assertRaisesRegex(ValueError, "digest"):
            self.verify(lambda data: data["captures"]["tear_pre"].update(pngSha256="0" * 64))
        with self.assertRaisesRegex(ValueError, "profilerFrameFailed"):
            self.verify(lambda data: data["captures"]["tear_post"].update(profilerFrameFailed=True))
        with self.assertRaisesRegex(ValueError, "effectTime"):
            self.verify(lambda data: data["captures"]["tear_interp"].update(effectTime=9.0))
        with self.assertRaisesRegex(ValueError, "Missing capture metadata"):
            self.verify(lambda data: data["captures"].pop("tear_restored_pre"))
        (self.out / "tear_pre.png").unlink()
        with self.assertRaisesRegex(ValueError, "Missing capture file"):
            self.verify()

    def test_phase_actual_signature_mismatch_is_rejected_despite_equality_flag(self):
        # The equality flag is not the oracle: the recorded actual stream must match
        # the independent current-visit expected stream.
        def mutate(data):
            data["metrics"]["phaseVisit"]["fractions"]["0.5"]["actualPositionsSha256"] = "d" * 64
            data["metrics"]["phaseVisit"]["fractions"]["0.5"]["matchesCurrentVisit"] = True

        with self.assertRaisesRegex(ValueError, "differs from the current visit"):
            self.verify(mutate)

    def test_phase_visits_that_are_equal_are_rejected(self):
        def mutate(data):
            phase = data["metrics"]["phaseVisit"]
            phase.update(newVisit=0, primedVisit=0, previousPublishedVisit=0,
                         currentPublishedVisit=0)

        with self.assertRaisesRegex(ValueError, "must differ"):
            self.verify(mutate)

    def test_wire_vertex_count_must_be_six_per_live_triangle(self):
        def mutate(data):
            data["metrics"]["wireAfterTear"].update(vertexCount=512)

        with self.assertRaisesRegex(ValueError, "6 vertices per live triangle"):
            self.verify(mutate)

    def test_pin_drift_across_the_tear_is_rejected(self):
        def mutate(data):
            after = data["metrics"]["topEdgePinsAfterTear"]
            drifted = list(after["afterPinnedPositions"])
            drifted[0] += 0.25
            after["afterPinnedPositions"] = drifted

        with self.assertRaisesRegex(ValueError, "pinned coordinates drifted"):
            self.verify(mutate)

    def test_pin_mapping_must_come_from_the_authored_top_edge(self):
        def mutate(data):
            data["metrics"]["topEdgePins"]["pinnedIndices"] = [0, 1, 2]

        with self.assertRaisesRegex(ValueError, "pinnedIndices"):
            self.verify(mutate)

    def test_transition_frame_replaced_by_the_primed_before_frame_is_rejected(self):
        shutil.copyfile(self.out / "phase_before.png", self.out / "phase_transition_0.png")
        self.report["captures"]["phase_transition_0"]["pngSha256"] = PROBE.hashlib.sha256(
            (self.out / "phase_transition_0.png").read_bytes()).hexdigest()
        with self.assertRaisesRegex(ValueError, "identical"):
            self.verify()

    def test_missing_extra_capture_is_rejected(self):
        for name in ("tear_wire_pre", "tear_wire_post", "phase_before",
                     "phase_transition_0", "phase_transition_1"):
            with self.subTest(name=name):
                data = copy.deepcopy(self.report)
                data["captures"].pop(name)
                with self.assertRaisesRegex(ValueError, "Missing capture metadata"):
                    PROBE.verify_result(self.out, data)

    def test_stale_post_image_copied_from_pre_with_updated_metadata_is_rejected(self):
        # Same decoded content as the pre-tear frame, but with post metadata and a
        # matching updated hash/count: only a decoded-content comparison can catch it.
        shutil.copyfile(self.out / "tear_pre.png", self.out / "tear_post.png")
        self.report["captures"]["tear_post"]["pngSha256"] = PROBE.hashlib.sha256(
            (self.out / "tear_post.png").read_bytes()).hexdigest()
        self.report["captures"]["tear_interp"]["pngSha256"] = self.report["captures"]["tear_post"]["pngSha256"]
        shutil.copyfile(self.out / "tear_post.png", self.out / "tear_interp.png")
        with self.assertRaisesRegex(ValueError, "identical"):
            self.verify()

    def test_wrong_restore_image_with_updated_metadata_is_rejected(self):
        shutil.copyfile(self.out / "tear_post.png", self.out / "tear_restored_pre.png")
        self.report["captures"]["tear_restored_pre"]["pngSha256"] = PROBE.hashlib.sha256(
            (self.out / "tear_restored_pre.png").read_bytes()).hexdigest()
        with self.assertRaisesRegex(ValueError, "tear_restored_pre"):
            self.verify()

    def test_distinct_pre_and_post_with_interp_equal_post_and_restored_equal_pre_passes(self):
        self.assertNotEqual((self.out / "tear_pre.png").read_bytes(),
                            (self.out / "tear_post.png").read_bytes())
        self.assertEqual((self.out / "tear_restored_pre.png").read_bytes(),
                         (self.out / "tear_pre.png").read_bytes())
        self.assertEqual((self.out / "tear_interp.png").read_bytes(),
                         (self.out / "tear_post.png").read_bytes())
        self.verify()

    def test_old_success_only_report_on_disk_is_rejected_not_relabelled(self):
        (self.out / "result.json").write_text(json.dumps({
            "backend": "CPU", "renderPipeline": "vanilla",
            "captures": {"tear_pre": {"visiblePixels": 1}}, "metrics": {}, "success": True,
        }), encoding="utf-8")
        completed = subprocess.run(
            [sys.executable, "-O", str(SCRIPT), "--verify-only", str(self.out)],
            capture_output=True, text=True, check=False,
        )
        self.assertNotEqual(completed.returncode, 0)
        self.assertIn("schema", completed.stderr.lower())

    def test_capture_submitted_vertices_and_live_triangles_must_match_the_recorded_topology(self):
        # Each mutation corrupts ONLY the actual capture count: the expected fields,
        # wire digests and phase signatures stay exactly as the probe published them.
        def wire_live_triangles(data):
            # Keep liveTriangles*6 internally consistent so only the cross-check against
            # metrics.preTriangleCount can reject this capture.
            data["captures"]["tear_wire_pre"].update(
                liveTriangles=127, expectedSubmittedVertices=762, submittedVertices=762)

        cases = (
            ("tear_pre", lambda d: d["captures"]["tear_pre"].update(submittedVertices=383),
             r"captures\.tear_pre\.submittedVertices must be 3\*metrics\.preTriangleCount"),
            ("tear_post", lambda d: d["captures"]["tear_post"].update(submittedVertices=383),
             r"captures\.tear_post\.submittedVertices must be 3\*metrics\.postTriangleCount"),
            ("wire_pre_live", wire_live_triangles,
             r"captures\.tear_wire_pre\.liveTriangles must equal metrics\.preTriangleCount"),
            ("wire_pre_submitted", lambda d: d["captures"]["tear_wire_pre"].update(submittedVertices=767),
             r"captures\.tear_wire_pre\.submittedVertices must be 6\*128 line vertices"),
            ("wire_post_submitted", lambda d: d["captures"]["tear_wire_post"].update(submittedVertices=767),
             r"captures\.tear_wire_post\.submittedVertices must be 6\*128 line vertices"),
            ("phase_before", lambda d: d["captures"]["phase_before"].update(submittedVertices=51),
             r"captures\.phase_before\.submittedVertices must be 3\*metrics\.phaseVisit\.triangleCount"),
            ("phase_transition_0", lambda d: d["captures"]["phase_transition_0"].update(submittedVertices=51),
             r"captures\.phase_transition_0\.submittedVertices must be 3\*metrics\.phaseVisit\.triangleCount"),
            ("phase_transition_1", lambda d: d["captures"]["phase_transition_1"].update(submittedVertices=51),
             r"captures\.phase_transition_1\.submittedVertices must be 3\*metrics\.phaseVisit\.triangleCount"),
        )
        for label, mutate, message in cases:
            with self.subTest(label=label), self.assertRaisesRegex(ValueError, message):
                self.verify(mutate)

    def test_normal_launch_selects_a_unique_fresh_report_directory(self):
        reports = self.out / "runtime/build/reports/mesh-tear-probe"
        reports.mkdir(parents=True)
        sentinel_report = reports / "result.json"
        sentinel_report.write_text('{"sentinel": true}', encoding="utf-8")
        sentinel_png = reports / "tear_pre.png"
        sentinel_png.write_bytes(b"sentinel-png-bytes")
        launches = []

        def fake_run_client(out, *args, **kwargs):
            launches.append(out)
            # mkdtemp must return a new child, never the shared parent: the helper
            # unlinks result.json/PNGs in whatever directory it is handed.
            self.assertEqual(reports, out.parent)
            self.assertTrue(out.is_dir())
            self.assertIn(str(out), sys.stdout.getvalue(),
                          "the selected directory must be printed before the launch")
            report = valid_report(out)
            (out / "result.json").write_text(json.dumps(report), encoding="utf-8")
            return report

        stdout = io.StringIO()
        with mock.patch.object(PROBE, "ROOT", self.out), \
                mock.patch.object(PROBE.CLIENT, "run_client", side_effect=fake_run_client), \
                mock.patch.object(sys, "argv", [str(SCRIPT)]), \
                redirect_stdout(stdout):
            PROBE.main()
            PROBE.main()

        self.assertEqual(2, len(launches))
        self.assertEqual(2, len({str(path) for path in launches}))
        for path in launches:
            self.assertTrue(path.is_dir())
            self.assertTrue((path / "result.json").is_file())
        # The pre-existing parent report and PNG were never unlinked or overwritten.
        self.assertEqual('{"sentinel": true}', sentinel_report.read_text(encoding="utf-8"))
        self.assertEqual(b"sentinel-png-bytes", sentinel_png.read_bytes())
        for path in launches:
            self.assertNotEqual(str(path), str(reports))

    def test_optimized_python_still_rejects_an_inconsistent_digest(self):
        (self.out / "result.json").write_text(json.dumps(self.report), encoding="utf-8")
        completed = subprocess.run(
            [sys.executable, "-O", str(SCRIPT), "--verify-only", str(self.out)],
            capture_output=True, text=True, check=False,
        )
        self.assertEqual(completed.returncode, 0,
                         msg=f"valid fixture failed under -O: {completed.stderr}")

        broken = copy.deepcopy(self.report)
        broken["metrics"]["continuation"][2]["restored"]["currentMeshSha256"] = "6" * 64
        (self.out / "result.json").write_text(json.dumps(broken), encoding="utf-8")
        completed = subprocess.run(
            [sys.executable, "-O", str(SCRIPT), "--verify-only", str(self.out)],
            capture_output=True, text=True, check=False,
        )
        self.assertNotEqual(completed.returncode, 0)
        self.assertIn("current mesh digests", completed.stderr)


if __name__ == "__main__":
    unittest.main()
