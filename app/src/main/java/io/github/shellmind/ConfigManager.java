package io.github.shellmind;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.Iterator;

/**
 * 鲁班移动工作台 (ShellMind v2.0) 全局模块化配置中心：
 * 1. 12 个零耦合独立零件开关（随时可关停任一零件而不影响其他链路）
 * 2. 3 套一键预设档位（默认：静默无感档 —— L0 微胶囊 + 禁 TTS 播报 + 分段微震）
 * 3. 7 维用户自定义配置 + AI update_config 热补丁 + 脱敏 JSON 导入导出（强制剥离 api_key 与 luban_token）
 */
public class ConfigManager {

    public static final String PREFS_NAME = "shellmind_cfg";
    private static final SecureRandom PAIR_RNG = new SecureRandom();

    public static final String[][] PARTS = {
            {"overlay-hud", "悬浮球与语音小窗", "贴边悬浮球、语音小窗与屏幕操作指示"},
            {"wakeup-router", "多入口快速唤醒", "控制中心开关、桌面长按快捷方式、系统语音助手"},
            {"ime-voice", "输入法与系统语音直通", "调用本机输入法或语音识别服务直接听指令"},
            {"fast-nlu-assets", "本地秒执行与功能清单", "常见系统控制本地不联网秒完成，支持记下新快捷操作"},
            {"self-adb-shield", "免电脑长期授权与防检测隐身", "拔线长期有效授权、用完即关辅助权限、游戏银行隐身"},
            {"stock-assistant-scaffold", "手机自带语音助手协同", "自动识别并调用手机原厂助手完成简单系统指令"},
            {"x-ray-portal", "应用直达快捷入口", "扫描本机应用快捷入口，跳过开屏直达目标页面"},
            {"parallel-runner", "分步协同与剪贴板安全写入", "按步骤控制界面操作与安全填写文字"},
            {"notif-responder", "通知读取与锁屏快捷回复", "自动记下取件码并支持在通知里直接回复消息"},
            {"dual-memory", "临时备忘与长期偏好记忆", "自动清理临时待办，分开记录个人长期偏好"},
            {"luban-remote", "桌面鲁班远程联动", "连接电脑端 DSH 鲁班工作台，支持免手机 API 协同与远程拍板（自动发现动态端口）"},
            {"dropin-skills", "动态配置与脱敏导入导出", "支持随时修改设置/外观，并在导入导出时自动剥离密钥"}
    };

    public static final String PROFILE_SILENT = "SILENT_CAPSULE";
    public static final String PROFILE_HEADSET = "HEADSET_VOICE";
    public static final String PROFILE_GEEK = "GEEK_HARNESS";

    public static final String TTS_OFF = "OFF";
    public static final String TTS_HEADSET_ONLY = "HEADSET_ONLY";
    public static final String TTS_VOICE_WAKE_ONLY = "VOICE_WAKE_ONLY";
    public static final String TTS_ALWAYS = "ALWAYS";

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isPartEnabled(Context ctx, String partId) {
        if (ctx == null) return true;
        return prefs(ctx).getBoolean("part_" + partId, true);
    }

    public static void setPartEnabled(Context ctx, String partId, boolean enabled) {
        prefs(ctx).edit().putBoolean("part_" + partId, enabled).apply();
    }

    public static String getProfile(Context ctx) {
        return prefs(ctx).getString("active_profile", PROFILE_SILENT);
    }

    public static void applyProfile(Context ctx, String profile) {
        SharedPreferences.Editor ed = prefs(ctx).edit();
        if (PROFILE_HEADSET.equals(profile)) {
            ed.putString("active_profile", PROFILE_HEADSET)
                    .putString("hud_default_level", "L0")
                    .putString("tts_mode", TTS_HEADSET_ONLY)
                    .putBoolean("haptic_enabled", true)
                    .putBoolean("target_halo_enabled", true);
        } else if (PROFILE_GEEK.equals(profile)) {
            ed.putString("active_profile", PROFILE_GEEK)
                    .putString("hud_default_level", "L1")
                    .putString("tts_mode", TTS_OFF)
                    .putBoolean("haptic_enabled", true)
                    .putBoolean("target_halo_enabled", true)
                    .putBoolean("luban_auto_poll", true);
        } else {
            ed.putString("active_profile", PROFILE_SILENT)
                    .putString("hud_default_level", "L0")
                    .putString("tts_mode", TTS_OFF)
                    .putBoolean("haptic_enabled", true)
                    .putBoolean("target_halo_enabled", true);
        }
        ed.apply();
    }

