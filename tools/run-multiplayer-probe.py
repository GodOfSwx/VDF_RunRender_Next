from __future__ import annotations

import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import importlib.util as _ilu
_spec=_ilu.spec_from_file_location('launcher_common', __import__('pathlib').Path(__file__).resolve().parents[1]/'tools'/'launcher_common.py')
_lc=_ilu.module_from_spec(_spec);_spec.loader.exec_module(_lc)
import sys
import time
from typing import Any
from uuid import uuid4

ROOT = Path(__file__).resolve().parents[1]
REPORT_ROOT = ROOT / "runtime" / "build" / "reports" / "multiplayer-probe"
RUNTIME = ROOT / "runtime" / "build" / "moddev"
JAVA = _lc.find_java_21()  # P3: checked JDK-21 discovery
HOST_DIR = ROOT / "run-world-probe"
GUEST_DIR = ROOT / "run-network-guest-probe"
CHECKPOINT_SEEDS = {"88002", "88004", "88005", "88006", "88007", "88008", "88009", "88010"}


def validate_guest_readiness(guest: dict[str, Any], server_launch: dict[str, Any], run_id: str) -> None:
    """Require the host launch to carry the current guest's post-render readiness acknowledgement."""
    ack = guest.get("guestWorldReadyAck")
    if not isinstance(ack, dict):
        raise AssertionError("Guest did not publish a render-ready acknowledgement")
    if type(guest.get("guestWorldReadyPublished")) is not bool or guest["guestWorldReadyPublished"] is not True:
        raise AssertionError("Guest result does not confirm its readiness acknowledgement")
    if type(guest.get("runId")) is not str or guest["runId"] != run_id or type(ack.get("runId")) is not str or ack["runId"] != run_id:
        raise AssertionError("Guest readiness acknowledgement belongs to a different probe run")
    if type(ack.get("renderReady")) is not bool or ack["renderReady"] is not True:
        raise AssertionError("Guest acknowledgement does not confirm render readiness")
    if type(ack.get("worldRenderedFrames")) is not int or ack["worldRenderedFrames"] < 2:
        raise AssertionError("Guest acknowledgement was not emitted after two rendered world frames")
    if type(guest.get("guestWorldReadyFrames")) is not int or guest["guestWorldReadyFrames"] != ack["worldRenderedFrames"]:
        raise AssertionError("Guest result and acknowledgement disagree on completed world frames")
    if type(ack.get("dimension")) is not str or ack["dimension"] != "minecraft:overworld":
        raise AssertionError("Guest acknowledgement does not identify a ready overworld player")
    if type(ack.get("playerUuid")) is not str or not ack["playerUuid"]:
        raise AssertionError("Guest acknowledgement does not identify a ready overworld player")
    if type(ack.get("clientGameTime")) is not int or ack["clientGameTime"] < 0:
        raise AssertionError("Guest acknowledgement has an invalid client world tick")
    for key in ("noOverlay", "noScreen", "connectionPresent"):
        if type(ack.get(key)) is not bool or ack[key] is not True:
            raise AssertionError(f"Guest acknowledgement does not confirm {key}")
    if type(server_launch.get("guestWorldReadyAckAccepted")) is not bool or server_launch["guestWorldReadyAckAccepted"] is not True:
        raise AssertionError("Host did not accept the guest render-ready acknowledgement")
    if type(server_launch.get("runId")) is not str or server_launch["runId"] != run_id:
        raise AssertionError("Server launch belongs to a different probe run")
    if type(server_launch.get("players")) is not int or server_launch["players"] < 2:
        raise AssertionError("Server launch did not include both connected clients")
    if type(server_launch.get("tick")) is not int or server_launch["tick"] < 0:
        raise AssertionError("Server launch has an invalid server tick")
    launched_ack = server_launch.get("guestWorldReadyAck")
    if not isinstance(launched_ack, dict) or json.dumps(launched_ack, sort_keys=True) != json.dumps(ack, sort_keys=True):
        raise AssertionError("Host launch does not contain the guest acknowledgement from this run")


def validate_checkpoints(host: dict[str, Any], guest: dict[str, Any]) -> dict[str, set[str]]:
    host_hashes = host["stateHashes"]
    guest_hashes = guest["stateHashes"]
    common = set(host_hashes) & set(guest_hashes)
    common = {key for key in common if key.split(":", 1)[0] in CHECKPOINT_SEEDS}
    if len(common) < 10:
        raise AssertionError(f"Too few common simulation ticks: {len(common)}")
    if any(host_hashes[key] != guest_hashes[key] for key in common):
        raise AssertionError("Two clients diverged at equal simulation age")

    by_seed = {seed: {key for key in common if key.startswith(seed + ":")} for seed in CHECKPOINT_SEEDS}
    labels = {
        "88005": "fluid",
        "88006": "water",
        "88007": "oil",
        "88008": "slime",
        "88009": "whip",
        "88010": "cloth",
    }
    for seed, label in labels.items():
        if len(by_seed[seed]) < 10:
            raise AssertionError(f"Too few shared {label} checkpoints: {len(by_seed[seed])}")
    return by_seed


