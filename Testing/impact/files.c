// Loaded into every C++ and C# test (LD_PRELOAD): writes down which files the test reads, so that a change to one of
// them selects the test (native_tests.py). Linux only.
//
// One file per test, $TEST_FILES_DIR/<id>.rec, one line per path below $TEST_FILES_UNDER:
//   R opened for reading (a file or a folder)    W opened for writing    S only asked about    L a library it loaded
// <id>.cmd holds the test's command line. Programs the test starts write into the same file.
#define _GNU_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <link.h>
#include <stdarg.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <time.h>
#include <unistd.h>

enum { UNKNOWN, STARTING, ON, OFF };
static _Atomic int state;
static char record[PATH_MAX];
static char under[PATH_MAX];
static size_t under_length;
static _Atomic uint64_t written[1 << 14];   // what was noted already; a collision only repeats a line

static void append(const char* file, const char* text, size_t length) {
    long fd = syscall(SYS_openat, AT_FDCWD, file, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0644);
    if (fd < 0) return;
    if (syscall(SYS_write, fd, text, length) < 0) { /* a line less: nothing a test could do about it */ }
    syscall(SYS_close, fd);
}

static int ready(void) {
    int now = atomic_load(&state);
    if (now == ON) return 1;
    if (now != UNKNOWN || !atomic_compare_exchange_strong(&state, &now, STARTING)) return 0;
    const char* folder = getenv("TEST_FILES_DIR");
    const char* prefix = getenv("TEST_FILES_UNDER");
    if (!folder || !prefix || strcmp(program_invocation_short_name, "ctest") == 0) {
        atomic_store(&state, OFF);
        return 0;
    }
    snprintf(under, sizeof under, "%s", prefix);
    under_length = strlen(under);
    char id[64];
    const char* given = getenv("TEST_FILES_ID");
    if (given) {
        snprintf(id, sizeof id, "%s", given);
    } else {
        struct timespec t;
        clock_gettime(CLOCK_REALTIME, &t);
        snprintf(id, sizeof id, "%ld-%ld%09ld", (long)getpid(), (long)t.tv_sec, t.tv_nsec);
        setenv("TEST_FILES_ID", id, 1);
    }
    snprintf(record, sizeof record, "%s/%s.rec", folder, id);
    if (!given) {
        char name[PATH_MAX + 80], part[4096];
        snprintf(name, sizeof name, "%s/%s.cmd", folder, id);
        long fd = syscall(SYS_openat, AT_FDCWD, "/proc/self/cmdline", O_RDONLY | O_CLOEXEC, 0);
        for (long n; fd >= 0 && (n = syscall(SYS_read, fd, part, sizeof part)) > 0;) append(name, part, (size_t)n);
        if (fd >= 0) syscall(SYS_close, fd);
    }
    atomic_store(&state, ON);
    return 1;
}

static void note(char kind, int at, const char* path) {
    int kept = errno;
    char line[2 * PATH_MAX + 8], base[PATH_MAX] = "";
    if (path && *path && ready()) {
        if (*path != '/') {
            if (at == AT_FDCWD) {
                if (!getcwd(base, sizeof base)) base[0] = 0;
            } else {
                char link[48];
                snprintf(link, sizeof link, "/proc/self/fd/%d", at);
                ssize_t n = readlink(link, base, sizeof base - 1);
                base[n < 0 ? 0 : n] = 0;
            }
        }
        int n = snprintf(line, sizeof line, "%c %s%s%s\n", kind, base, *base ? "/" : "", path);
        if (n > 0 && (size_t)n < sizeof line && strncmp(line + 2, under, under_length) == 0) {
            uint64_t hash = 14695981039346656037u;
            for (int i = 0; i < n; i++) hash = (hash ^ (unsigned char)line[i]) * 1099511628211u;
            if (atomic_exchange(&written[hash % (1 << 14)], hash) != hash) append(record, line, (size_t)n);
        }
    }
    errno = kept;
}

static int each_library(struct dl_phdr_info* info, size_t size, void* data) {
    (void)size, (void)data;
    if (info->dlpi_name && *info->dlpi_name == '/') note('L', AT_FDCWD, info->dlpi_name);
    return 0;
}

__attribute__((constructor)) static void start(void) {
    char program[PATH_MAX];
    ssize_t n = readlink("/proc/self/exe", program, sizeof program - 1);
    if (n > 0) {
        program[n] = 0;
        note('L', AT_FDCWD, program);
    }
}

__attribute__((destructor)) static void finish(void) { dl_iterate_phdr(each_library, NULL); }

#define REAL(name)                                                       \
    static __typeof__(&name) real;                                       \
    if (!real) real = (__typeof__(&name))dlsym(RTLD_NEXT, #name)
#define WRITES(flags) (((flags) & O_ACCMODE) != O_RDONLY || ((flags) & (O_CREAT | O_TRUNC)))
#define MODE(flags)                                                      \
    mode_t mode = 0;                                                     \
    if (((flags) & O_CREAT) || ((flags) & O_TMPFILE) == O_TMPFILE) {     \
        va_list rest;                                                    \
        va_start(rest, flags);                                           \
        mode = va_arg(rest, mode_t);                                     \
        va_end(rest);                                                    \
    }

#define OPEN(name)                                                       \
    int name(const char* path, int flags, ...) {                         \
        MODE(flags)                                                      \
        REAL(name);                                                      \
        note(WRITES(flags) ? 'W' : 'R', AT_FDCWD, path);                 \
        return real(path, flags, mode);                                  \
    }
#define OPENAT(name)                                                     \
    int name(int at, const char* path, int flags, ...) {                 \
        MODE(flags)                                                      \
        REAL(name);                                                      \
        note(WRITES(flags) ? 'W' : 'R', at, path);                       \
        return real(at, path, flags, mode);                              \
    }
#define FOPEN(name)                                                      \
    FILE* name(const char* path, const char* how) {                      \
        REAL(name);                                                      \
        note(strpbrk(how, "wa+") ? 'W' : 'R', AT_FDCWD, path);           \
        return real(path, how);                                          \
    }
#define STAT(name, type)                                                 \
    int name(const char* path, struct type* out) {                       \
        REAL(name);                                                      \
        note('S', AT_FDCWD, path);                                       \
        return real(path, out);                                          \
    }
#define FSTATAT(name, type)                                              \
    int name(int at, const char* path, struct type* out, int flags) {    \
        REAL(name);                                                      \
        note('S', at, path);                                             \
        return real(at, path, out, flags);                               \
    }

OPEN(open)
OPEN(open64)
OPENAT(openat)
OPENAT(openat64)
FOPEN(fopen)
FOPEN(fopen64)
STAT(stat, stat)
STAT(stat64, stat64)
STAT(lstat, stat)
STAT(lstat64, stat64)
FSTATAT(fstatat, stat)
FSTATAT(fstatat64, stat64)

int statx(int at, const char* path, int flags, unsigned mask, struct statx* out) {
    REAL(statx);
    note('S', at, path);
    return real(at, path, flags, mask, out);
}

int access(const char* path, int mode) {
    REAL(access);
    note('S', AT_FDCWD, path);
    return real(path, mode);
}

DIR* opendir(const char* path) {
    REAL(opendir);
    note('R', AT_FDCWD, path);
    return real(path);
}

int dlclose(void* library) {   // a library that is gone at the end counts too
    REAL(dlclose);
    finish();
    return real(library);
}

void _exit(int status) {
    REAL(_exit);
    finish();
    real(status);
    __builtin_unreachable();
}
