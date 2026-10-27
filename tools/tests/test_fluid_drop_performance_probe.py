from __future__ import annotations

import importlib.util
import json
from pathlib import Path
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]
MODULE_PATH = ROOT / "tools/run-fluid-drop-performance-probe.py"
SPEC = importlib.util.spec_from_file_location("fluid_drop_performance_probe", MODULE_PATH)
probe = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(probe)


def valid_sample(count: int = 100) -> dict:
    return {
        "samples": count,
        "capacity": 65_536,
        "droppedSamples": 0,
        "p50Ms": 0.2,
        "p95Ms": 0.6,
        "maxMs": 1.1,
        "allocatedBytesP50": 0,
        "allocatedBytesP95": 0,
        "allocatedBytesTotal": 0,
    }


def valid_result() -> dict:
    active_bands = {}
    control_bands = {}
    for index, (name, age) in enumerate(zip(probe.BANDS, ((0.25, 1.99), (2.0, 5.99), (6.0, 9.49)))):
        active_bands[name] = {
            "ageSeconds": list(age),
            "liveParticleCount": {"min": 512, "max": 512},
            "frameInterval": valid_sample(340),
            "tickFrameIntervals": valid_sample(30),
            "renderOnlyFrameIntervals": valid_sample(310),
            "afterLevelCallbackCpu": valid_sample(340),
            "afterLevelCallbackHeap": valid_sample(340),
            "afterLevelCallbackGpu": valid_sample(340),
            "runtimeLocalTick": valid_sample(30),
            "clientTickSpan": valid_sample(30),
            "clientTickHeap": valid_sample(30),
            "submittedVerifiedFrames": 340,
            "failedRenderFrames": 0,
            "missingGpuFrames": 0,
        }
        control_bands[name] = {
            "ageSeconds": list(age),
            "liveParticleCount": {"min": 0, "max": 0},
            "frameInterval": valid_sample(340),
            "tickFrameIntervals": valid_sample(30),
            "renderOnlyFrameIntervals": valid_sample(310),
            "afterLevelCallbackCpu": valid_sample(340),
            "afterLevelCallbackHeap": valid_sample(340),
            "afterLevelCallbackGpu": valid_sample(340),
            "runtimeLocalTick": valid_sample(30),
            "clientTickSpan": valid_sample(30),
            "clientTickHeap": valid_sample(30),
            "submittedVerifiedFrames": 0,
            "failedRenderFrames": 0,
            "missingGpuFrames": 0,
        }
    rows = []
    for index in range(1_000):
        band = index % 3
        age_ranges = ((0.25, 1.99), (2.0, 5.99), (6.0, 9.49))
        age = sum(age_ranges[band]) / 2
        rows.append([age, band, True, 1.0, 65.0, 3.0, 90.0, 15.0])
    return {
        "schemaVersion": 1,
        "success": True,
        "status": "PASS",
        "variant": "candidate",
        "measurementComplete": True,
        "measurementStatus": "COMPLETE",
        "performanceStatus": "PASS",
        "failure": "",
        "gateFailures": [],
        "measurementFailures": [],
        "performanceFailures": [],
        "session": "session-01",
        "measurement": {
            "fluidDropSeed": 1024,
            "runtimeInstanceSeed": 0,
            "qualityForcedFull": True,
            "cameraIsolation": {
                "mode": "detached_client_only_armor_stand",
                "detached": True,
                "addedToLevel": False,
                "playerMovedByCamera": False,
                "safePlayerAnchor": True,
                "restoredOnCleanup": True,
            },
            "activeLifecycleStarts": 3,
            "activeNaturalCompletions": 2,
            "activeTicksObserved": 500,
            "controlTicksObserved": 500,
            "cameraPathDroppedRows": 0,
            "controlReplayClock": "effect-age-client-ticks",
            "controlReplayTickSeconds": 0.05,
            "controlReplayTicksPerCycle": 200,
            "controlReplayAgeIntervalSeconds": [0.0, 10.0],
            "controlReplayCameraPathAgeIntervalSeconds": [0.25, 9.5],
            "fixtureHeightAboveFloor": probe.FIXTURE_HEIGHT_ABOVE_FLOOR,
            "fixtureEnvironment": dict(probe.FIXTURE_ENVIRONMENT),
            "preallocatedMeasurementBufferBytes": 60_000_000,
        },
        "active": {
            "measuredFrames": 1_000,
            "measuredTicks": 500,
            "diagnosticFailures": 0,
            "invalidFrames": 0,
            "untimedFrameBoundaryMisses": 0,
            "ageBands": active_bands,
        },
        "stoppedControl": {
            "measuredFrames": 1_000,
            "measuredTicks": 500,
            "diagnosticFailures": 0,
            "invalidFrames": 0,
            "untimedFrameBoundaryMisses": 0,
            "ageBands": control_bands,
        },
        "submissionValidation": {"activeFramesRejected": 0, "activeFramesWith512Submitted": 1_000},
        "threadAllocationCounter": "ThreadMXBean exact per-thread deltas",
        "backend": {"actualFluidExecution": "CPU_FALLBACK"},
        "cpuFallbackBackendClass": {
            "className": "dev.archetype.vfx.core.compute.CpuFallbackComputeBackend",
            "expectedClassFileSha256": "d" * 64,
            "loadedResourceSha256": "d" * 64,
            "resourceUrl": "file:/selected-core/dev/archetype/vfx/core/compute/CpuFallbackComputeBackend.class",
            "codeSourceUrl": "file:/selected-core/",
            "verified": True,
        },
        "environment": {
            "glRenderer": "Test GPU",
            "javaVersion": "21",
            "vsync": False,
            "framerateLimit": 260,
        },
        "path": {
            "rowSchema": ["effectAge", "ageBandIndex", "performanceSample", "eyeX", "eyeY", "eyeZ", "yaw", "pitch"],
            "rows": rows,
        },
    }


