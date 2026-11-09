#!/usr/bin/env python3
"""
Real Client Fluid Droplet Cluster Probe Launcher & Verifier.

Exercises:
- 3D sphere droplet validation and rendering (water, oil, slime).
- Viscosity and surface tension divergence proof in simulation state.
- Solid surface contact with radius offset and center normalization.
- 4-stage lifecycle milestones: before hit, after hit/slide, mid-fade, and after expiration.
- Real OpenGL rendering with vanilla shaders (front and side views).
- VdfRuntimeManager lifecycle: Play -> Pause -> Resume -> Stop -> Natural Removal.
- Steady-state heap allocation audit.
"""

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


def allocation_profile_vm_args(enabled: bool):
    if not enabled:
        return []
    return ["-XX:-UseTLAB", "-Dvdfrunrender.fluidTraitsProbe.allocationProfile=true"]


def parse_png(path: Path):
    data = path.read_bytes()
    if not (data[:8] == b'\x89PNG\r\n\x1a\n'):
        raise AssertionError(f"Invalid PNG signature in {path}")
    pos = 8
    idat = bytearray()
    w = h = ct = None
    while pos < len(data):
        l, t = struct.unpack('>I4s', data[pos:pos + 8])
        pos += 8
        d = data[pos:pos + l]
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
        line = raw[y * stride:(y + 1) * stride]
        filter_type = line[0]
        cur = bytearray(line[1:])
        if filter_type == 1:
            for i in range(bpp, len(cur)):
                cur[i] = (cur[i] + cur[i - bpp]) & 0xff
        elif filter_type == 2:
            for i in range(len(cur)):
                cur[i] = (cur[i] + prev[i]) & 0xff
        elif filter_type == 3:
            for i in range(len(cur)):
                left = cur[i - bpp] if i >= bpp else 0
                cur[i] = (cur[i] + ((left + prev[i]) >> 1)) & 0xff
        elif filter_type == 4:
            for i in range(len(cur)):
                left = cur[i - bpp] if i >= bpp else 0
                above = prev[i]
                upper_left = prev[i - bpp] if i >= bpp else 0
                p = left + above - upper_left
                pa = abs(p - left)
                pb = abs(p - above)
                pc = abs(p - upper_left)
                pr = left if pa <= pb and pa <= pc else (above if pb <= pc else upper_left)
                cur[i] = (cur[i] + pr) & 0xff
        prev = cur
        for x in range(w):
            idx = (y * w + x) * 4
            if bpp == 4:
                pixels[idx:idx + 4] = cur[x * 4:x * 4 + 4]
            elif bpp == 3:
                pixels[idx:idx + 3] = cur[x * 3:x * 3 + 3]
                pixels[idx + 3] = 255
            else:
                g = cur[x]
                pixels[idx:idx + 3] = bytearray([g, g, g])
                pixels[idx + 3] = 255
    return w, h, pixels


def write_png_rgba(path: Path, width: int, height: int, pixels: bytearray):
    raw = bytearray()
    stride = width * 4
    for y in range(height):
        raw.append(0)
        raw.extend(pixels[y * stride:(y + 1) * stride])
    compressed = zlib.compress(bytes(raw))

    def chunk(chunk_type: bytes, data: bytes) -> bytes:
        return (
            struct.pack(">I", len(data))
            + chunk_type
            + data
            + struct.pack(">I", zlib.crc32(chunk_type + data) & 0xFFFFFFFF)
        )

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    png_bytes = (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", compressed)
        + chunk(b"IEND", b"")
    )
    path.write_bytes(png_bytes)


def count_visible_pixels(pixels: bytearray) -> int:
    background = pixels[:3]
    visible = 0
    for i in range(0, len(pixels), 4):
        diff = sum(abs(pixels[i + c] - background[c]) for c in range(3))
        if diff > 12:
            visible += 1
    return visible


EXPECTED_SPECS = {
    "water": {
        "viscosity": 0.05,
        "surfaceTension": 0.02,
        "collisionMode": "BOUNCE",
        "restitution": 0.2,
        "friction": 0.3,
        "dropletRadius": 0.08,
        "facets": 8,
    },
    "oil": {
        "viscosity": 0.50,
        "surfaceTension": 0.08,
        "collisionMode": "SLIDE",
        "restitution": 0.05,
        "friction": 0.4,
        "dropletRadius": 0.08,
        "facets": 8,
    },
    "slime": {
        "viscosity": 2.0,
        "surfaceTension": 0.20,
        "collisionMode": "SLIDE",
        "restitution": 0.0,
        "friction": 0.8,
        "dropletRadius": 0.08,
        "facets": 8,
    },
}

