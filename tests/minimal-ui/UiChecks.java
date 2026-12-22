package dev.iqoosu.minimal;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.Button;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.json.JSONObject;

public final class UiChecks extends Instrumentation {
    private Activity activity;
    private Object model;
    private int assertions;
    private Throwable failure;
    private boolean uiOnly;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        uiOnly = arguments != null && "true".equals(arguments.getString("uiOnly"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            if (uiOnly) {
                Class<?> modelClass = Class.forName("dev.iqoosu.minimal.AppModel", true, getTargetContext().getClassLoader());
                Method getModel = modelClass.getDeclaredMethod("get", android.content.Context.class);
                getModel.setAccessible(true);
                model = getModel.invoke(null, getTargetContext());
                set(model, "polling", true);
                set(model, "reconnectAttempted", true);
            }
            activity = startActivitySync(new Intent().setClassName(getTargetContext(),
                "dev.iqoosu.minimal.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            setInTouchMode(true);
            runOnMainSync(() -> {
                try { checkScreens(); }
                catch (Throwable error) { failure = error; }
            });
            if (failure != null) throw new AssertionError("UI assertion failed", failure);
            android.os.SystemClock.sleep(250);
            waitForIdleSync();
            runOnMainSync(() -> {
                try { checkSettledMotion(); }
                catch (Throwable error) { failure = error; }
            });
            if (failure != null) throw new AssertionError("Motion assertion failed", failure);
            checkConsoleScrolling();
            checkTerminalLayout();
            checkShellTools();
            checkTerminalSession();
            runOnMainSync(() -> activity.finish());
            result.putString("stream", "PASS: " + assertions + " UI assertions; simulated states only; no root or module executed.\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void checkScreens() throws Exception {
        model = get(activity, "model");
        Object oldStatus = get(model, "status");
        Object oldMessage = get(model, "message");
        Object oldConnected = get(model, "connected");
        Object oldWorking = get(model, "working");
        Object oldFailed = get(model, "failed");
        Object oldKernel = get(model, "kernelLoaded");
        try {
            checkConnectionPorts();
            if (!uiOnly) checkRetention();
            state(false, false, false, false, false, "", "");
            visible("configButton", true);
            visible("rootButton", false);
            visible("rootSlider", false);
            enabled("kernelButton", false);
            text("stateTitle", "Root unavailable");
            view("configButton").performClick();
            page(1);
            View[] tabs = (View[]) get(activity, "tabs");
            float density = activity.getResources().getDisplayMetrics().density;
            for (String name : new String[] {"configButton", "logButton", "manualButton", "pairButton"}) {
                check(view(name).getMinimumHeight() >= Math.round(48 * density), name + " touch target");
                check(view(name).getStateListAnimator() != null, name + " press feedback");
            }
            for (View tab : tabs) check(tab.getMinimumHeight() >= Math.round(48 * density), "tab touch target");
            Object tabBackground = tabs[0].getBackground();
            for (int index = 0; index < 12; index++) tabs[index % tabs.length].performClick();
            check(tabs[0].getBackground() == tabBackground, "navigation reuses state drawable");
            tabs[2].performClick();
            page(2);
            tabs[0].performClick();
            page(0);
            view("logButton").performClick();
            visible("logPanel", true);
            view("logButton").performClick();
            visible("logPanel", false);
            check(((Button) view("logButton")).getCompoundDrawablesRelative()[3] == null, "no bottom disclosure icon");
            check(((Button) view("logButton")).getCompoundDrawablesRelative()[2] != null, "trailing disclosure icon");
            equal(view("logPanel").getAlpha(), 1f, "interrupted panel fade reset");
            tabs[1].performClick();
            view("manualButton").performClick();
            visible("manualPanel", true);
            EditText connection = (EditText) view("connectPort");
            connection.setText("37123");
            tabs[2].performClick();
            tabs[1].performClick();
            equal(connection.getText().toString(), "37123", "port retained between tabs");
            visible("manualPanel", true);
            validatePorts(connection);
            EditText pairing = (EditText) view("pairPort");
            pairing.setText("");
            equal(invoke("port", new Class<?>[] {EditText.class, boolean.class}, pairing, false), null, "pairing port required");
            pairing.setText("37124");
            EditText code = (EditText) view("pairCode");
            code.setText("12345");
            set(activity, "pendingAction", 3);
            invoke("runAction", new Class<?>[0]);
            check(code.getError() != null, "short pairing code rejected");
            check(!code.isSaveEnabled(), "pairing secret not saved");
            code.setText("1234567");
            equal(code.length(), 6, "six digit limit");
            code.setText("");
            state(true, false, false, false, false, "6.6.127-android15-test", "");
            visible("configButton", false);
            visible("rootButton", true);
            enabled("rootButton", false);
            state(true, true, true, false, false, "6.6.127-android15-test", "");
            enabled("rootButton", true);
            visible("rootButton", false);
            visible("rootSlider", true);
            enabled("rootSlider", true);
            checkSlider();
            checkDefenseValues();
            text("stateTitle", "Ready to load");
            enabled("kernelButton", false);
            state(true, true, false, false, false, "5.15-emulator", "");
            text("rootButton", "Check existing root");
            text("stateTitle", "Unsupported kernel");
            enabled("rootButton", true);
            state(true, true, true, true, false, "6.6.127-android15-test", "pending");
            text("stateTitle", "Finishing setup");
            enabled("kernelButton", false);
            state(true, true, true, true, false, "6.6.127-android15-test", "ready");
            text("stateTitle", "Root active");
            enabled("rootButton", false);
            enabled("kernelButton", true);
            equal(view("rootButton").getAlpha(), 1f, "active root stays fully visible");
            Button rootControl = (Button) view("rootButton");
            android.graphics.drawable.Drawable[] icons = rootControl.getCompoundDrawablesRelative();
            equal(icons[0].getBounds().width(), icons[2].getBounds().width(), "root label has symmetric icon spacing");
            equal(rootControl.getGravity(), android.view.Gravity.CENTER, "root label centered");
            equal(get(activity, "activePower"), true, "power state follows verified root");
            visible("rootSlider", false);
            visible("rootButton", true);
            set(model, "kernelLoaded", true);
            changed();
            text("kernelState", "Module loaded");
            enabled("kernelButton", false);
            state(true, true, true, true, false, "6.12.58-android16-test", "ready");
            text("kernelState", "Unsupported kernel");
            enabled("kernelButton", false);
            state(true, true, true, false, true, "6.6.127-android15-test", "");
            text("stateTitle", "Loading root\u2026");
            visible("progress", true);
            visible("rootSlider", false);
            enabled("rootButton", false);
            enabled("connectButton", false);
            enabled("pairButton", false);
            enabled("manualPairButton", false);
            enabled("connectPort", false);
            checkPolish();
            state(true, true, true, false, false, "6.6.127-android15-test", "");
            set(model, "working", true);
            changed();
            text("stateTitle", "Working\u2026");
            enabled("rootButton", false);
            state(true, true, true, false, false, "6.6.127-android15-test", "");
            ((JSONObject) get(model, "status")).put("error", "Test failure");
            changed();
            text("stateTitle", "Needs attention");
            text("stateDetail", "Test failure");
            state(false, false, false, false, false, "", "");
            set(model, "failed", true);
            set(model, "message", "Connection failed");
            changed();
            text("adbStatus", "Connection failed");
            visible("configButton", true);
            Bundle saved = new Bundle();
            invoke("onSaveInstanceState", new Class<?>[] {Bundle.class}, saved);
            equal(saved.getInt("page"), 1, "page stored for recreation");
            check(saved.getBoolean("manual"), "expansion stored for recreation");
            activity.onBackPressed();
            page(0);
            int night = activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            check(night == Configuration.UI_MODE_NIGHT_YES || night == Configuration.UI_MODE_NIGHT_NO, "resolved theme");
        } finally {
            set(model, "status", oldStatus);
            set(model, "message", oldMessage);
            set(model, "connected", oldConnected);
            set(model, "working", oldWorking);
            set(model, "failed", oldFailed);
            set(model, "kernelLoaded", oldKernel);
            changed();
        }
    }

    private void validatePorts(EditText field) throws Exception {
        Class<?>[] signature = {EditText.class, boolean.class};
        for (String value : new String[] {"0", "65536"}) {
            field.setText(value);
            equal(invoke("port", signature, field, true), null, "invalid port " + value);
            check(field.getError() != null, "port error shown");
        }
        field.setText("");
        equal(invoke("port", signature, field, true), 0, "auto detect empty port");
        for (String value : new String[] {"1", "65535"}) {
            field.setText(value);
            equal(invoke("port", signature, field, true), Integer.valueOf(value), "valid boundary " + value);
        }
        field.setText("");
    }

    private void checkPolish() throws Exception {
        Object console = get(activity, "console");
        Method update = console.getClass().getDeclaredMethod("update", String.class);
        update.setAccessible(true);
        update.invoke(console, "12:00  connected\n12:01  warning\n12:02  failed\n$ status\nplain line");
        android.text.Spanned spans = (android.text.Spanned) ((TextView) view("journal")).getText();
        android.text.style.ForegroundColorSpan[] colors = spans.getSpans(0, spans.length(), android.text.style.ForegroundColorSpan.class);
        equal(colors.length, 5, "each log line styled");
        check(colors[0].getForegroundColor() != colors[1].getForegroundColor(), "success and warning colors differ");
        check(colors[1].getForegroundColor() != colors[2].getForegroundColor(), "warning and failure colors differ");
        update.invoke(console, "x".repeat(65000));
        equal(((TextView) view("journal")).length(), 60000, "console memory bounded");
        update.invoke(console, "");
        text("journal", "No session activity yet.");
        check(get(model, "monitor") != get(model, "worker"), "log polling independent of operation worker");
        Object originalSelinux = get(model, "selinux");
        set(model, "selinux", "Enforcing");
        ((JSONObject) get(model, "status")).put("selinux", "Unavailable").put("state", "starting");
        changed();
        text("deviceKernel", "6.6.127-android15-test");
        text("deviceSelinux", "Enforcing");
        set(model, "selinux", originalSelinux);
        visible("logPanel", true);
        equal(get(activity, "activePower"), false, "inactive power state until root verified");
        final boolean[] accepted = {false};
        invoke("confirm", new Class<?>[] {String.class, String.class, String.class, Runnable.class},
            "Test confirmation", "No device operation will run.", "Continue", (Runnable) () -> accepted[0] = true);
        android.app.Dialog dialog = (android.app.Dialog) get(activity, "activeDialog");
        check(dialog.isShowing(), "custom confirmation visible");
        check(!(dialog instanceof android.app.AlertDialog), "confirmation uses custom UI");
        buttonIn(dialog.getWindow().getDecorView(), "Cancel").performClick();
        check(!accepted[0] && !dialog.isShowing(), "cancel never executes action");
        invoke("confirm", new Class<?>[] {String.class, String.class, String.class, Runnable.class},
            "Test confirmation", "No device operation will run.", "Continue", (Runnable) () -> accepted[0] = true);
        dialog = (android.app.Dialog) get(activity, "activeDialog");
        buttonIn(dialog.getWindow().getDecorView(), "Continue").performClick();
        check(accepted[0] && !dialog.isShowing(), "confirm executes supplied test action");
        invoke("problem", new Class<?>[] {String.class, String.class}, "Test error", null);
        dialog = (android.app.Dialog) get(activity, "activeDialog");
        buttonIn(dialog.getWindow().getDecorView(), "Close").performClick();
        check(!dialog.isShowing(), "error dialog dismissed");
        invoke("chooseAppearance", new Class<?>[0]);
        dialog = (android.app.Dialog) get(activity, "activeDialog");
        int selected = 0;
        for (String label : new String[] {"System", "Light", "Dark"}) {
            Button choice = buttonIn(dialog.getWindow().getDecorView(), label);
            check(choice != null, "appearance option " + label);
            if (choice.isSelected()) selected++;
        }
        equal(selected, 1, "exactly one appearance selected");
        dialog.cancel();
        checkFeatures();
    }

    private void checkFeatures() throws Exception {
        Object oldStatus = get(model, "status");
        Object oldConnected = get(model, "connected");
        Object oldSelinux = get(model, "selinux");
        Object oldWorking = get(model, "working");
        Object oldLog = get(model, "log");
        int oldPage = (Integer) get(activity, "selectedPage");
        android.content.SharedPreferences preferences = activity.getSharedPreferences("interface", 0);
        java.util.Map<String, ?> previous = preferences.getAll();
        try {
            View[] tabs = (View[]) get(activity, "tabs");
            equal(tabs.length, 4, "four navigation destinations");
            tabs[3].performClick();
            page(3);
            View[] screens = (View[]) get(activity, "screens");
            check(screens[3] instanceof android.widget.LinearLayout, "terminal fills a dedicated screen instead of an outer scroll card");
            equal(view("navigation").getVisibility(), View.GONE, "fullscreen terminal hides floating navigation");
            android.widget.LinearLayout.LayoutParams outputLayout = (android.widget.LinearLayout.LayoutParams) view("terminalConsole").getLayoutParams();
            check(outputLayout.height == 0 && outputLayout.weight == 1f, "terminal output fills remaining height above pinned controls");
            android.widget.LinearLayout editor = (android.widget.LinearLayout) view("terminalInput").getParent();
            check(!editor.isBaselineAligned(), "terminal editor does not offset controls by text baselines");
            check(editor.getPaddingTop() <= Math.round(4 * activity.getResources().getDisplayMetrics().density), "compact editor padding");
            android.widget.LinearLayout kernelCell = (android.widget.LinearLayout) view("deviceKernel").getParent();
            android.widget.LinearLayout deviceRow = (android.widget.LinearLayout) kernelCell.getParent();
            equal(deviceRow.getChildCount(), 2, "home system information uses two columns");
            check(view("deviceSelinux").getParent() == deviceRow.getChildAt(1), "SELinux sits alongside kernel");
            check(((TextView) view("deviceKernel")).getMaxLines() == 1, "long device values do not enlarge home card");
            check(kernelCell.isClickable() && kernelCell.getMinimumHeight() >= Math.round(48 * activity.getResources().getDisplayMetrics().density), "compact device cells retain accessible copy targets");
            invoke("showDeviceDetails", new Class<?>[0]);
            android.app.Dialog deviceDetails = (android.app.Dialog) get(activity, "activeDialog");
            check(deviceDetails.isShowing(), "full device details available in custom modal");
            check(buttonIn(deviceDetails.getWindow().getDecorView(), "Copy device details") != null, "full details can be copied");
            buttonIn(deviceDetails.getWindow().getDecorView(), "Close").performClick();
            invoke("showTerminalOptions", new Class<?>[0]);
            android.app.Dialog terminalOptions = (android.app.Dialog) get(activity, "activeDialog");
            check(terminalOptions.isShowing(), "terminal options use a custom dialog");
            check(buttonIn(terminalOptions.getWindow().getDecorView(), "Copy output") != null, "copy accessible through terminal options");
            buttonIn(terminalOptions.getWindow().getDecorView(), "Close").performClick();
            state(false, false, false, false, false, "test-kernel", "");
            EditText input = (EditText) view("terminalInput");
            input.setText("id");
            enabled("terminalRun", false);
            enabled("terminalStop", false);
            state(true, true, true, true, false, "test-kernel", "ready");
            enabled("terminalRun", true);
            input.setText("");
            enabled("terminalRun", false);
            TextView[] indicators = (TextView[]) get(activity, "connectionIndicators");
            equal(indicators.length, 4, "connection state on every page");
            check(indicators[3].getText().toString().contains("Root"), "root connection indicator");
            indicators[3].performClick();
            page(1);
            equal(view("navigation").getVisibility(), View.VISIBLE, "leaving fullscreen restores navigation");
            set(model, "selinux", "Unknown");
            changed();
            enabled("enforcingButton", false);
            enabled("permissiveButton", false);
            set(model, "selinux", "Enforcing");
            changed();
            enabled("enforcingButton", false);
            enabled("permissiveButton", true);
            view("permissiveButton").performClick();
            android.app.Dialog dialog = (android.app.Dialog) get(activity, "activeDialog");
            check(dialog.isShowing(), "SELinux requires confirmation");
            buttonIn(dialog.getWindow().getDecorView(), "Cancel").performClick();
            equal(get(model, "selinux"), "Enforcing", "cancel preserves verified mode");
            set(model, "working", true);
            changed();
            enabled("permissiveButton", false);
            text("stateTitle", "Working\u2026");
            set(model, "working", false);
            set(model, "log", "token=private-value\naddress 192.168.2.4:5555\nready");
            String exported = (String) invoke("exportText", new Class<?>[0]);
            check(!exported.contains("private-value") && !exported.contains("192.168.2.4"), "exports redact credentials and addresses");
            check(exported.contains("Model:") && exported.contains("ready"), "exports contain diagnostics");
            String details = (String) invoke("deviceDetails", new Class<?>[0]);
            check(details.contains("Android:") && details.contains("Kernel:") && details.contains("SELinux:"), "device summary");
            invoke("exportLogs", new Class<?>[0]);
            dialog = (android.app.Dialog) get(activity, "activeDialog");
            buttonIn(dialog.getWindow().getDecorView(), "Cancel").performClick();
            invoke("showSettings", new Class<?>[0]);
            dialog = (android.app.Dialog) get(activity, "activeDialog");
            check(buttonIn(dialog.getWindow().getDecorView(), "Appearance") != null, "appearance in settings");
            for (String label : new String[] {"Reduce motion", "Follow live output", "Larger terminal text"}) {
                android.widget.Switch toggle = switchIn(dialog.getWindow().getDecorView(), label);
                check(toggle != null, "setting: " + label);
                boolean original = toggle.isChecked();
                toggle.setChecked(!original);
                toggle.setChecked(original);
                equal(toggle.isChecked(), original, "setting can be restored: " + label);
            }
            check(view("terminalInput").getStateListAnimator() == null, "editor never gets press scaling");
            buttonIn(dialog.getWindow().getDecorView(), "Done").performClick();
        } finally {
            android.content.SharedPreferences.Editor editor = preferences.edit();
            for (String key : new String[] {"reduce_motion", "follow_logs", "large_terminal"}) {
                if (previous.containsKey(key)) editor.putBoolean(key, (Boolean) previous.get(key));
                else editor.remove(key);
            }
            editor.commit();
            set(model, "status", oldStatus);
            set(model, "connected", oldConnected);
            set(model, "working", oldWorking);
            set(model, "selinux", oldSelinux);
            set(model, "log", oldLog);
            invoke("showPage", new Class<?>[] {int.class}, oldPage);
            changed();
        }
    }

    private android.widget.Switch switchIn(View view, String label) {
        if (view instanceof android.widget.Switch && String.valueOf(view.getContentDescription()).startsWith(label))
            return (android.widget.Switch) view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                android.widget.Switch found = switchIn(group.getChildAt(index), label);
                if (found != null) return found;
            }
        }
        return null;
    }

    private Method appMethod(String owner, String name, Class<?>... parameters) throws Exception {
        Method method = Class.forName("dev.iqoosu.minimal." + owner, true, activity.getClassLoader()).getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private void checkShellTools() throws Exception {
        Method quote = appMethod("ShellTools", "quote", String.class);
        equal(quote.invoke(null, "it's $HOME"), "'it'\\''s $HOME'", "shell apostrophes and expansions quoted");
        Method redact = appMethod("ShellTools", "redact", String.class);
        String masked = (String) redact.invoke(null, "password=hunter2\ntoken=abc\npairing code=123456\nserial=DEVICE123\nAuthorization: Bearer foo\n192.168.1.2:5555 fe80::abcd aa:bb:cc:dd:ee:ff\nready");
        for (String secret : new String[] {"hunter2", "abc", "123456", "DEVICE123", "foo", "192.168.1.2", "fe80::", "aa:bb:cc"})
            check(!masked.contains(secret), "redaction: " + secret);
        check(masked.contains("ready"), "redaction preserves ordinary output");
        Class<?> commandType = Class.forName("dev.iqoosu.minimal.ShellTools$RootCommand", true, activity.getClassLoader());
        Method change = appMethod("ShellTools", "setSelinux", commandType, boolean.class);
        for (int scenario = 0; scenario < 4; scenario++) {
            final int test = scenario;
            Object command = java.lang.reflect.Proxy.newProxyInstance(activity.getClassLoader(), new Class<?>[] {commandType}, (proxy, method, arguments) -> {
                String script = (String) arguments[0];
                java.util.regex.Matcher marker = java.util.regex.Pattern.compile("IQ_SELINUX_[a-f0-9]+").matcher(script);
                if (!marker.find()) throw new AssertionError("verification marker missing");
                if (test == 3) return new JSONObject().put("error", "denied").toString();
                return new JSONObject().put("output", marker.group() + "=" + (test == 1 ? "1" : "0")
                    + ":" + (test == 2 ? "Permissive" : "Enforcing") + "\n").toString();
            });
            try {
                Object result = change.invoke(null, command, true);
                check(test == 0, "unverified SELinux operation must fail");
                equal(result, "Enforcing", "verified SELinux mode returned");
            } catch (java.lang.reflect.InvocationTargetException error) {
                check(test != 0 && error.getCause() instanceof java.io.IOException, "SELinux denial or mismatched readback rejected");
            }
        }
        Method exitCode = appMethod("TerminalSession", "exitCode", String.class, String.class);
        equal(exitCode.invoke(null, "hello\nTOKEN=7\n", "TOKEN"), 7, "terminal actual exit marker");
        equal(exitCode.invoke(null, "hello\nTOKEN=1", "TOKEN"), null, "split exit marker waits for newline");
        equal(exitCode.invoke(null, "hello\nTOKEN=130\r\n", "TOKEN"), 130, "CRLF completion marker supported");
        equal(exitCode.invoke(null, "TOKEN=99999999999999999999\n", "TOKEN"), null, "oversized exit marker rejected");
        equal(exitCode.invoke(null, "hello\nOTHER=0\n", "TOKEN"), null, "wrong exit marker rejected");
        String script = (String) appMethod("TerminalSession", "script", String.class, String.class, String.class)
            .invoke(null, "printf 'hello'; exit 7", "/data/local/tmp/test", "TOKEN");
        check(script.contains("timeout -k 2 120") && script.contains("setsid") && script.contains("id -u"), "terminal timeout, group, and root guard");
        equal(((String) appMethod("TerminalSession", "tail", String.class).invoke(null, "x".repeat(60000))).length(), 48000, "terminal memory bounded");
    }

    private void checkTerminalSession() throws Exception {
        Class<?> terminalType = Class.forName("dev.iqoosu.minimal.TerminalSession", true, activity.getClassLoader());
        Class<?> backendType = Class.forName("dev.iqoosu.minimal.TerminalSession$Backend", true, activity.getClassLoader());
        java.util.concurrent.atomic.AtomicInteger scenario = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicReference<Process> process = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<String> token = new java.util.concurrent.atomic.AtomicReference<>();
        Object backend = java.lang.reflect.Proxy.newProxyInstance(activity.getClassLoader(), new Class<?>[] {backendType}, (proxy, method, arguments) -> {
            String script = (String) arguments[0];
            if (method.getName().equals("start")) {
                if (scenario.get() == 2) throw new java.io.IOException("simulated launch failure");
                java.util.regex.Matcher marker = java.util.regex.Pattern.compile("IQ_TERM_[a-f0-9]+").matcher(script);
                if (!marker.find()) throw new AssertionError("terminal marker missing");
                token.set(marker.group());
                String command = scenario.get() == 0 ? "printf first; sleep 1; printf '\\nlast\\n" + token.get() + "=7\\n'" : "exec sleep 20";
                process.set(new ProcessBuilder("/system/bin/sh", "-c", command).redirectErrorStream(true).start());
                return process.get();
            }
            if (script.contains("kill -KILL")) {
                process.get().destroyForcibly();
                return token.get() + "=stopped";
            }
            return "";
        });
        java.lang.reflect.Constructor<?> constructor = terminalType.getDeclaredConstructor(backendType, Runnable.class);
        constructor.setAccessible(true);
        Object terminal = constructor.newInstance(backend, (Runnable) () -> {});
        Method start = appMethod("TerminalSession", "start", String.class);
        Method stop = appMethod("TerminalSession", "stop");
        Method output = appMethod("TerminalSession", "output");
        try {
            runOnMainSync(() -> {
                try {
                    equal(start.invoke(terminal, " "), false, "empty command rejected");
                    equal(start.invoke(terminal, "x".repeat(8193)), false, "oversize command rejected");
                    equal(start.invoke(terminal, "test streaming"), true, "terminal starts explicitly");
                    equal(start.invoke(terminal, "second"), false, "concurrent command rejected");
                } catch (Exception error) { failure = error; }
            });
            if (failure != null) throw new AssertionError(failure);
            long deadline = android.os.SystemClock.elapsedRealtime() + 8000;
            boolean streamed = false;
            while ((Boolean) get(terminal, "running") && android.os.SystemClock.elapsedRealtime() < deadline) {
                String value = (String) output.invoke(terminal);
                if (value.contains("first") && !value.contains("last")) streamed = true;
                android.os.SystemClock.sleep(25);
            }
            check(streamed, "output streams before newline and completion");
            equal(get(terminal, "state"), "Exit 7", "actual command exit presented");
            check(!((String) output.invoke(terminal)).contains("IQ_TERM_"), "private completion marker hidden");
            scenario.set(1);
            start.invoke(terminal, "test stop");
            android.os.SystemClock.sleep(250);
            stop.invoke(terminal);
            awaitTerminal(terminal);
            equal(get(terminal, "state"), "Stopped", "cancellation acknowledged");
            scenario.set(2);
            start.invoke(terminal, "test failure");
            awaitTerminal(terminal);
            check(((String) get(terminal, "state")).startsWith("Failed:"), "launch failure presented");
            equal(((java.util.List<?>) appMethod("TerminalSession", "history").invoke(terminal)).size(), 3, "history records submitted commands");
            appMethod("TerminalSession", "clear").invoke(terminal);
            equal(output.invoke(terminal), "", "clear removes output");
            equal(((java.util.List<?>) appMethod("TerminalSession", "history").invoke(terminal)).size(), 0, "clear removes history");
        } finally {
            if (process.get() != null && process.get().isAlive()) process.get().destroyForcibly();
            ((java.util.concurrent.ExecutorService) get(terminal, "worker")).shutdownNow();
            ((java.util.concurrent.ExecutorService) get(terminal, "controls")).shutdownNow();
        }
    }

    private void awaitTerminal(Object terminal) throws Exception {
        long deadline = android.os.SystemClock.elapsedRealtime() + 8000;
        while ((Boolean) get(terminal, "running") && android.os.SystemClock.elapsedRealtime() < deadline) android.os.SystemClock.sleep(25);
        check(!(Boolean) get(terminal, "running"), "terminal finishes within deadline");
    }

    private Button buttonIn(View parent, String label) {
        if (parent instanceof Button && label.contentEquals(((Button) parent).getText())) return (Button) parent;
        if (parent instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) parent;
            for (int index = 0; index < group.getChildCount(); index++) {
                Button match = buttonIn(group.getChildAt(index), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void checkSlider() throws Exception {
        Class<?> sliderClass = Class.forName("dev.iqoosu.minimal.RootSlider", true, activity.getClassLoader());
        java.lang.reflect.Constructor<?> constructor = sliderClass.getDeclaredConstructor(android.content.Context.class, Runnable.class);
        constructor.setAccessible(true);
        int[] activations = {0};
        View slider = (View) constructor.newInstance(activity, (Runnable) () -> activations[0]++);
        float density = activity.getResources().getDisplayMetrics().density;
        slider.layout(0, 0, Math.round(300 * density), Math.round(64 * density));
        float start = 32 * density;
        float end = 280 * density;
        float center = 32 * density;
        touch(slider, android.view.MotionEvent.ACTION_DOWN, start, center);
        touch(slider, android.view.MotionEvent.ACTION_UP, start, center);
        equal(activations[0], 0, "tap does not activate slider");
        touch(slider, android.view.MotionEvent.ACTION_DOWN, start, center);
        touch(slider, android.view.MotionEvent.ACTION_MOVE, 120 * density, center);
        touch(slider, android.view.MotionEvent.ACTION_UP, 120 * density, center);
        equal(activations[0], 0, "partial slide does not activate");
        touch(slider, android.view.MotionEvent.ACTION_DOWN, start, center);
        touch(slider, android.view.MotionEvent.ACTION_MOVE, end, center);
        touch(slider, android.view.MotionEvent.ACTION_CANCEL, end, center);
        equal(activations[0], 0, "cancelled slide does not activate");
        touch(slider, android.view.MotionEvent.ACTION_DOWN, start, center);
        touch(slider, android.view.MotionEvent.ACTION_MOVE, end, center);
        touch(slider, android.view.MotionEvent.ACTION_UP, end, center);
        equal(activations[0], 1, "completed slide activates once");
        equal(get(slider, "position"), 0f, "completed slider resets");
        touch(slider, android.view.MotionEvent.ACTION_UP, end, center);
        equal(activations[0], 1, "duplicate release cannot activate");
        slider.setEnabled(false);
        slider.performClick();
        equal(activations[0], 1, "disabled slider blocks activation");
        slider.setEnabled(true);
        slider.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null);
        equal(activations[0], 2, "accessible activation supported");
        slider.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        slider.layout(0, 0, Math.round(300 * density), Math.round(64 * density));
        touch(slider, android.view.MotionEvent.ACTION_DOWN, slider.getWidth() - start, center);
        touch(slider, android.view.MotionEvent.ACTION_MOVE, slider.getWidth() - end, center);
        touch(slider, android.view.MotionEvent.ACTION_UP, slider.getWidth() - end, center);
        equal(activations[0], 3, "RTL swipe follows reading direction");
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(slider.getWidth(), slider.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
        slider.draw(new android.graphics.Canvas(bitmap));
        check(bitmap.getPixel(slider.getWidth() / 2, slider.getHeight() / 2) != 0, "slider renders");
        bitmap.recycle();
        for (int mode : new int[] {Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES}) {
            Configuration configuration = new Configuration(activity.getResources().getConfiguration());
            configuration.uiMode = (configuration.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | mode;
            configuration.fontScale = 2f;
            android.content.Context themed = activity.createConfigurationContext(configuration);
            View themedSlider = (View) constructor.newInstance(themed, (Runnable) () -> {});
            themedSlider.measure(View.MeasureSpec.makeMeasureSpec(Math.round(280 * density), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            check(themedSlider.getMeasuredHeight() >= Math.round(64 * density), "large text slider height in theme " + mode);
            check(themedSlider.getContentDescription().toString().contains("confirmation"), "accessible slider label in theme " + mode);
            equal(get(themedSlider, "trackColor"), themed.getColor(themed.getResources().getIdentifier("active_surface", "color", activity.getPackageName())), "slider uses themed surface");
        }
        view("rootSlider").performClick();
        android.app.Dialog dialog = (android.app.Dialog) get(activity, "activeDialog");
        check(dialog.isShowing(), "real slider opens warning before root operation");
        buttonIn(dialog.getWindow().getDecorView(), "Cancel").performClick();
        check(!(boolean) get(model, "working"), "cancelled slider warning starts no operation");
    }

    private void touch(View view, int action, float horizontal, float vertical) {
        long now = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent event = android.view.MotionEvent.obtain(now, now, action, horizontal, vertical, 0);
        view.onTouchEvent(event);
        event.recycle();
    }

    private void checkDefenseValues() throws Exception {
        Class<?> securityClass = Class.forName("dev.iqoosu.minimal.KernelSecurity", true, activity.getClassLoader());
        Method describe = securityClass.getDeclaredMethod("describe", String.class, String.class);
        describe.setAccessible(true);
        for (String name : new String[] {"kptr_restrict", "dmesg_restrict", "modules_disabled"}) {
            for (String value : new String[] {"", "Permission denied", "-1", "unknown", "7"})
                equal(describe.invoke(null, name, value), "Unknown", "unreadable defense never means disabled");
        }
        equal(describe.invoke(null, "kptr_restrict", "2"), "2 \u00b7 Addresses hidden", "restricted pointers");
        equal(describe.invoke(null, "modules_disabled", "0"), "0 \u00b7 Not blocked by this flag", "module flag not a load guarantee");
        equal(describe.invoke(null, "modules_disabled", "1"), "1 \u00b7 Module changes blocked", "module changes blocked");
        Method fromResponse = securityClass.getDeclaredMethod("fromResponse", String.class);
        fromResponse.setAccessible(true);
        String sample = "kptr_restrict=0\ndmesg_restrict=1\nmodules_disabled=0\nselinux=1\n";
        Object parsed = fromResponse.invoke(null, new JSONObject().put("output", sample).toString());
        equal(get(parsed, "pointers"), "0 \u00b7 No sysctl restriction", "root pointer reading");
        equal(get(parsed, "kernelLogs"), "1 \u00b7 Privileged access only", "root log reading");
        equal(get(parsed, "modules"), "0 \u00b7 Not blocked by this flag", "root module reading");
        equal(get(parsed, "selinux"), "Enforcing", "root SELinux reading");
        for (String response : new String[] {"invalid json", "{}",
            new JSONObject().put("error", "denied").put("output", sample).toString(),
            new JSONObject().put("output", "kptr_restrict=Permission denied\nselinux=7").toString()}) {
            Object unavailable = fromResponse.invoke(null, response);
            for (String field : new String[] {"pointers", "kernelLogs", "modules", "selinux"})
                equal(get(unavailable, field), "Unknown", "failed root read stays unknown");
        }
        Object partial = fromResponse.invoke(null, new JSONObject().put("output",
            "kptr_restrict=2\r\nkptr_restrict=0\r\ndmesg_restrict=\r\nmodules_disabled=1\r\nselinux=0\r\n").toString());
        equal(get(partial, "pointers"), "Unknown", "duplicate readings rejected");
        equal(get(partial, "kernelLogs"), "Unknown", "missing reading stays unknown");
        equal(get(partial, "modules"), "1 \u00b7 Module changes blocked", "independent partial reading");
        equal(get(partial, "selinux"), "Permissive", "permissive reading");
        Method fallback = securityClass.getDeclaredMethod("withFallback", securityClass);
        fallback.setAccessible(true);
        Object merged = fallback.invoke(partial, parsed);
        equal(get(merged, "pointers"), get(parsed, "pointers"), "unavailable field uses readable fallback");
        equal(get(merged, "modules"), get(partial, "modules"), "root value takes priority");
        equal(get(merged, "selinux"), "Permissive", "root SELinux takes priority");
        Object original = get(model, "defenses");
        java.lang.reflect.Constructor<?> constructor = securityClass.getDeclaredConstructor(String.class, String.class, String.class);
        constructor.setAccessible(true);
        set(model, "defenses", constructor.newInstance("2 \u00b7 Addresses hidden", "Unknown", "1 \u00b7 Module changes blocked"));
        changed();
        text("defensePointers", "2 \u00b7 Addresses hidden");
        text("defenseLogs", "Unknown");
        text("defenseModules", "1 \u00b7 Module changes blocked");
        set(model, "defenses", original);
        changed();
    }

    private void checkTerminalLayout() throws Exception {
        for (boolean keyboard : new boolean[] {false, true, false}) {
            runOnMainSync(() -> {
                try {
                    invoke("showPage", new Class<?>[] {int.class}, 3);
                    EditText input = (EditText) view("terminalInput");
                    input.setText(keyboard ? "first line\nsecond line\nthird line\nfourth line" : "");
                    input.requestFocus();
                    Object console = get(activity, "terminalConsole");
                    Method update = console.getClass().getDeclaredMethod("update", String.class);
                    update.setAccessible(true);
                    update.invoke(console, "live output\n".repeat(150));
                    Method resume = console.getClass().getDeclaredMethod("resume");
                    resume.setAccessible(true);
                    resume.invoke(console);
                    android.view.inputmethod.InputMethodManager manager = (android.view.inputmethod.InputMethodManager)
                        activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                    if (keyboard) manager.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                    else manager.hideSoftInputFromWindow(input.getWindowToken(), 0);
                } catch (Throwable error) { failure = error; }
            });
            android.os.SystemClock.sleep(900);
            waitForIdleSync();
            runOnMainSync(() -> {
                try {
                    View input = view("terminalInput");
                    check(input.hasFocus(), "live output following preserves command input focus");
                    android.widget.LinearLayout editor = (android.widget.LinearLayout) input.getParent();
                    View console = view("terminalConsole");
                    check(console.getHeight() > 0, "terminal output remains visible with keyboard=" + keyboard);
                    check(console.getBottom() <= editor.getTop(), "output does not overlap editor");
                    View previous = null;
                    for (int index = 0; index < editor.getChildCount(); index++) {
                        View child = editor.getChildAt(index);
                        if (child.getVisibility() == View.GONE) continue;
                        check(child.getTop() >= editor.getPaddingTop(), "editor control within top edge");
                        check(child.getBottom() <= editor.getHeight() - editor.getPaddingBottom(), "editor control within bottom edge");
                        check(child.getWidth() > 0 && child.getLeft() >= editor.getPaddingLeft()
                            && child.getRight() <= editor.getWidth() - editor.getPaddingRight(), "editor control within horizontal edges");
                        if (previous != null) check(previous.getRight() <= child.getLeft(), "editor controls do not overlap");
                        previous = child;
                    }
                    equal(view("navigation").getVisibility(), View.GONE, "no floating navigation over terminal");
                    android.view.WindowInsets insets = input.getRootWindowInsets();
                    if (android.os.Build.VERSION.SDK_INT >= 30) {
                        equal(insets.isVisible(android.view.WindowInsets.Type.ime()), keyboard, "requested keyboard state reached");
                        int[] position = new int[2];
                        editor.getLocationOnScreen(position);
                        int bottom = insets.getInsets(android.view.WindowInsets.Type.ime() | android.view.WindowInsets.Type.systemBars()).bottom;
                        check(position[1] + editor.getHeight() <= activity.getWindow().getDecorView().getHeight() - bottom,
                            "editor remains above keyboard and system navigation");
                    }
                } catch (Throwable error) { failure = error; }
            });
            if (failure != null) throw new AssertionError("Terminal layout assertion failed", failure);
        }
    }

    private void checkConsoleScrolling() throws Exception {
        StringBuilder lines = new StringBuilder();
        for (int index = 0; index < 100; index++) lines.append("12:00  live line ").append(index).append('\n');
        runOnMainSync(() -> {
            try {
                invoke("expand", new Class<?>[] {android.widget.LinearLayout.class, Button.class, boolean.class, String.class},
                    view("logPanel"), view("logButton"), true, "Session log");
                Object console = get(activity, "console");
                Method update = console.getClass().getDeclaredMethod("update", String.class);
                update.setAccessible(true);
                update.invoke(console, lines.toString());
                view("followButton").performClick();
            } catch (Throwable error) { failure = error; }
        });
        waitForIdleSync();
        android.os.SystemClock.sleep(250);
        runOnMainSync(() -> {
            try {
                android.widget.ScrollView console = (android.widget.ScrollView) get(activity, "console");
                check(console.getScrollY() > 0, "live console scrolls");
                check(!console.canScrollVertically(1), "live console follows latest line");
                Method follow = console.getClass().getDeclaredMethod("setFollowing", boolean.class);
                follow.setAccessible(true);
                follow.invoke(console, false);
                console.scrollTo(0, 0);
                Method update = console.getClass().getDeclaredMethod("update", String.class);
                update.setAccessible(true);
                update.invoke(console, lines + "new line\n");
                text("followButton", "Resume live");
            } catch (Throwable error) { failure = error; }
        });
        waitForIdleSync();
        runOnMainSync(() -> {
            try {
                equal(view("console").getScrollY(), 0, "paused console does not jump on new logs");
                view("followButton").performClick();
                text("followButton", "Following live");
            } catch (Throwable error) { failure = error; }
        });
        if (failure != null) throw new AssertionError("Console assertion failed", failure);
    }

    private void checkConnectionPorts() throws Exception {
        Class<?> localAdb = Class.forName("dev.iqoosu.minimal.LocalAdb", true, activity.getClassLoader());
        Method candidates = localAdb.getDeclaredMethod("connectionPorts", int.class, int.class);
        candidates.setAccessible(true);
        int[][] cases = {{0, 0}, {0, 37123}, {0, 5555}, {0, -1}, {0, 65536}, {37124, 37123}};
        int[][] expected = {{5555}, {5555, 37123}, {5555}, {5555}, {5555}, {37124}};
        for (int index = 0; index < cases.length; index++) {
            int[] actual = (int[]) candidates.invoke(null, cases[index][0], cases[index][1]);
            check(java.util.Arrays.equals(actual, expected[index]), "reconnect candidate order " + index);
        }
    }

    private void checkRetention() throws Exception {
        android.content.SharedPreferences preferences = activity.getSharedPreferences("minimal-adb", 0);
        String[] keys = {"legacy_ready", "legacy_configured"};
        java.util.Map<String, ?> original = preferences.getAll();
        Class<?> jobs = Class.forName("dev.iqoosu.minimal.AdbReconnectJob", true, activity.getClassLoader());
        Method schedule = jobs.getDeclaredMethod("schedule", android.content.Context.class, int.class);
        Method cancel = jobs.getDeclaredMethod("cancel", android.content.Context.class);
        schedule.setAccessible(true);
        cancel.setAccessible(true);
        android.app.job.JobScheduler scheduler = activity.getSystemService(android.app.job.JobScheduler.class);
        try {
            preferences.edit().putBoolean(keys[0], false).putBoolean(keys[1], false).commit();
            cancel.invoke(null, activity);
            schedule.invoke(null, activity, 0);
            check(scheduler.getPendingJob(7402) == null, "unverified retention never schedules boot job");
            state(false, false, false, false, false, "", "");
            enabled("retainButton", false);
            visible("disableRetentionButton", false);
            text("retainButton", "Enable retention");
            state(true, true, true, true, false, "6.6.127-android15-test", "pending");
            enabled("retainButton", false);
            state(true, true, true, true, false, "6.6.127-android15-test", "ready");
            enabled("retainButton", true);
            preferences.edit().putBoolean(keys[1], true).commit();
            changed();
            text("retainButton", "Retry verification");
            visible("disableRetentionButton", true);
            enabled("disableRetentionButton", true);
            preferences.edit().putBoolean(keys[0], true).commit();
            changed();
            text("retainButton", "Verify retention");
            schedule.invoke(null, activity, 5);
            check(scheduler.getPendingJob(7402) == null, "boot retries are bounded");
            schedule.invoke(null, activity, 0);
            android.app.job.JobInfo job = scheduler.getPendingJob(7402);
            check(job != null && job.getMinLatencyMillis() == 3000, "verified retention schedules delayed reconnect");
            check(job.getService().getClassName().endsWith(".AdbReconnectJob"), "boot job target");
            cancel.invoke(null, activity);
            check(scheduler.getPendingJob(7402) == null, "disabling cancels reconnect");
            set(model, "working", true);
            changed();
            enabled("retainButton", false);
            enabled("disableRetentionButton", false);
        } finally {
            cancel.invoke(null, activity);
            android.content.SharedPreferences.Editor edit = preferences.edit();
            for (String key : keys) {
                if (original.containsKey(key)) edit.putBoolean(key, (Boolean) original.get(key));
                else edit.remove(key);
            }
            edit.commit();
        }
    }

    private void checkSettledMotion() throws Exception {
        check(get(activity, "activeDialog") == null, "dialog reference cleared after dismissal callback");
        for (View screen : (View[]) get(activity, "screens")) {
            equal(screen.getAlpha(), 1f, "page fade settled");
            equal(screen.getTranslationX(), 0f, "page translation settled");
        }
        equal(view("manualPanel").getAlpha(), 1f, "manual panel fade settled");
        if (!android.animation.ValueAnimator.areAnimatorsEnabled())
            equal(invoke("motionAllowed", new Class<?>[] {View.class}, view("manualButton")), false, "system reduced motion respected");
    }

    private void state(boolean connected, boolean prepared, boolean compatible, boolean root,
                       boolean busy, String kernel, String access) throws Exception {
        set(model, "connected", connected);
        set(model, "working", false);
        set(model, "failed", false);
        set(model, "kernelLoaded", false);
        set(model, "message", "");
        set(model, "status", new JSONObject().put("prepared", prepared).put("compatible", compatible)
            .put("root", root).put("busy", busy).put("kernel", kernel).put("appAccess", access));
        changed();
    }

    private void changed() throws Exception { invoke("changed", new Class<?>[0]); }
    private View view(String name) throws Exception { return (View) get(activity, name); }
    private void text(String name, String expected) throws Exception {
        equal(((TextView) view(name)).getText().toString(), expected, name);
    }
    private void visible(String name, boolean expected) throws Exception {
        equal(view(name).getVisibility() == View.VISIBLE, expected, name + " visibility");
    }
    private void enabled(String name, boolean expected) throws Exception {
        equal(view(name).isEnabled(), expected, name + " enabled");
    }
    private void page(int expected) throws Exception {
        equal(get(activity, "selectedPage"), expected, "selected page");
        View[] screens = (View[]) get(activity, "screens");
        View[] tabs = (View[]) get(activity, "tabs");
        for (int index = 0; index < tabs.length; index++)
            equal(tabs[index].isSelected(), index == expected, "tab selection state");
        for (int index = 0; index < screens.length; index++)
            equal(screens[index].getVisibility() == View.VISIBLE, index == expected, "page visibility");
    }
    private Object get(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
    private void set(Object owner, String name, Object value) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }
    private Object invoke(String name, Class<?>[] signature, Object... arguments) throws Exception {
        Method method = activity.getClass().getDeclaredMethod(name, signature);
        method.setAccessible(true);
        return method.invoke(activity, arguments);
    }
    private void equal(Object actual, Object expected, String label) {
        check(java.util.Objects.equals(actual, expected), label + ": expected " + expected + ", got " + actual);
    }
    private void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        assertions++;
    }
}
