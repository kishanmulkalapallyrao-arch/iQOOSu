package dev.iqoosu.manager.bootstrap;

import android.system.Os;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Properties;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipFile;

/** IQOOSu launches this daemon through authenticated local ADB. */
public final class RootService extends IRootService.Stub {
    static final String DIR = "/data/local/tmp/tempshell";
    static final String TIMER = DIR + "/timer";
    /* "sux" instead of "su": Play Integrity / DroidGuard flags the presence of
     * a /apex/com.android.virt/bin/su path; the sux name is not detected. */
    static final String SU = "/apex/com.android.virt/bin/sux";
    static final String SU_SOCK = "/data/local/tmp/su.sock";
    static final String RUNLOG = DIR + "/timer-run.log";
    static final String APP_ACCESS_HELPER = "/data/adb/iqoosu/repair-sux.sh";
    /* Kernel identity is matched as a prefix up to the git commit (the
     * -g<hash> part). The build artifact id and page-size suffix vary per
     * build and are intentionally ignored. */
    public static final String[] TARGETS = {
        "6.6.127-android15-8-ga8e7fdfdc746",
        "6.6.127-android15-8-g94150e51ff28",
        "6.6.127-android15-8-g9219fdbf541a",
        "6.12.58-android16-6-g09eda8c8505a",
        "6.6.127-android15-8-g24b70dd1cb81",
    };
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean();
    private final AtomicBoolean probing = new AtomicBoolean();
    private final StringBuilder journal = new StringBuilder();
    private volatile boolean verified, prepared, attempted;
    private volatile String state = "idle", context = "", error = "", preflight = "";
    private volatile String appAccess = "pending";
    private Properties payloadHashes = new Properties();
    // Retain parked parents and their streams across manual retries.
    private final java.util.List<Process> rootProcesses = new java.util.ArrayList<>();
    private java.nio.channels.FileLock sessionLock;
    private RandomAccessFile lockFile;
    private volatile long lastProbe;

    public RootService() { log("ADB service started: UID " + Os.getuid()); }
    public RootService(android.content.Context ignored) { this(); }

    @Override public void destroy() {
        // The timer parent may pin kernel credentials. Never kill it, close its
        // stdin, or exit its owning daemon after an attempt, even after failure.
        if (attempted || marker().exists()) {
            log("Service removal requested; preserving timer processes until reboot.");
            return;
        }
        System.exit(0);
    }

    @Override public synchronized String prepare(String apkPath) {
        if (busy.get()) return "Root setup is already running.";
        try {
            if (Os.getuid() != 2000) throw new IOException("Start ADB through ADB or wireless debugging as UID 2000.");
            File directory = new File(DIR);
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot create payload directory");
            Os.chmod(DIR, 0700);
            try (ZipFile apk = new ZipFile(apkPath)) {
                Properties hashes = new Properties();
                try (InputStream in = apk.getInputStream(apk.getEntry("assets/root-setup/payloads.properties"))) { hashes.load(in); }
                payloadHashes = hashes;
                install(apk, "iqoosu-policy-guard", hashes.getProperty("iqoosu-policy-guard.sha256"));
                install(apk, "iqoosu-busybox", hashes.getProperty("iqoosu-busybox.sha256"));
                install(apk, "iqoosu-repair-sux.sh", hashes.getProperty("iqoosu-repair-sux.sh.sha256"));
                install(apk, "timer", hashes.getProperty("timer.sha256"));
                install(apk, "magiskpolicy", hashes.getProperty("magiskpolicy.sha256"));
                install(apk, "su", hashes.getProperty("su.sha256"));
            }
            prepared = true;
            preflight = blockedReason();
            log("Bundled binaries prepared; SHA-256 verified.");
            if (!preflight.isEmpty()) log(preflight);
            return "Binaries ready";
        } catch (Exception ex) { prepared = false; preflight = fail("Prepare failed", ex); return preflight; }
    }

