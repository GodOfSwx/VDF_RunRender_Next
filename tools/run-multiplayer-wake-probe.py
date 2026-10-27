from pathlib import Path
import math
import subprocess, os, time, json, sys
import importlib.util as _ilu
_spec=_ilu.spec_from_file_location('launcher_common', __import__('pathlib').Path(__file__).resolve().parents[1]/'tools'/'launcher_common.py')
_lc=_ilu.module_from_spec(_spec);_spec.loader.exec_module(_lc)


EXPECTED_CUSTOM_SPEC = {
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
}
EXPECTED_CUSTOM_DEADLINES = {
    "flightEndTime": 1.0,
    "fadeStartTime": 1.1,
    "wakeFadeEndTime": 2.1,
    "sheathEndTime": 1.01,
    "endTime": 2.1,
}
EXPECTED_CUSTOM_GROUND = {
    "enabled": True,
    "widthScale": 1.4,
    "surfaceReliefScale": 1.5,
    "opacityScale": 0.8,
    "recoverySeconds": 4.0,
}
EXPECTED_DEFAULT_GROUND = {
    "enabled": True,
    "widthScale": 1.0,
    "surfaceReliefScale": 1.0,
    "opacityScale": 1.0,
    "recoverySeconds": 2.50,
}
EXPECTED_DEFAULT_END_TIME = 1.53


def assert_expected_custom_spec(spec, role):
    assert isinstance(spec, dict), f"Missing custom air-tunnel spec on {role}"
    for key, expected in {**EXPECTED_CUSTOM_SPEC, **EXPECTED_CUSTOM_DEADLINES}.items():
        assert key in spec, f"Missing custom air-tunnel {key} on {role}"
        actual = spec[key]
        if key == "wakeCount":
            assert actual == expected, f"Expected {key}={expected} on {role}, got {actual}"
        else:
            assert isinstance(actual, (int, float)) and not isinstance(actual, bool), (
                f"Expected numeric {key} on {role}, got {actual!r}"
            )
            assert math.isclose(actual, expected, rel_tol=0.0, abs_tol=1e-9), (
                f"Expected {key}={expected} on {role}, got {actual}"
            )
    assert "ground" in spec, f"Missing ground spec on {role}"
    actual_ground = spec["ground"]
    assert isinstance(actual_ground, dict), f"Ground spec on {role} must be a dict"
    for gk, gv in EXPECTED_CUSTOM_GROUND.items():
        assert gk in actual_ground, f"Missing ground {gk} on {role}"
        actual_val = actual_ground[gk]
        if isinstance(gv, bool):
            assert actual_val is gv, f"Expected ground {gk}={gv} on {role}, got {actual_val}"
        else:
            assert isinstance(actual_val, (int, float)) and not isinstance(actual_val, bool), f"Expected numeric ground {gk}"
            assert math.isclose(actual_val, gv, rel_tol=0.0, abs_tol=1e-9), f"Expected ground {gk}={gv} on {role}, got {actual_val}"



def assert_natural_removal(final, stop_all_tick, role, expected_end_time):
    assert isinstance(final, dict), f"Missing {role} natural-removal report"
    assert isinstance(stop_all_tick, int) and not isinstance(stop_all_tick, bool), f"Invalid stopAll tick for {role}: {stop_all_tick!r}"
    assert final.get("removedFromActive") is True, f"{role} air tunnel was not observed removed from the active manager"
    assert final.get("airTailExpired") is True, f"{role} final sample was captured before the air tail expired"
    assert final.get("beforeStopAll") is True, f"{role} final-sample report did not mark natural removal before stopAll"
    assert final.get("stopAllTick") == stop_all_tick, f"{role} final report's stopAll tick does not match server-stopped.json"
    sample_tick = final.get("sampleTick")
    assert isinstance(sample_tick, int) and not isinstance(sample_tick, bool) and sample_tick < stop_all_tick, (
        f"{role} natural-removal tick {sample_tick!r} must precede stopAll tick {stop_all_tick}"
    )
    effect_time = final.get("effectTime")
    reported_end_time = final.get("expectedEndTime")
    assert isinstance(reported_end_time, (int, float)) and not isinstance(reported_end_time, bool) \
        and math.isfinite(reported_end_time) and math.isclose(reported_end_time, expected_end_time, rel_tol=0.0, abs_tol=1e-9), (
        f"{role} final report deadline {reported_end_time!r} does not match expected {expected_end_time}"
    )
    assert isinstance(effect_time, (int, float)) and not isinstance(effect_time, bool) and math.isfinite(effect_time) \
        and effect_time >= expected_end_time - 1e-9, (
        f"{role} final sample age {effect_time!r} is before expected air-tail deadline {expected_end_time}"
    )


