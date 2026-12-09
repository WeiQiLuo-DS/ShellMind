package io.github.shellmind;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 开源跨品牌「厂商高权限 AI 特权动态发现与大管家统一调度引擎」(OemPrivilegeDiscovery)：
 * 绝不写死单一手机品牌，通过「三层动态探测」自动适配全安卓阵营（小米澎湃/vivo蓝心/OPPO小布/荣耀YOYO/华为小艺/三星Galaxy AI/原生GMS 及未知新机型）：
 * 1. 动态系统签名与公开 Intent 扫描：自动枚举本机带 FLAG_SYSTEM 签名的 AI/识屏/同传/中转站包及 ACTION_PROCESS_TEXT / ASSIST 导出入口；
 * 2. 真实导出权限预检：逐个核验 ActivityInfo.exported 与 permission，自动区分「普通进程直拉」与「需 uid=2000 特权 am start 拉起」，彻底杜绝 Permission Denial；
 * 3. 语义能力归一化：统一抽象为 agent_gui(跨应用特权代操作)、translate(系统内录同传/翻译)、screen_ocr(底层免弹窗识屏)、sandbox_hub(跨沙箱图文摆渡)、npu_engine(端侧NPU底座)，供大管家对话全自动调用，无需用户手点！
 */
public class OemPrivilegeDiscovery {

    public static final String ROLE_AGENT_GUI = "agent_gui";
    public static final String ROLE_TRANSLATE = "translate";
    public static final String ROLE_SCREEN_OCR = "screen_ocr";
    public static final String ROLE_SANDBOX_HUB = "sandbox_hub";
    public static final String ROLE_NPU_ENGINE = "npu_engine";

    /**
     * 开源多品牌已知语义映射种子表（仅做友好命名增强；即使不在表内的未知新品牌也会由下方 scanDynamicSystemAiPackages 自动发现！）
     */
    private static final String[][] MULTI_BRAND_SEEDS = {
            // 小米 / Redmi HyperOS
            {"com.miui.voiceassist", ROLE_AGENT_GUI, "小米超级小爱智能体", "原厂系统签名跨应用 GUI Agent"},
            {"com.miui.contentextension", ROLE_SCREEN_OCR, "小米传送门 / 智慧识屏", "底层免弹窗抓帧识屏与跨应用拖拽"},
            {"com.xiaomi.aiasst.vision", ROLE_TRANSLATE, "小米 AI 同传 / 实时字幕", "系统内部音频内录双语实时字幕"},
            {"com.xiaomi.aicr", ROLE_NPU_ENGINE, "小米澎湃端侧 AI 引擎 (AICR)", "本地 NPU 多模态小模型推理底座"},
            // vivo / iQOO OriginOS
            {"com.vivo.ai.copilot", ROLE_AGENT_GUI, "vivo 蓝心小V Copilot", "原厂系统签名跨应用智能体"},
            {"com.vivo.agent", ROLE_AGENT_GUI, "vivo 蓝心智能体中枢", "系统级意图规划与跨应用执行"},
            {"com.vivo.smartmultiwindow", ROLE_SANDBOX_HUB, "vivo 原子岛 / 跨应用中转", "跨沙箱图文拖放摆渡"},
            {"com.vivo.aiengine", ROLE_NPU_ENGINE, "vivo 蓝心端侧大模型引擎", "本地 NPU 推理底座"},
            // OPPO / 一加 / 真我 ColorOS
            {"com.heytap.speechassist", ROLE_AGENT_GUI, "OPPO 小布智能体 (Breeno)", "原厂系统签名跨应用 GUI 控制"},
            {"com.coloros.ocrscanner", ROLE_SCREEN_OCR, "ColorOS 智慧识屏", "系统帧缓冲免弹窗 OCR 识万物"},
            {"com.oplus.SmartSidebar", ROLE_SANDBOX_HUB, "ColorOS 流体云 / 文件中转站", "跨沙箱图文文件摆渡"},
            {"com.oplus.aiunit", ROLE_NPU_ENGINE, "OPPO AIUnit 端侧算力底座", "本地 NPU 模型服务"},
            // 荣耀 MagicOS
            {"com.hihonor.awareness", ROLE_AGENT_GUI, "荣耀 YOYO 智能体", "原厂系统签名一句话跨应用代办"},
            {"com.hihonor.vassistant", ROLE_AGENT_GUI, "荣耀 YOYO 语音中枢", "系统级设备与私域应用控制"},
            {"com.hihonor.magicdrag", ROLE_SANDBOX_HUB, "荣耀任意门 (Magic Portal)", "跨应用图文一步拖放直达"},
            {"com.hihonor.aiengine", ROLE_NPU_ENGINE, "荣耀魔法端侧大模型引擎", "本地 NPU 7B/3B 推理底座"},
            // 华为 Harmony / EMUI
            {"com.huawei.vassistant", ROLE_AGENT_GUI, "华为小艺智能体", "系统签名跨应用执行助手"},
            {"com.huawei.superhub", ROLE_SANDBOX_HUB, "华为超级中转站 (SuperHub)", "跨沙箱图文批量暂存与投递"},
            {"com.huawei.hiaction", ROLE_SCREEN_OCR, "华为智慧识屏", "底层免弹窗图文识别"},
            // 三星 OneUI Galaxy AI
            {"com.samsung.android.bixby.agent", ROLE_AGENT_GUI, "三星 Bixby / Galaxy AI Agent", "系统级跨应用动作编排"},
            {"com.samsung.android.app.interpreter", ROLE_TRANSLATE, "三星 Galaxy AI 实时同传", "系统级双语同声传译"},
            {"com.samsung.android.aicore", ROLE_NPU_ENGINE, "三星 Galaxy AICore (Gemini Nano)", "端侧 NPU 推理底座"},
            // Google Pixel / 类原生 GMS
            {"com.google.android.aicore", ROLE_NPU_ENGINE, "Google AICore (Gemini Nano)", "Android 原生端侧模型底座"},
            {"com.google.android.as", ROLE_TRANSLATE, "Android System Intelligence (实时字幕)", "系统内录 Live Caption 与识屏"}
    };

