#!/usr/bin/env python3
"""Launch or verify the production distortion render and lifecycle probe."""
from __future__ import annotations

import argparse
import importlib.util
import json
import os
from pathlib import Path
import struct
import subprocess
import tempfile
import time
import zlib


ROOT = Path(__file__).resolve().parents[1]
EXPECTED_WAVES = {"ring": 1, "rift": 1, "mach": 1, "multi": 3, "resize": 3, "reset": 1}
CAPTURE_CASES = tuple(EXPECTED_WAVES)
GUI_CAPTURE = "distortion_gui_after.png"
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
MAX_PNG_DIMENSION = 8192

_common_spec = importlib.util.spec_from_file_location("distortion_launcher_common", ROOT / "tools" / "launcher_common.py")
_common = importlib.util.module_from_spec(_common_spec)
_common_spec.loader.exec_module(_common)
find_java_21 = _common.find_java_21


def _fail(message: str) -> None:
    raise ValueError(message)


def _is_int(value) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _require_int(mapping, key: str, *, minimum: int = 0) -> int:
    value = mapping.get(key)
    if not _is_int(value) or value < minimum:
        _fail(f"{key} must be an integer >= {minimum}")
    return value


def parse_png(path: Path) -> tuple[int, int, bytes]:
    """Decode non-interlaced 8-bit RGB/RGBA PNG into row-major RGBA bytes."""
    try:
        data = path.read_bytes()
        if len(data) < 8 or data[:8] != PNG_SIGNATURE:
            _fail(f"Invalid PNG signature in {path}")
        position = 8
        width = height = color_type = None
        compressed = bytearray()
        seen_ihdr = seen_idat = seen_iend = False
        while position < len(data):
            if position + 12 > len(data):
                _fail(f"Truncated PNG chunk header in {path}")
            length = struct.unpack_from(">I", data, position)[0]
            kind = data[position + 4:position + 8]
            start = position + 8
            end = start + length
            chunk_end = end + 4
            if end < start or chunk_end > len(data):
                _fail(f"Truncated PNG chunk {kind!r} in {path}")
            payload = data[start:end]
            expected_crc = struct.unpack_from(">I", data, end)[0]
            actual_crc = zlib.crc32(kind + payload) & 0xFFFFFFFF
            if actual_crc != expected_crc:
                _fail(f"Invalid PNG CRC for {kind!r} in {path}")
            if not seen_ihdr:
                if kind != b"IHDR" or length != 13:
                    _fail(f"PNG does not begin with a valid IHDR in {path}")
                width, height, bit_depth, color_type, compression, filtering, interlace = struct.unpack(">IIBBBBB", payload)
                if not width or not height or width > MAX_PNG_DIMENSION or height > MAX_PNG_DIMENSION:
                    _fail(f"Invalid or excessive PNG dimensions in {path}")
                if bit_depth != 8 or color_type not in (2, 6) or compression or filtering or interlace:
                    _fail(f"Unsupported PNG encoding in {path}")
                seen_ihdr = True
            elif kind == b"IHDR":
                _fail(f"Duplicate PNG IHDR in {path}")
            elif kind == b"IDAT":
                if seen_iend:
                    _fail(f"PNG IDAT appears after IEND in {path}")
                seen_idat = True
                compressed.extend(payload)
            elif kind == b"IEND":
                if length != 0 or not seen_idat:
                    _fail(f"Invalid PNG IEND in {path}")
                seen_iend = True
                position = chunk_end
                break
            position = chunk_end
        if not seen_ihdr or not seen_idat or not seen_iend or position != len(data):
            _fail(f"Incomplete PNG stream in {path}")
        channels = 4 if color_type == 6 else 3
        stride = width * channels
        expected_size = height * (stride + 1)
        raw = zlib.decompress(bytes(compressed))
        if len(raw) != expected_size:
            _fail(f"PNG decoded byte count does not match dimensions in {path}")
        rgba = bytearray(width * height * 4)
        previous = bytearray(stride)
        offset = 0
        for y in range(height):
            filter_type = raw[offset]
            offset += 1
            current = bytearray(raw[offset:offset + stride])
            offset += stride
            if filter_type > 4:
                _fail(f"Invalid PNG row filter {filter_type} in {path}")
            for i in range(stride):
                left = current[i - channels] if i >= channels else 0
                above = previous[i]
                upper_left = previous[i - channels] if i >= channels else 0
                if filter_type == 1:
                    predictor = left
                elif filter_type == 2:
                    predictor = above
                elif filter_type == 3:
                    predictor = (left + above) >> 1
                elif filter_type == 4:
                    p = left + above - upper_left
                    pa, pb, pc = abs(p - left), abs(p - above), abs(p - upper_left)
                    predictor = left if pa <= pb and pa <= pc else (above if pb <= pc else upper_left)
                else:
                    predictor = 0
                current[i] = (current[i] + predictor) & 0xFF
            for x in range(width):
                source = x * channels
                target = (y * width + x) * 4
                rgba[target:target + 3] = current[source:source + 3]
                rgba[target + 3] = current[source + 3] if channels == 4 else 255
            previous = current
        return width, height, bytes(rgba)
    except ValueError:
        raise
    except (OSError, OverflowError, struct.error, zlib.error) as error:
        raise ValueError(f"Could not decode PNG {path}: {error}") from error


