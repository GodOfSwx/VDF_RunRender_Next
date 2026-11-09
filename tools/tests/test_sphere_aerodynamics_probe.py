import contextlib
import importlib.util
import io
import json
import math
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[2]
MODULE_SPEC = importlib.util.spec_from_file_location(
    "sphere_probe", ROOT / "tools/run-sphere-aerodynamics-probe.py"
)
probe = importlib.util.module_from_spec(MODULE_SPEC)
MODULE_SPEC.loader.exec_module(probe)


class SphereProbeRegressionTest(unittest.TestCase):
    def setUp(self):
        (ROOT / ".tmp").mkdir(exist_ok=True)
        self.temporary = tempfile.TemporaryDirectory(dir=ROOT / ".tmp")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.baseline = self.root / "baseline"
        self.output = self.root / "output"
        self.java_home = self.root / "jdk"
        (self.java_home / "bin").mkdir(parents=True)
        (self.java_home / "bin/java.exe").touch()
        image_path = self.root / "capture.png"
        pixels = bytearray((i * 37 + i // 7) % 256 for i in range(24 * 24 * 4))
        probe.write_png_rgba(image_path, 24, 24, pixels)
        self.png = image_path.read_bytes()
        self.assertGreater(len(self.png), 500)
        self.numeric = {"endTime": .69, "sheathActive": True, "points": [0.0, .49]}
        self.capture = {
            "result.json": json.dumps({"success": True, "effect": "sphere", "captureSettings": {"seed": 499}}).encode(),
            "numeric-baseline.json": json.dumps(self.numeric).encode(),
        }
        for name in ("side", "front", "chase", "body-only", "tunnel", "air-fading",
                     "air-faded", "ground", "ground-tail", "variant-side", "variant-tunnel", "variant-noground", "variant-noground-tail", "variant-soft", "variant-heavy", "variant-longrecovery"):
            self.capture[name + ".png"] = self.png
        self.install_phase2_capture()
        self.write_capture(self.baseline)
        self.output.mkdir()
        (self.output / "result.json").write_bytes(b"existing output must survive invalid arguments")

    def install_phase2_capture(self):
        def smooth(lo, hi, value):
            t = min(1.0, max(0.0, (value - lo) / (hi - lo)))
            return t * t * (3 - 2 * t)
        telemetry = {}
        variants = {}
        for name, values in {
            "default": (2, 2.6, .02, .42, .19, .53),
            "compact": (1.4, 1.8, .02, .25, .05, .30),
            "wide": (2, 3.5, .02, .60, .19, .90),
            "lingering": (2, 2.6, .02, .42, .40, 1.40),
        }.items():
            start, end, expand_start, expand_end, fade_start, fade_end = values
            spec = dict(zip(("wakeRadiusStartRatio", "wakeRadiusEndRatio", "wakeExpansionStartSeconds",
                             "wakeExpansionEndSeconds", "wakeFadeStartAfterFlightSeconds",
                             "wakeFadeEndAfterFlightSeconds"), values))
            spec.update(wakeCount=8, sheathFrontRatio=.49/.42, sheathRearRatio=.74/.42,
                        sheathRadiusScale=1, sheathOpacityScale=1)
            samples = []
            for age in (.12, .30, .52, .80, .16 + fade_end + .05):
                fade = 1 - smooth(.16 + fade_start, .16 + fade_end, age)
                wakes = []
                for i in range(8):
                    birth = .16 * i / 7
                    cap_age = age - birth
                    active = cap_age >= 0
                    expansion = smooth(expand_start, expand_end, max(0, cap_age))
                    wakes.append(dict(wake=i, birthTime=birth, distance=12*i/7, age=cap_age,
                        active=active, radius=.42*(start+(end-start)*expansion) if active else 0,
                        depth=.30+.18*expansion if active else 0,
                        opacity=.24*smooth(0, .018, cap_age)*fade if active else 0))
                cost = 308 * sum(w['opacity'] > 0 for w in wakes) + (720 if age <= .17 else 0)
                bounds = dict(empty=cost == 0)
                if cost:
                    bounds.update(minX=-20, maxX=20, minY=-20, maxY=20, minZ=-20, maxZ=20)
                samples.append(dict(age=age, wakeFade=fade, sheathActive=age <= .17,
                                    primitiveCost=cost, vertexCost=cost*3, bounds=bounds, wakes=wakes))
            telemetry[name] = dict(spec=spec, deadlines=dict(flightEndTime=.16,
                fadeStartTime=.16+fade_start, wakeFadeEndTime=.16+fade_end,
                sheathEndTime=.17, endTime=.16+fade_end), samples=samples)
            if name != 'default':
                variants[name] = dict(views=dict(side=100, tunnel=100))
                width, height, pixels = probe.parse_png(self.root / 'capture.png')
                pixels[4*25] ^= 8 if name == 'compact' else 16
                variant_image = self.root / (name + '.png')
                probe.write_png_rgba(variant_image, width, height, pixels)
                for view in ('side', 'tunnel'):
                    self.capture[f'variant-{name}-{view}.png'] = variant_image.read_bytes()
        result = json.loads(self.capture['result.json'])
        result['variants'] = variants

        def ground_image(age, strength):
            width = height = 24
            pixels = bytearray([34, 34, 34, 255] * width * height)
            if age < 1.0:  # the matched air-only reference at .55s
                for y in range(6, 15):
                    for x in range(7, 17):
                        i = (y * width + x) * 4
                        pixels[i:i+4] = bytes((220, 220, 220, 255))
            if strength:
                for y in range(18, 21):
                    for x in range(3, 3 + strength):
                        i = (y * width + x) * 4
                        pixels[i:i+4] = bytes((100, 85, 70, 255))
            path = self.root / f"ground-{age}-{strength}.png"
            probe.write_png_rgba(path, width, height, pixels)
            return path.read_bytes()

        ground_images = {
            "noGround": ("variant-noground.png", ".55", ground_image(.55, 0), "variant-noground-tail.png", "3.0", ground_image(3.0, 0)),
            "soft": ("variant-soft.png", ".55", ground_image(.55, 5), "variant-noground.png", ".55", None),
            "heavy": ("variant-heavy.png", ".55", ground_image(.55, 12), "variant-noground.png", ".55", None),
            "longRecovery": ("variant-longrecovery.png", "3.0", ground_image(3.0, 16), "variant-noground-tail.png", "3.0", None),
        }
        result["groundVariants"] = {}
        ground_width, ground_height, ground_pixels = probe.parse_png(self.root / "capture.png")
        result["views"] = {"ground": probe._visible_pixels(ground_width, ground_height, ground_pixels)}
        for name, (image_name, age, image_bytes, reference_name, reference_age, reference_bytes) in ground_images.items():
            self.capture[image_name] = image_bytes
            image_path = self.root / image_name
            image_path.write_bytes(image_bytes)
            if reference_bytes is not None:
                self.capture[reference_name] = reference_bytes
                (self.root / reference_name).write_bytes(reference_bytes)
            width, height, image_pixels = probe.parse_png(image_path)
            _, expected_age, expected_reference, expected_reference_age = probe.GROUND_IMAGE_CASES[name]
            result["groundVariants"][name] = {
                "image": image_name,
                "view": image_name,
                "age": expected_age,
                "referenceView": expected_reference,
                "referenceAge": expected_reference_age,
                "pixels": probe._visible_pixels(width, height, image_pixels),
            }
            if expected_reference is not None:
                reference_width, reference_height, reference_pixels = probe.parse_png(self.root / expected_reference)
                result["groundVariants"][name]["differencePixels"] = probe._different_pixels(
                    (width, height, image_pixels), (reference_width, reference_height, reference_pixels)
                )
        self.capture["variant-noground-tail.png"] = ground_images["noGround"][5]
        self.capture['result.json'] = json.dumps(result).encode()
        self.capture['wake-config-telemetry.json'] = json.dumps(telemetry).encode()
        ground_telemetry = {}
        for name, values in probe.GROUND_CONFIG_CASES.items():
            enabled, width_scale, relief_scale, opacity_scale, recovery = values
            spec = {
                "enabled": enabled,
                "widthScale": width_scale,
                "surfaceReliefScale": relief_scale,
                "opacityScale": opacity_scale,
                "recoverySeconds": recovery,
            }
            flight_end = 0.16
            last_valid_station_birth = flight_end if enabled else 0.0
            ground_end = (last_valid_station_birth + recovery) if enabled else 0.0
            deadlines = {
                "flightEndTime": flight_end,
                "airEndTime": 0.69,
                "groundEndTime": ground_end,
            }
            samples = []
            station_count = 49 if enabled else 0
            sampler_calls = station_count * 5
            for age in (0.20, 0.55, 1.0, 3.0, 8.3):
                active = enabled and (age < ground_end)
                cost = 144 if active else 0
                bounds = {"empty": not active}
                if active:
                    bounds.update(minX=-10.0, maxX=10.0, minY=-2.0, maxY=2.0, minZ=-10.0, maxZ=10.0)
                emitted_bounds = {"empty": not active}
                if active:
                    emitted_bounds.update(minX=-9.0, maxX=9.0, minY=-1.0, maxY=1.0, minZ=-9.0, maxZ=9.0)
                samples.append({
                    "age": age,
                    "vertexCost": cost,
                    "emittedVertices": 120 if active else 0,
                    "emittedBounds": emitted_bounds,
                    "emittedAlpha": {"empty": not active, "min": 0.02 if active else 0.0, "max": 0.2 if active else 0.0},
                    "bounds": bounds,
                    "active": active,
                })
            manager_end = max(0.69, ground_end)
            lifecycle = {
                "localManager": True,
                "activeAtStart": True,
                "activeBeforeDeadline": True,
                "pausedActive": True,
                "pausedEffectTimeStable": True,
                "activeAfterResume": True,
                "removedAfterDeadline": True,
                "effectFinishedAfterRemoval": True,
                "expectedEndTime": manager_end,
                "beforePauseEffectTime": manager_end - 0.05,
                "removedEffectTime": manager_end + 0.04,
                "managerFailureCount": 0,
                "samplerCallsAtSetup": sampler_calls,
                "samplerCallsAfterLifecycle": sampler_calls,
            }
            ground_telemetry[name] = {
                "spec": spec,
                "width": 0.924 * width_scale if enabled else 0.0,
                "timeScale": 2.5 / recovery if enabled else 1.0,
                "stationCount": station_count,
                "crossSamples": 5,
                "samplerCallsAfterSetup": 0,
                "samplerCallsAtSetup": sampler_calls,
                "validSegments": 8 if enabled else 0,
                "lastValidStationBirthTime": last_valid_station_birth,
                "deadlines": deadlines,
                "samples": samples,
                "managerLifecycle": lifecycle,
                "pixels": result["views"]["ground"] if name == "default" else result["groundVariants"][name]["pixels"],
            }
        ground_telemetry["stopControl"] = {
            "activeBeforeStop": True,
            "removedByStopAll": True,
            "finishedAfterStopAll": True,
            "managerFailureCount": 0,
        }
        self.capture["ground-config-telemetry.json"] = json.dumps(ground_telemetry).encode()


    def change_telemetry(self, edit):
        telemetry = json.loads(self.capture['wake-config-telemetry.json'])
        edit(telemetry)
        self.capture['wake-config-telemetry.json'] = json.dumps(telemetry).encode()

    def change_ground_telemetry(self, edit):
        telemetry = json.loads(self.capture['ground-config-telemetry.json'])
        edit(telemetry)
        self.capture['ground-config-telemetry.json'] = json.dumps(telemetry).encode()

    def write_capture(self, directory):
        directory.mkdir(exist_ok=True)
        for name, data in self.capture.items():
            (directory / name).write_bytes(data)

    @staticmethod
    def snapshot(directory):
        return {path.name: path.read_bytes() for path in directory.iterdir() if path.is_file()}

    def invoke(self, arguments):
        class FinishedClient:
            returncode = 0
            pid = 0

            def poll(self):
                return 0

        def launch(*args, **kwargs):
            self.write_capture(self.output)
            return FinishedClient()

        original_read_text = Path.read_text

        def read_text(path, *args, **kwargs):
            if path.name == "clientRunProgramArgs.txt":
                return "--quickPlaySingleplayer\nprobe-world\n"
            return original_read_text(path, *args, **kwargs)

        output_before = self.snapshot(self.output)
        baseline_before = self.snapshot(self.baseline)
        with (
                patch.object(sys, "argv", ["sphere-probe", *arguments]),
                patch.dict(os.environ, {"JAVA_HOME": str(self.java_home)}),
                patch.object(Path, "read_text", read_text),
                patch.object(probe._lc, "find_java_21", return_value=self.java_home / "bin/java.exe"),
                patch.object(probe.subprocess, "Popen", side_effect=launch) as popen,
                contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()),
        ):
            try:
                probe.main()
            except SystemExit as error:
                self.assertEqual(2, error.code)
                popen.assert_not_called()
                self.assertEqual(output_before, self.snapshot(self.output))
                self.assertEqual(baseline_before, self.snapshot(self.baseline))
                raise

    def verify_arguments(self):
        return ["--mode", "verify", "--output", str(self.output), "--baseline", str(self.baseline)]

    def test_verify_requires_baseline_before_cleanup_or_client_launch(self):
        with self.assertRaises(SystemExit):
            self.invoke(["--mode", "verify", "--output", str(self.output)])

    def test_verify_rejects_missing_baseline_directory_before_cleanup(self):
        with self.assertRaises(SystemExit):
            self.invoke(["--mode", "verify", "--output", str(self.output),
                         "--baseline", str(self.root / "missing")])

    def test_verify_rejects_output_equal_to_baseline_before_cleanup(self):
        self.output = self.baseline
        with self.assertRaises(SystemExit):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_normalized_alias_of_baseline_before_cleanup(self):
        self.output = self.baseline
        arguments = self.verify_arguments()
        arguments[-1] = str(self.baseline / "unused" / "..")
        with self.assertRaises(SystemExit):
            self.invoke(arguments)

    def test_valid_verify_runs_and_preserves_baseline(self):
        baseline_before = self.snapshot(self.baseline)
        self.invoke(self.verify_arguments())
        self.assertEqual(baseline_before, self.snapshot(self.baseline))
        self.assertEqual(self.png, (self.output / "side.png").read_bytes())

    def test_changed_pixel_still_fails_and_saves_diff(self):
        width, height, pixels = probe.parse_png(self.baseline / "side.png")
        pixels[0] ^= 1
        probe.write_png_rgba(self.baseline / "side.png", width, height, pixels)
        with self.assertRaisesRegex(AssertionError, "Baseline image comparison failed"):
            self.invoke(self.verify_arguments())
        self.assertTrue((self.output / "diff-side.png").is_file())

    def test_changed_numeric_value_still_fails(self):
        altered = dict(self.numeric, endTime=.70)
        (self.baseline / "numeric-baseline.json").write_text(json.dumps(altered))
        with self.assertRaisesRegex(AssertionError, "Float mismatch"):
            self.invoke(self.verify_arguments())

    def test_verify_requires_phase2_telemetry(self):
        del self.capture['wake-config-telemetry.json']
        with self.assertRaisesRegex(AssertionError, 'telemetry'):
            self.invoke(self.verify_arguments())

    def test_verify_requires_every_showcase_image(self):
        del self.capture['variant-wide-side.png']
        with self.assertRaisesRegex(AssertionError, 'variant-wide-side.png'):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_wrong_resolved_spec(self):
        self.change_telemetry(lambda d: d['wide']['spec'].update(sheathFrontRatio=99))
        with self.assertRaisesRegex(AssertionError, 'sheathFrontRatio'):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_wrong_deadline(self):
        self.change_telemetry(lambda d: d['wide']['deadlines'].update(fadeStartTime=.9))
        with self.assertRaisesRegex(AssertionError, 'fadeStartTime'):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_wrong_geometry_and_alpha(self):
        original = self.capture['wake-config-telemetry.json']
        for field in ('radius', 'depth', 'opacity'):
            with self.subTest(field=field):
                self.capture['wake-config-telemetry.json'] = original
                self.change_telemetry(lambda d: d['wide']['samples'][0]['wakes'][0].update({field: 0}))
                with self.assertRaisesRegex(AssertionError, field):
                    self.invoke(self.verify_arguments())

    def test_verify_rejects_nonfinite_bounds(self):
        self.change_telemetry(lambda d: d['wide']['samples'][0]['bounds'].update(maxX=math.inf))
        with self.assertRaises(AssertionError):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_blank_showcase_image(self):
        path = self.root / 'blank.png'
        probe.write_png_rgba(path, 24, 24, bytearray([34, 34, 34, 255] * 24 * 24))
        self.capture['variant-wide-side.png'] = path.read_bytes()
        with self.assertRaisesRegex(AssertionError, 'Empty showcase image'):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_default_image_copied_as_changed_radius_variant(self):
        self.capture['variant-wide-tunnel.png'] = self.capture['tunnel.png']
        with self.assertRaisesRegex(AssertionError, 'unchanged'):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_incorrect_cost_and_missing_sample(self):
        original = self.capture['wake-config-telemetry.json']
        self.change_telemetry(lambda d: d['wide']['samples'][0].update(vertexCost=3))
        with self.assertRaisesRegex(AssertionError, 'vertexCost'):
            self.invoke(self.verify_arguments())
        self.capture['wake-config-telemetry.json'] = original
        self.change_telemetry(lambda d: d['wide']['samples'].pop())
        with self.assertRaisesRegex(AssertionError, 'missing sample ages'):
            self.invoke(self.verify_arguments())

    def test_boolean_is_not_equal_to_numeric_value(self):
        for left, right in [(True, 1), (1, True), (False, 0), (0, False)]:
            with self.subTest(left=left, right=right):
                with self.assertRaises(AssertionError):
                    probe.assert_numeric_equal({"active": left}, {"active": right})

    def test_boolean_values_and_numeric_tolerance_remain_supported(self):
        probe.assert_numeric_equal({"active": True, "values": [1, .69]},
                                   {"active": True, "values": [1.0, .69 + 1e-13]})
        probe.assert_numeric_equal(False, False)
        with self.assertRaises(AssertionError):
            probe.assert_numeric_equal(True, False)


    def test_verify_requires_ground_telemetry(self):
        del self.capture['ground-config-telemetry.json']
        with self.assertRaisesRegex(AssertionError, 'ground-config-telemetry.json'):
            self.invoke(self.verify_arguments())

    def test_verify_requires_ground_showcase_images(self):
        del self.capture['variant-soft.png']
        with self.assertRaisesRegex(AssertionError, 'variant-soft.png'):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_wrong_ground_spec(self):
        self.change_ground_telemetry(lambda d: d['soft']['spec'].update(recoverySeconds=99.0))
        with self.assertRaisesRegex(AssertionError, 'recoverySeconds'):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_sampler_calls_after_setup(self):
        self.change_ground_telemetry(lambda d: d['soft'].update(samplerCallsAfterSetup=1))
        with self.assertRaisesRegex(AssertionError, 'sampler called after setup'):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_active_ground_cost_when_expired(self):
        self.change_ground_telemetry(lambda d: d['soft']['samples'][3].update(vertexCost=100))
        with self.assertRaisesRegex(AssertionError, 'expected 0 cost'):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_ground_variant_copied_from_matched_noground_image(self):
        self.capture['variant-soft.png'] = self.capture['variant-noground.png']
        result = json.loads(self.capture['result.json'])
        pixels = result['groundVariants']['noGround']['pixels']
        result['groundVariants']['soft']['pixels'] = pixels
        self.capture['result.json'] = json.dumps(result).encode()
        telemetry = json.loads(self.capture['ground-config-telemetry.json'])
        telemetry['soft']['pixels'] = pixels
        self.capture['ground-config-telemetry.json'] = json.dumps(telemetry).encode()
        with self.assertRaisesRegex(AssertionError, 'ground difference'):
            self.invoke(self.verify_arguments())

    def test_verify_requires_actual_emitted_geometry_and_alpha_telemetry(self):
        self.change_ground_telemetry(lambda d: d['heavy']['samples'][1].pop('emittedVertices'))
        with self.assertRaisesRegex(AssertionError, 'emittedVertices'):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_actual_vertices_outside_bounds_or_over_budget(self):
        original = self.capture['ground-config-telemetry.json']
        self.change_ground_telemetry(lambda d: d['soft']['samples'][1]['emittedBounds'].update(minY=-99.0))
        with self.assertRaisesRegex(AssertionError, 'emitted bounds'):
            self.invoke(self.verify_arguments())
        self.capture['ground-config-telemetry.json'] = original
        self.change_ground_telemetry(lambda d: d['soft']['samples'][1].update(emittedVertices=999))
        with self.assertRaisesRegex(AssertionError, 'exceeds vertexCost'):
            self.invoke(self.verify_arguments())

    def test_verify_requires_measured_sampler_counts_to_match_sampling_shape(self):
        self.change_ground_telemetry(lambda d: d['soft'].update(samplerCallsAtSetup=999))
        with self.assertRaisesRegex(AssertionError, 'samplerCallsAtSetup'):
            self.invoke(self.verify_arguments())

    def test_verify_requires_manager_lifecycle_for_every_ground_case(self):
        self.change_ground_telemetry(lambda d: d['longRecovery']['managerLifecycle'].update(removedAfterDeadline=False))
        with self.assertRaisesRegex(AssertionError, 'removedAfterDeadline'):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_wrong_manager_deadline_and_nonzero_failure_count(self):
        original = self.capture['ground-config-telemetry.json']
        self.change_ground_telemetry(lambda d: d['heavy']['managerLifecycle'].update(expectedEndTime=2.66))
        with self.assertRaisesRegex(AssertionError, 'expectedEndTime'):
            self.invoke(self.verify_arguments())
        self.capture['ground-config-telemetry.json'] = original
        self.change_ground_telemetry(lambda d: d['heavy']['managerLifecycle'].update(managerFailureCount=1))
        with self.assertRaisesRegex(AssertionError, 'managerFailureCount'):
            self.invoke(self.verify_arguments())

    def test_verify_rejects_wrong_ground_width_or_time_scale(self):
        original = self.capture['ground-config-telemetry.json']
        self.change_ground_telemetry(lambda d: d['heavy'].update(width=999.0))
        with self.assertRaisesRegex(AssertionError, 'width'):
            self.invoke(self.verify_arguments())
        self.capture['ground-config-telemetry.json'] = original
        self.change_ground_telemetry(lambda d: d['longRecovery'].update(timeScale=999.0))
        with self.assertRaisesRegex(AssertionError, 'timeScale'):
            self.invoke(self.verify_arguments())

    def test_verify_accepts_ground_deadline_from_last_valid_station_before_flight_end(self):
        def truncate_last_station(data):
            case = data['heavy']
            case['lastValidStationBirthTime'] = 0.10
            case['deadlines']['groundEndTime'] = 0.10 + 4.0
            case['managerLifecycle']['expectedEndTime'] = max(0.69, 0.10 + 4.0)
            case['managerLifecycle']['beforePauseEffectTime'] = 0.10 + 4.0 - 0.05
            case['managerLifecycle']['removedEffectTime'] = 0.10 + 4.0 + 0.04
        self.change_ground_telemetry(truncate_last_station)
        self.invoke(self.verify_arguments())

    def test_verify_rejects_ground_deadline_not_derived_from_last_valid_station(self):
        self.change_ground_telemetry(lambda d: d['heavy']['deadlines'].update(groundEndTime=4.0))
        with self.assertRaisesRegex(AssertionError, 'groundEndTime'):
            self.invoke(self.verify_arguments())

    def configure_ground_deadline_floor_case(self, ground_end):
        def configure(data):
            case = data['soft']
            case['spec']['recoverySeconds'] = 0.10
            case['timeScale'] = 25.0
            case['lastValidStationBirthTime'] = 0.01
            case['deadlines']['groundEndTime'] = ground_end
            case['managerLifecycle']['expectedEndTime'] = 0.69
            case['managerLifecycle']['beforePauseEffectTime'] = 0.64
            case['managerLifecycle']['removedEffectTime'] = 0.73
            for sample in case['samples']:
                sample.update(vertexCost=0, emittedVertices=0, active=False,
                              bounds={'empty': True}, emittedBounds={'empty': True},
                              emittedAlpha={'empty': True, 'min': 0.0, 'max': 0.0})
        self.change_ground_telemetry(configure)

    def test_verify_accepts_ground_deadline_floored_at_flight_end(self):
        with patch.dict(probe.GROUND_CONFIG_CASES, {'soft': (True, 0.75, 0.5, 0.6, 0.10)}):
            self.configure_ground_deadline_floor_case(0.16)
            self.invoke(self.verify_arguments())

    def test_verify_rejects_ground_deadline_below_flight_end_floor(self):
        with patch.dict(probe.GROUND_CONFIG_CASES, {'soft': (True, 0.75, 0.5, 0.6, 0.10)}):
            self.configure_ground_deadline_floor_case(0.11)
            with self.assertRaisesRegex(AssertionError, 'groundEndTime'):
                self.invoke(self.verify_arguments())

if __name__ == "__main__":
    unittest.main()
