#include "../native/root_mount_view.hpp"
#include "../native/root_view_package.hpp"
#include <cassert>
#include <cstdio>
#include <fcntl.h>
#include <sched.h>
#include <unistd.h>
int main(int argc,char **argv) {
    using namespace root_view;
    if(argc==2){
        std::string path="/proc/"+std::string(argv[1])+"/ns/mnt";
        int fd=open(path.c_str(),O_RDONLY|O_CLOEXEC);assert(fd>=0);
        assert(setns(fd,CLONE_NEWNS)==0);close(fd);
        assert(unshare(CLONE_NEWNS)==0);
        assert(mount(nullptr,"/",nullptr,MS_REC|MS_PRIVATE,nullptr)==0);
        assert(restore());assert(restore());
        assert(access("/apex/com.android.virt/bin/su",F_OK)!=0);
        assert(access("/apex/com.android.virt/bin/sux",F_OK)!=0);
        assert(access("/apex/com.android.virt/bin/virtualizationservice",X_OK)==0);
        puts("PRIVATE_NAMESPACE_RESTORE=PASS");return 0;
    }
    int count=0;
    auto check=[&](bool ok){assert(ok);count++;};
    check(package_name("/data/user/0/dev.iqoosu.probe","ignored",false)=="dev.iqoosu.probe");
    check(package_name("/data/user/10/dev.iqoosu.probe","ignored",false)=="dev.iqoosu.probe");
    check(package_name("","dev.iqoosu.probe_zygote",true)=="dev.iqoosu.probe");
    check(package_name("","dev.iqoosu.probe_zygote",false).empty());
    check(package_name("","dev.iqoosu.probe",true).empty());
    check(package_name("","dev.iqoosu.probe:child_zygote",true).empty());
    check(package_name("","_zygote",true).empty());
    check(package_name("","../dev.iqoosu.probe_zygote",true).empty());
    for(auto invalid:{"", ".app", "app.", "a..b", "app/name", "app:name", "a b", "a\nb"})check(!valid_package(invalid));
    check(!valid_package(std::string(256,'a')));
    check(package_name("","dev.iqoosu.probe:carrier",false,true)=="dev.iqoosu.probe");
    check(package_name("","dev.iqoosu.probe:carrier:dev.iqoosu.probe.Service",false,true)=="dev.iqoosu.probe");
    check(package_name("","dev.iqoosu.probe:carrier",false,false).empty());
    for(auto invalid:{"dev.iqoosu.probe", ":carrier", "dev.iqoosu.probe:", "../app:carrier", "a..b:carrier", "a/b:carrier"})
        check(package_name("",invalid,false,true).empty());
    check(owner_matches(10047,10047));check(!owner_matches(10047,10048));
    check(owner_matches(90000,10047));check(owner_matches(99999,10047));
    check(owner_matches(1099000,1010047));check(!owner_matches(99000,1010047));
    check(!owner_matches(99000,1000));check(!owner_matches(99000,99000));
    Mount m;
    check(!parse("",m));check(!parse("1 2 3 / / rw",m));check(!parse("1 2 3 / / rw -",m));
    check(parse("1 2 3 / /apex/com.android.virt/bin rw shared:1 - tmpfs tmpfs rw",m));
    check(m.fs=="tmpfs" && m.root=="/" && m.path==target);
    Mount b{"/adb/iqoosu/sux-bridge/bbcfcb95-02e6-4867-b931-8a6e30b9b556/bin",target,"f2fs"};
    check(bridge(b));check(!bridge(m));
    check(recognized({m,m,b}));check(recognized({m,m}));
    check(recognized({m,b})); // One-layer layout after framework recovery.
    check(!recognized({m}));check(!recognized({b,m}));
    auto foreign=m;foreign.path="/some/other/mount";check(!recognized({foreign,b}));
    foreign=m;foreign.root="/foreign";check(!recognized({foreign,b}));
    foreign=b;foreign.root="/adb/another-module/bin";check(!recognized({m,foreign}));
    check(!recognized({}));check(!recognized({b}));check(!recognized({m,b,m}));
    check(!recognized({m,m,b,b}));
    for(size_t i=0;i<b.root.size();i++) {
        auto bad=b;bad.root[i]='!';check(!bridge(bad));
    }
    auto bad=b;bad.fs="tmpfs";check(!bridge(bad));
    bad=b;bad.path+="/nested";check(!bridge(bad));
    bad=b;bad.root+="/nested";check(!bridge(bad));
    printf("ROOT_MOUNT_ASSERTIONS=%d\n",count);
}
