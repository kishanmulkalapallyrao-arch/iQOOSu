package dev.iqoosu.manager;

import android.security.keystore.*;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.*;
import org.json.*;

final class SigningSelfTest {
    static String run(RootBackend backend) {
        StringBuilder report=new StringBuilder();
        for(String kind:new String[]{"EC","RSA"}) {
            String alias="IQOOSu.test."+java.util.UUID.randomUUID();
            boolean created=false;
            try {
                KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
                KeyPairGenerator generator=KeyPairGenerator.getInstance(kind,"AndroidKeyStore");
                KeyGenParameterSpec.Builder spec=new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN|KeyProperties.PURPOSE_VERIFY).setDigests("SHA-256");
                if(kind.equals("RSA"))spec.setKeySize(2048).setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1);
                generator.initialize(spec.build());KeyPair pair=generator.generateKeyPair();created=true;
                String algorithm=kind.equals("EC")?"SHA256withECDSA":"SHA256withRSA";
                byte[] data="IQOOSu controlled signing test\nUTF-8: \u2713".getBytes(StandardCharsets.UTF_8);
                Signature verifier=Signature.getInstance(algorithm);
                verifier.initSign(pair.getPrivate());verifier.update(data);byte[] nativeSig=verifier.sign();
                verifier.initVerify(pair.getPublic());verifier.update(data);
                if(!verifier.verify(nativeSig))throw new Exception("Native verification failed");
                JSONArray entries=backend.port("keystore_viewer","scan").getJSONArray("keys");String id=null;
                for(int i=0;i<entries.length();i++){JSONObject e=entries.getJSONObject(i);if(alias.equals(e.optString("alias"))&&e.optLong("namespace")==android.os.Process.myUid()){id=e.getString("id");break;}}
                if(id==null)throw new Exception("Scanner did not find the test key");
                JSONObject result=backend.port("keystore_viewer","sign",id,Base64.encodeToString(data,Base64.NO_WRAP),algorithm);
                byte[] signature=StatusCodec.hexSignature(result.getString("signature"));
                verifier.initVerify(pair.getPublic());verifier.update(data);
                if(!verifier.verify(signature))throw new Exception("Ported signature verification failed");
                verifier.initVerify(pair.getPublic());verifier.update("wrong message".getBytes(StandardCharsets.UTF_8));
                if(verifier.verify(signature))throw new Exception("Tampered message accepted");
                report.append(kind+": PASS (native + ported, tamper rejected)\n");
            }catch(Exception e){report.append(kind+": FAIL: "+e.getMessage()+"\n");}
            finally{if(created)try{KeyStore s=KeyStore.getInstance("AndroidKeyStore");s.load(null);s.deleteEntry(alias);if(s.containsAlias(alias))throw new Exception("Key remains");report.append("Temporary "+kind+" key removed.\n");}catch(Exception e){report.append("Cleanup failed for "+alias+": "+e.getMessage()+"\n");}}
        }
        return report+"\nOther keys may require authentication or unavailable wrapping keys.";
    }
}
