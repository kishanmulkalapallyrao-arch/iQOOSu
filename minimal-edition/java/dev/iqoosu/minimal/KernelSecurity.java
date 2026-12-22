package dev.iqoosu.minimal;

import java.io.BufferedReader;
import java.io.FileReader;
import org.json.JSONObject;

final class KernelSecurity {
    static final String UNKNOWN = "Unknown";
    final String pointers;
    final String kernelLogs;
    final String modules;
    final String selinux;
    private static final String READ_SCRIPT = "[ \"$(id -u)\" = 0 ] || exit 1\n"
        + "printf 'kptr_restrict='; cat /proc/sys/kernel/kptr_restrict 2>/dev/null; printf '\\n'\n"
        + "printf 'dmesg_restrict='; cat /proc/sys/kernel/dmesg_restrict 2>/dev/null; printf '\\n'\n"
        + "printf 'modules_disabled='; cat /proc/sys/kernel/modules_disabled 2>/dev/null; printf '\\n'\n"
        + "printf 'selinux='; cat /sys/fs/selinux/enforce 2>/dev/null; printf '\\n'\n";

    KernelSecurity(String pointers, String kernelLogs, String modules) {
        this(pointers, kernelLogs, modules, UNKNOWN);
    }

    private KernelSecurity(String pointers, String kernelLogs, String modules, String selinux) {
        this.pointers = pointers;
        this.kernelLogs = kernelLogs;
        this.modules = modules;
        this.selinux = selinux;
    }

    static KernelSecurity unknown() { return new KernelSecurity(UNKNOWN, UNKNOWN, UNKNOWN); }

    static KernelSecurity read() {
        return new KernelSecurity(describe("kptr_restrict", readValue("/proc/sys/kernel/kptr_restrict")),
            describe("dmesg_restrict", readValue("/proc/sys/kernel/dmesg_restrict")),
            describe("modules_disabled", readValue("/proc/sys/kernel/modules_disabled")),
            enforcement(readValue("/sys/fs/selinux/enforce")));
    }

    static KernelSecurity readRoot(RootSession session) {
        try { return fromResponse(session.executeRoot(READ_SCRIPT, 3)); }
        catch (Exception ignored) { return unknown(); }
    }

    static KernelSecurity fromResponse(String response) {
        try {
            JSONObject result = new JSONObject(response);
            if (result.has("error")) return unknown();
            String output = result.optString("output", "");
            return new KernelSecurity(describe("kptr_restrict", value(output, "kptr_restrict")),
                describe("dmesg_restrict", value(output, "dmesg_restrict")),
                describe("modules_disabled", value(output, "modules_disabled")),
                enforcement(value(output, "selinux")));
        } catch (Exception ignored) { return unknown(); }
    }

    KernelSecurity withFallback(KernelSecurity fallback) {
        return new KernelSecurity(UNKNOWN.equals(pointers) ? fallback.pointers : pointers,
            UNKNOWN.equals(kernelLogs) ? fallback.kernelLogs : kernelLogs,
            UNKNOWN.equals(modules) ? fallback.modules : modules,
            UNKNOWN.equals(selinux) ? fallback.selinux : selinux);
    }

    private static String value(String output, String key) {
        String found = null;
        for (String line : output.split("\\r?\\n")) {
            if (!line.startsWith(key + "=")) continue;
            if (found != null) return "";
            found = line.substring(key.length() + 1).trim();
        }
        return found == null ? "" : found;
    }

    private static String enforcement(String value) {
        return "1".equals(value) ? "Enforcing" : "0".equals(value) ? "Permissive" : UNKNOWN;
    }

    private static String readValue(String path) {
        try (BufferedReader reader = new BufferedReader(new FileReader(path))) {
            String line = reader.readLine();
            return line == null ? "" : line.trim();
        } catch (Exception ignored) { return ""; }
    }

    static String describe(String name, String value) {
        if ("kptr_restrict".equals(name)) {
            if ("0".equals(value)) return "0 \u00b7 No sysctl restriction";
            if ("1".equals(value)) return "1 \u00b7 Privileged access only";
            if ("2".equals(value)) return "2 \u00b7 Addresses hidden";
        } else if ("dmesg_restrict".equals(name)) {
            if ("0".equals(value)) return "0 \u00b7 No sysctl restriction";
            if ("1".equals(value)) return "1 \u00b7 Privileged access only";
        } else if ("modules_disabled".equals(name)) {
            if ("0".equals(value)) return "0 \u00b7 Not blocked by this flag";
            if ("1".equals(value)) return "1 \u00b7 Module changes blocked";
        }
        return UNKNOWN;
    }
}
