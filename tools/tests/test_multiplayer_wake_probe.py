import importlib.util
import math
from pathlib import Path
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "run-multiplayer-wake-probe.py"
SPEC = importlib.util.spec_from_file_location("multiplayer_wake_probe", SCRIPT)
probe = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(probe)


class MultiplayerWakeProbeChecksTest(unittest.TestCase):
    def test_custom_spec_checks_all_eleven_fields_and_five_deadlines(self):
        spec = {
            "wakeCount": 5,
            "sheathFrontRatio": 1.3,
            "sheathRearRatio": 1.2,
            "sheathRadiusScale": 1.1,
            "sheathOpacityScale": 0.7,
            "wakeRadiusStartRatio": 1.6,
            "wakeRadiusEndRatio": 3.2,
            "wakeExpansionStartSeconds": 0.0,
            "wakeExpansionEndSeconds": 0.8,
            "wakeFadeStartAfterFlightSeconds": 0.1,
            "wakeFadeEndAfterFlightSeconds": 1.1,
            "flightEndTime": 1.0,
            "fadeStartTime": 1.1,
            "wakeFadeEndTime": 2.1,
            "sheathEndTime": 1.01,
            "endTime": 2.1,
            "ground": {
                "enabled": True,
                "widthScale": 1.4,
                "surfaceReliefScale": 1.5,
                "opacityScale": 0.8,
                "recoverySeconds": 4.0,
            },
        }
        probe.assert_expected_custom_spec(spec, "host")

        for key in spec:
            if key == "ground":
                continue
            with self.subTest(key=key):
                wrong = dict(spec)
                wrong[key] = wrong[key] + 0.25 if key != "wakeCount" else 6
                with self.assertRaises(AssertionError):
                    probe.assert_expected_custom_spec(wrong, "host")
                missing = dict(spec)
                del missing[key]
                with self.assertRaises(AssertionError):
                    probe.assert_expected_custom_spec(missing, "host")

        # Ground specific assertions
        missing_ground = dict(spec)
        del missing_ground["ground"]
        with self.assertRaises(AssertionError):
            probe.assert_expected_custom_spec(missing_ground, "host")

        for gk in spec["ground"]:
            with self.subTest(ground_key=gk):
                wrong_g = dict(spec)
                wrong_g["ground"] = dict(spec["ground"])
                wrong_g["ground"][gk] = not wrong_g["ground"][gk] if gk == "enabled" else wrong_g["ground"][gk] + 0.5
                with self.assertRaises(AssertionError):
                    probe.assert_expected_custom_spec(wrong_g, "host")
                del wrong_g["ground"][gk]
                with self.assertRaises(AssertionError):
                    probe.assert_expected_custom_spec(wrong_g, "host")

    def test_natural_removal_must_be_before_stop_all(self):
        final = {
            "sampleTick": 100,
            "effectTime": 2.1,
            "expectedEndTime": 2.1,
            "airTailExpired": True,
            "removedFromActive": True,
            "beforeStopAll": True,
            "stopAllTick": 112,
        }
        probe.assert_natural_removal(final, 112, "host", expected_end_time=2.1)
        for invalid, stop_tick in [
            ({**final, "sampleTick": 112}, 112),
            ({**final, "sampleTick": 113}, 112),
            ({**final, "removedFromActive": False}, 112),
            ({**final, "airTailExpired": False}, 112),
            ({**final, "beforeStopAll": False}, 112),
            ({**final, "stopAllTick": 111}, 112),
            ({**final, "effectTime": math.inf}, 112),
            ({**final, "expectedEndTime": math.nan}, 112),
            ({**final, "expectedEndTime": 1.53}, 112),
        ]:
            with self.subTest(invalid=invalid, stop_tick=stop_tick):
                with self.assertRaises(AssertionError):
                    probe.assert_natural_removal(invalid, stop_tick, "host", expected_end_time=2.1)

    def test_catchup_requires_delayed_delivery_and_equal_age_air_state(self):
        host = []
        guest = []
        host.append({
            "seed": 99012,
            "effectTime": 0.1,
            "canonicalHash": "pre-fade",
            "wakeRadii": [1.6],
            "wakeOpacities": [0.8],
            "wakeFade": 0.0,
            "airEndTime": 2.1,
            "airTailExpired": False,
        })
        for i in range(12):
            age = 1.2 + i * 0.05
            sample = {
                "seed": 99012,
                "effectTime": age,
                "canonicalHash": f"hash-{i}",
                "wakeRadii": [1.6 + i],
                "wakeOpacities": [0.8 - i * 0.01],
                "wakeFade": 0.8 - i * 0.01,
                "airEndTime": 2.1,
                "airTailExpired": False,
            }
            sample["wakeRadii"] = [1.6 + i + cap * 0.1 for cap in range(5)]
            sample["wakeOpacities"] = [sample["wakeOpacities"][0] for _ in range(5)]
            host.append(dict(sample))
            guest.append(dict(sample))
        delivery = {
            "heldStart": True,
            "scheduledStartTick": 10,
            "injectedAtGameTick": 34,
            "firstSampleAge": 1.2,
        }
        summary = probe.verify_custom_catchup(host, guest, delivery)
        self.assertEqual(summary["equalAgeSamples"], 12)

        with self.assertRaises(AssertionError):
            probe.verify_custom_catchup(host, [], delivery)
        with self.assertRaises(AssertionError):
            probe.verify_custom_catchup(host, guest, {**delivery, "heldStart": False})
        early_guest = [dict(sample) for sample in guest]
        early_guest[0]["effectTime"] = 1.0
        with self.assertRaises(AssertionError):
            probe.verify_custom_catchup(host, early_guest, delivery)

        bad_guest = [dict(sample) for sample in guest]
        bad_guest[0]["wakeOpacities"] = [0.1]
        with self.assertRaises(AssertionError):
            probe.verify_custom_catchup(host, bad_guest, delivery)

        for invalid_hash in (None, ""):
            with self.subTest(invalid_hash=invalid_hash):
                bad_host = [{**s, "canonicalHash": invalid_hash} for s in host]
                bad_guest = [{**s, "canonicalHash": invalid_hash} for s in guest]
                with self.assertRaises(AssertionError):
                    probe.verify_custom_catchup(bad_host, bad_guest, delivery)
        bad_host = [{k: v for k, v in s.items() if k != "canonicalHash"} for s in host]
        bad_guest = [{k: v for k, v in s.items() if k != "canonicalHash"} for s in guest]
        with self.assertRaises(AssertionError):
            probe.verify_custom_catchup(bad_host, bad_guest, delivery)

        for field in ("wakeRadii", "wakeOpacities", "wakeFade", "airEndTime"):
            with self.subTest(nonfinite=field):
                bad_host = [dict(s) for s in host]
                bad_guest = [dict(s) for s in guest]
                bad_value = [math.inf] * 5 if field.startswith("wake") and field != "wakeFade" else math.inf
                bad_host[1][field] = bad_value
                bad_guest[0][field] = bad_value
                with self.assertRaises(AssertionError):
                    probe.verify_custom_catchup(bad_host, bad_guest, delivery)

    def test_custom_pause_is_in_tail_and_resumes(self):
        rows = [
            {"gameTick": 10, "effectTime": 1.1, "paused": True, "coreStatus": "COMPLETED", "canonicalHash": "frozen"},
            {"gameTick": 11, "effectTime": 1.1, "paused": True, "coreStatus": "COMPLETED", "canonicalHash": "frozen"},
            {"gameTick": 12, "effectTime": 1.1, "paused": True, "coreStatus": "COMPLETED", "canonicalHash": "frozen"},
            {"gameTick": 13, "effectTime": 1.1, "paused": False, "coreStatus": "COMPLETED", "canonicalHash": "frozen"},
            {"gameTick": 14, "effectTime": 1.15, "paused": False, "coreStatus": "COMPLETED", "canonicalHash": "advanced"},
        ]
        summary = probe.assert_custom_pause_resume(rows, fade_start_time=1.1)
        self.assertGreater(summary["resumedAtAge"], summary["pausedAge"])

        with self.assertRaises(AssertionError):
            probe.assert_custom_pause_resume(rows[:3], fade_start_time=1.1)
        with self.assertRaises(AssertionError):
            probe.assert_custom_pause_resume(rows, fade_start_time=1.2)
        changed = [dict(row) for row in rows]
        changed[1]["canonicalHash"] = "changed"
        with self.assertRaises(AssertionError):
            probe.assert_custom_pause_resume(changed, fade_start_time=1.1)
        missing_hash = [dict(row) for row in rows]
        missing_hash[0]["canonicalHash"] = ""
        with self.assertRaises(AssertionError):
            probe.assert_custom_pause_resume(missing_hash, fade_start_time=1.1)
        incomplete_core = [dict(row) for row in rows]
        incomplete_core[0]["coreStatus"] = "ACTIVE"
        with self.assertRaises(AssertionError):
            probe.assert_custom_pause_resume(incomplete_core, fade_start_time=1.1)


if __name__ == "__main__":
    unittest.main()
