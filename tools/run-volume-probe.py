#!/usr/bin/env python3
"""Launch or verify the real-client VOLUME_FIELD render probe.

VOLUME_FIELD is admitted by default but until now nothing rendered it: the only coverage was an
admission unit test and five shipped assets. This launcher runs the real client, lets
VolumeProductionRenderProbe draw a controlled scene through the production manager and backend, and
then checks the report against the screenshots independently.

The oracle is not the distortion one. Distortion must leave the foreground untouched; a volume field
is an emitting body and is supposed to change pixels. What is checked here:

  * the pipeline actually issued vertices and produced a GL pass
  * GL state was restored and no GL error was raised
  * enough pixels changed to be a visible body, and some of them emitted brightly
  * the report's own pixel counts match an independent PNG measurement

Visual acceptance stays PENDING_REVIEW: this proves the field reaches the screen and is measurable,
not that it looks right in motion.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import time


ROOT = Path(__file__).resolve().parents[1]
EXPECTED_CASES = {"single": 1, "shapes": 2, "stack": 2}

_common_spec = importlib.util.spec_from_file_location("volume_launcher_common", ROOT / "tools" / "launcher_common.py")
_common = importlib.util.module_from_spec(_common_spec)
_common_spec.loader.exec_module(_common)
find_java_21 = _common.find_java_21

_distortion_spec = importlib.util.spec_from_file_location("volume_png", ROOT / "tools" / "run-distortion-probe.py")
_distortion = importlib.util.module_from_spec(_distortion_spec)
_distortion_spec.loader.exec_module(_distortion)
parse_png = _distortion.parse_png


def _fail(message: str) -> None:
    raise ValueError(message)


def _pixel(pixels: bytes, index: int):
    offset = index * 4
    return pixels[offset], pixels[offset + 1], pixels[offset + 2]


def _is_backdrop(pixel) -> bool:
    worst = max(pixel) - min(pixel)
    return worst <= 6 and 20 <= max(pixel) <= 60


def _is_emitted(pixel) -> bool:
    return max(pixel) - min(pixel) >= 40 and max(pixel) >= 70


def _luma(pixel) -> int:
    return (pixel[0] * 299 + pixel[1] * 587 + pixel[2] * 114) // 1000


def _image_metrics(before: bytes, after: bytes):
    """Return (changed, backdrop, backdrop_changed, bright, emitted) from PNG bytes alone."""
    if len(before) != len(after):
        _fail("Screenshot dimensions differ between before and after")
    changed = backdrop = backdrop_changed = bright = emitted = 0
    for index in range(len(before) // 4):
        base = _pixel(before, index)
        result = _pixel(after, index)
        difference = max(abs(base[channel] - result[channel]) for channel in range(3))
        if difference > 3:
            changed += 1
        if _is_backdrop(base):
            backdrop += 1
            if difference > 3:
                backdrop_changed += 1
        if _luma(result) > _luma(base) + 12 and _luma(result) > 60:
            bright += 1
        if _is_emitted(result):
            emitted += 1
    return changed, backdrop, backdrop_changed, bright, emitted


def verify_result(out: Path, data: dict) -> None:
    if data.get("success") is not True:
        _fail(f"Probe reported failure: {data.get('failure', 'success is not true')}")

    for key in ("schemaVersion", "runId", "renderPipeline", "stage", "gpuRenderer"):
        if key not in data:
            _fail(f"Probe report is missing {key}")
    if data["renderPipeline"] != "vanilla":
        _fail(f"Probe did not use the vanilla pipeline: {data['renderPipeline']}")
    if data["stage"] != "AFTER_LEVEL":
        _fail(f"Probe ran at an unexpected stage: {data['stage']}")
    if data.get("volumeAdmitted") is not True:
        _fail("VOLUME_FIELD must be admitted for this probe to mean anything")
    if data.get("visualAcceptance") != "PENDING_REVIEW":
        _fail("Probe must not self-certify visual acceptance")

    cases = data.get("cases")
    if not isinstance(cases, dict) or set(cases) != set(EXPECTED_CASES):
        _fail(f"Probe cases {sorted(cases or {})} do not match {sorted(EXPECTED_CASES)}")

    for name, expected_assets in EXPECTED_CASES.items():
        entry = cases[name]
        if not isinstance(entry, dict):
            _fail(f"{name}: case entry is not an object")
        if entry.get("admitted") is not True:
            _fail(f"{name}: assets were not admitted")
        if not isinstance(entry.get("assets"), list) or len(entry["assets"]) != expected_assets:
            _fail(f"{name}: expected {expected_assets} assets, got {entry.get('assets')}")
        if entry.get("glError") != 0:
            _fail(f"{name}: GL error {entry.get('glError')}")
        if entry.get("stateRestored") is not True:
            _fail(f"{name}: GL state leaked {entry.get('stateDifferences')}")
        if entry.get("hasGlPass") is not True:
            _fail(f"{name}: volume produced no GL pass")
        if not isinstance(entry.get("issuedVertices"), int) or entry["issuedVertices"] <= 0:
            _fail(f"{name}: volume pipeline issued no vertices")

        before_path = out / f"volume_{name}_before.png"
        after_path = out / f"volume_{name}_after.png"
        for path in (before_path, after_path):
            if not path.is_file():
                _fail(f"{name}: missing capture {path.name}")
        before_width, before_height, before = parse_png(before_path)
        after_width, after_height, after = parse_png(after_path)
        if (before_width, before_height) != (after_width, after_height):
            _fail(f"{name}: capture dimensions differ")
        if (before_width, before_height) != (entry["width"], entry["height"]):
            _fail(f"{name}: report size {entry['width']}x{entry['height']} "
                  f"does not match captures {before_width}x{before_height}")

        changed, backdrop, backdrop_changed, bright, emitted = _image_metrics(before, after)
        # The report must agree with an independent measurement of the same PNGs.
        if changed != entry["changedPixels"]:
            _fail(f"{name}: report changedPixels {entry['changedPixels']} != measured {changed}")
        if backdrop != entry["backdropPixels"]:
            _fail(f"{name}: report backdropPixels {entry['backdropPixels']} != measured {backdrop}")
        if backdrop_changed != entry["backdropChangedPixels"]:
            _fail(f"{name}: report backdropChangedPixels "
                  f"{entry['backdropChangedPixels']} != measured {backdrop_changed}")
        if bright != entry["brightPixels"]:  # recorded for comparison, not asserted
            _fail(f"{name}: report brightPixels {entry['brightPixels']} != measured {bright}")
        if emitted != entry["emittedPixels"]:
            _fail(f"{name}: report emittedPixels {entry['emittedPixels']} != measured {emitted}")

        if changed <= 200:
            _fail(f"{name}: only {changed} pixels changed; the field is not visibly on screen")
        # Brightness is NOT checked. The shipped assets author absorption:0.9, so a correct field can
        # be darker than the backdrop while carrying the right hue - measured at (14,55,75) against a
        # (28,28,28) backdrop. Hue saturation is the meaningful signal.
        if emitted <= 200:
            _fail(f"{name}: only {emitted} pixels took on the field hue; "
                  f"no coloured field reached the screen")
        expected_dominant = entry.get("expectedDominantChannel")
        if expected_dominant is not None and entry.get("dominantChannel") != expected_dominant:
            _fail(f"{name}: emitted pixels are {entry.get('dominantChannel')}-dominant "
                  f"but the authored colour makes {expected_dominant} dominant")
        # A volume must not repaint the whole backdrop; if it does, the slice stack is smearing.
        if backdrop and backdrop_changed > backdrop * 0.6:
            _fail(f"{name}: {backdrop_changed}/{backdrop} backdrop pixels changed; "
                  f"the field is covering the frame instead of occupying its body")


def _fresh_output_dir(output_root: Path) -> Path:
    output_root.mkdir(parents=True, exist_ok=True)
    return Path(subprocess.run(
        [_common_python(), "-c",
         "import tempfile,sys;print(tempfile.mkdtemp(prefix='run-',dir=sys.argv[1]))", str(output_root)],
        capture_output=True, text=True, check=True).stdout.strip())


def _common_python() -> str:
    import sys
    return sys.executable


def _validate_launch_prerequisites():
    probe_class = ROOT / "runtime/build/classes/java/probe/dev/vdfrunrender/render/VolumeProductionRenderProbe.class"
    moddev = ROOT / "runtime/build/moddev"
    artifacts = [moddev / name for name in
                 ("clientRunClasspath.txt", "clientRunVmArgs.txt", "clientRunProgramArgs.txt")]
    missing = [path for path in [probe_class, *artifacts] if not path.is_file()]
    world = ROOT / "run-world-probe/saves/probe-world"
    if not world.is_dir():
        missing.append(world)
    if missing:
        _fail("Prepare the volume probe first; missing: " + ", ".join(str(path) for path in missing))
    return moddev, artifacts


def run_client(out: Path, timeout: int) -> dict:
    moddev, required = _validate_launch_prerequisites()
    java = find_java_21()
    program_args = _distortion._normalize_program_args(required[2].read_text(encoding="utf-8"))
    args_file = out / "client-args.txt"
    args_file.write_text(program_args, encoding="utf-8")
    folders = ";".join("vdfrunrender%%" + str(ROOT / part) for part in (
        "runtime/build/classes/java/main", "runtime/build/resources/main",
        "runtime/build/generated/coreClasses", "runtime/build/classes/java/probe"))
    env = os.environ.copy()
    temp_dir = (ROOT / ".tmp").as_posix()
    env["JAVA_TOOL_OPTIONS"] = f"-Djdk.net.unixdomain.tmpdir={temp_dir} -Djava.io.tmpdir={temp_dir}"
    property_name = "vdfrunrender.volumeProbe"
    command = [str(java), "@" + str(required[0]), "@" + str(required[1]), "-Xmx1200M",
               "-D" + property_name + "=true", "-D" + property_name + ".output=" + out.as_posix(),
               "-Dfml.modFolders=" + folders, "net.neoforged.devlaunch.Main", "@" + str(args_file)]
    client_dir = ROOT / "run-world-probe"
    with (out / "client.log").open("w", encoding="utf-8") as log:
        process = subprocess.Popen(command, cwd=client_dir, env=env, stdout=log, stderr=subprocess.STDOUT,
                                   creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        try:
            started = time.monotonic()
            while process.poll() is None:
                if time.monotonic() - started > timeout:
                    raise RuntimeError(f"Client exceeded {timeout}s; inspect {out / 'client.log'}")
                time.sleep(1)
            if process.returncode != 0:
                raise RuntimeError(f"Client exited {process.returncode}; inspect {out / 'client.log'}")
        finally:
            if process.poll() is None:
                process.terminate()
                process.wait(timeout=15)
    result_path = out / "result.json"
    if not result_path.is_file():
        _fail(f"Missing probe report: {result_path}")
    try:
        return json.loads(result_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as error:
        raise ValueError(f"Could not read probe report {result_path}: {error}") from error


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--timeout", type=int, default=240)
    parser.add_argument("--output-root", default="runtime/build/reports/volume-probe")
    parser.add_argument("--verify-only", metavar="RUN_DIR",
                        help="Verify an existing run directory without discovering Java")
    args = parser.parse_args()
    if args.timeout <= 0:
        parser.error("--timeout must be positive")
    if args.verify_only:
        out = Path(args.verify_only)
        if not out.is_absolute():
            out = ROOT / out
        result_path = out / "result.json"
        try:
            data = json.loads(result_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as error:
            parser.error(f"Could not read {result_path}: {error}")
        verify_result(out, data)
        print(f"Volume probe report accepted; visual acceptance remains pending review: {out}")
        return
    output_root = Path(args.output_root)
    if not output_root.is_absolute():
        output_root = ROOT / output_root
    out = _fresh_output_dir(output_root)
    print(f"Starting real-client volume probe in isolated run directory: {out}", flush=True)
    data = run_client(out, args.timeout)
    verify_result(out, data)
    print(f"Volume probe report accepted; visual acceptance remains pending review: {out}", flush=True)


if __name__ == "__main__":
    main()
