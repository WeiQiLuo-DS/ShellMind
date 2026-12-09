package io.github.shellmind;

import android.Manifest;
import android.app.AppOpsManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.view.InputDevice;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 永久过户火种权限 (Privilege Grafting) + 脉冲幽灵无障碍 + 无线调试自复活 + 素机净空护盾：
 * 1. 一次 ADB pm grant 过户 WRITE_SECURE_SETTINGS / DUMP / PACKAGE_USAGE_STATS 后，脱离电脑或重启均永久有效；
 * 2. 无障碍平时 0 驻留（enabled_accessibility_services 不含本应用），仅在读屏瞬间毫秒级脉冲开合；
 * 3. 游戏/银行「素机净空护盾」一键清零无障碍与无线调试（拔线状态下可同步关闭开发者选项与 USB 调试）。
 */
public class PrivilegeSeedManager {

    public static final String A11Y_COMPONENT =
            "io.github.shellmind/io.github.shellmind.ShellMindAccessibilityService";
    public static final String NOTIF_COMPONENT =
            "io.github.shellmind/io.github.shellmind.ShellMindNotificationService";

    public interface AccessibilityTask<T> {
        T run(ShellMindAccessibilityService svc) throws Exception;
    }

    public static boolean hasWriteSecureSettings(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean hasDump(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.DUMP)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean hasWriteSettings(Context ctx) {
        return Settings.System.canWrite(ctx);
    }

    public static boolean canDrawOverlays(Context ctx) {
        return Settings.canDrawOverlays(ctx);
    }

    public static boolean hasUsageStats(Context ctx) {
        try {
            AppOpsManager appOps = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (appOps == null) return false;
            int mode = appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isNotificationListenerEnabled(Context ctx) {
        String raw = Settings.Secure.getString(ctx.getContentResolver(), "enabled_notification_listeners");
        return raw != null && raw.contains(ctx.getPackageName());
    }

    public static boolean isAssistantRoleHeld(Context ctx) {
        String assist = Settings.Secure.getString(ctx.getContentResolver(), "assistant");
        String vis = Settings.Secure.getString(ctx.getContentResolver(), "voice_interaction_service");
        return (assist != null && assist.contains(ctx.getPackageName()))
                || (vis != null && vis.contains(ctx.getPackageName()));
    }

    /**
     * 可选开关：一键接管或退还「系统语音助手生态位」(无需连电脑，依靠永久 WRITE_SECURE_SETTINGS 火种原地切换)
     */
    public static String setAssistantNicheTakeover(Context ctx, boolean takeover) {
        String myVis = "io.github.shellmind/io.github.shellmind.ShellMindVoiceInteractionService";
        String myRec = "io.github.shellmind/io.github.shellmind.ShellMindRecognitionService";
        if (takeover) {
            String curAssist = Settings.Secure.getString(ctx.getContentResolver(), "assistant");
            String curVis = Settings.Secure.getString(ctx.getContentResolver(), "voice_interaction_service");
            String curRec = Settings.Secure.getString(ctx.getContentResolver(), "voice_recognition_service");
            if (curAssist != null && !curAssist.contains("io.github.shellmind") && !curAssist.isEmpty()) {
                ConfigManager.prefs(ctx).edit().putString("prev_system_assistant", curAssist).apply();
            }
            if (curVis != null && !curVis.contains("io.github.shellmind") && !curVis.isEmpty()) {
                ConfigManager.prefs(ctx).edit().putString("prev_voice_interaction", curVis).apply();
            }
            if (curRec != null && !curRec.contains("io.github.shellmind") && !curRec.isEmpty()) {
                ConfigManager.prefs(ctx).edit().putString("prev_voice_recognition", curRec).apply();
            }
            putSecure(ctx, "assistant", myVis);
            putSecure(ctx, "voice_interaction_service", myVis);
            putSecure(ctx, "voice_recognition_service", myRec);
            ConfigManager.prefs(ctx).edit().putBoolean("replace_assistant_niche", true).apply();
            return "✅ 已接管系统默认语音助手位置（唤起即语音直听）";
        } else {
            String prevAssist = ConfigManager.prefs(ctx).getString("prev_system_assistant",
                    "com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService");
            String prevVis = ConfigManager.prefs(ctx).getString("prev_voice_interaction", "");
            String prevRec = ConfigManager.prefs(ctx).getString("prev_voice_recognition", "");
            putSecure(ctx, "assistant", prevAssist);
            putSecure(ctx, "voice_interaction_service", prevVis);
            putSecure(ctx, "voice_recognition_service", prevRec);
            ConfigManager.prefs(ctx).edit().putBoolean("replace_assistant_niche", false).apply();
            return "↩ 已恢复系统默认语音助手 (" + prevAssist + ")";
        }
    }

    public static boolean isUsbPlugged(Context ctx) {
        try {
            Intent sticky = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky == null) return false;
            int plugged = sticky.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            return (plugged & BatteryManager.BATTERY_PLUGGED_USB) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static final Object A11Y_PULSE_LOCK = new Object();

    public static boolean putGlobal(Context ctx, String key, String value) {
        if (!PrivilegeExecutor.isValidSettingKey(key)) return false;
        try {
            if (hasWriteSecureSettings(ctx)) {
                return Settings.Global.putString(ctx.getContentResolver(), key, value);
            }
        } catch (Throwable ignored) {}
        PrivilegeExecutor.Mode mode = PrivilegeExecutor.detectBestMode();
        if (mode != PrivilegeExecutor.Mode.SHIZUKU && mode != PrivilegeExecutor.Mode.ROOT) {
            return false;
        }
        String out = PrivilegeExecutor.execute(mode,
                "settings put global " + key + " " + PrivilegeExecutor.shQuote(value));
        return !out.contains("失败") && !out.contains("SecurityException");
    }

    public static boolean putSecure(Context ctx, String key, String value) {
        if (!PrivilegeExecutor.isValidSettingKey(key)) return false;
        try {
            if (hasWriteSecureSettings(ctx)) {
                return Settings.Secure.putString(ctx.getContentResolver(), key, value);
            }
        } catch (Throwable ignored) {}
        PrivilegeExecutor.Mode mode = PrivilegeExecutor.detectBestMode();
        if (mode != PrivilegeExecutor.Mode.SHIZUKU && mode != PrivilegeExecutor.Mode.ROOT) {
            return false;
        }
        String out = PrivilegeExecutor.execute(mode,
                "settings put secure " + key + " " + PrivilegeExecutor.shQuote(value));
        return !out.contains("失败") && !out.contains("SecurityException");
    }

    public static boolean putSystem(Context ctx, String key, String value) {
        if (!PrivilegeExecutor.isValidSettingKey(key)) return false;
        try {
            if (hasWriteSettings(ctx)) {
                return Settings.System.putString(ctx.getContentResolver(), key, value);
            }
        } catch (Throwable ignored) {}
        PrivilegeExecutor.Mode mode = PrivilegeExecutor.detectBestMode();
        if (mode != PrivilegeExecutor.Mode.SHIZUKU && mode != PrivilegeExecutor.Mode.ROOT) {
            return false;
        }
        String out = PrivilegeExecutor.execute(mode,
                "settings put system " + key + " " + PrivilegeExecutor.shQuote(value));
        return !out.contains("失败") && !out.contains("SecurityException");
    }

    /**
     * 临时无障碍操作：平时自动关闭无障碍，只在需要读屏/点按的那一刻开启、完成后立即恢复原状
     */
    public static <T> T withAccessibilityPulse(Context ctx, long waitMs, AccessibilityTask<T> task) throws Exception {
        synchronized (A11Y_PULSE_LOCK) {
            ShellMindAccessibilityService already = ShellMindAccessibilityService.getActiveInstance();
            if (already != null) {
                return task.run(already);
            }
            if (!hasWriteSecureSettings(ctx)) {
                throw new IllegalStateException("尚未完成电脑授权 (WRITE_SECURE_SETTINGS)，无法临时开启无障碍");
            }
            ContentResolver cr = ctx.getContentResolver();
            String prevServices = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            String prevEnabled = Settings.Secure.getString(cr, Settings.Secure.ACCESSIBILITY_ENABLED);

            String merged;
            if (prevServices == null || prevServices.trim().isEmpty() || "null".equalsIgnoreCase(prevServices.trim())) {
                merged = A11Y_COMPONENT;
            } else if (prevServices.contains(A11Y_COMPONENT)) {
                merged = prevServices;
            } else {
                merged = prevServices + ":" + A11Y_COMPONENT;
            }

            try {
                ShellMindAccessibilityService.prepareConnectLatch();
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, merged);
                Settings.Secure.putString(cr, Settings.Secure.ACCESSIBILITY_ENABLED, "1");

                ShellMindAccessibilityService svc = ShellMindAccessibilityService.awaitInstance(waitMs);
                if (svc == null) {
                    throw new IllegalStateException("临时开启无障碍超时（" + waitMs + "ms）");
                }
                return task.run(svc);
            } finally {
                restoreAccessibilityQuietly(cr, prevServices, prevEnabled);
            }
        }
    }

    public static void forceDisableOwnAccessibility(Context ctx) {
        try {
            ContentResolver cr = ctx.getContentResolver();
            String cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (cur != null && cur.contains(A11Y_COMPONENT)) {
                StringBuilder kept = new StringBuilder();
                for (String part : cur.split(":")) {
                    if (!part.trim().isEmpty() && !part.trim().equals(A11Y_COMPONENT)) {
                        if (kept.length() > 0) kept.append(':');
                        kept.append(part.trim());
                    }
                }
                if (kept.length() == 0) {
                    Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, null);
                    Settings.Secure.putString(cr, Settings.Secure.ACCESSIBILITY_ENABLED, "0");
                } else {
                    Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, kept.toString());
                }
            }
            ShellMindAccessibilityService active = ShellMindAccessibilityService.getActiveInstance();
            if (active != null) {
                ShellMindAccessibilityService.markDisablingAndClearInstance();
                active.disableSelf();
            }
        } catch (Throwable ignored) {}
    }

    private static void restoreAccessibilityQuietly(ContentResolver cr, String prevServices, String prevEnabled) {
        try {
            if (prevServices == null || prevServices.trim().isEmpty() || "null".equalsIgnoreCase(prevServices.trim())) {
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, null);
                Settings.Secure.putString(cr, Settings.Secure.ACCESSIBILITY_ENABLED, "0");
            } else {
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, prevServices);
                Settings.Secure.putString(cr, Settings.Secure.ACCESSIBILITY_ENABLED,
                        prevEnabled != null ? prevEnabled : "1");
            }
            ShellMindAccessibilityService active = ShellMindAccessibilityService.getActiveInstance();
            if (active != null && (prevServices == null || !prevServices.contains(A11Y_COMPONENT))) {
                ShellMindAccessibilityService.markDisablingAndClearInstance();
                active.disableSelf();
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 🛡️ 防检测隐身模式：
     * 销毁隐身虚拟副屏、立即关闭自身无障碍与无线调试；拔线或强制模式下同步关闭 USB 调试与开发者选项。
     */
    public static String enterCleanShieldMode(Context ctx, boolean forceDisableUsbAndDevOpts) {
        PrivilegeExecutor.releaseBgDisplay();
        MobileCompanionServer.stopQuietly();
        forceDisableOwnAccessibility(ctx);
        putGlobal(ctx, "adb_wifi_enabled", "0");

        boolean usbNow = isUsbPlugged(ctx);
        if (forceDisableUsbAndDevOpts) {
            putGlobal(ctx, "adb_enabled", "0");
            putGlobal(ctx, "development_settings_enabled", "0");
            FeedbackController.pulseSuccess(ctx);
            return "🛡️ 已进入完整「防检测隐身模式」：无障碍=0、无线调试=0、USB调试=0、开发者选项=0（永久权限仍在）。";
        }

        FeedbackController.pulseSuccess(ctx);
        if (usbNow) {
            return "🛡️ 已开启「插线保护防检测模式」：无障碍=0、无线调试=0（检测到正连电脑 USB，已保留 USB ADB；拔线前再点一次可全关开发者选项）。";
        } else {
            putGlobal(ctx, "adb_enabled", "0");
            putGlobal(ctx, "development_settings_enabled", "0");
            return "🛡️ 已进入「防检测隐身模式」：无障碍=0、无线调试=0、USB调试=0、开发者选项=0，可放心启动游戏或银行应用。";
        }
    }

    /**
     * 判断「开发者选项」当前是否处于被隐藏/关闭状态
     */
    public static boolean isDeveloperOptionsHidden(Context ctx) {
        if (ctx == null) return false;
        try {
            String dev = Settings.Global.getString(ctx.getContentResolver(), "development_settings_enabled");
            return !"1".equals(dev);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 🔓 一键退出「防检测隐身模式」：恢复隐藏的开发者选项与 USB 调试开关
     */
    public static String exitCleanShieldMode(Context ctx, boolean openDevSettingsIfAdbBlocked) {
        putGlobal(ctx, "development_settings_enabled", "1");
        putGlobal(ctx, "adb_enabled", "1");

        boolean devOn = false;
        boolean adbOn = false;
        try {
            ContentResolver cr = ctx.getContentResolver();
            devOn = "1".equals(Settings.Global.getString(cr, "development_settings_enabled"));
            adbOn = "1".equals(Settings.Global.getString(cr, "adb_enabled"));
        } catch (Throwable ignored) {}

        if (devOn && adbOn) {
            FeedbackController.pulseSuccess(ctx);
            return "🔓 已退出「防检测隐身模式」：开发者选项=已恢复(1)、USB调试=已开启(1)，插线即可直接连电脑 ADB（如需后台隐身副屏可再点「本机无线调试唤醒」）。";
        }
        if (devOn) {
            FeedbackController.pulseSuccess(ctx);
            if (openDevSettingsIfAdbBlocked) {
                try {
                    ctx.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Throwable ignored) {}
            }
            return "🔓 已恢复隐藏的「开发者选项」(1)；当前系统限制应用直接打开 USB 调试开关，已自动为你打开「开发者选项」页面，请顺手拨开「USB 调试」。";
        }
        return "⚠ 当前尚未授予永久设置权限（WRITE_SECURE_SETTINGS），请先前往「设置 → 关于本机」连续点击 7 次版本号开启开发者选项。";
    }

    private static boolean isLocalHostAddress(InetAddress host) {
        if (host == null) return false;
        if (host.isLoopbackAddress()) return true;
        try {
            byte[] targetBytes = host.getAddress();
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return false;
            while (ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (nif == null) continue;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress local = addrs.nextElement();
                    if (local == null) continue;
                    if (local.equals(host) || Arrays.equals(local.getAddress(), targetBytes)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /**
     * 无线调试自复活端口探测：自动拉起 adb_wifi_enabled=1 并通过 mDNS (_adb-tls-connect._tcp) 扫描本机端口
     */
    public static int autoReviveAndDiscoverWirelessAdbPort(Context ctx, long timeoutMs) {
        putGlobal(ctx, "development_settings_enabled", "1");
        putGlobal(ctx, "adb_wifi_enabled", "1");

        final NsdManager nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) return -1;

        final AtomicInteger foundPort = new AtomicInteger(-1);
        final CountDownLatch latch = new CountDownLatch(1);
        final BlockingQueue<NsdServiceInfo> resolveQueue = new LinkedBlockingQueue<>();
        final AtomicBoolean running = new AtomicBoolean(true);

        Thread resolverThread = new Thread(() -> {
            while (running.get() && foundPort.get() <= 0) {
                try {
                    NsdServiceInfo candidate = resolveQueue.poll(300, TimeUnit.MILLISECONDS);
                    if (candidate == null) continue;
                    final CountDownLatch oneLatch = new CountDownLatch(1);
                    nsd.resolveService(candidate, new NsdManager.ResolveListener() {
                        @Override
                        public void onResolveFailed(NsdServiceInfo si, int err) {
                            oneLatch.countDown();
                        }

                        @Override
                        public void onServiceResolved(NsdServiceInfo si) {
                            try {
                                if (si != null && si.getPort() > 0 && isLocalHostAddress(si.getHost())) {
                                    foundPort.compareAndSet(-1, si.getPort());
                                    latch.countDown();
                                }
                            } finally {
                                oneLatch.countDown();
                            }
                        }
                    });
                    oneLatch.await(1500, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ie) {
                    break;
                } catch (Throwable ignored) {}
            }
        }, "sm-nsd-resolver");
        resolverThread.setDaemon(true);
        resolverThread.start();

        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String serviceType, int errorCode) { latch.countDown(); }
            @Override public void onStopDiscoveryFailed(String serviceType, int errorCode) {}
            @Override public void onDiscoveryStarted(String serviceType) {}
            @Override public void onDiscoveryStopped(String serviceType) {}
            @Override
            public void onServiceFound(NsdServiceInfo serviceInfo) {
                if (serviceInfo != null && running.get() && foundPort.get() <= 0) {
                    resolveQueue.offer(serviceInfo);
                }
            }
            @Override public void onServiceLost(NsdServiceInfo serviceInfo) {}
        };

        try {
            nsd.discoverServices("_adb-tls-connect._tcp.", NsdManager.PROTOCOL_DNS_SD, listener);
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        } finally {
            running.set(false);
            resolverThread.interrupt();
            try { nsd.stopServiceDiscovery(listener); } catch (Throwable ignored) {}
        }
        PrivilegeExecutor.ensureUserServiceAsync();
        return foundPort.get();
    }

    /**
     * 查找物理触控屏真实 deviceId，避免 input tap 默认使用虚拟 deviceId=-1
     */
    public static int findPhysicalTouchDeviceId() {
        try {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice dev = InputDevice.getDevice(id);
                if (dev != null
                        && (dev.getSources() & InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN
                        && !dev.isVirtual()) {
                    return id;
                }
            }
        } catch (Throwable ignored) {}
        return -1;
    }

    /**
     * 剪贴板快照零闪烁粘贴：保存原剪贴板 -> 写入目标文本 -> 触发粘贴 -> 260ms 后自动还原原剪贴板
     */
    public static String pasteTextZeroFlicker(Context ctx, String textToPaste) {
        if (textToPaste == null) return "空文本";
        final ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return "无法访问剪贴板服务";

        ClipData oldClip = null;
        try {
            if (cm.hasPrimaryClip()) oldClip = cm.getPrimaryClip();
        } catch (Throwable ignored) {}

        final ClipData snapshot = oldClip;
        cm.setPrimaryClip(ClipData.newPlainText("sm_paste", textToPaste));

        boolean pastedViaA11y = false;
        try {
            ShellMindAccessibilityService a11y = ShellMindAccessibilityService.getActiveInstance();
            if (a11y != null) {
                pastedViaA11y = a11y.pasteIntoFocusedNode();
            }
        } catch (Throwable ignored) {}

        if (!pastedViaA11y) {
            PrivilegeExecutor.execute(PrivilegeExecutor.detectBestMode(), "input keyevent 279");
        }

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                if (snapshot != null) {
                    cm.setPrimaryClip(snapshot);
                }
            } catch (Throwable ignored) {}
        }, 280);

        return pastedViaA11y ? "已通过聚焦控件零闪烁粘贴" : "已通过 KEYCODE_PASTE (279) 零闪烁粘贴";
    }

    public static String describeBestPrivilegeSummary(Context ctx) {
        boolean seed = hasWriteSecureSettings(ctx);
        boolean shi = PrivilegeExecutor.isShizukuGranted();
        boolean root = PrivilegeExecutor.hasSuBinary();
        if (seed && shi) return "SEED+ADB (免电脑长期授权 + Shizuku)";
        if (seed && root) return "SEED+SU (免电脑长期授权 + Root)";
        if (seed) return "已开启免电脑长期授权";
        if (root) return "SU (Root 超级用户)";
        if (shi) return "ADB✓ (Shizuku UserService)";
        return "SH (基础沙箱模式)";
    }
}
