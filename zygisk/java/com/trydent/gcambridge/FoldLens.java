package com.trydent.gcambridge;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Follows the phone's fold state with the selfie camera: inner one ("1") when open, outer one ("6") when closed.
 * If a selfie camera is in use, it presses the app's own lens button, so the app does the switch itself. Otherwise it only
 * updates the saved choice, which the app reads the next time it opens the selfie camera. The other selfie lens is taken out
 * of the app's list (open, it faces away from the user), and with one lens left the app hides its selfie lens buttons.
 *
 * Also moves the rear lens buttons on the open screen: the app's layout puts its own zoom control at the edge there, but the
 * port's lens buttons stay in the middle of the picture. And keeps them from covering the zoom value. No hooks.
 */
public final class FoldLens implements Runnable, ComponentCallbacks, Application.ActivityLifecycleCallbacks {
    private static final String TAG = "GCamBridge";
    private static final String KEY = "active_cam_id_front_key", SIZE = "pref_camera_picturesize_front_key";
    private static final int SETTLE_MS = 700, RETRY_MS = 1000;

    private Application app;
    private Handler main;
    private Activity resumed;

    /** Called by the Zygisk module before the app exists, or by a test in a running app. */
    public static void start() {
        Thread t = new Thread(new FoldLens(), "FoldLens");
        t.setDaemon(true);
        t.start();
    }

    private final Runnable check = this::check;

    @Override
    public void run() {
        try {
            for (int i = 0; app == null && i < 3000; i++) {
                Thread.sleep(20);
                app = (Application) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
            }
            if (app == null) return;
            main = new Handler(Looper.getMainLooper());
            // The app exists before its onCreate runs, so this gets ahead of the first activity.
            main.postAtFrontOfQueue(() -> {
                app.registerComponentCallbacks(this);
                app.registerActivityLifecycleCallbacks(this);
            });
            Log.i(TAG, "following the fold state");
        } catch (Throwable t) {
            Log.w(TAG, "fold lens not started", t);
        }
    }

    private void schedule(long delay) {
        main.removeCallbacks(check);
        main.postDelayed(check, delay);
    }

    /** Both selfie lenses as the app found them: button name (an enum) -> CameraLens. */
    private Map<Object, Object> allFront;

    private boolean open() {
        return app.getResources().getConfiguration().smallestScreenWidthDp >= 600;
    }

    private View find(String id) {
        return resumed == null ? null : resumed.findViewById(app.getResources().getIdentifier(id, "id", app.getPackageName()));
    }

    @SuppressWarnings("unchecked")
    private void check() {
        try {
            watch();
            String want = open() ? "1" : "6";
            Class<?> scan = app.getClassLoader().loadClass("com.CameraLensesScan");
            Field list = scan.getField("sCameraLensFLoc");
            Map<Object, Object> front = (Map<Object, Object>) list.get(null);
            if (front == null) return; // No lens scan yet, so no camera either: onActivityResumed comes back.
            if (front.size() > 1) allFront = front;
            if (allFront == null) return;
            Object button = null, lens = null, active = scan.getField("sActiveCamIDValue").get(null);
            boolean selfie = false;
            for (Map.Entry<Object, Object> e : allFront.entrySet()) {
                Object id = e.getValue().getClass().getField("camera_id").get(e.getValue());
                if (want.equals(id)) {
                    button = e.getKey();
                    lens = e.getValue();
                }
                if (id.equals(active)) selfie = true;
            }
            if (button == null) return; // Not the lenses this was written for.
            Map<Object, Object> only = new LinkedHashMap<>();
            only.put(allFront.keySet().iterator().next(), lens);

            if (!selfie) {
                list.set(null, only);
                SharedPreferences prefs = app.getSharedPreferences(app.getPackageName() + "_preferences", Context.MODE_PRIVATE);
                if (want.equals(prefs.getString(KEY, null))) return;
                prefs.edit().putString(KEY, want).putString(SIZE, "").apply();
                Log.i(TAG, "selfie camera will be " + want);
                return;
            }
            View row = find("camera_lens_toggles");
            if (row == null) return; // onActivityResumed comes back.
            Method refresh = row.getClass().getMethod("initButtons");
            if (!want.equals(active)) {
                boolean recording = !app.getSystemService(AudioManager.class).getActiveRecordingConfigurations().isEmpty();
                if (recording || scan.getField("sWait").getBoolean(null)) {
                    schedule(RETRY_MS);
                    return;
                }
                list.set(null, allFront); // The app needs both buttons for the switch itself.
                refresh.invoke(row);
                View v = find(((Enum<?>) button).name());
                Log.i(TAG, "selfie camera " + active + " -> " + want);
                if (v != null) v.performClick();
            }
            list.set(null, only);
            refresh.invoke(row);
        } catch (Throwable t) {
            Log.w(TAG, "fold lens check failed", t);
        }
    }

    private View row, buttons, modes, ruler;
    private final ViewTreeObserver.OnPreDrawListener onDraw = () -> {
        place();
        return true;
    };

    /** Follows the lens buttons of the activity on screen. Runs only when the app redraws its controls anyway. */
    private void watch() {
        View now = find("camera_lens_toggles");
        if (now == null || now == row) return;
        if (row != null) row.getViewTreeObserver().removeOnPreDrawListener(onDraw);
        row = now;
        buttons = find("controls_lens_toggles");
        modes = find("mode_switcher");
        ruler = find("zoom_ruler_slider");
        row.getViewTreeObserver().addOnPreDrawListener(onDraw);
        row.invalidate();
    }

    /**
     * Open screen: lens buttons just above the mode names, centred on them. Outer screen: where the app puts them, but out of
     * the way while the zoom slider is up, because it shows the zoom value in the same place. (The app hides them then too,
     * but the port shows them again on every layout pass.)
     */
    private void place() {
        try {
            if (row == null || !(buttons instanceof ViewGroup)) return;
            View strip = ((ViewGroup) buttons).getChildCount() > 0 ? ((ViewGroup) buttons).getChildAt(0) : buttons;
            float x = 0, y = 0;
            if (!open()) {
                if (ruler != null && ruler.isShown()) x = -2 * row.getRootView().getWidth();
            } else if (modes != null && strip.getHeight() > 0 && modes.getWidth() > modes.getHeight()) {
                int[] s = new int[2], m = new int[2];
                strip.getLocationInWindow(s);
                modes.getLocationInWindow(m);
                float gap = 16 * row.getResources().getDisplayMetrics().density;
                x = row.getTranslationX() + (m[0] + modes.getWidth() / 2f) - (s[0] + strip.getWidth() / 2f);
                y = row.getTranslationY() + (m[1] - gap - strip.getHeight()) - s[1];
            }
            if (Math.abs(row.getTranslationX() - x) > 1) row.setTranslationX(x);
            if (Math.abs(row.getTranslationY() - y) > 1) row.setTranslationY(y);
        } catch (Throwable t) {
            Log.w(TAG, "lens buttons not placed", t);
            row.getViewTreeObserver().removeOnPreDrawListener(onDraw);
        }
    }

    @Override public void onConfigurationChanged(Configuration c) { schedule(SETTLE_MS); }
    @Override public void onActivityResumed(Activity a) { resumed = a; schedule(SETTLE_MS); }
    @Override public void onActivityPaused(Activity a) { if (resumed == a) resumed = null; }
    @Override public void onLowMemory() {}
    @Override public void onActivityCreated(Activity a, Bundle b) {}
    @Override public void onActivityStarted(Activity a) {}
    @Override public void onActivityStopped(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    @Override public void onActivityDestroyed(Activity a) {}
}
