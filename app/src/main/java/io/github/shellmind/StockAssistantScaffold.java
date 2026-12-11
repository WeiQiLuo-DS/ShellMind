package io.github.shellmind;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 跨品牌原厂语音助手动态探测、原子指令编译与闭环回读监督脚手架 (v3.2)：
 * 1. 自动识别小米小爱、OPPO小布、vivo蓝心小V、荣耀YOYO、华为小艺、三星Bixby 等原厂助手；
 * 2. 支持用户 3 秒自学习未知品牌助手包名（learned_assistant_pkg）；
 * 3. 将复杂口语拆解为原厂助手高命中率「单句原子指令」，派发后轮询原厂助手窗口与无障碍事件回读真实回复，
 *    区分「已捕获真实回复 (reply_captured)」与「已派发但无可读回显 (dispatched_no_reply_captured)」，诚实回传闭环结果。
 */
public class StockAssistantScaffold {

    public static final long DEFAULT_SUPERVISION_TIMEOUT_MS = 6000L;
    private static final long MAX_SUPERVISION_TIMEOUT_MS = 6000L;
    private static final long MIN_SUPERVISION_TIMEOUT_MS = 300L;
    private static final long POLL_INTERVAL_MS = 280L;
    private static final long STABILIZE_QUIET_MS = 900L;

    private static final String[][] BRAND_PROFILES = {
            {"com.miui.voiceassist", "小米小爱同学", ""},
            {"com.heytap.speechassist", "OPPO 小布助手", ""},
            {"com.vivo.agent", "vivo 蓝心小V / Jovi", ""},
            {"com.vivo.ai.copilot", "vivo 蓝心小V Copilot", ""},
            {"com.hihonor.awareness", "荣耀 YOYO 助理", ""},
            {"com.huawei.vassistant", "华为小艺", ""},
            {"com.samsung.android.bixby.agent", "三星 Bixby", ""}
    };

    public static JSONObject detectProfileJson(Context ctx) {
        JSONObject out = new JSONObject();
        try {
            String learned = ConfigManager.prefs(ctx).getString("learned_assistant_pkg", "").trim();
            if (!learned.isEmpty() && DeviceAssetCard.hasPackage(ctx, learned)) {
                out.put("pkg", learned);
                out.put("brandLabel", "自学习原厂助手 (" + learned + ")");
                out.put("entryActivity", "");
                out.put("installed", true);
                return out;
            }
            for (String[] row : BRAND_PROFILES) {
                if (DeviceAssetCard.hasPackage(ctx, row[0])) {
                    out.put("pkg", row[0]);
                    out.put("brandLabel", row[1]);
                    out.put("entryActivity", row[2]);
                    out.put("installed", true);
                    return out;
                }
            }
            out.put("pkg", "none");
            out.put("brandLabel", "未检测到厂商内置助手");
            out.put("entryActivity", "");
            out.put("installed", false);
        } catch (Exception ignored) {}
        return out;
    }

    public static boolean isKnownAssistantPackage(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String learned = ConfigManager.prefs(ctx).getString("learned_assistant_pkg", "").trim();
        if (!learned.isEmpty() && learned.equals(pkg)) return true;
        for (String[] row : BRAND_PROFILES) {
            if (row[0].equals(pkg)) return true;
        }
        return pkg.contains("voiceassist") || pkg.contains("speechassist") || pkg.contains("bixby")
                || pkg.contains("vassistant") || pkg.contains("copilot")
                || pkg.contains("awareness") || pkg.contains("aicy");
    }

    /**
     * 将自然语言口语提纯为原厂助手最易消化的单句原子指令
     */
    public static String compileAtomicCommand(String rawCommand) {
        if (rawCommand == null) return "";
        return rawCommand
                .replaceAll("^(麻烦帮我|请帮我|帮我把|帮我|能不能|让原厂助手)", "")
                .replaceAll("(好吗|可以吗|谢谢|一下吧|呗)$", "")
                .trim();
    }

    /**
     * 派发指令给原厂助手并闭环监督回复回读（默认超时 6000ms）。
     */
    public static String delegateAndSupervise(Context ctx, String rawCommand) {
        return delegateAndSupervise(ctx, rawCommand, DEFAULT_SUPERVISION_TIMEOUT_MS);
    }

