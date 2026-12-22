package dev.iqoosu.hooks;

import android.content.Intent;
import android.os.Bundle;
import android.view.WindowManager;
import java.lang.reflect.Method;
import java.util.Collections;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** App-visible status overrides; never changes the real ADB or accessibility service. */
public final class PrivacyHook implements IXposedHookLoadPackage {
    public static final String PROPERTY = "persist.sys.iqoosu.hooks";
    private static final int ACCESSIBILITY=1, DEVELOPER=2, ADB=4, USB=8, SECURE=16;
    private static final Class<?> PROPS = XposedHelpers.findClass("android.os.SystemProperties", null);
    private static boolean appInstalled, systemInstalled;

    private static boolean on(int flag) {
        try { return (((Integer)XposedHelpers.callStaticMethod(PROPS,"getInt",PROPERTY,0)) & flag)!=0; }
        catch(Throwable ignored) { return false; }
    }
    private static String setting(String key) {
        if (key==null) return null;
        switch(key) {
            case "accessibility_enabled": return on(ACCESSIBILITY)?"0":null;
            case "enabled_accessibility_services": return on(ACCESSIBILITY)?"":null;
            case "development_settings_enabled": return on(DEVELOPER)?"0":null;
            case "adb_enabled": return on(ADB)||on(USB)?"0":null;
            case "adb_wifi_enabled": return on(ADB)?"0":null;
            default: return null;
        }
    }
    private static int hook(Class<?> type,String name,XC_MethodHook callback) {
        try { return XposedBridge.hookAllMethods(type,name,callback).size(); }
        catch(Throwable t) { XposedBridge.log("IQOOSu hooks: "+type.getName()+"."+name+": "+t); return 0; }
    }
    private static Class<?> find(String name,ClassLoader loader) {
        return XposedHelpers.findClassIfExists(name,loader);
    }
    /** Preserve cursor ownership, columns and row order while masking values. */
    private static final class SettingsCursor extends android.database.CursorWrapper {
        private final String uriKey;
        SettingsCursor(android.database.Cursor cursor,String key) { super(cursor);uriKey=key; }
        private String replacement(int column) {
            if(!"value".equals(getColumnName(column)))return null;
            int name=getColumnIndex("name");
            return setting(name>=0?super.getString(name):uriKey);
        }
        @Override public String getString(int c) { String v=replacement(c);return v==null?super.getString(c):v; }
        @Override public int getInt(int c) { String v=replacement(c);return v==null?super.getInt(c):v.isEmpty()?0:Integer.parseInt(v); }
        @Override public long getLong(int c) { String v=replacement(c);return v==null?super.getLong(c):v.isEmpty()?0:Long.parseLong(v); }
        @Override public short getShort(int c) { String v=replacement(c);return v==null?super.getShort(c):(short)(v.isEmpty()?0:Short.parseShort(v)); }
        @Override public float getFloat(int c) { String v=replacement(c);return v==null?super.getFloat(c):v.isEmpty()?0:Float.parseFloat(v); }
        @Override public double getDouble(int c) { String v=replacement(c);return v==null?super.getDouble(c):v.isEmpty()?0:Double.parseDouble(v); }
        @Override public boolean isNull(int c) { return replacement(c)==null && super.isNull(c); }
        @Override public int getType(int c) { return replacement(c)==null?super.getType(c):android.database.Cursor.FIELD_TYPE_STRING; }
        @Override public void copyStringToBuffer(int c,android.database.CharArrayBuffer buffer) {
            String v=replacement(c);if(v==null){super.copyStringToBuffer(c,buffer);return;}
            if(buffer.data==null||buffer.data.length<v.length())buffer.data=new char[v.length()];
            v.getChars(0,v.length(),buffer.data,0);buffer.sizeCopied=v.length();
        }
    }
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p) {
        if (p.packageName.equals("android") && p.processName.equals("android")) {
            if(!systemInstalled) { systemInstalled=true; systemHooks(p.classLoader); }
            return;
        }
        // Keep Android services, the controller and Vector's manager truthful.
        if(p.appInfo==null || p.packageName.equals("dev.iqoosu.manager") || p.packageName.equals("org.matrix.vector.manager")) return;
        if(appInstalled) return;
        appInstalled=true;
        if((p.appInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM)==0)appHooks(p.classLoader);
        secureAppHooks();
        XposedBridge.log("IQOOSu app visibility hooks ready: "+p.packageName);
    }
    private static void systemHooks(ClassLoader loader) {
        int windows=0, surfaces=0, layouts=0;
        Class<?> window=find("com.android.server.wm.WindowState",loader);
        if(window!=null) windows=hook(window,"isSecureLocked",new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { if(on(SECURE))p.setResult(false); }
        });
        Class<?> transaction=find("android.view.SurfaceControl$Transaction",null);
        if(transaction!=null) surfaces=hook(transaction,"setSecure",new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if(on(SECURE) && p.args.length==2 && p.args[1] instanceof Boolean)p.args[1]=false;
            }
        });
        // Catch direct LayoutParams and updates made after a window is visible.
        // Hook the binder entry points as well as the policy query: OEMs can
        // cache/in-line isSecureLocked when constructing their surface flags.
        XC_MethodHook clearLayout=secureLayoutHook();
        Class<?> service=find("com.android.server.wm.WindowManagerService",loader);
        if(service!=null)for(String name:new String[]{"addWindow","relayoutWindow"})layouts+=hook(service,name,clearLayout);
        Class<?> builder=find("android.view.SurfaceControl$Builder",null);
        if(builder!=null)surfaces+=hook(builder,"setSecure",secureBooleanHook());
        // Runtime evidence is written by the injected system process, never by the UI.
        try(java.io.FileWriter f=new java.io.FileWriter("/data/system/iqoosu-hooks-status")) {
            f.write("HOOKS_PID="+android.os.Process.myPid()+"\nHOOKS_VERSION=2\nHOOKS_WINDOW="+windows+"\nHOOKS_SURFACE="+surfaces+"\nHOOKS_LAYOUT="+layouts+"\n");
        } catch(Throwable t) { XposedBridge.log(t); }
        XposedBridge.log("IQOOSu system hooks ready: windows="+windows+", surfaces="+surfaces);
    }
    private static XC_MethodHook secureLayoutHook(){return new XC_MethodHook(){
        @Override protected void beforeHookedMethod(MethodHookParam p){
            if(!on(SECURE))return;
            for(int i=0;i<p.args.length;i++)if(p.args[i] instanceof WindowManager.LayoutParams){
                WindowManager.LayoutParams original=(WindowManager.LayoutParams)p.args[i];
                if((original.flags&WindowManager.LayoutParams.FLAG_SECURE)==0)continue;
                WindowManager.LayoutParams copy=new WindowManager.LayoutParams();copy.copyFrom(original);
                copy.flags&=~WindowManager.LayoutParams.FLAG_SECURE;p.args[i]=copy;
            }
        }
    };}
    private static XC_MethodHook secureBooleanHook(){return new XC_MethodHook(){
        @Override protected void beforeHookedMethod(MethodHookParam p){if(on(SECURE))for(int i=0;i<p.args.length;i++)if(p.args[i] instanceof Boolean)p.args[i]=false;}
    };}
    private static void appHooks(ClassLoader loader) {
        XC_MethodHook settings=new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                String replacement=null;
                for(Object arg:p.args) if(arg instanceof String) { replacement=setting((String)arg); if(replacement!=null)break; }
                if(replacement==null)return;
                Class<?> result=((Method)p.method).getReturnType();
                if(result==String.class)p.setResult(replacement);
                else if(result==int.class)p.setResult(replacement.isEmpty()?0:Integer.parseInt(replacement));
                else if(result==long.class)p.setResult(replacement.isEmpty()?0L:Long.parseLong(replacement));
            }
        };
        for(String name:new String[]{"android.provider.Settings$Global","android.provider.Settings$Secure"}) {
            Class<?> c=find(name,null);
            if(c!=null)for(String method:new String[]{"getString","getStringForUser","getInt","getIntForUser","getLong","getLongForUser"})hook(c,method,settings);
        }
        // Direct SettingsProvider calls are also used by some apps.
        hook(android.content.ContentResolver.class,"call",new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if(p.hasThrowable() || !(p.getResult() instanceof Bundle) || p.args.length<3)return;
                String authority=String.valueOf(p.args[0]);
                if(!authority.equals("settings") && !authority.startsWith("content://settings"))return;
                if(!(p.args[1] instanceof String) || !((String)p.args[1]).startsWith("GET_"))return;
                String value=p.args[2] instanceof String?setting((String)p.args[2]):null;
                if(value==null)return;
                Bundle result=new Bundle((Bundle)p.getResult());result.putString("value",value);p.setResult(result);
            }
        });
        hook(android.content.ContentResolver.class,"query",new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if(p.hasThrowable() || !(p.getResult() instanceof android.database.Cursor) || p.getResult() instanceof SettingsCursor || p.args.length==0 || !(p.args[0] instanceof android.net.Uri))return;
                android.net.Uri uri=(android.net.Uri)p.args[0];
                java.util.List<String> parts=uri.getPathSegments();
                if(!"settings".equals(uri.getAuthority()) || parts.isEmpty() || !(parts.get(0).equals("global") || parts.get(0).equals("secure")))return;
                String key=parts.size()>1?parts.get(1):null;
                // A value-only projection omits the name column. Recover the
                // key from the standard single-name selection in either API.
                String selection=null;String[] args=null;
                if(p.args.length>3 && p.args[2] instanceof String) {
                    selection=(String)p.args[2];args=(String[])p.args[3];
                } else if(p.args.length>2 && p.args[2] instanceof Bundle) {
                    Bundle query=(Bundle)p.args[2];
                    selection=query.getString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION);
                    args=query.getStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS);
                }
                if(key==null && selection!=null && selection.replaceAll("[\\s()]", "").equalsIgnoreCase("name=?") && args!=null && args.length==1)key=args[0];
                p.setResult(new SettingsCursor((android.database.Cursor)p.getResult(),key));
            }
        });
        Class<?> accessibility=find("android.view.accessibility.AccessibilityManager",null);
        if(accessibility!=null) {
            for(String method:new String[]{"isEnabled","isTouchExplorationEnabled","isAccessibilityVolumeStreamActive"})hook(accessibility,method,new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) { if(on(ACCESSIBILITY))p.setResult(false); }
            });
            for(String method:new String[]{"getEnabledAccessibilityServiceList","getInstalledAccessibilityServiceList"})hook(accessibility,method,new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) { if(on(ACCESSIBILITY))p.setResult(Collections.emptyList()); }
            });
        }
        hook(PROPS,"get",new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if(p.hasThrowable() || p.args.length==0 || !(p.args[0] instanceof String))return;
                String key=(String)p.args[0];
                if((on(USB)||on(ADB)) && (key.equals("sys.usb.config") || key.equals("sys.usb.state") || key.equals("persist.sys.usb.config"))) {
                    String value=(String)p.getResult();
                    if(value!=null) {
                        java.util.ArrayList<String> functions=new java.util.ArrayList<>();
                        for(String part:value.split(","))if(!part.equals("adb"))functions.add(part);
                        p.setResult(functions.isEmpty()?"none":String.join(",",functions));
                    }
                }
                if(on(ADB) && (key.equals("service.adb.tcp.port") || key.equals("persist.adb.tcp.port")))p.setResult("-1");
                if(on(ADB) && key.equals("init.svc.adbd"))p.setResult("stopped");
            }
        });
        for(String method:new String[]{"getInt","getLong"})hook(PROPS,method,new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if(p.args.length>0 && ("service.adb.tcp.port".equals(p.args[0]) || "persist.adb.tcp.port".equals(p.args[0])) && on(ADB)) {
                    if(((Method)p.method).getReturnType()==int.class)p.setResult(-1);
                    else p.setResult(-1L);
                }
            }
        });
        hook(Intent.class,"getBooleanExtra",new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                Intent intent=(Intent)p.thisObject;
                if((on(USB)||on(ADB)) && "android.hardware.usb.action.USB_STATE".equals(intent.getAction()) && "adb".equals(p.args[0]))p.setResult(false);
            }
        });
        hook(Intent.class,"getExtras",new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if((on(USB)||on(ADB)) && "android.hardware.usb.action.USB_STATE".equals(((Intent)p.thisObject).getAction()) && p.getResult() instanceof Bundle) {
                    Bundle extras=new Bundle((Bundle)p.getResult());extras.putBoolean("adb",false);p.setResult(extras);
                }
            }
        });
    }
    private static void secureAppHooks(){
        // Also covers app-created secure surfaces and client-side flag queries.
        hook(android.view.Window.class,"setFlags",new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { if(on(SECURE))p.args[0]=((Integer)p.args[0]) & ~WindowManager.LayoutParams.FLAG_SECURE; }
        });
        hook(android.view.Window.class,"setAttributes",secureLayoutHook());
        Class<?> global=find("android.view.WindowManagerGlobal",null);
        if(global!=null)for(String method:new String[]{"addView","updateViewLayout"})hook(global,method,secureLayoutHook());
        hook(android.view.SurfaceView.class,"setSecure",secureBooleanHook());
        Class<?> builder=find("android.view.SurfaceControl$Builder",null);
        if(builder!=null)hook(builder,"setSecure",secureBooleanHook());
        // Android 15+ can mark an otherwise ordinary view sensitive at runtime.
        // This only changes the view policy; protected/DRM buffer flags stay intact.
        hook(android.view.View.class,"setContentSensitivity",new XC_MethodHook(){
            @Override protected void beforeHookedMethod(MethodHookParam p){if(on(SECURE)&&p.args.length==1&&p.args[0] instanceof Integer)p.args[0]=2;}
        });
        Class<?> transaction=find("android.view.SurfaceControl$Transaction",null);
        if(transaction!=null)hook(transaction,"setSecure",new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { if(on(SECURE) && p.args.length==2)p.args[1]=false; }
        });
    }
}
