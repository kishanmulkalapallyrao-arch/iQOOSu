import dev.iqoosu.manager.bootstrap.RootService;
import org.json.JSONObject;

/** Uses existing root only; the prepared flag is cleared before any start. */
public final class RootSetupTest {
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static JSONObject waitDone(RootService service) throws Exception {
        long deadline = System.currentTimeMillis() + 70000;
        JSONObject state;
        do { Thread.sleep(100); state = new JSONObject(service.status()); }
        while (state.optBoolean("busy") && System.currentTimeMillis() < deadline);
        require(!state.optBoolean("busy"), "Setup timed out: " + service.logs());
        return state;
    }
    public static void main(String[] args) {
        try {
            RootService missing = new RootService();
            require(missing.prepare("/data/local/tmp/no-such-iqoosu-test.apk").startsWith("Prepare failed"), "Missing APK accepted");
            require(missing.startRoot().startsWith("Existing root found."), "Test requires working root");
            JSONObject failed = waitDone(missing);
            require(failed.optBoolean("root") && failed.optString("appAccess").equals("failed"), "Repair failure hid root status");
            System.out.println("MISSING_HELPERS_REPORTED_OK");
            RootService service = new RootService();
            String prepared = service.prepare(args[0]);
            require(new JSONObject(service.status()).optBoolean("prepared"), prepared);
            // A lost root connection must never launch a payload during this test.
            java.lang.reflect.Field flag = RootService.class.getDeclaredField("prepared");
            flag.setAccessible(true); flag.setBoolean(service, false);
            for (int run = 1; run <= 2; run++) {
                require(service.startRoot().startsWith("Existing root found."), "Existing root unavailable");
                if (new JSONObject(service.status()).optBoolean("busy")) {
                    require(service.startRoot().equals("Another operation is running."), "Duplicate start allowed");
                }
                JSONObject status = waitDone(service);
                require(status.optBoolean("root") && status.optString("appAccess").equals("ready")
                    && status.optString("error").isEmpty(), status + "\n" + service.logs());
                String output = service.command("id; getenforce; echo ROOT_SETUP_COMMAND_OK");
                require(output.contains("uid=0(root)") && output.contains("ROOT_SETUP_COMMAND_OK"), output);
                System.out.println("ROOT_SETUP_PASS=" + run);
                System.out.println(status);
            }
            require(!service.logs().contains("Exploit attempt") && !missing.logs().contains("Exploit attempt"), "Unexpected root attempt");
            require(new JSONObject(service.executeRoot("id", 0)).has("error"), "Invalid timeout accepted");
            JSONObject bridge = new JSONObject(service.executeRoot("id; getenforce; echo IQOOSU_RESULT=0", 8));
            require(!bridge.has("error") && bridge.getString("output").contains("uid=0(root)"), "Bridge root failed: " + bridge);
            JSONObject failure = new JSONObject(service.executeRoot("false; echo IQOOSU_RESULT=$?", 8));
            require(failure.getString("output").contains("IQOOSU_RESULT=1"), "Child failure lost");
            JSONObject large = new JSONObject(service.executeRoot("echo OUTPUT_HEAD; head -c 300000 /dev/zero | tr '\\000' x; echo; echo IQOOSU_RESULT=0", 8));
            String bounded = large.getString("output");
            require(bounded.startsWith("OUTPUT_HEAD") && bounded.contains("IQOOSU_RESULT=0") && bounded.length() < 270000,
                "Large output lost head/tail or exceeded Binder budget");
            JSONObject timeout = new JSONObject(service.executeRoot("sleep 3", 1));
            require(timeout.optString("error").contains("timed out"), "Timeout not reported");
            require(new JSONObject(service.executeRoot("echo AFTER_TIMEOUT", 5)).optString("output").contains("AFTER_TIMEOUT"),
                "Timeout broke subsequent commands");
            System.out.println("ROOT_BRIDGE_TESTS_OK");
            System.out.println(service.logs());
            System.out.println("ROOT_SETUP_TESTS_OK");
            System.exit(0);
        } catch (Throwable error) { error.printStackTrace(); System.exit(1); }
    }
}
