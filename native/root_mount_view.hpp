#pragma once
#include <sys/mount.h>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>

namespace root_view {
constexpr const char *target="/apex/com.android.virt/bin";
struct Mount { std::string root,path,fs; };
inline bool parse(const std::string &line,Mount &out) {
    std::istringstream in(line);std::string id,parent,device,opts,part;
    if(!(in>>id>>parent>>device>>out.root>>out.path>>opts))return false;
    while(in>>part)if(part=="-")return bool(in>>out.fs);
    return false;
}
inline bool bridge(const Mount &m) {
    const std::string prefix="/adb/iqoosu/sux-bridge/",suffix="/bin";
    if(m.path!=target || m.fs!="f2fs" || m.root.size()!=prefix.size()+36+suffix.size() ||
       m.root.compare(0,prefix.size(),prefix) || m.root.compare(m.root.size()-4,4,suffix))return false;
    auto boot=m.root.substr(prefix.size(),36);
    for(size_t i=0;i<boot.size();i++) {
        if(i==8 || i==13 || i==18 || i==23) {if(boot[i]!='-')return false;}
        else if(!((boot[i]>='0'&&boot[i]<='9')||(boot[i]>='a'&&boot[i]<='f')))return false;
    }
    return true;
}
inline bool layers(std::vector<Mount> &out) {
    std::ifstream in("/proc/thread-self/mountinfo");std::string line;
    if(!in)return false;
    while(std::getline(in,line)){Mount m;if(!parse(line,m))return false;if(m.path==target)out.push_back(m);}
    return true;
}
inline bool recognized(const std::vector<Mount> &m) {
    if(m.size()!=2 && m.size()!=3)return false;
    auto temporary=[](const Mount &layer) {
        return layer.path==target && layer.fs=="tmpfs" && layer.root=="/";
    };
    if(!temporary(m[0]))return false;
    // Recovery can leave one tmpfs beneath our bridge instead of two.
    // Both layouts are ours; unknown sources and layer ordering fail closed.
    if(m.size()==2)return temporary(m[1]) || bridge(m[1]);
    return temporary(m[1]) && bridge(m[2]);
}
// Only call inside a private, disposable namespace. Failure discards it.
inline bool restore() {
    std::vector<Mount> m;if(!layers(m))return false;
    if(m.empty())return true;
    if(!recognized(m))return false;
    size_t count=m.size();
    while(count--){
        if(umount2(target,MNT_DETACH))return false;
        std::vector<Mount> current;
        if(!layers(current) || current.size()!=count)return false;
    }
    return true;
}
}
