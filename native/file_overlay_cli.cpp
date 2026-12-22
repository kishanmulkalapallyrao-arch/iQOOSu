#include "file_overlay.hpp"
#include <sched.h>
#include <iostream>
using namespace file_overlay;

static unsigned app_uid(const std::string& raw){
    require(!raw.empty()&&raw.find_first_not_of("0123456789")==std::string::npos,"Invalid application UID");
    unsigned long n=std::stoul(raw);require(n<=2147483647,"Invalid application UID");return static_cast<unsigned>(n);
}
static Json import_rule(Json& j,unsigned uid,const std::string& pkg,const std::string& from,const std::string& to){
    require(owner(uid,pkg)&&pkg!="dev.iqoosu.manager","Select an installed application with its current UID");
    std::string source=canonical(from),target=canonical(to);require(valid_target(target),"Target must be an existing file under /system/etc, /system_ext/etc, /product/etc, /vendor/etc or /odm/etc");
    require(source!=target,"Source and target must be different files");require(j.at("rules").size()<64,"At most 64 rules can be saved");
    int count=0;for(const auto &r:j.at("rules"))if(r.at("uid")==uid&&r.at("package")==pkg){count++;require(r.at("target")!=target,"An app already has a rule for this target; remove it before importing a replacement");}
    require(count<16,"At most 16 rules per application");
    Fd src(open(source.c_str(),O_RDONLY|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK)),dst(open(target.c_str(),O_RDONLY|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK));struct stat a{},b{};
    syscheck(src.value>=0&&dst.value>=0&&!fstat(src.value,&a)&&!fstat(dst.value,&b),"Inspect source and target");
    require(S_ISREG(a.st_mode)&&S_ISREG(b.st_mode)&&b.st_uid==0,"Source and target must be regular files; target must be root-owned");
    require(a.st_size>=0&&static_cast<size_t>(a.st_size)<=max_payload,"Replacement exceeds 8 MiB");
    std::string label=context(dst.value),id=random_id(),payload=path("files/"+id);
    Fd out(open(payload.c_str(),O_WRONLY|O_CREAT|O_EXCL|O_CLOEXEC|O_NOFOLLOW,0600));syscheck(out.value>=0,"Create replacement snapshot");
    try{
        char buf[65536];ssize_t n;size_t bytes=0;
        while((n=::read(src.value,buf,sizeof(buf)))>0){bytes+=n;require(bytes<=max_payload,"Replacement grew beyond 8 MiB");write_all(out.value,std::string(buf,n));}
        syscheck(n==0,"Read replacement");struct stat after{};syscheck(!fstat(src.value,&after),"Recheck replacement");
        require(a.st_size==after.st_size&&a.st_mtim.tv_sec==after.st_mtim.tv_sec&&a.st_mtim.tv_nsec==after.st_mtim.tv_nsec&&bytes==static_cast<size_t>(a.st_size),"Source changed while importing; retry");
        syscheck(!fchown(out.value,b.st_uid,b.st_gid)&&!fchmod(out.value,b.st_mode&0444),"Preserve target read access");
        syscheck(!fsetxattr(out.value,"security.selinux",label.c_str(),label.size()+1,0),"Preserve target SELinux label");
        syscheck(!fsync(out.value),"Sync replacement snapshot");
        Fd dir(open(path("files").c_str(),O_RDONLY|O_DIRECTORY|O_CLOEXEC));syscheck(dir.value>=0&&!fsync(dir.value),"Sync snapshot directory");
        Json rule={{"id",id},{"uid",uid},{"package",pkg},{"source",source},{"target",target},{"bytes",bytes},{"enabled",true}};
        j["rules"].push_back(rule);return rule;
    }catch(...){unlink(payload.c_str());throw;}
}
static Json status(Json j){
    bool active=exists(std::string(module)+"/module.prop")&&!exists(std::string(module)+"/disable")&&!exists(std::string(module)+"/remove");
    j["installed"]=exists(std::string(module)+"/module.prop");j["componentEnabled"]=active;j["runtimeSeen"]=false;
    try{auto runtime=Json::parse(read(path("runtime.json")));j["runtime"]=runtime;j["runtimeSeen"]=active&&live(runtime)&&runtime.value("version",0)==1;}catch(...){}
    for(auto &r:j["rules"]){
        r["appPresent"]=owner(r.at("uid"),r.at("package"));
        try{auto last=Json::parse(read(state_path(r.at("uid"),r.at("package"))));last["live"]=live(last);r["lastRun"]=last;}catch(...){}
    }return j;
}
int main(int argc,char **argv){
    try{
        require(getuid()==0,"Root is required");require(argc>=2,"Missing overlay action");init();std::string action=argv[1];
        auto held=lock(action!="status"&&action!="probe");Json j=config();Json result;
        if(action=="status"&&argc==2)result=status(j);
        else if(action=="add"&&argc==6){result=import_rule(j,app_uid(argv[2]),argv[3],argv[4],argv[5]);atomic(path("rules.json"),j);result["saved"]=true;}
        else if((action=="enable"||action=="disable")&&argc==2){j["enabled"]=action=="enable";atomic(path("rules.json"),j);result=status(j);}
        else if((action=="remove"||action=="rule-on"||action=="rule-off")&&argc==3){
            require(valid_id(argv[2]),"Invalid rule ID");auto &rules=j["rules"];auto it=std::find_if(rules.begin(),rules.end(),[&](const Json& r){return r.at("id")==argv[2];});require(it!=rules.end(),"Rule no longer exists");
            if(action=="remove")rules.erase(it);else (*it)["enabled"]=action=="rule-on";
            atomic(path("rules.json"),j);if(action=="remove")unlink(path("files/"+std::string(argv[2])).c_str());result=status(j);
        }else if(action=="probe"&&argc==4){
            // Exercise real mounts in this short-lived process only. The app,
            // zygote, global namespace and the original file remain untouched.
            require(owner(app_uid(argv[2]),argv[3]),"App UID changed");
            flock(held.value,LOCK_UN);auto rules=select(app_uid(argv[2]),argv[3]);require(!rules.empty(),"Enable overlays and at least one rule before testing");
            syscheck(!unshare(CLONE_NEWNS),"Create private test namespace");syscheck(!mount(nullptr,"/",nullptr,MS_REC|MS_PRIVATE,nullptr),"Isolate test mounts");apply(rules);
            for(const auto &r:rules){struct stat a{},b{};std::string target=r.rule.at("target");syscheck(!fstat(r.file.value,&a)&&!stat(target.c_str(),&b),"Verify test mount");require(a.st_dev==b.st_dev&&a.st_ino==b.st_ino,"Mounted file verification failed");}
            result={{"passed",true},{"rules",rules.size()},{"scope","disposable test namespace"}};
        }else throw std::runtime_error("Unknown overlay action or argument count");
        std::cout<<result.dump()<<std::endl;return 0;
    }catch(const std::exception& e){std::cout<<Json{{"error",e.what()}}.dump()<<std::endl;return 1;}
}
