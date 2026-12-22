/* Authenticated root broker. App identity is taken from SO_PEERCRED. */
#define _GNU_SOURCE

#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <poll.h>
#include <sched.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/file.h>
#include <sys/time.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

#ifndef SOCK_PATH
#define SOCK_PATH "iqoosu.app-root.v1"
#endif

#define FLAG_MOUNT_MASTER 1u
#define FLAG_LOGIN        2u
#define FLAG_RAW_PTY      4u
#define flag_preserve_env 8u

static void enter_master_mount_ns(void) {
    int mnt = open("/proc/1/ns/mnt", O_RDONLY | O_CLOEXEC);
    if (mnt >= 0) {
        (void)setns(mnt, CLONE_NEWNS);
        close(mnt);
    }
}

static const char *shell_basename(const char *path, int login) {
    const char *slash = strrchr(path, '/');
    const char *base = (slash && slash[1]) ? slash + 1 : path;
    if (!login) return base;
    static char login_name[64];
    snprintf(login_name, sizeof(login_name), "-%.*s", (int)(sizeof(login_name) - 2), base);
    return login_name;
}

static void set_root_env(void) {
    setenv("PATH",
           "/product/bin:/apex/com.android.runtime/bin:/apex/com.android.art/bin:"
           "/apex/com.android.virt/bin:/system_ext/bin:/system/bin:/system/xbin:"
           "/odm/bin:/vendor/bin:/vendor/xbin",
           1);
    setenv("HOME", "/data/local/tmp", 1);
    setenv("USER", "root", 1);
    setenv("LOGNAME", "root", 1);
}

static void xwrite(int fd, const void *buf, size_t len) {
    const char *p = (const char *)buf;
    while (len) {
        ssize_t n = write(fd, p, len);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) _exit(111);
        p += n;
        len -= (size_t)n;
    }
}

static int read_full(int fd, void *buf, size_t len) {
    char *p = (char *)buf;
    while (len) {
        ssize_t n = read(fd, p, len);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return 0;
        p += n;
        len -= (size_t)n;
    }
    return 1;
}

static int connect_daemon(void) {
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) {
        perror("su: socket");
        return -1;
    }
    struct sockaddr_un sun;
    memset(&sun, 0, sizeof(sun));
    sun.sun_family = AF_UNIX;
    memcpy(sun.sun_path + 1, SOCK_PATH, sizeof(SOCK_PATH));
    if (connect(fd, (struct sockaddr *)&sun, sizeof(sun)) != 0) {
        perror("su: connect daemon");
        close(fd);
        return -1;
    }
    struct timeval timeout={.tv_sec=10};
    setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&timeout,sizeof(timeout));
    unsigned char allowed = 0;
    if (!read_full(fd, &allowed, 1) || allowed != 1) {
        if (allowed == 2) {
            fprintf(stderr, "su: daemon busy (max concurrent sessions reached); try again\n");
        } else {
            fprintf(stderr,"su: permission denied; allow this app in IQOOSu > Tools > App root access\n");
        }
        close(fd); return -1;
    }
    timeout.tv_sec=0; setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&timeout,sizeof(timeout));
    return fd;
}

static volatile sig_atomic_t relay_signal;

static void stop_relay(int signo) {
    relay_signal = signo;
}

/* Unlike xwrite, relay errors return through terminal cleanup. */
static int relay_write(int fd, const void *data, size_t len) {
    const char *p = data;
    while (len && !relay_signal) {
        ssize_t n = write(fd, p, len);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return -1;
        p += n;
        len -= (size_t)n;
    }
    return len ? -1 : 0;
}

/* b is the remote socket (client) or shell PTY (server). Its EOF ends
 * the session. Drain readable bytes before handling a simultaneous HUP. */
