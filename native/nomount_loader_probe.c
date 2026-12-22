// Admission diagnostics only: no valid module image or file descriptor is used.
#include <errno.h>
#include <stdio.h>
#include <sys/syscall.h>
#include <unistd.h>

int main(void) {
    errno = 0;
    long init_result = syscall(SYS_init_module, (void *)0, 0UL, "");
    int init_errno = errno;
    errno = 0;
    long finit_result = syscall(SYS_finit_module, -1, "", 0);
    int finit_errno = errno;
    printf("{\"uid\":%u,\"init_null\":{\"result\":%ld,\"errno\":%d},"
           "\"finit_invalid_fd\":{\"result\":%ld,\"errno\":%d}}\n",
           (unsigned)getuid(), init_result, init_errno, finit_result, finit_errno);
    return init_result == -1 && finit_result == -1 ? 0 : 1;
}
