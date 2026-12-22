package dev.iqoosu.manager;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.math.BigInteger;
import java.security.*;
import java.security.cert.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;
import javax.security.auth.x500.X500Principal;
import org.bouncycastle.cert.jcajce.*;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import io.github.muntashirakon.adb.AbsAdbConnectionManager;

/** Persistent RSA identity shared by wireless TLS and authenticated legacy ADB. */
final class AdbIdentity extends AbsAdbConnectionManager {
    private PrivateKey key;
    private java.security.cert.Certificate certificate;
    AdbIdentity(Context context) throws Exception {
        AtomicFile storage = new AtomicFile(new File(context.getNoBackupFilesDir(), "adb-identity.bin"));
        if (storage.getBaseFile().exists()) {
            try (DataInputStream in = new DataInputStream(storage.openRead())) {
                key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(readBlob(in)));
                certificate = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(readBlob(in)));
            }
        } else {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair(); key = pair.getPrivate();
            long now = System.currentTimeMillis();
            X500Principal name = new X500Principal("CN=IQOOSu");
            certificate = new JcaX509CertificateConverter().getCertificate(new JcaX509v3CertificateBuilder(name,
                new BigInteger(128, new SecureRandom()).abs(), new Date(now - 86400000L),
                new Date(now + 10L * 365 * 86400000L), name, pair.getPublic())
                .build(new JcaContentSignerBuilder("SHA256withRSA").build(key)));
            FileOutputStream stream = storage.startWrite();
            try {
                DataOutputStream out = new DataOutputStream(stream);
                writeBlob(out, key.getEncoded()); writeBlob(out, certificate.getEncoded()); out.flush();
                storage.finishWrite(stream);
            } catch (Exception e) { storage.failWrite(stream); throw e; }
        }
        setApi(android.os.Build.VERSION.SDK_INT);
        setTimeout(8, java.util.concurrent.TimeUnit.SECONDS);
        setThrowOnUnauthorised(true);
    }
    private static byte[] readBlob(DataInputStream in) throws IOException {
        int size = in.readInt(); if (size < 1 || size > 16384) throw new IOException("Invalid ADB identity");
        byte[] value = new byte[size]; in.readFully(value); return value;
    }
    private static void writeBlob(DataOutputStream out, byte[] value) throws IOException { out.writeInt(value.length); out.write(value); }
    @Override protected PrivateKey getPrivateKey() { return key; }
    @Override protected java.security.cert.Certificate getCertificate() { return certificate; }
    @Override protected String getDeviceName() { return "IQOOSu"; }
}
