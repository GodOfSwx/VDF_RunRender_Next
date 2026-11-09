import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
MODULE_SPEC = importlib.util.spec_from_file_location(
    "fluid_surface_probe", ROOT / "tools/run-fluid-surface-probe.py"
)
probe = importlib.util.module_from_spec(MODULE_SPEC)
MODULE_SPEC.loader.exec_module(probe)


def make_capture(stage: str, vertices: int, visible: int, offset: float = 0.0):
    empty = vertices == 0
    bounds = {"empty": empty, "complete": True}
    if not empty:
        bounds.update({"worldMinX": -0.5 + offset, "worldMinY": 64.0,
                       "worldMinZ": -0.5, "worldMaxX": 0.5 + offset,
                       "worldMaxY": 65.0, "worldMaxZ": 0.5,
                       "spanX": 1.0, "spanY": 1.0, "spanZ": 1.0})
    else:
        bounds.update({"worldMinX": 0, "worldMinY": 0, "worldMinZ": 0,
                       "worldMaxX": 0, "worldMaxY": 0, "worldMaxZ": 0})
    return {"effectTime": 0.2, "particleCount": 32 if vertices else 0,
            "vertexCount": vertices, "triangleCount": vertices // 3,
            "submittedVertices": vertices, "profilerFrameFailed": False,
            "truncated": False, "alpha": 0.5 if vertices else 0.0,
            "connectedComponents": 1 if vertices else 0,
            "largestConnectedShare": 0.98 if vertices else 0.0,
            "airborneParticleCount": 0, "upwardAirborneParticleCount": 0,
            "visiblePixels": visible, "worldMinY": 64.0 if vertices else 0.0,
            "bounds": bounds}


def valid_result():
    captures = {
        "early": make_capture("early", 1200, 1300),
        "fall": make_capture("fall", 1300, 1400, 0.1),
        "impact": make_capture("impact", 1400, 1500, 0.2),
        "splash": make_capture("splash", 1500, 1600, 0.3),
        "droplets": make_capture("droplets", 1200, 1450, 0.4),
        "fade": make_capture("fade", 900, 800, 0.3),
        "expired": make_capture("expired", 0, 0),
    }
    captures["splash"].update({"connectedComponents": 7, "largestConnectedShare": 0.76,
                               "airborneParticleCount": 28, "upwardAirborneParticleCount": 20,
                               "airborneThresholdY": 64.32})
    captures["droplets"].update({"connectedComponents": 11, "largestConnectedShare": 0.62,
                                 "airborneParticleCount": 27, "upwardAirborneParticleCount": 14})
    captures["fade"].update({"alpha": 0.25, "connectedComponents": 4, "largestConnectedShare": 0.79})
    return {"success": True, "backend": "CPU", "backendSelection": "explicit_cpu_for_probe",
            "renderPipeline": "vanilla_position_color",
            "surfaceSettings": {"resolution": 32, "triangleBudget": 16384,
                                "carrierRadius": 0.22},
            "captureScheduleSeconds": {"early": 0.20, "fall": 0.50, "splash": 0.90,
                                       "droplets": 1.30, "fade": 2.00, "expiry": 2.60},
            "camera": {"eye": [-6.5, 68.7, 5.0], "target": [0.0, 65.0, 0.0]},
            "captures": captures,
            "lifecycle": {"coreStatus": "COMPLETED", "isFinished": True,
                          "particleCount": 0, "managerActiveCount": 0,
                          "managerFailureCount": 0, "managerLastFailure": ""},
            "naturalDrainTicks": 1,
            "continuity": {"pausedStateStable": True, "interpolatedShapeChanges": True},
            "collisionClearance": {"samples": 1, "groundY": 64.0,
                                   "minMeshYAtImpact": 64.0, "minClearance": 0.0,
                                   "penetrated": False}}


def write_fake_png(path: Path, marker: int, visible: bool = True):
    pixels = bytearray([34, 34, 34, 255]) * (768 * 512)
    if visible:
        for y in range(45, 70):
            for x in range(45 + marker, 70 + marker):
                offset = (y * 768 + x) * 4
                pixels[offset:offset + 4] = bytes([75 + marker, 150, 210, 255])
    probe.FLUID_TRAIT_PROBE.write_png_rgba(path, 768, 512, pixels)


