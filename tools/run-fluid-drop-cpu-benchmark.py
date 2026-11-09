#!/usr/bin/env python3
"""Run and aggregate three independent whole-playback fluid_drop JVM samples."""

from __future__ import annotations

import argparse
import json
import math
import os
import re
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any


BANDS = ("early_0.25_2.0", "middle_2.0_6.0", "late_6.0_9.5")
MIN_BAND_SAMPLES = 100
MIN_TICKS_PER_PROCESS = 500
PERFORMANCE_BUDGET_MS = 5.0
SUITE_NAME = "fluid_drop_core_whole_playback"
EXPECTED_MEASURED_TICKS = 600
EXPECTED_WARMUP_TICKS = 800
EXPECTED_TICK_SECONDS = 0.05
EXPECTED_AGE_RANGES = ((0.25, 2.0), (2.0, 6.0), (6.0, 9.5))
EXPECTED_WORKLOAD = {
    "simulationBackend": "CPU",
    "smoothingRadius": 0.35,
    "particleMass": 0.02,
    "restDensity": 1000.0,
    "stiffness": 4.0,
    "viscosity": 0.1,
    "maxStepSeconds": 0.005,
    "solver": "WCSPH",
    "iterations": 2,
    "profilerEnabled": False,
    "jfrEnabled": False,
    "renderingIncluded": False,
}
EXPECTED_LIFETIME_SECONDS = 10.0
EXPECTED_INSTANCE_RANDOM_SEED = 0


class InvalidRun(RuntimeError):
    pass


def _is_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _is_finite_number(value: Any) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value)


def _age_band(age_seconds: float) -> str:
    for index, (low, high) in enumerate(EXPECTED_AGE_RANGES):
        last = index == len(EXPECTED_AGE_RANGES) - 1
        if age_seconds >= low - 1e-9 and (age_seconds <= high + 1e-9 if last else age_seconds < high - 1e-9):
            return BANDS[index]
    return "outside"


def _require_sha256(value: Any, field: str, path: Path) -> None:
    if not isinstance(value, str) or re.fullmatch(r"[0-9a-fA-F]{64}", value) is None:
        raise InvalidRun(f"Missing or invalid {field} in {path}")


def _percentile(values: list[float], fraction: float) -> float:
    if not values:
        raise InvalidRun("Cannot summarize an empty sample set")
    ordered = sorted(values)
    index = max(0, math.ceil(fraction * len(ordered)) - 1)
    return ordered[index]


