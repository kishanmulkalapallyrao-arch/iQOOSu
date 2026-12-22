package dev.iqoosu.manager;

import android.app.Dialog;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.*;

/** App-owned dialog layout; platform permission prompts remain Android-owned. */
final class GlassDialog extends Dialog {
    private final Builder spec;
    private final Map<Integer,Button> buttons=new HashMap<>();
    GlassDialog(Builder b){super(b.context);spec=b;}
    Button getButton(int which){return buttons.get(which);}
    private TextView label(CharSequence value,int size){TextView t=new TextView(getContext());t.setText(value);t.setTextColor(0xffeeeaf4);t.setTextSize(size);t.setTypeface(Typeface.createFromAsset(getContext().getAssets(),size>=18?"fonts/Poppins-SemiBold.ttf":"fonts/Poppins-Regular.ttf"));return t;}
    private int dp(int n){return GlassUi.dp(getContext(),n);}
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box=new LinearLayout(getContext());box.setOrientation(1);box.setPadding(dp(20),dp(20),dp(20),dp(20));
        GradientDrawable bg=new GradientDrawable();bg.setColor(Appearance.dialog(getContext(),0xff27222f));bg.setCornerRadius(dp(24));box.setBackground(bg);
        if(spec.title!=null){TextView t=label(spec.title,20);t.setPadding(0,0,0,dp(16));box.addView(t);}
        LinearLayout body=new LinearLayout(getContext());body.setOrientation(1);
        if(spec.message!=null){TextView t=label(spec.message,14);t.setLineSpacing(dp(4),1);t.setPadding(0,0,0,dp(16));body.addView(t);}
        if(spec.view!=null)body.addView(spec.view);
        if(spec.items!=null)for(int i=0;i<spec.items.length;i++){
            final int at=i;TextView item=label(spec.items[i],14);item.setGravity(Gravity.CENTER_VERTICAL);if(spec.choice==i){Drawable check=getContext().getDrawable(R.drawable.ic_ui_check).mutate();check.setTint(Appearance.accent(getContext()));check.setBounds(0,0,dp(20),dp(20));item.setCompoundDrawablesRelative(null,null,check,null);item.setCompoundDrawablePadding(dp(12));item.setSelected(true);}item.setPadding(dp(14),dp(12),dp(14),dp(12));item.setMinHeight(dp(52));item.setBackground(GlassUi.ripple(getContext(),spec.choice==i));item.setFocusable(true);item.setOnClickListener(v->{if(spec.itemClick!=null)spec.itemClick.onClick(this,at);dismiss();});LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(8);body.addView(item,p);
        }
        ScrollView sc=new ScrollView(getContext());sc.setFillViewport(false);sc.addView(body);box.addView(sc,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout actions=new ActionRow(getContext());actions.setGravity(Gravity.END);actions.setPadding(0,dp(12),0,0);
        int actionWidth=Math.min(getContext().getResources().getDisplayMetrics().widthPixels-dp(32),dp(440))-dp(44);
        Paint measure=new Paint();measure.setTextSize(13*getContext().getResources().getDisplayMetrics().scaledDensity);measure.setTypeface(Typeface.createFromAsset(getContext().getAssets(),"fonts/Poppins-SemiBold.ttf"));
        boolean stacked=false;for(CharSequence value:spec.labels.values())if(measure.measureText(value.toString())+dp(28)>actionWidth/Math.max(1,spec.labels.size()))stacked=true;
        actions.setOrientation(stacked?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        for(int which:new int[]{-3,-2,-1})if(spec.labels.containsKey(which)){
            Button b=new Button(getContext());b.setText(spec.labels.get(which));b.setAllCaps(false);b.setTextSize(13);b.setTypeface(Typeface.createFromAsset(getContext().getAssets(),"fonts/Poppins-SemiBold.ttf"));b.setMinWidth(0);b.setMinimumWidth(0);GlassUi.center(b);
            if(which==-1){GradientDrawable fill=new GradientDrawable();fill.setColor(Appearance.accent(getContext()));fill.setCornerRadius(dp(12));b.setTextColor(0xff0f1115);b.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33000000),fill,null));}
            else{b.setTextColor(Appearance.accent(getContext()));b.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33c2a6ff),null,new ColorDrawable(Color.WHITE)));}b.setOnClickListener(v->{DialogInterface.OnClickListener cb=spec.callbacks.get(which);if(cb!=null)cb.onClick(this,which);dismiss();});buttons.put(which,b);LinearLayout.LayoutParams p=stacked?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-2,1);if(actions.getChildCount()>0){if(stacked)p.topMargin=dp(8);else p.leftMargin=dp(8);}actions.addView(b,p);
        }
        box.addView(actions);styleControls(box);setContentView(box);Window w=getWindow();w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);w.setDimAmount(.55f);
        // Measure first, then cap long content so actions remain reachable.
        int width=Math.min(getContext().getResources().getDisplayMetrics().widthPixels-dp(32),dp(440));
        box.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        int max=(int)(getContext().getResources().getDisplayMetrics().heightPixels*.78f);
        sc.getLayoutParams().height=-2;sc.getLayoutParams().width=-1;((LinearLayout.LayoutParams)sc.getLayoutParams()).weight=0;
        box.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        if(box.getMeasuredHeight()>max){sc.getLayoutParams().height=0;((LinearLayout.LayoutParams)sc.getLayoutParams()).weight=1;w.setLayout(width,max);}else w.setLayout(width,-2);
    }
    private void styleControls(ViewGroup group){
        for(int i=0;i<group.getChildCount();i++){
            View v=group.getChildAt(i);
            if(v instanceof CompoundButton||buttons.containsValue(v))continue;
            if(v instanceof Button){GlassUi.center((Button)v);v.setBackgroundTintList(null);v.setBackground(GlassUi.ripple(getContext(),v==buttons.get(-1)));((Button)v).setTextColor(Appearance.accent(getContext()));}
            else if(v instanceof ViewGroup)styleControls((ViewGroup)v);
        }
    }
    static final class Builder {
        final Context context;CharSequence title,message;View view;CharSequence[] items;int choice=-1;DialogInterface.OnClickListener itemClick;
        final Map<Integer,CharSequence> labels=new HashMap<>();final Map<Integer,DialogInterface.OnClickListener> callbacks=new HashMap<>();
        Builder(Context c){context=c;}
        Builder setTitle(CharSequence s){title=s;return this;}Builder setMessage(CharSequence s){message=s;return this;}Builder setView(View v){view=v;return this;}
        Builder setItems(CharSequence[] s,DialogInterface.OnClickListener cb){items=s;itemClick=cb;return this;}
        Builder setSingleChoiceItems(CharSequence[] s,int selected,DialogInterface.OnClickListener cb){choice=selected;return setItems(s,cb);}
        private Builder action(int n,CharSequence s,DialogInterface.OnClickListener cb){labels.put(n,s);callbacks.put(n,cb);return this;}
        Builder setPositiveButton(CharSequence s,DialogInterface.OnClickListener cb){return action(-1,s,cb);}Builder setNegativeButton(CharSequence s,DialogInterface.OnClickListener cb){return action(-2,s,cb);}Builder setNeutralButton(CharSequence s,DialogInterface.OnClickListener cb){return action(-3,s,cb);}
        GlassDialog create(){return new GlassDialog(this);}GlassDialog show(){GlassDialog d=create();d.show();return d;}
    }
}
