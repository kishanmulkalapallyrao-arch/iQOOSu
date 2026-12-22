package dev.iqoosu.manager;

import android.app.job.*;
import android.content.*;

/** Reconcile system integrations and explicitly selected apps after package changes. */
public final class HookScopeJob extends JobService {
    public static final class Receiver extends BroadcastReceiver {
        @Override public void onReceive(Context c,Intent intent) { schedule(c); }
    }
    static void schedule(Context c) {
        if(!c.getSharedPreferences("hook_scope",0).getBoolean("configured",false))return;
        c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(7403,new ComponentName(c,HookScopeJob.class))
            .setMinimumLatency(5000).setOverrideDeadline(30000).build());
    }
    @Override public boolean onStartJob(JobParameters p) {
        new Thread(()->{
            boolean retry=false;
            try {
                RootSession session=AdbController.get(this).connect(0);
                new RootBackend(this,null,session).syncHookScope();
            } catch(Exception e) { android.util.Log.w("IQOOSu","App privacy scope refresh deferred",e);retry=true; }
            jobFinished(p,retry);
        },"IQOOSu-hook-scope").start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters p) { return true; }
}