def validate_run(path: Path, expected_mode: str, expected_index: int, minimum_band_samples: int) -> dict[str, Any]:
    if not path.is_file():
        raise InvalidRun(f"Benchmark process did not produce its report: {path}")
    try:
        report = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise InvalidRun(f"Could not read benchmark report {path}: {exc}") from exc

    if report.get("formatVersion") != 1 or report.get("suite") != SUITE_NAME:
        raise InvalidRun(f"Unexpected or missing benchmark report format in {path}")
    if report.get("valid") is not True:
        raise InvalidRun(f"Benchmark report is explicitly invalid: {path}")
    if report.get("mode") != expected_mode or report.get("runIndex") != expected_index:
        raise InvalidRun(f"Run identity mismatch in {path}")
    if report.get("measuredTicks") != EXPECTED_MEASURED_TICKS:
        raise InvalidRun(f"Expected exactly {EXPECTED_MEASURED_TICKS} measured ticks in {path}")
    if report.get("warmupTicks") != EXPECTED_WARMUP_TICKS:
        raise InvalidRun(f"Expected exactly {EXPECTED_WARMUP_TICKS} warmup ticks in {path}")
    if not _is_int(report.get("measuredActiveTicks")) or report["measuredActiveTicks"] < MIN_TICKS_PER_PROCESS:
        raise InvalidRun(f"Fewer than {MIN_TICKS_PER_PROCESS} measured ticks contained live particles in {path}")
    fixed_inputs = {
        "authoredSeed": 1024,
        "authoredBurstCount": 512,
        "authoredCapacity": 512,
        "authoredParticleLifetimeSeconds": EXPECTED_LIFETIME_SECONDS,
        "instanceRandomSeed": EXPECTED_INSTANCE_RANDOM_SEED,
        "tickSeconds": EXPECTED_TICK_SECONDS,
    }
    for field, expected in fixed_inputs.items():
        if report.get(field) != expected:
            raise InvalidRun(f"The fixed workload input {field} changed in {path}")
    for field in ("assetSha256", "assetTextSha256", "coreClassTreeSha256", "coreProductionSourceTreeSha256", "benchmarkSourceSha256"):
        _require_sha256(report.get(field), field, path)
    if report["assetSha256"].lower() != report["assetTextSha256"].lower():
        raise InvalidRun(f"Asset byte and text hashes disagree in {path}")
    if report.get("workload") != EXPECTED_WORKLOAD:
        raise InvalidRun(f"CPU workload, solver settings, or profiler flags changed in {path}")
    if not _is_finite_number(report.get("tickSeconds")):
        raise InvalidRun(f"Invalid tick duration in {path}")
    environment = report.get("environment")
    if (not isinstance(environment, dict)
            or any(not isinstance(environment.get(field), str) or not environment[field].strip()
                   for field in ("javaVersion", "javaVendor", "jvmName", "jvmArguments", "osName", "osVersion", "osArch", "cpuModel", "powerMode"))
            or not _is_int(environment.get("availableProcessors"))
            or environment["availableProcessors"] <= 0):
        raise InvalidRun(f"Missing JVM or OS identity in {path}")
    memory = report.get("memory")
    if not isinstance(memory, dict) or not _is_int(memory.get("maxHeapBytes")) or memory["maxHeapBytes"] <= 0:
        raise InvalidRun(f"Missing or invalid maximum heap size in {path}")
    allocation = report.get("allocationMeasurement")
    if (not isinstance(allocation, dict) or allocation.get("supported") is not True
            or allocation.get("enabledAfterWarmup") is not True
            or allocation.get("advanceAndSnapshotMeasuredSeparately") is not True
            or allocation.get("measurement") != "com.sun.management.ThreadMXBean.getThreadAllocatedBytes"):
        raise InvalidRun(f"Missing exact post-warmup allocation measurement in {path}")
    samples = report.get("samples")
    if not isinstance(samples, list) or len(samples) != report["measuredTicks"]:
        raise InvalidRun(f"Missing per-tick samples in {path}")

    rows_by_band: dict[str, list[dict[str, Any]]] = {band: [] for band in BANDS}
    for row in samples:
        if not isinstance(row, dict):
            raise InvalidRun(f"Malformed per-tick sample in {path}")
        age = row.get("ageSeconds")
        if not _is_finite_number(age) or age < 0.0:
            raise InvalidRun(f"Missing or non-finite sample age in {path}")
        if row.get("ageBand") != _age_band(age):
            raise InvalidRun(f"Age-band label disagrees with age {age} in {path}")
        live = row.get("liveParticles")
        if not _is_int(live) or live < 0 or live > 512:
            raise InvalidRun(f"Invalid live particle count in {path}")
        for metric in ("advanceNanos", "snapshotNanos", "advanceAllocatedBytes", "snapshotAllocatedBytes"):
            value = row.get(metric)
            if not _is_int(value) or value < 0:
                raise InvalidRun(f"Missing or invalid {metric} sample in {path}")
        if row["ageBand"] in rows_by_band:
            rows_by_band[row["ageBand"]].append(row)
            if live != 512:
                raise InvalidRun(f"Age band {row['ageBand']} contains a reduced particle count in {path}")
    for band in BANDS:
        selected = rows_by_band[band]
        if len(selected) < minimum_band_samples:
            raise InvalidRun(f"Age band {band} has {len(selected)} samples in {path}; needs {minimum_band_samples}")
    active_count = sum(1 for row in samples if row["liveParticles"] > 0)
    if report["measuredActiveTicks"] != active_count:
        raise InvalidRun(f"Measured active-tick count disagrees with per-tick samples in {path}")
    if (report.get("minimumLiveParticles") != min(row["liveParticles"] for row in samples)
            or report.get("maximumLiveParticles") != max(row["liveParticles"] for row in samples)):
        raise InvalidRun(f"Live-particle count summary disagrees with per-tick samples in {path}")
    declared_bands = report.get("ageBands")
    if not isinstance(declared_bands, dict):
        raise InvalidRun(f"Missing per-band summaries in {path}")
    computed_band_passes: list[bool] = []
    for band in BANDS:
        rows = rows_by_band[band]
        summary = declared_bands.get(band)
        if not isinstance(summary, dict) or summary.get("sampleCount") != len(rows):
            raise InvalidRun(f"Age-band summary count disagrees with samples for {band} in {path}")
        advance = summary.get("advance")
        if not isinstance(advance, dict):
            raise InvalidRun(f"Missing advance summary for {band} in {path}")
        measured = [row["advanceNanos"] for row in rows]
        for field, fraction in (("p50Ms", 0.50), ("p95Ms", 0.95)):
            declared = advance.get(field)
            expected = _percentile(measured, fraction) / 1_000_000.0
            if not _is_finite_number(declared) or not math.isclose(declared, expected, rel_tol=0.0, abs_tol=1e-12):
                raise InvalidRun(f"Advance {field} disagrees with raw samples for {band} in {path}")
        maximum = advance.get("maxMs")
        expected_maximum = max(measured) / 1_000_000.0
        if not _is_finite_number(maximum) or not math.isclose(maximum, expected_maximum, rel_tol=0.0, abs_tol=1e-12):
            raise InvalidRun(f"Advance maxMs disagrees with raw samples for {band} in {path}")
        exact_zero = all(row["advanceAllocatedBytes"] == 0 for row in rows)
        if summary.get("advanceExactZeroAllocation") is not exact_zero:
            raise InvalidRun(f"Advance allocation summary disagrees with raw samples for {band} in {path}")
        computed_band_passes.append(expected_maximum >= 0.0 and _percentile(measured, 0.95) / 1_000_000.0 <= PERFORMANCE_BUDGET_MS and exact_zero)
    parity_samples = report.get("paritySamples")
    required_parity_ages = (0.5, 2.0, 6.0, 9.0, 9.5)
    diagnostic = report.get("diagnosticPass")
    if not isinstance(diagnostic, dict) or diagnostic.get("separateUntimedDiagnosticPass") is not True:
        raise InvalidRun(f"Missing separate diagnostic pass in {path}")
    diagnostic_parity = diagnostic.get("paritySamples")
    for label, selected_states in (("report", parity_samples), ("diagnostic", diagnostic_parity)):
        if not isinstance(selected_states, list) or len(selected_states) != len(required_parity_ages):
            raise InvalidRun(f"Missing selected-age state hashes in {label} of {path}")
        for row, expected_age in zip(selected_states, required_parity_ages, strict=True):
            if not isinstance(row, dict):
                raise InvalidRun(f"Malformed selected-age state hash in {label} of {path}")
            value = row.get("particleStateSha256")
            if (row.get("ageSeconds") != expected_age or row.get("liveParticles") != 512
                    or not isinstance(value, str) or re.fullmatch(r"[0-9a-fA-F]{64}", value) is None):
                raise InvalidRun(f"Invalid selected-age state hash in {label} of {path}")
    if diagnostic_parity != parity_samples:
        raise InvalidRun(f"Top-level and diagnostic selected-age state hashes disagree in {path}")
    if (diagnostic.get("backend") != "CPU reference (diagnostic wrapper)"
            or not _is_int(diagnostic.get("fluidDispatchCalls")) or diagnostic["fluidDispatchCalls"] <= 0
            or not _is_int(diagnostic.get("totalSubsteps")) or diagnostic["totalSubsteps"] <= 0
            or diagnostic.get("minParticleCountPerDispatch") != 512
            or diagnostic.get("maxParticleCountPerDispatch") != 512):
        raise InvalidRun(f"Missing observed fluid dispatch/substep counts in {path}")
    for field in ("coreClassOrigin", "cpuBackendClassOrigin"):
        if not report.get(field):
            raise InvalidRun(f"Missing effective {field} in {path}")
    if expected_mode == "baseline" and report["coreClassOrigin"] != report["cpuBackendClassOrigin"]:
        raise InvalidRun(f"Core and CPU backend loaded from different classpath entries in {path}")
    expected_budget_status = "PASS" if all(computed_band_passes) else "FAIL"
    if report.get("runBudgetStatus") != expected_budget_status:
        raise InvalidRun(f"Run performance/allocation status disagrees with measured samples in {path}")
    return report


