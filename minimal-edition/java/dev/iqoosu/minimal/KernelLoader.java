package dev.iqoosu.minimal;

import android.content.Context;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import org.json.JSONObject;

final class KernelLoader {
    static String load(Context context, RootSession session) throws Exception {
        Properties hashes = new Properties();
        try (InputStream input = context.getAssets().open("kernel/hashes.properties")) { hashes.load(input); }
        String loaderHash = hashes.getProperty("ksud", "");
        String moduleHash = hashes.getProperty("kernelsu-android15-6.6.ko", "");
        if (!loaderHash.matches("[a-f0-9]{64}") || !moduleHash.matches("[a-f0-9]{64}"))
            throw new IOException("Bundled KernelSU checksums are missing.");
        String script = "set -eu\n"
            + "bb=/data/adb/iqoosu/busybox\n"
            + "[ -x \"$bb\" ] || { echo 'Complete root setup first.'; exit 1; }\n"
            + "if grep -q '^kernelsu ' /proc/modules; then echo MINIMAL_KERNEL_READY; exit 0; fi\n"
            + "uname -r | grep -Eq '^6\\.6\\..*-android15-' || { echo 'This bundle requires android15-6.6 KMI.'; exit 1; }\n"
            + "umask 077\n"
            + "mkdir -p /data/adb/iqoosu-minimal\n"
            + "work=$(\"$bb\" mktemp -d /data/adb/iqoosu-minimal/kernel.XXXXXX)\n"
            + "trap 'rm -f \"$work/ksud\" \"$work/kernel.ko\"; rmdir \"$work\"' EXIT\n"
            + "apk=" + LocalAdb.quote(context.getApplicationInfo().sourceDir) + "\n"
            + "\"$bb\" unzip -p \"$apk\" assets/kernel/ksud > \"$work/ksud\"\n"
            + "\"$bb\" unzip -p \"$apk\" assets/kernel/kernelsu-android15-6.6.ko > \"$work/kernel.ko\"\n"
            + "printf '%s  %s\\n' '" + loaderHash + "' \"$work/ksud\" '" + moduleHash + "' \"$work/kernel.ko\" | \"$bb\" sha256sum -c -\n"
            + "chmod 700 \"$work/ksud\"\n"
            + "\"$work/ksud\" insmod \"$work/kernel.ko\"\n"
            + "grep -q '^kernelsu ' /proc/modules && echo MINIMAL_KERNEL_READY\n";
        JSONObject response = new JSONObject(session.executeRoot(script, 60));
        String output = response.optString("output");
        if (!java.util.Arrays.asList(output.split("\\r?\\n")).contains("MINIMAL_KERNEL_READY"))
            throw new IOException("KernelSU was not verified as loaded. " + response.optString("error") + "\n" + output);
        return "KernelSU module verified in /proc/modules. No manager, boot image, or userspace daemon was installed.";
    }
}
