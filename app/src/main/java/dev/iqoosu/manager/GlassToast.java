package dev.iqoosu.manager;
import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;
final class GlassToast {
    private final Context context;private final CharSequence message;private final int duration;
    private GlassToast(Context c,CharSequence s,int d){context=c;message=s;duration=d;}
    static GlassToast makeText(Context c,CharSequence s,int d){return new GlassToast(c,s,d);}
    void show(){if(!(context instanceof Activity))return;Activity a=(Activity)context;if(a.isFinishing()||a.isDestroyed())return;
        FrameLayout root=(FrameLayout)a.getWindow().getDecorView();View old=root.findViewWithTag("glass-notice");if(old!=null)root.removeView(old);
        TextView t=new TextView(a);t.setTag("glass-notice");t.setText(message);t.setTextSize(13);t.setTextColor(0xfff2eafa);t.setTypeface(Typeface.createFromAsset(a.getAssets(),"fonts/Poppins-Regular.ttf"));t.setPadding(GlassUi.dp(a,20),GlassUi.dp(a,14),GlassUi.dp(a,20),GlassUi.dp(a,14));t.setBackground(GlassUi.surface(a,true));t.setElevation(GlassUi.dp(a,12));t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,new int[]{0xf22a2e39,0xf22a2e39});bg.setCornerRadius(GlassUi.dp(a,14));t.setBackground(bg);
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);p.bottomMargin=GlassUi.dp(a,96);p.leftMargin=p.rightMargin=GlassUi.dp(a,24);root.addView(t,p);t.postDelayed(()->root.removeView(t),duration==Toast.LENGTH_LONG?4000:2400);
    }
}