    private void install(ZipFile apk, String name, String expected) throws Exception {
        if (expected == null || !expected.matches("[0-9a-f]{64}")) throw new IOException("Missing payload checksum: " + name);
        File destination = new File(DIR, name);
        if (destination.isFile() && expected.equals(hash(destination))) return;
        if (!name.startsWith("iqoosu-") && (attempted || marker().exists())) throw new IOException("Reboot before replacing payloads used by a session.");
        File staged = File.createTempFile("payload-", ".new", new File(DIR));
        try {
            String asset = name.equals("iqoosu-policy-guard") ? "policy-guard" : name.equals("iqoosu-busybox") ? "busybox" : name.equals("iqoosu-repair-sux.sh") ? "repair-sux.sh" : "root-setup/" + name;
            try (InputStream in = apk.getInputStream(apk.getEntry("assets/" + asset));
                 OutputStream out = new FileOutputStream(staged)) {
                byte[] bytes = new byte[65536]; int n;
                while ((n = in.read(bytes)) != -1) out.write(bytes, 0, n);
            }
            if (!expected.equals(hash(staged))) throw new IOException("Checksum mismatch: " + name);
            Os.chmod(staged.getPath(), 0755);
            Os.rename(staged.getPath(), destination.getPath());
        } finally { staged.delete(); }
    }

    @Override public String startRoot() {
        if (!busy.compareAndSet(false, true)) return "Another operation is running.";
        try {
            new File(DIR).mkdirs();
            Os.chmod(DIR, 0700);
            lockFile = new RandomAccessFile(DIR + "/iqoosu-setup.lock", "rw");
            sessionLock = lockFile.getChannel().tryLock();
            if (sessionLock == null) { releaseSession(); return "Another IQOOSu root setup is running."; }
            // Reuse an existing daemon, including after this APK is updated.
            // The visibility repair is repeatable; never rerun the root attempt
            // merely because an app's mount namespace cannot see sux yet.
            if (suRoot()) {
                verified = true;
                worker.execute(() -> {
                    try { finishRootSetup(); }
                    finally { releaseSession(); }
                });
                return "Existing root found. Restoring IQOOSu app access.";
            }
            verified = false;
            String reason = blockedReason();
            if (!reason.isEmpty()) { releaseSession(); error = reason; log(reason); return reason; }
            // This is a preservation/audit marker, not a once-per-boot gate.
            marker().createNewFile();
            attempted = true;
            state = "starting";
            error = "";
            log("Starting one root attempt; each attempt keeps its own output log.");
            worker.execute(() -> {
                try {
                    // One fresh attempt per explicit request. No automatic retry
                    // loop: existing parents may still be completing in the kernel.
                    for (int attempt = 1; attempt <= 1 && !verified; attempt++) {
                        if(suRoot()){verified=true;break;}
                        log("Exploit attempt requested manually.");
                        String attemptLog=DIR+"/timer-"+System.currentTimeMillis()+".log";
                        Process process = new ProcessBuilder(TIMER, "fake")
                            .directory(new File("/data/local/tmp")).redirectErrorStream(true)
                            .redirectOutput(ProcessBuilder.Redirect.appendTo(new File(attemptLog))).start();
                        rootProcesses.add(process);
                        log("Attempt output: "+attemptLog);
                        boolean daemon = waitForLine(process, attemptLog, "su daemon ready", 90000);
                        if (daemon) {
                            verified = suRoot();
                            if (verified) break;
                            log("[-] su daemon reported ready but the su client did not verify.");
                        } else {
                            log("[-] su daemon did not report ready on attempt " + attempt + ".");
                        }
                        // Keep every spawned process alive (parked parents hold
                        // kernel state); never kill or close their streams.
                    }
                    if (verified) {
                        finishRootSetup();
                    } else {
                        state = "unverified";
                        error = "Root not verified. You can retry from Root setup. Existing session processes are preserved.";
                        log(error);
                    }
                } catch (Exception ex) { state = "unverified"; error = fail("Root start failed", ex); }
                finally { releaseSession(); }
            });
            return "Root attempt started. Follow progress in Logs.";
        } catch (Exception ex) { releaseSession(); error = fail("Cannot start", ex); return error; }
    }

    private void releaseSession() {
        try { if (sessionLock != null) sessionLock.release(); } catch (IOException ignored) { }
        try { if (lockFile != null) lockFile.close(); } catch (IOException ignored) { }
        sessionLock = null; lockFile = null; busy.set(false);
    }

