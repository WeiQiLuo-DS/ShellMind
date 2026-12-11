package io.github.shellmind;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;

/**
 * 本应用自身运行态遥测与自诊断中心 (SelfDiagnostics)：
 * 记录语音引擎绑定/错误码/降级轨迹、悬浮球状态与火种权限家底，供资产卡与 AI inspect_self_diagnostics 工具直接读取，
 * 彻底杜绝大模型“不知道应用自身已获永久火种授权、盲目甩锅给已卸载的 Shizuku”的问题。
 */
public class SelfDiagnostics {

    private static final int MAX_EVENTS = 45;
    private static final Deque<String> EVENTS = new ArrayDeque<>();

    public static synchronized void log(String subsystem, String message) {
        String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date());
        String line = "[" + ts + "][" + subsystem + "] " + message;
        while (EVENTS.size() >= MAX_EVENTS) {
            EVENTS.pollFirst();
        }
        EVENTS.addLast(line);
    }

    public static synchronized JSONArray getRecentEventsJson() {
        JSONArray arr = new JSONArray();
        for (String s : EVENTS) arr.put(s);
        return arr;
    }

    public static JSONObject buildSelfBlueprintJson(Context ctx) {
        JSONObject self = new JSONObject();
        try {
            self.put("appId", ctx.getPackageName());
            String dynamicVer = BuildConfig.VERSION_NAME;
            try {
                dynamicVer = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
            } catch (Throwable ignored) {}
            self.put("version", dynamicVer);
            self.put("modelProfile", ModelProfileManager.buildPublicSummaryJson(ctx));
            self.put("architectureNote",
                    "原版 moe.shizuku.privileged.api 已主动卸载以规避游戏反作弊与银行黑名单检测；"
                            + "本应用通过 ADB 一次性植入免电脑长期授权 (SEED✓)，脱离电脑与重启后依然永久有效，严禁再引导用户去安装或授权原版 Shizuku。");

            JSONObject perms = new JSONObject();
            perms.put("WRITE_SECURE_SETTINGS", PrivilegeSeedManager.hasWriteSecureSettings(ctx));
            perms.put("WRITE_SETTINGS", PrivilegeSeedManager.hasWriteSettings(ctx));
            perms.put("DUMP", PrivilegeSeedManager.hasDump(ctx));
            perms.put("PACKAGE_USAGE_STATS", PrivilegeSeedManager.hasUsageStats(ctx));
            perms.put("SYSTEM_ALERT_WINDOW", PrivilegeSeedManager.canDrawOverlays(ctx));
            perms.put("RECORD_AUDIO", ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED);
            perms.put("POST_NOTIFICATIONS", Build.VERSION.SDK_INT < 33
                    || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED);
            perms.put("BIND_NOTIFICATION_LISTENER", PrivilegeSeedManager.isNotificationListenerEnabled(ctx));
            perms.put("ROLE_ASSISTANT_ACTIVE", PrivilegeSeedManager.isAssistantRoleHeld(ctx));
            perms.put("STEALTH_SHIZUKU_HUB_ALIVE", ShizukuCompatHub.isHubAlive());
            perms.put("ORIGINAL_SHIZUKU_INSTALLED", PrivilegeExecutor.isShizukuInstalled(ctx));
            self.put("graftedPermissions", perms);

            JSONObject runtime = new JSONObject();
            runtime.put("privilegeChannel", PrivilegeSeedManager.describeBestPrivilegeSummary(ctx));
            runtime.put("hudFloatingActive", OverlayHudManager.isShowingAny());
            runtime.put("voiceEngineSelected", ConfigManager.prefs(ctx).getString("voice_engine_mode", "AUTO"));
            runtime.put("voiceEngineResolved", UniversalVoiceEngine.detectBestEngineSummary(ctx));
            runtime.put("voiceListeningNow", UniversalVoiceEngine.isListening());
            runtime.put("defaultIme", Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD));
            runtime.put("ttsMode", ConfigManager.getTtsMode(ctx));
            runtime.put("headsetConnected", FeedbackController.isHeadsetConnected(ctx));
            self.put("runtimeState", runtime);

            JSONArray modules = new JSONArray()
                    .put("OverlayHudManager: 38dp贴边半隐微悬浮球(L0) + 底部灵动直听收音舱(L1, 含FOREGROUND_SERVICE_MICROPHONE后台录音保权与[⌨键盘]切换)")
                    .put("UniversalVoiceEngine: 4级跨输入法直听瀑布流 (系统外部RecognitionService -> 麦克风VAD一步直听 -> 可选输入法直连 -> 输入法语音面板兜底)")
                    .put("PrivilegeSeedManager + PrivilegeExecutor: 进程内ContentResolver直写Settings(Global/Secure/System) + 35ms零驻留临时无障碍读屏 + DUMP直读")
                    .put("FastNluEngine + StateSnapshotManager: <1ms AC多模自动机本地秒执行 + 5ms状态快照栈一键撤回")
                    .put("ShizukuCompatHub + StealthShizukuServer: 免原版Shizuku给Key Mapper/AppOps等白名单应用按需投递IShizukuService Binder")
                    .put("DualMemoryVault + ExoRemoteClient: 临时跑腿待办 + SQLite FTS4全文记忆库 + 桌面端dsh-exoskeleton动态端口双向远控");
            self.put("internalSubsystems", modules);
        } catch (Throwable ignored) {}
        return self;
    }

    public static JSONObject runFullSelfInspection(Context ctx) {
        JSONObject out = new JSONObject();
        try {
            out.put("selfBlueprint", buildSelfBlueprintJson(ctx));
            out.put("doctor6Seams", ShellMindDoctor.runAll(ctx).toJson());
            out.put("recentInternalTelemetry", getRecentEventsJson());
        } catch (Throwable ignored) {}
        return out;
    }
}
