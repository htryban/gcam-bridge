// GCam Bridge (camera half). Runs once while BSG's Google Camera port starts, then unloads itself.
//
// The port checks its own signature and silently blacks out photos (and drops its Tensor memory shim) if that fails. It finds
// its APK by taking the first /proc/self/fd entry whose path contains ".apk" and "base.apk". On Motorola foldables that is
// /vendor/overlay/moto_common_foldable_overlay_frameworks_base.apk, opened by zygote, so the genuine app fails its own check.
// Descriptor 0 is /dev/null in every app: pointing it at the app's real APK lets the unmodified check find the right file.
// An APK that really was tampered with still fails.
//
// Why not LSPosed: the port's libpairipcore.so crashes in video mode whenever LSPosed is loaded in the process.
//
// No libc: raw arm64 system calls only, so there is nothing to link and nothing left behind.
#include <stdint.h>
using dev_t = unsigned long;  // As in bionic, arm64.
using ino_t = unsigned long;
#include "zygisk.hpp"

using u64 = unsigned long;
static const char PREFIX[] = "com.android.MGC_";

static inline long sys(long n, long a = 0, long b = 0, long c = 0, long d = 0, long e = 0, long f = 0) {
    register long x8 asm("x8") = n, x0 asm("x0") = a, x1 asm("x1") = b, x2 asm("x2") = c, x3 asm("x3") = d, x4 asm("x4") = e, x5 asm("x5") = f;
    asm volatile("svc 0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4), "r"(x5) : "memory", "cc");
    return x0;
}
enum { DUP3 = 24, FACCESSAT = 48, OPENAT = 56, CLOSE = 57, PIPE2 = 59, GETDENTS64 = 61, READ = 63, WRITE = 64, PREAD = 67, PWRITE = 68, PPOLL = 73,
       EXIT_GROUP = 94, KILL = 129, CLONE = 220, EXECVE = 221, WAIT4 = 260 };
enum { CWD = -100, RDONLY = 0, RDWR = 2, DIRECTORY = 040000, NONBLOCK = 04000, CLOEXEC = 02000000, SIG_KILL = 9, SIG_CHLD = 17 };

extern "C" {
void *memcpy(void *d, const void *s, u64 n) { for (u64 i = 0; i < n; i++) ((volatile char *) d)[i] = ((const char *) s)[i]; return d; }
void *memset(void *d, int c, u64 n) { for (u64 i = 0; i < n; i++) ((volatile char *) d)[i] = (char) c; return d; }
void __cxa_pure_virtual() { sys(EXIT_GROUP, 1); }
}
static u64 len(const char *s) { u64 n = 0; while (s[n]) n++; return n; }
static bool starts(const char *s, const char *p) { while (*p) if (*s++ != *p++) return false; return true; }
static bool append(char *buf, u64 size, const char *s) {
    u64 n = len(buf), m = len(s);
    if (n + m + 1 > size) return false;
    memcpy(buf + n, s, m + 1);
    return true;
}

// ---- companion: a root process that can list /data/app
// It only answers with a path: SELinux doesn't let a process that is still in zygote's context receive an APK descriptor.
struct request { char pkg[120]; char front; };
struct reply { char path[512]; };

struct dirent64 { u64 ino; long off; unsigned short reclen; unsigned char type; char name[]; };
template<class F> static void eachEntry(const char *dir, F f) {
    int fd = (int) sys(OPENAT, CWD, (long) dir, RDONLY | DIRECTORY | CLOEXEC);
    if (fd < 0) return;
    alignas(8) char buf[4096];
    for (long n; (n = sys(GETDENTS64, fd, (long) buf, sizeof(buf))) > 0;)
        for (long p = 0; p < n;) {
            auto *e = (dirent64 *) (buf + p);
            p += e->reclen;
            if (e->name[0] != '.' && f(e->name)) { sys(CLOSE, fd); return; }
        }
    sys(CLOSE, fd);
}

/** Finds /data/app/~~x/<pkg>-y/base.apk; leaves the path empty if there is none. */
static void findApk(const char *pkg, reply &out) {
    char start[128] = "";
    if (!append(start, sizeof(start), pkg) || !append(start, sizeof(start), "-")) return;
    eachEntry("/data/app", [&](const char *outer) {
        if (!starts(outer, "~~")) return false;
        char dir[512] = "/data/app/";
        if (!append(dir, sizeof(dir), outer)) return false;
        bool found = false;
        eachEntry(dir, [&](const char *inner) {
            if (!starts(inner, start)) return false;
            found = append(dir, sizeof(dir), "/") && append(dir, sizeof(dir), inner) && append(dir, sizeof(dir), "/base.apk")
                    && sys(FACCESSAT, CWD, (long) dir, 0) == 0;
            return true;
        });
        if (found) memcpy(out.path, dir, sizeof(dir));
        return found;
    });
}

/** The device_state id (0 closed ... 4 opened), or -1. Gives up after half a second. */
static int foldState() {
    int p[2];
    if (sys(PIPE2, (long) p, CLOEXEC) < 0) return -1;
    long pid = sys(CLONE, SIG_CHLD);
    if (pid == 0) {
        sys(DUP3, p[1], 1, 0);
        const char *argv[] = {"cmd", "device_state", "print-state", nullptr}, *envp[] = {"PATH=/system/bin", nullptr};
        sys(EXECVE, (long) "/system/bin/cmd", (long) argv, (long) envp);
        sys(EXIT_GROUP, 1);
    }
    sys(CLOSE, p[1]);
    int state = -1;
    if (pid > 0) {
        struct { int fd; short events, revents; } wait{p[0], 1, 0};
        long timeout[2] = {0, 500000000};
        char out[16];
        if (sys(PPOLL, (long) &wait, 1, (long) timeout, 0, 8) == 1 && sys(READ, p[0], (long) out, sizeof(out)) >= 2 && out[0] >= '0' && out[0] <= '9' && out[1] == '\n')
            state = out[0] - '0';
        else
            sys(KILL, pid, SIG_KILL);
        sys(WAIT4, pid, 0, 0, 0);
    }
    sys(CLOSE, p[0]);
    return state;
}

/** Folded, camera "1" delivers the outer selfie camera's frames with the inner one's metadata; the outer camera's own id is 6. */
static void chooseFrontCamera(const char *pkg) {
    int state = foldState();
    if (state != 0 && state != 4) return;  // Only plainly closed or opened.
    char want = state == 0 ? '6' : '1', path[400] = "/data/data/";
    if (!append(path, sizeof(path), pkg) || !append(path, sizeof(path), "/shared_prefs/") || !append(path, sizeof(path), pkg)
            || !append(path, sizeof(path), "_preferences.xml")) return;
    int fd = (int) sys(OPENAT, CWD, (long) path, RDWR | CLOEXEC);
    if (fd < 0) return;
    static const char KEY[] = "name=\"active_cam_id_front_key\">";
    const int K = sizeof(KEY) - 1;
    char buf[4096];
    long base = 0;
    for (long n; (n = sys(PREAD, fd, (long) buf, sizeof(buf), base)) > K + 1; base += n - K - 1) {
        for (long i = 0; i + K + 1 < n; i++) {
            if (!starts(buf + i, KEY)) continue;
            // One digit replaces another in place, so the file stays valid whatever happens.
            if ((buf[i + K] == '1' || buf[i + K] == '6') && buf[i + K + 1] == '<' && buf[i + K] != want) sys(PWRITE, fd, (long) &want, 1, base + i + K);
            sys(CLOSE, fd);
            return;
        }
    }
    sys(CLOSE, fd);
}

static void companion(int sock) {
    request r;
    memset(&r, 0, sizeof(r));
    if (sys(READ, sock, (long) &r, sizeof(r)) != sizeof(r) || r.pkg[sizeof(r.pkg) - 1] || !starts(r.pkg, PREFIX)) return;
    for (const char *c = r.pkg; *c; c++) if (*c == '/') return;
    if (r.front) chooseFrontCamera(r.pkg);
    reply a;
    memset(&a, 0, sizeof(a));
    findApk(r.pkg, a);
    sys(WRITE, sock, (long) &a, sizeof(a));
}

// ---- in the app
// java/com/trydent/gcambridge/FoldLens.java, compiled to dex by build.sh.
asm(".section .rodata\n.balign 4\nfold_lens_dex: .incbin \"out/classes.dex\"\nfold_lens_dex_end:\n.previous");
extern "C" __attribute__((visibility("hidden"))) const signed char fold_lens_dex[], fold_lens_dex_end[];

/** Loads FoldLens from memory (ART makes its own copy, so this library can still unload) and starts it. */
static void startFoldLens(JNIEnv *env) {
    if (env->PushLocalFrame(16) != 0) { env->ExceptionClear(); return; }
    [&] {
        const int size = (int) (fold_lens_dex_end - fold_lens_dex);
        jbyteArray bytes = env->NewByteArray(size);
        if (!bytes) return;
        env->SetByteArrayRegion(bytes, 0, size, fold_lens_dex);
        jclass buffer = env->FindClass("java/nio/ByteBuffer"), loader = env->FindClass("java/lang/ClassLoader"),
                memory = env->FindClass("dalvik/system/InMemoryDexClassLoader");
        if (!buffer || !loader || !memory) return;
        jobject wrapped = env->CallStaticObjectMethod(buffer, env->GetStaticMethodID(buffer, "wrap", "([B)Ljava/nio/ByteBuffer;"), bytes);
        if (env->ExceptionCheck()) return;
        jobject parent = env->CallStaticObjectMethod(loader, env->GetStaticMethodID(loader, "getSystemClassLoader", "()Ljava/lang/ClassLoader;"));
        if (env->ExceptionCheck()) return;
        jobject dex = env->NewObject(memory, env->GetMethodID(memory, "<init>", "(Ljava/nio/ByteBuffer;Ljava/lang/ClassLoader;)V"), wrapped, parent);
        if (env->ExceptionCheck()) return;
        jstring name = env->NewStringUTF("com.trydent.gcambridge.FoldLens");
        auto cls = (jclass) env->CallObjectMethod(dex, env->GetMethodID(loader, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;"), name);
        if (env->ExceptionCheck()) return;
        jmethodID start = env->GetStaticMethodID(cls, "start", "()V");
        if (start) env->CallStaticVoidMethod(cls, start);
    }();
#ifdef TEST_ENTRY
    if (env->ExceptionCheck()) env->ExceptionDescribe();
#endif
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->PopLocalFrame(nullptr);
}

class GCamBridge : public zygisk::ModuleBase {
public:
    void onLoad(zygisk::Api *api, JNIEnv *env) override {
        this->api = api;
        this->env = env;
    }

    void preAppSpecialize(zygisk::AppSpecializeArgs *args) override {
        api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
        if (!args->nice_name) return;
        const char *name = env->GetStringUTFChars(args->nice_name, nullptr);
        if (!name) return;
        if (starts(name, PREFIX)) {
            request r;
            memset(&r, 0, sizeof(r));
            u64 n = 0;
            while (n < sizeof(r.pkg) - 1 && name[n] && name[n] != ':') r.pkg[n] = name[n], n++;
            int dir = api->getModuleDir();
            r.front = dir >= 0 && sys(FACCESSAT, dir, (long) "razr_front", 0) == 0;
            if (dir >= 0) sys(CLOSE, dir);
            foldLens = r.front && !name[n];  // Main process only.
            int sock = api->connectCompanion();
            if (sock >= 0) {
                if (sys(WRITE, sock, (long) &r, sizeof(r)) != sizeof(r) || sys(READ, sock, (long) &apk, sizeof(apk)) != sizeof(apk)
                        || apk.path[sizeof(apk.path) - 1]) apk.path[0] = 0;
                sys(CLOSE, sock);
            }
        }
        env->ReleaseStringUTFChars(args->nice_name, name);
    }

    void postAppSpecialize(const zygisk::AppSpecializeArgs *) override {
        if (foldLens) startFoldLens(env);
        if (!apk.path[0]) return;
        // Now in the app's own context, which may open its APK.
        int fd = (int) sys(OPENAT, CWD, (long) apk.path, RDONLY | CLOEXEC);
        if (fd < 0) return;
        sys(DUP3, fd, 0, 0);
        sys(CLOSE, fd);
    }

    void preServerSpecialize(zygisk::ServerSpecializeArgs *) override {
        api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
    }

private:
    zygisk::Api *api = nullptr;
    JNIEnv *env = nullptr;
    reply apk{};
    bool foldLens = false;
};

#ifdef TEST_ENTRY
extern "C" __attribute__((visibility("default"))) void gcam_test(JNIEnv *env) { startFoldLens(env); }
#endif

REGISTER_ZYGISK_MODULE(GCamBridge)
REGISTER_ZYGISK_COMPANION(companion)
