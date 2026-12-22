package dev.iqoosu.manager.bootstrap;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Length-delimited protocol; bounds apply before allocating or parsing JSON. */
public final class BridgeWire {
    // v2 runs alongside the legacy daemon, whose parked parents must survive.
    public static final int PORT = 38766;
    public static final int LIMIT = 2 * 1024 * 1024;
    public static String read(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(stream);
        int size = in.readInt();
        if (size < 1 || size > LIMIT) throw new IOException("Invalid bridge frame size");
        byte[] bytes = new byte[size]; in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }
    public static void write(OutputStream stream, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 1 || bytes.length > LIMIT) throw new IOException("Bridge response too large");
        DataOutputStream out = new DataOutputStream(stream);
        out.writeInt(bytes.length); out.write(bytes); out.flush();
    }
    public static String nonce() {
        byte[] bytes = new byte[32]; new java.security.SecureRandom().nextBytes(bytes);
        return hex(bytes);
    }
    private static String hex(byte[] bytes) {
        StringBuilder value = new StringBuilder();
        for (byte b : bytes) value.append(String.format("%02x", b & 255));
        return value.toString();
    }
    public static String proof(String token, String nonce) throws IOException {
        if (!nonce.matches("[0-9a-f]{64}")) throw new IOException("Invalid challenge");
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(token.getBytes(StandardCharsets.US_ASCII), "HmacSHA256"));
            return hex(mac.doFinal(("IQOOSU_SERVER_1:" + nonce).getBytes(StandardCharsets.US_ASCII)));
        } catch (java.security.GeneralSecurityException e) { throw new IOException(e); }
    }
    public static boolean authorized(String expected, String supplied) {
        return supplied != null && supplied.matches("[0-9a-f]{64}") &&
            MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), supplied.getBytes(StandardCharsets.US_ASCII));
    }
}
