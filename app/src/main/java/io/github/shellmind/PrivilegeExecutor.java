package io.github.shellmind;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

/**
 * 多级自适应命令与系统设置执行器 (PrivilegeExecutor v2.2)：
 * 1. 修复原版 Shizuku 卸载后误判 Mode.SHIZUKU 导致返回“尚未授予 Shizuku 权限”的缺陷（仅在 isShizukuGranted()==true 时走 Shizuku）；
 * 2. 植入永久过户火种 (SEED✓) 后，对 settings get/put global|secure|system 命令直接在应用进程内走 ContentResolver 原生执行，
 *    并对 dumpsys / pm / am / getprop 走已获 DUMP 授权的进程沙箱执行，拔线免 Shizuku 照样满血可用！
 */
public class PrivilegeExecutor {

    public static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";
    private static final int DEFAULT_TIMEOUT_SEC = 45;

    public enum Mode {
        SHIZUKU("ADB"),
        ROOT("SU"),
        SHELL("标准权限");

        public final String tag;
        Mode(String tag) { this.tag = tag; }
    }

    private static final String[] RISKY_TOKENS = {
            "rm -rf", "pm uninstall", "pm clear", "pm disable-user",
            "dd ", "/dev/block", "init_boot", "vendor_boot", "vbmeta", "by-name/boot", "by-name/abl",
            "fastboot", "reboot", "edl", "mkfs", "format", "recovery", "wipe", "setenforce 0"
    };

    private static volatile Context appContext;
    private static volatile String appPackageName = "io.github.shellmind";
    private static volatile IShellService boundService;
    private static volatile Shizuku.UserServiceArgs serviceArgs;
    private static final Object bindLock = new Object();
    private static volatile CountDownLatch pendingBindLatch;