def _pixel(pixels: bytes, index: int) -> tuple[int, int, int]:
    offset = index * 4
    return pixels[offset], pixels[offset + 1], pixels[offset + 2]


def _image_metrics(before: bytes, after: bytes, width: int) -> tuple[int, int, int, int, int, int]:
    changed = foreground = foreground_changed = leaked = 0
    interior_changed = boundary_changed = 0
    for index in range(len(before) // 4):
        base = _pixel(before, index)
        result = _pixel(after, index)
        differences = tuple(abs(base[channel] - result[channel]) for channel in range(3))
        if max(differences) > 3:
            changed += 1
        is_foreground = base[0] >= 220 and base[1] <= 30 and base[2] <= 30
        if is_foreground:
            foreground += 1
            if max(differences) > 2:
                foreground_changed += 1
                if _is_boundary(before, index, width):
                    boundary_changed += 1
                else:
                    interior_changed += 1
        elif result[0] >= 220 and result[1] <= 30 and result[2] <= 30:
            leaked += 1
    return changed, foreground, foreground_changed, leaked, interior_changed, boundary_changed


def _is_boundary(pixels: bytes, index: int, width: int) -> bool:
    """True when a foreground pixel touches a non-foreground pixel, so a displacement may move it."""
    height = (len(pixels) // 4) // width
    x, y = index % width, index // width
    if x == 0 or y == 0 or x == width - 1 or y == height - 1:
        return True
    for neighbour in (index - 1, index + 1, index - width, index + width):
        offset = neighbour * 4
        pixel = (pixels[offset], pixels[offset + 1], pixels[offset + 2])
        if not (pixel[0] >= 220 and pixel[1] <= 30 and pixel[2] <= 30):
            return True
    return False


def _foreground_same_within_tolerance(before: bytes, after: bytes, tolerance: int = 2) -> bool:
    for offset in range(0, len(before), 4):
        if before[offset] >= 220 and before[offset + 1] <= 30 and before[offset + 2] <= 30:
            if max(abs(before[offset + c] - after[offset + c]) for c in range(3)) > tolerance:
                return False
    return True


def verify_result(out: Path, data: dict, *, require_default_admission: bool = True) -> None:
    """Validate probe telemetry and independently measured screenshot evidence."""
    if not isinstance(data, dict):
        _fail("Probe result must be a JSON object")
    if not _is_int(data.get("schemaVersion")) or data["schemaVersion"] != 1:
        _fail("schemaVersion must be 1")
    if not isinstance(data.get("runId"), str) or not data["runId"].strip():
        _fail("runId must be a nonempty string")
    if data.get("success") is not True:
        _fail(f"Probe reported failure: {data.get('failure', 'success is not true')}")
    if data.get("renderPipeline") != "vanilla":
        _fail("renderPipeline must be vanilla")
    if data.get("stage") != "AFTER_LEVEL":
        _fail("stage must be AFTER_LEVEL")
    production_enabled = data.get("productionCapabilityEnabled")
    if not isinstance(production_enabled, bool):
        _fail("productionCapabilityEnabled must be a boolean")
    if require_default_admission and not production_enabled:
        _fail("productionCapabilityEnabled must be true")
    if data.get("visualAcceptance") != "PENDING_REVIEW":
        _fail("visualAcceptance must remain PENDING_REVIEW")
    if not isinstance(data.get("gpuRenderer"), str) or not data["gpuRenderer"].strip():
        _fail("gpuRenderer must be a nonempty string")

    cases = data.get("cases")
    if not isinstance(cases, dict) or set(cases) != set(CAPTURE_CASES):
        _fail(f"cases must contain exactly: {', '.join(CAPTURE_CASES)}")
    for name, expected_waves in EXPECTED_WAVES.items():
        entry = cases[name]
        if not isinstance(entry, dict):
            _fail(f"{name} case must be an object")
        if entry.get("admitted") is not True:
            _fail(f"{name}.admitted must be true")
        if _require_int(entry, "wavesDrawn", minimum=1) != expected_waves:
            _fail(f"{name}.wavesDrawn must equal {expected_waves}")
        if _require_int(entry, "captureCount", minimum=1) != 1:
            _fail(f"{name}.captureCount must equal 1")
        prepared = _require_int(entry, "preparedVertices", minimum=1)
        submitted = _require_int(entry, "submittedVertices", minimum=1)
        reserved = _require_int(entry, "reservedVertices", minimum=1)
        if submitted != reserved or submitted > prepared:
            _fail(f"{name}: submittedVertices must equal reservedVertices and not exceed preparedVertices")
        for key, minimum in (("changedPixels", 1), ("foregroundPixels", 1), ("foregroundChangedPixels", 0), ("interiorChangedPixels", 0),
                             ("leakedForegroundPixels", 0), ("glError", 0)):
            _require_int(entry, key, minimum=minimum)
        # Interior foreground must not move: the wave sits behind it. The silhouette may shift by a
        # pixel because distortion displaces the rendered image, so that count is bounded, not zero.
        if entry["interiorChangedPixels"] != 0:
            _fail(f"{name}: {entry['interiorChangedPixels']} interior foreground pixels changed")
        if entry["boundaryChangedPixels"] > 16:
            _fail(f"{name}: {entry['boundaryChangedPixels']} silhouette pixels moved, beyond a shift")
        if entry["leakedForegroundPixels"] != 0:
            _fail(f"{name}: leakedForegroundPixels must be zero")
        if entry.get("stateRestored") is not True:
            _fail(f"{name}.stateRestored must be true")
        if entry.get("profilerFrameFailed") is not False:
            _fail(f"{name}.profilerFrameFailed must be false")
        width = _require_int(entry, "width", minimum=64)
        height = _require_int(entry, "height", minimum=64)
        snapshot_width = _require_int(entry, "snapshotWidth", minimum=64)
        snapshot_height = _require_int(entry, "snapshotHeight", minimum=64)
        if snapshot_width != width or snapshot_height != height:
            _fail(f"{name}: snapshot dimensions must match case dimensions {width}x{height}")
        before_path = out / f"distortion_{name}_before.png"
        after_path = out / f"distortion_{name}_after.png"
        before_width, before_height, before = parse_png(before_path)
        after_width, after_height, after = parse_png(after_path)
        if (before_width, before_height) != (width, height) or (after_width, after_height) != (width, height):
            _fail(f"{name}: capture PNG dimensions must match reported {width}x{height}")
        measured = _image_metrics(before, after, width)
        if measured[0] != entry["changedPixels"]:
            _fail(f"{name}: changedPixels report {entry['changedPixels']} does not match PNG measurement {measured[0]}")
        if measured[1] != entry["foregroundPixels"]:
            _fail(f"{name}: foregroundPixels report {entry['foregroundPixels']} does not match PNG measurement {measured[1]}")
        if measured[2] != entry["foregroundChangedPixels"]:
            _fail(f"{name}: foregroundChangedPixels report does not match PNG measurement {measured[2]}")
        if measured[3] != entry["leakedForegroundPixels"]:
            _fail(f"{name}: leakedForegroundPixels report does not match PNG measurement {measured[3]}")
        if measured[4] != entry["interiorChangedPixels"]:
            _fail(f"{name}: interiorChangedPixels report does not match PNG measurement {measured[4]}")
        if measured[5] != entry["boundaryChangedPixels"]:
            _fail(f"{name}: boundaryChangedPixels report does not match PNG measurement {measured[5]}")

    if cases["resize"]["width"] == cases["multi"]["width"] and cases["resize"]["height"] == cases["multi"]["height"]:
        _fail("resize case dimensions must differ from multi case dimensions")
    lifecycle = data.get("lifecycle")
    if not isinstance(lifecycle, dict):
        _fail("Missing lifecycle object")
    for key in ("resizeObserved", "resetReleasedSnapshot", "guiSentinelDrawn", "shutdownCleanup"):
        if lifecycle.get(key) is not True:
            _fail(f"lifecycle.{key} must be true")

    gui_path = out / GUI_CAPTURE
    gui_width, gui_height, gui_pixels = parse_png(gui_path)
    if gui_width < 64 or gui_height < 64:
        _fail("GUI capture dimensions must be at least 64x64")
    blue = _pixel(gui_pixels, 10 * gui_width + 10)
    white = _pixel(gui_pixels, 15 * gui_width + 15)
    if not (blue[0] <= 30 and blue[1] <= 30 and blue[2] >= 220):
        _fail("GUI capture is missing the blue outer sentinel at (10,10)")
    if not all(channel >= 220 for channel in white):
        _fail("GUI capture is missing the white inner sentinel at (15,15)")


def _fresh_output_dir(output_root: Path) -> Path:
    output_root.mkdir(parents=True, exist_ok=True)
    return Path(tempfile.mkdtemp(prefix="run-", dir=output_root))


def _java_argfile_tokens(contents: str) -> list[tuple[str, str]]:
    """Return (raw Java-argfile token, decoded value), preserving quoted paths."""
    result = []
    i = 0
    while i < len(contents):
        while i < len(contents) and contents[i].isspace():
            i += 1
        if i >= len(contents):
            break
        if contents[i] == "#":
            newline = contents.find("\n", i)
            i = len(contents) if newline < 0 else newline + 1
            continue
        raw = []
        decoded = []
        quoted = False
        while i < len(contents):
            char = contents[i]
            if char == '"':
                raw.append(char)
                quoted = not quoted
                i += 1
            elif char.isspace() and not quoted:
                break
            elif char == "\\" and quoted and i + 1 < len(contents) and contents[i + 1] in ('"', "\\"):
                raw.extend((char, contents[i + 1]))
                decoded.append(contents[i + 1])
                i += 2
            else:
                raw.append(char)
                decoded.append(char)
                i += 1
        if quoted:
            _fail("Unterminated double quote in clientRunProgramArgs.txt")
        result.append(("".join(raw), "".join(decoded)))
    return result


def _normalize_program_args(contents: str) -> str:
    tokens = _java_argfile_tokens(contents)
    override_options = {"--username", "--quickPlaySingleplayer", "--width", "--height"}
    preserved = []
    index = 0
    while index < len(tokens):
        raw, decoded = tokens[index]
        if decoded in override_options:
            index += 2 if index + 1 < len(tokens) else 1
            continue
        preserved.append(raw)
        index += 1
    preserved.extend(("--quickPlaySingleplayer", "probe-world", "--username", "VfxDistProbe",
                      "--width", "1280", "--height", "800"))
    return "\n".join(preserved) + "\n"


def _validate_launch_prerequisites() -> tuple[Path, list[Path]]:
    probe_class = ROOT / "runtime/build/classes/java/probe/dev/vdfrunrender/render/DistortionProductionRenderProbe.class"
    moddev = ROOT / "runtime/build/moddev"
    artifacts = [moddev / name for name in ("clientRunClasspath.txt", "clientRunVmArgs.txt", "clientRunProgramArgs.txt")]
    missing = [path for path in [probe_class, *artifacts] if not path.is_file()]
    world = ROOT / "run-world-probe/saves/probe-world"
    if not world.is_dir():
        missing.append(world)
    if missing:
        _fail("Prepare the distortion probe first; missing: " + ", ".join(str(path) for path in missing))
    return moddev, artifacts


def run_client(out: Path, timeout: int) -> dict:
    moddev, required = _validate_launch_prerequisites()
    java = find_java_21()
    program_args = _normalize_program_args(required[2].read_text(encoding="utf-8"))
    args_file = out / "client-args.txt"
    args_file.write_text(program_args, encoding="utf-8")
    folders = ";".join("vdfrunrender%%" + str(ROOT / part) for part in (
        "runtime/build/classes/java/main", "runtime/build/resources/main",
        "runtime/build/generated/coreClasses", "runtime/build/classes/java/probe"))
    env = os.environ.copy()
    temp_dir = (ROOT / ".tmp").as_posix()
    env["JAVA_TOOL_OPTIONS"] = f"-Djdk.net.unixdomain.tmpdir={temp_dir} -Djava.io.tmpdir={temp_dir}"
    property_name = "vdfrunrender.distortionProbe"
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
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--timeout", type=int, default=180)
    parser.add_argument("--output-root", default="runtime/build/reports/distortion-probe")
    parser.add_argument("--verify-only", metavar="RUN_DIR", help="Verify an existing run directory without discovering Java")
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
        verify_result(out, data, require_default_admission=False)
        print(f"Distortion probe report accepted; visual acceptance remains pending review: {out}")
        return
    output_root = Path(args.output_root)
    if not output_root.is_absolute():
        output_root = ROOT / output_root
    out = _fresh_output_dir(output_root)
    print(f"Starting real-client distortion probe in isolated run directory: {out}", flush=True)
    data = run_client(out, args.timeout)
    verify_result(out, data)
    print(f"Distortion probe report accepted; visual acceptance remains pending review: {out}", flush=True)


if __name__ == "__main__":
    main()
