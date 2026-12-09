package io.github.shellmind;

import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.system.Os;
import android.util.Base64;
import android.view.Display;
import android.view.Surface;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 运行在 Shizuku/Shell 高权限进程 (uid=2000 或 uid=0) 内的服务端：
 * 1. 执行超时安全隔离的原生 shell 命令；
 * 2. 创建并维护纯内存离屏 VirtualDisplay + ImageReader，支持主屏零打扰的后台 App 运行与 10ms 截帧。
 */
public class ShellUserService extends IShellService.Stub {

    private static final int MAX_IPC_CHARS = 48000;

    private static volatile Context sCachedBaseContext;
    private static volatile String sContextInitDiag = "";

    private final Object bgLock = new Object();
    private VirtualDisplay bgDisplay;
    private ImageReader bgReader;
    private HandlerThread bgThread;
    private Handler bgHandler;
    private volatile int bgDisplayId = -1;
    private volatile boolean bgDisplayPublic = false;
    private volatile boolean bgPublicUnavailableOnRom = false;
    private int bgWidth = 720;
    private int bgHeight = 1600;
    private volatile byte[] latestJpegBytes;
    private volatile long lastEncodeMs = 0L;
    private volatile String bgDiag = "uninitialized";

    public ShellUserService() {
    }

    public ShellUserService(Context context) {
    }

    @Override
    public void destroy() {
        releaseBgDisplay();
        System.exit(0);
    }

    @Override
    public String execCommand(String cmd, int timeoutSec) {
        return runLocalProcess(new String[]{"/system/bin/sh", "-c", cmd}, timeoutSec > 0 ? timeoutSec : 45);
    }

    /**
     * Ordered VirtualDisplay flag tiers: try PUBLIC virtual display modes first (including
     * clean AOSP public tiers without restricted/trusted flags) before falling back to PRIVATE.
     */
    static int[] getVirtualDisplayFlagTiers() {
        return new int[]{
                1 | 8 | 64 | 128 | 256 | 1024, // PUBLIC | OWN_CONTENT_ONLY | SUPPORTS_TOUCH | ROTATES | DESTROY_ON_REMOVAL | TRUSTED
                1 | 8 | 64 | 256,              // PUBLIC | OWN_CONTENT_ONLY | SUPPORTS_TOUCH | DESTROY_ON_REMOVAL
                1 | 8 | 256,                   // PUBLIC | OWN_CONTENT_ONLY | DESTROY_ON_REMOVAL
                1 | 8,                         // PUBLIC | OWN_CONTENT_ONLY
                1,                             // VIRTUAL_DISPLAY_FLAG_PUBLIC
                8 | 256                        // private last-resort fallback
        };
    }

    public boolean isBgDisplayPublic() {
        return bgDisplay != null && bgDisplayId > 0 && bgDisplayPublic;
    }

