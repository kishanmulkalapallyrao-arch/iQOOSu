import dev.iqoosu.manager.bootstrap.BridgeWire;
import java.io.*;

public final class BridgeWireTest {
    interface Checked { void run() throws Exception; }
    static void reject(Checked action) throws Exception {
        try { action.run(); } catch (IOException expected) { return; }
        throw new AssertionError("Invalid input accepted");
    }
    public static void main(String[] args) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        String message = "UTF-8: \u2603\nroot status";
        BridgeWire.write(bytes, message);
        assert message.equals(BridgeWire.read(new ByteArrayInputStream(bytes.toByteArray())));
        for (int length : new int[]{-1, 0, BridgeWire.LIMIT + 1}) {
            bytes.reset(); new DataOutputStream(bytes).writeInt(length);
            byte[] input = bytes.toByteArray();
            reject(() -> BridgeWire.read(new ByteArrayInputStream(input)));
        }
        reject(() -> BridgeWire.read(new ByteArrayInputStream(new byte[]{0,0,0,4,1})));
        reject(() -> BridgeWire.write(new ByteArrayOutputStream(), ""));
        String token = BridgeWire.nonce(), other = BridgeWire.nonce(), nonce = BridgeWire.nonce();
        String proof = BridgeWire.proof(token, nonce);
        assert BridgeWire.authorized(proof, BridgeWire.proof(token, nonce));
        assert !BridgeWire.authorized(proof, BridgeWire.proof(other, nonce));
        assert !BridgeWire.authorized(proof, BridgeWire.proof(token, BridgeWire.nonce()));
        assert !BridgeWire.authorized(token, null);
        assert !BridgeWire.authorized(token, "");
        reject(() -> BridgeWire.proof(token, "bad challenge"));
        System.out.println("PASS: UTF-8 framing, size limits, truncation, authentication, wrong key, replay challenge");
    }
}
