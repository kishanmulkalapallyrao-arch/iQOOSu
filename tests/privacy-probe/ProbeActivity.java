package dev.iqoosu.probe;

import android.app.Activity;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.graphics.*;
import android.view.accessibility.AccessibilityManager;
import org.json.JSONObject;

/** Separate UID; no Xposed dependency and no IQOOSu control endpoint. */
public final class ProbeActivity extends Activity {
    private static native String nativeReport();
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // Only this empty test window may appear above the keyguard. This
        // neither unlocks the profile nor reads any lock-screen content.
        setShowWhenLocked(true);setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(getIntent().getBooleanExtra("secure",false)) {
            if(getIntent().getBooleanExtra("direct",false)) {
                WindowManager.LayoutParams attrs=getWindow().getAttributes();attrs.flags|=WindowManager.LayoutParams.FLAG_SECURE;getWindow().setAttributes(attrs);
            } else getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        setContentView(new View(this) {
            @Override protected void onDraw(Canvas canvas) {
                canvas.drawColor(Color.MAGENTA);Paint p=new Paint();p.setColor(Color.GREEN);canvas.drawRect(getWidth()/4f,getHeight()/4f,getWidth()*3/4f,getHeight()*3/4f,p);
                p.setColor(Color.BLACK);p.setTextSize(48);canvas.drawText("IQOOSu capture probe",40,100,p);
            }
        });
        String late=getIntent().getStringExtra("late");
        if("flags".equals(late))new Handler().postDelayed(()->getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE),150);
        if("layout".equals(late))new Handler().postDelayed(()->{
            WindowManager.LayoutParams attrs=(WindowManager.LayoutParams)getWindow().getDecorView().getLayoutParams();
            attrs.flags|=WindowManager.LayoutParams.FLAG_SECURE;getWindowManager().updateViewLayout(getWindow().getDecorView(),attrs);
        },150);
        if("surface".equals(late)){
            SurfaceView surface=new SurfaceView(this);surface.setSecure(true);
            surface.getHolder().addCallback(new SurfaceHolder.Callback(){
                public void surfaceCreated(SurfaceHolder h){paint(h);}public void surfaceChanged(SurfaceHolder h,int f,int w,int height){paint(h);}public void surfaceDestroyed(SurfaceHolder h){}
                private void paint(SurfaceHolder h){Canvas c=h.lockCanvas();if(c!=null){c.drawColor(Color.GREEN);h.unlockCanvasAndPost(c);}}
            });setContentView(surface);
        }
        new Handler(Looper.getMainLooper()).postDelayed(this::report,600);
    }
    private void report() {
        JSONObject result=new JSONObject();
        try {
            result.put("pid",android.os.Process.myPid());
            System.loadLibrary("propertyprobe");
            result.put("nativeProperties",new JSONObject(nativeReport()));
            result.put("cursorChecks",SettingsCursorChecks.run());
            result.put("secureFlag",(getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0);
            for(String key:new String[]{"adb_enabled","adb_wifi_enabled","development_settings_enabled"}) {
                result.put(key,Settings.Global.getInt(getContentResolver(),key,-9));
                result.put(key+"_string",Settings.Global.getString(getContentResolver(),key));
                Bundle value=getContentResolver().call(android.net.Uri.parse("content://settings/global"),"GET_global",key,null);
                result.put(key+"_direct",value==null?"missing":value.getString("value"));
                try(android.database.Cursor cursor=getContentResolver().query(Settings.Global.getUriFor(key),new String[]{"name","value"},null,null,null)) {
                    if(cursor!=null&&cursor.moveToFirst())result.put(key+"_cursor",cursor.getString(cursor.getColumnIndexOrThrow("value")));
                }
                try(android.database.Cursor cursor=getContentResolver().query(Settings.Global.CONTENT_URI,new String[]{"value"},"name = ?",new String[]{key},null)) {
                    if(cursor!=null&&cursor.moveToFirst())result.put(key+"_selected",cursor.getString(0));
                }
                Bundle query=new Bundle();query.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,"name = ?");query.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,new String[]{key});
                try(android.database.Cursor cursor=getContentResolver().query(Settings.Global.CONTENT_URI,new String[]{"value"},query,null)) {
                    if(cursor!=null&&cursor.moveToFirst())result.put(key+"_bundleQuery",cursor.getString(0));
                }
                for(String[] projection:new String[][]{{"value","name"},{"value","value","name"},{"name"}}) {
                    String suffix=projection.length==3?"_duplicate":projection.length==1?"_nameOnly":"_reversed";
                    try(android.database.Cursor cursor=getContentResolver().query(Settings.Global.getUriFor(key),projection,null,null,null)) {
                        if(cursor!=null&&cursor.moveToFirst()) {
                            result.put(key+suffix,cursor.getString(0));
                            result.put(key+suffix+"_columns",new org.json.JSONArray(cursor.getColumnNames()));
                        }
                    } catch(Throwable e) { result.put(key+suffix+"_error",e.getClass().getName()); }
                }
                try(android.database.Cursor cursor=getContentResolver().query(Settings.Global.getUriFor(key),null,null,null,null)) {
                    if(cursor!=null&&cursor.moveToFirst())result.put(key+"_nullProjection",cursor.getString(cursor.getColumnIndexOrThrow("value")));
                }
            }
            try(android.database.Cursor cursor=getContentResolver().query(Settings.Global.CONTENT_URI,new String[]{"value"},"name = ?",new String[]{"iqoosu_nonexistent_setting_839172"},null)) {
                result.put("emptyQuery",cursor==null?-1:cursor.getCount());
            }
            try(android.database.Cursor cursor=getContentResolver().query(Settings.Global.CONTENT_URI,new String[]{"iqoosu_invalid_column"},"name = ?",new String[]{"adb_enabled"},null)) {
                result.put("invalidProjection","accepted");
            } catch(Throwable e) { result.put("invalidProjection",e.getClass().getName()); }
            java.util.concurrent.ExecutorService workers=java.util.concurrent.Executors.newFixedThreadPool(8);
            try {
                java.util.List<java.util.concurrent.Future<String>> reads=new java.util.ArrayList<>();
                for(int i=0;i<64;i++) reads.add(workers.submit(()->{
                    try(android.database.Cursor cursor=getContentResolver().query(Settings.Global.CONTENT_URI,new String[]{"value"},"name = ?",new String[]{"adb_enabled"},null)) {
                        return cursor!=null&&cursor.moveToFirst()&&cursor.getColumnCount()==1?cursor.getString(0):"invalid";
                    }
                }));
                org.json.JSONArray values=new org.json.JSONArray();
                for(java.util.concurrent.Future<String> read:reads) values.put(read.get(15,java.util.concurrent.TimeUnit.SECONDS));
                result.put("concurrentQueries",values);
            } finally { workers.shutdownNow(); }
            result.put("accessibility_enabled",Settings.Secure.getInt(getContentResolver(),"accessibility_enabled",-9));
            result.put("enabled_accessibility_services",Settings.Secure.getString(getContentResolver(),"enabled_accessibility_services"));
            AccessibilityManager am=getSystemService(AccessibilityManager.class);
            result.put("accessibilityManager",am.isEnabled());
            result.put("enabledServices",am.getEnabledAccessibilityServiceList(-1).size());
            result.put("installedServices",am.getInstalledAccessibilityServiceList().size());
            Intent usb=registerReceiver(null,new IntentFilter("android.hardware.usb.action.USB_STATE"));
            result.put("usbAdb",usb!=null && usb.getBooleanExtra("adb",false));
            result.put("usbBundleAdb",usb!=null && usb.getExtras()!=null && usb.getExtras().getBoolean("adb",false));
            try {
                Class<?> props=Class.forName("android.os.SystemProperties");
                result.put("usbProperty",props.getMethod("get",String.class).invoke(null,"sys.usb.state"));
                result.put("adbdProperty",props.getMethod("get",String.class).invoke(null,"init.svc.adbd"));
                result.put("tcpPortInt",props.getMethod("getInt",String.class,int.class).invoke(null,"persist.adb.tcp.port",-9));
                result.put("tcpPortLong",props.getMethod("getLong",String.class,long.class).invoke(null,"persist.adb.tcp.port",-9L));
            } catch(Throwable e) { result.put("propertyError",e.toString()); }
        } catch(Throwable e) { try{result.put("error",e.toString());}catch(Exception ignored){} }
        try(java.io.FileOutputStream out=openFileOutput("probe.json",MODE_PRIVATE)) { out.write(result.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        catch(Exception e) { android.util.Log.e("IQOOSuProbe","Cannot write report",e); }
        android.util.Log.i("IQOOSuProbe",result.toString());
    }
}
