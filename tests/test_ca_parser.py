"""Run the real Java CA parser against generated public-certificate fixtures.

Requires JDK and Python cryptography. All test material stays in build/ca-tests.
"""
import datetime as dt
import pathlib
import subprocess

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID

ROOT = pathlib.Path(__file__).resolve().parents[1]
OUT = ROOT / 'build/ca-tests'
OUT.mkdir(parents=True, exist_ok=True)
key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
now = dt.datetime.now(dt.timezone.utc)


def certificate(ca=True, expired=False, signing=True):
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, 'IQOOSu parser test')])
    return (x509.CertificateBuilder().subject_name(name).issuer_name(name)
            .public_key(key.public_key()).serial_number(x509.random_serial_number())
            .not_valid_before(now - dt.timedelta(days=10))
            .not_valid_after(now + dt.timedelta(days=-1 if expired else 10))
            .add_extension(x509.BasicConstraints(ca=ca, path_length=None), critical=True)
            .add_extension(x509.KeyUsage(True, False, False, False, False,
                                        signing, signing, None, None), critical=True)
            .sign(key, hashes.SHA256()))


valid = certificate()
pem = valid.public_bytes(serialization.Encoding.PEM)
fixtures = {
    'valid.pem': pem,
    'valid.der': valid.public_bytes(serialization.Encoding.DER),
    'leaf.pem': certificate(ca=False).public_bytes(serialization.Encoding.PEM),
    'expired.pem': certificate(expired=True).public_bytes(serialization.Encoding.PEM),
    'no-sign.pem': certificate(signing=False).public_bytes(serialization.Encoding.PEM),
    'multiple.pem': pem + pem,
    'private.pem': pem + b'-----BEGIN PRIVATE KEY-----\n',
    'oversize.pem': b'x' * 1048577,
    'invalid.pem': b'not a certificate',
}
for name, data in fixtures.items():
    (OUT / name).write_bytes(data)

harness = OUT / 'CaParserTest.java'
harness.write_text('''package dev.iqoosu.manager;
import java.nio.file.*;
import java.io.*;
import java.util.*;
public class CaParserTest {
    public static void main(String[] args) throws Exception {
        Path dir=Paths.get(args[0]);
        CaCertificate pem=new CaCertificate(Files.readAllBytes(dir.resolve("valid.pem")));
        CaCertificate der=new CaCertificate(Files.readAllBytes(dir.resolve("valid.der")));
        if(!pem.fingerprint.equals(der.fingerprint) || !pem.hash.equals(der.hash))
            throw new AssertionError("PEM/DER mismatch");
        for(String name:Arrays.asList("leaf.pem","expired.pem","no-sign.pem",
                "multiple.pem","private.pem","oversize.pem","invalid.pem")) {
            boolean rejected=false;
            try {new CaCertificate(Files.readAllBytes(dir.resolve(name)));}
            catch(Exception expected) {rejected=true;}
            if(!rejected)throw new AssertionError("Accepted "+name);
        }
        byte[] expired=Files.readAllBytes(dir.resolve("expired.pem"));
        if(CaCertificate.fromOutput("CA_PEM="+Base64.getEncoder().encodeToString(expired)).size()!=1)
            throw new AssertionError("Expired stored certificate cannot be displayed");
        if(!CaCertificate.fromOutput("CA_PEM="+Base64.getEncoder().encodeToString(expired)).get(0).validity().equals("Expired") || !pem.validity().equals("Valid"))throw new AssertionError("Validity label");
        boolean rejected=false;
        try {CaCertificate.read(new ByteArrayInputStream(new byte[1048577]));}
        catch(IOException expected) {rejected=true;}
        if(!rejected)throw new AssertionError("Unbounded stream accepted");
        System.out.println("PASS: PEM/DER, 7 invalid inputs, expired stored CA, bounded stream");
    }
}
''', encoding='utf-8')
source = ROOT / 'app/src/main/java/dev/iqoosu/manager/CaCertificate.java'
subprocess.run(['javac', '-d', str(OUT), str(source), str(harness)], check=True)
subprocess.run(['java', '-cp', str(OUT), 'dev.iqoosu.manager.CaParserTest', str(OUT)], check=True)
