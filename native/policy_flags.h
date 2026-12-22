#ifndef IQOOSU_POLICY_FLAGS_H
#define IQOOSU_POLICY_FLAGS_H
#include <stdint.h>
#include <stddef.h>
#include <string.h>
/* Android 6.6 reads these bits but policydb_write() does not export them. */
#define ANDROID_NETLINK_FLAGS UINT32_C(0xc0000000)
static uint32_t le32(const unsigned char *p) {
    return (uint32_t)p[0] | (uint32_t)p[1]<<8 | (uint32_t)p[2]<<16 | (uint32_t)p[3]<<24;
}
static int policy_header(const unsigned char *p, size_t n, size_t *offset) {
    if(n<24 || le32(p)!=UINT32_C(0xf97cff8c) || le32(p+4)!=8 ||
       memcmp(p+8,"SE Linux",8) || le32(p+16)<15 || le32(p+16)>33) return -1;
    *offset=20; return 0;
}
static int restore_policy_flags(unsigned char *p,size_t n,const unsigned char *stock,size_t sn) {
    size_t off,soff;
    if(policy_header(p,n,&off) || policy_header(stock,sn,&soff))return -1;
    uint32_t flags=le32(p+off) | (le32(stock+soff)&ANDROID_NETLINK_FLAGS);
    for(int i=0;i<4;i++)p[off+i]=(unsigned char)(flags>>(8*i));
    return 0;
}
#endif
