from __future__ import annotations

import copy
import importlib.util
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location(
    "dynamic_mesh_probe", ROOT / "tools/run-dynamic-mesh-probe.py"
)
PROBE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(PROBE)


def mixed_report() -> dict:
    """Independent literal report fixture for the locked 20-rod/10-cloth workload."""
    run = {
        "id": "run-1",
        "backend": "fake_benchmark_consumer",
        "renderPipeline": "vanilla",
        "workloadHash": "d9b2f7318bfa1bed310c026a1fc17faea14ececfe59096e8c400ffa7580a3b20",
        "warmupTicks": 300,
        "warmupFrames": 300,
        "measuredTicks": 500,
        "measuredFrames": 1000,
        "simulationTicksPerEffect": 800,
        "effectAgeSecondsBeforeMeasurement": 7.5,
        "effectAgeSecondsAfterMeasurement": 20.0,
        "sampleCounts": {"solve": 500, "publish": 500, "submit": 1000},
        "samples": {
            "solveMs": [1.0] * 500,
            "publishMs": [0.5] * 500,
            "submitMs": [1.0] * 1000,
        },
        "solveMsP50": 1.0,
        "solveMsP95": 1.0,
        "solveMsMax": 1.0,
        "publishMsP50": 0.5,
        "publishMsP95": 0.5,
        "publishMsMax": 0.5,
        "submitMsP50": 1.0,
        "submitMsP95": 1.0,
        "submitMsMax": 1.0,
        "whipCount": 20,
        "clothCount": 10,
        "activeVertices": 7210,
        "activeTriangles": 12480,
        "activeCorners": 37440,
        "submittedVertices": 37440000,
    }
    return {
        "workloads": {
            "standard_mixed": {
                "whipCount": 20,
                "clothCount": 10,
                "activeVertices": 7210,
                "activeTriangles": 12480,
                "activeCorners": 37440,
                "backend": "fake_benchmark_consumer",
                "renderPipeline": "vanilla",
                "workloadIdentity": {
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
                    "backend": "fake_benchmark_consumer",
                    "renderPipeline": "vanilla",
                    "boundaries": {
                        "solve": "core.advance(dt) for every configured effect",
                        "publish": "snapshotMeshInto(currentMesh) for every configured effect",
                        "submit": "renderDynamicMeshes with BenchmarkConsumer for every configured effect",
                    },
                },
                "workloadHash": "d9b2f7318bfa1bed310c026a1fc17faea14ececfe59096e8c400ffa7580a3b20",
                "solveMsP95": 1.0,
                "solveMsMedian": 1.0,
                "solveMsMax": 1.0,
                "publishMsP95": 0.5,
                "publishMsMedian": 0.5,
                "publishMsMax": 0.5,
                "submitMsP95": 1.0,
                "submitMsMedian": 1.0,
                "submitMsMax": 1.0,
                "runCount": 3,
                "warmupTicksPerRun": 300,
                "warmupFramesPerRun": 300,
                "measuredTicksPerRun": 500,
                "measuredFramesPerRun": 1000,
                "runs": [
                    {**copy.deepcopy(run), "id": "run-1"},
                    {**copy.deepcopy(run), "id": "run-2"},
                    {**copy.deepcopy(run), "id": "run-3"},
                ],
            }
        }
    }


