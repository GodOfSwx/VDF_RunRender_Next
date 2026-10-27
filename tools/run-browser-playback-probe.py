#!/usr/bin/env python3
"""Browser playback routing probe (P3-normalized: no module-level side effects).

Launch behavior is identical to before; the executable part now lives in
main() so importing the module (for tests or shared helpers) never deletes
reports or starts a client, and JAVA_TOOL_OPTIONS derives .tmp from the
project root instead of a machine-specific drive letter.
"""
from pathlib import Path
import json
import os
import subprocess
import time
import importlib.util

ROOT = Path(__file__).resolve().parents[1]
_spec = importlib.util.spec_from_file_location('launcher_common', ROOT / 'tools' / 'launcher_common.py')
_lc = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(_lc)


def run(timeout_seconds: int = 150) -> dict:
    report = ROOT / 'runtime/build/reports/browser-playback-routing-probe'
    report.mkdir(parents=True, exist_ok=True)
    for name in ['result.json', 'client.log']:
        (report / name).unlink(missing_ok=True)

    runtime = ROOT / 'runtime/build/moddev'
    java = _lc.find_java_21()  # P3: checked JDK-21 discovery

    client_dir = ROOT / 'run-world-probe'
    client_dir.mkdir(exist_ok=True)

    base = (runtime / 'clientRunProgramArgs.txt').read_text(encoding='utf-8')
    if '--quickPlaySingleplayer' not in base:
        base = base.strip() + '\n--quickPlaySingleplayer\nprobe-world\n--username\nVfxBrowserProbe\n--width\n640\n--height\n480\n'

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

    command = [
        str(java),
        '@' + str(runtime / 'clientRunClasspath.txt'),
        '@' + str(runtime / 'clientRunVmArgs.txt'),
        '-Xmx1100M',
        '-Dvdfrunrender.browserPlaybackRoutingProbe=true',
        '-Dfml.modFolders=' + folders,
        'net.neoforged.devlaunch.Main',
        '@' + str(args_file)
    ]

    print('Starting Real Client Browser Playback Routing Probe...', flush=True)
    with (report / 'client.log').open('w', encoding='utf-8') as stream:
        process = subprocess.Popen(
            command,
            cwd=client_dir,
            env=env,
            stdout=stream,
            stderr=subprocess.STDOUT,
            creationflags=subprocess.CREATE_NO_WINDOW
        )
        print(f'Browser probe Minecraft PID {process.pid}', flush=True)
        try:
            start = time.monotonic()
            while process.poll() is None:
                if time.monotonic() - start > timeout_seconds:
                    process.terminate()
                    raise RuntimeError(f'Browser playback probe timed out after {timeout_seconds} seconds')
                time.sleep(1)

            print(f'Client exited with code {process.returncode}', flush=True)
            if process.returncode != 0:
                raise RuntimeError(f'Minecraft client failed with return code {process.returncode}')

            result_path = report / 'result.json'
            if not result_path.exists():
                raise ValueError(f"Missing probe result file: {result_path}")
            data = json.loads(result_path.read_text(encoding='utf-8'))
            if data.get('success') is not True:
                raise ValueError(f"Probe reported failure: {data.get('failure')}")
            print('Browser Playback Routing Probe SUCCESS:', flush=True)
            print(json.dumps(data, indent=2), flush=True)
            return data
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=15)
                except Exception:
                    process.kill()


if __name__ == '__main__':
    run()
