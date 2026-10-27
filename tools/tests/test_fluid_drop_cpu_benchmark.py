import importlib.util
import json
import math
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).resolve().parents[1] / "run-fluid-drop-cpu-benchmark.py"
REPO_ROOT = SCRIPT.parents[1]
SPEC = importlib.util.spec_from_file_location("fluid_drop_cpu_benchmark", SCRIPT)
BENCH = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(BENCH)


def make_report(run_index: int, mode: str = "baseline", p50_ms: float = 8.0, p95_ms: float = 9.0):
    samples = []
    bands = {name: [] for name in BENCH.BANDS}
    for lifecycle in range(3):
        for tick in range(1, 201):
            age_seconds = round(tick * BENCH.EXPECTED_TICK_SECONDS, 8)
            band_name = BENCH._age_band(age_seconds)
            row = {
                "lifecycle": lifecycle,
                "tick": tick - 1,
                "ageSeconds": age_seconds,
                "ageBand": band_name,
                "liveParticles": 0 if age_seconds >= 10.0 else 512,
                "advanceNanos": int(p50_ms * 1_000_000),
                "snapshotNanos": 100_000,
                "advanceAllocatedBytes": 0,
                "snapshotAllocatedBytes": 0,
            }
            samples.append(row)
            if band_name != "outside":
                bands[band_name].append(row)
    for rows in bands.values():
        p95_index = math.ceil(0.95 * len(rows)) - 1
        for row in rows[p95_index:]:
            row["advanceNanos"] = int(p95_ms * 1_000_000)
    summaries = {}
    for name, rows in bands.items():
        advances = [row["advanceNanos"] for row in rows]
        snapshots = [row["snapshotNanos"] for row in rows]
        summaries[name] = {
            "sampleCount": len(rows),
            "advance": {
                "p50Ms": BENCH._percentile(advances, 0.50) / 1_000_000.0,
                "p95Ms": BENCH._percentile(advances, 0.95) / 1_000_000.0,
                "maxMs": max(advances) / 1_000_000.0,
                "minMs": min(advances) / 1_000_000.0,
            },
            "snapshot": {
                "p50Ms": BENCH._percentile(snapshots, 0.50) / 1_000_000.0,
                "p95Ms": BENCH._percentile(snapshots, 0.95) / 1_000_000.0,
                "maxMs": max(snapshots) / 1_000_000.0,
                "minMs": min(snapshots) / 1_000_000.0,
            },
            "advanceExactZeroAllocation": True,
            "snapshotExactZeroAllocation": True,
        }
    budget_status = "PASS" if p95_ms <= BENCH.PERFORMANCE_BUDGET_MS else "FAIL"
    return {
        "formatVersion": 1,
        "suite": BENCH.SUITE_NAME,
        "mode": mode,
        "runIndex": run_index,
        "runId": f"{mode}-{run_index}",
        "valid": True,
        "measuredTicks": BENCH.EXPECTED_MEASURED_TICKS,
        "measuredActiveTicks": 597,
        "warmupTicks": BENCH.EXPECTED_WARMUP_TICKS,
        "minimumLiveParticles": 0,
        "maximumLiveParticles": 512,
        "authoredSeed": 1024,
        "authoredBurstCount": 512,
        "authoredCapacity": 512,
        "authoredParticleLifetimeSeconds": BENCH.EXPECTED_LIFETIME_SECONDS,
        "instanceRandomSeed": BENCH.EXPECTED_INSTANCE_RANDOM_SEED,
        "tickSeconds": BENCH.EXPECTED_TICK_SECONDS,
        "assetSha256": "a" * 64,
        "assetTextSha256": "a" * 64,
        "coreClassTreeSha256": "c" * 64,
        "coreProductionSourceTreeSha256": "d" * 64,
        "benchmarkSourceSha256": "e" * 64,
        "coreClassOrigin": "file:///baseline/core-classes/",
        "cpuBackendClassOrigin": "file:///baseline/core-classes/",
        "environment": {
            "javaVersion": "21.0.12",
            "javaVendor": "Oracle Corporation",
            "jvmName": "Java HotSpot(TM) 64-Bit Server VM",
            "jvmArguments": "-Xms512m -Xmx4g -DfluidDropMode=" + mode,
            "osName": "Windows 11",
            "osVersion": "10.0",
            "osArch": "amd64",
            "availableProcessors": 16,
            "cpuModel": "Intel64 Family 6 Model 141 Stepping 1, GenuineIntel",
            "powerMode": "Balanced",
        },
        "memory": {"maxHeapBytes": 4_238_344_192},
        "allocationMeasurement": {
            "supported": True,
            "measurement": "com.sun.management.ThreadMXBean.getThreadAllocatedBytes",
            "enabledAfterWarmup": True,
            "advanceAndSnapshotMeasuredSeparately": True,
        },
        "workload": BENCH.EXPECTED_WORKLOAD.copy(),
        "diagnosticPass": {
            "separateUntimedDiagnosticPass": True,
            "backend": "CPU reference (diagnostic wrapper)",
            "fluidDispatchCalls": 200,
            "totalSubsteps": 2080,
            "minSubstepsPerDispatch": 10,
            "maxSubstepsPerDispatch": 11,
            "minParticleCountPerDispatch": 512,
            "maxParticleCountPerDispatch": 512,
            "paritySamples": [
                {"ageSeconds": age, "liveParticles": 512, "particleStateSha256": str(index) * 64}
                for index, age in enumerate((0.5, 2.0, 6.0, 9.0, 9.5), start=1)
            ],
        },
        "ageBands": summaries,
        "samples": samples,
        "runBudgetStatus": budget_status,
        "paritySamples": [
            {"ageSeconds": age, "liveParticles": 512, "particleStateSha256": str(index) * 64}
            for index, age in enumerate((0.5, 2.0, 6.0, 9.0, 9.5), start=1)
        ],
    }