REQUIRED_IMAGES = [
    "water_trait_side.png",
    "oil_trait_side.png",
    "slime_trait_side.png",
    "water_side_before_hit.png",
    "water_front_before_hit.png",
    "water_side_after_hit.png",
    "water_front_after_hit.png",
    "water_side_mid_fade.png",
    "water_front_mid_fade.png",
    "water_side_expired.png",
    "water_front_expired.png",
    "oil_side_before_hit.png",
    "oil_front_before_hit.png",
    "oil_side_after_hit.png",
    "oil_front_after_hit.png",
    "oil_side_mid_fade.png",
    "oil_front_mid_fade.png",
    "oil_side_expired.png",
    "oil_front_expired.png",
    "slime_side_before_hit.png",
    "slime_front_before_hit.png",
    "slime_side_after_hit.png",
    "slime_front_after_hit.png",
    "slime_side_mid_fade.png",
    "slime_front_mid_fade.png",
    "slime_side_expired.png",
    "slime_front_expired.png",
]


def verify_fluid_specs(data: dict):
    specs = data.get("resolvedSpecs")
    if not (isinstance(specs, dict)):
        raise AssertionError("Missing resolvedSpecs object in telemetry")
    for name, exp in EXPECTED_SPECS.items():
        actual = specs.get(name)
        if not (isinstance(actual, dict)):
            raise AssertionError(f"Missing spec for {name}")
        for key, exp_val in exp.items():
            act_val = actual.get(key)
            if isinstance(exp_val, float):
                if not (math.isclose(act_val, exp_val, abs_tol=1e-5)):
                    raise AssertionError(f"{name}.{key}: expected {exp_val}, got {act_val}")
            else:
                if not (act_val == exp_val):
                    raise AssertionError(f"{name}.{key}: expected {exp_val}, got {act_val}")


def verify_traits_divergence(data: dict):
    traits = data.get("traitsComparison")
    if not (isinstance(traits, dict)):
        raise AssertionError("Missing traitsComparison object")
    if not (traits.get("varianceDivergenceVerified") is True):
        raise AssertionError("Variance divergence not verified")
    if not (traits.get("dispersionDivergenceVerified") is True):
        raise AssertionError("Dispersion divergence not verified")

    water = traits.get("water")
    oil = traits.get("oil")
    slime = traits.get("slime")
    if not (isinstance(water, dict) and isinstance(oil, dict) and isinstance(slime, dict)):
        raise AssertionError("Missing liquid trait data")

    vw = water.get("relativeVelocityVariance")
    vo = oil.get("relativeVelocityVariance")
    vs = slime.get("relativeVelocityVariance")
    if not (all(isinstance(v, (int, float)) and math.isfinite(v) for v in (vw, vo, vs))):
        raise AssertionError("Invalid variance")
    if not (vw > vo > vs):
        raise AssertionError(f"Variance ordering violated: water={vw}, oil={vo}, slime={vs}")

    dw = water.get("dispersion")
    do = oil.get("dispersion")
    ds = slime.get("dispersion")
    if not (all(isinstance(d, (int, float)) and math.isfinite(d) for d in (dw, do, ds))):
        raise AssertionError("Invalid dispersion")
    if not (dw > do > ds):
        raise AssertionError(f"Dispersion ordering violated: water={dw}, oil={do}, slime={ds}")


