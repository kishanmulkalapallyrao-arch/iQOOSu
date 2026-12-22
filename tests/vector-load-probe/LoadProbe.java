package dev.iqoosu.loadprobe;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Diagnostic control: logs module loading, installs zero hooks. */
public final class LoadProbe implements IXposedHookLoadPackage {
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p) {
        XposedBridge.log("IQOOSu load-only control: " + p.packageName + "; zero hooks installed");
    }
}
