package dev.iqoosu.minimal;

import android.Manifest;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageView;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;

public final class MainActivity extends Activity implements AppModel.Listener {
    private static final String LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK";
    private static final PathInterpolator QUICK_OUT = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private AppModel model;
    private TextView stateTitle, stateDetail, sessionDetail, kernelDetail, journal, statusLabel, adbStatus, kernelState;
    private Button configButton, retainButton, disableRetentionButton;
    private TextView retentionDetail;
    private final View[] screens = new View[4];
    private final LinearLayout[] tabs = new LinearLayout[4];
    private final ImageView[] tabIcons = new ImageView[4];
    private final TextView[] tabLabels = new TextView[4];
    private final TextView[] connectionIndicators = new TextView[4];
    private LinearLayout navigation;
    private int selectedPage;
    private android.window.OnBackInvokedCallback backCallback;
    private Button rootButton, connectButton, pairButton, manualPairButton, kernelButton, logButton, manualButton;
    private RootSlider rootSlider;
    private EditText connectPort, pairPort, pairCode;
    private ProgressBar progress;
    private LinearLayout manualPanel, logPanel;
    private int pendingAction;
    private LogConsole console;
    private Button followButton;
    private TextView deviceKernel, deviceSelinux;
    private TextView defensePointers, defenseLogs, defenseModules, defenseSelinux;
    private Dialog activeDialog;
    private Boolean activePower;
    private boolean rootWasLoading;
    private EditText terminalInput;
    private LogConsole terminalConsole;
    private TextView terminalStatus, selinuxStatus;
    private Button terminalRun, terminalStop, terminalClear, terminalHistory, enforcingButton, permissiveButton;
    private String pendingExport;

    @Override protected void attachBaseContext(Context base) {
        int appearance = base.getSharedPreferences("appearance", MODE_PRIVATE).getInt("mode", 0);
        if (appearance != 0) {
            Configuration override = new Configuration(base.getResources().getConfiguration());
            override.uiMode = (override.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | appearance;
            base = base.createConfigurationContext(override);
        }
        super.attachBaseContext(base);
    }

    @Override public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        model = AppModel.get(this);
        if (savedState != null) pendingAction = savedState.getInt("pendingAction");
        if (savedState != null) selectedPage = savedState.getInt("page", 0);
        if (savedState != null) pendingExport = savedState.getString("export");
        buildScreen();
        if (savedState != null) {
            expand(manualPanel, manualButton, savedState.getBoolean("manual"), "Manual pairing");
            expand(logPanel, logButton, savedState.getBoolean("logs"), "Session log");
        }
    }

    @Override protected void onStart() { super.onStart(); model.observe(this); }
    @Override protected void onStop() { model.unobserve(this); super.onStop(); }

    @Override protected void onDestroy() {
        if (activeDialog != null) activeDialog.dismiss();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("page", selectedPage);
        state.putInt("pendingAction", pendingAction);
        state.putBoolean("manual", manualPanel.getVisibility() == View.VISIBLE);
        state.putBoolean("logs", logPanel.getVisibility() == View.VISIBLE);
        state.putString("export", pendingExport);
        super.onSaveInstanceState(state);
    }