def verify_solid_contact(data: dict):
    contact = data.get("solidContactProof")
    if not (isinstance(contact, dict)):
        raise AssertionError("Missing solidContactProof object")
    ground_y = contact.get("groundY")
    if not (isinstance(ground_y, (int, float)) and math.isfinite(ground_y)):
        raise AssertionError("Invalid groundY")
    patch = contact.get("groundPatch")
    if not (isinstance(patch, dict) and patch.get("flatSolid") is True):
        raise AssertionError("Missing verified flat solid ground patch")
    patch_radius = patch.get("radiusBlocks")
    if not (isinstance(patch_radius, int) and patch_radius >= 5):
        raise AssertionError("Ground patch is too small for the liquid spread")
    if not (patch.get("groundY") == ground_y):
        raise AssertionError("Ground patch level differs from contact reference")
    expected_patch_samples = (2 * patch_radius + 1) ** 2
    if not (patch.get("sampledBlocks") == expected_patch_samples):
        raise AssertionError("Ground patch coverage was not fully verified")
    rad = contact.get("dropletRadius", 0.08)
    if not (isinstance(rad, (int, float)) and math.isfinite(rad) and rad > 0):
        raise AssertionError("Invalid dropletRadius")

    for name in ("water", "oil", "slime"):
        info = contact.get(name)
        if not (isinstance(info, dict)):
            raise AssertionError(f"Missing contact proof for {name}")
        if not (info.get("sitsAboveGround") is True):
            raise AssertionError(f"{name} failed sitsAboveGround")
        min_y = info.get("minLiveY")
        if not (isinstance(min_y, (int, float)) and math.isfinite(min_y)):
            raise AssertionError(f"Invalid minLiveY for {name}")
        if not (min_y >= ground_y - 1e-4):
            raise AssertionError(f"{name} sank below ground: {min_y} < {ground_y}")
        min_bottom_y = info.get("minBottomY")
        if not (isinstance(min_bottom_y, (int, float)) and math.isfinite(min_bottom_y)):
            raise AssertionError(f"Missing or invalid {name}.minBottomY")
        if not (min_bottom_y >= ground_y - 1e-4):
            raise AssertionError(f"{name} sphere penetrated ground: bottom {min_bottom_y} < {ground_y}")
        if name == "water":
            if not (info.get("bouncedUpward") is True):
                raise AssertionError("Water did not exhibit upward bounce")
        else:
            support_hits = info.get("supportParticleSteps")
            travel = info.get("tangentialDistance")
            if not (isinstance(support_hits, int) and support_hits > 0):
                raise AssertionError(f"{name} has no measured slide support steps")
            if not (isinstance(travel, (int, float)) and math.isfinite(travel) and travel > 1e-4):
                raise AssertionError(f"{name} has no measured tangential slide movement")


def verify_allocation_audit(data: dict):
    audit = data.get("zeroAllocationAudit")
    if not (isinstance(audit, dict)):
        raise AssertionError("Missing zeroAllocationAudit object")
    if not (audit.get("threadAllocatedMemorySupported") is True):
        raise AssertionError("Thread allocated-memory measurement is unavailable")
    for name in ("warmedTicks", "noHitSimulationMeasuredTicks",
                 "noHitCollisionQueryMeasuredTicks", "bounceContactMeasuredTicks",
                 "slideContactMeasuredTicks", "boundsSamples", "qualityPrepareCalls",
                 "bounceContactCount", "supportSurfaceProbeWarmTicks",
                 "supportSurfaceProbeWarmQueries", "supportSurfaceProbeWarmUpwardHits",
                 "supportSurfaceProbeMeasuredTicks", "supportSurfaceProbeMeasuredQueries",
                 "supportSurfaceProbeMeasuredUpwardHits"):
        value = audit.get(name)
        if not (isinstance(value, int) and not isinstance(value, bool) and value > 0):
            raise AssertionError(f"Missing or invalid allocation workload counter {name}")
    if not (audit["warmedTicks"] >= 100):
        raise AssertionError("Allocation audit needs at least 100 warmup ticks")
    if not (audit["bounceContactCount"] > 0):
        raise AssertionError("Allocation audit measured no bounce contacts")
    if not (audit["supportSurfaceProbeWarmUpwardHits"] <= audit["supportSurfaceProbeWarmQueries"]):
        raise AssertionError("Warmed support surface hits exceed support queries")
    if not (audit["supportSurfaceProbeMeasuredUpwardHits"] <= audit["supportSurfaceProbeMeasuredQueries"]):
        raise AssertionError("Measured support surface hits exceed support queries")
    ground_y = audit.get("supportSurfaceProbeGroundY")
    radius = audit.get("supportSurfaceProbeRadius")
    start_bottom_y = audit.get("supportSurfaceProbeStartBottomY")
    end_bottom_y = audit.get("supportSurfaceProbeEndBottomY")
    if not (all(isinstance(value, (int, float)) and math.isfinite(value)
               for value in (ground_y, radius, start_bottom_y, end_bottom_y))):
        raise AssertionError("Missing or invalid support-plane sweep coordinates")
    if not (radius > 0 and start_bottom_y > ground_y and end_bottom_y < ground_y):
        raise AssertionError("Support surface sweep does not cross the ground plane")
    for name in ("slideSupportQueryCount", "slideSupportCorrectionCount"):
        value = audit.get(name)
        if not (isinstance(value, int) and not isinstance(value, bool) and value >= 0):
            raise AssertionError(f"Missing or invalid ordinary SLIDE support diagnostic {name}")
    if not (audit["slideSupportCorrectionCount"] <= audit["slideSupportQueryCount"]):
        raise AssertionError("Ordinary SLIDE support corrections exceed support queries")
    slide_collision_events = audit.get("slideCollisionEventsDuringMeasurement")
    if not (isinstance(slide_collision_events, int) and not isinstance(slide_collision_events, bool)
            and slide_collision_events > 0):
        raise AssertionError("Allocation audit measured no ordinary SLIDE collision events")
    live_count = audit.get("liveParticleCount")
    if not (isinstance(live_count, int) and not isinstance(live_count, bool) and live_count > 0):
        raise AssertionError("Allocation audit had no live particles")
    if not (audit.get("allocationZeroVerified") is True):
        raise AssertionError("Allocation audit was not marked verified")

    byte_counters = (
        "noHitSimulationAllocatedBytes",
        "noHitCollisionQueryAllocatedBytes",
        "bounceContactAllocatedBytes",
        "slideContactAllocatedBytes",
        "supportSurfaceProbeAllocatedBytes",
        "boundsSampleAllocatedBytes",
        "qualityPrepareAllocatedBytes",
    )
    for name in byte_counters:
        value = audit.get(name)
        if not (isinstance(value, int) and not isinstance(value, bool) and value >= 0):
            raise AssertionError(f"Missing or invalid allocation counter {name}")
        if not (value == 0):
            raise AssertionError(f"{name} measured {value} allocated bytes")


