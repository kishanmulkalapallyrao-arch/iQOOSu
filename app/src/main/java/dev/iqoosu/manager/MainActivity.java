package dev.iqoosu.manager;

import android.app.*;
import android.os.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    protected boolean settingsScreen(){return false;}
    private static final int BG=0xff111017, TEXT=0xfff1edf7, MUTED=0xffb6b0c2;
    private int CARD, ACCENT, INK=0xff0f1115;
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static final ExecutorService rootProbe=Executors.newSingleThreadExecutor();
    private RootBackend backend;
    private RootSetup rootSetup;
    private TextView setupDetail, setupBadge;
    private View setupAction;
    private Typeface zygiskRegular, zygiskMedium;
    private final StatusCache statusCache=StatusCache.ROOT;
    private Map<String,String> state=statusCache.snapshot();
    private LinearLayout root, content;
    private View floatingNav;
    private int bottomInset;
    private ProgressBar taskProgress;
    private final int[] tabScroll=new int[4];
    private int restoreScroll=-1;
    private String pendingExport="";
    private String certQuery="";
    private ScrollView scroll;
    private boolean zygiskPage, certificatePage, toolsPage, busy, resumed;
    private boolean checkingRoot, directRoot, automaticStatus;
    private int probeGeneration;
    private org.json.JSONObject keys;
    private final Map<String,org.json.JSONObject> ports=new HashMap<>();
    private final Map<String,String> wifiResults=new HashMap<>();
    private String toolsSection="", keyQuery="";
    private String message="", error="";
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable cacheChanged=()->handler.post(()->{if(resumed&&!isDestroyed()&&!busy){state=statusCache.snapshot();if(!checkingRoot&&directRoot&&!state.containsKey("ROOT"))state.put("ROOT","1");render();scheduleStatus();}});
    private final Runnable poll=()->{
        if(!resumed || isDestroyed())return;
        long delay=statusCache.delay(SystemClock.elapsedRealtime());
        if(delay<0)return;
        if(busy || checkingRoot || (!directRoot && rootSetup.busy())){handler.postDelayed(this.poll,250);return;}
        if(delay>0){handler.postDelayed(this.poll,delay);return;}
        if(getCurrentFocus() instanceof EditText){handler.postDelayed(this.poll,2000);return;}
        perform("status",()->backend.execute("status"),true);
    };
    private void scheduleStatus(){handler.removeCallbacks(poll);if(resumed){long delay=statusCache.delay(SystemClock.elapsedRealtime());if(delay>=0)handler.postDelayed(poll,delay);}}

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        zygiskRegular=Typeface.createFromAsset(getAssets(),"fonts/Poppins-Regular.ttf");
        zygiskMedium=Typeface.createFromAsset(getAssets(),"fonts/Poppins-SemiBold.ttf");
        if(b!=null){zygiskPage=b.getBoolean("page");certificatePage=b.getBoolean("certPage");toolsPage=b.getBoolean("toolsPage");toolsSection=b.getString("section","");vendorMode=b.getString("vendorMode","game");pendingExport=b.getString("export","");certQuery=b.getString("certQuery","");int[] saved=b.getIntArray("tabScroll");if(saved!=null&&saved.length==4)System.arraycopy(saved,0,tabScroll,0,4);restoreScroll=b.getInt("scrollY",0);}
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        rootSetup=new RootSetup(this,this::updateRootSetup,()->{saveRoot(true);statusCache.invalidate();scheduleStatus();});
        backend=new RootBackend(this,rootSetup);
        render();
    }
    private static final long ROOT_TTL_MS=600_000L;
    private String rootStamp(){
        try{return android.provider.Settings.Global.getInt(getContentResolver(),"boot_count",0)+":"+getPackageManager().getPackageInfo(getPackageName(),0).lastUpdateTime;}
        catch(Exception e){return "";}
    }
    private android.content.SharedPreferences rootPrefs(){return getSharedPreferences("root_probe",0);}
    /** Returns 1/0 for a still-valid cached probe, -1 when absent, expired, or the boot/app build changed. */
    private int cachedRoot(){
        android.content.SharedPreferences p=rootPrefs();
        long age=System.currentTimeMillis()-p.getLong("at",0);
        if(age<0||age>=ROOT_TTL_MS||!rootStamp().equals(p.getString("stamp","")))return -1;
        return p.getBoolean("verified",false)?1:0;
    }
    private void saveRoot(boolean verified){rootPrefs().edit().putBoolean("verified",verified).putLong("at",System.currentTimeMillis()).putString("stamp",rootStamp()).apply();}
    @Override protected void onResume(){
        super.onResume();resumed=true;statusCache.subscribe(cacheChanged);
        state=statusCache.snapshot();
        int cached=cachedRoot();
        // A fresh persisted probe stands in for ROOT after process death; it is never trusted for a failed probe.
        if(!state.containsKey("ROOT")&&cached==1){state.put("ROOT","1");backend.assumeDirectRoot();}
        checkingRoot=!state.containsKey("ROOT")&&cached<0;directRoot=yes("ROOT");
        rootSetup.existingRootVerified(directRoot);render();
        if(directRoot)finasuStateLoaded=false;
        final int generation=++probeGeneration;
        final long statusRevision=statusCache.revision();
        // Re-verify silently in the background only once the cached result has expired or was invalidated.
        if(cached<0||cached==0)rootProbe.execute(()->{
            boolean verified=backend.verifyExistingRoot();
            saveRoot(verified);
            handler.post(()->{
                if(!resumed || isDestroyed() || generation!=probeGeneration)return;
                boolean wasChecking=checkingRoot;
                checkingRoot=false;
                state=statusCache.snapshot();
                // A full status completed during the probe is authoritative.
                if(statusCache.revision()==statusRevision || !state.containsKey("ROOT"))state.put("ROOT",verified?"1":"0");
                boolean changed=directRoot!=yes("ROOT");
                directRoot=yes("ROOT");rootSetup.existingRootVerified(directRoot);
                if(directRoot)finasuStateLoaded=false;
                if((wasChecking||changed)&&!(getCurrentFocus() instanceof EditText))render();
                scheduleStatus();
            });
        });
        rootSetup.resume();scheduleStatus();
        if(toolsPage&&toolsSection.equals("OriginOS apps"))handler.postDelayed(vendorResumeCheck,200);
    }
    @Override protected void onPause(){super.onPause();resumed=false;++probeGeneration;statusCache.unsubscribe(cacheChanged);rootSetup.pause();handler.removeCallbacks(poll);handler.removeCallbacks(vendorResumeCheck);}
    @Override protected void onDestroy(){super.onDestroy();rootSetup.close();}
    @Override public void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putBoolean("page",zygiskPage);b.putBoolean("certPage",certificatePage);b.putBoolean("toolsPage",toolsPage);b.putString("section",toolsSection);b.putString("vendorMode",vendorMode);b.putString("export",pendingExport);b.putString("certQuery",certQuery);b.putIntArray("tabScroll",tabScroll);b.putInt("scrollY",scroll==null?0:scroll.getScrollY());}
    @Override public void onBackPressed(){if(settingsScreen()){if(!toolsSection.isEmpty()){toolsSection="";scroll=null;render();}else super.onBackPressed();return;}if(toolsPage&&!toolsSection.isEmpty()){toolsSection="";scroll=null;render();}else if(zygiskPage||certificatePage||toolsPage){zygiskPage=false;certificatePage=false;toolsPage=false;scroll=null;render();}else super.onBackPressed();}
    private int tab(){return toolsPage?3:certificatePage?2:zygiskPage?1:0;}
    private void selectTab(int target){
        if(target<0||target>3||target==tab())return;
        int previous=tab();if(scroll!=null)tabScroll[previous]=scroll.getScrollY();
        zygiskPage=target==1;certificatePage=target==2;toolsPage=target==3;toolsSection="";
        restoreScroll=tabScroll[target];scroll=null;render();
        if(!Appearance.prefs(this).getBoolean("reduce_motion",false)&&android.animation.ValueAnimator.areAnimatorsEnabled()){
            content.setTranslationX(dp(target>previous?18:-18));content.setAlpha(.65f);
            content.animate().translationX(0).alpha(1).setDuration(180).start();
        }
    }
    private void styleSwitch(Switch toggle){
        int[][] states={{android.R.attr.state_checked},{}};
        toggle.setThumbTintList(new ColorStateList(states,new int[]{ACCENT,0xffbbb9c5}));
        toggle.setTrackTintList(new ColorStateList(states,new int[]{0xff756480,0xff55525e}));
        toggle.setSwitchPadding(dp(12));toggle.setMinHeight(dp(48));toggle.setTypeface(zygiskRegular);
    }
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private boolean yes(String key){return "1".equals(state.get(key));}
    private String get(String key){String value=state.get(key);return value==null||value.isEmpty()?"Unknown":value;}
    private LinearLayout column(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView text(String str,int sp,int color){TextView v=new TextView(this);v.setText(str);v.setTextSize(sp);v.setTypeface(sp>=16?zygiskMedium:zygiskRegular);v.setTextColor(color);v.setFontFeatureSettings("kern");v.setIncludeFontPadding(false);v.setLineSpacing(dp(2),1);return v;}
    private void space(LinearLayout box,int height){View v=new View(this);box.addView(v,new LinearLayout.LayoutParams(1,dp(height)));}
    private LinearLayout card(){LinearLayout v=column();v.setPadding(dp(16),dp(16),dp(16),dp(16));v.setBackground(shape(CARD,20));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(10);content.addView(v,lp);return v;}
    private Button button(String title,Runnable action){Button b=new Button(this);b.setText(title);b.setTextSize(14);b.setAllCaps(false);b.setTypeface(zygiskMedium);b.setTextColor(INK);b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000),shape(ACCENT,12),null));b.setMinHeight(dp(44));b.setMinimumHeight(dp(44));b.setPadding(dp(12),dp(8),dp(12),dp(8));b.setEnabled(!busy);b.setAlpha(busy?.5f:1);b.setOnClickListener(v->action.run());return b;}
    private View iconButton(String kind,String label,Runnable click,boolean selected){
        ImageButton b=new ImageButton(this);b.setImageDrawable(new Icon(kind,selected?ACCENT:MUTED));b.setScaleType(ImageView.ScaleType.CENTER);b.setSelected(selected);b.setContentDescription(label);b.setTooltipText(label);b.setPadding(0,0,0,0);b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33dfc4f3),shape(selected?0x35dfc4f3:Color.TRANSPARENT,28),null));b.setOnClickListener(v->click.run());b.setEnabled(true);return b;
    }
    private void row(LinearLayout parent,String icon,String title,String value){row(parent,icon,title,value,TEXT);}
    private void row(LinearLayout parent,String icon,String title,String value,int valueColor){row(parent,icon,title,value,valueColor,null);}
    private void row(LinearLayout parent,String icon,String title,String value,int valueColor,Runnable action){
        LinearLayout line=new LinearLayout(this);line.setGravity(Gravity.CENTER_VERTICAL);
        ImageView img=new ImageView(this);img.setImageDrawable(new Icon(icon,MUTED));img.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams il=new LinearLayout.LayoutParams(dp(21),dp(23));il.rightMargin=dp(14);line.addView(img,il);
        LinearLayout words=column();words.addView(text(title,12,MUTED));space(words,2);TextView val=text(value,14,valueColor);val.setMaxLines(2);val.setEllipsize(android.text.TextUtils.TruncateAt.END);line.setMinimumHeight(dp(52));line.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22dfc4f3),null,shape(Color.WHITE,12)));line.setFocusable(true);line.setOnClickListener(v->{if(action!=null)action.run();else info(title,value);});val.setLineSpacing(dp(1),1);words.addView(val);line.addView(words,new LinearLayout.LayoutParams(0,-2,1));parent.addView(line);space(parent,10);
    }
    private String runtime(String prefix){
        if(!yes("ROOT"))return "Unknown";
        if(prefix.equals("NOMOUNT")&&yes("NOMOUNT_BLOCKED"))return "Driver unavailable";
        if(prefix.equals("HMA") && yes("HMA_LOADED") && !yes("HMA_RUNNING")) return hmaMode();
        if(yes(prefix+"_RUNNING") && yes(prefix+"_LOADED"))return "Running · loaded";
        if(yes(prefix+"_RUNNING"))return "Running · restart to load";
        if(yes(prefix+"_LOADED"))return "Stopped · restart to unload";
        if(yes(prefix+"_DESIRED"))return "Enabled · restart to load";
        return "Inactive";
    }
    private String seccomp(String value){return StatusCodec.seccompLabel(value);}

    private void render(){
        ACCENT=Appearance.accent(this);CARD=settingsScreen()?0xff211e29:Appearance.panel(this,0xff211e29);
        setupDetail=null;setupBadge=null;setupAction=null;
        int oldY=restoreScroll>=0?restoreScroll:scroll==null?0:scroll.getScrollY();restoreScroll=-1;floatingNav=null;
        root=column();root.setFocusableInTouchMode(true);root.requestFocus();root.setBackground(settingsScreen()?new ColorDrawable(BG):Appearance.background(this));root.setPadding(dp(16),dp(8),dp(16),settingsScreen()?0:dp(72)+bottomInset);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            bottomInset=insets.getSystemWindowInsetBottom();
            v.setPadding(dp(16)+insets.getSystemWindowInsetLeft(),dp(8)+insets.getSystemWindowInsetTop(),dp(16)+insets.getSystemWindowInsetRight(),settingsScreen()?bottomInset:dp(72)+bottomInset);
            if(floatingNav!=null)floatingNav.setPadding(0,0,0,bottomInset);
            return insets.consumeSystemWindowInsets();});
        FrameLayout frame=new FrameLayout(this);frame.setBackground(settingsScreen()?new ColorDrawable(BG):Appearance.background(this));frame.addView(root,new FrameLayout.LayoutParams(-1,-1));setContentView(frame);
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);header.setPadding(0,0,0,dp(8));
        if(settingsScreen()||toolsPage&&!toolsSection.isEmpty()){
            LinearLayout.LayoutParams backLp=new LinearLayout.LayoutParams(dp(48),dp(48));backLp.setMarginEnd(dp(12));
            header.addView(ghost(iconButton("back","Back",this::onBackPressed,false)),backLp);
        }
        TextView name=text(settingsScreen()?(toolsSection.isEmpty()?"Settings":toolsSection):toolsPage?(toolsSection.isEmpty()?"Tools":toolsSection):certificatePage?"Certificates":zygiskPage?"Zygisk":"IQOOSu",22,TEXT);name.setMaxLines(1);name.setEllipsize(android.text.TextUtils.TruncateAt.END);header.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        if(!settingsScreen()&&!(toolsPage&&!toolsSection.isEmpty())){
        header.addView(ghost(iconButton("settings","Settings",()->startActivity(new Intent(this,SettingsActivity.class)),false)),new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout.LayoutParams refreshLp=new LinearLayout.LayoutParams(dp(48),dp(48));refreshLp.leftMargin=dp(4);
        header.addView(ghost(iconButton("refresh","Refresh status",()->run("status"),false)),refreshLp);
        LinearLayout.LayoutParams powerLp=new LinearLayout.LayoutParams(dp(48),dp(48));powerLp.leftMargin=dp(4);
        header.addView(ghost(iconButton("power","Restart Android framework",this::confirmRestart,false)),powerLp);
        }
        root.addView(header);
        taskProgress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);taskProgress.setIndeterminate(true);taskProgress.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));taskProgress.setContentDescription("Reading status or applying change");taskProgress.setVisibility(busy?View.VISIBLE:View.INVISIBLE);root.addView(taskProgress,new LinearLayout.LayoutParams(-1,dp(3)));
        scroll=settingsScreen()?new ScrollView(this):new TabScrollView(this,direction->{if(toolsSection.isEmpty()&&Appearance.prefs(this).getBoolean("swipe_tabs",true))selectTab(tab()+direction);});scroll.setFillViewport(true);scroll.setClipToPadding(false);scroll.setVerticalScrollBarEnabled(false);
        content=column();content.setPadding(0,dp(8),0,dp(16));scroll.addView(content);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(settingsScreen()){if(toolsSection.equals("App privacy"))drawPrivacy();else if(toolsSection.equals("SUSFS"))drawSusfs();else drawSettings();}else if(toolsPage)drawTools();else if(certificatePage)drawCertificates();else if(zygiskPage)drawZygisk();else drawHome();
        if(!settingsScreen()&&!toolsPage&&!certificatePage&&!zygiskPage)refreshFinaSUState();
        if(!settingsScreen()){
        LinearLayout bar=column();bar.setBackgroundColor(0xff19161f);bar.setPadding(0,0,0,bottomInset);
        View rule=new View(this);rule.setBackgroundColor(0x1affffff);bar.addView(rule,new LinearLayout.LayoutParams(-1,dp(1)));
        LinearLayout nav=new LinearLayout(this);int current=tab();
        String[][] tabs={{"home","Home"},{"layers","Zygisk"},{"certificate","Certificates"},{"tools","Tools"}};
        for(int i=0;i<tabs.length;i++)nav.addView(navTab(tabs[i][0],tabs[i][1],i,i==current),new LinearLayout.LayoutParams(0,dp(72),1));
        bar.addView(nav,new LinearLayout.LayoutParams(-1,-2));
        floatingNav=bar;frame.addView(bar,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        }
        String restartError=get("RESTART_ERROR");
        boolean recovering=yes("RECOVERING");
        boolean retrying=yes("STATUS_STALE") || !yes("ROOT");
        boolean hasFailure=yes("STATUS_STALE") || !error.isEmpty() || (!recovering && !restartError.equals("Unknown"));
        boolean foregroundWork=busy && (!automaticStatus || !yes("ROOT"));
        boolean ready=!checkingRoot && !foregroundWork && !recovering && !hasFailure && !yes("PENDING") && yes("ROOT");
        String statusTitle=checkingRoot?"Checking root":foregroundWork?(message.startsWith("Refreshing")?"Synchronizing status":"Applying changes"):recovering?"Restoring app root":retrying?"Retrying root status":hasFailure?"Needs attention":yes("PENDING")?"Framework restart needed":toolsPage?"Device tools":certificatePage?"Certificate overlays":zygiskPage?"Zygisk runtime":yes("ROOT")?"Su Root active":"Root access unavailable";
        String selinuxState=get("SELINUX");
        String homeReadySub="Binary: sux \u00b7 UID 0 \u00b7 "+(selinuxState.equals("Unknown")?"root access verified":"SELinux "+selinuxState+" \u00b7 verified");
        String statusDetail=checkingRoot?"Verifying existing root access\u2026":foregroundWork?message:recovering?"Recovery running \u00b7 retries automatically":retrying?(yes("ROOT")?"Root verified \u00b7 refreshing snapshot":"Checking root again automatically"):hasFailure?"Tap to inspect error details":yes("PENDING")?(yes("ROOT")?"Runtime change pending \u00b7 root is active":"Tap to restart Android framework"):certificatePage?(yes("CA_SYSTEM")&&yes("CA_CONSCRYPT")?"System + Conscrypt active":yes("CA_DESIRED")?"Overlay verification needed":"Inactive \u00b7 this boot only"):zygiskPage?(runtime("ZN")+" \u00b7 this boot"):homeReadySub;
        boolean warnState=hasFailure || yes("PENDING");
        boolean quiet=yes("PENDING")&&!hasFailure;
        int bannerBg=CARD;
        int bannerStroke=ready?0x44a9dfbe:quiet?0x2effffff:warnState?0x55ffbf9a:0x1affffff;
        int iconTint=ready?0xffa9dfbe:quiet?TEXT:warnState?0xffffbf9a:ACCENT;
        int iconBoxBg=ready?0x22a9dfbe:quiet?0x1affffff:warnState?0x26ffbf9a:0x22dfc4f3;
        GradientDrawable bannerShape=shape(bannerBg,16);
        
        LinearLayout status=new LinearLayout(this);status.setGravity(Gravity.CENTER_VERTICAL);status.setPadding(dp(14),dp(10),dp(14),dp(10));status.setBackground(new RippleDrawable(ColorStateList.valueOf(0x28dfc4f3),bannerShape,null));
        FrameLayout iconWrap=new FrameLayout(this);iconWrap.setBackground(shape(iconBoxBg,13));
        ImageView statusIcon=new ImageView(this);statusIcon.setImageDrawable(new Icon(busy?"refresh":hasFailure?"info":yes("PENDING")?"power":certificatePage?"certificate":zygiskPage?"layers":"root",iconTint));statusIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams icLp=new FrameLayout.LayoutParams(dp(22),dp(22),Gravity.CENTER);iconWrap.addView(statusIcon,icLp);
        LinearLayout.LayoutParams si=new LinearLayout.LayoutParams(dp(40),dp(40));si.rightMargin=dp(12);status.addView(iconWrap,si);
        LinearLayout statusWords=column();
        LinearLayout headingRow=new LinearLayout(this);headingRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView statusHeading=text(statusTitle,15,TEXT);statusHeading.setTypeface(zygiskMedium);statusHeading.setMaxLines(1);statusHeading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headingRow.addView(statusHeading,new LinearLayout.LayoutParams(0,-2,1));
        // A framework restart is a runtime concern; root access is separate.
        // Both are always visible so the two states are never confused.
        boolean rootOn=yes("ROOT");
        String rootLabel=checkingRoot?"ROOT \u2026":rootOn?"ROOT":"NO ROOT";
        int rootFg=checkingRoot?MUTED:rootOn?0xffa9dfbe:0xffffbf9a;
        int rootBg=checkingRoot?0x1affffff:rootOn?0x24a9dfbe:0x26ffbf9a;
        TextView rootPill=text(rootLabel,10,rootFg);rootPill.setTypeface(zygiskMedium);rootPill.setPadding(dp(8),dp(3),dp(8),dp(3));
        rootPill.setBackground(shape(rootBg,9));
        rootPill.setContentDescription(rootOn?"Root access is active":"Root access is not active");
        LinearLayout.LayoutParams rootPillLp=new LinearLayout.LayoutParams(-2,-2);rootPillLp.leftMargin=dp(8);
        headingRow.addView(rootPill,rootPillLp);
        statusWords.addView(headingRow);space(statusWords,2);
        TextView statusSub=text(statusDetail,12,ready?0xffc9c7d6:MUTED);statusSub.setTypeface(zygiskRegular);statusSub.setMaxLines(2);statusSub.setEllipsize(android.text.TextUtils.TruncateAt.END);statusWords.addView(statusSub);
        String pillLabel=ready?"VERIFIED":yes("PENDING")?"RESTART":hasFailure?"REVIEW":(busy||checkingRoot||recovering)?"SYNC":"STANDBY";
        int pillFg=ready?0xffa9dfbe:quiet?TEXT:warnState?0xffffbf9a:ACCENT;
        int pillBg=ready?0x24a9dfbe:quiet?0x1affffff:warnState?0x26ffbf9a:0x22dfc4f3;
        TextView statusPill=text(pillLabel,10,pillFg);statusPill.setTypeface(zygiskMedium);statusPill.setPadding(dp(9),dp(4),dp(9),dp(4));
        GradientDrawable pillDraw=shape(pillBg,10);statusPill.setBackground(pillDraw);
        LinearLayout.LayoutParams pillLp=new LinearLayout.LayoutParams(-2,-2);pillLp.leftMargin=dp(8);
        status.addView(statusWords,new LinearLayout.LayoutParams(0,-2,1));
        status.addView(statusPill,pillLp);
        status.setContentDescription(statusTitle+". "+statusDetail+". "+(rootOn?"Root access is active.":"Root access is not active."));status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setOnClickListener(v->{if(busy || checkingRoot)return;if(recovering){run("status");return;}if(!restartError.equals("Unknown"))new GlassDialog.Builder(this).setTitle("App root recovery").setMessage(restartError+"\n\nRetry restores app root without restarting Android again. If a framework restart was rejected, use the power button to retry that restart.").setNegativeButton("Close",null).setPositiveButton("Retry recovery",(d,w)->run("recover")).show();else if(!error.isEmpty())new GlassDialog.Builder(this).setTitle("Couldn\u2019t finish").setMessage(error).setNegativeButton("Close",null).setPositiveButton("Refresh",(d,w)->run("status")).show();else if(yes("PENDING"))confirmRestart();else run("status");});
        LinearLayout.LayoutParams statusLp=new LinearLayout.LayoutParams(-1,-2);status.setMinimumHeight(dp(68));statusLp.bottomMargin=dp(8);if(!settingsScreen()&&(!toolsPage&&!certificatePage&&!zygiskPage||hasFailure||yes("PENDING")||busy||checkingRoot))root.addView(status,1,statusLp);
        GlassUi.install(root);
        final ScrollView restored=scroll;restored.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener(){public boolean onPreDraw(){restored.getViewTreeObserver().removeOnPreDrawListener(this);restored.scrollTo(0,oldY);return true;}});
    }
    private String originOsLabel(){
        android.content.SharedPreferences prefs=getSharedPreferences("device-info",MODE_PRIVATE);
        String value=state.get("ORIGIN_OS");
        if(value!=null&&!value.trim().isEmpty()){
            value=value.trim();
            if(!value.equals(prefs.getString(Build.FINGERPRINT,"")))prefs.edit().putString(Build.FINGERPRINT,value).apply();
        }else value=prefs.getString(Build.FINGERPRINT,"");
        if(value.isEmpty())return "";
        return " · "+value.replaceFirst("(?i)^OriginOS\\s*", "OOS ");
    }
    private void drawHome(){
        drawRootSetup();
        LinearLayout device=card();
        settingsRow(device,"phone",Build.MODEL,"Android "+Build.VERSION.RELEASE+originOsLabel(),()->info("Device details",
            "Device: "+Build.MANUFACTURER+" "+Build.MODEL+"\nAndroid: "+Build.VERSION.RELEASE+originOsLabel()+
            "\nKernel: "+System.getProperty("os.version","Unknown")+"\nManager: "+managerVersion()+"\n\nFingerprint\n"+Build.FINGERPRINT));
        section("Runtime");
        LinearLayout c=card();
        settingsRow(c,"layers","Zygisk Next",runtime("ZN"),()->selectTab(1));
        settingsRow(c,"shield","Vector",runtime("VECTOR"),()->selectTab(1));
        settingsRow(c,"certificate","Certificate overlays",yes("CA_SYSTEM")&&yes("CA_CONSCRYPT")?"System + Conscrypt active":yes("CA_DESIRED")?"Needs attention":"Inactive",()->selectTab(2));
        drawFinaSU();
        section("Security");
        LinearLayout security=card();
        settingsRow(security,"shield","SELinux",get("SELINUX"),this::selinuxDialog);
        settingsRow(security,"filter","Process protection","Seccomp: "+seccomp(RootBackend.appSeccomp()),()->info("Process protection","Seccomp is enforced per process. IQOOSu: "+seccomp(RootBackend.appSeccomp())));
        settingsRow(security,"chip","Kernel controls","View defense and pointer state",()->info("Kernel controls","hooks_defend: "+kdefLabel()+"\nkptr_restrict: "+kptrLabel()+"\nkptr_dfd_on: "+kptrDfdLabel()));
        LinearLayout credit=card();
        settingsRow(credit,"code","App made by xAmarnath","IQOOSu "+managerVersion()+" · GitHub",()->{
            try{startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://github.com/xAmarnath")));}
            catch(android.content.ActivityNotFoundException e){info("xAmarnath","https://github.com/xAmarnath");}
        });
    }
    private Map<String,String> finasuState=new HashMap<>();
    private String finasuError="";
    private volatile boolean finasuStateLoaded;
    private static final String FINASU_DOWNLOAD="https://github.com/LyraVoid/FinaSU/releases/latest";
    private void drawFinaSU(){
        section("FinaSU");
        LinearLayout c=card();
        boolean rootReady=yes("ROOT");
        boolean kernel="1".equals(finasuState.get("FINASU_KERNEL"));
        boolean daemon="1".equals(finasuState.get("FINASU_KSUD"));
        boolean manager="1".equals(finasuState.get("FINASU_MANAGER"));
        int tone=kernel?0xffa9dfbe:0xffffbf9a;
        String label=!rootReady?"Root required":kernel?"Loaded":daemon?"Module needed":"Not loaded";

        // Header: name on the left, a single status pill on the right.
        LinearLayout head=new LinearLayout(this);head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(text("FinaSU",16,TEXT),new LinearLayout.LayoutParams(0,-2,1));
        View pillView=pill(label,tone,(tone&0xffffff)|0x22000000,(tone&0xffffff)|0x55000000,true,false);
        pillView.setOnClickListener(v->finasuAction("status"));
        head.addView(pillView);
        c.addView(head);space(c,4);

        String release=finasuState.getOrDefault("FINASU_RELEASE","");
        String build=finasuState.getOrDefault("FINASU_BUILD","");
        String daemonLabel;
        if(!release.isEmpty())daemonLabel="v"+release+(build.isEmpty()?"":" · build "+build);
        else{
            String version=finasuState.getOrDefault("FINASU_VERSION","");
            int at=version.indexOf(' ');
            daemonLabel=at>0?version.substring(0,at):"Not installed";
        }
        row(c,"code","Userspace daemon",daemon?daemonLabel:"Not installed",daemon?TEXT:MUTED);
        row(c,"chip","Kernel module",kernel?"Loaded":"Not loaded",kernel?TEXT:MUTED);
        row(c,"phone","Manager app",manager?"Installed":"Not installed",manager?TEXT:MUTED);

        if(!finasuError.isEmpty()){space(c,2);c.addView(text(finasuError,12,0xffffbf9a));}
        else if(finasuState.isEmpty()&&rootReady){space(c,2);c.addView(text("Reading FinaSU state…",12,MUTED));}

        space(c,10);
        LinearLayout line=new ActionRow(this);
        Button load=button("Load FinaSU",this::confirmLoadFinaSU);
        Button kernelOnly=secondary("Load kernel SU",this::confirmLoadKernelSU);
        enable(load,rootReady&&!busy);enable(kernelOnly,rootReady&&!busy);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(44),1);lp.rightMargin=dp(8);
        line.addView(load,lp);line.addView(kernelOnly,new LinearLayout.LayoutParams(0,dp(44),1));
        c.addView(line);space(c,6);

        // One tappable link line instead of a filled button.
        String url=finasuState.getOrDefault("FINASU_MANAGER_URL",FINASU_DOWNLOAD);
        String fileName="FinaSU manager";
        if(!release.isEmpty())fileName="FinaSU v"+release+(build.isEmpty()?"":"_"+build)+"-release.apk";
        LinearLayout linkLine=new LinearLayout(this);linkLine.setGravity(Gravity.CENTER_VERTICAL);
        TextView link=text(fileName,14,ACCENT);
        link.setMaxLines(2);link.setEllipsize(android.text.TextUtils.TruncateAt.END);
        link.setMinHeight(dp(44));link.setGravity(Gravity.CENTER_VERTICAL);
        link.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22dfc4f3),null,shape(Color.TRANSPARENT,12)));
        link.setClickable(true);link.setFocusable(true);
        link.setContentDescription("Download "+fileName+" from the official FinaSU release page");
        link.setOnClickListener(v->openLink(url,"FinaSU releases"));
        linkLine.addView(link,new LinearLayout.LayoutParams(0,dp(44),1));
        ImageView chevron=new ImageView(this);chevron.setImageDrawable(new Icon("chevron",MUTED));
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        linkLine.addView(chevron,new LinearLayout.LayoutParams(dp(20),dp(20)));
        c.addView(linkLine);
        c.addView(text(release.isEmpty()
            ? "The manager app is not bundled. Load the kernel module first, then install it from the official release page."
            : "The manager app is not bundled. Install v"+release+" to match the bundled daemon.",12,MUTED));
    }
    private void openLink(String url,String title){
        try{startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url)));}
        catch(android.content.ActivityNotFoundException e){info(title,url);}
    }
    private void finasuAction(String action){
        if(busy)return;
        busy=true;finasuError="";message="Loading FinaSU…";render();
        worker.execute(()->{try{
            String output=backend.finasu(action);
            Map<String,String> data=RootBackend.parse(output);
            runOnUiThread(()->{if(isDestroyed())return;busy=false;message="";finasuState=data;render();});
        }catch(Exception e){runOnUiThread(()->{if(isDestroyed())return;busy=false;message="";finasuError=e.getMessage()==null?e.toString():e.getMessage();render();});}});
    }
    /** Quiet one-shot state read. Never blocks the UI and never marks the app busy. */
    private void refreshFinaSUState(){
        if(finasuStateLoaded||busy||!yes("ROOT"))return;
        finasuStateLoaded=true;
        worker.execute(()->{try{
            Map<String,String> data=RootBackend.parse(backend.finasu("status"));
            runOnUiThread(()->{if(isDestroyed())return;finasuState=data;render();});
        }catch(Exception ignored){}});
    }
    private void confirmLoadFinaSU(){
        if(!yes("ROOT")){info("Root required","Gain root access before loading FinaSU.");return;}
        new GlassDialog.Builder(this).setTitle("Load FinaSU?")
            .setMessage("This installs the FinaSU userspace daemon, then loads the KernelSU kernel module that matches this kernel. Nothing is flashed and no boot image is patched. The manager app is a separate download.")
            .setNegativeButton("Cancel",null).setPositiveButton("Load",(d,w)->finasuAction("load-finasu")).show();
    }
    private void confirmLoadKernelSU(){
        if(!yes("ROOT")){info("Root required","Gain root access before loading the kernel module.");return;}
        new GlassDialog.Builder(this).setTitle("Load KernelSU module?")
            .setMessage("This loads only the KernelSU kernel module that matches this kernel. Nothing is flashed. A kernel mismatch is reported and nothing is changed.")
            .setNegativeButton("Cancel",null).setPositiveButton("Load",(d,w)->finasuAction("load-kernel")).show();
    }
    private String kdefLabel(){String v=get("DEF_ON");if(v.equals("Unknown")||v.equals("unavailable"))return "Unavailable";return v.equals("1")?"Defended (1)":"Neutralized ("+v+")";}
    private int kdefColor(){String v=get("DEF_ON");if(v.equals("Unknown")||v.equals("unavailable"))return MUTED;return v.equals("1")?0xffffbf9a:0xffa9dfbe;}
    private String kptrLabel(){String v=get("KPTR_RESTRICT");if(v.equals("Unknown")||v.equals("unavailable"))return "Unavailable";return v.equals("0")?"Unrestricted (0)":"Restricted ("+v+")";}
    private int kptrColor(){String v=get("KPTR_RESTRICT");if(v.equals("0"))return 0xffa9dfbe;if(v.equals("Unknown")||v.equals("unavailable"))return MUTED;return 0xffffbf9a;}
    private String kptrDfdLabel(){String v=get("KPTR_DFD_ON");if(v.equals("Unknown")||v.equals("unavailable"))return "Unavailable";return v.equals("0")?"Disabled (0)":"Enabled ("+v+")";}
    private int kptrDfdColor(){String v=get("KPTR_DFD_ON");if(v.equals("0"))return 0xffa9dfbe;if(v.equals("Unknown")||v.equals("unavailable"))return MUTED;return 0xffffbf9a;}
    private String managerVersion(){
        try{return getPackageManager().getPackageInfo(getPackageName(),0).versionName;}
        catch(android.content.pm.PackageManager.NameNotFoundException e){return "Unknown";}
    }
    private void drawRootSetup(){
        if(yes("ROOT")&&!rootSetup.busy())return;
        LinearLayout c=card();
        LinearLayout topRow=new LinearLayout(this);topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=text("Root access",16,TEXT);
        topRow.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        setupBadge=text(rootSetup.badgeText(),10,ACCENT);setupBadge.setTypeface(zygiskMedium);
        setupBadge.setPadding(dp(9),dp(3),dp(9),dp(3));
        topRow.addView(setupBadge);
        c.addView(topRow);space(c,6);

        setupDetail=text(rootSetup.detail(),12,MUTED);setupDetail.setMaxLines(2);
        setupDetail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        setupDetail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        c.addView(setupDetail);space(c,8);

        boolean compat=rootSetup.kernelCompatible();
        String krel=rootSetup.kernelRelease();
        LinearLayout pills=new LinearLayout(this);pills.setGravity(Gravity.CENTER_VERTICAL);
        int tone=compat?0xffa9dfbe:0xffffbf9a;
        LinearLayout verdict=pill(compat?"Kernel compatible":"Kernel blocked",tone,(tone&0xffffff)|0x22000000,(tone&0xffffff)|0x55000000,true,false);
        LinearLayout release=pill(krel,MUTED,0x14ffffff,0x1fffffff,false,true);
        verdict.setOnClickListener(v->showDiagnostics(rootSetup.preflightReport()));release.setOnClickListener(v->showDiagnostics(rootSetup.preflightReport()));
        pills.addView(verdict,new LinearLayout.LayoutParams(-2,-2));
        LinearLayout.LayoutParams relLp=new LinearLayout.LayoutParams(0,-2,1);relLp.leftMargin=dp(8);pills.addView(release,relLp);
        c.addView(pills);
        if(!compat){
            space(c,8);
            StringBuilder sb=new StringBuilder("Supported TARGETS:\n");
            for(String t:rootSetup.supportedTargets())sb.append("\u2022 ").append(t).append('\n');
            TextView pfTargets=text(sb.toString().trim(),11,MUTED);pfTargets.setTypeface(Typeface.MONOSPACE);
            c.addView(pfTargets);
        }
        space(c,12);

        LinearLayout actions=new ActionRow(this);
        Button primaryBtn=button(rootSetup.label(),()->rootSetup.action());
        setupAction=primaryBtn;
        LinearLayout.LayoutParams primary=new LinearLayout.LayoutParams(0,-2,1);primary.rightMargin=dp(8);actions.addView(primaryBtn,primary);
        Button logs=secondary("Logs",()->showDiagnostics(rootSetup.logs()));logs.setEnabled(true);logs.setAlpha(1);
        LinearLayout.LayoutParams secondary=new LinearLayout.LayoutParams(0,-2,1);secondary.rightMargin=dp(8);actions.addView(logs,secondary);
        c.addView(actions);space(c,8);actions=new LinearLayout(this);actions.setGravity(Gravity.CENTER_VERTICAL);
        View adbSetup=iconButton("settings","Open ADB setup",()->rootSetup.openAdbSettings(),false);adbSetup.setEnabled(true);actions.addView(adbSetup,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView setupLabel=text("Wireless ADB setup",13,MUTED);setupLabel.setOnClickListener(v->rootSetup.openAdbSettings());setupLabel.setMinHeight(dp(48));setupLabel.setGravity(Gravity.CENTER_VERTICAL);actions.addView(setupLabel,new LinearLayout.LayoutParams(0,-2,1));
        String mode=get("SELINUX");View se=iconButton(mode.equals("Enforcing")?"selinux_e":mode.equals("Permissive")?"selinux_p":"selinux_unknown","SELinux: "+mode+". Change mode",this::selinuxDialog,false);se.setEnabled(yes("ROOT")&&!busy);actions.addView(se,new LinearLayout.LayoutParams(dp(48),dp(48)));
        c.addView(actions);updateRootSetup();
    }
    private LinearLayout pill(String label,int fg,int fill,int stroke,boolean dot,boolean mono){
        LinearLayout chip=new LinearLayout(this);chip.setGravity(Gravity.CENTER_VERTICAL);chip.setPadding(dp(12),dp(7),dp(12),dp(7));chip.setClickable(true);chip.setContentDescription(label);
        GradientDrawable bg=shape(fill,40);chip.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff),bg,null));
        if(dot){View d=new View(this);d.setBackground(shape(fg,8));LinearLayout.LayoutParams dl=new LinearLayout.LayoutParams(dp(7),dp(7));dl.rightMargin=dp(8);chip.addView(d,dl);}
        TextView t=text(label,12,fg);t.setSingleLine(true);t.setEllipsize(mono?android.text.TextUtils.TruncateAt.MIDDLE:android.text.TextUtils.TruncateAt.END);
        if(mono)t.setTypeface(Typeface.MONOSPACE);else t.setTypeface(zygiskMedium);
        chip.addView(t,new LinearLayout.LayoutParams(mono?0:-2,-2,mono?1:0));return chip;
    }
    private View navTab(String kind,String label,int target,boolean selected){
        LinearLayout t=column();t.setGravity(Gravity.CENTER);t.setClickable(true);t.setFocusable(true);t.setSelected(selected);t.setContentDescription(label);
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22dfc4f3),null,new ColorDrawable(Color.WHITE)));
        FrameLayout pill=new FrameLayout(this);pill.setBackground(shape(selected?(ACCENT&0xffffff)|0x2e000000:Color.TRANSPARENT,15));
        ImageView glyph=new ImageView(this);glyph.setImageDrawable(new Icon(kind,selected?ACCENT:MUTED));glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);pill.addView(glyph,new FrameLayout.LayoutParams(dp(22),dp(22),Gravity.CENTER));
        t.addView(pill,new LinearLayout.LayoutParams(dp(56),dp(30)));
        TextView name=text(label,11,selected?ACCENT:MUTED);name.setTypeface(selected?zygiskMedium:zygiskRegular);name.setGravity(Gravity.CENTER);name.setPadding(0,dp(3),0,0);name.setMaxLines(1);t.addView(name);
        t.setOnClickListener(v->selectTab(target));return t;
    }
    private void updateRootSetup(){
        if(isDestroyed() || rootSetup==null)return;
        if(setupDetail!=null)setupDetail.setText(rootSetup.detail());
        if(setupBadge!=null){
            setupBadge.setText(rootSetup.badgeText());
            int tone=rootSetup.badgeTone();
            int fg=tone==1?0xffa9dfbe:tone==2?ACCENT:tone==3?0xffffbf9a:MUTED;
            int bg=tone==1?0x26a9dfbe:tone==2?0x26dfc4f3:tone==3?0x26ffbf9a:0x1affffff;
            setupBadge.setTextColor(fg);
            GradientDrawable pill=shape(bg,10);
            
            setupBadge.setBackground(pill);
        }
        if(setupAction!=null){
            if(setupAction instanceof Button)((Button)setupAction).setText(rootSetup.label());
            setupAction.setContentDescription(rootSetup.label());setupAction.setTooltipText(rootSetup.label());setupAction.setEnabled(!busy&&!rootSetup.busy());setupAction.setAlpha(setupAction.isEnabled()?1:.4f);
        }
    }
    private void drawCertificates(){
        boolean active=yes("CA_DESIRED")||yes("CA_SYSTEM")||yes("CA_CONSCRYPT");
        LinearLayout c=card();
        compactHeader(c,"System CA",get("CA_COUNT")+" imported · "+get("CA_APP_TRUST")+" trusted",active?"Disable":"Enable",()->run(active?"ca-off":"ca-on"),yes("ROOT")&&(active||!"0".equals(get("CA_COUNT"))),active?"Deactivate CA overlays":"Activate CA overlays");
        space(c,8);c.addView(text("System "+(yes("CA_SYSTEM")?"active":"off")+"   ·   Conscrypt "+(yes("CA_CONSCRYPT")?"active":"off"),12,ACCENT));
        actionPair(c,"Import file",this::pickCertificate,"From module",()->run("ca-export-module"),!active&&yes("ROOT"));
        actionPair(c,"Recheck trust",()->run("status"),"Clear saved",()->{
            if(active){info("Disable overlays first","Disable System CA before clearing saved certificates.");return;}
            new GlassDialog.Builder(this).setTitle("Clear imported certificates?").setMessage("This removes the saved public CA certificates.").setNegativeButton("Cancel",null).setPositiveButton("Clear",(d,w)->run("ca-clear")).show();
        },yes("ROOT"));
        space(c,8);c.addView(text("Trust and validity are separate. Restart apps after changing overlays. Certificate pinning may still reject a trusted CA.",12,MUTED));
        LinearLayout saved=card();saved.addView(text("Saved certificates",16,TEXT));space(saved,8);
        EditText search=new EditText(this);search.setSingleLine(true);styleInput(search);search.setHint("Search subject or fingerprint");search.setContentDescription("Search saved certificates");search.setText(certQuery);saved.addView(search);
        LinearLayout list=column();saved.addView(list);fillCertificates(list);
        search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence t,int st,int count,int after){}public void onTextChanged(CharSequence t,int st,int before,int count){certQuery=t.toString();fillCertificates(list);}public void afterTextChanged(android.text.Editable t){}});
        c=card();String proxy=get("PROXY_STATE");boolean owned=proxy.equals("active")||proxy.equals("changed");
        compactHeader(c,"MITM routing",proxy.equals("off")?"Off":proxy+" · "+get("PROXY_HOST")+":"+get("PROXY_PORT"),owned?"Disable":"Set up",()->{if(owned)perform("proxy-off",()->backend.proxy("off","",0));else proxyDialog();},yes("ROOT"),owned?"Disable proxy routing":"Configure proxy routing");
        space(c,8);c.addView(text("USB or network HTTP proxy · supported apps",12,MUTED));
        Button guide=secondary("USB setup",()->info("USB proxy","Run on your computer while connected by ADB:\n\nadb reverse tcp:8080 tcp:8080\n\nStart mitmproxy or your HTTP proxy on port 8080. In Set up, choose USB and use the same port.\n\nFor a network proxy, enter its reachable IPv4 address or hostname. This uses Android's HTTP proxy; apps may ignore it. Certificate pinning is unaffected.\n\nDisable restores the previous proxy settings. Proxy settings persist across reboot; USB forwarding must be recreated after reconnecting."));space(c,14);c.addView(guide);
        applyZygiskFont(content);
    }
    private void fillCertificates(LinearLayout list){
        list.removeAllViews();int shown=0;
        try{
            Set<String> seen=new HashSet<>();
            for(CaCertificate cert:CaCertificate.fromOutput(state.getOrDefault("CA_BUNDLE",""))){
                if(!seen.add(cert.fingerprint)||!cert.description().toLowerCase(Locale.ROOT).contains(certQuery.toLowerCase(Locale.ROOT)))continue;
                shown++;space(list,12);TextView subject=text(cert.cert.getSubjectX500Principal().getName(),14,TEXT);list.addView(subject);space(list,6);
                String validity=cert.validity();list.addView(text(validity+" · "+state.getOrDefault("CA_TRUST_"+cert.fingerprint,"Trust unavailable"),12,validity.equals("Valid")?0xffa9dfbe:0xffffbf9a));
                java.text.DateFormat dates=java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM);
                space(list,4);list.addView(text("Expires "+dates.format(cert.cert.getNotAfter()),12,MUTED));
                actionPair(list,"Details",()->certificateDetails(cert),"Export PEM",()->exportCertificate(cert),true);
            }
        }catch(Exception e){list.addView(text("Cannot read saved certificates: "+e.getMessage(),13,TEXT));return;}
        if(shown==0){space(list,12);list.addView(text(certQuery.isEmpty()?"No saved certificates":"No matching certificates",13,MUTED));}
        GlassUi.install(list);
    }
    private void certificateDetails(CaCertificate cert){
        String detail=cert.description()+"\n\nIssuer: "+cert.cert.getIssuerX500Principal().getName()+"\nValid from: "+cert.cert.getNotBefore()+"\nValid until: "+cert.cert.getNotAfter()+"\nStatus: "+cert.validity()+"\nTrust: "+state.getOrDefault("CA_TRUST_"+cert.fingerprint,"Unavailable");
        new GlassDialog.Builder(this).setTitle("Certificate details").setMessage(detail).setPositiveButton("Close",null).setNeutralButton("Copy SHA-256",(d,w)->{((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("CA SHA-256",cert.fingerprint));GlassToast.makeText(this,"Fingerprint copied",Toast.LENGTH_SHORT).show();}).show();
    }
    private void exportCertificate(CaCertificate cert){
        pendingExport=cert.pem;Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);intent.addCategory(Intent.CATEGORY_OPENABLE);intent.setType("application/x-pem-file");intent.putExtra(Intent.EXTRA_TITLE,"IQOOSu-CA-"+cert.fingerprint.substring(0,12)+".pem");startActivityForResult(intent,43);
    }
    private void heading(String value){TextView h=text(value,20,TEXT);h.setPadding(dp(2),0,0,dp(12));content.addView(h);}
    private void section(String value){TextView h=text(value,13,MUTED);h.setTypeface(zygiskMedium);h.setPadding(dp(4),content.getChildCount()==0?0:dp(8),0,dp(8));h.setAccessibilityHeading(true);content.addView(h);}
    private View ghost(View v){v.setTag("ghost");v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33dfc4f3),null,shape(Color.WHITE,24)));return v;}
    private void addTile(LinearLayout c,String icon){
        FrameLayout tile=new FrameLayout(this);tile.setBackground(shape((ACCENT&0xffffff)|0x26000000,12));
        ImageView glyph=new ImageView(this);glyph.setImageDrawable(new Icon(icon,ACCENT));glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);tile.addView(glyph,new FrameLayout.LayoutParams(dp(22),dp(22),Gravity.CENTER));
        LinearLayout.LayoutParams tl=new LinearLayout.LayoutParams(dp(36),dp(36));tl.rightMargin=dp(12);c.addView(tile,tl);
    }
    private void toolCard(String icon,String title,String sub,boolean enabled,Runnable action){
        LinearLayout c=card();c.setOrientation(LinearLayout.HORIZONTAL);c.setGravity(Gravity.CENTER_VERTICAL);c.setPadding(dp(16),dp(12),dp(12),dp(12));c.setMinimumHeight(dp(68));
        c.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff),shape(CARD,20),null));
        addTile(c,icon);
        LinearLayout words=column();words.addView(text(title,16,TEXT));space(words,2);TextView detail=text(sub,12,MUTED);detail.setMaxLines(2);detail.setEllipsize(android.text.TextUtils.TruncateAt.END);words.addView(detail);c.addView(words,new LinearLayout.LayoutParams(0,-2,1));
        ImageView chevron=new ImageView(this);chevron.setImageDrawable(new Icon("chevron",MUTED));chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);c.addView(chevron,new LinearLayout.LayoutParams(dp(22),dp(22)));
        c.setContentDescription(title+". "+sub);c.setAlpha(enabled?1:.45f);c.setEnabled(enabled);c.setClickable(enabled);c.setFocusable(enabled);
        c.setOnClickListener(v->{if(enabled)action.run();});
    }
    private void info(String title,String body){new GlassDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton("Close",null).show();}
    private void enable(Button b,boolean enabled){b.setEnabled(enabled&&!busy);b.setAlpha(b.isEnabled()?1:.4f);}
    private Button secondary(String label,Runnable action){Button b=button(label,action);b.setTextColor(ACCENT);b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33dfc4f3),shape(0xff262a33,12),null));return b;}
    private void compactHeader(LinearLayout c,String title,String detail,String label,Runnable action,boolean enabled,String description){
        LinearLayout line=new LinearLayout(this);line.setGravity(Gravity.CENTER_VERTICAL);LinearLayout words=column();
        words.addView(text(title,16,TEXT));space(words,4);TextView sub=text(detail,12,MUTED);sub.setMaxLines(2);sub.setEllipsize(android.text.TextUtils.TruncateAt.END);words.addView(sub);line.addView(words,new LinearLayout.LayoutParams(0,-2,1));
        Button b=button(label,action);b.setContentDescription(description);enable(b,enabled);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,dp(44));p.leftMargin=dp(8);line.addView(b,p);c.addView(line);
    }
    private void actionPair(LinearLayout c,String first,Runnable a,String second,Runnable b,boolean enabled){
        space(c,8);LinearLayout line=new ActionRow(this);Button x=secondary(first,a),y=secondary(second,b);enable(x,enabled);enable(y,enabled);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(44),1);p.rightMargin=dp(8);line.addView(x,p);line.addView(y,new LinearLayout.LayoutParams(0,dp(44),1));c.addView(line);
    }
    private EditText field(LinearLayout c,String label,String initial,boolean numeric){
        TextView caption=text(label,12,MUTED);caption.setPadding(0,dp(10),0,dp(4));c.addView(caption);EditText e=new EditText(this);e.setTextColor(TEXT);e.setTextSize(14);e.setTypeface(zygiskRegular);e.setText(initial);e.setSingleLine(true);e.setInputType(numeric?2:android.text.InputType.TYPE_CLASS_TEXT);styleInput(e);LinearLayout.LayoutParams fieldLp=new LinearLayout.LayoutParams(-1,-2);fieldLp.bottomMargin=dp(10);c.addView(e,fieldLp);return e;
    }
    private void styleInput(EditText e){
        e.setBackground(shape(0xff262a33,12));e.setPadding(dp(14),dp(10),dp(14),dp(10));e.setMinHeight(dp(48));e.setTextColor(TEXT);e.setHintTextColor(MUTED);e.setTypeface(zygiskRegular);e.setTextSize(14);
    }
    private LinearLayout form(){LinearLayout c=column();c.setPadding(dp(22),dp(12),dp(22),dp(8));return c;}
    private void proxyDialog(){
        LinearLayout c=form();Spinner modes=new Spinner(this);modes.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"USB (ADB reverse)","Network proxy"}));c.addView(modes);
        android.content.SharedPreferences prefs=getPreferences(0);
        EditText host=field(c,"Proxy host",prefs.getString("proxy_host","127.0.0.1"),false),port=field(c,"Port",prefs.getString("proxy_port","8080"),true);
        modes.setSelection(prefs.getInt("proxy_mode",0));
        modes.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(android.widget.AdapterView<?> p){}public void onItemSelected(android.widget.AdapterView<?> p,View v,int position,long id){host.setEnabled(position==1);host.setAlpha(position==1?1:.5f);if(position==0)host.setText("127.0.0.1");else host.setText(prefs.getString("network_host",""));}});
        c.addView(text("USB forwards to the PC connected by ADB.",12,MUTED));
        GlassDialog dialog=new GlassDialog.Builder(this).setTitle("MITM routing").setView(c).setNegativeButton("Cancel",null).setPositiveButton("Enable",null).create();
        dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{
            try {int number=Integer.parseInt(port.getText().toString());String address=modes.getSelectedItemPosition()==0?"127.0.0.1":host.getText().toString().trim();
                if(number<1||number>65535)throw new IllegalArgumentException();if(!address.matches("[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}")){host.setError("Enter a hostname or IPv4 address");return;}
                if(modes.getSelectedItemPosition()==1)prefs.edit().putString("network_host",address).apply();prefs.edit().putInt("proxy_mode",modes.getSelectedItemPosition()).putString("proxy_host",address).putString("proxy_port",Integer.toString(number)).apply();String mode=modes.getSelectedItemPosition()==0?"usb":"direct";dialog.dismiss();perform("proxy-on",()->backend.proxy(mode,address,number));
            }catch(Exception e){port.setError("Use port 1-65535");}
        }));dialog.show();
    }
    private void drawTools(){
        if(toolsSection.equals("Settings")){startActivity(new Intent(this,SettingsActivity.class));toolsSection="";return;}
        if(toolsSection.equals("App privacy")){drawPrivacy();return;}
        if(toolsSection.equals("Keystore")){drawKeystore();return;}
        if(toolsSection.equals("IQOO display")){drawDisplay();return;}
        if(toolsSection.equals("OriginOS apps")){drawVendorApps();return;}
        section("Access");
        LinearLayout c=card();
        settingsRow(c,"shield","App root access","Choose apps that can use su",()->startActivity(new Intent(this,AppRootActivity.class)));
        settingsRow(c,"terminal","Root terminal","Run a local root shell",()->startActivity(new Intent(this,TerminalActivity.class)));
        section("Network");wifiCard();
        section("iQOO & OriginOS");c=card();
        settingsRow(c,"phone","Display enhancements","MEMC, super resolution and app support",()->{toolsSection="IQOO display";scroll=null;render();portAction("iqoo_spcl","status");});
        settingsRow(c,"game","OriginOS apps","Games, Player, Island and Halo",()->{toolsSection="OriginOS apps";scroll=null;render();vendorAction("status","");});
        section("System");c=card();
        settingsRow(c,"fingerprint","Keystore","Browse keys and sign text",()->{toolsSection="Keystore";scroll=null;render();if(keys==null)portAction("keystore_viewer","scan");});
        settingsRow(c,"layers","Package Studio","Inspect and edit package records",()->startActivity(new Intent(this,PackageStudioActivity.class)));
        applyZygiskFont(content);
    }
    private String vendorMode="game",vendorError="";
    private org.json.JSONObject vendorState;
    private final Runnable vendorResumeCheck=new Runnable(){public void run(){
        if(!resumed||isDestroyed()||!toolsPage||!toolsSection.equals("OriginOS apps"))return;
        if(busy){handler.postDelayed(this,250);return;}
        vendorAction("status","");
    }};
    private void setupVendor(){
        if(busy)return;
        busy=true;vendorError="";vendorState=null;message="Connecting to OriginOS...";render();String mode=vendorMode;
        worker.execute(()->{try{
            backend.configureHooks();
            try{
                org.json.JSONObject connected=VendorBridge.request(this,mode,"status","");
                runOnUiThread(()->{if(isDestroyed())return;busy=false;message="";vendorState=connected;render();openVendor();});
            }catch(VendorBridge.UnavailableException stopped){
                backend.restartVendor(mode);
                runOnUiThread(()->{if(isDestroyed())return;busy=false;message="";vendorError="Setup saved. Open the OriginOS settings, then return here to connect.";render();openVendor();});
            }
        }catch(Exception e){runOnUiThread(()->{if(isDestroyed())return;busy=false;message="";vendorError=e.getMessage();render();});}});
    }
    private void vendorAction(String operation,String pkg){
        if(busy)return;busy=true;vendorError="";message="Reading OriginOS apps…";render();String mode=vendorMode;
        worker.execute(()->{try{
            org.json.JSONObject result=VendorBridge.request(this,mode,operation,pkg);
            runOnUiThread(()->{if(isDestroyed())return;busy=false;message="";vendorState=result;render();});
        }catch(Exception e){runOnUiThread(()->{if(isDestroyed())return;busy=false;message="";vendorState=null;vendorError=e.getMessage();render();});}});
    }
    private void drawVendorApps(){
        String[] modes={"game","player","island","halo"},labels={"Games","Player","Island","Halo"},icons={"game","music","island","halo"};
        LinearLayout tabs=new LinearLayout(this);tabs.setGravity(Gravity.CENTER_VERTICAL);tabs.setPadding(dp(4),dp(4),dp(4),dp(4));tabs.setBackground(shape(CARD,20));
        for(int i=0;i<modes.length;i++){
            final String mode=modes[i];boolean selected=mode.equals(vendorMode);
            LinearLayout tab=column();tab.setGravity(Gravity.CENTER);tab.setPadding(dp(4),dp(10),dp(4),dp(10));tab.setMinimumHeight(dp(64));
            tab.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22dfc4f3),shape(selected?0xff423553:Color.TRANSPARENT,16),null));
            ImageView icon=new ImageView(this);icon.setImageDrawable(new Icon(icons[i],selected?ACCENT:MUTED));icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);tab.addView(icon,new LinearLayout.LayoutParams(dp(22),dp(22)));
            space(tab,4);TextView tabLabel=text(labels[i],12,selected?TEXT:MUTED);tabLabel.setGravity(Gravity.CENTER);tab.addView(tabLabel);tab.setContentDescription(labels[i]);tab.setSelected(selected);tab.setFocusable(true);tab.setEnabled(!busy);tab.setOnClickListener(v->{vendorMode=mode;vendorState=null;vendorAction("status","");});
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);if(i>0)lp.leftMargin=dp(4);tabs.addView(tab,lp);
        }
        content.addView(tabs);space(content,16);
        String title=vendorMode.equals("game")?"Game Space":vendorMode.equals("player")?"Origin Player":vendorMode.equals("halo")?"Monster Halo":"Origin Island";
        LinearLayout c=card();
        compactHeader(c,title,vendorState==null?busy?"Checking connection...":"Not connected":"Connected to OriginOS","Refresh",()->vendorAction("status",""),yes("ROOT"),"Refresh app integration");
        space(c,10);c.addView(text(vendorMode.equals("game")?"Add apps to Game Space. Available optimizations depend on the app and your device.":vendorMode.equals("player")?"Enable music and audio apps in Origin Player. Playback controls and track metadata are required.":vendorMode.equals("halo")?"Sync the rear lights with audio from your chosen apps. Your apps also appear in Halo’s Applied apps list.":"Enable music and audio apps in Origin Island. Start playback to show supported media controls.",13,MUTED));
        space(c,12);
        if(vendorState==null){
            if(!vendorError.isEmpty()){c.addView(text(vendorError,12,0xffffbf9a));space(c,10);}
            if(!busy){
                Button connect=button("Set up & open",this::setupVendor);connect.setMinHeight(dp(48));connect.setEnabled(yes("ROOT"));c.addView(connect);
                space(c,8);c.addView(secondary(vendorSettingsLabel(),this::openVendor));
                space(c,8);c.addView(text("Setup connects the required OriginOS app. If necessary, it restarts that app to load the integration. Return with Back when you finish its settings.",12,MUTED));
            }
        }else {
            c.addView(secondary(vendorSettingsLabel(),this::openVendor));
            if(vendorMode.equals("halo")){space(c,10);c.addView(text(!vendorState.optBoolean("halo_enabled")?"Halo is off. Enable the rear lights in phone Settings.":vendorState.optBoolean("music_enabled")?"Music syncing is on. After adding an app, pause and resume its audio to start Halo.":"Music syncing is off. Enable Music in Halo settings.",12,MUTED));}
        }
        if(vendorState==null){drawVendorGuide();applyZygiskFont(content);return;}
        section("App support");c=card();
        org.json.JSONArray apps=vendorState.optJSONArray("apps");int count=apps==null?0:apps.length();
        compactHeader(c,count==0?"No apps added":count+" supported "+(count==1?"app":"apps"),"Choose an app to manage its support","Add app",()->AppPicker.show(this,"Choose an app",pkg->vendorAction("add",pkg)),!busy,"Add supported app");
        if(count==0){space(c,12);c.addView(text("Your added apps will appear here.",12,MUTED));}
        else for(int i=0;i<count;i++){
            String pkg=apps.optString(i);String detail=pkg;
            if(vendorMode.equals("halo")){boolean enabled=false;org.json.JSONArray active=vendorState.optJSONArray("enabled_apps");if(active!=null)for(int j=0;j<active.length();j++)if(pkg.equals(active.optString(j)))enabled=true;detail=enabled?"Enabled in Halo settings":"Off in Halo settings";}
            settingsRow(c,vendorMode.equals("game")?"game":"music",appLabel(pkg),detail,()->new GlassDialog.Builder(this).setTitle(appLabel(pkg)).setMessage("Remove this app from "+(vendorMode.equals("game")?"Game Space":"custom support")+"?").setNegativeButton("Cancel",null).setPositiveButton("Remove",(d,w)->vendorAction("remove",pkg)).show());
        }
        drawVendorGuide();applyZygiskFont(content);
    }
    private void drawVendorGuide(){
        section("How to use");LinearLayout guide=card();
        String[] steps=vendorMode.equals("game")?new String[]{
            "Tap Add app and choose your game.","Open Game Space and launch the game. Use the in-game sidebar for supported optimizations.","MEMC and super resolution are configured separately under Tools, in iQOO display. Support depends on the game and firmware."
        }:vendorMode.equals("player")?new String[]{
            "Tap Add app and choose your music or audio app.","Open Player settings. Your added apps also appear in Manage audio sources, where you can remove or reorder widget sources. Enable Show on lock screen for lock-screen controls.","Play audio in the selected app, then lock the screen. The app must provide Android media controls and track information."
        }:vendorMode.equals("halo")?new String[]{
            "Tap Add app and choose your music or audio app. Halo selections are separate from Player and Island.","Open Halo settings and turn on Music. Your app appears under Applied apps; its native switch controls music syncing.","Start audio playback. Halo follows the phone’s effects, schedule, volume and power-saving rules. If playback was already running, pause and resume it."
        }:new String[]{
            "Tap Add app and choose your music or audio app. Island and Player selections are separate.","Open Player settings and enable Show on Origin island.","Play audio, then leave the music app to see the Island controls. The app must provide Android media controls and track information."
        };
        for(int i=0;i<steps.length;i++){if(i>0)space(guide,10);guide.addView(text((i+1)+". "+steps[i],13,MUTED));}
    }
    private void openVendor(){
        if(vendorMode.equals("halo")){
            worker.execute(()->{try{backend.openHaloSettings();}catch(Exception e){runOnUiThread(()->info("Monster Halo",e.getMessage()));}});return;
        }
        try{startActivity(VendorBridge.settingsIntent(vendorMode));}
        catch(Exception e){info("OriginOS integration","Open the native "+(vendorMode.equals("game")?"Game Space":"Origin Player")+" settings, then return here. IQOOSu checks the connection automatically.");}
    }
    private String vendorSettingsLabel(){return vendorMode.equals("game")?"Open Game Space":vendorMode.equals("halo")?"Open Halo settings":"Open Player settings";}
    private void wifiCard(){
        String current=get("WIFI_MODE");
        String label=current.equals("3")?"High performance":current.equals("4")?"Low latency":current.matches("[0-9]+")?"Automatic / idle":"State unavailable";
        LinearLayout c=card();compactHeader(c,"Wi-Fi mode",label,"Change",()->new GlassDialog.Builder(this).setTitle("Wi-Fi mode")
            .setMessage("Android uses one active Wi-Fi mode. Low latency prioritizes response time; high performance prioritizes throughput. The live mode can depend on connection and screen state.")
            .setSingleChoiceItems(new String[]{"Automatic","High performance","Low latency"},current.equals("3")?1:current.equals("4")?2:0,(d,w)->wifiAction(w)).setNegativeButton("Cancel",null).show(),yes("ROOT"),"Change Wi-Fi mode");
    }
    private void wifiAction(int mode){
        if(busy)return;busy=true;error="";message="Applying Wi-Fi mode…";render();
        worker.execute(()->{try{
            backend.selectWifiMode(mode);Map<String,String> actual=RootBackend.parse(backend.execute("status"));
            runOnUiThread(()->{if(isDestroyed())return;state=actual;busy=false;message="";render();GlassToast.makeText(this,"Wi-Fi request applied",Toast.LENGTH_SHORT).show();});
        }catch(Exception e){runOnUiThread(()->{if(isDestroyed())return;busy=false;message="";error=e.getMessage();render();info("Wi-Fi change failed",error);});}});
    }
    private void compatibility(){
        info("Installed module compatibility",
            "Integrated through sux\n• NoMount: kernel-backed filesystem controls\n• HMA OSS: direct Zygisk app-list and Settings templates\n• Zygisk Next + Vector\n• MITM System CA: custom overlays\n• Keystore: inventory + explicit signing\n• IQOO SPCL: display controls (Vector)\n\nThe existing IQOO renderer APK must remain installed. No KSU boot scripts are used.\n\nCovered by IQOOSu\n• tempctrl: framework restart and status\n• mountify: CA mounting replaced by overlays\n\nNot ported\n• MITM WireGuard tunnel: separate peer configuration; USB/network HTTP proxy is available instead\n• duck-toolbox: TrickyStore/TEE/keymint dependencies\n• rezygisk: alternative runtime; conflicts with Zygisk Next\n• selinuxmask: enforcement/query masking needs a separate port\n• DisableApkVerification: framework patch, no standalone controller\n• ksu_antimagica_fix: KSU-specific\n\nOther installed module files remain unchanged.");
    }
    private void portAction(String module,String... args){
        if(busy)return;busy=true;error="";message=args[0].equals("status")||args[0].equals("scan")?"Reading component…":"Applying change…";render();
        worker.execute(()->{try{
            org.json.JSONObject result=backend.port(module,args);
            if(!module.equals("keystore_viewer")&&!args[0].equals("status"))result=backend.port(module,"status");
            final org.json.JSONObject value=result;
            runOnUiThread(()->{if(isDestroyed())return;busy=false;message="";if(module.equals("keystore_viewer")){if(args[0].equals("scan"))keys=value;else signatureResult(value);}else ports.put(module,value);render();});
        }catch(Exception e){runOnUiThread(()->{if(isDestroyed())return;busy=false;error=e.getMessage();message="";if(module.equals("keystore_viewer")){if(args[0].equals("scan"))keys=null;}else ports.remove(module);render();});}});
    }
    private void drawKeystore(){
        LinearLayout c=card();org.json.JSONObject summary=keys==null?null:keys.optJSONObject("summary");
        compactHeader(c,"Device keys",summary==null?"Not scanned":summary.optInt("total")+" entries · "+summary.optInt("ready")+" readable","Scan",()->portAction("keystore_viewer","scan"),yes("ROOT"),"Scan Keystore");
        space(c,10);c.addView(secondary("Test signer",this::testSigner));space(c,6);c.addView(text("Wrapping keys may be unavailable. Signing can also require owner access or authentication.",12,MUTED));
        if(keys==null)return;
        EditText search=field(content,"Find an alias or app",keyQuery,false);search.setHint("Search alias or app");LinearLayout list=column();content.addView(list);
        Runnable fill=()->{list.removeAllViews();org.json.JSONArray all=keys.optJSONArray("keys");if(all==null)return;String query=search.getText().toString().toLowerCase(Locale.ROOT);int shown=0;
            for(int i=0;i<all.length();i++){org.json.JSONObject key=all.optJSONObject(i);if(key==null||!(key.optString("alias")+key.optString("packages")).toLowerCase(Locale.ROOT).contains(query))continue;
                if(shown++>=40)continue;LinearLayout item=column();item.setPadding(dp(12),dp(10),dp(12),dp(10));item.setBackground(shape(CARD,20));TextView alias=text(key.optString("alias","Unnamed"),14,TEXT);alias.setSingleLine(true);alias.setEllipsize(android.text.TextUtils.TruncateAt.END);item.addView(alias);space(item,4);item.addView(text(key.optString("algorithm","Unknown")+" · UID "+key.optLong("namespace")+" · "+key.optString("status"),12,MUTED));item.setMinimumHeight(dp(56));item.setOnClickListener(v->keyDetail(key));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(6);list.addView(item,p);
            }if(shown>40)list.addView(text("Showing 40 of "+shown+". Search to narrow results.",12,MUTED));if(shown==0)list.addView(text("No matching entries",13,MUTED));};
        search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int count,int after){}public void onTextChanged(CharSequence s,int st,int before,int count){keyQuery=s.toString();fill.run();}public void afterTextChanged(android.text.Editable e){}});fill.run();applyZygiskFont(content);
    }
    private void keyDetail(org.json.JSONObject key){
        String details="Owner: "+key.optString("packages")+"\nUID: "+key.optLong("namespace")+"\nAlgorithm: "+key.optString("algorithm")+"\nState: "+key.optString("status")+"\n"+key.optString("reason")+"\n\n"+key.optString("publicKeySha256");
        GlassDialog.Builder dialog=new GlassDialog.Builder(this).setTitle(key.optString("alias")).setMessage(details).setNegativeButton("Close",null);if(java.util.Arrays.asList("EC","RSA","HMAC").contains(key.optString("algorithm"))&&!key.optBoolean("internal"))dialog.setPositiveButton("Sign text",(d,w)->signDialog(key));dialog.show();
    }
    private void signDialog(org.json.JSONObject key){
        LinearLayout c=form();c.addView(text("Key: "+key.optString("alias"),13,TEXT));EditText data=field(c,"Text to sign (UTF-8)","",false);data.setSingleLine(false);data.setMaxLines(5);
        Spinner alg=new Spinner(this);String type=key.optString("algorithm");String[] choices=type.equals("EC")?new String[]{"SHA256withECDSA","SHA384withECDSA"}:type.equals("RSA")?new String[]{"SHA256withRSA","SHA512withRSA"}:new String[]{"HmacSHA256","HmacSHA512"};alg.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,choices));c.addView(alg);
        GlassDialog dialog=new GlassDialog.Builder(this).setTitle("Sign with selected key").setView(c).setNegativeButton("Cancel",null).setPositiveButton("Sign",null).create();dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{byte[] bytes=data.getText().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);if(bytes.length==0||bytes.length>8192){data.setError("Enter 1–8192 bytes");return;}String payload=android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP);dialog.dismiss();portAction("keystore_viewer","sign",key.optString("id"),payload,alg.getSelectedItem().toString());}));dialog.show();
    }
    private void signatureResult(org.json.JSONObject result){
        String signature=result.optString("signature");new GlassDialog.Builder(this).setTitle("Signature").setMessage(result.optString("algorithm")+"\n"+result.optString("via")+"\nHexadecimal ("+result.optInt("bytes")+" bytes)\n\n"+signature).setNegativeButton("Close",null).setPositiveButton("Copy",(d,w)->((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Signature",signature))).show();
    }
    private void testSigner(){
        if(busy)return;busy=true;error="";message="Verifying EC and RSA signatures...";render();
        worker.execute(()->{String report=SigningSelfTest.run(backend);runOnUiThread(()->{if(isDestroyed())return;busy=false;message="";keys=null;render();info("Signer test",report);});});
    }
    private void drawSettings(){
        section("Personalize");
        LinearLayout c=card();settingsRow(c,"edit","Appearance","Colors, wallpaper and surface tint",()->startActivity(new Intent(this,AppearanceActivity.class)));
        preferenceSwitch(c,"Swipe between tabs","swipe_tabs",true);
        preferenceSwitch(c,"Reduce motion","reduce_motion",false);
        section("Privacy & access");
        c=card();settingsRow(c,"filter","App privacy","Status visibility and secure-window capture",()->{toolsSection="App privacy";scroll=null;render();});
        settingsRow(c,"shield","App root access","Manage which apps can use su",()->startActivity(new Intent(this,AppRootActivity.class)));
        settingsRow(c,"layers","SUSFS",yes("SUSFS_LOADED")?"Kernel module active · configure rules":"Kernel module status and controls",()->{toolsSection="SUSFS";scroll=null;render();susfsAction("status","");});
        section("Root & startup");
        c=card();AdbController adb=AdbController.get(this);
        settingsToggle(c,"power","Auto root on boot","Restore after unlock",adb.autoBoot(),on->{adb.autoBoot(on);if(on)BootRootNotification.enable(this);});
        settingsRow(c,"terminal","Wireless ADB setup","Pair, connect and recover root",()->startActivity(new Intent(this,AdbSettingsActivity.class)));
        if(!BootRootNotification.allowed(this))settingsRow(c,"info","Root notifications","Enable startup progress alerts",()->BootRootNotification.enable(this));
        section("Maintenance");
        c=card();settingsRow(c,"shield","SELinux",get("SELINUX")+" · current boot",this::selinuxDialog);
        settingsRow(c,"info","Diagnostics","Root, runtime and certificate state",()->run("diagnostics"));
        settingsRow(c,"terminal","Root terminal","Open a local root shell",()->startActivity(new Intent(this,TerminalActivity.class)));
        settingsRow(c,"power","Restart Android framework","Close apps and apply runtime changes",this::confirmRestart);
        applyZygiskFont(content);
    }
    private void settingsRow(LinearLayout c,String icon,String title,String detail,Runnable action){
        LinearLayout line=settingsLine(c,icon,title,detail);
        ImageView arrow=new ImageView(this);arrow.setImageDrawable(new Icon("chevron",MUTED));arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(dp(20),dp(20));ap.setMarginStart(dp(8));line.addView(arrow,ap);
        line.setFocusable(true);line.setOnClickListener(v->{if(!busy)action.run();});
    }
    private LinearLayout settingsLine(LinearLayout c,String icon,String title,String detail){
        c.setPadding(dp(14),dp(4),dp(14),dp(4));
        LinearLayout line=new LinearLayout(this);line.setGravity(Gravity.CENTER_VERTICAL);line.setPadding(0,dp(10),0,dp(10));line.setMinimumHeight(dp(64));addTile(line,icon);
        LinearLayout words=column();TextView rowTitle=text(title,14,TEXT);rowTitle.setTypeface(zygiskMedium);words.addView(rowTitle);
        if(!detail.isEmpty()){space(words,3);words.addView(text(detail,12,MUTED));}
        line.addView(words,new LinearLayout.LayoutParams(0,-2,1));
        line.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22dfc4f3),null,shape(Color.WHITE,12)));
        c.addView(line,new LinearLayout.LayoutParams(-1,-2));return line;
    }
    private void settingsToggle(LinearLayout c,String icon,String title,String detail,boolean checked,java.util.function.Consumer<Boolean> changed){
        LinearLayout line=settingsLine(c,icon,title,detail);Switch toggle=new Switch(this);styleSwitch(toggle);toggle.setChecked(checked);toggle.setContentDescription(title);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(48),dp(48));p.setMarginStart(dp(8));line.addView(toggle,p);
        toggle.setOnCheckedChangeListener((v,on)->changed.accept(on));line.setOnClickListener(v->toggle.setChecked(!toggle.isChecked()));
    }
    private void preferenceSwitch(LinearLayout c,String title,String key,boolean fallback){
        settingsToggle(c,key.equals("reduce_motion")?"motion":"swipe",title,"",Appearance.prefs(this).getBoolean(key,fallback),on->Appearance.prefs(this).edit().putBoolean(key,on).apply());
    }
    private Map<String,String> susfsState=new java.util.HashMap<>();
    private void susfsAction(String action,String value){
        if(busy)return;busy=true;message="Reading SUSFS…";error="";render();
        worker.execute(()->{try{String output=backend.susfs(action,value);Map<String,String> data=RootBackend.parse(output);
            runOnUiThread(()->{if(isDestroyed())return;busy=false;message="";if(!action.equals("details"))susfsState=data;render();if(action.equals("details"))info("SUSFS live rules",output.replace("IQOOSU_RESULT=0", ""));});
        }catch(Exception e){runOnUiThread(()->{if(isDestroyed())return;busy=false;message="";error=e.getMessage();render();info("SUSFS operation failed",error);});}});
    }
    private void drawSusfs(){
        boolean loaded="1".equals(susfsState.get("SUSFS_LOADED"));
        LinearLayout c=card();compactHeader(c,"SUSFS",susfsState.isEmpty()?"Reading kernel status…":loaded?"Kernel module active":"Not loaded on this kernel","Refresh",()->susfsAction("status",""),yes("ROOT"),"Refresh SUSFS");
        space(c,8);c.addView(text("Integrated SUSFS LKM · v2.3.0-r18.9-1",12,MUTED));
        if(!loaded){c.addView(text("Controls become available when the bundled module is loaded on a compatible kernel.",13,MUTED));return;}
        section("Runtime controls");c=card();susfsToggle(c,"Kernel logging","log","SUSFS_LOG");c.addView(text("Write SUSFS diagnostic messages to the kernel log.",12,MUTED));space(c,8);
        if("1".equals(susfsState.get("SUSFS_AVC_SUPPORTED"))){susfsToggle(c,"AVC log masking","avc","SUSFS_AVC");c.addView(text("Mask SUSFS-related SELinux audit details. This does not change enforcement.",12,MUTED));}else{c.addView(text("AVC masking unavailable",14,MUTED));c.addView(text("This kernel does not provide the required KernelSU security domain. Path hiding remains active.",12,MUTED));}
        section("Rules");c=card();settingsRow(c,"layers","Inspect active rules",susfsState.getOrDefault("SUSFS_RULES","0")+" path rules · maps, mounts and modules",()->susfsAction("details",""));
        settingsRow(c,"filter","Custom hidden path","Add or remove a personal test path",this::susfsPathDialog);
        c=card();c.addView(text("Changes apply to the current boot. Built-in root protection is managed automatically. Custom paths can be under /storage, /sdcard or /data/local/tmp; paths must exist when added.",12,MUTED));applyZygiskFont(content);
    }
    private void susfsToggle(LinearLayout c,String label,String action,String key){Switch sw=new Switch(this);styleSwitch(sw);sw.setText(label);sw.setTextColor(TEXT);sw.setTextSize(14);sw.setMinHeight(dp(48));sw.setChecked("1".equals(susfsState.get(key)));sw.setEnabled(!busy&&yes("ROOT"));c.addView(sw);sw.setOnCheckedChangeListener((v,on)->susfsAction(action,on?"1":"0"));}
    private void susfsPathDialog(){LinearLayout box=form();EditText path=field(box,"Absolute path","",false);box.addView(text("Use letters, numbers, dots, underscores, hyphens and slashes. Built-in root paths are protected.",12,MUTED));
        GlassDialog dialog=new GlassDialog.Builder(this).setTitle("Custom hidden path").setView(box).setNegativeButton("Cancel",null).setNeutralButton("Remove",null).setPositiveButton("Add",null).create();dialog.setOnShowListener(v->{for(int which:new int[]{-3,-1})dialog.getButton(which).setOnClickListener(w->{String value=path.getText().toString().trim();if(!value.matches("/(storage|sdcard|data/local/tmp)/[a-zA-Z0-9_./-]+")||value.contains("/../")||value.endsWith("/..")){path.setError("Enter a supported absolute path");return;}dialog.dismiss();susfsAction(which==-1?"path-add":"path-remove",value);});});dialog.show();
    }
    private void drawPrivacy(){
        int mask=0;try{mask=Integer.parseInt(get("HOOKS_MASK"));}catch(Exception ignored){}
        boolean configured=yes("HOOKS_CONFIGURED"),loaded=yes("HOOKS_LOADED");
        LinearLayout c=card();c.addView(text("Hook setup",16,TEXT));space(c,8);
        c.addView(text(!yes("VECTOR_RUNNING")?"Vector is required":loaded?"Hooks loaded · reopen apps after changes":configured?"Set up · restart Android to load hooks":"Set up once to enable the controls",13,MUTED));
        space(c,10);c.addView(secondary(configured?"Refresh setup":"Set up hooks",()->perform("privacy setup",()->backend.configureHooks())));
        if(configured&&!loaded){space(c,8);c.addView(secondary("Restart Android",this::confirmRestart));}
        c=card();c.addView(text("Hide status from apps",16,TEXT));space(c,6);
        c.addView(text("Applies only to apps you select below. New apps are not added automatically.",12,MUTED));space(c,8);
        privacySwitch(c,"Hide accessibility",1,mask,configured,"Hides enabled status and service lists from apps.");
        privacySwitch(c,"Hide developer options",2,mask,configured,"Reports developer options as off to apps.");
        privacySwitch(c,"Hide ADB",4,mask,configured,"Hides wired and wireless debugging status. ADB stays connected.");
        privacySwitch(c,"Hide USB debugging",8,mask,configured,"Hides the USB debugging setting and USB ADB flag.");
        c=card();privacySwitch(c,"Allow secure-window capture",16,mask,configured,"Captures ordinary secure windows through Android. For apps using their own secure surfaces, add the app below. DRM-protected content remains protected.");
        section("Selected apps");
        java.util.Set<String> selected=new java.util.TreeSet<>(getSharedPreferences("hook_scope",0).getStringSet("selected_apps",java.util.Collections.emptySet()));
        c=card();compactHeader(c,"App hooks",selected.size()+" selected","Add app",()->AppPicker.show(this,"Select an app",pkg->new GlassDialog.Builder(this).setTitle("Enable app hooks?").setMessage("Enable status masking and secure-surface capture inside "+appLabel(pkg)+"? Some protected apps may close when hooks are present. Remove the app here if that happens, then reopen it.").setNegativeButton("Cancel",null).setPositiveButton("Enable",(dialog,which)->perform("app hooks",()->backend.setHookApp(pkg,true))).show()),configured&&yes("ROOT"),"Add app hooks");
        space(c,8);c.addView(text("Only select apps that need status masking or secure-surface capture. Normal window capture does not require adding an app.",12,MUTED));
        for(String pkg:selected)settingsRow(c,"tools",appLabel(pkg),"Tap to remove app hooks",()->new GlassDialog.Builder(this).setTitle("Remove app hooks?").setMessage("Reopen "+appLabel(pkg)+" after removing it.").setNegativeButton("Cancel",null).setPositiveButton("Remove",(dialog,which)->perform("app hooks",()->backend.setHookApp(pkg,false))).show());
        c=card();c.addView(text("These controls change app-visible Android APIs. Native or external checks can still detect debugging. Turning a switch off restores the original API results.",12,MUTED));
        if(configured){space(c,8);c.addView(secondary("Turn all off",()->perform("privacy",()->backend.setHooks(0))));}
        applyZygiskFont(content);
    }
    private void privacySwitch(LinearLayout c,String label,int flag,int mask,boolean configured,String detail){
        Switch toggle=new Switch(this);styleSwitch(toggle);toggle.setText(label);toggle.setTextSize(14);toggle.setTextColor(TEXT);toggle.setMinHeight(dp(48));toggle.setChecked((mask&flag)!=0);toggle.setEnabled(configured&&!busy&&yes("ROOT"));c.addView(toggle);
        c.addView(text(detail,12,MUTED));space(c,12);
        toggle.setOnCheckedChangeListener((v,on)->perform("privacy",()->backend.setHooks(on?mask|flag:mask&~flag)));
    }
    private void selinuxDialog(){
        new GlassDialog.Builder(this).setTitle("SELinux mode").setSingleChoiceItems(new String[]{"Enforcing","Permissive"},get("SELINUX").equals("Enforcing")?0:get("SELINUX").equals("Permissive")?1:-1,(d,w)->{
            d.dismiss();boolean enforcing=w==0;
            new GlassDialog.Builder(this).setTitle("Use "+(enforcing?"Enforcing":"Permissive")+" mode?").setMessage(enforcing?"SELinux will enforce policy. Root integrations may stop working. This changes the current boot only.":"SELinux will stop enforcing policy. This changes the current boot only.").setNegativeButton("Cancel",null).setPositiveButton("Apply",(q,z)->perform("selinux",()->backend.selinux(enforcing))).show();
        }).setNegativeButton("Cancel",null).show();
    }
    private void drawTuning(){
        LinearLayout c=card();compactHeader(c,"Refresh rate",get("TUNE_REFRESH")+(get("TUNE_REFRESH").matches("[0-9]+")?" Hz requested":""),"Change",this::refreshRateDialog,yes("ROOT"),"Change refresh rate");
        space(c,6);c.addView(text("Android may lower the live rate for power, heat or app limits.",12,MUTED));
        c=card();compactHeader(c,"Split-screen compatibility",get("TUNE_SPLIT").equals("1")?"Forced compatibility":get("TUNE_SPLIT"),"Change",()->new GlassDialog.Builder(this).setTitle("Split-screen compatibility").setItems(new String[]{"Original","Force compatibility"},(d,w)->perform("tuning",()->backend.tune("split",w==0?"original":"1"))).show(),yes("ROOT"),"Change split-screen compatibility");
        c=card();compactHeader(c,"Animation speed",get("TUNE_ANIMATIONS"),"Change",()->new GlassDialog.Builder(this).setTitle("Animation scale").setItems(new String[]{"Original","Off","0.5x","1x","1.5x","2x"},(d,w)->{String value=new String[]{"original","0","0.5","1","1.5","2"}[w];perform("tuning",()->backend.tune("animations",value));}).show(),yes("ROOT"),"Change animation speed");
        c=card();c.addView(text("Original restores values saved before your first change. Settings persist across reboots. External changes are preserved.",12,MUTED));applyZygiskFont(content);
    }
    private void refreshRateDialog(){
        android.view.Display display=getWindowManager().getDefaultDisplay();java.util.TreeSet<Integer> rates=new java.util.TreeSet<>();Display.Mode current=display.getMode();
        for(Display.Mode mode:display.getSupportedModes())if(mode.getPhysicalWidth()==current.getPhysicalWidth()&&mode.getPhysicalHeight()==current.getPhysicalHeight())rates.add(Math.round(mode.getRefreshRate()));
        java.util.ArrayList<String> labels=new java.util.ArrayList<>(),values=new java.util.ArrayList<>();labels.add("Original");values.add("original");for(int rate:rates){labels.add(rate+" Hz");values.add(Integer.toString(rate));}
        new GlassDialog.Builder(this).setTitle("Refresh rate").setItems(labels.toArray(new String[0]),(d,w)->perform("tuning",()->backend.tune("refresh",values.get(w)))).show();
    }
    private void drawDisplay(){
        org.json.JSONObject s=ports.get("iqoo_spcl");LinearLayout c=card();boolean active=s!=null&&s.optBoolean("enabled");
        compactHeader(c,"IQOO display",s==null?"Reading display configuration…":active?"Custom app support enabled":"Original app support",active?"Disable":"Enable",()->portAction("iqoo_spcl",active?"stop":"start"),s!=null&&yes("ROOT")&&(active||yes("VECTOR_LOADED")),"Toggle display controls");
        space(c,8);c.addView(secondary("Refresh display",()->portAction("iqoo_spcl","status")));
        if(!yes("VECTOR_LOADED")){space(c,6);c.addView(text("Enable Vector and restart Android to load display hooks.",12,MUTED));}
        if(s==null)return;
        section("Processing");org.json.JSONObject main=s.optJSONObject("main");if(main!=null){c=card();displayToggle(c,"Motion smoothing · MEMC",main.optInt("memc")==1,"main","0");displayToggle(c,"Super resolution",main.optInt("sr")==1,"main","8");displayToggle(c,"Visual enhancement",main.optInt("visual")==1,"main","2");space(c,6);c.addView(text("These enable support. Processing still depends on the foreground app, content, temperature and device limits.",12,MUTED));}
        org.json.JSONObject extras=s.optJSONObject("extras");if(extras!=null){section("Display & multitasking");c=card();org.json.JSONObject desired=extras.optJSONObject("desired");int hz=desired==null?0:desired.optInt("refresh");
            compactHeader(c,"Refresh rate",(hz==0?"Original":hz+" Hz requested")+" · "+Math.round(extras.optDouble("activeHz"))+" Hz live","Change",()->displayRefresh(extras),yes("VECTOR_LOADED"),"Change display refresh rate");
            displayToggle(c,"Allow more apps in split screen",desired!=null&&desired.optInt("split")==1,"extras","split");}
        section("App support");c=card();compactHeader(c,"Supported apps","Choose effects for each app","Add",this::addDisplayApp,yes("VECTOR_LOADED"),"Add display app");org.json.JSONObject apps=s.optJSONObject("apps");
        if(apps==null||apps.length()==0){space(c,8);c.addView(text("Add an app to enable its display effects.",13,MUTED));}
        else {java.util.TreeSet<String> sorted=new java.util.TreeSet<>();Iterator<String> it=apps.keys();while(it.hasNext())sorted.add(it.next());for(String pkg:sorted){org.json.JSONObject app=apps.optJSONObject(pkg);settingsRow(c,"phone",appLabel(pkg),displayFeatures(app),()->displayAppDialog(pkg,app));}}
        section("Live status");c=card();org.json.JSONObject hook=s.optJSONObject("hook");boolean live=hook!=null&&hook.optBoolean("live")&&hook.optBoolean("applied");c.addView(text(!active?"Display effects disabled":live?"Display hook active":"Display hook pending · restart Android",14,ACCENT));
        c.addView(text("MEMC output: "+s.optInt("memcFps")+" fps · chip state: "+s.optInt("icState"),12,MUTED));
        if(hook!=null&&!hook.isNull("error"))c.addView(text(hook.optString("error"),12,MUTED));
        applyZygiskFont(content);
    }
    private String appLabel(String pkg){try{return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg,0)).toString();}catch(Exception e){return pkg;}}
    private String displayFeatures(org.json.JSONObject app){java.util.ArrayList<String> on=new java.util.ArrayList<>();if(app!=null){if(app.optBoolean("memc"))on.add("MEMC");if(app.optBoolean("sr"))on.add("Super resolution");if(app.optBoolean("visual"))on.add("Visual enhancement");}return on.isEmpty()?"All effects off":android.text.TextUtils.join(" · ",on);}
    private void displayRefresh(org.json.JSONObject extras){org.json.JSONArray rates=extras.optJSONArray("rates");java.util.ArrayList<String> labels=new java.util.ArrayList<>(),values=new java.util.ArrayList<>();labels.add("Original (restore saved rate)");values.add("0");if(rates!=null)for(int i=0;i<rates.length();i++){int rate=rates.optInt(i);if(rate>0){labels.add(rate+" Hz");values.add(Integer.toString(rate));}}new GlassDialog.Builder(this).setTitle("Refresh rate").setMessage("Android can lower the live rate for power, temperature or app limits.").setItems(labels.toArray(new String[0]),(d,w)->portAction("iqoo_spcl","extras","refresh",values.get(w))).setNegativeButton("Cancel",null).show();}
    private void displayToggle(LinearLayout c,String label,boolean on,String action,String key){
        Switch sw=new Switch(this);styleSwitch(sw);sw.setText(label);sw.setTextSize(14);sw.setTextColor(TEXT);sw.setChecked(on);sw.setMinHeight(dp(48));sw.setEnabled(!busy&&yes("VECTOR_LOADED"));sw.setOnCheckedChangeListener((b,value)->portAction("iqoo_spcl",action,key,value?"1":"0"));c.addView(sw);
    }
    private void addDisplayApp(){
        AppPicker.show(this,"Add display app",pkg->{org.json.JSONObject state=ports.get("iqoo_spcl"),apps=state==null?null:state.optJSONObject("apps");if(apps!=null&&apps.has(pkg))displayAppDialog(pkg,apps.optJSONObject(pkg));else portAction("iqoo_spcl","add",pkg);});
    }
    private void displayAppDialog(String pkg,org.json.JSONObject app){String[] names={"memc","sr","visual"};String[] labels={(app!=null&&app.optBoolean("memc")?"On":"Off")+" · MEMC",(app!=null&&app.optBoolean("sr")?"On":"Off")+" · Super resolution",(app!=null&&app.optBoolean("visual")?"On":"Off")+" · Visual enhancement","Remove app"};new GlassDialog.Builder(this).setTitle(appLabel(pkg)).setMessage(pkg+"\nTap an effect to toggle it.").setItems(labels,(d,w)->{if(w==3)portAction("iqoo_spcl","remove",pkg);else portAction("iqoo_spcl","feature",pkg,names[w],app!=null&&app.optBoolean(names[w])?"0":"1");}).setNegativeButton("Close",null).show();}
    private void pickCertificate(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,42);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==43){
            String pem=pendingExport;pendingExport="";
            if(result==RESULT_OK&&data!=null&&data.getData()!=null&&!pem.isEmpty())worker.execute(()->{
                try(java.io.OutputStream out=getContentResolver().openOutputStream(data.getData(),"wt")){
                    if(out==null)throw new java.io.IOException("Cannot open destination");out.write(pem.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    runOnUiThread(()->GlassToast.makeText(this,"Public certificate exported",Toast.LENGTH_SHORT).show());
                }catch(Exception e){runOnUiThread(()->info("Export failed",e.getMessage()));}
            });
            return;
        }
        if(request!=42||result!=RESULT_OK||data==null||data.getData()==null)return;
        worker.execute(()->{
            try{
                CaCertificate cert=new CaCertificate(CaCertificate.read(getContentResolver().openInputStream(data.getData())));
                runOnUiThread(()->confirmCertificates(Collections.singletonList(cert)));
            }catch(Exception e){runOnUiThread(()->new GlassDialog.Builder(this).setTitle("Cannot import certificate").setMessage(e.getMessage()).setPositiveButton("OK",null).show());}
        });
    }
    private void confirmCertificates(List<CaCertificate> certs){
        if(certs.isEmpty()){new GlassDialog.Builder(this).setMessage("No CA certificates found in the MITM module.").setPositiveButton("OK",null).show();return;}
        StringBuilder body=new StringBuilder("Save these CA certificates? Activating them allows Android to trust certificates they sign.\n\n");
        for(CaCertificate c:certs)body.append(c.description()).append("\n\n");
        new GlassDialog.Builder(this).setTitle("Import CA certificate").setMessage(body.toString()).setNegativeButton("Cancel",null).setPositiveButton("Import",(d,w)->perform("ca-import",()->backend.importCertificates(certs))).show();
    }
    private void drawZygisk(){
        component("Zygisk Next","1.5.2 · 864","ZN","zn");
        component("Vector","2.2 · 3080","VECTOR","vector");
        component("NoMount","2.2.0 · API 22","NOMOUNT","nomount");
        LinearLayout overlays=card();overlays.addView(text("App file overlays",16,TEXT));space(overlays,4);overlays.addView(text("Userspace alternative · existing configuration files",12,MUTED));space(overlays,8);overlays.addView(secondary("Open file overlays",()->startActivity(new Intent(this,FileOverlaysActivity.class))));
        component("Hide My Applist","OSS 173 · direct Zygisk","HMA","hma");
        content.addView(secondary("Runtime diagnostics",()->run("diagnostics")));
        applyZygiskFont(content);
    }
    private void noMountDetails(){
        new GlassDialog.Builder(this).setTitle("NoMount compatibility")
            .setMessage("Kernel: "+get("KERNEL")+"\nAPI: "+get("NOMOUNT_API")+"\n\n"+(yes("NOMOUNT_BLOCKED")?get("NOMOUNT_REASON"):get("NOMOUNT_API").equals("22")?"API 22 is available.":"No compatible kernel API has been verified.")+"\n\nWithout a kernel driver\nCertificate overlays and HMA app-list / Settings templates work independently. HMA-scoped root mount isolation uses the existing Zygisk runtime.\n\nFull NoMount per-app file redirection, including direct native syscalls, requires its kernel hooks. Ordinary mounts do not provide the same behavior.")
            .setNegativeButton("Close",null).setNeutralButton("Open NoMount",(d,w)->startActivity(new Intent(this,NoMountActivity.class))).setPositiveButton("Recheck",(d,w)->run("status")).show();
    }
    private String hmaMode(){switch(get("HMA_MODE")){case "1":return "Running";case "2":return "Hooks disabled";case "3":return "Loading";case "4":return "Crashed";default:return "Not verified";}}
    private void applyZygiskFont(View view){
        if(view instanceof TextView){
            TextView t=(TextView)view;
            boolean heading=t instanceof Button || t.getTypeface()==zygiskMedium || t.getTextSize()/getResources().getDisplayMetrics().scaledDensity>=16;
            t.setTypeface(heading?zygiskMedium:zygiskRegular);
        }else if(view instanceof android.view.ViewGroup){
            android.view.ViewGroup group=(android.view.ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++)applyZygiskFont(group.getChildAt(i));
        }
    }
    private void component(String title,String version,String prefix,String action){
        LinearLayout c=card(),line=new LinearLayout(this);line.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout labels=column();labels.addView(text(title,16,TEXT));space(labels,4);labels.addView(text(version,12,MUTED));line.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
        Switch toggle=new Switch(this);styleSwitch(toggle);boolean enabled=yes(prefix+"_DESIRED")||yes(prefix+"_RUNNING");toggle.setChecked(enabled);toggle.setContentDescription("Enable "+title);toggle.setEnabled(!busy&&yes("ROOT"));
        toggle.setOnCheckedChangeListener((v,on)->{if(Appearance.prefs(this).getBoolean("reduce_motion",false))toggle.jumpDrawablesToCurrentState();run(action+(on?"-on":"-off"));});
        line.addView(toggle,new LinearLayout.LayoutParams(dp(64),dp(48)));c.addView(line);space(c,4);
        LinearLayout detail=new LinearLayout(this);detail.setGravity(Gravity.CENTER_VERTICAL);
        TextView status=text(runtime(prefix),12,yes(prefix+"_LOADED")?0xffa9dfbe:yes("ROOT")?MUTED:TEXT);status.setMaxLines(2);detail.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        Button more=secondary(prefix.equals("HMA")?"Manager":prefix.equals("NOMOUNT")?"Details":"Info",()->{
            if(prefix.equals("NOMOUNT")){noMountDetails();return;}
            if(prefix.equals("HMA")){try{startActivity(new Intent().setClassName("org.frknkrc44.hma_oss","org.frknkrc44.hma_oss.ui.activity.MainActivity"));}catch(ActivityNotFoundException e){info("HMA manager","Enable HMA to install its manager.");}return;}
            info(title,version+"\n"+runtime(prefix)+"\n\n"+(prefix.equals("ZN")?"Injects supported modules into Android app processes.":"Loads compatible LSPosed modules through Zygisk.")+" Restart Android after changing runtime activation.");
        });more.setEnabled(true);more.setAlpha(1);detail.addView(more,new LinearLayout.LayoutParams(-2,dp(48)));c.addView(detail);
    }
    private void confirmRestart(){
        if(busy || yes("RECOVERING"))return;
        new GlassDialog.Builder(this).setTitle("Restart Android?")
            .setMessage("This closes running apps and restarts the Android framework to apply Zygisk and Vector changes. The kernel will stay running.")
            .setNegativeButton("Cancel",null).setPositiveButton("Restart",(d,w)->run("restart")).show();
    }
    private void run(String action){
        perform(action,()->backend.execute(action));
    }
    private void perform(String action,Callable<String> operation){perform(action,operation,false);}
    private void perform(String action,Callable<String> operation,boolean automatic){
        if(busy)return;
        if(action.equals("status")&&!statusCache.begin(SystemClock.elapsedRealtime(),!automatic))return;
        busy=true;automaticStatus=automatic;if(!automatic)error="";
        message=action.equals("status")?"Refreshing status…":action.equals("restart")?"Restarting Android…":action.equals("recover")?"Starting app root recovery…":"Applying changes…";
        if(taskProgress!=null)taskProgress.setVisibility(View.VISIBLE);
        setControlsBusy(content,true);
        worker.execute(()->{
            long started=SystemClock.elapsedRealtime();
            try{
                String result=operation.call();Map<String,String> next=RootBackend.parse(result);if(action.equals("status"))next.put("STATUS_DURATION_MS",Long.toString(SystemClock.elapsedRealtime()-started));
                List<CaCertificate> preview=action.equals("ca-export-module")?CaCertificate.fromOutput(result):Collections.emptyList();
                if(next.containsKey("ROOT") || action.equals("status")){statusCache.complete(next,SystemClock.elapsedRealtime());if("1".equals(next.get("ROOT")))saveRoot(true);}
                runOnUiThread(()->{if(isDestroyed())return;busy=false;automaticStatus=false;if(next.containsKey("ROOT") || action.equals("status")){state=statusCache.snapshot();directRoot=yes("ROOT");rootSetup.existingRootVerified(directRoot);}error="";message="";render();scheduleStatus();
                    if(action.equals("ca-export-module"))confirmCertificates(preview);
                    else if(action.equals("nomount-install"))startActivity(new Intent(this,NoMountActivity.class));
                    else if(action.equals("diagnostics"))showDiagnostics(result);
                    else if(!action.equals("status"))GlassToast.makeText(this,action.equals("restart")?"Restart requested":action.equals("recover")?"Recovery started":"Changes applied",Toast.LENGTH_SHORT).show();});
            }catch(Exception e){
                // A failed action may have partially changed state; do not retain optimistic values.
                Map<String,String> actual=new HashMap<>();
                if(!action.equals("status"))try{actual=RootBackend.parse(backend.execute("status"));}catch(Exception ignored){}
                if(actual.containsKey("ROOT"))statusCache.complete(actual,SystemClock.elapsedRealtime());else{boolean v=backend.verifyExistingRoot();saveRoot(v);statusCache.failed(SystemClock.elapsedRealtime(),v);}
                final Map<String,String> current=statusCache.snapshot();
                runOnUiThread(()->{if(isDestroyed())return;busy=false;automaticStatus=false;state=current;if(!"1".equals(current.get("ROOT"))){directRoot=false;rootSetup.existingRootVerified(false);}error=e.getMessage()==null?e.toString():e.getMessage();message="";render();scheduleStatus();});
            }
        });
    }
    private void setControlsBusy(View v,boolean value){if(v instanceof Button||v instanceof ImageButton){if(value){v.setTag(0x7f0f0001,v.isEnabled());v.setEnabled(false);}else{Object was=v.getTag(0x7f0f0001);if(was instanceof Boolean)v.setEnabled((Boolean)was);}}if(v instanceof android.view.ViewGroup){android.view.ViewGroup g=(android.view.ViewGroup)v;for(int i=0;i<g.getChildCount();i++)setControlsBusy(g.getChildAt(i),value);}}
    private void showDiagnostics(String log){
        ScrollView sc=new ScrollView(this);TextView t=text(log,12,TEXT);t.setTypeface(Typeface.MONOSPACE);t.setPadding(dp(20),dp(12),dp(20),dp(12));t.setTextIsSelectable(true);sc.addView(t);
        new GlassDialog.Builder(this).setTitle("Diagnostics").setView(sc).setPositiveButton("Close",null).setNeutralButton("Copy",(d,w)->{((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("IQOOSu diagnostics",log));}).show();
    }

    private final class Icon extends Drawable {
        private final Drawable vector;
        Icon(String kind,int color){
            int id=getResources().getIdentifier("ic_ui_"+kind,"drawable",getPackageName());
            if(id==0)id=R.drawable.ic_ui_info;
            vector=getDrawable(id).mutate();vector.setTint(color);
        }
        @Override public void draw(Canvas canvas){vector.setBounds(getBounds());vector.draw(canvas);}
        @Override public void setAlpha(int alpha){vector.setAlpha(alpha);}
        @Override public void setColorFilter(ColorFilter filter){vector.setColorFilter(filter);}
        @Override public int getIntrinsicWidth(){return dp(24);}
        @Override public int getIntrinsicHeight(){return dp(24);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
}
