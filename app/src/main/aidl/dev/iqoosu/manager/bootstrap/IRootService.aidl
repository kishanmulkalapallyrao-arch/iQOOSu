package dev.iqoosu.manager.bootstrap;
interface IRootService {
    void destroy() = 16777114;
    String prepare(String apkPath) = 1;
    String status() = 2;
    String startRoot() = 3;
    String command(String text) = 4;
    String logs() = 6;
    String help() = 7;
    String executeRoot(String text, int timeoutSeconds) = 8;
}