def verify_milestones_telemetry(data: dict):
    showcase = data.get("showcaseMilestones")
    if not (isinstance(showcase, dict)):
        raise AssertionError("Missing showcaseMilestones object")
    for name in ("water", "oil", "slime"):
        liquid = showcase.get(name)
        if not (isinstance(liquid, dict)):
            raise AssertionError(f"Missing milestones for {name}")
        for stage in ("before_hit", "after_hit", "mid_fade", "expired"):
            m = liquid.get(stage)
            if not (isinstance(m, dict)):
                raise AssertionError(f"Missing milestone {stage} for {name}")
            live_count = m.get("liveCount")
            verts = m.get("actualVertexCount")
            cost = m.get("reservedCost")
            bounds = m.get("emittedBounds")
            if not (isinstance(bounds, dict)):
                raise AssertionError(f"Missing bounds in {name}.{stage}")

            if stage == "before_hit":
                if not (live_count == 64):
                    raise AssertionError(f"{name}.before_hit liveCount expected 64, got {live_count}")
                if not (verts > 0):
                    raise AssertionError(f"{name}.before_hit actualVertexCount must be > 0")
                if not (cost > 0):
                    raise AssertionError(f"{name}.before_hit reservedCost must be > 0")
                if not (bounds.get("empty") is False):
                    raise AssertionError(f"{name}.before_hit bounds must not be empty")
                span_x = bounds["maxX"] - bounds["minX"]
                span_y = bounds["maxY"] - bounds["minY"]
                span_z = bounds["maxZ"] - bounds["minZ"]
                if not (span_x >= 0.16 - 1e-4 and span_y >= 0.16 - 1e-4 and span_z >= 0.16 - 1e-4):
                    raise AssertionError(f"{name}.before_hit cluster lacks 3D extent: {span_x}x{span_y}x{span_z}")
            elif stage == "after_hit":
                if not (live_count > 0):
                    raise AssertionError(f"{name}.after_hit must have live particles")
                if not (verts > 0):
                    raise AssertionError(f"{name}.after_hit must submit vertices")
                if not (bounds.get("empty") is False):
                    raise AssertionError(f"{name}.after_hit bounds must not be empty")
            elif stage == "mid_fade":
                if not (live_count > 0):
                    raise AssertionError(f"{name}.mid_fade must have live particles")
                alpha_range = m.get("alphaRange")
                if not (isinstance(alpha_range, list) and len(alpha_range) == 2):
                    raise AssertionError(f"Invalid alphaRange in {name}.mid_fade")
                max_alpha = alpha_range[1]
                if not (max_alpha < 0.85 + 1e-4):
                    raise AssertionError(f"{name}.mid_fade alpha has not decayed: {max_alpha}")
            elif stage == "expired":
                if not (live_count == 0):
                    raise AssertionError(f"{name}.expired liveCount must be 0, got {live_count}")
                if not (verts == 0):
                    raise AssertionError(f"{name}.expired actualVertexCount must be 0, got {verts}")
                if not (cost == 0):
                    raise AssertionError(f"{name}.expired reservedCost must be 0, got {cost}")
                if not (bounds.get("empty") is True):
                    raise AssertionError(f"{name}.expired bounds must be empty")
                if not (m.get("sidePixels") == 0):
                    raise AssertionError(f"{name}.expired sidePixels must be 0")
                if not (m.get("frontPixels") == 0):
                    raise AssertionError(f"{name}.expired frontPixels must be 0")


