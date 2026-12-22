#include "property_overlay.hpp"
#include "../vendor/property-overlay/zygisk.hpp"
#include "../vendor/property-overlay/json.hpp"
#include <sys/socket.h>
#include <sched.h>
#include <android/log.h>
#include <cerrno>

using overlay::Fd;
static constexpr const char* CONFIG="/data/misc/hide_my_applist_xcgfmmcnguzujgia/config.json";
static void log_error(const char* step) { __android_log_print(ANDROID_LOG_WARN,"IQOOSuOverlay","%s: %s",step,strerror(errno)); }
static void timeout(int fd) { timeval t{2,0};setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&t,sizeof(t));setsockopt(fd,SOL_SOCKET,SO_SNDTIMEO,&t,sizeof(t)); }
static bool send_fd(int socket,int fd,const void* body,size_t size) {
    iovec iov{const_cast<void*>(body),size};msghdr msg{};msg.msg_iov=&iov;msg.msg_iovlen=1;
    alignas(cmsghdr) char control[CMSG_SPACE(sizeof(int))]{};
    if(fd>=0) { msg.msg_control=control;msg.msg_controllen=sizeof(control);auto c=CMSG_FIRSTHDR(&msg);
        c->cmsg_level=SOL_SOCKET;c->cmsg_type=SCM_RIGHTS;c->cmsg_len=CMSG_LEN(sizeof(int));memcpy(CMSG_DATA(c),&fd,sizeof(fd)); }
    return sendmsg(socket,&msg,MSG_NOSIGNAL)==static_cast<ssize_t>(size);
}
static int recv_fd(int socket,void* body,size_t size) {
    iovec iov{body,size};msghdr msg{};msg.msg_iov=&iov;msg.msg_iovlen=1;
    alignas(cmsghdr) char control[CMSG_SPACE(sizeof(int))]{};msg.msg_control=control;msg.msg_controllen=sizeof(control);
    ssize_t n=recvmsg(socket,&msg,MSG_WAITALL|MSG_CMSG_CLOEXEC);int fd=-1;
    for(auto c=CMSG_FIRSTHDR(&msg);c;c=CMSG_NXTHDR(&msg,c)) if(c->cmsg_level==SOL_SOCKET && c->cmsg_type==SCM_RIGHTS) {
        size_t count=(c->cmsg_len-CMSG_LEN(0))/sizeof(int);
        for(size_t i=0;i<count;i++) { int v;memcpy(&v,CMSG_DATA(c)+i*sizeof(int),sizeof(int));if(fd<0)fd=v;else close(v); }
    }
    if(n!=static_cast<ssize_t>(size) || (msg.msg_flags&(MSG_TRUNC|MSG_CTRUNC))) { if(fd>=0)close(fd);return -1; }
    return fd;
}
static bool scoped(const char* package) {
    // HMA remains the scope source. A temporary test-only module can be gated
    // by a root-owned canary file; absence enables the imported HMA scopes.
    Fd canary(open("/data/adb/modules/iqoosu_property_overlay/canary",O_RDONLY|O_CLOEXEC|O_NOFOLLOW));
    if(canary.value>=0) { char b[256]{};auto n=read(canary.value,b,sizeof(b)-1);return n>0 && std::string(b,n)==package; }
    Fd config(open(CONFIG,O_RDONLY|O_CLOEXEC|O_NOFOLLOW));struct stat st{};
    if(config.value<0 || fstat(config.value,&st) || !S_ISREG(st.st_mode) || st.st_size<2 || st.st_size>8*1024*1024)return false;
    std::string raw(st.st_size,'\0');size_t done=0;
    while(done<raw.size()) { auto n=read(config.value,raw.data()+done,raw.size()-done);if(n<=0)return false;done+=n; }
    auto j=nlohmann::json::parse(raw,nullptr,false);
    if(j.is_discarded() || !j.is_object() || j.value("configVersion",0)!=93)return false;
    auto scopes=j.find("scope");if(scopes==j.end() || !scopes->is_object())return false;
    auto app=scopes->find(package);if(app==scopes->end() || !app->is_object())return false;
    auto presets=app->find("applySettingsPresets");
    return presets!=app->end() && presets->is_array() && std::find(presets->begin(),presets->end(),"dev_options")!=presets->end();
}
static void companion(int socket) {
    timeout(socket);char package[256]{};Fd incoming(recv_fd(socket,package,sizeof(package)));char status=0;
    if(incoming.value<0 || !memchr(package,0,sizeof(package))) { send_fd(socket,-1,&status,1);return; }
    try { if(!scoped(package)) { send_fd(socket,-1,&status,1);return; } }
    catch(...) { send_fd(socket,-1,&status,1);return; }
    Fd original(open("/proc/thread-self/ns/mnt",O_RDONLY|O_CLOEXEC));
    // Unshare fs state first: changing one handler's namespace must never move
    // another companion thread. Always restore it before returning.
    if(original.value<0 || unshare(CLONE_FS) || setns(incoming.value,CLONE_NEWNS)) {
        log_error("enter source namespace");send_fd(socket,-1,&status,1);return;
    }
    bool ok=!unshare(CLONE_NEWNS) && !mount(nullptr,"/",nullptr,MS_REC|MS_PRIVATE,nullptr);
    if(ok) { try { ok=overlay::prepare(); } catch(...) { ok=false; } }
    if(!ok)log_error("prepare private properties");
    Fd prepared(ok?open("/proc/thread-self/ns/mnt",O_RDONLY|O_CLOEXEC):-1);
    if(setns(original.value,CLONE_NEWNS)) { log_error("restore companion namespace");status=0;send_fd(socket,-1,&status,1);return; }
    status=prepared.value>=0?1:0;send_fd(socket,prepared.value,&status,1);
}
class PropertyOverlay final:public zygisk::ModuleBase {
    zygisk::Api* api=nullptr;JNIEnv* env=nullptr;
public:
    void onLoad(zygisk::Api* a,JNIEnv* e) override { api=a;env=e; }
    void preServerSpecialize(zygisk::ServerSpecializeArgs*) override { api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY); }
    void preAppSpecialize(zygisk::AppSpecializeArgs* args) override {
        api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
        if(args->uid%100000<10000 || !args->app_data_dir || (api->getFlags()&zygisk::PROCESS_GRANTED_ROOT))return;
        const char* dir=env->GetStringUTFChars(args->app_data_dir,nullptr);if(!dir)return;
        std::string package=dir;env->ReleaseStringUTFChars(args->app_data_dir,dir);
        package=package.substr(package.find_last_of('/')+1);
        if(package.empty() || package.size()>=256 || package=="dev.iqoosu.manager")return;
        for(char c:package) if(!((c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||c=='.'||c=='_'))return;
        // Resolve before remapping, so cached bionic prop_info pointers are
        // explicitly covered. Ordinary app and spawned getprop then agree.
        for(auto key:overlay::keys)__system_property_find(key);
        auto maps=overlay::mappings();std::vector<overlay::Mapping> affected;std::vector<Fd> originals;
        for(auto& m:maps)if(overlay::target_path(m.path)) {
            originals.emplace_back(open(m.path.c_str(),O_RDONLY|O_CLOEXEC|O_NOFOLLOW));
            if(originals.back().value<0)return;affected.push_back(m);
        }
        Fd original_ns(open("/proc/self/ns/mnt",O_RDONLY|O_CLOEXEC));Fd sock(api->connectCompanion());
        if(original_ns.value<0 || sock.value<0)return;timeout(sock.value);
        char name[256]{};memcpy(name,package.data(),package.size());
        if(!send_fd(sock.value,original_ns.value,name,sizeof(name)))return;
        char status=0;Fd ns(recv_fd(sock.value,&status,1));if(ns.value<0 || status!=1)return;
        if(setns(ns.value,CLONE_NEWNS)) { log_error("app namespace");return; }
        size_t replaced=0;bool ok=true;
        for(const auto& m:affected) {
            Fd fd(open(m.path.c_str(),O_RDONLY|O_CLOEXEC|O_NOFOLLOW));struct stat st{};
            if(fd.value<0 || fstat(fd.value,&st) || st.st_size!=static_cast<off_t>(m.size) ||
               mmap(reinterpret_cast<void*>(m.start),m.size,PROT_READ,MAP_SHARED|MAP_FIXED,fd.value,0)==MAP_FAILED) { ok=false;break; }
            replaced++;
        }
        if(!ok) {
            log_error("remap; restoring original view");
            if(setns(original_ns.value,CLONE_NEWNS))_exit(125);
            for(size_t i=0;i<replaced;i++)if(mmap(reinterpret_cast<void*>(affected[i].start),affected[i].size,PROT_READ,
                MAP_SHARED|MAP_FIXED,originals[i].value,0)==MAP_FAILED)_exit(125);
        } else __android_log_print(ANDROID_LOG_INFO,"IQOOSuOverlay","Private USB property view: %s",package.c_str());
    }
};
REGISTER_ZYGISK_MODULE(PropertyOverlay)
REGISTER_ZYGISK_COMPANION(companion)
