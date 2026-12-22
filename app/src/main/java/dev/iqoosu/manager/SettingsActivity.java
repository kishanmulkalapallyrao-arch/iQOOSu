package dev.iqoosu.manager;

/** A separate, opaque settings destination with its own back stack. */
public final class SettingsActivity extends MainActivity {
    @Override protected boolean settingsScreen(){return true;}
}
