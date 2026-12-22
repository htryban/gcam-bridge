package com.trydent.gcambridge;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.security.MessageDigest;

import io.github.libxposed.api.XposedInterface;

/**
 * The Wear Data Layer only connects apps that share a package name and signing certificate. The Pixel Watch's camera
 * remote is com.google.android.GoogleCamera signed by Google; the port is neither. Play services keeps each app's
 * identity in an AppKey(name on the wire, certificate SHA-1, local package) - the last field exists because the
 * Chinese Wear app has a different local name. This gives the port the same kind of alias.
 */
final class WatchAlias {
    private static final String WATCH_PACKAGE = "com.google.android.GoogleCamera";
    private static final String GOOGLE_SHA1 = "38918a453d07199354f8b19af05ec6562ced5788";
    /** Only builds really signed by BSG get the alias. */
    private static final String BSG_SHA1 = "a5760f2d57702e84f5c5346408a93d351e2d92de";

    /** Hidden Context flag; needs START_ACTIVITIES_FROM_BACKGROUND, which Play services has. */
    private static final long BIND_ALLOW_BACKGROUND_ACTIVITY_STARTS = 0x00100000L;

    private final Hook module;
    private volatile String port;
    private volatile long checkedAt;

    WatchAlias(Hook module) {
        this.module = module;
    }

    void install(ApplicationInfo gms, ClassLoader cl) throws Throwable {
        String process = Application.getProcessName();
        if (!process.equals("com.google.android.gms") && !process.equals("com.google.android.gms.persistent")) return;
        long t = System.nanoTime();
        String name = DexSearch.classWithToStringConstant(gms.sourceDir, "AppKey[");
        if (name == null) throw new ClassNotFoundException("no class prints \"AppKey[\" in " + gms.sourceDir);
        Constructor<?> key = cl.loadClass(name).getDeclaredConstructor(String.class, String.class, String.class);
        module.hook(key).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object[] a = chain.getArgs().toArray();
            String wire = (String) a[0], sha1 = (String) a[1], local = (String) a[2];
            boolean fromPort = local != null && local.startsWith(Hook.PORT_PREFIX) && BSG_SHA1.equals(sha1);
            boolean fromWatch = WATCH_PACKAGE.equals(wire) && (GOOGLE_SHA1.equals(sha1) || BSG_SHA1.equals(sha1));
            if (!fromPort && !fromWatch) return chain.proceed();
            String p = port();
            if (p == null || (fromPort && !p.equals(local))) return chain.proceed();
            return chain.proceed(new Object[]{WATCH_PACKAGE, GOOGLE_SHA1, p});
        });
        // Some code looks the app up by its name on the wire; answer with the port when the real app isn't there.
        for (Method m : Class.forName("android.app.ApplicationPackageManager").getDeclaredMethods()) {
            Class<?>[] types = m.getParameterTypes();
            if (types.length != 2 || types[0] != String.class) continue;
            if (!m.getName().equals("getPackageInfo") && !m.getName().equals("getApplicationInfo")) continue;
            module.hook(m).setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH).intercept(chain -> {
                Object[] a = chain.getArgs().toArray();
                if (!WATCH_PACKAGE.equals(a[0])) return chain.proceed();
                String p = port();
                if (p == null) return chain.proceed();
                a[0] = p;
                return chain.proceed(a);
            });
        }
        letWatchOpenCamera();
        module.i("watch alias installed in " + process + ": AppKey is " + name + ", found in "
                + (System.nanoTime() - t) / 1_000_000 + " ms");
    }

    /**
     * The watch's "open camera on phone" message makes the port start its own activity from a service, which Android blocks
     * for apps in the background. Play services may start activities from there and can pass that on to a service it binds.
     */
    private void letWatchOpenCamera() throws Throwable {
        for (Method m : Class.forName("android.app.ContextImpl").getDeclaredMethods()) {
            Class<?>[] types = m.getParameterTypes();
            if (!m.getName().equals("bindServiceCommon") || types.length < 3 || types[0] != Intent.class || types[2] != long.class) continue;
            module.hook(m).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object[] a = chain.getArgs().toArray();
                Intent i = (Intent) a[0];
                if (i == null || i.getComponent() == null || !i.getComponent().getPackageName().equals(port)) return chain.proceed();
                a[2] = (Long) a[2] | BIND_ALLOW_BACKGROUND_ACTIVITY_STARTS;
                return chain.proceed(a);
            });
        }
    }

    /** The installed port, or null if there is none or the real Google Camera is installed. Looked up at most once a minute. */
    private String port() {
        return fresh() ? port : lookUpPort();
    }

    private boolean fresh() {
        return checkedAt != 0 && android.os.SystemClock.elapsedRealtime() - checkedAt < 60_000;
    }

    private synchronized String lookUpPort() {
        if (fresh()) return port; // Another thread just did it.
        Context c = context();
        if (c == null) return port;
        String found = null;
        long version = -1;
        PackageManager pm = c.getPackageManager();
        for (PackageInfo p : pm.getInstalledPackages(PackageManager.GET_SIGNATURES)) {
            if (p.packageName.equals(WATCH_PACKAGE)) {
                found = null;
                break;
            }
            if (!p.packageName.startsWith(Hook.PORT_PREFIX) || !BSG_SHA1.equals(sha1(p.signatures))) continue;
            if (p.getLongVersionCode() > version) {
                version = p.getLongVersionCode();
                found = p.packageName;
            }
        }
        if (found != null && !found.equals(port)) module.i("watch camera remote -> " + found);
        port = found;
        checkedAt = android.os.SystemClock.elapsedRealtime();
        return found;
    }

    private static Context context() {
        try {
            return (Context) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String sha1(Signature[] s) {
        if (s == null || s.length == 0) return "";
        try {
            StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-1").digest(s[0].toByteArray())) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
