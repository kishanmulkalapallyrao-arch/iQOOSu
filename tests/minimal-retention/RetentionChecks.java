package dev.iqoosu.minimal;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class RetentionChecks implements AdbRetention.Backend, AdbRetention.Settings {
    private final String scenario;
    private final List<String> commands = new ArrayList<>();
    private boolean ready;
    private boolean configured;
    private boolean cleared;
    private boolean closed;
    private int attempts;
    private int pauses;

    private RetentionChecks(String scenario) { this.scenario = scenario; }

    public boolean rootAvailable() { return !scenario.equals("no-root"); }
    public String execute(String command) {
        commands.add(command);
        if (commands.size() == 1) {
            check(command.contains("getprop ro.adb.secure") && command.contains("id -u"), "security guards");
            String port = scenario.startsWith("disable") ? "-1" : "5555";
            check(command.contains("setprop persist.adb.tcp.port " + port), "persistent port");
            check(command.contains("setprop service.adb.tcp.port " + port), "runtime port");
            check(command.contains("getprop persist.adb.tcp.port") && command.contains("getprop service.adb.tcp.port"), "property verification");
            return scenario.equals("properties") ? "denied" : "IQOOSU_ADB_PORT_SET";
        }
        check(command.equals("setprop ctl.restart adbd && echo IQOOSU_ADBD_RESTARTED"), "restart only adbd");
        return scenario.endsWith("restart") ? "denied" : "IQOOSU_ADBD_RESTARTED";
    }
    public boolean verify() throws Exception {
        attempts++;
        if (scenario.equals("exception")) throw new IOException("verify failed");
        if (scenario.equals("timeout")) return false;
        return !scenario.equals("delayed") || attempts == 3;
    }
    public void pause() throws Exception {
        pauses++;
        if (scenario.equals("interrupted")) throw new InterruptedException("stopped");
    }
    public void close() { closed = true; }
    public void verified(boolean value) throws Exception {
        if (value && scenario.equals("save-failed")) throw new IOException("save failed");
        ready = value;
    }
    public void configured(boolean value) { configured = value; }
    public void clearPort() { cleared = true; }
    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
    }

    public static void main(String[] arguments) throws Exception {
        RetentionChecks fake = new RetentionChecks(arguments[0]);
        boolean disable = fake.scenario.startsWith("disable");
        fake.configured = disable;
        fake.ready = disable;
        Exception failure = null;
        try { AdbRetention.configure(!disable, fake, fake); }
        catch (Exception error) { failure = error; }
        switch (fake.scenario) {
            case "no-root":
                check(failure != null && fake.commands.isEmpty() && !fake.configured, "root rejected before mutation");
                break;
            case "properties":
                check(failure != null && fake.commands.size() == 1 && fake.attempts == 0, "property failure stops restart");
                check(fake.configured && !fake.ready, "partial setup can be disabled");
                break;
            case "restart":
            case "disable-restart":
                check(failure != null && fake.commands.size() == 2 && fake.attempts == 0, "restart failure");
                check(fake.configured && !fake.ready && !fake.cleared, "failed restart retains recovery control");
                break;
            case "immediate":
            case "delayed":
                check(failure == null && fake.configured && fake.ready && fake.closed, "verified success");
                check(fake.attempts == (fake.scenario.equals("delayed") ? 3 : 1), "bounded retry success");
                check(fake.pauses == fake.attempts, "backoff before attempts");
                break;
            case "timeout":
                check(failure != null && fake.attempts == 8 && fake.pauses == 8, "eight attempts only");
                check(fake.configured && !fake.ready && fake.closed, "unverified is not retained");
                break;
            case "exception":
            case "save-failed":
            case "interrupted":
                check(failure != null && fake.closed && !fake.ready, "cleanup after failure");
                check(fake.attempts <= 1, "fatal errors do not retry");
                break;
            case "disable":
                check(failure == null && !fake.configured && !fake.ready && fake.cleared, "disable clears state");
                check(fake.attempts == 0 && fake.pauses == 0, "disable never connects");
                break;
            default: throw new AssertionError("Unknown scenario");
        }
        System.out.println("PASS retention: " + fake.scenario);
    }
}