def _summarize_rows(rows: list[dict[str, Any]]) -> dict[str, Any]:
    advance_ms = [row["advanceNanos"] / 1_000_000.0 for row in rows]
    snapshot_ms = [row["snapshotNanos"] / 1_000_000.0 for row in rows]
    advance_alloc = [row["advanceAllocatedBytes"] for row in rows]
    snapshot_alloc = [row["snapshotAllocatedBytes"] for row in rows]
    return {
        "sampleCount": len(rows),
        "advance": {
            "p50Ms": _percentile(advance_ms, 0.50),
            "p95Ms": _percentile(advance_ms, 0.95),
            "maxMs": max(advance_ms),
        },
        "snapshot": {
            "p50Ms": _percentile(snapshot_ms, 0.50),
            "p95Ms": _percentile(snapshot_ms, 0.95),
            "maxMs": max(snapshot_ms),
        },
        "advanceAllocationBytes": {
            "p50": _percentile(advance_alloc, 0.50),
            "p95": _percentile(advance_alloc, 0.95),
            "max": max(advance_alloc),
            "exactZero": all(value == 0 for value in advance_alloc),
        },
        "snapshotAllocationBytes": {
            "p50": _percentile(snapshot_alloc, 0.50),
            "p95": _percentile(snapshot_alloc, 0.95),
            "max": max(snapshot_alloc),
            "exactZero": all(value == 0 for value in snapshot_alloc),
        },
    }


