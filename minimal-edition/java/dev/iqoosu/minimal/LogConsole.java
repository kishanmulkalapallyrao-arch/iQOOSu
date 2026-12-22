package dev.iqoosu.minimal;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.MotionEvent;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Locale;

final class LogConsole extends ScrollView {
    final TextView journal;
    private boolean following = true;
    private boolean interacting;
    private String snapshot = "";
    private Runnable followChanged = () -> {};
    private final Runnable scrollLatest = this::scrollLatest;

    private void scrollLatest() {
        if (following && !interacting && !journal.hasSelection())
            scrollTo(0, Math.max(0, journal.getBottom() - getHeight() + getPaddingBottom()));
    }

    LogConsole(Context context) {
        super(context);
        setFillViewport(true);
        setNestedScrollingEnabled(true);
        setClipToOutline(true);
        journal = new TextView(context);
        journal.setTextSize(12);
        journal.setTypeface(Typeface.MONOSPACE);
        journal.setTextColor(context.getColor(R.color.log_text));
        journal.setTextIsSelectable(true);
        int padding = Math.round(12 * getResources().getDisplayMetrics().density);
        journal.setPadding(padding, padding, padding, padding);
        journal.setLineSpacing(padding / 4f, 1f);
        addView(journal, new LayoutParams(-1, -2));
        setOnScrollChangeListener((view, horizontal, vertical, oldHorizontal, oldVertical) -> {
            if (interacting) setFollowing(!canScrollVertically(1));
        });
    }

    void onFollowChanged(Runnable listener) { followChanged = listener; }
    boolean isFollowing() { return following; }
    void pause() { setFollowing(false); removeCallbacks(scrollLatest); }

    private void setFollowing(boolean value) {
        if (following == value) return;
        following = value;
        followChanged.run();
    }

    void resume() {
        setFollowing(true);
        removeCallbacks(scrollLatest);
        post(scrollLatest);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            interacting = true;
            getParent().requestDisallowInterceptTouchEvent(true);
            setFollowing(false);
        }
        boolean handled = super.dispatchTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            interacting = false;
            setFollowing(!canScrollVertically(1) && !journal.hasSelection());
            getParent().requestDisallowInterceptTouchEvent(false);
        }
        return handled;
    }

    void update(String value) {
        if (value.length() > 60000) value = value.substring(value.length() - 60000);
        if (value.isEmpty()) value = "No session activity yet.";
        if (snapshot.equals(value)) return;
        snapshot = value;
        SpannableString styled = new SpannableString(value);
        int offset = 0;
        for (String line : value.split("\n", -1)) {
            String lower = line.toLowerCase(Locale.ROOT);
            int tint = lower.matches(".*\\b(error|failed|failure|denied|exception)\\b.*") ? R.color.log_error
                : lower.matches(".*\\b(warning|unsupported|unavailable|retry)\\b.*") ? R.color.log_warning
                : lower.matches(".*\\b(verified|ready|success|active|connected)\\b.*") ? R.color.log_success
                : lower.startsWith("$") || lower.contains("  $") ? R.color.log_accent : R.color.log_text;
            if (!line.isEmpty()) styled.setSpan(new ForegroundColorSpan(getContext().getColor(tint)),
                offset, offset + line.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            offset += line.length() + 1;
        }
        journal.setText(styled);
        removeCallbacks(scrollLatest);
        if (following) post(scrollLatest);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(scrollLatest);
        super.onDetachedFromWindow();
    }
}