    private void buildScreen() {
        FrameLayout canvas = new FrameLayout(this);
        canvas.setBackgroundColor(color(R.color.background));
        LinearLayout home = page(canvas, 0, "Root Status");
        LinearLayout adb = page(canvas, 1, "Config ADB");
        LinearLayout kernel = page(canvas, 2, "KernelSU");
        LinearLayout terminal = column();
        terminal.setBackgroundColor(color(R.color.log_background));
        screens[3] = terminal;
        canvas.addView(terminal, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout hero = card(home, 16);
        GradientDrawable heroBackground = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[] {color(R.color.hero_start), color(R.color.hero_end)});
        heroBackground.setCornerRadius(dp(28));
        hero.setBackground(heroBackground);
        hero.setPadding(dp(20), dp(18), dp(20), dp(18));
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView shield = icon(R.drawable.ic_root, R.color.on_hero);
        shield.setPadding(dp(9), dp(9), dp(9), dp(9));
        shield.setBackground(shape(R.color.hero_badge, 16));
        statusRow.addView(shield, new LinearLayout.LayoutParams(dp(40), dp(40)));
        statusLabel = text("Not connected", 12, R.color.hero_muted, true);
        LinearLayout.LayoutParams labelLayout = new LinearLayout.LayoutParams(0, -2, 1);
        labelLayout.setMarginStart(dp(12));
        statusRow.addView(statusLabel, labelLayout);
        progress = new ProgressBar(this);
        progress.setIndeterminateTintList(ColorStateList.valueOf(color(R.color.on_hero)));
        statusRow.addView(progress, new LinearLayout.LayoutParams(dp(22), dp(22)));
        hero.addView(statusRow);
        stateTitle = text("Root unavailable", 26, R.color.on_hero, true);
        stateTitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(hero, stateTitle, 12);
        stateDetail = text("", 14, R.color.hero_muted, false);
        add(hero, stateDetail, 4);
        rootButton = button("Load root", true, () -> confirm("Load temporary root?",
            "This runs the bundled timer payload on a supported kernel. It can freeze or restart the device and may cause data loss. Save your work first. Nothing is flashed to the boot image.",
            "Load root", () -> {
                expand(logPanel, logButton, true, "Session log");
                console.resume();
                model.loadRoot();
            }));
        updatePower(false);
        add(hero, rootButton, 16);
        rootSlider = new RootSlider(this, () -> { if (rootButton.isEnabled()) rootButton.performClick(); });
        add(hero, rootSlider, 16);
        configButton = button("Config ADB", false, () -> showPage(1));
        decorate(configButton, R.drawable.ic_adb, false);
        configButton.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        trailingArrow(configButton);
        add(home, configButton, 12);
        sessionDetail = text("", 13, R.color.muted, false);
        sessionDetail.setTextIsSelectable(true);
        add(home, sessionDetail, 12);
        logPanel = column();
        logPanel.setVisibility(View.GONE);
        logButton = button("Session log", false,
            () -> expand(logPanel, logButton, logPanel.getVisibility() != View.VISIBLE, "Session log"));
        decorate(logButton, R.drawable.ic_log, false);
        disclosure(logButton, false);
        add(home, logButton, 12);
        add(home, logPanel, 8);
        console = new LogConsole(this);
        journal = console.journal;
        console.setBackground(shape(R.color.log_background, 18));
        logPanel.addView(console, new LinearLayout.LayoutParams(-1, dp(240)));
        LinearLayout logActions = new LinearLayout(this);
        followButton = button("Following live", false, () -> console.resume());
        console.onFollowChanged(() -> {
            followButton.setText(console.isFollowing() ? "Following live" : "Resume live");
            followButton.setSelected(console.isFollowing());
        });
        followButton.setSelected(true);
        if (!preference("follow_logs", true)) console.pause();
        logActions.addView(followButton, new LinearLayout.LayoutParams(0, -2, 1));
        Button copyLog = button("Copy log", false, () -> copy("Session log", exportText()));
        LinearLayout.LayoutParams copyLayout = new LinearLayout.LayoutParams(0, -2, 1);
        copyLayout.setMarginStart(dp(8));
        logActions.addView(copyLog, copyLayout);
        add(logPanel, logActions, 8);
        add(logPanel, button("Refresh status", false, () -> model.refresh()), 8);
        Button export = button("Export logs", false, this::exportLogs);
        decorate(export, R.drawable.ic_export, false);
        add(logPanel, export, 8);
        LinearLayout device = card(home, 12);
        device.setPadding(dp(12), dp(4), dp(12), dp(8));
        LinearLayout deviceHeading = new LinearLayout(this);
        deviceHeading.setGravity(Gravity.CENTER_VERTICAL);
        TextView deviceTitle = text("Device", 17, R.color.ink, true);
        deviceTitle.setAccessibilityHeading(true);
        deviceTitle.setPadding(dp(4), 0, 0, 0);
        deviceHeading.addView(deviceTitle, new LinearLayout.LayoutParams(0, -2, 1));
        deviceHeading.addView(terminalAction("All device details", R.drawable.ic_more, false, this::showDeviceDetails),
            new LinearLayout.LayoutParams(dp(48), dp(48)));
        device.addView(deviceHeading);
        LinearLayout identity = new LinearLayout(this);
        identity.setBaselineAligned(false);
        deviceCell(identity, "Model", Build.MANUFACTURER + " " + Build.MODEL);
        deviceCell(identity, "Android", Build.VERSION.RELEASE + " / API " + Build.VERSION.SDK_INT);
        device.addView(identity);
        LinearLayout system = new LinearLayout(this);
        system.setBaselineAligned(false);
        deviceKernel = deviceCell(system, "Kernel", model.kernelVersion);
        deviceSelinux = deviceCell(system, "SELinux", model.selinux);
        device.addView(system);
        LinearLayout firmware = new LinearLayout(this);
        deviceCell(firmware, "Firmware", Build.DISPLAY);
        device.addView(firmware);

        adbStatus = text("Not connected", 13, R.color.muted, true);
        adbStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(adb, adbStatus, 12);
        LinearLayout pairing = card(adb, 12);
        cardHeading(pairing, "Pair device", R.drawable.ic_adb);
        add(pairing, text("Open Wireless debugging > Pair device with pairing code. Enter the code in the IQOOSu notification.", 13, R.color.muted, false), 8);
        pairButton = button("Pair device", true, () -> permissions(1));
        decorate(pairButton, R.drawable.ic_adb, true);
        add(pairing, pairButton, 12);
        Button settingsButton = button("Developer options", false, this::openDeveloperSettings);
        decorate(settingsButton, R.drawable.ic_settings, false);
        add(pairing, settingsButton, 8);
        LinearLayout connection = card(adb, 12);
        cardHeading(connection, "Connect", R.drawable.ic_link);
        connectPort = input(connection, "Connection port (optional)", "Auto-detect", 101, 5, false);
        add(connection, text("Use the port on the Wireless debugging screen, not the pairing dialog.", 12, R.color.muted, false), 8);
        connectButton = button("Connect ADB", true, () -> permissions(2));
        decorate(connectButton, R.drawable.ic_link, true);
        add(connection, connectButton, 12);
        LinearLayout retention = card(adb, 12);
        cardHeading(retention, "Keep ADB after reboot", R.drawable.ic_power);
        retentionDetail = text("", 13, R.color.muted, false);
        add(retention, retentionDetail, 6);
        retainButton = button("Enable retention", false, () -> confirm("Keep ADB after reboot?",
            "Uses root once to enable authenticated TCP 5555, the original IQOOSu legacy path. This device-wide listener can be reachable from your network; use trusted networks. Keep USB debugging enabled and allow IQOOSu autostart. Root and KernelSU will not load automatically.",
            "Enable", () -> model.retainAdb(true)));
        decorate(retainButton, R.drawable.ic_link, false);
        add(retention, retainButton, 12);
        disableRetentionButton = button("Disable retention", false, () -> confirm("Disable ADB retention?",
            "Stops the device-wide TCP 5555 listener, including connections from other ADB clients. Wireless pairing is kept. Root is required.",
            "Disable", () -> model.retainAdb(false)));
        add(retention, disableRetentionButton, 8);
        manualPanel = column();
        manualPanel.setVisibility(View.GONE);
        manualButton = button("Manual pairing", false,
            () -> expand(manualPanel, manualButton, manualPanel.getVisibility() != View.VISIBLE, "Manual pairing"));
        decorate(manualButton, R.drawable.ic_code, false);
        disclosure(manualButton, false);
        add(adb, manualButton, 12);
        add(adb, manualPanel, 4);
        add(manualPanel, text("Keep the pairing dialog open in split screen. Enter its port and code before they expire.", 14, R.color.muted, false), 8);
        pairPort = input(manualPanel, "Pairing port", "Pairing dialog port", 102, 5, false);
        pairCode = input(manualPanel, "Pairing code", "Six-digit code", 103, 6, true);
        pairCode.setSaveEnabled(false);
        manualPairButton = button("Pair with code", true, () -> permissions(3));
        add(manualPanel, manualPairButton, 16);

        add(kernel, text("Optional kernel module", 14, R.color.muted, false), 12);
        LinearLayout module = card(kernel, 12);
        LinearLayout moduleHeading = new LinearLayout(this);
        moduleHeading.setGravity(Gravity.CENTER_VERTICAL);
        ImageView chip = icon(R.drawable.ic_kernel, R.color.accent);
        chip.setPadding(dp(9), dp(9), dp(9), dp(9));
        chip.setBackground(shape(R.color.soft, 12));
        moduleHeading.addView(chip, new LinearLayout.LayoutParams(dp(40), dp(40)));
        kernelState = text("Root required", 22, R.color.ink, true);
        LinearLayout.LayoutParams kernelTitleLayout = new LinearLayout.LayoutParams(0, -2, 1);
        kernelTitleLayout.setMarginStart(dp(12));
        moduleHeading.addView(kernelState, kernelTitleLayout);
        module.addView(moduleHeading);
        kernelDetail = text("", 14, R.color.muted, false);
        add(module, kernelDetail, 12);
        kernelButton = button("Load KernelSU", true, () -> confirm("Load KernelSU module?",
            "The module is limited to android15-6.6 kernels. Loading a kernel module can restart or destabilize the device. This does not install a manager or make root persistent.",
            "Load module", () -> model.loadKernel()));
        decorate(kernelButton, R.drawable.ic_power, true);
        add(module, kernelButton, 16);
        add(kernel, text("android15-6.6  \u00b7  Bundled module only", 12, R.color.muted, false), 12);
        LinearLayout defenses = card(kernel, 16);
        cardHeading(defenses, "Kernel defenses", R.drawable.ic_root);
        add(defenses, text("Read-only status \u00b7 Uses existing root when available", 12, R.color.muted, false), 8);
        defensePointers = deviceRow(defenses, "kptr_restrict", model.defenses.pointers);
        defenseLogs = deviceRow(defenses, "dmesg_restrict", model.defenses.kernelLogs);
        defenseModules = deviceRow(defenses, "modules_disabled", model.defenses.modules);
        defenseSelinux = deviceRow(defenses, "SELinux", model.selinux);
        add(defenses, text("Protected values need an active root connection. Unknown does not mean disabled. These flags alone do not prove module loading is allowed.", 12, R.color.muted, false), 12);
        buildSelinux(kernel);
        buildTerminal(terminal);
        if (!preference("follow_logs", true)) { console.pause(); terminalConsole.pause(); }
        buildNavigation(canvas);
        canvas.setOnApplyWindowInsetsListener((view, insets) -> {
            boolean keyboard;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                keyboard = insets.isVisible(WindowInsets.Type.ime());
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
                keyboard = insets.getSystemWindowInsetBottom() > dp(150);
            }
            navigation.setVisibility(keyboard || selectedPage == 3 ? View.GONE : View.VISIBLE);
            int padding = keyboard ? dp(24) : navigation.getHeight() + dp(40);
            for (int index = 0; index < screens.length; index++)
                screens[index].setPadding(0, 0, 0, index == 3 ? 0 : padding);
            return insets;
        });
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        else getWindow().getDecorView().setSystemUiVisibility(getWindow().getDecorView().getSystemUiVisibility()
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        setContentView(canvas);
        showPage(selectedPage);
        canvas.requestApplyInsets();
    }

