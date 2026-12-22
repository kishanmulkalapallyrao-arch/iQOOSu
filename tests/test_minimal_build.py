import importlib.util
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location('minimal_build', ROOT / 'build_minimal.py')
BUILD = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(BUILD)


class MinimalBuildTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temporary = tempfile.TemporaryDirectory()
        cls.original = ROOT / 'app/src/main'
        cls.inputs = [cls.original / 'java/dev/iqoosu/manager' / name for name in BUILD.SHARED]
        cls.inputs += [cls.original / 'assets' / relative for relative in BUILD.PAYLOADS.values()]
        cls.before = {path: BUILD.digest(path) for path in cls.inputs}
        cls.source, cls.assets, cls.aidl = BUILD.stage(Path(cls.temporary.name))

    @classmethod
    def tearDownClass(cls):
        cls.temporary.cleanup()

    def test_original_sources_and_payloads_unchanged(self):
        self.assertEqual(self.before, {path: BUILD.digest(path) for path in self.inputs})

    def test_only_allowlisted_sources_are_shared(self):
        shared = set(BUILD.SHARED)
        local = {path.relative_to(BUILD.EDITION / 'java/dev/iqoosu/minimal').as_posix()
                 for path in (BUILD.EDITION / 'java/dev/iqoosu/minimal').rglob('*.java')}
        actual = {path.relative_to(self.source / 'dev/iqoosu/minimal').as_posix()
                  for path in self.source.rglob('*.java')}
        self.assertEqual(actual, shared | local)
        self.assertEqual(len(shared), 5)
        for path in self.source.rglob('*.java'):
            self.assertNotIn('dev.iqoosu.manager', path.read_text(encoding='utf-8'))
        self.assertIn('dev.iqoosu.minimal.bootstrap', self.aidl.read_text())

    def test_bridge_is_separate(self):
        wire = (self.source / 'dev/iqoosu/minimal/bootstrap/BridgeWire.java').read_text()
        self.assertIn('38767', wire)
        self.assertNotIn('38766', wire)

    def test_exact_runtime_asset_allowlist(self):
        runtime = {path.relative_to(self.assets).as_posix() for path in self.assets.rglob('*')
                   if path.is_file() and 'licenses' not in path.relative_to(self.assets).parts}
        expected = set(BUILD.PAYLOADS.values()) | {'root-setup/payloads.properties', 'kernel/hashes.properties'}
        expected |= {'kernel/' + name for name in BUILD.KERNEL_HASHES}
        self.assertEqual(runtime, expected)
        for path in self.assets.rglob('*'):
            self.assertFalse(any(excluded in path.name.lower() for excluded in ('susfs', 'nomount', 'zygisk', 'xposed')))

    def test_payload_hashes_match_transformed_assets(self):
        hashes = dict(line.split('=', 1) for line in
                      (self.assets / 'root-setup/payloads.properties').read_text().splitlines())
        self.assertEqual(set(hashes), {name + '.sha256' for name in BUILD.PAYLOADS})
        for name, relative in BUILD.PAYLOADS.items():
            self.assertEqual(hashes[name + '.sha256'], BUILD.digest(self.assets / relative))
        repair = (self.assets / 'repair-sux.sh').read_text()
        self.assertIn('dev.iqoosu.minimal', repair)
        self.assertNotIn('dev.iqoosu.manager', repair)
        self.assertNotEqual(BUILD.digest(self.assets / 'repair-sux.sh'), self.before[self.original / 'assets/repair-sux.sh'])

    def test_kernel_pins(self):
        hashes = dict(line.split('=', 1) for line in (self.assets / 'kernel/hashes.properties').read_text().splitlines())
        self.assertEqual(hashes, BUILD.KERNEL_HASHES)
        for name, expected in hashes.items():
            self.assertEqual(expected, BUILD.digest(self.assets / 'kernel' / name))

    def test_tampered_copy_is_rejected_before_writing(self):
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / 'must-not-exist'
            with self.assertRaisesRegex(ValueError, 'Checksum mismatch'):
                BUILD.checked_copy(self.assets / 'root-setup/timer', target, '0' * 64)
            self.assertFalse(target.exists())

    def test_manifest_exposes_only_launcher_and_scoped_reconnect_job(self):
        manifest = ET.parse(BUILD.EDITION / 'AndroidManifest.xml').getroot()
        attr = '{http://schemas.android.com/apk/res/android}'
        self.assertEqual(manifest.get('package'), 'dev.iqoosu.minimal')
        app = manifest.find('application')
        self.assertEqual(app.get(attr + 'allowBackup'), 'false')
        self.assertEqual([element.get(attr + 'name') for element in app if element.get(attr + 'exported') == 'true'], ['.MainActivity'])
        self.assertEqual([element.tag for element in app], ['activity', 'service', 'receiver', 'service'])
        receiver = app.find('receiver')
        self.assertEqual(receiver.get(attr + 'name'), '.AdbBootReceiver')
        self.assertEqual({action.get(attr + 'name') for action in receiver.findall('intent-filter/action')},
                         {'android.intent.action.BOOT_COMPLETED', 'android.intent.action.MY_PACKAGE_REPLACED'})
        service = app.findall('service')[1]
        self.assertEqual(service.get(attr + 'name'), '.AdbReconnectJob')
        self.assertEqual(service.get(attr + 'permission'), 'android.permission.BIND_JOB_SERVICE')
        permissions = {element.get(attr + 'name') for element in manifest.findall('uses-permission')}
        self.assertIn('android.permission.RECEIVE_BOOT_COMPLETED', permissions)
        self.assertNotIn('android.permission.QUERY_ALL_PACKAGES', permissions)


if __name__ == '__main__':
    unittest.main()
