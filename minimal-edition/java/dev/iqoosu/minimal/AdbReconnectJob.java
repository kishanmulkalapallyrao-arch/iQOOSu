package dev.iqoosu.minimal;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.PersistableBundle;

public final class AdbReconnectJob extends JobService {
    private static final int JOB_ID = 7402;
    private int generation;

    static boolean enabled(Context context) {
        return context.getSharedPreferences("minimal-adb", Context.MODE_PRIVATE).getBoolean("legacy_ready", false);
    }

    static void schedule(Context context, int attempt) {
        if (!enabled(context) || attempt >= 5) return;
        PersistableBundle extras = new PersistableBundle();
        extras.putInt("attempt", attempt);
        long delay = attempt == 0 ? 3000 : Math.min(180000, attempt * 30000L);
        context.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(JOB_ID,
            new ComponentName(context, AdbReconnectJob.class)).setMinimumLatency(delay)
            .setOverrideDeadline(delay + 30000).setExtras(extras).build());
    }

    static void cancel(Context context) { context.getSystemService(JobScheduler.class).cancel(JOB_ID); }

    @Override public boolean onStartJob(JobParameters parameters) {
        if (!enabled(this)) return false;
        int ticket = ++generation;
        int attempt = parameters.getExtras().getInt("attempt", 0);
        boolean started = AppModel.get(this).reconnect((success, message) -> {
            if (generation != ticket) return;
            jobFinished(parameters, false);
            if (!success) schedule(this, attempt + 1);
        });
        if (!started) schedule(this, attempt + 1);
        return started;
    }

    @Override public boolean onStopJob(JobParameters parameters) {
        generation++;
        schedule(this, parameters.getExtras().getInt("attempt", 0) + 1);
        return false;
    }
}
