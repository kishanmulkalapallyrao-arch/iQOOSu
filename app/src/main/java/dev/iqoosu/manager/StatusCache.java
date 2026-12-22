package dev.iqoosu.manager;

import java.util.HashMap;
import java.util.Map;

/** Monotonic, process-local status cache with bounded freshness. */
final class StatusCache {
    static final long RETRY_MS = 15_000L;
    static final long READY_MS = 60_000L;
    static final long RECOVERY_MS = 2_000L;
    static final StatusCache ROOT = new StatusCache();
    private Map<String,String> values = new HashMap<>();
    private long retryAt;
    private boolean inFlight;
    private boolean refreshAfterFlight;
    private int failures;
    private long revision;
    synchronized long revision() { return revision; }
    private long retryInterval() {
        failures = Math.min(failures + 1, 4);
        return new long[]{2_000L, 5_000L, 15_000L, 30_000L}[failures - 1];
    }
    private final java.util.Set<Runnable> listeners = new java.util.HashSet<>();

    synchronized void subscribe(Runnable listener) { listeners.add(listener); }
    synchronized void unsubscribe(Runnable listener) { listeners.remove(listener); }
    private void changed() { for (Runnable listener : listeners.toArray(new Runnable[0])) listener.run(); }

    synchronized Map<String,String> snapshot() { return new HashMap<>(values); }
    synchronized long delay(long now) {
        if (inFlight) return -1;
        return Math.max(0, retryAt - now);
    }
    synchronized boolean begin(long now, boolean force) {
        if (inFlight || (!force && delay(now) != 0)) return false;
        inFlight = true;
        return true;
    }
    synchronized void complete(Map<String,String> next, long now) {
        revision++;
        values = new HashMap<>(next);
        inFlight = false;
        boolean rooted = "1".equals(values.get("ROOT"));
        if (rooted) failures = 0;
        long interval = "1".equals(values.get("RECOVERING")) ? RECOVERY_MS
            : "1".equals(values.get("PENDING")) || !values.getOrDefault("RESTART_ERROR", "").isEmpty() ? RETRY_MS
            : rooted ? READY_MS : retryInterval();
        retryAt = refreshAfterFlight ? 0 : now + interval;
        refreshAfterFlight = false;
        changed();
    }
    synchronized void failed(long now) {
        failed(now,false);
    }
    synchronized void failed(long now,boolean rootVerified) {
        revision++;
        // An independently verified UID 0 is distinct from a failed snapshot.
        values.put("ROOT", rootVerified?"1":"0");
        values.put("STATUS_STALE","1");
        inFlight = false;
        long interval = retryInterval();
        retryAt = refreshAfterFlight ? 0 : now + interval;
        refreshAfterFlight = false;
        changed();
    }
    synchronized void invalidate() {
        revision++;
        values.remove("ROOT"); retryAt = 0;
        // A read started before a resume/repair cannot consume that refresh request.
        refreshAfterFlight |= inFlight;
        changed();
    }
}
