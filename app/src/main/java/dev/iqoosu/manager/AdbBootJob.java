package dev.iqoosu.manager;

import android.app.job.*;
import android.content.*;
import org.json.JSONObject;

/** Bounded retries; boot broadcast never performs network or root work inline. */
public final class AdbBootJob extends JobService {
    private static final int ID = 7401;
    private final java.util.concurrent.atomic.AtomicInteger generation = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.ExecutorService RECOVERY = java.util.concurrent.Executors.newSingleThreadExecutor();
    static void schedule(Context c, long delay, boolean reset) {
        AdbController adb = AdbController.get(c);
        if (reset) adb.resetBootAttempts();
        c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(ID, new ComponentName(c, AdbBootJob.class))
            .setMinimumLatency(delay).setOverrideDeadline(delay + 30000).setPersisted(true).build());
    }
    static void cancel(Context c) { c.getSystemService(JobScheduler.class).cancel(ID); }
    @Override public boolean onStartJob(JobParameters params) {
        final int ticket = generation.incrementAndGet();
        RECOVERY.execute(() -> {
            AdbController adb = AdbController.get(this); boolean retry = false; String failureReason = null;
            try {
                if (!adb.autoBoot() || generation.get() != ticket) return;
                if (!adb.configured()) {
                    failureReason = "Pair with Wireless debugging first";
                    adb.status("Boot recovery: " + failureReason);
                    return;
                }
                adb.recordBootAttemptStart();
                RootSession session = adb.connect(0);
                if (generation.get() != ticket || !adb.autoBoot()) return;
                session.prepare(getApplicationInfo().sourceDir);
                if (generation.get() != ticket || !adb.autoBoot()) return;
                session.startRoot();
                long deadline = android.os.SystemClock.elapsedRealtime() + 210000;
                while ((generation.get() == ticket) && adb.autoBoot() && android.os.SystemClock.elapsedRealtime() < deadline) {
                    JSONObject state = new JSONObject(session.status());
                    if (!state.optBoolean("busy")) {
                        if (!state.optBoolean("root")) throw new java.io.IOException(state.optString("error", "Root setup needs attention"));
                        RootBackend backend = new RootBackend(this,null,session);
                        backend.startAppRoot();
                        backend.restoreRuntime();
                        HookScopeJob.schedule(this);
                        if (generation.get() != ticket || !adb.autoBoot()) return;
                        if (!adb.prefs.getBoolean("legacy_ready", false)) adb.configureLegacy(session);
                        adb.recordBootSuccess();
                        BootRootNotification.ready(this);
                        adb.status("Ready after boot \u00b7 root verified");
                        if (!state.optString("appAccess").equals("ready")) adb.status("Root available \u00b7 app access repair needs attention");
                        return;
                    }
                    Thread.sleep(1500);
                }
                if (generation.get() == ticket && adb.autoBoot()) throw new java.io.IOException("Root setup is still running; open IQOOSu for status");
            } catch (Exception e) {
                if (generation.get() == ticket && adb.autoBoot()) {
                    failureReason = e.getMessage() == null ? e.toString() : e.getMessage();
                    adb.status("Boot recovery: " + failureReason); retry = true;
                }
            } finally {
                if ((generation.get() == ticket)) {
                    if (failureReason != null) {
                        int attempts = adb.prefs.getInt("boot_attempts", 0) + 1;
                        adb.recordBootFailure(failureReason, attempts);
                        jobFinished(params, false);
                        if (retry && adb.autoBoot() && attempts < 10) schedule(this, Math.min(180000, attempts * 15000L), false);
                    } else {
                        jobFinished(params, false);
                    }
                }
            }
        });
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) { generation.incrementAndGet(); return AdbController.get(this).autoBoot(); }
}
