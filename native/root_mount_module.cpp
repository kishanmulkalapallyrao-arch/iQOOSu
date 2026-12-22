#include "hma_scope.hpp"
#include "root_mount_view.hpp"
#include "root_view_package.hpp"
#include <cerrno>
#include <cstdlib>
#include <inttypes.h>
#define IQOOSU_AUTH_CHECK_ONLY
#include "app_root_auth.h"
#include "../vendor/property-overlay/zygisk.hpp"
#include <sys/socket.h>
#include <sched.h>
#include <android/log.h>
#include <cerrno>

using hma_scope::Fd;
struct Request { uint32_t uid; uint32_t child_zygote; char package[256]; };
static bool valid_package(const char *package) {
    return root_view::valid_package(package);
}
static void log_error(const char* step) { __android_log_print(ANDROID_LOG_WARN,"IQOOSuRootView","%s: %s",step,strerror(errno)); }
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
static void companion(int socket) {
    timeout(socket);Request request{};Fd incoming(recv_fd(socket,&request,sizeof(request)));char status=0;
    const char *package=request.package;
    bool terminated=memchr(package,0,sizeof(request.package))!=nullptr;
    bool webview=terminated && request.uid==1053 && request.child_zygote && !strcmp(package,"webview_zygote");
    if(incoming.value<0 || !terminated || !valid_package(package) ||
       (!webview && request.uid%100000<10000) || !strcmp(package,"dev.iqoosu.manager")) {
        send_fd(socket,-1,&status,1);return;
    }
    struct stat app{};std::string dir="/data/user/"+std::to_string(request.uid/100000)+"/"+package;
    if(!webview && (stat(dir.c_str(),&app) || !S_ISDIR(app.st_mode) || !root_view::owner_matches(request.uid,app.st_uid))) { send_fd(socket,-1,&status,1);return; }
    // Never put the client into an app zygote: its isolated descendants
    // would inherit that mount even though the daemon rejects their UIDs.
    bool granted=!webview && request.uid==app.st_uid && !request.child_zygote && authorized(app.st_uid);
    // WebView's shared parent serves many apps. Its isolated children must not
    // retain the root bridge, which other isolated processes can inspect.
    try { if(!granted && !(webview ? hma_scope::enabled("/data/adb/iqoosu","/data/adb/modules") : hma_scope::scoped(package))) { send_fd(socket,-1,&status,1);return; } }
    catch(...) { send_fd(socket,-1,&status,1);return; }
    Fd original(open("/proc/thread-self/ns/mnt",O_RDONLY|O_CLOEXEC));
    // Unshare fs state first: changing one handler's namespace must never move
    // another companion thread. Always restore it before returning.
    if(original.value<0 || unshare(CLONE_FS) || setns(incoming.value,CLONE_NEWNS)) {
        log_error("enter source namespace");send_fd(socket,-1,&status,1);return;
    }
    bool ok=!unshare(CLONE_NEWNS) && !mount(nullptr,"/",nullptr,MS_REC|MS_PRIVATE,nullptr);
    if(ok) { try {
        if(granted){
            ok=access(ROOT_DIR "/compat-bin/su",X_OK)==0 &&
               mount(ROOT_DIR "/compat-bin","/system/xbin",nullptr,MS_BIND,nullptr)==0 &&
               mount(nullptr,"/system/xbin",nullptr,MS_BIND|MS_REMOUNT|MS_RDONLY,nullptr)==0;
        }else ok=root_view::restore();
    } catch(...) { ok=false; } }
    if(!ok)log_error("restore private root mount view");
    Fd prepared(ok?open("/proc/thread-self/ns/mnt",O_RDONLY|O_CLOEXEC):-1);
    if(setns(original.value,CLONE_NEWNS)) { log_error("restore companion namespace");status=0;send_fd(socket,-1,&status,1);return; }
    status=prepared.value>=0?1:0;send_fd(socket,prepared.value,&status,1);
}
class RootMountView final:public zygisk::ModuleBase {
    zygisk::Api* api=nullptr;JNIEnv* env=nullptr;
public:
    void onLoad(zygisk::Api* a,JNIEnv* e) override { api=a;env=e; }
    void preServerSpecialize(zygisk::ServerSpecializeArgs*) override { api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY); }
    void preAppSpecialize(zygisk::AppSpecializeArgs* args) override {
        api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
        if((args->uid%100000<10000 && args->uid!=1053) || (api->getFlags()&zygisk::PROCESS_GRANTED_ROOT))return;
        auto string_arg=[&](jstring value) {
            if(!value)return std::string{};
            const char* raw=env->GetStringUTFChars(value,nullptr);if(!raw)return std::string{};
            std::string out=raw;env->ReleaseStringUTFChars(value,raw);return out;
        };
        // App zygotes have the owning app UID but may have no app_data_dir.
        // The companion still verifies the package's directory owner and grant.
        bool webview=args->uid==1053 && args->is_child_zygote && *args->is_child_zygote && string_arg(args->nice_name)=="webview_zygote";
        if(args->uid==1053 && !webview)return;
        std::string package=webview ? "webview_zygote" : root_view::package_name(string_arg(args->app_data_dir),string_arg(args->nice_name),
            args->is_child_zygote && *args->is_child_zygote,args->uid%100000>=90000);
        if(package.empty() || package.size()>=256 || package=="dev.iqoosu.manager")return;
        for(char c:package) if(!((c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||c=='.'||c=='_'))return;
        Fd original_ns(open("/proc/self/ns/mnt",O_RDONLY|O_CLOEXEC));Fd sock(api->connectCompanion());
        if(original_ns.value<0 || sock.value<0)return;timeout(sock.value);
        Request request{};request.uid=args->uid;request.child_zygote=args->is_child_zygote && *args->is_child_zygote;memcpy(request.package,package.data(),package.size());
        if(!send_fd(sock.value,original_ns.value,&request,sizeof(request)))return;
        char status=0;Fd ns(recv_fd(sock.value,&status,1));if(ns.value<0 || status!=1)return;
        if(setns(ns.value,CLONE_NEWNS)) { log_error("app namespace");return; }
        __android_log_print(ANDROID_LOG_INFO,"IQOOSuRootView","Private app mount view: %s",package.c_str());
    }
};
REGISTER_ZYGISK_MODULE(RootMountView)
REGISTER_ZYGISK_COMPANION(companion)
