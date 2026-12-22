#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/file.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>
#include "policy_flags.h"

static int harmless_diagnostic(const char *line) {
    /* Declaring an existing type is normal when reapplying module policies. */
    if(strncmp(line,"Type ",5))return 0;
    const char *end=line+5;
    while((*end>='a'&&*end<='z') || (*end>='A'&&*end<='Z') ||
          (*end>='0'&&*end<='9') || *end=='_')end++;
    return end>line+5 && !strcmp(end," already exists\n");
}
static int run(char **args) {
    /* magiskpolicy returns zero even on syntax errors. Refuse a live update
       if it emits diagnostics, while forwarding them to the caller. */
    int errors[2];if(pipe2(errors,O_CLOEXEC))return 125;
    pid_t p=fork(); if(p<0){close(errors[0]);close(errors[1]);return 125;}
    if(!p){
        close(errors[0]);if(dup2(errors[1],STDERR_FILENO)<0)_exit(125);
        close(errors[1]);execv(args[0],args);perror("policy-guard exec");_exit(127);
    }
    close(errors[1]);int diagnostic=0;char buf[4096],line[4096];size_t used=0;ssize_t n;
    while((n=read(errors[0],buf,sizeof(buf)))!=0){
        if(n<0){if(errno==EINTR)continue;diagnostic=1;break;}
        for(ssize_t i=0;i<n;i++){
            if(used<sizeof(line)-1)line[used++]=buf[i];else diagnostic=1;
            if(buf[i]=='\n'){line[used]=0;if(!harmless_diagnostic(line))diagnostic=1;used=0;}
        }
        for(ssize_t done=0;done<n;){
            ssize_t wrote=write(STDERR_FILENO,buf+done,(size_t)(n-done));
            if(wrote<0 && errno==EINTR)continue;
            if(wrote<=0)break;done+=wrote;
        }
    }
    if(used)diagnostic=1;
    close(errors[0]);
    int status;while(waitpid(p,&status,0)<0)if(errno!=EINTR)return 125;
    int rc=WIFEXITED(status)?WEXITSTATUS(status):128+WTERMSIG(status);
    return rc?rc:diagnostic?5:0;
}
static int read_header(const char *path,unsigned char *buf) {
    int fd=open(path,O_RDONLY|O_CLOEXEC|O_NOFOLLOW);if(fd<0)return -1;
    ssize_t n=pread(fd,buf,24,0);close(fd);size_t off;
    return n==24?policy_header(buf,24,&off):-1;
}
int main(int argc,char **argv) {
    if(argc<2){fputs("Usage: policy-guard /absolute/magiskpolicy [arguments...]\n",stderr);return 2;}
    int live=0;
    for(int i=2;i<argc;i++)if(!strcmp(argv[i],"--live"))live++;
    if(!live){execv(argv[1],argv+1);perror("policy-guard exec");return 127;}
    if(getuid()!=0 || argv[1][0]!='/'){fputs("policy-guard: root and absolute tool path required\n",stderr);return 2;}
    for(int i=2;i<argc;i++)if(!strcmp(argv[i],"--save")){
        fputs("policy-guard: use separate --save and --live operations\n",stderr);return 2;
    }
    unsigned char stock[24];
    const char *refs[]={"/odm/etc/selinux/precompiled_sepolicy","/vendor/etc/selinux/precompiled_sepolicy",NULL};
    int found=0;
    for(int i=0;refs[i];i++)if(!read_header(refs[i],stock)){found=1;break;}
    if(!found){fputs("policy-guard: no valid stock policy header; live policy unchanged\n",stderr);return 3;}
    /* Serialize cooperating IQOOSu writers from their initial policy read. */
    int lock=open("/data/adb/iqoosu/policy.lock",O_CREAT|O_RDWR|O_CLOEXEC|O_NOFOLLOW,0600);
    if(lock<0 || flock(lock,LOCK_EX)){perror("policy-guard lock");return 3;}
    char path[]="/data/adb/iqoosu/policy-XXXXXX";
    int fd=mkstemp(path);if(fd<0){perror("policy-guard temp");close(lock);return 3;}
    fcntl(fd,F_SETFD,FD_CLOEXEC);close(fd);
    char **args=calloc((size_t)argc+4,sizeof(char*));if(!args){unlink(path);close(lock);return 3;}
    int count=0;args[count++]=argv[1];args[count++]="--save";args[count++]=path;
    for(int i=2;i<argc;i++)if(strcmp(argv[i],"--live"))args[count++]=argv[i];
    int rc=run(args);free(args);
    if(!rc){
        unsigned char header[24];
        fd=open(path,O_RDWR|O_CLOEXEC|O_NOFOLLOW);
        struct stat st;
        if(fd<0 || fstat(fd,&st) || !S_ISREG(st.st_mode) || st.st_uid!=0 ||
           pread(fd,header,sizeof(header),0)!=(ssize_t)sizeof(header) ||
           restore_policy_flags(header,sizeof(header),stock,sizeof(stock)) ||
           pwrite(fd,header+20,4,20)!=4 || fsync(fd)){
            fputs("policy-guard: invalid generated policy; live policy unchanged\n",stderr);rc=4;
        }
        if(fd>=0)close(fd);
        if(!rc){char *load[]={argv[1],"--load",path,"--live",NULL};rc=run(load);}
    }
    unlink(path);close(lock);return rc;
}
