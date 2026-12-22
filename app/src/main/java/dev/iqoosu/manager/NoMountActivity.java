package dev.iqoosu.manager;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.webkit.*;
import android.widget.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** The pinned upstream WebUI, isolated from files, content providers and the network. */
public final class NoMountActivity extends Activity {
    private static final String ORIGIN="https://iqoosu.local/";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private WebView web;
    private RootSetup setup;
    private RootBackend backend;
    private volatile boolean closed;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        setup=new RootSetup(this,()->{},()->{});
        backend=new RootBackend(this,setup);
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(1);
        layout.setBackgroundColor(0xff111017);
        layout.setOnApplyWindowInsetsListener((v,i)->{v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());return i;});
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);
        int gutter=GlassUi.dp(this,16);header.setPadding(gutter,GlassUi.dp(this,8),gutter,GlassUi.dp(this,8));
        header.addView(GlassUi.backButton(this,this::finish));
        TextView title=new TextView(this);title.setText("NoMount");title.setTextSize(22);title.setTextColor(0xffedeef3);
        title.setTypeface(Typeface.createFromAsset(getAssets(),"fonts/Poppins-SemiBold.ttf"));title.setIncludeFontPadding(false);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));layout.addView(header);
        Button options=new Button(this);options.setText("Options");GlassUi.center(options);options.setTextColor(Appearance.accent(this));options.setBackground(GlassUi.ripple(this,false));options.setOnClickListener(v->new GlassDialog.Builder(this).setTitle("Filesystem controls").setMessage("NoMount uses the kernel filesystem API. File overlays provide separate per-app userspace rules.").setNegativeButton("Close",null).setPositiveButton("File overlays",(d,w)->startActivity(new android.content.Intent(this,FileOverlaysActivity.class))).show());header.addView(options);
        web=new WebView(this);layout.addView(web,new LinearLayout.LayoutParams(-1,0,1));setContentView(layout);
        WebSettings settings=web.getSettings();settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);
        settings.setTextZoom(Math.round(100*getResources().getConfiguration().fontScale));
        settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);settings.setSupportMultipleWindows(false);
        web.addJavascriptInterface(new Bridge(),"ksu");
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest request){return !request.getUrl().toString().equals(ORIGIN+"index.html");}
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest request){
                String url=request.getUrl().toString();
                try {
                    if(url.startsWith("ksu://icon/")) {
                        String pkg=url.substring("ksu://icon/".length());
                        if(!pkg.matches("[A-Za-z0-9_.]+"))return denied();
                        Drawable icon=getPackageManager().getApplicationIcon(pkg);
                        Bitmap bitmap=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888);Canvas canvas=new Canvas(bitmap);icon.setBounds(0,0,64,64);icon.draw(canvas);
                        ByteArrayOutputStream out=new ByteArrayOutputStream();bitmap.compress(Bitmap.CompressFormat.PNG,100,out);bitmap.recycle();
                        return new WebResourceResponse("image/png",null,new ByteArrayInputStream(out.toByteArray()));
                    }
                    if(!url.startsWith(ORIGIN))return denied();
                    String path=url.substring(ORIGIN.length());
                    if(!path.matches("[A-Za-z0-9_./-]+")||path.contains(".."))return denied();
                    if(path.startsWith("internal/"))return new WebResourceResponse("text/css","UTF-8",new ByteArrayInputStream(new byte[0]));
                    String mime=path.endsWith(".ttf")?"font/ttf":path.endsWith(".js")?"text/javascript":path.endsWith(".css")?"text/css":path.endsWith(".json")?"application/json":path.endsWith(".html")?"text/html":"application/octet-stream";
                    return new WebResourceResponse(mime,"UTF-8",getAssets().open("nomount_web/"+path));
                }catch(Exception e){return denied();}
            }
        });
        web.loadUrl(ORIGIN+"index.html");
    }
    private static WebResourceResponse denied(){return new WebResourceResponse("text/plain","UTF-8",403,"Blocked",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));}
    @Override protected void onResume(){super.onResume();setup.resume();web.onResume();}
    @Override protected void onPause(){web.onPause();setup.pause();super.onPause();}
    @Override protected void onDestroy(){closed=true;setup.close();worker.shutdown();web.removeJavascriptInterface("ksu");web.destroy();super.onDestroy();}
    @Override public void onBackPressed(){if(web.canGoBack())web.goBack();else super.onBackPressed();}

    private final class Bridge {
        @JavascriptInterface public void exec(String command,String options,String callback) {
            if(closed||callback==null||!callback.matches("_nm_cb_[0-9]+_[0-9]+"))return;
            try { worker.execute(()->{
                int code=1;String output="",error="";
                try {
                    output=backend.nomountCommand(command);
                    if(command.contains("compat.sh nomount-")) StatusCache.ROOT.invalidate();
                    int start=output.lastIndexOf("NM_WEB_RC=");
                    if(start>=0){code=Integer.parseInt(output.substring(start+10).trim().split("\\s+")[0]);output=output.substring(0,start);}
                }catch(Exception e){error=e.getMessage()==null?e.toString():e.getMessage();}
                final String js="if(window["+JSONObject.quote(callback)+"])window["+JSONObject.quote(callback)+"]("+code+","+JSONObject.quote(output)+","+JSONObject.quote(error)+");";
                if(!closed)runOnUiThread(()->{if(!closed)web.evaluateJavascript(js,null);});
            }); } catch (RejectedExecutionException ignored) {}
        }
        @JavascriptInterface public void toast(String message){if(!closed)runOnUiThread(()->{if(!closed)Toast.makeText(NoMountActivity.this,message,Toast.LENGTH_LONG).show();});}
        @JavascriptInterface public String listPackages(String mode){
            JSONArray out=new JSONArray();for(ApplicationInfo app:getPackageManager().getInstalledApplications(0))out.put(app.packageName);return out.toString();
        }
        @JavascriptInterface public String getPackagesInfo(String names){
            JSONArray out=new JSONArray();
            try {JSONArray packages=new JSONArray(names);for(int i=0;i<Math.min(packages.length(),1000);i++){
                try {ApplicationInfo app=getPackageManager().getApplicationInfo(packages.getString(i),0);
                    JSONObject entry=new JSONObject();entry.put("packageName",app.packageName);entry.put("appLabel",getPackageManager().getApplicationLabel(app).toString());entry.put("uid",app.uid);entry.put("isSystem",(app.flags&ApplicationInfo.FLAG_SYSTEM)!=0);out.put(entry);
                }catch(PackageManager.NameNotFoundException ignored){}
            }}catch(JSONException ignored){}
            return out.toString();
        }
    }
    private static String escape(String s){return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");}
}
