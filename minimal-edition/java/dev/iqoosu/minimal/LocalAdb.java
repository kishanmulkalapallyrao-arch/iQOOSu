package dev.iqoosu.minimal;

import android.content.Context;
import android.content.SharedPreferences;
import io.github.muntashirakon.adb.AdbConnection;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.AdbAuthenticationFailedException;
import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.android.AdbMdns;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.UUID;
import org.json.JSONObject;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

final class LocalAdb {
    private static final ScheduledExecutorService DEADLINES = Executors.newSingleThreadScheduledExecutor();
    private final Context context;
    private final SharedPreferences preferences;
    final RootSession session;
    private AdbIdentity identity;

    boolean paired() { return preferences.getBoolean("paired", false); }
    boolean retained() { return preferences.getBoolean("legacy_ready", false); }
    boolean retentionConfigured() { return preferences.getBoolean("legacy_configured", false); }

    static int[] connectionPorts(int manualPort, int savedPort) {
        if (manualPort > 0) return new int[] {manualPort};
        return savedPort > 0 && savedPort <= 65535 && savedPort != 5555
            ? new int[] {5555, savedPort} : new int[] {5555};
    }

    LocalAdb(Context context) {
        this.context = context.getApplicationContext();
        preferences = context.getSharedPreferences("minimal-adb", Context.MODE_PRIVATE);
        String token = preferences.getString("token", "");
        if (token.isEmpty()) {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            StringBuilder encoded = new StringBuilder();
            for (byte value : bytes) encoded.append(String.format(java.util.Locale.US, "%02x", value & 255));
            token = encoded.toString();
            if (!preferences.edit().putString("token", token).commit())
                throw new IllegalStateException("Cannot save the ADB identity");
        }
        session = new RootSession(token);
    }

    private AdbIdentity client() throws Exception {
        if (identity == null) identity = new AdbIdentity(context);
        return identity;
    }

    void pair(int port, String code) throws Exception {
        if (port < 1 || port > 65535 || !code.matches("[0-9]{6}"))
            throw new IOException("Use the pairing port and six-digit code from the same Android dialog.");
        try {
            if (!client().pair("127.0.0.1", port, code)) throw new IOException("Android rejected the pairing code.");
            preferences.edit().putBoolean("paired", true).apply();
        } finally {
            if (identity != null) identity.disconnect();
        }
    }

    private int discover() throws Exception {
        AtomicInteger port = new AtomicInteger();
        CountDownLatch found = new CountDownLatch(1);
        AdbMdns discovery = new AdbMdns(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT, (host, value) -> {
            if (host != null && value > 0) { port.set(value); found.countDown(); }
        });
        try { discovery.start(); found.await(7, TimeUnit.SECONDS); }
        finally { discovery.stop(); }
        return port.get();
    }

    void connect(int manualPort) throws Exception {
        if (manualPort < 0 || manualPort > 65535) throw new IOException("Connection port must be 1 to 65535.");
        if (session.alive()) return;
        if (!paired()) throw new IOException("Pair this edition in Wireless debugging first.");
        AdbIdentity adb = client();
        try {
            int connectedPort = 0;
            for (int port : connectionPorts(manualPort, preferences.getInt("connect_port", 0))) {
                if (tryPort(port)) { connectedPort = port; break; }
            }
            if (connectedPort == 0 && manualPort == 0) {
                int discoveredPort = discover();
                if (discoveredPort > 0 && tryPort(discoveredPort)) connectedPort = discoveredPort;
            }
            if (connectedPort == 0) throw new IOException("Saved ADB authorization is still stored, but ADB is unavailable. Keep USB debugging enabled or enable Wireless debugging and tap Connect. Pair again only if authorization was revoked.");
            if (!shell("id -u").trim().equals("2000")) throw new IOException("Wireless ADB must run as shell UID 2000.");
            preferences.edit().putInt("connect_port", connectedPort).apply();
            String config = "/data/local/tmp/iqoosu-minimal-" + android.os.Process.myUid() + ".key";
            shell("umask 077\nprintf '%s' " + quote(preferences.getString("token", "")) + " > " + config + " || exit 1\n"
                + "CLASSPATH=" + quote(context.getApplicationInfo().sourceDir)
                + " nohup /system/bin/app_process /system/bin dev.iqoosu.minimal.bootstrap.BridgeMain "
                + config + " </dev/null >/data/local/tmp/iqoosu-minimal-bridge.log 2>&1 &\n");
            for (int attempt = 0; attempt < 30; attempt++) {
                if (session.alive()) return;
                Thread.sleep(150);
            }
            throw new IOException("ADB connected but the local service did not start. Check /data/local/tmp/iqoosu-minimal-bridge.log.");
        } finally { adb.disconnect(); }
    }

