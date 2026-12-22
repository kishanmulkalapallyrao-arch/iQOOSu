package dev.iqoosu.probe;

public final class MountPreload implements android.app.ZygotePreload {
    static String snapshot;
    public void doPreload(android.content.pm.ApplicationInfo info) {
        snapshot=MountSnapshot.capture();
    }
}
