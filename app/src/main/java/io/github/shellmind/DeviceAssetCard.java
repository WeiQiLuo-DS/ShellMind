package io.github.shellmind;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 鲁班同构「本机资产卡」(device-assets.json)：
 * 1. 只收可直接调用的高确定性资产（通用系统直控开关与外置 OEM 配方、已验证应用深链 Scheme、原厂助手能力、关键目录、已学习确定性边）；
 * 2. 会话首轮冻结快照注入 System Prompt 头部，保护云端大模型 96%+ KV Cache 命中率；
 * 3. 探索成功的新入口/原厂助手原子指令支持确定性写回 (writebackVerifiedRoute)，一次跑通终身 1 步直达。
 */
public class DeviceAssetCard {

    private static final String ASSET_FILENAME = "device-assets.json";
    private static volatile JSONObject cachedRoot;
    private static volatile String frozenSessionPromptBlock;
    private static final Map<String, String> APP_LABEL_TO_PKG = new ConcurrentHashMap<>();

    private static final String[][] KNOWN_PORTALS = {
            {"支付宝扫一扫", "com.eg.android.AlipayGphone", "alipays://platformapi/startapp?appId=10000007", "P0直达扫码"},
            {"支付宝付款码", "com.eg.android.AlipayGphone", "alipays://platformapi/startapp?appId=20000056", "P0直达付款码"},
            {"支付宝乘车码", "com.eg.android.AlipayGphone", "alipays://platformapi/startapp?appId=200011235", "P0直达乘车码"},
            {"淘宝搜索", "com.taobao.taobao", "taobao://s.taobao.com/?q={query}", "P0带词直搜"},
            {"京东搜索", "com.jingdong.app.mall", "openapp.jdmobile://virtual?params=%7B%22category%22%3A%22jump%22%2C%22des%22%3A%22search%22%2C%22keyWord%22%3A%22{query}%22%7D", "P0带词直搜"},
            {"美团搜索", "com.sankuai.meituan", "imeituan://www.meituan.com/search?q={query}", "P0带词直搜"},
            {"哔哩哔哩搜索", "tv.danmaku.bili", "bilibili://search?keyword={query}", "P0带词直搜"},
            {"高德地图导航", "com.autonavi.minimap", "androidamap://poi?sourceApplication=shellmind&keywords={query}&dev=0", "P0带词直搜"},
            {"微信主界面", "com.tencent.mm", "weixin://", "P0秒开微信"}
    };

    private static final String CURRENT_SCHEMA = "luban-mobile-device-assets-v2.5";

    public static synchronized JSONObject ensureLoaded(Context ctx) {
        File f = new File(ctx.getFilesDir(), ASSET_FILENAME);
        if (cachedRoot != null && f.exists()
                && CURRENT_SCHEMA.equals(cachedRoot.optString("schema"))
                && cachedRoot.has("staticShortcuts")
                && cachedRoot.has("companionAiApps")) {
            return cachedRoot;
        }
        if (f.exists() && f.length() > 10) {
            try (FileInputStream fis = new FileInputStream(f)) {
                byte[] buf = new byte[(int) f.length()];
                int n = fis.read(buf);
                if (n > 0) {
                    JSONObject parsed = new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
                    cachedRoot = parsed;
                    if (CURRENT_SCHEMA.equals(parsed.optString("schema"))
                            && parsed.has("staticShortcuts")
                            && parsed.has("companionAiApps")) {
                        rebuildAppLookupFromLauncher(ctx);
                        return cachedRoot;
                    }
                }
            } catch (Throwable ignored) {}
        }
        return rescanAndPersist(ctx);
    }

