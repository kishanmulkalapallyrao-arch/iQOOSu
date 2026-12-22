// Root-only child launcher: detach long-lived daemons and close sux's inherited FDs.
#define _GNU_SOURCE
#include <unistd.h>
#include <sys/types.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <dirent.h>
#include <errno.h>
#include <signal.h>
#include <time.h>
#include <sys/prctl.h>
#include <sys/file.h>

static long long millis(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (long long)t.tv_sec * 1000 + t.tv_nsec / 1000000;
}

// Hold the lock in a parent process. Android mksh closes inherited shell FDs,
// so passing a numbered descriptor to a later flock command is not portable.
static int locked(int argc, char **argv) {
    if (argc < 5) return 2;
    char *end;
    long seconds = strtol(argv[2], &end, 10);
    if (*end || seconds < 1 || seconds > 60) return 2;
    int fd = open(argv[3], O_RDWR | O_CREAT | O_CLOEXEC | O_NOFOLLOW, 0600);
    if (fd < 0) { perror("Open operation lock"); return 73; }
    long long deadline = millis() + seconds * 1000;
    while (flock(fd, LOCK_EX | LOCK_NB) != 0) {
        if (errno != EWOULDBLOCK && errno != EAGAIN && errno != EINTR) {
            perror("Acquire operation lock"); close(fd); return 73;
        }
        if (millis() >= deadline) {
            fprintf(stderr, "Operation is busy; no restart was started.\n");
            close(fd); return 75;
        }
        usleep(100000);
    }
    pid_t child = fork();
    if (child < 0) { close(fd); return 3; }
    if (child == 0) {
        close(fd);
        execv(argv[4], &argv[4]);
        perror("Execute locked operation"); _exit(127);
    }
    int status;
    while (waitpid(child, &status, 0) < 0) {
        if (errno == EINTR) continue;
        close(fd); return 125;
    }
    close(fd);
    return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}

// A separate process group is essential: timing out only the shell can leave
// an app_process writer alive while its caller starts recovery.
static int supervise(int argc, char **argv) {
    char *end;
    long seconds = strtol(argv[2], &end, 10);
    if (*end || seconds < 1 || seconds > 600 || argc < 4) return 2;
    if (prctl(PR_SET_CHILD_SUBREAPER, 1, 0, 0, 0) != 0) return 3;
    pid_t child = fork();
    if (child < 0) return 3;
    if (child == 0) {
        if (setpgid(0, 0) != 0) _exit(5);
        execv(argv[3], &argv[3]);
        _exit(127);
    }
    // Either side can establish the group first.
    if (setpgid(child, child) != 0 && errno != EACCES && errno != ESRCH) {
        kill(child, SIGKILL); waitpid(child, NULL, 0); return 3;
    }
    int status = 0, timed_out = 0;
    long long deadline = millis() + seconds * 1000;
    for (;;) {
        pid_t r = waitpid(child, &status, WNOHANG);
        if (r == child) break;
        if (r < 0 && errno != EINTR) return 125;
        if (millis() >= deadline) { timed_out = 1; break; }
        usleep(100000);
    }
    kill(-child, SIGKILL);
    if (timed_out) { kill(child, SIGKILL); }
    // Reap descendants too. Code 125 means cleanup is unproven: the caller
    // must not attempt a competing rollback or start Android in that case.
    deadline = millis() + 3000;
    for (;;) {
        pid_t r = waitpid(-1, NULL, WNOHANG);
        if (r < 0 && errno == ECHILD) break;
        if (millis() >= deadline) return 125;
        if (r == 0) usleep(20000);
    }
    if (timed_out) return 124;
    return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}

int main(int argc, char **argv) {
    if (getuid() != 0 || argc < 4) return 2;
    if (!strcmp(argv[1], "supervise")) return supervise(argc, argv);
    if (!strcmp(argv[1], "lock")) return locked(argc, argv);
    // runner <foreground|detach> <log-path> <program> [args...]
    int detach = !strcmp(argv[1], "detach");
    if (detach) {
        pid_t p = fork();
        if (p < 0) return 3;
        if (p > 0) { int s; waitpid(p, &s, 0); return WIFEXITED(s) ? WEXITSTATUS(s) : 4; }
        if (setsid() < 0) _exit(5);
        p = fork();
        if (p < 0) _exit(6);
        if (p > 0) _exit(0);
        // Leave app process groups before the framework terminates the app.
        const char *groups[] = {"/sys/fs/cgroup/cgroup.procs", "/acct/cgroup.procs"};
        for (int i = 0; i < 2; i++) {
            int fd = open(groups[i], O_WRONLY | O_CLOEXEC);
            if (fd >= 0) { char b[32]; int n = snprintf(b,sizeof(b),"%d",getpid()); write(fd,b,n); close(fd); }
        }
        int fd = open(argv[2], O_WRONLY|O_CREAT|O_APPEND, 0600);
        if (fd < 0) _exit(7);
        dup2(fd,1); dup2(fd,2); if(fd>2)close(fd);
        fd=open("/dev/null",O_RDONLY); dup2(fd,0); if(fd>2)close(fd);
        chdir("/");
    }
    DIR *d = opendir("/proc/self/fd");
    if (d) {
        int keep = dirfd(d); struct dirent *e;
        while ((e = readdir(d))) { int fd=atoi(e->d_name); if(fd>2 && fd!=keep)close(fd); }
        closedir(d);
    }
    execv(argv[3], &argv[3]);
    perror("IQOOSu exec");
    return 127;
}
