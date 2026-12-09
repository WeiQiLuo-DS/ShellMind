package io.github.shellmind;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;

/**
 * 鲁班移动工作台 (ShellMind v2.0) 全局模块化配置中心：
 * 1. 12 个零耦合独立零件开关（随时可关停任一零件而不影响其他链路）
 * 2. 3 套一键预设档位（默认：静默无感档 —— L0 微胶囊 + 禁 TTS 播报 + 分段微震）
 * 3. 7 维用户自定义配置 + AI update_config 热补丁 + 脱敏 JSON 导入导出（强制剥离 api_key 与 luban_token）
 */
public class ConfigManager {

    public static final String PREFS_NAME = "shellmind_cfg";

    public static final String[][] PARTS = {
            {"overlay-hud", "无抢焦三态悬浮窗", "L0贴边胶囊 / L1透视小窗 / 目标光环与点击涟漪"},
            {"wakeup-router", "多入口跨品牌唤醒", "快捷磁贴 / 桌面长按 / 系统数字助理 ROLE_ASSISTANT"},
            {"ime-voice", "输入法原生语音直通", "复用本机系统语音/默认输入法零臃肿语音输入"},
            {"fast-nlu-assets", "1ms 快反射与资产卡", "AC多模自动机 + 正则槽位提取 + 本机资产卡写回"},
            {"self-adb-shield", "过户火种与素机护盾", "永久 Settings 过户权限 + 脉冲无障碍 + 游戏净空护盾"},
            {"stock-assistant-scaffold", "原厂助手指令脚手架", "自动识别并动态调用本机原厂系统助手执行原子指令"},
            {"x-ray-portal", "应用直达传送门", "扫描深链 Scheme 与快捷入口，跳过开屏直达目标页"},
            {"parallel-runner", "批量步进与零闪烁粘贴", "单轮打包多步 UI 动作 + 剪贴板快照无闪烁秒贴"},
            {"notif-responder", "通知感知与锁屏快回", "自动提取取件码入账 + RemoteInput 免解锁后台秒回"},
            {"dual-memory", "双账本与增量做梦库", "一本多相瞬态跑腿账本 + USER.md 与 SQLite FTS5 长期记忆"},
            {"luban-remote", "桌面端鲁班双向远控", "直连桌面 dsh-luban (:8952) 拍板决策卡与远控命令"},
            {"dropin-skills", "自定义技能与热配置", "支持对话热修改配置、主题及脱敏 JSON 导入导出"}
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
        return prefs(ctx).getString("luban_url", "http://127.0.0.1:8952/api/workbench-v2").trim();
    }

    public static String getLubanToken(Context ctx) {
        return prefs(ctx).getString("luban_token", "").trim();
    }

    public static String getLubanWorkspace(Context ctx) {
        return prefs(ctx).getString("luban_workspace", "").trim();
    }

    public static void saveLubanPairing(Context ctx, String url, String token, String workspace) {
        SharedPreferences.Editor ed = prefs(ctx).edit();
        if (url != null && !url.trim().isEmpty()) ed.putString("luban_url", url.trim());
        if (token != null) ed.putString("luban_token", token.trim());
        if (workspace != null) ed.putString("luban_workspace", workspace.trim());
        ed.apply();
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
