package dev.iqoosu.manager;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;

public final class AdbSettingsActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayList<Button> buttons = new ArrayList<>();
    private AdbController adb;
    private TextView status, telemetryAttempts, telemetryTimestamp, telemetryReason, telemetryBadge;
    private LinearLayout body, cur;
    private EditText pairingPort, code, connectPort;
    private boolean working;
    private Switch boot;
    private final Runnable tick = new Runnable() { public void run() { status.setText(adb.message); if (boot != null) boot.setChecked(adb.autoBoot()); updateTelemetry(); main.postDelayed(this, 1000); } };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state); adb = AdbController.get(this);
        getWindow().setStatusBarColor(Appearance.BG); getWindow().setNavigationBarColor(Appearance.BG);
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackground(Appearance.background(this));
        body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL); body.setPadding(dp(16), dp(12), dp(16), dp(24));
        body.setOnApplyWindowInsetsListener((v, insets) -> { v.setPadding(dp(16) + insets.getSystemWindowInsetLeft(), dp(12) + insets.getSystemWindowInsetTop(), dp(16) + insets.getSystemWindowInsetRight(), dp(24) + insets.getSystemWindowInsetBottom()); return insets; });
        scroll.addView(body); setContentView(scroll);
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(GlassUi.backButton(this,this::finish));
        TextView title=new TextView(this);title.setText("Wireless ADB");title.setTextSize(22);title.setTextColor(0xffeeedf4);title.setTypeface(android.graphics.Typeface.createFromAsset(getAssets(),"fonts/Poppins-SemiBold.ttf"));title.setIncludeFontPadding(false);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));body.addView(header);
        card();
        text("Pair this phone once. IQOOSu connects directly and keeps its root service ready.", 16);
        status = text(adb.message, 15); status.setTextColor(Appearance.accent(this)); status.setMaxLines(3); status.setEllipsize(android.text.TextUtils.TruncateAt.END); status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        card();
        text("1 · Pair with this phone", 18);
        text("Tap Pair from notification. In Wireless debugging, enable it and choose Pair device with pairing code. Keep that dialog open, pull down notifications, and enter its code in IQOOSu’s notification.", 15);
        button("Pair from notification", this::startNotificationPairing);
        button("Open Wireless debugging", this::openSettings);
        card();
        text("Manual pairing", 18);
        text("Use split screen to keep the Android pairing dialog open. The pairing port and connection port are different.", 15);
        pairingPort = field("Pairing port", "", false);
        code = field("Six-digit pairing code", "", true);
        button("Pair", () -> {
            Integer port = port(pairingPort, false); String value = code.getText().toString().trim();
            if (port == null) return;
            if (!value.matches("[0-9]{6}")) { code.setError("Enter all six digits"); return; }
            code.setText("");
            task(() -> { adb.pair(port, value); RootSession root = adb.connect(0); root.prepare(getApplicationInfo().sourceDir); AdbBootJob.schedule(this, 1000, true); });
        });
        card();
        text("2 · Connect", 18);
        text("Leave the port blank to find it automatically. For a manual connection, use the port on the main Wireless debugging page.", 15);
        connectPort = field("Connection port (optional)", "", false);
        button("Connect", () -> { Integer port = port(connectPort, true); if (port != null) task(() -> { RootSession root = adb.connect(port); adb.resetBootAttempts(); root.prepare(getApplicationInfo().sourceDir); if (adb.autoBoot()) AdbBootJob.schedule(this, 1000, true); }); });
        card();
        text("3 \u00b7 Be ready after reboot", 18);
        boot = new Switch(this); boot.setText("Reconnect and restore root after reboot"); boot.setTextColor(0xffeeedf4); boot.setTextSize(15); boot.setMinHeight(dp(56)); boot.setChecked(adb.autoBoot()); cur.addView(boot);
        boot.setOnCheckedChangeListener((view, enabled) -> { adb.autoBoot(enabled); if(enabled)BootRootNotification.enable(this); updateTelemetry(); });
        text("Uses authenticated legacy ADB on TCP port 5555 and retries after Android sends the boot event. The phone must keep ADB enabled. Allow IQOOSu to autostart in your phone\u2019s battery settings. Android may wait until the first unlock.", 15);
        cur = null; buildTelemetryCard();
        button("Enable / verify boot recovery", () -> task(() -> {
            RootSession root = adb.connect(0); adb.resetBootAttempts(); adb.autoBoot(true);
            adb.configureLegacy(root); main.post(() -> { boot.setChecked(true); updateTelemetry(); });
        }));
        GlassUi.install(scroll);
    }
    private void buildTelemetryCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Appearance.panel(this, 0xff211e29));
        bg.setCornerRadius(dp(16));
        
        card.setBackground(bg);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = dp(8);
        clp.bottomMargin = dp(4);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = new TextView(this);
        heading.setText("Boot recovery telemetry");
        heading.setTextColor(0xffeeedf4);
        heading.setTextSize(15);
        heading.setTypeface(android.graphics.Typeface.createFromAsset(getAssets(), "fonts/Poppins-SemiBold.ttf"));
        heading.setIncludeFontPadding(false);
        top.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));

        telemetryBadge = new TextView(this);
        telemetryBadge.setTextSize(11);
        telemetryBadge.setTypeface(android.graphics.Typeface.createFromAsset(getAssets(), "fonts/Poppins-SemiBold.ttf"));
        telemetryBadge.setIncludeFontPadding(false);
        telemetryBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        top.addView(telemetryBadge);
        card.addView(top);

        telemetryAttempts = telemetryLine(card);
        telemetryTimestamp = telemetryLine(card);
        telemetryReason = telemetryLine(card);
        body.addView(card, clp);
        updateTelemetry();
    }
    private TextView telemetryLine(LinearLayout parent) {
        TextView tv = new TextView(this);
        tv.setTextColor(0xffb6b0c2);
        tv.setTextSize(13);
        tv.setTypeface(android.graphics.Typeface.createFromAsset(getAssets(), "fonts/Poppins-Regular.ttf"));
        tv.setIncludeFontPadding(false);
        tv.setPadding(0, dp(5), 0, 0);
        parent.addView(tv);
        return tv;
    }
    private void updateTelemetry() {
        if (telemetryAttempts == null) return;
        int attempts = adb.bootAttempts();
        long lastMs = adb.bootLastAttemptMs();
        String state = adb.bootLastState();
        String err = adb.bootLastError();

        telemetryAttempts.setText("Attempt counter: " + attempts + " / 10");
        if (lastMs > 0) {
            String ts = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date(lastMs));
            telemetryTimestamp.setText("Last attempt: " + ts);
        } else {
            telemetryTimestamp.setText("Last attempt: Never");
        }
        if (!err.isEmpty()) {
            telemetryReason.setText("Last failure: " + err);
            telemetryReason.setTextColor(0xffffbf9a);
        } else if ("Succeeded".equals(state)) {
            telemetryReason.setText("Last result: Succeeded (root & app access restored)");
            telemetryReason.setTextColor(0xffa9dfbe);
        } else {
            telemetryReason.setText("Last result: " + state + (adb.prefs.getBoolean("legacy_ready", false) ? " \u00b7 TCP 5555 verified" : ""));
            telemetryReason.setTextColor(0xffb6b0c2);
        }
        android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
        pill.setCornerRadius(dp(12));
        if ("Succeeded".equals(state) && err.isEmpty()) {
            pill.setColor(0x26a9dfbe);
            telemetryBadge.setTextColor(0xffa9dfbe);
            telemetryBadge.setText("READY");
        } else if (!err.isEmpty()) {
            pill.setColor(0x26ffbf9a);
            telemetryBadge.setTextColor(0xffffbf9a);
            telemetryBadge.setText(attempts >= 10 ? "EXHAUSTED" : "RETRY " + attempts + "/10");
        } else if ("Running".equals(state)) {
            pill.setColor(0x26dfc4f3);
            telemetryBadge.setTextColor(Appearance.accent(this));
            telemetryBadge.setText("RUNNING");
        } else {
            pill.setColor(0x22ffffff);
            telemetryBadge.setTextColor(0xffb6b0c2);
            telemetryBadge.setText(adb.autoBoot() ? "ARMED" : "OFF");
        }
        telemetryBadge.setBackground(pill);
    }
    private void card() {
        cur = new LinearLayout(this); cur.setOrientation(LinearLayout.VERTICAL); cur.setPadding(dp(16), dp(16), dp(16), dp(16));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable(); bg.setColor(Appearance.panel(this, 0xff211e29)); bg.setCornerRadius(dp(16)); cur.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(10); body.addView(cur, lp);
    }
    private LinearLayout target() { return cur != null ? cur : body; }
    private TextView text(String value, int size) {
        TextView view = new TextView(this); view.setText(value); view.setTextColor(size >= 18 ? 0xffedeef3 : 0xffb6b0c2); view.setTextSize(size);
        view.setTypeface(android.graphics.Typeface.createFromAsset(getAssets(),size>=18?"fonts/Poppins-SemiBold.ttf":"fonts/Poppins-Regular.ttf"));
        view.setPadding(0, dp(8), 0, dp(6)); target().addView(view); return view;
    }
    private EditText field(String label, String value, boolean secret) {
        TextView heading = text(label, 13); EditText field = new EditText(this); field.setId(View.generateViewId()); heading.setLabelFor(field.getId());
        field.setText(value); field.setTextColor(0xffedeef3); field.setTextSize(16); field.setSingleLine(); field.setMinHeight(dp(48)); field.setPadding(dp(14), dp(10), dp(14), dp(10));
        android.graphics.drawable.GradientDrawable fbg = new android.graphics.drawable.GradientDrawable(); fbg.setColor(0xff262a33); fbg.setCornerRadius(dp(12)); field.setBackground(fbg);
        field.setInputType(InputType.TYPE_CLASS_NUMBER | (secret ? InputType.TYPE_NUMBER_VARIATION_PASSWORD : 0));
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO); field.setSaveEnabled(!secret); target().addView(field); return field;
    }
    private void button(String label, Runnable action) {
        Button button = new Button(this); button.setText(label); button.setAllCaps(false); button.setTypeface(android.graphics.Typeface.createFromAsset(getAssets(),"fonts/Poppins-SemiBold.ttf")); button.setMinHeight(dp(48));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(8); target().addView(button, lp);
        button.setOnClickListener(v -> action.run()); buttons.add(button);
    }
    private Integer port(EditText field, boolean optional) {
        String value = field.getText().toString().trim(); if (optional && value.isEmpty()) return 0;
        try { int port = Integer.parseInt(value); if (port > 0 && port <= 65535) return port; } catch (NumberFormatException ignored) { }
        field.setError("Enter a port from 1 to 65535"); return null;
    }
    private interface Work { void run() throws Exception; }
    private void task(Work action) {
        if (working) return; working = true; for (Button button : buttons) button.setEnabled(false);
        adb.status("Working…");
        AdbController.IO.execute(() -> {
            try { action.run(); } catch (Exception e) { adb.status("Needs attention: " + e.getMessage()); }
            finally { main.post(() -> { working = false; if (!isDestroyed()) { for (Button button : buttons) button.setEnabled(true); status.setText(adb.message); updateTelemetry(); } }); }
        });
    }
    private void startNotificationPairing() {
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.ACCESS_LOCAL_NETWORK"}, 742); return;
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 741); return;
        }
        startForegroundService(new Intent(this, AdbPairingService.class)); openSettings();
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if(request==743)return;
        if ((request == 741 || request == 742) && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startNotificationPairing();
        else adb.status("Grant the requested permission to discover this phone and pair from the notification. Manual ports are also available.");
    }
    private void openSettings() {
        try { startActivity(new Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS")); }
        catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    @Override protected void onResume() { super.onResume(); main.post(tick); }
    @Override protected void onPause() { main.removeCallbacks(tick); super.onPause(); }
}
