package io.github.shellmind;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;

import java.util.ArrayList;
import java.util.List;

import rikka.shizuku.Shizuku;

/**
 * 隐身寄生型 Shizuku 兼容中枢管理器 (ShizukuCompatHub)：
 * 卸载原版 moe.shizuku.privileged.api 后，自动扫描本机所有内嵌 rikka.shizuku.ShizukuProvider 的第三方应用
 * （如 Key Mapper、雹、Scene、AppOps 等），由 ShellMind 统一接管白名单授权与按需脉冲供血，
 * 进游戏开启「素机净空护盾」时 0.1s 一键断供退出，既不装黑名单包名也不常驻后台守护进程。
 */
public class ShizukuCompatHub {

    public static class ClientAppInfo {
        public final String packageName;
        public final String label;
        public final String authority;
        public final int uid;
        public final boolean allowed;

        public ClientAppInfo(String packageName, String label, String authority, int uid, boolean allowed) {
            this.packageName = packageName;
            this.label = label;
            this.authority = authority;
            this.uid = uid;
            this.allowed = allowed;
        }
    }

    public static List<ClientAppInfo> scanShizukuClientApps(Context ctx) {
        List<ClientAppInfo> out = new ArrayList<>();
        try {
            PackageManager pm = ctx.getPackageManager();
            List<PackageInfo> pkgs = pm.getInstalledPackages(PackageManager.GET_PROVIDERS);
            for (PackageInfo pi : pkgs) {
                if (pi == null || pi.providers == null || pi.applicationInfo == null) continue;
                for (ProviderInfo prov : pi.providers) {
                    if (prov == null) continue;
                    boolean isShz = "rikka.shizuku.ShizukuProvider".equals(prov.name)
                            || (prov.authority != null && prov.authority.endsWith(".shizuku"));
                    if (isShz && !"moe.shizuku.privileged.api".equals(pi.packageName)) {
                        CharSequence l = pi.applicationInfo.loadLabel(pm);
                        String label = l != null ? l.toString() : pi.packageName;
                        boolean allowed = isClientAllowed(ctx, pi.packageName);
                        out.add(new ClientAppInfo(pi.packageName, label, prov.authority,
                                pi.applicationInfo.uid, allowed));
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static boolean isClientAllowed(Context ctx, String pkg) {
        if ("io.github.shellmind".equals(pkg)) return true;
        return ConfigManager.prefs(ctx).getBoolean("shz_allow_" + pkg, false);
    }

    public static void setClientAllowed(Context ctx, String pkg, boolean allowed) {
        ConfigManager.prefs(ctx).edit().putBoolean("shz_allow_" + pkg, allowed).apply();
    }

    public static boolean isHubAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static String buildAppProcessBootCommand(Context ctx) {
        List<ClientAppInfo> clients = scanShizukuClientApps(ctx);
        StringBuilder allowCsv = new StringBuilder("io.github.shellmind");
        for (ClientAppInfo c : clients) {
            if (c.allowed && !c.packageName.equals("io.github.shellmind")
                    && c.packageName.matches("^[a-zA-Z0-9._]+$")) {
                allowCsv.append(',').append(c.packageName);
            }
        }
        return "P=$(pm path io.github.shellmind | head -n 1 | cut -d: -f2); "
                + "CLASSPATH=\"$P\" nohup app_process /system/bin --nice-name=sm_shz_hub "
                + "io.github.shellmind.StealthShizukuServer \"" + allowCsv + "\" </dev/null >/data/local/tmp/sm_shz.log 2>&1 &";
    }

    public static void stopHubQuietly() {
        try {
            if (Shizuku.pingBinder()) {
                PrivilegeExecutor.execute(PrivilegeExecutor.Mode.SHIZUKU, "killall sm_shz_hub 2>/dev/null");
            }
        } catch (Throwable ignored) {}
    }
}
