package dev.iqoosu.probe;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import org.json.JSONArray;
import org.json.JSONObject;

/** Independent package/permission consistency probe. Does not change permissions. */
public final class UidVisibilityActivity extends Activity {
    private static final String[] PERMISSIONS = {
        "android.permission.RECEIVE_BOOT_COMPLETED",
        "android.permission.ACCESS_WIFI_STATE",
        "android.permission.REORDER_TASKS",
        "dev.iqoosu.permission.DOES_NOT_EXIST"
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        android.widget.TextView text = new android.widget.TextView(this);
        text.setText("IQOOSu UID visibility test\nReading package and permission results…");
        text.setTextSize(20);
        text.setPadding(32, 64, 32, 32);
        setContentView(text);
        new Thread(() -> {
            JSONObject report = new JSONObject();
            try {
                PackageManager pm = getPackageManager();
                report.put("package", getPackageName());
                report.put("uid", android.os.Process.myUid());
                report.put("queryAll", checkSelfPermission("android.permission.QUERY_ALL_PACKAGES"));
                report.put("visibleCount", pm.getInstalledPackages(0).size());
                JSONArray rounds = new JSONArray();
                int[] targets = {-1, 0, 1000, 2000, android.os.Process.myUid(),
                    10044, 10047, 10311, 10336, 10345, 10347, 10352, 10355, 10385, 19999, 199999};
                for (int round = 0; round < 3; ++round) {
                    JSONArray rows = new JSONArray();
                    for (int uid : targets) {
                        JSONObject row = new JSONObject();
                        row.put("uid", uid);
                        try {
                            String[] packages = pm.getPackagesForUid(uid);
                            row.put("packages", packages == null ? JSONObject.NULL : new JSONArray(packages));
                        } catch (Exception e) { row.put("packagesError", e.getClass().getName()); }
                        try {
                            String name = pm.getNameForUid(uid);
                            row.put("name", name == null ? JSONObject.NULL : name);
                        } catch (Exception e) { row.put("nameError", e.getClass().getName()); }
                        JSONObject permissions = new JSONObject();
                        for (String permission : PERMISSIONS) {
                            try { permissions.put(permission, checkPermission(permission, -1, uid)); }
                            catch (Exception e) { permissions.put(permission, e.getClass().getName()); }
                        }
                        row.put("permissions", permissions);
                        rows.put(row);
                    }
                    rounds.put(rows);
                }
                report.put("rounds", rounds);
            } catch (Throwable e) {
                try { report.put("error", e.toString()); } catch (Exception ignored) {}
            }
            try (java.io.FileOutputStream out = openFileOutput("uid-visibility.json", MODE_PRIVATE)) {
                out.write(report.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception e) { android.util.Log.e("IQOOSuUidProbe", "Report failed", e); }
            runOnUiThread(() -> { text.setText("IQOOSu UID visibility test complete"); finish(); });
        }, "uid-visibility-test").start();
    }
}