    @Override
    public int ensureBgDisplay(int width, int height, int dpi) {
        synchronized (bgLock) {
            int reqW = width > 240 ? Math.min(1440, width) : 720;
            int reqH = height > 320 ? Math.min(3200, height) : 1600;
            int reqDpi = dpi >= 120 ? Math.min(640, dpi) : 320;
            if (bgDisplay != null && bgDisplayId > 0 && reqW == bgWidth && reqH == bgHeight
                    && (bgDisplayPublic || bgPublicUnavailableOnRom)) {
                return bgDisplayId;
            }
            releaseBgDisplay();
            bgPublicUnavailableOnRom = false;

            try {
                exemptHiddenApisQuietly();
                Context sysCtx = resolvePrivilegedShellContext();
                if (sysCtx == null) {
                    bgDiag = "no_system_context" + (sContextInitDiag.isEmpty() ? "" : (": " + sContextInitDiag));
                    return -1;
                }

                bgThread = new HandlerThread("sm_bg_vd");
                bgThread.start();
                bgHandler = new Handler(bgThread.getLooper());
                bgWidth = reqW;
                bgHeight = reqH;
                latestJpegBytes = null;

                bgReader = ImageReader.newInstance(reqW, reqH, PixelFormat.RGBA_8888, 2);
                bgReader.setOnImageAvailableListener(reader -> {
                    Image img = null;
                    try {
                        img = reader.acquireLatestImage();
                        if (img == null) return;
                        long now = System.currentTimeMillis();
                        if (now - lastEncodeMs < 220L && latestJpegBytes != null) {
                            return;
                        }
                        byte[] encoded = imageToScaledJpeg(img, 1024, 76);
                        if (encoded != null && encoded.length > 0) {
                            latestJpegBytes = encoded;
                            lastEncodeMs = now;
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (img != null) {
                            try { img.close(); } catch (Throwable ignored) {}
                        }
                    }
                }, bgHandler);

                Surface surface = bgReader.getSurface();
                int[] flagTiers = getVirtualDisplayFlagTiers();

                StringBuilder errs = new StringBuilder();
                for (int t = 0; t < flagTiers.length; t++) {
                    int flags = flagTiers[t];
                    bgDisplay = tryCreateVirtualDisplayViaDmg(sysCtx, reqW, reqH, reqDpi, surface, flags, bgHandler, errs);
                    if (bgDisplay == null) {
                        bgDisplay = tryCreateVirtualDisplayViaDm(sysCtx, reqW, reqH, reqDpi, surface, flags, bgHandler, errs);
                    }
                    if (bgDisplay != null) {
                        Display d = bgDisplay.getDisplay();
                        bgDisplayId = d != null ? d.getDisplayId() : -1;
                        if (bgDisplayId > 0) {
                            int dispFlags = d.getFlags();
                            boolean isPub = (dispFlags & Display.FLAG_PRIVATE) == 0;
                            bgDisplayPublic = isPub;
                            bgPublicUnavailableOnRom = !isPub;
                            bgDiag = "ok tier=" + (t + 1) + " flags=" + flags + " id=" + bgDisplayId
                                    + " public=" + isPub + " dispFlags=" + dispFlags;
                            return bgDisplayId;
                        }
                        try { bgDisplay.release(); } catch (Throwable ignored) {}
                        bgDisplay = null;
                    }
                }
                bgDiag = "create_failed"
                        + (sContextInitDiag.isEmpty() ? "" : (" [ctx=" + sContextInitDiag + "]"))
                        + ": " + errs;
                releaseBgDisplay();
                return -1;
            } catch (Throwable e) {
                bgDiag = "exception: " + e.getMessage();
                releaseBgDisplay();
                return -1;
            }
        }
    }

    @Override
    public int getActiveBgDisplayId() {
        return bgDisplay != null ? bgDisplayId : -1;
    }

    @Override
    public String captureBgDisplayJpegBase64(int maxSide, int quality) {
        int clampedSide = maxSide > 128 ? Math.min(1440, maxSide) : 1024;
        int clampedQ = quality >= 30 ? Math.min(95, quality) : 76;

        byte[] cached = latestJpegBytes;
        long ageMs = System.currentTimeMillis() - lastEncodeMs;
        if (cached != null && cached.length > 0 && clampedSide >= 1024 && ageMs < 180L) {
            return Base64.encodeToString(cached, Base64.NO_WRAP);
        }

        ImageReader r = bgReader;
        if (r != null && (cached == null || cached.length == 0 || ageMs >= 180L || clampedSide < 1024)) {
            Image img = null;
            try {
                img = r.acquireLatestImage();
                if (img != null) {
                    byte[] fresh = imageToScaledJpeg(img, clampedSide, clampedQ);
                    if (fresh != null && fresh.length > 0) {
                        latestJpegBytes = fresh;
                        lastEncodeMs = System.currentTimeMillis();
                        return Base64.encodeToString(fresh, Base64.NO_WRAP);
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (img != null) {
                    try { img.close(); } catch (Throwable ignored) {}
                }
            }
        }

        if (cached != null && cached.length > 0) {
            return Base64.encodeToString(cached, Base64.NO_WRAP);
        }

        int did = bgDisplayId;
        if (did > 0) {
            return screencapDisplayFallback(did, clampedSide, clampedQ);
        }
        return "";
    }

    @Override
    public void releaseBgDisplay() {
        synchronized (bgLock) {
            bgDisplayId = -1;
            bgDisplayPublic = false;
            bgPublicUnavailableOnRom = false;
            latestJpegBytes = null;
            if (bgDisplay != null) {
                try { bgDisplay.release(); } catch (Throwable ignored) {}
                bgDisplay = null;
            }
            if (bgReader != null) {
                try { bgReader.close(); } catch (Throwable ignored) {}
                bgReader = null;
            }
            if (bgThread != null) {
                try { bgThread.quitSafely(); } catch (Throwable ignored) {}
                bgThread = null;
                bgHandler = null;
            }
        }
    }

    @Override
    public String getBgDisplayDiag() {
        return bgDiag;
    }

    @Override
    public int getBgDisplayWidth() {
        return bgWidth;
    }

    @Override
    public int getBgDisplayHeight() {
        return bgHeight;
    }

    private static void exemptHiddenApisQuietly() {
        try {
            Class<?> vm = Class.forName("dalvik.system.VMRuntime");
            Object rt = vm.getDeclaredMethod("getRuntime").invoke(null);
            vm.getDeclaredMethod("setHiddenApiExemptions", String[].class).invoke(rt, new Object[]{new String[]{"L"}});
        } catch (Throwable ignored) {}
    }

    public static void prewarmSystemContextOnMainLooper() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            initBaseContextDirect();
        }
    }

    public static String getContextInitStatus() {
        Context base = sCachedBaseContext;
        if (base != null) {
            try {
                return "ok:" + base.getPackageName();
            } catch (Throwable t) {
                return "ok";
            }
        }
        String diag = sContextInitDiag;
        return (diag != null && !diag.isEmpty()) ? diag : "uninitialized";
    }

    private static void initBaseContextDirect() {
        if (sCachedBaseContext != null) return;
        StringBuilder diag = new StringBuilder();
        Context found = null;
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            try {
                found = (Context) at.getMethod("currentApplication").invoke(null);
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                diag.append("curApp:").append(cause.getClass().getSimpleName())
                        .append(":").append(cause.getMessage()).append("; ");
            }
            if (found == null) {
                try {
                    Object thread = at.getMethod("systemMain").invoke(null);
                    if (thread != null) {
                        found = (Context) at.getMethod("getSystemContext").invoke(thread);
                    }
                } catch (Throwable t) {
                    Throwable cause = t.getCause() != null ? t.getCause() : t;
                    diag.append("sysMain:").append(cause.getClass().getSimpleName())
                            .append(":").append(cause.getMessage()).append("; ");
                }
            }
        } catch (Throwable t) {
            diag.append("at:").append(t.getClass().getSimpleName())
                    .append(":").append(t.getMessage()).append("; ");
        }
        if (found != null) {
            sCachedBaseContext = found;
            sContextInitDiag = "";
        } else if (diag.length() > 0) {
            sContextInitDiag = diag.toString().trim();
        } else {
            sContextInitDiag = "null_system_context";
        }
    }

