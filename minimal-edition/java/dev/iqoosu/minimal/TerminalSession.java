package dev.iqoosu.minimal;

import android.os.Handler;
import android.os.Looper;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class TerminalSession {
    interface Backend {
        Process start(String script) throws Exception;
        String control(String script) throws Exception;
    }

    static final String BUSYBOX = "/data/adb/iqoosu/busybox";
    private final Backend backend;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService controls = Executors.newSingleThreadExecutor();
    private final List<String> history = new ArrayList<>();
    private Job active;
    private String transcript = "";
    private String live = "";
    private boolean updatePending;
    volatile boolean running;
    volatile boolean stopping;
    String draft = "";
    String state = "Ready";
    private final Runnable notifyChange = this::notifyChanged;

    private void notifyChanged() {
        synchronized (this) { updatePending = false; }
        changed.run();
    }

    private static final class Job {
        final String token = "IQ_TERM_" + UUID.randomUUID().toString().replace("-", "");
        final String path = "/data/adb/iqoosu/" + token;
        volatile Process process;
        Future<String> cancellation;
    }

    TerminalSession(Backend backend, Runnable changed) {
        this.backend = backend;
        this.changed = changed;
    }

    synchronized List<String> history() { return new ArrayList<>(history); }
    synchronized String output() { return tail(transcript + live); }

    synchronized void clear() {
        if (running) return;
        transcript = "";
        live = "";
        history.clear();
        state = "Ready";
        changed.run();
    }

    boolean start(String command) {
        if (command == null || command.trim().isEmpty() || command.length() > 8192) return false;
        final Job job;
        synchronized (this) {
            if (running) return false;
            job = new Job();
            active = job;
            running = true;
            stopping = false;
            state = "Running";
            transcript = tail(transcript + "$ " + command + "\n");
            live = "";
            history.remove(command);
            history.add(0, command);
            if (history.size() > 20) history.remove(history.size() - 1);
        }
        changed.run();
        worker.execute(() -> execute(job, command));
        return true;
    }

    static String script(String command, String path, String token) {
        String body = "umask 077; echo $$ > " + path + ".pid; "
            + "[ ! -e " + path + ".cancel ] || { echo " + token + "=130; exit 130; }; cd /data/local/tmp || exit 1; "
            + BUSYBOX + " timeout -k 2 120 /system/bin/sh -c " + ShellTools.quote(command)
            + "; result=$?; printf '\\n" + token + "=%s\\n' \"$result\"";
        return "[ \"$(id -u)\" = 0 ] || { echo 'Root access denied'; exit 1; }; "
            + BUSYBOX + " setsid /system/bin/sh -c " + ShellTools.quote(body);
    }

    static Integer exitCode(String output, String token) {
        Matcher match = Pattern.compile("(?m)^" + Pattern.quote(token) + "=(\\d+)\\r?\\n").matcher(output);
        if (!match.find()) return null;
        try { return Integer.valueOf(match.group(1)); }
        catch (NumberFormatException ignored) { return null; }
    }

    private void execute(Job job, String command) {
        String captured = "";
        String outcome = "Exit unavailable";
        Runnable deadline = () -> {
            synchronized (this) { if (active != job) return; }
            stop();
            main.postDelayed(() -> {
                if (job.process != null && job.process.isAlive()) job.process.destroyForcibly();
            }, 10000);
        };
        try {
            job.process = backend.start(script(command, job.path, job.token));
            job.process.getOutputStream().close();
            main.postDelayed(deadline, 130000);
            try (InputStreamReader reader = new InputStreamReader(job.process.getInputStream(), StandardCharsets.UTF_8)) {
                char[] buffer = new char[2048];
                int count;
                while ((count = reader.read(buffer)) != -1) {
                    captured = tail(captured + new String(buffer, 0, count));
                    synchronized (this) {
                        live = display(captured, job.token);
                        if (!updatePending) { updatePending = true; main.postDelayed(notifyChange, 60); }
                    }
                    if (exitCode(captured, job.token) != null) break;
                }
            }
            job.process.waitFor(3, TimeUnit.SECONDS);
            Integer exit = exitCode(captured, job.token);
            outcome = exit == null ? "Exit unavailable" : exit == 124 || exit == 137
                ? "Timed out or killed (" + exit + ")" : "Exit " + exit;
        } catch (Exception error) {
            outcome = "Failed: " + error.getClass().getSimpleName();
            captured = tail(captured + "\n" + String.valueOf(error.getMessage()));
        } finally {
            main.removeCallbacks(deadline);
            Future<String> cancellation;
            synchronized (this) { active = null; cancellation = job.cancellation; }
            if (cancellation != null) {
                try {
                    String result = cancellation.get(20, TimeUnit.SECONDS);
                    outcome = result.contains(job.token + "=stopped") || Integer.valueOf(130).equals(exitCode(captured, job.token))
                        ? "Stopped" : "Stop unverified";
                } catch (Exception ignored) { outcome = "Stop unverified"; }
            }
            if (job.process != null && job.process.isAlive()) job.process.destroyForcibly();
            try { backend.control("rm -f " + job.path + ".pid " + job.path + ".cancel"); }
            catch (Exception ignored) { }
            final String complete = outcome;
            final String output = display(captured, job.token);
            main.post(() -> {
                synchronized (this) {
                    transcript = tail(transcript + output + "\n[" + complete + "]\n\n");
                    live = "";
                    running = false;
                    stopping = false;
                    state = complete;
                }
                changed.run();
            });
        }
    }

    void stop() {
        synchronized (this) {
            if (active == null || active.cancellation != null) return;
            Job job = active;
            stopping = true;
            state = "Stopping";
            job.cancellation = controls.submit(() -> backend.control("umask 077; touch " + job.path + ".cancel; "
                + "pid=$(cat " + job.path + ".pid 2>/dev/null); case \"$pid\" in ''|*[!0-9]*) exit 1;; esac; "
                + "case \"$(tr '\\0' ' ' < /proc/$pid/cmdline)\" in *" + job.token + "*) "
                + BUSYBOX + " kill -KILL -- -\"$pid\" && echo " + job.token + "=stopped;; esac"));
        }
        changed.run();
    }

    private static String display(String value, String token) {
        int marker = value.indexOf("\n" + token);
        if (marker >= 0) value = value.substring(0, marker);
        return value.replaceAll("\\x1B\\[[0-?]*[ -/]*[@-~]", "").replace("\r", "");
    }

    private static String tail(String value) {
        return value.length() <= 48000 ? value : value.substring(value.length() - 48000);
    }
}
