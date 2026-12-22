"""Run a local mitmproxy listener and forward this PC's port over ADB USB."""
import argparse
import shutil
import socket
import subprocess


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--port', type=int, default=8080)
    parser.add_argument('--serial', help='ADB device serial (otherwise use normal ADB selection)')
    parser.add_argument('--attach', action='store_true', help='Use an already running local proxy')
    args = parser.parse_args()
    if not 1 <= args.port <= 65535:
        parser.error('Port must be 1-65535')
    adb = ['adb'] + (['-s', args.serial] if args.serial else [])
    endpoint = f'tcp:{args.port}'
    subprocess.run(adb + ['get-state'], check=True)
    existing = subprocess.check_output(adb + ['reverse', '--list'], text=True)
    if any(endpoint in line.split()[1:2] for line in existing.splitlines()):
        parser.error('This device port already has an ADB reverse mapping; choose a different port.')
    proc = None
    mapped = False
    try:
        if args.attach:
            with socket.create_connection(('127.0.0.1', args.port), timeout=3):
                pass
        else:
            executable = shutil.which('mitmdump')
            if not executable:
                parser.error('mitmdump is missing. Install mitmproxy or use --attach with an existing proxy.')
            with socket.socket() as check:
                check.bind(('127.0.0.1', args.port))
            proc = subprocess.Popen([executable, '--listen-host', '127.0.0.1', '--listen-port', str(args.port)])
            import time
            for _ in range(50):
                if proc.poll() is not None:
                    raise RuntimeError('mitmdump stopped before opening the listener')
                try:
                    with socket.create_connection(('127.0.0.1', args.port), timeout=.2):
                        break
                except OSError:
                    time.sleep(.2)
            else:
                raise RuntimeError('Proxy did not open its listener')
        subprocess.run(adb + ['reverse', '--no-rebind', endpoint, endpoint], check=True)
        mapped = True
        print(f'PC proxy ready. In IQOOSu: Certificates > MITM routing > USB, port {args.port}.', flush=True)
        print('Disable routing in IQOOSu before stopping this helper. Ctrl+C stops the listener and USB forwarding.', flush=True)
        if proc:
            proc.wait()
        else:
            input('Press Enter after disabling routing to remove USB forwarding.\n')
    except KeyboardInterrupt:
        pass
    finally:
        if mapped:
            subprocess.run(adb + ['reverse', '--remove', endpoint], check=False)
        if proc and proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()


if __name__ == '__main__':
    main()