def verify_manager_lifecycle(data: dict):
    lifecycle = data.get("managerLifecycle")
    if not (isinstance(lifecycle, dict)):
        raise AssertionError("Missing managerLifecycle object")
    for key in (
        "playSuccessful",
        "activeAtStart",
        "pausedActive",
        "pausedEffectTimeStable",
        "activeAfterResume",
        "expiredNaturallyRemoved",
        "stopControlVerified",
    ):
        if not (lifecycle.get(key) is True):
            raise AssertionError(f"Lifecycle {key} was not verified")
    if not (lifecycle.get("activeAfterExpiry") == 0):
        raise AssertionError("activeAfterExpiry must be 0")
    if not (lifecycle.get("managerFailureCount") == 0):
        raise AssertionError("managerFailureCount must be 0")


def verify_images(out_dir: Path):
    hashes = {}
    for name in REQUIRED_IMAGES:
        img_path = out_dir / name
        if not (img_path.is_file()):
            raise AssertionError(f"Missing required PNG: {name}")
        if not (img_path.stat().st_size > 500):
            raise AssertionError(f"PNG too small: {name} ({img_path.stat().st_size} bytes)")

        w, h, pixels = parse_png(img_path)
        if not (w == 768 and h == 512):
            raise AssertionError(f"Wrong dimensions for {name}: {w}x{h}")
        visible = count_visible_pixels(pixels)

        if "expired" in name:
            if not (visible == 0):
                raise AssertionError(f"Expired frame {name} must have 0 visible pixels, got {visible}")
        else:
            if not (visible > 30):
                raise AssertionError(f"Active frame {name} must have visible pixels, got {visible}")

        file_hash = hashlib.sha256(img_path.read_bytes()).hexdigest()
        hashes[name] = file_hash

    # Ensure water, oil, and slime active frames are not identical copies
    for stage in ("before_hit", "after_hit", "mid_fade"):
        for view in ("side", "front"):
            hw = hashes[f"water_{view}_{stage}.png"]
            ho = hashes[f"oil_{view}_{stage}.png"]
            hs = hashes[f"slime_{view}_{stage}.png"]
            if not (hw != ho):
                raise AssertionError(f"Identical image detected between water and oil for {view}_{stage}")
            if not (hw != hs):
                raise AssertionError(f"Identical image detected between water and slime for {view}_{stage}")
            if not (ho != hs):
                raise AssertionError(f"Identical image detected between oil and slime for {view}_{stage}")


def verify_all_results(out_dir: Path, data: dict):
    if not (data.get("success") is True):
        raise AssertionError(f"Probe reported failure: {data.get('failure')}")
    if not (data.get("backend") == "CPU"):
        raise AssertionError("Backend must be CPU")
    if not (data.get("backendSelection") == "explicit_cpu_for_probe"):
        raise AssertionError("CPU backend selection was not recorded")
    fallback_count = data.get("cpuFallbacksDuringProbe")
    if not (isinstance(fallback_count, int) and fallback_count >= 0):
        raise AssertionError("Missing actual CPU fallback counter")
    verify_fluid_specs(data)
    verify_traits_divergence(data)
    verify_solid_contact(data)
    verify_milestones_telemetry(data)
    verify_manager_lifecycle(data)
    verify_allocation_audit(data)
    verify_images(out_dir)