    public static JSONArray discoverAll(Context ctx) {
        Map<String, JSONObject> found = new LinkedHashMap<>();
        PackageManager pm = ctx.getPackageManager();

        // 第 1 层：扫描已知多品牌适配器，并动态内省其真实导出 Activity 与权限要求
        for (String[] seed : MULTI_BRAND_SEEDS) {
            String pkg = seed[0];
            PackageInfo pi = getPackageInfoSafe(pm, pkg);
            if (pi == null) continue;
            JSONObject entry = inspectPackageCapabilities(ctx, pm, pi, seed[1], seed[2], seed[3]);
            found.put(pkg, entry);
        }

        // 第 2 层：零硬编码动态发现未知品牌系统级 AI 包（扫描所有带系统签名的 AI/识屏/翻译/助手包）
        try {
            List<PackageInfo> all = pm.getInstalledPackages(0);
            for (PackageInfo pi : all) {
                if (pi == null || pi.applicationInfo == null) continue;
                String pkg = pi.packageName;
                if (found.containsKey(pkg) || ctx.getPackageName().equals(pkg)) continue;
                boolean isSystem = (pi.applicationInfo.flags
                        & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
                if (!isSystem) continue;

                String low = pkg.toLowerCase(Locale.ROOT);
                String inferredRole = null;
                if (low.contains("voiceassist") || low.contains("vassistant") || low.contains("copilot")
                        || low.contains("speechassist") || low.contains("aicy")) {
                    inferredRole = ROLE_AGENT_GUI;
                } else if (low.contains("translat") || low.contains("interpret")) {
                    inferredRole = ROLE_TRANSLATE;
                } else if (low.contains("ocr") || low.contains("screenrecog") || low.contains("contentextension")) {
                    inferredRole = ROLE_SCREEN_OCR;
                } else if (low.contains("superhub") || low.contains("magicdrag") || low.contains("gravitation")) {
                    inferredRole = ROLE_SANDBOX_HUB;
                } else if (low.contains("aiengine") || low.contains("aicore") || low.contains("aimodel")) {
                    inferredRole = ROLE_NPU_ENGINE;
                }
                if (inferredRole != null) {
                    PackageInfo fullPi = getPackageInfoSafe(pm, pkg);
                    if (fullPi != null) {
                        CharSequence labelCs = fullPi.applicationInfo.loadLabel(pm);
                        String label = labelCs != null ? labelCs.toString() : pkg;
                        found.put(pkg, inspectPackageCapabilities(
                                ctx, pm, fullPi, inferredRole, label + " (动态发现系统特权组件)",
                                "系统签名原生 AI 能力组件 (" + Build.MANUFACTURER + ")"));
                    }
                }
            }
        } catch (Throwable ignored) {}

        // 第 3 层：扫描全系统公开导出的 ACTION_PROCESS_TEXT (划词翻译/AI润色/摘要总线)
        try {
            Intent pt = new Intent(Intent.ACTION_PROCESS_TEXT);
            pt.setType("text/plain");
            List<ResolveInfo> ptList = pm.queryIntentActivities(pt, 0);
            if (ptList != null) {
                for (ResolveInfo ri : ptList) {
                    if (ri == null || ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (ctx.getPackageName().equals(pkg)) continue;
                    JSONObject existing = found.get(pkg);
                    String comp = pkg + "/" + ri.activityInfo.name;
                    if (existing != null) {
                        existing.put("processTextComponent", comp);
                    }
                }
            }
        } catch (Throwable ignored) {}

        JSONArray arr = new JSONArray();
        for (JSONObject o : found.values()) arr.put(o);
        return arr;
    }

    private static PackageInfo getPackageInfoSafe(PackageManager pm, String pkg) {
        try {
            return pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES);
        } catch (Throwable t) {
            return null;
        }
    }

    private static JSONObject inspectPackageCapabilities(
            Context ctx,
            PackageManager pm,
            PackageInfo pi,
            String role,
            String friendlyName,
            String desc
    ) {
        JSONObject o = new JSONObject();
        try {
            String pkg = pi.packageName;
            o.put("pkg", pkg);
            o.put("role", role);
            o.put("name", friendlyName);
            o.put("capability", desc);

            String directComponent = "";
            String privilegedComponent = "";

            Intent launcher = pm.getLaunchIntentForPackage(pkg);
            if (launcher != null && launcher.getComponent() != null) {
                directComponent = launcher.getComponent().flattenToShortString();
            }

            if (pi.activities != null) {
                for (ActivityInfo ai : pi.activities) {
                    if (ai == null || ai.name == null) continue;
                    String n = ai.name;
                    String low = n.toLowerCase(Locale.ROOT);
                    boolean permOk = (ai.permission == null || ai.permission.isEmpty()
                            || ctx.checkSelfPermission(ai.permission) == PackageManager.PERMISSION_GRANTED);

                    boolean noise = low.contains("permission") || low.contains("auth") || low.contains("login")
                            || low.contains("privacy") || low.contains("setting") || low.contains("preference")
                            || low.contains("guide") || low.contains("about") || low.contains("splash")
                            || low.contains("dialog");
                    if (noise) continue;

                    boolean interesting = low.contains("agent") || low.contains("float")
                            || low.contains("externalinterface") || low.contains("translate")
                            || low.contains("ocr") || low.contains("wakeup") || low.contains("aichat");
                    if (!interesting) continue;

                    String flat = new ComponentName(pkg, n).flattenToShortString();
                    if (ai.exported && permOk) {
                        // 优先选 AgentChatActivity / FaceToFaceTranslate / ExternalInterfaceActivity 等无权限拦截的公开入口
                        if (directComponent.isEmpty() || low.contains("agent") || low.contains("translate") || low.contains("wakeup")) {
                            directComponent = flat;
                        }
                    } else {
                        // 受保护的半屏/悬浮入口（如 FloatChatActivity），标记仅供 uid=2000/su 特权通道调用
                        if (privilegedComponent.isEmpty() || low.contains("float")) {
                            privilegedComponent = flat;
                        }
                    }
                }
            }

            o.put("directEntry", directComponent);
            o.put("privilegedEntry", privilegedComponent);
            o.put("callable", !directComponent.isEmpty() || !privilegedComponent.isEmpty());
        } catch (Throwable ignored) {}
        return o;
    }

    /**
     * 大管家全自动调度入口：无需用户手点任何按钮，管家根据对话意图自动匹配当前手机品牌的原生高权限 AI 组件并安全拉起！
     */
    public static String invokeByRole(Context ctx, String requestedRole, String payloadText) {
        JSONArray matrix = discoverAll(ctx);
        JSONObject best = null;
        for (int i = 0; i < matrix.length(); i++) {
            JSONObject item = matrix.optJSONObject(i);
            if (item != null && requestedRole.equalsIgnoreCase(item.optString("role"))) {
                best = item;
                if (item.optBoolean("callable")) break;
            }
        }
        if (best == null) {
            return "当前设备未探测到 [" + requestedRole + "] 类型的厂商内置高权限组件，管家将自动改用 ShellMind 自身通用通道执行。";
        }

        String pkg = best.optString("pkg");
        String name = best.optString("name");
        String privComp = best.optString("privilegedEntry");
        String directComp = best.optString("directEntry");
        String procTextComp = best.optString("processTextComponent");
        String cleanText = payloadText != null ? payloadText.trim() : "";

        // 1. 若请求翻译且存在公开 ACTION_PROCESS_TEXT 入口且带文本，零风控直接投递文本翻译！
        if (ROLE_TRANSLATE.equalsIgnoreCase(requestedRole) && !cleanText.isEmpty() && !procTextComp.isEmpty()) {
            try {
                ComponentName cn = ComponentName.unflattenFromString(procTextComp);
                if (cn != null) {
                    Intent pt = new Intent(Intent.ACTION_PROCESS_TEXT);
                    pt.setComponent(cn);
                    pt.setType("text/plain");
                    pt.putExtra(Intent.EXTRA_PROCESS_TEXT, cleanText);
                    pt.putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true);
                    pt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(pt);
                    return "✅ 管家已调起本机原厂「" + name + "」处理文本：" + cleanText;
                }
            } catch (Throwable ignored) {}
        }

        // 2. 若当前 uid=2000 (隐身 Shizuku 中枢已授权) 或 Root 可用，可无视 exported/signature 限制直接拉起半屏特权入口！
        boolean canRunShellUid = PrivilegeExecutor.isShizukuGranted() || PrivilegeExecutor.hasSuBinary();
        if (!privComp.isEmpty() && canRunShellUid && PrivilegeExecutor.isValidPackageOrComponent(privComp)) {
            String cmd = "am start -n " + PrivilegeExecutor.shQuote(privComp)
                    + (cleanText.isEmpty() ? ""
                    : (" --es query " + PrivilegeExecutor.shQuote(cleanText) + " --es text " + PrivilegeExecutor.shQuote(cleanText)));
            String res = PrivilegeExecutor.execute(PrivilegeExecutor.detectBestMode(), cmd);
            if (!res.contains("SecurityException") && !res.contains("Error")) {
                return "✅ 管家已通过高权限通道拉起「" + name + "」半屏组件 (" + privComp + ")";
            }
        }

        // 3. 标准免权限公开入口直拉（100% 预检过 exported && permOk，绝不弹 Permission Denial！）
        if (!directComp.isEmpty()) {
            try {
                ComponentName cn = ComponentName.unflattenFromString(directComp);
                if (cn != null) {
                    Intent i = new Intent();
                    i.setComponent(cn);
                    if (!cleanText.isEmpty()) {
                        i.putExtra("query", cleanText);
                        i.putExtra("text", cleanText);
                        i.putExtra("command", cleanText);
                        i.putExtra(Intent.EXTRA_TEXT, cleanText);
                    }
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    return "✅ 管家已为你打开本机原厂「" + name + "」(" + directComp + ")";
                }
            } catch (Throwable e) {
                SelfDiagnostics.log("OEM_AI", "directEntry launch err: " + e.getMessage());
            }
        }

        // 4. 未能通过 OEM 特权或公开入口拉起：直接返回未命中提示，避免与 StockAssistantScaffold 互相递归
        if (ROLE_AGENT_GUI.equalsIgnoreCase(requestedRole)) {
            return "未成功拉起「" + name + "」(" + pkg + ") 原厂代理入口，交由通用助手脚手架兜底。";
        }
        return "「" + name + "」为系统后台被动服务组件（如侧边拖放或底层 NPU 引擎），管家已在需要时协同调用。";
    }

