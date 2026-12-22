package local.lab.packagestudio;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONObject;

/** Compiled with a copy of Studio whose two file constants point to a test tree. */
public final class PackageStudioFixtureTest {
    static int checks;
    interface Action { void run() throws Exception; }
    static void check(boolean ok,String why) { if(!ok)throw new AssertionError(why);checks++; }
    static void reject(Action action,String text) throws Exception {
        try{action.run();throw new AssertionError("Accepted: "+text);}
        catch(IllegalArgumentException e){check(e.getMessage().contains(text),e.getMessage());}
    }
    static void phase(String value)throws Exception { Files.write(new File(Studio.DB.getParentFile(),"phase").toPath(),value.getBytes(StandardCharsets.UTF_8)); }
    static JSONObject request(String pkg,String key,String value)throws Exception {
        Studio.Node root=Studio.readDB();return new JSONObject().put("package",pkg).put("token",Studio.packageToken(root,Studio.find(root,pkg))).put("changes",new JSONObject().put(key,value));
    }
    static void discard()throws Exception {Files.deleteIfExists(new File(Studio.STATE,"pending.json").toPath());}
    static String dbhash()throws Exception{return Studio.hash(Studio.bytes(Studio.DB));}
    public static void main(String[] args)throws Exception {
        check(Studio.DB.getPath().startsWith("/data/local/tmp/iqoosu-studio-fixture-"),"Test DB escaped fixture");
        check(Studio.STATE.getPath().startsWith(Studio.DB.getParent()),"State escaped fixture");
        Studio.STATE.mkdirs();byte[] original=Studio.bytes(Studio.DB);String originalHash=dbhash();
        check(Studio.selftest().getBoolean("databaseUnchanged"),"Selftest modified DB");
        check(!Studio.restartStatus().getBoolean("active"),"Idle restart status");
        File restartFile=new File(Studio.STATE,"restart.json");
        JSONObject restart=new JSONObject().put("phase","waiting").put("pid",android.system.Os.getpid())
          .put("startTicks",Studio.processStartTicks(android.system.Os.getpid()))
          .put("bootId",new String(Files.readAllBytes(new File("/proc/sys/kernel/random/boot_id").toPath()),StandardCharsets.UTF_8).trim());
        Studio.save(restartFile,restart);
        try(RandomAccessFile locked=new RandomAccessFile(new File(Studio.STATE,"lock"),"rw"); java.nio.channels.FileLock held=locked.getChannel().lock()) {
          check(Studio.restartStatus().getBoolean("active"),"Status blocked behind transaction lock");
        }
        restart.put("startTicks","invalid");Studio.save(restartFile,restart);
        check(Studio.restartStatus().getString("phase").equals("interrupted"),"Reused PID reported active");
        restart.put("phase","completed");Studio.save(restartFile,restart);
        check(!Studio.restartStatus().getBoolean("active"),"Completed restart reported active");
        Files.delete(restartFile.toPath());
        Studio.Node tree=Studio.readDB(),node=Studio.packages(tree).get(0);String pkg=node.attrs.get("name"),old=node.attrs.get("ut");
        String next=Long.toUnsignedString(Long.parseUnsignedLong(old,16)^1L,16);
        phase("online");JSONObject tx=Studio.stage(request(pkg,"ut",next));
        check(dbhash().equals(originalHash),"Stage wrote DB");
        check(Studio.runtimeCheck(tx).getString("status").equals("ready"),"Runtime preflight");
        reject(()->Studio.runtimeCheck(new JSONObject().put("id","wrong")),"changed");
        reject(()->Studio.stage(request(pkg,"ut",next)),"already queued");
        reject(Studio::boot,"early boot");
        phase("server");reject(Studio::boot,"Package Manager");
        phase("process");reject(Studio::boot,"Zygote process");
        phase("secondary");reject(Studio::boot,"Zygote is running");
        phase("offline");File recovery=new File(Studio.DB.getParentFile(),"packages-backup.xml");Files.write(recovery.toPath(),new byte[]{1});
        reject(Studio::boot,"recovery file exists");Files.delete(recovery.toPath());
        JSONObject applied=Studio.boot();check(applied.getString("status").equals("applied-awaiting-boot"),"Apply state");
        check(Studio.find(Studio.readDB(),pkg).attrs.get("ut").equals(next),"Apply lost edit");
        check(!dbhash().equals(originalHash),"Apply was no-op");
        check(Studio.recoveryCheck(tx).getString("status").equals("recovery-ready"),"Recovery preflight");
        reject(()->Studio.recoveryCheck(new JSONObject().put("id","wrong")),"changed");
        File backup=new File(new File(new File(Studio.STATE,"history"),tx.getString("id")),"packages.xml.before");
        byte[] saved=Studio.bytes(backup);Files.write(backup.toPath(),new byte[]{1,2});
        final JSONObject firstTx=tx;
        reject(()->Studio.recoveryCheck(firstTx),"checksum");reject(Studio::rollbackOffline,"checksum");
        check(Studio.find(Studio.readDB(),pkg).attrs.get("ut").equals(next),"Bad backup replaced DB");
        Files.write(backup.toPath(),saved);Studio.rollbackOffline();
        check(dbhash().equals(originalHash),"Rollback did not restore exact bytes");
        check(!new File(Studio.STATE,"unconfirmed.json").exists(),"Recovery marker retained");
        phase("online");tx=Studio.stage(request(pkg,"ut",next));phase("offline");Studio.boot();phase("online");
        check(Studio.confirm().getString("status").equals("applied"),"Confirmation lost edit");
        JSONObject undo=Studio.revert(tx.getString("id"));check(undo.getJSONObject("changes").getString("ut").equals(old),"Undo incorrect");
        phase("offline");Studio.boot();phase("online");Studio.confirm();
        check(Arrays.equals(Studio.encode(Studio.parse(original),false),Studio.encode(Studio.readDB(),false)),"Undo changed unrelated data");
        JSONObject stale=request(pkg,"ut",next);Studio.Node changed=Studio.readDB();Studio.find(changed,pkg).attrs.put("ut","123456");
        Files.write(Studio.DB.toPath(),Studio.encode(changed,true));reject(()->Studio.stage(stale),"changed since");
        Files.write(Studio.DB.toPath(),original);discard();
        check(dbhash().equals(originalHash),"Fixture not restored");
        System.out.println("PASS: "+checks+" fixture checks; staging, stale tokens, IDs, boot guards, checksums, apply, rollback, confirm, undo and signing selftest.");
    }
}
