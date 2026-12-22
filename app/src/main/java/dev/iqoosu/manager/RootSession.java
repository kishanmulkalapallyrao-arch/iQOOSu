package dev.iqoosu.manager;

import dev.iqoosu.manager.bootstrap.BridgeWire;
import java.io.IOException;
import java.net.*;
import org.json.JSONObject;

/** Independent sockets allow terminal cancellation while another command waits. */
final class RootSession {
    private final String token;
    RootSession(String token) { this.token = token; }
    private String call(JSONObject request, int timeout) throws Exception {
        request.put("token", token);
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", BridgeWire.PORT), 1500);
            socket.setSoTimeout(timeout);
            String challenge = BridgeWire.nonce();
            BridgeWire.write(socket.getOutputStream(), challenge);
            if (!BridgeWire.authorized(BridgeWire.proof(token, challenge), BridgeWire.read(socket.getInputStream())))
                throw new IOException("Cannot authenticate IQOOSu service");
            BridgeWire.write(socket.getOutputStream(), request.toString());
            return new JSONObject(BridgeWire.read(socket.getInputStream())).getString("value");
        }
    }
    private JSONObject method(String name) throws Exception { return new JSONObject().put("method", name); }
    boolean alive() { try { return call(method("ping"), 2500).equals("IQOOSU_ADB_2"); } catch (Exception e) { return false; } }
    String prepare(String apk) throws Exception { return call(method("prepare").put("apk", apk), 30000); }
    String startRoot() throws Exception { return call(method("startRoot"), 15000); }
    String status() throws Exception { return call(method("status"), 5000); }
    String logs() throws Exception { return call(method("logs"), 5000); }
    String executeRoot(String command, int seconds) throws Exception {
        if (seconds < 1 || seconds > 180) throw new IOException("Invalid root command timeout");
        return call(method("executeRoot").put("command", command).put("seconds", seconds), (seconds + 5) * 1000);
    }
}
