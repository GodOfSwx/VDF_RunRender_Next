import importlib.util
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("attraction_probe", ROOT / "tools/run-attraction-launch-probe.py")
probe = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(probe)


def valid_result():
    captures = {stage: {"visiblePixels": 100, "submittedVertices": 1200,
                        "submittedRibbons": 8, "particleCount": 32, "profilerFrameFailed": False}
                for stage in probe.STAGES[:-1]}
    captures["gather"]["metrics"] = {"gatherCount": 32, "meanGatherRadius": 2., "chargeScale": .1, "launchPresent": False}
    captures["charge"]["metrics"] = {"gatherCount": 32, "meanGatherRadius": 1., "chargeScale": .6, "launchPresent": False}
    captures["release"]["metrics"] = {"launchPresent": True, "launchZ": 0.0, "gatherCount": 0}
    captures["launch"]["metrics"] = {"launchPresent": True, "launchZ": 1.4, "gatherCount": 0}
    captures["flight"]["metrics"] = {"launchPresent": True, "launchZ": 7., "launchTrailPoints": 8, "gatherCount": 0}
    captures["expired"] = {"visiblePixels": 0, "submittedVertices": 0, "particleCount": 0}
    return {"success": True, "backend": "CPU", "renderPipeline": "vanilla", "captures": captures,
            "continuity": {
                "pausedStateStable": True,
                "compressionScaleContracted": True,
                "handoffCoincident": True,
                "handoffPosDeltaX": 0.0,
                "handoffPosDeltaY": 0.0,
                "handoffPosDeltaZ": 0.0,
                "handoffScaleDelta": 0.0,
                "gatherCohortExpiredAfterRelease": True
            },
            "lifecycle": {"coreStatus": "COMPLETED", "managerActiveCount": 0, "managerFailureCount": 0}}


def images(out):
    for filename in probe.REQUIRED_IMAGES:
        pixels = bytearray([10, 15, 23, 255]) * (768 * 512)
        if "expired" not in filename:
            for row in range(100, 120):
                offset = (row * 768 + 220) * 4
                pixels[offset:offset + 80] = bytes([80, 180, 255, 255]) * 20
        probe.CLIENT.PNG.write_png_rgba(out / filename, 768, 512, pixels)


class AttractionLaunchProbeTest(unittest.TestCase):
    def test_rejects_unsuccessful_probe_result(self):
        data = valid_result()
        data["success"] = False
        data["failure"] = "simulated probe failure"
        with self.assertRaisesRegex(AssertionError, "simulated probe failure"):
            probe.verify_result(ROOT / ".tmp", data)

    def test_accepts_complete_motion_and_real_capture_contract(self):
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            out = Path(directory)
            images(out)
            probe.verify_result(out, valid_result())

    def test_rejects_fake_gather_growth_or_premature_launch(self):
        for key, value, message in (("meanGatherRadius", 2., "contract"),
                                     ("chargeScale", .1, "grow"), ("launchPresent", True, "before"),
                                     ("gatherCount", 0, "cohort")):
            data = valid_result()
            data["captures"]["charge"]["metrics"][key] = value
            with self.subTest(key=key), self.assertRaisesRegex(AssertionError, message):
                probe.verify_result(ROOT / ".tmp", data)

    def test_rejects_stationary_head_and_missing_launch_trail(self):
        for key, value, message in (("launchZ", 1.4, "along"), ("launchPresent", False, "missing"),
                                     ("launchTrailPoints", 0, "trail")):
            data = valid_result()
            data["captures"]["flight"]["metrics"][key] = value
            with self.subTest(key=key), self.assertRaisesRegex(AssertionError, message):
                probe.verify_result(ROOT / ".tmp", data)

    def test_rejects_lingering_gather_cohort_or_missing_compression(self):
        data = valid_result()
        data["captures"]["launch"]["metrics"]["gatherCount"] = 32
        with self.assertRaisesRegex(AssertionError, "lingered"):
            probe.verify_result(ROOT / ".tmp", data)

        data = valid_result()
        data["continuity"]["compressionScaleContracted"] = False
        with self.assertRaisesRegex(AssertionError, "compression"):
            probe.verify_result(ROOT / ".tmp", data)

        data = valid_result()
        data["continuity"]["handoffCoincident"] = False
        with self.assertRaisesRegex(AssertionError, "coincident"):
            probe.verify_result(ROOT / ".tmp", data)

        data = valid_result()
        data["continuity"]["handoffPosDeltaX"] = 0.05
        with self.assertRaisesRegex(AssertionError, "deviated"):
            probe.verify_result(ROOT / ".tmp", data)

        data = valid_result()
        data["continuity"]["handoffScaleDelta"] = 0.05
        with self.assertRaisesRegex(AssertionError, "scale deviated"):
            probe.verify_result(ROOT / ".tmp", data)

    def test_rejects_lifecycle_leaks_or_unsubmitted_rendering(self):
        data = valid_result()
        data["lifecycle"]["managerActiveCount"] = 1
        with self.assertRaisesRegex(AssertionError, "naturally"):
            probe.verify_result(ROOT / ".tmp", data)
        data = valid_result()
        data["captures"]["flight"]["submittedVertices"] = 0
        with self.assertRaisesRegex(AssertionError, "rendered"):
            probe.verify_result(ROOT / ".tmp", data)

    def test_decodes_capture_files_instead_of_trusting_the_report(self):
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            out = Path(directory)
            images(out)
            (out / probe.REQUIRED_IMAGES[0]).write_bytes(b"not a PNG" * 100)
            with self.assertRaises((AssertionError, ValueError)):
                probe.verify_result(out, valid_result())


if __name__ == "__main__":
    unittest.main()