def _comparison_inputs(report: dict[str, Any]) -> dict[str, Any]:
    environment = report["environment"]
    diagnostic = report["diagnosticPass"]
    jvm_arguments = [argument for argument in environment["jvmArguments"].split()
                     if not argument.startswith("-DfluidDrop")]
    return {
        "assetSha256": report["assetSha256"],
        "assetTextSha256": report["assetTextSha256"],
        "benchmarkSourceSha256": report["benchmarkSourceSha256"],
        "authoredSeed": report["authoredSeed"],
        "authoredBurstCount": report["authoredBurstCount"],
        "authoredCapacity": report["authoredCapacity"],
        "authoredParticleLifetimeSeconds": report["authoredParticleLifetimeSeconds"],
        "instanceRandomSeed": report["instanceRandomSeed"],
        "tickSeconds": report["tickSeconds"],
        "workload": report["workload"],
        "allocationMeasurement": report["allocationMeasurement"],
        "diagnosticBackend": diagnostic["backend"],
        "diagnosticCounts": {
            field: diagnostic[field]
            for field in ("fluidDispatchCalls", "totalSubsteps", "minSubstepsPerDispatch",
                          "maxSubstepsPerDispatch", "minParticleCountPerDispatch", "maxParticleCountPerDispatch")
        },
        "environment": {
            field: environment[field]
            for field in ("javaVersion", "javaVendor", "jvmName", "osName", "osVersion", "osArch",
                          "availableProcessors", "cpuModel", "powerMode")
        } | {"jvmArgumentsWithoutHarnessProperties": jvm_arguments},
        "maxHeapBytes": report["memory"]["maxHeapBytes"],
    }


def _difference_paths(left: Any, right: Any, prefix: str = "") -> list[str]:
    if isinstance(left, dict) and isinstance(right, dict):
        paths: list[str] = []
        for key in sorted(set(left) | set(right)):
            child = f"{prefix}.{key}" if prefix else key
            if key not in left or key not in right:
                paths.append(child)
            else:
                paths.extend(_difference_paths(left[key], right[key], child))
        return paths
    return [] if left == right else [prefix]


