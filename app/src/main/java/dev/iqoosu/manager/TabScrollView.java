package dev.iqoosu.manager;

import android.content.Context;
import android.view.*;
import android.widget.*;

/** Horizontal tab gestures leave vertical scrolling, text and switches alone. */
final class TabScrollView extends ScrollView {
    interface Listener { void swipe(int direction); }
    private final Listener listener;
    private float startX,startY;
    private boolean eligible,claimed;
    private final float density;
    TabScrollView(Context c,Listener l){super(c);listener=l;density=c.getResources().getDisplayMetrics().density;}
    private boolean interactive(View view,float x,float y){
        if(view instanceof EditText || view instanceof CompoundButton || view instanceof SeekBar || view instanceof android.webkit.WebView)return true;
        if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=group.getChildCount()-1;i>=0;i--){View child=group.getChildAt(i);float cx=x+group.getScrollX()-child.getLeft(),cy=y+group.getScrollY()-child.getTop();if(child.getVisibility()==VISIBLE&&cx>=0&&cy>=0&&cx<child.getWidth()&&cy<child.getHeight()&&interactive(child,cx,cy))return true;}}
        return false;
    }
    @Override public boolean onInterceptTouchEvent(MotionEvent e){
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN){startX=e.getX();startY=e.getY();claimed=false;eligible=startX>24*density&&startX<getWidth()-24*density&&!interactive(this,startX,startY);}
        if(e.getPointerCount()>1)eligible=false;
        if(e.getActionMasked()==MotionEvent.ACTION_MOVE&&eligible){
            float dx=Math.abs(e.getX()-startX),dy=Math.abs(e.getY()-startY);
            if(dy>12*density&&dy>dx)eligible=false;
            else if(dx>24*density&&dx>dy*1.8f){
                MotionEvent cancel=MotionEvent.obtain(e);cancel.setAction(MotionEvent.ACTION_CANCEL);super.onTouchEvent(cancel);cancel.recycle();claimed=true;return true;
            }
        }
        return super.onInterceptTouchEvent(e);
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        // Blank card space is handled by this ScrollView directly, with no
        // child target to trigger subsequent interception callbacks.
        if(e.getPointerCount()>1){eligible=false;claimed=false;}
        if(e.getActionMasked()==MotionEvent.ACTION_MOVE&&eligible&&!claimed){
            float dx=Math.abs(e.getX()-startX),dy=Math.abs(e.getY()-startY);
            if(dy>12*density&&dy>dx)eligible=false;
            else if(dx>24*density&&dx>dy*1.8f){
                MotionEvent cancel=MotionEvent.obtain(e);cancel.setAction(MotionEvent.ACTION_CANCEL);super.onTouchEvent(cancel);cancel.recycle();claimed=true;
            }
        }
        if(claimed){
            if(e.getActionMasked()==MotionEvent.ACTION_UP){float dx=e.getX()-startX,dy=Math.abs(e.getY()-startY);claimed=false;if(Math.abs(dx)>64*density&&Math.abs(dx)>dy*1.8f)listener.swipe(dx<0?1:-1);}
            if(e.getActionMasked()==MotionEvent.ACTION_CANCEL)claimed=false;
            return true;
        }
        return super.onTouchEvent(e);
    }
}