    /**
     * 派发指令给原厂助手并闭环监督回复回读，支持指定监督等待上限（最大 6000ms）。
     */
    public static String delegateAndSupervise(Context ctx, String rawCommand, long timeoutMs) {
        if (!ConfigManager.isPartEnabled(ctx, "stock-assistant-scaffold")) {
            return "原厂助手脚手架零件已关闭，请改用直控或 UI 步进工具。";
        }
        long boundedTimeoutMs = timeoutMs <= 0L
                ? DEFAULT_SUPERVISION_TIMEOUT_MS
                : Math.max(MIN_SUPERVISION_TIMEOUT_MS, Math.min(MAX_SUPERVISION_TIMEOUT_MS, timeoutMs));

        String atomic = compileAtomicCommand(rawCommand);
        JSONObject profile = detectProfileJson(ctx);
        String targetPkg = resolveTargetAssistantPackage(ctx, profile);

        ShellMindAccessibilityService.resetAssistantSupervision(targetPkg, atomic);

        boolean dispatched = false;
        String dispatchChannel = "";
        String oemRes = OemPrivilegeDiscovery.invokeByRole(ctx, OemPrivilegeDiscovery.ROLE_AGENT_GUI, atomic);
        if (oemRes.startsWith("✅")) {
            dispatched = true;
            dispatchChannel = "oem_privilege_discovery";
        }

        if (!dispatched && profile.optBoolean("installed", false)) {
            String pkg = profile.optString("pkg", "none");
            String entryAct = profile.optString("entryActivity", "");
            try {
                Intent ext = !entryAct.isEmpty()
                        ? new Intent().setClassName(pkg, entryAct)
                        : ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (ext != null) {
                    ext.putExtra("query", atomic);
                    ext.putExtra("command", atomic);
                    ext.putExtra("text", atomic);
                    ext.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(ext);
                    dispatched = true;
                    dispatchChannel = "profile_package";
                    if (targetPkg.isEmpty()) {
                        targetPkg = pkg;
                    }
                }
            } catch (Throwable ignored) {}
        }

        if (!dispatched) {
            for (String action : new String[]{Intent.ACTION_VOICE_COMMAND, Intent.ACTION_ASSIST}) {
                try {
                    Intent sysAssist = new Intent(action);
                    android.content.pm.ResolveInfo ri = ctx.getPackageManager().resolveActivity(sysAssist, 0);
                    if (ri != null && ri.activityInfo != null && !"io.github.shellmind".equals(ri.activityInfo.packageName)) {
                        String resolvedPkg = ri.activityInfo.packageName;
                        if (resolvedPkg != null && !resolvedPkg.isEmpty() && !resolvedPkg.equals(targetPkg)) {
                            targetPkg = resolvedPkg;
                            ShellMindAccessibilityService.resetAssistantSupervision(targetPkg, atomic);
                        }
                        if (!atomic.isEmpty()) {
                            sysAssist.putExtra("query", atomic);
                            sysAssist.putExtra("command", atomic);
                            sysAssist.putExtra("text", atomic);
                            sysAssist.putExtra(Intent.EXTRA_TEXT, atomic);
                        }
                        sysAssist.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        ctx.startActivity(sysAssist);
                        dispatched = true;
                        dispatchChannel = action;
                        break;
                    }
                } catch (Throwable ignored) {}
            }
        }

        if (!dispatched) {
            JSONObject failJson = buildSupervisionJson(
                    "dispatch_failed", atomic, dispatchChannel, targetPkg, "", "", false,
                    profile.optBoolean("installed", false) ? "launch_failed" : "no_assistant_installed");
            if (!profile.optBoolean("installed", false)) {
                return oemRes + " 已自动回落至 ShellMind 底层直控通道。\n" + failJson.toString();
            }
            return "无法直接拉起原厂助手 (" + targetPkg + ")，已建议改用 P0/P1/Freeform 通道执行。\n" + failJson.toString();
        }

        boolean accessibilityActive = superviseObservedReply(ctx, targetPkg, boundedTimeoutMs);
        String observedReply = ShellMindAccessibilityService.getObservedAssistantReply();
        String observedPkg = ShellMindAccessibilityService.getObservedAssistantPackage();

        if (!observedReply.isEmpty()) {
            DeviceAssetCard.writebackVerifiedRoute(ctx, "stock_assistant:" + atomic,
                    "oem:" + OemPrivilegeDiscovery.ROLE_AGENT_GUI + ":" + atomic,
                    "原厂助手闭环监督已捕获真实回复");
            JSONObject okJson = buildSupervisionJson(
                    "reply_captured", atomic, dispatchChannel, targetPkg, observedPkg,
                    observedReply, accessibilityActive, "");
            return "✅ 已调度原厂助手 (" + dispatchChannel + ") 并捕获真实回复 [status=reply_captured]: "
                    + observedReply + "\n" + okJson.toString();
        }

        String noReplyReason = accessibilityActive ? "no_readable_overlay_text" : "accessibility_inactive";
        JSONObject noReplyJson = buildSupervisionJson(
                "dispatched_no_reply_captured", atomic, dispatchChannel, targetPkg, observedPkg,
                "", accessibilityActive, noReplyReason);
        return "✅ 已调度原厂助手 (" + dispatchChannel + ") 处理「" + atomic
                + "」，但未捕获到可读界面回显 [status=dispatched_no_reply_captured]（"
                + (accessibilityActive ? "原厂助手可能采用自绘/私密画布或暂未输出文字" : "系统无障碍未激活")
                + "）。\n" + noReplyJson.toString();
    }

