package dev.iqoosu.manager;



import android.app.Activity;

import android.content.*;

import android.content.pm.PackageManager;

import android.os.*;



import org.json.JSONObject;



import java.util.concurrent.*;



/** UI client for the detached, authenticated ADB shell service. */

final class RootSetup {

    private final Activity activity;

    private final Runnable changed, ready;

    private final Handler main = new Handler(Looper.getMainLooper());

    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private volatile RootSession service;

    private boolean closed, active, binding, working, polling, readyReported, directRoot;

    private JSONObject status = new JSONObject();
    private static long nextPollAt;
    private static RootSession cachedSession;
    private static JSONObject cachedStatus;
    private static String cachedLogs;

    private String message = "Pair Wireless debugging, then connect", logs = "No setup activity yet.";

    private final Runnable tick = new Runnable() {

        public void run() { if (active && !closed) { poll(); main.postDelayed(this, StatusCache.RETRY_MS); } }

    };



    RootSetup(Activity activity, Runnable changed, Runnable ready) {

        this.activity = activity; this.changed = changed; this.ready = ready;
        if (cachedSession != null && cachedStatus != null) { service = cachedSession; status = cachedStatus; logs = cachedLogs; }



    }

    void resume() { active = true; reconnect(); main.removeCallbacks(tick); main.postDelayed(tick, Math.max(0, nextPollAt - SystemClock.elapsedRealtime())); }

    void pause() { active = false; main.removeCallbacks(tick); }

    void close() {

        closed = true; pause();

        io.shutdown();

    }

    private void notifyChanged() { if (!closed) changed.run(); }

    boolean busy() { return binding || working || status.optBoolean("busy"); }

    boolean connected() { return service != null; }

    void existingRootVerified(boolean verified) { directRoot=verified; notifyChanged(); }

    String executeRoot(String command, int seconds) throws Exception {

        RootSession current = service;

        if (current == null) throw new java.io.IOException("ADB service disconnected. Connect from Home > Root setup.");

        JSONObject result = new JSONObject(current.executeRoot(command, seconds));

        if (result.has("error")) throw new java.io.IOException(result.getString("error"));

        return result.getString("output");

    }

    String label() { return !connected() ? "Connect" : !status.optBoolean("prepared") ? "Prepare" : status.optBoolean("root") ? "Repair access" : status.optBoolean("attempted") ? "Retry root" : "Start root"; }

    String kernelRelease() {
        String reported = status.optString("kernel", "");
        if (!reported.isEmpty()) return reported;
        try { return android.system.Os.uname().release; }
        catch (Throwable ignored) { return System.getProperty("os.version", "Unknown"); }
    }

    boolean kernelCompatible() {
        if (status.has("compatible")) return status.optBoolean("compatible", false);
        return dev.iqoosu.manager.bootstrap.RootService.isKernelCompatible(kernelRelease());
    }

    String[] supportedTargets() {
        org.json.JSONArray arr = status.optJSONArray("targets");
        if (arr != null && arr.length() > 0) {
            String[] out = new String[arr.length()];
            for (int i = 0; i < arr.length(); i++) out[i] = arr.optString(i, "");
            return out;
        }
        return dev.iqoosu.manager.bootstrap.RootService.TARGETS.clone();
    }

    String badgeText() {
        if (busy()) return "WORKING";
        if (directRoot && !status.optBoolean("busy")) return "DIRECT SUX";
        if (status.optBoolean("root") && status.optString("appAccess").equals("ready")) return "APP READY";
        if (status.optBoolean("root") && connected()) return "ADB ROOT";
        if (!kernelCompatible() && !directRoot) return "UNSUPPORTED KERNEL";
        if (!status.optString("error").isEmpty()) return "ATTENTION";
        if (connected()) return status.optBoolean("prepared") ? "PREPARED" : "ADB CONNECTED";
        return AdbController.get(activity).configured() ? "STANDBY" : "PAIR NEEDED";
    }

    int badgeTone() {
        if (busy()) return 2; // active/working
        if (directRoot || (status.optBoolean("root") && status.optString("appAccess").equals("ready"))) return 1; // ready/emerald
        if (!kernelCompatible() || !status.optString("error").isEmpty()) return 3; // warning/blocked
        return 0; // neutral
    }