static int pump_pair(int a, int output, int b, int client) {
    char buf[4096];
    int a_open = 1;
    while (!relay_signal) {
        struct pollfd pfd[2] = {
            { .fd = a_open ? a : -1, .events = POLLIN },
            { .fd = b, .events = POLLIN }
        };
        int pr = poll(pfd, 2, -1);
        if (pr < 0 && errno == EINTR) continue;
        if (pr < 0) return 1;
        short re = pfd[1].revents;
        if (re & (POLLIN | POLLHUP | POLLERR)) {
            ssize_t n = read(b, buf, sizeof(buf));
            if (n > 0) {
                if (relay_write(output, buf, (size_t)n) != 0) return 1;
            } else if (n == 0 || (!client && errno == EIO)) {
                return 0;
            } else if (errno != EINTR && errno != EAGAIN) {
                return 1;
            }
        } else if (re & POLLNVAL) {
            return 1;
        }
        if (a_open) {
            re = pfd[0].revents;
            if (re & (POLLIN | POLLHUP | POLLERR)) {
                ssize_t n = read(a, buf, sizeof(buf));
                if (n > 0) {
                    if (relay_write(b, buf, (size_t)n) != 0) return 1;
                } else if (n == 0) {
                    if (!client) return 0;
                    a_open = 0;
                    shutdown(b, SHUT_WR);
                } else if (errno != EINTR && errno != EAGAIN) {
                    return 1;
                }
            } else if (re & POLLNVAL) {
                return 1;
            }
        }
    }
    return 128 + relay_signal;
}

static char *append_cmd_part(char *existing, const char *part) {
    size_t plen = strlen(part);
    if (!existing) {
        char *out = malloc(plen + 1);
        if (!out) return NULL;
        memcpy(out, part, plen + 1);
        return out;
    }
    size_t elen = strlen(existing);
    if (elen + 1 + plen > 65536) {
        free(existing);
        return NULL;
    }
    char *out = realloc(existing, elen + 1 + plen + 1);
    if (!out) {
        free(existing);
        return NULL;
    }
    out[elen] = ' ';
    memcpy(out + elen + 1, part, plen + 1);
    return out;
}

static void print_usage(void) {
    fprintf(stderr, "Usage: su [options] [-] [root|0] [-c command [args...]]\n"
                    "Options:\n"
                    "  -c, --command COMMAND         pass COMMAND to the invoked shell\n"
                    "  -s, --shell SHELL             use SHELL instead of /system/bin/sh\n"
                    "  -M, -mm, --mount-master       run in the global init mount namespace\n"
                    "  -m, -p, --preserve-environment preserve environment variables\n"
                    "  -, -l, --login                pretend the shell to be a login shell\n"
                    "  -v, -V, --version             display version string / code and exit\n");
}