    public static String getTtsMode(Context ctx) {
        return prefs(ctx).getString("tts_mode", TTS_OFF);
    }

    public static void setTtsMode(Context ctx, String mode) {
        prefs(ctx).edit().putString("tts_mode", mode).apply();
    }

    public static boolean isHapticEnabled(Context ctx) {
        return prefs(ctx).getBoolean("haptic_enabled", true);
    }

    public static boolean isTargetHaloEnabled(Context ctx) {
        return prefs(ctx).getBoolean("target_halo_enabled", true);
    }

    public static String getHudDefaultLevel(Context ctx) {
        return prefs(ctx).getString("hud_default_level", "L0");
    }

    public static float getHudAlpha(Context ctx) {
        return Math.max(0.45f, Math.min(1.0f, prefs(ctx).getFloat("hud_alpha", 0.92f)));
    }

    public static String getThinkingPolicy(Context ctx) {
        return prefs(ctx).getString("thinking_policy", "AUTO");
    }

    static String normalizeLubanRouteMode(String mode) {
        if (mode == null) return "auto";
        String m = mode.trim().toLowerCase(java.util.Locale.ROOT);
        if ("prefer_luban".equals(m) || "desktop_first".equals(m)) return "prefer_luban";
        if ("local_only".equals(m)) return "local_only";
        return "auto";
    }

    public static String getLubanRouteMode(Context ctx) {
        if (ctx == null) return "auto";
        return normalizeLubanRouteMode(prefs(ctx).getString("luban_route_mode", "auto"));
    }

    public static void setLubanRouteMode(Context ctx, String mode) {
        if (ctx == null) return;
        prefs(ctx).edit().putString("luban_route_mode", normalizeLubanRouteMode(mode)).apply();
    }

    static String normalizeLubanPreferredTier(String tier) {
        if (tier == null) return "auto";
        String t = tier.trim().toLowerCase(java.util.Locale.ROOT);
        if ("l1_web".equals(t) || "errand_no_qa".equals(t) || "l3_main".equals(t)) return t;
        return "auto";
    }

    public static String getLubanPreferredTier(Context ctx) {
        if (ctx == null) return "auto";
        SharedPreferences sp = prefs(ctx);
        String raw = sp.contains("luban_preferred_tier")
                ? sp.getString("luban_preferred_tier", "auto")
                : sp.getString("luban_tier", "auto");
        return normalizeLubanPreferredTier(raw);
    }

    public static void setLubanPreferredTier(Context ctx, String tier) {
        if (ctx == null) return;
        String clean = normalizeLubanPreferredTier(tier);
        prefs(ctx).edit()
                .putString("luban_preferred_tier", clean)
                .putString("luban_tier", clean)
                .apply();
    }

    public static String getLubanTier(Context ctx) {
        return getLubanPreferredTier(ctx);
    }

    static String normalizeLubanContextMode(String mode) {
        if (mode == null) return "life";
        String m = mode.trim().toLowerCase(java.util.Locale.ROOT);
        return "engineering".equals(m) ? "engineering" : "life";
    }

    public static String getLubanContextMode(Context ctx) {
        if (ctx == null) return "life";
        return normalizeLubanContextMode(prefs(ctx).getString("luban_context_mode", "life"));
    }

    public static void setLubanContextMode(Context ctx, String mode) {
        if (ctx == null) return;
        prefs(ctx).edit().putString("luban_context_mode", normalizeLubanContextMode(mode)).apply();
    }

    public static String getApiProtocol(Context ctx) {
        return prefs(ctx).getString("api_protocol", "AUTO");
    }