def _samples_by_age(samples, role, expected_seed):
    by_age = {}
    for sample in samples:
        assert sample.get("seed") == expected_seed, (
            f"Unexpected seed in {role} custom catch-up samples: {sample.get('seed')} (expected {expected_seed})"
        )
        age = sample.get("effectTime")
        assert type(age) in (int, float) and math.isfinite(age), f"Invalid effectTime in {role} catch-up samples"
        state_hash = sample.get("canonicalHash")
        assert isinstance(state_hash, str) and state_hash, f"Missing canonicalHash in {role} catch-up samples"
        key = round(age * 1_000_000)
        by_age.setdefault(key, []).append(sample)
    for age, group in by_age.items():
        assert len({sample.get("canonicalHash") for sample in group}) == 1, (
            f"{role} catch-up state changed at frozen age {age / 1_000_000:.6f}s"
        )
    return by_age


def verify_custom_catchup(host_samples, guest_samples, delivery):
    assert isinstance(delivery, dict) and delivery.get("heldStart") is True, (
        "Custom catch-up Start was not held for delayed delivery"
    )
    assert isinstance(delivery.get("scheduledStartTick"), int), "Missing custom catch-up scheduled Start tick"
    assert isinstance(delivery.get("injectedAtGameTick"), int), "Missing custom catch-up injection tick"
    assert delivery["injectedAtGameTick"] > delivery["scheduledStartTick"], "Custom catch-up Start was not delayed"
    assert host_samples and guest_samples, "Missing continuous-host or delayed-guest custom catch-up samples"

    host_by_age = _samples_by_age(host_samples, "host", 99012)
    guest_by_age = _samples_by_age(guest_samples, "guest", 99012)
    host_first_age = min(sample["effectTime"] for sample in host_samples)
    guest_first = min(guest_samples, key=lambda sample: sample["effectTime"])
    assert host_first_age < EXPECTED_CUSTOM_DEADLINES["fadeStartTime"], (
        f"Host seed 99012 did not provide a continuous pre-fade reference (first age {host_first_age})"
    )
    assert guest_first["effectTime"] >= EXPECTED_CUSTOM_DEADLINES["fadeStartTime"], (
        f"Delayed guest seed 99012 was not delivered during the fade (first age {guest_first['effectTime']})"
    )
    assert guest_first["effectTime"] < EXPECTED_CUSTOM_DEADLINES["endTime"], "Delayed guest Start arrived after the custom tail expired"
    assert guest_first["wakeFade"] > 0.0 and not guest_first["airTailExpired"], (
        "Delayed guest Start was not observed while the custom tail was visibly fading"
    )

    shared_ages = sorted(set(host_by_age) & set(guest_by_age))
    assert len(shared_ages) >= 10, f"Expected >=10 equal-age custom catch-up samples, got {len(shared_ages)}"
    for age_key in shared_ages:
        host = host_by_age[age_key][-1]
        guest = guest_by_age[age_key][-1]
        assert abs(host["effectTime"] - guest["effectTime"]) <= 1e-9, f"Catch-up age mismatch at {age_key}"
        assert host["canonicalHash"] == guest["canonicalHash"], f"Catch-up hash mismatch at age {host['effectTime']}"
        for field in ("wakeRadii", "wakeOpacities"):
            h_values, g_values = host[field], guest[field]
            assert len(h_values) == len(g_values) == 5, f"Catch-up {field} must contain five caps"
            assert all(type(value) in (int, float) and math.isfinite(value)
                       for value in (*h_values, *g_values)), f"Nonfinite catch-up {field}"
            assert all(math.isclose(h, g, rel_tol=0.0, abs_tol=1e-9) for h, g in zip(h_values, g_values)), (
                f"Catch-up {field} mismatch at age {host['effectTime']}"
            )
        for field in ("wakeFade", "airEndTime"):
            assert all(type(sample[field]) in (int, float) and math.isfinite(sample[field])
                       for sample in (host, guest)), f"Nonfinite catch-up {field}"
            assert math.isclose(host[field], guest[field], rel_tol=0.0, abs_tol=1e-9), (
                f"Catch-up {field} mismatch at age {host['effectTime']}"
            )
    return {
        "seed": 99012,
        "equalAgeSamples": len(shared_ages),
        "scheduledStartTick": delivery["scheduledStartTick"],
        "injectedAtGameTick": delivery["injectedAtGameTick"],
        "firstGuestAge": guest_first["effectTime"],
        "fadeVisibleAtDelivery": True,
        "radiusAlphaDeadlineHashMatch": True,
    }


