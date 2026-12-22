#include "../native/hma_scope.hpp"
#include <cassert>
#include <cstdio>
#include <filesystem>
int main(int argc,char** argv) {
    using namespace hma_scope;
    assert(argc==2);
    std::string base=argv[1],modules=base+"/modules",misc=base+"/misc";
    std::filesystem::create_directories(base+"/state");
    std::filesystem::create_directories(modules+"/iqoosu_root_view");
    std::filesystem::create_directories(modules+"/hma_oss_zygisk");
    std::filesystem::create_directories(misc+"/hide_my_applist_one");
    auto put=[](const std::string& path,const std::string& data){std::ofstream f(path);f<<data;assert(f.good());};
    std::string config=R"({"configVersion":93,"scope":{"dev.test":{"applyPresets":["root_apps"]}}})";
    std::string file=misc+"/hide_my_applist_one/config.json",pattern=misc+"/hide_my_applist_*/config.json";
    auto scoped_test=[&]{return scoped("dev.test",base,modules,pattern.c_str());};
    int count=0;auto check=[&](bool ok){assert(ok);++count;};
    for(auto raw:{"", "{", "null", "[]", "true", "93", "{}",
        R"({"configVersion":"93","scope":{}})", R"({"configVersion":93.0,"scope":{}})",
        R"({"configVersion":94,"scope":{}})", R"({"configVersion":93,"scope":[]})",
        R"({"configVersion":93,"scope":{"dev.test":null}})",
        R"({"configVersion":93,"scope":{"dev.test":{"applyPresets":"root_apps"}}})",
        R"({"configVersion":93,"scope":{"dev.test":{"applyPresets":[null,{},1]}}})"})
        check(!includes(raw,"dev.test"));
    check(includes(config,"dev.test"));check(!includes(config,"dev.other"));
    std::string config95=R"({"configVersion":95,"scope":{"dev.test":{"applyPresets":["root_apps"]}}})";
    check(includes(config95,"dev.test"));check(!includes(config95,"dev.other"));
    check(!includes(R"({"configVersion":96,"scope":{"dev.test":{"applyPresets":["root_apps"]}}})","dev.test"));
    check(!includes(R"({"configVersion":95,"scope":{"dev.test":{"applyPresets":["xposed"]}}})","dev.test"));
    put(file,config);check(!scoped_test());
    put(base+"/state/hma","1\n");check(scoped_test());
    put(file,config95);check(scoped_test());put(file,config);
    for(auto value:{"0","","11","1x","1\n0","1\r\n"}){put(base+"/state/hma",value);check(!scoped_test());}
    put(base+"/state/hma","1");check(scoped_test());
    for(auto mod:{"hma_oss_zygisk","iqoosu_root_view"})for(auto flag:{"disable","remove"}) {
        std::string path=modules+"/"+mod+"/"+flag;
        put(path,"");check(!scoped_test());assert(!unlink(path.c_str()));check(scoped_test());
    }
    std::string canary=modules+"/iqoosu_root_view/canary";
    for(auto value:{"","dev.other","dev.test\n"}){put(canary,value);check(!scoped_test());}
    put(canary,"dev.test");check(scoped_test());
    assert(!unlink(canary.c_str()));assert(!symlink(file.c_str(),canary.c_str()));check(!scoped_test());assert(!unlink(canary.c_str()));
    put(file,"{");check(!scoped_test());put(file,config);
    std::filesystem::create_directories(misc+"/hide_my_applist_two");
    put(misc+"/hide_my_applist_two/config.json",config);check(!scoped_test());
    assert(!unlink((misc+"/hide_my_applist_two/config.json").c_str()));check(scoped_test());
    assert(!unlink(file.c_str()));assert(!symlink((base+"/state/hma").c_str(),file.c_str()));check(!scoped_test());
    assert(!unlink(file.c_str()));assert(!mkfifo(file.c_str(),0600));check(!scoped_test());assert(!unlink(file.c_str()));
    put(file,std::string(8*1024*1024+1,'x'));check(!scoped_test());
    printf("HMA_SCOPE_ASSERTIONS=%d\n",count);
}