    String preflightReport() {
        StringBuilder sb = new StringBuilder();
        String rel = kernelRelease();
        boolean compat = kernelCompatible();
        sb.append("Running kernel (uname -r):\n  ").append(rel).append("\n\n");
        sb.append("Exploit compatibility:\n  ").append(compat ? "Compatible with bundled timer binary" : "BLOCKED — kernel prefix does not match any supported target").append("\n\n");
        sb.append("Supported kernel prefixes (").append(supportedTargets().length).append("):\n");
        for (String t : supportedTargets()) sb.append("  \u2022 ").append(t).append('\n');
        return sb.toString().trim();
    }

    String detail() {

        if (directRoot && !working && !status.optBoolean("busy")) return "sux verified \u00b7 direct app access active";

        if (binding) return "Connecting through local Wireless ADB\u2026";

        if (working) return message;

        if (status.optBoolean("busy")) return status.optString("appAccess").equals("repairing") ? "Root verified \u00b7 restoring app visibility\u2026" : "Root setup running \u00b7 check Logs for live output";

        if (!status.optString("error").isEmpty()) return status.optString("error");

        if (status.optString("appAccess").equals("ready") && status.optBoolean("root")) return "Root verified \u00b7 app access ready";

        if (status.optBoolean("root") && connected()) return "Root verified \u00b7 ADB bridge connected";

        if (!kernelCompatible()) return "Kernel " + kernelRelease() + " is not in the supported target list";

        if (!status.optString("preflight").isEmpty()) return status.optString("preflight");

        return message;

    }

    String logs() { return detail() + "\n\n--- Kernel & Preflight ---\n" + preflightReport() + "\n\n--- Service Journal ---\n" + logs; }

    void action() { if (busy() || closed) return; if (service == null) connect(); else { readyReported = false; call(status.optBoolean("prepared")); } }

    void openAdbSettings() { activity.startActivity(new Intent(activity, AdbSettingsActivity.class)); }

    private void connect() {

        if (!AdbController.get(activity).configured()) { openAdbSettings(); return; }

        bind();

    }

    private void reconnect() {

        if (closed || busy() || service != null || !AdbController.get(activity).configured()) return;

        bind();

    }

    private void bind() {

        if (closed || binding || service != null) return;

        binding = true; message = "Connecting through ADB..."; notifyChanged();

        AdbController.IO.execute(() -> {

            try {

                RootSession next = AdbController.get(activity).connect(0);

                main.post(() -> { if (closed) return; binding = false; service = next; call(false); });

            } catch (Exception e) {

                main.post(() -> disconnected("Cannot connect: " + e.getMessage()));

            }

        });

    }

    private void disconnected(String reason) {

        if (closed) return;

        cachedSession = null; cachedStatus = null;
        service = null; binding = false; working = false; polling = false; status = new JSONObject(); readyReported = false;

        message = reason; notifyChanged();

    }

    private void call(boolean start) {

        RootSession current = service;

        if (closed || working || current == null) return;

        working = true; message = start ? "Checking existing root…" : "Verifying bundled setup…"; notifyChanged();

        io.execute(() -> {

            try {

                String result = start ? current.startRoot() : current.prepare(activity.getApplicationInfo().sourceDir);

                JSONObject next = new JSONObject(current.status()); String journal = current.logs();

                main.post(() -> { if (closed || service != current) return; working = false; nextPollAt = SystemClock.elapsedRealtime() + StatusCache.RETRY_MS; message = result; accept(next, journal, true); });

            } catch (Exception e) { main.post(() -> { if (service == current) { working = false; disconnected("Setup failed: " + e.getMessage()); } }); }

        });

    }

    private void poll() {

        RootSession current = service;

        if (SystemClock.elapsedRealtime() < nextPollAt || current == null || polling || working || closed) return;

        polling = true; nextPollAt = SystemClock.elapsedRealtime() + StatusCache.RETRY_MS;

        io.execute(() -> {

            try {

                JSONObject next = new JSONObject(current.status()); String journal = current.logs();

                main.post(() -> { polling = false; if (!closed && service == current) accept(next, journal, false); });

            } catch (Exception e) { main.post(() -> { if (service == current) { polling = false; disconnected("Connection lost: " + e.getMessage()); } }); }

        });

    }

    private void accept(JSONObject next, String journal, boolean force) {

        String before = detail(); boolean wasBusy = busy();

        status = next; logs = journal;
        cachedSession = service; cachedStatus = next; cachedLogs = journal;

        if (force || wasBusy != busy() || !before.equals(detail())) notifyChanged();

        if (!busy() && next.optBoolean("root") && next.optString("appAccess").equals("ready") && !readyReported) {

            readyReported = true; ready.run();

        }

    }

}