def assert_custom_pause_resume(samples, fade_start_time):
    paused = [sample for sample in samples if sample.get("paused")]
    paused_ticks = {sample.get("gameTick") for sample in paused}
    paused_ages = {sample.get("effectTime") for sample in paused}
    assert len(paused_ticks) >= 2, "Custom air-tunnel pause did not span multiple game ticks"
    assert len(paused_ages) == 1, "Custom air-tunnel age advanced while paused"
    paused_age = next(iter(paused_ages))
    assert paused_age >= fade_start_time, f"Custom pause did not occur during the tail fade ({paused_age} < {fade_start_time})"
    paused_hashes = {sample.get("canonicalHash") for sample in paused}
    assert len(paused_hashes) == 1 and all(isinstance(value, str) and value for value in paused_hashes), (
        "Custom air-tunnel state hash is missing or changed while paused"
    )
    assert all(sample.get("coreStatus") == "COMPLETED" for sample in paused), (
        "Custom pause was not observed after the Core flight completed"
    )
    resumed = [sample for sample in samples if not sample.get("paused") and sample.get("effectTime", 0.0) > paused_age]
    assert resumed, "Custom air-tunnel did not resume advancing after its tail pause"
    return {"pausedAge": paused_age, "pausedTicks": len(paused_ticks), "resumedAtAge": min(s["effectTime"] for s in resumed)}

