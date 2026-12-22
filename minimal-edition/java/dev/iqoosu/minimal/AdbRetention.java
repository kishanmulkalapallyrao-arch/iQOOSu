package dev.iqoosu.minimal;

import java.io.IOException;

final class AdbRetention {
    interface Backend {
        boolean rootAvailable() throws Exception;
        String execute(String command) throws Exception;
        boolean verify() throws Exception;
        void pause() throws Exception;
        void close() throws Exception;
    }

    interface Settings {
        void verified(boolean value) throws Exception;
        void configured(boolean value) throws Exception;
        void clearPort() throws Exception;
    }

    static void configure(boolean enable, Backend backend, Settings settings) throws Exception {
        if (!backend.rootAvailable()) throw new IOException("Load root once before changing ADB retention.");
        settings.verified(false);
        if (enable) settings.configured(true);
        String port = enable ? "5555" : "-1";
        String command = "[ \"$(id -u)\" = 0 ] && [ \"$(getprop ro.adb.secure)\" = 1 ] && "
            + "setprop persist.adb.tcp.port " + port + " && setprop service.adb.tcp.port " + port + " && "
            + "[ \"$(getprop persist.adb.tcp.port)\" = " + port + " ] && "
            + "[ \"$(getprop service.adb.tcp.port)\" = " + port + " ] && echo IQOOSU_ADB_PORT_SET";
        if (!backend.execute(command).contains("IQOOSU_ADB_PORT_SET"))
            throw new IOException("ADB retention could not be configured. Root and secure ADB are required. TCP properties may have partially changed; retry setup before rebooting.");
        if (!backend.execute("setprop ctl.restart adbd && echo IQOOSU_ADBD_RESTARTED").contains("IQOOSU_ADBD_RESTARTED"))
            throw new IOException("ADB properties changed, but adbd could not restart. Retry retention setup with root available.");
        if (!enable) {
            settings.configured(false);
            settings.clearPort();
            return;
        }
        try {
            for (int attempt = 0; attempt < 8; attempt++) {
                backend.pause();
                if (backend.verify()) {
                    settings.verified(true);
                    return;
                }
            }
            throw new IOException("TCP 5555 is configured, but authentication was not verified. Enable Wireless debugging, reconnect, then retry retention setup.");
        } finally { backend.close(); }
    }
}
