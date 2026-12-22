package dev.iqoosu.minimal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import io.github.muntashirakon.adb.android.AdbMdns;

public final class PairingService extends Service {
    private static final String CHANNEL = "minimal-pairing";
    private static final int NOTICE = 8101;
    private final Handler main = new Handler(Looper.getMainLooper());
    private AdbMdns discovery;
    private int port;
    private boolean pairing;
    private boolean destroyed;
    private final Runnable expire = () -> finish("Pairing timed out. Start a new pairing session in IQOOSu.");

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL, "Wireless ADB pairing", NotificationManager.IMPORTANCE_HIGH));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "cancel".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        startForeground(NOTICE, notification("Open Wireless debugging, then Pair device with pairing code.", false));
        Bundle reply = intent == null ? null : RemoteInput.getResultsFromIntent(intent);
        if (reply != null && !pairing) {
            CharSequence entered = reply.getCharSequence("code");
            String code = entered == null ? "" : entered.toString().trim();
            if (port < 1 || !code.matches("[0-9]{6}")) {
                update("Enter the current six-digit pairing code.", port > 0);
                return START_NOT_STICKY;
            }
            pairing = true;
            update("Pairing and connecting. Root will not start automatically.", false);
            boolean accepted = AppModel.get(this).pair(port, code, (success, message) -> {
                if (!destroyed) finish(message);
            });
            if (!accepted) {
                pairing = false;
                update("Another operation is running. Try the code again when it finishes.", true);
            } else {
                main.removeCallbacks(expire);
                main.postDelayed(expire, 120000);
            }
        } else if (discovery == null) {
            try {
                discovery = new AdbMdns(this, AdbMdns.SERVICE_TYPE_TLS_PAIRING, (host, found) -> main.post(() -> {
                    if (destroyed || pairing) return;
                    port = found;
                    update(found > 0 ? "Pairing dialog found. Reply with its six-digit code."
                        : "Open a new pairing-code dialog in Wireless debugging.", found > 0);
                }));
                discovery.start();
                main.postDelayed(expire, 300000);
            } catch (Exception error) { finish("Could not start discovery: " + error.getMessage()); }
        }
        return START_NOT_STICKY;
    }

    private PendingIntent openApp() {
        return PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification notification(String text, boolean input) {
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle("IQOOSu / ADB pairing")
            .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(openApp()).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE);
        if (input) {
            int mutable = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            PendingIntent pending = PendingIntent.getService(this, 1,
                new Intent(this, PairingService.class).setAction("pair"), PendingIntent.FLAG_UPDATE_CURRENT | mutable);
            Notification.Action.Builder action = new Notification.Action.Builder(null, "Enter code", pending)
                .addRemoteInput(new RemoteInput.Builder("code").setLabel("Six-digit code").build());
            if (Build.VERSION.SDK_INT >= 31) action.setAuthenticationRequired(true);
            builder.addAction(action.build());
        }
        if (!pairing) {
            PendingIntent cancel = PendingIntent.getService(this, 2,
                new Intent(this, PairingService.class).setAction("cancel"),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(null, "Cancel", cancel).build());
        }
        return builder.build();
    }

    private void update(String text, boolean input) {
        getSystemService(NotificationManager.class).notify(NOTICE, notification(text, input));
    }

    private void finish(String text) {
        stopForeground(STOP_FOREGROUND_REMOVE);
        getSystemService(NotificationManager.class).notify(NOTICE + 1,
            new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("IQOOSu / ADB pairing").setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(openApp()).setAutoCancel(true).build());
        stopSelf();
    }

    @Override public void onDestroy() {
        destroyed = true;
        main.removeCallbacks(expire);
        if (discovery != null) discovery.stop();
        super.onDestroy();
    }
}
