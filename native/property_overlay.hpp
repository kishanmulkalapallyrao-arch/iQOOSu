#pragma once
// Android property-area snapshots for private app mount namespaces.
// Never write the real property area or call setprop.
#include <sys/mman.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <sys/system_properties.h>
#include <sys/xattr.h>
#include <fcntl.h>
#include <unistd.h>
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <set>
#include <string>
#include <vector>

namespace overlay {
constexpr const char *keys[] = {"persist.sys.usb.config", "sys.usb.config", "sys.usb.state"};
struct Fd {
    int value;
    explicit Fd(int n=-1): value(n) {}
    ~Fd() { if(value>=0) close(value); }
    Fd(const Fd&)=delete;
    Fd& operator=(const Fd&)=delete;
    Fd(Fd&& o) noexcept: value(o.value) { o.value=-1; }
};
inline uint32_t word(const std::vector<unsigned char>& b, size_t n) {
    uint32_t v; memcpy(&v,b.data()+n,4); return v;
}
inline void put(std::vector<unsigned char>& b,size_t n,uint32_t v) { memcpy(b.data()+n,&v,4); }
inline std::string strip_adb(const std::string& s) {
    std::string out;
    for(size_t start=0;start<=s.size();) {
        size_t end=s.find(',',start); if(end==std::string::npos) end=s.size();
        auto token=s.substr(start,end-start);
        if(!token.empty() && token!="adb") { if(!out.empty()) out+=','; out+=token; }
        if(end==s.size()) break;
        start=end+1;
    }
    return out.empty()?"none":out;
}
// Validate the full trie, including unrelated properties, before snapshotting.
// A copied dirty serial would otherwise make bionic readers wait forever.
inline bool stable_area(const std::vector<unsigned char>& b) {
    if(b.size()<148 || b.size()>1024*1024 || word(b,8)!=0x504f5250 || word(b,12)!=0xfc6ed0ab) return false;
    size_t used=word(b,0); if(used<20 || used>b.size()-128) return false;
    std::vector<uint32_t> todo{0}; std::set<uint32_t> seen;
    while(!todo.empty()) {
        uint32_t off=todo.back();todo.pop_back();
        if(off%4 || off>used-20 || !seen.insert(off).second) return false;
        size_t n=128+off, len=word(b,n);
        // The root has no name allocation; dirty-backup storage follows it.
        if(off==0) { if(len!=0) return false; }
        else if(len>=used-off-20 || b[n+20+len]!=0) return false;
        for(int d: {8,12,16}) { auto child=word(b,n+d);if(child)todo.push_back(child); }
        auto prop=word(b,n+4);
        if(prop) {
            if(prop%4 || used<97 || prop>used-97) return false;
            size_t p=128+prop; auto serial=word(b,p);
            if(serial&1) return false;
            if(!memchr(b.data()+p+96,0,128+used-p-96)) return false;
            if(!(serial&0x10000)) {
                size_t length=serial>>24;
                if(length>=PROP_VALUE_MAX || b[p+4+length]!=0) return false;
            }
        }
    }
    return true;
}
inline bool replace(std::vector<unsigned char>& b,size_t pos,const char* key) {
    size_t keylen=strlen(key);
    if(pos>b.size() || b.size()-pos<97+keylen ||
       memcmp(b.data()+pos+96,key,keylen+1)) return false;
    auto serial=word(b,pos);
    if(serial&0x10001 || (serial>>24)>=PROP_VALUE_MAX) return false;
    auto value=strip_adb(std::string(reinterpret_cast<char*>(b.data()+pos+4),serial>>24));
    if(value.size()>=PROP_VALUE_MAX) return false;
    memset(b.data()+pos+4,0,PROP_VALUE_MAX);memcpy(b.data()+pos+4,value.data(),value.size());
    put(b,pos,(static_cast<uint32_t>(value.size())<<24)|((serial+2)&0xfffffe));return true;
}
struct Mapping { uintptr_t start; size_t size; std::string path; };
inline std::vector<Mapping> mappings() {
    std::vector<Mapping> result;
    FILE* f=fopen("/proc/self/maps","re"); if(!f)return result;
    char line[4096],path[4096],perms[5];unsigned long a,b,offset;
    while(fgets(line,sizeof(line),f)) {
        if(sscanf(line,"%lx-%lx %4s %lx %*s %*s %4095s",&a,&b,perms,&offset,path)==5 &&
           !offset && !strncmp(path,"/dev/__properties__/",20) && !strcmp(perms,"r--s"))
            result.push_back({a,b-a,path});
    }
    fclose(f);return result;
}
inline bool target_path(const std::string& path) {
    // Deliberately only USB-specific areas; do not freeze default/system props.
    return path=="/dev/__properties__/u:object_r:usb_config_prop:s0" ||
           path=="/dev/__properties__/u:object_r:usb_prop:s0";
}
inline bool prepare() {
    const prop_info* props[3];
    for(size_t i=0;i<3;i++) props[i]=__system_property_find(keys[i]);
    auto maps=mappings();bool any=false;
    for(const auto& m:maps) {
        std::vector<size_t> indices;
        for(size_t i=0;i<3;i++) if(props[i] && reinterpret_cast<uintptr_t>(props[i])>=m.start &&
            reinterpret_cast<uintptr_t>(props[i])<m.start+m.size) indices.push_back(i);
        if(indices.empty())continue;
        if(!target_path(m.path))return false;
        Fd source(open(m.path.c_str(),O_RDONLY|O_CLOEXEC|O_NOFOLLOW));struct stat st{};
        if(source.value<0 || fstat(source.value,&st) || !S_ISREG(st.st_mode) ||
           st.st_size!=static_cast<off_t>(m.size) || m.size>1024*1024) return false;
        std::vector<unsigned char> first(m.size),second(m.size);bool stable=false;
        for(int attempt=0;attempt<8;attempt++) {
            if(pread(source.value,first.data(),m.size,0)!=static_cast<ssize_t>(m.size) ||
               pread(source.value,second.data(),m.size,0)!=static_cast<ssize_t>(m.size))return false;
            if(first==second && stable_area(first)) { stable=true;break; }
            usleep(1000);
        }
        if(!stable)return false;
        for(size_t i:indices) if(!replace(first,reinterpret_cast<uintptr_t>(props[i])-m.start,keys[i]))return false;
        char temp[]="/dev/iqoosu-property-XXXXXX";Fd clone(mkstemp(temp));
        if(clone.value<0)return false;
        char label[256];ssize_t n=fgetxattr(source.value,"security.selinux",label,sizeof(label));
        bool ok=n>0 && write(clone.value,first.data(),m.size)==static_cast<ssize_t>(m.size) &&
            !fsetxattr(clone.value,"security.selinux",label,n,0) && !fchmod(clone.value,0444) &&
            !mount(temp,m.path.c_str(),nullptr,MS_BIND,nullptr);
        unlink(temp);
        if(!ok || mount(nullptr,m.path.c_str(),nullptr,MS_BIND|MS_REMOUNT|MS_RDONLY,nullptr))return false;
        any=true;
    }
    return any;
}
} // namespace overlay
