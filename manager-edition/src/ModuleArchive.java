package dev.iqoosu.modules;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class ModuleArchive {
    static final long MAX_ZIP = 128L * 1024 * 1024;
    private static final long MAX_CONTENT = 512L * 1024 * 1024;
    private static final int MAX_METADATA = 64 * 1024;
    final String id, name, version, author, description;
    final List<String> requirements;

    private ModuleArchive(Map<String, String> values, Set<String> paths) throws IOException {
        id = values.getOrDefault("id", "");
        if (!id.matches("[a-zA-Z][a-zA-Z0-9._-]{1,127}")) {
            throw new IOException("Invalid module ID in module.prop.");
        }
        name = values.getOrDefault("name", id);
        version = values.getOrDefault("version", "");
        author = values.getOrDefault("author", "");
        description = values.getOrDefault("description", "");
        requirements = new ArrayList<>();
        if (paths.contains("customize.sh")) requirements.add("Installer script");
        if (paths.contains("system")) requirements.add("System overlay");
        if (paths.contains("zygisk")) requirements.add("Zygisk runtime");
        if (paths.contains("system.prop")) requirements.add("System property overrides");
        if (paths.contains("sepolicy.rule")) requirements.add("SELinux rules");
        if (paths.contains("initrc") || paths.contains("preinit")) requirements.add("Early boot integration");
        if (paths.contains("service.sh")) requirements.add("Service script");
        if (paths.contains("post-fs-data.sh")
                || paths.contains("post-mount.sh") || paths.contains("boot-completed.sh")) {
            requirements.add("Boot scripts");
        }
        if (paths.contains("metamodule.sh") || paths.contains("metainstall.sh")
                || paths.contains("metamount.sh")) requirements.add("Metamodule");
        if (paths.contains("action.sh")) requirements.add("Manual action script");
        if (paths.contains("uninstall.sh")) requirements.add("Uninstall script");
        if (paths.contains("webroot")) requirements.add("Module WebUI");
    }

    static ModuleArchive inspect(File file) throws IOException {
        if (!file.isFile() || file.length() > MAX_ZIP) throw new IOException("ZIP exceeds the 128 MB limit.");
        try (ZipFile zip = new ZipFile(file)) {
            ZipEntry metadata = zip.getEntry("module.prop");
            if (metadata == null || metadata.isDirectory()) {
                throw new IOException("A module.prop file is required at the root of the ZIP.");
            }
            Set<String> names = new HashSet<>();
            Set<String> roots = new HashSet<>();
            long total = 0;
            for (var entries = zip.entries(); entries.hasMoreElements();) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory()) name = name.substring(0, name.length() - 1);
                String[] segments = name.split("/", -1);
                for (String segment : segments) {
                    if (segment.isEmpty() || segment.equals(".") || segment.equals("..")
                            || segment.contains("\\") || segment.contains(":")
                            || segment.codePoints().anyMatch(Character::isISOControl)) {
                        throw new IOException("ZIP contains an invalid file path.");
                    }
                }
                if (!names.add(name) || names.size() > 10000) {
                    throw new IOException("ZIP contains duplicate paths or too many entries.");
                }
                roots.add(segments[0]);
                if (entry.getSize() < 0 || entry.getSize() > MAX_CONTENT - total) {
                    throw new IOException("ZIP exceeds the 512 MB unpacked size limit.");
                }
                total += entry.getSize();
            }
            Map<String, String> values = new HashMap<>();
            try (InputStream in = zip.getInputStream(metadata)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (out.size() + count > MAX_METADATA) throw new IOException("Module metadata is too large.");
                    out.write(buffer, 0, count);
                }
                for (String line : new String(out.toByteArray(), StandardCharsets.UTF_8).split("\\r?\\n")) {
                    int equals = line.indexOf('=');
                    if (equals <= 0) continue;
                    String key = line.substring(0, equals);
                    String value = line.substring(equals + 1).trim();
                    if (values.putIfAbsent(key, value) != null) {
                        throw new IOException("Module metadata repeats a field.");
                    }
                }
            }
            return new ModuleArchive(values, roots);
        }
    }
}
