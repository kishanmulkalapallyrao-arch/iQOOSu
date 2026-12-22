#include <assert.h>
#include <stdio.h>
#include "../native/policy_flags.h"
static void set32(unsigned char *p,uint32_t x){for(int i=0;i<4;i++)p[i]=(unsigned char)(x>>(8*i));}
int main(void){
    unsigned char good[32]={0},stock[32],candidate[32],before[32];
    set32(good,0xf97cff8c);set32(good+4,8);memcpy(good+8,"SE Linux",8);set32(good+16,30);set32(good+20,1);
    int count=0;
    for(unsigned flags=0;flags<4;flags++)for(unsigned existing=0;existing<4;existing++){
        memcpy(stock,good,32);memcpy(candidate,good,32);set32(stock+20,(flags<<30)|1);set32(candidate+20,(existing<<30)|5);
        memcpy(before,candidate,32);assert(!restore_policy_flags(candidate,32,stock,32));
        assert(le32(candidate+20)==(((flags|existing)<<30)|5));
        assert(!memcmp(candidate,before,20)&&!memcmp(candidate+24,before+24,8));
        assert(!restore_policy_flags(candidate,32,stock,32));count++;
    }
    for(size_t n=0;n<24;n++){
        memcpy(candidate,good,32);assert(restore_policy_flags(candidate,n,good,32));assert(!memcmp(candidate,good,32));
        assert(restore_policy_flags(candidate,32,good,n));count++;
    }
    for(int field=0;field<5;field++){
        memcpy(candidate,good,32);
        if(field==0)candidate[0]^=1;
        if(field==1)set32(candidate+4,0xffffffff);
        if(field==2)candidate[8]='x';
        if(field==3)set32(candidate+16,14);
        if(field==4)set32(candidate+16,34);
        memcpy(before,candidate,32);assert(restore_policy_flags(candidate,32,good,32));assert(!memcmp(candidate,before,32));count++;
    }
    printf("%d policy flag checks passed\n",count);
}
