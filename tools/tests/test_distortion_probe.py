import importlib.util
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import unittest
import zlib
from unittest import mock


ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "tools" / "run-distortion-probe.py"
SPEC = importlib.util.spec_from_file_location("distortion_probe", SCRIPT)
PROBE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(PROBE)


def write_png(path: Path, width: int, height: int, pixels: list[tuple[int, int, int, int]]):
    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            raw.extend(pixels[y * width + x])
    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    path.write_bytes(
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", header)
        + chunk(b"IDAT", zlib.compress(raw))
        + chunk(b"IEND", b"")
    )


def report_and_captures(directory: Path):
    cases = {}
    for case, waves in PROBE.EXPECTED_WAVES.items():
        width, height = (128, 72) if case == "resize" else (96, 64)
        before = [(0, 0, 0, 255)] * (width * height)
        after = list(before)
        for y in range(20, 25):
            for x in range(20, 25):
                before[y * width + x] = (255, 0, 0, 255)
                after[y * width + x] = (255, 0, 0, 255)
        for x, y in ((2, 2), (3, 2), (4, 2), (5, 2)):
            after[y * width + x] = (0, 0, 180, 255)
        if case == "multi":
            after[0] = (0, 0, 255, 255)
            after[15 * width + 15] = (255, 255, 255, 255)
        write_png(directory / f"distortion_{case}_before.png", width, height, before)
        write_png(directory / f"distortion_{case}_after.png", width, height, after)
        cases[case] = {
            "admitted": True,
            "wavesDrawn": waves,
            "captureCount": 1,
            "preparedVertices": 100,
            "submittedVertices": 96,
            "reservedVertices": 96,
            "changedPixels": 4 + (2 if case == "multi" else 0),
            "foregroundPixels": 25,
            "foregroundChangedPixels": 0,
            "leakedForegroundPixels": 0,
            "stateRestored": True,
            "glError": 0,
            "profilerFrameFailed": False,
            "width": width,
            "height": height,
            "snapshotWidth": width,
            "snapshotHeight": height,
        }

    gui = [(0, 0, 0, 255)] * (96 * 64)
    gui[10 * 96 + 10] = (0, 0, 255, 255)
    gui[15 * 96 + 15] = (255, 255, 255, 255)
    write_png(directory / "distortion_gui_after.png", 96, 64, gui)
    return {
        "schemaVersion": 1,
        "runId": "test-run",
        "success": True,
        "renderPipeline": "vanilla",
        "stage": "AFTER_LEVEL",
        "productionCapabilityEnabled": True,
        "visualAcceptance": "PENDING_REVIEW",
        "gpuRenderer": "Test Renderer",
        "cases": cases,
        "lifecycle": {
            "resizeObserved": True,
            "resetReleasedSnapshot": True,
            "guiSentinelDrawn": True,
            "shutdownCleanup": True,
        },
    }


class DistortionProbeTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(dir=ROOT / "tools" / "tests")
        self.out = Path(self.temp.name)
        self.report = report_and_captures(self.out)

    def tearDown(self):
        self.temp.cleanup()

    def verify(self, report=None):
        PROBE.verify_result(self.out, report if report is not None else self.report)

    def test_valid_report_and_image_evidence(self):
        self.verify()

    def test_legacy_preview_evidence_only_passes_archive_verification(self):
        self.report["productionCapabilityEnabled"] = False
        with self.assertRaisesRegex(ValueError, "productionCapabilityEnabled must be true"):
            self.verify()
        PROBE.verify_result(self.out, self.report, require_default_admission=False)

    def test_import_has_no_client_or_directory_side_effects(self):
        with tempfile.TemporaryDirectory(dir=ROOT / "tools" / "tests") as cwd:
            completed = subprocess.run(
                [sys.executable, "-c", f"import importlib.util; s=importlib.util.spec_from_file_location('p', {str(SCRIPT)!r}); m=importlib.util.module_from_spec(s); s.loader.exec_module(m)"],
                cwd=cwd, capture_output=True, text=True, check=False,
            )
            self.assertEqual(completed.returncode, 0, completed.stderr)
            self.assertEqual(list(Path(cwd).iterdir()), [])

    def test_bad_png_signature_and_truncated_png_are_value_errors(self):
        path = self.out / "bad.png"
        path.write_bytes(b"not png")
        with self.assertRaisesRegex(ValueError, "signature"):
            PROBE.parse_png(path)
        path.write_bytes(b"\x89PNG\r\n\x1a\n\x00")
        with self.assertRaises(ValueError):
            PROBE.parse_png(path)

    def test_report_count_mismatches_are_rejected(self):
        for key, value in (("changedPixels", 3), ("foregroundChangedPixels", 1), ("leakedForegroundPixels", 1)):
            with self.subTest(key=key):
                report = json.loads(json.dumps(self.report))
                report["cases"]["ring"][key] = value
                with self.assertRaises(ValueError):
                    self.verify(report)

    def test_missing_and_extra_cases_are_rejected(self):
        missing = json.loads(json.dumps(self.report))
        del missing["cases"]["reset"]
        with self.assertRaisesRegex(ValueError, "exactly"):
            self.verify(missing)
        extra = json.loads(json.dumps(self.report))
        extra["cases"]["extra"] = {}
        with self.assertRaisesRegex(ValueError, "exactly"):
            self.verify(extra)

    def test_foreground_modification_in_png_is_rejected(self):
        path = self.out / "distortion_ring_after.png"
        width, height, rgba = PROBE.parse_png(path)
        pixels = bytearray(rgba)
        offset = (20 * width + 20) * 4
        pixels[offset] = 251
        write_png(path, width, height, [tuple(pixels[i:i + 4]) for i in range(0, len(pixels), 4)])
        report = json.loads(json.dumps(self.report))
        report["cases"]["ring"]["changedPixels"] += 1
        with self.assertRaisesRegex(ValueError, "foregroundChangedPixels report does not match PNG measurement"):
            self.verify(report)

    def test_leaked_red_pixel_in_png_is_rejected(self):
        path = self.out / "distortion_ring_after.png"
        width, height, rgba = PROBE.parse_png(path)
        pixels = bytearray(rgba)
        offset = (8 * width + 8) * 4
        pixels[offset:offset + 3] = bytes((255, 0, 0))
        write_png(path, width, height, [tuple(pixels[i:i + 4]) for i in range(0, len(pixels), 4)])
        report = json.loads(json.dumps(self.report))
        report["cases"]["ring"]["changedPixels"] += 1
        with self.assertRaisesRegex(ValueError, "leakedForegroundPixels report does not match PNG measurement"):
            self.verify(report)

    def test_bool_is_not_accepted_as_an_integer_counter(self):
        report = json.loads(json.dumps(self.report))
        report["cases"]["ring"]["preparedVertices"] = True
        with self.assertRaises(ValueError):
            self.verify(report)

    def test_dimension_and_wave_mismatches_are_rejected(self):
        for key, value in (("width", 97), ("wavesDrawn", 2)):
            with self.subTest(key=key):
                report = json.loads(json.dumps(self.report))
                report["cases"]["ring"][key] = value
                with self.assertRaises(ValueError):
                    self.verify(report)

    def test_owned_snapshot_dimensions_must_match_case_dimensions(self):
        for key, value in (("snapshotWidth", 128), ("snapshotHeight", 80)):
            with self.subTest(key=key):
                report = json.loads(json.dumps(self.report))
                report["cases"]["ring"][key] = value
                with self.assertRaisesRegex(ValueError, "snapshot dimensions"):
                    self.verify(report)

    def test_gui_sentinel_is_checked_from_decoded_png(self):
        path = self.out / "distortion_gui_after.png"
        width, height, pixels = PROBE.parse_png(path)
        pixels = bytearray(pixels)
        pixels[(10 * width + 10) * 4:(10 * width + 10) * 4 + 4] = bytes((0, 0, 0, 255))
        write_png(path, width, height, [tuple(pixels[i:i + 4]) for i in range(0, len(pixels), 4)])
        with self.assertRaises(ValueError):
            self.verify()

    def test_optimized_python_keeps_explicit_validation(self):
        report_path = self.out / "result.json"
        report = json.loads(json.dumps(self.report))
        report["cases"]["ring"]["submittedVertices"] = 95
        report_path.write_text(json.dumps(report), encoding="utf-8")
        completed = subprocess.run(
            [sys.executable, "-O", str(SCRIPT), "--verify-only", str(self.out)],
            capture_output=True, text=True, check=False,
        )
        self.assertNotEqual(completed.returncode, 0)
        self.assertIn("reserved", completed.stderr.lower())

    def test_verify_only_does_not_discover_java(self):
        (self.out / "result.json").write_text(json.dumps(self.report), encoding="utf-8")
        original = PROBE.find_java_21
        PROBE.find_java_21 = lambda: (_ for _ in ()).throw(AssertionError("Java discovery called"))
        try:
            argv = sys.argv
            sys.argv = [str(SCRIPT), "--verify-only", str(self.out)]
            PROBE.main()
        finally:
            sys.argv = argv
            PROBE.find_java_21 = original

    def test_fresh_output_dirs_are_unique_and_preserve_prior_runs(self):
        root = self.out / "runs"
        first = PROBE._fresh_output_dir(root)
        marker = first / "keep.txt"
        marker.write_text("prior evidence", encoding="utf-8")
        second = PROBE._fresh_output_dir(root)
        self.assertNotEqual(first, second)
        self.assertEqual(marker.read_text(encoding="utf-8"), "prior evidence")

    def test_prerequisites_resolve_probe_class_under_render_package(self):
        with tempfile.TemporaryDirectory(dir=ROOT / "tools" / "tests") as temp:
            root = Path(temp)
            probe_class = root / "runtime/build/classes/java/probe/dev/vdfrunrender/render/DistortionProductionRenderProbe.class"
            probe_class.parent.mkdir(parents=True)
            probe_class.write_bytes(b"class")
            moddev = root / "runtime/build/moddev"
            moddev.mkdir(parents=True)
            artifacts = []
            for name in ("clientRunClasspath.txt", "clientRunVmArgs.txt", "clientRunProgramArgs.txt"):
                file = moddev / name
                file.write_text("", encoding="utf-8")
                artifacts.append(file)
            world = root / "run-world-probe/saves/probe-world"
            world.mkdir(parents=True)
            with mock.patch.object(PROBE, "ROOT", root):
                actual_moddev, actual_artifacts = PROBE._validate_launch_prerequisites()
            self.assertEqual(actual_moddev, moddev)
            self.assertEqual(actual_artifacts, artifacts)

    def test_fake_client_launch_uses_expected_property_and_username(self):
        moddev = self.out / "moddev"
        moddev.mkdir()
        artifacts = []
        for name in ("clientRunClasspath.txt", "clientRunVmArgs.txt", "clientRunProgramArgs.txt"):
            path = moddev / name
            if name == "clientRunProgramArgs.txt":
                path.write_text(
                    '--username old-user\n--quickPlaySingleplayer old-world\n--width 640\n--height 480\n'
                    '--customFlag "a path with spaces"\n', encoding="utf-8")
            else:
                path.write_text("", encoding="utf-8")
            artifacts.append(path)
        out = self.out / "fake-run"
        out.mkdir()
        called = {}

        class FakeProcess:
            returncode = 0

            def poll(self):
                return 0

        def fake_popen(command, **kwargs):
            called["command"] = command
            called["cwd"] = kwargs["cwd"]
            called["env"] = kwargs["env"]
            for capture in out.glob("distortion_*.png"):
                capture.unlink()
            for source in self.out.glob("distortion_*.png"):
                if source.parent != out:
                    (out / source.name).write_bytes(source.read_bytes())
            (out / "result.json").write_text(json.dumps(self.report), encoding="utf-8")
            return FakeProcess()

        with mock.patch.object(PROBE, "_validate_launch_prerequisites", return_value=(moddev, artifacts)), \
                mock.patch.object(PROBE, "find_java_21", return_value=self.out / "java.exe"), \
                mock.patch.object(PROBE.subprocess, "Popen", side_effect=fake_popen):
            result = PROBE.run_client(out, timeout=1)
        command = called["command"]
        self.assertIn("-Dvdfrunrender.distortionProbe=true", command)
        self.assertTrue(any(item.startswith("-Dvdfrunrender.distortionProbe.output=") for item in command))
        args = (out / "client-args.txt").read_text(encoding="utf-8")
        self.assertEqual(args.count("--username"), 1)
        self.assertEqual(args.count("--quickPlaySingleplayer"), 1)
        self.assertEqual(args.count("--width"), 1)
        self.assertEqual(args.count("--height"), 1)
        self.assertIn("--username\nVfxDistProbe\n", args)
        self.assertIn("--quickPlaySingleplayer\nprobe-world", args)
        self.assertIn("--width\n1280", args)
        self.assertIn("--height\n800", args)
        self.assertIn('"a path with spaces"', args)
        self.assertEqual(result["runId"], "test-run")

    def test_fake_client_nonzero_exit_is_rejected(self):
        moddev = self.out / "moddev"
        moddev.mkdir()
        artifacts = []
        for name in ("clientRunClasspath.txt", "clientRunVmArgs.txt", "clientRunProgramArgs.txt"):
            path = moddev / name
            path.write_text("", encoding="utf-8")
            artifacts.append(path)
        out = self.out / "failed-run"
        out.mkdir()

        class FailedProcess:
            returncode = 7

            def poll(self):
                return 7

        with mock.patch.object(PROBE, "_validate_launch_prerequisites", return_value=(moddev, artifacts)), \
                mock.patch.object(PROBE, "find_java_21", return_value=self.out / "java.exe"), \
                mock.patch.object(PROBE.subprocess, "Popen", return_value=FailedProcess()):
            with self.assertRaisesRegex(RuntimeError, "exited 7"):
                PROBE.run_client(out, timeout=1)


if __name__ == "__main__":
    unittest.main()
