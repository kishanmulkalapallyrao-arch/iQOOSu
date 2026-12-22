package dev.iqoosu.minimal;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

final class AppModel {
    interface Listener { void changed(); }
    interface Completion { void done(boolean success, String message); }
    private interface Operation { String run() throws Exception; }
    private static AppModel instance;
    private final Context context;
    private final LocalAdb adb;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService monitor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Listener> listeners = new HashSet<>();
    private boolean polling;
    private boolean reconnectAttempted;
    volatile boolean working;
    boolean connected;
    boolean failed;
    boolean kernelLoaded;
    String message = "Connect Wireless ADB to prepare the loader.";
    String log = "No session activity yet.";
    private String operations = "";
    private String bridgeLog = "";
    String kernelVersion = "Unavailable";
    String selinux = "Unavailable";
    KernelSecurity defenses = KernelSecurity.unknown();
    private KernelSecurity rootDefenses = KernelSecurity.unknown();
    private long defenseReadAt;
    private final java.util.concurrent.atomic.AtomicInteger securityGeneration = new java.util.concurrent.atomic.AtomicInteger();
    private int cachedSecurityGeneration = -1;
    final TerminalSession terminal;
    JSONObject status = new JSONObject();
    private final Runnable tick = this::refresh;

    private AppModel(Context context) {
        this.context = context.getApplicationContext();
        adb = new LocalAdb(this.context);
        terminal = new TerminalSession(new TerminalSession.Backend() {
            public Process start(String script) throws Exception {
                return adb.startTerminal(script);
            }
            public String control(String script) throws Exception {
                return ShellTools.output(adb.session.executeRoot(script, 8));
            }
        }, this::publish);
    }

    static synchronized AppModel get(Context context) {
        if (instance == null) instance = new AppModel(context);
        return instance;
    }

    void observe(Listener listener) { listeners.add(listener); listener.changed(); refresh(); }
    void unobserve(Listener listener) { listeners.remove(listener); if (listeners.isEmpty()) reconnectAttempted = false; schedule(); }
    boolean retained() { return adb.retained(); }
    boolean retentionConfigured() { return adb.retentionConfigured(); }
    boolean busy() { return working || status.optBoolean("busy") || terminal.running; }
    boolean rootReady() { return connected && status.optBoolean("root") && "ready".equals(status.optString("appAccess")); }
    private void publish() { for (Listener listener : new HashSet<>(listeners)) listener.changed(); }

    private void schedule() {
        main.removeCallbacks(tick);
        if (!listeners.isEmpty()) main.postDelayed(tick, busy() ? 750 : 3000);
    }

    void refresh() {
        if (polling) { schedule(); return; }
        polling = true;
        monitor.execute(() -> {
            final int generation = securityGeneration.get();
            if (cachedSecurityGeneration != generation) {
                rootDefenses = KernelSecurity.unknown();
                defenseReadAt = 0;
                cachedSecurityGeneration = generation;
            }
            JSONObject next = new JSONObject();
            String journal = null;
            boolean alive = false;
            String release = android.system.Os.uname().release;
            KernelSecurity securityStatus = KernelSecurity.read();
            try {
                next = new JSONObject(adb.session.status());
                alive = next.has("uid");
                journal = adb.session.logs();
            } catch (Exception ignored) { }
            boolean rootAvailable = alive && next.optBoolean("root")
                && "ready".equals(next.optString("appAccess"));
            if (!rootAvailable) {
                rootDefenses = KernelSecurity.unknown();
                defenseReadAt = 0;
            } else if (!next.optBoolean("busy") && !working && !terminal.running) {
                long now = android.os.SystemClock.elapsedRealtime();
                if (defenseReadAt == 0 || now - defenseReadAt >= 10000) {
                    rootDefenses = KernelSecurity.readRoot(adb.session);
                    defenseReadAt = android.os.SystemClock.elapsedRealtime();
                }
            }
            final KernelSecurity readings = rootDefenses.withFallback(securityStatus);
            final JSONObject result = next;
            final String logs = journal;
            final boolean live = alive;
            main.post(() -> {
                polling = false;
                connected = live;
                status = result;
                if (!live || !result.optBoolean("root")) kernelLoaded = false;
                kernelVersion = release;
                if (generation == securityGeneration.get() && !working) {
                    defenses = readings;
                    String bridgeSelinux = result.optString("selinux", "");
                    selinux = !KernelSecurity.UNKNOWN.equals(readings.selinux) ? readings.selinux
                        : live && ("Enforcing".equals(bridgeSelinux) || "Permissive".equals(bridgeSelinux))
                            ? bridgeSelinux : "Unknown";
                }
                if (live && logs != null) bridgeLog = logs;
                log = operations + bridgeLog;
                publish();
                schedule();
                if (!live && !listeners.isEmpty() && adb.paired() && !reconnectAttempted && !busy()) reconnect(null);
            });
        });
    }

