import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
import zipfile
from unittest.mock import patch

MODULE = Path(__file__).resolve().parents[1] / 'determinism_bundle.py'
spec = importlib.util.spec_from_file_location('determinism_bundle', MODULE)
bundle = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bundle)


class BundleTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.inputs = [self.root / n for n in ('core.jar', 'runner.class', 'gson.jar')]
        for path in self.inputs:
            path.write_bytes(path.name.encode())
        self.archive = self.root / 'bundle.zip'
        bundle.pack(self.archive, *self.inputs)

    def rewrite(self, change):
        with zipfile.ZipFile(self.archive) as source:
            entries = {n: source.read(n) for n in source.namelist()
        }
        change(entries)
        with zipfile.ZipFile(self.archive, 'w') as out:
            for name, data in entries.items():
                out.writestr(name, data)

    def test_pack_has_pinned_artifact_hashes_and_schema(self):
        contents = bundle.validate(self.archive)
        self.assertEqual(contents['core.jar'], b'core.jar')
        metadata = json.loads(contents['manifest.json'])
        self.assertEqual(metadata['bundleSchema'], 1)
        self.assertEqual(metadata['streamSchema'], 3)

    def test_corrupt_and_missing_artifact_rejected(self):
        self.rewrite(lambda e: e.__setitem__('core.jar', b'changed'))
        with self.assertRaisesRegex(ValueError, 'hash'):
            bundle.validate(self.archive)
        bundle.pack(self.archive, *self.inputs)
        self.rewrite(lambda e: e.pop('gson.jar'))
        with self.assertRaisesRegex(ValueError, 'entries'):
            bundle.validate(self.archive)

    def test_invalid_schema_and_duplicate_entry_rejected(self):
        def alter(entries):
            data = json.loads(entries['manifest.json'])
            data['streamSchema'] = 99
            entries['manifest.json'] = json.dumps(data).encode()
        self.rewrite(alter)
        with self.assertRaisesRegex(ValueError, 'schema'):
            bundle.validate(self.archive)
        bundle.pack(self.archive, *self.inputs)
        with zipfile.ZipFile(self.archive, 'a') as out:
            out.writestr('core.jar', b'other')
        with self.assertRaisesRegex(ValueError, 'entries'):
            bundle.validate(self.archive)

    def test_launcher_rejects_wrong_pinned_bundle_hash_before_execution(self):
        with patch.object(bundle.subprocess, 'call') as execute:
            with self.assertRaisesRegex(ValueError, 'bundle hash'):
                bundle.run(self.archive, '0' * 64, 'java', 'dump', self.root / 'out')
            execute.assert_not_called()

    def test_launcher_supplies_verified_artifacts_to_java(self):
        digest = bundle.sha256(self.archive.read_bytes())
        def check(command):
            root = Path(command[2].split(bundle.os.pathsep)[-1])
            self.assertEqual((root / bundle.RUNNER).read_bytes(), b'runner.class')
            self.assertEqual((root / 'core.jar').read_bytes(), b'core.jar')
            self.assertEqual((root / 'gson.jar').read_bytes(), b'gson.jar')
            self.assertEqual(command[4], 'dump')
            return 0
        with patch.object(bundle.subprocess, 'call', side_effect=check):
            self.assertEqual(bundle.run(self.archive, digest, 'java', 'dump', self.root / 'out'), 0)


if __name__ == '__main__':
    unittest.main()
