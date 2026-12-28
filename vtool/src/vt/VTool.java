package vt;

import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * VTool - dump a ContentProvider cursor while running as uid 0 via app_process.
 *
 * Why this exists:
 *   1. When a ContentProvider requires a signature/privileged permission, a plain
 *      adb shell (uid 2000) gets SecurityException. A root shell that is uid 0
 *      (e.g. produced by a temporary-root exploit) passes Android's
 *      checkComponentPermission() root special-case.
 *   2. That root shell usually has CapEff=0, so reading /data/data/<app> fails
 *      DAC. Talking to an exported/provider process through binder is the way in.
 *   3. `app_process` started from a minimal root-shell environment silently does
 *      nothing unless BOOTCLASSPATH and friends are imported (see docs/writeup.md).
 *
 * Output is deliberately written to /data/local/tmp/rootout (a world-writable
 * file created by adb shell beforehand) with append=true. Making root create a
 * file inside /data/local/tmp is usually impossible without CAP_DAC_OVERRIDE
 * because /data/local/tmp is owned by shell (0771).
 *
 * Usage (inside the root shell):
 *   . /data/local/tmp/rootenv.sh            # exports BOOTCLASSPATH etc.
 *   CLASSPATH=/data/local/tmp/vtool.jar \
 *     app_process /system/bin vt.VTool rawq 'content://authority/path' [selection]
 *
 * Build: see build.sh
 */
public class VTool {
    static PrintStream out;

    /** Build an AttributionSource for the current uid (constructor varies by API). */
    static Object makeAttr(int uid, String pkg) throws Exception {
        Class<?> ac = Class.forName("android.content.AttributionSource");
        for (Constructor<?> c : ac.getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 3 && p[0] == int.class && p[1] == String.class && p[2] == String.class) {
                c.setAccessible(true);
                return c.newInstance(uid, pkg, null);
            }
        }
        return null;
    }

    /** Content CLI "external" provider lookup: works from a non-app uid like 0. */
    static Object getProvider(String authority) throws Exception {
        Object am = Class.forName("android.app.ActivityManager")
                .getMethod("getService").invoke(null);
        Class<?> iam = Class.forName("android.app.IActivityManager");
        Class<?> ibinder = Class.forName("android.os.IBinder");
        Object token = Class.forName("android.os.Binder").getDeclaredConstructor().newInstance();
        Method m = iam.getMethod("getContentProviderExternal",
                String.class, int.class, ibinder, String.class);
        Object holder = m.invoke(am, authority, 0, token, "*cmd*");
        out.println("holder=" + holder);
        if (holder == null) return null;
        Field f = holder.getClass().getField("provider");
        return f.get(holder);
    }

    static void dumpCursor(Cursor c) {
        if (c == null) {
            out.println("NULL CURSOR");
            return;
        }
        try {
            out.println("count=" + c.getCount()
                    + " cols=" + java.util.Arrays.toString(c.getColumnNames()));
            int n = c.getColumnCount();
            while (c.moveToNext()) {
                StringBuilder sb = new StringBuilder("ROW");
                for (int i = 0; i < n; i++) {
                    sb.append(" | ").append(c.getColumnName(i))
                            .append("(t").append(c.getType(i)).append(")=");
                    try {
                        sb.append(c.getString(i));
                    } catch (Throwable t) {
                        sb.append("<").append(t).append(">");
                    }
                }
                out.println(sb.toString());
            }
        } catch (Throwable t) {
            out.println("DUMPERR " + t);
            t.printStackTrace(out);
        } finally {
            try { c.close(); } catch (Throwable ignored) {}
        }
    }

    public static void main(String[] args) {
        try {
            out = new PrintStream(new FileOutputStream("/data/local/tmp/rootout", true), true);
        } catch (Throwable t) {
            return;
        }
        try {
            if (args.length < 2) {
                out.println("usage: rawq <content-uri> [sql-selection]");
                return;
            }
            Uri uri = Uri.parse(args[1]);
            String sel = args.length > 2 ? args[2] : null;

            Object provider = getProvider(uri.getAuthority());
            out.println("provider=" + provider);
            if (provider == null) return;

            Class<?> ip = Class.forName("android.content.IContentProvider");
            Method qm = null;
            for (Method m : ip.getMethods()) {
                if (!m.getName().equals("query")) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 5
                        && p[0].getName().equals("android.content.AttributionSource")) {
                    qm = m;
                }
            }
            if (qm == null) {
                out.println("no modern IContentProvider.query(AttributionSource,...) method");
                return;
            }
            Object attr = makeAttr(android.os.Process.myUid(), "root");
            Bundle qa = null;
            if (sel != null) {
                qa = new Bundle();
                qa.putString("android:query-arg-sql-selection", sel);
            }
            Object cur = qm.invoke(provider, attr, uri, null, qa, null);
            out.println("cur=" + cur);
            dumpCursor((Cursor) cur);
        } catch (Throwable t) {
            out.println("ERR " + t);
            t.printStackTrace(out);
        }
    }
}