def is_protected_baseline_output(root: Path, out_dir: Path) -> bool:
    protected = (root / "runtime/build/reports/fluid-traits-probe/before").resolve()
    resolved = out_dir.resolve()
    return resolved == protected or protected in resolved.parents


def main():
    parser = argparse.ArgumentParser(description="Real Client Fluid Droplet Cluster Probe Launcher")
    parser.add_argument("--mode", choices=["baseline", "verify"], default="baseline")
    parser.add_argument("--output", default="runtime/build/reports/fluid-traits-probe")
    parser.add_argument("--baseline", default=None)
    parser.add_argument(
        "--allocation-profile", action="store_true",
        help="Record allocation stack traces during the probe audit (slower diagnostic run)",
    )
    args = parser.parse_args()

    root = Path(__file__).resolve().parents[1]
    out_dir = (root / args.output).resolve()
    if is_protected_baseline_output(root, out_dir):
        parser.error("--output may not target the protected pre-change baseline directory")

    if args.mode == "verify":
        if not args.baseline:
            parser.error("--baseline is required when --mode verify")
        baseline_dir = (root / args.baseline).resolve()
        if out_dir == baseline_dir:
            parser.error("--output and --baseline must resolve to different directories")
        if not baseline_dir.is_dir():
            parser.error(f"Baseline directory does not exist: {baseline_dir}")

    out_dir.mkdir(parents=True, exist_ok=True)

    # 1. Clean previous outputs
    for name in ["result.json", "fluid-traits-telemetry.json", "client.log"] + REQUIRED_IMAGES:
        (out_dir / name).unlink(missing_ok=True)

    # 2. Check Java
    runtime = root / "runtime/build/moddev"
    java = _lc.find_java_21()  # P3: checked JDK-21 discovery

    client_dir = root / "run-world-probe"
    client_dir.mkdir(exist_ok=True)

    base = (runtime / "clientRunProgramArgs.txt").read_text(encoding="utf-8")
    if "--quickPlaySingleplayer" not in base:
        base = base.strip() + "\n--quickPlaySingleplayer\nprobe-world\n--username\nVfxFluidProbe\n--width\n640\n--height\n480\n"

    args_file = out_dir / "client-args.txt"
    args_file.write_text(base, encoding="utf-8")

    folders = ";".join("vdfrunrender%%" + str(root / p) for p in [
        "runtime/build/classes/java/main",
        "runtime/build/resources/main",
        "runtime/build/generated/coreClasses",
        "runtime/build/classes/java/probe"
    ])

    env = os.environ.copy()
    env["JAVA_TOOL_OPTIONS"] = (
        "-Djdk.net.unixdomain.tmpdir=D:/VFX-Test/VDF_RunRender_Next/.tmp "
        "-Djava.io.tmpdir=D:/VFX-Test/VDF_RunRender_Next/.tmp"
    )

    out_dir_arg = str(out_dir).replace("\\", "/")
    command = [
        str(java),
        "@" + str(runtime / "clientRunClasspath.txt"),
        "@" + str(runtime / "clientRunVmArgs.txt"),
        "-Xmx1100M",
        "-Dvdfrunrender.fluidTraitsProbe=true",
        f"-Dvdfrunrender.fluidTraitsProbe.output={out_dir_arg}",
        *allocation_profile_vm_args(args.allocation_profile),
        "-Dfml.modFolders=" + folders,
        "net.neoforged.devlaunch.Main",
        "@" + str(args_file)
    ]

    print(f"[{args.mode.upper()}] Starting Real Client Fluid Droplet Cluster Probe...", flush=True)
    with (out_dir / "client.log").open("w", encoding="utf-8") as stream:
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
                    raise RuntimeError("Fluid traits probe timed out after 150 seconds")
                time.sleep(1)

            print(f"Client exited with code {process.returncode}", flush=True)
            if process.returncode != 0:
                raise RuntimeError(f"Minecraft client probe failed with code {process.returncode}")

            res_file = out_dir / "result.json"
            if not (res_file.exists()):
                raise AssertionError(f"Missing probe result file: {res_file}")
            res_data = json.loads(res_file.read_text(encoding="utf-8"))

            verify_all_results(out_dir, res_data)
            print("[VERIFY] All 27 real client captures, specs, divergence, contact, lifecycle, and allocation verified.", flush=True)

        finally:
            if process.poll() is None:
                process.terminate()


if __name__ == "__main__":
    main()
