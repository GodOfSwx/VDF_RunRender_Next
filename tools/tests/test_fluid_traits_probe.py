import copy
import importlib.util
import json
import math
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
MODULE_SPEC = importlib.util.spec_from_file_location(
    "fluid_probe", ROOT / "tools/run-fluid-traits-probe.py"
)
probe = importlib.util.module_from_spec(MODULE_SPEC)
MODULE_SPEC.loader.exec_module(probe)


def make_dummy_png(path: Path, width: int = 768, height: int = 512, visible: bool = True, seed: int = 0):
    pixels = bytearray(width * height * 4)
    # Neutral background
    bg_r, bg_g, bg_b = 34, 34, 34
    for i in range(0, len(pixels), 4):
        pixels[i] = bg_r
        pixels[i + 1] = bg_g
        pixels[i + 2] = bg_b
        pixels[i + 3] = 255

    if visible:
        # Draw small pattern
        for y in range(50, 100):
            for x in range(50, 100):
                idx = (y * width + x) * 4
                pixels[idx] = (100 + (x + seed) % 150) & 0xFF
                pixels[idx + 1] = (150 + (y + seed) % 100) & 0xFF
                pixels[idx + 2] = (200 + seed * 17) & 0xFF
                pixels[idx + 3] = 255

    probe.write_png_rgba(path, width, height, pixels)