class FluidDropPerformanceProbeTests(unittest.TestCase):
    def validate_fixture(self, report, mode="baseline"):
        with tempfile.TemporaryDirectory(dir=REPO_ROOT / ".tmp") as folder:
            path = Path(folder) / "run.json"
            path.write_text(json.dumps(report, allow_nan=True), encoding="utf-8")
            return BENCH.validate_run(path, mode, report["runIndex"], BENCH.MIN_BAND_SAMPLES)

    def test_valid_baseline_can_record_expected_budget_failure(self):
        reports = [make_report(index) for index in range(1, 4)]
        aggregate = BENCH.aggregate_reports(reports, "baseline", BENCH.MIN_BAND_SAMPLES)
        self.assertEqual("FAIL", aggregate["performanceBudgetStatus"])
        self.assertTrue(aggregate["valid"])

    def test_report_requires_eight_hundred_warmup_ticks(self):
        report = make_report(1)
        report["warmupTicks"] = 400
        with self.assertRaisesRegex(BENCH.InvalidRun, "exactly 800 warmup ticks"):
            self.validate_fixture(report)

    def test_report_requires_every_diagnostic_state_hash(self):
        report = make_report(1)
        report["diagnosticPass"]["paritySamples"].pop()
        with self.assertRaisesRegex(BENCH.InvalidRun, "Missing selected-age state hashes in diagnostic"):
            self.validate_fixture(report)

    def test_report_rejects_disagreeing_state_hash_copies(self):
        report = make_report(1)
        report["diagnosticPass"]["paritySamples"][2]["particleStateSha256"] = "f" * 64
        with self.assertRaisesRegex(BENCH.InvalidRun, "state hashes disagree"):
            self.validate_fixture(report)

    def test_missing_age_band_samples_invalidates_report(self):
        report = make_report(1)
        for row in report["samples"]:
            if row["ageBand"] == BENCH.BANDS[0]:
                row["ageSeconds"] = 0.1
                row["ageBand"] = "outside"
        with self.assertRaisesRegex(BENCH.InvalidRun, "needs 100"):
            self.validate_fixture(report)

    def test_reduced_particle_count_invalidates_age_band(self):
        report = make_report(1)
        row = next(sample for sample in report["samples"] if sample["ageBand"] == BENCH.BANDS[0])
        row["liveParticles"] = 511
        with self.assertRaisesRegex(BENCH.InvalidRun, "reduced particle count"):
            self.validate_fixture(report)

    def test_candidate_comparison_checks_hashes_and_four_x_median(self):
        baseline = BENCH.aggregate_reports([make_report(i) for i in range(1, 4)], "baseline", BENCH.MIN_BAND_SAMPLES)
        candidate_reports = [make_report(i, "candidate", p50_ms=1.0, p95_ms=1.2) for i in range(1, 4)]
        for report in candidate_reports:
            report["runBudgetStatus"] = "PASS"
        candidate = BENCH.aggregate_reports(candidate_reports, "candidate", BENCH.MIN_BAND_SAMPLES)
        with tempfile.TemporaryDirectory(dir=REPO_ROOT / ".tmp") as folder:
            baseline_path = Path(folder) / "baseline.json"
            baseline_path.write_text(json.dumps(baseline), encoding="utf-8")
            BENCH.compare_candidate_to_baseline(candidate, baseline_path)
        self.assertEqual("PASS", candidate["relativeMedian4xStatus"])
        self.assertEqual("PASS", candidate["baselineParticleStateParity"])
        self.assertEqual("PASS", candidate["overallGateStatus"])

    def test_windows_cmd_zero_exit_cannot_hide_gradle_build_failure(self):
        with self.assertRaises(BENCH.InvalidRun):
            BENCH._validate_gradle_result(0, "BUILD FAILED in 2s\n", "baseline", make_report(1))

    def test_candidate_budget_failure_is_the_only_allowed_gradle_failure(self):
        report = make_report(1, "candidate", p50_ms=8.0, p95_ms=9.0)
        BENCH._validate_gradle_result(
            0,
            "BUILD FAILED in 2s\nExecution failed for task ':core:fluidDropBenchmark'.\n"
            "Process 'command' finished with non-zero exit value 1\n",
            "candidate",
            report,
        )

    def test_candidate_asset_mismatch_rejects_comparison(self):
        baseline = BENCH.aggregate_reports([make_report(i) for i in range(1, 4)], "baseline", BENCH.MIN_BAND_SAMPLES)
        candidate_reports = [make_report(i, "candidate", p50_ms=1.0, p95_ms=1.2) for i in range(1, 4)]
        for report in candidate_reports:
            report["runBudgetStatus"] = "PASS"
            report["assetSha256"] = report["assetTextSha256"] = "f" * 64
        candidate = BENCH.aggregate_reports(candidate_reports, "candidate", BENCH.MIN_BAND_SAMPLES)
        with tempfile.TemporaryDirectory(dir=REPO_ROOT / ".tmp") as folder:
            baseline_path = Path(folder) / "baseline.json"
            baseline_path.write_text(json.dumps(baseline), encoding="utf-8")
            with self.assertRaisesRegex(BENCH.InvalidRun, "assetSha256"):
                BENCH.compare_candidate_to_baseline(candidate, baseline_path)

    def test_candidate_jdk_mismatch_rejects_comparison(self):
        baseline = BENCH.aggregate_reports([make_report(i) for i in range(1, 4)], "baseline", BENCH.MIN_BAND_SAMPLES)
        candidate_reports = [make_report(i, "candidate", p50_ms=1.0, p95_ms=1.2) for i in range(1, 4)]
        for report in candidate_reports:
            report["runBudgetStatus"] = "PASS"
            report["environment"]["javaVersion"] = "22.0.1"
        candidate = BENCH.aggregate_reports(candidate_reports, "candidate", BENCH.MIN_BAND_SAMPLES)
        with tempfile.TemporaryDirectory(dir=REPO_ROOT / ".tmp") as folder:
            baseline_path = Path(folder) / "baseline.json"
            baseline_path.write_text(json.dumps(baseline), encoding="utf-8")
            with self.assertRaisesRegex(BENCH.InvalidRun, "javaVersion"):
                BENCH.compare_candidate_to_baseline(candidate, baseline_path)

    def test_nan_sample_invalidates_report(self):
        report = make_report(1)
        report["samples"][100]["advanceNanos"] = float("nan")
        with self.assertRaises(BENCH.InvalidRun):
            self.validate_fixture(report)

    def test_age_band_label_must_match_sample_age(self):
        report = make_report(1)
        report["samples"][100]["ageBand"] = BENCH.BANDS[0]
        with self.assertRaisesRegex(BENCH.InvalidRun, "Age-band label"):
            self.validate_fixture(report)

    def test_authored_particle_count_must_remain_fixed(self):
        report = make_report(1)
        report["authoredBurstCount"] = 511
        with self.assertRaisesRegex(BENCH.InvalidRun, "authoredBurstCount"):
            self.validate_fixture(report)

    def test_report_cannot_claim_pass_when_raw_samples_exceed_budget(self):
        report = make_report(1, "candidate", p50_ms=6.0, p95_ms=6.0)
        report["runBudgetStatus"] = "PASS"
        with self.assertRaisesRegex(BENCH.InvalidRun, "status disagrees"):
            self.validate_fixture(report, "candidate")


if __name__ == "__main__":
    unittest.main()
