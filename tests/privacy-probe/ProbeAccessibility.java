package dev.iqoosu.probe;
public final class ProbeAccessibility extends android.accessibilityservice.AccessibilityService {
    @Override public void onAccessibilityEvent(android.view.accessibility.AccessibilityEvent event) {}
    @Override public void onInterrupt() {}
    @Override public void onServiceConnected() {
        android.accessibilityservice.AccessibilityServiceInfo info=new android.accessibilityservice.AccessibilityServiceInfo();
        info.eventTypes=android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        info.feedbackType=android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_GENERIC;
        setServiceInfo(info);
    }
}