    private static Context resolvePrivilegedShellContext() {
        if (sCachedBaseContext == null) {
            Looper mainLooper = Looper.getMainLooper();
            if (Looper.myLooper() == mainLooper) {
                initBaseContextDirect();
            } else if (mainLooper != null) {
                CountDownLatch latch = new CountDownLatch(1);
                new Handler(mainLooper).post(() -> {
                    try {
                        initBaseContextDirect();
                    } finally {
                        latch.countDown();
                    }
                });
                try {
                    latch.await(2000L, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        Context base = sCachedBaseContext;
        final int uid = Os.getuid();
        final String shellPkg = uid == 2000
                ? "com.android.shell"
                : (base != null ? base.getPackageName() : (uid == 0 ? "android" : "io.github.shellmind"));

        if (base == null) {
            return new ContextWrapper(null) {
                @Override
                public String getPackageName() {
                    return shellPkg;
                }

                @Override
                public String getOpPackageName() {
                    return shellPkg;
                }

                @Override
                public AttributionSource getAttributionSource() {
                    if (Build.VERSION.SDK_INT >= 31) {
                        return new AttributionSource.Builder(uid).setPackageName(shellPkg).build();
                    }
                    return null;
                }

                @Override
                public Looper getMainLooper() {
                    return Looper.getMainLooper();
                }

                @Override
                public Object getSystemService(String name) {
                    return null;
                }
            };
        }

        return new ContextWrapper(base) {
            @Override
            public String getPackageName() {
                return shellPkg;
            }

            @Override
            public String getOpPackageName() {
                return shellPkg;
            }

            @Override
            public AttributionSource getAttributionSource() {
                if (Build.VERSION.SDK_INT >= 31) {
                    return new AttributionSource.Builder(uid).setPackageName(shellPkg).build();
                }
                return super.getAttributionSource();
            }
        };
    }

    private static VirtualDisplay tryCreateVirtualDisplayViaDmg(
            Context ctx, int w, int h, int dpi, Surface surface, int flags, Handler handler, StringBuilder errs) {
        try {
            Class<?> dmgCls = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Object dmg = dmgCls.getMethod("getInstance").invoke(null);
            Class<?> cfgCls = Class.forName("android.hardware.display.VirtualDisplayConfig");
            Class<?> bldCls = Class.forName("android.hardware.display.VirtualDisplayConfig$Builder");
            Constructor<?> ctor = bldCls.getConstructor(String.class, int.class, int.class, int.class);
            Object builder = ctor.newInstance("shellmind_bg", w, h, dpi);
            bldCls.getMethod("setFlags", int.class).invoke(builder, flags);
            bldCls.getMethod("setSurface", Surface.class).invoke(builder, surface);
            Object cfg = bldCls.getMethod("build").invoke(builder);

            for (Method m : dmgCls.getMethods()) {
                if (!"createVirtualDisplay".equals(m.getName())) continue;
                Class<?>[] pts = m.getParameterTypes();
                boolean hasCfg = false;
                for (Class<?> pt : pts) {
                    if (pt.equals(cfgCls)) { hasCfg = true; break; }
                }
                if (!hasCfg || pts.length < 3 || !pts[0].equals(Context.class)) continue;
                Object[] args = new Object[pts.length];
                for (int i = 0; i < pts.length; i++) {
                    if (pts[i].equals(Context.class)) args[i] = ctx;
                    else if (pts[i].equals(cfgCls)) args[i] = cfg;
                    else if (pts[i].equals(Handler.class)) args[i] = handler;
                    else args[i] = null;
                }
                Object vd = m.invoke(dmg, args);
                if (vd instanceof VirtualDisplay) return (VirtualDisplay) vd;
            }
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            errs.append("[dmg flags=").append(flags).append(": ").append(cause.getMessage()).append("] ");
        }
        return null;
    }

    private static VirtualDisplay tryCreateVirtualDisplayViaDm(
            Context ctx, int w, int h, int dpi, Surface surface, int flags, Handler handler, StringBuilder errs) {
        try {
            DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            if (dm == null) return null;
            return dm.createVirtualDisplay("shellmind_bg", w, h, dpi, surface, flags, null, handler);
        } catch (Throwable t) {
            errs.append("[dm flags=").append(flags).append(": ").append(t.getMessage()).append("] ");
            return null;
        }
    }

    private static byte[] imageToScaledJpeg(Image img, int maxSide, int quality) {
        Image.Plane[] planes = img.getPlanes();
        if (planes == null || planes.length == 0) return null;
        int w = img.getWidth();
        int h = img.getHeight();
        int pixelStride = planes[0].getPixelStride();
        int rowStride = planes[0].getRowStride();
        int rowPadding = rowStride - pixelStride * w;
        int bmpW = w + Math.max(0, rowPadding / Math.max(1, pixelStride));
        ByteBuffer buf = planes[0].getBuffer();
        buf.rewind();

        Bitmap raw = Bitmap.createBitmap(bmpW, h, Bitmap.Config.ARGB_8888);
        raw.copyPixelsFromBuffer(buf);
        Bitmap cropped = bmpW == w ? raw : Bitmap.createBitmap(raw, 0, 0, w, h);
        if (cropped != raw) raw.recycle();
        return compressBitmapScaled(cropped, maxSide, quality);
    }

    private static byte[] compressBitmapScaled(Bitmap src, int maxSide, int quality) {
        if (src == null) return null;
        int w = src.getWidth();
        int h = src.getHeight();
        int longest = Math.max(w, h);
        Bitmap target = src;
        if (longest > maxSide && maxSide > 0) {
            float ratio = (float) maxSide / longest;
            int nw = Math.max(1, Math.round(w * ratio));
            int nh = Math.max(1, Math.round(h * ratio));
            target = Bitmap.createScaledBitmap(src, nw, nh, true);
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        target.compress(Bitmap.CompressFormat.JPEG, quality, baos);
        if (target != src) target.recycle();
        src.recycle();
        return baos.toByteArray();
    }

    private static String screencapDisplayFallback(int displayId, int maxSide, int quality) {
        Process proc = null;
        try {
            proc = new ProcessBuilder("/system/bin/screencap", "-d", String.valueOf(displayId), "-p").start();
            ByteArrayOutputStream pngBuf = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            try (InputStream is = proc.getInputStream()) {
                int n;
                while ((n = is.read(buf)) != -1) {
                    pngBuf.write(buf, 0, n);
                    if (pngBuf.size() > 8 * 1024 * 1024) break;
                }
            }
            proc.waitFor(3, TimeUnit.SECONDS);
            byte[] png = pngBuf.toByteArray();
            if (png.length < 100) return "";
            Bitmap bmp = BitmapFactory.decodeByteArray(png, 0, png.length);
            byte[] jpeg = compressBitmapScaled(bmp, maxSide, quality);
            return jpeg != null ? Base64.encodeToString(jpeg, Base64.NO_WRAP) : "";
        } catch (Throwable t) {
            return "";
        } finally {
            if (proc != null) {
                try { proc.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    static String runLocalProcess(String[] argv, int timeoutSec) {
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(argv);
            pb.redirectErrorStream(true);
            process = pb.start();
            try { process.getOutputStream().close(); } catch (Throwable ignored) {}

            final InputStream is = process.getInputStream();
            final ByteArrayOutputStream baos = new ByteArrayOutputStream();
            final boolean[] truncated = new boolean[]{false};
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                int n;
                try {
                    while ((n = is.read(buf)) != -1) {
                        synchronized (baos) {
                            int remain = MAX_IPC_CHARS - baos.size();
                            if (remain > 0) {
                                baos.write(buf, 0, Math.min(n, remain));
                            }
                            if (n > remain || baos.size() >= MAX_IPC_CHARS) {
                                truncated[0] = true;
                            }
                        }
                    }
                } catch (Throwable ignored) {}
            });
            reader.setDaemon(true);
            reader.start();

            boolean finished = process.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                reader.join(500);
                String partial;
                synchronized (baos) {
                    partial = new String(baos.toByteArray(), StandardCharsets.UTF_8).trim();
                }
                return (partial.isEmpty() ? "" : partial + "\n")
                        + "⚠ 命令执行超过 " + timeoutSec + " 秒已自动终止（若执行 logcat/ping/top 等持续命令，请加 -d 或 -c 参数）。";
            }
            reader.join(1000);
            int code = process.exitValue();
            String res;
            synchronized (baos) {
                res = new String(baos.toByteArray(), StandardCharsets.UTF_8).trim();
            }
            if (truncated[0]) {
                res += "\n...(输出超过 48KB 已安全截断)";
            }
            if (res.isEmpty()) {
                return code == 0 ? "(执行完成，退出码 0，无输出)" : "(执行结束，退出码 " + code + "，无输出)";
            }
            return res;
        } catch (Throwable e) {
            return "执行失败: " + e.getMessage();
        } finally {
            if (process != null) {
                try { process.destroy(); } catch (Throwable ignored) {}
            }
        }
    }
}
