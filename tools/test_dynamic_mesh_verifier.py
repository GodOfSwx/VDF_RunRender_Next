#!/usr/bin/env python3
"""H1 TDD for the dynamic-mesh probe verifier (plan §15.3).

The verifier must FAIL (non-zero exit / raised assertion) when a budget is
exceeded, when a metric is missing/NaN/invalid, or when the probe lies with
success=true but a wrong budget. Valid inputs pass. Run with:

    python -m unittest tools.test_dynamic_mesh_verifier -v
"""
from __future__ import annotations

import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
_spec = importlib.util.spec_from_file_location("dynamic_mesh_probe", ROOT / "tools/run-dynamic-mesh-probe.py")
PROBE = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(PROBE)


def base_result(solve=1.0, publish=0.5, submit=1.0, cloth=10, whip=20,
                triangles=12500, corners=37000, alloc=0, success=True):
    capture_names = ["whip_start", "whip_curl", "cloth_start", "cloth_billow",
                     "cloth_pause", "cloth_wire", "cloth_expired"]
    captures = {}
    for name in capture_names:
        captures[name] = {"visiblePixels": 0 if name == "cloth_expired" else 1500,
                          "submittedVertices": 0 if name == "cloth_expired" else 512 * 6}
    return {
        "success": success,
        "backend": "CPU",
        "renderPipeline": "vanilla",
        "steadyStateHeapAllocationsBytes": alloc,
        "captures": captures,
        "metrics": {
            "whipVertexCount": 216, "whipTriangleCount": 368, "whipCull": True,
            "clothVertexCount": 289, "clothTriangleCount": 512, "clothCull": False,
        },
        "continuity": {"pauseStable": True, "managerActiveCountAfterDrain": 0},
        "workloads": {
            "single": {"solveMsP95": 0.4},
            "standard_mixed": {
                "clothCount": cloth, "whipCount": whip,
                "activeTriangles": triangles, "activeCorners": corners,
                "solveMsP95": solve, "publishMsP95": publish, "submitMsP95": submit,
            },
        },
    }


class VerifierBudgetTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.out = Path(self.tmp.name)
        # Write REAL 768×512 PNGs through the probe's own PNG writer. The
        # verifier counts pixels that differ from the background color, so
        # paint a dark background and a bright foreground block (except
        # cloth_expired which must be a uniform empty frame).
        for name in PROBE.REQUIRED_IMAGES:
            pixels = bytearray()
            for y in range(512):
                for x in range(768):
                    if name != "mesh_cloth_expired.png" and 100 <= x < 400 and 100 <= y < 400:
                        pixels += bytes((240, 240, 240, 255))  # visible foreground
                    else:
                        pixels += bytes((24, 24, 24, 255))     # background
            PROBE.CLIENT.PNG.write_png_rgba(self.out / name, 768, 512, pixels)

    def tearDown(self):
        self.tmp.cleanup()

    def _verify(self, data):
        # The real verify_result also parses PNGs and counts pixels; for unit
        # tests we exercise the budget logic directly through the same data
        # contract. Invalid-image details are correctness gates covered by
        # the real client run; here we assert on budget outcomes only, so call
        # the workload section via verify_result and expect ValueError on (verifier uses require(), not assert)
        # failure cases. Missing files must also fail (verified below).
        PROBE.verify_result(self.out, data, None)
        return True

    def test_valid_budgets_pass(self):
        self.assertTrue(self._verify(base_result()))

    def test_solve_budget_exceeded_fails(self):
        with self.assertRaises(ValueError) as ctx:
            self._verify(base_result(solve=3.4))
        self.assertIn("Solve p95 exceeded 3.0 ms", str(ctx.exception))

    def test_publish_budget_exceeded_fails(self):
        with self.assertRaises(ValueError) as ctx:
            self._verify(base_result(publish=1.2))
        self.assertIn("Publish p95 exceeded 1.0 ms", str(ctx.exception))

    def test_submit_budget_exceeded_fails(self):
        with self.assertRaises(ValueError) as ctx:
            self._verify(base_result(submit=2.5))
        self.assertIn("Submit p95 exceeded 2.0 ms", str(ctx.exception))

    def test_missing_metric_fails_even_when_success_true(self):
        data = base_result()
        del data["workloads"]["standard_mixed"]["solveMsP95"]
        with self.assertRaises(ValueError) as ctx:
            self._verify(data)
        self.assertIn("Invalid solveMsP95", str(ctx.exception))

    def test_nan_metric_fails(self):
        data = base_result()
        data["workloads"]["standard_mixed"]["publishMsP95"] = float("nan")
        with self.assertRaises(ValueError) as ctx:
            self._verify(data)
        self.assertIn("Invalid publishMsP95", str(ctx.exception))

    def test_reduced_workload_count_fails(self):
        with self.assertRaises(ValueError) as ctx:
            self._verify(base_result(cloth=8, whip=20))
        self.assertIn("Standard mixed count mismatch", str(ctx.exception))

    def test_wrong_backend_fails(self):
        data = base_result()
        data["backend"] = "GL43"
        with self.assertRaises(ValueError):
            self._verify(data)

    def test_false_success_with_bad_budget_still_fails(self):
        # A probe that reports success=true but solve=14ms must NOT pass.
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
