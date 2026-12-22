package com.trydent.gcambridge;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Finds an obfuscated class by a string constant its toString() uses, by reading the APK's dex files directly. */
final class DexSearch {
    private DexSearch() {}

    static String classWithToStringConstant(String apk, String constant) throws Exception {
        try (ZipFile zip = new ZipFile(apk)) {
            Enumeration<? extends ZipEntry> e = zip.entries();
            while (e.hasMoreElements()) {
                ZipEntry entry = e.nextElement();
                if (!entry.getName().matches("classes\\d*\\.dex")) continue;
                byte[] bytes = new byte[(int) entry.getSize()];
                try (InputStream in = zip.getInputStream(entry)) {
                    int n = 0;
                    for (int r; n < bytes.length && (r = in.read(bytes, n, bytes.length - n)) > 0; ) n += r;
                }
                String name = search(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN), constant);
                if (name != null) return name;
            }
        }
        return null;
    }

    private static String search(ByteBuffer d, String constant) {
        int strings = d.getInt(0x38), stringOff = d.getInt(0x3c), typeOff = d.getInt(0x44), methodOff = d.getInt(0x5c);
        int classes = d.getInt(0x60), classOff = d.getInt(0x64);
        int wanted = find(d, stringOff, strings, constant), toString = find(d, stringOff, strings, "toString");
        if (wanted < 0 || toString < 0) return null;
        int[] p = new int[1];
        for (int c = 0; c < classes; c++) {
            int def = classOff + c * 32, data = d.getInt(def + 24);
            if (data == 0) continue;
            p[0] = data;
            int sf = uleb(d, p), inf = uleb(d, p), dm = uleb(d, p), vm = uleb(d, p);
            for (int i = 0; i < sf + inf; i++) {
                uleb(d, p);
                uleb(d, p);
            }
            for (int i = 0, idx = 0; i < dm + vm; i++) {
                idx = i == dm ? uleb(d, p) : idx + uleb(d, p);
                uleb(d, p);
                int code = uleb(d, p);
                if (i < dm || code == 0 || d.getInt(methodOff + idx * 8 + 4) != toString) continue;
                int insns = d.getInt(code + 12);
                for (int k = 0; k < insns; k++) {
                    int at = code + 16 + k * 2, op = d.get(at) & 0xff;
                    boolean hit = op == 0x1a && k + 1 < insns && (d.getShort(at + 2) & 0xffff) == wanted
                            || op == 0x1b && k + 2 < insns && d.getInt(at + 2) == wanted;
                    if (!hit) continue;
                    String t = string(d, stringOff, d.getInt(typeOff + d.getInt(def) * 4));
                    return t.substring(1, t.length() - 1).replace('/', '.');
                }
            }
        }
        return null;
    }

    /** Dex strings are sorted, and both names looked up here are ASCII, so a binary search works. */
    private static int find(ByteBuffer d, int stringOff, int count, String s) {
        int lo = 0, hi = count - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1, cmp = string(d, stringOff, mid).compareTo(s);
            if (cmp == 0) return mid;
            if (cmp < 0) lo = mid + 1;
            else hi = mid - 1;
        }
        return -1;
    }

    private static String string(ByteBuffer d, int stringOff, int index) {
        int[] p = {d.getInt(stringOff + index * 4)};
        uleb(d, p);
        int end = p[0];
        while (d.get(end) != 0) end++;
        return new String(d.array(), p[0], end - p[0], StandardCharsets.UTF_8);
    }

    private static int uleb(ByteBuffer d, int[] p) {
        int r = 0, s = 0, b;
        do {
            b = d.get(p[0]++);
            r |= (b & 0x7f) << s;
            s += 7;
        } while ((b & 0x80) != 0);
        return r;
    }
}