    Process startTerminal(String script) throws Exception {
        if (!paired()) throw new IOException("Connect ADB before opening the shell.");
        AdbIdentity terminal = new AdbIdentity(context);
        boolean handedOff = false;
        try {
            boolean connected = false;
            for (int port : connectionPorts(0, preferences.getInt("connect_port", 0))) {
                if (connectTerminal(terminal, port)) { connected = true; break; }
            }
            if (!connected) {
                int port = discover();
                connected = port > 0 && connectTerminal(terminal, port);
            }
            if (!connected) throw new IOException("ADB shell unavailable. Enable debugging and reconnect from Config ADB.");
            AdbStream stream = terminal.openStream("shell:exec /apex/com.android.virt/bin/sux -c " + quote(script));
            Process process = new AdbShellProcess(terminal, stream);
            handedOff = true;
            return process;
        } finally { if (!handedOff) terminal.disconnect(); }
    }

    private static boolean connectTerminal(AdbIdentity terminal, int port) throws Exception {
        terminal.disconnect();
        try { return terminal.connect("127.0.0.1", port); }
        catch (IOException | AdbAuthenticationFailedException | AdbPairingRequiredException ignored) { return false; }
    }

    private boolean tryPort(int port) throws Exception {
        AdbIdentity adb = client();
        adb.disconnect();
        try {
            if (adb.connect("127.0.0.1", port)) return true;
        } catch (IOException | AdbAuthenticationFailedException | AdbPairingRequiredException ignored) { }
        adb.disconnect();
        return false;
    }

    void configureRetention(boolean enable) throws Exception {
        AdbRetention.configure(enable, new AdbRetention.Backend() {
            public boolean rootAvailable() throws Exception { return new JSONObject(session.status()).optBoolean("root"); }
            public String execute(String command) throws Exception {
                return new JSONObject(session.executeRoot(command, 10)).optString("output");
            }
            public boolean verify() throws Exception {
                try { return tryPort(5555) && "2000".equals(shell("id -u").trim()); }
                catch (IOException ignored) { return false; }
            }
            public void pause() throws Exception { Thread.sleep(1000); }
            public void close() throws Exception { if (identity != null) identity.disconnect(); }
        }, new AdbRetention.Settings() {
            public void verified(boolean value) throws Exception {
                SharedPreferences.Editor edit = preferences.edit().putBoolean("legacy_ready", value);
                if (value) edit.putInt("connect_port", 5555);
                save(edit);
            }
            public void configured(boolean value) throws Exception {
                save(preferences.edit().putBoolean("legacy_configured", value));
            }
            public void clearPort() throws Exception { save(preferences.edit().remove("connect_port")); }
            private void save(SharedPreferences.Editor edit) throws Exception {
                if (!edit.commit()) throw new IOException("Cannot save ADB retention settings. TCP properties may already have changed.");
            }
        });
    }

    private String shell(String script) throws Exception {
        AdbConnection connection = client().getAdbConnection();
        ScheduledFuture<?> deadline = DEADLINES.schedule(() -> {
            try { connection.close(); } catch (Exception ignored) { }
        }, 15, TimeUnit.SECONDS);
        String marker = "MINIMAL_DONE_" + UUID.randomUUID().toString().replace("-", "");
        try (AdbStream stream = client().openStream("shell:cat | /system/bin/sh")) {
            OutputStream output = stream.openOutputStream();
            output.write((script + "\nprintf '\\n" + marker + "\\n'\nexit\n").getBytes(StandardCharsets.UTF_8));
            output.flush();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            InputStream input = stream.openInputStream();
            byte[] buffer = new byte[4096];
            while (bytes.size() < 65536) {
                int count = input.read(buffer);
                if (count < 0) break;
                bytes.write(buffer, 0, count);
                String value = bytes.toString("UTF-8").replace("\r", "");
                int end = value.indexOf("\n" + marker);
                if (end >= 0) return value.substring(0, end);
            }
            throw new IOException("ADB command timed out or did not report completion.");
        } finally { deadline.cancel(false); }
    }

    static String quote(String value) { return "'" + value.replace("'", "'\\''") + "'"; }
}
