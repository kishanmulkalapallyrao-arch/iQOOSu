package dev.iqoosu.manager;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Typeface;
import android.view.Gravity;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

/** Bundled UI with a structured root API; no shell, files or network exposed. */
public final class PackageStudioActivity extends Activity {
    private static final String ORIGIN="https://iqoosu.local/";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicBoolean pending=new java.util.concurrent.atomic.AtomicBoolean();
    private WebView web;
    private RootSetup setup;
    private RootBackend backend;
    private volatile boolean closed;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        setup=new RootSetup(this,()->{},()->{});backend=new RootBackend(this,setup);
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(1);layout.setBackgroundColor(Appearance.BG);
        layout.setOnApplyWindowInsetsListener((v,i)->{v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());return i;});
        int gutter=GlassUi.dp(this,16);
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(gutter,GlassUi.dp(this,6),gutter,GlassUi.dp(this,6));
        header.addView(GlassUi.backButton(this,this::onBackPressed));
        TextView title=new TextView(this);title.setText("Package Studio");title.setTextSize(21);title.setTextColor(0xffedeef3);
        title.setTypeface(Typeface.createFromAsset(getAssets(),"fonts/Poppins-SemiBold.ttf"));title.setIncludeFontPadding(false);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));layout.addView(header);
        web=new WebView(this);web.setBackgroundColor(Appearance.BG);layout.addView(web,new LinearLayout.LayoutParams(-1,0,1));setContentView(layout);
        WebSettings settings=web.getSettings();settings.setJavaScriptEnabled(true);
        settings.setTextZoom(Math.round(100*getResources().getConfiguration().fontScale));
        settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);settings.setSupportMultipleWindows(false);
        web.addJavascriptInterface(new Bridge(),"PackageStudio");
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){
                if(!r.getMethod().equals("GET"))return denied();
                String url=r.getUrl().toString();if(!url.startsWith(ORIGIN))return denied();
                String path=r.getUrl().getPath();
                try {
                    if("/theme.css".equals(path)){
                        String css=":root{--blue:"+String.format(Locale.ROOT,"#%06x",Appearance.accent(PackageStudioActivity.this)&0xffffff)+"}";
                        return new WebResourceResponse("text/css","UTF-8",new ByteArrayInputStream(css.getBytes(StandardCharsets.UTF_8)));
                    }
                    if("/font.ttf".equals(path))return new WebResourceResponse("font/ttf",null,getAssets().open("fonts/Poppins-Regular.ttf"));
                    if(!Arrays.asList("/index.html","/app.js","/style.css","/signing.css","/polish.css").contains(path))return denied();
                    String mime=path.endsWith(".js")?"text/javascript":path.endsWith(".css")?"text/css":"text/html";
                    return new WebResourceResponse(mime,"UTF-8",getAssets().open("package_studio_web"+path));
                }catch(IOException e){return denied();}
            }
        });
        web.loadUrl(ORIGIN+"index.html");
    }
    private static WebResourceResponse denied(){return new WebResourceResponse("text/plain","UTF-8",403,"Blocked",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));}
    @Override protected void onResume(){super.onResume();setup.resume();web.onResume();}
    @Override protected void onPause(){web.onPause();setup.pause();super.onPause();}
    @Override protected void onDestroy(){closed=true;setup.close();worker.shutdown();web.removeJavascriptInterface("PackageStudio");web.destroy();super.onDestroy();}
    @Override public void onBackPressed(){web.evaluateJavascript("window.studioBack?window.studioBack():false",value->{if(!closed&&"false".equals(value))finish();});}
    private void reply(String callback,JSONObject data,String error){
        String js="if(window["+JSONObject.quote(callback)+"])window["+JSONObject.quote(callback)+"]("+(data==null?"null":data.toString())+","+JSONObject.quote(error)+");";
        if(!closed)runOnUiThread(()->{if(!closed)web.evaluateJavascript(js,null);});
    }
    private final class Bridge {
        @JavascriptInterface public void request(String action,String json,String callback){
            if(closed||callback==null||!callback.matches("studio_[0-9]+_[a-z0-9]+"))return;
            if(!pending.compareAndSet(false,true)){reply(callback,null,"An action is still running. Refresh after it finishes.");return;}
            try {worker.execute(()->{
                JSONObject data=null;String error="";
                try{data=backend.packageStudio(action,json);}catch(Exception e){error=e.getMessage()==null?"Package action failed":e.getMessage();}
                finally{pending.set(false);}
                reply(callback,data,error);
            });}catch(RejectedExecutionException e){pending.set(false);}
        }
    }
}
