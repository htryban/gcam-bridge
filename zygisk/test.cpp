// Harness: runs the real companion and app callbacks with a fake Zygisk. Usage: test <process name> [front]
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <cstdlib>
#include <unistd.h>
#include <fcntl.h>
#include <sys/socket.h>
#include <sys/wait.h>
#include <sys/mman.h>
#include <jni.h>
struct Abi { long version; void *impl; void (*onLoad)(void*,void*,JNIEnv*); };
extern "C" { void zygisk_module_entry(void *table, JNIEnv *env); void zygisk_companion_entry(int); }
static bool context(const char *ctx);
static long *abi; static int opts = -1, connects = 0, exempted = -1; static bool front;
static bool reg(void *, long *a) { abi = a; return true; }
static int connectCompanion(void *) { int s[2]; socketpair(AF_UNIX, SOCK_STREAM, 0, s); connects++; if (!fork()) { close(s[0]); zygisk_companion_entry(s[1]); _exit(0); } close(s[1]); bool ok = context("u:r:zygote:s0"); printf("  app side runs as zygote: %s\n", ok ? "yes" : "NO"); return s[0]; }
static void setOption(void *, int o) { opts = o; }
static int getModuleDir(void *) { return open(front ? "/data/local/tmp/gb/front" : "/data/local/tmp/gb", O_PATH | O_DIRECTORY); }
static uint32_t getFlags(void *) { return 0; }
static bool exemptFd(int fd) { exempted = fd; return true; }
static const char *chars(JNIEnv *, jstring s, jboolean *) { return (const char *) s; }
static int released; static void rel(JNIEnv *, jstring, const char *) { released++; }
static bool context(const char *ctx) { int f = open("/proc/self/attr/current", O_WRONLY); bool ok = write(f, ctx, strlen(ctx)) == (ssize_t) strlen(ctx); close(f); return ok; }
int real_main(int c, char **v);
int main(int c, char **v) {
    char *m = (char *) mmap(0, 65536, PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
    if (!fork()) { stdout = fmemopen(m, 65535, "w"); setvbuf(stdout, 0, _IONBF, 0); real_main(c, v); fflush(stdout); _exit(0); }
    wait(0); write(1, m, strlen(m));
}
int real_main(int c, char **v) {
    front = c > 2; printf("%s:\n", v[1]);
    void *table[16] = {}; // impl, registerModule, hookJni, pltHookRegister, exemptFd, pltHookCommit, connectCompanion, setOption, getModuleDir, getFlags
    table[0] = 0; table[1] = (void*) reg; table[4] = (void*) exemptFd; table[6] = (void*) connectCompanion; table[7] = (void*) setOption; table[8] = (void*) getModuleDir; table[9] = (void*) getFlags;
    JNINativeInterface_ f; memset(&f, 0, sizeof f); f.GetStringUTFChars = chars; f.ReleaseStringUTFChars = rel; JNIEnv env; env.functions = &f;
    zygisk_module_entry(table, &env); printf("  api version %ld\n", abi[0]);
    jstring nice = (jstring) v[1]; void *args[24] = {}; // AppSpecializeArgs: uid, gid, gids, runtime_flags, rlimits, mount_external, se_info, nice_name, ...
    args[7] = &nice;
    auto pre = (void (*)(void*, void*)) abi[2]; auto post = (void (*)(void*, const void*)) abi[3];
    pre((void*) abi[1], args); printf("  then as untrusted_app: %s\n", context("u:r:untrusted_app:s0:c181,c258,c512,c768") ? "yes" : "NO"); post((void*) abi[1], args);
    char p[512]; int n = readlink("/proc/self/fd/0", p, 511); p[n > 0 ? n : 0] = 0;
    char q[64] = "closed", l[512]; if (exempted >= 0) { sprintf(q, "/proc/self/fd/%d", exempted); n = readlink(q, l, 511); strcpy(q, n < 0 ? "closed" : "STILL OPEN"); }
    printf("  fd 0 -> %s\n  companion used %d times, unload requested %s, extra fds %s, strings balanced %s\n", p, connects, opts == 1 ? "yes" : "NO", q, released == 1 ? "yes" : "NO");
    while (wait(0) > 0); return 0; }
