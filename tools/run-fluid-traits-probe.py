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
    assert data[:8] == b'\x89PNG\r\n\x1a\n', f"Invalid PNG signature in {path}"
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
    assert isinstance(specs, dict), "Missing resolvedSpecs object in telemetry"
    for name, exp in EXPECTED_SPECS.items():
        actual = specs.get(name)
        assert isinstance(actual, dict), f"Missing spec for {name}"
        for key, exp_val in exp.items():
            act_val = actual.get(key)
            if isinstance(exp_val, float):
                assert math.isclose(act_val, exp_val, abs_tol=1e-5), (
                    f"{name}.{key}: expected {exp_val}, got {act_val}"
                )
            else:
                assert act_val == exp_val, f"{name}.{key}: expected {exp_val}, got {act_val}"


def verify_traits_divergence(data: dict):
    traits = data.get("traitsComparison")
    assert isinstance(traits, dict), "Missing traitsComparison object"
    assert traits.get("varianceDivergenceVerified") is True, "Variance divergence not verified"
    assert traits.get("dispersionDivergenceVerified") is True, "Dispersion divergence not verified"

    water = traits.get("water")
    oil = traits.get("oil")
    slime = traits.get("slime")
    assert isinstance(water, dict) and isinstance(oil, dict) and isinstance(slime, dict), "Missing liquid trait data"

    vw = water.get("relativeVelocityVariance")
    vo = oil.get("relativeVelocityVariance")
    vs = slime.get("relativeVelocityVariance")
    assert all(isinstance(v, (int, float)) and math.isfinite(v) for v in (vw, vo, vs)), "Invalid variance"
    assert vw > vo > vs, f"Variance ordering violated: water={vw}, oil={vo}, slime={vs}"

    dw = water.get("dispersion")
    do = oil.get("dispersion")
    ds = slime.get("dispersion")
    assert all(isinstance(d, (int, float)) and math.isfinite(d) for d in (dw, do, ds)), "Invalid dispersion"
    assert dw > do > ds, f"Dispersion ordering violated: water={dw}, oil={do}, slime={ds}"


def verify_solid_contact(data: dict):
    contact = data.get("solidContactProof")
    assert isinstance(contact, dict), "Missing solidContactProof object"
    ground_y = contact.get("groundY")
    assert isinstance(ground_y, (int, float)) and math.isfinite(ground_y), "Invalid groundY"
    patch = contact.get("groundPatch")
    assert isinstance(patch, dict) and patch.get("flatSolid") is True, "Missing verified flat solid ground patch"
    patch_radius = patch.get("radiusBlocks")
    assert isinstance(patch_radius, int) and patch_radius >= 5, "Ground patch is too small for the liquid spread"
    assert patch.get("groundY") == ground_y, "Ground patch level differs from contact reference"
    expected_patch_samples = (2 * patch_radius + 1) ** 2
    assert patch.get("sampledBlocks") == expected_patch_samples, "Ground patch coverage was not fully verified"
    rad = contact.get("dropletRadius", 0.08)
    assert isinstance(rad, (int, float)) and math.isfinite(rad) and rad > 0, "Invalid dropletRadius"

    for name in ("water", "oil", "slime"):
        info = contact.get(name)
        assert isinstance(info, dict), f"Missing contact proof for {name}"
        assert info.get("sitsAboveGround") is True, f"{name} failed sitsAboveGround"
        min_y = info.get("minLiveY")
        assert isinstance(min_y, (int, float)) and math.isfinite(min_y), f"Invalid minLiveY for {name}"
        assert min_y >= ground_y - 1e-4, f"{name} sank below ground: {min_y} < {ground_y}"
        min_bottom_y = info.get("minBottomY")
        assert isinstance(min_bottom_y, (int, float)) and math.isfinite(min_bottom_y), (
            f"Missing or invalid {name}.minBottomY"
        )
        assert min_bottom_y >= ground_y - 1e-4, (
            f"{name} sphere penetrated ground: bottom {min_bottom_y} < {ground_y}"
        )
        if name == "water":
            assert info.get("bouncedUpward") is True, "Water did not exhibit upward bounce"
        else:
            support_hits = info.get("supportParticleSteps")
            travel = info.get("tangentialDistance")
            assert isinstance(support_hits, int) and support_hits > 0, (
                f"{name} has no measured slide support steps"
            )
            assert isinstance(travel, (int, float)) and math.isfinite(travel) and travel > 1e-4, (
                f"{name} has no measured tangential slide movement"
            )