class FluidDropPerformanceProbeTest(unittest.TestCase):
    def test_authored_asset_and_independent_client_report_pass(self) -> None:
        asset = probe.verify_asset(ROOT)
        self.assertEqual(asset["asset"]["id"], "vdfrunrender:audit/fluid_drop")
        (ROOT / ".tmp").mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            report_path = Path(directory) / "result.json"
            report_path.write_text(json.dumps(valid_result()), encoding="utf-8")
            verified = probe.verify_result(report_path, expected_session="session-01", check_images=False)
            self.assertTrue(verified["success"])

    def test_rejects_missing_gpu_samples_and_silent_sample_loss(self) -> None:
        for mutate in (
            lambda data: data["active"]["ageBands"][probe.BANDS[0]]["afterLevelCallbackGpu"].update(samples=0),
            lambda data: data["active"]["ageBands"][probe.BANDS[0]]["runtimeLocalTick"].update(droppedSamples=1),
            lambda data: data["active"]["ageBands"][probe.BANDS[0]]["renderOnlyFrameIntervals"].update(samples=309),
        ):
            data = valid_result()
            mutate(data)
            with self.subTest(data=data["active"]["ageBands"][probe.BANDS[0]]):
                self.assert_invalid(data)

    def test_rejects_unverified_backend_quality_or_particle_submission(self) -> None:
        for mutate in (
            lambda data: data["backend"].update(actualFluidExecution="UNKNOWN_NOT_VERIFIED"),
            lambda data: data["cpuFallbackBackendClass"].update(loadedResourceSha256="e" * 64),
            lambda data: data["measurement"].update(qualityForcedFull=False),
            lambda data: data["active"]["ageBands"][probe.BANDS[1]]["liveParticleCount"].update(max=511),
        ):
            data = valid_result()
            mutate(data)
            self.assert_invalid(data)

    def test_rejects_attached_camera_or_player_motion_in_world_probe(self) -> None:
        for field, value in (("detached", False), ("addedToLevel", True),
                             ("playerMovedByCamera", True), ("safePlayerAnchor", False),
                             ("restoredOnCleanup", False)):
            data = valid_result()
            data["measurement"]["cameraIsolation"][field] = value
            with self.subTest(field=field):
                self.assert_invalid(data)

    def test_unmeasured_first_replay_boundary_does_not_invalidate_timed_samples(self) -> None:
        data = valid_result()
        data["stoppedControl"]["untimedFrameBoundaryMisses"] = 1
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            report_path = Path(directory) / "result.json"
            report_path.write_text(json.dumps(data), encoding="utf-8")
            self.assertTrue(probe.verify_result(report_path, check_images=False)["success"])

        data["stoppedControl"]["invalidFrames"] = 1
        self.assert_invalid(data)

    def test_control_replay_requires_effect_age_clock_and_complete_camera_age_interval(self) -> None:
        for mutate in (
            lambda data: data["measurement"].update(controlReplayClock="frame-index"),
            lambda data: data["measurement"].pop("controlReplayAgeIntervalSeconds"),
            lambda data: data["measurement"].update(controlReplayCameraPathAgeIntervalSeconds=[2.0, 8.0]),
        ):
            data = valid_result()
            mutate(data)
            self.assert_invalid(data)

    def test_baseline_records_real_timing_failure_without_claiming_pass(self) -> None:
        data = valid_result()
        data.update(success=False, status="BASELINE_RECORDED", variant="baseline", performanceStatus="FAIL")
        metric = data["active"]["ageBands"][probe.BANDS[0]]["runtimeLocalTick"]
        metric.update(p95Ms=33.0)
        data["performanceFailures"] = [f"{probe.BANDS[0]} active runtime LOCAL_TICK p95 exceeds 6 ms"]
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            report_path = Path(directory) / "result.json"
            report_path.write_text(json.dumps(data), encoding="utf-8")
            verified = probe.verify_result(report_path, expected_session="session-01", variant="baseline", check_images=False)
            self.assertEqual(verified["status"], "BASELINE_RECORDED")
            with self.assertRaises(probe.InvalidRun):
                probe.verify_result(report_path, variant="candidate", check_images=False)

    def test_baseline_gate_failures_must_match_sorted_reported_percentiles(self) -> None:
        data = valid_result()
        data.update(success=False, status="BASELINE_RECORDED", variant="baseline", performanceStatus="FAIL")
        data["active"]["ageBands"][probe.BANDS[0]]["afterLevelCallbackCpu"].update(p95Ms=1.2)
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            report_path = Path(directory) / "result.json"
            report_path.write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaisesRegex(probe.InvalidRun, "performanceFailures do not match"):
                probe.verify_result(report_path, variant="baseline", check_images=False)

    def test_candidate_timing_failure_can_be_recorded_for_full_three_session_summary(self) -> None:
        data = valid_result()
        data.update(success=False, status="FAIL", performanceStatus="FAIL")
        data["active"]["ageBands"][probe.BANDS[0]]["runtimeLocalTick"].update(p95Ms=7.0)
        data["performanceFailures"] = [f"{probe.BANDS[0]} active runtime LOCAL_TICK p95 exceeds 6 ms"]
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            report_path = Path(directory) / "result.json"
            report_path.write_text(json.dumps(data), encoding="utf-8")
            probe.verify_result(report_path, variant="candidate", check_images=False, allow_candidate_failure=True)
            with self.assertRaises(probe.InvalidRun):
                probe.verify_result(report_path, variant="candidate", check_images=False)
        summary = probe.aggregate([data, data, data], "candidate", "asset-hash", None)
        self.assertEqual(summary["status"], "FAIL")
        self.assertFalse(summary["success"])

    def test_single_smoke_aggregate_is_explicitly_not_verified(self) -> None:
        summary = probe.aggregate([valid_result()], "candidate", "asset-hash", None)
        self.assertEqual(summary["status"], "NOT_VERIFIED")
        self.assertEqual(summary["independentSessions"], 1)

    def assert_invalid(self, data: dict) -> None:
        temp_root = ROOT / ".tmp"
        temp_root.mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(dir=temp_root) as directory:
            report_path = Path(directory) / "result.json"
            report_path.write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaises(probe.InvalidRun):
                probe.verify_result(report_path, check_images=False)

    def test_baseline_core_substitutes_embedded_core_once(self) -> None:
        temp_root = ROOT / ".tmp"
        temp_root.mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(dir=temp_root) as directory:
            base = Path(directory)
            selected_core = base / "baseline-core-classes"
            selected_core.mkdir()
            argfile = probe.build_classpath_argfile(core_classes=selected_core, output=base / "classpath.args")
            argfile_text = argfile.read_text(encoding="utf-8")
            embedded = (ROOT / "runtime/build/generated/coreClasses").resolve()
            self.assertIn(str(selected_core.resolve()).replace("\\", "\\\\"), argfile_text)
            self.assertNotIn(str(embedded).replace("\\", "\\\\"), argfile_text)
            folders = probe.build_mod_folders(selected_core).split(";")
            self.assertEqual(sum(str(selected_core.resolve()) in row for row in folders), 1)
            self.assertFalse(any(str(embedded) in row for row in folders))

    def test_core_backend_class_hash_comes_from_selected_core_file(self) -> None:
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            core = Path(directory)
            class_file = core / probe.CPU_BACKEND_CLASS_REL
            class_file.parent.mkdir(parents=True)
            class_file.write_bytes(b"selected-core-bytecode")
            self.assertEqual(probe.hash_core_class_file(core), probe.hashlib.sha256(b"selected-core-bytecode").hexdigest())

    def test_session_launcher_copies_only_a_prepared_world_with_level_dat(self) -> None:
        temp_root = ROOT / ".tmp"
        temp_root.mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(dir=temp_root) as directory:
            base = Path(directory)
            template = base / "template-world"
            template.mkdir()
            (template / "level.dat").write_bytes(b"prepared-level-data")
            (template / "session.lock").write_text("stale lock", encoding="utf-8")
            game_dir = base / "session-game"
            identity = probe.prepare_probe_world(template, game_dir)
            copied = game_dir / "saves/probe-world"
            self.assertTrue((copied / "level.dat").is_file())
            self.assertFalse((copied / "session.lock").exists())
            self.assertEqual(identity["levelDatSha256"], probe._sha256(template / "level.dat"))
            with self.assertRaises(probe.InvalidRun):
                probe.prepare_probe_world(template, game_dir)

    def test_session_launcher_rejects_missing_world_instead_of_creating_it(self) -> None:
        temp_root = ROOT / ".tmp"
        temp_root.mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(dir=temp_root) as directory:
            base = Path(directory)
            empty_world = base / "empty-world"
            empty_world.mkdir()
            with self.assertRaises(probe.InvalidRun):
                probe.prepare_probe_world(empty_world, base / "game")
            self.assertFalse((base / "game/saves/probe-world").exists())

    def test_session_launcher_copies_only_prepared_unattended_client_options(self) -> None:
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            base = Path(directory)
            source = ROOT / "run-world-probe/options.txt"
            target = base / "game"
            settings = probe.prepare_probe_client_settings(source, target)
            copied = target / "options.txt"
            self.assertTrue(copied.is_file())
            self.assertEqual(settings["onboardAccessibility"], "false")
            self.assertEqual(settings["tutorialStep"], "none")
            self.assertEqual(settings["enableVsync"], "false")
            self.assertEqual(settings["maxFps"], 260)
            self.assertEqual(settings["optionsSha256"], probe._sha256(copied))

            bad_source = base / "bad-options.txt"
            bad_source.write_text(source.read_text(encoding="utf-8").replace("onboardAccessibility:false", "onboardAccessibility:true"), encoding="utf-8")
            with self.assertRaisesRegex(probe.InvalidRun, "unattended probe settings"):
                probe.prepare_probe_client_settings(bad_source, base / "bad-game")
            self.assertFalse((base / "bad-game/options.txt").exists())

    def test_smoke_exports_one_full_age_based_camera_lifecycle_with_provenance(self) -> None:
        source_result = valid_result()
        rows = []
        for index in range(186):
            age = 0.25 + index * (9.25 / 185)
            band = 0 if age < 2 else 1 if age < 6 else 2
            rows.append([age, band, True, 10 + age, 65 + age * 0.2, -3 + age, 170 - age, 5 + age * 0.1])
        # Add a second partial lifecycle to ensure export selects an age-complete run.
        rows.extend([[0.3, 0, True, 100, 65, 0, 0, 0], [0.35, 0, True, 101, 65, 0, 0, 0]])
        source_result["path"] = {"rowSchema": probe.REPORT_PATH_SCHEMA, "rows": rows}
        world = {
            "levelDatSha256": "a" * 64,
            "dimension": "minecraft:overworld",
            "sharedSpawn": [4, 70, -8],
            "floorY": 70,
            "placementHeightAboveFloor": probe.FIXTURE_HEIGHT_ABOVE_FLOOR,
            "placementOrigin": [4.5, 670.0, -7.5],
            "fixtureEnvironment": dict(probe.FIXTURE_ENVIRONMENT),
        }
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            output = Path(directory) / "camera-reference.json"
            reference = probe.export_camera_reference(
                source_result, output=output, asset_sha256="b" * 64,
                core_class_sha256="c" * 64, source_core="test-core-classes",
                world=world, session="session-01")
            self.assertEqual(reference["source"]["sourceClassSha256"], "c" * 64)
            self.assertEqual(reference["world"]["placementOrigin"], world["placementOrigin"])
            self.assertEqual(reference["trajectory"]["rows"][0][0], 0)
            self.assertEqual(reference["trajectory"]["rowSchema"], probe.REFERENCE_ROW_SCHEMA)
            self.assertEqual(len(reference["trajectory"]["rows"]), 186)
            loaded = probe.validate_camera_reference(output, expected_asset_sha256="b" * 64,
                                                    expected_world_level_sha256="a" * 64)
            probe.verify_reference_matches_preflight(loaded, world)

    def test_runtime_preflight_requires_fixed_floor_relative_fluid_placement(self) -> None:
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            preflight = Path(directory) / "preflight.json"
            document = {
                "worldDimension": "minecraft:overworld",
                "worldSpawn": [4, 70, -8],
                "floorY": 70,
                "placementHeightAboveFloor": probe.FIXTURE_HEIGHT_ABOVE_FLOOR,
                "placementOrigin": [4.5, 670.0, -7.5],
                "fixtureEnvironment": dict(probe.FIXTURE_ENVIRONMENT),
            }
            preflight.write_text(json.dumps(document), encoding="utf-8")
            parsed = probe._preflight_world(preflight, "a" * 64)
            self.assertEqual(parsed["placementHeightAboveFloor"], probe.FIXTURE_HEIGHT_ABOVE_FLOOR)
            self.assertEqual(parsed["placementOrigin"], [4.5, 670.0, -7.5])
            self.assertEqual(parsed["fixtureEnvironment"], probe.FIXTURE_ENVIRONMENT)

            document["placementOrigin"] = [4.5, 72.5, -7.5]
            preflight.write_text(json.dumps(document), encoding="utf-8")
            with self.assertRaisesRegex(probe.InvalidRun, "floor-relative placement"):
                probe._preflight_world(preflight, "a" * 64)

            document["placementOrigin"] = [4.5, 670.0, -7.5]
            document["fixtureEnvironment"] = {**probe.FIXTURE_ENVIRONMENT, "daylightCycle": True}
            preflight.write_text(json.dumps(document), encoding="utf-8")
            with self.assertRaisesRegex(probe.InvalidRun, "daylightCycle"):
                probe._preflight_world(preflight, "a" * 64)

    def test_client_result_must_report_fixed_day_and_clear_weather(self) -> None:
        for field, value in (("dayTime", 6_001), ("weatherCycle", True), ("raining", True),
                             ("thundering", True), ("daylightCycle", True)):
            data = valid_result()
            data["measurement"]["fixtureEnvironment"][field] = value
            with self.subTest(field=field):
                self.assert_invalid(data)

    def test_camera_reference_rejects_asset_world_and_source_hash_mismatch(self) -> None:
        document = self.synthetic_reference()
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            path = Path(directory) / "reference.json"
            for mutate, expected_asset, expected_world in (
                (lambda data: data.update(assetSha256="d" * 64), "b" * 64, "a" * 64),
                (lambda data: data["world"].update(levelDatSha256="d" * 64), "b" * 64, "a" * 64),
                (lambda data: data["source"].update(sourceClassSha256="not-a-hash"), "b" * 64, "a" * 64),
            ):
                changed = json.loads(json.dumps(document))
                mutate(changed)
                path.write_text(json.dumps(changed), encoding="utf-8")
                with self.subTest(changed=changed["source"]):
                    with self.assertRaises(probe.InvalidRun):
                        probe.validate_camera_reference(path, expected_asset_sha256=expected_asset,
                                                        expected_world_level_sha256=expected_world)

    def test_camera_reference_must_match_selected_baseline_core_tree(self) -> None:
        document = self.synthetic_reference()
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            path = Path(directory) / "reference.json"
            path.write_text(json.dumps(document), encoding="utf-8")
            probe.validate_camera_reference(path, expected_asset_sha256="b" * 64,
                                            expected_world_level_sha256="a" * 64,
                                            expected_source_class_sha256="c" * 64)
            with self.assertRaisesRegex(probe.InvalidRun, "baseline Core directory"):
                probe.validate_camera_reference(path, expected_asset_sha256="b" * 64,
                                                expected_world_level_sha256="a" * 64,
                                                expected_source_class_sha256="d" * 64)

    def test_camera_reference_rejects_missing_age_coverage_unbounded_json_and_origin_mismatch(self) -> None:
        document = self.synthetic_reference()
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            path = Path(directory) / "reference.json"
            changed = json.loads(json.dumps(document))
            changed["trajectory"]["rows"] = [row for row in changed["trajectory"]["rows"] if not 4.0 <= row[1] <= 6.0]
            changed["trajectory"]["ageRangeSeconds"] = [changed["trajectory"]["rows"][0][1], changed["trajectory"]["rows"][-1][1]]
            path.write_text(json.dumps(changed), encoding="utf-8")
            with self.assertRaisesRegex(probe.InvalidRun, "gap|coverage"):
                probe.validate_camera_reference(path, expected_asset_sha256="b" * 64,
                                                expected_world_level_sha256="a" * 64)

            path.write_bytes(b" " * (probe.REFERENCE_MAX_BYTES + 1))
            with self.assertRaisesRegex(probe.InvalidRun, "safety limit"):
                probe.validate_camera_reference(path, expected_asset_sha256="b" * 64,
                                                expected_world_level_sha256="a" * 64)

        for changed_world, message in (
            ({**document["world"], "placementOrigin": [4.5, 670.6, -7.5]}, "placement origin"),
            ({**document["world"], "sharedSpawn": [5, 70, -8]}, "shared spawn"),
            ({**document["world"], "dimension": "minecraft:the_nether"}, "dimension"),
            ({**document["world"], "placementHeightAboveFloor": 2}, "height"),
            ({**document["world"], "fixtureEnvironment": {**probe.FIXTURE_ENVIRONMENT, "raining": True}}, "fixture environment"),
        ):
            with self.subTest(message=message):
                with self.assertRaisesRegex(probe.InvalidRun, message):
                    probe.verify_reference_matches_preflight(document, changed_world)

    def test_sample_reader_rejects_counts_above_reported_bounded_capacity(self) -> None:
        sample = valid_sample(5)
        sample["capacity"] = 4
        with self.assertRaisesRegex(probe.InvalidRun, "bounded sample storage"):
            probe._read_sample(sample, "test sample", 1)

    def test_camera_reference_export_rejects_incomplete_lifecycle(self) -> None:
        source_result = valid_result()
        source_result["path"] = {
            "rowSchema": probe.REPORT_PATH_SCHEMA,
            "rows": [[0.25 + index * 0.01, 0, True, 1.0, 65.0, 3.0, 90.0, 15.0] for index in range(40)],
        }
        with tempfile.TemporaryDirectory(dir=ROOT / ".tmp") as directory:
            with self.assertRaisesRegex(probe.InvalidRun, "no complete lifecycle"):
                probe.export_camera_reference(
                    source_result, output=Path(directory) / "reference.json", asset_sha256="b" * 64,
                    core_class_sha256="c" * 64, source_core="test", world={
                        "levelDatSha256": "a" * 64, "dimension": "minecraft:overworld",
                        "sharedSpawn": [0, 64, 0], "floorY": 64,
                        "placementHeightAboveFloor": probe.FIXTURE_HEIGHT_ABOVE_FLOOR,
                        "placementOrigin": [0.5, 664.0, 0.5],
                        "fixtureEnvironment": dict(probe.FIXTURE_ENVIRONMENT),
                    }, session="session-01")

    @staticmethod
    def synthetic_reference() -> dict:
        rows = []
        for index in range(100):
            age = 0.25 + index * (9.25 / 99)
            rows.append([0, age, 1 + age, 65.0, 3 - age, 90.0 - age, 15.0 + age])
        return {
            "schemaVersion": 1,
            "source": {"variant": "candidate", "session": "session-01", "sourceClassSha256": "c" * 64,
                       "sourceCore": "test", "assetSha256": "b" * 64, "resultSha256": "e" * 64},
            "assetSha256": "b" * 64,
            "world": {"levelDatSha256": "a" * 64, "dimension": "minecraft:overworld",
                      "sharedSpawn": [4, 70, -8], "floorY": 70,
                      "placementHeightAboveFloor": probe.FIXTURE_HEIGHT_ABOVE_FLOOR,
                      "placementOrigin": [4.5, 670.0, -7.5],
                      "fixtureEnvironment": dict(probe.FIXTURE_ENVIRONMENT)},
            "trajectory": {"rowSchema": probe.REFERENCE_ROW_SCHEMA, "rows": rows,
                           "ageRangeSeconds": [rows[0][1], rows[-1][1]]},
            "interpolation": "linear-by-effect-age; shortest-angle interpolation for yaw",
        }


if __name__ == "__main__":
    unittest.main()
