package dev.iqoosu.fileprobe;
import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.json.JSONObject;

/** Independent app-UID read test; never included in the manager APK. */
public final class ProbeActivity extends Activity {
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        JSONObject result=new JSONObject();
        try {
            result.put("pid",android.os.Process.myPid());
            result.put("uid",android.os.Process.myUid());
            for(String target:new String[]{"/system/etc/hosts","/system/etc/event-log-tags"}) {
                byte[] bytes=Files.readAllBytes(Paths.get(target));
                StringBuilder hash=new StringBuilder();
                for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes))hash.append(String.format("%02x",b&255));
                result.put(target,hash.toString());
            }
        } catch(Exception e) {try {result.put("error",e.toString());}catch(Exception ignored) {}}
        try {Files.write(new java.io.File(getFilesDir(),"result.json").toPath(),result.toString().getBytes(StandardCharsets.UTF_8));}catch(Exception ignored) {}
        TextView label=new TextView(this);label.setText(result.toString());setContentView(label);
    }
}
