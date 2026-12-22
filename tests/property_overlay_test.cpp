#include "../native/property_overlay.hpp"
#include <sched.h>
#include <sys/wait.h>
#include <cstdlib>
static int checks;
static void check(bool b,const char* name) { ++checks;if(!b){fprintf(stderr,"FAIL: %s\n",name);exit(1);} }
static std::string read(const prop_info* p) { std::string s;__system_property_read_callback(p,[](void* c,const char*,const char* v,uint32_t){*static_cast<std::string*>(c)=v;},&s);return s; }
int main(int argc,char**) {
    using namespace overlay;
    for(const auto& pair:std::vector<std::pair<std::string,std::string>>{{"adb","none"},{"adb,mtp","mtp"},{"mtp,adb","mtp"},{"mtp,adb,rndis","mtp,rndis"},{"adbd","adbd"},{"myadb","myadb"},{"adb,adb","none"},{"","none"},{"none","none"},{"mtp","mtp"},{",adb,,mtp,","mtp"},{"ADB","ADB"}})check(strip_adb(pair.first)==pair.second,"USB exact-token filter");
    std::vector<unsigned char> b(512);put(b,0,200);put(b,8,0x504f5250);put(b,12,0xfc6ed0ab);
    put(b,128+16,24);put(b,128+24,1);b[128+24+20]='x';put(b,128+24+4,48);
    size_t pos=128+48;put(b,pos,3u<<24);memcpy(b.data()+pos+4,"adb",4);memcpy(b.data()+pos+96,"sys.usb.config",15);
    check(stable_area(b),"valid ABI snapshot");auto original=b;
    b[148]='x';check(stable_area(b),"root dirty backup is not a name");b=original;
    put(b,128,1);check(!stable_area(b),"root name length must be zero");b=original;
    check(replace(b,pos,"sys.usb.config"),"replace valid entry");check(std::string(reinterpret_cast<char*>(b.data()+pos+4))=="none","replacement");check(stable_area(b),"replacement remains valid");
    for(int mode=0;mode<9;mode++) {
        b=original;
        switch(mode) {case 0:put(b,8,0);break;case 1:put(b,12,0);break;case 2:put(b,0,9999);break;case 3:put(b,pos,(3u<<24)|1);break;case 4:put(b,pos,99u<<24);break;case 5:put(b,128+24+8,24);break;case 6:put(b,128+16,25);break;case 7:put(b,128+24+4,9999);break;case 8:put(b,128+24,9999);break;}
        check(!stable_area(b),"malformed/dirty ABI rejected");
    }
    b=original;check(!replace(b,pos,"different.name"),"name mismatch");check(!replace(b,b.size(),"sys.usb.config"),"bounds");
    put(b,pos,(3u<<24)|0x10000);check(!replace(b,pos,"sys.usb.config"),"long property rejected");
    check(!target_path("/dev/__properties__/u:object_r:default_prop:s0"),"default properties excluded");
    check(!target_path("/data/usb_config_prop"),"non-property paths excluded");
    if(argc>1) {
        for(auto key:keys)__system_property_find(key);
        for(auto& m:mappings()) {
            for(auto key:keys) {
                auto pointer=reinterpret_cast<uintptr_t>(__system_property_find(key));
                if(pointer>=m.start && pointer<m.start+m.size) {
                    std::vector<unsigned char> data(m.size);memcpy(data.data(),reinterpret_cast<void*>(m.start),m.size);
                    printf("%s area=%s valid=%d offset=%zu used=%u\n",key,m.path.c_str(),stable_area(data),pointer-m.start,word(data,0));
                }
            }
        }
        fflush(stdout);
        auto p=__system_property_find(keys[0]);check(p!=nullptr,"real property exists");auto before=read(p);
        for(int iteration=0;iteration<10;iteration++) {
            pid_t pid=fork();check(pid>=0,"fork private test");
            if(!pid) {
                if(unshare(CLONE_NEWNS)||mount(nullptr,"/",nullptr,MS_REC|MS_PRIVATE,nullptr)||!prepare())_exit(2);
                for(auto& m:mappings())if(target_path(m.path)) {
                    Fd fd(open(m.path.c_str(),O_RDONLY));
                    if(fd.value<0 || mmap(reinterpret_cast<void*>(m.start),m.size,PROT_READ,MAP_SHARED|MAP_FIXED,fd.value,0)==MAP_FAILED)_exit(3);
                }
                for(auto key:keys) { auto prop=__system_property_find(key);if(!prop || read(prop)!="none")_exit(4); }
                if(read(p)!="none")_exit(5);
                _exit(0);
            }
            int status=0;auto waited=waitpid(pid,&status,0);if(status)fprintf(stderr,"child status=%d errno=%d\n",status,errno);check(waited==pid && !status,"live overlay cached reads");check(read(p)==before,"parent remains unchanged");
        }
    }
    printf("%d checks passed\n",checks);return 0;
}
