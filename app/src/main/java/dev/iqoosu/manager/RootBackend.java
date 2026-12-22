package dev.iqoosu.manager;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.TimeUnit;

final class RootBackend {
    static final String SUX = "/apex/com.android.virt/bin/sux";
    static final String BASE = "/data/adb/iqoosu";
    private final Context context;
    private boolean prepared;
    private volatile boolean directVerified;
    private final RootSetup rootSetup;
    private final RootSession bootSession;
    RootBackend(Context c, RootSetup setup) { this(c,setup,null); }
    RootBackend(Context c, RootSetup setup, RootSession session) { context = c.getApplicationContext(); rootSetup = setup; bootSession=session; }

    static String quote(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    private String root(String command, int seconds) throws Exception {
        return root(command, seconds, false);
    }

    void assumeDirectRoot() { directVerified = true; }

    boolean verifyExistingRoot() {
        try {
            root("[ \"$(id -u)\" = 0 ]; r=$?; echo IQOOSU_RESULT=$r", 4, true);
            directVerified = true;
            return true;
        } catch(Exception unavailable) {
            directVerified = false;
            return false;
        }
    }

    private String root(String command, int seconds, boolean direct) throws Exception {
        // cmd/dumpsys transfer stdio to system_server. Never pass sux's daemon socket.
        // Every caller supplies its own result marker, so the pipe cannot hide failure.
        command="( "+command+"\n) </dev/null 2>&1 | /system/bin/cat";
        // Select one transport before execution. Never retry a possibly completed mutation.
        if (!direct && !directVerified && rootSetup != null && rootSetup.connected())
            return checkedOutput(rootSetup.executeRoot(command, seconds));
        if (!direct && !directVerified && bootSession != null) {
            org.json.JSONObject result=new org.json.JSONObject(bootSession.executeRoot(command,seconds));
            if(result.has("error"))throw new IOException(result.getString("error"));
            return checkedOutput(result.getString("output"));
        }
        Process p;
        try {
            p = new ProcessBuilder(SUX, "-c", command).redirectErrorStream(true).start();
        } catch (IOException e) {
            prepared = false;
            directVerified = false;
            if (!new File(SUX).exists()) {
                throw new IOException("sux is not visible to IQOOSu at " + SUX
                    + ".\n\nUse Home > Root setup: connect ADB, then start root or repair access. The setup restores app visibility automatically. If using ADB instead, run repair_sux.py and refresh.", e);
            }
            throw new IOException("sux is present, but Android could not start it: " + e.getMessage(), e);
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ByteArrayOutputStream tail = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                byte[] buf = new byte[4096]; int n;
                while ((n = in.read(buf)) != -1) { synchronized(output) {
                    int head=Math.min(n,196608-output.size());
                    if(head>0)output.write(buf,0,head);
                    if(head<n){
                        tail.write(buf,head,n-head);
                        if(tail.size()>65536){byte[] recent=tail.toByteArray();tail.reset();tail.write(recent,recent.length-65536,65536);}
                    }
                } }
            } catch(IOException ignored) {}
        }, "root-output");
        reader.setDaemon(true); reader.start();
        if (!p.waitFor(seconds, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            directVerified = false;
            throw new IOException("Root operation timed out. Refresh status before trying again.");
        }
        reader.join(1500);
        String text;
        synchronized(output) { text = output.toString("UTF-8")+(tail.size()>0?"\n[Large output: showing beginning and end]\n"+tail.toString("UTF-8"):""); }
        try { return checkedOutput(text); }
        catch (IOException e) { if(StatusCodec.rootCommandExitCode(text)==null)directVerified = false; throw e; }
    }

    private String checkedOutput(String text) throws IOException {
        if(text==null)text="";
        // sux may return zero even when its child failed. Require the child's explicit marker.
        if (!StatusCodec.rootCommandSucceeded(text)) {
            Integer code=StatusCodec.rootCommandExitCode(text);
            String reason = code==null ? "Root command did not return a result. Check root access and retry status."
                : "Operation failed (exit "+code+"). This does not mean root access was lost.";
            if(text.contains("os error 12") || text.contains("Cannot allocate memory"))
                reason="Android could not allocate memory for this operation. Refresh status, then retry the action. Root access may still be available.";
            for(String line : text.split("\n")) if(line.startsWith("ERROR=")) reason = line.substring(6);
            throw new IOException(reason + "\n" + text.substring(Math.max(0,text.length()-3000)));
        }
        return text;
    }

