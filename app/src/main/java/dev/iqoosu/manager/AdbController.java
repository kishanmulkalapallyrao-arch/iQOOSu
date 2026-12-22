package dev.iqoosu.manager;

import android.content.*;
import io.github.muntashirakon.adb.*;
import io.github.muntashirakon.adb.android.AdbMdns;
import java.io.*;
import java.security.SecureRandom;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

final class AdbController {
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final ScheduledExecutorService DEADLINES = Executors.newSingleThreadScheduledExecutor();
    private static AdbController instance;
    final Context context;
    final SharedPreferences prefs;
    private AdbIdentity adb;
    private final RootSession session;
    volatile String message;
    private AdbController(Context c) {
        context = c.getApplicationContext(); prefs = context.getSharedPreferences("wireless-adb", Context.MODE_PRIVATE);
        String token = prefs.getString("bridge_token", "");
        if (token.isEmpty()) {
            byte[] random = new byte[32]; new SecureRandom().nextBytes(random);
            StringBuilder value = new StringBuilder(); for (byte b : random) value.append(String.format("%02x", b & 255));
            token = value.toString();
            if (!prefs.edit().putString("bridge_token", token).commit()) throw new IllegalStateException("Cannot save bridge identity");
        }
        session = new RootSession(token);
        message = prefs.getString("status", "Pair with Wireless debugging to begin");
    }
    static synchronized AdbController get(Context context) {
        if (instance == null) instance = new AdbController(context);
        return instance;
    }
    void status(String value) { message = value; prefs.edit().putString("status", value).apply(); }
    boolean configured() { return prefs.getBoolean("paired", false); }
    boolean autoBoot() { return prefs.getBoolean("auto_boot", false); }
    void autoBoot(boolean enabled) {
        prefs.edit().putBoolean("auto_boot", enabled).apply();
        if (!enabled) {
            prefs.edit().remove("root_notice_pending_boot").apply();
            AdbBootJob.cancel(context);
        }
    }
    int bootAttempts() { return prefs.getInt("boot_attempts", 0); }
    long bootLastAttemptMs() { return prefs.getLong("boot_last_attempt_ms", 0L); }
    String bootLastState() { return prefs.getString("boot_last_state", "Idle"); }
    String bootLastError() { return prefs.getString("boot_last_error", ""); }
    void recordBootAttemptStart() {
        prefs.edit().putLong("boot_last_attempt_ms", System.currentTimeMillis())
            .putString("boot_last_state", "Running").apply();
    }
    void recordBootSuccess() {
        prefs.edit().putLong("boot_last_attempt_ms", System.currentTimeMillis())
            .putInt("boot_attempts", 0).putString("boot_last_state", "Succeeded")
            .putString("boot_last_error", "").apply();
    }
    void recordBootFailure(String reason, int attempts) {
        prefs.edit().putLong("boot_last_attempt_ms", System.currentTimeMillis())
            .putInt("boot_attempts", attempts).putString("boot_last_state", "Failed")
            .putString("boot_last_error", reason == null ? "Unknown error" : reason).apply();
    }
    void resetBootAttempts() {
        prefs.edit().putInt("boot_attempts", 0).putString("boot_last_error", "").apply();
    }
    private AdbIdentity client() throws Exception { if (adb == null) adb = new AdbIdentity(context); return adb; }
    synchronized void pair(int port, String code) throws Exception {
        if (port < 1 || port > 65535 || !code.matches("[0-9]{6}")) throw new IOException("Enter a valid pairing port and six-digit code");
        status("Pairing with this phone…");
        if (!client().pair("127.0.0.1", port, code)) throw new IOException("Pairing was rejected");
        SharedPreferences.Editor paired = prefs.edit().putBoolean("paired", true);
        if (!prefs.contains("auto_boot")) paired.putBoolean("auto_boot", true);
        paired.commit();
        status("Paired. Connecting to Wireless debugging…");
    }
    int discover(String type, long timeoutMs) throws Exception {
        CountDownLatch found = new CountDownLatch(1); AtomicInteger port = new AtomicInteger(-1);
        AdbMdns discovery = new AdbMdns(context, type, (host, value) -> {
            if (host != null && value > 0) { port.set(value); found.countDown(); }
        });
        try { discovery.start(); found.await(timeoutMs, TimeUnit.MILLISECONDS); }
        finally { discovery.stop(); }
        return port.get();
    }
    synchronized RootSession connect(int manualPort) throws Exception {
        if (session.alive()) {
            prefs.edit().putInt("boot_attempts", 0).apply();
            status("ADB service connected");
            return session;
        }
        if (!configured()) throw new IOException("Pair with Wireless debugging first");
        status("Connecting to this phone…");
        AdbIdentity identity = client();
        boolean connected = false;
        int saved = prefs.getInt("connect_port", 0);
        int[] ports = manualPort > 0 ? new int[]{manualPort} : new int[]{5555, saved};
        for (int port : ports) {
            if (port < 1 || port > 65535) continue;
            try { identity.disconnect(); connected = identity.connect("127.0.0.1", port); }
            catch (Exception ignored) { identity.disconnect(); }
            if (connected) {
                prefs.edit().putInt("connect_port", port).apply();
                if (port != 5555) prefs.edit().putBoolean("legacy_ready", false).apply();
                break;
            }
        }
        if (!connected && manualPort == 0) {
            int port = discover(AdbMdns.SERVICE_TYPE_TLS_CONNECT, 7000);
            if (port > 0) {
                try { identity.disconnect(); connected = identity.connect("127.0.0.1", port); }
                finally { if (!connected) identity.disconnect(); }
                if (connected) prefs.edit().putInt("connect_port", port).putBoolean("legacy_ready", false).apply();
            }
        }
        if (!connected) throw new IOException("ADB unavailable. Enable Wireless debugging, then connect or pair again if authorization was revoked.");
        try {
            if (!shell("id -u").trim().equals("2000")) throw new IOException("ADB must run as shell UID 2000");
            String config = "/data/local/tmp/iqoosu-adb-" + android.os.Process.myUid() + ".key";
            String token = prefs.getString("bridge_token", "");
            String apk = context.getApplicationInfo().sourceDir;
            // Token travels on shell stdin, never in app_process arguments or logs.
            shell("umask 077\nprintf '%s' " + RootBackend.quote(token) + " > " + config + " || exit 1\n"
                + "CLASSPATH=" + RootBackend.quote(apk) + " nohup /system/bin/app_process /system/bin "
                + "dev.iqoosu.manager.bootstrap.BridgeMain " + config
                + " </dev/null >/data/local/tmp/iqoosu-adb-service.log 2>&1 &\n");
            for (int i = 0; i < 30 && !session.alive(); i++) Thread.sleep(150);
            if (!session.alive()) throw new IOException("ADB connected, but the IQOOSu service did not start. See /data/local/tmp/iqoosu-adb-service.log");
            prefs.edit().putInt("boot_attempts", 0).apply();
            status("ADB service connected"); return session;
        } finally { identity.disconnect(); }
    }
    private String shell(String script) throws Exception {
        AdbConnection connection = client().getAdbConnection();
        ScheduledFuture<?> timeout = DEADLINES.schedule(() -> { try { connection.close(); } catch (Exception ignored) { } }, 15, TimeUnit.SECONDS);
        String marker = "IQOOSU_ADB_DONE_" + java.util.UUID.randomUUID().toString().replace("-", "");
        try (AdbStream stream = client().openStream("shell:cat | /system/bin/sh")) {
            OutputStream out = stream.openOutputStream();
            out.write((script + "\nprintf '\\n" + marker + "\\n'\nexit\n").getBytes(java.nio.charset.StandardCharsets.UTF_8)); out.flush();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(); byte[] buffer = new byte[4096];
            InputStream in = stream.openInputStream();
            while (bytes.size() < 65536) {
                int count = in.read(buffer); if (count < 0) break; bytes.write(buffer, 0, count);
                String value = bytes.toString("UTF-8"); int end = value.indexOf("\n" + marker);
                if (end >= 0) return value.substring(0, end).replace("\r", "");
            }
            throw new IOException("ADB command did not report completion");
        } finally { timeout.cancel(false); }
    }
    /** Runs only after UID 0 has been verified. Never changes ADB authentication. */
    synchronized void configureLegacy(RootSession root) throws Exception {
        prefs.edit().putBoolean("legacy_ready", false).apply();
        String command = "if [ \"$(getprop ro.adb.secure)\" != 1 ]; then echo IQOOSU_ADB_INSECURE; exit 1; fi; "
            + "setprop persist.adb.tcp.port 5555 && setprop service.adb.tcp.port 5555 && "
            + "echo IQOOSU_ADB_PORT_SET";
        JSONObject result = new JSONObject(root.executeRoot(command, 10));
        if (!result.optString("output").contains("IQOOSU_ADB_PORT_SET"))
            throw new IOException("Cannot persist authenticated ADB TCP. " + result.optString("error"));
        // Restart adbd through root; the detached bridge remains available.
        result = new JSONObject(root.executeRoot("setprop ctl.restart adbd && echo IQOOSU_ADBD_RESTARTED", 10));
        if (!result.optString("output").contains("IQOOSU_ADBD_RESTARTED")) throw new IOException("Could not restart adbd");
        boolean verified = false;
        for (int i = 0; i < 8; i++) {
            Thread.sleep(1000);
            try { client().disconnect(); verified = client().connect("127.0.0.1", 5555); }
            catch (Exception ignored) { }
            finally { client().disconnect(); }
            if (verified) break;
        }
        if (!verified) throw new IOException("TCP port configured, but authentication on port 5555 failed. Enable Wireless debugging and pair again.");
        prefs.edit().putBoolean("legacy_ready", true).putInt("connect_port", 5555).apply();
        status("Ready · authenticated ADB TCP 5555 · reconnect after boot " + (autoBoot() ? "enabled" : "disabled"));
    }
}
