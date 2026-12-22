#pragma once
#include <string>

namespace root_view {
inline bool valid_package(const std::string& name) {
    return !name.empty() && name.size()<256 && name.front()!='.' && name.back()!='.' &&
        name.find("..")==std::string::npos && name.find_first_not_of(
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_.")==std::string::npos;
}
inline bool owner_matches(unsigned uid,unsigned owner) {
    if(uid/100000!=owner/100000 || owner%100000<10000 || owner%100000>=90000)return false;
    return uid==owner || uid%100000>=90000;
}
inline std::string package_name(const std::string& data_dir,const std::string& nice_name,bool child_zygote,bool isolated=false) {
    std::string name;
    if(!data_dir.empty())name=data_dir.substr(data_dir.find_last_of('/')+1);
    else if(child_zygote) {
        const std::string suffix="_zygote";
        if(nice_name.size()<=suffix.size() || nice_name.compare(nice_name.size()-suffix.size(),suffix.size(),suffix))return {};
        name=nice_name.substr(0,nice_name.size()-suffix.size());
    } else if(isolated) {
        // ActivityManager prefixes private isolated service names with their
        // owning package. Reject unqualified names rather than guessing.
        auto colon=nice_name.find(':');
        if(colon==std::string::npos || colon+1==nice_name.size())return {};
        name=nice_name.substr(0,colon);
    }
    return valid_package(name)?name:std::string{};
}
}
