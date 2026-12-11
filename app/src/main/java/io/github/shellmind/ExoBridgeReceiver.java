package io.github.shellmind;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 静默无界面伴侣唤醒接收器 (ExoBridgeReceiver)：
 * - 严格受 android.permission.DUMP 保护（仅限 system(1000) / shell(2000) / ADB 调用，第三方 App 无法触发）；
 * - 纯后台拉起动态端口伴侣网关与远控长轮询，不唤醒任何 Activity、不亮屏、不震动、不发声；
 * - extra "cmd" 仅允许空值、"ensure_companion" 或 "probe_state"，严禁任何任意命令执行。
 */
public class ExoBridgeReceiver extends BroadcastReceiver {

    public static final String ACTION_EXO_BRIDGE = "io.github.shellmind.ACTION_EXO_BRIDGE";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (!ConfigManager.isPartEnabled(app, "exo-remote")) {
            SelfDiagnostics.log("EXO_BRIDGE", "Ignored bridge broadcast: exo-remote disabled");
            return;
        }

        String rawCmd = intent != null ? intent.getStringExtra("cmd") : null;
        String cmd = rawCmd != null ? rawCmd.trim() : "";

        if (cmd.isEmpty() || "ensure_companion".equalsIgnoreCase(cmd)) {
            MobileCompanionServer.ensureStarted(app);
            ExoRemoteClient.startOrEnsureMobileWorkerLoop(app);
            SelfDiagnostics.log("EXO_BRIDGE", "Silent companion wakeup ensured");
            return;
        }

        if ("probe_state".equalsIgnoreCase(cmd)) {
            MobileCompanionServer.ensureStarted(app);
            ExoRemoteClient.startOrEnsureMobileWorkerLoop(app);
            final PendingResult pending = goAsync();
            Thread t = new Thread(() -> {
                try {
                    ExoRemoteClient.ProbeStatus ps = ExoRemoteClient.probeAndFetchState(app, false);
                    SelfDiagnostics.log("EXO_BRIDGE",
                            "probe_state reachable=" + ps.reachable
                                    + " authorized=" + ps.authorized
                                    + " http=" + ps.httpCode);
                } catch (Throwable err) {
                    SelfDiagnostics.log("EXO_BRIDGE", "probe_state error: " + err.getMessage());
                } finally {
                    if (pending != null) {
                        try { pending.finish(); } catch (Throwable ignored) {}
                    }
                }
            }, "sm_exo_bridge_probe");
            t.setDaemon(true);
            t.start();
            return;
        }

        SelfDiagnostics.log("EXO_BRIDGE", "Rejected unsupported bridge cmd");
    }
}
