package dev.iqoosu.hooks;

import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.View;
import de.robv.android.xposed.*;
import org.json.*;
import java.util.*;

/** Origin Player 170120: extend the real source editor and widget chooser.
 * Custom IDs belong to the catalog only; playback still uses the OEM generic
 * MediaSession controller (type 104). Never write custom IDs to OEM storage.
 */
final class PlayerSources {
    private final Context context;
    private final ClassLoader loader;
    private final SharedPreferences prefs;
    private final ThreadLocal<Boolean> editing = new ThreadLocal<>();
    private volatile Map<String,String> sources = Collections.emptyMap();
    private Class<?> musicLists;

    PlayerSources(Context context, ClassLoader loader) {
        this.context=context; this.loader=loader;
        prefs=context.getSharedPreferences("iqoosu-media-support",0);
    }
    private static boolean stock(String pkg) {
        return pkg.equals("com.android.bbkmusic") || pkg.equals("com.tencent.ibg.joox") || pkg.equals("com.spotify.music");
    }
    synchronized void refresh() throws Exception {
        JSONObject ids=new JSONObject(prefs.getString("source_ids","{}"));
        int next=prefs.getInt("source_next",10000);
        Map<String,String> active=new LinkedHashMap<>();
        for(String pkg:new TreeSet<>(prefs.getStringSet("player",Collections.emptySet()))) {
            if(stock(pkg))continue;
            try {
                ApplicationInfo info=context.getPackageManager().getApplicationInfo(pkg,0);
                if(!info.enabled)continue;
            } catch(PackageManager.NameNotFoundException absent) { continue; }
            if(!ids.has(pkg))ids.put(pkg,next++);
            active.put(ids.getString(pkg),pkg);
        }
        String encoded=ids.toString();
        if(!encoded.equals(prefs.getString("source_ids","{}")) && !prefs.edit().putString("source_ids",encoded).putInt("source_next",next).commit())
            throw new IllegalStateException("Could not save audio source identities");
        sources=Collections.unmodifiableMap(active);
    }
    private List<String> order(String key) {
        ArrayList<String> out=new ArrayList<>();
        try { JSONArray a=new JSONArray(prefs.getString(key,"[]")); for(int i=0;i<a.length();i++)out.add(a.getString(i)); }
        catch(JSONException ignored) { }
        return out;
    }
    private List<String> merge(List<?> original, boolean favorite) {
        LinkedHashSet<String> valid=new LinkedHashSet<>();
        for(Object value:original)valid.add(String.valueOf(value));
        List<String> other=order("source_other");
        for(String id:sources.keySet())if(favorite != other.contains(id))valid.add(id);
        ArrayList<String> out=new ArrayList<>();
        for(String id:order(favorite?"source_favorites":"source_other"))if(valid.remove(id))out.add(id);
        out.addAll(valid);return out;
    }
    private String pkg(Object id) { return sources.get(String.valueOf(id)); }
    private void hook(Class<?> cls,String name,Class<?>[] signature,XC_MethodHook callback) throws Exception {
        XposedBridge.hookMethod(cls.getDeclaredMethod(name,signature),callback);
    }
    void install() throws Exception {
        refresh();
        musicLists=XposedHelpers.findClass("com.vivo.musicwidgetmix.utils.MusicListUtils",loader);
        Class<?> appUtils=XposedHelpers.findClass("com.vivo.musicwidgetmix.utils.e",loader);
        for(String name:new String[]{"a","c","d"}) {
            hook(musicLists,name,name.equals("a")?new Class<?>[]{}:new Class<?>[]{Context.class},new XC_MethodHook(){
                @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    if(name.equals("c"))refresh(); // Recheck installation/enabled state when the native editor resumes.
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if(p.hasThrowable())return;
                    List<?> original=(List<?>)p.getResult();
                    if(name.equals("a")) { ArrayList<Object> all=new ArrayList<>(original);all.addAll(sources.keySet());p.setResult(all); }
                    else p.setResult(merge(original,name.equals("c")));
                }
            });
        }
        hook(musicLists,"f",new Class<?>[]{Context.class,String.class,List.class},new XC_MethodHook(){
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                String key=(String)p.args[1];
                if(p.args[2]==null || !key.equals("musicwidget_list_type_key")&&!key.equals("musicwidget_list_other_type_key"))return;
                List<?> full=(List<?>)p.args[2];ArrayList<Object> nativeOnly=new ArrayList<>();
                for(Object id:full) {
                    // Also strip a removed custom row from an already-open editor.
                    try { if(Integer.parseInt(String.valueOf(id))>=10000)continue; }
                    catch(NumberFormatException ignored) { }
                    nativeOnly.add(id);
                }
                if(!prefs.edit().putString(key.equals("musicwidget_list_type_key")?"source_favorites":"source_other",new JSONArray(full).toString()).commit()) {
                    p.setThrowable(new IllegalStateException("Could not save audio source order"));return;
                }
                p.args[2]=nativeOnly;
            }
        });
        hook(appUtils,"m",new Class<?>[]{Context.class},new XC_MethodHook(){
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if(p.hasThrowable())return;
                ArrayList<Object> installed=new ArrayList<>((List<?>)p.getResult());
                for(String id:sources.keySet())if(!installed.contains(id))installed.add(id);
                p.setResult(installed);
            }
        });
        hook(appUtils,"w",new Class<?>[]{int.class},new XC_MethodHook(){
            @Override protected void beforeHookedMethod(MethodHookParam p) { String pkg=pkg(p.args[0]);if(pkg!=null)p.setResult(pkg); }
        });
        // The editor converts a row's package back into a catalog ID. Limit this
        // translation to its click handler, preserving type 104 everywhere else.
        Class<?> editorClick=XposedHelpers.findClass("u6.e$b",loader);
        hook(editorClick,"a",new Class<?>[]{View.class,XposedHelpers.findClass("u6.e$g",loader)},new XC_MethodHook(){
            @Override protected void beforeHookedMethod(MethodHookParam p) { editing.set(true); }
            @Override protected void afterHookedMethod(MethodHookParam p) { editing.remove(); }
        });
        hook(appUtils,"z",new Class<?>[]{String.class},new XC_MethodHook(){
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if(!Boolean.TRUE.equals(editing.get()))return;
                for(Map.Entry<String,String> entry:sources.entrySet())if(entry.getValue().equals(p.args[0])){p.setResult(Integer.parseInt(entry.getKey()));return;}
            }
        });
        Class<?> rowBuilder=XposedHelpers.findClass("u6.a",loader),row=XposedHelpers.findClass("u6.f",loader);
        hook(XposedHelpers.findClass("u6.e",loader),"B",new Class<?>[]{String.class,int.class,int.class},new XC_MethodHook(){
            @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                String pkg=pkg(p.args[0]);if(pkg==null)return;
                PackageManager pm=context.getPackageManager();ApplicationInfo info=pm.getApplicationInfo(pkg,0);
                Object builder=XposedHelpers.newInstance(rowBuilder);
                XposedHelpers.callMethod(builder,"k",p.args[1]);XposedHelpers.callMethod(builder,"j",p.args[2]);
                XposedHelpers.callMethod(builder,"h",pm.getApplicationIcon(info));XposedHelpers.callMethod(builder,"i",pm.getApplicationLabel(info).toString());
                XposedHelpers.callMethod(builder,"l",pkg);XposedHelpers.callMethod(builder,"m",false);XposedHelpers.callMethod(builder,"n","");
                p.setResult(XposedHelpers.newInstance(row,builder));
            }
        });
        hook(XposedHelpers.findClass("com.vivo.musicwidgetmix.utils.d",loader),"t",new Class<?>[]{Context.class,int.class,boolean.class,boolean.class},new XC_MethodHook(){
            @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                String pkg=pkg(p.args[1]);if(pkg==null)return;
                PackageManager pm=context.getPackageManager();ApplicationInfo info=pm.getApplicationInfo(pkg,0);
                Drawable icon=pm.getApplicationIcon(info);int size=Math.min(256,Math.max(48,icon.getIntrinsicWidth()));
                Bitmap bitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);icon.setBounds(0,0,size,size);icon.draw(new Canvas(bitmap));
                Object item=XposedHelpers.newInstance(XposedHelpers.findClass("com.vivo.musicwidgetmix.model.MusicSelectItem",loader),p.args[1],bitmap,pm.getApplicationLabel(info).toString());
                XposedHelpers.callMethod(item,"setDark",p.args[2]);p.setResult(item);
            }
        });
    }
    JSONObject status() throws Exception {
        refresh();
        List<?> favorites=(List<?>)XposedHelpers.callStaticMethod(musicLists,"c",context);
        List<?> other=(List<?>)XposedHelpers.callStaticMethod(musicLists,"d",context);
        Class<?> appUtils=XposedHelpers.findClass("com.vivo.musicwidgetmix.utils.e",loader);
        for(String id:sources.keySet()) {
            String pkg=sources.get(id);
            if(!favorites.contains(id)&&!other.contains(id))throw new IllegalStateException("Native audio source missing: "+pkg);
            if(!pkg.equals(XposedHelpers.callStaticMethod(appUtils,"w",Integer.parseInt(id))) || !Integer.valueOf(104).equals(XposedHelpers.callStaticMethod(appUtils,"z",pkg)))
                throw new IllegalStateException("Native audio source routing mismatch: "+pkg);
        }
        return new JSONObject().put("apps",new JSONArray(sources.values())).put("ids",new JSONObject(sources)).put("favorites",new JSONArray(favorites)).put("other",new JSONArray(other));
    }
}