def validate_client_success(host: dict[str, Any], guest: dict[str, Any]) -> None:
    for role, result in (("host", host), ("guest", guest)):
        if type(result.get("success")) is not bool or result["success"] is not True:
            raise AssertionError(f"{role} probe failed: {result.get('failure')}")


def create_run_id() -> str:
    return f"{datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S%fZ')}-{uuid4().hex}"


def prepare_arguments(report_dir: Path, run_id: str) -> tuple[Path, Path]:
    host_dir = HOST_DIR
    guest_dir = GUEST_DIR
    host_dir.mkdir(parents=True, exist_ok=True)
    guest_dir.mkdir(parents=True, exist_ok=True)
    (guest_dir / "options.txt").write_text(
        "version:3955\nmaxFps:30\nrenderDistance:2\nsimulationDistance:2\n"
        "pauseOnLostFocus:false\nsoundCategory_master:0.0\n",
        encoding="utf-8",
    )

    base = (RUNTIME / "clientRunProgramArgs.txt").read_text(encoding="utf-8")
    if "--quickPlaySingleplayer" not in base:
        base = base.strip() + "\n--quickPlaySingleplayer\nprobe-world\n--username\nVfxHost\n--width\n640\n--height\n480\n"
    host_args = report_dir / "host-args.txt"
    guest_args = report_dir / "guest-args.txt"
    host_args.write_text(base, encoding="utf-8")
    guest_args.write_text(
        base.replace("--quickPlaySingleplayer\nprobe-world\n", "").replace("VfxHost", "VfxGuest"),
        encoding="utf-8",
    )
    return host_args, guest_args


