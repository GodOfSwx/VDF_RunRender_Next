"""Report-verifier regressions; these tests never start a Minecraft client."""
import copy
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

SCRIPT = Path(__file__).resolve().parents[1] / "run-basic-geometry-probe.py"
SPEC = importlib.util.spec_from_file_location("basic_geometry_probe", SCRIPT)
PROBE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(PROBE)
EXPECTED = {"pyramid": (0, 20), "cone": (12, 96), "annulus": (32, 128),
            "arc_blade": (0, 576), "ring_shell": (0, 768)}


class BasicGeometryVerifierTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.out = Path(self.temp.name)
        for filename in PROBE.REQUIRED_IMAGES:
            (self.out / filename).write_bytes(b"x" * 600)
        self.data = {"success": True, "backend": "CPU", "renderPipeline": "vanilla",
                     "qualityMode": "AUTO", "captures": {}}
        for case, (detail, count) in EXPECTED.items():
            self.data["captures"][case] = {
                "visiblePixels": 42, "submittedVertices": count, "expectedVertices": count,
                "selectedDetail": detail, "reservedVertices": count,
                "admitted": True, "profilerFrameFailed": False}
        self.png = patch.object(PROBE.CLIENT.PNG, "parse_png", return_value=(768, 512, []))
        self.visible = patch.object(PROBE.CLIENT.PNG, "count_visible_pixels", return_value=42)
        self.png.start()
        self.visible.start()
        self.addCleanup(self.png.stop)
        self.addCleanup(self.visible.stop)

    def rejected(self, data=None):
        with self.assertRaises((ValueError, AssertionError)):
            PROBE.verify_result(self.out, self.data if data is None else data)

    def test_complete_report_is_accepted(self):
        PROBE.verify_result(self.out, self.data)

    def test_missing_case_and_failed_frame_are_rejected(self):
        missing = copy.deepcopy(self.data)
        del missing["captures"]["cone"]
        self.rejected(missing)
        self.data["captures"]["cone"]["profilerFrameFailed"] = True
        self.rejected()

    def test_positive_but_incorrect_vertex_counts_are_rejected(self):
        self.data["captures"]["cone"]["submittedVertices"] = 4
        self.rejected()

    def test_report_cannot_self_certify_a_wrong_expected_count(self):
        self.data["captures"]["cone"]["expectedVertices"] = 4
        self.data["captures"]["cone"]["submittedVertices"] = 4
        self.rejected()

    def test_boolean_is_not_an_integer_measurement(self):
        for field in ("visiblePixels", "submittedVertices", "expectedVertices", "selectedDetail", "reservedVertices"):
            with self.subTest(field=field):
                wrong = copy.deepcopy(self.data)
                wrong["captures"]["pyramid"][field] = True
                self.rejected(wrong)

    def test_quality_admission_and_reservation_are_required(self):
        for field, value in (("admitted", False), ("reservedVertices", 19), ("selectedDetail", 12)):
            with self.subTest(field=field):
                wrong = copy.deepcopy(self.data)
                wrong["captures"]["pyramid"][field] = value
                self.rejected(wrong)
        self.data["qualityMode"] = "FULL"
        self.rejected()

    def test_missing_or_blank_capture_is_rejected(self):
        (self.out / PROBE.REQUIRED_IMAGES[0]).unlink()
        self.rejected()
        (self.out / PROBE.REQUIRED_IMAGES[0]).write_bytes(b"x" * 600)
        with patch.object(PROBE.CLIENT.PNG, "count_visible_pixels", return_value=0):
            self.rejected()

    def test_corrupt_capture_is_rejected(self):
        with patch.object(PROBE.CLIENT.PNG, "parse_png", side_effect=RuntimeError("bad PNG")):
            self.rejected()

    def test_backend_and_unsuccessful_report_are_rejected(self):
        wrong = copy.deepcopy(self.data)
        wrong["backend"] = "GPU"
        self.rejected(wrong)
        self.data["success"] = False
        self.rejected()

    def test_optimized_python_still_rejects_invalid_report_without_launching_client(self):
        self.data["success"] = False
        (self.out / "result.json").write_text(json.dumps(self.data), encoding="utf-8")
        result = subprocess.run([sys.executable, "-O", str(SCRIPT), "--verify-only", str(self.out)],
                                capture_output=True, text=True, timeout=30)
        self.assertNotEqual(0, result.returncode)
        self.assertIn("No successful probe result", result.stderr)


if __name__ == "__main__":
    unittest.main()