    private void buildNavigation(FrameLayout canvas) {
        navigation = new LinearLayout(this);
        navigation.setGravity(Gravity.CENTER_VERTICAL);
        navigation.setPadding(dp(6), dp(6), dp(6), dp(6));
        navigation.setBackground(shape(R.color.surface, 32));
        navigation.setElevation(dp(10));
        navigation.setOutlineAmbientShadowColor(color(R.color.soft));
        navigation.setOutlineSpotShadowColor(color(R.color.soft));
        String[] labels = {"Root", "ADB", "KernelSU", "Terminal"};
        int[] icons = {R.drawable.ic_root, R.drawable.ic_adb, R.drawable.ic_kernel, R.drawable.ic_terminal};
        for (int index = 0; index < screens.length; index++) {
            final int destination = index;
            LinearLayout tab = column();
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(dp(4), dp(4), dp(4), dp(4));
            tab.setMinimumHeight(dp(52));
            tab.setFocusable(true);
            tab.setContentDescription(labels[index]);
            StateListDrawable selection = new StateListDrawable();
            selection.addState(new int[] {android.R.attr.state_selected}, shape(R.color.soft, 26));
            selection.addState(new int[0], shape(R.color.surface, 26));
            tab.setBackground(new RippleDrawable(ColorStateList.valueOf(color(R.color.line)), selection, null));
            pressFeedback(tab);
            tab.setOnClickListener(view -> showPage(destination));
            tabIcons[index] = icon(icons[index], R.color.muted);
            tab.addView(tabIcons[index], new LinearLayout.LayoutParams(dp(22), dp(22)));
            tabLabels[index] = text(labels[index], 12, R.color.muted, true);
            tabLabels[index].setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            tabLabels[index].setGravity(Gravity.CENTER);
            add(tab, tabLabels[index], 2);
            tabs[index] = tab;
            navigation.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
        }
        FrameLayout.LayoutParams navLayout = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        navLayout.setMargins(dp(20), 0, dp(20), dp(12));
        canvas.addView(navigation, navLayout);
        navigation.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int padding = navigation.getVisibility() == View.VISIBLE ? bottom - top + dp(40) : dp(24);
            for (int index = 0; index < 3; index++)
                if (screens[index].getPaddingBottom() != padding) screens[index].setPadding(0, 0, 0, padding);
        });
        canvas.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int available = right - left - canvas.getPaddingLeft() - canvas.getPaddingRight();
            for (View screen : screens) {
                FrameLayout.LayoutParams layout = (FrameLayout.LayoutParams) screen.getLayoutParams();
                int width = screen == screens[3] ? available : Math.min(available, dp(600));
                if (layout.width != width) { layout.width = width; screen.setLayoutParams(layout); }
            }
            FrameLayout.LayoutParams layout = (FrameLayout.LayoutParams) navigation.getLayoutParams();
            int width = Math.min(Math.max(0, available - dp(40)), dp(344));
            if (layout.width != width) { layout.width = width; navigation.setLayoutParams(layout); }
        });
    }

    private LinearLayout page(FrameLayout canvas, int index, String title) {
        ScrollView scroll = new ScrollView(this);
        scroll.setId(200 + index);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setPadding(0, 0, 0, dp(124));
        screens[index] = scroll;
        canvas.addView(scroll, new FrameLayout.LayoutParams(-1, -1, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        LinearLayout content = column();
        content.setPadding(dp(20), dp(12), dp(20), dp(16));
        content.setFocusableInTouchMode(true);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = text(title, 26, R.color.ink, true);
        label.setLetterSpacing(-0.025f);
        label.setAccessibilityHeading(true);
        heading.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView appearance = icon(R.drawable.ic_settings, R.color.ink);
        appearance.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        appearance.setContentDescription("Settings");
        appearance.setFocusable(true);
        appearance.setPadding(dp(13), dp(13), dp(13), dp(13));
        appearance.setBackground(new RippleDrawable(ColorStateList.valueOf(color(R.color.line)), shape(R.color.surface, 24), null));
        pressFeedback(appearance);
        appearance.setOnClickListener(view -> showSettings());
        heading.addView(appearance, new LinearLayout.LayoutParams(dp(48), dp(48)));
        content.addView(heading);
        TextView indicator = text("ADB offline", 12, R.color.muted, true);
        indicator.setGravity(Gravity.CENTER_VERTICAL);
        indicator.setMinHeight(dp(48));
        indicator.setFocusable(true);
        indicator.setPadding(dp(12), 0, dp(12), 0);
        indicator.setBackground(new RippleDrawable(ColorStateList.valueOf(color(R.color.line)), shape(R.color.soft, 16), null));
        Drawable link = getDrawable(R.drawable.ic_link).mutate();
        link.setTint(color(R.color.accent));
        link.setBounds(0, 0, dp(16), dp(16));
        indicator.setCompoundDrawablesRelative(link, null, null, null);
        indicator.setCompoundDrawablePadding(dp(8));
        indicator.setOnClickListener(view -> showPage(1));
        pressFeedback(indicator);
        connectionIndicators[index] = indicator;
        add(content, indicator, 6);
        return content;
    }

    private LinearLayout card(LinearLayout parent, int margin) {
        LinearLayout card = column();
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(shape(R.color.surface, 24));
        add(parent, card, margin);
        return card;
    }

    private void cardHeading(LinearLayout parent, String title, int resource) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView symbol = icon(resource, R.color.accent);
        symbol.setPadding(dp(8), dp(8), dp(8), dp(8));
        symbol.setBackground(shape(R.color.soft, 13));
        row.addView(symbol, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView label = text(title, 17, R.color.ink, true);
        label.setAccessibilityHeading(true);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
        layout.setMarginStart(dp(10));
        row.addView(label, layout);
        parent.addView(row);
    }

    private void trailingArrow(Button button) {
        Drawable arrow = getDrawable(R.drawable.ic_arrow).mutate();
        arrow.setTint(color(R.color.accent));
        arrow.setBounds(0, 0, dp(20), dp(20));
        button.setCompoundDrawablesRelative(button.getCompoundDrawablesRelative()[0], null, arrow, null);
    }

    private ImageView icon(int resource, int tint) {
        ImageView image = new ImageView(this);
        image.setImageResource(resource);
        image.setImageTintList(ColorStateList.valueOf(color(tint)));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    private void decorate(Button button, int resource, boolean primary) {
        Drawable image = getDrawable(resource).mutate();
        image.setTint(color(primary ? R.color.on_action : R.color.accent));
        image.setBounds(0, 0, dp(20), dp(20));
        button.setCompoundDrawablesRelative(image, null, null, null);
        button.setCompoundDrawablePadding(dp(12));
    }

    private void showPage(int destination) {
        int previousPage = selectedPage;
        selectedPage = Math.max(0, Math.min(screens.length - 1, destination));
        View focused = getCurrentFocus();
        if (focused != null) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focused.getWindowToken(), 0);
            focused.clearFocus();
        }
        for (int index = 0; index < screens.length; index++) {
            boolean selected = index == selectedPage;
            screens[index].animate().cancel();
            screens[index].setAlpha(1f);
            screens[index].setTranslationX(0f);
            screens[index].setVisibility(selected ? View.VISIBLE : View.GONE);
            tabs[index].setSelected(selected);
            tabIcons[index].setImageTintList(ColorStateList.valueOf(color(selected ? R.color.accent : R.color.muted)));
            tabLabels[index].setTextColor(color(selected ? R.color.accent : R.color.muted));
            if (Build.VERSION.SDK_INT >= 30) tabs[index].setStateDescription(selected ? "Selected" : "");
        }
        if (previousPage != selectedPage && motionAllowed(screens[selectedPage])) {
            View incoming = screens[selectedPage];
            incoming.setAlpha(0.6f);
            incoming.setTranslationX(dp(selectedPage > previousPage ? 8 : -8));
            incoming.animate().alpha(1f).translationX(0f).setDuration(160).setInterpolator(QUICK_OUT).start();
        }
        navigation.setVisibility(selectedPage == 3 ? View.GONE : View.VISIBLE);
        ((View) navigation.getParent()).requestApplyInsets();
        if (Build.VERSION.SDK_INT >= 33) {
            if (backCallback != null) getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
            backCallback = null;
            if (selectedPage != 0) {
                backCallback = () -> showPage(0);
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
            }
        }
    }

    @Override public void onBackPressed() {
        if (selectedPage != 0) showPage(0);
        else super.onBackPressed();
    }

    private void buildTerminal(LinearLayout parent) {
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setBaselineAligned(false);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(0, dp(2), 0, dp(2));
        toolbar.setBackgroundColor(color(R.color.background));
        Button back = terminalAction("Back to Root", R.drawable.ic_arrow, false, () -> showPage(0));
        back.setRotation(180);
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout heading = column();
        heading.setPadding(dp(4), 0, dp(4), 0);
        TextView title = text("Terminal", 16, R.color.ink, true);
        title.setIncludeFontPadding(false);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setAccessibilityHeading(true);
        heading.addView(title);
        terminalStatus = text("Root required", 11, R.color.muted, false);
        terminalStatus.setIncludeFontPadding(false);
        terminalStatus.setSingleLine(true);
        terminalStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        terminalStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(heading, terminalStatus, 3);
        toolbar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        TextView connection = text("Offline", 12, R.color.muted, true);
        connection.setGravity(Gravity.CENTER);
        connection.setPadding(dp(8), 0, dp(8), 0);
        connection.setSingleLine(true);
        connection.setMaxWidth(dp(96));
        connection.setEllipsize(android.text.TextUtils.TruncateAt.END);
        connection.setBackground(new RippleDrawable(ColorStateList.valueOf(color(R.color.line)), shape(R.color.soft, 18), null));
        connection.setOnClickListener(view -> showPage(1));
        connection.setFocusable(true);
        connectionIndicators[3] = connection;
        toolbar.addView(connection, new LinearLayout.LayoutParams(-2, dp(48)));
        toolbar.addView(terminalAction("Terminal options", R.drawable.ic_more, false, this::showTerminalOptions),
            new LinearLayout.LayoutParams(dp(48), dp(48)));
        parent.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));
        terminalConsole = new LogConsole(this);
        terminalConsole.setBackgroundColor(color(R.color.log_background));
        terminalConsole.journal.setTextSize(preference("large_terminal", false) ? 15 : 12);
        terminalConsole.journal.setIncludeFontPadding(false);
        terminalConsole.journal.setPadding(dp(10), dp(8), dp(10), dp(8));
        terminalConsole.journal.setLineSpacing(0, 1.1f);
        parent.addView(terminalConsole, new LinearLayout.LayoutParams(-1, 0, 1));
        if (!preference("follow_logs", true)) terminalConsole.pause();
        terminalClear = button("Clear", false, () -> confirm("Clear terminal?",
            "Removes this session's output and command history. Nothing on the device is deleted.", "Clear", model.terminal::clear));
        LinearLayout editor = new LinearLayout(this);
        editor.setBaselineAligned(false);
        editor.setGravity(Gravity.BOTTOM);
        editor.setPadding(dp(4), dp(4), dp(4), dp(4));
        editor.setBackgroundColor(color(R.color.background));
        terminalHistory = terminalAction("Command history", R.drawable.ic_history, false, this::showHistory);
        editor.addView(terminalHistory, new LinearLayout.LayoutParams(dp(48), dp(48)));
        terminalInput = new EditText(this);
        terminalInput.setId(112);
        terminalInput.setTextSize(14);
        terminalInput.setTypeface(Typeface.MONOSPACE);
        terminalInput.setTextColor(color(R.color.ink));
        terminalInput.setHintTextColor(color(R.color.muted));
        terminalInput.setHint("Enter a command");
        terminalInput.setContentDescription("Shell command");
        terminalInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        terminalInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        terminalInput.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        terminalInput.setIncludeFontPadding(false);
        terminalInput.setMinLines(1);
        terminalInput.setMinHeight(dp(48));
        terminalInput.setMaxLines(4);
        terminalInput.setFilters(new InputFilter[] {new InputFilter.LengthFilter(8192)});
        terminalInput.setPadding(dp(10), dp(8), dp(10), dp(8));
        StateListDrawable field = new StateListDrawable();
        field.addState(new int[] {android.R.attr.state_focused}, outline(R.color.background, R.color.accent, 12));
        field.addState(new int[0], outline(R.color.background, R.color.line, 12));
        terminalInput.setBackground(field);
        terminalInput.setText(model.terminal.draft);
        terminalInput.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            public void onTextChanged(CharSequence value, int start, int before, int count) {
                model.terminal.draft = value.toString();
                if (terminalRun != null) updateTerminal();
            }
            public void afterTextChanged(android.text.Editable value) { }
        });
        terminalInput.setOnKeyListener((view, key, event) -> {
            if (key == android.view.KeyEvent.KEYCODE_ENTER && event.isCtrlPressed()) {
                if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) submitCommand();
                return true;
            }
            return false;
        });
        editor.addView(terminalInput, new LinearLayout.LayoutParams(0, -2, 1));
        terminalRun = terminalAction("Run command", R.drawable.ic_arrow, true, this::submitCommand);
        terminalStop = terminalAction("Stop command", R.drawable.ic_stop, false, model.terminal::stop);
        for (Button action : new Button[] {terminalRun, terminalStop}) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(dp(48), dp(48));
            layout.setMarginStart(dp(6));
            editor.addView(action, layout);
        }
        parent.addView(editor, new LinearLayout.LayoutParams(-1, -2));
    }

    private Button terminalAction(String label, int resource, boolean primary, Runnable action) {
        Button control = button("", primary, action);
        control.setContentDescription(label);
        control.setMinWidth(0);
        control.setMinimumWidth(0);
        control.setPadding(dp(14), dp(14), dp(14), dp(14));
        Drawable symbol = getDrawable(resource).mutate();
        symbol.setTint(color(primary ? R.color.on_action : R.color.ink));
        symbol.setBounds(0, 0, dp(20), dp(20));
        control.setCompoundDrawablesRelative(symbol, null, null, null);
        return control;
    }

    private void showTerminalOptions() {
        Modal modal = new Modal("Terminal", "Commands start in /data/local/tmp and stop after 120 seconds. Interactive programs are not supported yet.", R.drawable.ic_terminal);
        Button follow = button(terminalConsole.isFollowing() ? "Pause following" : "Follow output", false, () -> {
            if (terminalConsole.isFollowing()) terminalConsole.pause();
            else terminalConsole.resume();
            modal.dialog.dismiss();
        });
        add(modal.content, follow, 8);
        add(modal.content, button("Copy output", false, () -> {
            copy("Terminal output", model.terminal.output());
            modal.dialog.dismiss();
        }), 8);
        if (terminalClear.getParent() != null) ((android.view.ViewGroup) terminalClear.getParent()).removeView(terminalClear);
        add(modal.content, terminalClear, 8);
        add(modal.content, button("Close", false, modal.dialog::dismiss), 8);
        modal.show();
    }

    private void updateTerminal() {
        TerminalSession terminal = model.terminal;
        String state = terminal.running ? terminal.state : !model.rootReady() ? "Root required" : terminal.state;
        setText(terminalStatus, state + "  \u00b7  /data/local/tmp");
        enabled(terminalRun, model.rootReady() && !model.busy() && !terminalInput.getText().toString().trim().isEmpty());
        enabled(terminalStop, terminal.running && !terminal.stopping);
        terminalRun.setVisibility(terminal.running ? View.GONE : View.VISIBLE);
        terminalStop.setVisibility(terminal.running ? View.VISIBLE : View.GONE);
        enabled(terminalClear, !terminal.running && !terminal.output().isEmpty());
        enabled(terminalHistory, !terminal.history().isEmpty());
        String output = terminal.output();
        terminalConsole.update(output.isEmpty() ? "# Ready for a command" : output);
    }

    private void submitCommand() {
        if (model.runCommand(terminalInput.getText().toString())) {
            terminalInput.setText("");
            if (preference("follow_logs", true)) terminalConsole.resume();
        } else Toast.makeText(this, "An idle root connection and a command are required", Toast.LENGTH_SHORT).show();
    }

    private void showHistory() {
        Modal modal = new Modal("Command history", "Tap to edit a previous command. It will not run automatically.", R.drawable.ic_history);
        for (String command : model.terminal.history()) {
            Button entry = button(command, false, () -> {
                modal.dialog.dismiss();
                terminalInput.setText(command);
                terminalInput.setSelection(command.length());
                terminalInput.requestFocus();
            });
            entry.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            entry.setTypeface(Typeface.MONOSPACE);
            entry.setTextSize(12);
            entry.setMaxLines(2);
            entry.setEllipsize(android.text.TextUtils.TruncateAt.END);
            add(modal.content, entry, 8);
        }
        add(modal.content, button("Close", false, modal.dialog::dismiss), 8);
        modal.show();
    }

    private void actionRow(LinearLayout parent, Button... buttons) {
        LinearLayout row = new LinearLayout(this);
        for (int index = 0; index < buttons.length; index++) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
            if (index > 0) layout.setMarginStart(dp(6));
            row.addView(buttons[index], layout);
        }
        add(parent, row, 8);
    }

    private void buildSelinux(LinearLayout parent) {
        LinearLayout card = card(parent, 12);
        cardHeading(card, "SELinux mode", R.drawable.ic_root);
        selinuxStatus = text("Current mode: " + model.selinux, 13, R.color.ink, true);
        selinuxStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(card, selinuxStatus, 10);
        enforcingButton = button("Enforcing", false, () -> confirmSelinux(true));
        permissiveButton = button("Permissive", false, () -> confirmSelinux(false));
        actionRow(card, enforcingButton, permissiveButton);
        add(card, text("Enforcing is recommended. Changes need existing root and are verified after applying. No boot-time changes are saved.", 12, R.color.muted, false), 10);
    }

    private void confirmSelinux(boolean enforcing) {
        confirm(enforcing ? "Enable enforcing mode?" : "Use permissive mode?",
            enforcing ? "Restores SELinux policy enforcement. Processes that rely on permissive mode may stop working."
                : "Permissive mode weakens device security by allowing operations SELinux would block. Use only for temporary debugging; restore Enforcing when finished.",
            "Apply mode", () -> {
                if (!model.setSelinux(enforcing, (success, message) -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!success) problem("SELinux unchanged or unverified", message);
                    else Toast.makeText(this, "SELinux: " + message, Toast.LENGTH_SHORT).show();
                })) problem("Not ready", "An idle root connection is required. No change was attempted.");
            });
    }

    private boolean preference(String key, boolean fallback) {
        return getSharedPreferences("interface", MODE_PRIVATE).getBoolean(key, fallback);
    }

    private void showSettings() {
        Modal modal = new Modal("Settings", "Appearance and behavior.", R.drawable.ic_settings);
        Button appearance = button("Appearance", false, () -> { modal.dialog.dismiss(); chooseAppearance(); });
        decorate(appearance, R.drawable.ic_theme, false);
        add(modal.content, appearance, 16);
        setting(modal.content, "Reduce motion", "Skip transitions and press scaling", "reduce_motion", false, () -> {
            updateMotion(getWindow().getDecorView());
            updateMotion(modal.content);
            changed();
        });
        setting(modal.content, "Follow live output", "Scroll new logs into view automatically", "follow_logs", true, () -> {
            if (preference("follow_logs", true)) { console.resume(); terminalConsole.resume(); }
            else { console.pause(); terminalConsole.pause(); }
        });
        setting(modal.content, "Larger terminal text", "More readable command output", "large_terminal", false,
            () -> terminalConsole.journal.setTextSize(preference("large_terminal", false) ? 15 : 12));
        Button export = button("Export session logs", false, () -> { modal.dialog.dismiss(); exportLogs(); });
        decorate(export, R.drawable.ic_export, false);
        add(modal.content, export, 12);
        Button connection = button("ADB connection settings", false, () -> { modal.dialog.dismiss(); showPage(1); });
        decorate(connection, R.drawable.ic_adb, false);
        add(modal.content, connection, 8);
        add(modal.content, text("Exports mask common addresses and credentials. Terminal history is not included. Review files before sharing.", 12, R.color.muted, false), 12);
        add(modal.content, button("Done", true, modal.dialog::dismiss), 12);
        modal.show();
    }

    private void setting(LinearLayout parent, String title, String detail, String key, boolean fallback, Runnable update) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout labels = column();
        labels.addView(text(title, 14, R.color.ink, true));
        add(labels, text(detail, 12, R.color.muted, false), 2);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        android.widget.Switch toggle = new android.widget.Switch(this);
        toggle.setMinHeight(dp(48));
        toggle.setMinWidth(dp(52));
        toggle.setContentDescription(title + ". " + detail);
        toggle.setChecked(preference(key, fallback));
        toggle.setThumbTintList(new ColorStateList(new int[][] {new int[] {android.R.attr.state_checked}, new int[0]},
            new int[] {color(R.color.accent), color(R.color.muted)}));
        toggle.setTrackTintList(ColorStateList.valueOf(color(R.color.line)));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            getSharedPreferences("interface", MODE_PRIVATE).edit().putBoolean(key, checked).apply();
            update.run();
        });
        row.addView(toggle);
        parent.addView(row);
    }

    private void updateMotion(View view) {
        view.animate().cancel();
        if (view.isEnabled()) view.setAlpha(1f);
        view.setScaleX(1f);
        view.setScaleY(1f);
        view.setTranslationX(0f);
        view.setTranslationY(0f);
        if (Boolean.TRUE.equals(view.getTag())) pressFeedback(view);
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) updateMotion(group.getChildAt(index));
        }
    }

    private String deviceDetails() {
        return "Model: " + Build.MANUFACTURER + " " + Build.MODEL + "\nAndroid: " + Build.VERSION.RELEASE
            + " (API " + Build.VERSION.SDK_INT + ")\nFirmware: " + Build.DISPLAY + "\nKernel: " + model.kernelVersion
            + "\nSELinux: " + model.selinux + "\nSecurity patch: " + Build.VERSION.SECURITY_PATCH
            + "\nHardware: " + Build.HARDWARE + "\nArchitecture: " + String.join(", ", Build.SUPPORTED_ABIS);
    }

    private void showDeviceDetails() {
        Modal modal = new Modal("Device details", "System information", R.drawable.ic_device);
        TextView details = text(deviceDetails(), 13, R.color.ink, false);
        details.setTextIsSelectable(true);
        add(modal.content, details, 12);
        add(modal.content, button("Copy device details", false, () -> copy("Device details", deviceDetails())), 16);
        add(modal.content, button("Close", false, modal.dialog::dismiss), 8);
        modal.show();
    }

    private void copy(String title, String value) {
        ClipData clip = ClipData.newPlainText(title, value);
        android.os.PersistableBundle extras = new android.os.PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
        clip.getDescription().setExtras(extras);
        getSystemService(ClipboardManager.class).setPrimaryClip(clip);
        Toast.makeText(this, title + " copied", Toast.LENGTH_SHORT).show();
    }

    private String exportText() {
        return ShellTools.redact("IQOOSu session log\n" + java.time.Instant.now() + "\n\n" + deviceDetails()
            + "\n\nADB: " + (model.connected ? "Connected" : "Offline") + "\nRoot: " + (model.rootReady() ? "Ready" : "Inactive")
            + "\n\n" + model.log);
    }

    private void exportLogs() {
        confirm("Export session logs?", "Common addresses and credentials will be masked. Terminal output is excluded. Automatic redaction cannot catch every secret; review the saved file before sharing.", "Choose location", () -> {
            pendingExport = exportText();
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain").putExtra(Intent.EXTRA_TITLE, "IQOOSu-session-" + java.time.LocalDate.now() + ".txt");
            try { startActivityForResult(intent, 72); }
            catch (android.content.ActivityNotFoundException error) { pendingExport = null; problem("Cannot export", "No document provider is available."); }
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 72) return;
        String snapshot = pendingExport;
        pendingExport = null;
        if (result != RESULT_OK || data == null || data.getData() == null || snapshot == null) return;
        android.net.Uri destination = data.getData();
        new Thread(() -> {
            String message;
            try (java.io.OutputStream stream = getContentResolver().openOutputStream(destination, "wt")) {
                if (stream == null) throw new java.io.IOException("No writable stream");
                stream.write(snapshot.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                message = "Session logs saved";
            } catch (Exception error) { message = "Export failed: " + error.getMessage(); }
            final String notice = message;
            runOnUiThread(() -> Toast.makeText(getApplicationContext(), notice, Toast.LENGTH_LONG).show());
        }, "log-export").start();
    }

    private void chooseAppearance() {
        int mode = getSharedPreferences("appearance", MODE_PRIVATE).getInt("mode", 0);
        int checked = mode == Configuration.UI_MODE_NIGHT_NO ? 1 : mode == Configuration.UI_MODE_NIGHT_YES ? 2 : 0;
        Modal modal = new Modal("Appearance", "Choose how IQOOSu looks.", R.drawable.ic_theme);
        String[] labels = {"System", "Light", "Dark"};
        for (int index = 0; index < labels.length; index++) {
            final int choice = index;
            Button option = button(labels[index], index == checked, () -> {
                int selected = choice == 1 ? Configuration.UI_MODE_NIGHT_NO : choice == 2 ? Configuration.UI_MODE_NIGHT_YES : 0;
                getSharedPreferences("appearance", MODE_PRIVATE).edit().putInt("mode", selected).apply();
                modal.dialog.dismiss();
                if (selected != mode) recreate();
            });
            option.setSelected(index == checked);
            if (Build.VERSION.SDK_INT >= 30) option.setStateDescription(index == checked ? "Selected" : "Not selected");
            add(modal.content, option, 8);
        }
        add(modal.content, button("Close", false, modal.dialog::dismiss), 8);
        modal.show();
    }

    @Override public void changed() {
        boolean busy = model.busy();
        boolean root = model.status.optBoolean("root");
        boolean compatible = model.status.optBoolean("compatible");
        String error = model.status.optString("error");
        String title = model.working ? "Working\u2026" : !model.connected ? "Root unavailable"
            : model.status.optBoolean("busy") ? "Loading root\u2026" : model.rootReady() ? "Root active"
            : model.failed || !error.isEmpty() ? "Needs attention" : root ? "Finishing setup"
            : compatible ? "Ready to load" : "Unsupported kernel";
        setText(stateTitle, title);
        String detail = model.message;
        if (!model.working && !error.isEmpty() && !model.rootReady()) detail = error;
        else if (!model.working && !model.failed && model.rootReady()) detail = "App access verified. Temporary root is active.";
        else if (!model.working && !model.failed && !model.connected) detail = "Connect ADB to check root access.";
        else if (!model.working && !model.failed && !compatible && model.connected && !root)
            detail = "Timer is unavailable for this kernel. You can still check for existing root.";
        setText(stateDetail, detail);
        stateDetail.setTextColor(color(model.failed || !error.isEmpty() && !model.rootReady() ? R.color.hero_error : R.color.hero_muted));
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        setText(statusLabel, model.connected ? "ADB connected" : "ADB not connected");
        setText(adbStatus, model.working || model.failed ? model.message : model.connected ? "Connected" : "Not connected");
        String connection = model.connected ? model.rootReady() ? "ADB connected  \u00b7  Root ready" : "ADB connected  \u00b7  Root inactive" : "ADB offline  \u00b7  Tap to connect";
        for (TextView indicator : connectionIndicators) {
            setText(indicator, indicator == connectionIndicators[3]
                ? model.connected ? model.rootReady() ? "Root ready" : "ADB ready" : "Offline" : connection);
            indicator.setTextColor(color(model.connected ? R.color.accent : R.color.muted));
            indicator.setContentDescription(connection + ". Open ADB configuration");
        }
        adbStatus.setTextColor(color(model.failed ? R.color.danger : model.connected ? R.color.accent : R.color.muted));
        String kernel = model.status.optString("kernel", "");
        setText(sessionDetail, "App access: " + model.status.optString("appAccess", "pending"));
        sessionDetail.setVisibility(model.connected ? View.VISIBLE : View.GONE);
        setText(deviceKernel, kernel.isEmpty() ? model.kernelVersion : kernel);
        String security = model.selinux;
        setText(deviceSelinux, security.isEmpty() ? "Unavailable" : security);
        setText(defensePointers, model.defenses.pointers);
        setText(defenseLogs, model.defenses.kernelLogs);
        setText(defenseModules, model.defenses.modules);
        setText(defenseSelinux, security.isEmpty() || "Unavailable".equals(security) ? "Unknown" : security);
        configButton.setVisibility(model.connected ? View.GONE : View.VISIBLE);
        boolean canSlide = !busy && model.connected && model.status.optBoolean("prepared") && !model.rootReady();
        rootButton.setVisibility(model.connected && !canSlide ? View.VISIBLE : View.GONE);
        rootSlider.setVisibility(canSlide ? View.VISIBLE : View.GONE);
        rootSlider.setEnabled(canSlide);
        rootSlider.setLabel(compatible ? "Slide to activate" : "Slide to check root");
        setText(rootButton, model.rootReady() ? "Root active" : !compatible && model.connected ? "Check existing root" : "Load root");
        enabled(rootButton, !busy && model.connected && model.status.optBoolean("prepared") && !model.rootReady());
        updatePower(model.rootReady());
        if (model.rootReady()) rootButton.setAlpha(1f);
        enabled(connectButton, !busy);
        setText(connectButton, model.connected ? "Reconnect ADB" : "Connect ADB");
        boolean retained = model.retained();
        boolean configured = model.retentionConfigured();
        setText(retentionDetail, retained
            ? "TCP 5555 verified at setup. Reconnects after boot or unlock; keep USB debugging enabled. OEM restrictions may require opening IQOOSu."
            : configured ? "Retention setup needs verification. Reconnect and load root to retry or disable."
            : "Load root once, then enable the legacy TCP 5555 path. Pairing alone does not keep ADB running after reboot.");
        setText(retainButton, retained ? "Verify retention" : configured ? "Retry verification" : "Enable retention");
        enabled(retainButton, !busy && model.rootReady());
        disableRetentionButton.setVisibility(configured ? View.VISIBLE : View.GONE);
        enabled(disableRetentionButton, !busy && model.rootReady());
        enabled(pairButton, !busy);
        enabled(manualPairButton, !busy);
        connectPort.setEnabled(!busy);
        pairPort.setEnabled(!busy);
        pairCode.setEnabled(!busy);
        boolean kernelCompatible = kernel.matches("^6\\.6\\..*-android15-.*");
        enabled(kernelButton, !busy && model.rootReady() && kernelCompatible && !model.kernelLoaded);
        setText(kernelButton, model.kernelLoaded ? "Module verified" : "Load KernelSU");
        setText(kernelState, model.kernelLoaded ? "Module loaded" : !model.rootReady() ? "Root required" : kernelCompatible ? "Ready to load" : "Unsupported kernel");
        setText(kernelDetail, model.kernelLoaded ? "KernelSU is verified for this session."
            : !model.rootReady() ? "Load root before loading the KernelSU module."
            : !kernelCompatible ? "This module requires an android15-6.6 kernel."
            : "Load the bundled module for this session. Nothing is installed to boot.");
        boolean rootLoading = model.status.optBoolean("busy") && "starting".equals(model.status.optString("state"));
        if (rootLoading && !rootWasLoading) {
            expand(logPanel, logButton, true, "Session log");
            if (preference("follow_logs", true)) console.resume();
        }
        rootWasLoading = rootLoading;
        console.update(model.log);
        setText(selinuxStatus, "Current mode: " + model.selinux);
        boolean knownMode = "Enforcing".equals(model.selinux) || "Permissive".equals(model.selinux);
        enabled(enforcingButton, model.rootReady() && !busy && knownMode && !"Enforcing".equals(model.selinux));
        enabled(permissiveButton, model.rootReady() && !busy && knownMode && !"Permissive".equals(model.selinux));
        enforcingButton.setSelected("Enforcing".equals(model.selinux));
        permissiveButton.setSelected("Permissive".equals(model.selinux));
        if (Build.VERSION.SDK_INT >= 30) {
            enforcingButton.setStateDescription(enforcingButton.isSelected() ? "Current mode" : "Not active");
            permissiveButton.setStateDescription(permissiveButton.isSelected() ? "Current mode" : "Not active");
        }
        updateTerminal();
    }

    private void permissions(int action) {
        if (model.busy()) return;
        ArrayList<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission(LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) missing.add(LOCAL_NETWORK);
        if (action == 1 && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        pendingAction = action;
        if (missing.isEmpty()) runAction();
        else requestPermissions(missing.toArray(new String[0]), 41);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != 41) return;
        if (results.length == 0) { pendingAction = 0; return; }
        for (int result : results) if (result != PackageManager.PERMISSION_GRANTED) {
            pendingAction = 0;
            confirm("Permission needed",
                "Allow local network access for Wireless ADB. Notification access is also needed for pairing while Settings is open. You can use manual pairing without notifications.",
                "App settings", () -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + getPackageName()))));
            return;
        }
        runAction();
    }

    private void runAction() {
        int action = pendingAction;
        pendingAction = 0;
        if (model.busy()) return;
        if (action == 1) {
            NotificationManager notifications = getSystemService(NotificationManager.class);
            NotificationChannel channel = notifications.getNotificationChannel("minimal-pairing");
            if (!notifications.areNotificationsEnabled() || channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE) {
                confirm("Enable pairing notifications",
                    "Enable the Wireless ADB pairing channel, or use manual pairing in split screen.",
                    "Notifications", () -> startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
                return;
            }
            try {
                startForegroundService(new Intent(this, PairingService.class));
                openDeveloperSettings();
            } catch (RuntimeException error) { problem("Could not start pairing", error.getMessage()); }
        } else if (action == 2) {
            Integer port = port(connectPort, true);
            if (port != null) model.connect(port);
        } else if (action == 3) {
            Integer port = port(pairPort, false);
            if (port == null) return;
            String code = pairCode.getText().toString().trim();
            if (!code.matches("[0-9]{6}")) {
                pairCode.requestFocus();
                pairCode.setError("Enter the six-digit pairing code");
                return;
            }
            if (model.pair(port, code, null)) pairCode.setText("");
        }
    }

    private Integer port(EditText field, boolean optional) {
        String value = field.getText().toString().trim();
        if (optional && value.isEmpty()) return 0;
        try { int parsed = Integer.parseInt(value); if (parsed > 0 && parsed <= 65535) return parsed; }
        catch (NumberFormatException ignored) { }
        field.requestFocus();
        field.setError("Enter a port from 1 to 65535");
        return null;
    }

    private void openDeveloperSettings() {
        try { startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
        catch (android.content.ActivityNotFoundException error) { problem("Developer options unavailable", "Enable Developer options in your device's Settings, then turn on Wireless debugging."); }
    }

    private void confirm(String title, String message, String action, Runnable accepted) {
        Modal modal = new Modal(title, message, R.drawable.ic_root);
        add(modal.content, button(action, true, () -> { modal.dialog.dismiss(); accepted.run(); }), 20);
        add(modal.content, button("Cancel", false, modal.dialog::dismiss), 8);
        modal.show();
    }

    private void problem(String title, String message) {
        Modal modal = new Modal(title, message == null ? "Please try again." : message, R.drawable.ic_notification);
        add(modal.content, button("Close", true, modal.dialog::dismiss), 20);
        modal.show();
    }

    private final class Modal {
        final Dialog dialog = new Dialog(MainActivity.this);
        final LinearLayout content = column();

        Modal(String title, String message, int resource) {
            dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            content.setPadding(dp(24), dp(24), dp(24), dp(20));
            content.setAccessibilityPaneTitle(title);
            ImageView symbol = icon(resource, R.color.accent);
            symbol.setPadding(dp(10), dp(10), dp(10), dp(10));
            symbol.setBackground(shape(R.color.soft, 16));
            content.addView(symbol, new LinearLayout.LayoutParams(dp(44), dp(44)));
            TextView heading = text(title, 22, R.color.ink, true);
            heading.setAccessibilityHeading(true);
            add(content, heading, 16);
            add(content, text(message, 14, R.color.muted, false), 8);
            ScrollView scroll = new ScrollView(MainActivity.this) {
                @Override protected void onMeasure(int width, int height) {
                    int maximum = dp((int) (getResources().getConfiguration().screenHeightDp * 0.8f));
                    super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(maximum, View.MeasureSpec.AT_MOST));
                }
            };
            scroll.setClipToOutline(true);
            scroll.setBackground(shape(R.color.surface, 28));
            scroll.addView(content);
            dialog.setContentView(scroll);
            dialog.setOnDismissListener(ignored -> { if (activeDialog == dialog) activeDialog = null; });
        }

        void show() {
            if (isFinishing() || isDestroyed()) return;
            if (activeDialog != null) activeDialog.dismiss();
            activeDialog = dialog;
            android.view.Window window = dialog.getWindow();
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
            window.setWindowAnimations(0);
            dialog.show();
            window.setLayout(Math.min(dp(400), dp(getResources().getConfiguration().screenWidthDp - 40)), -2);
            if (ValueAnimator.areAnimatorsEnabled() && !preference("reduce_motion", false)) {
                content.setAlpha(0f);
                content.setTranslationY(dp(6));
                content.animate().alpha(1f).translationY(0).setDuration(160).setInterpolator(QUICK_OUT).start();
            }
        }
    }

    private TextView deviceCell(LinearLayout parent, String label, String value) {
        LinearLayout cell = column();
        cell.setMinimumHeight(dp(56));
        cell.setPadding(dp(4), dp(6), dp(8), dp(6));
        TextView caption = text(label, 11, R.color.muted, false);
        caption.setIncludeFontPadding(false);
        TextView detail = text(value == null || value.trim().isEmpty() ? "Unavailable" : value, 13, R.color.ink, true);
        detail.setIncludeFontPadding(false);
        detail.setSingleLine(true);
        detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        cell.addView(caption);
        add(cell, detail, 4);
        cell.setFocusable(true);
        cell.setBackground(new RippleDrawable(ColorStateList.valueOf(color(R.color.soft)), null, shape(R.color.surface, 8)));
        cell.setOnClickListener(view -> copy(label, detail.getText().toString()));
        cell.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setContentDescription(label + ": " + detail.getText() + ". Tap to copy");
            }
        });
        parent.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        return detail;
    }

    private TextView deviceRow(LinearLayout parent, String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        TextView caption = text(label, 13, R.color.muted, false);
        TextView detail = text(value == null || value.trim().isEmpty() ? "Unavailable" : value, 13, R.color.ink, true);
        detail.setTextIsSelectable(false);
        row.setFocusable(true);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(color(R.color.soft)), null, shape(R.color.surface, 8)));
        row.setOnClickListener(view -> copy(label, detail.getText().toString()));
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setContentDescription(label + ": " + detail.getText() + ". Tap to copy");
            }
        });
        detail.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        caption.setPadding(0, 0, dp(12), 0);
        row.addView(caption, new LinearLayout.LayoutParams(0, -2, 0.32f));
        row.addView(detail, new LinearLayout.LayoutParams(0, -2, 0.68f));
        add(parent, row, 0);
        return detail;
    }

    private void updatePower(boolean active) {
        if (activePower != null && activePower == active) return;
        activePower = active;
        Drawable power = new PowerIcon(color(active ? R.color.active_ink : R.color.on_action));
        power.setBounds(0, 0, dp(28), dp(28));
        Drawable spacer = new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT);
        spacer.setBounds(0, 0, dp(28), dp(28));
        rootButton.setCompoundDrawablesRelative(power, null, spacer, null);
        rootButton.setCompoundDrawablePadding(dp(8));
        rootButton.setGravity(Gravity.CENTER);
        rootButton.setTextColor(color(active ? R.color.active_ink : R.color.on_action));
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[] {android.R.attr.state_focused}, outline(R.color.active_surface, R.color.accent, 24));
        background.addState(new int[0], shape(active ? R.color.active_surface : R.color.action, 24));
        rootButton.setBackground(new RippleDrawable(ColorStateList.valueOf(0x266545D4), background, null));
        if (Build.VERSION.SDK_INT >= 30) rootButton.setStateDescription(active ? "Root verified" : "Root not active");
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private int color(int resource) { return getColor(resource); }
    private LinearLayout column() { LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); return layout; }
    private void setText(TextView view, String value) { if (!view.getText().toString().equals(value)) view.setText(value); }
    private void enabled(View view, boolean enabled) { view.setEnabled(enabled); view.setAlpha(enabled ? 1f : 0.45f); }

    private TextView text(String value, int size, int tint, boolean strong) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color(tint));
        view.setFontFeatureSettings("kern");
        view.setTypeface(Typeface.create(strong ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private GradientDrawable shape(int tint, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color(tint));
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private GradientDrawable outline(int fill, int stroke, int radius) {
        GradientDrawable drawable = shape(fill, radius);
        drawable.setStroke(dp(1), color(stroke));
        return drawable;
    }

    private boolean motionAllowed(View view) {
        return view.isLaidOut() && view.isInTouchMode() && ValueAnimator.areAnimatorsEnabled() && !preference("reduce_motion", false);
    }

    private void pressFeedback(View view) {
        view.setTag(Boolean.TRUE);
        if (preference("reduce_motion", false) || !ValueAnimator.areAnimatorsEnabled()) { view.setStateListAnimator(null); return; }
        StateListAnimator feedback = new StateListAnimator();
        AnimatorSet pressed = new AnimatorSet();
        pressed.playTogether(ObjectAnimator.ofFloat(view, View.SCALE_X, 0.985f),
            ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.985f));
        pressed.setDuration(80);
        pressed.setInterpolator(QUICK_OUT);
        AnimatorSet released = new AnimatorSet();
        released.playTogether(ObjectAnimator.ofFloat(view, View.SCALE_X, 1f),
            ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f));
        released.setDuration(120);
        released.setInterpolator(QUICK_OUT);
        feedback.addState(new int[] {android.R.attr.state_pressed, android.R.attr.state_enabled}, pressed);
        feedback.addState(new int[0], released);
        view.setStateListAnimator(feedback);
    }

    private void disclosure(Button button, boolean expanded) {
        Drawable chevron = getDrawable(expanded ? R.drawable.ic_chevron_up : R.drawable.ic_chevron_down).mutate();
        chevron.setTint(color(R.color.muted));
        chevron.setBounds(0, 0, dp(18), dp(18));
        Drawable leading = button.getCompoundDrawablesRelative()[0];
        button.setCompoundDrawablesRelative(leading, null, chevron, null);
    }

    private Button button(String label, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(color(primary ? R.color.on_action : R.color.ink));
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(14), dp(10), dp(14), dp(10));
        pressFeedback(button);
        button.setBackgroundTintList(null);
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[] {android.R.attr.state_focused},
            outline(primary ? R.color.action : R.color.soft, R.color.accent, 24));
        background.addState(new int[0], primary ? shape(R.color.action, 24)
            : outline(R.color.surface, R.color.line, 24));
        int ripple = color(primary ? R.color.on_action : R.color.accent) & 0x00ffffff | 0x26000000;
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), background, null));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void add(LinearLayout parent, View child, int margin) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(margin);
        parent.addView(child, layout);
    }

    private void section(LinearLayout page, String title, String subtitle) {
        View line = new View(this);
        line.setBackgroundColor(color(R.color.line));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, dp(1));
        layout.topMargin = dp(28);
        layout.bottomMargin = dp(24);
        page.addView(line, layout);
        TextView heading = text(title, 20, R.color.ink, true);
        heading.setAccessibilityHeading(true);
        page.addView(heading);
        add(page, text(subtitle, 14, R.color.muted, false), 6);
    }

    private EditText input(LinearLayout parent, String label, String hint, int identifier, int limit, boolean secret) {
        TextView caption = text(label, 13, R.color.ink, true);
        caption.setLabelFor(identifier);
        add(parent, caption, 12);
        EditText field = new EditText(this);
        field.setId(identifier);
        field.setHint(hint);
        field.setTextSize(15);
        field.setTextColor(color(R.color.ink));
        field.setHintTextColor(color(R.color.muted));
        field.setPadding(dp(12), dp(10), dp(12), dp(10));
        StateListDrawable fieldBackground = new StateListDrawable();
        fieldBackground.addState(new int[] {android.R.attr.state_focused}, outline(R.color.surface, R.color.accent, 14));
        fieldBackground.addState(new int[0], outline(R.color.background, R.color.line, 14));
        field.setBackgroundTintList(null);
        field.setBackground(fieldBackground);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER | (secret ? InputType.TYPE_NUMBER_VARIATION_PASSWORD : 0));
        field.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(limit)});
        field.setMinHeight(dp(48));
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        add(parent, field, 4);
        return field;
    }

    private void expand(LinearLayout panel, Button toggle, boolean expanded, String title) {
        boolean changed = (panel.getVisibility() == View.VISIBLE) != expanded;
        panel.animate().cancel();
        panel.setAlpha(1f);
        panel.setVisibility(expanded ? View.VISIBLE : View.GONE);
        toggle.setText(expanded ? "Hide " + title.toLowerCase(java.util.Locale.ROOT) : title);
        disclosure(toggle, expanded);
        if (expanded && changed && motionAllowed(toggle)) {
            panel.setAlpha(0.6f);
            panel.animate().alpha(1f).setDuration(140).setInterpolator(QUICK_OUT).start();
        }
        if (Build.VERSION.SDK_INT >= 30) toggle.setStateDescription(expanded ? "Expanded" : "Collapsed");
    }
}
