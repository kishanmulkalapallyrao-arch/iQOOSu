package dev.iqoosu.modules;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int BG = 0xff10171d;
    private static final int PANEL = 0xff1a252e;
    private static final int TEXT = 0xfff3f7f9;
    private static final int MUTED = 0xffbac9d2;
    private static final int ACCENT = 0xff9ff2d4;
    private static final int LINE = 0xff354651;
    private static final int PICK_ZIP = 1;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean library = true;
    private boolean loading;
    private boolean rootReady;
    private Map<String, Boolean> installed = Collections.emptyMap();
    private LinearLayout content;
    private File store;
    private String status = "";
    private File reviewing;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = new File(getFilesDir(), "module-library");
        if (saved != null) library = saved.getBoolean("library", true);
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!loading) rootTask(null, "IQOOSu root available.");
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("library", library);
        super.onSaveInstanceState(out);
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        if (reviewing != null) reviewing.delete();
        super.onDestroy();
    }

    private int dp(int value) { return Math.round(getResources().getDisplayMetrics().density * value); }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private GradientDrawable surface(int color, int radius, boolean border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (border) shape.setStroke(dp(1), LINE);
        return shape;
    }

    private TextView label(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(dp(3), 1);
        return view;
    }

    private void text(LinearLayout parent, String value, int size, int color, int gap, boolean heading) {
        TextView view = label(value, size, color);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(gap);
        if (heading) {
            view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            view.setAccessibilityHeading(true);
        }
        parent.addView(view, params);
    }

    private Button button(String title, boolean primary, Runnable action) {
        Button view = new Button(this);
        view.setAllCaps(false);
        view.setText(title);
        view.setTextSize(14);
        view.setTextColor(primary ? BG : TEXT);
        view.setMinHeight(dp(52));
        view.setMinimumHeight(dp(52));
        view.setPadding(dp(12), dp(8), dp(12), dp(8));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33768995),
                surface(primary ? ACCENT : PANEL, 14, !primary), null));
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private LinearLayout card() {
        LinearLayout panel = column();
        panel.setBackground(surface(PANEL, 18, true));
        panel.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(12);
        content.addView(panel, params);
        return panel;
    }

    private void render() {
        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        setContentView(root);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = column();
        content.setPadding(dp(20), dp(20), dp(20), dp(24));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView brand = label("IQOOSu", 14, ACCENT);
        brand.setTypeface(Typeface.MONOSPACE);
        content.addView(brand);
        text(content, library ? "Modules" : "Device", 34, TEXT, 12, true);
        if (library) drawLibrary();
        else drawDevice();

        View divider = new View(this);
        divider.setBackgroundColor(LINE);
        root.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        LinearLayout navigation = new LinearLayout(this);
        navigation.setGravity(Gravity.CENTER);
        navigation.setPadding(dp(16), dp(10), dp(16), dp(10));
        addTab(navigation, "Modules", true);
        addTab(navigation, "Device", false);
        root.addView(navigation);
    }

    private void addTab(LinearLayout navigation, String title, boolean target) {
        Button tab = button(title, library == target, () -> {
            if (library != target) {
                library = target;
                render();
            }
        });
        tab.setSelected(library == target);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginEnd(dp(4));
        params.setMarginStart(dp(4));
        navigation.addView(tab, params);
    }

    private void drawLibrary() {
        text(content, rootReady ? "IQOOSu root connected" : "Root grant required to install modules", 16, MUTED, 4, false);
        if (!installed.isEmpty()) {
            text(content, "Installed modules", 18, TEXT, 16, true);
            installed.forEach((id, enabled) -> {
                LinearLayout panel = card();
                text(panel, id, 18, TEXT, 0, true);
                text(panel, enabled ? "Enabled for manual actions" : "Disabled", 14, MUTED, 4, false);
                Button manage = button("Manage", false, () -> manage(id, enabled));
                manage.setEnabled(rootReady && !loading);
                panel.addView(manage, buttonParamsWithGap());
            });
        }
        Button importButton = button(loading ? "Reading ZIP..." : "Inspect module ZIP", true, this::pick);
        importButton.setEnabled(!loading);
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, -2);
        buttonParams.topMargin = dp(18);
        content.addView(importButton, buttonParams);
        if (!status.isEmpty()) {
            text(content, status, 14, ACCENT, 10, false);
            content.getChildAt(content.getChildCount() - 1)
                    .setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        }
        File[] files = store.listFiles((directory, name) -> name.endsWith(".zip"));
        if (files == null || files.length == 0) {
            LinearLayout panel = card();
            text(panel, "No saved modules", 18, TEXT, 0, true);
            text(panel, "Choose a ZIP from your device to review its metadata and runtime requirements.",
                    14, MUTED, 4, false);
            return;
        }
        Arrays.sort(files, Comparator.comparing(File::getName));
        text(content, "Saved modules (" + files.length + ")", 18, TEXT, 18, true);
        for (File file : files) {
            LinearLayout panel = card();
            String id = file.getName().substring(0, file.getName().length() - 4);
            text(panel, id, 18, TEXT, 0, true);
            Button details = button("View details", false, () -> inspectSaved(file));
            details.setEnabled(!loading);
            panel.addView(details, buttonParamsWithGap());
        }
    }

    private LinearLayout.LayoutParams buttonParamsWithGap() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(12);
        return params;
    }

    private void drawDevice() {
        LinearLayout panel = card();
        text(panel, Build.MANUFACTURER + " " + Build.MODEL, 22, TEXT, 0, true);
        text(panel, "Android " + Build.VERSION.RELEASE + "  /  API " + Build.VERSION.SDK_INT, 15, MUTED, 8, false);
        text(panel, "Kernel " + System.getProperty("os.version", "Unavailable"), 14, MUTED, 6, false);
        panel = card();
        text(panel, "Module runtime", 18, TEXT, 0, true);
        text(panel, rootReady ? "Root verified through IQOOSu App root access." :
                "In IQOOSu, open Tools, then App root access. Allow IQOOSu Modules and return here.",
                15, MUTED, 6, false);
        Button check = button("Check root access", true, () -> rootTask(null, "IQOOSu root available."));
        check.setEnabled(!loading);
        panel.addView(check, buttonParamsWithGap());
        text(panel, "Supports module files and manually triggered action.sh and service.sh scripts. Boot hooks, overlays, and KernelSU-specific APIs require a separate runtime.",
                14, MUTED, 12, false);
        if (!status.isEmpty()) text(panel, status, 14, ACCENT, 8, false);
    }

    private void pick() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, PICK_ZIP);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_ZIP || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        inspect(null, uri);
    }

    private void inspectSaved(File file) { inspect(file, null); }

    private void inspect(File saved, Uri uri) {
        if (loading) return;
        loading = true;
        status = "";
        render();
        worker.execute(() -> {
            File file = saved;
            try {
                if (uri != null) {
                    if (!store.isDirectory() && !store.mkdirs()) throw new IOException("Could not create the module library.");
                    file = File.createTempFile("review-", ".part", store);
                    copy(uri, file);
                }
                ModuleArchive metadata = ModuleArchive.inspect(file);
                File completed = file;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) {
                        if (uri != null) completed.delete();
                        return;
                    }
                    loading = false;
                    render();
                    if (uri != null) reviewing = completed;
                    showModule(metadata, completed, uri == null);
                });
            } catch (IOException | IllegalArgumentException | SecurityException error) {
                if (uri != null && file != null) file.delete();
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    loading = false;
                    status = error instanceof IOException && error.getMessage() != null
                            ? error.getMessage() : "Could not read this ZIP.";
                    render();
                });
            }
        });
    }

    private void copy(Uri uri, File file) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(file)) {
            if (in == null) throw new IOException("Could not open this ZIP.");
            byte[] buffer = new byte[32768];
            long total = 0;
            int count;
            while ((count = in.read(buffer)) != -1) {
                total += count;
                if (total > ModuleArchive.MAX_ZIP || Thread.currentThread().isInterrupted()) {
                    throw new IOException("ZIP exceeds the 128 MB limit or the import was cancelled.");
                }
                out.write(buffer, 0, count);
            }
            out.getFD().sync();
        }
    }

    private void showModule(ModuleArchive module, File file, boolean saved) {
        String message = module.id
                + (module.version.isEmpty() ? "" : "\nVersion " + module.version)
                + (module.author.isEmpty() ? "" : "\nBy " + module.author)
                + (module.description.isEmpty() ? "" : "\n\n" + module.description)
                + "\n\n" + (module.requirements.isEmpty() ? "No standard runtime features detected."
                : "Detected runtime features\n" + String.join("\n", module.requirements))
                + "\n\nModules install disabled. Enable them to run manual actions.";
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(module.name).setMessage(message)
                .setNegativeButton("Close", null);
        if (saved) {
            dialog.setNeutralButton("Remove ZIP", (d, w) -> confirmRemove(module, file));
            if (rootReady && !installed.containsKey(module.id)) {
                dialog.setPositiveButton("Install module", (d, w) ->
                        rootTask(() -> RootModules.install(module, file), "Installed and disabled."));
            }
        }
        else {
            File target = new File(store, module.id + ".zip");
            dialog.setPositiveButton(target.exists() ? "Replace saved ZIP" : "Save ZIP",
                    (d, w) -> commit(file, target));
        }
        AlertDialog shown = dialog.create();
        shown.setOnDismissListener(d -> {
            if (!saved) {
                file.delete();
                if (reviewing == file) reviewing = null;
            }
        });
        shown.show();
    }

    private void commit(File file, File target) {
        try {
            Files.move(file.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            status = "Module ZIP saved.";
        } catch (IOException error) {
            status = "Could not save the module ZIP.";
        }
        render();
    }

    private void manage(String id, boolean enabled) {
        String[] choices = {enabled ? "Disable" : "Enable", "Run action.sh", "Run service.sh once", "Uninstall"};
        new AlertDialog.Builder(this).setTitle(id).setItems(choices, (d, item) -> {
            if (item == 0) rootTask(() -> RootModules.enabled(id, !enabled),
                    enabled ? "Module disabled." : "Module enabled.");
            if (item == 1 || item == 2) new AlertDialog.Builder(this).setTitle("Run module script as root?")
                    .setMessage("Only run scripts from a source you trust.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Run", (a, b) ->
                            rootTask(() -> RootModules.action(id, item == 2), "Action finished.")).show();
            if (item == 3) new AlertDialog.Builder(this).setTitle("Uninstall module?")
                    .setMessage("This removes the installed files. Any saved ZIP stays in your library.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Uninstall", (a, b) ->
                            rootTask(() -> RootModules.remove(id), "Module uninstalled.")).show();
        }).setNegativeButton("Close", null).show();
    }

    private interface RootWork { void run() throws IOException; }

    private void rootTask(RootWork operation, String success) {
        if (loading) return;
        loading = true;
        status = operation == null ? "Checking IQOOSu root..." : "Applying module change...";
        render();
        worker.execute(() -> {
            String result = success;
            Map<String, Boolean> files = null;
            try {
                if (operation != null) operation.run();
            } catch (IOException error) {
                result = error.getMessage();
            }
            try {
                files = RootModules.list();
            } catch (IOException error) {
                if (operation == null) result = "Grant IQOOSu Modules access from IQOOSu's App root access screen.";
                else result += " Could not refresh installed modules.";
            }
            Map<String, Boolean> latest = files;
            String message = result;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                rootReady = latest != null;
                if (latest != null) installed = latest;
                status = message;
                loading = false;
                render();
            });
        });
    }

    private void confirmRemove(ModuleArchive module, File file) {
        new AlertDialog.Builder(this).setTitle("Remove saved ZIP?")
                .setMessage(module.name + " will be removed from this library.")
                .setNegativeButton("Cancel", null).setPositiveButton("Remove", (d, w) -> {
                    status = file.delete() ? "Module ZIP removed." : "Could not remove the ZIP.";
                    render();
                }).show();
    }
}