static int client_main(int argc, char **argv) {
    unsigned int flags = 0;
    const char *shell_path = "/system/bin/sh";
    char *cmd_buf = NULL;
    int has_cmd = 0;
    int opts_done = 0;

    for (int i = 1; i < argc; i++) {
        const char *arg = argv[i];
        if (has_cmd) {
            cmd_buf = append_cmd_part(cmd_buf, arg);
            if (!cmd_buf) { fprintf(stderr, "su: command too long\n"); return 2; }
            continue;
        }
        if (!opts_done && strcmp(arg, "--") == 0) {
            opts_done = 1;
            continue;
        }
        if (!opts_done && strcmp(arg, "-") == 0) {
            flags |= FLAG_LOGIN;
            continue;
        }
        if (!opts_done && strncmp(arg, "--", 2) == 0) {
            if (!strcmp(arg, "--mount-master")) {
                flags |= FLAG_MOUNT_MASTER;
            } else if (!strcmp(arg, "--preserve-environment")) {
                flags |= flag_preserve_env;
            } else if (!strcmp(arg, "--login")) {
                flags |= FLAG_LOGIN;
            } else if (!strcmp(arg, "--pty")) {
                flags |= FLAG_RAW_PTY;
            } else if (!strcmp(arg, "--help")) {
                print_usage();
                free(cmd_buf);
                return 0;
            } else if (!strcmp(arg, "--shell")) {
                if (i + 1 >= argc) { print_usage(); free(cmd_buf); return 2; }
                shell_path = argv[++i];
            } else if (!strncmp(arg, "--shell=", 8)) {
                shell_path = arg + 8;
            } else if (!strcmp(arg, "--command")) {
                if (i + 1 >= argc) { print_usage(); free(cmd_buf); return 2; }
                has_cmd = 1;
                cmd_buf = append_cmd_part(cmd_buf, argv[++i]);
                if (!cmd_buf) { return 2; }
            } else if (!strncmp(arg, "--command=", 10)) {
                has_cmd = 1;
                cmd_buf = append_cmd_part(cmd_buf, arg + 10);
                if (!cmd_buf) { return 2; }
            } else if (!strcmp(arg, "--context") || !strcmp(arg, "--group") || !strcmp(arg, "--supp-group")) {
                if (i + 1 >= argc) { print_usage(); free(cmd_buf); return 2; }
                i++;
            } else {
                print_usage();
                free(cmd_buf);
                return 2;
            }
            continue;
        }
        if (!opts_done && arg[0] == '-' && arg[1] != '\0') {
            if (!strcmp(arg, "-mm")) {
                flags |= FLAG_MOUNT_MASTER;
                continue;
            }
            for (const char *p = arg + 1; *p; p++) {
                if (*p == 'M') {
                    flags |= FLAG_MOUNT_MASTER;
                } else if (*p == 'm' || *p == 'p') {
                    flags |= flag_preserve_env;
                } else if (*p == 'l') {
                    flags |= FLAG_LOGIN;
                } else if (*p == 'h') {
                    print_usage();
                    free(cmd_buf);
                    return 0;
                } else if (*p == 'Z' || *p == 'g' || *p == 'G') {
                    if (p[1] != '\0') {
                        break;
                    } else if (i + 1 < argc) {
                        i++;
                        break;
                    } else {
                        print_usage();
                        free(cmd_buf);
                        return 2;
                    }
                } else if (*p == 's') {
                    if (p[1] != '\0') {
                        shell_path = p + 1;
                    } else if (i + 1 < argc) {
                        shell_path = argv[++i];
                    } else {
                        print_usage();
                        free(cmd_buf);
                        return 2;
                    }
                    break;
                } else if (*p == 'c') {
                    has_cmd = 1;
                    if (p[1] != '\0') {
                        cmd_buf = append_cmd_part(cmd_buf, p + 1);
                    } else if (i + 1 < argc) {
                        cmd_buf = append_cmd_part(cmd_buf, argv[++i]);
                    } else {
                        print_usage();
                        free(cmd_buf);
                        return 2;
                    }
                    if (!cmd_buf) return 2;
                    break;
                } else {
                    print_usage();
                    free(cmd_buf);
                    return 2;
                }
            }
            continue;
        }
        if (!strcmp(arg, "0") || !strcmp(arg, "root")) {
            continue;
        }
        print_usage();
        free(cmd_buf);
        return 2;
    }

    if (!shell_path[0] || shell_path[0] != '/' || strlen(shell_path) > 255) {
        fprintf(stderr, "su: invalid shell path\n");
        free(cmd_buf);
        return 2;
    }

    int fd = connect_daemon();
    if (fd < 0) {
        free(cmd_buf);
        return 127;
    }

    unsigned int wire_flags = flags & (FLAG_MOUNT_MASTER | FLAG_LOGIN | FLAG_RAW_PTY);
    int default_shell = strcmp(shell_path, "/system/bin/sh") == 0;

    if (has_cmd) {
        uint32_t len = (uint32_t)strlen(cmd_buf);
        if (wire_flags == 0 && default_shell) {
            char mode = 'F';
            xwrite(fd, &mode, 1);
            xwrite(fd, &len, sizeof(len));
            xwrite(fd, cmd_buf, len);
        } else {
            char mode = 'C';
            uint8_t fbyte = (uint8_t)wire_flags;
            uint32_t slen = (uint32_t)strlen(shell_path);
            xwrite(fd, &mode, 1);
            xwrite(fd, &fbyte, 1);
            xwrite(fd, &slen, sizeof(slen));
            xwrite(fd, shell_path, slen);
            xwrite(fd, &len, sizeof(len));
            xwrite(fd, cmd_buf, len);
        }
        free(cmd_buf);
        // Pass standard descriptors instead of serializing command output.
        char marker='D'; struct iovec iov={.iov_base=&marker,.iov_len=1};
        char control[CMSG_SPACE(3*sizeof(int))]={0};
        struct msghdr msg={.msg_iov=&iov,.msg_iovlen=1,.msg_control=control,.msg_controllen=sizeof(control)};
        struct cmsghdr *cm=CMSG_FIRSTHDR(&msg);
        cm->cmsg_level=SOL_SOCKET;cm->cmsg_type=SCM_RIGHTS;cm->cmsg_len=CMSG_LEN(3*sizeof(int));
        int fds[3]={0,1,2}; memcpy(CMSG_DATA(cm),fds,sizeof(fds));
        if(sendmsg(fd,&msg,0)!=1){perror("su: descriptors");close(fd);return 1;}
        int code=1;if(!read_full(fd,&code,sizeof(code)))code=1;
        close(fd);return code;
    }

    if (wire_flags == 0 && default_shell) {
        char mode = 'I';
        xwrite(fd, &mode, 1);
    } else {
        char mode = 'P';
        uint8_t fbyte = (uint8_t)wire_flags;
        uint32_t slen = (uint32_t)strlen(shell_path);
        xwrite(fd, &mode, 1);
        xwrite(fd, &fbyte, 1);
        xwrite(fd, &slen, sizeof(slen));
        xwrite(fd, shell_path, slen);
    }
    signal(SIGPIPE, SIG_IGN);
    const int signals[] = { SIGHUP, SIGINT, SIGTERM, SIGQUIT, SIGTSTP };
    struct sigaction previous[sizeof(signals) / sizeof(signals[0])];
    struct sigaction action = { .sa_handler = stop_relay };
    sigemptyset(&action.sa_mask);
    for (size_t i = 0; i < sizeof(signals) / sizeof(signals[0]); ++i)
        sigaction(signals[i], &action, &previous[i]);
    struct termios saved, raw;
    int changed = 0;
    int rc = 1;
    if (!(wire_flags & FLAG_RAW_PTY) && isatty(STDIN_FILENO)) {
        if (tcgetattr(STDIN_FILENO, &saved) != 0) goto terminal_done;
        raw = saved;
        cfmakeraw(&raw);
        if (tcsetattr(STDIN_FILENO, TCSANOW, &raw) != 0) goto terminal_done;
        changed = 1;
    }
    rc = pump_pair(STDIN_FILENO, STDOUT_FILENO, fd, 1);
terminal_done:
    if (changed) {
        int restored;
        do { restored = tcsetattr(STDIN_FILENO, TCSANOW, &saved); }
        while (restored < 0 && errno == EINTR);
        if (restored < 0) { perror("sux: restore terminal"); rc = 1; }
    }
    for (size_t i = 0; i < sizeof(signals) / sizeof(signals[0]); ++i)
        sigaction(signals[i], &previous[i], NULL);
    close(fd);
    return rc;
}

