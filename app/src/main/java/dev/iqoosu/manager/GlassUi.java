package dev.iqoosu.manager;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.*;
import android.graphics.drawable.shapes.OvalShape;
import android.view.*;
import android.widget.*;
import com.example.liquidglass.*;

/** Standard controls; QWEA0's renderer is reserved for bottom navigation. */
final class GlassUi {
    static int dp(Context c,int n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    static ImageButton backButton(Context c,Runnable action){
        ImageButton back=new ImageButton(c);
        Drawable arrow=c.getDrawable(R.drawable.ic_ui_back).mutate();arrow.setTint(Appearance.accent(c));
        back.setImageDrawable(arrow);back.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int inset=dp(c,12);back.setPadding(inset,inset,inset,inset);
        back.setContentDescription("Back");back.setTooltipText("Back");
        back.setTag("ghost");back.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33c2a6ff),null,new ShapeDrawable(new OvalShape())));back.setOnClickListener(v->action.run());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(c,48),dp(c,48));
        lp.setMarginEnd(dp(c,12));back.setLayoutParams(lp);return back;
    }
    static Drawable surface(Context c,boolean selected){
        GradientDrawable g=new GradientDrawable();
        g.setColor(selected?0xff423553:Appearance.control(c,0xff292633));
        g.setCornerRadius(dp(c,16));
        return g;
    }
    static Drawable ripple(Context c,boolean selected){return new RippleDrawable(ColorStateList.valueOf(0x33dfc4f3),surface(c,selected),null);}
    static LiquidGlassView wrapNavigation(View child,View backdrop,int radius){
        Context c=child.getContext();LiquidGlassView glass=new LiquidGlassView(c);
        glass.setCornerRadius(dp(c,radius));glass.setMaterial(GlassMaterial.CLEAR);
        glass.setBackdropSource(backdrop);glass.setEnableDynamicBackground(true);
        glass.setCollectFrameStats(false);glass.setEnableSensorHighlight(false);
        glass.setEnablePressEffect(!Appearance.prefs(c).getBoolean("reduce_motion",false));glass.setEnableAdaptiveTint(false);
        glass.setBlurAmount(Appearance.prefs(c).getInt("blur",30)/100f);
        glass.setRefractionHeight(dp(c,8));glass.setBevelWidth(dp(c,5));
        glass.setDispersionStrength(.008f);glass.setGlassTint(Appearance.control(c,0xff202430));
        glass.setEnableBackdropBlur(Appearance.prefs(c).getBoolean("glass",true));
        glass.setUseShaderPipeline(Appearance.prefs(c).getBoolean("glass",true));
        glass.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        glass.addView(child,new FrameLayout.LayoutParams(-1,-1));return glass;
    }
    static void center(Button b){
        b.setGravity(Gravity.CENTER);b.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        b.setIncludeFontPadding(false);b.setMinWidth(0);b.setMinimumWidth(0);
        b.setMinHeight(dp(b.getContext(),48));b.setMinimumHeight(dp(b.getContext(),48));
        b.setPadding(dp(b.getContext(),14),dp(b.getContext(),10),dp(b.getContext(),14),dp(b.getContext(),10));
        b.setSingleLine(false);b.setMaxLines(3);b.setEllipsize(null);
    }
    static void refresh(View view){
        if(view instanceof LiquidGlassView){
            LiquidGlassView g=(LiquidGlassView)view;
            g.setBlurAmount(Appearance.prefs(view.getContext()).getInt("blur",30)/100f);
            g.setGlassTint(Appearance.control(view.getContext(),0xff202430));
            g.setEnablePressEffect(!Appearance.prefs(view.getContext()).getBoolean("reduce_motion",false));
        }
        if((view instanceof Button || view instanceof ImageButton) && !(view instanceof CompoundButton) && !"ghost".equals(view.getTag()))view.setBackground(ripple(view.getContext(),view.isSelected()));
        if(view instanceof ViewGroup){ViewGroup g=(ViewGroup)view;for(int i=0;i<g.getChildCount();i++)refresh(g.getChildAt(i));}
    }
    static void install(ViewGroup group){
        for(int i=0;i<group.getChildCount();i++){
            View child=group.getChildAt(i);
            if(child instanceof LiquidGlassView)continue;
            // Switches and checkboxes own their indicator layout and checked state.
            if(child instanceof CompoundButton)continue;
            if("ghost".equals(child.getTag()))continue;
            if(child instanceof Button || child instanceof ImageButton){
                ViewGroup.LayoutParams lp=child.getLayoutParams();
                if(child instanceof Button)lp.height=ViewGroup.LayoutParams.WRAP_CONTENT;
                else {if(lp.height>0&&lp.height<dp(child.getContext(),48))lp.height=dp(child.getContext(),48);if(lp.width>0&&lp.width<dp(child.getContext(),48))lp.width=dp(child.getContext(),48);}
                if(child instanceof Button)center((Button)child);
                child.setBackgroundTintList(null);child.setBackground(ripple(child.getContext(),child.isSelected()));
                if(child instanceof TextView)((TextView)child).setTextColor(Appearance.accent(child.getContext()));
                child.setLayoutParams(lp);
            }else if(child instanceof ViewGroup)install((ViewGroup)child);
        }
    }
}