def make_valid_telemetry():
    return {
        "success": True,
        "backend": "CPU",
        "backendSelection": "explicit_cpu_for_probe",
        "cpuFallbacksDuringProbe": 0,
        "cpuFallbacks": 12,
        "resolvedSpecs": {
            "water": {
                "smoothingRadius": 0.45,
                "particleMass": 0.02,
                "restDensity": 2.0,
                "stiffness": 4.0,
                "viscosity": 0.05,
                "maxStepSeconds": 0.005,
                "surfaceTension": 0.02,
                "iterations": 2,
                "collisionMode": "BOUNCE",
                "restitution": 0.2,
                "friction": 0.3,
                "dropletRadius": 0.08,
                "facets": 8,
            },
            "oil": {
                "smoothingRadius": 0.45,
                "particleMass": 0.02,
                "restDensity": 2.0,
                "stiffness": 4.0,
                "viscosity": 0.50,
                "maxStepSeconds": 0.005,
                "surfaceTension": 0.08,
                "iterations": 2,
                "collisionMode": "SLIDE",
                "restitution": 0.05,
                "friction": 0.4,
                "dropletRadius": 0.08,
                "facets": 8,
            },
            "slime": {
                "smoothingRadius": 0.45,
                "particleMass": 0.02,
                "restDensity": 2.0,
                "stiffness": 4.0,
                "viscosity": 2.0,
                "maxStepSeconds": 0.005,
                "surfaceTension": 0.20,
                "iterations": 2,
                "collisionMode": "SLIDE",
                "restitution": 0.0,
                "friction": 0.8,
                "dropletRadius": 0.08,
                "facets": 8,
            },
        },
        "traitsComparison": {
            "age": 0.50,
            "varianceDivergenceVerified": True,
            "dispersionDivergenceVerified": True,
            "water": {
                "liveCount": 64,
                "centroid": [0.0, 4.0, 0.0],
                "relativeVelocityVariance": 0.024,
                "dispersion": 0.185,
            },
            "oil": {
                "liveCount": 64,
                "centroid": [0.0, 4.0, 0.0],
                "relativeVelocityVariance": 0.012,
                "dispersion": 0.150,
            },
            "slime": {
                "liveCount": 64,
                "centroid": [0.0, 4.0, 0.0],
                "relativeVelocityVariance": 0.003,
                "dispersion": 0.120,
            },
        },
        "solidContactProof": {
            "groundY": 64.0,
            "dropletRadius": 0.08,
            "groundPatch": {
                "flatSolid": True,
                "radiusBlocks": 5,
                "sampledBlocks": 121,
                "groundY": 64.0,
            },
            "water": {
                "minLiveY": 64.085,
                "minBottomY": 64.005,
                "sitsAboveGround": True,
                "bouncedUpward": True,
            },
            "oil": {
                "minLiveY": 64.080,
                "minBottomY": 64.0,
                "sitsAboveGround": True,
                "slidAlongSurface": True,
                "supportParticleSteps": 15,
                "tangentialDistance": 0.05,
            },
            "slime": {
                "minLiveY": 64.080,
                "minBottomY": 64.0,
                "sitsAboveGround": True,
                "slidAlongSurface": True,
                "supportParticleSteps": 15,
                "tangentialDistance": 0.05,
            },
        },
        "showcaseMilestones": {
            "water": {
                "before_hit": {
                    "age": 0.20,
                    "liveCount": 64,
                    "actualVertexCount": 8192,
                    "reservedCost": 8192,
                    "sidePixels": 450,
                    "frontPixels": 430,
                    "emittedBounds": {
                        "empty": False,
                        "minX": -0.2, "maxX": 0.2,
                        "minY": 65.5, "maxY": 66.5,
                        "minZ": -0.2, "maxZ": 0.2,
                    },
                },
                "after_hit": {
                    "age": 0.80,
                    "liveCount": 64,
                    "actualVertexCount": 8192,
                    "reservedCost": 8192,
                    "sidePixels": 500,
                    "frontPixels": 480,
                    "emittedBounds": {
                        "empty": False,
                        "minX": -0.5, "maxX": 0.5,
                        "minY": 64.08, "maxY": 65.0,
                        "minZ": -0.5, "maxZ": 0.5,
                    },
                },
                "mid_fade": {
                    "age": 2.60,
                    "liveCount": 64,
                    "actualVertexCount": 8192,
                    "reservedCost": 8192,
                    "sidePixels": 320,
                    "frontPixels": 310,
                    "alphaRange": [0.35, 0.35],
                    "emittedBounds": {
                        "empty": False,
                        "minX": -0.6, "maxX": 0.6,
                        "minY": 64.08, "maxY": 64.5,
                        "minZ": -0.6, "maxZ": 0.6,
                    },
                },
                "expired": {
                    "age": 3.50,
                    "liveCount": 0,
                    "actualVertexCount": 0,
                    "reservedCost": 0,
                    "sidePixels": 0,
                    "frontPixels": 0,
                    "emittedBounds": {"empty": True},
                },
            },
            "oil": {
                "before_hit": {
                    "age": 0.20,
                    "liveCount": 64,
                    "actualVertexCount": 8192,
                    "reservedCost": 8192,
                    "sidePixels": 460,
                    "frontPixels": 440,
                    "emittedBounds": {
                        "empty": False,
                        "minX": -0.2, "maxX": 0.2,
                        "minY": 65.5, "maxY": 66.5,
                        "minZ": -0.2, "maxZ": 0.2,
                    },
                },
                "after_hit": {
                    "age": 0.80,
                    "liveCount": 64,
                    "actualVertexCount": 8192,
                    "reservedCost": 8192,
                    "sidePixels": 510,
                    "frontPixels": 490,
                    "emittedBounds": {
                        "empty": False,
                        "minX": -0.4, "maxX": 0.4,
                        "minY": 64.08, "maxY": 64.8,
                        "minZ": -0.4, "maxZ": 0.4,
                    },
                },
                "mid_fade": {
                    "age": 2.60,
                    "liveCount": 64,
                    "actualVertexCount": 8192,
                    "reservedCost": 8192,
                    "sidePixels": 340,
                    "frontPixels": 330,
                    "alphaRange": [0.38, 0.38],
                    "emittedBounds": {
                        "empty": False,
                        "minX": -0.5, "maxX": 0.5,
                        "minY": 64.08, "maxY": 64.4,
                        "minZ": -0.5, "maxZ": 0.5,
                    },
                },
                "expired": {
                    "age": 3.50,
                    "liveCount": 0,
                    "actualVertexCount": 0,
                    "reservedCost": 0,
                    "sidePixels": 0,
                    "frontPixels": 0,
                    "emittedBounds": {"empty": True},
                },
            },
            "slime": {
                "before_hit": {
                    "age": 0.20,
                    "liveCount": 64,
                    "actualVertexCount": 8192,
                    "reservedCost": 8192,
                    "sidePixels": 470,
                    "frontPixels": 450,
                    "emittedBounds": {
                        "empty": False,
                        "minX": -0.18, "maxX": 0.18,
                        "minY": 65.5, "maxY": 66.5,
                        "minZ": -0.18, "maxZ": 0.18,
                    },
                },
                "after_hit": {
                    "age": 0.80,
                    "liveCount": 64,
                    "actualVertexCount": 8192,
                    "reservedCost": 8192,
                    "sidePixels": 520,
                    "frontPixels": 500,
                    "emittedBounds": {
                        "empty": False,
                        "minX": -0.3, "maxX": 0.3,
                        "minY": 64.08, "maxY": 64.6,
                        "minZ": -0.3, "maxZ": 0.3,
                    },
                },
                "mid_fade": {
                    "age": 2.60,
                    "liveCount": 64,
                    "actualVertexCount": 8192,
                    "reservedCost": 8192,
                    "sidePixels": 360,
                    "frontPixels": 350,
                    "alphaRange": [0.40, 0.40],
                    "emittedBounds": {
                        "empty": False,
                        "minX": -0.35, "maxX": 0.35,
                        "minY": 64.08, "maxY": 64.3,
                        "minZ": -0.35, "maxZ": 0.35,
                    },
                },
                "expired": {
                    "age": 3.50,
                    "liveCount": 0,
                    "actualVertexCount": 0,
                    "reservedCost": 0,
                    "sidePixels": 0,
                    "frontPixels": 0,
                    "emittedBounds": {"empty": True},
                },
            },
        },
        "managerLifecycle": {
            "playSuccessful": True,
            "activeAtStart": True,
            "pausedActive": True,
            "pausedEffectTimeStable": True,
            "activeAfterResume": True,
            "expiredNaturallyRemoved": True,
            "activeAfterExpiry": 0,
            "managerFailureCount": 0,
            "stopControlVerified": True,
        },
        "zeroAllocationAudit": {
            "threadAllocatedMemorySupported": True,
            "warmedTicks": 100,
            "liveParticleCount": 64,
            "bounceContactCount": 12,
            "slideCollisionEventsDuringMeasurement": 12,
            "slideSupportQueryCount": 0,
            "slideSupportCorrectionCount": 0,
            "supportSurfaceProbeWarmTicks": 100,
            "supportSurfaceProbeWarmQueries": 6400,
            "supportSurfaceProbeWarmUpwardHits": 6400,
            "supportSurfaceProbeMeasuredTicks": 50,
            "supportSurfaceProbeMeasuredQueries": 3200,
            "supportSurfaceProbeMeasuredUpwardHits": 3200,
            "supportSurfaceProbeGroundY": 64.0,
            "supportSurfaceProbeRadius": 0.08,
            "supportSurfaceProbeStartBottomY": 64.01,
            "supportSurfaceProbeEndBottomY": 63.98,
            "supportSurfaceProbeAllocatedBytes": 0,
            "allocationZeroVerified": True,
            "noHitSimulationMeasuredTicks": 50,
            "noHitSimulationAllocatedBytes": 0,
            "noHitCollisionQueryMeasuredTicks": 50,
            "noHitCollisionQueryAllocatedBytes": 0,
            "bounceContactMeasuredTicks": 50,
            "bounceContactAllocatedBytes": 0,
            "slideContactMeasuredTicks": 50,
            "slideContactAllocatedBytes": 0,
            "boundsSamples": 100,
            "boundsSampleAllocatedBytes": 0,
            "qualityPrepareCalls": 100,
            "qualityPrepareAllocatedBytes": 0,
        },
    }


