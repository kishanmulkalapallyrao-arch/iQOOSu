#include <jni.h>
#include <sys/system_properties.h>
#include <sys/socket.h>
#include <sys/wait.h>
#include <linux/netlink.h>
#include <linux/rtnetlink.h>
#include <poll.h>
#include <unistd.h>
#include <cerrno>
#include <cstring>
#include <thread>
#include <vector>
#include "../../vendor/property-overlay/json.hpp"
using nlohmann::json;
static std::string read_prop(const prop_info* p) {
    std::string v;if(p)__system_property_read_callback(p,[](void* c,const char*,const char* value,uint32_t){*static_cast<std::string*>(c)=value;},&v);return v;
}
static std::string exec_prop(const char* key) {
    int fds[2];if(pipe(fds))return "pipe-error";
    pid_t child=fork();
    if(child==0){close(fds[0]);dup2(fds[1],1);close(fds[1]);execl("/system/bin/getprop","getprop",key,nullptr);_exit(127);}
    close(fds[1]);if(child<0){close(fds[0]);return "fork-error";}
    pollfd p{fds[0],POLLIN,0};char b[256]{};std::string result;
    if(poll(&p,1,2000)>0){ssize_t n=read(fds[0],b,sizeof(b));if(n>0)result.assign(b,n);}else kill(child,SIGKILL);
    close(fds[0]);int status;waitpid(child,&status,0);if(status)return "exec-error";
    while(!result.empty() && result.back()=='\n')result.pop_back();return result;
}
static json netlink(int type) {
    json j;int fd=socket(AF_NETLINK,SOCK_RAW|SOCK_CLOEXEC,NETLINK_ROUTE);
    if(fd<0){j["socket_errno"]=errno;return j;}
    timeval t{1,0};setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&t,sizeof(t));
    struct {nlmsghdr hdr;union {ifinfomsg link;ndmsg neighbor;} body;} req{};
    req.hdr.nlmsg_len=NLMSG_LENGTH(type==RTM_GETLINK?sizeof(ifinfomsg):sizeof(ndmsg));
    req.hdr.nlmsg_type=type;req.hdr.nlmsg_flags=NLM_F_REQUEST|NLM_F_DUMP;req.hdr.nlmsg_seq=1;
    if(type==RTM_GETLINK)req.body.link.ifi_family=AF_UNSPEC;else req.body.neighbor.ndm_family=AF_UNSPEC;
    sockaddr_nl dst{};dst.nl_family=AF_NETLINK;
    if(sendto(fd,&req,req.hdr.nlmsg_len,0,reinterpret_cast<sockaddr*>(&dst),sizeof(dst))<0){j["send_errno"]=errno;close(fd);return j;}
    int records=0;bool done=false;
    for(int i=0;i<32 && !done;i++) {
        alignas(nlmsghdr) char b[32768];ssize_t n=recv(fd,b,sizeof(b),0);
        if(n<0){j["recv_errno"]=errno;break;}
        for(auto h=reinterpret_cast<nlmsghdr*>(b);NLMSG_OK(h,n);h=NLMSG_NEXT(h,n)) {
            if(h->nlmsg_seq!=1)continue;
            if(h->nlmsg_type==NLMSG_DONE){done=true;break;}
            if(h->nlmsg_type==NLMSG_ERROR){
                if(h->nlmsg_len>=NLMSG_LENGTH(sizeof(nlmsgerr)))j["error"]=reinterpret_cast<nlmsgerr*>(NLMSG_DATA(h))->error;
                else j["malformed_error"]=true;
                done=true;break;
            }
            if(h->nlmsg_type==(type==RTM_GETLINK?RTM_NEWLINK:RTM_NEWNEIGH))records++;
        }
    }
    close(fd);j["records"]=records;return j;
}
extern "C" JNIEXPORT jstring JNICALL Java_dev_iqoosu_probe_ProbeActivity_nativeReport(JNIEnv* env,jclass) {
    json j;
    for(auto key:{"persist.sys.usb.config","sys.usb.config","sys.usb.state","ro.product.model"}) {
        auto p=__system_property_find(key);std::string before=read_prop(p);j[key]["callback"]=before;j[key]["getprop"]=exec_prop(key);
        std::vector<std::thread> threads;std::vector<int> results(32);
        for(int i=0;i<32;i++)threads.emplace_back([&,i]{for(int n=0;n<100;n++)if(read_prop(p)!=before){results[i]=1;break;}});
        for(auto& thread:threads)thread.join();bool stable=true;for(int r:results)if(r)stable=false;
        j[key]["cached_reads_stable"]=stable;
    }
    j["netlink_getlink"]=netlink(RTM_GETLINK);j["netlink_getneigh"]=netlink(RTM_GETNEIGH);
    return env->NewStringUTF(j.dump().c_str());
}
