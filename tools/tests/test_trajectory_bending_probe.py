import copy
import importlib.util
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("trajectory_probe", ROOT / "tools/run-trajectory-bending-probe.py")
probe = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(probe)


def valid_result():
    lane = {"age": 1.2, "x": 3.4, "y": 0., "z": 0., "deflectionY": 0.}
    captures = {stage: {"visiblePixels": 200, "submittedVertices": 1200,
                       "submittedRibbons": 12, "profilerFrameFailed": False,
                       "particleCount": 24} for stage in probe.STAGES[:-1]}
    for stage in ("entering", "leaving"):
        captures[stage]["lanes"] = {name: copy.deepcopy(lane) for name in ("reference", "attract", "repel")}
    captures["leaving"]["lanes"]["attract"]["deflectionY"] = .8
    captures["leaving"]["lanes"]["repel"]["deflectionY"] = -.6
    captures["expired"] = {"particleCount": 0, "submittedVertices": 0, "visiblePixels": 0}
    checks = {}
    for case in ("zeroForce", "centerBelow"):
        checks[case] = {"visiblePixels": 200, "submittedVertices": 1200, "profilerFrameFailed": False,
                        "lanes": {name: copy.deepcopy(lane) for name in ("reference", "attract", "repel")},
                        "lifecycle": {"coreStatus": "COMPLETED", "managerActiveCount": 0, "managerFailureCount": 0}}
    checks["centerBelow"]["lanes"]["attract"]["deflectionY"] = -.8
    checks["centerBelow"]["lanes"]["repel"]["deflectionY"] = .6
    return {"success": True, "backend": "CPU", "renderPipeline": "vanilla", "captures": captures,
            "parameterChecks": checks,
            "continuity": {"pausedStateStable": True},
            "lifecycle": {"coreStatus": "COMPLETED", "managerActiveCount": 0, "managerFailureCount": 0}}


def images(out):
    for index, name in enumerate(probe.REQUIRED_IMAGES):
        pixels = bytearray([10, 15, 23, 255]) * (768 * 512)
        if "expired" not in name:
            for y in range(120, 130):
                for x in range(200 + index, 220 + index):
                    offset = (y * 768 + x) * 4
                    pixels[offset:offset + 4] = bytes([80, 180, 255, 255])
        probe.PNG.write_png_rgba(out / name, 768, 512, pixels)


class TrajectoryBendingProbeTest(unittest.TestCase):
    def assert_parameter_case_rejected(self, data, case):
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            out = Path(directory)
            images(out)
            with self.assertRaisesRegex(AssertionError, case):
                probe.verify_result(out, data)

    def test_rejects_ignored_parameter_controls_and_wrong_center_direction(self):
        data = valid_result()
        data["parameterChecks"]["zeroForce"]["lanes"]["attract"]["deflectionY"] = .8
        self.assert_parameter_case_rejected(data, "zeroForce")
        data = valid_result()
        data["parameterChecks"]["centerBelow"]["lanes"]["attract"]["deflectionY"] = .8
        self.assert_parameter_case_rejected(data, "centerBelow")

    def test_rejects_parameter_scenarios_without_render_or_natural_completion(self):
        for key, value in (("submittedVertices", 0), ("profilerFrameFailed", True)):
            data = valid_result()
            data["parameterChecks"]["zeroForce"][key] = value
            self.assert_parameter_case_rejected(data, "zeroForce")
        data = valid_result()
        data["parameterChecks"]["centerBelow"]["lifecycle"]["managerActiveCount"] = 1
        self.assert_parameter_case_rejected(data, "centerBelow")

    def test_accepts_complete_motion_render_and_expiry_evidence(self):
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            out = Path(directory)
            images(out)
            probe.verify_result(out, valid_result())

    def test_rejects_wrong_force_direction_straight_beams_and_missing_trails(self):
        for name, value in (("attract", -.8), ("repel", .6), ("attract", 0.)):
            with self.subTest(name=name, value=value):
                data = valid_result()
                data["captures"]["leaving"]["lanes"][name]["deflectionY"] = value
                with self.assertRaisesRegex(AssertionError, "did not bend"):
                    probe.verify_result(ROOT / ".tmp", data)
        data = valid_result()
        data["captures"]["leaving"]["submittedRibbons"] = 0
        with self.assertRaisesRegex(AssertionError, "trails were actually submitted"):
            probe.verify_result(ROOT / ".tmp", data)

    def test_rejects_premature_force_and_bent_reference(self):
        data = valid_result()
        data["captures"]["entering"]["lanes"]["attract"]["deflectionY"] = .3
        with self.assertRaisesRegex(AssertionError, "before entering"):
            probe.verify_result(ROOT / ".tmp", data)
        data = valid_result()
        data["captures"]["leaving"]["lanes"]["reference"]["deflectionY"] = .3
        with self.assertRaisesRegex(AssertionError, "Reference trajectory bent"):
            probe.verify_result(ROOT / ".tmp", data)

    def test_rejects_unsubmitted_geometry_pause_changes_and_lifecycle_leaks(self):
        data = valid_result()
        data["captures"]["bending"]["submittedVertices"] = 0
        with self.assertRaisesRegex(AssertionError, "submitted no geometry"):
            probe.verify_result(ROOT / ".tmp", data)
        data = valid_result()
        data["continuity"]["pausedStateStable"] = False
        with self.assertRaisesRegex(AssertionError, "Pause changed"):
            probe.verify_result(ROOT / ".tmp", data)
        data = valid_result()
        data["lifecycle"]["managerActiveCount"] = 1
        with self.assertRaisesRegex(AssertionError, "retained the expired"):
            probe.verify_result(ROOT / ".tmp", data)

    def test_decodes_pngs_instead_of_trusting_visible_pixel_metadata(self):
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            out = Path(directory)
            images(out)
            (out / probe.REQUIRED_IMAGES[0]).write_bytes(b"not a PNG" * 100)
            with self.assertRaises((AssertionError, ValueError)):
                probe.verify_result(out, valid_result())


if __name__ == "__main__":
    unittest.main()