    private static final Object PREPARE_LOCK = new Object();
    private void prepare() throws Exception { synchronized(PREPARE_LOCK) { prepareLocked(); } }
    private void prepareLocked() throws Exception {
        if(prepared) return;
        android.content.pm.PackageInfo info=context.getPackageManager().getPackageInfo(context.getPackageName(),0);
        String stamp=info.getLongVersionCode()+":"+info.lastUpdateTime;
        String present=root("[ \"$(cat "+BASE+"/manager-payload-v2 2>/dev/null)\" = "+quote(stamp)+" ] && [ -x "+BASE+"/runner ] && [ -f "+BASE+"/status.sh ] && [ -f "+BASE+"/file-overlays-cli ] && [ -x "+BASE+"/file-overlays-cli ] && echo PAYLOAD_CURRENT=1; echo IQOOSU_RESULT=0",8);
        if(present.contains("PAYLOAD_CURRENT=1")){prepared=true;return;}
        File dir = new File(context.getFilesDir(),"payload");
        if(!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create payload directory");
        String[] assets = {"busybox","runner","policy-guard","app-su","app-su-client","app-root.sh","control.sh","status.sh","compat.sh","nomount.tar","hma_oss_zygisk.tar","iqoosu_root_view.tar","compat.sha256","runtime-policy.sh","hooks.sh","ca.sh","proxy.sh","tuning.sh","repair-sux.sh","root-setup/magiskpolicy","vector-run.sh","restart.sh","zygisksu.tar","zygisk_vector.tar","payloads.sha256","susfs.sh","susfs_guard_lkm.ko","susfs_insmod",            "finasu.sh","finasu/ksud","finasu/kernelsu-android15-6.6.ko",
            "file-overlays-cli","iqoosu_file_overlays.tar","iqoosu_shield.tar","package-studio.sh","ports/package_studio/studio.jar","ports/keystore_viewer/keytool.jar","ports/iqoo_spcl/renderer.apk","ports/iqoo_spcl/control.sh","ports/iqoo_spcl/runtime.sh",
            "ports/liquidglass/renderer.apk","ports/liquidglass/control.sh","ports/liquidglass/runtime.sh",
            "ports/liquidglass/overlays/systemui.xml","ports/liquidglass/overlays/plugin.xml","ports/liquidglass/overlays/launcher.xml"};
        for(String name:assets) {
            new File(dir,name).getParentFile().mkdirs();
            try(InputStream in=context.getAssets().open(name); OutputStream out=new FileOutputStream(new File(dir,name))) {
                byte[] b=new byte[65536]; int n; while((n=in.read(b))!=-1)out.write(b,0,n);
            }
        }
        // Capture the runtime's actual classpaths, never hard-code an OS build's Java environment.
        StringBuilder env = new StringBuilder();
        for(Map.Entry<String,String> e : System.getenv().entrySet()) {
            if(e.getKey().matches("ANDROID_(ART_ROOT|I18N_ROOT|TZDATA_ROOT|ROOT|DATA|STORAGE|ASSETS)|BOOTCLASSPATH|DEX2OATBOOTCLASSPATH|SYSTEMSERVERCLASSPATH|STANDALONE_SYSTEMSERVER_JARS|ASEC_MOUNTPOINT")
                && e.getValue().matches("[a-zA-Z0-9_./:=+\\-]+")) {
                env.append("export ").append(e.getKey()).append("=").append(quote(e.getValue())).append('\n');
            }
        }
        Files.write(new File(dir,"android-env.sh").toPath(),env.toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder cmd = new StringBuilder("(umask 077; [ \"$(id -u)\" = 0 ] || exit 1; mkdir -p "+BASE+" || exit 1; chmod 700 "+BASE+"; ");
        List<String> names=new ArrayList<>(Arrays.asList(assets)); names.add("android-env.sh");
        for(String name:names) {
            if(name.contains("/"))cmd.append("mkdir -p ").append(quote(BASE+"/"+name.substring(0,name.lastIndexOf('/')))).append(" || exit 1; ");
            cmd.append("cp ").append(quote(new File(dir,name).getAbsolutePath())).append(' ').append(BASE).append('/').append(name).append(".new && chmod ")
                .append(name.equals("busybox")||name.equals("runner")||name.equals("policy-guard")||name.equals("app-su")||name.equals("file-overlays-cli")||name.equals("root-setup/magiskpolicy")||name.equals("susfs_insmod")||name.equals("finasu/ksud")?"700":"600").append(' ').append(BASE).append('/').append(name).append(".new && mv ")
                .append(BASE).append('/').append(name).append(".new ").append(BASE).append('/').append(name).append(" || exit 1; ");
        }
        // v21 used the state directory name for its executable. Remove only an
        // identical legacy binary; never replace a directory or unknown user file.
        cmd.append("if [ -f "+BASE+"/file-overlays ]; then "+BASE+"/busybox cmp -s "+BASE+"/file-overlays "+BASE+"/file-overlays-cli || { echo 'ERROR=An unrelated file occupies the overlay settings path.'; exit 1; }; rm "+BASE+"/file-overlays || exit 1; fi; ");
        // Policy repair belongs to explicit root setup. Reloading it here allocated
        // a complete SELinux policy for every backend, including status readers.
        // Module installation likewise belongs to the corresponding action.
        cmd.append("printf '%s\\n' "+quote(stamp)+" > "+BASE+"/manager-payload-v2.new && mv "+BASE+"/manager-payload-v2.new "+BASE+"/manager-payload-v2");
        cmd.append("); r=$?; echo IQOOSU_RESULT=$r");
        root(cmd.toString(),90);
        prepared = true;
    }

    Map<String,String> appRootStatus() throws Exception {
        prepare();return parse(root("sh "+BASE+"/app-root.sh status; r=$?; echo IQOOSU_RESULT=$r",20));
    }
    void startAppRoot() throws Exception {
        prepare();root(BASE+"/runner foreground /dev/null /system/bin/sh "+BASE+"/app-root.sh start; r=$?; echo IQOOSU_RESULT=$r",35);
        root(BASE+"/runner foreground /dev/null /system/bin/sh "+BASE+"/compat.sh root-view-install; r=$?; echo IQOOSU_RESULT=$r",35);
        // Upgrade/reboot recovery also repairs previously allowed Termux installs.
        android.content.pm.ApplicationInfo termux;
        try { termux=context.getPackageManager().getApplicationInfo("com.termux",0); }
        catch(android.content.pm.PackageManager.NameNotFoundException absent){return;}
        if("allowed".equals(appRootStatus().get("APP_ROOT_UID_"+termux.uid)))termuxShortcut(termux);
    }
    void restoreRuntime() throws Exception { execute("restore"); }
    Set<String> hookApps() {
        return new TreeSet<>(context.getSharedPreferences("hook_scope",0).getStringSet("selected_apps",Collections.emptySet()));
    }
    String setHookApp(String pkg,boolean enabled) throws Exception {
        if(!pkg.matches("[a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+") || pkg.equals("dev.iqoosu.manager") || pkg.equals("org.matrix.vector.manager"))
            throw new IOException("This app cannot be selected");
        Set<String> selected=hookApps();
        if(enabled){context.getPackageManager().getApplicationInfo(pkg,0);selected.add(pkg);}else selected.remove(pkg);
        return configureHooks(selected);
    }
    String configureHooks() throws Exception { return configureHooks(hookApps()); }
    void restartVendor(String mode) throws Exception {
        String pkg=VendorBridge.packageName(mode);
        context.getPackageManager().getApplicationInfo(pkg,0);
        prepare();
        root(". "+BASE+"/android-env.sh; am force-stop --user "+(android.os.Process.myUid()/100000)+" "+quote(pkg)+"; r=$?; echo IQOOSU_RESULT=$r",15);
    }
    void openHaloSettings() throws Exception {
        prepare();
        root(". "+BASE+"/android-env.sh; am start --user "+(android.os.Process.myUid()/100000)+" -n com.android.settings/.SubSettings --es ':settings:show_fragment' com.vivo.settings.shortcuts.atmosphereDynamic.VivoRearDynamicOverLightEffectsMusicSettings; r=$?; echo IQOOSU_RESULT=$r",15);
    }
    private String configureHooks(Set<String> selected) throws Exception {
        prepare();
        java.util.TreeSet<String> packages=new java.util.TreeSet<>();
        packages.add("system/0");
        for(String vendor:new String[]{"com.vivo.gamecube","com.vivo.musicwidgetmix","com.android.settings"}){
            try{android.content.pm.ApplicationInfo app=context.getPackageManager().getApplicationInfo(vendor,0);packages.add(vendor+"/"+(app.uid/100000));}
            catch(android.content.pm.PackageManager.NameNotFoundException ignored){}
        }
        // In-process injection is opt-in. Injecting every installed app broke
        // protected startup libraries even when only system capture was enabled.
        // Never infer consent from the legacy automatically generated scope.
        for(String pkg:selected) {
            if(!pkg.matches("[a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+") || pkg.equals("dev.iqoosu.manager") || pkg.equals("org.matrix.vector.manager"))continue;
            try{android.content.pm.ApplicationInfo app=context.getPackageManager().getApplicationInfo(pkg,0);packages.add(pkg+"/"+(app.uid/100000));}
            catch(android.content.pm.PackageManager.NameNotFoundException absent){}
        }
        StringBuilder args=new StringBuilder();for(String pkg:packages)args.append(' ').append(quote(pkg));
        root(BASE+"/runner foreground /dev/null /system/bin/sh "+BASE+"/hooks.sh configure"+args+"; r=$?; echo IQOOSU_RESULT=$r",45);
        context.getSharedPreferences("hook_scope",0).edit().putBoolean("configured",true).putStringSet("selected_apps",new TreeSet<>(selected)).apply();
        return execute("status");
    }
    void syncHookScope() throws Exception {
        prepare();
        Map<String,String> hooks=parse(root("sh "+BASE+"/hooks.sh status; r=$?; echo IQOOSU_RESULT=$r",10));
        if("1".equals(hooks.get("HOOKS_CONFIGURED")))configureHooks();
    }
    String setHooks(int mask) throws Exception {
        if(mask<0 || mask>31)throw new IllegalArgumentException("Invalid hook selection");
        prepare();
        root(BASE+"/runner foreground /dev/null /system/bin/sh "+BASE+"/hooks.sh set "+mask+"; r=$?; echo IQOOSU_RESULT=$r",15);
        return execute("status");
    }
    void appRootGrant(android.content.pm.ApplicationInfo app, boolean allow) throws Exception {
        prepare();
        if(app.uid%100000<10000 || app.uid%100000>=90000)throw new IOException("Only installed application UIDs can be granted");
        android.content.pm.ApplicationInfo current=context.getPackageManager().getApplicationInfo(app.packageName,0);
        if(current.uid!=app.uid || !current.sourceDir.equals(app.sourceDir))throw new IOException("App changed; reload the app list first");
        if(allow)startAppRoot();
        String cmd=BASE+"/app-su "+(allow?"--grant ":"--revoke ")+app.uid;
        if(allow)cmd+=" "+quote(app.packageName)+" "+quote(app.sourceDir);
        if(allow && app.packageName.equals("com.termux"))termuxShortcut(app);
        root(cmd+"; r=$?; echo IQOOSU_RESULT=$r",15);
    }
    void termuxShortcut(android.content.pm.ApplicationInfo app) throws Exception {
        if(!app.packageName.equals("com.termux"))throw new IOException("Not Termux");
        prepare();
        String path=app.dataDir+"/files/usr/bin/su";
        String q=quote(path), backup=quote(path+".iqoosu-original");
        String clientDir=quote(app.dataDir+"/files/usr/libexec/iqoosu"),client=quote(app.dataDir+"/files/usr/libexec/iqoosu/su");
        root("(set -e; [ -d "+quote(app.dataDir+"/files/usr/bin")+" ] || { echo 'ERROR=Open Termux once to finish its setup, then allow access again.'; exit 1; }; "
            +"mkdir -p "+clientDir+"; cp "+BASE+"/app-su-client "+client+".new; chmod 755 "+clientDir+" "+client+".new; chown "+app.uid+":"+app.uid+" "+clientDir+" "+client+".new; chcon \"$(stat -c %C "+quote(app.dataDir+"/files/usr/bin")+")\" "+clientDir+" "+client+".new; mv "+client+".new "+client+"; "
            +"case \"$(readlink "+q+")\" in /apex/com.android.virt/bin/su|../libexec/iqoosu/su) rm "+q+";; esac; "
            +"if [ -e "+q+" ] || [ -L "+q+" ]; then [ ! -e "+backup+" ] && [ ! -L "+backup+" ] || { echo 'ERROR=An earlier su backup already exists. Check su.iqoosu-original in Termux before replacing su.'; exit 1; }; mv "+q+" "+backup+"; fi; "
            +"ln -s ../libexec/iqoosu/su "+q+"; chown -h "+app.uid+":"+app.uid+" "+q+"; restorecon "+q+"); r=$?; echo IQOOSU_RESULT=$r",10);
    }

    String execute(String action) throws Exception {
        if(Arrays.asList("nomount-install","nomount-on","nomount-off","hma-on","hma-off").contains(action)) {
            prepare();
            root(BASE+"/runner foreground /dev/null /system/bin/sh "+BASE+"/compat.sh "+action+"; r=$?; echo IQOOSU_RESULT=$r",120);
            return execute("status");
        }
        if(Arrays.asList("ca-on","ca-off","ca-clear","ca-status","ca-export-module").contains(action)){
            prepare();
            String result=root(BASE+"/runner foreground /dev/null /system/bin/sh "+BASE+"/ca.sh "+action.substring(3)+"; r=$?; echo IQOOSU_RESULT=$r",180);
            return action.equals("ca-export-module")?result:result+execute("status");
        }
        if(!Arrays.asList("status","diagnostics","zn-on","zn-off","vector-on","vector-off","restart","recover","restore").contains(action)) throw new IllegalArgumentException("Unknown action");
        prepare();
        if(action.equals("status")) {
            String snapshot=root(BASE+"/runner foreground /dev/null /system/bin/sh "+BASE+"/status.sh; r=$?; echo IQOOSU_RESULT=$r",35);
            // Reading global settings is supported by Android's app API. The
            // root daemon's SELinux context can lack access to the settings CLI.
            Map<String,String> values=parse(snapshot);
            if("unavailable".equals(values.get("PROXY_STATE")))try {
                String host=android.provider.Settings.Global.getString(context.getContentResolver(),"global_http_proxy_host");
                String port=android.provider.Settings.Global.getString(context.getContentResolver(),"global_http_proxy_port");
                String proxyState="1".equals(values.get("PROXY_MANAGED"))?"unavailable":host==null||host.isEmpty()?"off":"external";
                snapshot+="\nPROXY_HOST="+(host==null?"":host)+"\nPROXY_PORT="+(port==null?"":port)+"\nPROXY_STATE="+proxyState+"\nIQOOSU_RESULT=0\n";
            } catch(SecurityException unavailable) { /* Keep the explicit unavailable state. */ }
            return snapshot;
        }
        String result=root(BASE+"/runner foreground /dev/null /system/bin/sh "+BASE+"/control.sh "+action+"; r=$?; echo IQOOSU_RESULT=$r",65);
        return result;
    }

    org.json.JSONObject fileOverlays(String action,String... args) throws Exception {
        prepare();
        if(action.equals("install")) {
            root(BASE+"/runner foreground /dev/null /system/bin/sh "+BASE+"/compat.sh file-overlays-install; r=$?; echo IQOOSU_RESULT=$r",60);
            action="status";
        }
        if(!Arrays.asList("status","add","remove","enable","disable","rule-on","rule-off","probe").contains(action))throw new IOException("Unknown file overlay action");
        StringBuilder command=new StringBuilder(BASE+"/runner foreground /dev/null "+BASE+"/file-overlays-cli "+action);
        for(String arg:args){if(arg==null||arg.length()>4096||arg.indexOf(0)>=0)throw new IOException("Invalid overlay argument");command.append(' ').append(quote(arg));}
        String output=root(command+"; r=$?; echo OVERLAY_RESULT=$r; echo IQOOSU_RESULT=0",20);
        for(String line:output.split("\\r?\\n"))if(line.startsWith("{")){
            org.json.JSONObject result=new org.json.JSONObject(line);
            if(result.has("error"))throw new IOException(result.getString("error"));
            if(!output.contains("OVERLAY_RESULT=0"))throw new IOException("Overlay operation did not finish successfully");
            return result;
        }
        throw new IOException("No result from file overlays: "+output);
    }

    void stopOverlayApp(String packageName,int uid) throws Exception {
        android.content.pm.ApplicationInfo app=context.getPackageManager().getApplicationInfo(packageName,0);
        if(app.uid!=uid||packageName.equals(context.getPackageName())||uid%100000<10000||uid%100000>=90000)throw new IOException("Application identity changed");
        prepare();root("am force-stop --user "+(uid/100000)+" "+quote(packageName)+"; r=$?; echo IQOOSU_RESULT=$r",15);
    }

    // Only the bundled, network-isolated NoMount page can call this bridge.
    String nomountCommand(String command) throws Exception {
        if(command==null || command.length()>65536)throw new IOException("NoMount command too large");
        prepare();
        // NoMount's directories are randomized on first install; resolve them in
        // the shell and translate the WebUI's stable legacy paths to the live ones.
        String resolve="NM_DIR=\"$(cat "+BASE+"/state/nomount-module 2>/dev/null || echo /data/adb/modules/nomount)\"; "
            +"NM_DATA=\"$(cat "+BASE+"/state/nomount-data 2>/dev/null || echo /data/adb/nomount)\"; "
            +"export NM_DIR NM_DATA; ";
        String cmd=command.replace("/data/adb/modules/nomount","$NM_DIR").replace("/data/adb/nomount","$NM_DATA");
        return root(resolve+"[ -f \"$NM_DIR/.iqoosu-oss173-nm605\" ] || { echo ERROR=NoMount_is_not_installed; echo IQOOSU_RESULT=1; exit 1; }; "
            +BASE+"/runner foreground /dev/null "+BASE+"/busybox timeout -k 2 60 "+BASE+"/busybox flock -n "+BASE+"/compat.lock "+BASE+"/busybox sh -c "+quote("export PATH=$NM_DIR/tools:/system/bin:/system/xbin:/vendor/bin; "+cmd)
            +"; r=$?; echo NM_WEB_RC=$r; echo IQOOSU_RESULT=0",70);
    }

    String proxy(String mode,String host,int port) throws Exception {
        prepare();
        if(!Arrays.asList("off","usb","direct").contains(mode))throw new IllegalArgumentException("Invalid proxy mode");
        if(!mode.equals("off") && (!host.matches("[a-zA-Z0-9.-]{1,253}") || port<1 || port>65535))throw new IllegalArgumentException("Enter a hostname or IPv4 address and a port from 1 to 65535");
        root(BASE+"/runner foreground /dev/null /system/bin/sh "+BASE+"/proxy.sh "+(mode.equals("off")?"off":"on "+quote(mode)+" "+quote(host)+" "+port)+"; r=$?; echo IQOOSU_RESULT=$r",30);
        return execute("status");
    }

    org.json.JSONObject port(String module,String... args) throws Exception {
        prepare();
        List<String> allowed;
        switch(module) {
            case "keystore_viewer": allowed=Arrays.asList("scan","sign");break;
            case "iqoo_spcl": allowed=Arrays.asList("status","apps","configure","start","stop","main","extras","add","remove","feature");break;
            case "liquidglass": allowed=Arrays.asList("status","configure","start","stop");break;
            default: throw new IllegalArgumentException("Unknown component");
        }
        if(args.length==0 || !allowed.contains(args[0]))throw new IllegalArgumentException("Unknown component action");
        if(module.equals("iqoo_spcl")&&args[0].equals("start"))port(module,"configure");
        String cmd=". "+BASE+"/android-env.sh; ";
        // Keep the verified root domain. Android 17 denies zygote_exec in system_app;
        // switching to that domain prevented the read-only scanner from starting.
        if(module.equals("keystore_viewer"))cmd+="export CLASSPATH="+BASE+"/ports/keystore_viewer/keytool.jar; /system/bin/app_process /system/bin KeystoreTool";
        else if(module.equals("iqoo_spcl"))cmd+="/system/bin/sh "+BASE+"/ports/"+module+"/control.sh";
        else cmd+="runcon u:r:system_app:s0 /system/bin/sh "+BASE+"/ports/"+module+"/control.sh";
        for(String arg:args)cmd+=" "+quote(arg);
        String output=root(cmd+"; r=$?; echo IQOOSU_RESULT=$r",100);
        int first=output.indexOf('{'),last=output.lastIndexOf('}');
        org.json.JSONObject json=first>=0&&last>first?new org.json.JSONObject(output.substring(first,last+1)):new org.json.JSONObject();
        if(json.has("error") || (json.has("ok")&&!json.optBoolean("ok")))throw new IOException(json.optString("error","Component failed"));
        return json.has("data")?json.getJSONObject("data"):json;
    }

    org.json.JSONObject packageStudio(String action,String payload) throws Exception {
        if(action==null||!action.matches("list|detail|dump|status|restart-status|preview|stage|discard|revert|selftest|apply|recover"))throw new IllegalArgumentException("Unknown Package Studio action");
        if(payload==null||payload.length()>60000)throw new IllegalArgumentException("Package edit is too large");
        org.json.JSONObject request=new org.json.JSONObject(payload);
        String encoded=android.util.Base64.encodeToString(request.toString().getBytes(StandardCharsets.UTF_8),android.util.Base64.NO_WRAP);
        prepare();
        String command="/system/bin/sh "+BASE+"/package-studio.sh "+action+" "+quote(encoded);
        if(!action.equals("restart-status"))command=BASE+"/busybox flock -n "+BASE+"/package-studio.lock "+command;
        // Keep structured responses out of the bounded terminal output buffer.
        // Precreation preserves app ownership; only this app can read the result.
        File response=File.createTempFile("package-studio-",".json",context.getCacheDir());
        try {
            String outcome=root(command+" > "+quote(response.getAbsolutePath())+"; r=$?; echo STUDIO_EXIT=$r; echo IQOOSU_RESULT=0",60);
            if(response.length()>4*1024*1024)throw new IOException("Package result exceeds the 4 MiB limit");
            String output=new String(Files.readAllBytes(response.toPath()),StandardCharsets.UTF_8);
            int first=output.indexOf('{'),last=output.lastIndexOf('}');
            if(first<0||last<=first)throw new IOException("Package Studio is busy or returned no result. Refresh before retrying.");
            org.json.JSONObject result=new org.json.JSONObject(output.substring(first,last+1));
            if(!result.optBoolean("ok"))throw new IOException(result.optString("error","Package Studio failed"));
            if(!outcome.contains("STUDIO_EXIT=0\n"))throw new IOException("Package action failed. Refresh before retrying.");
            return result.getJSONObject("data");
        } finally { response.delete(); }
    }

    static Map<String,String> parse(String text) {
        Map<String,String> map=new HashMap<>();
        for(String line:text.split("\n")) {
            int i=line.indexOf('=');
            if(i>0 && line.substring(0,i).matches("[A-Z_][A-Z_0-9]*")) map.put(line.substring(0,i),line.substring(i+1).trim());
        }
        try {
            List<CaCertificate> certs=CaCertificate.fromOutput(text);
            StringBuilder descriptions=new StringBuilder(),bundle=new StringBuilder();
            java.security.KeyStore store=java.security.KeyStore.getInstance("AndroidCAStore");store.load(null);
            int trusted=0;
            Set<String> seen=new HashSet<>();
            for(CaCertificate cert:certs){
                if(!seen.add(cert.fingerprint))continue;
                bundle.append("CA_PEM=").append(java.util.Base64.getEncoder().encodeToString(cert.pem.getBytes(StandardCharsets.US_ASCII))).append('\n');
                if(descriptions.length()>0)descriptions.append("\n\n");
                descriptions.append(cert.description());
                String alias=store.getCertificateAlias(cert.cert);
                map.put("CA_TRUST_"+cert.fingerprint,alias!=null&&alias.startsWith("system:")?"System trusted":alias!=null?"User trusted":"Not trusted in this app");
                if(alias!=null && alias.startsWith("system:"))trusted++;
            }
            map.put("CA_CERTIFICATES",descriptions.toString());
            map.put("CA_BUNDLE",bundle.toString());
            map.put("CA_APP_TRUST",trusted+" / "+seen.size());
        }catch(Exception e){map.put("CA_CERTIFICATES","Certificate read error: "+e.getMessage());}
        return map;
    }

    String importCertificates(List<CaCertificate> certificates) throws Exception {
        prepare();
        for(CaCertificate cert:certificates){
            cert.cert.checkValidity();
            File pem=new File(context.getFilesDir(),"incoming-ca.pem");
            Files.write(pem.toPath(),cert.pem.getBytes(StandardCharsets.US_ASCII));
            root("mkdir -p "+BASE+"/ca && cp "+quote(pem.getAbsolutePath())+" "+BASE+"/ca/incoming.pem && echo "+cert.hash+" > "+BASE+"/ca/incoming-hash && "+BASE+"/runner foreground /dev/null /system/bin/sh "+BASE+"/ca.sh import; r=$?; echo IQOOSU_RESULT=$r",30);
        }
        return execute("status");
    }

    static String appSeccomp() {
        try (BufferedReader reader=new BufferedReader(new FileReader("/proc/self/status"))) {
            StringBuilder body=new StringBuilder();String line;
            while((line=reader.readLine())!=null)body.append(line).append('\n');
            return StatusCodec.seccompValue(body.toString());
        }
        catch(Exception ignored) {}
        return "Unknown";
    }

    String selinux(boolean enforcing) throws Exception {
        prepare();
        String expected=enforcing?"Enforcing":"Permissive";
        root("setenforce "+(enforcing?"1":"0")+" && [ \"$(getenforce)\" = "+expected+" ]; r=$?; echo IQOOSU_RESULT=$r",15);
        return execute("status");
    }

    String susfs(String action,String value) throws Exception {
        if(!Arrays.asList("status","details","log","avc","path-add","path-remove").contains(action))throw new IllegalArgumentException("Unknown SUSFS action");
        if(value==null||value.length()>1024||value.indexOf(0)>=0)throw new IllegalArgumentException("Invalid SUSFS value");
        prepare();return root("/system/bin/sh "+BASE+"/susfs.sh "+action+" "+quote(value)+"; r=$?; echo IQOOSU_RESULT=$r",20);
    }

    /** Runs one FinaSU action. "load-finasu" installs the userspace daemon, the
     *  bundled manager package and loads the matching KernelSU module;
     *  "load-kernel" only loads the kernel module. */
    String finasu(String action) throws Exception {
        if(!Arrays.asList("status","load-finasu","load-kernel").contains(action))throw new IllegalArgumentException("Unknown FinaSU action");
        prepare();
        int seconds=action.equals("status")?25:180;
        return root(BASE+"/runner foreground /dev/null /system/bin/sh "+BASE+"/finasu.sh "+action+"; r=$?; echo IQOOSU_RESULT=$r",seconds);
    }

    void selectWifiMode(int mode) throws Exception {
        if(mode<0||mode>2)throw new IllegalArgumentException("Unknown Wi-Fi mode");
        // The platform owns a single mode. Clear the old force before selecting.
        wifiMode(mode==1?"low-latency":"hi-perf",false);
        wifiMode(mode==2?"low-latency":"hi-perf",mode!=0);
        if(mode==0)wifiMode("low-latency",false);
    }

    void wifiMode(String mode, boolean enabled) throws Exception {
        if(!Arrays.asList("hi-perf", "low-latency").contains(mode))
            throw new IllegalArgumentException("Unknown Wi-Fi mode");
        prepare();
        try {
            root("[ \"$(id -u)\" = 0 ] && /system/bin/cmd wifi force-"+mode+
                "-mode "+(enabled?"enabled":"disabled")+"; r=$?; echo IQOOSU_RESULT=$r",20);
        } catch(Exception e) {
            throw new IOException("Wi-Fi "+(enabled?"enable":"disable")+" was not confirmed.\n"+e.getMessage(),e);
        }
    }

    String tune(String group,String value) throws Exception {
        if(!Arrays.asList("refresh","split","animations").contains(group))throw new IllegalArgumentException("Unknown setting");
        if(!value.matches("original|[0-9]{1,3}(\\.5)?"))throw new IllegalArgumentException("Invalid value");
        prepare();
        root("/system/bin/sh "+BASE+"/tuning.sh "+(value.equals("original")?"restore ":"set ")+quote(group)+" "+quote(value)+"; r=$?; echo IQOOSU_RESULT=$r",30);
        return execute("status");
    }

    private volatile String terminalPidFile;
    private volatile boolean terminalCancelled;
    private final Object ptyLock = new Object();
    private Process ptyProcess;
    private OutputStream ptyStdin;
    private final StringBuilder ptyBuffer = new StringBuilder();
    private boolean ptyAppRootPrepared;

    String terminal(String command) throws Exception {
        if(command.trim().isEmpty()||command.length()>32768)throw new IllegalArgumentException("Enter a command up to 32768 characters");
        String token="IQ_TERM_"+UUID.randomUUID().toString().replace("-","");
        String pidFile=BASE+"/"+token+".pid";
        terminalPidFile=pidFile;
        String job="umask 077; echo $$ > "+pidFile+"; [ ! -e "+pidFile+".cancel ] || exit 130; cd /data/local/tmp || exit 1; "+BASE+"/busybox timeout -k 2 120 /system/bin/sh -c "+quote(command)+"; code=$?; printf '\\n"+token+"=%s\\n' \"$code\"";
        try {
            prepare();
            if(terminalCancelled)return "Command stopped.";
            String output=root("[ \"$(id -u)\" = 0 ] || exit 1; "+BASE+"/busybox setsid /system/bin/sh -c "+quote(job)+"; echo IQOOSU_RESULT=0",130);
            if(terminalCancelled)return output.replace("IQOOSU_RESULT=0","")+"\nCommand stopped.";
            int marker=output.lastIndexOf("\n"+token+"=");
            if(marker<0)return output.replace("IQOOSU_RESULT=0","")+"\nStopped before exit status was received.";
            String exit=output.substring(marker+token.length()+2).split("\\s+")[0];
            String body=output.substring(0,marker);
            if(body.length()>24000)body=body.substring(0,12000)+"\n[Large output: showing beginning and end]\n"+body.substring(body.length()-12000);
            return body+"\n\nExit: "+exit+(exit.equals("124")?" (120-second timeout)":"");
        }finally {
            terminalPidFile=null;
            try{root("rm -f "+quote(pidFile)+" "+quote(pidFile+".cancel")+"; echo IQOOSU_RESULT=0",8);}catch(Exception ignored){}
            terminalCancelled=false;
        }
    }

    private void ensurePtySession(java.util.function.Consumer<String> onPwd) throws Exception {
        synchronized (ptyLock) {
            if (ptyProcess != null && ptyProcess.isAlive() && ptyStdin != null) return;
            closePtyLocked();
        }
        prepare();
        if (!ptyAppRootPrepared) {
            startAppRoot();
            ptyAppRootPrepared = true;
        }
        Process proc = new ProcessBuilder(SUX, "-c", BASE + "/app-su -mm --pty").redirectErrorStream(true).start();
        OutputStream stdin = proc.getOutputStream();
        synchronized (ptyLock) {
            ptyProcess = proc;
            ptyStdin = stdin;
            ptyBuffer.setLength(0);
        }
        Thread reader = new Thread(() -> {
            try (InputStream in = proc.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) != -1) {
                    String chunk = new String(buf, 0, n, StandardCharsets.UTF_8);
                    synchronized (ptyLock) {
                        ptyBuffer.append(chunk);
                        if (ptyBuffer.length() > 131072) ptyBuffer.delete(0, ptyBuffer.length() - 98304);
                        ptyLock.notifyAll();
                    }
                }
            } catch (IOException ignored) {
            } finally {
                synchronized (ptyLock) { ptyLock.notifyAll(); }
            }
        }, "pty-session-reader");
        reader.setDaemon(true);
        reader.start();

        String initToken = "IQ_PTY_INIT_" + UUID.randomUUID().toString().replace("-", "");
        String initCmd = "set +o emacs +o vi 2>/dev/null; PS1=''; PS2=''; stty -echo -onlcr 2>/dev/null; cd /data/local/tmp 2>/dev/null; printf '\\n__" + initToken + ":%s__\\n' \"$PWD\"\n";
        synchronized (ptyLock) {
            ptyStdin.write(initCmd.getBytes(StandardCharsets.UTF_8));
            ptyStdin.flush();
            long deadline = android.os.SystemClock.elapsedRealtime() + 8000;
            String needle = "__" + initToken + ":";
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                int idx = ptyBuffer.indexOf(needle);
                if (idx >= 0) {
                    int end = ptyBuffer.indexOf("__\n", idx);
                    if (end >= 0) {
                        String pwd = ptyBuffer.substring(idx + needle.length(), end).trim();
                        ptyBuffer.setLength(0);
                        if (onPwd != null && !pwd.isEmpty()) onPwd.accept(pwd);
                        return;
                    }
                }
                if (!proc.isAlive()) break;
                ptyLock.wait(150);
            }
            String err = ptyBuffer.toString().trim();
            closePtyLocked();
            throw new IOException(err.isEmpty() ? "Could not initialize persistent PTY shell" : err);
        }
    }

    String terminalPersistent(String command, java.util.function.Consumer<String> onPwd) throws Exception {
        if (command.trim().isEmpty() || command.length() > 32768)
            throw new IllegalArgumentException("Enter a command up to 32768 characters");
        terminalCancelled = false;
        try {
            ensurePtySession(onPwd);
        } catch (Exception initEx) {
            // Fall back to one-shot terminal if direct sux PTY cannot be opened
            return terminal(command);
        }
        File cmdFile = new File(context.getFilesDir(), "pty-active-cmd.sh");
        Files.write(cmdFile.toPath(), (command + "\n").getBytes(StandardCharsets.UTF_8));
        String token = "IQ_PTY_" + UUID.randomUUID().toString().replace("-", "");
        String needle = "__" + token + ":";
        String dispatch = "stty -echo -onlcr 2>/dev/null; . " + quote(cmdFile.getAbsolutePath())
            + "; __iq_rc=$?; stty -echo -onlcr 2>/dev/null; printf '\\n__" + token + ":%d:%s__\\n' \"$__iq_rc\" \"$PWD\"\n";
        try {
            synchronized (ptyLock) {
                ptyBuffer.setLength(0);
                if (ptyStdin == null || ptyProcess == null || !ptyProcess.isAlive())
                    throw new IOException("PTY session closed");
                ptyStdin.write(dispatch.getBytes(StandardCharsets.UTF_8));
                ptyStdin.flush();
                long deadline = android.os.SystemClock.elapsedRealtime() + 120000;
                while (android.os.SystemClock.elapsedRealtime() < deadline && !terminalCancelled) {
                    int idx = ptyBuffer.indexOf(needle);
                    if (idx >= 0) {
                        int end = ptyBuffer.indexOf("__\n", idx);
                        if (end < 0 && ptyBuffer.toString().endsWith("__")) end = ptyBuffer.length() - 2;
                        if (end >= 0) {
                            String meta = ptyBuffer.substring(idx + needle.length(), end);
                            String body = ptyBuffer.substring(0, idx);
                            if (body.endsWith("\n")) body = body.substring(0, body.length() - 1);
                            ptyBuffer.setLength(0);
                            int colon = meta.indexOf(':');
                            String exitCode = colon >= 0 ? meta.substring(0, colon) : meta;
                            String pwd = colon >= 0 ? meta.substring(colon + 1).trim() : "";
                            if (onPwd != null && !pwd.isEmpty()) onPwd.accept(pwd);
                            if (body.length() > 24000) {
                                body = body.substring(0, 12000) + "\n[Large output: showing beginning and end]\n" + body.substring(body.length() - 12000);
                            }
                            return body + "\n\nExit: " + exitCode;
                        }
                    }
                    if (ptyProcess == null || !ptyProcess.isAlive()) {
                        String body = ptyBuffer.toString();
                        closePtyLocked();
                        if (onPwd != null) onPwd.accept("/data/local/tmp");
                        return body + (body.isEmpty() ? "" : "\n\n") + "[PTY session closed \u00b7 next command starts a new session]\nExit: 0";
                    }
                    ptyLock.wait(100);
                }
                String partial = ptyBuffer.toString();
                int idx = partial.indexOf(needle);
                if (idx >= 0) partial = partial.substring(0, idx);
                closePtyLocked();
                if (onPwd != null) onPwd.accept("/data/local/tmp");
                if (terminalCancelled) return partial + "\nCommand stopped (PTY session reset).";
                return partial + "\n\nExit: 124 (120-second timeout \u00b7 PTY session reset)";
            }
        } finally {
            cmdFile.delete();
            terminalCancelled = false;
        }
    }

    void resetPtySession() {
        synchronized (ptyLock) {
            closePtyLocked();
            ptyLock.notifyAll();
        }
    }

    private void closePtyLocked() {
        if (ptyStdin != null) {
            try { ptyStdin.close(); } catch (IOException ignored) { }
            ptyStdin = null;
        }
        if (ptyProcess != null) {
            ptyProcess.destroyForcibly();
            ptyProcess = null;
        }
        ptyBuffer.setLength(0);
    }

    void cancelTerminal() throws Exception {
        terminalCancelled=true;
        synchronized (ptyLock) {
            if (ptyProcess != null && ptyProcess.isAlive() && ptyStdin != null) {
                try {
                    ptyStdin.write(new byte[]{3, '\n'});
                    ptyStdin.flush();
                } catch (IOException ignored) { }
                closePtyLocked();
                ptyLock.notifyAll();
            }
        }
        String path=terminalPidFile;
        if(path==null)return;
        root("umask 077; touch "+quote(path+".cancel")+"; p=$(cat "+quote(path)+" 2>/dev/null); case \"$p\" in ''|*[!0-9]*) ;; *) "+BASE+"/busybox kill -KILL -- -\"$p\" ;; esac; echo IQOOSU_RESULT=0",8);
    }
}