static void exec_command_client(int conn, const char *cmd, unsigned int flags, const char *shell_path) {
    char marker=0,control[CMSG_SPACE(3*sizeof(int))]={0};
    struct iovec iov={.iov_base=&marker,.iov_len=1};
    struct msghdr msg={.msg_iov=&iov,.msg_iovlen=1,.msg_control=control,.msg_controllen=sizeof(control)};
    if(recvmsg(conn,&msg,MSG_CMSG_CLOEXEC)!=1 || marker!='D' || (msg.msg_flags&MSG_CTRUNC))return;
    struct cmsghdr *cm=CMSG_FIRSTHDR(&msg);
    if(!cm || cm->cmsg_level!=SOL_SOCKET || cm->cmsg_type!=SCM_RIGHTS || cm->cmsg_len!=CMSG_LEN(3*sizeof(int)))return;
    int fds[3];memcpy(fds,CMSG_DATA(cm),sizeof(fds));
    pid_t pid = fork();
    if (pid == 0) {
        if (flags & FLAG_MOUNT_MASTER) enter_master_mount_ns();
        for(int i=0;i<3;i++){if(dup2(fds[i],i)<0)_exit(126);}
        for(int i=0;i<3;i++)if(fds[i]>2)close(fds[i]);
        close(conn);
        set_root_env();
        const char *sh = (shell_path && shell_path[0] == '/') ? shell_path : "/system/bin/sh";
        const char *arg0 = shell_basename(sh, (flags & FLAG_LOGIN) != 0);
        execl(sh, arg0, "-c", cmd, (char *)NULL);
        _exit(127);
    }
    for(int i=0;i<3;i++)close(fds[i]);
    int status = 0,code=1;
    if(pid>0){while(waitpid(pid,&status,0)<0&&errno==EINTR){} code=WIFEXITED(status)?WEXITSTATUS(status):128+WTERMSIG(status);}
    xwrite(conn,&code,sizeof(code));
}

static int open_pty_master(char *slave, size_t slave_len) {
    int master = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (master < 0) return -1;
    if (grantpt(master) != 0 || unlockpt(master) != 0) {
        close(master);
        return -1;
    }
    if (ptsname_r(master, slave, slave_len) != 0) {
        close(master);
        return -1;
    }
    return master;
}