    public static synchronized JSONObject rescanAndPersist(Context ctx) {
        JSONObject prevRoutes = new JSONObject();
        if (cachedRoot != null && cachedRoot.has("verifiedRoutes")) {
            prevRoutes = cachedRoot.optJSONObject("verifiedRoutes");
            if (prevRoutes == null) prevRoutes = new JSONObject();
        }

        JSONObject root = new JSONObject();
        try {
            root.put("verifiedRoutes", prevRoutes);
            root.put("schema", CURRENT_SCHEMA);
            root.put("deviceTag", Build.MANUFACTURER + " " + Build.MODEL + " (SDK " + Build.VERSION.SDK_INT + ")");
            root.put("defaultIme", Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD));

            // 0. 本应用自身架构、永久过户火种权限家底与内部模块自省卡 (Self-Asset Blueprint)
            root.put("selfBlueprint", SelfDiagnostics.buildSelfBlueprintJson(ctx));

            // 0.5 厂商内置高权限大模型矩阵探测（OemPrivilegeDiscovery 动态发现 + 外部 oem-recipes/ 社区配方融合）
            JSONArray oemAi = OemPrivilegeDiscovery.discoverAll(ctx);
            mergeExternalOemRecipes(ctx, oemAi);
            root.put("oemAiMatrix", oemAi);

            // 1. 通用硬件与系统直控开关（绝不硬编码单一厂商私有开关，厂商专属路径由 oem-recipes/*.json 或 verifiedRoutes 动态扩展）
            JSONArray hw = new JSONArray();
            String peakRr = Settings.System.getString(ctx.getContentResolver(), "peak_refresh_rate");
            if (peakRr != null) {
                hw.put(makeHwAsset("peak_refresh_rate", "屏幕峰值刷新率 (AOSP)",
                        "Settings.System:peak_refresh_rate", peakRr));
            }
            String zenCur = Settings.Global.getString(ctx.getContentResolver(), "zen_mode");
            hw.put(makeHwAsset("dnd", "系统勿扰模式",
                    "NotificationManager.setInterruptionFilter / Settings.Global:zen_mode",
                    zenCur != null ? zenCur : "0"));
            String brightCur = Settings.System.getString(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
            hw.put(makeHwAsset("brightness", "屏幕亮度调节",
                    "Settings.System:screen_brightness (1~255)",
                    brightCur != null ? brightCur : "auto"));
            hw.put(makeHwAsset("volume", "媒体音量与静音控制", "AudioManager.STREAM_MUSIC", "ready"));
            hw.put(makeHwAsset("flashlight", "相机闪光灯手电筒", "CameraManager.setTorchMode(0, true/false)", "ready"));
            hw.put(makeHwAsset("clean_shield", "游戏/银行素机净空护盾", "PrivilegeSeedManager.enterCleanShieldMode", "ready"));
            root.put("hardwareControls", hw);

            // 2. 原厂语音助手画像
            root.put("stockAssistant", StockAssistantScaffold.detectProfileJson(ctx));

            // 3. 已安装应用直达传送门 (P0/P3)
            JSONArray portals = new JSONArray();
            for (String[] kp : KNOWN_PORTALS) {
                boolean installed = hasPackage(ctx, kp[1]);
                if (installed) {
                    JSONObject p = new JSONObject();
                    p.put("name", kp[0]);
                    p.put("pkg", kp[1]);
                    p.put("uriTemplate", kp[2]);
                    p.put("tier", kp[3]);
                    portals.put(p);
                }
            }
            root.put("appPortals", portals);

            // 3.5 X 光跨应用静态 shortcuts.xml & 真实 Scheme 探测 + 第三方协同 AI 应用发现
            JSONObject xray = XRayPortalScanner.scanAllPortalsAndShortcuts(ctx);
            JSONArray scArr = xray.optJSONArray("staticShortcuts") != null
                    ? xray.optJSONArray("staticShortcuts") : new JSONArray();
            root.put("staticShortcuts", scArr);
            root.put("discoveredSchemes", xray.optJSONArray("discoveredSchemes") != null
                    ? xray.optJSONArray("discoveredSchemes") : new JSONArray());
            root.put("companionAiApps", OemPrivilegeDiscovery.discoverCompanionAiApps(ctx, scArr));

            // 4. 已安装常用启动器应用索引
            rebuildAppLookupFromLauncher(ctx);
            JSONArray appsArr = new JSONArray();
            int count = 0;
            for (Map.Entry<String, String> e : APP_LABEL_TO_PKG.entrySet()) {
                if (count++ >= 48) break;
                appsArr.put(e.getKey() + " -> " + e.getValue());
            }
            root.put("installedAppsSample", appsArr);
            root.put("installedAppsTotal", APP_LABEL_TO_PKG.size());

            // 5. 关键高频目录
            JSONArray dirs = new JSONArray();
            File ext = Environment.getExternalStorageDirectory();
            String[][] candidateDirs = {
                    {"系统下载目录", new File(ext, "Download").getAbsolutePath()},
                    {"微信接收文件", new File(ext, "Android/data/com.tencent.mm/MicroMsg/Download").getAbsolutePath()},
                    {"系统截屏目录", new File(ext, "Pictures/Screenshots").getAbsolutePath()},
                    {"相机相册目录", new File(ext, "DCIM/Camera").getAbsolutePath()}
            };
            for (String[] d : candidateDirs) {
                JSONObject dobj = new JSONObject();
                dobj.put("label", d[0]);
                dobj.put("path", d[1]);
                dobj.put("exists", new File(d[1]).exists());
                dirs.put(dobj);
            }
            root.put("keyDirectories", dirs);

            // 6. 已验证确定性跳转边与自定义捷径（增量写回区）
            root.put("verifiedRoutes", prevRoutes);
        } catch (Throwable ignored) {}

        cachedRoot = root;
        persistQuietly(ctx, root);
        resetFrozenSessionCache();
        FastNluEngine.invalidateAutomaton();
        return root;
    }