class FluidSurfaceProbeTest(unittest.TestCase):
    def test_success_does_not_evaluate_failure_message(self):
        class Data(dict):
            def get(self, key, *args):
                if key == "failure":
                    raise RuntimeError("failure message evaluated on success")
                return super().get(key, *args)

        with self.assertRaisesRegex(AssertionError, "deterministic CPU backend"):
            probe.verify_result(Path("unused"), Data(success=True, backend="GL"))

    def test_mesh_asset_uses_bounded_canonical_fluid_surface(self):
        asset = probe.verify_asset(ROOT)
        simulation = asset["components"][0]["emission"]["particle_simulation"]
        surface = simulation["fluid"]["surface"]
        self.assertTrue(8 <= surface["resolution"] <= 32)
        self.assertTrue(0.001 <= surface["iso_level"] <= 20)
        self.assertTrue(128 <= surface["max_triangles"] <= 16384)

    def test_asset_rejects_support_radius_smaller_than_smoothing_radius(self):
        asset_path = ROOT / "src/next/resources/assets/vdfrunrender/vdf/audit/liquid_surface_mesh_water.vdf.json"
        asset = json.loads(asset_path.read_text(encoding="utf-8"))
        asset["geometries"][0]["radius"] = 0.1
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            tmp_path = Path(tmp)
            target = tmp_path / "src/next/resources/assets/vdfrunrender/vdf/audit"
            target.mkdir(parents=True)
            (target / "liquid_surface_mesh_water.vdf.json").write_text(json.dumps(asset), encoding="utf-8")
            with self.assertRaises(AssertionError):
                probe.verify_asset(tmp_path)

    def test_asset_accepts_low_density_surface_boundary(self):
        asset_path = ROOT / "src/next/resources/assets/vdfrunrender/vdf/audit/liquid_surface_mesh_water.vdf.json"
        asset = json.loads(asset_path.read_text(encoding="utf-8"))
        surface = asset["components"][0]["emission"]["particle_simulation"]["fluid"]["surface"]
        surface["iso_level"] = 0.001
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            tmp_path = Path(tmp)
            target = tmp_path / "src/next/resources/assets/vdfrunrender/vdf/audit"
            target.mkdir(parents=True)
            target_file = target / "liquid_surface_mesh_water.vdf.json"
            target_file.write_text(json.dumps(asset), encoding="utf-8")
            probe.verify_asset(tmp_path)
            surface["iso_level"] = 0.0009
            target_file.write_text(json.dumps(asset), encoding="utf-8")
            with self.assertRaises(AssertionError):
                probe.verify_asset(tmp_path)

    def test_verified_capture_contract_accepts_real_client_report(self):
        result = valid_result()
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            out = Path(tmp)
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(out / name, index, "expired" not in name)
            probe.verify_result(out, result)

    def test_report_rejects_missing_surface_truncation(self):
        result = valid_result()
        result["captures"]["impact"]["truncated"] = True
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            out = Path(tmp)
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(out / name, index, "expired" not in name)
            with self.assertRaisesRegex(AssertionError, "exhausted the mesh triangle budget"):
                probe.verify_result(out, result)

    def test_report_rejects_mesh_that_was_not_actually_submitted(self):
        result = valid_result()
        result["captures"]["impact"]["submittedVertices"] = 0
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            out = Path(tmp)
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(out / name, index, "expired" not in name)
            with self.assertRaisesRegex(AssertionError, "did not confirm submission"):
                probe.verify_result(out, result)

    def test_report_rejects_manager_or_particle_lifecycle_leak(self):
        result = valid_result()
        result["lifecycle"].update({"isFinished": False, "managerActiveCount": 1,
                                    "particleCount": 64, "managerFailureCount": 0})
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            out = Path(tmp)
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(out / name, index, "expired" not in name)
            with self.assertRaisesRegex(AssertionError, "Effect did not finish naturally"):
                probe.verify_result(out, result)

    def test_report_rejects_floor_penetration(self):
        result = valid_result()
        result["collisionClearance"].update({"penetrated": True, "minClearance": -0.1,
                                             "minMeshYAtImpact": 63.9})
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            out = Path(tmp)
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(out / name, index, "expired" not in name)
            with self.assertRaisesRegex(AssertionError, "penetrated floor"):
                probe.verify_result(out, result)

    def test_report_rejects_penetration_even_if_flag_claims_clearance(self):
        result = valid_result()
        result["collisionClearance"].update({"penetrated": False, "minClearance": -0.02,
                                             "minMeshYAtImpact": 63.98})
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            out = Path(tmp)
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(out / name, index, "expired" not in name)
            with self.assertRaisesRegex(AssertionError, "penetrated floor"):
                probe.verify_result(out, result)

    def test_report_rejects_malformed_png_instead_of_trusting_metadata(self):
        result = valid_result()
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            out = Path(tmp)
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(out / name, index, "expired" not in name)
            (out / probe.REQUIRED_IMAGES[0]).write_bytes(b"not a png" * 100)
            with self.assertRaisesRegex(AssertionError, "Invalid PNG capture"):
                probe.verify_result(out, result)

    def test_report_rejects_missing_subtick_deformation(self):
        result = valid_result()
        result["continuity"]["interpolatedShapeChanges"] = False
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            out = Path(tmp)
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(out / name, index, "expired" not in name)
            with self.assertRaisesRegex(AssertionError, "no changing mesh"):
                probe.verify_result(out, result)

    def test_report_rejects_whole_body_bounce_without_airborne_splash(self):
        result = valid_result()
        result["captures"]["splash"].update({"airborneParticleCount": 1,
                                             "upwardAirborneParticleCount": 0})
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(Path(tmp) / name, index, "expired" not in name)
            with self.assertRaisesRegex(AssertionError, "too few airborne"):
                probe.verify_result(Path(tmp), result)

    def test_report_rejects_airborne_particles_without_upward_motion(self):
        result = valid_result()
        result["captures"]["splash"].update({"airborneParticleCount": 28,
                                             "upwardAirborneParticleCount": 0})
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(Path(tmp) / name, index, "expired" not in name)
            with self.assertRaisesRegex(AssertionError, "no meaningful upward"):
                probe.verify_result(Path(tmp), result)

    def test_report_rejects_preimpact_surface_breakup(self):
        result = valid_result()
        result["captures"]["fall"]["largestConnectedShare"] = 0.41
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(Path(tmp) / name, index, "expired" not in name)
            with self.assertRaisesRegex(AssertionError, "broke up before it hit"):
                probe.verify_result(Path(tmp), result)

    def test_report_rejects_droplet_mesh_without_multiple_islands(self):
        result = valid_result()
        result["captures"]["droplets"].update({"connectedComponents": 1,
                                               "largestConnectedShare": 1.0})
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(Path(tmp) / name, index, "expired" not in name)
            with self.assertRaisesRegex(AssertionError, "fewer than three disconnected"):
                probe.verify_result(Path(tmp), result)

    def test_report_rejects_no_meaningful_disconnect_or_no_fade(self):
        result = valid_result()
        result["captures"]["splash"].update({"connectedComponents": 1,
                                             "largestConnectedShare": 1.0})
        result["captures"]["droplets"].update({"connectedComponents": 3,
                                                "largestConnectedShare": 1.0})
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(Path(tmp) / name, index, "expired" not in name)
            with self.assertRaisesRegex(AssertionError, "Neither splash nor droplets"):
                probe.verify_result(Path(tmp), result)

        result = valid_result()
        result["captures"]["fade"]["alpha"] = result["captures"]["early"]["alpha"]
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            for index, name in enumerate(probe.REQUIRED_IMAGES):
                write_fake_png(Path(tmp) / name, index, "expired" not in name)
            with self.assertRaisesRegex(AssertionError, "did not fade"):
                probe.verify_result(Path(tmp), result)


if __name__ == "__main__":
    unittest.main()

