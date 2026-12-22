package dev.iqoosu.hooks;

import android.app.Application;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import de.robv.android.xposed.*;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import org.json.*;
import java.util.*;

/** Firmware-specific adapters. The receiver accepts only this manager's signature. */
public final class VendorHook implements IXposedHookLoadPackage {
    public static final String ACTION="dev.iqoosu.manager.VENDOR_CONTROL";
    public static final String PERMISSION="dev.iqoosu.manager.permission.VENDOR_CONTROL";
    public static final String MUSIC="com.vivo.musicwidgetmix",GAME="com.vivo.gamecube";
    private static Context context;
    private static boolean registered;
    private static Class<?> lists;
    private static int hooks;
    private static PlayerSources playerSources;
    private static String compatibility="Waiting for application";
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p){
        boolean music=MUSIC.equals(p.packageName)&&MUSIC.equals(p.processName);
        boolean game=GAME.equals(p.packageName)&&(GAME+":daemon").equals(p.processName);
        if(!music&&!game)return;
        XposedHelpers.findAndHookMethod(Application.class,"attach",Context.class,new XC_MethodHook(){
            @Override protected void afterHookedMethod(MethodHookParam param){
                if(registered)return;
                context=(Context)param.args[0];
                try{
                    long version=context.getPackageManager().getPackageInfo(p.packageName,0).getLongVersionCode();
                    if(version!=(music?170120:1500702))compatibility="Unsupported firmware app version: "+version;
                    else if(music){installLists(p.classLoader);playerSources=new PlayerSources(context,p.classLoader);playerSources.install();compatibility=hooks==3?"Ready":"Media hooks incomplete";}
                    else compatibility="Ready";
                    HandlerThread thread=new HandlerThread("IQOOSuVendor");thread.start();
                    context.registerReceiver(new BroadcastReceiver(){
                        @Override public void onReceive(Context c,Intent request){
                            try{
                                if(!"Ready".equals(compatibility))throw new IllegalStateException(compatibility);
                                JSONObject result=music?media(request):games(request);
                                result.put("ok",true).put("pid",android.os.Process.myPid()).put("version",version).put("adapter",2);
                                setResultCode(-1);setResultData(result.toString());
                            }catch(Throwable e){setResultCode(1);setResultData("{\"ok\":false,\"error\":"+JSONObject.quote(String.valueOf(e.getMessage()))+"}");}
                        }
                    },new IntentFilter(ACTION),PERMISSION,new Handler(thread.getLooper()),Context.RECEIVER_EXPORTED);
                    registered=true;
                    XposedBridge.log("IQOOSu vendor adapter: "+p.processName+" "+compatibility);
                }catch(Throwable e){XposedBridge.log(e);}
            }
        });
    }
    private static android.content.SharedPreferences prefs(){return context.getSharedPreferences("iqoosu-media-support",0);}
    private static Set<String> selected(String key){return new TreeSet<>(prefs().getStringSet(key,Collections.emptySet()));}
    private static void installLists(ClassLoader loader)throws Exception{
        lists=XposedHelpers.findClass("b7.i0",loader);
        for(String method:new String[]{"c","f","g"}){
            java.lang.reflect.Method target=lists.getDeclaredMethod(method);
            if(!List.class.isAssignableFrom(target.getReturnType()))throw new IllegalStateException("Media list signature changed");
            XposedBridge.hookMethod(target,new XC_MethodHook(){
                @Override protected void afterHookedMethod(MethodHookParam p){
                    if(p.hasThrowable()||!(p.getResult() instanceof List))return;
                    ArrayList<Object> copy=new ArrayList<>((List<?>)p.getResult());
                    Set<String> custom=selected(method.equals("c")?"player":"island");
                    if(method.equals("g")){for(String pkg:custom)if(!copy.contains(pkg))copy.add(pkg);}else copy.removeAll(custom);
                    p.setResult(copy);
                }
            });hooks++;
        }
    }
    private static String packageArg(Intent request)throws Exception{
        String pkg=request.getStringExtra("package");
        if(pkg==null||!pkg.matches("[a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+")||pkg.length()>255)throw new IllegalArgumentException("Invalid package");
        if(!"remove".equals(request.getStringExtra("operation")))context.getPackageManager().getApplicationInfo(pkg,0);
        return pkg;
    }
    private static JSONObject media(Intent request)throws Exception{
        String mode=request.getStringExtra("mode"),op=request.getStringExtra("operation");
        if(!"player".equals(mode)&&!"island".equals(mode))throw new IllegalArgumentException("Unknown media mode");
        Set<String> values=selected(mode);
        if("add".equals(op)||"remove".equals(op)){
            String pkg=packageArg(request);if("add".equals(op))values.add(pkg);else values.remove(pkg);
            if(values.size()>200)throw new IllegalArgumentException("Maximum 200 custom apps");
            if(!prefs().edit().putStringSet(mode,values).commit())throw new IllegalStateException("Could not save media support");
        }else if(!"status".equals(op))throw new IllegalArgumentException("Unknown operation");
        Object singleton=XposedHelpers.callStaticMethod(lists,"e");
        List<?> allowed=(List<?>)XposedHelpers.callMethod(singleton,"g");
        List<?> excluded=(List<?>)XposedHelpers.callMethod(singleton,mode.equals("player")?"c":"f");
        for(String pkg:values)if(excluded.contains(pkg)||mode.equals("island")&&!allowed.contains(pkg))throw new IllegalStateException("Media list verification failed");
        return new JSONObject().put("apps",new JSONArray(values)).put("hooks",hooks).put("verified",true).put("native_sources",playerSources.status());
    }
    private static TreeSet<String> gameList()throws Exception{
        TreeSet<String> out=new TreeSet<>();
        try(Cursor cursor=context.getContentResolver().query(Uri.parse("content://com.vivo.gamecube.provider/support_game"),new String[]{"package_name"},null,null,null)){
            if(cursor==null)throw new IllegalStateException("Game Space provider returned no cursor");
            while(cursor.moveToNext())out.add(cursor.getString(0));
        }return out;
    }
    private static JSONObject games(Intent request)throws Exception{
        String op=request.getStringExtra("operation");TreeSet<String> current=gameList();
        Uri uri=Uri.parse("content://com.vivo.gamecube.provider/support_game");
        if("add".equals(op)||"remove".equals(op)){
            String pkg=packageArg(request);
            if("add".equals(op)&&!current.contains(pkg)){
                ContentValues value=new ContentValues();value.put("package_name",pkg);
                if(context.getContentResolver().insert(uri,value)==null)throw new IllegalStateException("Game Space rejected the app");
            }else if("remove".equals(op))context.getContentResolver().delete(uri,"package_name=?",new String[]{pkg});
            current=gameList();if(current.contains(pkg)!=op.equals("add"))throw new IllegalStateException("Game Space verification failed");
        }else if(!"status".equals(op))throw new IllegalArgumentException("Unknown operation");
        return new JSONObject().put("apps",new JSONArray(current)).put("verified",true);
    }
}
