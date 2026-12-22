package dev.iqoosu.minimal;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;

final class RootSlider extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint lettering = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final PowerIcon power;
    private final int trackColor;
    private final int inkColor;
    private final int thumbColor = 0xFF6545D4;
    private final int touchSlop;
    private float position;
    private float downX;
    private float downY;
    private boolean dragging;
    private ValueAnimator returnMotion;
    private String label = "Slide to activate";

    RootSlider(Context context, Runnable confirmed) {
        super(context);
        trackColor = context.getColor(R.color.active_surface);
        inkColor = context.getColor(R.color.active_ink);
        power = new PowerIcon(0xFFFFFFFF);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        lettering.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        lettering.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
        setMinimumHeight(Math.round(dp(64)));
        setFocusable(true);
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setLabel(label);
        setOnClickListener(view -> { if (isEnabled()) confirmed.run(); });
    }

    void setLabel(String value) {
        label = value;
        setContentDescription(value + ". Opens root confirmation.");
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int desiredHeight = Math.round(Math.max(dp(64), lettering.getFontSpacing() + dp(32)));
        setMeasuredDimension(resolveSize(Math.round(dp(280)), widthSpec), resolveSize(desiredHeight, heightSpec));
    }

    private float dp(float value) { return value * getResources().getDisplayMetrics().density; }
    private float thumbSize() { return getHeight() - dp(12); }
    private float travel() { return Math.max(0, getWidth() - thumbSize() - dp(12)); }
    private boolean reversed() { return getLayoutDirection() == LAYOUT_DIRECTION_RTL; }
    private float logicalX(float value) { return reversed() ? getWidth() - value : value; }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float radius = getHeight() / 2f;
        paint.setColor(trackColor);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), radius, radius, paint);
        if (isFocused()) {
            paint.setColor(inkColor);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            canvas.drawRoundRect(dp(2), dp(2), getWidth() - dp(2), getHeight() - dp(2), radius, radius, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        float labelStart = thumbSize() + dp(20);
        float labelEnd = getWidth() - dp(28);
        float available = Math.max(0, labelEnd - labelStart);
        String visible = TextUtils.ellipsize(label, lettering, available, TextUtils.TruncateAt.END).toString();
        lettering.setColor(inkColor);
        lettering.setAlpha(Math.round(255 * (1 - position)));
        lettering.setTextAlign(Paint.Align.CENTER);
        float center = (labelStart + labelEnd) / 2f;
        canvas.drawText(visible, reversed() ? getWidth() - center : center,
            radius - (lettering.ascent() + lettering.descent()) / 2f, lettering);
        paint.setColor(inkColor);
        paint.setAlpha(Math.round(180 * (1 - position)));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.8f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        float arrow = reversed() ? dp(17) : getWidth() - dp(17);
        float direction = reversed() ? -1 : 1;
        canvas.drawLine(arrow - direction * dp(3), radius - dp(4), arrow + direction * dp(1), radius, paint);
        canvas.drawLine(arrow + direction * dp(1), radius, arrow - direction * dp(3), radius + dp(4), paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(thumbColor);
        float start = dp(6) + position * travel();
        if (reversed()) start = getWidth() - start - thumbSize();
        canvas.drawRoundRect(start, dp(6), start + thumbSize(), getHeight() - dp(6), radius, radius, paint);
        int iconLeft = Math.round(start + (thumbSize() - dp(28)) / 2f);
        int iconTop = Math.round((getHeight() - dp(28)) / 2f);
        power.setBounds(iconLeft, iconTop, iconLeft + Math.round(dp(28)), iconTop + Math.round(dp(28)));
        power.draw(canvas);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        float horizontal = logicalX(event.getX());
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (horizontal < 0 || horizontal > thumbSize() + dp(12) || travel() <= 0) return false;
                reset(false);
                dragging = true;
                downX = horizontal;
                downY = event.getY();
                setPressed(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                float distance = horizontal - downX;
                if (Math.abs(event.getY() - downY) > touchSlop && Math.abs(event.getY() - downY) > Math.abs(distance)) {
                    reset(true);
                    return false;
                }
                if (distance > touchSlop && getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                position = Math.max(0, Math.min(1, distance / travel()));
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                boolean complete = dragging && position >= 0.88f && (horizontal - downX) / travel() >= 0.88f
                    && event.getY() >= 0 && event.getY() <= getHeight();
                reset(!complete);
                if (complete) performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN:
                reset(true);
                return true;
            default:
                return dragging;
        }
    }

    private void reset(boolean animate) {
        dragging = false;
        setPressed(false);
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        if (returnMotion != null) returnMotion.cancel();
        if (animate && position > 0 && ValueAnimator.areAnimatorsEnabled()
            && !getContext().getSharedPreferences("interface", android.content.Context.MODE_PRIVATE).getBoolean("reduce_motion", false)) {
            returnMotion = ValueAnimator.ofFloat(position, 0);
            returnMotion.setDuration(160);
            returnMotion.setInterpolator(new DecelerateInterpolator());
            returnMotion.addUpdateListener(animation -> { position = (float) animation.getAnimatedValue(); invalidate(); });
            returnMotion.start();
        } else {
            position = 0;
            invalidate();
        }
    }

    @Override public boolean performClick() {
        if (!isEnabled()) return false;
        return super.performClick();
    }

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        if (!enabled) reset(false);
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) reset(false);
    }

    @Override protected void onDetachedFromWindow() { reset(false); super.onDetachedFromWindow(); }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.Button");
        if (isEnabled()) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
            AccessibilityNodeInfo.ACTION_CLICK, "Open root confirmation"));
    }
}
