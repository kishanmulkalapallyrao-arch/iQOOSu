package dev.iqoosu.manager;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;

/** One completion notice per boot, only for recovery requested by the boot event. */
final class BootRootNotification {
    private static final String CHANNEL = "boot_root_ready";
    private static final int ID = 7402;
    private static int bootCount(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }
    static void onBoot(Context c) {
        int boot = bootCount(c);
        if (boot >= 0) AdbController.get(c).prefs.edit().putInt("root_notice_pending_boot", boot).commit();
    }
    static boolean allowed(Context c) {
        return c.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }
    static void enable(Activity a) {
        if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
                && !a.getPreferences(Context.MODE_PRIVATE).getBoolean("boot_notice_permission_requested", false)) {
            a.getPreferences(Context.MODE_PRIVATE).edit().putBoolean("boot_notice_permission_requested", true).apply();
            a.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 743);
        } else if (!allowed(a)) {
            a.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName()));
        }
    }
    static synchronized void ready(Context c) {
        AdbController adb = AdbController.get(c);
        int boot = bootCount(c);
        if (!adb.autoBoot() || boot < 0 || adb.prefs.getInt("root_notice_pending_boot", -1) != boot
                || adb.prefs.getInt("root_notice_sent_boot", -1) == boot || !allowed(c)) return;
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Root ready after boot", NotificationManager.IMPORTANCE_DEFAULT);
        channel.setDescription("One notification when automatic root recovery finishes after a reboot.");
        manager.createNotificationChannel(channel);
        if (manager.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE) return;
        PendingIntent open = PendingIntent.getActivity(c, ID, new Intent(c, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notice = new Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_ui_shield).setContentTitle("IQOOSu · Root is ready")
            .setContentText("Root access was restored after reboot.")
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS).build();
        // Persist before posting: a process restart cannot repeat an already claimed notice.
        if (!adb.prefs.edit().putInt("root_notice_sent_boot", boot).commit()) return;
        try { manager.notify(ID, notice); }
        catch (SecurityException ignored) { /* Notification permission may change during recovery. */ }
    }
}
