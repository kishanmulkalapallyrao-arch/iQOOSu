"""Exercise visible UI on a dedicated emulator, without running root or KernelSU."""
import argparse
from pathlib import Path
import re
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ElementTree


PACKAGE = 'dev.iqoosu.minimal'


class Device:
    def __init__(self, serial, output):
        if not serial.startswith('emulator-'):
            raise ValueError('Use an isolated emulator, not a phone.')
        self.prefix = ['adb', '-s', serial]
        self.output = output
        self.checks = []
        if self.shell('getprop', 'ro.kernel.qemu').strip() != '1':
            raise ValueError('Device is not an emulator.')

    def adb(self, *arguments):
        return subprocess.check_output(self.prefix + list(arguments), timeout=40)

    def shell(self, *arguments):
        return self.adb('shell', *arguments).decode('utf-8', errors='replace')

    def tree(self):
        self.shell('uiautomator', 'dump', '/sdcard/iqoosu-ui-check.xml')
        return ElementTree.fromstring(self.shell('cat', '/sdcard/iqoosu-ui-check.xml'))

    def nodes(self, tree, label=None, kind=None):
        return [node for node in tree.iter('node')
                if (label is None or label in (node.get('text'), node.get('content-desc')))
                and (kind is None or node.get('class') == kind)]

    def tap(self, label=None, kind=None):
        nodes = self.nodes(self.tree(), label, kind)
        if not nodes:
            raise AssertionError('Missing control: ' + str(label or kind))
        node = next((item for item in nodes if item.get('clickable') == 'true'), nodes[0])
        left, top, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
        self.shell('input', 'tap', str((left + right) // 2), str((top + bottom) // 2))
        time.sleep(0.6)

    def expect(self, label, present=True):
        actual = bool(self.nodes(self.tree(), label))
        if actual != present:
            raise AssertionError(f'{label}: expected presence {present}, got {actual}')
        self.checks.append(f'{label}: presence {present}')

    def capture(self, name):
        tree = self.tree()
        if not any(node.get('package') == PACKAGE for node in tree.iter('node')):
            raise AssertionError('App is not visible while capturing ' + name)
        self.output.joinpath(name + '.png').write_bytes(self.adb('exec-out', 'screencap', '-p'))
        self.output.joinpath(name + '.xml').write_bytes(ElementTree.tostring(tree))

    def launch(self):
        self.shell('am', 'start', '-W', '-n', PACKAGE + '/.MainActivity')
        time.sleep(0.8)

    def theme(self, name):
        self.tap('Appearance')
        self.tap(name)
        time.sleep(0.8)

    def swipe_up(self):
        tree = self.tree()
        screen = self.nodes(tree, kind='android.widget.ScrollView')[0]
        left, top, right, bottom = map(int, re.findall(r'\d+', screen.get('bounds')))
        navigation = self.nodes(tree, 'Root')
        if navigation:
            bottom = min(bottom, int(re.findall(r'\d+', navigation[0].get('bounds'))[1]))
        height = bottom - top
        self.shell('input', 'swipe', str((left + right) // 2), str(top + height * 4 // 5),
                   str((left + right) // 2), str(top + height // 5), '400')
        time.sleep(0.5)

    def reveal(self, label):
        for attempt in range(12):
            tree = self.tree()
            nodes = self.nodes(tree, label)
            navigation = self.nodes(tree, 'Root')
            limit = int(re.findall(r'\d+', navigation[0].get('bounds'))[1]) if navigation else 10000
            if any(int(re.findall(r'\d+', node.get('bounds'))[3]) < limit for node in nodes):
                return
            self.swipe_up()
        raise AssertionError('Could not scroll to ' + label)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    options = parser.parse_args()
    output = Path(tempfile.mkdtemp(prefix='iqoosu-screens-'))
    device = Device(options.serial, output)
    originals = {key: device.shell('settings', 'get', 'system', key).strip()
                 for key in ('font_scale', 'accelerometer_rotation', 'user_rotation')}
    try:
        for key, value in {'font_scale': '1.0', 'accelerometer_rotation': '0', 'user_rotation': '0'}.items():
            device.shell('settings', 'put', 'system', key, value)
        device.shell('am', 'force-stop', PACKAGE)
        device.launch()
        device.expect('Root Status')
        device.expect('Config ADB')
        device.expect('Load root', False)
        device.theme('Light')
        device.capture('home-light')
        device.tap('Config ADB')
        device.expect('Pair device')
        device.capture('adb-light')
        device.tap('KernelSU')
        device.expect('Root required')
        device.capture('kernel-light')
        device.theme('Dark')
        device.expect('Root required')
        device.capture('kernel-dark')
        device.tap('Root')
        device.capture('home-dark')
        device.tap('ADB')
        device.capture('adb-dark')
        device.tap(kind='android.widget.EditText')
        device.shell('input', 'text', '37123')
        time.sleep(0.6)
        device.expect('KernelSU', False)
        device.capture('adb-keyboard')
        device.shell('input', 'keyevent', '4')
        time.sleep(0.6)
        device.expect('KernelSU')
        device.tap('KernelSU')
        device.tap('ADB')
        device.expect('37123')
        device.shell('settings', 'put', 'system', 'user_rotation', '1')
        time.sleep(1.5)
        device.reveal('37123')
        device.expect('37123')
        device.capture('adb-landscape')
        device.shell('settings', 'put', 'system', 'user_rotation', '0')
        time.sleep(1.2)
        device.tap('Root')
        device.theme('Light')
        device.shell('settings', 'put', 'system', 'font_scale', '2.0')
        time.sleep(1.5)
        device.expect('Root Status')
        device.capture('home-large-text')
        device.tap('ADB')
        device.capture('adb-large-text')
        device.reveal('Manual pairing')
        device.tap('Manual pairing')
        device.reveal('Pair with code')
        device.expect('Pair with code')
        device.capture('manual-large-text')
        device.shell('input', 'keyevent', '4')
        time.sleep(0.8)
        device.expect('Root Status')
        device.shell('settings', 'put', 'system', 'font_scale', '1.0')
        time.sleep(1.2)
        device.theme('System')
        device.shell('am', 'force-stop', PACKAGE)
        device.launch()
        device.expect('Root Status')
        device.expect('Config ADB')
        device.capture('home-final')
        print(f'PASS: {len(device.checks)} visible UI checks. Screenshots: {output}')
    finally:
        for key, value in originals.items():
            if value == 'null':
                device.shell('settings', 'delete', 'system', key)
            else:
                device.shell('settings', 'put', 'system', key, value)
        output.joinpath('checks.txt').write_text('\n'.join(device.checks), encoding='utf-8')
        print('Evidence: ' + str(output))


if __name__ == '__main__':
    main()