    private void finishRootSetup() {
        context = suContext();
        state = "root";
        error = "";
        appAccess = "repairing";
        log("Root verified via su daemon: UID 0, " + context);
        log("Restoring sux visibility for Zygote and IQOOSu.");
        try {
            for (String name : new String[]{"iqoosu-policy-guard", "iqoosu-busybox", "iqoosu-repair-sux.sh"}) {
                if (!hash(new File(DIR, name)).equals(payloadHashes.getProperty(name + ".sha256")))
                    throw new IOException("Prepare the bundled app-access helpers again: " + name);
            }
            String installed = suRun("(umask 077; mkdir -p /data/adb/iqoosu && chmod 700 /data/adb/iqoosu && "
                + "cp " + DIR + "/iqoosu-policy-guard /data/adb/iqoosu/policy-guard.setup && chmod 700 /data/adb/iqoosu/policy-guard.setup && "
                + "mv /data/adb/iqoosu/policy-guard.setup /data/adb/iqoosu/policy-guard && "
                + "cp " + DIR + "/iqoosu-busybox /data/adb/iqoosu/busybox.setup && chmod 700 /data/adb/iqoosu/busybox.setup && "
                + "mv /data/adb/iqoosu/busybox.setup /data/adb/iqoosu/busybox && "
                + "cp " + DIR + "/iqoosu-repair-sux.sh " + APP_ACCESS_HELPER + ".setup && chmod 600 " + APP_ACCESS_HELPER + ".setup && "
                + "mv " + APP_ACCESS_HELPER + ".setup " + APP_ACCESS_HELPER + "); rc=$?; echo IQOOSU_HELPERS_EXIT=$rc", 15000);
            if (!java.util.Arrays.asList(installed.split("\\r?\\n")).contains("IQOOSU_HELPERS_EXIT=0"))
                throw new IOException("Cannot install app-access helpers: " + installed.trim());
            String output = suRun(
                "if [ -r " + APP_ACCESS_HELPER + " ]; then "
                + "/system/bin/sh " + APP_ACCESS_HELPER + "; repair_rc=$?; "
                + "else echo 'IQOOSu repair helper is missing. Reconnect ADB to prepare it.'; repair_rc=127; fi; "
                + "printf '\\nTEMPSHELL_APP_ACCESS_EXIT=%s\\n' \"$repair_rc\"", 60000);
            log(output.trim());
            boolean repaired = false, successfulExit = false;
            for (String line : output.split("\\r?\\n")) {
                if (line.equals("IQOOSU_SUX_REPAIR=0")) repaired = true;
                if (line.equals("TEMPSHELL_APP_ACCESS_EXIT=0")) successfulExit = true;
            }
            // sux -c's own exit status does not report the command's status.
            if (!repaired || !successfulExit)
                throw new IOException("Repair did not report successful completion; see Logs.");
            appAccess = "ready";
            log("IQOOSu app access restored. No framework restart needed.");
        } catch (Exception ex) {
            appAccess = "failed";
            error = "Root is available, but IQOOSu app access repair failed: " + ex.getMessage();
            log(error);
        }
    }

    /* Stream a log file into the journal until the needle appears or the
     * spawned process exits. The timer's stdout is a FILE (never a pipe), so
     * closing nothing here; the parked parent stays alive for the session. */
    private boolean waitForLine(Process process, String path, String needle, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        long seen = 0;
        while (System.currentTimeMillis() < deadline) {
            File file = new File(path);
            long len = file.isFile() ? file.length() : 0;
            if (len > seen) {
                String chunk = readRange(path, seen, len);
                seen = len;
                for (String line : chunk.split("\n")) if (!line.trim().isEmpty()) log(line.trim());
                if (chunk.contains(needle)) return true;
                /* The exploit parks (holding its kernel state) when a plant
                 * misses; a fresh run is the correct recovery, so fail fast
                 * and let the caller retry with a new process. */
                if (chunk.contains("parking")) return false;
            }
            if (!process.isAlive()) break;
            Thread.sleep(200);
        }
        File file = new File(path);
        if (file.isFile() && file.length() > seen) {
            String chunk = readRange(path, seen, file.length());
            for (String line : chunk.split("\n")) if (!line.trim().isEmpty()) log(line.trim());
            if (chunk.contains(needle)) return true;
        }
        return false;
    }

