"""Package and run the Core determinism runner with pinned artifact hashes.

The dataset is embedded in DeterminismBundleMain.class. Supply the compiled
runner class, Core jar, and Gson jar from the same build; share the resulting
ZIP and its printed SHA-256 across all matrix machines.
"""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile

RUNNER = 'dev/archetype/vfx/core/DeterminismBundleMain.class'
ARTIFACTS = ('core.jar', RUNNER, 'gson.jar')


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def pack(output, core, runner, gson):
    output = Path(output)
    inputs = (Path(core), Path(runner), Path(gson))
    if output.resolve() in {p.resolve() for p in inputs}:
        raise ValueError('bundle output must differ from inputs')
    files = dict(zip(ARTIFACTS, (p.read_bytes() for p in inputs)))
    manifest = {'bundleSchema': 1, 'streamSchema': 3, 'checkpointSchema': 10,
                'executionRevision': 1, 'dataset': 'embedded-runner',
                'sha256': {name: sha256(data) for name, data in files.items()}}
    with zipfile.ZipFile(output, 'w', compression=zipfile.ZIP_DEFLATED) as archive:
        for name, data in files.items():
            archive.writestr(name, data)
        archive.writestr('manifest.json', json.dumps(manifest, sort_keys=True, separators=(',', ':')))
    return sha256(output.read_bytes())


def validate(path):
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        expected = {*ARTIFACTS, 'manifest.json'}
        if len(names) != len(expected) or set(names) != expected:
            raise ValueError('invalid bundle entries')
        files = {name: archive.read(name) for name in names}
    try:
        manifest = json.loads(files['manifest.json'])
        versions = {'bundleSchema': 1, 'streamSchema': 3, 'checkpointSchema': 10, 'executionRevision': 1}
        if not isinstance(manifest, dict) or any(type(manifest.get(k)) is not int or manifest[k] != v
                                                  for k, v in versions.items()):
            raise ValueError('unsupported bundle schema or revision')
        if manifest.get('dataset') != 'embedded-runner' or set(manifest['sha256']) != set(ARTIFACTS):
            raise ValueError('invalid bundle manifest')
        for name in ARTIFACTS:
            if manifest['sha256'][name] != sha256(files[name]):
                raise ValueError('artifact hash mismatch: ' + name)
    except (KeyError, TypeError, json.JSONDecodeError, UnicodeDecodeError) as exc:
        raise ValueError('invalid bundle manifest') from exc
    return files


def run(bundle, expected_sha256, java, mode, reference, candidate=None):
    archive_bytes = Path(bundle).read_bytes()
    if sha256(archive_bytes) != expected_sha256:
        raise ValueError('bundle hash mismatch')
    files = validate(io.BytesIO(archive_bytes))
    with tempfile.TemporaryDirectory(prefix='determinism-bundle-') as tmp:
        root = Path(tmp)
        for name in ARTIFACTS:
            path = root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(files[name])
        classpath = os.pathsep.join(str(root / n) for n in ('core.jar', 'gson.jar')) + os.pathsep + str(root)
        command = [java, '-cp', classpath, 'dev.archetype.vfx.core.DeterminismBundleMain', mode, str(reference)]
        if candidate is not None:
            command.append(str(candidate))
        return subprocess.call(command)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    package = commands.add_parser('pack')
    package.add_argument('--core', required=True)
    package.add_argument('--runner', required=True, help='compiled DeterminismBundleMain.class')
    package.add_argument('--gson', required=True)
    package.add_argument('--output', required=True)
    execute = commands.add_parser('run')
    execute.add_argument('--bundle', required=True)
    execute.add_argument('--sha256', required=True, help='expected SHA-256 printed when the bundle was packed')
    execute.add_argument('--java', default='java', help='Java 21 executable')
    execute.add_argument('mode', choices=('dump', 'verify'))
    execute.add_argument('reference_or_output')
    execute.add_argument('candidate', nargs='?')
    args = parser.parse_args()
    if args.command == 'pack':
        print('bundle SHA-256=' + pack(args.output, args.core, args.runner, args.gson))
        return 0
    if (args.mode == 'verify') != (args.candidate is not None):
        parser.error('verify needs a distinct candidate directory; dump takes only one directory')
    print('bundle SHA-256=' + sha256(Path(args.bundle).read_bytes()), flush=True)
    return run(args.bundle, args.sha256, args.java, args.mode, args.reference_or_output, args.candidate)


if __name__ == '__main__':
    raise SystemExit(main())
