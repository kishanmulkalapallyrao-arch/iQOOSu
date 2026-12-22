package dev.iqoosu.manager;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import java.util.concurrent.*;

public final class AppearanceActivity extends Activity {
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private Typeface regular,medium;
    private LinearLayout root,content;
    private ScrollView page;
    private boolean importing;
    private int accent;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    public void onCreate(Bundle state){super.onCreate(state);regular=Typeface.createFromAsset(getAssets(),"fonts/Poppins-Regular.ttf");medium=Typeface.createFromAsset(getAssets(),"fonts/Poppins-SemiBold.ttf");render();}
    protected void onDestroy(){super.onDestroy();io.shutdown();}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(1);return l;}
    private TextView text(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setTypeface(size>=16?medium:regular);return t;}
    private GradientDrawable shape(int color){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(20));return d;}
    private Button button(String label,Runnable click){Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setTypeface(medium);b.setTextColor(0xff0f1115);b.setTextSize(13);b.setBackgroundTintList(ColorStateList.valueOf(accent));b.setMinHeight(dp(48));b.setOnClickListener(v->click.run());b.setEnabled(!importing);return b;}
    private LinearLayout card(String title){LinearLayout c=column();c.setPadding(dp(16),dp(16),dp(16),dp(16));c.setBackground(shape(Appearance.panel(this,0xff211e29)));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(12);content.addView(c,p);c.addView(text(title,17,0xffedeef3));return c;}
    private void note(LinearLayout c,String s){TextView t=text(s,12,0xffc5c2cf);t.setPadding(0,dp(6),0,dp(10));c.addView(t);}
    private void row(LinearLayout c,Button a,Button b){LinearLayout r=new ActionRow(this);r.addView(a,new LinearLayout.LayoutParams(0,dp(52),1));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(52),1);p.leftMargin=dp(8);r.addView(b,p);LinearLayout.LayoutParams rowLp=new LinearLayout.LayoutParams(-1,-2);rowLp.topMargin=dp(8);c.addView(r,rowLp);}
    private void render(){
        int oldY=page==null?0:page.getScrollY();accent=Appearance.accent(this);getWindow().setStatusBarColor(Appearance.BG);getWindow().setNavigationBarColor(Appearance.BG);
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        root=column();root.setBackground(Appearance.background(this));
        root.setOnApplyWindowInsetsListener((v,i)->{if(Build.VERSION.SDK_INT>=30){Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());v.setPadding(dp(16)+b.left,b.top+dp(8),dp(16)+b.right,b.bottom);return WindowInsets.CONSUMED;}v.setPadding(dp(16),i.getSystemWindowInsetTop(),dp(16),i.getSystemWindowInsetBottom());return i;});
        setContentView(root);LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(GlassUi.backButton(this,this::finish));
        header.addView(text("Appearance",22,0xffedeef3),new LinearLayout.LayoutParams(0,-2,1));root.addView(header);
        ScrollView scroll=new ScrollView(this);page=scroll;scroll.setFillViewport(true);content=column();content.setPadding(0,dp(12),0,dp(20));scroll.addView(content);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout c=card("Background image");note(c,importing?"Preparing image…":"Choose a photo. It stays on this device and fills the screen beneath a dark tint.");
        Button choose=button(importing?"Importing…":"Choose image",this::pick);Button remove=button("Remove",()->{Appearance.removePhoto(this);render();});remove.setEnabled(!importing&&Appearance.hasPhoto(this));row(c,choose,remove);
        slider(c,"Background darkness","tint",0,100,Appearance.tint(this));
        c=card("Transparency");note(c,"0% opacity is clear; 100% is solid. Adjust cards, buttons and dialogs independently.");
        slider(c,"Card opacity","opacity",0,100,Appearance.opacity(this));
        slider(c,"Button opacity","control_opacity",0,100,Appearance.percent(this,"control_opacity",100));
        slider(c,"Dialog opacity","dialog_opacity",0,100,Appearance.percent(this,"dialog_opacity",100));
        c.addView(button("Preview dialog",()->new GlassDialog.Builder(this).setTitle("Dialog preview").setMessage("Your chosen transparency applies to app dialogs. Labels and icons stay fully visible.").setPositiveButton("Done",null).show()));
        c=card("Motion");note(c,"Reduces tab and press animations.");
        Switch motion=new Switch(this);motion.setText("Reduce motion");motion.setTextColor(0xffedeef3);motion.setMinHeight(dp(48));motion.setChecked(Appearance.prefs(this).getBoolean("reduce_motion",false));motion.setOnCheckedChangeListener((v,on)->{Appearance.prefs(this).edit().putBoolean("reduce_motion",on).apply();GlassUi.refresh(root);});c.addView(motion);
        c=card("Accent color");note(c,String.format(Locale.ROOT,"Current #%06X · dark colors are brightened for readable text.",accent&0xffffff));
        final int[] colors={0xffdfc4f3,0xffa8ccff,0xff9ce6c5,0xffffd480,0xffffafb8,0xffdedee8};
        final String[] names={"Lilac","Blue","Mint","Amber","Rose","Silver"};
        for(int j=0;j<colors.length;j+=2){final int a=j,b=j+1;row(c,button(names[a],()->setAccent(colors[a])),button(names[b],()->setAccent(colors[b])));}
        c.addView(button("Custom hex color",this::custom));
        c=card("Preview");note(c,"Your background, tint and accent apply across Home, Zygisk, Certificates, Tools, app access and the terminal.");c.addView(button("Accent preview",()->{}));
        c=card("Reset appearance");c.addView(button("Restore defaults",()->new GlassDialog.Builder(this).setTitle("Reset appearance?").setMessage("Remove the background and restore the original lilac accent and tint settings.").setNegativeButton("Cancel",null).setPositiveButton("Reset",(d,w)->{Appearance.removePhoto(this);Appearance.prefs(this).edit().remove("accent").remove("tint").remove("opacity").remove("control_opacity").remove("dialog_opacity").apply();render();}).show()));
        GlassUi.install(root);page.post(()->page.scrollTo(0,oldY));
    }
    private void slider(LinearLayout c,String name,String key,int min,int max,int value){
        TextView label=text(name+" · "+value+"%",13,0xffedeef3);label.setPadding(0,dp(12),0,0);c.addView(label);
        SeekBar s=new SeekBar(this);s.setMax(max-min);s.setProgress(value-min);s.setContentDescription(name);s.setProgressTintList(ColorStateList.valueOf(accent));s.setThumbTintList(ColorStateList.valueOf(accent));s.setEnabled(!importing);c.addView(s,new LinearLayout.LayoutParams(-1,dp(48)));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar b){}public void onProgressChanged(SeekBar b,int n,boolean user){if(!user)return;Appearance.prefs(AppearanceActivity.this).edit().putInt(key,n+min).apply();label.setText(name+" · "+(n+min)+"%");root.setBackground(Appearance.background(AppearanceActivity.this));if(key.equals("opacity"))for(int i=0;i<content.getChildCount();i++)content.getChildAt(i).setBackground(shape(Appearance.panel(AppearanceActivity.this,0xff211e29)));}public void onStopTrackingTouch(SeekBar b){GlassUi.refresh(root);}});
    }
    private void setAccent(int color){Appearance.prefs(this).edit().putInt("accent",Appearance.readable(color)).apply();render();}
    private void custom(){
        EditText input=new EditText(this);input.setSingleLine(true);input.setHint("#RRGGBB");input.setText(String.format(Locale.ROOT,"#%06X",accent&0xffffff));input.setSelectAllOnFocus(true);input.setContentDescription("Hex color");input.setPadding(dp(24),dp(16),dp(24),dp(16));
        GlassDialog d=new GlassDialog.Builder(this).setTitle("Custom accent").setView(input).setNegativeButton("Cancel",null).setPositiveButton("Apply",null).create();d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{String s=input.getText().toString().trim();if(!s.matches("#?[0-9a-fA-F]{6}")){input.setError("Enter six hex digits, like #A8CCFF");return;}setAccent(Color.parseColor(s.startsWith("#")?s:"#"+s));d.dismiss();}));d.show();
    }
    private void pick(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);try{startActivityForResult(i,91);}catch(ActivityNotFoundException e){new GlassDialog.Builder(this).setMessage("No image picker is installed.").setPositiveButton("OK",null).show();}}
    protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request!=91||result!=RESULT_OK||data==null||data.getData()==null)return;importing=true;render();final Context app=getApplicationContext();io.execute(()->{String error=null;try{Appearance.importPhoto(app,data.getData());}catch(Exception e){error=e.getMessage();}final String failure=error;runOnUiThread(()->{if(isDestroyed())return;importing=false;render();if(failure!=null)new GlassDialog.Builder(this).setTitle("Cannot use this image").setMessage(failure).setPositiveButton("OK",null).show();});});}
}
