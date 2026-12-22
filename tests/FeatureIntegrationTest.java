package dev.iqoosu.manager;
import android.app.*;
import android.os.*;
import org.json.*;
import java.util.*;

/** Explicit reversible feature checks against production backend methods. */
public final class FeatureIntegrationTest extends Instrumentation {
    String suite,haloOp,haloPackage;
    void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
    void progress(String detail){Bundle b=new Bundle();b.putString("stage",detail);sendStatus(0,b);}
    @Override public void onCreate(Bundle args){super.onCreate(args);suite=args.getString("suite","vendor");haloOp=args.getString("operation","status");haloPackage=args.getString("package","dev.iqoosu.probe");start();}
    boolean contains(JSONArray a,String s){for(int i=0;i<a.length();i++)if(s.equals(a.optString(i)))return true;return false;}
    @Override public void onStart(){Bundle result=new Bundle();try{
        RootBackend backend=new RootBackend(getTargetContext(),null,suite.equals("vendor")||suite.equals("halo")?null:AdbController.get(getTargetContext()).connect(0));
        runOnMainSync(()->getTargetContext().startActivity(new android.content.Intent(getTargetContext(),MainActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)));
        if(suite.equals("halo")){
            if(haloOp.equals("cycle")){
                JSONObject before=VendorBridge.request(getTargetContext(),"halo","status","");
                check(!contains(before.getJSONArray("apps"),haloPackage),"Fixture already selected");
                try{
                    JSONObject added=VendorBridge.request(getTargetContext(),"halo","add",haloPackage);
                    check(contains(added.getJSONArray("apps"),haloPackage)&&contains(added.getJSONArray("enabled_apps"),haloPackage),"Runtime eligibility or native switch missing: "+added);
                    progress("Halo add: "+added);
                }finally{
                    JSONObject removed=VendorBridge.request(getTargetContext(),"halo","remove",haloPackage);
                    check(removed.getJSONArray("apps").toString().equals(before.getJSONArray("apps").toString()),"Custom selections changed");
                    check(removed.getJSONArray("native_apps").toString().equals(before.getJSONArray("native_apps").toString()),"OEM selections changed");
                    check(removed.getInt("list_mode")==before.getInt("list_mode"),"OEM list mode changed");
                    progress("Halo add/read/remove and OEM restoration PASS");
                }
            }else result.putString("halo",VendorBridge.request(getTargetContext(),"halo",haloOp,haloPackage).toString());
        }else if(suite.equals("vendor")){
            for(String mode:new String[]{"game","player","island"}){
                String pkg="dev.iqoosu.probe";
                JSONObject before=VendorBridge.request(getTargetContext(),mode,"status","");
                check(!contains(before.getJSONArray("apps"),pkg),"Fixture already configured; refusing to overwrite");
                try{
                    JSONObject added=VendorBridge.request(getTargetContext(),mode,"add",pkg);
                    check(added.getBoolean("verified")&&contains(added.getJSONArray("apps"),pkg),"Add failed: "+added);
                    if(mode.equals("player"))check(contains(added.getJSONObject("native_sources").getJSONArray("apps"),pkg),"Native audio catalog missing fixture");
                    check(contains(VendorBridge.request(getTargetContext(),mode,"status","").getJSONArray("apps"),pkg),"Readback failed");
                }finally{
                    JSONObject removed=VendorBridge.request(getTargetContext(),mode,"remove",pkg);
                    check(!contains(removed.getJSONArray("apps"),pkg),"Remove failed");
                    if(mode.equals("player"))check(!contains(removed.getJSONObject("native_sources").getJSONArray("apps"),pkg),"Native audio catalog retained removed fixture");
                    check(removed.getJSONArray("apps").toString().equals(before.getJSONArray("apps").toString()),"Original list changed");
                }progress(mode+": add, live readback, remove, original list restored PASS");
            }
        }else if(suite.equals("device")){
            Map<String,String> status=RootBackend.parse(backend.execute("status"));
            int original="3".equals(status.get("WIFI_MODE"))?1:"4".equals(status.get("WIFI_MODE"))?2:0;
            try{for(int mode:new int[]{1,2,1,0,2}){
                backend.selectWifiMode(mode);Thread.sleep(1500);
                String actual=RootBackend.parse(backend.execute("status")).get("WIFI_MODE");
                check(mode==0?"0".equals(actual)||"1".equals(actual):String.valueOf(mode==1?3:4).equals(actual),"Wi-Fi mode "+mode+": "+actual);
                progress("Wi-Fi "+mode+" readback "+actual+" PASS");
            }}finally{backend.selectWifiMode(original);}
            Map<String,String> before=RootBackend.parse(backend.susfs("status",""));
            try{for(String key:new String[]{"log","avc"})for(String value:new String[]{"0","1"}){
                if(key.equals("avc")&&!"1".equals(before.get("SUSFS_AVC_SUPPORTED")))continue;
                Map<String,String> actual=RootBackend.parse(backend.susfs(key,value));
                check(value.equals(actual.get(key.equals("log")?"SUSFS_LOG":"SUSFS_AVC")),"SUSFS "+key+" readback: "+actual);
            }}finally{backend.susfs("log",before.get("SUSFS_LOG"));backend.susfs("avc",before.get("SUSFS_AVC"));}
            progress("SUSFS supported controls restored PASS");
            String pkg="dev.iqoosu.probe";
            JSONObject display=backend.port("iqoo_spcl","status");
            check(!display.getJSONObject("apps").has(pkg),"Display fixture already exists");
            try{
                backend.port("iqoo_spcl","start");backend.port("iqoo_spcl","add",pkg);
                for(String feature:new String[]{"memc","sr","visual"})for(String v:new String[]{"1","0"}){
                    backend.port("iqoo_spcl","feature",pkg,feature,v);
                    check(backend.port("iqoo_spcl","status").getJSONObject("apps").getJSONObject(pkg).getBoolean(feature)==v.equals("1"),"Display "+feature+" readback");
                }
                backend.port("iqoo_spcl","stop");check(!backend.port("iqoo_spcl","status").getBoolean("enabled"),"Display stop");
            }finally{backend.port("iqoo_spcl","remove",pkg);backend.port("iqoo_spcl",display.getBoolean("enabled")?"start":"stop");}
            progress("Display activation, app add, all three effects, removal and restoration PASS");
        }else if(suite.equals("root")){
            backend.startAppRoot();
            check("1".equals(backend.appRootStatus().get("APP_ROOT_RUNNING")),"Root service stopped");
            backend.termuxShortcut(getTargetContext().getPackageManager().getApplicationInfo("com.termux",0));
            progress("Production root service start and Termux client repair PASS");
        }
        result.putString("result","PASS");finish(Activity.RESULT_OK,result);
    }catch(Throwable error){result.putString("result","FAIL");result.putString("error",android.util.Log.getStackTraceString(error));finish(Activity.RESULT_CANCELED,result);}}
}
