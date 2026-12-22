package dev.iqoosu.probe;

import java.nio.file.Files;
import java.nio.file.Paths;
import org.json.JSONObject;

final class MountSnapshot {
    static String capture() {
        JSONObject j=new JSONObject();
        try {
            j.put("pid",android.os.Process.myPid());
            j.put("uid",android.os.Process.myUid());
            j.put("context",new String(Files.readAllBytes(Paths.get("/proc/self/attr/current"))).trim());
            j.put("mountinfo",new String(Files.readAllBytes(Paths.get("/proc/self/mountinfo"))));
            j.put("su",Files.exists(Paths.get("/apex/com.android.virt/bin/su")));
            j.put("sux",Files.exists(Paths.get("/apex/com.android.virt/bin/sux")));
            j.put("compatSu",Files.isExecutable(Paths.get("/system/xbin/su")));
            try {
                Process client=new ProcessBuilder("/system/xbin/su","-c","id").redirectErrorStream(true).start();
                if(!client.waitFor(3,java.util.concurrent.TimeUnit.SECONDS)){client.destroyForcibly();j.put("rootResult","timeout");}
                else {j.put("rootExit",client.exitValue());j.put("rootResult",new String(client.getInputStream().readAllBytes()));}
            }catch(Exception denied){j.put("rootResult",denied.toString());}
            j.put("stockExecutable",Files.isExecutable(Paths.get("/apex/com.android.virt/bin/virtualizationservice")));
            org.json.JSONArray exposed=new org.json.JSONArray();
            int readable=0;
            String[] processes=new java.io.File("/proc").list();
            if(processes!=null)for(String pid:processes) {
                if(!pid.matches("[0-9]+"))continue;
                try {
                    String table=new String(Files.readAllBytes(Paths.get("/proc/"+pid+"/mountinfo")));
                    readable++;
                    for(String line:table.split("\n"))if(line.contains("/adb/iqoosu/sux-bridge/")) {
                        JSONObject hit=new JSONObject();hit.put("pid",Integer.parseInt(pid));hit.put("mount",line);exposed.put(hit);
                    }
                }catch(Exception denied){}
            }
            j.put("readableProcesses",readable);j.put("visibleRootMounts",exposed);
        } catch(Exception e) { try {j.put("error",e.toString());}catch(Exception ignored){} }
        return j.toString();
    }
}
