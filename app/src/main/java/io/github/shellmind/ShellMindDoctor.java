package io.github.shellmind;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 鲁班 6 缝全链路端到端体检引擎 (ShellMind Doctor)：
 * Seam 1 [overlay-window]   : 无抢焦悬浮窗权限与绘制通道
 * Seam 2 [ime-speech]       : 本机默认输入法语音直通 (默认输入法/系统识别服务) + 合规 RecognitionService
 * Seam 3 [privilege-seed]   : 永久过户火种权限 (WRITE_SECURE_SETTINGS/DUMP/USAGE_STATS) + 脉冲无障碍开合实测
 * Seam 4 [stock-assistant]  : 原厂语音助手识别 (动态探测/自学习) + 本机资产卡与硬件开关索引
 * Seam 5 [notif-listener]   : 实时通知感知与免解锁 RemoteInput 回复通道 + 双账本 SQLite FTS5
 * Seam 6 [luban-bridge]     : 桌面端 dsh-luban 协同通道网络可达性与契约状态
 */
public class ShellMindDoctor {

    public static class SeamResult {
        public final String id;
        public final String title;
        public final String status; // PASS | WARN | FAIL
        public final String detail;

        public SeamResult(String id, String title, String status, String detail) {
            this.id = id;
            this.title = title;
            this.status = status;
            this.detail = detail;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("title", title);
                o.put("status", status);
                o.put("detail", detail);
            } catch (Exception ignored) {}
            return o;
        }
    }

    public static class DoctorReport {
        public final List<SeamResult> seams;
        public final int passCount;
        public final int warnCount;
        public final String summaryLine;

        public DoctorReport(List<SeamResult> seams, int passCount, int warnCount, String summaryLine) {
            this.seams = seams;
            this.passCount = passCount;
            this.warnCount = warnCount;
            this.summaryLine = summaryLine;
        }

        public JSONObject toJson() {
            JSONObject out = new JSONObject();
            try {
                out.put("passCount", passCount);
                out.put("warnCount", warnCount);
                out.put("total", seams.size());
                out.put("summary", summaryLine);
                JSONArray arr = new JSONArray();
                for (SeamResult s : seams) arr.put(s.toJson());
                out.put("seams", arr);
            } catch (Exception ignored) {}
            return out;
        }

        public String toMarkdown() {
            StringBuilder sb = new StringBuilder();
            sb.append("### 🩺 ShellMind 一键体检 (").append(passCount).append("/").append(seams.size()).append(" 通过)\n");
            for (SeamResult s : seams) {
                String icon = "PASS".equals(s.status) ? "✅" : ("WARN".equals(s.status) ? "⚠️" : "❌");
                sb.append("- ").append(icon).append(" **").append(s.title).append("** [`").append(s.status).append("`]：")
                        .append(s.detail).append('\n');
            }
            return sb.toString();
        }
    }

    public static DoctorReport runAll(Context ctx) {
        List<SeamResult> list = new ArrayList<>();

        // 检查 1: 悬浮窗权限
        boolean canOverlay = PrivilegeSeedManager.canDrawOverlays(ctx);
        list.add(new SeamResult(
                "seam-1:overlay-window",
                "检查 1 · 悬浮球与语音小窗权限",
                canOverlay ? "PASS" : "FAIL",
                canOverlay
                        ? "悬浮窗权限已就绪，可在其他应用上方安全展示语音小窗"
                        : "尚未开启悬浮窗权限（请点上方按钮打开『显示在其他应用上层』开关）"
        ));

        // 检查 2: 输入法与语音识别
        String defaultIme = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        List<ResolveInfo> recSvcs = ctx.getPackageManager().queryIntentServices(
                new Intent("android.speech.RecognitionService"), 0);
        boolean hasOwnRec = false;
        if (recSvcs != null) {
            for (ResolveInfo ri : recSvcs) {
                if (ri.serviceInfo != null && ctx.getPackageName().equals(ri.serviceInfo.packageName)) {
                    hasOwnRec = true;
                    break;
                }
            }
        }
        boolean iflytek = defaultIme != null && defaultIme.contains("iflytek");
        list.add(new SeamResult(
                "seam-2:ime-speech",
                "检查 2 · 语音输入与系统助理",
                (defaultIme != null && !defaultIme.isEmpty() && hasOwnRec) ? "PASS" : "WARN",
                "默认输入法=" + (iflytek ? "讯飞输入法 (" + defaultIme + ")" : defaultIme)
                        + "，内置语音识别服务=" + (hasOwnRec ? "已启用" : "未找到")
                        + "，语音播报=" + ConfigManager.getTtsMode(ctx)
        ));

        // 检查 3: 永久免连电脑权限 & 临时屏幕辅助
        boolean wsSec = PrivilegeSeedManager.hasWriteSecureSettings(ctx);
        boolean wsSys = PrivilegeSeedManager.hasWriteSettings(ctx);
        boolean dump = PrivilegeSeedManager.hasDump(ctx);
        boolean usage = PrivilegeSeedManager.hasUsageStats(ctx);
        String a11yBefore = Settings.Secure.getString(ctx.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean zeroRestBefore = (a11yBefore == null || !a11yBefore.contains(PrivilegeSeedManager.A11Y_COMPONENT));
        list.add(new SeamResult(
                "seam-3:privilege-seed",
                "检查 3 · 永久授权与临时无障碍",
                (wsSec && wsSys) ? "PASS" : "FAIL",
                "WRITE_SECURE=" + wsSec + ", WRITE_SETTINGS=" + wsSys
                        + ", DUMP=" + dump + ", USAGE_STATS=" + usage
                        + ", 平时无障碍自动关闭=" + zeroRestBefore
        ));

        // 检查 4: 手机自带助手与功能清单
        JSONObject assets = DeviceAssetCard.ensureLoaded(ctx);
        JSONObject sa = assets.optJSONObject("stockAssistant");
        boolean saInstalled = sa != null && sa.optBoolean("installed", false);
        int hwCount = assets.optJSONArray("hardwareControls") != null
                ? assets.optJSONArray("hardwareControls").length() : 0;
        int appTotal = assets.optInt("installedAppsTotal", 0);
        list.add(new SeamResult(
                "seam-4:stock-assistant",
                "检查 4 · 手机自带助手与功能清单",
                (hwCount > 0 && appTotal > 0) ? "PASS" : "WARN",
                "原厂助手=" + (sa != null ? sa.optString("brandLabel") : "未知")
                        + " (installed=" + saInstalled + ")，系统快捷开关=" + hwCount + "项，已扫描应用=" + appTotal + "个"
        ));

        // 检查 5: 通知快捷回复与备忘搜索
        boolean notifAllowed = PrivilegeSeedManager.isNotificationListenerEnabled(ctx);
        boolean ftsOk = DualMemoryVault.isFts5Supported(ctx);
        String ftsLabel = DualMemoryVault.getFtsEngineLabel(ctx);
        list.add(new SeamResult(
                "seam-5:notif-memory",
                "检查 5 · 通知回复与本地搜索记忆",
                (notifAllowed && ftsOk) ? "PASS" : (ftsOk ? "WARN" : "FAIL"),
                "通知读取权限=" + (notifAllowed ? "已开启" : "未开启")
                        + "，本地全文搜索 (" + ftsLabel + ")=" + (ftsOk ? "正常" : "降级")
        ));

        // 检查 6: 桌面鲁班联动
        String configuredLubanUrl = ConfigManager.getLubanUrl(ctx);
        LubanRemoteClient.ProbeStatus luban = LubanRemoteClient.probeAndFetchState(ctx, false);
        list.add(buildLubanBridgeSeam(configuredLubanUrl, luban));

        int pass = 0;
        int warn = 0;
        for (SeamResult r : list) {
            if ("PASS".equals(r.status)) pass++;
            else if ("WARN".equals(r.status)) warn++;
        }
        String summary = pass + "/" + list.size() + " 项通过 · "
                + PrivilegeSeedManager.describeBestPrivilegeSummary(ctx);
        DoctorReport report = new DoctorReport(list, pass, warn, summary);
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(
                new java.io.File(ctx.getFilesDir(), "last-doctor-report.json"))) {
            fos.write(report.toJson().toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
        return report;
    }

    static String formatLubanSeamTitle(String configuredUrl) {
        String clean = configuredUrl != null ? configuredUrl.trim() : "";
        if (clean.isEmpty()) {
            return "检查 6 · 桌面端协同通道";
        }
        String label = ConfigManager.describeLubanUrlLabel(clean, false);
        return "检查 6 · 桌面端协同通道 (" + label + ")";
    }

    static SeamResult buildLubanBridgeSeam(String configuredUrl, LubanRemoteClient.ProbeStatus luban) {
        boolean authorized = luban != null && luban.authorized;
        String detail = (luban != null && luban.message != null && !luban.message.isEmpty())
                ? luban.message
                : "尚未配对桌面端（可在「桌面鲁班」自动搜寻动态端口或导入配对）";
        return new SeamResult(
                "seam-6:luban-bridge",
                formatLubanSeamTitle(configuredUrl),
                authorized ? "PASS" : "WARN",
                detail
        );
    }
}