    private static void mergeExternalOemRecipes(Context ctx, JSONArray oemAi) {
        try {
            File dir = new File(ctx.getFilesDir(), "oem-recipes");
            if (!dir.exists()) {
                dir.mkdirs();
                File sample = new File(dir, "_example_schema.json");
                JSONObject tpl = new JSONObject()
                        .put("_comment", "社区外部 OEM 特权配方示例：将匹配 pkg 的真实文件放入 oem-recipes/*.json 即可免重新编译自动合并到资产卡")
                        .put("enabled", false)
                        .put("pkg", "com.example.oem.assistant")
                        .put("role", OemPrivilegeDiscovery.ROLE_AGENT_GUI)
                        .put("name", "示例厂商助手")
                        .put("capability", "说明文字")
                        .put("directEntry", "com.example.oem.assistant/.AgentActivity")
                        .put("privilegedEntry", "");
                try (FileOutputStream fos = new FileOutputStream(sample)) {
                    fos.write(tpl.toString(2).getBytes(StandardCharsets.UTF_8));
                } catch (Throwable ignored) {}
                return;
            }
            File[] files = dir.listFiles((d, n) -> n.endsWith(".json") && !n.startsWith("_"));
            if (files == null) return;
            for (File f : files) {
                try (FileInputStream fis = new FileInputStream(f)) {
                    byte[] buf = new byte[(int) Math.min(f.length(), 65536)];
                    int n = fis.read(buf);
                    if (n <= 0) continue;
                    JSONObject recipe = new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
                    if (!recipe.optBoolean("enabled", true)) continue;
                    String pkg = recipe.optString("pkg", "").trim();
                    if (pkg.isEmpty() || !hasPackage(ctx, pkg)) continue;
                    boolean updated = false;
                    for (int i = 0; i < oemAi.length(); i++) {
                        JSONObject existing = oemAi.optJSONObject(i);
                        if (existing != null && pkg.equals(existing.optString("pkg"))) {
                            if (!recipe.optString("name").isEmpty()) existing.put("name", recipe.optString("name"));
                            if (!recipe.optString("capability").isEmpty()) existing.put("capability", recipe.optString("capability"));
                            if (!recipe.optString("directEntry").isEmpty()) existing.put("directEntry", recipe.optString("directEntry"));
                            if (!recipe.optString("privilegedEntry").isEmpty()) existing.put("privilegedEntry", recipe.optString("privilegedEntry"));
                            updated = true;
                            break;
                        }
                    }
                    if (!updated) {
                        recipe.put("callable", !recipe.optString("directEntry").isEmpty()
                                || !recipe.optString("privilegedEntry").isEmpty());
                        oemAi.put(recipe);
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    private static void rebuildAppLookupFromLauncher(Context ctx) {
        APP_LABEL_TO_PKG.clear();
        try {
            PackageManager pm = ctx.getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN, null);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> list = pm.queryIntentActivities(main, 0);
            for (ResolveInfo ri : list) {
                if (ri == null || ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                CharSequence labelCs = ri.loadLabel(pm);
                String label = labelCs != null ? labelCs.toString().trim() : "";
                if (!label.isEmpty() && !pkg.isEmpty()) {
                    APP_LABEL_TO_PKG.put(label, pkg);
                }
            }
        } catch (Throwable ignored) {}
    }

    public static Map<String, String> getInstalledAppMap(Context ctx) {
        if (APP_LABEL_TO_PKG.isEmpty()) ensureLoaded(ctx);
        return APP_LABEL_TO_PKG;
    }

    /**
     * 确定性资产写回：跑通的新应用路径或原厂助手原子指令立即写回本地 JSON（不立即污染当轮冻结前缀）
     */
    public static synchronized void writebackVerifiedRoute(Context ctx, String intentKey, String actionSpec, String note) {
        if (intentKey == null || intentKey.trim().isEmpty()) return;
        JSONObject root = ensureLoaded(ctx);
        try {
            JSONObject routes = root.optJSONObject("verifiedRoutes");
            if (routes == null) {
                routes = new JSONObject();
                root.put("verifiedRoutes", routes);
            }
            JSONObject item = new JSONObject();
            item.put("actionSpec", actionSpec);
            item.put("note", note != null ? note : "");
            item.put("verifiedAt", System.currentTimeMillis());
            routes.put(intentKey.trim(), item);
            persistQuietly(ctx, root);
            FastNluEngine.invalidateAutomaton();
        } catch (Throwable ignored) {}
    }

    /**
     * 获取会话级冻结的紧凑资产前缀块（保护云端 KV Cache 96%+ 命中率）
     */
    public static synchronized String getFrozenPromptBlock(Context ctx) {
        if (frozenSessionPromptBlock != null) return frozenSessionPromptBlock;
        frozenSessionPromptBlock = renderCompactMarkdown(ctx);
        return frozenSessionPromptBlock;
    }

    public static synchronized void resetFrozenSessionCache() {
        frozenSessionPromptBlock = null;
    }

    public static String renderCompactMarkdown(Context ctx) {
        return renderFilteredMarkdown(ctx, "prompt");
    }

    /**
     * 分类渲染纯静态资产卡（filter 支持: "all" | "self" | "oem" | "portals" | "learned" | "prompt"）
     */
    public static String renderFilteredMarkdown(Context ctx, String filter) {
        String f = filter == null ? "all" : filter.toLowerCase(Locale.ROOT).trim();
        boolean isPrompt = "prompt".equals(f);
        boolean showAll = "all".equals(f) || isPrompt;
        boolean showSelf = showAll || "self".equals(f);
        boolean showOem = showAll || "oem".equals(f);
        boolean showPortals = showAll || "portals".equals(f);
        boolean showLearned = showAll || "learned".equals(f);

        JSONObject root = ensureLoaded(ctx);
        JSONObject liveSelf = SelfDiagnostics.buildSelfBlueprintJson(ctx);
        JSONObject perms = liveSelf.optJSONObject("graftedPermissions");
        JSONObject rt = liveSelf.optJSONObject("runtimeState");

        StringBuilder sb = new StringBuilder();

        if (showSelf) {
            sb.append("### 0. ShellMind 本应用自身权限家底与内部架构 (Self-Blueprint)\n");
            sb.append("- **核心权限真相**：").append(liveSelf.optString("architectureNote")).append('\n');
            if (perms != null) {
                sb.append("- **已永久激活火种权限 (实时真值)**：")
                        .append("`WRITE_SECURE_SETTINGS=").append(perms.optBoolean("WRITE_SECURE_SETTINGS")).append("`, ")
                        .append("`WRITE_SETTINGS=").append(perms.optBoolean("WRITE_SETTINGS")).append("`, ")
                        .append("`DUMP=").append(perms.optBoolean("DUMP")).append("`, ")
                        .append("`USAGE_STATS=").append(perms.optBoolean("PACKAGE_USAGE_STATS")).append("`, ")
                        .append("`OVERLAY=").append(perms.optBoolean("SYSTEM_ALERT_WINDOW")).append("`, ")
                        .append("`RECORD_AUDIO=").append(perms.optBoolean("RECORD_AUDIO")).append("`, ")
                        .append("`NOTIF_LISTENER=").append(perms.optBoolean("BIND_NOTIFICATION_LISTENER")).append("`, ")
                        .append("`ROLE_ASSISTANT=").append(perms.optBoolean("ROLE_ASSISTANT_ACTIVE")).append("`\n");
            }
            if (rt != null) {
                sb.append("- **当前自身运行态**：通道=`").append(rt.optString("privilegeChannel"))
                        .append("`，悬浮球挂载=`").append(rt.optBoolean("hudFloatingActive"))
                        .append("`，直听语音引擎=`").append(rt.optString("voiceEngineResolved"))
                        .append("`，耳机连接=`").append(rt.optBoolean("headsetConnected")).append("`\n");
            }
            sb.append("- **自排查工具**：排查本应用自身故障（如语音、悬浮球、权限）时，直接调用 `inspect_self_diagnostics` 获取 6 缝体检与内部毫秒级错误码日志。\n\n");
        }

        if (showOem) {
            sb.append("### 1. 本机硬件与厂商高权限 AI 矩阵 (").append(root.optString("deviceTag")).append(")\n");
            sb.append("- **默认语音/输入法**：`").append(root.optString("defaultIme")).append("`\n");

            JSONArray oemAi = root.optJSONArray("oemAiMatrix");
            if (oemAi != null && oemAi.length() > 0) {
                sb.append("- **动态探测到的厂商高权限组件 (").append(oemAi.length()).append(" 项 · 跨品牌统一适配)**：\n");
                for (int i = 0; i < oemAi.length(); i++) {
                    JSONObject item = oemAi.optJSONObject(i);
                    if (item != null) {
                        String role = item.optString("role", "");
                        String direct = item.optString("directEntry", "");
                        String priv = item.optString("privilegedEntry", "");
                        sb.append("  - **").append(item.optString("name")).append("**")
                                .append(role.isEmpty() ? "" : " [`" + role + "`]")
                                .append(" (`").append(item.optString("pkg")).append("`)：")
                                .append(item.optString("capability"));
                        if (!direct.isEmpty()) sb.append(" · 直拉=`").append(direct).append("`");
                        if (!priv.isEmpty()) sb.append(" · 特权=`").append(priv).append("`");
                        sb.append('\n');
                    }
                }
            } else {
                sb.append("- **厂商高权限 AI 组件**：未探测到预装系统 AI 包，已全量走 ShellMind 自有底层通道。\n");
            }

            JSONObject sa = root.optJSONObject("stockAssistant");
            if (sa != null) {
                sb.append("- **原厂语音助手**：").append(sa.optString("brandLabel"))
                        .append(" (`").append(sa.optString("pkg")).append("`, 状态: ")
                        .append(sa.optBoolean("installed") ? "已就绪" : "未安装").append(")\n");
            }

            JSONArray compAi = root.optJSONArray("companionAiApps");
            if (compAi != null && compAi.length() > 0) {
                sb.append("- **本机已装第三方协同 AI（可随时通过 `launch_companion_ai` 拉起通话/识屏）**：");
                for (int i = 0; i < compAi.length(); i++) {
                    JSONObject item = compAi.optJSONObject(i);
                    if (item == null) continue;
                    if (i > 0) sb.append("、");
                    sb.append("**").append(item.optString("name")).append("** (`").append(item.optString("pkg")).append("`)");
                }
                sb.append('\n');
            }

            JSONArray hw = root.optJSONArray("hardwareControls");
            if (hw != null && hw.length() > 0) {
                sb.append("- **硬件与系统直控开关**：\n");
                for (int i = 0; i < hw.length(); i++) {
                    JSONObject h = hw.optJSONObject(i);
                    if (h != null) {
                        sb.append("  - **").append(h.optString("label")).append("**：`")
                                .append(h.optString("mechanism")).append("` (当前=`")
                                .append(h.optString("currentValue")).append("`)\n");
                    }
                }
            }
            sb.append('\n');
        }

        if (showPortals) {
            sb.append("### 2. 跨应用无障碍传送门与 X 光快捷入口\n");
            JSONArray portals = root.optJSONArray("appPortals");
            if (portals != null && portals.length() > 0) {
                sb.append("- **已验证深链直达传送门 (").append(portals.length()).append(" 项)**：\n");
                for (int i = 0; i < portals.length(); i++) {
                    JSONObject p = portals.optJSONObject(i);
                    if (p != null) {
                        sb.append("  - **").append(p.optString("name")).append("** [`")
                                .append(p.optString("tier")).append("`]：`")
                                .append(p.optString("uriTemplate")).append("`\n");
                    }
                }
            }

            JSONArray shortcuts = root.optJSONArray("staticShortcuts");
            if (shortcuts != null && shortcuts.length() > 0) {
                int cap = isPrompt ? Math.min(18, shortcuts.length()) : Math.min(48, shortcuts.length());
                sb.append("- **X 光透视静态 Shortcuts 入口 (已发现 ").append(shortcuts.length())
                        .append(" 项").append(shortcuts.length() > cap ? "，展示前 " + cap + " 项" : "").append(")**：\n");
                for (int i = 0; i < cap; i++) {
                    JSONObject sc = shortcuts.optJSONObject(i);
                    if (sc != null) {
                        sb.append("  - **").append(sc.optString("appLabel")).append(" · ")
                                .append(sc.optString("label")).append("** ➔ `")
                                .append(sc.optString("actionSpec")).append("`\n");
                    }
                }
            }

            JSONArray schemes = root.optJSONArray("discoveredSchemes");
            if (schemes != null && schemes.length() > 0) {
                sb.append("- **已验证 URL Scheme 探测 (").append(schemes.length()).append(" 项)**：");
                for (int i = 0; i < schemes.length(); i++) {
                    JSONObject item = schemes.optJSONObject(i);
                    if (item != null) {
                        if (i > 0) sb.append("、");
                        sb.append(item.optString("label")).append("(`").append(item.optString("scheme")).append("://`)");
                    }
                }
                sb.append('\n');
            }
            if (!isPrompt) {
                sb.append("- **已索引本机应用总数**：").append(root.optInt("installedAppsTotal", 0)).append(" 个\n");
            }
            sb.append('\n');
        }

        if (showLearned) {
            sb.append("### 3. 已学习确定性跳转路径 (<1ms 快反射索引)\n");
            JSONObject routes = root.optJSONObject("verifiedRoutes");
            if (routes != null && routes.length() > 0) {
                sb.append("- **已固化路径 (").append(routes.length()).append(" 条)**：\n");
                JSONArray names = routes.names();
                if (names != null) {
                    for (int i = 0; i < names.length(); i++) {
                        String k = names.optString(i);
                        JSONObject r = routes.optJSONObject(k);
                        if (r != null) {
                            sb.append("  - `").append(k).append("` ➔ `").append(r.optString("actionSpec")).append("`");
                            String note = r.optString("note", "");
                            if (!note.isEmpty()) sb.append(" （").append(note).append("）");
                            sb.append('\n');
                        }
                    }
                }
            } else {
                sb.append("- 暂无后天学习记录。首次通过云端大管家跑通新跨应用操作后，系统会自动写回此处，下次说话 `<1ms` 秒执行。\n");
            }
        }
        return sb.toString();
    }

    public static boolean launchActionSpec(Context ctx, String actionSpec) {
        if (ctx == null || actionSpec == null || actionSpec.trim().isEmpty()) return false;
        String spec = actionSpec.trim();
        if (XRayPortalScanner.launchActionSpec(ctx, spec)) {
            return true;
        }
        if (spec.startsWith("oem:")) {
            String rest = spec.substring(4);
            int idx = rest.indexOf(':');
            String role = idx > 0 ? rest.substring(0, idx).trim() : rest.trim();
            String payload = idx > 0 ? rest.substring(idx + 1).trim() : "";
            String out = OemPrivilegeDiscovery.invokeByRole(ctx, role, payload);
            return out.startsWith("✅");
        }
        if (spec.startsWith("shell:") || spec.startsWith("am ") || spec.startsWith("settings ") || spec.startsWith("cmd ")) {
            String cmd = spec.startsWith("shell:") ? spec.substring(6).trim() : spec;
            String out = PrivilegeExecutor.execute(PrivilegeExecutor.detectBestMode(), cmd);
            return out != null && !out.startsWith("[");
        }
        return false;
    }

    public static boolean launchUriPortal(Context ctx, String uriStr) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uriStr));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasPackage(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static JSONObject makeHwAsset(String id, String label, String mechanism, String curVal) throws Exception {
        return new JSONObject()
                .put("id", id)
                .put("label", label)
                .put("mechanism", mechanism)
                .put("currentValue", curVal);
    }

    private static void persistQuietly(Context ctx, JSONObject root) {
        try (FileOutputStream fos = new FileOutputStream(new File(ctx.getFilesDir(), ASSET_FILENAME))) {
            fos.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
    }
}