    private static final String[][] COMPANION_AI_APPS = {
            {"com.larus.nova", "豆包", "支持实时语音通话/视频看屏/多模态问答"},
            {"com.tencent.hunyuan.app.chat", "腾讯元宝", "支持语音对话/识图解题/搜索"},
            {"com.moonshot.kimichat", "Kimi 智能助手", "支持长文档分析/语音问答"},
            {"com.aliyun.tongyi", "通义千问", "支持实时语音/视觉识图/文档处理"},
            {"com.zhipuai.qingyan", "智谱清言", "支持视频通话/多模态智能体"},
            {"com.openai.chatgpt", "ChatGPT", "支持实时语音通话/视觉识图"},
            {"com.anthropic.claude", "Claude", "支持多模态推理"},
            {"ai.perplexity.app.android", "Perplexity", "支持实时联网语音检索"}
    };

    public static JSONArray discoverCompanionAiApps(Context ctx) {
        return discoverCompanionAiApps(ctx, null);
    }

    public static JSONArray discoverCompanionAiApps(Context ctx, JSONArray staticShortcuts) {
        JSONArray out = new JSONArray();
        try {
            PackageManager pm = ctx.getPackageManager();
            for (String[] row : COMPANION_AI_APPS) {
                String pkg = row[0];
                PackageInfo pi = getPackageInfoSafe(pm, pkg);
                if (pi == null) continue;
                JSONArray matchedShortcuts = new JSONArray();
                if (staticShortcuts != null) {
                    for (int i = 0; i < staticShortcuts.length(); i++) {
                        JSONObject sc = staticShortcuts.optJSONObject(i);
                        if (sc != null && pkg.equals(sc.optString("pkg"))) {
                            matchedShortcuts.put(new JSONObject()
                                    .put("label", sc.optString("label"))
                                    .put("actionSpec", sc.optString("actionSpec")));
                        }
                    }
                }
                out.put(new JSONObject()
                        .put("pkg", pkg)
                        .put("name", row[1])
                        .put("capability", row[2])
                        .put("shortcuts", matchedShortcuts));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static String launchCompanionAi(Context ctx, String appOrPkg, String featureKeyword, boolean useFreeform) {
        String query = appOrPkg != null ? appOrPkg.trim().toLowerCase(Locale.ROOT) : "";
        String kw = featureKeyword != null ? featureKeyword.trim().toLowerCase(Locale.ROOT) : "";
        JSONObject assets = DeviceAssetCard.ensureLoaded(ctx);
        JSONArray companions = assets.optJSONArray("companionAiApps");
        if (companions == null || companions.length() == 0) {
            companions = discoverCompanionAiApps(ctx, assets.optJSONArray("staticShortcuts"));
        }

        JSONObject targetApp = null;
        for (int i = 0; i < companions.length(); i++) {
            JSONObject item = companions.optJSONObject(i);
            if (item == null) continue;
            String pkg = item.optString("pkg", "").toLowerCase(Locale.ROOT);
            String name = item.optString("name", "").toLowerCase(Locale.ROOT);
            if (query.isEmpty() || pkg.contains(query) || name.contains(query)) {
                targetApp = item;
                break;
            }
        }
        if (targetApp == null) {
            return "未在本机找到匹配的第三方多模态/通话 AI 应用（可通过标准语音/文字先安装豆包、元宝或 ChatGPT 等协同助手）。";
        }

        String pkg = targetApp.optString("pkg");
        String appName = targetApp.optString("name");
        JSONArray shortcuts = targetApp.optJSONArray("shortcuts");
        if (!kw.isEmpty() && shortcuts != null) {
            for (int i = 0; i < shortcuts.length(); i++) {
                JSONObject sc = shortcuts.optJSONObject(i);
                if (sc == null) continue;
                String label = sc.optString("label", "");
                if (label.toLowerCase(Locale.ROOT).contains(kw)) {
                    String spec = sc.optString("actionSpec");
                    if (useFreeform) {
                        if (spec.startsWith("comp:")) {
                            String comp = spec.substring(5);
                            int sep = comp.indexOf("|act:");
                            if (sep > 0) comp = comp.substring(0, sep);
                            return ParallelWindowRunner.launchFreeform(ctx, comp, "center");
                        }
                    }
                    if (DeviceAssetCard.launchActionSpec(ctx, spec)) {
                        return "✅ 大管家已拉起第三方协同助手「" + appName + " · " + label + "」";
                    }
                }
            }
        }

        if (useFreeform) {
            return ParallelWindowRunner.launchFreeform(ctx, pkg, "center");
        }
        if (DeviceAssetCard.launchActionSpec(ctx, "pkg:" + pkg)) {
            return "✅ 大管家已拉起第三方协同助手「" + appName + "」(" + pkg + ")";
        }
        return "⚠ 无法拉起「" + appName + "」(" + pkg + ")";
    }
}