def aggregate_reports(reports: list[dict[str, Any]], mode: str, minimum_band_samples: int) -> dict[str, Any]:
    if len(reports) != 3:
        raise InvalidRun(f"Exactly three independent process reports are required; got {len(reports)}")
    reference = reports[0]
    identity_fields = ("assetSha256", "assetTextSha256", "authoredSeed", "authoredBurstCount", "authoredCapacity",
                       "authoredParticleLifetimeSeconds", "instanceRandomSeed", "tickSeconds", "benchmarkSourceSha256")
    for report in reports[1:]:
        for field in identity_fields:
            if report.get(field) != reference.get(field):
                raise InvalidRun(f"Process runs disagree on fixed input field {field}")
        if _comparison_inputs(report) != _comparison_inputs(reference):
            raise InvalidRun("Independent process runs disagree on workload, backend, profiler, JDK, CPU, OS, or heap inputs")

    combined_bands: dict[str, Any] = {}
    all_samples = [row for report in reports for row in report["samples"]]
    selected_all = [row for row in all_samples if row.get("ageBand") != "outside"]
    combined_bands["all_age_bands"] = _summarize_rows(selected_all)
    failed_bands: list[str] = []
    for band in BANDS:
        rows = [row for report in reports for row in report["samples"] if row.get("ageBand") == band]
        if len(rows) < minimum_band_samples * 3:
            raise InvalidRun(f"Aggregate age band {band} has only {len(rows)} samples")
        summary = _summarize_rows(rows)
        summary["processRuns"] = []
        for report in reports:
            run_summary = report["ageBands"][band]
            run_p95 = run_summary["advance"]["p95Ms"]
            summary["processRuns"].append({
                "runIndex": report["runIndex"],
                "sampleCount": run_summary["sampleCount"],
                "advanceP50Ms": run_summary["advance"]["p50Ms"],
                "advanceP95Ms": run_p95,
                "advanceMaxMs": run_summary["advance"]["maxMs"],
                "advanceExactZeroAllocation": run_summary["advanceExactZeroAllocation"],
                "budgetStatus": "PASS" if run_p95 <= PERFORMANCE_BUDGET_MS else "FAIL",
            })
            if run_p95 > PERFORMANCE_BUDGET_MS:
                failed_bands.append(f"run-{report['runIndex']}:{band}")
        summary["budgetStatus"] = "PASS" if all(row["budgetStatus"] == "PASS" for row in summary["processRuns"]) else "FAIL"
        combined_bands[band] = summary

    class_hashes = {report["coreClassTreeSha256"] for report in reports}
    if len(class_hashes) != 1:
        raise InvalidRun("The effective Core class tree changed between independent runs")
    asset_hashes = {report["assetSha256"] for report in reports}
    if len(asset_hashes) != 1:
        raise InvalidRun("The authored asset changed between independent runs")
    parity_samples = reference["paritySamples"]
    parity_key = lambda rows: [(row["ageSeconds"], row["particleStateSha256"]) for row in rows]
    if any(parity_key(report["paritySamples"]) != parity_key(parity_samples) for report in reports[1:]):
        raise InvalidRun("Selected-age particle state hashes differ between independent runs")
    allocation_pass = all(
        row["advanceAllocatedBytes"] == 0
        for row in selected_all
    )
    return {
        "formatVersion": 1,
        "suite": SUITE_NAME,
        "mode": mode,
        "valid": True,
        "processRunCount": 3,
        "createdUtc": datetime.now(timezone.utc).isoformat(),
        "performanceBudgetMs": PERFORMANCE_BUDGET_MS,
        "performanceBudgetStatus": "PASS" if not failed_bands else "FAIL",
        "performanceBudgetFailures": failed_bands,
        "allocationExactZeroStatus": "PASS" if allocation_pass else "FAIL",
        "relativeMedian4xStatus": "NOT_VERIFIED" if mode == "candidate" else "NOT_APPLICABLE",
        "baselineParticleStateParity": "NOT_VERIFIED" if mode == "candidate" else "BASELINE_REFERENCE",
        "sameEffectiveCoreClassTree": True,
        "sameAuthoredAsset": True,
        "minimumSamplesPerAgeBandPerProcess": minimum_band_samples,
        "processReports": [report["runId"] for report in reports],
        "processRunSummaries": [
            {
                "runIndex": report["runIndex"],
                "runId": report["runId"],
                "measuredTicks": report["measuredTicks"],
                "warmupTicks": report["warmupTicks"],
                "coreClassOrigin": report["coreClassOrigin"],
                "coreClassTreeSha256": report["coreClassTreeSha256"],
                "environment": report["environment"],
                "comparisonInputs": _comparison_inputs(report),
                "diagnosticPass": report["diagnosticPass"],
            }
            for report in reports
        ],
        "ageBands": combined_bands,
        "paritySamples": parity_samples,
        "sourceRunPaths": [report.get("_sourcePath", "IN_MEMORY_TEST_FIXTURE") for report in reports],
    }