    private static String resolveTargetAssistantPackage(Context ctx, JSONObject profile) {
        if (profile != null && profile.optBoolean("installed", false)) {
            String pkg = profile.optString("pkg", "");
            if (!pkg.isEmpty() && !"none".equals(pkg)) {
                return pkg;
            }
        }
        try {
            JSONArray discovered = OemPrivilegeDiscovery.discoverAll(ctx);
            for (int i = 0; i < discovered.length(); i++) {
                JSONObject item = discovered.optJSONObject(i);
                if (item != null && OemPrivilegeDiscovery.ROLE_AGENT_GUI.equalsIgnoreCase(item.optString("role"))) {
                    String pkg = item.optString("pkg", "");
                    if (!pkg.isEmpty()) return pkg;
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static boolean superviseObservedReply(Context ctx, String targetPkg, long timeoutMs) {
        ShellMindAccessibilityService active = ShellMindAccessibilityService.getActiveInstance();
        if (active != null) {
            pollAssistantReply(active, targetPkg, timeoutMs);
            return true;
        }
        if (PrivilegeSeedManager.hasWriteSecureSettings(ctx)) {
            try {
                PrivilegeSeedManager.withAccessibilityPulse(ctx, 800, svc -> {
                    pollAssistantReply(svc, targetPkg, timeoutMs);
                    return Boolean.TRUE;
                });
                return true;
            } catch (Throwable ignored) {}
        }
        // 无障碍未激活且无法瞬时脉冲挂载时，不做无意义长阻塞，仅短检一次已有观察记录
        sleepQuietly(Math.min(POLL_INTERVAL_MS, timeoutMs));
        return false;
    }

    private static void pollAssistantReply(ShellMindAccessibilityService svc, String targetPkg, long timeoutMs) {
        long startMs = SystemClock.uptimeMillis();
        long deadlineMs = startMs + timeoutMs;
        long lastSeq = ShellMindAccessibilityService.getAssistantObservationSeq();
        String lastReply = ShellMindAccessibilityService.getObservedAssistantReply();
        long lastChangeAtMs = lastReply.isEmpty() ? 0L : startMs;

        while (true) {
            if (svc != null) {
                svc.sampleKnownAssistantWindowReply(targetPkg);
            }
            long nowMs = SystemClock.uptimeMillis();
            long curSeq = ShellMindAccessibilityService.getAssistantObservationSeq();
            String curReply = ShellMindAccessibilityService.getObservedAssistantReply();

            if (!curReply.isEmpty() && (!curReply.equals(lastReply) || curSeq != lastSeq)) {
                lastReply = curReply;
                lastSeq = curSeq;
                lastChangeAtMs = nowMs;
            } else if (!lastReply.isEmpty() && lastChangeAtMs > 0L && (nowMs - lastChangeAtMs) >= STABILIZE_QUIET_MS) {
                break;
            }

            long remainingMs = deadlineMs - nowMs;
            if (remainingMs <= 0L) {
                break;
            }
            sleepQuietly(Math.min(POLL_INTERVAL_MS, remainingMs));
        }
    }

    private static void sleepQuietly(long ms) {
        if (ms <= 0L) return;
        try {
            SystemClock.sleep(ms);
        } catch (Throwable ignored) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static JSONObject buildSupervisionJson(
            String status,
            String query,
            String dispatchChannel,
            String targetPackage,
            String observedPackage,
            String observedReply,
            boolean accessibilityActive,
            String reason
    ) {
        JSONObject out = new JSONObject();
        try {
            out.put("status", status);
            out.put("query", query != null ? query : "");
            out.put("dispatchChannel", dispatchChannel != null ? dispatchChannel : "");
            out.put("targetPackage", targetPackage != null ? targetPackage : "");
            out.put("observedPackage", observedPackage != null ? observedPackage : "");
            out.put("observedReply", observedReply != null ? observedReply : "");
            out.put("accessibilityActive", accessibilityActive);
            if (reason != null && !reason.isEmpty()) {
                out.put("reason", reason);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /**
     * 3 秒窗口自学习：用户开启学习并呼出一次未知品牌原厂助手，自动捕获前台包名并持久化
     */
    public static String learnForegroundAssistantAfterDelay(Context ctx, long waitMs) {
        try {
            Thread.sleep(Math.max(1000, waitMs));
            if (PrivilegeSeedManager.hasWriteSecureSettings(ctx)) {
                String detected = PrivilegeSeedManager.withAccessibilityPulse(ctx, 800, svc -> {
                    ShellMindAccessibilityService.SemanticDump dump = svc.dumpSemanticTree(10);
                    return dump.packageName;
                });
                if (detected != null && !detected.isEmpty() && !"io.github.shellmind".equals(detected)) {
                    ConfigManager.prefs(ctx).edit().putString("learned_assistant_pkg", detected).apply();
                    DeviceAssetCard.rescanAndPersist(ctx);
                    return "✅ 已成功自学习当前原厂助手窗口包名：`" + detected + "`";
                }
            }
        } catch (Throwable e) {
            return "⚠ 自学习失败: " + e.getMessage();
        }
        return "⚠ 未检测到外部助手窗口，请在点击学习后 3 秒内呼出原厂语音助手。";
    }
}
