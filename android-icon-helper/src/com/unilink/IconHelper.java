package com.unilink;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;

/**
 * 极轻 Android 助手（走 app_process 运行，无需在手机安装任何 APK）：
 * 1) 默认模式：提取 App 真实 96x96 图标与中文应用名 -> ICON\t<pkg>\t<label>\t<base64Png>
 * 2) --labels-only：仅提取中文应用名 -> LABEL\t<pkg>\t<label>\t
 * 3) --thumb <size> <path...>：手机端硬件解码并生成正方形 JPEG 缩略图 -> THUMB\t<path>\t<w>x<h>\t<base64Jpg>
 * 4) --set-clipboard <base64Utf8>：零安装写入系统剪贴板（支持中文/Emoji） -> CLIP_OK
 * 5) --get-clipboard：零安装读取当前系统剪贴板 -> CLIP\t<base64Utf8>
 */
public final class IconHelper {

    private static final int ICON_SIZE = 96;

    public static void main(String[] args) {
        if (args == null || args.length == 0) {
            return;
        }
        try {
            if ("--set-clipboard".equals(args[0])) {
                Looper.prepareMainLooper();
                String text = args.length > 1
                        ? new String(Base64.decode(args[1], Base64.DEFAULT), "UTF-8")
                        : "";
                setSystemClipboard(text);
                System.out.println("CLIP_OK");
                return;
            }
            if ("--get-clipboard".equals(args[0])) {
                Looper.prepareMainLooper();
                String cur = getSystemClipboard();
                String b64 = cur == null ? "" : Base64.encodeToString(cur.getBytes("UTF-8"), Base64.NO_WRAP);
                System.out.println("CLIP\t" + b64);
                return;
            }
            if ("--thumb".equals(args[0])) {
                int size = 200;
                int start = 1;
                if (args.length > 2) {
                    try {
                        size = Math.max(64, Math.min(480, Integer.parseInt(args[1])));
                        start = 2;
                    } catch (NumberFormatException ignored) {
                    }
                }
                for (int i = start; i < args.length; i++) {
                    dumpThumb(args[i], size);
                }
                return;
            }

            boolean labelsOnly = false;
            int startIdx = 0;
            if ("--labels-only".equals(args[0])) {
                labelsOnly = true;
                startIdx = 1;
            }
            Looper.prepareMainLooper();
            Context ctx = obtainSystemContext();
            if (ctx == null) {
                System.err.println("ERR: no system context");
                return;
            }
            PackageManager pm = ctx.getPackageManager();
            for (int i = startIdx; i < args.length; i++) {
                String pkg = args[i];
                if (pkg == null || pkg.isEmpty()) {
                    continue;
                }
                dumpOne(pm, pkg, labelsOnly);
            }
        } catch (Throwable t) {
            System.err.println("ERR: " + t);
        } finally {
            System.out.flush();
            System.exit(0);
        }
    }

    private static void dumpThumb(String path, int targetSize) {
        if (path == null || path.isEmpty()) {
            return;
        }
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int origW = bounds.outWidth;
            int origH = bounds.outHeight;
            if (origW <= 0 || origH <= 0) {
                return;
            }
            int sample = 1;
            int minSide = Math.min(origW, origH);
            while (minSide / (sample * 2) >= targetSize) {
                sample *= 2;
            }
            BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
            decodeOpts.inSampleSize = sample;
            Bitmap raw = BitmapFactory.decodeFile(path, decodeOpts);
            if (raw == null) {
                return;
            }
            Bitmap cropped = null;
            Bitmap scaled = null;
            try {
                int w = raw.getWidth();
                int h = raw.getHeight();
                int sq = Math.min(w, h);
                int x = (w - sq) / 2;
                int y = (h - sq) / 2;
                cropped = Bitmap.createBitmap(raw, x, y, sq, sq);
                scaled = Bitmap.createScaledBitmap(cropped, targetSize, targetSize, true);
                ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
                scaled.compress(Bitmap.CompressFormat.JPEG, 78, baos);
                String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                System.out.println("THUMB\t" + path + "\t" + origW + "x" + origH + "\t" + b64);
            } finally {
                if (scaled != null && scaled != cropped && scaled != raw) {
                    scaled.recycle();
                }
                if (cropped != null && cropped != raw) {
                    cropped.recycle();
                }
                raw.recycle();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void dumpOne(PackageManager pm, String pkg, boolean labelsOnly) {
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence rawLabel = pm.getApplicationLabel(ai);
            String label = rawLabel == null ? pkg : rawLabel.toString()
                    .replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
            if (labelsOnly) {
                System.out.println("LABEL\t" + pkg + "\t" + label + "\t");
                return;
            }
            String b64 = "";
            try {
                Drawable icon = pm.getApplicationIcon(ai);
                if (icon != null) {
                    Bitmap bmp = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888);
                    try {
                        Canvas canvas = new Canvas(bmp);
                        icon.setBounds(0, 0, ICON_SIZE, ICON_SIZE);
                        icon.draw(canvas);
                        ByteArrayOutputStream baos = new ByteArrayOutputStream(4096);
                        bmp.compress(Bitmap.CompressFormat.PNG, 90, baos);
                        b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                    } finally {
                        bmp.recycle();
                    }
                }
            } catch (Throwable ignored) {
            }
            System.out.println("ICON\t" + pkg + "\t" + label + "\t" + b64);
        } catch (Throwable ignored) {
        }
    }