class DynamicMeshMixedWorkloadTests(unittest.TestCase):
    def setUp(self):
        self.report = mixed_report()

    def verify(self):
        return PROBE.verify_mixed_workload(self.report)

    def test_three_independent_valid_runs_pass(self):
        self.assertIsNone(self.verify())

    def test_slow_run_fails_even_when_aggregate_is_fast(self):
        mixed = self.report["workloads"]["standard_mixed"]
        slow_run = mixed["runs"][2]
        slow_run["samples"]["solveMs"][-30:] = [3.4] * 30
        slow_run["solveMsP95"] = 3.4
        slow_run["solveMsMax"] = 3.4
        mixed["solveMsMax"] = 3.4
        with self.assertRaises(ValueError) as ctx:
            self.verify()
        self.assertIn("run-3", str(ctx.exception))
        self.assertIn("solve p95 exceeded 3.0", str(ctx.exception))

    def test_missing_run_fails(self):
        del self.report["workloads"]["standard_mixed"]["runs"][2]
        with self.assertRaises(ValueError) as ctx:
            self.verify()
        self.assertIn("exactly 3", str(ctx.exception))

    def test_duplicate_run_id_fails(self):
        self.report["workloads"]["standard_mixed"]["runs"][2]["id"] = "run-2"
        with self.assertRaises(ValueError) as ctx:
            self.verify()
        self.assertIn("run IDs", str(ctx.exception))

    def test_boolean_nan_and_infinities_are_not_numeric_samples(self):
        for invalid in (True, float("nan"), float("inf"), float("-inf")):
            with self.subTest(value=invalid):
                report = mixed_report()
                report["workloads"]["standard_mixed"]["runs"][0]["samples"]["solveMs"][0] = invalid
                with self.assertRaises(ValueError):
                    PROBE.verify_mixed_workload(report)

    def test_missing_sample_field_fails(self):
        del self.report["workloads"]["standard_mixed"]["runs"][0]["samples"]["publishMs"]
        with self.assertRaises(ValueError) as ctx:
            self.verify()
        self.assertIn("publishMs", str(ctx.exception))

    def test_sample_count_and_raw_length_must_match_locked_window(self):
        run = self.report["workloads"]["standard_mixed"]["runs"][0]
        run["samples"]["submitMs"].pop()
        with self.assertRaises(ValueError) as ctx:
            self.verify()
        self.assertIn("submit", str(ctx.exception))

    def test_under_workload_counts_and_geometry_fail(self):
        mutations = (
            ("whipCount", 19),
            ("clothCount", 9),
            ("activeTriangles", 12479),
            ("activeCorners", 37437),
        )
        for key, value in mutations:
            with self.subTest(key=key):
                report = mixed_report()
                report["workloads"]["standard_mixed"][key] = value
                with self.assertRaises(ValueError):
                    PROBE.verify_mixed_workload(report)

    def test_zero_consumer_submission_fails_with_correct_topology(self):
        self.report["workloads"]["standard_mixed"]["runs"][1]["submittedVertices"] = 0
        with self.assertRaises(ValueError) as ctx:
            self.verify()
        self.assertIn("submittedVertices", str(ctx.exception))

    def test_under_topology_fails(self):
        self.report["workloads"]["standard_mixed"]["workloadIdentity"]["rodNodes"] = 23
        with self.assertRaises(ValueError) as ctx:
            self.verify()
        self.assertIn("identity", str(ctx.exception).lower())

    def test_camera_and_submission_setup_are_pinned(self):
        identity = self.report["workloads"]["standard_mixed"]["workloadIdentity"]
        identity["measuredInterpolationPattern"] = "0.5"
        with self.assertRaises(ValueError) as ctx:
            self.verify()
        self.assertIn("identity", str(ctx.exception).lower())

    def test_changed_source_asset_hash_fails(self):
        self.report["workloads"]["standard_mixed"]["workloadIdentity"]["clothAssetSha256"] = "0" * 64
        with self.assertRaises(ValueError) as ctx:
            self.verify()
        self.assertIn("identity", str(ctx.exception).lower())

    def test_wrong_backend_fails(self):
        self.report["workloads"]["standard_mixed"]["runs"][1]["backend"] = "vanilla_buffer_source"
        with self.assertRaises(ValueError) as ctx:
            self.verify()
        self.assertIn("backend", str(ctx.exception).lower())

    def test_invalid_aggregate_bool_nan_and_missing_fail(self):
        for invalid in (True, float("nan"), float("inf"), None):
            with self.subTest(value=invalid):
                report = mixed_report()
                report["workloads"]["standard_mixed"]["solveMsP95"] = invalid
                with self.assertRaises(ValueError):
                    PROBE.verify_mixed_workload(report)

    def test_boolean_zero_is_not_a_zero_allocation_measurement(self):
        with self.assertRaises(ValueError) as ctx:
            PROBE.verify_benchmark_consumer_allocation({
                "allocationCounterAvailable": True,
                "benchmarkConsumerSteadyStateHeapAllocationsBytes": False,
            })
        self.assertIn("False", str(ctx.exception))

    def test_unavailable_allocation_counter_is_not_zero(self):
        with self.assertRaises(ValueError) as ctx:
            PROBE.verify_benchmark_consumer_allocation({
                "allocationCounterAvailable": False,
                "benchmarkConsumerSteadyStateHeapAllocationsBytes": 0,
            })
        self.assertIn("unavailable", str(ctx.exception))

    def test_workload_hash_is_required_and_shared_by_every_run(self):
        self.report["workloads"]["standard_mixed"]["runs"][0]["workloadHash"] = "other"
        with self.assertRaises(ValueError) as ctx:
            self.verify()
        self.assertIn("hash", str(ctx.exception).lower())

    def test_missing_aggregate_metric_fails(self):
        del self.report["workloads"]["standard_mixed"]["solveMsP95"]
        with self.assertRaises(ValueError) as ctx:
            self.verify()
        self.assertIn("solveMsP95", str(ctx.exception))


