from pathlib import Path
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
JAVA = Path.home() / 'scoop/apps/openjdk21/current/bin'


class RetentionTests(unittest.TestCase):
    def test_retention_coordinator(self):
        with tempfile.TemporaryDirectory() as directory:
            subprocess.run([str(JAVA / 'javac.exe'), '-d', directory,
                            str(ROOT / 'minimal-edition/java/dev/iqoosu/minimal/AdbRetention.java'),
                            str(ROOT / 'tests/minimal-retention/RetentionChecks.java')],
                           check=True, timeout=60)
            for scenario in ('no-root', 'properties', 'restart', 'immediate', 'delayed',
                             'timeout', 'exception', 'interrupted', 'save-failed',
                             'disable', 'disable-restart'):
                with self.subTest(scenario=scenario):
                    subprocess.run([str(JAVA / 'java.exe'), '-cp', directory,
                                    'dev.iqoosu.minimal.RetentionChecks', scenario],
                                   check=True, timeout=20)


if __name__ == '__main__':
    unittest.main()
