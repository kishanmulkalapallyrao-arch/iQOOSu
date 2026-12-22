package dev.iqoosu.manager;

import android.app.*;
import android.content.*;
import android.os.*;
import io.github.muntashirakon.adb.android.AdbMdns;

/** Notification input keeps Android's temporary pairing dialog open. */
public final class AdbPairingService extends Service {
    private static final String CHANNEL = "adb-pairing";
    private static final int ID = 7402;
    private final Handler main = new Handler(Looper.getMainLooper());
    private AdbMdns discovery;
    private int port;
    private boolean pairing;
    private final Runnable expire = () -> finish("Pairing timed out. Start pairing again from IQOOSu.");
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL, "Wireless ADB pairing", NotificationManager.IMPORTANCE_HIGH));
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "cancel".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        startForeground(ID, notification("Open Wireless debugging → Pair device with pairing code", false));
        Bundle input = intent == null ? null : RemoteInput.getResultsFromIntent(intent);
        if (input != null && !pairing) {
            CharSequence entered = input.getCharSequence("code");
            String code = entered == null ? "" : entered.toString().trim();
            if (!code.matches("[0-9]{6}") || port < 1) {
                update("Enter the six-digit code from the current pairing dialog", port > 0);
                return START_NOT_STICKY;
            }
            pairing = true; main.removeCallbacks(expire); update("Pairing…", false);
            final int pairingPort = port;
            AdbController.IO.execute(() -> {
                AdbController adb = AdbController.get(this);
                try {
                    adb.pair(pairingPort, code);
                    RootSession root = adb.connect(0); root.prepare(getApplicationInfo().sourceDir);
                    AdbBootJob.schedule(this, 1000, true);
                    main.post(() -> finish("Paired and connected. Root setup is starting."));
                } catch (Exception e) {
                    String error = (adb.configured() ? "Paired; connection needs attention: " : "Pairing failed: ") + e.getMessage();
                    adb.status(error); main.post(() -> finish(error));
                }
            });
        } else if (discovery == null) {
            discovery = new AdbMdns(this, AdbMdns.SERVICE_TYPE_TLS_PAIRING, (host, found) -> main.post(() -> {
                if (pairing) return; port = found;
                update(found > 0 ? "Pairing dialog found. Enter its six-digit code." : "Open a new pairing-code dialog in Wireless debugging", found > 0);
            }));
            discovery.start(); main.postDelayed(expire, 300000);
        }
        return START_NOT_STICKY;
    }
    private Notification notification(String text, boolean input) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, AdbSettingsActivity.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("IQOOSu · Wireless ADB").setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true);
        if (input) {
            Intent reply = new Intent(this, AdbPairingService.class).setAction("pair");
            int mutable = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            PendingIntent pending = PendingIntent.getService(this, 1, reply, PendingIntent.FLAG_UPDATE_CURRENT | mutable);
            builder.addAction(new Notification.Action.Builder(null, "Enter pairing code", pending)
                .addRemoteInput(new RemoteInput.Builder("code").setLabel("Six-digit pairing code").build()).build());
        }
        PendingIntent cancel = PendingIntent.getService(this, 2, new Intent(this, AdbPairingService.class).setAction("cancel"), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        builder.addAction(new Notification.Action.Builder(null, "Cancel", cancel).build());
        return builder.build();
    }
    private void update(String text, boolean input) { getSystemService(NotificationManager.class).notify(ID, notification(text, input)); }
    private void finish(String text) {
        stopForeground(STOP_FOREGROUND_REMOVE);
        getSystemService(NotificationManager.class).notify(ID + 1, new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth).setContentTitle("IQOOSu · Wireless ADB")
            .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, AdbSettingsActivity.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build());
        stopSelf();
    }
    @Override public void onDestroy() { main.removeCallbacks(expire); if (discovery != null) discovery.stop(); super.onDestroy(); }
}
