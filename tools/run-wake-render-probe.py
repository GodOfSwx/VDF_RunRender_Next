#!/usr/bin/env python3
"""Wake render probe (P3-normalized: no module-level side effects).

Launch behavior is identical to before; the executable part now lives in
run() so importing the module never deletes reports or starts a client, and
JAVA_TOOL_OPTIONS derives .tmp from the project root instead of a
machine-specific drive letter. Assertions use require() so python -O
cannot strip verification.
"""
from pathlib import Path
import subprocess, os, time, json
import importlib.util as _ilu

ROOT = Path(__file__).resolve().parents[1]
_spec = _ilu.spec_from_file_location('launcher_common', ROOT / 'tools' / 'launcher_common.py')
_lc = _ilu.module_from_spec(_spec)
_spec.loader.exec_module(_lc)


def require(condition: bool, message: str) -> None:
    """P3: explicit raise (never assert) so `python -O` cannot strip verification."""
    if not condition:
        raise ValueError(message)


def run(timeout_seconds: int = 150) -> dict:
    report = ROOT / 'runtime/build/reports/wake-render-probe'
    report.mkdir(parents=True, exist_ok=True)

    # Clean previous report and png captures
    for name in ['render-telemetry.json', 'chase.png', 'side.png', 'front.png', 'wireframe.png', 'alpha-decay-0.52.png', 'alpha-decay-0.54.png']:
        p = report / name
        if p.exists():
            p.unlink()

    runtime = ROOT / 'runtime/build/moddev'
    java = _lc.find_java_21()  # P3: checked JDK-21 discovery
    client_dir = ROOT / 'run-world-probe'
    client_dir.mkdir(exist_ok=True)

    base = (runtime / 'clientRunProgramArgs.txt').read_text(encoding='utf-8')
    if '--quickPlaySingleplayer' not in base:
        base = base.strip() + '\n--quickPlaySingleplayer\nprobe-world\n--username\nVfxRenderProbe\n--width\n640\n--height\n480\n'

    args_file = report / 'client-args.txt'
    args_file.write_text(base, encoding='utf-8')

    folders = ';'.join('vdfrunrender%%' + str(ROOT / p) for p in [
        'runtime/build/classes/java/main',
        'runtime/build/resources/main',
        'runtime/build/generated/coreClasses',
        'runtime/build/classes/java/probe'
    ])

    env = os.environ.copy()
    task_tmp = (ROOT / '.tmp').as_posix()
    temp_options = f'-Djdk.net.unixdomain.tmpdir={task_tmp} -Djava.io.tmpdir={task_tmp}'
    env['JAVA_TOOL_OPTIONS'] = (env.get('JAVA_TOOL_OPTIONS', '') + ' ' + temp_options).strip()

    log_path = report / 'wake-render-process.log'
    stream = log_path.open('w', encoding='utf-8')

    command = [
        str(java),
        '@' + str(runtime / 'clientRunClasspath.txt'),
        '@' + str(runtime / 'clientRunVmArgs.txt'),
        '-Xmx1100M',
        '-Dvdfrunrender.wakeRenderProbe=true',
        '-Dfml.modFolders=' + folders,
        'net.neoforged.devlaunch.Main',
        '@' + str(args_file)
    ]

    print(f'Starting Real OpenGL Wake Client Render Probe...', flush=True)
    process = subprocess.Popen(command, cwd=client_dir, env=env, stdout=stream, stderr=subprocess.STDOUT, creationflags=subprocess.CREATE_NO_WINDOW)
    print(f'Minecraft client PID {process.pid}', flush=True)

    try:
        start = time.monotonic()
        while process.poll() is None:
            if time.monotonic() - start > timeout_seconds:
                process.terminate()
                raise RuntimeError(f'Wake render probe exceeded {timeout_seconds} seconds timeout')
            time.sleep(1)

        print(f'Client exited with code {process.returncode}', flush=True)
        if process.returncode != 0:
            raise RuntimeError(f'Minecraft client failed with return code {process.returncode}')

        telemetry_file = report / 'render-telemetry.json'
        require(telemetry_file.exists(), f"Missing telemetry file: {telemetry_file}")

        data = json.loads(telemetry_file.read_text(encoding='utf-8'))
        require(data.get('success') is True, f"Probe reported failure: {data.get('failure')}")

        # Verify PNG images exist and are non-empty
        for view in ['chase.png', 'side.png', 'front.png', 'wireframe.png']:
            img_path = report / view
            require(img_path.exists(), f"Missing captured PNG: {view}")
            require(img_path.stat().st_size > 1000, f"PNG capture too small: {view} ({img_path.stat().st_size} bytes)")

        # Verify Staircase Telemetry: each dome submits exactly 720 vertices (240 triangles * 3)
        staircase = data['staircaseTelemetry']
        require(len(staircase) == 6, f"Expected 6 staircase milestones, got {len(staircase)}")
        for entry in staircase:
            v = entry['submittedVertices']
            exp = entry['expectedVertices']
            require(v == exp, f"Staircase vertex mismatch at tick {entry['tick']}: expected {exp}, got {v}")
            require(v % 720 == 0, f"Vertex count {v} is not a multiple of 720")

        # Verify Continuous Alpha Decay Proof
        alpha_proof = data['continuousAlphaProof']
        require(alpha_proof['verticesA'] == 3600 and alpha_proof['verticesB'] == 3600,
                f"Discrete geometry was not flat between 0.52s and 0.54s! {alpha_proof}")
        require(alpha_proof['luminanceDecayed'] is True, f"Luminance did not decay: {alpha_proof}")
        require(alpha_proof.get('vertexAlphaDecayed') is True, f"Emitted vertex alpha did not decay: {alpha_proof}")

        # Verify Budget Enforcement
        budget = data['budgetEnforcement']
        require(budget['ampleBudget4096Admitted'] is True, "Ample budget 4096 did not admit wake")
        require(budget['tightBudget2000Dropped'] is True, "Tight budget 2000 did not drop dense wake")

        # Verify Zero Heap Allocation in Hot Render Loop
        zero_alloc = data['zeroAllocationAudit']
        require(zero_alloc['passed'] is True, f"Zero allocation audit failed: {zero_alloc}")
        require(zero_alloc['threadAllocatedBytes'] == 0, f"Detected heap allocations: {zero_alloc['threadAllocatedBytes']} bytes")

        print("WAKE RENDER PROBE PASS: Real OpenGL client telemetry verified across staircase geometry, continuous alpha decay, 4 view captures, budget enforcement, and 0 bytes heap allocation!", flush=True)
        return data

    finally:
        if process.poll() is None:
            process.terminate()
        stream.close()


if __name__ == '__main__':
    run()