def verify_allocation_audit(data: dict):
    audit = data.get("zeroAllocationAudit")
    assert isinstance(audit, dict), "Missing zeroAllocationAudit object"
    assert audit.get("threadAllocatedMemorySupported") is True, (
        "Thread allocated-memory measurement is unavailable"
    )
    for name in ("warmedTicks", "noHitSimulationMeasuredTicks",
                 "noHitCollisionQueryMeasuredTicks", "bounceContactMeasuredTicks",
                 "slideContactMeasuredTicks", "boundsSamples", "qualityPrepareCalls",
                 "bounceContactCount", "supportSurfaceProbeWarmTicks",
                 "supportSurfaceProbeWarmQueries", "supportSurfaceProbeWarmUpwardHits",
                 "supportSurfaceProbeMeasuredTicks", "supportSurfaceProbeMeasuredQueries",
                 "supportSurfaceProbeMeasuredUpwardHits"):
        value = audit.get(name)
        assert isinstance(value, int) and not isinstance(value, bool) and value > 0, (
            f"Missing or invalid allocation workload counter {name}"
        )
    assert audit["warmedTicks"] >= 100, "Allocation audit needs at least 100 warmup ticks"
    assert audit["bounceContactCount"] > 0, "Allocation audit measured no bounce contacts"
    assert audit["supportSurfaceProbeWarmUpwardHits"] <= audit["supportSurfaceProbeWarmQueries"], (
        "Warmed support surface hits exceed support queries"
    )
    assert audit["supportSurfaceProbeMeasuredUpwardHits"] <= audit["supportSurfaceProbeMeasuredQueries"], (
        "Measured support surface hits exceed support queries"
    )
    ground_y = audit.get("supportSurfaceProbeGroundY")
    radius = audit.get("supportSurfaceProbeRadius")
    start_bottom_y = audit.get("supportSurfaceProbeStartBottomY")
    end_bottom_y = audit.get("supportSurfaceProbeEndBottomY")
    assert all(isinstance(value, (int, float)) and math.isfinite(value)
               for value in (ground_y, radius, start_bottom_y, end_bottom_y)), (
        "Missing or invalid support-plane sweep coordinates"
    )
    assert radius > 0 and start_bottom_y > ground_y and end_bottom_y < ground_y, (
        "Support surface sweep does not cross the ground plane"
    )
    for name in ("slideSupportQueryCount", "slideSupportCorrectionCount"):
        value = audit.get(name)
        assert isinstance(value, int) and not isinstance(value, bool) and value >= 0, (
            f"Missing or invalid ordinary SLIDE support diagnostic {name}"
        )
    assert audit["slideSupportCorrectionCount"] <= audit["slideSupportQueryCount"], (
        "Ordinary SLIDE support corrections exceed support queries"
    )
    slide_collision_events = audit.get("slideCollisionEventsDuringMeasurement")
    assert (isinstance(slide_collision_events, int) and not isinstance(slide_collision_events, bool)
            and slide_collision_events > 0), "Allocation audit measured no ordinary SLIDE collision events"
    live_count = audit.get("liveParticleCount")
    assert isinstance(live_count, int) and not isinstance(live_count, bool) and live_count > 0, (
        "Allocation audit had no live particles"
    )
    assert audit.get("allocationZeroVerified") is True, "Allocation audit was not marked verified"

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
        assert isinstance(value, int) and not isinstance(value, bool) and value >= 0, (
            f"Missing or invalid allocation counter {name}"
        )
        assert value == 0, f"{name} measured {value} allocated bytes"