    private static String readRange(String path, long from, long to) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(path, "r")) {
            if (to > file.length()) to = file.length();
            if (from >= to) return "";
            file.seek(from);
            byte[] bytes = new byte[(int)(to - from)];
            int offset = 0;
            while (offset < bytes.length) {
                int n = file.read(bytes, offset, bytes.length - offset);
                if (n < 0) break;
                offset += n;
            }
            return new String(bytes, 0, offset, StandardCharsets.UTF_8);
        }
    }

    private boolean kernelCompatible() {
        return isKernelCompatible(Os.uname().release);
    }

    public static boolean isKernelCompatible(String release) {
        if (release == null) return false;
        for (String target : TARGETS) if (release.startsWith(target)) return true;
        return false;
    }

    private String blockedReason() throws Exception {
        if (!prepared) return "Connect and prepare the bundled binaries first.";
        if (Os.getuid() != 2000 || !read("/proc/self/attr/current").trim().equals("u:r:shell:s0"))
            return "ADB must run as shell UID 2000 in u:r:shell:s0.";
        if (!kernelCompatible())
            return "Unsupported kernel (" + Os.uname().release + "). Supported targets: " + String.join(", ", TARGETS);
        return "";
    }

    private boolean suRoot() {
        try { return suRun("id -u", 4000).trim().equals("0"); }
        catch (Exception ignored) { return false; }
    }

    private String suContext() {
        try { return suRun("id -Z", 4000).trim(); }
        catch (Exception ignored) { return "Unavailable"; }
    }

    @Override public String command(String text) {
        if (text == null || text.trim().isEmpty()) return "";
        if (text.length() > 16000) return "Command is too long.";
        if (!busy.compareAndSet(false, true)) return "Another operation is running; try again when it completes.";
        try {
            if (!verified) return "No verified root. Start one from Home.";
            log("$ " + text);
            return suRun(text, 30000);
        } catch (Exception ex) { verified = false; return fail("Command failed", ex); }
        finally { busy.set(false); }
    }

    @Override public String executeRoot(String text, int timeoutSeconds) {
        JSONObject result = new JSONObject();
        try {
            if (text == null || text.isEmpty() || text.length() > 131072)
                throw new IOException("Invalid root command size.");
            if (timeoutSeconds < 1 || timeoutSeconds > 180)
                throw new IOException("Invalid root command timeout.");
            if (busy.get()) throw new IOException("Root setup is running. Wait for it to finish.");
            if (!verified) {
                verified = suRoot();
                if (!verified) throw new IOException("Root unavailable. Use Home > Root setup.");
            }
            // Do not serialize here: the terminal Stop command must run while its job waits.
            result.put("output", suRun(text, timeoutSeconds * 1000L));
        } catch (Exception ex) {
            try { result.put("error", ex.getMessage() == null ? ex.toString() : ex.getMessage()); }
            catch (Exception ignored) { }
        }
        return result.toString();
    }

    @Override public String status() {
        try {
            if (verified && !state.equals("starting")
                && android.os.SystemClock.elapsedRealtime() - lastProbe > 5000
                && !busy.get() && probing.compareAndSet(false, true)) {
                worker.execute(() -> {
                    try { verified = suRoot(); if (!verified) state = "unverified"; }
                    catch (Exception ex) { verified = false; }
                    finally { probing.set(false); lastProbe = android.os.SystemClock.elapsedRealtime(); }
                });
            }
            org.json.JSONArray targets = new org.json.JSONArray();
            for (String target : TARGETS) targets.put(target);
            JSONObject info = new JSONObject();
            info.put("uid", Os.getuid()).put("prepared", prepared).put("root", verified)
                .put("state", state).put("busy", busy.get()).put("context", context)
                .put("attempted", attempted || marker().exists()).put("error", error)
                .put("preflight", preflight)
                .put("appAccess", appAccess)
                .put("kernel", Os.uname().release).put("compatible", kernelCompatible())
                .put("targets", targets)
                .put("selinux", selinux()).put("seccomp", seccomp());
            return info.toString();
        } catch (Exception ex) { return "{\"error\":\"Cannot read service status\"}"; }
    }

    @Override public String help() {
            try { return quick(TIMER, "--help") + "\n" + quick(DIR + "/su", "--version"); }
        catch (Exception ex) { return fail("Help failed", ex); }
    }

    @Override public String logs() {
        String result;
        synchronized (journal) { result = journal.toString(); }
        return result.length() > 60000 ? result.substring(result.length() - 60000) : result;
    }

    private void log(String line) {
        synchronized (journal) {
            journal.append(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date()))
                .append("  ").append(line).append('\n');
            if (journal.length() > 48000) journal.delete(0, journal.length() - 48000);
        }
    }

    private String fail(String label, Exception ex) { String text = label + ": " + ex.getMessage(); log(text); return text; }
    private File marker() {
        String boot = read("/proc/sys/kernel/random/boot_id").trim();
        return new File(DIR, "attempt-" + (boot.matches("[a-f0-9-]{36}") ? boot : "unknown-boot"));
    }
    private static String selinux() {
        String enforce = read("/sys/fs/selinux/enforce").trim();
        return enforce.equals("1") ? "Enforcing" : enforce.equals("0") ? "Permissive" : "Unavailable";
    }
    private static String seccomp() {
        for (String line : read("/proc/self/status").split("\n")) if (line.startsWith("Seccomp:")) {
            String mode = line.substring(8).trim();
            return mode + (mode.equals("0") ? " · disabled" : mode.equals("2") ? " · filter" : " · strict");
        }
        return "Unavailable";
    }
    private static String read(String path) {
        try (RandomAccessFile file = new RandomAccessFile(path, "r")) {
            if (file.length() > 40000) file.seek(file.length() - 40000);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] bytes = new byte[4096]; int n;
            while (out.size() < 40000 && (n = file.read(bytes)) != -1) out.write(bytes, 0, n);
            return out.toString("UTF-8").replace("\u0000", "");
        } catch (Exception ignored) { return ""; }
    }
    private static String hash(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] bytes = new byte[65536]; int n;
            while ((n = in.read(bytes)) != -1) digest.update(bytes, 0, n);
        }
        StringBuilder result = new StringBuilder();
        for (byte value : digest.digest()) result.append(String.format("%02x", value & 255));
        return result.toString();
    }
    private static String quick(String... command) throws Exception {
        File folder = new File(DIR); folder.mkdirs();
        File output = File.createTempFile("info-", ".log", folder);
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output).start();
            if (!process.waitFor(4, TimeUnit.SECONDS)) throw new IOException("Read-only command did not finish; process preserved.");
            String text = read(output.getPath());
            if (process.exitValue() != 0) throw new IOException(text);
            return text;
        } finally { output.delete(); }
    }
    private String suRun(String cmd, long timeoutMs) throws Exception {
        File output = File.createTempFile("su-", ".log", new File(DIR));
        try {
            Process process = new ProcessBuilder(SU, "-c", cmd).redirectErrorStream(true).redirectOutput(output).start();
            boolean done = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            String text = readCommandOutput(output);
            if (!done) { process.destroyForcibly(); throw new IOException("su command timed out: " + text); }
            if (process.exitValue() != 0) throw new IOException("Command or su client failed (exit " + process.exitValue() + "): " + text);
            return text;
        } finally { output.delete(); }
    }
    private static String readCommandOutput(File output) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(output, "r")) {
            int head = (int)Math.min(file.length(), 196608);
            byte[] start = new byte[head]; file.readFully(start);
            String text = new String(start, StandardCharsets.UTF_8);
            if (file.length() > head) {
                int tail = (int)Math.min(file.length() - head, 65536);
                file.seek(file.length() - tail);
                byte[] end = new byte[tail]; file.readFully(end);
                text += "\n[Large output: showing beginning and end]\n" + new String(end, StandardCharsets.UTF_8);
            }
            return text;
        }
    }
}