class FluidTraitsPngParserTest(unittest.TestCase):
    def test_invalid_png_signature_is_rejected(self):
        (ROOT / ".tmp").mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as tmp:
            path = Path(tmp) / "invalid.png"
            path.write_bytes(b"not a PNG")
            with self.assertRaisesRegex(AssertionError, "Invalid PNG signature"):
                probe.parse_png(path)


class FluidTraitsProbeVerifierTest(unittest.TestCase):
    def setUp(self):
        (ROOT / ".tmp").mkdir(exist_ok=True)
        self.temp_dir = tempfile.TemporaryDirectory(dir=ROOT / ".tmp")
        self.addCleanup(self.temp_dir.cleanup)
        self.out_dir = Path(self.temp_dir.name)
        self.data = make_valid_telemetry()
        self.install_images()

    def install_images(self):
        for idx, name in enumerate(probe.REQUIRED_IMAGES):
            is_expired = "expired" in name
            make_dummy_png(self.out_dir / name, visible=not is_expired, seed=idx + 1)

    def test_valid_synthetic_data_passes(self):
        probe.verify_all_results(self.out_dir, self.data)

    def test_missing_image_fails(self):
        (self.out_dir / "water_side_after_hit.png").unlink()
        with self.assertRaises(AssertionError):
            probe.verify_all_results(self.out_dir, self.data)

    def test_copied_identical_image_fails(self):
        # Copy water image to oil image
        src = (self.out_dir / "water_side_before_hit.png").read_bytes()
        (self.out_dir / "oil_side_before_hit.png").write_bytes(src)
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_all_results(self.out_dir, self.data)
        self.assertIn("Identical image", str(ctx.exception))

    def test_expired_image_with_visible_pixels_fails(self):
        make_dummy_png(self.out_dir / "water_side_expired.png", visible=True, seed=99)
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_all_results(self.out_dir, self.data)
        self.assertIn("Expired frame", str(ctx.exception))

    def test_wrong_spec_fails(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["resolvedSpecs"]["water"]["viscosity"] = 0.50
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_all_results(self.out_dir, bad_data)
        self.assertIn("viscosity", str(ctx.exception))

    def test_traits_variance_violation_fails(self):
        bad_data = copy.deepcopy(self.data)
        # Slime having higher variance than water
        bad_data["traitsComparison"]["slime"]["relativeVelocityVariance"] = 0.05
        with self.assertRaises(AssertionError):
            probe.verify_all_results(self.out_dir, bad_data)

    def test_traits_dispersion_violation_fails(self):
        bad_data = copy.deepcopy(self.data)
        # Slime having higher dispersion than oil
        bad_data["traitsComparison"]["slime"]["dispersion"] = 0.160
        with self.assertRaises(AssertionError):
            probe.verify_all_results(self.out_dir, bad_data)

    def test_solid_contact_sinking_fails(self):
        bad_data = copy.deepcopy(self.data)
        # Sinking below ground level (64.0 + 0.08 = 64.08)
        bad_data["solidContactProof"]["water"]["minLiveY"] = 63.95
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_all_results(self.out_dir, bad_data)
        self.assertIn("sank below ground", str(ctx.exception))

    def test_sphere_bottom_penetrating_floor_fails_even_if_center_is_above(self):
        bad_data = copy.deepcopy(self.data)
        # Center is 0.01m above the floor, but the 0.08m sphere penetrates by 0.07m.
        bad_data["solidContactProof"]["water"]["minLiveY"] = 64.01
        bad_data["solidContactProof"]["water"]["minBottomY"] = 63.93
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_solid_contact(bad_data)
        self.assertIn("sphere penetrated", str(ctx.exception))

    def test_slide_without_measured_support_or_tangential_motion_fails(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["solidContactProof"]["oil"]["supportParticleSteps"] = 0
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_solid_contact(bad_data)
        self.assertIn("support steps", str(ctx.exception))

    def test_missing_allocation_audit_fails(self):
        bad_data = copy.deepcopy(self.data)
        bad_data.pop("zeroAllocationAudit")
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_allocation_audit(bad_data)
        self.assertIn("Missing zeroAllocationAudit", str(ctx.exception))

    def test_any_hit_allocation_fails(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["zeroAllocationAudit"]["bounceContactAllocatedBytes"] = 1
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_allocation_audit(bad_data)
        self.assertIn("bounceContactAllocatedBytes", str(ctx.exception))

    def test_nan_or_unmeasured_allocation_fails(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["zeroAllocationAudit"]["slideContactAllocatedBytes"] = float("nan")
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_allocation_audit(bad_data)
        self.assertIn("slideContactAllocatedBytes", str(ctx.exception))

    def test_no_live_particles_during_allocation_measurement_fails(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["zeroAllocationAudit"]["liveParticleCount"] = 0
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_allocation_audit(bad_data)
        self.assertIn("live particles", str(ctx.exception))

    def test_generic_collision_count_cannot_stand_in_for_slide_support(self):
        bad_data = copy.deepcopy(self.data)
        audit = bad_data["zeroAllocationAudit"]
        audit["slideCollisionEventsDuringMeasurement"] = 12
        audit["slideSupportQueryCount"] = 0
        audit["slideSupportCorrectionCount"] = 0
        probe.verify_allocation_audit(bad_data)

    def test_support_path_requires_separate_live_probe_measurement(self):
        bad_data = copy.deepcopy(self.data)
        del bad_data["zeroAllocationAudit"]["supportSurfaceProbeMeasuredUpwardHits"]
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_allocation_audit(bad_data)
        self.assertIn("supportSurfaceProbeMeasuredUpwardHits", str(ctx.exception))

    def test_support_surface_probe_must_cross_verified_ground_plane(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["zeroAllocationAudit"]["supportSurfaceProbeEndBottomY"] = 64.005
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_allocation_audit(bad_data)
        self.assertIn("does not cross the ground plane", str(ctx.exception))

    def test_zero_support_corrections_are_diagnostic_when_slide_collides(self):
        data = copy.deepcopy(self.data)
        data["zeroAllocationAudit"]["slideSupportQueryCount"] = 0
        data["zeroAllocationAudit"]["slideSupportCorrectionCount"] = 0
        probe.verify_allocation_audit(data)

    def test_slide_without_collision_events_fails(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["zeroAllocationAudit"]["slideCollisionEventsDuringMeasurement"] = 0
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_allocation_audit(bad_data)
        self.assertIn("no ordinary SLIDE collision events", str(ctx.exception))

    def test_support_corrections_cannot_exceed_queries(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["zeroAllocationAudit"]["slideSupportCorrectionCount"] = 11
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_allocation_audit(bad_data)
        self.assertIn("support corrections exceed support queries", str(ctx.exception))

    def test_each_hot_path_must_have_exactly_zero_allocated_bytes(self):
        for counter in (
            "noHitSimulationAllocatedBytes",
            "noHitCollisionQueryAllocatedBytes",
            "bounceContactAllocatedBytes",
            "slideContactAllocatedBytes",
            "supportSurfaceProbeAllocatedBytes",
            "boundsSampleAllocatedBytes",
            "qualityPrepareAllocatedBytes",
        ):
            with self.subTest(counter=counter):
                bad_data = copy.deepcopy(self.data)
                bad_data["zeroAllocationAudit"][counter] = 1
                with self.assertRaises(AssertionError) as ctx:
                    probe.verify_allocation_audit(bad_data)
                self.assertIn(counter, str(ctx.exception))

    def test_positive_byte_count_hidden_by_tick_division_fails(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["zeroAllocationAudit"]["slideContactAllocatedBytes"] = 1
        bad_data["zeroAllocationAudit"]["slideContactMeasuredTicks"] = 100000
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_allocation_audit(bad_data)
        self.assertIn("slideContactAllocatedBytes", str(ctx.exception))

    def test_protected_prechange_baseline_cannot_be_probe_output(self):
        root = Path("D:/project")
        protected = root / "runtime/build/reports/fluid-traits-probe/before"
        self.assertTrue(probe.is_protected_baseline_output(root, protected))
        self.assertTrue(probe.is_protected_baseline_output(root, protected / "nested"))
        self.assertFalse(probe.is_protected_baseline_output(
            root, root / "runtime/build/reports/fluid-traits-probe/review"
        ))

    def test_allocation_profile_flag_is_opt_in_and_disables_tlabs(self):
        self.assertEqual([], probe.allocation_profile_vm_args(False))
        self.assertEqual(
            ["-XX:-UseTLAB", "-Dvdfrunrender.fluidTraitsProbe.allocationProfile=true"],
            probe.allocation_profile_vm_args(True),
        )

    def test_allocation_verifier_requires_probe_success_flag(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["zeroAllocationAudit"].pop("allocationZeroVerified")
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_allocation_audit(bad_data)
        self.assertIn("not marked verified", str(ctx.exception))

    def test_bounds_missing_3d_extent_fails(self):
        bad_data = copy.deepcopy(self.data)
        # Flat bounds
        bad_data["showcaseMilestones"]["water"]["before_hit"]["emittedBounds"]["minZ"] = 0.0
        bad_data["showcaseMilestones"]["water"]["before_hit"]["emittedBounds"]["maxZ"] = 0.05
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_all_results(self.out_dir, bad_data)
        self.assertIn("lacks 3D extent", str(ctx.exception))

    def test_manager_lifecycle_failure_count_fails(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["managerLifecycle"]["managerFailureCount"] = 1
        with self.assertRaises(AssertionError):
            probe.verify_all_results(self.out_dir, bad_data)

    def test_manager_lifecycle_not_naturally_removed_fails(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["managerLifecycle"]["expiredNaturallyRemoved"] = False
        with self.assertRaises(AssertionError):
            probe.verify_all_results(self.out_dir, bad_data)

    def test_non_cpu_backend_fails(self):
        bad_data = copy.deepcopy(self.data)
        bad_data["backend"] = "GL"
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_all_results(self.out_dir, bad_data)
        self.assertIn("Backend must be CPU", str(ctx.exception))

    def test_unreported_backend_selection_fails(self):
        bad_data = copy.deepcopy(self.data)
        bad_data.pop("backendSelection")
        with self.assertRaises(AssertionError) as ctx:
            probe.verify_all_results(self.out_dir, bad_data)
        self.assertIn("backend selection", str(ctx.exception))


if __name__ == "__main__":
    unittest.main()
