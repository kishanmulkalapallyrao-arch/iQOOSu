package dev.iqoosu.minimal;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class AdbBootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if ((Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action))
                && AdbReconnectJob.enabled(context)) AdbReconnectJob.schedule(context, 0);
    }
}
