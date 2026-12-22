package dev.iqoosu.manager;

import android.app.*;
import android.os.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

/** Grants are read from the root service, never inferred from UI preferences. */
public final class AppRootActivity extends Activity {
    private static final int BG=0xff111017,TEXT=0xffedeef3,MUTED=0xffb6b0c2;
    private int CARD,ACCENT,INK=0xff0f1115;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final ArrayList<Entry> apps=new ArrayList<>(), visible=new ArrayList<>();
    private Map<String,String> state=new HashMap<>();
    private RootSetup setup; private RootBackend backend;
    private Typeface font,medium; private TextView status,count; private Button start,refresh;
    private EditText search; private BaseAdapter adapter; private boolean busy;
    private static final class Entry { final ApplicationInfo app; final String label; Entry(ApplicationInfo a,String l){app=a;label=l;} }
    private int dp(int x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(1);return l;}
    private TextView text(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setTypeface(size>=16?medium:font);t.setIncludeFontPadding(false);return t;}
    private Drawable surface(int color){GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(20));return new RippleDrawable(ColorStateList.valueOf(0x33dfc4f3),g,null);}
    private Button button(String s,Runnable action){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTypeface(medium);b.setTextSize(13);b.setTextColor(ACCENT);b.setBackgroundTintList(null);b.setBackground(GlassUi.ripple(this,false));GlassUi.center(b);b.setOnClickListener(v->{if(!busy)action.run();});return b;}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);CARD=Appearance.panel(this,0xff211e29);ACCENT=Appearance.accent(this);font=Typeface.createFromAsset(getAssets(),"fonts/Poppins-Regular.ttf");medium=Typeface.createFromAsset(getAssets(),"fonts/Poppins-SemiBold.ttf");
        setup=new RootSetup(this,()->{},()->{if(!busy)reload(false);});backend=new RootBackend(this,setup);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        LinearLayout root=column();root.setBackground(Appearance.background(this));
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((v,i)->{if(Build.VERSION.SDK_INT>=30){Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());v.setPadding(dp(16)+b.left,b.top,dp(16)+b.right,b.bottom);return WindowInsets.CONSUMED;}v.setPadding(dp(16),i.getSystemWindowInsetTop(),dp(16),i.getSystemWindowInsetBottom());return i;});
        setContentView(root);
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);header.setPadding(0,dp(8),0,dp(12));
        header.addView(GlassUi.backButton(this,this::finish));
        TextView title=text("App root access",21,TEXT);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));root.addView(header);
        LinearLayout card=column();card.setPadding(dp(16),dp(14),dp(16),dp(14));card.setBackground(surface(CARD));
        status=text("Checking access…",13,MUTED);status.setGravity(Gravity.CENTER_VERTICAL);status.setMaxLines(3);status.setEllipsize(TextUtils.TruncateAt.END);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);status.setMinHeight(dp(36));card.addView(status,new LinearLayout.LayoutParams(-1,-2));status.setOnClickListener(v->new GlassDialog.Builder(this).setTitle("Root service").setMessage(status.getText()).setPositiveButton("Close",null).show());
        LinearLayout actions=new ActionRow(this);start=button("Start service",()->task(()->backend.startAppRoot(),"Service ready"));refresh=button("Refresh",()->reload(true));actions.addView(start,new LinearLayout.LayoutParams(0,dp(48),1));LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(0,dp(48),1);rp.leftMargin=dp(8);actions.addView(refresh,rp);card.addView(actions);root.addView(card);
        TextView help=text("Grant access only to trusted apps. Reopen an app after allowing it.",12,MUTED);help.setPadding(dp(4),dp(10),dp(4),dp(10));root.addView(help);
        search=new EditText(this);search.setSingleLine(true);search.setTextSize(14);search.setTypeface(font);search.setTextColor(TEXT);search.setHintTextColor(MUTED);search.setHint("Search apps or package names");search.setContentDescription("Search installed apps");search.setPadding(dp(16),dp(8),dp(16),dp(8));search.setBackground(surface(CARD));root.addView(search,new LinearLayout.LayoutParams(-1,dp(52)));
        count=text("Loading installed apps…",12,MUTED);count.setPadding(dp(4),dp(10),0,dp(8));root.addView(count);
        ListView list=new ListView(this);list.setDivider(null);list.setCacheColorHint(BG);list.setClipToPadding(false);list.setPadding(0,0,0,dp(12));root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        adapter=new BaseAdapter(){public int getCount(){return visible.size();}public Object getItem(int p){return visible.get(p);}public long getItemId(int p){return p;}
            public View getView(int position,View old,android.view.ViewGroup parent){Entry e=visible.get(position);LinearLayout outer=column();outer.setPadding(0,0,0,dp(8));LinearLayout row=new LinearLayout(AppRootActivity.this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(14),dp(10),dp(12),dp(10));row.setBackground(surface(CARD));LinearLayout words=column();TextView label=text(e.label,15,TEXT);label.setMaxLines(2);words.addView(label);TextView pkg=text(e.app.packageName,12,MUTED);pkg.setSingleLine();pkg.setEllipsize(TextUtils.TruncateAt.MIDDLE);words.addView(pkg);boolean allowed="allowed".equals(state.get("APP_ROOT_UID_"+e.app.uid));TextView detail=text((allowed?"Allowed":"Not allowed")+" · UID "+e.app.uid,12,allowed?ACCENT:MUTED);words.addView(detail);row.addView(words,new LinearLayout.LayoutParams(0,-2,1));Button manage=button(allowed?"Revoke":"Allow",()->confirm(e,allowed));manage.setEnabled(!busy);manage.setAlpha(busy?.5f:1);manage.setContentDescription((allowed?"Revoke root for ":"Allow root for ")+e.label);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(88),-2);p.leftMargin=dp(8);row.addView(manage,p);row.setOnClickListener(v->details(e));outer.addView(row);return outer;}};
        list.setAdapter(adapter);search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int c,int a){}public void onTextChanged(CharSequence s,int st,int b,int c){filter();}public void afterTextChanged(Editable e){}});
        GlassUi.install(root);reload(true);
    }
    private void filter(){String q=search.getText().toString().toLowerCase(Locale.ROOT).trim();visible.clear();for(Entry e:apps)if((e.label+" "+e.app.packageName+" "+e.app.uid).toLowerCase(Locale.ROOT).contains(q))visible.add(e);count.setText(visible.size()+" apps · tap a card for details");adapter.notifyDataSetChanged();}
    private interface Work {void run() throws Exception;}
    private void task(Work work,String message){if(busy)return;setBusy(true);status.setText("Working…");io.execute(()->{try{work.run();Map<String,String> next=backend.appRootStatus();runOnUiThread(()->{if(isDestroyed())return;state=next;setBusy(false);status.setText(message+" · "+("1".equals(next.get("APP_ROOT_RUNNING"))?"Running":"Stopped"));filter();});}catch(Exception e){runOnUiThread(()->{if(isDestroyed())return;setBusy(false);status.setText("Could not finish: "+e.getMessage());new GlassDialog.Builder(this).setTitle("App root access").setMessage(e.getMessage()).setPositiveButton("Close",null).show();});}});}
    private void setBusy(boolean value){busy=value;start.setEnabled(!value);refresh.setEnabled(!value);start.setAlpha(value?.5f:1);refresh.setAlpha(value?.5f:1);if(adapter!=null)adapter.notifyDataSetChanged();}
    private void reload(boolean loadApps){if(busy)return;task(()->{if(loadApps){ArrayList<Entry> next=new ArrayList<>();for(ApplicationInfo a:getPackageManager().getInstalledApplications(0))if(a.uid%100000>=10000&&a.uid%100000<90000)next.add(new Entry(a,a.loadLabel(getPackageManager()).toString()));next.sort(Comparator.comparing(e->e.label.toLowerCase(Locale.ROOT)));runOnUiThread(()->{if(!isDestroyed()){apps.clear();apps.addAll(next);filter();}});}},"Status updated");}
    private void confirm(Entry e,boolean revoke){String[] shared=getPackageManager().getPackagesForUid(e.app.uid);String msg=revoke?"Block future root connections for this UID. Already running root commands continue.":"Give "+e.label+" full root access? App updates or reinstalls require a new grant.";if(shared!=null&&shared.length>1)msg+="\n\nShared UID: this affects all these packages:\n"+String.join("\n",shared);new GlassDialog.Builder(this).setTitle(revoke?"Revoke root?":"Allow root?").setMessage(msg).setNegativeButton("Cancel",null).setPositiveButton(revoke?"Revoke":"Allow",(d,w)->task(()->backend.appRootGrant(e.app,!revoke),revoke?"Access revoked":"Access granted")).show();}
    private void details(Entry e){if(busy)return;String command=e.app.packageName.equals("com.termux")?"su -c id":"/system/xbin/su -c id";GlassDialog.Builder b=new GlassDialog.Builder(this).setTitle(e.label).setMessage(e.app.packageName+"\nUID "+e.app.uid+"\n\n"+command+"\n\nReopen the app after granting access. Compatible apps can discover su in /system/xbin. Termux uses its own local client. These grants control this service; existing sux and ADB access are separate.").setNegativeButton("Close",null).setPositiveButton("Copy command",(d,w)->((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Root command",command)));if(e.app.packageName.equals("com.termux"))b.setNeutralButton("Termux shortcut",(d,w)->task(()->backend.termuxShortcut(e.app),"Termux shortcut checked"));b.show();}
    @Override protected void onResume(){super.onResume();setup.resume();}
    @Override protected void onPause(){setup.pause();super.onPause();}
    @Override protected void onDestroy(){setup.close();io.shutdown();super.onDestroy();}
}
