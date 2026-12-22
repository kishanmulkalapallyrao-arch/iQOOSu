package dev.iqoosu.manager;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.IdentityHashMap;

/** Action groups grow vertically when their labels no longer fit side by side. */
final class ActionRow extends LinearLayout {
    private final IdentityHashMap<View,LayoutParams> horizontal=new IdentityHashMap<>();
    ActionRow(Context context){super(context);setGravity(android.view.Gravity.CENTER_VERTICAL);}
    @Override protected void onMeasure(int widthSpec,int heightSpec){
        int available=MeasureSpec.getSize(widthSpec)-getPaddingLeft()-getPaddingRight();
        int needed=0;
        for(int i=0;i<getChildCount();i++){
            View child=getChildAt(i);
            if(!horizontal.containsKey(child))horizontal.put(child,new LayoutParams((LayoutParams)child.getLayoutParams()));
            LayoutParams saved=horizontal.get(child);
            if(child.getVisibility()==GONE)continue;
            int desired=saved.width>0?saved.width:GlassUi.dp(getContext(),48);
            if(child instanceof TextView){TextView text=(TextView)child;desired=Math.max(desired,(int)Math.ceil(text.getPaint().measureText(text.getText().toString()))+text.getPaddingLeft()+text.getPaddingRight());}
            needed+=desired+saved.leftMargin+saved.rightMargin;
        }
        boolean stack=MeasureSpec.getMode(widthSpec)!=MeasureSpec.UNSPECIFIED && needed>available;
        setOrientation(stack?VERTICAL:HORIZONTAL);
        for(int i=0;i<getChildCount();i++){
            View child=getChildAt(i);LayoutParams p=new LayoutParams(horizontal.get(child));
            if(stack){p.width=LayoutParams.MATCH_PARENT;p.height=LayoutParams.WRAP_CONTENT;p.weight=0;p.leftMargin=p.rightMargin=0;p.topMargin=i==0?0:GlassUi.dp(getContext(),8);}
            else if(child instanceof TextView)p.height=LayoutParams.WRAP_CONTENT;
            LayoutParams old=(LayoutParams)child.getLayoutParams();
            if(old.width!=p.width||old.height!=p.height||old.weight!=p.weight||old.leftMargin!=p.leftMargin||old.rightMargin!=p.rightMargin||old.topMargin!=p.topMargin)child.setLayoutParams(p);
        }
        super.onMeasure(widthSpec,heightSpec);
    }
}