static void exec_interactive_client(int conn, unsigned int flags, const char *shell_path) {
    char slave_name[128];
    int master = open_pty_master(slave_name, sizeof(slave_name));
    if (master < 0) {
        const char msg[] = "su daemon: failed to open pty\n";
        xwrite(conn, msg, sizeof(msg) - 1);
        return;
    }
    pid_t pid = fork();
    if (pid == 0) {
        if (flags & FLAG_MOUNT_MASTER) enter_master_mount_ns();
        setsid();
        int slave = open(slave_name, O_RDWR | O_NOCTTY);
        if (slave < 0) _exit(126);
        ioctl(slave, TIOCSCTTY, 0);
        if (flags & FLAG_RAW_PTY) {
            struct termios t;
            if (tcgetattr(slave, &t) == 0) {
                t.c_lflag &= ~(ECHO | ECHOE | ECHOK | ECHONL);
                t.c_lflag |= ICANON | ISIG;
                t.c_oflag &= ~ONLCR;
                (void)tcsetattr(slave, TCSANOW, &t);
            }
            (void)chdir("/data/local/tmp");
        }
        dup2(slave, STDIN_FILENO);
        dup2(slave, STDOUT_FILENO);
        dup2(slave, STDERR_FILENO);
        if (slave > STDERR_FILENO) close(slave);
        close(master);
        close(conn);
        set_root_env();
        if (flags & FLAG_RAW_PTY) {
            setenv("PS1", "", 1);
            setenv("PS2", "", 1);
            setenv("ENV", "/dev/null", 1);
        }
        const char *sh = (shell_path && shell_path[0] == '/') ? shell_path : "/system/bin/sh";
        const char *arg0 = shell_basename(sh, (flags & FLAG_LOGIN) != 0);
        execl(sh, arg0, "-i", (char *)NULL);
        _exit(127);
    }
    if (pid < 0) {
        close(master);
        return;
    }
    pump_pair(conn, conn, master, 0);
    close(master);
    kill(-pid, SIGHUP);
    kill(pid, SIGHUP);
    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {
    }
}

static void serve_one(int conn) {
    char mode = 0;
    if (!read_full(conn, &mode, 1)) return;
    if (mode == 'F') {
        uint32_t len = 0;
        if (!read_full(conn, &len, sizeof(len)) || len > 65536) return;
        char *cmd = calloc(1, (size_t)len + 1);
        if (!cmd) return;
        if (!read_full(conn, cmd, len)) { free(cmd); return; }
        exec_command_client(conn, cmd, 0, "/system/bin/sh");
        free(cmd);
    } else if (mode == 'C') {
        uint8_t flags = 0;
        uint32_t slen = 0, len = 0;
        if (!read_full(conn, &flags, 1)) return;
        if (!read_full(conn, &slen, sizeof(slen)) || slen == 0 || slen > 255) return;
        char shell[256] = {0};
        if (!read_full(conn, shell, slen) || shell[0] != '/') return;
        if (!read_full(conn, &len, sizeof(len)) || len > 65536) return;
        char *cmd = calloc(1, (size_t)len + 1);
        if (!cmd) return;
        if (!read_full(conn, cmd, len)) { free(cmd); return; }
        exec_command_client(conn, cmd, flags, shell);
        free(cmd);
    } else if (mode == 'I') {
        exec_interactive_client(conn, 0, "/system/bin/sh");
    } else if (mode == 'P') {
        uint8_t flags = 0;
        uint32_t slen = 0;
        if (!read_full(conn, &flags, 1)) return;
        if (!read_full(conn, &slen, sizeof(slen)) || slen == 0 || slen > 255) return;
        char shell[256] = {0};
        if (!read_full(conn, shell, slen) || shell[0] != '/') return;
        exec_interactive_client(conn, flags, shell);
    }
}

#include "app_root_auth.h"

