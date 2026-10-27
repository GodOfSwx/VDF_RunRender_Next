"""Unit tests for the geometry-plane probe verifier (G2 preparation, GLM-HANDOFF-PLAN).

TDD: written BEFORE the launcher. Every negative must fail under both plain
Python and ``python -O`` (explicit exceptions only, never bare ``assert``).
Uses synthetic report data and fake PNG files — no client, no Java, no network.

The fixture oracle is the independent count table (topology §4.1 formulas),
NOT anything the report itself provides.
"""

from __future__ import annotations

import importlib.util
import json
import struct
import sys
import unittest
import zlib
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "tools" / "run-geometry-plane-probe.py"


def load_launcher():
    spec = importlib.util.spec_from_file_location("geometry_plane_probe", SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _png_bytes(width: int, height: int, rows: list[bytes]) -> bytes:
    def chunk(tag: bytes, data: bytes) -> bytes:
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))
    raw = b"".join(rows)
    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 0, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw))
            + chunk(b"IEND", b""))


def minimal_png(width=768, height=512, gray=200) -> bytes:
    """Structurally valid grayscale PNG with a brighter center band so
    `count_visible_pixels` (diff > 12 vs background) sees content."""
    band = min(gray + 100, 255)
    rows = []
    for y in range(height):
        shade = band if height // 3 <= y < 2 * height // 3 else gray
        rows.append(b"\x00" + bytes([shade]) * width)
    return _png_bytes(width, height, rows)


def uniform_png(width=768, height=512, gray=3) -> bytes:
    """Uniform single-color PNG — decodes to an entirely blank scene."""
    rows = [b"\x00" + bytes([gray]) * width for _ in range(height)]
    return _png_bytes(width, height, rows)


def valid_report(tmp: Path) -> Path:
    """Builds a fully valid report + captures from the fixture oracle."""
    out = tmp / "report"
    out.mkdir(parents=True, exist_ok=True)
    cases = {}
    # Independent oracle: camera per plane, counts from §4.1 topology formulas.
    fixtures = {
        "annulus_XY": 128, "annulus_XZ": 128, "annulus_YZ": 128,
        "arc_XY": 584, "arc_XZ": 584, "arc_YZ": 584,
        "shell_XY": 256, "shell_XZ": 256, "shell_YZ": 256,
    }
    for name, expected in fixtures.items():
        png = minimal_png()
        (out / f"geometry_plane_{name}.png").write_bytes(png)
        geometry, plane = name.rsplit("_", 1)
        # Report kinds match what Java emits: ANNULUS / ARC_BLADE / RING_SHELL.
        kind = {"annulus": "ANNULUS", "arc": "ARC_BLADE", "shell": "RING_SHELL"}[geometry]
        cases[name] = {
            "geometry": kind,
            "plane": plane,
            "seed": 499,
            "ageSeconds": 0.25,
            "fraction": 1.0,
            "camera": [3.0, 3.0, 3.0],
            "selectedDetail": 0 if geometry != "annulus" else 32,
            "admitted": True,
            "submittedVertices": expected,
            "reservedVertices": expected,
            "expectedVertices": expected,
            "visiblePixels": 5000,
            "profilerFrameFailed": False,
        }
    report = {
        "runId": "unit-fixture-0001",
        "backend": "CPU",
        "renderPipeline": "vanilla",
        "qualityMode": "AUTO",
        "success": True,
        "cases": cases,
    }
    (out / "result.json").write_text(json.dumps(report), encoding="utf-8")
    return out


class GeometryPlaneVerifierTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        cls.launcher = load_launcher()

    def _verify(self, out: Path):
        data = json.loads((out / "result.json").read_text(encoding="utf-8"))
        self.launcher.verify_result(out, data)

    # ---------- valid ----------

    def test_valid_report_is_accepted(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            self._verify(valid_report(Path(tmp)))

    # ---------- negatives: report structure ----------

    def test_unsuccessful_report_is_rejected(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            data = json.loads((out / "result.json").read_text(encoding="utf-8"))
            data["success"] = False
            (out / "result.json").write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            self.assertIn("success", str(ctx.exception))

    def test_missing_case_is_rejected(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            data = json.loads((out / "result.json").read_text(encoding="utf-8"))
            data["cases"].pop("arc_XZ")
            (out / "result.json").write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            self.assertIn("arc_XZ", str(ctx.exception))

    def test_duplicate_case_plane_is_rejected(self):
        """The report must carry EXACTLY the 9 case entries — an extra entry
        (e.g. a renamed duplicate of an existing case) is rejected up front."""
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            data = json.loads((out / "result.json").read_text(encoding="utf-8"))
            data["cases"]["shell_YZ_copy"] = dict(data["cases"]["shell_YZ"])
            (out / "result.json").write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            self.assertIn("mismatch", str(ctx.exception).lower())
            self.assertIn("extra", str(ctx.exception).lower())

    def test_wrong_backend_or_pipeline_is_rejected(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            data = json.loads((out / "result.json").read_text(encoding="utf-8"))
            data["backend"] = "GPU"
            (out / "result.json").write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            self.assertIn("backend", str(ctx.exception))

    # ---------- negatives: per-case values ----------

    def test_boolean_masquerading_as_int_is_rejected(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            data = json.loads((out / "result.json").read_text(encoding="utf-8"))
            data["cases"]["annulus_XY"]["visiblePixels"] = True  # bool is an int subclass
            (out / "result.json").write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            self.assertIn("bool", str(ctx.exception).lower())

    def test_wrong_count_is_rejected(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            data = json.loads((out / "result.json").read_text(encoding="utf-8"))
            data["cases"]["arc_YZ"]["submittedVertices"] = 583
            (out / "result.json").write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            self.assertIn("583", str(ctx.exception))

    def test_under_reservation_is_rejected(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            data = json.loads((out / "result.json").read_text(encoding="utf-8"))
            data["cases"]["shell_XY"]["reservedVertices"] = 200
            (out / "result.json").write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            self.assertIn("reserved", str(ctx.exception).lower())

    def test_report_cannot_self_certify_expected_count(self):
        """The verifier uses its OWN table; a report lying about expectedVertices
        (matching its wrong submitted count) must still be rejected."""
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            data = json.loads((out / "result.json").read_text(encoding="utf-8"))
            case = data["cases"]["annulus_XZ"]
            case["submittedVertices"] = 999
            case["expectedVertices"] = 999  # self-consistent lie
            (out / "result.json").write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaises(ValueError):
                self._verify(out)

    def test_frame_failed_is_rejected(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            data = json.loads((out / "result.json").read_text(encoding="utf-8"))
            data["cases"]["shell_XZ"]["profilerFrameFailed"] = True
            (out / "result.json").write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            self.assertIn("frame", str(ctx.exception).lower())

    def test_not_admitted_is_rejected(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            data = json.loads((out / "result.json").read_text(encoding="utf-8"))
            data["cases"]["arc_XY"]["admitted"] = False
            (out / "result.json").write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            self.assertIn("admitted", str(ctx.exception).lower())

    # ---------- negatives: captures ----------

    def test_missing_capture_is_rejected(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            (out / "geometry_plane_annulus_YZ.png").unlink()
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            self.assertIn("annulus_YZ", str(ctx.exception))

    def test_corrupt_capture_is_rejected_by_decode(self):
        """A structurally invalid capture (>500 bytes so the size guard passes)
        must be rejected by the DECODE branch, not the size guard. The report
        stays fully valid so verification reaches the image check."""
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            (out / "geometry_plane_arc_XY.png").write_bytes(b"J" * 800)  # big enough, not a PNG
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            self.assertIn("png", str(ctx.exception).lower())

    def test_wrong_png_signature_is_rejected_even_under_opt(self):
        """Regression (coordinator repro): replace ONLY the 8 signature bytes of an
        otherwise VALID png. The shared parser guards its signature with a bare
        assert — stripped under `python -O` — so the launcher's explicit
        require() must be the check that catches this, in every interpreter mode.
        The rest of the file stays a real PNG so only the signature differs."""
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            target = out / "geometry_plane_annulus_XZ.png"
            data = bytearray(target.read_bytes())
            data[0:8] = b"XXXXXXXX"  # break only the signature
            target.write_bytes(bytes(data))
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            self.assertIn("signature", str(ctx.exception).lower())

    def test_blank_capture_is_rejected_by_content(self):
        """A uniform image decodes fine but has no visible content — the report
        stays fully valid (visiblePixels > 0 in JSON) so the CONTENT branch is
        what must catch the blank capture."""
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            out = valid_report(Path(tmp))
            # Replace one capture with a UNIFORM image; leave the report untouched.
            (out / "geometry_plane_shell_XY.png").write_bytes(uniform_png(gray=3))
            with self.assertRaises(ValueError) as ctx:
                self._verify(out)
            message = str(ctx.exception).lower()
            self.assertIn("visible", message)
            self.assertIn("shell_xy", message)


class PerRunDirectoryTest(unittest.TestCase):
    """Regression (coordinator repro): two launches frozen to the same clock
    second must still get DIFFERENT directories — a second-resolution timestamp
    shares (and its helper can delete) the previous evidence. mkdtemp is
    exclusive-by-construction."""

    @classmethod
    def setUpClass(cls):
        cls.launcher = load_launcher()

    def test_two_runs_same_frozen_second_get_distinct_directories(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            parent = Path(tmp) / "reports" / "geometry-plane-probe"
            created = []
            # fresh_run_directory derives its parent from the module ROOT;
            # point ROOT's parent chain at the temp area and freeze the clock.
            with mock.patch.object(self.launcher, "ROOT", Path(tmp) / "reports"), \
                 mock.patch("time.strftime", return_value="20261025-000000"):
                for _ in range(2):
                    run = self.launcher.fresh_run_directory()
                    created.append(run)
            self.assertEqual(2, len(created))
            self.assertNotEqual(created[0], created[1],
                    "two runs in the same frozen second must never share a directory")
            # Both directories exist simultaneously (neither deleted the other).
            for run in created:
                self.assertTrue(run.is_dir(), f"run dir must survive: {run}")


if __name__ == "__main__":
    unittest.main()
