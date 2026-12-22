package dev.iqoosu.minimal;

import java.io.IOException;
import org.json.JSONObject;

final class ShellTools {
    interface RootCommand { String run(String command, int seconds) throws Exception; }

    static String quote(String value) { return "'" + value.replace("'", "'\\''") + "'"; }

    static String output(String response) throws Exception {
        JSONObject result = new JSONObject(response);
        if (result.has("error")) throw new IOException(result.getString("error"));
        return result.getString("output");
    }

    static String setSelinux(RootCommand command, boolean enforcing) throws Exception {
        String expected = enforcing ? "Enforcing" : "Permissive";
        String token = "IQ_SELINUX_" + java.util.UUID.randomUUID().toString().replace("-", "");
        String result = output(command.run("/system/bin/setenforce " + (enforcing ? "1" : "0")
            + "; result=$?; mode=$(/system/bin/getenforce); printf '\\n" + token
            + "=%s:%s\\n' \"$result\" \"$mode\"", 10));
        if (!result.contains(token + "=0:" + expected + "\n"))
            throw new IOException("SELinux change was not verified. Policy may deny this operation.\n"
                + result.replaceAll("IQ_SELINUX_[a-f0-9]+=", "Result: ").trim());
        return expected;
    }

    static String redact(String source) {
        return source.replaceAll("(?i)(authorization\\s*[:=]\\s*|bearer\\s+)[^\\r\\n]+", "$1[redacted]")
            .replaceAll("(?i)([\\\"']?(?:token|password|secret|pairing[_ -]?code|serial(?:no|number)?)[\\\"']?\\s*[:=]\\s*)[^\\r\\n,}]+", "$1[redacted]")
            .replaceAll("(?<![\\w])(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d+)?", "[address]")
            .replaceAll("(?i)(?<![a-f0-9:])(?:[a-f0-9]{0,4}:){2,}[a-f0-9:.%]+", "[address]")
            .replaceAll("(?i)(?<![a-f0-9])(?:[a-f0-9]{2}:){5}[a-f0-9]{2}(?![a-f0-9])", "[address]");
    }
}
