#pragma once
#include "../vendor/property-overlay/json.hpp"
#include <glob.h>
#include <fstream>
#include <sys/stat.h>
#include <fcntl.h>
#include <unistd.h>

namespace hma_scope {
struct Fd {
    int value;
    explicit Fd(int fd=-1):value(fd) {}
    ~Fd(){if(value>=0)close(value);}
    Fd(const Fd&)=delete;
    Fd& operator=(const Fd&)=delete;
};
inline bool includes(const std::string& raw,const char* package) {
    auto j=nlohmann::json::parse(raw,nullptr,false);
    if(!j.is_object())return false;
    auto version=j.find("configVersion");
    // HMA 95 retains scope[package].applyPresets used by version 93.
    // Keep an explicit allowlist so unknown future schemas fail closed.
    if(version==j.end() || !version->is_number_integer() || (*version!=93 && *version!=95))return false;
    auto scopes=j.find("scope");if(scopes==j.end() || !scopes->is_object())return false;
    auto app=scopes->find(package);if(app==scopes->end() || !app->is_object())return false;
    auto presets=app->find("applyPresets");
    return presets!=app->end() && presets->is_array() &&
        std::find(presets->begin(),presets->end(),"root_apps")!=presets->end();
}
inline bool read_regular(const char* path,std::string& raw,size_t limit) {
    Fd fd(open(path,O_RDONLY|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK));struct stat st{};
    if(fd.value<0 || fstat(fd.value,&st) || !S_ISREG(st.st_mode) || st.st_size<0 ||
        static_cast<uint64_t>(st.st_size)>limit)return false;
    raw.assign(st.st_size,'\0');size_t done=0;
    while(done<raw.size()) {auto n=read(fd.value,raw.data()+done,raw.size()-done);if(n<=0)return false;done+=n;}
    return true;
}
inline bool enabled(const std::string& base,const std::string& modules) {
    std::string state;
    if(!read_regular((base+"/state/hma").c_str(),state,16) || (state!="1" && state!="1\n"))return false;
    for(const char* mod:{"hma_oss_zygisk","iqoosu_root_view"})
        for(const char* flag:{"disable","remove"}) {
            struct stat st{};
            // Missing is the only accepted failure; unreadable flags do not enable isolation.
            if(!lstat((modules+"/"+mod+"/"+flag).c_str(),&st) || errno!=ENOENT)return false;
        }
    return true;
}
inline bool scoped(const char* package,const std::string& base="/data/adb/iqoosu",
                   const std::string& modules="/data/adb/modules",
                   const char* pattern="/data/misc/hide_my_applist_*/config.json") {
    if(!enabled(base,modules))return false;
    std::string raw,canary=modules+"/iqoosu_root_view/canary";struct stat st{};
    if(!lstat(canary.c_str(),&st))return read_regular(canary.c_str(),raw,255) && raw==package;
    if(errno!=ENOENT)return false;
    glob_t found{};int result=glob(pattern,GLOB_NOSORT,nullptr,&found);
    // Never guess between an active configuration and a stale installation.
    bool ok=result==0 && found.gl_pathc==1 && read_regular(found.gl_pathv[0],raw,8*1024*1024);
    globfree(&found);
    return ok && includes(raw,package);
}
}
