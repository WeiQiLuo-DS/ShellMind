package io.github.shellmind;

import android.content.Context;
import android.content.Intent;

import org.json.JSONObject;

/**
 * 跨品牌原厂语音助手动态探测、原子指令编译与执行监督脚手架 (P2)：
 * 1. 自动识别小米小爱、OPPO小布、vivo蓝心小V、荣耀YOYO、华为小艺、三星Bixby 等原厂助手；
 * 2. 支持用户 3 秒自学习未知品牌助手包名（learned_assistant_pkg）；
 * 3. 将复杂口语拆解为原厂助手高命中率「单句原子指令」，通过脉冲无障碍喂字并监督响应（自动点确认/识破网页搜索兜底），
 *    验证成功的指令自动写回 DeviceAssetCard！
 */
public class StockAssistantScaffold {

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
        return pkg.contains("voiceassist") || pkg.contains("speechassist") || pkg.contains("bixby");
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
     * 通过跨品牌 OemPrivilegeDiscovery 统一调度本机原厂系统签名 AI 能力，不再在前景弹出无障碍喂字窗口
     */
    public static String delegateAndSupervise(Context ctx, String rawCommand) {
        if (!ConfigManager.isPartEnabled(ctx, "stock-assistant-scaffold")) {
            return "原厂助手脚手架零件已关闭，请改用直控或 UI 步进工具。";
        }
        String atomic = compileAtomicCommand(rawCommand);
        ShellMindAccessibilityService.clearAssistantSubtitle();

        // 1. 优先由跨品牌动态发现引擎 (OemPrivilegeDiscovery) 匹配可用角色直调
        String res = OemPrivilegeDiscovery.invokeByRole(ctx, OemPrivilegeDiscovery.ROLE_AGENT_GUI, atomic);
        if (res.startsWith("✅")) {
            DeviceAssetCard.writebackVerifiedRoute(ctx, "stock_assistant:" + atomic,
                    "oem:" + OemPrivilegeDiscovery.ROLE_AGENT_GUI + ":" + atomic,
                    "通过跨品牌 OEM 动态发现直调成功");
            return res;
        }

        // 2. 回落至用户已学习的自定义助手包（直传 Intent extra，不再用无障碍弹窗键入）
        JSONObject profile = detectProfileJson(ctx);
        String pkg = profile.optString("pkg", "none");
        if (profile.optBoolean("installed", false)) {
            String label = profile.optString("brandLabel");
            String entryAct = profile.optString("entryActivity");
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
                    return "✅ 已调度「" + label + "」处理原子指令：`" + atomic + "`";
                }
            } catch (Throwable ignored) {}
        }

        // 3. 标准系统语音/助理隐式 Intent 兜底 (ACTION_VOICE_COMMAND / ACTION_ASSIST)
        for (String action : new String[]{Intent.ACTION_VOICE_COMMAND, Intent.ACTION_ASSIST}) {
            try {
                Intent sysAssist = new Intent(action);
                android.content.pm.ResolveInfo ri = ctx.getPackageManager().resolveActivity(sysAssist, 0);
                if (ri != null && ri.activityInfo != null && !"io.github.shellmind".equals(ri.activityInfo.packageName)) {
                    if (!atomic.isEmpty()) {
                        sysAssist.putExtra("query", atomic);
                        sysAssist.putExtra("command", atomic);
                        sysAssist.putExtra("text", atomic);
                        sysAssist.putExtra(Intent.EXTRA_TEXT, atomic);
                    }
                    sysAssist.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(sysAssist);
                    return "✅ 已通过系统助理通道 (" + action + ") 唤醒原厂助手处理：`" + atomic + "`";
                }
            } catch (Throwable ignored) {}
        }

        if (!profile.optBoolean("installed", false)) {
            return res + " 已自动回落至 ShellMind 底层直控通道。";
        }
        return "无法直接拉起原厂助手 (" + pkg + ")，已建议改用 P0/P1/Freeform 通道执行。";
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