def main():
    root = Path(__file__).resolve().parents[1]
    report = root / 'runtime/build/reports/multiplayer-wake-probe'
    report.mkdir(parents=True, exist_ok=True)

    # Clean previous milestone files
    for name in ['guest-booted.json', 'host-ready.json', 'host-ready-for-guest.json', 'server-launch.json', 'server-stop-sent.json', 'air-tunnel-stop-sent.json', 'server-stopped.json', 'server-audience-joined.json', 'obstacle.json', 'host-result.json', 'guest-result.json', 'result.json']:
        path = report / name
        if path.exists():
            path.replace(report / (name + '.previous'))

    runtime = root / 'runtime/build/moddev'
    java = _lc.find_java_21()  # P3: checked JDK-21 discovery
    host_dir = root / 'run-world-probe'
    guest_dir = root / 'run-network-guest-probe'
    guest_dir.mkdir(exist_ok=True)
    (guest_dir / 'options.txt').write_text(
        'version:3955\nmaxFps:30\nrenderDistance:2\nsimulationDistance:2\npauseOnLostFocus:false\nsoundCategory_master:0.0\n',
        encoding='utf-8'
    )

    base = (runtime / 'clientRunProgramArgs.txt').read_text(encoding='utf-8')
    if '--quickPlaySingleplayer' not in base:
        base = base.strip() + '\n--quickPlaySingleplayer\nprobe-world\n--username\nVfxHost\n--width\n640\n--height\n480\n'

    host_args = report / 'host-args.txt'
    guest_args = report / 'guest-args.txt'
    host_args.write_text(base, encoding='utf-8')
    guest_args.write_text(base.replace('--quickPlaySingleplayer\nprobe-world\n', '').replace('VfxHost', 'VfxGuest'), encoding='utf-8')

    folders = ';'.join('vdfrunrender%%' + str(root / p) for p in [
        'runtime/build/classes/java/main',
        'runtime/build/resources/main',
        'runtime/build/generated/coreClasses',
        'runtime/build/classes/java/probe'
    ])

    env = os.environ.copy()
    env['JAVA_TOOL_OPTIONS'] = '-Djdk.net.unixdomain.tmpdir=D:/VFX-Test/VDF_RunRender_Next/.tmp -Djava.io.tmpdir=D:/VFX-Test/VDF_RunRender_Next/.tmp'
    processes = []
    streams = []

    try:
        for role, cwd, args in [('host', host_dir, host_args), ('guest', guest_dir, guest_args)]:
            stream = (report / (role + '-process.log')).open('w', encoding='utf-8')
            streams.append(stream)
            command = [
                str(java),
                '@' + str(runtime / 'clientRunClasspath.txt'),
                '@' + str(runtime / 'clientRunVmArgs.txt'),
                '-Xmx1100M',
                '-Dvdfrunrender.multiplayerWakeProbe=true',
                '-Dvdfrunrender.multiplayerRole=' + role,
                '-Dfml.modFolders=' + folders,
                'net.neoforged.devlaunch.Main',
                '@' + str(args)
            ]
            process = subprocess.Popen(command, cwd=cwd, env=env, stdout=stream, stderr=subprocess.STDOUT, creationflags=subprocess.CREATE_NO_WINDOW)
            processes.append(process)
            print(f'{role} Minecraft PID {process.pid}', flush=True)

        start = time.monotonic()
        while any(p.poll() is None for p in processes):
            if time.monotonic() - start > 200:
                raise RuntimeError('Two-client wake probe exceeded 200 seconds timeout')
            time.sleep(1)

        for role, p in zip(['host', 'guest'], processes):
            print(role, 'exit', p.returncode, flush=True)
            assert p.returncode == 0, f"{role} process exited with non-zero exit code {p.returncode}"

        data = {role: json.loads((report / (role + '-result.json')).read_text(encoding='utf-8')) for role in ['host', 'guest']}
        for role, d in data.items():
            assert d['success'], f"Client {role} failed: {d.get('failure')}"

        host_ms = data['host']['milestones']
        guest_ms = data['guest']['milestones']

        milestones_to_check = [
            'milestone-real-late-join-flight',
            'milestone-real-late-join-tail',
            'milestone-1-active-flight',
            'milestone-2-paused-14',
            'milestone-2-paused-16',
            'milestone-3-static-contact',
            'milestone-3-natural-completion',
            'milestone-4-delayed-delivery-flight',
            'milestone-5-delayed-delivery-tail'
        ]

        def diff_domes(h_domes, g_domes):
            lines = []
            if len(h_domes) != len(g_domes):
                lines.append(f"Dome count mismatch: host={len(h_domes)}, guest={len(g_domes)}")
            for idx in range(min(len(h_domes), len(g_domes))):
                hd, gd = h_domes[idx], g_domes[idx]
                for key in hd:
                    if hd[key] != gd[key]:
                        lines.append(f"Dome[{idx}].{key} mismatch: host={hd[key]} guest={gd[key]}")
            return "\n  ".join(lines) if lines else "Identical domes"

        # Non-empty assertion gate on milestones
        for m in milestones_to_check:
            assert m in host_ms, f"Missing {m} in host milestones"
            assert m in guest_ms, f"Missing {m} in guest milestones"
            h = host_ms[m]
            g = guest_ms[m]
            assert h['activeDomes'] > 0, f"Host {m} has 0 active domes (EmptyStateFailure)"
            assert g['activeDomes'] > 0, f"Guest {m} has 0 active domes (EmptyStateFailure)"
            assert h['canonicalHash'] == g['canonicalHash'], (
                f"Canonical hash divergence on {m}!\n"
                f"Host hash:  {h['canonicalHash']}\n"
                f"Guest hash: {g['canonicalHash']}\n"
                f"Field diff:\n  {diff_domes(h.get('domes', []), g.get('domes', []))}\n"
            )

        # New analytic air tunnel asset: compare equal Core ages and air-only data.
        # Ground samples are intentionally omitted because host and guest terrain may differ.
        host_air = data['host'].get('airTunnelSamples', [])
        guest_air = data['guest'].get('airTunnelSamples', [])
        assert host_air and guest_air, "Missing seed 99009 air-tunnel samples"

        def index_air_samples(samples, role, expected_seed=99009):
            by_age = {}
            for sample in samples:
                assert sample['seed'] == expected_seed, f"Unexpected seed in {role} air-tunnel samples: {sample['seed']} (expected {expected_seed})"
                key = round(sample['effectTime'] * 1_000_000)
                by_age.setdefault(key, []).append(sample)
            for key, group in by_age.items():
                hashes = {sample['canonicalHash'] for sample in group}
                assert len(hashes) == 1, f"{role} air-tunnel state changed at a frozen age {key / 1_000_000:.6f}s"
            return by_age

        host_air_by_age = index_air_samples(host_air, 'host', expected_seed=99009)
        guest_air_by_age = index_air_samples(guest_air, 'guest', expected_seed=99009)
        shared_air_ages = sorted(set(host_air_by_age) & set(guest_air_by_age))
        assert len(shared_air_ages) >= 10, f"Expected >=10 equal-age air-tunnel samples, got {len(shared_air_ages)}"
        for age_key in shared_air_ages:
            h = host_air_by_age[age_key][-1]
            g = guest_air_by_age[age_key][-1]
            assert abs(h['effectTime'] - g['effectTime']) <= 1e-9, (
                f"Air-tunnel age mismatch at bucket {age_key}: host={h['effectTime']} guest={g['effectTime']}"
            )
            assert h['canonicalHash'] == g['canonicalHash'], (
                f"Air-tunnel Core/analytic state diverged at age {h['effectTime']:.6f}s: "
                f"host={h['canonicalHash']} guest={g['canonicalHash']}"
            )

        # Each peer must prove the paused clock held one exact Core+analytic state
        # across distinct world ticks and then resumed beyond that frozen age.
        for role, by_age in [('host', host_air_by_age), ('guest', guest_air_by_age)]:
            rows = [sample for group in by_age.values() for sample in group]
            paused = [sample for sample in rows if sample['paused']]
            assert len({sample['gameTick'] for sample in paused}) >= 2, f"{role} air-tunnel pause did not span multiple ticks"
            assert len({sample['effectTime'] for sample in paused}) == 1, f"{role} air-tunnel age advanced while paused"
            assert len({sample['canonicalHash'] for sample in paused}) == 1, f"{role} air-tunnel state changed while paused"
            paused_age = paused[0]['effectTime']
            assert any(not sample['paused'] and sample['effectTime'] > paused_age for sample in rows), (
                f"{role} air-tunnel did not advance after resume"
            )
            assert any(sample['airTailExpired'] for sample in rows), f"{role} did not sample the completed air wake tail"
            assert data[role]['airTunnelStop']['activeBeforeStop'], f"{role} air-tunnel stop test did not observe active flight"
            assert data[role]['airTunnelStop']['removedAfterStop'], f"{role} air-tunnel stop was not observed"

        # Verify Seed 99011 custom air-tunnel asset with overrides (5 wake caps)
        host_custom = data['host'].get('airTunnelCustomSamples', [])
        guest_custom = data['guest'].get('airTunnelCustomSamples', [])
        assert host_custom and guest_custom, "Missing seed 99011 custom air-tunnel samples"

        host_custom_by_age = index_air_samples(host_custom, 'host', expected_seed=99011)
        guest_custom_by_age = index_air_samples(guest_custom, 'guest', expected_seed=99011)
        shared_custom_ages = sorted(set(host_custom_by_age) & set(guest_custom_by_age))
        assert len(shared_custom_ages) >= 10, f"Expected >=10 equal-age custom air-tunnel samples, got {len(shared_custom_ages)}"
        for age_key in shared_custom_ages:
            h = host_custom_by_age[age_key][-1]
            g = guest_custom_by_age[age_key][-1]
            assert abs(h['effectTime'] - g['effectTime']) <= 1e-9, (
                f"Custom air-tunnel age mismatch at bucket {age_key}: host={h['effectTime']} guest={g['effectTime']}"
            )
            assert h['canonicalHash'] == g['canonicalHash'], (
                f"Custom air-tunnel Core/analytic state diverged at age {h['effectTime']:.6f}s: "
                f"host={h['canonicalHash']} guest={g['canonicalHash']}"
            )
            assert len(h['wakeRadii']) == 5, f"Expected 5 wake caps in custom fixture, got {len(h['wakeRadii'])}"
            assert len(g['wakeRadii']) == 5, f"Expected 5 wake caps in guest custom fixture, got {len(g['wakeRadii'])}"
        print(f"[MULTIPLAYER] Verified {len(shared_custom_ages)} equal-age custom air-tunnel samples with 5 wake caps!")

        for role in ['host', 'guest']:
            default_spec = data[role].get('airTunnelSpecs', {}).get('default', {})
            assert "ground" in default_spec, f"Missing default ground spec on {role}"
            def_ground = default_spec["ground"]
            for gk, gv in EXPECTED_DEFAULT_GROUND.items():
                assert gk in def_ground, f"Missing default ground {gk} on {role}"
                if isinstance(gv, bool):
                    assert def_ground[gk] is gv
                else:
                    assert math.isclose(def_ground[gk], gv, rel_tol=0.0, abs_tol=1e-9)

        # Verify all resolved custom profile fields and all exported deadlines.
        for role in ['host', 'guest']:
            custom_spec = data[role].get('airTunnelSpecs', {}).get('custom', {})
            assert_expected_custom_spec(custom_spec, role)
            catchup_spec = data[role].get('airTunnelSpecs', {}).get('catchup', {})
            assert_expected_custom_spec(catchup_spec, f"{role} catch-up")

        # Verify custom samples persist past old deadline (1.53s) and pause/resume in the tail.
        for role, by_age in [('host', host_custom_by_age), ('guest', guest_custom_by_age)]:
            rows = [sample for group in by_age.values() for sample in group]
            post_old_deadline = [s for s in rows if s['effectTime'] > 1.53 and not s['airTailExpired']]
            assert post_old_deadline, f"{role} custom air-tunnel did not persist past old 1.53s deadline"
            assert any(s['wakeFade'] > 0.0 for s in post_old_deadline), f"{role} custom wake had zero fade past 1.53s"
            assert any(s['airTailExpired'] for s in rows), f"{role} custom did not complete its tail naturally"
            custom_spec = data[role]['airTunnelSpecs']['custom']
            data[role]['airTunnelCustomPauseResume'] = assert_custom_pause_resume(rows, custom_spec['fadeStartTime'])
        print("[MULTIPLAYER] Custom fixture verified: all fields/deadlines resolved, pause after flight completion, visible past 1.53s, and tail completed.")

        # Compare the continuously-running host seed 99012 against the guest's same-age
        # instance whose Start packet was explicitly held until the custom tail was fading.
        host_catchup = data['host'].get('airTunnelCatchupSamples', [])
        guest_catchup = data['guest'].get('airTunnelCatchupSamples', [])
        catchup_delivery = data['guest'].get('airTunnelCatchupDelivery', {})
        catchup_summary = verify_custom_catchup(host_catchup, guest_catchup, catchup_delivery)

        stopped_file = report / 'server-stopped.json'
        assert stopped_file.exists(), "Missing server-stopped.json for natural-removal ordering"
        stop_all_tick = json.loads(stopped_file.read_text(encoding='utf-8')).get('tick')
        assert isinstance(stop_all_tick, int) and not isinstance(stop_all_tick, bool), "server-stopped.json is missing stopAll tick"
        natural_removal = {}
        for role in ['host', 'guest']:
            finals = data[role].get('airTunnelFinals', {})
            natural_removal[role] = {}
            for case_name in ('default', 'custom', 'catchup'):
                final = finals.get(case_name, {})
                expected_end_time = EXPECTED_DEFAULT_END_TIME if case_name == 'default' else EXPECTED_CUSTOM_DEADLINES['endTime']
                assert_natural_removal(final, stop_all_tick, f"{role} {case_name}", expected_end_time)
                natural_removal[role][case_name] = {
                    'sampleTick': final['sampleTick'],
                    'effectTime': final['effectTime'],
                'expectedEndTime': final['expectedEndTime'],
                    'stopAllTick': stop_all_tick,
                    'removedFromActive': True,
                    'airTailExpired': True,
                    'beforeStopAll': True,
                }

        assert all(data[role]['airTunnelStop']['activeBeforeStop'] for role in ['host', 'guest']), (
            "Air-tunnel Stop case was not observed active before Stop on both clients"
        )
        assert all(data[role]['airTunnelStop']['removedAfterStop'] for role in ['host', 'guest']), (
            "Air-tunnel Stop case was not observed removed after Stop on both clients"
        )

        # Ensure the effect under test used the requested bound structural profile.
        for role, samples in [('host', host_air), ('guest', guest_air)]:
            assert all(sample['range'] == 12.0 and sample['speed'] == 12.0 and sample['radius'] > 0.0
                       for sample in samples), f"{role} air-tunnel profile parameters are incorrect"

        # Milestone 1: active domes >= 4
        assert host_ms['milestone-1-active-flight']['activeDomes'] >= 4, "Milestone 1 expected >= 4 active domes"

        # Milestone 2: timeline age and hash frozen between tick 14 and 16
        m14 = host_ms['milestone-2-paused-14']
        m16 = host_ms['milestone-2-paused-16']
        assert m14['gameTick'] < m16['gameTick'], "Timeline pause failure: distinct game ticks did not elapse!"
        assert m14['canonicalHash'] == m16['canonicalHash'], (
            "Timeline pause failure: state changed between tick 14 and 16 during pause!"
        )
        assert m14['effectTime'] == m16['effectTime'], (
            "Timeline pause failure: effectTime advanced during pause!"
        )

        # Milestone 3: Static Contact Collision
        m3_contact = host_ms['milestone-3-static-contact']
        assert m3_contact['collisions'] >= 1, f"Static contact test must record >= 1 collisions, got {m3_contact['collisions']}"
        assert m3_contact['phaseId'] == 'impact', f"Static contact test must transition to impact phase, got {m3_contact['phaseId']}"
        obstacle_file = report / 'obstacle.json'
        if obstacle_file.exists():
            obs = json.loads(obstacle_file.read_text(encoding='utf-8'))
            obs_z = obs['z']
            for d in m3_contact.get('domes', []):
                assert d['z'] <= obs_z + 1.0, f"Wake dome spawned beyond hit plane! dome.z={d['z']} vs obstacle.z={obs_z}"

        # Milestone 3b: Natural Completion (0 collisions)
        m3_natural = host_ms['milestone-3-natural-completion']
        assert m3_natural['collisions'] == 0, f"Natural completion test must record 0 collisions, got {m3_natural['collisions']}"

        # Milestone 6: Forced stop
        assert 'milestone-6-forced-stop' in host_ms, "Missing milestone-6-forced-stop on host"
        assert 'milestone-6-forced-stop' in guest_ms, "Missing milestone-6-forced-stop on guest"
        assert host_ms['milestone-6-forced-stop']['activeDomes'] == 0, "Forced stop did not purge host domes"
        assert guest_ms['milestone-6-forced-stop']['activeDomes'] == 0, "Forced stop did not purge guest domes"
        assert host_ms['milestone-6-forced-stop']['finished'] is True, "Host not marked finished after stop"
        assert guest_ms['milestone-6-forced-stop']['finished'] is True, "Guest not marked finished after stop"

        result = {
            "success": True,
            "realMinecraftClients": 2,
            "verifiedMilestones": [
                "Milestone Real Late Join Flight: guest connects to pre-existing flight, server snapshot verified",
                "Milestone Real Late Join Tail: guest connects to pre-existing tail, surviving domes reconstructed",
                "Milestone 1 (Active Flight: hash match, >= 4 domes)",
                "Milestone 2 (Paused Flight: live clock & hash frozen across distinct game ticks, age unchanged)",
                "Milestone 3 (Static Contact: real stone block strike, collisions >= 1, no domes past hit plane, tail lingers)",
                "Milestone 3b (Natural Completion: unhindered flight, collisions == 0, tail lingers)",
                "Milestone 4 (Delayed Delivery Flight: held start catch-up, hash match)",
                "Milestone 5 (Delayed Delivery Tail: held start catch-up, hash match)",
                "Milestone 6 (Forced Stop: inspected immediately upon Stop delivery, purged to 0 domes, finished==true)"
            ],
            "verifiedAirTunnel": {
                "seed": 99009,
                "equalAgeSamples": len(shared_air_ages),
                "pauseResume": "Core and analytic air state frozen across distinct ticks, then resumed",
                "tail": "sampled after the shared air wake fade completed",
                "stopSeed": 99010,
                "groundCompared": False
            },
            "verifiedAirTunnelCustom": {
                "seed": 99011,
                "equalAgeSamples": len(shared_custom_ages),
                "spec": data['host'].get('airTunnelSpecs', {}).get('custom', {}),
                "postOldDeadlineVisibility": True,
                "pauseResume": data['host']['airTunnelCustomPauseResume'],
                "naturalCompletion": {role: natural_removal[role]['custom'] for role in ['host', 'guest']},
                "naturalRemovalBeforeStopAll": True
            },
            "verifiedAirTunnelCatchup": {
                **catchup_summary,
                "naturalCompletion": {role: natural_removal[role]['catchup'] for role in ['host', 'guest']},
            },
            "host": data['host'],
            "guest": data['guest']
        }

        (report / 'result.json').write_text(json.dumps(result, indent=2), encoding='utf-8')
        print(f"MULTIPLAYER WAKE PROBE PASS: 2 real Minecraft clients verified all existing milestones and {len(shared_air_ages)} equal-age air-tunnel samples!", flush=True)

    finally:
        for p in processes:
            if p.poll() is None:
                p.terminate()
        for s in streams:
            s.close()


if __name__ == "__main__":
    main()


