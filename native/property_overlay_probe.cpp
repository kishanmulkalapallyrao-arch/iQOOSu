// Isolated feasibility test. Never modifies the parent namespace or real properties.
#include <sys/mman.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <sys/system_properties.h>
#include <sys/wait.h>
#include <sys/xattr.h>
#include <sched.h>
#include <fcntl.h>
#include <unistd.h>
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <cstdint>
#include <string>
#include <vector>

static constexpr const char *KEY = "persist.sys.usb.config";
static std::string read_property(const prop_info *pi) {
    std::string result;
    __system_property_read_callback(pi, [](void *p, const char *, const char *v, uint32_t) {
        *static_cast<std::string *>(p) = v;
    }, &result);
    return result;
}
static int fail(const char *step) { fprintf(stderr, "%s: %s\n", step, strerror(errno)); return 1; }

int main() {
    const prop_info *pi = __system_property_find(KEY);
    if (!pi) { fprintf(stderr, "Property absent\n"); return 1; }
    std::string before = read_property(pi);
    pid_t child = fork();
    if (child < 0) return fail("fork");
    if (child == 0) {
        if (unshare(CLONE_NEWNS) || mount(nullptr, "/", nullptr, MS_REC | MS_PRIVATE, nullptr))
            _exit(fail("private namespace"));
        FILE *maps = fopen("/proc/self/maps", "re");
        if (!maps) _exit(fail("maps"));
        char line[4096], path[4096] = {};
        unsigned long start = 0, end = 0, offset = 0;
        bool found = false;
        while (fgets(line, sizeof(line), maps)) {
            char perms[5];
            if (sscanf(line, "%lx-%lx %4s %lx %*s %*s %4095s", &start, &end, perms, &offset, path) == 5 &&
                reinterpret_cast<uintptr_t>(pi) >= start && reinterpret_cast<uintptr_t>(pi) < end) {
                found = true; break;
            }
        }
        fclose(maps);
        if (!found || offset || strncmp(path, "/dev/__properties__/", 20)) {
            fprintf(stderr, "Unsupported property mapping\n"); _exit(1);
        }
        size_t size = end - start;
        size_t pos = reinterpret_cast<uintptr_t>(pi) - start;
        std::vector<unsigned char> data(size);
        memcpy(data.data(), reinterpret_cast<void *>(start), size);
        uint32_t magic, version, serial;
        memcpy(&magic, data.data()+8, 4); memcpy(&version, data.data()+12, 4);
        if (magic != 0x504f5250 || version != 0xfc6ed0ab || pos + 96 + strlen(KEY) + 1 > size ||
            strcmp(reinterpret_cast<char *>(data.data()+pos+96), KEY)) {
            fprintf(stderr, "Unsupported property ABI\n"); _exit(1);
        }
        memcpy(&serial, data.data()+pos, 4);
        if (serial & 0x10001) { fprintf(stderr, "Unstable or long property\n"); _exit(1); }
        // Test uses 'none': do not claim MTP is enabled when it is not.
        memset(data.data()+pos+4, 0, PROP_VALUE_MAX);
        memcpy(data.data()+pos+4, "none", 4);
        serial = (4u << 24) | ((serial + 2) & 0xfffffe);
        memcpy(data.data()+pos, &serial, 4);
        char tmp[] = "/dev/iqoosu-prop-probe-XXXXXX";
        int fd = mkstemp(tmp);
        if (fd < 0) _exit(fail("clone"));
        char label[256]; ssize_t label_size = getxattr(path, "security.selinux", label, sizeof(label));
        if (label_size <= 0) { unlink(tmp); _exit(fail("read property label")); }
        if (write(fd, data.data(), size) != static_cast<ssize_t>(size)) { unlink(tmp); _exit(fail("write clone")); }
        if (fsetxattr(fd, "security.selinux", label, label_size, 0)) { unlink(tmp); _exit(fail("label clone")); }
        if (fchmod(fd, 0444)) { unlink(tmp); _exit(fail("chmod clone")); }
        if (mount(tmp, path, nullptr, MS_BIND, nullptr)) { unlink(tmp); _exit(fail("bind clone")); }
        unlink(tmp);
        if (mount(nullptr, path, nullptr, MS_BIND | MS_REMOUNT | MS_RDONLY, nullptr)) _exit(fail("readonly clone"));
        if (mmap(reinterpret_cast<void *>(start), size, PROT_READ, MAP_SHARED | MAP_FIXED, fd, 0) == MAP_FAILED)
            _exit(fail("remap inherited property"));
        close(fd);
        std::string after = read_property(pi);
        printf("CACHED_NATIVE=%s\n", after.c_str()); fflush(stdout);
        pid_t reader = fork();
        if (reader < 0) _exit(fail("reader fork"));
        if (!reader) { execl("/system/bin/getprop", "getprop", KEY, nullptr); _exit(127); }
        int status = 0;
        if (waitpid(reader, &status, 0) != reader || status || after != "none") _exit(1);
        _exit(0);
    }
    int status = 0;
    if (waitpid(child, &status, 0) != child) return fail("wait");
    std::string after = read_property(pi);
    printf("PARENT_BEFORE=%s\nPARENT_AFTER=%s\nCHILD_STATUS=%d\n", before.c_str(), after.c_str(), status);
    return status || before != after;
}