def compare_candidate_to_baseline(candidate: dict[str, Any], baseline_path: Path) -> None:
    if not baseline_path.is_file():
        raise InvalidRun(f"Baseline aggregate report does not exist: {baseline_path}")
    try:
        baseline = json.loads(baseline_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise InvalidRun(f"Could not read baseline aggregate {baseline_path}: {exc}") from exc
    if baseline.get("valid") is not True or baseline.get("mode") != "baseline":
        raise InvalidRun("The comparison report is not a valid three-process baseline aggregate")
    if baseline.get("processRunCount") != 3:
        raise InvalidRun("The comparison report does not contain three baseline process runs")

    baseline_inputs = _aggregate_comparison_inputs(baseline, baseline_path, "baseline")
    candidate_inputs = _aggregate_comparison_inputs(candidate, None, "candidate")
    if baseline_inputs != candidate_inputs:
        differing = _difference_paths(baseline_inputs, candidate_inputs)
        raise InvalidRun("Baseline/candidate execution inputs differ: " + ", ".join(differing))

    baseline_hashes = {row["ageSeconds"]: row["particleStateSha256"] for row in baseline.get("paritySamples", [])}
    candidate_hashes = {row["ageSeconds"]: row["particleStateSha256"] for row in candidate.get("paritySamples", [])}
    hash_match = bool(baseline_hashes) and candidate_hashes == baseline_hashes
    candidate["baselineAggregatePath"] = str(baseline_path.resolve())
    candidate["baselineAggregateSha256"] = _sha256_file(baseline_path)
    candidate["baselineParticleStateParity"] = "PASS" if hash_match else "FAIL"

    speedups: dict[str, float] = {}
    passes = True
    for band in BANDS:
        baseline_median = baseline["ageBands"][band]["advance"]["p50Ms"]
        candidate_median = candidate["ageBands"][band]["advance"]["p50Ms"]
        speedup = baseline_median / candidate_median if candidate_median > 0 else float("inf")
        speedups[band] = speedup
        if speedup < 4.0:
            passes = False
    candidate["medianSpeedupVsBaseline"] = speedups
    candidate["relativeMedian4xStatus"] = "PASS" if passes else "FAIL"
    candidate["overallGateStatus"] = (
        "PASS" if candidate["performanceBudgetStatus"] == "PASS"
        and candidate["allocationExactZeroStatus"] == "PASS"
        and candidate["relativeMedian4xStatus"] == "PASS"
        and candidate["baselineParticleStateParity"] == "PASS"
        else "FAIL"
    )


def _aggregate_comparison_inputs(aggregate: dict[str, Any], aggregate_path: Path | None,
                                 expected_mode: str) -> dict[str, Any]:
    summaries = aggregate.get("processRunSummaries")
    if isinstance(summaries, list) and len(summaries) == 3 and all(
        isinstance(row, dict) and isinstance(row.get("comparisonInputs"), dict) for row in summaries
    ):
        inputs = [row["comparisonInputs"] for row in summaries]
    else:
        source_paths = aggregate.get("sourceRunPaths")
        if not isinstance(source_paths, list) or len(source_paths) != 3:
            raise InvalidRun("Aggregate is missing comparable process summaries and source report paths")
        minimum_samples = aggregate.get("minimumSamplesPerAgeBandPerProcess", MIN_BAND_SAMPLES)
        if not _is_int(minimum_samples) or minimum_samples < MIN_BAND_SAMPLES:
            raise InvalidRun("Aggregate has an invalid age-band sample threshold")
        inputs = []
        for index, source in enumerate(source_paths, 1):
            if not isinstance(source, str) or source == "IN_MEMORY_TEST_FIXTURE":
                raise InvalidRun("Aggregate cannot provide its original process reports for comparison")
            source_path = Path(source)
            if not source_path.is_absolute() and aggregate_path is not None:
                source_path = (aggregate_path.parent / source_path).resolve()
            report = validate_run(source_path, expected_mode, index, minimum_samples)
            inputs.append(_comparison_inputs(report))
    if any(row != inputs[0] for row in inputs[1:]):
        raise InvalidRun(f"{expected_mode.capitalize()} process summaries disagree on execution inputs")
    return inputs[0]


def _sha256_file(path: Path) -> str:
    import hashlib

    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def _gradle_command(gradle: Path, root: Path, mode: str, output: Path, index: int,
                    minimum_band_samples: int, core_classes: Path | None) -> list[str]:
    args = [
        str(gradle), ":core:fluidDropBenchmark", "--offline", "--no-daemon",
        "--console=plain", "--max-workers=1",
        f"-PfluidDropMode={mode}",
        f"-PfluidDropRunIndex={index}",
        f"-PfluidDropMinimumBandSamples={minimum_band_samples}",
        f"-PfluidDropOutput={output}",
    ]
    if core_classes is not None:
        args.append(f"-PfluidDropCoreClasses={core_classes}")
    if os.name == "nt" and gradle.suffix.lower() in (".bat", ".cmd"):
        return [os.environ.get("COMSPEC", "cmd.exe"), "/d", "/c", subprocess.list2cmdline(args)]
    return args


def _validate_gradle_result(returncode: int, output: str, mode: str, report: dict[str, Any]) -> None:
    successful = re.search(r"(?m)^\s*BUILD SUCCESSFUL\b", output) is not None
    failed = re.search(r"(?m)^\s*BUILD FAILED\b", output) is not None
    expected_candidate_gate_failure = (
        mode == "candidate"
        and report.get("runBudgetStatus") == "FAIL"
        and re.search(r"finished with non-zero exit value 1\b", output, re.IGNORECASE) is not None
    )
    if failed:
        if returncode in (0, 1) and expected_candidate_gate_failure:
            return
        raise InvalidRun(f"Gradle reported BUILD FAILED with exit code {returncode}")
    if not successful:
        raise InvalidRun(f"Gradle output has no final BUILD SUCCESSFUL/FAILED marker (exit code {returncode})")
    if returncode != 0:
        raise InvalidRun(f"Gradle reported BUILD SUCCESSFUL but exited with code {returncode}")
    if mode == "candidate" and report.get("runBudgetStatus") == "FAIL":
        raise InvalidRun("Candidate report failed its budget but Gradle reported BUILD SUCCESSFUL")


def _run_gradle(command: list[str], root: Path) -> tuple[int, str]:
    try:
        process = subprocess.Popen(command, cwd=root, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                   text=True, encoding="utf-8", errors="replace")
    except OSError as exc:
        raise InvalidRun(f"Could not start Gradle benchmark process: {exc}") from exc
    output: list[str] = []
    if not (process.stdout is not None):
        raise AssertionError()
    for line in process.stdout:
        output.append(line)
        print(line, end="", flush=True)
    return process.wait(), "".join(output)


def _write_json(path: Path, content: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_name(path.name + ".tmp")
    temporary.write_text(json.dumps(content, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    temporary.replace(path)


def _parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--gradle", type=Path, help="Gradle wrapper path; defaults to the repository wrapper")
    parser.add_argument("--mode", choices=("baseline", "candidate"), required=True)
    parser.add_argument("--output-dir", type=Path, required=True, help="Unique directory for all three run reports and the aggregate")
    parser.add_argument("--core-classes", type=Path, help="Original compiled Core classes for baseline classpath precedence")
    parser.add_argument("--minimum-band-samples", type=int, default=MIN_BAND_SAMPLES)
    parser.add_argument("--runs", type=int, default=3)
    parser.add_argument("--compare-baseline", type=Path, help="Baseline aggregate JSON used for candidate bitwise parity and 4x median gates")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = _parse_args(sys.argv[1:] if argv is None else argv)
    root = args.repo_root.resolve()
    if args.runs != 3:
        raise InvalidRun("This G0 harness requires exactly three independent process runs")
    if args.minimum_band_samples < MIN_BAND_SAMPLES:
        raise InvalidRun(f"At least {MIN_BAND_SAMPLES} samples per age band are required")
    if args.mode == "baseline" and args.core_classes is None:
        raise InvalidRun("Baseline mode requires --core-classes")
    core_classes = args.core_classes.resolve() if args.core_classes else None
    if core_classes is not None and not core_classes.is_dir():
        raise InvalidRun(f"Core classes directory does not exist: {core_classes}")
    gradle = args.gradle.resolve() if args.gradle else (root / ("gradlew.bat" if os.name == "nt" else "gradlew"))
    if not gradle.exists():
        raise InvalidRun(f"Gradle wrapper not found: {gradle}")
    output_dir = args.output_dir.resolve()
    output_dir.mkdir(parents=True, exist_ok=True)
    output_paths = [output_dir / f"{args.mode}-run-{index}.json" for index in range(1, 4)]
    aggregate_path = output_dir / f"{args.mode}-aggregate.json"
    existing = [path for path in [*output_paths, aggregate_path] if path.exists()]
    if existing:
        raise InvalidRun("Refusing to overwrite benchmark evidence: " + ", ".join(map(str, existing)))

    reports: list[dict[str, Any]] = []
    for index, output in enumerate(output_paths, 1):
        command = _gradle_command(gradle, root, args.mode, output, index,
                                  args.minimum_band_samples, core_classes)
        print(f"Starting independent {args.mode} process {index}/3", flush=True)
        started = time.perf_counter()
        returncode, gradle_output = _run_gradle(command, root)
        elapsed = time.perf_counter() - started
        if not output.is_file():
            try:
                _validate_gradle_result(returncode, gradle_output, args.mode, {})
            except InvalidRun as exc:
                raise InvalidRun(f"Gradle benchmark process {index} failed after {elapsed:.1f}s: {exc}") from exc
        report = validate_run(output, args.mode, index, args.minimum_band_samples)
        try:
            _validate_gradle_result(returncode, gradle_output, args.mode, report)
        except InvalidRun as exc:
            raise InvalidRun(f"Gradle benchmark process {index} failed after {elapsed:.1f}s: {exc}") from exc
        report["_sourcePath"] = str(output)
        print(f"Validated process {index}/3 in {elapsed:.1f}s; per-band p95: " + ", ".join(
            f"{band}={report['ageBands'][band]['advance']['p95Ms']:.3f}ms" for band in BANDS
        ), flush=True)
        reports.append(report)

    aggregate = aggregate_reports(reports, args.mode, args.minimum_band_samples)
    if args.mode == "candidate" and args.compare_baseline is not None:
        compare_candidate_to_baseline(aggregate, args.compare_baseline.resolve())
    elif args.mode == "candidate":
        aggregate["overallGateStatus"] = "INCOMPLETE"
    _write_json(aggregate_path, aggregate)
    print(f"Aggregate: {aggregate_path}")
    print(f"Measurement valid; performance budget {aggregate['performanceBudgetStatus']}; exact-zero allocation {aggregate['allocationExactZeroStatus']}; overall {aggregate.get('overallGateStatus', 'BASELINE_RECORDED')}")
    if args.mode == "baseline" and aggregate["performanceBudgetStatus"] == "FAIL":
        print("Baseline exceeds the proposed 5 ms p95 budget, as expected; valid measurement retained.")
    if args.mode == "candidate" and aggregate.get("overallGateStatus") != "PASS":
        return 1
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except InvalidRun as exc:
        print(f"FLUID_DROP_BENCHMARK_INVALID: {exc}", file=sys.stderr)
        raise SystemExit(2)
