import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import struct
import subprocess
import importlib.util as _ilu
_spec=_ilu.spec_from_file_location('launcher_common', __import__('pathlib').Path(__file__).resolve().parents[1]/'tools'/'launcher_common.py')
_lc=_ilu.module_from_spec(_spec);_spec.loader.exec_module(_lc)
import sys
import time
import zlib

def sha256_file(path: Path):
    if not path.exists():
        return None
    h = hashlib.sha256()
    h.update(path.read_bytes())
    return h.hexdigest()

def paths_refer_to_same_location(left: Path, right: Path):
    left_key = os.path.normcase(os.path.normpath(os.path.realpath(left)))
    right_key = os.path.normcase(os.path.normpath(os.path.realpath(right)))
    if left_key == right_key:
        return True
    if left.exists() and right.exists():
        try:
            return os.path.samefile(left, right)
        except OSError:
            return False
    return False

def parse_png(path):
    data = path.read_bytes()
    if not (data[:8] == b'\x89PNG\r\n\x1a\n'):
        raise AssertionError(f"Invalid PNG signature in {path}")
    pos = 8
    idat = bytearray()
    w = h = ct = None
    while pos < len(data):
        l, t = struct.unpack('>I4s', data[pos:pos+8])
        pos += 8
        d = data[pos:pos+l]
        pos += l + 4
        if t == b'IHDR':
            w, h, bd, ct = struct.unpack('>IIBB', d[:10])
        elif t == b'IDAT':
            idat.extend(d)
        elif t == b'IEND':
            break
    raw = zlib.decompress(bytes(idat))
    bpp = 4 if ct == 6 else (3 if ct == 2 else 1)
    stride = 1 + w * bpp
    pixels = bytearray(w * h * 4)
    prev = bytearray(w * bpp)
    for y in range(h):
        line = raw[y*stride:(y+1)*stride]
        filter_type = line[0]
        cur = bytearray(line[1:])
        if filter_type == 1:
            for i in range(bpp, len(cur)): cur[i] = (cur[i] + cur[i-bpp]) & 0xff
        elif filter_type == 2:
            for i in range(len(cur)): cur[i] = (cur[i] + prev[i]) & 0xff
        elif filter_type == 3:
            for i in range(len(cur)):
                left = cur[i-bpp] if i >= bpp else 0
                cur[i] = (cur[i] + (left + prev[i]) // 2) & 0xff
        elif filter_type == 4:
            for i in range(len(cur)):
                a = cur[i-bpp] if i >= bpp else 0
                b = prev[i]
                c = prev[i-bpp] if i >= bpp else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pr = a if pa <= pb and pa <= pc else (b if pb <= pc else c)
                cur[i] = (cur[i] + pr) & 0xff
        prev = cur
        for x in range(w):
            idx = (y * w + x) * 4
            cidx = x * bpp
            if bpp == 4:
                pixels[idx:idx+4] = cur[cidx:cidx+4]
            elif bpp == 3:
                pixels[idx:idx+3] = cur[cidx:cidx+3]
                pixels[idx+3] = 255
    return w, h, pixels

def write_png_rgba(path, width, height, pixels):
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        raw.extend(pixels[y*width*4 : (y+1)*width*4])
    compressed = zlib.compress(bytes(raw))
    def chunk(chunk_type, chunk_data):
        return struct.pack('>I', len(chunk_data)) + chunk_type + chunk_data + struct.pack('>I', zlib.crc32(chunk_type + chunk_data) & 0xffffffff)
    ihdr_data = struct.pack('>IIBBBBB', width, height, 8, 6, 0, 0, 0)
    png_data = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', ihdr_data) + chunk(b'IDAT', compressed) + chunk(b'IEND', b'')
    path.write_bytes(png_data)

def save_image_diff(base_path, cur_path, diff_path):
    w1, h1, px1 = parse_png(base_path)
    w2, h2, px2 = parse_png(cur_path)
    if not ((w1, h1) == (w2, h2)):
        raise AssertionError(f"Dimensions mismatch for {base_path} and {cur_path}: {(w1, h1)} vs {(w2, h2)}")
    diff_pixels = bytearray(w1 * h1 * 4)
    changed = 0
    for i in range(0, len(px1), 4):
        dr = abs(px1[i] - px2[i])
        dg = abs(px1[i+1] - px2[i+1])
        db = abs(px1[i+2] - px2[i+2])
        da = abs(px1[i+3] - px2[i+3])
        if dr > 0 or dg > 0 or db > 0 or da > 0:
            changed += 1
            diff_pixels[i] = min(255, dr * 10 + 50)
            diff_pixels[i+1] = min(255, dg * 10)
            diff_pixels[i+2] = min(255, db * 10)
            diff_pixels[i+3] = 255
        else:
            diff_pixels[i] = 0
            diff_pixels[i+1] = 0
            diff_pixels[i+2] = 0
            diff_pixels[i+3] = 255
    write_png_rgba(diff_path, w1, h1, diff_pixels)
    return changed

def assert_numeric_equal(val1, val2, path=""):
    if isinstance(val1, bool) or isinstance(val2, bool):
        if not (type(val1) is bool and type(val2) is bool and val1 == val2):
            raise AssertionError(f"Type/value mismatch at {path}: {type(val1).__name__} {val1!r} vs "
            f"{type(val2).__name__} {val2!r}")
    elif isinstance(val1, dict) and isinstance(val2, dict):
        if not (set(val1.keys()) == set(val2.keys())):
            raise AssertionError(f"Key mismatch at {path}: {val1.keys()} vs {val2.keys()}")
        for k in val1:
            assert_numeric_equal(val1[k], val2[k], f"{path}.{k}")
    elif isinstance(val1, list) and isinstance(val2, list):
        if not (len(val1) == len(val2)):
            raise AssertionError(f"Length mismatch at {path}: {len(val1)} vs {len(val2)}")
        for i, (item1, item2) in enumerate(zip(val1, val2)):
            assert_numeric_equal(item1, item2, f"{path}[{i}]")
    elif isinstance(val1, (int, float)) and isinstance(val2, (int, float)):
        if not (abs(float(val1) - float(val2)) <= 1e-12):
            raise AssertionError(f"Float mismatch at {path}: {val1} vs {val2}")
    else:
        if not (type(val1) is type(val2)):
            raise AssertionError(f"Type mismatch at {path}: {type(val1).__name__} vs {type(val2).__name__}")
        if not (val1 == val2):
            raise AssertionError(f"Value mismatch at {path}: {val1} vs {val2}")

WAKE_CONFIG_CASES = {
    "default": (2.0, 2.6, .02, .42, .19, .53),
    "compact": (1.4, 1.8, .02, .25, .05, .30),
    "wide": (2.0, 3.5, .02, .60, .19, .90),
    "lingering": (2.0, 2.6, .02, .42, .40, 1.40),
}


def verify_wake_config_artifacts(out_dir, result):
    # Required phase-2 evidence must fail closed, including when an older probe
    # binary produces only the phase-1 captures.
    for name in ("compact", "wide", "lingering"):
        for view in ("side", "tunnel"):
            path = out_dir / f"variant-{name}-{view}.png"
            if not (path.is_file()):
                raise AssertionError(f"Missing showcase image: {path.name}")
            width, height, pixels = parse_png(path)
            background = pixels[:3]
            visible = sum(sum(abs(pixels[i+c] - background[c]) for c in range(3)) > 12
                          for i in range(0, width * height * 4, 4))
            if not (visible > 0):
                raise AssertionError(f"Empty showcase image: {path.name}")
            views = result.get("variants", {}).get(name, {}).get("views", {})
            if not (type(views.get(view)) is int and views[view] > 0):
                raise AssertionError(f"Missing visible {name}.{view} capture")

    # These two radius variants must visibly differ at the shared .30s capture.
    # Lingering intentionally matches default geometry/alpha until its later fade.
    base_tunnel = parse_png(out_dir / "tunnel.png")
    for name in ("compact", "wide"):
        variant = parse_png(out_dir / f"variant-{name}-tunnel.png")
        if not (variant[:2] == base_tunnel[:2]):
            raise AssertionError(f"{name} capture dimensions differ")
        if not (variant[2] != base_tunnel[2]):
            raise AssertionError(f"{name} tunnel image unchanged from default")

    telemetry_file = out_dir / "wake-config-telemetry.json"
    if not (telemetry_file.is_file()):
        raise AssertionError("Missing wake-config-telemetry.json")
    data = json.loads(telemetry_file.read_text(encoding="utf-8"))

    def smooth(lo, hi, value):
        t = min(1.0, max(0.0, (value - lo) / (hi - lo)))
        return t * t * (3.0 - 2.0 * t)

    for name, values in WAKE_CONFIG_CASES.items():
        if not (name in data):
            raise AssertionError(f"Missing case {name} in telemetry")
        case = data[name]
        radius_start, radius_end, expansion_start, expansion_end, fade_start, fade_end = values
        expected_spec = dict(zip(("wakeRadiusStartRatio", "wakeRadiusEndRatio",
            "wakeExpansionStartSeconds", "wakeExpansionEndSeconds",
            "wakeFadeStartAfterFlightSeconds", "wakeFadeEndAfterFlightSeconds"), values))
        expected_spec.update(wakeCount=8, sheathFrontRatio=.49/.42, sheathRearRatio=.74/.42,
                             sheathRadiusScale=1.0, sheathOpacityScale=1.0)
        assert_numeric_equal(expected_spec, case["spec"], f"{name}.spec")
        assert_numeric_equal(dict(flightEndTime=.16, fadeStartTime=.16+fade_start,
            wakeFadeEndTime=.16+fade_end, sheathEndTime=.17, endTime=.16+fade_end),
            case["deadlines"], f"{name}.deadlines")
        expected_ages = (.12, .30, .52, .80, .16 + fade_end + .05)
        if not (len(case["samples"]) == len(expected_ages)):
            raise AssertionError(f"{name}: missing sample ages")
        for sample, age in zip(case["samples"], expected_ages):
            prefix = f"{name}.samples[{age}]"
            assert_numeric_equal(age, sample["age"], prefix+".age")
            fade = 1.0 - smooth(.16+fade_start, .16+fade_end, age)
            assert_numeric_equal(fade, sample["wakeFade"], prefix+".wakeFade")
            assert_numeric_equal(age <= .17, sample["sheathActive"], prefix+".sheathActive")
            if not (len(sample["wakes"]) == 8):
                raise AssertionError(f"{prefix}: wrong wake count")
            visible_caps = 0
            for i, wake in enumerate(sample["wakes"]):
                birth = .16 * i / 7
                cap_age = age - birth
                active = cap_age >= 0.0
                expansion = smooth(expansion_start, expansion_end, max(0.0, cap_age))
                opacity = .24 * smooth(0.0, .018, cap_age) * fade if active else 0.0
                expected = dict(wake=i, birthTime=birth, distance=12.0*i/7, age=cap_age,
                    active=active, radius=.42*(radius_start+(radius_end-radius_start)*expansion) if active else 0.0,
                    depth=.30+.18*expansion if active else 0.0, opacity=opacity)
                assert_numeric_equal(expected, wake, prefix+f".wakes[{i}]")
                visible_caps += opacity > 0.0
            # 11 triangles per sector, 28 sectors/cap; 20*36 sheath triangles.
            cost = 308 * visible_caps + (720 if age <= .17 else 0)
            assert_numeric_equal(cost, sample["primitiveCost"], prefix+".primitiveCost")
            assert_numeric_equal(3*cost, sample["vertexCost"], prefix+".vertexCost")
            bounds = sample["bounds"]
            assert_numeric_equal(cost == 0, bounds["empty"], prefix+".bounds.empty")
            if cost:
                for axis in "XYZ":
                    low, high = bounds["min"+axis], bounds["max"+axis]
                    if not (type(low) in (int, float) and type(high) in (int, float)):
                        raise AssertionError(prefix+".bounds")
                    if not (math.isfinite(low) and math.isfinite(high) and low <= high):
                        raise AssertionError(prefix+".bounds")
    print("[VERIFY] Required showcase captures, 11-field specs, deadlines, geometry, alpha, costs and bounds verified.", flush=True)


GROUND_CONFIG_CASES = {
    "default": (True, 1.0, 1.0, 1.0, 2.50),
    "noGround": (False, 1.0, 1.0, 1.0, 2.50),
    "soft": (True, 0.75, 0.5, 0.6, 1.0),
    "heavy": (True, 1.5, 1.8, 1.2, 4.0),
    "longRecovery": (True, 1.0, 1.0, 1.0, 8.0),
}


GROUND_IMAGE_CASES = {
    "noGround": ("variant-noground.png", 0.55, None, None),
    "soft": ("variant-soft.png", 0.55, "variant-noground.png", 0.55),
    "heavy": ("variant-heavy.png", 0.55, "variant-noground.png", 0.55),
    "longRecovery": ("variant-longrecovery.png", 3.0, "variant-noground-tail.png", 3.0),
}
GROUND_SAMPLE_AGES = (0.20, 0.55, 1.0, 3.0, 8.3)
GROUND_BASE_RADIUS = 0.42
GROUND_RECOVERY_SECONDS = 2.50


def _visible_pixels(width, height, pixels):
    background = pixels[:3]
    return sum(
        sum(abs(pixels[i + c] - background[c]) for c in range(3)) > 12
        for i in range(0, width * height * 4, 4)
    )


def _different_pixels(left, right):
    lw, lh, lp = left
    rw, rh, rp = right
    if not ((lw, lh) == (rw, rh)):
        raise AssertionError("Ground comparison image dimensions differ")
    return sum(
        sum(abs(lp[i + c] - rp[i + c]) for c in range(3)) > 12
        for i in range(0, lw * lh * 4, 4)
    )


def _finite_number(value, label):
    if not (type(value) in (int, float) and math.isfinite(value)):
        raise AssertionError(f"{label} must be finite numeric")
    return float(value)


def verify_ground_config_artifacts(out_dir, result):
    ground_views = result.get("groundVariants")
    if not (isinstance(ground_views, dict)):
        raise AssertionError("Missing groundVariants image metadata")
    decoded = {}
    for case_name, (image_name, age, reference_name, reference_age) in GROUND_IMAGE_CASES.items():
        path = out_dir / image_name
        if not (path.is_file()):
            raise AssertionError(f"Missing ground showcase image: {image_name}")
        width, height, pixels = parse_png(path)
        if not (width > 0 and height > 0):
            raise AssertionError(f"Invalid dimensions for {image_name}")
        visible = _visible_pixels(width, height, pixels)
        decoded[image_name] = (width, height, pixels)
        meta = ground_views.get(case_name)
        if not (isinstance(meta, dict)):
            raise AssertionError(f"Missing ground image metadata for {case_name}")
        if not (meta.get("view") == image_name):
            raise AssertionError(f"ground.{case_name}: wrong view metadata")
        if not (math.isclose(_finite_number(meta.get("age"), f"groundVariants.{case_name}.age"), age, abs_tol=1e-9)):
            raise AssertionError(f"ground.{case_name}: wrong capture age")
        if not (meta.get("pixels") == visible):
            raise AssertionError(f"ground.{case_name}: pixel metadata does not match {image_name}")
        if reference_name is not None:
            reference_path = out_dir / reference_name
            if not (reference_path.is_file()):
                raise AssertionError(f"Missing matched ground reference image: {reference_name}")
            reference = decoded.get(reference_name)
            if reference is None:
                rw, rh, rp = parse_png(reference_path)
                reference = decoded[reference_name] = (rw, rh, rp)
            if not (math.isclose(_finite_number(meta.get("referenceAge"),
                                               f"groundVariants.{case_name}.referenceAge"),
                                reference_age, abs_tol=1e-9)):
                raise AssertionError(f"ground.{case_name}: reference age mismatch")
            if not (meta.get("referenceView") == reference_name):
                raise AssertionError(f"ground.{case_name}: wrong reference image metadata")
            difference = _different_pixels(decoded[image_name], reference)
            if not (difference > 0):
                raise AssertionError(f"ground.{case_name}: no ground difference from age-matched NoGround image")
            if not (meta.get("differencePixels") == difference):
                raise AssertionError(f"ground.{case_name}: pixel-difference metadata mismatch")
        else:
            if not (visible > 0):
                raise AssertionError("NoGround .55s reference should preserve the air-only sphere/wake image")

    no_ground_tail_name = "variant-noground-tail.png"
    no_ground_tail_path = out_dir / no_ground_tail_name
    if not (no_ground_tail_path.is_file()):
        raise AssertionError(f"Missing age-matched NoGround tail reference: {no_ground_tail_name}")
    tail_width, tail_height, tail_pixels = parse_png(no_ground_tail_path)
    if not ((tail_width, tail_height) == (decoded["variant-longrecovery.png"][0], decoded["variant-longrecovery.png"][1])):
        raise AssertionError("LongRecovery and NoGround tail image dimensions differ")
    if not (_visible_pixels(tail_width, tail_height, tail_pixels) == 0):
        raise AssertionError("NoGround 3.0s tail reference contains visible air geometry; it cannot isolate the ground overlay")
    decoded[no_ground_tail_name] = (tail_width, tail_height, tail_pixels)

    telemetry_file = out_dir / "ground-config-telemetry.json"
    if not (telemetry_file.is_file()):
        raise AssertionError("Missing ground-config-telemetry.json")
    data = json.loads(telemetry_file.read_text(encoding="utf-8"))
    default_ground = out_dir / "ground.png"
    if not (default_ground.is_file()):
        raise AssertionError("Missing default near-ground capture: ground.png")
    default_width, default_height, default_pixels = parse_png(default_ground)
    default_visible = _visible_pixels(default_width, default_height, default_pixels)
    if not (result.get("views", {}).get("ground") == default_visible):
        raise AssertionError("Default ground pixel metadata mismatch")
    if not (data.get("default", {}).get("pixels") == default_visible):
        raise AssertionError("ground.default pixel telemetry mismatch")
    for case_name, (image_name, _, _, _) in GROUND_IMAGE_CASES.items():
        actual = data.get(case_name, {}).get("pixels")
        expected = ground_views[case_name].get("pixels")
        if not (type(actual) is int and actual == expected):
            raise AssertionError(f"ground.{case_name}: pixel metadata mismatch")

    wake_file = out_dir / "wake-config-telemetry.json"
    if not (wake_file.is_file()):
        raise AssertionError("Missing wake-config-telemetry.json for air deadline comparison")
    wake_data = json.loads(wake_file.read_text(encoding="utf-8"))
    expected_air_end = _finite_number(wake_data["default"]["deadlines"]["endTime"],
                                      "wake-config-telemetry.default.endTime")

    for name, values in GROUND_CONFIG_CASES.items():
        if not (name in data):
            raise AssertionError(f"Missing case {name} in ground telemetry")
        case = data[name]
        enabled, width_scale, relief_scale, opacity_scale, recovery = values
        expected_spec = {
            "enabled": enabled,
            "widthScale": width_scale,
            "surfaceReliefScale": relief_scale,
            "opacityScale": opacity_scale,
            "recoverySeconds": recovery,
        }
        assert_numeric_equal(expected_spec, case["spec"], f"ground.{name}.spec")
        station_count = case.get("stationCount")
        cross_samples = case.get("crossSamples")
        if not (type(station_count) is int and station_count >= 0):
            raise AssertionError(f"ground.{name}: invalid stationCount")
        if not (type(cross_samples) is int and cross_samples == 5):
            raise AssertionError(f"ground.{name}: invalid crossSamples")
        setup_calls = case.get("samplerCallsAtSetup")
        after_calls = case.get("samplerCallsAfterSetup")
        if not (type(setup_calls) is int and setup_calls == station_count * cross_samples):
            raise AssertionError(f"ground.{name}: samplerCallsAtSetup must match measured stationCount x crossSamples")
        if not (type(after_calls) is int and after_calls == 0):
            raise AssertionError(f"ground.{name}: sampler called after setup")
        if not enabled:
            if not (setup_calls == 0):
                raise AssertionError(f"ground.{name}: disabled ground called sampler at setup")
            if not (case.get("validSegments") == 0):
                raise AssertionError(f"ground.{name}: disabled ground has valid segments")
        else:
            if not (setup_calls > 0):
                raise AssertionError(f"ground.{name}: missing sampler calls at setup")
            if not (case.get("validSegments", 0) > 0):
                raise AssertionError(f"ground.{name}: missing valid segments")

        width = _finite_number(case.get("width"), f"ground.{name}.width")
        time_scale = _finite_number(case.get("timeScale"), f"ground.{name}.timeScale")
        expected_width = GROUND_BASE_RADIUS * 2.2 * width_scale if enabled else 0.0
        expected_time_scale = GROUND_RECOVERY_SECONDS / recovery if enabled else 1.0
        if not (math.isclose(width, expected_width, rel_tol=0.0, abs_tol=1e-9)):
            raise AssertionError(f"ground.{name}: expected width={expected_width}, got {width}")
        if not (math.isclose(time_scale, expected_time_scale, rel_tol=0.0, abs_tol=1e-9)):
            raise AssertionError(f"ground.{name}: expected timeScale={expected_time_scale}, got {time_scale}")

        # Check deadlines
        deadlines = case.get("deadlines", {})
        if not ("flightEndTime" in deadlines and "airEndTime" in deadlines and "groundEndTime" in deadlines):
            raise AssertionError()
        flight_end = _finite_number(deadlines["flightEndTime"], f"ground.{name}.flightEndTime")
        air_end = _finite_number(deadlines["airEndTime"], f"ground.{name}.airEndTime")
        ground_end = _finite_number(deadlines["groundEndTime"], f"ground.{name}.groundEndTime")
        last_valid_station_birth = _finite_number(case.get("lastValidStationBirthTime"),
                                                  f"ground.{name}.lastValidStationBirthTime")
        if not (math.isclose(air_end, expected_air_end, rel_tol=0.0, abs_tol=1e-9)):
            raise AssertionError(f"ground.{name}: airEndTime diverges from resolved air profile")
        if enabled:
            if not (0.0 < last_valid_station_birth <= flight_end + 1e-9):
                raise AssertionError(f"ground.{name}: lastValidStationBirthTime must be within the flown track")
            expected_ground_end = max(flight_end, last_valid_station_birth + recovery)
            if not (math.isclose(ground_end, expected_ground_end, rel_tol=0.0, abs_tol=1e-9)):
                raise AssertionError(f"ground.{name}: expected groundEndTime={expected_ground_end}, got {ground_end}")
        else:
            if not (last_valid_station_birth == 0.0):
                raise AssertionError(f"ground.{name}: disabled ground must not report a valid station birth time")
            if not (ground_end == 0.0):
                raise AssertionError(f"ground.{name}: disabled ground must have zero end time")

        # Check samples
        samples = case.get("samples", [])
        if not (len(samples) == len(GROUND_SAMPLE_AGES)):
            raise AssertionError(f"ground.{name}: expected {len(GROUND_SAMPLE_AGES)} samples")
        for s, age in zip(samples, GROUND_SAMPLE_AGES):
            prefix = f"ground.{name}.samples[{age}]"
            assert_numeric_equal(age, s["age"], prefix + ".age")
            cost = s["vertexCost"]
            bounds = s["bounds"]
            active = enabled and width_scale > 0.0 and opacity_scale > 0.0 and age < ground_end
            if not (s.get("active") is active):
                raise AssertionError(f"{prefix}: active flag disagrees with ground deadline")
            vertices = s.get("emittedVertices")
            if not (type(vertices) is int and vertices >= 0):
                raise AssertionError(f"{prefix}: missing or invalid emittedVertices")
            emitted_bounds = s.get("emittedBounds")
            alpha = s.get("emittedAlpha")
            if not (isinstance(emitted_bounds, dict) and isinstance(alpha, dict)):
                raise AssertionError(f"{prefix}: missing emitted geometry telemetry")
            alpha_empty = alpha.get("empty")
            if not (type(alpha_empty) is bool):
                raise AssertionError(f"{prefix}: invalid emittedAlpha.empty")
            min_alpha = _finite_number(alpha.get("min"), prefix + ".emittedAlpha.min")
            max_alpha = _finite_number(alpha.get("max"), prefix + ".emittedAlpha.max")
            if not (0.0 <= min_alpha <= max_alpha <= 1.0):
                raise AssertionError(f"{prefix}: emitted alpha range out of bounds")
            if not active:
                if not (cost == 0):
                    raise AssertionError(f"{prefix}: expected 0 cost, got {cost}")
                if not (bounds["empty"] is True):
                    raise AssertionError(f"{prefix}: expected empty bounds")
                if not (vertices == 0 and emitted_bounds.get("empty") is True):
                    raise AssertionError(f"{prefix}: expected no emitted vertices")
                if not (alpha_empty is True and min_alpha == max_alpha == 0.0):
                    raise AssertionError(f"{prefix}: expected empty alpha range")
            else:
                if not (cost > 0):
                    raise AssertionError(f"{prefix}: expected positive cost")
                if not (vertices > 0 and vertices % 3 == 0):
                    raise AssertionError(f"{prefix}: actual emitted vertex count must be triangles")
                if not (vertices <= cost):
                    raise AssertionError(f"{prefix}: actual emitted vertex count exceeds vertexCost budget")
                if not (bounds["empty"] is False):
                    raise AssertionError(f"{prefix}: expected non-empty bounds")
                if not (emitted_bounds.get("empty") is False):
                    raise AssertionError(f"{prefix}: expected actual emitted bounds")
                if not (alpha_empty is False and max_alpha > 0.0):
                    raise AssertionError(f"{prefix}: expected visible emitted alpha")
                for axis in "XYZ":
                    low, high = bounds["min" + axis], bounds["max" + axis]
                    if not (type(low) in (int, float) and type(high) in (int, float)):
                        raise AssertionError(prefix + ".bounds")
                    if not (math.isfinite(low) and math.isfinite(high) and low <= high):
                        raise AssertionError(prefix + ".bounds")
                    emitted_low = _finite_number(emitted_bounds.get("min" + axis), prefix + ".emittedBounds")
                    emitted_high = _finite_number(emitted_bounds.get("max" + axis), prefix + ".emittedBounds")
                    if not (low <= emitted_low + 1e-4 and emitted_high <= high + 1e-4):
                        raise AssertionError(f"{prefix}: culling bounds do not contain actual emitted bounds")

        lifecycle = case.get("managerLifecycle")
        if not (isinstance(lifecycle, dict)):
            raise AssertionError(f"ground.{name}: missing manager lifecycle report")
        for flag in ("localManager", "activeAtStart", "activeBeforeDeadline", "pausedActive",
                     "pausedEffectTimeStable", "activeAfterResume", "removedAfterDeadline",
                     "effectFinishedAfterRemoval"):
            if not (lifecycle.get(flag) is True):
                raise AssertionError(f"ground.{name}: manager lifecycle {flag} was not verified")
        manager_end = max(air_end, ground_end)
        expected_manager_end = _finite_number(lifecycle.get("expectedEndTime"),
                                              f"ground.{name}.managerLifecycle.expectedEndTime")
        before_pause_age = _finite_number(lifecycle.get("beforePauseEffectTime"),
                                          f"ground.{name}.managerLifecycle.beforePauseEffectTime")
        removed_age = _finite_number(lifecycle.get("removedEffectTime"),
                                     f"ground.{name}.managerLifecycle.removedEffectTime")
        if not (math.isclose(expected_manager_end, manager_end, rel_tol=0.0, abs_tol=1e-9)):
            raise AssertionError(f"ground.{name}: manager expectedEndTime disagrees with air/ground deadlines")
        if not (0.0 <= manager_end - before_pause_age <= 0.10 + 1e-9):
            raise AssertionError(f"ground.{name}: manager did not remain active near its deadline before pause")
        if not (removed_age >= manager_end - 1e-9):
            raise AssertionError(f"ground.{name}: manager removed before its deadline")
        if not (removed_age - manager_end <= 0.10 + 1e-9):
            raise AssertionError(f"ground.{name}: manager removal lag exceeds one tick")
        if not (lifecycle.get("managerFailureCount") == 0):
            raise AssertionError(f"ground.{name}: managerFailureCount must be zero")
        if not (lifecycle.get("samplerCallsAtSetup") == setup_calls):
            raise AssertionError(f"ground.{name}: manager setup sampler count mismatch")
        if not (lifecycle.get("samplerCallsAfterLifecycle") == setup_calls):
            raise AssertionError(f"ground.{name}: sampler called during manager ticks")

    stop_control = data.get("stopControl")
    if not (isinstance(stop_control, dict)):
        raise AssertionError("Missing real manager Stop control evidence")
    for flag in ("activeBeforeStop", "removedByStopAll", "finishedAfterStopAll"):
        if not (stop_control.get(flag) is True):
            raise AssertionError(f"manager Stop control missing {flag}")
    if not (stop_control.get("managerFailureCount") == 0):
        raise AssertionError("Stop control manager recorded a failure")

    print("[VERIFY] Ground image differences, measured sampler calls, emitted geometry, deadlines and manager lifecycle verified.", flush=True)


def main():
    parser = argparse.ArgumentParser(description="Real Client Sphere Aerodynamics Probe Launcher")
    parser.add_argument("--mode", choices=["baseline", "verify"], default="baseline")
    parser.add_argument("--output", default="runtime/build/reports/sphere-aerodynamics-probe")
    parser.add_argument("--baseline", default=None)
    args = parser.parse_args()

    root = Path(__file__).resolve().parents[1]
    out_dir = (root / args.output).resolve()

    baseline_dir = None
    if args.mode == "verify":
        if not args.baseline:
            parser.error("--baseline is required when --mode verify")
        baseline_dir = (root / args.baseline).resolve()
        if paths_refer_to_same_location(out_dir, baseline_dir):
            parser.error("--output and --baseline must resolve to different directories")
        if not baseline_dir.is_dir():
            parser.error(f"Baseline directory does not exist or is not a directory: {baseline_dir}")

    out_dir.mkdir(parents=True, exist_ok=True)

    # 1. Clean previous run outputs
    for name in ["result.json", "client.log", "side.png", "front.png", "chase.png",
                 "body-only.png", "tunnel.png", "air-fading.png", "air-faded.png",
                 "ground.png", "ground-tail.png", "variant-side.png", "variant-tunnel.png",
                 "variant-compact-side.png", "variant-compact-tunnel.png",
                 "variant-wide-side.png", "variant-wide-tunnel.png",
                 "variant-lingering-side.png", "variant-lingering-tunnel.png",
                 "variant-noground.png", "variant-noground-tail.png", "variant-soft.png", "variant-heavy.png", "variant-longrecovery.png", "ground-config-telemetry.json",
                 "numeric-baseline.json", "manifest.json", "wake-config-telemetry.json"]:
        (out_dir / name).unlink(missing_ok=True)

    # 2. Numeric baseline is generated directly by Java probe during client run.

    # 3. Output manifest SHA-256 hashes
    manifest_sources = {
        "Model.java": "src/core/java/dev/archetype/vfx/core/Model.java",
        "VdfComponentDecoder.java": "src/core/java/dev/archetype/vfx/core/definition/VdfComponentDecoder.java",
        "AirTunnelProfile.java": "src/core/java/dev/archetype/vfx/core/wake/AirTunnelProfile.java",
        "AirTunnelPlayback.java": "src/next/java/dev/vdfrunrender/runtime/AirTunnelPlayback.java",
        "GroundCompressionPlayback.java": "src/next/java/dev/vdfrunrender/runtime/GroundCompressionPlayback.java",
        "VdfRuntimeManager.java": "src/next/java/dev/vdfrunrender/runtime/VdfRuntimeManager.java",
        "VdfInstance.java": "src/next/java/dev/vdfrunrender/runtime/VdfInstance.java",
        "AirTunnelRenderer.java": "src/next/java/dev/vdfrunrender/render/AirTunnelRenderer.java",
        "GroundCompressionRenderer.java": "src/next/java/dev/vdfrunrender/render/GroundCompressionRenderer.java",
        "RenderQuality.java": "src/next/java/dev/vdfrunrender/render/RenderQuality.java",
        "aero_sphere.vdf.json": "src/next/resources/assets/vdfrunrender/vdf/audit/aero_sphere.vdf.json",
        "AirTunnelSpec.java": "src/core/java/dev/archetype/vfx/core/AirTunnelSpec.java",
        "GroundCompressionSpec.java": "src/core/java/dev/archetype/vfx/core/GroundCompressionSpec.java",
        "GroundCompressionMath.java": "src/core/java/dev/archetype/vfx/core/wake/GroundCompressionMath.java"
    }
    manifest_classes = {
        "AirTunnelProfile.class": "core/build/classes/java/main/dev/archetype/vfx/core/wake/AirTunnelProfile.class",
        "GroundCompressionMath.class": "core/build/classes/java/main/dev/archetype/vfx/core/wake/GroundCompressionMath.class",
        "GroundCompressionSpec.class": "core/build/classes/java/main/dev/archetype/vfx/core/GroundCompressionSpec.class",
        "AirTunnelRenderer.class": "runtime/build/classes/java/main/dev/vdfrunrender/render/AirTunnelRenderer.class",
        "GroundCompressionRenderer.class": "runtime/build/classes/java/main/dev/vdfrunrender/render/GroundCompressionRenderer.class",
        "AirTunnelPlayback.class": "runtime/build/classes/java/main/dev/vdfrunrender/runtime/AirTunnelPlayback.class",
        "GroundCompressionPlayback.class": "runtime/build/classes/java/main/dev/vdfrunrender/runtime/GroundCompressionPlayback.class",
        "VdfRuntimeManager.class": "runtime/build/classes/java/main/dev/vdfrunrender/runtime/VdfRuntimeManager.class",
        "VdfInstance.class": "runtime/build/classes/java/main/dev/vdfrunrender/runtime/VdfInstance.class",
        "SphereAerodynamicsRenderProbe.class": "runtime/build/classes/java/probe/dev/vdfrunrender/render/SphereAerodynamicsRenderProbe.class"
    }

    manifest = {
        "mode": args.mode,
        "timestamp": time.time(),
        "sources": {k: sha256_file(root / v) for k, v in manifest_sources.items()},
        "compiledClasses": {k: sha256_file(root / v) for k, v in manifest_classes.items()}
    }
    (out_dir / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")

    # 4. Set up client execution
    runtime = root / 'runtime/build/moddev'
    java = _lc.find_java_21()  # P3: checked JDK-21 discovery

    client_dir = root / 'run-world-probe'
    client_dir.mkdir(exist_ok=True)

    base = (runtime / 'clientRunProgramArgs.txt').read_text(encoding='utf-8')
    if '--quickPlaySingleplayer' not in base:
        base = base.strip() + '\n--quickPlaySingleplayer\nprobe-world\n--username\nVfxRenderProbe\n--width\n640\n--height\n480\n'

    args_file = out_dir / 'client-args.txt'
    args_file.write_text(base, encoding='utf-8')

    folders = ';'.join('vdfrunrender%%' + str(root / p) for p in [
        'runtime/build/classes/java/main',
        'runtime/build/resources/main',
        'runtime/build/generated/coreClasses',
        'runtime/build/classes/java/probe'
    ])

    env = os.environ.copy()
    env['JAVA_TOOL_OPTIONS'] = '-Djdk.net.unixdomain.tmpdir=D:/VFX-Test/VDF_RunRender_Next/.tmp -Djava.io.tmpdir=D:/VFX-Test/VDF_RunRender_Next/.tmp'

    # Pass the output directory property formatted with forward slashes
    out_dir_arg = str(out_dir).replace('\\', '/')
    command = [
        str(java),
        '@' + str(runtime / 'clientRunClasspath.txt'),
        '@' + str(runtime / 'clientRunVmArgs.txt'),
        '-Xmx1100M',
        '-Dvdfrunrender.sphereAerodynamicsProbe=true',
        f'-Dvdfrunrender.sphereAerodynamicsProbe.output={out_dir_arg}',
        '-Dfml.modFolders=' + folders,
        'net.neoforged.devlaunch.Main',
        '@' + str(args_file)
    ]

    print(f"[{args.mode.upper()}] Starting Real Client Sphere Aerodynamics Probe...", flush=True)
    with (out_dir / 'client.log').open('w', encoding='utf-8') as stream:
        process = subprocess.Popen(
            command,
            cwd=client_dir,
            env=env,
            stdout=stream,
            stderr=subprocess.STDOUT,
            creationflags=subprocess.CREATE_NO_WINDOW
        )
        print(f"Probe Minecraft Client PID {process.pid}", flush=True)
        try:
            start = time.monotonic()
            while process.poll() is None:
                if time.monotonic() - start > 150:
                    process.terminate()
                    raise RuntimeError("Sphere aerodynamics probe timed out after 150 seconds")
                time.sleep(1)

            print(f"Client exited with code {process.returncode}", flush=True)
            if process.returncode != 0:
                raise RuntimeError(f"Minecraft client probe failed with code {process.returncode}")

            res_file = out_dir / "result.json"
            if not (res_file.exists()):
                raise AssertionError(f"Missing probe result file: {res_file}")
            res_data = json.loads(res_file.read_text(encoding="utf-8"))
            if not (res_data.get("success") is True):
                raise AssertionError(f"Probe failed: {res_data.get('failure')}")

            # Verify all expected images
            expected_images = ["side.png", "front.png", "chase.png", "body-only.png",
                               "tunnel.png", "air-fading.png", "air-faded.png", "ground.png", "ground-tail.png"]
            for img_name in expected_images:
                img_path = out_dir / img_name
                if not (img_path.exists()):
                    raise AssertionError(f"Missing captured PNG: {img_name}")
                size = img_path.stat().st_size
                if not (size > 500):
                    raise AssertionError(f"PNG capture too small: {img_name} ({size} bytes)")

            print(f"[{args.mode.upper()}] Client captures ready: {res_data.get('views')}", flush=True)

            if args.mode == "verify":
                for img_name in ["variant-side.png", "variant-tunnel.png"]:
                    img_path = out_dir / img_name
                    if not (img_path.exists()):
                        raise AssertionError(f"Missing variant captured PNG: {img_name}")
                    size = img_path.stat().st_size
                    if not (size > 500):
                        raise AssertionError(f"Variant PNG capture too small: {img_name} ({size} bytes)")
                print(f"[VERIFY] Variant views verified: {res_data.get('variant')}", flush=True)

                verify_wake_config_artifacts(out_dir, res_data)
                verify_ground_config_artifacts(out_dir, res_data)

            if not ((out_dir / "numeric-baseline.json").exists()):
                raise AssertionError(f"Java probe did not generate numeric-baseline.json in {out_dir}")

            if args.mode == "verify":
                base_res = json.loads((baseline_dir / "result.json").read_text(encoding="utf-8"))
                
                # Check baseline telemetry vs verify telemetry
                if not (base_res.get("effect") == res_data.get("effect")):
                    raise AssertionError()
                if not (base_res.get("captureSettings") == res_data.get("captureSettings")):
                    raise AssertionError()
                
                # Verify numeric baseline generated directly by Java probe
                base_numeric = baseline_dir / "numeric-baseline.json"
                cur_numeric = out_dir / "numeric-baseline.json"
                if not (base_numeric.exists()):
                    raise AssertionError(f"Missing baseline numeric sampling: {base_numeric}")
                if not (cur_numeric.exists()):
                    raise AssertionError(f"Missing verify numeric sampling: {cur_numeric}")
                assert_numeric_equal(json.loads(base_numeric.read_text(encoding="utf-8")),
                                     json.loads(cur_numeric.read_text(encoding="utf-8")), "root")
                print("Numeric geometry baseline verified against Java runtime data with tolerance 1e-12.", flush=True)

                # Strict Image comparison & diff generation
                comparison_images = ["side.png", "front.png", "chase.png", "tunnel.png", "air-fading.png", "air-faded.png", "ground.png", "ground-tail.png"]
                failed_images = []
                for img_name in comparison_images:
                    base_img = baseline_dir / img_name
                    cur_img = out_dir / img_name
                    if not (base_img.exists()):
                        raise AssertionError(f"Missing baseline image: {base_img}")
                    if not (cur_img.exists()):
                        raise AssertionError(f"Missing verify image: {cur_img}")
                    b_bytes = base_img.read_bytes()
                    c_bytes = cur_img.read_bytes()
                    if b_bytes == c_bytes:
                        print(f"Image comparison {img_name}: IDENTICAL")
                    else:
                        diff_path = out_dir / f"diff-{img_name}"
                        diff_count = save_image_diff(base_img, cur_img, diff_path)
                        print(f"Image comparison {img_name}: DIFFERENT ({diff_count} pixels changed, saved diff to {diff_path})")
                        failed_images.append((img_name, diff_count, diff_path))

                if failed_images:
                    raise AssertionError(f"Baseline image comparison failed on {len(failed_images)} images: {failed_images}")
                print("Verification against baseline completed successfully (all images match baseline exactly).")

        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=15)
                except Exception:
                    process.kill()

if __name__ == "__main__":
    main()