def run_probe() -> int:
    run_id = create_run_id()
    report_dir = REPORT_ROOT / "runs" / run_id
    report_dir.mkdir(parents=True, exist_ok=False)
    manifest = {
        "schemaVersion": 1,
        "runId": run_id,
        "startedAtUtc": datetime.now(timezone.utc).isoformat(),
        "reportDirectory": str(report_dir.resolve()),
        "guestReadinessContract": "two-consecutive-post-render-overworld-frames",
    }
    (report_dir / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")

    host_args, guest_args = prepare_arguments(report_dir, run_id)
    folders = ";".join(
        "vdfrunrender%%" + str(ROOT / path)
        for path in (
            "runtime/build/classes/java/main",
            "runtime/build/resources/main",
            "runtime/build/generated/coreClasses",
            "runtime/build/classes/java/probe",
        )
    )
    env = os.environ.copy()
    env["JAVA_TOOL_OPTIONS"] = (
        "-Djdk.net.unixdomain.tmpdir=D:/VFX-Test/VDF_RunRender_Next/.tmp "
        "-Djava.io.tmpdir=D:/VFX-Test/VDF_RunRender_Next/.tmp"
    )
    out_property = report_dir.resolve().as_posix()
    processes: list[subprocess.Popen[bytes]] = []
    streams = []
    try:
        for role, cwd, args in (("host", HOST_DIR, host_args), ("guest", GUEST_DIR, guest_args)):
            stream = (report_dir / f"{role}-process.log").open("w", encoding="utf-8")
            streams.append(stream)
            command = [
                str(JAVA),
                "@" + str(RUNTIME / "clientRunClasspath.txt"),
                "@" + str(RUNTIME / "clientRunVmArgs.txt"),
                "-Xmx1100M",
                "-Dvdfrunrender.multiplayerProbe=true",
                f"-Dvdfrunrender.multiplayerRole={role}",
                f"-Dvdfrunrender.multiplayerProbeOutput={out_property}",
                f"-Dvdfrunrender.multiplayerProbeRunId={run_id}",
                "-Dfml.modFolders=" + folders,
                "net.neoforged.devlaunch.Main",
                "@" + str(args),
            ]
            process = subprocess.Popen(
                command,
                cwd=cwd,
                env=env,
                stdout=stream,
                stderr=subprocess.STDOUT,
                creationflags=subprocess.CREATE_NO_WINDOW,
            )
            processes.append(process)
            print(f"{role} Minecraft PID {process.pid}; run {run_id}; report {report_dir}", flush=True)

        started = time.monotonic()
        while any(process.poll() is None for process in processes):
            if time.monotonic() - started > 200:
                raise RuntimeError(f"Two-client probe exceeded 200 seconds; report preserved at {report_dir}")
            time.sleep(1)
        for role, process in zip(("host", "guest"), processes):
            print(role, "exit", process.returncode, flush=True)

        host = json.loads((report_dir / "host-result.json").read_text(encoding="utf-8"))
        guest = json.loads((report_dir / "guest-result.json").read_text(encoding="utf-8"))
        launch = json.loads((report_dir / "server-launch.json").read_text(encoding="utf-8"))
        validate_guest_readiness(guest, launch, run_id)
        validate_client_success(host, guest)

        if host.get("pauseEvidence", {}).get("stableRepeated") is not True:
            raise AssertionError("Host did not verify repeated paused state")
        if guest.get("pauseEvidence", {}).get("latePausedSeen") is not True:
            raise AssertionError("Guest did not reconstruct paused late-join state")
        checkpoints = validate_checkpoints(host, guest)
        if host.get("fluidPauseEvidence", {}).get("stableRepeated") is not True:
            raise AssertionError("Host fluid pause was not stable")
        if guest.get("fluidPauseEvidence", {}).get("latePausedSeen") is not True:
            raise AssertionError("Guest did not late-join paused fluid")
        if host["stateHashes"].get("paused-initial") != guest["stateHashes"].get("paused-initial"):
            raise AssertionError("Late guest did not reconstruct the same paused parameter state")
        if not host["stateHashes"].get("paused-fluid") or host["stateHashes"]["paused-fluid"] != guest["stateHashes"].get("paused-fluid"):
            raise AssertionError("Late guest did not reconstruct the same paused 512-particle fluid state")

        fluid_keys = checkpoints["88005"]
        water_keys = checkpoints["88006"]
        oil_keys = checkpoints["88007"]
        slime_keys = checkpoints["88008"]
        whip_keys = checkpoints["88009"]
        cloth_keys = checkpoints["88010"]
        result = {
            "success": True,
            "realMinecraftClients": 2,
            "runId": run_id,
            "reportDirectory": str(report_dir.resolve()),
            "guestWorldRenderReadyHandshake": True,
            "matchingCoreCheckpoints": sum(map(len, checkpoints.values())),
            "matchingFluidCheckpoints": len(fluid_keys),
            "matchingWaterCheckpoints": len(water_keys),
            "matchingOilCheckpoints": len(oil_keys),
            "matchingSlimeCheckpoints": len(slime_keys),
            "matchingWhipCheckpoints": len(whip_keys),
            "matchingClothCheckpoints": len(cloth_keys),
            "pausedLateJoinParametersMatch": True,
            "pausedFluidLateJoinMatch": True,
            "host": host,
            "guest": guest,
        }
        (report_dir / "result.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
        print(
            "LAN PROBE PASS: 2 real clients, fresh guest render-ready ACK, "
            f"{result['matchingCoreCheckpoints']} equal-age Core checkpoints match including "
            f"{len(fluid_keys)} fluid_drop, {len(water_keys)} water, {len(oil_keys)} oil, "
            f"{len(slime_keys)} slime, {len(whip_keys)} whip, and {len(cloth_keys)} cloth checkpoints; "
            "play/moving/hand/late join/stop/expiry exercised",
            flush=True,
        )
        print(f"Report directory: {report_dir}", flush=True)
        return 0
    finally:
        for process in processes:
            if process.poll() is None:
                process.terminate()
        for stream in streams:
            stream.close()


def main() -> int:
    parser = argparse.ArgumentParser(description="Run or verify the two-client RunRender multiplayer probe")
    parser.add_argument("--verify-readiness-report", type=Path, help="Verify saved guest/host readiness evidence without launching Minecraft")
    args = parser.parse_args()
    if args.verify_readiness_report:
        report_dir = args.verify_readiness_report.resolve()
        manifest = json.loads((report_dir / "manifest.json").read_text(encoding="utf-8"))
        if type(manifest.get("runId")) is not str or manifest.get("reportDirectory") != str(report_dir):
            raise AssertionError("Readiness report does not match its per-run manifest")
        guest = json.loads((report_dir / "guest-result.json").read_text(encoding="utf-8"))
        launch = json.loads((report_dir / "server-launch.json").read_text(encoding="utf-8"))
        validate_guest_readiness(guest, launch, manifest["runId"])
        print(f"PASS: fresh guest readiness handshake verified in {report_dir}")
        return 0
    return run_probe()


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (AssertionError, OSError, RuntimeError, KeyError, json.JSONDecodeError) as failure:
        print(f"LAN PROBE FAIL: {failure}", file=sys.stderr, flush=True)
        sys.exit(1)
