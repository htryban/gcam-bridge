package com.trydent.gcambridge;

import android.util.Log;

import io.github.libxposed.api.XposedModule;

/**
 * Entry point: the Pixel Watch alias in Google Play services. Never scope this to the camera port itself: its
 * libpairipcore.so crashes in video mode when LSPosed is loaded. The port's own fixes are in the Zygisk module.
 */
public class Hook extends XposedModule {
    static final String TAG = "GCamBridge";
    /** BSG names every build after its version: com.android.MGC_9_7_047, com.android.MGC_9_8_102, ... */
    static final String PORT_PREFIX = "com.android.MGC_";
    static final String GMS = "com.google.android.gms";

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!param.isFirstPackage()) return;
        String pkg = param.getPackageName();
        try {
            if (pkg.equals(GMS)) new WatchAlias(this).install(param.getApplicationInfo(), param.getClassLoader());
        } catch (Throwable t) {
            log(Log.WARN, TAG, "install failed in " + pkg, t);
        }
    }

    void i(String s) {
        log(Log.INFO, TAG, s);
    }

    void w(String s, Throwable t) {
        log(Log.WARN, TAG, s, t);
    }
}
