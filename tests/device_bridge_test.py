"""Read-only root checks against an already-running, paired IQOOSu bridge."""
import argparse
import concurrent.futures
import hashlib
import hmac
import json
import secrets
import socket
import struct
import subprocess
import time

parser = argparse.ArgumentParser()
parser.add_argument("--serial", required=True)
args = parser.parse_args()
adb = ["adb", "-s", args.serial]


def shell(*command):
    return subprocess.check_output(adb + ["shell", *command], text=True).strip()


package = shell("cmd", "package", "list", "packages", "-U", "dev.iqoosu.manager")
uid = package.split("uid:")[-1].strip()
assert uid.isdigit(), "Cannot find IQOOSu UID"
token = shell("cat", f"/data/local/tmp/iqoosu-adb-{uid}.key")
assert len(token) == 64
port = int(subprocess.check_output(adb + ["forward", "tcp:0", "tcp:38766"], text=True))


def rpc(method, **values):
    with socket.create_connection(("127.0.0.1", port), 5) as connection:
        connection.settimeout(12)

        def send(value):
            data = value.encode("utf-8")
            connection.sendall(struct.pack(">I", len(data)) + data)

        def exact(size):
            result = b""
            while len(result) < size:
                data = connection.recv(size - len(result))
                if not data:
                    raise EOFError("Bridge closed connection")
                result += data
            return result

        def read():
            size = struct.unpack(">I", exact(4))[0]
            assert 0 < size <= 2 * 1024 * 1024
            return exact(size).decode("utf-8")

        nonce = secrets.token_hex(32)
        send(nonce)
        proof = hmac.new(token.encode(), ("IQOOSU_SERVER_1:" + nonce).encode(), hashlib.sha256).hexdigest()
        assert hmac.compare_digest(read(), proof), "Server authentication failed"
        send(json.dumps(dict(token=token, method=method, **values)))
        return json.loads(read())["value"]


try:
    assert rpc("ping") == "IQOOSU_ADB_2"
    state = json.loads(rpc("status"))
    assert state["root"] and not state["busy"], state
    # This field records explicit repair, not direct root availability. A new
    # bridge can reuse working root without performing a policy repair.
    print("Explicit app-access repair state:", state["appAccess"])
    result = json.loads(rpc("executeRoot", command="id -u; getenforce", seconds=5))
    assert result["output"].strip() == "0\nEnforcing", result
    result = json.loads(rpc("executeRoot", command="echo terminal-ok; exit 7", seconds=5))
    assert "terminal-ok" in result["output"], result
    print("Root command result:", json.dumps(result))
    result = json.loads(rpc("executeRoot", command="sleep 5", seconds=1))
    assert result.get("error"), result
    with concurrent.futures.ThreadPoolExecutor() as pool:
        pending = pool.submit(rpc, "executeRoot", command="sleep 2; echo concurrent-ok", seconds=5)
        time.sleep(0.25)
        started = time.monotonic()
        assert rpc("ping") == "IQOOSU_ADB_2"
        assert time.monotonic() - started < 1, "Ping blocked behind root command"
        assert "concurrent-ok" in json.loads(pending.result())["output"]
    print("PASS: authenticated bridge, root UID 0, Enforcing, command timeout, concurrent ping")
    print("Boot ID:", shell("cat", "/proc/sys/kernel/random/boot_id"))
    print("Persistent ADB port:", shell("getprop", "persist.adb.tcp.port"))
    print("ADB authentication:", shell("getprop", "ro.adb.secure"))
    shizuku = subprocess.run(adb + ["shell", "pidof", "shizuku_server"], capture_output=True, text=True)
    print("Shizuku server:", "running" if shizuku.stdout.strip() else "absent")
finally:
    subprocess.run(adb + ["forward", "--remove", f"tcp:{port}"], check=True)
