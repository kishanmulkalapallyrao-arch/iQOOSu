package dev.iqoosu.manager;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.*;
import java.util.*;

final class CaCertificate {
    final X509Certificate cert;
    final String pem, hash, fingerprint;
    CaCertificate(byte[] bytes) throws Exception {
        this(bytes,true);
    }
    private CaCertificate(byte[] bytes,boolean importing) throws Exception {
        if(bytes.length>1048576)throw new IOException("Certificate file is too large");
        String input=new String(bytes,StandardCharsets.US_ASCII);
        if(input.contains("PRIVATE KEY"))throw new IOException("Select a public CA certificate without a private key");
        Collection<? extends java.security.cert.Certificate> all=CertificateFactory.getInstance("X.509").generateCertificates(new ByteArrayInputStream(bytes));
        if(all.size()!=1)throw new IOException("Select one X.509 CA certificate per file");
        cert=(X509Certificate)all.iterator().next();
        if(cert.getBasicConstraints()<0)throw new IOException("This certificate is not a CA");
        if(importing)cert.checkValidity();
        boolean[] usage=cert.getKeyUsage();
        if(usage!=null && (usage.length<6 || !usage[5]))throw new IOException("Certificate cannot sign certificates");
        byte[] digest=MessageDigest.getInstance("MD5").digest(cert.getSubjectX500Principal().getEncoded());
        hash=String.format(Locale.ROOT,"%02x%02x%02x%02x",digest[3]&255,digest[2]&255,digest[1]&255,digest[0]&255);
        pem="-----BEGIN CERTIFICATE-----\n"+Base64.getMimeEncoder(64,new byte[]{10}).encodeToString(cert.getEncoded())+"\n-----END CERTIFICATE-----\n";
        StringBuilder sha=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()))sha.append(String.format(Locale.ROOT,"%02X",b&255));
        fingerprint=sha.toString();
    }
    String description(){return cert.getSubjectX500Principal().getName()+"\nSHA-256: "+fingerprint;}
    String validity(){
        try{cert.checkValidity();return "Valid";}
        catch(CertificateExpiredException e){return "Expired";}
        catch(CertificateNotYetValidException e){return "Not yet valid";}
    }
    static byte[] read(InputStream in) throws IOException {
        if(in==null)throw new IOException("Cannot open certificate");
        try(InputStream source=in; ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[4096];int n;
            while((n=source.read(buf))!=-1){if(out.size()+n>1048576)throw new IOException("Certificate file is too large");out.write(buf,0,n);}
            return out.toByteArray();
        }
    }
    static List<CaCertificate> fromOutput(String output) throws Exception {
        List<CaCertificate> list=new ArrayList<>();
        for(String line:output.split("\n"))if(line.startsWith("CA_PEM="))list.add(new CaCertificate(Base64.getDecoder().decode(line.substring(7).trim()),false));
        return list;
    }
}