def verify_milestones_telemetry(data: dict):
    showcase = data.get("showcaseMilestones")
    assert isinstance(showcase, dict), "Missing showcaseMilestones object"
    for name in ("water", "oil", "slime"):
        liquid = showcase.get(name)
        assert isinstance(liquid, dict), f"Missing milestones for {name}"
        for stage in ("before_hit", "after_hit", "mid_fade", "expired"):
            m = liquid.get(stage)
            assert isinstance(m, dict), f"Missing milestone {stage} for {name}"
            live_count = m.get("liveCount")
            verts = m.get("actualVertexCount")
            cost = m.get("reservedCost")
            bounds = m.get("emittedBounds")
            assert isinstance(bounds, dict), f"Missing bounds in {name}.{stage}"

            if stage == "before_hit":
                assert live_count == 64, f"{name}.before_hit liveCount expected 64, got {live_count}"
                assert verts > 0, f"{name}.before_hit actualVertexCount must be > 0"
                assert cost > 0, f"{name}.before_hit reservedCost must be > 0"
                assert bounds.get("empty") is False, f"{name}.before_hit bounds must not be empty"
                span_x = bounds["maxX"] - bounds["minX"]
                span_y = bounds["maxY"] - bounds["minY"]
                span_z = bounds["maxZ"] - bounds["minZ"]
                assert span_x >= 0.16 - 1e-4 and span_y >= 0.16 - 1e-4 and span_z >= 0.16 - 1e-4, (
                    f"{name}.before_hit cluster lacks 3D extent: {span_x}x{span_y}x{span_z}"
                )
            elif stage == "after_hit":
                assert live_count > 0, f"{name}.after_hit must have live particles"
                assert verts > 0, f"{name}.after_hit must submit vertices"
                assert bounds.get("empty") is False, f"{name}.after_hit bounds must not be empty"
            elif stage == "mid_fade":
                assert live_count > 0, f"{name}.mid_fade must have live particles"
                alpha_range = m.get("alphaRange")
                assert isinstance(alpha_range, list) and len(alpha_range) == 2, f"Invalid alphaRange in {name}.mid_fade"
                max_alpha = alpha_range[1]
                assert max_alpha < 0.85 + 1e-4, f"{name}.mid_fade alpha has not decayed: {max_alpha}"
            elif stage == "expired":
                assert live_count == 0, f"{name}.expired liveCount must be 0, got {live_count}"
                assert verts == 0, f"{name}.expired actualVertexCount must be 0, got {verts}"
                assert cost == 0, f"{name}.expired reservedCost must be 0, got {cost}"
                assert bounds.get("empty") is True, f"{name}.expired bounds must be empty"
                assert m.get("sidePixels") == 0, f"{name}.expired sidePixels must be 0"
                assert m.get("frontPixels") == 0, f"{name}.expired frontPixels must be 0"


def verify_manager_lifecycle(data: dict):
    lifecycle = data.get("managerLifecycle")
    assert isinstance(lifecycle, dict), "Missing managerLifecycle object"
    for key in (
        "playSuccessful",
        "activeAtStart",
        "pausedActive",
        "pausedEffectTimeStable",
        "activeAfterResume",
        "expiredNaturallyRemoved",
        "stopControlVerified",
    ):
        assert lifecycle.get(key) is True, f"Lifecycle {key} was not verified"
    assert lifecycle.get("activeAfterExpiry") == 0, "activeAfterExpiry must be 0"
    assert lifecycle.get("managerFailureCount") == 0, "managerFailureCount must be 0"


def verify_images(out_dir: Path):
    hashes = {}
    for name in REQUIRED_IMAGES:
        img_path = out_dir / name
        assert img_path.is_file(), f"Missing required PNG: {name}"
        assert img_path.stat().st_size > 500, f"PNG too small: {name} ({img_path.stat().st_size} bytes)"

        w, h, pixels = parse_png(img_path)
        assert w == 768 and h == 512, f"Wrong dimensions for {name}: {w}x{h}"
        visible = count_visible_pixels(pixels)

        if "expired" in name:
            assert visible == 0, f"Expired frame {name} must have 0 visible pixels, got {visible}"
        else:
            assert visible > 30, f"Active frame {name} must have visible pixels, got {visible}"

        file_hash = hashlib.sha256(img_path.read_bytes()).hexdigest()
        hashes[name] = file_hash

    # Ensure water, oil, and slime active frames are not identical copies
    for stage in ("before_hit", "after_hit", "mid_fade"):
        for view in ("side", "front"):
            hw = hashes[f"water_{view}_{stage}.png"]
            ho = hashes[f"oil_{view}_{stage}.png"]
            hs = hashes[f"slime_{view}_{stage}.png"]
            assert hw != ho, f"Identical image detected between water and oil for {view}_{stage}"
            assert hw != hs, f"Identical image detected between water and slime for {view}_{stage}"
            assert ho != hs, f"Identical image detected between oil and slime for {view}_{stage}"


def verify_all_results(out_dir: Path, data: dict):
    assert data.get("success") is True, f"Probe reported failure: {data.get('failure')}"
    assert data.get("backend") == "CPU", "Backend must be CPU"
    assert data.get("backendSelection") == "explicit_cpu_for_probe", "CPU backend selection was not recorded"
    fallback_count = data.get("cpuFallbacksDuringProbe")
    assert isinstance(fallback_count, int) and fallback_count >= 0, "Missing actual CPU fallback counter"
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
            assert res_file.exists(), f"Missing probe result file: {res_file}"
            res_data = json.loads(res_file.read_text(encoding="utf-8"))

            verify_all_results(out_dir, res_data)
            print("[VERIFY] All 27 real client captures, specs, divergence, contact, lifecycle, and allocation verified.", flush=True)

        finally:
            if process.poll() is None:
                process.terminate()


if __name__ == "__main__":
    main()