static int daemon_main(void) {
    if(getuid()!=0)return 1;
    int lock=open(ROOT_DIR "/daemon.lock",O_CREAT|O_RDWR|O_NOFOLLOW|O_CLOEXEC,0600);
    if(lock<0 || flock(lock,LOCK_EX|LOCK_NB)!=0){perror("su daemon lock");return 1;}
    signal(SIGPIPE, SIG_IGN);
    set_root_env();

    /* The fake-cred child runs as u:r:kernel:s0. A socket created by that
     * context gets peer_sid=kernel, which u:r:shell:s0 cannot connectto under
     * SELinux enforcing. Set the socket-create context to a type the shell and
     * apps are allowed to connect to, so the su socket keeps working after the
     * app flips SELinux back to enforcing (Play Integrity). */
    {
        int sc = open("/proc/self/attr/sockcreate", O_WRONLY | O_CLOEXEC);
        if (sc >= 0) {
            const char *ctx = "u:r:iqoosu_appsu_socket:s0";
            if(write(sc,ctx,strlen(ctx))!=(ssize_t)strlen(ctx)){perror("socket context");return 1;}
            close(sc);
        } else {perror("socket context");return 1;}
    }

    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) { perror("socket"); return 1; }


    struct sockaddr_un sun;
    memset(&sun, 0, sizeof(sun));
    sun.sun_family = AF_UNIX;
    memcpy(sun.sun_path + 1, SOCK_PATH, sizeof(SOCK_PATH));
    if (bind(fd, (struct sockaddr *)&sun, sizeof(sun)) != 0) {
        perror("bind");
        return 1;
    }

    if (listen(fd, 16) != 0) { perror("listen"); return 1; }

    /* Fix the daemon's own identity: the fake cred's uid/gid word may be
     * rb-dirtied, but the daemon's cred is a real allocation here, so a
     * plain commit is safe. Workers then inherit a clean uid 0. */
    if (getuid() != 0 || getgid() != 0) {
        (void)setgroups(0, NULL);
        (void)setgid(0);
        (void)setuid(0);
    }
    fprintf(stderr, "su daemon uid=%d gid=%d\n", getuid(), getgid());

    fprintf(stderr, "su daemon ready pid=%d socket=%s uid=%d euid=%d\n",
            getpid(), SOCK_PATH, getuid(), geteuid());

    pid_t workers[32]={0};
    for (;;) {
        int count=0,slot=-1;
        for(int i=0;i<32;i++){
            if(workers[i]){
                pid_t r=waitpid(workers[i],NULL,WNOHANG);
                if(r==workers[i] || (r<0 && errno==ECHILD))workers[i]=0;
            }
            if(workers[i])count++;else slot=i;
        }
        struct pollfd incoming={.fd=fd,.events=POLLIN};
        if(poll(&incoming,1,1000)<=0)continue;
        int conn = accept4(fd, NULL, NULL, SOCK_CLOEXEC);
        if (conn < 0 && errno == EINTR) continue;
        if (conn < 0) { perror("accept"); sleep(1); continue; }
        struct ucred peer; socklen_t size=sizeof(peer);
        if(getsockopt(conn,SOL_SOCKET,SO_PEERCRED,&peer,&size)!=0 || size!=sizeof(peer)){close(conn);continue;}
        int is_auth = authorized(peer.uid);
        unsigned char ack = !is_auth ? 0 : (count < 32 ? 1 : 2);
        (void)send(conn,&ack,1,MSG_NOSIGNAL);
        if(ack != 1){close(conn);continue;}
        pid_t pid = fork();
        if (pid == 0) {
            close(fd); close(lock);
            struct timeval timeout={.tv_sec=10};
            setsockopt(conn,SOL_SOCKET,SO_RCVTIMEO,&timeout,sizeof(timeout));
            serve_one(conn);
            close(conn);
            _exit(0);
        }
        if(pid>0 && slot>=0)workers[slot]=pid;
        close(conn);
    }
}

int main(int argc, char **argv) {
    if(argc>=2 && !strcmp(argv[1],"--grant"))return grant_main(argc,argv);
    if(argc>=2 && !strcmp(argv[1],"--check"))return check_main(argc,argv);
    if(argc>=2 && !strcmp(argv[1],"--revoke"))return revoke_main(argc,argv);
    if (argc >= 2 && strcmp(argv[1], "--daemon") == 0) {
        return daemon_main();
    }
    if (argc >= 2 && (strcmp(argv[1], "--version") == 0 ||
                      strcmp(argv[1], "-V") == 0 || strcmp(argv[1], "-v") == 0)) {
        printf(!strcmp(argv[1],"-V")?"100\n":"IQOOSu app-root 1.0\n");
        return 0;
    }
    return client_main(argc, argv);
}
