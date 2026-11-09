#!/usr/bin/env python3
"""H1 regression suite for the current dynamic-mesh report contract.

Run with:

    python -m unittest tools.test_dynamic_mesh_verifier -v
"""
from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from tools.tests.test_dynamic_mesh_probe import PROBE, mixed_report


ROOT = Path(__file__).resolve().parents[1]


def _set_metric(workload: dict, metric: str, value) -> None:
    sample_field = f"{metric}Ms"
    for run in workload["runs"]:
        samples = run["samples"][sample_field]
        samples[:] = [value] * len(samples)
        run[f"{sample_field}P50"] = value
        run[f"{sample_field}P95"] = value
        run[f"{sample_field}Max"] = value
    workload[f"{sample_field}P95"] = value
    workload[f"{sample_field}Median"] = value
    workload[f"{sample_field}Max"] = value


def base_result(solve=1.0, publish=0.5, submit=1.0, cloth=10, whip=20,
                triangles=12480, corners=37440, alloc=0, success=True):
    capture_names = ["whip_start", "whip_curl", "cloth_start", "cloth_billow",
                     "cloth_pause", "cloth_wire", "cloth_expired"]
    captures = {}
    for name in capture_names:
        captures[name] = {"visiblePixels": 0 if name == "cloth_expired" else 1500,
                          "submittedVertices": 0 if name == "cloth_expired" else 512 * 6}
    mixed = mixed_report()["workloads"]["standard_mixed"]
    mixed["whipCount"] = whip
    mixed["clothCount"] = cloth
    mixed["activeTriangles"] = triangles
    mixed["activeCorners"] = corners
    for run in mixed["runs"]:
        run["whipCount"] = whip
        run["clothCount"] = cloth
        run["activeTriangles"] = triangles
        run["activeCorners"] = corners
        run["submittedVertices"] = corners * 1000
    _set_metric(mixed, "solve", solve)
    _set_metric(mixed, "publish", publish)
    _set_metric(mixed, "submit", submit)
    return {
        "success": success,
        "backend": "CPU",
        "renderPipeline": "vanilla",
        "allocationCounterAvailable": True,
        "benchmarkConsumerSteadyStateHeapAllocationsBytes": alloc,
        "captures": captures,
        "metrics": {
            "whipVertexCount": 216, "whipTriangleCount": 368, "whipCull": True,
            "clothVertexCount": 289, "clothTriangleCount": 512, "clothCull": False,
        },
        "continuity": {"pauseStable": True, "managerActiveCountAfterDrain": 0},
        "workloads": {
            "single": {"solveMsP95": 0.4},
            "standard_mixed": mixed,
        },
    }


class VerifierBudgetTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(dir=ROOT / "tools/tests")
        self.out = Path(self.tmp.name)
        for name in PROBE.REQUIRED_IMAGES:
            pixels = bytearray((24, 24, 24, 255)) * (768 * 512)
            if name != "mesh_cloth_expired.png":
                pixels[4:8] = bytes((240, 240, 240, 255))
            PROBE.CLIENT.PNG.write_png_rgba(self.out / name, 768, 512, pixels)

    def tearDown(self):
        self.tmp.cleanup()

    def _verify(self, data):
        PROBE.verify_result(self.out, data, None)
        return True

    def test_valid_budgets_pass(self):
        self.assertTrue(self._verify(base_result()))

    def test_solve_budget_exceeded_fails(self):
        with self.assertRaises(ValueError) as ctx:
            self._verify(base_result(solve=3.4))
        self.assertIn("run-1 solve p95 exceeded 3.0 ms", str(ctx.exception))

    def test_publish_budget_exceeded_fails(self):
        with self.assertRaises(ValueError) as ctx:
            self._verify(base_result(publish=1.2))
        self.assertIn("run-1 publish p95 exceeded 1.0 ms", str(ctx.exception))

    def test_submit_budget_exceeded_fails(self):
        with self.assertRaises(ValueError) as ctx:
            self._verify(base_result(submit=2.5))
        self.assertIn("run-1 submit p95 exceeded 2.0 ms", str(ctx.exception))

    def test_missing_metric_fails_even_when_success_true(self):
        data = base_result()
        del data["workloads"]["standard_mixed"]["solveMsP95"]
        with self.assertRaises(ValueError) as ctx:
            self._verify(data)
        self.assertIn("Invalid aggregate solveMsP95", str(ctx.exception))

    def test_nan_metric_fails(self):
        data = base_result()
        data["workloads"]["standard_mixed"]["publishMsP95"] = float("nan")
        with self.assertRaises(ValueError) as ctx:
            self._verify(data)
        self.assertIn("Invalid aggregate publishMsP95", str(ctx.exception))

    def test_reduced_workload_count_fails(self):
        with self.assertRaises(ValueError) as ctx:
            self._verify(base_result(cloth=8, whip=20))
        self.assertIn("Standard mixed clothCount mismatch", str(ctx.exception))

    def test_wrong_backend_fails(self):
        data = base_result()
        data["backend"] = "GL43"
        with self.assertRaises(ValueError):
            self._verify(data)

    def test_false_success_with_bad_budget_still_fails(self):
        # A report saying success=true must still fail when a run exceeds its budget.
        with self.assertRaises(ValueError):
            self._verify(base_result(solve=14.0, success=True))

    def test_nonzero_allocation_fails(self):
        with self.assertRaises(ValueError) as ctx:
            self._verify(base_result(alloc=512))
        self.assertIn("must be 0 bytes", str(ctx.exception))

    def test_out_of_range_triangle_count_fails(self):
        with self.assertRaises(ValueError):
            self._verify(base_result(triangles=8000))


if __name__ == "__main__":
    unittest.main(verbosity=2)
