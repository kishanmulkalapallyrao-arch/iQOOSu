package dev.iqoosu.manager;

import android.app.*;
import android.os.*;
import android.content.*;
import android.webkit.WebView;
import java.lang.reflect.*;
import java.util.concurrent.*;
import org.json.JSONObject;

/** App integration checks. Overlay status may deploy packaged manager helpers;
 * no root exploit, package edits, overlay rules or restarts are triggered. */
public final class AppIntegrationTest extends Instrumentation {
    volatile Activity resumedActivity, createdActivity;
    private boolean overlaysOnly, overlaysBackend, scopeOnly;
    @Override public void callActivityOnResume(Activity activity){super.callActivityOnResume(activity);resumedActivity=activity;}
    @Override public void callActivityOnCreate(Activity activity,Bundle state){super.callActivityOnCreate(activity,state);createdActivity=activity;}
    Activity launch(Class<? extends Activity> type)throws Exception {
        resumedActivity=null;
        getTargetContext().startActivity(new Intent(getTargetContext(),type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        waitFor(()->type.isInstance(resumedActivity),30,"Activity did not resume: "+type.getSimpleName());
        return resumedActivity;
    }
    void progress(String stage){Bundle b=new Bundle();b.putString("stage",stage);sendStatus(0,b);}
    interface Condition {boolean get()throws Exception;}
    static Object field(Object o,String name)throws Exception {Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}
    static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    static void waitFor(Condition c,int seconds,String why)throws Exception {
        long until=SystemClock.elapsedRealtime()+seconds*1000L;
        while(SystemClock.elapsedRealtime()<until){if(c.get())return;Thread.sleep(200);}throw new AssertionError(why);
    }
    String js(WebView web,String script)throws Exception {
        CountDownLatch done=new CountDownLatch(1);String[] value={null};
        runOnMainSync(()->web.evaluateJavascript(script,r->{value[0]=r;done.countDown();}));
        check(done.await(10,TimeUnit.SECONDS),"WebView response timeout");return value[0];
    }
    java.util.Set<String> scope(RootBackend backend)throws Exception {
        Method method=RootBackend.class.getDeclaredMethod("root",String.class,int.class);method.setAccessible(true);
        String output=(String)method.invoke(backend,". /data/adb/iqoosu/android-env.sh; sh /data/adb/modules/zygisk_vector/cli scope ls dev.iqoosu.manager --json; r=$?; echo IQOOSU_RESULT=$r",20);
        org.json.JSONArray data=new JSONObject(output.substring(0,output.lastIndexOf('}')+1)).getJSONArray("data");
        java.util.Set<String> packages=new java.util.TreeSet<>();
        for(int i=0;i<data.length();i++)packages.add(data.getJSONObject(i).getString("APP_PACKAGE"));
        return packages;
    }
    @Override public void onCreate(Bundle args){super.onCreate(args);scopeOnly=args!=null&&"scope".equals(args.getString("suite"));overlaysOnly=args!=null&&"overlays".equals(args.getString("suite"));overlaysBackend=args!=null&&"overlays-backend".equals(args.getString("suite"));start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            if(scopeOnly){
                launch(MainActivity.class);
                progress("Testing opt-in app hook scope against live Vector state");
                RootBackend backend=new RootBackend(getTargetContext(),null,AdbController.get(getTargetContext()).connect(0));
                java.util.Set<String> original=backend.hookApps();
                String fixture="dev.iqoosu.probe";
                check(!original.contains(fixture),"Fixture already selected; choose an unused fixture");
                try{
                    backend.configureHooks();
                    java.util.Set<String> baseline=scope(backend);
                    check(baseline.contains("system")&&baseline.contains("com.vivo.gamecube")&&baseline.contains("com.vivo.musicwidgetmix"),"System/vendor integrations lost");
                    check(!baseline.contains(fixture),"Unselected installed app injected");
                    for(String pkg:new String[]{"net.one97.paytm","in.org.npci.upiapp"})
                        if(!original.contains(pkg))check(!baseline.contains(pkg),"Banking app implicitly injected: "+pkg);
                    backend.setHookApp(fixture,true);
                    check(scope(backend).contains(fixture),"Explicit selection not applied");
                    RootBackend fresh=new RootBackend(getTargetContext(),null,AdbController.get(getTargetContext()).connect(0));
                    fresh.syncHookScope();
                    check(scope(fresh).contains(fixture),"Selection lost on background scope refresh");
                    fresh.setHookApp(fixture,false);fresh.syncHookScope();
                    check(scope(fresh).equals(baseline),"Removal or refresh reintroduced unselected apps");
                }finally{
                    getTargetContext().getSharedPreferences("hook_scope",0).edit().putStringSet("selected_apps",original).commit();
                    backend.configureHooks();
                }
                result.putString("scope","PASS: default excludes unselected apps; explicit add persists; removal survives refresh; system/vendor scopes preserved");
                result.putString("result","PASS");finish(Activity.RESULT_OK,result);return;
            }
            if(overlaysBackend){
                progress("Testing authenticated app backend and installed overlay command");
                RootSession session=AdbController.get(getTargetContext()).connect(0);
                RootBackend backend=new RootBackend(getTargetContext(),null,session);
                JSONObject status=backend.fileOverlays("status");
                check(status.getBoolean("installed")&&status.getBoolean("runtimeSeen"),"Overlay component unavailable: "+status);
                result.putString("overlays","PASS: authenticated app root, packaged payload preparation and production CLI status; UI not tested");
                result.putString("result","PASS");finish(Activity.RESULT_OK,result);return;
            }
            if(overlaysOnly){
                progress("Testing cold File overlays activity without a cached root connection");
                createdActivity=null;
                getTargetContext().startActivity(new Intent(getTargetContext(),FileOverlaysActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                waitFor(()->createdActivity instanceof FileOverlaysActivity,30,"Overlay activity was not created");
                FileOverlaysActivity overlays=(FileOverlaysActivity)createdActivity;
                waitFor(()->!((Boolean)field(overlays,"busy")),45,"Overlay page did not finish loading");
                JSONObject rendered=(JSONObject)field(overlays,"state");
                check(rendered.optBoolean("runtimeSeen"),"App page failed to load production status: "+rendered);
                RootBackend backend=(RootBackend)field(overlays,"backend");
                JSONObject status=backend.fileOverlays("status");
                check(rendered.getJSONArray("rules").length()==status.getJSONArray("rules").length(),"Page rule count differs from backend");
                result.putString("overlays","PASS: cold activity creation, app root, production CLI status and page rule state; visual inspection is separate");
                result.putString("result","PASS");finish(Activity.RESULT_OK,result);return;
            }
            progress("Launching main screen");
            MainActivity main=(MainActivity)launch(MainActivity.class);
            waitFor(()->!((Boolean)field(main,"busy"))&&!((Boolean)field(main,"checkingRoot"))&&"1".equals(StatusCache.ROOT.snapshot().get("ROOT")),90,"Initial root status failed");
            long before=StatusCache.ROOT.revision();
            progress("Testing automatic root retry");
            runOnMainSync(()->StatusCache.ROOT.failed(SystemClock.elapsedRealtime(),false));
            check("0".equals(StatusCache.ROOT.snapshot().get("ROOT")),"Failure not injected");
            waitFor(()->StatusCache.ROOT.revision()>before+1&&"1".equals(StatusCache.ROOT.snapshot().get("ROOT"))&&!StatusCache.ROOT.snapshot().containsKey("STATUS_STALE"),75,"Root did not recover automatically");
            Method scan=MainActivity.class.getDeclaredMethod("portAction",String.class,String[].class);scan.setAccessible(true);
            progress("Testing Keystore inventory");
            runOnMainSync(()->{try{scan.invoke(main,"keystore_viewer",new String[]{"scan"});}catch(Exception e){throw new RuntimeException(e);}});
            waitFor(()->!((Boolean)field(main,"busy")),110,"Keystore scan timeout");
            JSONObject keys=(JSONObject)field(main,"keys");check(keys!=null,"Keystore scan failed: "+field(main,"error"));
            JSONObject summary=keys.getJSONObject("summary");check(summary.getInt("total")>0,"Empty keystore inventory");
            result.putString("rootRetry","Recovered automatically without tapping; no root payload launched");
            result.putString("keystore",summary.optInt("total")+" entries, "+summary.optInt("ready")+" readable; scan completed without runcon error");
            progress("Testing Package Studio screens");
            PackageStudioActivity studio=(PackageStudioActivity)launch(PackageStudioActivity.class);
            WebView web=(WebView)field(studio,"web");
            waitFor(()->"true".equals(js(web,"typeof state!=='undefined'&&!state.busy&&state.packages.length>0")),90,"Package list did not load");
            check("true".equals(js(web,"getComputedStyle(document.getElementById('search')).minHeight==='48px'")),"Package Studio polish CSS did not load");
            result.putString("packages",js(web,"state.packages.length"));
            js(web,"selectPackage('dev.iqoosu.manager');true");
            waitFor(()->"true".equals(js(web,"!state.busy&&state.detail?.name==='dev.iqoosu.manager'")),60,"Package detail failed");
            check("true".equals(js(web,"document.querySelectorAll('.field').length>5")),"No metadata fields");
            js(web,"showTab('signing');true");
            check("true".equals(js(web,"!document.getElementById('signingPanel').hidden&&document.querySelectorAll('#signingFields textarea').length>0")),"Signing editor missing");
            js(web,"showTab('xml');true");check("true".equals(js(web,"document.getElementById('xml').textContent.includes('<package')")),"XML missing");
            js(web,"showTab('dump');document.getElementById('loadDump').click();true");
            waitFor(()->"true".equals(js(web,"!state.busy&&document.getElementById('dump').textContent.length>100")),60,"Android details failed");
            js(web,"showTab('edit');document.getElementById('field-ut').parentElement.querySelector('.field-mode').click();true");
            check("true".equals(js(web,"document.getElementById('modeDialog').open")),"Themed field selector missing");
            js(web,"document.querySelectorAll('#modeOptions button')[1].click();let input=document.getElementById('field-ut');input.value=(BigInt('0x'+input.value)^1n).toString(16);input.dispatchEvent(new Event('input'));document.getElementById('review').click();true");
            waitFor(()->"true".equals(js(web,"!state.busy&&document.getElementById('reviewDialog').open")),60,"Read-only edit preview failed");
            check("true".equals(js(web,"state.preview.changes.ut!==state.preview.previous.ut")),"Preview lost edit");
            js(web,"document.getElementById('reviewDialog').close();window.studioBack();true");
            check("true".equals(js(web,"document.getElementById('confirmDialog').open")),"Unsaved changes prompt missing");
            js(web,"document.getElementById('confirmDialog').close('yes');true");
            waitFor(()->"true".equals(js(web,"state.detail===null")),10,"Back did not restore packages");
            js(web,"document.getElementById('selftest').click();true");
            waitFor(()->"true".equals(js(web,"!state.busy&&document.getElementById('notice').textContent.includes('Checks passed')")),90,"Package selftest failed");
            check("true".equals(js(web,"!state.status.pending&&!state.status.unconfirmed")),"Unexpected transaction queued");
            result.putString("studio","PASS: list, metadata, signing, XML, Android details, themed selector, preview, discard draft, selftest. No edits queued/applied.");
            result.putString("result","PASS");finish(Activity.RESULT_OK,result);
        }catch(Throwable e){result.putString("result","FAIL: "+e.toString()+"; cause="+e.getCause());finish(Activity.RESULT_CANCELED,result);}
    }
}