    private boolean perform(String label, Operation operation, Completion completion) {
        if (busy()) return false;
        working = true;
        failed = false;
        message = label;
        operations += label + "\n";
        log = operations + bridgeLog;
        publish();
        refresh();
        worker.execute(() -> {
            boolean success = false;
            String result;
            try { result = operation.run(); success = true; }
            catch (Exception error) { result = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage(); }
            final boolean passed = success;
            final String text = result;
            main.post(() -> {
                working = false;
                failed = !passed;
                message = text;
                operations += text + "\n\n";
                if (operations.length() > 16000) operations = operations.substring(operations.length() - 16000);
                log = operations + bridgeLog;
                publish();
                if (completion != null) completion.done(passed, text);
                refresh();
            });
        });
        return true;
    }

    private String prepare(int port) throws Exception {
        adb.connect(port);
        String result = adb.session.prepare(context.getApplicationInfo().sourceDir);
        JSONObject next = new JSONObject(adb.session.status());
        if (!next.optBoolean("prepared")) throw new IOException(result);
        return "ADB connected. Payloads verified. Root loading remains manual.";
    }

    void connect(int port) { perform("Connecting to Wireless ADB...", () -> prepare(port), null); }

    boolean reconnect(Completion completion) {
        reconnectAttempted = true;
        return perform("Restoring ADB connection...", () -> prepare(0), completion);
    }

    void retainAdb(boolean enable) {
        if (!rootReady()) return;
        AdbReconnectJob.cancel(context);
        perform(enable ? "Verifying ADB retention..." : "Disabling ADB retention...", () -> {
            adb.configureRetention(enable);
            return enable ? "TCP 5555 verified. ADB will reconnect after boot; root loading stays manual."
                : "ADB retention disabled. Wireless pairing is still saved.";
        }, null);
    }

    boolean pair(int port, String code, Completion completion) {
        return perform("Pairing with this device...", () -> {
            adb.pair(port, code);
            try { return prepare(0); }
            catch (Exception error) { throw new IOException("Paired successfully. Tap Connect after checking the connection port. " + error.getMessage()); }
        }, completion);
    }

    void loadRoot() {
        if (!connected || !status.optBoolean("prepared")) return;
        perform("Checking existing root, then loading if supported...", () -> {
            String result = adb.session.startRoot();
            if (!result.startsWith("Existing root found.") && !result.startsWith("Root attempt started."))
                throw new IOException(result);
            return result;
        }, null);
    }

    void loadKernel() {
        if (!rootReady()) return;
        perform("Loading the bundled KernelSU module...", () -> KernelLoader.load(context, adb.session), (success, text) -> {
            kernelLoaded = success;
            publish();
        });
    }

    boolean runCommand(String command) {
        return rootReady() && !busy() && terminal.start(command);
    }

    boolean setSelinux(boolean enforcing, Completion completion) {
        if (!rootReady() || busy()) return false;
        securityGeneration.incrementAndGet();
        return perform("Changing SELinux mode...", () -> ShellTools.setSelinux(adb.session::executeRoot, enforcing), (success, result) -> {
            securityGeneration.incrementAndGet();
            selinux = success ? result : "Unknown";
            if (completion != null) completion.done(success, result);
            publish();
        });
    }
}