    public static String getPrivacyBlacklist(Context ctx) {
        return prefs(ctx).getString("privacy_blacklist",
                "com.unionpay,com.chinamworld.main,com.icbc,com.ccb.longjiLife");
    }

    public static boolean isPackageBlacklisted(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String raw = getPrivacyBlacklist(ctx);
        for (String item : raw.split(",")) {
            String t = item.trim();
            if (!t.isEmpty() && pkg.equalsIgnoreCase(t)) return true;
        }
        return false;
    }

    public static String getLubanUrl(Context ctx) {
        if (ctx == null) return "";
        return prefs(ctx).getString("luban_url", "").trim();
    }

    public static String getLubanToken(Context ctx) {
        if (ctx == null) return "";
        return prefs(ctx).getString("luban_token", "").trim();
    }

    public static String getLubanWorkspace(Context ctx) {
        if (ctx == null) return "";
        return prefs(ctx).getString("luban_workspace", "").trim();
    }

    public static void saveLubanPairing(Context ctx, String url, String token, String workspace) {
        if (ctx == null) return;
        SharedPreferences.Editor ed = prefs(ctx).edit();
        if (url != null && !url.trim().isEmpty()) ed.putString("luban_url", url.trim());
        if (token != null) ed.putString("luban_token", token.trim());
        if (workspace != null) ed.putString("luban_workspace", workspace.trim());
        ed.apply();
    }

    public static String getLubanCandidates(Context ctx) {
        if (ctx == null) return "";
        return prefs(ctx).getString("luban_candidates", "").trim();
    }

    static String describeLubanUrlLabel(String rawUrl, boolean hasDiscoveryHints) {
        String clean = rawUrl != null ? rawUrl.trim() : "";
        if (clean.isEmpty()) {
            return hasDiscoveryHints ? "桌面端（自动协商动态端口）" : "尚未配对桌面端";
        }
        try {
            java.net.URI u = java.net.URI.create(clean);
            if (u.getHost() != null && !u.getHost().isEmpty()) {
                return u.getHost() + (u.getPort() > 0 ? (":" + u.getPort()) : "");
            }
        } catch (Throwable ignored) {}
        return clean;
    }

    static String formatCompanionServiceBanner(int activePort) {
        return activePort > 0
                ? ("📡 手机伴侣服务（当前端口 " + activePort + " · 自动分配）")
                : "📡 手机伴侣服务（启动中）";
    }

    public static void saveLubanCandidates(Context ctx, String csvUrls) {
        prefs(ctx).edit().putString("luban_candidates", csvUrls != null ? csvUrls.trim() : "").apply();
    }

    public static synchronized String getOrCreateLubanPairCode(Context ctx) {
        if (ctx == null) return "000000";
        String cur = prefs(ctx).getString("luban_pair_code", "").trim();
        if (cur.matches("^[1-9]\\d{5}$")) {
            return cur;
        }
        return regenerateLubanPairCode(ctx);
    }

    public static synchronized String regenerateLubanPairCode(Context ctx) {
        if (ctx == null) return "000000";
        String code = String.valueOf(100000 + PAIR_RNG.nextInt(900000));
        prefs(ctx).edit().putString("luban_pair_code", code).apply();
        return code;
    }

