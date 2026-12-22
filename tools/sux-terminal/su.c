/*
 * su - socket-based root provider.
 *
 * The exploit's "fake" child (full capabilities + kernel SID) execs this
 * binary with `--daemon`.  It binds a UNIX socket and, for every connection,
 * forks a child that execs /system/bin/sh as root.  The `su` client connects
 * to that socket instead of using a kernel driver syscall, so it is NOT
 * subject to the app-seccomp whitelist that blocks KernelSU's __NR_kernelsu.
 */
#define _GNU_SOURCE

#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

#ifndef SOCK_PATH
#define SOCK_PATH "/data/local/tmp/su.sock"
#endif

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
    snprintf(sun.sun_path, sizeof(sun.sun_path), "%s", SOCK_PATH);
    if (connect(fd, (struct sockaddr *)&sun, sizeof(sun)) != 0) {
        perror("su: connect daemon");
        close(fd);
        return -1;
    }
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

static int client_main(int argc, char **argv) {
    int fd = connect_daemon();
    if (fd < 0) return 127;

    if (argc >= 3 && strcmp(argv[1], "-c") == 0) {
        char mode = 'C';
        uint32_t len = (uint32_t)strlen(argv[2]);
        xwrite(fd, &mode, 1);
        xwrite(fd, &len, sizeof(len));
        xwrite(fd, argv[2], len);
        shutdown(fd, SHUT_WR);
        char buf[4096];
        for (;;) {
            ssize_t n = read(fd, buf, sizeof(buf));
            if (n < 0 && errno == EINTR) continue;
            if (n <= 0) break;
            xwrite(STDOUT_FILENO, buf, (size_t)n);
        }
        close(fd);
        return 0;
    }

    char mode = 'I';
    xwrite(fd, &mode, 1);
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
    if (isatty(STDIN_FILENO)) {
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

static void exec_command_client(int conn, const char *cmd) {
    pid_t pid = fork();
    if (pid == 0) {
        dup2(conn, STDIN_FILENO);
        dup2(conn, STDOUT_FILENO);
        dup2(conn, STDERR_FILENO);
        close(conn);
        set_root_env();
        execl("/system/bin/sh", "sh", "-c", cmd, (char *)NULL);
        _exit(127);
    }
    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {
    }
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

static void exec_interactive_client(int conn) {
    char slave_name[128];
    int master = open_pty_master(slave_name, sizeof(slave_name));
    if (master < 0) {
        const char msg[] = "su daemon: failed to open pty\n";
        xwrite(conn, msg, sizeof(msg) - 1);
        return;
    }
    pid_t pid = fork();
    if (pid == 0) {
        setsid();
        int slave = open(slave_name, O_RDWR | O_NOCTTY);
        if (slave < 0) _exit(126);
        ioctl(slave, TIOCSCTTY, 0);
        dup2(slave, STDIN_FILENO);
        dup2(slave, STDOUT_FILENO);
        dup2(slave, STDERR_FILENO);
        if (slave > STDERR_FILENO) close(slave);
        close(master);
        close(conn);
        set_root_env();
        execl("/system/bin/sh", "sh", "-i", (char *)NULL);
        _exit(127);
    }
    if (pid < 0) {
        close(master);
        return;
    }
    pump_pair(conn, conn, master, 0);
    close(master);
    kill(pid, SIGHUP);
    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {
    }
}

static void serve_one(int conn) {
    char mode = 0;
    if (!read_full(conn, &mode, 1)) return;
    if (mode == 'C') {
        uint32_t len = 0;
        if (!read_full(conn, &len, sizeof(len)) || len > 65536) return;
        char *cmd = calloc(1, (size_t)len + 1);
        if (!cmd) return;
        if (!read_full(conn, cmd, len)) { free(cmd); return; }
        exec_command_client(conn, cmd);
        free(cmd);
    } else if (mode == 'I') {
        exec_interactive_client(conn);
    }
}

static int daemon_main(void) {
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
            const char *ctx = "u:r:su:s0";
            (void)write(sc, ctx, strlen(ctx));
            close(sc);
        }
    }

    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) { perror("socket"); return 1; }

    unlink(SOCK_PATH);
    struct sockaddr_un sun;
    memset(&sun, 0, sizeof(sun));
    sun.sun_family = AF_UNIX;
    snprintf(sun.sun_path, sizeof(sun.sun_path), "%s", SOCK_PATH);
    if (bind(fd, (struct sockaddr *)&sun, sizeof(sun)) != 0) {
        perror("bind");
        return 1;
    }
    chmod(SOCK_PATH, 0666);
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

    for (;;) {
        int conn = accept4(fd, NULL, NULL, SOCK_CLOEXEC);
        if (conn < 0 && errno == EINTR) continue;
        if (conn < 0) { perror("accept"); sleep(1); continue; }
        pid_t pid = fork();
        if (pid == 0) {
            close(fd);
            serve_one(conn);
            close(conn);
            _exit(0);
        }
        close(conn);
        while (waitpid(-1, NULL, WNOHANG) > 0) {
        }
    }
}

int main(int argc, char **argv) {
    if (argc >= 2 && strcmp(argv[1], "--daemon") == 0) {
        return daemon_main();
    }
    if (argc >= 2 && (strcmp(argv[1], "--version") == 0 ||
                      strcmp(argv[1], "-V") == 0)) {
        printf("tempshell su (socket daemon)\n");
        return 0;
    }
    return client_main(argc, argv);
}
