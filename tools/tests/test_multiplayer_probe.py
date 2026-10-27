from __future__ import annotations

import importlib.util
from pathlib import Path
import unittest

MODULE_PATH = Path(__file__).resolve().parents[1] / "run-multiplayer-probe.py"
SPEC = importlib.util.spec_from_file_location("run_multiplayer_probe", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
probe = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(probe)

RUN_ID = "20261023T120000000000Z"


def readiness_fixture() -> tuple[dict, dict]:
    ack = {
        "renderReady": True,
        "worldRenderedFrames": 2,
        "dimension": "minecraft:overworld",
        "playerUuid": "guest-player-uuid",
        "clientGameTime": 1234,
        "noOverlay": True,
        "noScreen": True,
        "connectionPresent": True,
        "runId": RUN_ID,
    }
    guest = {
        "success": True,
        "runId": RUN_ID,
        "guestWorldReadyPublished": True,
        "guestWorldReadyFrames": 2,
        "guestWorldReadyAck": ack,
    }
    launch = {
        "runId": RUN_ID,
        "tick": 465000,
        "players": 2,
        "guestWorldReadyAckAccepted": True,
        "guestWorldReadyAck": dict(ack),
    }
    return guest, launch


def checkpoint_fixture() -> tuple[dict, dict]:
    states = {
        f"{seed}:{tick}:0:false": f"hash-{seed}-{tick}"
        for seed in probe.CHECKPOINT_SEEDS
        for tick in range(40, 50)
    }
    return {"stateHashes": states}, {"stateHashes": dict(states)}


class MultiplayerProbeVerifierTest(unittest.TestCase):
    def test_accepts_current_guest_render_ready_ack(self) -> None:
        guest, launch = readiness_fixture()
        probe.validate_guest_readiness(guest, launch, RUN_ID)

    def test_rejects_missing_guest_acknowledgement(self) -> None:
        guest, launch = readiness_fixture()
        guest.pop("guestWorldReadyAck")
        with self.assertRaisesRegex(AssertionError, "did not publish"):
            probe.validate_guest_readiness(guest, launch, RUN_ID)

    def test_rejects_ack_from_a_previous_run(self) -> None:
        guest, launch = readiness_fixture()
        guest["guestWorldReadyAck"]["runId"] = "previous-run"
        with self.assertRaisesRegex(AssertionError, "different probe run"):
            probe.validate_guest_readiness(guest, launch, RUN_ID)

    def test_rejects_ack_that_host_did_not_accept(self) -> None:
        guest, launch = readiness_fixture()
        launch["guestWorldReadyAckAccepted"] = False
        with self.assertRaisesRegex(AssertionError, "did not accept"):
            probe.validate_guest_readiness(guest, launch, RUN_ID)

    def test_rejects_insufficient_or_non_integer_frame_count(self) -> None:
        for count in (1, True, 2.0):
            with self.subTest(count=count):
                guest, launch = readiness_fixture()
                guest["guestWorldReadyAck"]["worldRenderedFrames"] = count
                guest["guestWorldReadyFrames"] = count
                launch["guestWorldReadyAck"]["worldRenderedFrames"] = count
                with self.assertRaisesRegex(AssertionError, "two rendered world frames"):
                    probe.validate_guest_readiness(guest, launch, RUN_ID)

    def test_rejects_non_boolean_render_readiness(self) -> None:
        guest, launch = readiness_fixture()
        guest["guestWorldReadyAck"]["renderReady"] = 1
        launch["guestWorldReadyAck"]["renderReady"] = 1
        with self.assertRaisesRegex(AssertionError, "confirm render readiness"):
            probe.validate_guest_readiness(guest, launch, RUN_ID)

    def test_rejects_screen_or_overlay_still_open(self) -> None:
        for field in ("noOverlay", "noScreen", "connectionPresent"):
            with self.subTest(field=field):
                guest, launch = readiness_fixture()
                guest["guestWorldReadyAck"][field] = False
                launch["guestWorldReadyAck"][field] = False
                with self.assertRaisesRegex(AssertionError, field):
                    probe.validate_guest_readiness(guest, launch, RUN_ID)

    def test_rejects_boolean_server_player_count(self) -> None:
        guest, launch = readiness_fixture()
        launch["players"] = True
        with self.assertRaisesRegex(AssertionError, "both connected clients"):
            probe.validate_guest_readiness(guest, launch, RUN_ID)

    def test_requires_equal_age_checkpoints_for_all_required_effects(self) -> None:
        host, guest = checkpoint_fixture()
        counts = probe.validate_checkpoints(host, guest)
        self.assertEqual(10, len(counts["88005"]))
        self.assertEqual(10, len(counts["88006"]))

    def test_rejects_checkpoint_divergence(self) -> None:
        host, guest = checkpoint_fixture()
        guest["stateHashes"]["88006:45:0:false"] = "different"
        with self.assertRaisesRegex(AssertionError, "diverged"):
            probe.validate_checkpoints(host, guest)

    def test_rejects_missing_required_fluid_checkpoints(self) -> None:
        for seed in ("88005", "88006"):
            with self.subTest(seed=seed):
                host, guest = checkpoint_fixture()
                host["stateHashes"] = {key: value for key, value in host["stateHashes"].items() if not key.startswith(seed + ":")}
                guest["stateHashes"] = {key: value for key, value in guest["stateHashes"].items() if not key.startswith(seed + ":")}
                with self.assertRaisesRegex(AssertionError, "Too few shared"):
                    probe.validate_checkpoints(host, guest)

    def test_rejects_non_boolean_client_success(self) -> None:
        guest, launch = readiness_fixture()
        guest["success"] = "true"
        with self.assertRaisesRegex(AssertionError, "guest probe failed"):
            probe.validate_client_success({"success": True}, guest)


if __name__ == "__main__":
    unittest.main()
