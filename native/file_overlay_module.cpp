#include "file_overlay.hpp"
#include "../vendor/property-overlay/zygisk.hpp"
#include <sys/socket.h>
#include <sched.h>
#include <android/log.h>
using namespace file_overlay;
struct Request { uint32_t uid; int32_t pid,parent; char package[256]; };
static void timeout(int fd){timeval t{2,0};setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&t,sizeof(t));setsockopt(fd,SOL_SOCKET,SO_SNDTIMEO,&t,sizeof(t));}
static bool send_fd(int socket,int fd,char status){
    iovec iov{&status,1};msghdr msg{};msg.msg_iov=&iov;msg.msg_iovlen=1;alignas(cmsghdr) char control[CMSG_SPACE(sizeof(int))]{};
    if(fd>=0){msg.msg_control=control;msg.msg_controllen=sizeof(control);auto c=CMSG_FIRSTHDR(&msg);c->cmsg_level=SOL_SOCKET;c->cmsg_type=SCM_RIGHTS;c->cmsg_len=CMSG_LEN(sizeof(int));memcpy(CMSG_DATA(c),&fd,sizeof(fd));}
    return sendmsg(socket,&msg,MSG_NOSIGNAL)==1;
}
static int recv_fd(int socket,void* body,size_t size){
    iovec iov{body,size};msghdr msg{};msg.msg_iov=&iov;msg.msg_iovlen=1;alignas(cmsghdr) char control[CMSG_SPACE(sizeof(int))]{};
    msg.msg_control=control;msg.msg_controllen=sizeof(control);ssize_t n=recvmsg(socket,&msg,MSG_WAITALL|MSG_CMSG_CLOEXEC);int fd=-1;
    for(auto c=CMSG_FIRSTHDR(&msg);c;c=CMSG_NXTHDR(&msg,c))if(c->cmsg_level==SOL_SOCKET&&c->cmsg_type==SCM_RIGHTS&&c->cmsg_len>=CMSG_LEN(sizeof(int))){
        size_t count=(c->cmsg_len-CMSG_LEN(0))/sizeof(int);for(size_t i=0;i<count;i++){int value;memcpy(&value,CMSG_DATA(c)+i*sizeof(int),sizeof(int));if(fd<0)fd=value;else close(value);}
    }
    if(n!=static_cast<ssize_t>(size)||(msg.msg_flags&(MSG_TRUNC|MSG_CTRUNC))){if(fd>=0)close(fd);return -1;}return fd;
}
static void companion(int socket){
    timeout(socket);Request req{};Fd incoming(recv_fd(socket,&req,sizeof(req)));
    if(incoming.value<0||!memchr(req.package,0,sizeof(req.package))||!owner(req.uid,req.package)||!strcmp(req.package,"dev.iqoosu.manager")||req.pid<=1||req.parent<=1){send_fd(socket,-1,0);return;}
    Json last=process(req.pid);last["ids"]=Json::array();
    Fd original(open("/proc/thread-self/ns/mnt",O_RDONLY|O_CLOEXEC));bool entered=false;
    try{
        if(!exists(base)){send_fd(socket,-1,0);return;}
        // One runtime marker per zygote generation, not an fsync on each launch.
        bool current=false;try{auto old=Json::parse(read(path("runtime.json")));current=live(old)&&old.at("pid")==req.parent&&old.value("version",0)==1;}catch(...){}
        if(!current){auto runtime=process(req.parent);runtime["version"]=1;atomic(path("runtime.json"),runtime);}
        auto rules=select(req.uid,req.package,&last["ids"]);if(rules.empty()){send_fd(socket,-1,0);return;}
        syscheck(original.value>=0&&!unshare(CLONE_FS),"Prepare companion filesystem state");
        syscheck(!setns(incoming.value,CLONE_NEWNS),"Enter source namespace");entered=true;
        syscheck(!unshare(CLONE_NEWNS),"Create app namespace");syscheck(!mount(nullptr,"/",nullptr,MS_REC|MS_PRIVATE,nullptr),"Isolate app namespace");
        apply(rules);Fd prepared(open("/proc/thread-self/ns/mnt",O_RDONLY|O_CLOEXEC));syscheck(prepared.value>=0,"Open prepared namespace");
        syscheck(!setns(original.value,CLONE_NEWNS),"Restore companion namespace");entered=false;
        require(send_fd(socket,prepared.value,1),"App disconnected before receiving its namespace");char ack=0;
        require(recv(socket,&ack,1,MSG_WAITALL)==1&&ack==1,"App could not enter the prepared namespace");
        last["result"]="applied";last["message"]="Private read-only mounts applied";
    }catch(const std::exception& error){
        if(entered){if(setns(original.value,CLONE_NEWNS))__android_log_print(ANDROID_LOG_ERROR,"IQOOSuFileOverlay","Restore companion namespace failed: %s",strerror(errno));}
        send_fd(socket,-1,0);last["result"]="failed";last["message"]=error.what();
        __android_log_print(ANDROID_LOG_WARN,"IQOOSuFileOverlay","%s: %s",req.package,error.what());
    }
    if(!last["ids"].empty())try{atomic(state_path(req.uid,req.package),last);}catch(...){}
}
class FileOverlays final:public zygisk::ModuleBase {
    zygisk::Api* api=nullptr;JNIEnv* env=nullptr;
public:
    void onLoad(zygisk::Api* a,JNIEnv* e) override {api=a;env=e;}
    void preServerSpecialize(zygisk::ServerSpecializeArgs*) override {api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);}
    void preAppSpecialize(zygisk::AppSpecializeArgs* args) override {
        api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
        // Shared/isolated app zygotes and system processes are deliberately out
        // of scope. Every supported process must own its ordinary app UID.
        if(args->uid%100000<10000||args->uid%100000>=90000||(args->is_child_zygote&&*args->is_child_zygote))return;
        try{
            if(!args->app_data_dir)return;const char* raw=env->GetStringUTFChars(args->app_data_dir,nullptr);if(!raw)return;
            std::string dir=raw;env->ReleaseStringUTFChars(args->app_data_dir,raw);auto pkg=root_view::package_name(dir,"",false);
            if(pkg.empty()||pkg=="dev.iqoosu.manager")return;
            Fd ns(open("/proc/self/ns/mnt",O_RDONLY|O_CLOEXEC)),sock(api->connectCompanion());if(ns.value<0||sock.value<0)return;timeout(sock.value);
            Request req{};req.uid=args->uid;req.pid=getpid();req.parent=getppid();memcpy(req.package,pkg.data(),pkg.size());
            iovec iov{&req,sizeof(req)};msghdr msg{};msg.msg_iov=&iov;msg.msg_iovlen=1;alignas(cmsghdr) char control[CMSG_SPACE(sizeof(int))]{};
            msg.msg_control=control;msg.msg_controllen=sizeof(control);auto c=CMSG_FIRSTHDR(&msg);c->cmsg_level=SOL_SOCKET;c->cmsg_type=SCM_RIGHTS;c->cmsg_len=CMSG_LEN(sizeof(int));memcpy(CMSG_DATA(c),&ns.value,sizeof(int));
            if(sendmsg(sock.value,&msg,MSG_NOSIGNAL)!=sizeof(req))return;char status=0;Fd prepared(recv_fd(sock.value,&status,1));if(prepared.value<0||status!=1)return;
            char ack=setns(prepared.value,CLONE_NEWNS)==0?1:0;send(sock.value,&ack,1,MSG_NOSIGNAL);
        }catch(...) { /* No configuration failure should crash the target app. */ }
    }
};
REGISTER_ZYGISK_MODULE(FileOverlays)
REGISTER_ZYGISK_COMPANION(companion)
