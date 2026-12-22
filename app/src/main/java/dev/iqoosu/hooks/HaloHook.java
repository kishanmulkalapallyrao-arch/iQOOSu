package dev.iqoosu.hooks;

import android.app.Application;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.database.ContentObserver;
import android.os.*;
import android.provider.Settings;
import de.robv.android.xposed.*;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import org.json.*;
import java.lang.reflect.Method;
import java.util.*;

/** Adds exact, explicitly selected packages to the OEM music eligibility gate.
 * Native per-app switches, schedules, power limits and audio processing stay authoritative. */
public final class HaloHook implements IXposedHookLoadPackage {
    private static final String KEY="iqoosu_halo_support";
    private static volatile Set<String> selected=Collections.emptySet();
    private static Context context;
    private static Object service,manager;
    private static Class<?> policy;
    private static boolean ready;
    private static JSONObject state() throws Exception {
        String raw=Settings.Secure.getString(context.getContentResolver(),KEY);
        return raw==null?new JSONObject():new JSONObject(raw);
    }
    private static Set<String> strings(JSONArray a){
        Set<String> out=new TreeSet<>();
        if(a!=null)for(int i=0;i<a.length();i++)out.add(a.optString(i));
        return out;
    }
    private static void reload(){
        try{selected=Collections.unmodifiableSet(strings(state().optJSONArray("apps")));}
        catch(Exception e){selected=Collections.emptySet();XposedBridge.log(e);}
    }
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p){
        try{
            if("android".equals(p.packageName)&&"android".equals(p.processName))installSystem(p.classLoader);
            else if("com.android.settings".equals(p.packageName)&&p.packageName.equals(p.processName)){
                XposedHelpers.findAndHookMethod(Application.class,"attach",Context.class,new XC_MethodHook(){
                    @Override protected void afterHookedMethod(MethodHookParam param){
                        if(ready)return;
                        try{context=(Context)param.args[0];installSettings(p.classLoader);}
                        catch(Throwable e){XposedBridge.log("IQOOSu Halo settings: "+e);}
                    }
                });
            }
        }catch(Throwable e){XposedBridge.log("IQOOSu Halo: "+e);}
    }
    private static void installSystem(ClassLoader loader)throws Exception{
        policy=XposedHelpers.findClass("com.vivo.services.vivolight.AbsSettingManagerUtil",loader);
        Method filter=policy.getDeclaredMethod("filterMediaApp",String.class);
        if(filter.getReturnType()!=boolean.class)throw new IllegalStateException("Halo policy changed");
        XposedBridge.hookMethod(filter,new XC_MethodHook(){
            @Override protected void beforeHookedMethod(MethodHookParam p){
                if(selected.contains(p.args[0]))p.setResult(true);
            }
        });
        Class<?> type=XposedHelpers.findClass("com.vivo.services.vivolight.VivoLightManagerService",loader);
        XposedBridge.hookAllConstructors(type,new XC_MethodHook(){
            @Override protected void afterHookedMethod(MethodHookParam p){
                if(p.hasThrowable()||ready)return;
                try{
                    service=p.thisObject;context=(Context)XposedHelpers.getObjectField(service,"mContext");
                    manager=XposedHelpers.getObjectField(service,"mSettingManagerUtil");reload();
                    register(false);ready=true;
                    XposedBridge.log("IQOOSu Halo runtime ready");
                }catch(Throwable e){XposedBridge.log(e);}
            }
        });
    }
    private static void installSettings(ClassLoader loader)throws Exception{
        Class<?> entry=XposedHelpers.findClass("com.android.settingslib.applications.c$z",loader);
        Method filter=XposedHelpers.findClass("com.vivo.settings.shortcuts.dynamic.utils.a$b",loader).getDeclaredMethod("b",entry);
        if(filter.getReturnType()!=boolean.class)throw new IllegalStateException("Halo app filter changed");
        reload();
        XposedBridge.hookMethod(filter,new XC_MethodHook(){
            @Override protected void beforeHookedMethod(MethodHookParam p){
                ApplicationInfo info=(ApplicationInfo)XposedHelpers.getObjectField(p.args[0],"u");
                if(info!=null&&selected.contains(info.packageName)){
                    XposedHelpers.setObjectField(p.args[0],"B",Integer.valueOf(0));p.setResult(true);
                }
            }
        });
        context.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(KEY),false,new ContentObserver(new Handler(Looper.getMainLooper())){
            @Override public void onChange(boolean self){reload();}
        });
        register(true);ready=true;XposedBridge.log("IQOOSu Halo native app list ready");
    }
    private static void register(boolean settings){
        HandlerThread worker=new HandlerThread("IQOOSuHalo");worker.start();
        context.registerReceiver(new BroadcastReceiver(){
            @Override public void onReceive(Context c,Intent request){
                if(!"halo".equals(request.getStringExtra("mode")))return;
                try{
                    JSONObject result;
                    if(settings){reload();result=new JSONObject().put("native_list",true);}
                    else result=control(request);
                    result.put("ok",true).put("adapter",3).put("pid",android.os.Process.myPid());
                    setResultCode(-1);setResultData(result.toString());
                }catch(Throwable e){setResultCode(1);setResultData("{\"ok\":false,\"error\":"+JSONObject.quote(String.valueOf(e.getMessage()))+"}");}
            }
        },new IntentFilter(VendorHook.ACTION),VendorHook.PERMISSION,new Handler(worker.getLooper()),Context.RECEIVER_EXPORTED);
    }
    @SuppressWarnings("unchecked") private static JSONObject control(Intent request)throws Exception{
        int flag=(Integer)XposedHelpers.callMethod(service,"getMediaAppListFlag");
        if(flag!=0&&flag!=1)throw new IllegalStateException("Monster Halo music is unavailable on this device");
        List<String> before=new ArrayList<>((List<String>)XposedHelpers.callMethod(service,"getMediaAppList"));
        List<String> nativeApps=new ArrayList<>(before);
        JSONObject saved=state();Set<String> apps=strings(saved.optJSONArray("apps")),owned=strings(saved.optJSONArray("owned"));
        String op=request.getStringExtra("operation"),pkg=request.getStringExtra("package");
        if("add".equals(op)||"remove".equals(op)){
            if(pkg==null||pkg.length()>255||!pkg.matches("[a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+"))throw new IllegalArgumentException("Invalid package");
            if("add".equals(op)){
                ApplicationInfo app=context.getPackageManager().getApplicationInfo(pkg,0);
                if(!app.enabled)throw new IllegalArgumentException("Enable this app before adding it");
                if(!apps.contains(pkg)&&apps.size()>=200)throw new IllegalArgumentException("Maximum 200 custom apps");
                apps.add(pkg);String token="m:"+pkg+":"+app.uid;
                if(flag==0&&!nativeApps.contains(token)){nativeApps.add(token);owned.add(token);}
            }else{
                apps.remove(pkg);
                for(String token:new ArrayList<>(owned))if(token.startsWith("m:"+pkg+":")){nativeApps.remove(token);owned.remove(token);}
            }
            String old=Settings.Secure.getString(context.getContentResolver(),KEY);
            String next=new JSONObject().put("apps",new JSONArray(apps)).put("owned",new JSONArray(owned)).toString();
            if(!Settings.Secure.putString(context.getContentResolver(),KEY,next))throw new IllegalStateException("Could not save Halo apps");
            reload();
            try{
                if(!nativeApps.equals(before))XposedHelpers.callMethod(service,"setMediaAppList",flag,nativeApps);
                if(flag==0&&!nativeApps.equals(XposedHelpers.callMethod(service,"getMediaAppList")))throw new IllegalStateException("Halo native selection verification failed");
            }catch(Throwable e){Settings.Secure.putString(context.getContentResolver(),KEY,old);reload();XposedHelpers.callMethod(service,"setMediaAppList",flag,before);throw new IllegalStateException("Could not update Halo selection",e);}
        }else if(!"status".equals(op))throw new IllegalArgumentException("Unknown Halo operation");
        JSONArray enabled=new JSONArray();
        for(String name:apps){
            if(!Boolean.TRUE.equals(XposedHelpers.callStaticMethod(policy,"filterMediaApp",name)))throw new IllegalStateException("Halo audio eligibility verification failed");
            try{int uid=context.getPackageManager().getApplicationInfo(name,0).uid;
                if(Boolean.TRUE.equals(XposedHelpers.callMethod(manager,"checkMediaSupport",name,uid)))enabled.put(name);
            }catch(android.content.pm.PackageManager.NameNotFoundException ignored){}
        }
        return new JSONObject().put("apps",new JSONArray(apps)).put("enabled_apps",enabled).put("native_apps",new JSONArray(nativeApps)).put("list_mode",flag)
            .put("verified",true).put("music_enabled",XposedHelpers.callMethod(manager,"getSettingMusicToggle"))
            .put("halo_enabled",XposedHelpers.callMethod(manager,"getSettingMainToggle"));
    }
}
