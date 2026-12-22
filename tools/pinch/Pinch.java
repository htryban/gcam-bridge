import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;
import java.lang.reflect.Method;

/** app_process / Pinch cx cy startGap endGap moveMs holdMs : two-finger pinch, for tests. */
public class Pinch {
    static Object im; static Method inject; static long down;
    static void send(int action, float[] x, float[] y, int n) throws Exception {
        MotionEvent.PointerProperties[] p = new MotionEvent.PointerProperties[n]; MotionEvent.PointerCoords[] c = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; i++) { p[i] = new MotionEvent.PointerProperties(); p[i].id = i; p[i].toolType = MotionEvent.TOOL_TYPE_FINGER; c[i] = new MotionEvent.PointerCoords(); c[i].x = x[i]; c[i].y = y[i]; c[i].pressure = 1; c[i].size = 1; }
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, n, p, c, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        inject.invoke(im, e, 0);
    }
    public static void main(String[] a) throws Exception {
        float cx = Float.parseFloat(a[0]), cy = Float.parseFloat(a[1]), s = Float.parseFloat(a[2]), t = Float.parseFloat(a[3]); int move = Integer.parseInt(a[4]), hold = Integer.parseInt(a[5]);
        Class<?> g = Class.forName("android.hardware.input.InputManagerGlobal"); im = g.getMethod("getInstance").invoke(null); inject = g.getMethod("injectInputEvent", InputEvent.class, int.class);
        down = SystemClock.uptimeMillis(); float[] x = {cx - s, cx + s}, y = {cy - s, cy + s};
        send(MotionEvent.ACTION_DOWN, x, y, 1); send(MotionEvent.ACTION_POINTER_DOWN | 1 << 8, x, y, 2);
        for (int i = 0, n = move / 16; i <= n; i++) { float d = s + (t - s) * i / n; x[0] = cx - d; x[1] = cx + d; y[0] = cy - d; y[1] = cy + d; send(MotionEvent.ACTION_MOVE, x, y, 2); Thread.sleep(16); }
        Thread.sleep(hold); send(MotionEvent.ACTION_POINTER_UP | 1 << 8, x, y, 2); send(MotionEvent.ACTION_UP, x, y, 1);
    }
}
