package dev.iqoosu.manager;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** App-scoped userspace file replacement; deliberately separate from kernel NoMount. */
public final class FileOverlaysActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ArrayList<View> controls=new ArrayList<>();
    private RootSetup setup; private RootBackend backend;
    private LinearLayout content; private ScrollView scroll; private TextView progress;
    private Typeface regular,medium; private boolean busy,closed,resumed;
    private JSONObject state=new JSONObject();
    private EditText importSource;
    private File pickedFile;
    private static final int TEXT=0xffedeef3,MUTED=0xffb6b0c2;
    private int dp(int n){return GlassUi.dp(this,n);}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);setup=new RootSetup(this,()->{},()->{});backend=new RootBackend(this,setup);
        regular=Typeface.createFromAsset(getAssets(),"fonts/Poppins-Regular.ttf");medium=Typeface.createFromAsset(getAssets(),"fonts/Poppins-SemiBold.ttf");
        LinearLayout root=column();root.setBackgroundColor(Appearance.BG);
        root.setOnApplyWindowInsetsListener((v,i)->{v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());return i;});
        LinearLayout header=row();header.setPadding(dp(16),dp(6),dp(16),dp(6));header.addView(GlassUi.backButton(this,this::finish));
        TextView title=text("File overlays",21,TEXT);title.setTypeface(medium);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));root.addView(header);
        scroll=new ScrollView(this);scroll.setFillViewport(true);content=column();content.setPadding(dp(16),dp(4),dp(16),dp(24));scroll.addView(content);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
        draw();run("Loading file overlays",()->{
            // A cold launch can precede RootSetup's asynchronous connection.
            // Establish the authenticated transport before deploying payloads.
            if(!setup.connected()&&!backend.verifyExistingRoot())
                backend=new RootBackend(this,setup,AdbController.get(this).connect(0));
            return backend.fileOverlays("status");
        },null);
    }
    private LinearLayout column(){LinearLayout v=new LinearLayout(this);v.setOrientation(1);return v;}
    private LinearLayout row(){LinearLayout v=new LinearLayout(this);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
    private TextView text(String value,int size,int color){TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);t.setTypeface(regular);t.setIncludeFontPadding(false);return t;}
    private void gap(LinearLayout parent,int height){parent.addView(new View(this),new LinearLayout.LayoutParams(1,dp(height)));}
    private LinearLayout card(){LinearLayout c=column();c.setPadding(dp(16),dp(16),dp(16),dp(16));c.setBackground(new android.graphics.drawable.GradientDrawable(){ {setColor(0xff211e29);setCornerRadius(dp(20));} });LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(12);content.addView(c,lp);return c;}
    private Button button(String label,Runnable action){Button b=new Button(this);b.setText(label);b.setTextSize(13);b.setTypeface(medium);b.setAllCaps(false);GlassUi.center(b);b.setBackground(GlassUi.ripple(this,false));b.setTextColor(Appearance.accent(this));b.setEnabled(!busy);b.setOnClickListener(v->action.run());controls.add(b);return b;}
    private void pair(LinearLayout row,View first,View second){LinearLayout.LayoutParams a=new LinearLayout.LayoutParams(0,dp(48),1);a.setMarginEnd(dp(8));row.addView(first,a);row.addView(second,new LinearLayout.LayoutParams(0,dp(48),1));}
    private Switch toggle(String label,boolean checked,java.util.function.Consumer<Boolean> action){Switch s=new Switch(this);s.setChecked(checked);s.setContentDescription(label);s.setMinHeight(dp(48));s.setMinWidth(dp(56));s.setThumbTintList(new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{Appearance.accent(this),MUTED}));s.setEnabled(!busy);s.setOnCheckedChangeListener((v,on)->{if(Appearance.prefs(this).getBoolean("reduce_motion",false))s.jumpDrawablesToCurrentState();action.accept(on);});controls.add(s);return s;}
    private void draw(){
        int y=scroll.getScrollY();content.removeAllViews();controls.clear();
        LinearLayout intro=card();TextView heading=text("App configuration files",16,TEXT);heading.setTypeface(medium);intro.addView(heading);gap(intro,6);
        intro.addView(text("Replace existing files for selected apps. Originals stay unchanged. Uses Zygisk and read-only mounts.",13,MUTED));gap(intro,8);
        Button limits=button("Supported files & limits",()->new GlassDialog.Builder(this).setTitle("Userspace alternative")
            .setMessage("Targets: existing regular files inside /system/etc, /system_ext/etc, /product/etc, /vendor/etc or /odm/etc. Up to 8 MiB per replacement, 16 rules per app.\n\nEach source is copied when imported. Rules apply on the next normal app process launch. After disabling or removing rules, close and reopen that app to restore its original view.\n\nThis uses real mounts visible to the selected app. It does not implement NoMount kernel hooks, directory merging, new files, whiteouts, isolated services or system_server. An app may also cache file contents before these rules run.\n\nSet up once, then use an Android soft restart if the runtime has not loaded. No kernel module is loaded.")
            .setPositiveButton("Close",null).show());intro.addView(limits);
        LinearLayout runtime=card(),top=row();LinearLayout labels=column();labels.addView(text("File overlays",16,TEXT));
        labels.addView(text(state.optBoolean("runtimeSeen")?"Zygisk runtime seen this session":state.optBoolean("installed")?"Restart Android to load runtime":"Set up the Zygisk component",12,MUTED));
        top.addView(labels,new LinearLayout.LayoutParams(0,-2,1));Switch master=toggle("Enable file overlays",state.optBoolean("enabled"),on->run(on?"Enabling overlays":"Disabling overlays",()->backend.fileOverlays(on?"enable":"disable"),()->toast("Saved. Reopen affected apps to update their view.")));top.addView(master);runtime.addView(top);
        LinearLayout actions=new ActionRow(this);pair(actions,button("Set up",()->run("Setting up component",()->backend.fileOverlays("install"),()->toast("Component installed. Android may need a soft restart."))),button("Refresh",()->run("Refreshing",()->backend.fileOverlays("status"),null)));gap(runtime,8);runtime.addView(actions);
        if(state.optBoolean("installed")&&!state.optBoolean("runtimeSeen")){gap(runtime,8);runtime.addView(button("Restart Android",()->new GlassDialog.Builder(this).setTitle("Soft restart Android?").setMessage("This closes running apps and restarts the Android framework to load the component. The kernel stays running.").setNegativeButton("Cancel",null).setPositiveButton("Restart",(d,w)->run("Restarting Android",()->{backend.execute("restart");return state;},null)).show()));}
        progress=text(busy?"Working…":"Changes apply when the selected app reopens.",12,MUTED);progress.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);content.addView(progress);gap(content,12);
        content.addView(button("Add file rule",this::addRule));gap(content,12);
        JSONArray rules=state.optJSONArray("rules");if(rules==null||rules.length()==0){LinearLayout empty=card();empty.addView(text("No file rules yet",15,TEXT));gap(empty,6);empty.addView(text("Choose an app, a replacement file on this phone, and the existing target path.",13,MUTED));}
        if(rules!=null)for(int i=0;i<rules.length();i++)drawRule(rules.optJSONObject(i));
        scroll.post(()->scroll.scrollTo(0,y));
    }
    private void drawRule(JSONObject r){
        if(r==null)return;String id=r.optString("id"),pkg=r.optString("package");int uid=r.optInt("uid");
        LinearLayout c=card(),head=row();LinearLayout title=column();String name=pkg;try{name=getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg,0)).toString();}catch(Exception ignored){}
        title.addView(text(name,15,TEXT));title.addView(text(pkg,11,MUTED));head.addView(title,new LinearLayout.LayoutParams(0,-2,1));head.addView(toggle("Enable rule for "+pkg,r.optBoolean("enabled"),on->run("Saving rule",()->backend.fileOverlays(on?"rule-on":"rule-off",id),()->toast("Saved. Reopen the app to apply this change."))));c.addView(head);gap(c,8);
        TextView target=text(r.optString("target"),13,TEXT);target.setTextIsSelectable(true);c.addView(target);gap(c,4);c.addView(text("Replacement: "+r.optString("source")+" · "+r.optLong("bytes")+" bytes",11,MUTED));
        JSONObject last=r.optJSONObject("lastRun");String note=!r.optBoolean("appPresent")?"App missing or UID changed":!state.optBoolean("enabled")||!r.optBoolean("enabled")?"Disabled for future launches":!state.optBoolean("runtimeSeen")?"Saved · runtime not loaded":"Saved · reopen app to apply";
        if(last!=null){JSONArray ids=last.optJSONArray("ids");boolean includes=false;if(ids!=null)for(int n=0;n<ids.length();n++)includes|=id.equals(ids.optString(n));
            if(includes){boolean applied="applied".equals(last.optString("result"));note+=("\nLast launch: "+(applied?(last.optBoolean("live")?"applied · process running":"applied · process ended"):last.optString("message","failed")));}}
        gap(c,8);c.addView(text(note,12,MUTED));gap(c,8);LinearLayout buttons=new ActionRow(this);pair(buttons,button("Test mounts",()->run("Testing private mounts",()->{JSONObject result=backend.fileOverlays("probe",Integer.toString(uid),pkg);return backend.fileOverlays("status");},()->toast("Private mount test passed. Reopen the app to test its reads."))),button("Reopen app",()->new GlassDialog.Builder(this).setTitle("Reopen app?").setMessage("This closes "+pkg+" and launches it again. Any unsaved work in that app may be lost.").setNegativeButton("Cancel",null).setPositiveButton("Reopen",(d,w)->run("Reopening app",()->{backend.stopOverlayApp(pkg,uid);return backend.fileOverlays("status");},()->{Intent launch=getPackageManager().getLaunchIntentForPackage(pkg);if(launch!=null)startActivity(launch);else toast("App stopped. Open it manually to apply the rules.");})).show()));c.addView(buttons);gap(c,8);
        c.addView(button("Remove rule",()->new GlassDialog.Builder(this).setTitle("Remove file rule?").setMessage("The original view returns when you reopen "+pkg+".").setNegativeButton("Cancel",null).setPositiveButton("Remove",(d,w)->run("Removing rule",()->backend.fileOverlays("remove",id),null)).show()));
    }
    private EditText field(LinearLayout parent,String label,String hint){TextView caption=text(label,13,TEXT);parent.addView(caption);EditText e=new EditText(this);e.setTextSize(13);e.setTextColor(TEXT);e.setHintTextColor(MUTED);e.setTypeface(regular);e.setSingleLine(true);e.setHint(hint);e.setPadding(dp(12),dp(8),dp(12),dp(8));e.setBackground(GlassUi.surface(this,false));e.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);parent.addView(e,new LinearLayout.LayoutParams(-1,dp(48)));caption.setLabelFor(View.generateViewId());e.setId(caption.getLabelFor());gap(parent,12);return e;}
    private void addRule(){
        LinearLayout form=column();form.setPadding(dp(16),dp(8),dp(16),dp(8));final ApplicationInfo[] selected={null};
        Button choose=button("Choose application",()->{});choose.setOnClickListener(v->chooseApp(app->{selected[0]=app;choose.setText(getPackageManager().getApplicationLabel(app));}));form.addView(choose);gap(form,12);
        EditText source=field(form,"Replacement file","/data/local/tmp/replacement.conf");importSource=source;form.addView(button("Choose file",()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),71)));gap(form,12);
        EditText target=field(form,"Existing target path","/system/etc/example.conf");TextView error=text("",12,0xffffb4ab);error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);form.addView(error);
        Button save=button("Save rule",()->{});form.addView(save);ScrollView sc=new ScrollView(this);sc.addView(form);
        GlassDialog dialog=new GlassDialog.Builder(this).setTitle("Add file rule").setView(sc).setNegativeButton("Cancel",null).create();
        dialog.setOnDismissListener(d->{if(importSource==source){importSource=null;if(pickedFile!=null){pickedFile.delete();pickedFile=null;}}});
        save.setOnClickListener(v->{if(selected[0]==null){error.setText("Choose an application first.");return;}if(source.getText().toString().trim().isEmpty()||target.getText().toString().trim().isEmpty()){error.setText("Enter both file paths.");return;}
            if(busy)return;busy=true;ApplicationInfo app=selected[0];String from=source.getText().toString().trim(),to=target.getText().toString().trim();save.setEnabled(false);dialog.setCancelable(false);dialog.getButton(-2).setEnabled(false);error.setText("Saving replacement…");
            worker.execute(()->{try{backend.fileOverlays("add",Integer.toString(app.uid),app.packageName,from,to);JSONObject updated=backend.fileOverlays("status");runOnUiThread(()->{if(closed)return;busy=false;state=updated;dialog.dismiss();draw();toast("Rule saved. Enable overlays and reopen the app.");});}catch(Exception e){runOnUiThread(()->{if(!closed){busy=false;dialog.setCancelable(true);dialog.getButton(-2).setEnabled(true);save.setEnabled(true);error.setText(e.getMessage());}});}});
        });dialog.show();
    }
    private void chooseApp(java.util.function.Consumer<ApplicationInfo> chosen){
        LinearLayout body=column();body.setPadding(dp(12),dp(8),dp(12),dp(8));EditText search=field(body,"Search apps","App name or package");LinearLayout items=column();ScrollView list=new ScrollView(this);list.addView(items);body.addView(list,new LinearLayout.LayoutParams(-1,dp(320)));
        android.app.Dialog dialog=new GlassDialog.Builder(this).setTitle("Select application").setView(body).setNegativeButton("Cancel",null).create();
        ArrayList<ApplicationInfo> apps=new ArrayList<>();HashMap<String,String> labels=new HashMap<>();items.addView(text("Loading apps…",13,MUTED));
        Runnable render=()->{items.removeAllViews();String q=search.getText().toString().toLowerCase(Locale.ROOT);int shown=0;for(ApplicationInfo app:apps){String label=labels.get(app.packageName);if(!(app.packageName+" "+label).toLowerCase(Locale.ROOT).contains(q))continue;Button b=button(label,()->{chosen.accept(app);dialog.dismiss();});b.setTooltipText(app.packageName);items.addView(b);items.addView(text(app.packageName,11,MUTED));gap(items,8);if(++shown>=60){items.addView(text("Refine your search to see more apps.",12,MUTED));break;}}if(shown==0)items.addView(text("No matching apps",13,MUTED));};
        search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){render.run();}public void afterTextChanged(Editable e){}});
        worker.execute(()->{ArrayList<ApplicationInfo> found=new ArrayList<>();HashMap<String,String> names=new HashMap<>();for(ApplicationInfo app:getPackageManager().getInstalledApplications(0))if(app.uid%100000>=10000&&app.uid%100000<90000&&!app.packageName.equals(getPackageName())){found.add(app);names.put(app.packageName,getPackageManager().getApplicationLabel(app).toString());}found.sort(Comparator.comparing(a->names.get(a.packageName).toLowerCase(Locale.ROOT)));runOnUiThread(()->{if(!closed&&dialog.isShowing()){apps.addAll(found);labels.putAll(names);render.run();}});});dialog.show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request!=71||result!=RESULT_OK||data==null||data.getData()==null||importSource==null)return;EditText destination=importSource;
        worker.execute(()->{File pending=null;try{pending=File.createTempFile("overlay-import-",".bin",getCacheDir());try(InputStream in=getContentResolver().openInputStream(data.getData());OutputStream out=new FileOutputStream(pending)){if(in==null)throw new IOException("Could not open replacement");byte[] bytes=new byte[65536];int n,total=0;while((n=in.read(bytes))!=-1){total+=n;if(total>8*1024*1024)throw new IOException("Replacement exceeds 8 MiB");out.write(bytes,0,n);}}File file=pending;runOnUiThread(()->{if(closed||importSource!=destination){file.delete();return;}if(pickedFile!=null)pickedFile.delete();pickedFile=file;destination.setText(file.getAbsolutePath());});}catch(Exception e){if(pending!=null)pending.delete();runOnUiThread(()->{if(!closed)toast(e.getMessage());});}});
    }
    private interface Task{JSONObject execute() throws Exception;}
    private void run(String label,Task task,Runnable done){if(busy||closed)return;busy=true;for(View v:controls)v.setEnabled(false);progress.setText(label+"…");worker.execute(()->{JSONObject result=null;String error=null;try{result=task.execute();}catch(Exception e){error=e.getMessage();}final JSONObject response=result;final String failure=error;runOnUiThread(()->{if(closed)return;busy=false;if(response!=null)state=response;draw();if(failure!=null)new GlassDialog.Builder(this).setTitle("File overlay action failed").setMessage(failure).setPositiveButton("Close",null).show();else if(done!=null)done.run();});});}
    private void toast(String message){GlassToast.makeText(this,message,Toast.LENGTH_LONG).show();}
    @Override protected void onResume(){super.onResume();setup.resume();if(resumed&&!busy)run("Refreshing",()->backend.fileOverlays("status"),null);resumed=true;}
    @Override protected void onPause(){setup.pause();super.onPause();}
    @Override protected void onDestroy(){closed=true;setup.close();File cleanup=pickedFile;if(cleanup!=null)worker.execute(cleanup::delete);worker.shutdown();super.onDestroy();}
}
