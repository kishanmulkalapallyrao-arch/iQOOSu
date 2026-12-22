/* UID comes from SO_PEERCRED, never from the requesting client. */
#include <inttypes.h>
#define ROOT_DIR "/data/adb/iqoosu/app-root"
static int valid_uid(const char *s, uid_t *uid) {
    char *end; errno=0; unsigned long n=strtoul(s,&end,10);
    if(errno || !*s || *end || n>2147483647 || n%100000<10000 || n%100000>=90000)return 0;
    *uid=(uid_t)n;return 1;
}
static void grant_path(char *path,size_t size,uid_t uid){snprintf(path,size,ROOT_DIR "/%u.grant",uid);}
static int authorized(uid_t uid) {
    if(uid==0 || uid==2000)return 1;
    if(uid%100000<10000 || uid%100000>=90000)return 0;
    char path[256];grant_path(path,sizeof(path),uid);
    int fd=open(path,O_RDONLY|O_NOFOLLOW|O_CLOEXEC);if(fd<0)return 0;
    struct stat record,apk,data;
    if(fstat(fd,&record)!=0 || !S_ISREG(record.st_mode) || record.st_uid!=0 || (record.st_mode&0077)){close(fd);return 0;}
    FILE *f=fdopen(fd,"r");if(!f){close(fd);return 0;}
    uintmax_t dev,ino;intmax_t sec,nsec;char apkpath[4096],datapath[4096];
    int parsed=fscanf(f,"%ju %ju %jd %jd\n",&dev,&ino,&sec,&nsec)==4 && fgets(apkpath,sizeof(apkpath),f) && fgets(datapath,sizeof(datapath),f);
    fclose(f);if(!parsed)return 0;
    apkpath[strcspn(apkpath,"\r\n")]=0;datapath[strcspn(datapath,"\r\n")]=0;
    return stat(apkpath,&apk)==0 && S_ISREG(apk.st_mode) && (apk.st_uid==1000 || apk.st_uid==0) &&
        (uintmax_t)apk.st_dev==dev && (uintmax_t)apk.st_ino==ino && apk.st_ctim.tv_sec==sec && apk.st_ctim.tv_nsec==nsec &&
        stat(datapath,&data)==0 && S_ISDIR(data.st_mode) && data.st_uid==uid;
}
#ifndef IQOOSU_AUTH_CHECK_ONLY
static int grant_main(int argc,char **argv) {
    uid_t uid; if(getuid()!=0 || argc!=5 || !valid_uid(argv[2],&uid))return 2;
    const char *pkg=argv[3],*apkpath=argv[4];
    if(!*pkg || strlen(pkg)>255 || strspn(pkg,"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_.")!=strlen(pkg) || strstr(pkg,"..") || pkg[0]=='.')return 2;
    if(apkpath[0]!='/' || strlen(apkpath)>4000 || strchr(apkpath,'\n') || strchr(apkpath,'\r'))return 2;
    char datapath[4096];snprintf(datapath,sizeof(datapath),"/data/user/%u/%s",uid/100000,pkg);
    struct stat apk,data;
    if(stat(apkpath,&apk) || !S_ISREG(apk.st_mode) || (apk.st_uid!=1000 && apk.st_uid!=0) || stat(datapath,&data) || data.st_uid!=uid || !S_ISDIR(data.st_mode))return 3;
    char path[256],tmp[280];grant_path(path,sizeof(path),uid);snprintf(tmp,sizeof(tmp),"%s.new",path);
    int fd=open(tmp,O_WRONLY|O_CREAT|O_TRUNC|O_NOFOLLOW|O_CLOEXEC,0600);if(fd<0)return 4;
    fchmod(fd,0600);
    int ok=dprintf(fd,"%ju %ju %jd %jd\n%s\n%s\n",(uintmax_t)apk.st_dev,(uintmax_t)apk.st_ino,(intmax_t)apk.st_ctim.tv_sec,(intmax_t)apk.st_ctim.tv_nsec,apkpath,datapath)>0 && fsync(fd)==0;
    close(fd);if(!ok || rename(tmp,path)!=0)return 4;
    return authorized(uid)?0:5;
}
static int check_main(int argc,char **argv) {
    uid_t uid;if(getuid()!=0 || argc!=3 || !valid_uid(argv[2],&uid))return 2;
    puts(authorized(uid)?"allowed":"denied");return 0;
}
static int revoke_main(int argc,char **argv) {
    uid_t uid;if(getuid()!=0 || argc!=3 || !valid_uid(argv[2],&uid))return 2;
    char path[256];grant_path(path,sizeof(path),uid);
    return unlink(path)==0 || errno==ENOENT?0:3;
}
#endif
