"""Re-root via the IQOOSu bridge, then attempt NoMount enable and report the result."""
import argparse, hashlib, hmac, json, secrets, socket, struct, subprocess, sys, time

parser = argparse.ArgumentParser()
parser.add_argument("--serial", required=True)
parser.add_argument("--root-only", action="store_true", help="stop after verifying root + defense state")
args = parser.parse_args()
ADB = ["adb", "-s", args.serial]


def shell(*c):
    return subprocess.check_output(ADB + ["shell", *c], text=True).strip()


def sh(*c):
    subprocess.run(ADB + ["shell", *c], check=True)


pkg = shell("cmd", "package", "list", "packages", "-U", "dev.iqoosu.manager")
uid = pkg.split("uid:")[-1].strip()
apk = shell("pm", "path", "dev.iqoosu.manager").replace("package:", "").strip()
token = shell("cat", f"/data/local/tmp/iqoosu-adb-{uid}.key")
assert len(token) == 64, "missing bridge token"
print(f"uid={uid}")

subprocess.run(ADB + ["shell",
    f"CLASSPATH={apk} nohup /system/bin/app_process /system/bin "
    f"dev.iqoosu.manager.bootstrap.BridgeMain /data/local/tmp/iqoosu-adb-{uid}.key "
    f"</dev/null >/data/local/tmp/iqoosu-adb-service.log 2>&1 & echo launched"],
    check=True)

port = int(subprocess.check_output(ADB + ["forward", "tcp:0", "tcp:38766"], text=True).strip())
print(f"forwarded tcp:{port} -> 38766")


def rpc(method, timeout=120, **values):
    with socket.create_connection(("127.0.0.1", port), 5) as s:
        s.settimeout(timeout)

        def send(v):
            d = v.encode()
            s.sendall(struct.pack(">I", len(d)) + d)

        def exact(n):
            b = b""
            while len(b) < n:
                chunk = s.recv(n - len(b))
                if not chunk:
                    raise EOFError("bridge closed")
                b += chunk
            return b

        def read():
            n = struct.unpack(">I", exact(4))[0]
            assert 0 < n <= 2 * 1024 * 1024
            return exact(n).decode()

        nonce = secrets.token_hex(32)
        send(nonce)
        proof = hmac.new(token.encode(), ("IQOOSU_SERVER_1:" + nonce).encode(), hashlib.sha256).hexdigest()
        assert hmac.compare_digest(read(), proof), "server auth failed"
        send(json.dumps(dict(token=token, method=method, **values)))
        return json.loads(read())["value"]


def run_root(cmd, seconds=40):
    out = rpc("executeRoot", command=cmd, seconds=seconds)
    if isinstance(out, str):
        return out
    return out.get("output", out)


try:
    for _ in range(40):
        try:
            rpc("ping", timeout=5)
            break
        except (EOFError, ConnectionError, OSError):
            time.sleep(0.5)
    else:
        raise SystemExit("bridge never came up")

    # Re-root (prepare + startRoot), then wait for the su daemon to be ready.
    print("prepare:", rpc("prepare", apk=apk))
    print("startRoot:", rpc("startRoot", timeout=15))
    for _ in range(60):
        st = json.loads(rpc("status", timeout=10))
        if not st.get("busy") and st.get("root"):
            print("root ready:", json.dumps(st))
            break
        time.sleep(2)
    else:
        print("last status:", json.dumps(st))

    print("\n=== defense state ===")
    print(run_root("echo kptr_restrict=$(cat /proc/sys/kernel/kptr_restrict); "
                   "echo kptr_dfd_on=$(cat /sys/kernel/bsp_security/kptr_dfd_on 2>&1); "
                   "echo def_on=$(cat /sys/kernel/bsp_security/def_on 2>&1); "
                   "echo secontext=$(cat /proc/self/attr/current)"))

    if args.root_only:
        sys.exit(0)

    print("\n=== nomount-on ===")
    print(run_root("sh /data/adb/iqoosu/compat.sh nomount-on 2>&1"))

    print("\n=== nomount-loader.log (tail) ===")
    print(run_root("tail -n 30 /data/adb/iqoosu/logs/nomount-loader.log 2>&1"))

    print("\n=== nm version ===")
    print(run_root("/data/adb/modules/nomount/bin/nm version 2>&1"))

    print("\n=== compat status ===")
    print(run_root("sh /data/adb/iqoosu/compat.sh status 2>&1"))
finally:
    subprocess.run(ADB + ["forward", "--remove", f"tcp:{port}"], check=True)
