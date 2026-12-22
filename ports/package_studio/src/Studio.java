package local.lab.packagestudio;

import android.system.Os;
import android.system.OsConstants;
import android.util.Base64;
import android.util.Xml;
import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlSerializer;
import java.io.*;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.*;

/** Root-only, local package settings inspector. All database writes require pre-zygote boot. */
public final class Studio {
  static final File STATE = new File("/data/adb/package_studio");
  static final File DB = new File("/data/system/packages.xml");
  static final int MAX_FILE = 16 * 1024 * 1024;
  static final Set<String> EDITABLE = new LinkedHashSet<>(Arrays.asList(
      "codePath", "nativeLibraryPath", "primaryCpuAbi", "secondaryCpuAbi",
      "version", "targetSdkVersion", "ft", "ut", "installer", "installInitiator",
      "installOriginator", "updateOwner", "packageSource", "appMetadataSource",
      "isOrphaned", "installerAttributionTag", "loadingProgress", "loadingCompletedTime"));
  static final Set<String> OPTIONAL = new HashSet<>(Arrays.asList(
      "installer", "installInitiator", "installOriginator", "updateOwner",
      "installerAttributionTag", "secondaryCpuAbi", "isOrphaned"));

  static final class Node {
    String name;
    TreeMap<String,String> attrs = new TreeMap<>();
    ArrayList<Object> content = new ArrayList<>();
    Node(String n) { name = n; }
  }
  static final class Output {
    int code; String text;
    Output(int c, String t) { code=c; text=t; }
  }
  static void require(boolean valid, String message) {
    if (!valid) throw new IllegalArgumentException(message);
  }
  static byte[] bytes(File f) throws Exception {
    require(f.isFile() && f.length() <= MAX_FILE, "Missing or oversized file: " + f.getName());
    return Files.readAllBytes(f.toPath());
  }
  static String hash(byte[] b) throws Exception {
    StringBuilder s = new StringBuilder();
    for (byte v: MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format(Locale.ROOT,"%02x",v & 255));
    return s.toString();
  }
  static Node parse(byte[] data) throws Exception {
    XmlPullParser p = (XmlPullParser) Xml.class.getMethod("resolvePullParser", InputStream.class)
        .invoke(null, new ByteArrayInputStream(data));
    ArrayDeque<Node> stack = new ArrayDeque<>();
    Node root = null;
    for (int event=p.getEventType(); event != XmlPullParser.END_DOCUMENT; event=p.next()) {
      if (event == XmlPullParser.START_TAG) {
        require(stack.size()<64, "XML nesting is too deep");
        require(p.getNamespace()==null || p.getNamespace().isEmpty(), "Unexpected XML namespace");
        Node n = new Node(p.getName());
        for (int i=0; i<p.getAttributeCount(); i++) n.attrs.put(p.getAttributeName(i),p.getAttributeValue(i));
        if (stack.isEmpty()) { require(root==null,"Multiple XML roots"); root=n; }
        else stack.peek().content.add(n);
        stack.push(n);
      } else if (event == XmlPullParser.END_TAG) {
        require(!stack.isEmpty() && stack.peek().name.equals(p.getName()),"Unbalanced XML"); stack.pop();
      } else if (event == XmlPullParser.TEXT && !p.getText().trim().isEmpty()) {
        require(!stack.isEmpty(),"Text outside XML root"); stack.peek().content.add(p.getText());
      } else if (event == XmlPullParser.DOCDECL || event == XmlPullParser.ENTITY_REF) {
        throw new IllegalArgumentException("XML entities and DTDs are not supported");
      }
    }
    require(root!=null && stack.isEmpty(),"Incomplete XML");
    return root;
  }
  static void emit(Node n, XmlSerializer s) throws Exception {
    s.startTag(null,n.name);
    for (Map.Entry<String,String> a:n.attrs.entrySet()) s.attribute(null,a.getKey(),a.getValue());
    for (Object c:n.content) { if(c instanceof Node) emit((Node)c,s); else s.text((String)c); }
    s.endTag(null,n.name);
  }
  static byte[] encode(Node n, boolean binary) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    XmlSerializer s = binary ? (XmlSerializer)Xml.class.getMethod("newBinarySerializer").invoke(null) : Xml.newSerializer();
    s.setOutput(out,"UTF-8"); s.startDocument("UTF-8",true); emit(n,s); s.endDocument(); s.flush();
    return out.toByteArray();
  }
  static String xml(Node n) throws Exception { return new String(encode(n,false),StandardCharsets.UTF_8); }
  static Node readDB() throws Exception {
    Node n=parse(bytes(DB)); require(n.name.equals("packages"),"Not a package settings document"); return n;
  }
  static List<Node> packages(Node root) {
    ArrayList<Node> out = new ArrayList<>();
    for(Object n:root.content) if(n instanceof Node && ((Node)n).name.equals("package")) out.add((Node)n);
    return out;
  }
  static Node find(Node root,String name) {
    require(name.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*"),"Invalid package name");
    Node found=null;
    for(Node n:packages(root)) if(name.equals(n.attrs.get("name"))) { require(found==null,"Duplicate package record"); found=n; }
    require(found!=null,"Package is no longer present: "+name); return found;
  }
  static Output command(String... args) throws Exception {
    Process p=new ProcessBuilder(args).redirectErrorStream(true).start();
    ByteArrayOutputStream out=new ByteArrayOutputStream();
    byte[] buf=new byte[8192]; int n;
    try(InputStream in=p.getInputStream()) {
      while((n=in.read(buf))!=-1) { require(out.size()+n<MAX_FILE,"Command output too large"); out.write(buf,0,n); }
    }
    return new Output(p.waitFor(),out.toString("UTF-8").trim());
  }
  static JSONObject readJSON(File f) throws Exception { return new JSONObject(new String(bytes(f),StandardCharsets.UTF_8)); }
  static void atomic(File f,byte[] data,int mode) throws Exception {
    File temp=new File(f.getParentFile(),f.getName()+".studio-tmp");
    require(!Files.isSymbolicLink(f.toPath()) && !Files.isSymbolicLink(temp.toPath()),"Refusing symlink destination");
    try(FileOutputStream out=new FileOutputStream(temp)) {
      Os.chmod(temp.toString(),mode); out.write(data); out.getFD().sync();
    }
    Os.rename(temp.toString(),f.toString());
    FileDescriptor fd=Os.open(f.getParent(),OsConstants.O_RDONLY,0);
    try { Os.fsync(fd); } finally { Os.close(fd); }
  }
  static void save(File f,JSONObject j) throws Exception { atomic(f,j.toString(2).getBytes(StandardCharsets.UTF_8),0600); }
  static String token(Node n) throws Exception { return hash(encode(n,false)); }
  static List<Node> children(Node n,String name) {
    ArrayList<Node> result=new ArrayList<>();
    for(Object c:n.content) if(c instanceof Node && ((Node)c).name.equals(name))result.add((Node)c);
    return result;
  }
  static void collectCerts(Node n,List<Node> out) {
    if(n.name.equals("cert") && n.attrs.containsKey("index"))out.add(n);
    for(Object c:n.content)if(c instanceof Node)collectCerts((Node)c,out);
  }
  static List<Node> certNodes(Node root) { List<Node> out=new ArrayList<>(); collectCerts(root,out); return out; }
  static Map<String,Node> signingEntries(Node pkg) {
    LinkedHashMap<String,Node> result=new LinkedHashMap<>();
    List<Node> sigs=children(pkg,"sigs"); require(sigs.size()<=1,"Multiple signing records are unsupported");
    if(sigs.isEmpty())return result;
    int i=0; for(Node c:children(sigs.get(0),"cert"))result.put("$signing.current."+(i++),c);
    List<Node> past=children(sigs.get(0),"pastSigs"); require(past.size()<=1,"Multiple signing histories are unsupported");
    if(!past.isEmpty()) { i=0; for(Node c:children(past.get(0),"cert"))result.put("$signing.past."+(i++),c); }
    return result;
  }
  static String hex(byte[] bytes) {
    char[] digits="0123456789abcdef".toCharArray(),out=new char[bytes.length*2];
    for(int i=0;i<bytes.length;i++){out[i*2]=digits[(bytes[i]&255)>>>4];out[i*2+1]=digits[bytes[i]&15];}
    return new String(out);
  }
  static byte[] unhex(String value) {
    require(value.length()>0 && value.length()<=65536 && value.length()%2==0 && value.matches("[0-9a-fA-F]+"),"Expected DER certificate as hexadecimal text (maximum 32 KiB)");
    byte[] out=new byte[value.length()/2];for(int i=0;i<out.length;i++)out[i]=(byte)Integer.parseInt(value.substring(i*2,i*2+2),16);return out;
  }
  static String certificateDer(String value) throws Exception {
    require(value.length()<=100000,"Certificate input is too large");
    String v=value.trim(); byte[] raw;
    if(v.startsWith("-----BEGIN CERTIFICATE-----")) {
      require(v.endsWith("-----END CERTIFICATE-----"),"Incomplete PEM certificate");
      String body=v.substring(27,v.length()-25).replaceAll("\\s","");
      require(body.matches("[A-Za-z0-9+/]+={0,2}"),"Paste exactly one PEM certificate");
      raw=Base64.decode(body,Base64.DEFAULT);
    } else raw=unhex(v.replaceAll("[\\s:]",""));
    require(raw.length>0 && raw.length<=32768,"Certificate must be at most 32 KiB");
    ByteArrayInputStream in=new ByteArrayInputStream(raw);
    X509Certificate cert=(X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(in);
    require(in.available()==0 && Arrays.equals(raw,cert.getEncoded()),"Expected exactly one DER-encoded X.509 certificate");
    return hex(raw);
  }
  static IdentityHashMap<Node,String> resolvedCerts(Node root) {
    Map<String,String> table=new HashMap<>(); List<Node> all=certNodes(root);
    for(Node c:all)if(c.attrs.containsKey("key")) {
      String key=hex(unhex(c.attrs.get("key"))),index=c.attrs.get("index");
      require(!table.containsKey(index) || table.get(index).equals(key),"Conflicting certificate index: "+index);table.put(index,key);
    }
    IdentityHashMap<Node,String> result=new IdentityHashMap<>();
    for(Node c:all){String value=table.get(c.attrs.get("index"));require(value!=null,"Unresolved certificate index: "+c.attrs.get("index"));result.put(c,value);}
    return result;
  }
  static void writeCerts(Node root,IdentityHashMap<Node,String> original,IdentityHashMap<Node,String> desired) {
    List<Node> all=certNodes(root); int next=0;
    for(Node c:all){int index=Integer.parseInt(c.attrs.get("index"));require(index>=0 && index<1000000,"Unsupported certificate index");next=Math.max(next,index+1);}
    Map<String,String> replacements=new HashMap<>(),defined=new HashMap<>();
    for(Node c:all) {
      String key=desired.get(c),index=c.attrs.get("index");
      if(!Objects.equals(key,original.get(c))) {
        if(!replacements.containsKey(key))replacements.put(key,Integer.toString(next++));
        index=replacements.get(key);c.attrs.put("index",index);
      }
      // Definitions must precede references. If an edited record owned an old
      // definition, the first remaining reference receives that same public cert.
      if(!defined.containsKey(index)){c.attrs.put("key",key);defined.put(index,key);}
      else {require(defined.get(index).equals(key),"Certificate index collision");c.attrs.remove("key");}
    }
    IdentityHashMap<Node,String> check=resolvedCerts(root);
    for(Node c:all)require(Objects.equals(desired.get(c),check.get(c)),"Certificate reference validation failed");
  }
  static String fieldValue(Node root,Node pkg,String key) {
    if(!key.startsWith("$signing."))return pkg.attrs.get(key);
    Node cert=signingEntries(pkg).get(key);require(cert!=null,"Unknown signing entry: "+key);return resolvedCerts(root).get(cert);
  }
  static String packageToken(Node root,Node pkg) throws Exception {
    StringBuilder input=new StringBuilder(token(pkg));IdentityHashMap<Node,String> resolved=resolvedCerts(root);
    for(Map.Entry<String,Node> e:signingEntries(pkg).entrySet())input.append('|').append(e.getKey()).append('=').append(resolved.get(e.getValue()));
    return hash(input.toString().getBytes(StandardCharsets.UTF_8));
  }
  static JSONObject certificateInfo(String der) throws Exception {
    X509Certificate cert=(X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(unhex(der)));
    return new JSONObject().put("sha256",hash(unhex(der))).put("subject",cert.getSubjectX500Principal().getName())
      .put("issuer",cert.getIssuerX500Principal().getName()).put("publicKeyAlgorithm",cert.getPublicKey().getAlgorithm())
      .put("bytes",der.length()/2);
  }
  static JSONObject list() throws Exception {
    Node r=readDB(); JSONArray array=new JSONArray();
    List<Node> list=packages(r); list.sort(Comparator.comparing(n->n.attrs.get("name")));
    for(Node n:list) {
      String path=n.attrs.getOrDefault("codePath","");
      array.put(new JSONObject().put("name",n.attrs.get("name")).put("codePath",path)
        .put("version",n.attrs.getOrDefault("version","")).put("system",!path.startsWith("/data/app/")));
    }
    return new JSONObject().put("packages",array).put("count",array.length()).put("database",DB.toString()).put("format","Android binary/text XML");
  }
  static JSONObject detail(String pkg) throws Exception {
    Node root=readDB(),n=find(root,pkg);
    JSONArray fields=new JSONArray();
    Set<String> keys=new TreeSet<>(n.attrs.keySet()); keys.addAll(EDITABLE);
    for(String k:keys) fields.put(new JSONObject().put("key",k)
      .put("value",n.attrs.containsKey(k)?n.attrs.get(k):JSONObject.NULL)
      .put("present",n.attrs.containsKey(k)).put("editable",EDITABLE.contains(k))
      .put("removable",OPTIONAL.contains(k)));
    IdentityHashMap<Node,String> certs=resolvedCerts(root);
    for(Map.Entry<String,Node> e:signingEntries(n).entrySet()) {
      String der=certs.get(e.getValue());boolean current=e.getKey().startsWith("$signing.current.");
      fields.put(new JSONObject().put("key",e.getKey()).put("kind","certificate")
        .put("label",(current?"Current signer ":"Past signer ")+(Integer.parseInt(e.getKey().substring(e.getKey().lastIndexOf('.')+1))+1))
        .put("value",der).put("present",true).put("editable",true).put("removable",false)
        .put("index",e.getValue().attrs.get("index")).put("flags",e.getValue().attrs.getOrDefault("flags",""))
        .put("certificate",certificateInfo(der)));
    }
    List<Node> sigs=children(n,"sigs");
    return new JSONObject().put("name",pkg).put("token",packageToken(root,n)).put("fields",fields)
      .put("signatureScheme",sigs.isEmpty()?"":sigs.get(0).attrs.getOrDefault("schemeVersion",""))
      .put("xml",xml(n)).put("paths",command("cmd","package","path",pkg).text);
  }
  static String processStartTicks(int pid) throws Exception {
    String stat=new String(Files.readAllBytes(new File("/proc/"+pid+"/stat").toPath()),StandardCharsets.UTF_8);
    return stat.substring(stat.lastIndexOf(')')+2).split(" ")[19];
  }
  static JSONObject restartStatus() throws Exception {
    File file=new File(STATE,"restart.json");
    if(!file.exists())return new JSONObject().put("phase","idle").put("active",false);
    require(file.length()<65536,"Invalid restart status");
    JSONObject s=readJSON(file);
    boolean active=Arrays.asList("launching","waiting","checking","stopping","applying","starting","verifying","recovering","restoring-root").contains(s.optString("phase"));
    if(active) {
      String boot=new String(Files.readAllBytes(new File("/proc/sys/kernel/random/boot_id").toPath()),StandardCharsets.UTF_8).trim();
      long uptime=(long)Double.parseDouble(new String(Files.readAllBytes(new File("/proc/uptime").toPath()),StandardCharsets.UTF_8).split(" ")[0]);
      boolean alive=false;
      int pid=s.optInt("pid");
      if(boot.equals(s.optString("bootId"))) {
        if(pid==0)alive=uptime>=s.optLong("uptime") && uptime-s.optLong("uptime")<15;
        else try { alive=processStartTicks(pid).equals(s.optString("startTicks")); } catch(IOException ignored) {}
      }
      if(!alive) {
        active=false;
        s.put("phase","interrupted").put("message","The restart worker stopped before completing. Check history and backup recovery before retrying.");
      }
    }
    return s.put("active",active);
  }
  static JSONObject status() throws Exception {
    JSONObject r=new JSONObject(); File pending=new File(STATE,"pending.json");
    r.put("pending",pending.exists()?readJSON(pending):JSONObject.NULL);
    File last=new File(STATE,"last.json"); r.put("last",last.exists()?readJSON(last):JSONObject.NULL);
    JSONArray history=new JSONArray();
    File[] dirs=new File(STATE,"history").listFiles();
    if(dirs!=null) {
      Arrays.sort(dirs,Comparator.comparing(File::getName).reversed());
      for(File dir:dirs) { File tx=new File(dir,"transaction.json"); if(tx.isFile() && history.length()<20) history.put(readJSON(tx)); }
    }
    File unconfirmed=new File(STATE,"unconfirmed.json");
    r.put("unconfirmed",unconfirmed.exists()?readJSON(unconfirmed):JSONObject.NULL);
    return r.put("history",history);
  }
  static Map<String,String> apkDigests(String path) throws Exception {
    File dir=new File(path); require(dir.isDirectory(),"Code path must be an existing APK directory");
    require(dir.getCanonicalPath().startsWith("/data/app/") || dir.getCanonicalPath().startsWith("/system/") || dir.getCanonicalPath().startsWith("/product/") || dir.getCanonicalPath().startsWith("/system_ext/") || dir.getCanonicalPath().startsWith("/vendor/"),"Unsupported code path location");
    TreeMap<String,String> result=new TreeMap<>(); File[] files=dir.listFiles();
    require(files!=null,"Cannot read APK directory");
    for(File f:files) if(f.getName().endsWith(".apk")) {
      require(f.isFile() && !Files.isSymbolicLink(f.toPath()),"APK must be a regular file");
      MessageDigest md=MessageDigest.getInstance("SHA-256");
      try(InputStream in=new FileInputStream(f)) { byte[] b=new byte[65536]; int c; while((c=in.read(b))!=-1)md.update(b,0,c); }
      result.put(f.getName(),Base64.encodeToString(md.digest(),Base64.NO_WRAP));
    }
    require(!result.isEmpty(),"No APK files found in code path"); return result;
  }
  static void validate(Node before,Node after,JSONObject changes) throws Exception {
    Iterator<String> keys=changes.keys();
    while(keys.hasNext()) {
      String k=keys.next(); require(EDITABLE.contains(k),"Android-owned field is read-only: "+k);
      if(changes.isNull(k)) { require(OPTIONAL.contains(k),"This field cannot be removed: "+k); continue; }
      Object raw=changes.get(k); require(raw instanceof String,"Values must be strings or null");
      String v=(String)raw;
      require(v.length()<=4096 && !v.matches("(?s).*[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f].*"),"Invalid field text: "+k);
      if(Arrays.asList("version","targetSdkVersion","loadingCompletedTime","packageSource","appMetadataSource").contains(k)) {
        require(v.matches("[0-9]+"),k+" must be a nonnegative decimal number");
        long value=Long.parseLong(v);
        if(k.equals("targetSdkVersion")) require(value>=1 && value<=10000,"Invalid target SDK");
        if(k.equals("packageSource")) require(value<=4,"packageSource must be 0 through 4");
      } else if(k.equals("ft") || k.equals("ut")) {
        require(v.matches("[0-9a-fA-F]{1,16}"),k+" must be a hexadecimal timestamp"); Long.parseUnsignedLong(v,16);
      } else if(k.equals("isOrphaned")) require(v.equals("true") || v.equals("false"),"Expected true or false");
      else if(k.equals("loadingProgress")) { double d=Double.parseDouble(v); require(Double.isFinite(d) && d>=0 && d<=1,"loadingProgress must be 0 to 1"); }
      else if(k.endsWith("CpuAbi")) require(Arrays.asList("arm64-v8a","armeabi-v7a","armeabi","x86","x86_64").contains(v),"Unknown ABI name");
      else if(Arrays.asList("installer","installInitiator","installOriginator","updateOwner").contains(k)) require(v.isEmpty() || v.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*"),"Invalid package name in "+k);
    }
    if(changes.has("codePath")) require(apkDigests(before.attrs.get("codePath")).equals(apkDigests(after.attrs.get("codePath"))),"New code path must contain identical base and split APK files");
    if(changes.has("nativeLibraryPath")) {
      File p=new File(after.attrs.get("nativeLibraryPath"));
      require(p.isDirectory(),"Native library path must already exist");
      String base=new File(after.attrs.get("codePath")).getCanonicalPath()+"/";
      require(p.getCanonicalPath().startsWith(base),"Native libraries must be inside this package's code directory");
    }
  }
  static JSONObject plan(Node root,JSONObject req) throws Exception {
    String pkg=req.getString("package"); Node n=find(root,pkg);
    String beforeToken=packageToken(root,n);
    JSONObject changes=new JSONObject(req.getJSONObject("changes").toString());
    Map<String,Node> entries=signingEntries(n);boolean signing=false;
    for(String k:entries.keySet())if(changes.has(k))signing=true;
    // Accept an already queued v1 metadata transaction, but require resolved
    // certificate snapshots for signing edits (references may live elsewhere).
    require(beforeToken.equals(req.getString("token")) || (!signing && token(n).equals(req.getString("token"))),"Package changed since it was opened. Refresh before saving.");
    require(changes.length()>0 && changes.length()<=EDITABLE.size()+entries.size(),"No edits or too many edits");
    Node before=parse(encode(n,false)); JSONObject previous=new JSONObject(),attrs=new JSONObject();
    IdentityHashMap<Node,String> original=resolvedCerts(root),desired=new IdentityHashMap<>(original);
    Iterator<String> keys=changes.keys();
    boolean changed=false;
    while(keys.hasNext()) {
      String k=keys.next();
      require(EDITABLE.contains(k) || entries.containsKey(k),"Android-owned field is read-only: "+k);
      require(changes.isNull(k) || changes.get(k) instanceof String,"Values must be strings or null");
      String old=entries.containsKey(k)?original.get(entries.get(k)):n.attrs.get(k);
      previous.put(k,old==null?JSONObject.NULL:old);
      if(entries.containsKey(k)) {
        require(!changes.isNull(k),"Signing certificates cannot be removed");
        String der=certificateDer(changes.getString(k));changes.put(k,der);desired.put(entries.get(k),der);
        if(!Objects.equals(old,der))changed=true;
      } else {
        attrs.put(k,changes.get(k));
        String value=changes.isNull(k)?null:changes.getString(k);if(!Objects.equals(old,value))changed=true;
        if(value==null)n.attrs.remove(k);else n.attrs.put(k,value);
      }
    }
    validate(before,n,attrs);require(changed,"No changed values");
    if(signing) {
      for(String group:new String[]{"$signing.current.","$signing.past."}) {
        Set<String> unique=new HashSet<>();
        for(Map.Entry<String,Node> e:entries.entrySet())if(e.getKey().startsWith(group))require(unique.add(desired.get(e.getValue())),"Duplicate certificate in "+group);
      }
      writeCerts(root,original,desired);
    }
    byte[] encoded=encode(root,true);
    require(Arrays.equals(encode(root,false),encode(parse(encoded),false)),"Binary XML round-trip validation failed");
    return new JSONObject().put("id",System.currentTimeMillis()+"-"+UUID.randomUUID().toString().substring(0,8))
      .put("package",pkg).put("token",beforeToken).put("changes",changes).put("previous",previous)
      .put("created",System.currentTimeMillis()).put("status","queued");
  }
  static JSONObject stage(JSONObject req) throws Exception {
    require(!new File(STATE,"pending.json").exists(),"A transaction is already queued. Discard it before creating another.");
    require(!new File(STATE,"unconfirmed.json").exists(),"Previous boot transaction has not been confirmed");
    JSONObject tx=plan(readDB(),req); save(new File(STATE,"pending.json"),tx); return tx;
  }
  static void bootGuard() throws Exception {
    require(!command("getprop","sys.boot_completed").text.equals("1"),"Database writes only run during early boot");
    require(command("pidof","system_server").code!=0,"Package Manager is running; refusing database write");
    require(command("pidof","zygote64","zygote32").code!=0,"A Zygote process is running; refusing database write");
    for(String service:new String[]{"zygote","zygote_secondary"}) {
      String z=command("getprop","init.svc."+service).text;
      require(!z.equals("running") && !z.equals("restarting"),"Zygote is running; refusing database write");
    }
    for(String f:new String[]{"packages-backup.xml","packages.xml.backup"}) require(!new File(DB.getParentFile(),f).exists(),"Android recovery file exists; refusing to interfere: "+f);
  }
  static JSONObject runtimeCheck(JSONObject request) throws Exception {
    require(command("getprop","sys.boot_completed").text.equals("1"),"Wait for Android to finish starting");
    require(!new File(STATE,"unconfirmed.json").exists(),"Recover the unconfirmed transaction first");
    JSONObject tx=readJSON(new File(STATE,"pending.json"));
    require(tx.getString("id").equals(request.getString("id")),"Queued transaction changed. Refresh before applying.");
    plan(readDB(),tx);
    return new JSONObject().put("id",tx.getString("id")).put("status","ready");
  }
  static JSONObject recoveryCheck(JSONObject request) throws Exception {
    JSONObject tx=readJSON(new File(STATE,"unconfirmed.json"));
    require(tx.getString("id").equals(request.getString("id")),"Recovery transaction changed. Refresh first.");
    File backup=new File(new File(new File(STATE,"history"),tx.getString("id")),"packages.xml.before");
    require(hash(bytes(backup)).equals(tx.getString("backupHash")),"Backup checksum failed; no write performed");
    return new JSONObject().put("id",tx.getString("id")).put("status","recovery-ready");
  }
  static JSONObject rollbackOffline() throws Exception {
    bootGuard();
    File marker=new File(STATE,"unconfirmed.json");
    if(!marker.exists())return new JSONObject().put("status","nothing-to-restore");
    JSONObject tx=readJSON(marker);
    File backup=new File(new File(new File(STATE,"history"),tx.getString("id")),"packages.xml.before");
    byte[] data=bytes(backup);require(hash(data).equals(tx.getString("backupHash")),"Backup checksum failed; no write performed");
    replaceDB(data);tx.put("status","rolled-back-after-restart-failure");record(tx);
    Files.delete(marker.toPath());
    File pending=new File(STATE,"pending.json");
    if(pending.exists()&&readJSON(pending).optString("id").equals(tx.getString("id")))Files.delete(pending.toPath());
    return tx;
  }
  static void replaceDB(byte[] data) throws Exception {
    require(parse(data).name.equals("packages"),"Invalid package database replacement");
    // Match existing ownership and context before either atomic rename.
    for(String name:new String[]{"packages.xml.reservecopy","packages.xml"}) {
      File dst=new File(DB.getParentFile(),name), temp=new File(DB.getParentFile(),name+".studio-replacement");
      require(!Files.isSymbolicLink(temp.toPath()) && !Files.isSymbolicLink(dst.toPath()),"Symlink database path rejected");
      try(FileOutputStream out=new FileOutputStream(temp)) { Os.chmod(temp.toString(),0660); Os.chown(temp.toString(),1000,1000); out.write(data); out.getFD().sync(); }
      Output c=command("chcon","u:object_r:system_data_file:s0",temp.toString()); require(c.code==0,"Cannot set package database SELinux context");
      Os.rename(temp.toString(),dst.toString());
    }
    FileDescriptor fd=Os.open(DB.getParent(),OsConstants.O_RDONLY,0);
    try { Os.fsync(fd); } finally { Os.close(fd); }
  }
  static void record(JSONObject tx) throws Exception {
    File dir=new File(new File(STATE,"history"),tx.getString("id")); dir.mkdirs(); Os.chmod(dir.toString(),0700);
    save(new File(dir,"transaction.json"),tx); save(new File(STATE,"last.json"),tx);
  }
  static JSONObject boot() throws Exception {
    bootGuard(); File unconfirmed=new File(STATE,"unconfirmed.json"), pending=new File(STATE,"pending.json");
    if(unconfirmed.exists()) {
      JSONObject tx=readJSON(unconfirmed);
      require(!tx.optString("bootId").equals(command("cat","/proc/sys/kernel/random/boot_id").text),"Already applied in this boot");
      File backup=new File(new File(new File(STATE,"history"),tx.getString("id")),"packages.xml.before");
      byte[] data=bytes(backup); require(hash(data).equals(tx.getString("backupHash")),"Backup checksum failed");
      replaceDB(data); tx.put("status","rolled-back-after-unconfirmed-boot"); record(tx); Files.delete(unconfirmed.toPath());
      if(pending.exists() && tx.getString("id").equals(readJSON(pending).optString("id")))Files.delete(pending.toPath());
      return tx;
    }
    if(!pending.exists()) return new JSONObject().put("status","nothing-queued");
    JSONObject tx=readJSON(pending);
    try {
      byte[] before=bytes(DB); Node root=parse(before);
      plan(root,tx); byte[] next=encode(root,true);
      File dir=new File(new File(STATE,"history"),tx.getString("id")); dir.mkdirs(); Os.chmod(dir.toString(),0700);
      atomic(new File(dir,"packages.xml.before"),before,0600);
      File reserve=new File(DB.getParentFile(),"packages.xml.reservecopy");
      if(reserve.exists())atomic(new File(dir,"packages.xml.reservecopy.before"),bytes(reserve),0600);
      tx.put("backupHash",hash(before)).put("bootId",command("cat","/proc/sys/kernel/random/boot_id").text)
        .put("status","applied-awaiting-boot");
      save(unconfirmed,tx); record(tx);
      try { replaceDB(next); } catch(Exception e) { replaceDB(before); Files.deleteIfExists(unconfirmed.toPath()); throw e; }
      Files.delete(pending.toPath()); return tx;
    } catch(Exception e) {
      tx.put("status","rejected").put("error",e.toString()); record(tx); Files.deleteIfExists(pending.toPath()); throw e;
    }
  }
  static JSONObject confirm() throws Exception {
    require(command("getprop","sys.boot_completed").text.equals("1"),"Boot is not complete");
    File f=new File(STATE,"unconfirmed.json"); if(!f.exists())return new JSONObject().put("status","nothing-to-confirm");
    JSONObject tx=readJSON(f); JSONObject observed=new JSONObject();
    boolean matches=true; Node root=readDB(),n=find(root,tx.getString("package")); JSONObject changes=tx.getJSONObject("changes");
    Iterator<String> keys=changes.keys();
    while(keys.hasNext()) { String k=keys.next(); String value=fieldValue(root,n,k); observed.put(k,value==null?JSONObject.NULL:value); if(!Objects.equals(value,changes.isNull(k)?null:changes.getString(k)))matches=false; }
    tx.put("status",matches?"applied":"booted-android-rewrote-values").put("observed",observed);
    record(tx); Files.delete(f.toPath()); return tx;
  }
  static JSONObject revert(String id) throws Exception {
    require(id.matches("[0-9]+-[a-f0-9]{8}"),"Invalid transaction ID");
    JSONObject tx=readJSON(new File(new File(new File(STATE,"history"),id),"transaction.json"));
    require(tx.optString("status").equals("applied") || tx.optString("status").equals("booted-android-rewrote-values"),"Only a completed transaction can be reverted");
    Node root=readDB(),n=find(root,tx.getString("package")); JSONObject prev=tx.getJSONObject("previous"), applied=tx.getJSONObject("changes"), reverse=new JSONObject();
    Iterator<String> keys=prev.keys();
    while(keys.hasNext()) {
      String k=keys.next(), current=fieldValue(root,n,k), original=prev.isNull(k)?null:prev.getString(k);
      if(Objects.equals(current,original))continue;
      require(Objects.equals(current,applied.isNull(k)?null:applied.getString(k)),"Field changed again since this transaction: "+k);
      reverse.put(k,original==null?JSONObject.NULL:original);
    }
    return stage(new JSONObject().put("package",tx.getString("package")).put("token",packageToken(root,n)).put("changes",reverse));
  }
  static JSONObject selftest() throws Exception {
    byte[] original=bytes(DB); Node root=parse(original); byte[] encoded=encode(root,true);
    require(Arrays.equals(encode(root,false),encode(parse(encoded),false)),"Round-trip mismatch");
    Node n=packages(root).get(0); String name=n.attrs.get("name");
    String key="ut", old=n.attrs.get(key); require(old!=null,"Fixture has no update time");
    String next=Long.toUnsignedString(Long.parseUnsignedLong(old,16)^1L,16);
    JSONObject req=new JSONObject().put("package",name).put("token",token(n)).put("changes",new JSONObject().put(key,next));
    plan(root,req); Node after=parse(encode(root,true)); require(find(after,name).attrs.get(key).equals(next),"Patch did not survive ABX encoding");
    find(after,name).attrs.put(key,old); require(Arrays.equals(encode(parse(original),false),encode(after,false)),"Unrelated package data changed");
    for(String protectedKey:new String[]{"name","userId","sharedUserId","publicFlags"}) {
      Node copy=parse(original); Node p=find(copy,name); boolean rejected=false;
      try { plan(copy,new JSONObject().put("package",name).put("token",token(p)).put("changes",new JSONObject().put(protectedKey,"999"))); } catch(Exception e) { rejected=true; }
      require(rejected,"Protected field was accepted: "+protectedKey);
    }
    signingSelftest(root);
    require(hash(original).equals(hash(bytes(DB))),"Live database changed during test");
    return new JSONObject().put("status","passed").put("packageCount",packages(root).size()).put("roundTrip",true)
      .put("unrelatedRecordsPreserved",true).put("protectedFieldsRejected",true).put("databaseUnchanged",true)
      .put("signingReferencesPreserved",true).put("signingUndo",true).put("invalidCertificatesRejected",true)
      .put("staleCertificateReferencesRejected",true).put("pemAccepted",true);
  }
  static JSONObject signingRequest(Node root,String pkg,JSONObject changes) throws Exception {
    return new JSONObject().put("package",pkg).put("token",packageToken(root,find(root,pkg))).put("changes",changes);
  }
  static void signingSelftest(Node live) throws Exception {
    LinkedHashSet<String> unique=new LinkedHashSet<>(resolvedCerts(live).values());require(unique.size()>=2,"Signing test needs two certificates");
    Iterator<String> it=unique.iterator();String a=it.next(),b=it.next(),key="$signing.current.0";
    certificateDer(a);certificateDer(b);
    String fixture="<packages><package name=\"test.alpha\" userId=\"10001\"><sigs count=\"1\" schemeVersion=\"3\"><cert index=\"0\" key=\""+a+"\"/><pastSigs count=\"1\"><cert index=\"0\" flags=\"17\"/></pastSigs></sigs><proper-signing-keyset identifier=\"4\"/></package>"
      +"<package name=\"test.beta\" userId=\"10002\"><sigs count=\"1\" schemeVersion=\"2\"><cert index=\"0\"/></sigs></package>"
      +"<package name=\"test.gamma\" userId=\"10003\"><sigs count=\"1\"><cert index=\"1\" key=\""+b+"\"/></sigs></package>"
      +"<shared-user name=\"test.shared\" userId=\"10004\"><sigs count=\"1\"><cert index=\"0\"/></sigs></shared-user></packages>";
    byte[] input=fixture.getBytes(StandardCharsets.UTF_8);
    for(String pkg:new String[]{"test.alpha","test.beta"}) {
      Node root=parse(input);String pem="-----BEGIN CERTIFICATE-----\n"+Base64.encodeToString(unhex(b),Base64.NO_WRAP)+"\n-----END CERTIFICATE-----";
      IdentityHashMap<Node,String> before=resolvedCerts(root);Node target=signingEntries(find(root,pkg)).get(key);
      JSONObject tx=plan(root,signingRequest(root,pkg,new JSONObject().put(key,pem)));
      IdentityHashMap<Node,String> after=resolvedCerts(root);
      for(Node c:before.keySet())require(after.get(c).equals(c==target?b:before.get(c)),"Another signing record changed");
      require(fieldValue(root,find(root,"test.alpha"),"$signing.past.0").equals(a),"Unedited signing history changed");
      root=parse(encode(root,true));require(fieldValue(root,find(root,pkg),key).equals(b),"Certificate lost in binary XML");
      Node alpha=find(root,"test.alpha");require(children(alpha,"proper-signing-keyset").get(0).attrs.get("identifier").equals("4"),"Keyset metadata changed");
      plan(root,signingRequest(root,pkg,tx.getJSONObject("previous")));
      for(Map.Entry<String,Node> e:signingEntries(find(root,pkg)).entrySet())require(fieldValue(root,find(root,pkg),e.getKey()).equals(a),"Certificate undo failed");
    }
    Node root=parse(input);JSONObject req=signingRequest(root,"test.beta",new JSONObject().put(key,b));
    signingEntries(find(root,"test.alpha")).get(key).attrs.put("key",b);
    boolean rejected=false;try{plan(root,req);}catch(Exception e){rejected=true;}require(rejected,"Stale referenced certificate was accepted");
    for(Object bad:new Object[]{"00","abc",a+"00",JSONObject.NULL,Integer.valueOf(7)}) {
      root=parse(input);rejected=false;
      try{plan(root,signingRequest(root,"test.alpha",new JSONObject().put(key,bad)));}catch(Exception e){rejected=true;}
      require(rejected,"Invalid certificate accepted");
    }
    root=parse(input);Node sigs=children(find(root,"test.alpha"),"sigs").get(0),extra=new Node("cert");extra.attrs.put("index","1");sigs.content.add(extra);sigs.attrs.put("count","2");
    rejected=false;try{plan(root,signingRequest(root,"test.alpha",new JSONObject().put(key,b)));}catch(Exception e){rejected=true;}require(rejected,"Duplicate current signers accepted");
    root=parse(input);plan(root,signingRequest(root,"test.alpha",new JSONObject().put("$signing.past.0",b)));
    require(fieldValue(root,find(root,"test.alpha"),key).equals(a),"Past signer edit changed current signer");
  }
  public static void main(String[] args) {
    try {
      require(Os.getuid()==0,"Package Studio requires root");
      STATE.mkdirs(); Os.chmod(STATE.toString(),0700); new File(STATE,"history").mkdirs();
      String cmd=args.length>0?args[0]:"status";
      // This atomic status file never reads the package database. Poll it even
      // while the restart worker owns the shell and Java transaction locks.
      if(cmd.equals("restart-status") || cmd.equals("restart-check")) {
        JSONObject result=restartStatus();
        if(cmd.equals("restart-check"))require(!result.optBoolean("active"),"An Android restart is already running");
        System.out.println(new JSONObject().put("ok",true).put("data",result));
        return;
      }
      try(RandomAccessFile lockFile=new RandomAccessFile(new File(STATE,"lock"),"rw"); FileLock lock=lockFile.getChannel().tryLock()) {
        require(lock!=null,"Another Package Studio action is running");
        JSONObject payload=args.length>1?new JSONObject(new String(Base64.decode(args[1],Base64.DEFAULT),StandardCharsets.UTF_8)):new JSONObject();
        JSONObject result;
        switch(cmd) {
          case "list": result=list(); break;
          case "detail": result=detail(payload.getString("package")); break;
          case "dump": { String pkg=payload.getString("package"); find(readDB(),pkg); result=new JSONObject().put("text",command("dumpsys","package",pkg).text); break; }
          case "status": result=status(); break;
          case "preview": result=plan(readDB(),payload); break;
          case "stage": result=stage(payload); break;
          case "discard": require(!new File(STATE,"unconfirmed.json").exists(),"Transaction is already being applied"); Files.deleteIfExists(new File(STATE,"pending.json").toPath()); result=new JSONObject().put("status","discarded"); break;
          case "revert": result=revert(payload.getString("id")); break;
          case "boot": result=boot(); break;
          case "runtime-check": result=runtimeCheck(payload); break;
          case "recovery-check": result=recoveryCheck(payload); break;
          case "rollback-offline": result=rollbackOffline(); break;
          case "confirm": result=confirm(); break;
          case "selftest": result=selftest(); break;
          default: throw new IllegalArgumentException("Unknown command");
        }
        System.out.println(new JSONObject().put("ok",true).put("data",result).toString());
      }
    } catch(Throwable e) {
      try { System.out.println(new JSONObject().put("ok",false).put("error",e.toString()).toString()); } catch(Exception ignored) {}
      System.exit(1);
    }
  }
}
