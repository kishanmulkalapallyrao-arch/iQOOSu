package dev.iqoosu.modules;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

final class RootModules {
    private static final String SU = "/system/xbin/su";
    private static final String BASE = "/data/adb/iqoosu-addon";
    private static final String CHECK = "[ \"$(id -u)\" = 0 ] || exit 77; ";
    private static final String DIRECTORY = CHECK + "umask 077; base=" + BASE
            + "; [ ! -L \"$base\" ] && mkdir -p \"$base\" && chmod 700 \"$base\" || exit 1; ";

    private static String run(String command, File input) throws IOException {
        File log = Files.createTempFile("iqoosu-root-", ".log").toFile();
        Process process = null;
        try {
            ProcessBuilder request = new ProcessBuilder(SU, "-c", command);
            if (input != null) request.redirectInput(input);
            process = request.redirectErrorStream(true).redirectOutput(log).start();
            if (input == null) process.getOutputStream().close();
            if (!process.waitFor(75, TimeUnit.SECONDS)) throw new IOException("Root command timed out. Refresh to check the result.");
            try (InputStream stream = Files.newInputStream(log.toPath())) {
                byte[] bytes = new byte[65536];
                int length = 0;
                while (length < bytes.length) {
                    int count = stream.read(bytes, length, bytes.length - length);
                    if (count < 0) break;
                    length += count;
                }
                String output = new String(bytes, 0, length, StandardCharsets.UTF_8).trim();
                if (process.exitValue() != 0) {
                    throw new IOException(output.isEmpty() ? "Root command failed (exit " + process.exitValue() + ")." : output);
                }
                return output;
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("Root command interrupted.", error);
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
            log.delete();
        }
    }

    static Map<String, Boolean> list() throws IOException {
        String output = run(DIRECTORY + "printf 'IQOOSU_READY\\n'; for d in \"$base\"/*; do "
                + "[ -d \"$d\" ] && [ ! -L \"$d\" ] && [ -f \"$d/module.prop\" ] || continue; "
                + "if [ -e \"$d/disable\" ]; then printf '%s 0\\n' \"${d##*/}\"; "
                + "else printf '%s 1\\n' \"${d##*/}\"; fi; done; :", null);
        if (!output.contains("IQOOSU_READY")) throw new IOException("IQOOSu root access could not be verified.");
        Map<String, Boolean> result = new LinkedHashMap<>();
        for (String line : output.split("\\n")) {
            if (line.matches("[a-zA-Z][a-zA-Z0-9._-]{1,127} [01]")) {
                result.put(line.substring(0, line.length() - 2), line.endsWith("1"));
            }
        }
        return result;
    }

    private static String module(String id) {
        if (!id.matches("[a-zA-Z][a-zA-Z0-9._-]{1,127}")) throw new IllegalArgumentException("Invalid module ID.");
        return DIRECTORY + "d=\"$base/" + id + "\"; ";
    }

    static void install(ModuleArchive metadata, File archive) throws IOException {
        for (String feature : metadata.requirements) {
            if (!feature.equals("Manual action script") && !feature.equals("Service script")) {
                throw new IOException("Requires " + feature.toLowerCase(java.util.Locale.ROOT)
                        + ". This runtime supports ordinary files and manually run action.sh and service.sh scripts.");
            }
        }
        File clean = Files.createTempFile(archive.getParentFile().toPath(), "install-", ".part").toFile();
        try {
            sanitize(archive, clean);
            String result = run(module(metadata.id)
                    + "[ ! -e \"$d\" ] && [ ! -L \"$d\" ] || { echo 'Remove the installed module before replacing it.'; exit 1; }; "
                    + "stage=$(mktemp -d \"$base/.install.XXXXXXXX\") || exit 1; "
                    + "trap 'rm -rf -- \"$stage\"' EXIT; mkdir \"$stage/module\" && "
                    + "cat > \"$stage/archive.zip\" && unzip -q \"$stage/archive.zip\" -d \"$stage/module\" && "
                    + "[ -f \"$stage/module/module.prop\" ] && touch \"$stage/module/disable\" && "
                    + "mv -T \"$stage/module\" \"$d\" && printf 'IQOOSU_INSTALLED\\n'", clean);
            if (!result.contains("IQOOSU_INSTALLED")) throw new IOException("Installation could not be verified.");
        } finally {
            clean.delete();
        }
    }

    private static void sanitize(File archive, File destination) throws IOException {
        long total = 0;
        byte[] buffer = new byte[32768];
        try (ZipFile zip = new ZipFile(archive);
             OutputStream file = Files.newOutputStream(destination.toPath());
             ZipOutputStream out = new ZipOutputStream(file)) {
            for (var entries = zip.entries(); entries.hasMoreElements();) {
                ZipEntry source = entries.nextElement();
                if (source.getName().equals("disable") || source.getName().equals("disable/")) continue;
                out.putNextEntry(new ZipEntry(source.getName()));
                if (!source.isDirectory()) {
                    try (InputStream input = zip.getInputStream(source)) {
                        int count;
                        while ((count = input.read(buffer)) != -1) {
                            total += count;
                            if (total > 512L * 1024 * 1024) throw new IOException("ZIP expands beyond 512 MB.");
                            out.write(buffer, 0, count);
                        }
                    }
                }
                out.closeEntry();
            }
        }
    }

    private static String installed(String id) {
        return module(id) + "[ -d \"$d\" ] && [ ! -L \"$d\" ] && [ -f \"$d/module.prop\" ] || exit 1; ";
    }

    static void enabled(String id, boolean enabled) throws IOException {
        run(installed(id) + (enabled ? "rm -f -- \"$d/disable\"" : "touch \"$d/disable\""), null);
    }

    static void remove(String id) throws IOException {
        run(installed(id) + "rm -rf -- \"$d\"", null);
    }

    static void action(String id, boolean service) throws IOException {
        String script = service ? "service.sh" : "action.sh";
        run(installed(id) + "[ ! -e \"$d/disable\" ] && [ -f \"$d/" + script + "\" ] || "
                + "{ echo 'Enable a module that contains the selected script first.'; exit 1; }; "
                + "cd \"$d\" && MODDIR=\"$d\" /system/bin/sh \"$d/" + script + "\" </dev/null >/dev/null 2>&1", null);
    }
}