    public static String applyConfigPatch(Context ctx, JSONObject patch) {
        if (patch == null) return "未提供配置补丁";
        if (patch.has("profile")) {
            applyProfile(ctx, patch.optString("profile", PROFILE_SILENT));
        }
        SharedPreferences.Editor ed = prefs(ctx).edit();
        if (patch.has("tts_mode")) ed.putString("tts_mode", patch.optString("tts_mode", TTS_OFF).toUpperCase());
        if (patch.has("haptic_enabled")) ed.putBoolean("haptic_enabled", patch.optBoolean("haptic_enabled", true));
        if (patch.has("target_halo_enabled")) ed.putBoolean("target_halo_enabled", patch.optBoolean("target_halo_enabled", true));
        if (patch.has("hud_default_level")) ed.putString("hud_default_level", patch.optString("hud_default_level", "L0").toUpperCase());
        if (patch.has("hud_alpha")) ed.putFloat("hud_alpha", (float) patch.optDouble("hud_alpha", 0.92));
        if (patch.has("thinking_policy")) ed.putString("thinking_policy", patch.optString("thinking_policy", "AUTO").toUpperCase());
        if (patch.has("luban_route_mode")) {
            ed.putString("luban_route_mode", normalizeLubanRouteMode(patch.optString("luban_route_mode", "auto")));
        }
        if (patch.has("luban_preferred_tier") || patch.has("luban_tier")) {
            String rawTier = patch.has("luban_preferred_tier")
                    ? patch.optString("luban_preferred_tier", "auto")
                    : patch.optString("luban_tier", "auto");
            String cleanTier = normalizeLubanPreferredTier(rawTier);
            ed.putString("luban_preferred_tier", cleanTier);
            ed.putString("luban_tier", cleanTier);
        }
        if (patch.has("luban_context_mode")) {
            ed.putString("luban_context_mode", normalizeLubanContextMode(patch.optString("luban_context_mode", "life")));
        }
        if (patch.has("api_protocol")) ed.putString("api_protocol", patch.optString("api_protocol", "AUTO").toUpperCase());
        if (patch.has("privacy_blacklist")) ed.putString("privacy_blacklist", patch.optString("privacy_blacklist"));
        if (patch.has("luban_url")) ed.putString("luban_url", patch.optString("luban_url"));
        if (patch.has("luban_workspace")) ed.putString("luban_workspace", patch.optString("luban_workspace"));

        JSONObject partsObj = patch.optJSONObject("parts");
        if (partsObj != null) {
            Iterator<String> it = partsObj.keys();
            while (it.hasNext()) {
                String k = it.next();
                ed.putBoolean("part_" + k, partsObj.optBoolean(k, true));
            }
        }
        ed.apply();
        return exportSanitizedJson(ctx).toString();
    }

    /**
     * 导出脱敏配置（严禁导出 api_key 与 luban_token 等凭证）
     */
    public static JSONObject exportSanitizedJson(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        JSONObject out = new JSONObject();
        try {
            out.put("schema", "shellmind-config-v2");
            out.put("active_profile", getProfile(ctx));
            out.put("tts_mode", getTtsMode(ctx));
            out.put("haptic_enabled", isHapticEnabled(ctx));
            out.put("target_halo_enabled", isTargetHaloEnabled(ctx));
            out.put("hud_default_level", getHudDefaultLevel(ctx));
            out.put("hud_alpha", Math.round(getHudAlpha(ctx) * 100.0) / 100.0);
            out.put("thinking_policy", getThinkingPolicy(ctx));
            out.put("luban_route_mode", getLubanRouteMode(ctx));
            out.put("luban_preferred_tier", getLubanPreferredTier(ctx));
            out.put("luban_tier", getLubanPreferredTier(ctx));
            out.put("luban_context_mode", getLubanContextMode(ctx));
            out.put("api_protocol", getApiProtocol(ctx));
            out.put("base_url", sp.getString("base_url", "https://generativelanguage.googleapis.com/v1beta"));
            out.put("privacy_blacklist", getPrivacyBlacklist(ctx));
            out.put("luban_url", getLubanUrl(ctx));
            out.put("luban_workspace", getLubanWorkspace(ctx));
            out.put("theme", ThemeManager.load(ctx).toJson());

            JSONObject parts = new JSONObject();
            for (String[] p : PARTS) {
                parts.put(p[0], isPartEnabled(ctx, p[0]));
            }
            out.put("parts", parts);
            out.put("redacted_secrets", new JSONArray().put("api_key").put("luban_token"));
        } catch (Exception ignored) {}
        return out;
    }

    public static void importSanitizedJson(Context ctx, JSONObject json) {
        if (json == null) return;
        applyConfigPatch(ctx, json);
        if (json.has("base_url")) {
            prefs(ctx).edit().putString("base_url", json.optString("base_url")).apply();
        }
        if (json.has("theme")) {
            ThemeManager.applyPatchAndSave(ctx, json.optJSONObject("theme"));
        }
    }
}