    private static Object obtainIClipboard() throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        Method getSvc = sm.getDeclaredMethod("getService", String.class);
        Object binder = getSvc.invoke(null, "clipboard");
        if (binder == null) {
            throw new IllegalStateException("clipboard binder unavailable");
        }
        Class<?> stub = Class.forName("android.content.IClipboard$Stub");
        Method asIface = stub.getDeclaredMethod("asInterface", Class.forName("android.os.IBinder"));
        return asIface.invoke(null, binder);
    }

    private static void setSystemClipboard(String text) throws Exception {
        Object iclip = obtainIClipboard();
        Class<?> clipDataCls = Class.forName("android.content.ClipData");
        Method newPlain = clipDataCls.getDeclaredMethod("newPlainText", CharSequence.class, CharSequence.class);
        Object clip = newPlain.invoke(null, "unilink", text);
        Throwable lastErr = null;
        for (Method m : iclip.getClass().getMethods()) {
            if (!"setPrimaryClip".equals(m.getName())) continue;
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length == 0 || !pts[0].isAssignableFrom(clipDataCls)) continue;
            Object[] invokeArgs = new Object[pts.length];
            invokeArgs[0] = clip;
            boolean firstString = true;
            boolean supported = true;
            for (int i = 1; i < pts.length; i++) {
                if (pts[i] == String.class) {
                    invokeArgs[i] = firstString ? "com.android.shell" : null;
                    firstString = false;
                } else if (pts[i] == int.class) {
                    invokeArgs[i] = 0;
                } else if (pts[i] == boolean.class) {
                    invokeArgs[i] = false;
                } else {
                    supported = false;
                    break;
                }
            }
            if (!supported) continue;
            try {
                m.invoke(iclip, invokeArgs);
                return;
            } catch (Throwable t) {
                lastErr = t;
            }
        }
        throw new IllegalStateException("setPrimaryClip failed: " + lastErr);
    }

    private static String getSystemClipboard() throws Exception {
        Object iclip = obtainIClipboard();
        for (Method m : iclip.getClass().getMethods()) {
            if (!"getPrimaryClip".equals(m.getName())) continue;
            Class<?>[] pts = m.getParameterTypes();
            Object[] invokeArgs = new Object[pts.length];
            boolean firstString = true;
            boolean supported = true;
            for (int i = 0; i < pts.length; i++) {
                if (pts[i] == String.class) {
                    invokeArgs[i] = firstString ? "com.android.shell" : null;
                    firstString = false;
                } else if (pts[i] == int.class) {
                    invokeArgs[i] = 0;
                } else if (pts[i] == boolean.class) {
                    invokeArgs[i] = false;
                } else {
                    supported = false;
                    break;
                }
            }
            if (!supported) continue;
            try {
                Object clip = m.invoke(iclip, invokeArgs);
                if (clip == null) return "";
                Method getCount = clip.getClass().getMethod("getItemCount");
                int cnt = ((Integer) getCount.invoke(clip)).intValue();
                if (cnt <= 0) return "";
                Method getItemAt = clip.getClass().getMethod("getItemAt", int.class);
                Object item = getItemAt.invoke(clip, 0);
                if (item == null) return "";
                Method getText = item.getClass().getMethod("getText");
                Object txt = getText.invoke(item);
                return txt == null ? "" : txt.toString();
            } catch (Throwable ignored) {
            }
        }
        return "";
    }

    private static Context obtainSystemContext() throws Exception {
        Class<?> atClass = Class.forName("android.app.ActivityThread");
        Method systemMain = atClass.getDeclaredMethod("systemMain");
        systemMain.setAccessible(true);
        Object at = systemMain.invoke(null);
        Method getSysCtx = atClass.getDeclaredMethod("getSystemContext");
        getSysCtx.setAccessible(true);
        return (Context) getSysCtx.invoke(at);
    }
}
