package dev.iqoosu.manager.bootstrap;

import android.system.Os;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.util.concurrent.*;
import org.json.JSONObject;

/** Detached shell process. Its lifetime is independent of the UI and adbd. */
public final class BridgeMain {
    public static void main(String[] args) throws Exception {
        if (Os.getuid() != 2000 || args.length != 1) throw new IOException("ADB shell identity required");
        File credentials = new File(args[0]);
        if (credentials.length() > 256) throw new IOException("Invalid bridge credentials");
        String token = new String(Files.readAllBytes(credentials.toPath()), java.nio.charset.StandardCharsets.US_ASCII).trim();
        if (!token.matches("[0-9a-f]{64}")) throw new IOException("Invalid bridge credentials");
        try (ServerSocket server = new ServerSocket()) {
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress("127.0.0.1", BridgeWire.PORT), 16);
            RootService service = new RootService();
            ThreadPoolExecutor clients = new ThreadPoolExecutor(12, 12, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(16));
            clients.allowCoreThreadTimeOut(true);
            while (true) {
                Socket socket = server.accept(); socket.setSoTimeout(5000);
                try { clients.execute(() -> handle(socket, token, service)); }
                catch (RejectedExecutionException e) { socket.close(); }
            }
        }
    }
    private static void handle(Socket socket, String token, RootService service) {
        try (Socket client = socket) {
            String challenge = BridgeWire.read(client.getInputStream());
            BridgeWire.write(client.getOutputStream(), BridgeWire.proof(token, challenge));
            JSONObject request = new JSONObject(BridgeWire.read(client.getInputStream()));
            if (!BridgeWire.authorized(token, request.optString("token"))) return;
            String value;
            switch (request.getString("method")) {
                case "ping": value = "IQOOSU_ADB_2"; break;
                case "prepare": value = service.prepare(request.getString("apk")); break;
                case "status": value = service.status(); break;
                case "startRoot": value = service.startRoot(); break;
                case "logs": value = service.logs(); break;
                case "executeRoot": value = service.executeRoot(request.getString("command"), request.getInt("seconds")); break;
                default: throw new IOException("Unknown bridge method");
            }
            BridgeWire.write(client.getOutputStream(), new JSONObject().put("value", value).toString());
        } catch (Exception ignored) { /* Never log credentials or command contents. */ }
    }
}