class DynamicMeshPngValidationTests(unittest.TestCase):
    def test_bad_signature_fails_even_when_assertions_are_optimized_away(self):
        with tempfile.TemporaryDirectory(dir=ROOT / "tools/tests") as directory:
            path = Path(directory) / "bad-signature.png"
            PROBE.CLIENT.PNG.write_png_rgba(path, 1, 1, bytearray((255, 255, 255, 255)))
            content = bytearray(path.read_bytes())
            content[0] = 0
            path.write_bytes(content)
            with self.assertRaises(ValueError) as ctx:
                PROBE.parse_verified_png(path)
            self.assertIn("signature", str(ctx.exception).lower())

    def test_bad_crc_fails(self):
        with tempfile.TemporaryDirectory(dir=ROOT / "tools/tests") as directory:
            path = Path(directory) / "bad-crc.png"
            PROBE.CLIENT.PNG.write_png_rgba(path, 1, 1, bytearray((255, 255, 255, 255)))
            content = bytearray(path.read_bytes())
            content[-1] ^= 0x01
            path.write_bytes(content)
            with self.assertRaises(ValueError) as ctx:
                PROBE.parse_verified_png(path)
            self.assertIn("crc", str(ctx.exception).lower())


class DynamicMeshVerifyOnlyTests(unittest.TestCase):
    def test_verify_only_uses_report_without_starting_client(self):
        report = {
            "success": True,
            "backend": "CPU",
            "renderPipeline": "vanilla",
            "captures": {
                "whip_start": {"visiblePixels": 20, "submittedVertices": 216},
                "whip_curl": {"visiblePixels": 20, "submittedVertices": 216},
                "cloth_start": {"visiblePixels": 20, "submittedVertices": 289},
                "cloth_billow": {"visiblePixels": 20, "submittedVertices": 289},
                "cloth_pause": {"visiblePixels": 20, "submittedVertices": 289},
                "cloth_wire": {"visiblePixels": 20, "submittedVertices": 3072},
                "cloth_expired": {"visiblePixels": 0, "submittedVertices": 0},
            },
            "metrics": {
                "whipVertexCount": 216,
                "whipTriangleCount": 368,
                "whipCull": True,
                "clothVertexCount": 289,
                "clothTriangleCount": 512,
                "clothCull": False,
            },
            "continuity": {"pauseStable": True, "managerActiveCountAfterDrain": 0},
            "allocationCounterAvailable": True,
            "benchmarkConsumerSteadyStateHeapAllocationsBytes": 0,
            "workloads": {"single": {}, **mixed_report()["workloads"]},
        }
        with tempfile.TemporaryDirectory(dir=ROOT / "tools/tests") as directory:
            out = Path(directory)
            (out / "result.json").write_text(json.dumps(report), encoding="utf-8")
            for name in PROBE.REQUIRED_IMAGES:
                pixels = bytearray((24, 24, 24, 255)) * (768 * 512)
                if name != "mesh_cloth_expired.png":
                    pixels[4:8] = bytes((240, 240, 240, 255))
                PROBE.CLIENT.PNG.write_png_rgba(out / name, 768, 512, pixels)

            boolean_count_cases = (
                (("continuity", "managerActiveCountAfterDrain"), False),
                (("captures", "cloth_expired", "visiblePixels"), False),
                (("captures", "cloth_expired", "submittedVertices"), False),
                (("captures", "whip_start", "visiblePixels"), True),
            )
            for path, invalid_value in boolean_count_cases:
                invalid = copy.deepcopy(report)
                cursor = invalid
                for part in path[:-1]:
                    cursor = cursor[part]
                cursor[path[-1]] = invalid_value
                with self.subTest(path=path), self.assertRaises(ValueError):
                    PROBE.verify_result(out, invalid)

            false_zero = copy.deepcopy(report)
            false_zero["benchmarkConsumerSteadyStateHeapAllocationsBytes"] = False
            with self.assertRaises(ValueError) as ctx:
                PROBE.verify_result(out, false_zero)
            self.assertIn("False", str(ctx.exception))

            with patch.object(sys, "argv", ["run-dynamic-mesh-probe.py", "--verify-only", str(out)]):
                with patch.object(PROBE.CLIENT, "run_client", side_effect=AssertionError("client started")):
                    PROBE.main()


if __name__ == "__main__":
    unittest.main(verbosity=2)