    private static final ServiceConnection USER_SERVICE_CONN = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (binder != null && binder.pingBinder()) {
                boundService = IShellService.Stub.asInterface(binder);
            }
            CountDownLatch latch = pendingBindLatch;
            if (latch != null) latch.countDown();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            boundService = null;
        }
    };

    public static void init(Context ctx) {
        if (ctx != null) {
            appContext = ctx.getApplicationContext();
            appPackageName = appContext.getPackageName();
        }
        if (isShizukuGranted()) {
            ensureUserServiceAsync();
        }
    }

    public static String shQuote(String raw) {
        if (raw == null) return "''";
        return "'" + raw.replace("'", "'\"'\"'") + "'";
    }

    public static boolean isValidSettingKey(String key) {
        return key != null && key.matches("^[A-Za-z0-9._:-]{1,128}$");
    }

    public static boolean isValidPackageOrComponent(String s) {
        return s != null && s.matches("^[A-Za-z0-9._/$]{1,256}$") && !s.contains("..");
    }

    public static String unwrapSingleOrDoubleQuotes(String val) {
        if (val != null && val.length() >= 2
                && ((val.startsWith("\"") && val.endsWith("\""))
                || (val.startsWith("'") && val.endsWith("'")))) {
            return val.substring(1, val.length() - 1);
        }
        return val;
    }

    public static boolean isHighRisk(String cmd) {
        if (cmd == null) return false;
        String lower = cmd.toLowerCase();
        for (String token : RISKY_TOKENS) {
            if (lower.contains(token)) return true;
        }
        return false;
    }

    public static boolean isShizukuInstalled(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo(SHIZUKU_PKG, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isShizukuRunning() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isShizukuGranted() {
        try {
            return Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasSuBinary() {
        String[] paths = {"/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/vendor/bin/su", "/debug_ramdisk/su"};
        for (String p : paths) {
            try {
                if (new File(p).exists()) return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    /**
     * 仅在 Shizuku 真正处于已连接且已授权状态时才选 Mode.SHIZUKU，否则直接走自带永久火种的 Mode.SHELL (SEED/SH)！
     */
    public static Mode detectBestMode() {
        if (hasSuBinary()) return Mode.ROOT;
        if (isShizukuGranted()) return Mode.SHIZUKU;
        return Mode.SHELL;
    }

    public static void requestShizukuIfAvailable(int requestCode) {
        try {
            if (Shizuku.pingBinder()) {
                if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                    Shizuku.requestPermission(requestCode);
                } else {
                    ensureUserServiceAsync();
                }
            }
        } catch (Throwable ignored) {}
    }

    public static void ensureUserServiceAsync() {
        if (!isShizukuGranted()) return;
        IShellService current = boundService;
        if (current != null && current.asBinder().pingBinder()) return;

        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                synchronized (bindLock) {
                    if (boundService != null && boundService.asBinder().pingBinder()) return;
                    if (serviceArgs == null) {
                        serviceArgs = new Shizuku.UserServiceArgs(
                                new ComponentName(appPackageName, ShellUserService.class.getName()))
                                .daemon(false)
                                .processNameSuffix("shell_service")
                                .debuggable(false)
                                .version(6);
                    }
                    Shizuku.bindUserService(serviceArgs, USER_SERVICE_CONN);
                }
            } catch (Throwable ignored) {}
        });
    }

    private static IShellService awaitUserService(long timeoutMs) {
        IShellService svc = boundService;
        if (svc != null && svc.asBinder().pingBinder()) {
            return svc;
        }
        CountDownLatch latch;
        synchronized (bindLock) {
            svc = boundService;
            if (svc != null && svc.asBinder().pingBinder()) return svc;
            if (pendingBindLatch == null || pendingBindLatch.getCount() == 0) {
                pendingBindLatch = new CountDownLatch(1);
            }
            latch = pendingBindLatch;
        }
        ensureUserServiceAsync();
        if (Looper.myLooper() != Looper.getMainLooper()) {
            try {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {}
        }
        svc = boundService;
        return (svc != null && svc.asBinder().pingBinder()) ? svc : null;
    }

    public static String execute(Mode mode, String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) {
            return "(空命令，已跳过)";
        }
        String trimmed = cmd.trim();
        try {
            if (mode == Mode.ROOT && hasSuBinary()) {
                return ShellUserService.runLocalProcess(new String[]{"su", "-c", trimmed}, DEFAULT_TIMEOUT_SEC);
            }

            if (mode == Mode.SHIZUKU && isShizukuGranted()) {
                IShellService svc = awaitUserService(4500);
                if (svc != null) {
                    try {
                        return svc.execCommand(trimmed, DEFAULT_TIMEOUT_SEC);
                    } catch (Throwable ipcErr) {
                        boundService = null;
                    }
                }
                return executeShizukuFallback(trimmed);
            }

            // SEED + 本进程直通：针对单条 settings get/put global|secure|system 命令直接利用永久过户火种执行！
            String seedHandled = tryExecuteSettingsViaGraftedSeed(trimmed);
            if (seedHandled != null) {
                SelfDiagnostics.log("SEED_EXEC", "Direct ContentResolver handled: " + trimmed);
                return seedHandled;
            }

            // 其余命令（如 getprop, pm list, dumpsys [已获永久 DUMP 权限], ls 等）直接走本应用进程 sh 执行
            SelfDiagnostics.log("SEED_EXEC", "Running via local process (SEED+DUMP): " + trimmed);
            return ShellUserService.runLocalProcess(new String[]{"/system/bin/sh", "-c", trimmed}, DEFAULT_TIMEOUT_SEC);
        } catch (Throwable e) {
            SelfDiagnostics.log("SEED_EXEC", "Exec error: " + e.getMessage());
            return "执行失败: " + e.getMessage();
        }
    }

    /**
     * 进程内永久火种拦截器：不依赖 /system/bin/sh 子进程 SELinux 权限，直接用本进程已过户的 WRITE_SECURE_SETTINGS 读写系统表
     */
    private static String tryExecuteSettingsViaGraftedSeed(String cmd) {
        Context ctx = appContext;
        if (ctx == null || cmd.contains(";") || cmd.contains("|") || cmd.contains("&&")) {
            return null;
        }
        String[] parts = cmd.split("\\s+", 5);
        if (parts.length < 4 || !"settings".equals(parts[0])) {
            return null;
        }
        String op = parts[1].toLowerCase();
        String ns = parts[2].toLowerCase();
        String key = parts[3];
        if (!isValidSettingKey(key)) {
            return null;
        }
        ContentResolver cr = ctx.getContentResolver();

        if ("get".equals(op)) {
            try {
                String val;
                if ("global".equals(ns)) val = Settings.Global.getString(cr, key);
                else if ("secure".equals(ns)) val = Settings.Secure.getString(cr, key);
                else if ("system".equals(ns)) val = Settings.System.getString(cr, key);
                else return null;
                return val != null ? val : "null";
            } catch (Throwable t) {
                return null;
            }
        }

        if ("put".equals(op) && parts.length >= 5) {
            String val = unwrapSingleOrDoubleQuotes(parts[4]);
            try {
                boolean ok;
                if ("global".equals(ns)) {
                    if (!PrivilegeSeedManager.hasWriteSecureSettings(ctx)) return null;
                    ok = Settings.Global.putString(cr, key, val);
                } else if ("secure".equals(ns)) {
                    if (!PrivilegeSeedManager.hasWriteSecureSettings(ctx)) return null;
                    ok = Settings.Secure.putString(cr, key, val);
                } else if ("system".equals(ns)) {
                    if (!PrivilegeSeedManager.hasWriteSettings(ctx)) return null;
                    ok = Settings.System.putString(cr, key, val);
                } else {
                    return null;
                }
                return ok ? "(已通过系统授权直接修改 " + ns + ":" + key + "=" + val + ")"
                        : "修改失败：系统拒绝写入 " + ns + ":" + key;
            } catch (Throwable t) {
                return "修改失败: " + t.getMessage();
            }
        }
        return null;
    }

    public static int ensureBgDisplay(int width, int height, int dpi) {
        if (!isShizukuGranted()) return -1;
        IShellService svc = awaitUserService(4500);
        if (svc == null) return -1;
        try {
            return svc.ensureBgDisplay(width, height, dpi);
        } catch (Throwable t) {
            boundService = null;
            return -1;
        }
    }

    public static int getActiveBgDisplayId() {
        if (!isShizukuGranted()) return -1;
        IShellService svc = awaitUserService(2500);
        if (svc == null) return -1;
        try {
            return svc.getActiveBgDisplayId();
        } catch (Throwable t) {
            boundService = null;
            return -1;
        }
    }

    public static String captureBgDisplayJpegBase64(int maxSide, int quality) {
        if (!isShizukuGranted()) return "";
        IShellService svc = awaitUserService(3500);
        if (svc == null) return "";
        try {
            String b64 = svc.captureBgDisplayJpegBase64(maxSide, quality);
            return b64 != null ? b64 : "";
        } catch (Throwable t) {
            boundService = null;
            return "";
        }
    }

    public static void releaseBgDisplay() {
        if (!isShizukuGranted()) return;
        IShellService svc = awaitUserService(2000);
        if (svc == null) return;
        try {
            svc.releaseBgDisplay();
        } catch (Throwable t) {
            boundService = null;
        }
    }

    public static String getBgDisplayDiag() {
        if (!isShizukuGranted()) return "shizuku_not_granted";
        IShellService svc = awaitUserService(2500);
        if (svc == null) return "shell_service_unavailable";
        try {
            String d = svc.getBgDisplayDiag();
            return d != null ? d : "";
        } catch (Throwable t) {
            boundService = null;
            return "ipc_error: " + t.getMessage();
        }
    }

    public static int getBgDisplayWidth() {
        if (!isShizukuGranted()) return 720;
        IShellService svc = awaitUserService(2000);
        if (svc == null) return 720;
        try {
            int w = svc.getBgDisplayWidth();
            return w > 0 ? w : 720;
        } catch (Throwable t) {
            boundService = null;
            return 720;
        }
    }

    public static int getBgDisplayHeight() {
        if (!isShizukuGranted()) return 1600;
        IShellService svc = awaitUserService(2000);
        if (svc == null) return 1600;
        try {
            int h = svc.getBgDisplayHeight();
            return h > 0 ? h : 1600;
        } catch (Throwable t) {
            boundService = null;
            return 1600;
        }
    }

    private static String executeShizukuFallback(String cmd) {
        Process process = null;
        try {
            Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            process = (Process) m.invoke(null, new Object[]{new String[]{"/system/bin/sh", "-c", cmd + " 2>&1"}, null, null});
            if (process == null) {
                return ShellUserService.runLocalProcess(new String[]{"/system/bin/sh", "-c", cmd}, DEFAULT_TIMEOUT_SEC);
            }

            try { process.getOutputStream().close(); } catch (Throwable ignored) {}
            final Process pRef = process;
            final ByteArrayOutputStream baos = new ByteArrayOutputStream();
            Thread t = new Thread(() -> {
                byte[] buf = new byte[4096];
                int n;
                try {
                    while ((n = pRef.getInputStream().read(buf)) != -1) {
                        synchronized (baos) {
                            int remain = 48000 - baos.size();
                            if (remain > 0) baos.write(buf, 0, Math.min(n, remain));
                        }
                    }
                } catch (Throwable ignored) {}
            });
            t.setDaemon(true);
            t.start();
            if (!process.waitFor(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                t.join(500);
                String partial;
                synchronized (baos) {
                    partial = new String(baos.toByteArray(), StandardCharsets.UTF_8).trim();
                }
                return (partial.isEmpty() ? "" : partial + "\n") + "⚠ 命令执行超时已终止。";
            }
            t.join(800);
            String res;
            synchronized (baos) {
                res = new String(baos.toByteArray(), StandardCharsets.UTF_8).trim();
            }
            return res.isEmpty() ? "(执行完成，无输出)" : res;
        } catch (Throwable e) {
            return ShellUserService.runLocalProcess(new String[]{"/system/bin/sh", "-c", cmd}, DEFAULT_TIMEOUT_SEC);
        } finally {
            if (process != null) {
                try { process.destroy(); } catch (Throwable ignored) {}
            }
        }
    }
}
