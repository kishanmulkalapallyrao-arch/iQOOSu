#pragma once
#include "../vendor/property-overlay/json.hpp"
#include "root_view_package.hpp"
#include <sys/file.h>
#include <sys/mount.h>
#include <sys/random.h>
#include <sys/stat.h>
#include <sys/xattr.h>
#include <sys/syscall.h>
#include <linux/mount.h>
#include <fcntl.h>
#include <unistd.h>
#include <cerrno>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>

// An intentionally small alternative to NoMount: existing regular files in
// configuration directories, read-only, in an individual app mount namespace.
// No kernel hooks, whiteouts, directory injection or mount concealment.
namespace file_overlay {
using Json=nlohmann::json;
constexpr const char *base="/data/adb/iqoosu/file-overlays";
constexpr const char *module="/data/adb/modules/iqoosu_file_overlays";
constexpr size_t max_payload=8*1024*1024;
struct Fd {
    int value;
    explicit Fd(int n=-1):value(n){}
    ~Fd(){if(value>=0)close(value);}
    Fd(const Fd&)=delete; Fd& operator=(const Fd&)=delete;
    Fd(Fd&& other) noexcept:value(other.value){other.value=-1;}
};
inline void require(bool ok,const std::string& error){if(!ok)throw std::runtime_error(error);}
inline void syscheck(bool ok,const char *step){if(!ok)throw std::runtime_error(std::string(step)+": "+strerror(errno));}
inline bool exists(const std::string& p){struct stat s{};return !lstat(p.c_str(),&s);}
inline std::string path(const std::string& suffix){return std::string(base)+"/"+suffix;}
inline void directory(const std::string& p){
    if(mkdir(p.c_str(),0700) && errno!=EEXIST)syscheck(false,"Create overlay directory");
    struct stat s{};syscheck(!lstat(p.c_str(),&s),"Inspect overlay directory");
    require(S_ISDIR(s.st_mode)&&s.st_uid==0&&(s.st_mode&0022)==0,"Overlay directory must be owned by root and not writable by other users");
}
inline void init(){directory(base);directory(path("files"));directory(path("state"));}
inline std::string read(const std::string& p,size_t limit=131072){
    Fd fd(open(p.c_str(),O_RDONLY|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK));
    syscheck(fd.value>=0,"Open overlay file");struct stat s{};
    syscheck(!fstat(fd.value,&s),"Inspect overlay file");
    require(S_ISREG(s.st_mode)&&s.st_size>=0&&static_cast<size_t>(s.st_size)<=limit,"Invalid or oversized overlay file");
    std::string out;char buf[4096];ssize_t n;
    while((n=::read(fd.value,buf,sizeof(buf)))>0){out.append(buf,n);require(out.size()<=limit,"Overlay file grew beyond its limit");}
    syscheck(n==0,"Read overlay file");return out;
}
inline void write_all(int fd,const std::string& text){
    size_t done=0;while(done<text.size()){ssize_t n=::write(fd,text.data()+done,text.size()-done);if(n<0&&errno==EINTR)continue;syscheck(n>0,"Write overlay file");done+=n;}
}
inline std::string random_id(){
    unsigned char bytes[16];syscheck(getrandom(bytes,sizeof(bytes),0)==sizeof(bytes),"Generate rule ID");
    std::string out;for(auto b:bytes){out+="0123456789abcdef"[b>>4];out+="0123456789abcdef"[b&15];}return out;
}
inline bool valid_id(const std::string& id){return id.size()==32&&id.find_first_not_of("0123456789abcdef")==std::string::npos;}
inline void atomic(const std::string& p,const Json& value){
    std::string temp=p+"."+random_id()+".tmp";
    Fd fd(open(temp.c_str(),O_WRONLY|O_CREAT|O_EXCL|O_CLOEXEC|O_NOFOLLOW,0600));syscheck(fd.value>=0,"Create atomic overlay file");
    try{write_all(fd.value,value.dump()+"\n");syscheck(!fsync(fd.value),"Sync overlay file");syscheck(!rename(temp.c_str(),p.c_str()),"Publish overlay file");
        Fd dir(open(p.substr(0,p.find_last_of('/')).c_str(),O_RDONLY|O_DIRECTORY|O_CLOEXEC));syscheck(dir.value>=0&&!fsync(dir.value),"Sync overlay directory");
    }catch(...){unlink(temp.c_str());throw;}
}
inline Fd lock(bool exclusive){
    Fd fd(open(path("lock").c_str(),O_RDWR|O_CREAT|O_CLOEXEC|O_NOFOLLOW,0600));syscheck(fd.value>=0,"Open overlay lock");
    // Never delay app specialization behind a manager operation.
    syscheck(!flock(fd.value,(exclusive?LOCK_EX:LOCK_SH)|LOCK_NB),"Overlay busy; retry");return fd;
}
inline bool valid_target(const std::string& p){
    if(p.size()>1024||p.find_first_of("\r\n\t")!=std::string::npos||p.find('\0')!=std::string::npos||p.find("/../")!=std::string::npos||p.find("/./")!=std::string::npos)return false;
    for(const char *root:{"/system/etc/","/system_ext/etc/","/product/etc/","/vendor/etc/","/odm/etc/"})
        if(p.compare(0,strlen(root),root)==0&&p.size()>strlen(root))return true;
    return false;
}
inline std::string canonical(const std::string& p){
    require(!p.empty()&&p[0]=='/'&&p.size()<4096&&p.find('\0')==std::string::npos,"Enter an absolute path");
    char resolved[4096];syscheck(realpath(p.c_str(),resolved)!=nullptr,"Resolve path");return resolved;
}
inline Json config(){
    if(!exists(path("rules.json")))return Json{{"version",1},{"enabled",false},{"rules",Json::array()}};
    Json j=Json::parse(read(path("rules.json")));
    require(j.is_object()&&j.value("version",0)==1&&j.at("enabled").is_boolean()&&j.at("rules").is_array()&&j.at("rules").size()<=64,"Invalid overlay configuration");
    std::vector<std::string> ids,targets;
    for(const auto &r:j.at("rules")){
        require(r.at("uid").is_number_unsigned()||r.at("uid").is_number_integer(),"Invalid application UID");
        auto number=r.at("uid").get<int64_t>();require(number>=0&&number<=2147483647,"Invalid application UID");
        std::string id=r.at("id"),pkg=r.at("package"),target=r.at("target");unsigned uid=static_cast<unsigned>(number);
        require(valid_id(id)&&root_view::valid_package(pkg)&&pkg!="dev.iqoosu.manager"&&uid%100000>=10000&&uid%100000<90000&&valid_target(target)&&r.at("enabled").is_boolean(),"Invalid overlay rule");
        std::string key=std::to_string(uid)+":"+pkg+":"+target;
        require(std::find(ids.begin(),ids.end(),id)==ids.end()&&std::find(targets.begin(),targets.end(),key)==targets.end(),"Duplicate overlay rule");ids.push_back(id);targets.push_back(key);
    }return j;
}
inline bool owner(unsigned uid,const std::string& package){
    struct stat s{};std::string p="/data/user/"+std::to_string(uid/100000)+"/"+package;
    return uid%100000>=10000&&uid%100000<90000&&root_view::valid_package(package)&&!stat(p.c_str(),&s)&&S_ISDIR(s.st_mode)&&s.st_uid==uid;
}
inline std::string context(int fd){
    char label[512];ssize_t n=fgetxattr(fd,"security.selinux",label,sizeof(label));syscheck(n>0&&n<static_cast<ssize_t>(sizeof(label)),"Read file SELinux label");
    return std::string(label,strnlen(label,n));
}
inline std::string start_ticks(pid_t pid){
    std::ifstream in("/proc/"+std::to_string(pid)+"/stat");std::string line;std::getline(in,line);auto end=line.rfind(')');if(end==std::string::npos)return {};
    std::istringstream fields(line.substr(end+2));std::string part;for(int i=3;i<=22;i++)if(!(fields>>part))return {};return part;
}
inline std::string boot_id(){std::ifstream in("/proc/sys/kernel/random/boot_id");std::string value;in>>value;return value;}
inline bool live(const Json& record){
    try{int pid=record.at("pid");return pid>1&&record.at("bootId")==boot_id()&&!start_ticks(pid).empty()&&record.at("startTicks")==start_ticks(pid);}catch(...){return false;}
}
inline Json process(pid_t pid){return Json{{"pid",pid},{"startTicks",start_ticks(pid)},{"bootId",boot_id()}};}
inline std::string state_path(unsigned uid,const std::string& pkg){return path("state/"+std::to_string(uid)+"."+pkg+".json");}
struct Prepared { Json rule; Fd file,tree; Prepared(Json r,int fd,int mountfd):rule(std::move(r)),file(fd),tree(mountfd){} };
inline std::vector<Prepared> select(unsigned uid,const std::string& package,Json* selected_ids=nullptr){
    auto held=lock(false);Json j=config();std::vector<Prepared> out;
    if(!j.at("enabled").get<bool>()||exists(std::string(module)+"/disable")||exists(std::string(module)+"/remove"))return out;
    if(selected_ids)for(const auto &r:j.at("rules"))if(r.at("uid")==uid&&r.at("package")==package&&r.at("enabled").get<bool>())selected_ids->push_back(r.at("id"));
    for(const auto &r:j.at("rules"))if(r.at("uid")==uid&&r.at("package")==package&&r.at("enabled").get<bool>()){
        require(out.size()<16,"At most 16 active rules per app");std::string id=r.at("id");
        Fd fd(open(path("files/"+id).c_str(),O_RDONLY|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK));struct stat s{};
        syscheck(fd.value>=0&&!fstat(fd.value,&s),"Open overlay payload");
        require(S_ISREG(s.st_mode)&&s.st_uid==0&&(s.st_mode&0222)==0&&s.st_size>=0&&static_cast<size_t>(s.st_size)<=max_payload,"Invalid overlay payload");
        // A /proc/self/fd bind cannot cross mount namespaces (EINVAL). Clone a
        // detached mount while the source namespace is current, then attach it
        // only inside the disposable app namespace with move_mount.
        Fd tree(syscall(SYS_open_tree,fd.value,"",OPEN_TREE_CLONE|OPEN_TREE_CLOEXEC|AT_EMPTY_PATH));
        syscheck(tree.value>=0,"Prepare detached replacement mount");
        out.emplace_back(r,fd.value,tree.value);fd.value=-1;tree.value=-1;
    }
    return out;
}
// Caller owns a newly-created, private, disposable mount namespace. On any
// failure discard the entire namespace: partial rules must never reach an app.
inline void apply(const std::vector<Prepared>& rules){
    for(const auto &entry:rules){
        std::string target=entry.rule.at("target");require(canonical(target)==target&&valid_target(target),"Target path changed");
        Fd dest(open(target.c_str(),O_RDONLY|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK));struct stat s{};
        syscheck(dest.value>=0&&!fstat(dest.value,&s),"Open target file");require(S_ISREG(s.st_mode)&&s.st_uid==0,"Target is no longer a root-owned regular file");
        require(context(dest.value)==context(entry.file.value),"Target SELinux label changed; import this rule again");
        syscheck(!syscall(SYS_move_mount,entry.tree.value,"",AT_FDCWD,target.c_str(),MOVE_MOUNT_F_EMPTY_PATH),"Attach replacement file");
        syscheck(!mount(nullptr,target.c_str(),nullptr,MS_BIND|MS_REMOUNT|MS_RDONLY|MS_NOSUID|MS_NODEV|MS_NOEXEC,nullptr),"Make replacement read-only");
    }
}
}
