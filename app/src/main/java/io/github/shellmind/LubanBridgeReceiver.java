package io.github.shellmind;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 静默无界面伴侣唤醒接收器 (LubanBridgeReceiver)：
 * - 严格受 android.permission.DUMP 保护（仅限 system(1000) / shell(2000) / ADB 调用，第三方 App 无法触发）；
 * - 纯后台拉起 :8953 伴侣网关与远控长轮询，不唤醒任何 Activity、不亮屏、不震动、不发声；
 * - extra "cmd" 仅允许空值、"ensure_companion" 或 "probe_state"，严禁任何任意命令执行。
 */
public class LubanBridgeReceiver extends BroadcastReceiver {

    public static final String ACTION_LUBAN_BRIDGE = "io.github.shellmind.ACTION_LUBAN_BRIDGE";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (!ConfigManager.isPartEnabled(app, "luban-remote")) {
            SelfDiagnostics.log("LUBAN_BRIDGE", "Ignored bridge broadcast: luban-remote disabled");
            return;
        }

        String rawCmd = intent != null ? intent.getStringExtra("cmd") : null;
        String cmd = rawCmd != null ? rawCmd.trim() : "";

        if (cmd.isEmpty() || "ensure_companion".equalsIgnoreCase(cmd)) {
            MobileCompanionServer.ensureStarted(app);
            LubanRemoteClient.startOrEnsureMobileWorkerLoop(app);
            SelfDiagnostics.log("LUBAN_BRIDGE", "Silent companion wakeup ensured");
            return;
        }

        if ("probe_state".equalsIgnoreCase(cmd)) {
            MobileCompanionServer.ensureStarted(app);
            LubanRemoteClient.startOrEnsureMobileWorkerLoop(app);
            final PendingResult pending = goAsync();
            Thread t = new Thread(() -> {
                try {
                    LubanRemoteClient.ProbeStatus ps = LubanRemoteClient.probeAndFetchState(app, false);
                    SelfDiagnostics.log("LUBAN_BRIDGE",
                            "probe_state reachable=" + ps.reachable
                                    + " authorized=" + ps.authorized
                                    + " http=" + ps.httpCode);
                } catch (Throwable err) {
                    SelfDiagnostics.log("LUBAN_BRIDGE", "probe_state error: " + err.getMessage());
                } finally {
                    if (pending != null) {
                        try { pending.finish(); } catch (Throwable ignored) {}
                    }
                }
            }, "sm_luban_bridge_probe");
            t.setDaemon(true);
            t.start();
            return;
        }

        SelfDiagnostics.log("LUBAN_BRIDGE", "Rejected unsupported bridge cmd");
    }
}
