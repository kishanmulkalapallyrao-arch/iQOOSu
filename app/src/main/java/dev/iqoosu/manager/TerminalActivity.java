package dev.iqoosu.manager;

import android.app.*;
import android.os.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.graphics.drawable.shapes.OvalShape;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.concurrent.*;

/** Local command console with optional persistent PTY session (app-su --pty) and one-shot shell mode. */
public final class TerminalActivity extends Activity {
    private static final int BG=0xff0f1115, TEXT=0xffedeef3, MUTED=0xff9a9eab, LIMIT=60000;
    private int PANEL, ACCENT, INK=0xff0f1115;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ArrayList<String> history=new ArrayList<>();
    private RootBackend backend;
    private RootSetup rootSetup;
    private TextView output,status,connection,pathView,modePill;
    private EditText input;
    private ImageButton run;
    private ScrollView console;
    private LinearLayout root;
    private Typeface font,medium;
    private boolean running,stopping,immersive=true,persistentPty=true;
    private String currentPwd="/data/local/tmp";
    private long started;
    private final Runnable ticker=new Runnable(){public void run(){
        if(!running)return;
        status.setText((stopping?"Stopping":"Running")+" · "+((SystemClock.elapsedRealtime()-started)/1000)+"s / 120s");
        handler.postDelayed(this,1000);
    }};
    private int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout v=new LinearLayout(this);v.setOrientation(1);return v;}
    private TextView label(String s,int size,int color){
        TextView t=new TextView(this);t.setText(s);t.setTextColor(color);t.setTextSize(size);
        t.setTypeface(size>=18?medium:font);t.setIncludeFontPadding(false);return t;
    }
    private Drawable surface(int color,int radius){
        GradientDrawable bg=new GradientDrawable();bg.setColor(color);bg.setCornerRadius(dp(radius));
        return new RippleDrawable(ColorStateList.valueOf(0x33dfc4f3),bg,null);
    }
    private ImageButton icon(String name,String description,Runnable click,boolean accent){
        ImageButton b=new ImageButton(this);b.setImageDrawable(new Glyph(name,accent?ACCENT:MUTED));
        b.setScaleType(ImageView.ScaleType.CENTER);b.setContentDescription(description);b.setTooltipText(description);
        if(accent)b.setBackground(GlassUi.ripple(this,true));else{b.setTag("ghost");b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33c2a6ff),null,new ShapeDrawable(new OvalShape())));}b.setOnClickListener(v->click.run());return b;
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        PANEL=Appearance.panel(this,0xff1a1d24);ACCENT=Appearance.accent(this);
        font=Typeface.createFromAsset(getAssets(),"fonts/Poppins-Regular.ttf");
        medium=Typeface.createFromAsset(getAssets(),"fonts/Poppins-SemiBold.ttf");
        rootSetup=new RootSetup(this,this::updateConnection,this::updateConnection);
        backend=new RootBackend(this,rootSetup);
        persistentPty=getSharedPreferences("terminal",MODE_PRIVATE).getBoolean("persistent_pty",true);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        root=column();root.setBackground(new ColorDrawable(BG));
        root.setOnApplyWindowInsetsListener((v,i)->{
            if(Build.VERSION.SDK_INT>=30){
                Insets bars=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                Insets keyboard=i.getInsets(WindowInsets.Type.ime());
                v.setPadding(bars.left,bars.top,bars.right,Math.max(bars.bottom,keyboard.bottom));
                return WindowInsets.CONSUMED;
            }
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            return i.consumeSystemWindowInsets();
        });
        setContentView(root);
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);header.setPadding(dp(16),dp(8),dp(16),dp(8));
        LinearLayout.LayoutParams backLp=new LinearLayout.LayoutParams(dp(48),dp(48));backLp.setMarginEnd(dp(12));
        header.addView(icon("back","Back",this::onBackPressed,false),backLp);
        LinearLayout title=column();title.addView(label("Terminal",20,TEXT));
        connection=label("sux · command console",11,MUTED);connection.setSingleLine();title.addView(connection);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        header.addView(icon("history","Command history",this::showHistory,false),new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout.LayoutParams moreLp=new LinearLayout.LayoutParams(dp(48),dp(48));moreLp.leftMargin=dp(8);
        header.addView(icon("more","Terminal options",this::showOptions,false),moreLp);
        root.addView(header);
        View divider=new View(this);divider.setBackgroundColor(PANEL);root.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));
        LinearLayout location=new LinearLayout(this);location.setPadding(dp(20),dp(10),dp(16),dp(10));location.setGravity(Gravity.CENTER_VERTICAL);
        pathView=label(currentPwd,12,ACCENT);pathView.setTypeface(Typeface.MONOSPACE);pathView.setSingleLine(true);pathView.setEllipsize(android.text.TextUtils.TruncateAt.START);
        location.addView(pathView,new LinearLayout.LayoutParams(0,-2,1));
        modePill=label("",10,ACCENT);modePill.setPadding(dp(10),dp(4),dp(10),dp(4));
        modePill.setMinHeight(dp(48));modePill.setGravity(Gravity.CENTER);modePill.setFocusable(true);modePill.setContentDescription("Change shell mode");modePill.setOnClickListener(v->togglePtyMode());
        location.addView(modePill);root.addView(location);
        console=new ScrollView(this);console.setFillViewport(true);console.setClipToPadding(false);
        output=label("",13,TEXT);output.setTypeface(Typeface.MONOSPACE);output.setTextIsSelectable(true);
        output.setLineSpacing(dp(3),1);output.setPadding(dp(20),dp(8),dp(20),dp(20));
        console.addView(output,new ScrollView.LayoutParams(-1,-2));root.addView(console,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout dock=column();dock.setPadding(dp(12),dp(8),dp(12),dp(10));dock.setBackground(surface(PANEL,22));
        status=label(modeStatusText(),11,MUTED);status.setSingleLine(false);status.setMaxLines(2);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);status.setGravity(Gravity.CENTER_VERTICAL);status.setPadding(dp(8),0,dp(8),0);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);status.setMinHeight(dp(32));dock.addView(status,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout composer=new LinearLayout(this);composer.setGravity(Gravity.CENTER_VERTICAL);
        TextView prompt=label("#",19,ACCENT);prompt.setTypeface(Typeface.MONOSPACE);prompt.setGravity(Gravity.CENTER);composer.addView(prompt,new LinearLayout.LayoutParams(dp(32),dp(48)));
        input=new EditText(this);input.setId(View.generateViewId());input.setTextColor(TEXT);input.setHintTextColor(MUTED);
        input.setTypeface(Typeface.MONOSPACE);input.setTextSize(14);input.setMinLines(1);input.setMaxLines(4);
        input.setMinHeight(dp(48));input.setPadding(dp(4),dp(10),dp(8),dp(10));input.setBackgroundColor(Color.TRANSPARENT);
        input.setHint("Enter command");input.setContentDescription("Shell command");
        input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setOnKeyListener((v,key,event)->{if(key==KeyEvent.KEYCODE_ENTER&&event.isCtrlPressed()){
            if(event.getAction()==KeyEvent.ACTION_DOWN)execute();return true;}return false;});
        composer.addView(input,new LinearLayout.LayoutParams(0,-2,1));
        run=icon("run","Run command",()->{if(running)cancel();else execute();},true);
        composer.addView(run,new LinearLayout.LayoutParams(dp(48),dp(48)));dock.addView(composer);
        HorizontalScrollView shortcuts=new HorizontalScrollView(this);shortcuts.setHorizontalScrollBarEnabled(false);
        LinearLayout keys=new LinearLayout(this);
        for(String key:new String[]{"/","-","|","&&","'","\"","~"}){
            TextView b=label(key,13,ACCENT);b.setTypeface(Typeface.MONOSPACE);b.setGravity(Gravity.CENTER);b.setBackground(surface(0x24ffffff,10));
            b.setContentDescription("Insert "+key);b.setFocusable(true);b.setOnClickListener(v->insert(key));LinearLayout.LayoutParams keyLp=new LinearLayout.LayoutParams(dp(48),dp(48));keyLp.rightMargin=dp(6);keys.addView(b,keyLp);
        }
        shortcuts.addView(keys);dock.addView(shortcuts);root.addView(dock);
        if(saved!=null){
            input.setText(saved.getString("draft",""));output.setText(saved.getString("transcript",""));immersive=saved.getBoolean("immersive",true);
            persistentPty=saved.getBoolean("persistentPty",persistentPty);currentPwd=saved.getString("currentPwd","/data/local/tmp");
            status.setText(saved.getBoolean("running")?"Previous command interrupted \u00b7 check its effects":modeStatusText());
        }else input.setText("id; id -Z; pwd");
        if(output.length()==0)output.setText("Ready for your command.\n\n"+(persistentPty?"Persistent PTY session (cd & env carry over)":"One-shot shell")+" \u00b7 120s limit\nTap the mode pill above to switch between Persistent PTY and One-shot shell.");
        updateModeBadge();
        root.setFocusableInTouchMode(true);root.requestFocus();setImmersive();root.requestApplyInsets();GlassUi.install(root);
    }
    private String modeStatusText(){
        return persistentPty?"Ready \u00b7 persistent PTY session (cd & env preserved)":"Ready \u00b7 one-shot mode (fresh shell each run)";
    }
    private void updateModeBadge(){
        if(modePill==null||pathView==null)return;
        pathView.setText(persistentPty?currentPwd:"/data/local/tmp");
        modePill.setText(persistentPty?"PERSISTENT PTY":"ONE-SHOT SHELL");
        modePill.setTextColor(persistentPty?0xffa9dfbe:MUTED);
        GradientDrawable pill=new GradientDrawable();pill.setCornerRadius(dp(10));
        pill.setColor(persistentPty?0x26a9dfbe:0x22ffffff);
        
        modePill.setBackground(pill);
    }
    private void togglePtyMode(){
        if(running){GlassToast.makeText(this,"Wait for the current command",Toast.LENGTH_SHORT).show();return;}
        persistentPty=!persistentPty;
        getSharedPreferences("terminal",MODE_PRIVATE).edit().putBoolean("persistent_pty",persistentPty).apply();
        if(!persistentPty){backend.resetPtySession();currentPwd="/data/local/tmp";}
        updateModeBadge();
        status.setText(modeStatusText());
        GlassToast.makeText(this,persistentPty?"Switched to Persistent PTY session":"Switched to One-shot shell",Toast.LENGTH_SHORT).show();
    }
    private void setImmersive(){
        if(Build.VERSION.SDK_INT>=30){WindowInsetsController c=getWindow().getInsetsController();if(c!=null){
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if(immersive)c.hide(WindowInsets.Type.systemBars());else c.show(WindowInsets.Type.systemBars());}
        }else getWindow().getDecorView().setSystemUiVisibility(immersive?
            View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY:0);
    }
    private void insert(String text){
        if(running)return;int a=Math.max(0,input.getSelectionStart()),b=Math.max(0,input.getSelectionEnd());
        input.getText().replace(Math.min(a,b),Math.max(a,b),text);input.requestFocus();
    }
    private void showHistory(){
        if(history.isEmpty()){GlassToast.makeText(this,"No commands yet",Toast.LENGTH_SHORT).show();return;}
        new GlassDialog.Builder(this).setTitle("Recent commands").setItems(history.toArray(new String[0]),(d,w)->{
            if(running){GlassToast.makeText(this,"Wait for the current command",Toast.LENGTH_SHORT).show();return;}
            input.setText(history.get(w));input.setSelection(input.length());input.requestFocus();
        }).setNegativeButton("Close",null).show();
    }
    private void showOptions(){
        String[] options={
            persistentPty?"Switch to One-shot shell":"Switch to Persistent PTY session",
            "Reset persistent PTY session",
            "Copy output",
            "Clear output",
            immersive?"Show system bars":"Hide system bars",
            "About this terminal"
        };
        new GlassDialog.Builder(this).setTitle("Terminal").setItems(options,(d,w)->{
            if(w==0)togglePtyMode();
            if(w==1){
                if(running){GlassToast.makeText(this,"Wait for the current command",Toast.LENGTH_SHORT).show();return;}
                backend.resetPtySession();currentPwd="/data/local/tmp";updateModeBadge();
                status.setText("Persistent PTY session reset \u00b7 /data/local/tmp");
                GlassToast.makeText(this,"PTY session reset",Toast.LENGTH_SHORT).show();
            }
            if(w==2){((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Terminal output",output.getText()));GlassToast.makeText(this,"Output copied",Toast.LENGTH_SHORT).show();}
            if(w==3){if(running)GlassToast.makeText(this,"Wait for the current command",Toast.LENGTH_SHORT).show();else{output.setText("");status.setText("Ready \u00b7 output cleared");}}
            if(w==4){immersive=!immersive;setImmersive();}
            if(w==5)new GlassDialog.Builder(this).setTitle("Root command console").setMessage("Supports two execution modes:\n\n\u2022 Persistent PTY session (backed by app-su --pty): preserves working directory (cd), environment variables (export), and shell state across commands.\n\u2022 One-shot shell: starts a fresh root shell in /data/local/tmp for every run.\n\nCommands have a 120-second limit. Use Stop to cancel a running command, or Ctrl+Enter on a hardware keyboard to run.").setPositiveButton("Got it",null).show();
        }).show();
    }
    private void append(String text){
        String next=output.getText().toString()+text;if(next.length()>LIMIT)next="[Earlier output trimmed]\n"+next.substring(next.length()-LIMIT);
        output.setText(next);console.post(()->console.fullScroll(View.FOCUS_DOWN));
    }
    private void execute(){
        if(running||rootSetup.busy())return;String command=input.getText().toString();
        if(command.trim().isEmpty()){input.setError("Enter a command");return;}
        if(command.length()>32768){input.setError("Command exceeds 32768 characters");return;}
        history.remove(command);history.add(0,command);while(history.size()>20)history.remove(history.size()-1);
        running=true;stopping=false;started=SystemClock.elapsedRealtime();input.setEnabled(false);
        run.setImageDrawable(new Glyph("stop",ACCENT));run.setContentDescription("Stop command");run.setTooltipText("Stop command");
        String shownPwd=persistentPty?currentPwd:"/data/local/tmp";
        append("\n\n["+shownPwd+"] # "+command+"\n");handler.post(ticker);
        final boolean usePty=persistentPty;
        worker.execute(()->{
            String result;
            try{
                if(usePty){
                    result=backend.terminalPersistent(command,pwd->runOnUiThread(()->{
                        if(!isDestroyed()&&pwd!=null&&!pwd.isEmpty()){currentPwd=pwd;updateModeBadge();}
                    }));
                }else{
                    result=backend.terminal(command);
                }
            }catch(Exception e){result="Error: "+(e.getMessage()==null?e.toString():e.getMessage());}
            final String text=result;runOnUiThread(()->{
                if(isDestroyed())return;running=false;stopping=false;handler.removeCallbacks(ticker);
                input.setEnabled(true);run.setEnabled(!rootSetup.busy());run.setImageDrawable(new Glyph("run",ACCENT));
                run.setContentDescription("Run command");run.setTooltipText("Run command");append(text);
                String outcome=text.contains("Command stopped")?"Stopped":text.contains("\nExit: ")?text.substring(text.lastIndexOf("\nExit: ")+1).trim():"Command failed \u00b7 see output";
                status.setText(outcome+" \u00b7 "+((SystemClock.elapsedRealtime()-started)/1000)+"s");
            });
        });
    }
    private void cancel(){
        if(!running||stopping)return;stopping=true;run.setEnabled(false);status.setText("Stopping command…");
        new Thread(()->{try{backend.cancelTerminal();}catch(Exception e){runOnUiThread(()->{
            if(!isDestroyed()&&running){stopping=false;run.setEnabled(true);append("\nStop failed: "+e.getMessage()+"\n");}
        });}},"terminal-cancel").start();
    }
    @Override public void onBackPressed(){
        if(running)new GlassDialog.Builder(this).setTitle("Command is running").setMessage("Stop it before leaving the terminal.").setNegativeButton("Stay",null).setPositiveButton("Stop",(d,w)->cancel()).show();
        else super.onBackPressed();
    }
    private void updateConnection(){
        if(connection==null)return;
        String base=rootSetup.busy()?"Connecting to root\u2026":rootSetup.connected()?"sux via ADB":"sux \u00b7 direct access";
        connection.setText(base+" \u00b7 "+(persistentPty?"PTY session":"one-shot"));
        if(!running)run.setEnabled(!rootSetup.busy());
    }
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putString("draft",input.getText().toString());b.putString("transcript",output.getText().toString());
        b.putBoolean("immersive",immersive);b.putBoolean("running",running);
        b.putBoolean("persistentPty",persistentPty);b.putString("currentPwd",currentPwd);
    }
    @Override protected void onResume(){super.onResume();rootSetup.resume();updateConnection();updateModeBadge();setImmersive();}
    @Override protected void onPause(){rootSetup.pause();super.onPause();}
    @Override protected void onDestroy(){if(running)cancel();backend.resetPtySession();handler.removeCallbacks(ticker);rootSetup.close();worker.shutdown();super.onDestroy();}
    private final class Glyph extends Drawable {
        private final Drawable vector;
        Glyph(String name,int color){
            int id=getResources().getIdentifier("ic_ui_"+name,"drawable",getPackageName());
            if(id==0)id=R.drawable.ic_ui_more;
            vector=getDrawable(id).mutate();vector.setTint(color);
        }
        @Override public void draw(Canvas canvas){vector.setBounds(getBounds());vector.draw(canvas);}
        @Override public int getIntrinsicWidth(){return dp(22);}
        @Override public int getIntrinsicHeight(){return dp(22);}
        @Override public void setAlpha(int alpha){vector.setAlpha(alpha);}
        @Override public void setColorFilter(ColorFilter filter){vector.setColorFilter(filter);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
}
