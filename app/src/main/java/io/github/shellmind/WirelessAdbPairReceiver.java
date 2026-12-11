package io.github.shellmind;

import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 通知栏无线调试配对码广播接收器 (WirelessAdbPairReceiver)：
 * 1. 接收用户在通知栏 RemoteInput 中输入的「6 位配对码」（或「配对码 端口」）；
 * 2. 若 mDNS (_adb-tls-pairing._tcp.) 尚未就绪，最多等待 3 秒自动解析本机配对端口；
 * 3. 调用 WirelessAdbPairer.pairWithCode() 完成纯 Java TLS 1.3 + SPAKE2 + PeerInfo 配对；
 * 4. 配对成功后立即唤醒无线调试连接端口与 Shizuku 兼容中枢，并展示绿色完成通知；失败则原地重弹输入框供重试。
 */
public class WirelessAdbPairReceiver extends BroadcastReceiver {

    public static final String ACTION_SUBMIT_CODE = "io.github.shellmind.ACTION_WIRELESS_PAIR_SUBMIT";
    public static final String ACTION_CANCEL = "io.github.shellmind.ACTION_WIRELESS_PAIR_CANCEL";
    public static final String KEY_PAIRING_CODE = "sm_pairing_code";

    private static final ExecutorService PAIR_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sm-adb-pair");
        t.setDaemon(true);
        return t;
    });

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        final Context appCtx = context.getApplicationContext();
        final String action = intent.getAction();

        if (ACTION_CANCEL.equals(action)) {
            WirelessAdbPairer.stopPairingDiscovery();
            WirelessAdbPairer.cancelPairingNotification(appCtx);
            return;
        }
        if (!ACTION_SUBMIT_CODE.equals(action)) {
            return;
        }

        Bundle remoteResults = RemoteInput.getResultsFromIntent(intent);
        CharSequence rawInput = remoteResults != null ? remoteResults.getCharSequence(KEY_PAIRING_CODE) : null;
        String trimmed = rawInput != null ? rawInput.toString().trim() : "";
        if (trimmed.isEmpty()) {
            WirelessAdbPairer.postPairingInputNotification(
                    appCtx, "⚠ 配对码不能为空，请输入屏幕上显示的 6 位数字配对码。");
            return;
        }

        String[] tokens = trimmed.split("[:\\s]+");
        final String code = tokens[0].trim();
        int parsedManualPort = -1;
        if (tokens.length >= 2 && !tokens[1].trim().isEmpty()) {
            try {
                parsedManualPort = Integer.parseInt(tokens[1].trim());
                if (parsedManualPort <= 0 || parsedManualPort > 65535) {
                    WirelessAdbPairer.postPairingInputNotification(
                            appCtx, "⚠ 端口号超出范围 (1-65535)，请重新输入「6位配对码」或「6位配对码 端口」。");
                    return;
                }
            } catch (NumberFormatException nfe) {
                WirelessAdbPairer.postPairingInputNotification(
                        appCtx, "⚠ 端口号格式无效，请重新输入「6位配对码」或「6位配对码 端口」。");
                return;
            }
        }
        final int manualPort = parsedManualPort;

        final PendingResult pendingResult = goAsync();
        WirelessAdbPairer.postPairingStatusNotification(
                appCtx, "正在连接无线调试配对服务…",
                "⏳ 正在通过 TLS 1.3 + SPAKE2 与本机 adbd 核验配对码…", true);

        PAIR_EXECUTOR.execute(() -> {
            try {
                String targetHost;
                int targetPort;
                if (manualPort > 0) {
                    WirelessAdbPairer.DiscoveredEndpoint cached = WirelessAdbPairer.getDiscoveredEndpoint();
                    targetHost = (cached != null && cached.host != null)
                            ? cached.host.getHostAddress()
                            : "127.0.0.1";
                    targetPort = manualPort;
                } else {
                    WirelessAdbPairer.DiscoveredEndpoint ep = WirelessAdbPairer.awaitDiscoveredEndpoint(3000L);
                    if (ep == null || ep.port <= 0) {
                        WirelessAdbPairer.postPairingInputNotification(appCtx,
                                "⚠ 3 秒内未探测到系统配对端口，请确认「使用配对码配对设备」弹窗仍开着，或输入「配对码 端口」重试。");
                        return;
                    }
                    targetHost = ep.host != null ? ep.host.getHostAddress() : "127.0.0.1";
                    targetPort = ep.port;
                }

                WirelessAdbPairer.PairResult pairRes =
                        WirelessAdbPairer.pairWithCode(appCtx, targetHost, targetPort, code);
                if (!pairRes.success) {
                    WirelessAdbPairer.postPairingInputNotification(appCtx,
                            "❌ " + pairRes.detail + "（请核对最新弹窗上的 6 位数字后重新输入）");
                    return;
                }

                WirelessAdbPairer.stopPairingDiscovery();
                WirelessAdbPairer.postPairingStatusNotification(
                        appCtx,
                        "✅ 无线调试配对成功！",
                        "🟢 正在唤醒后台高级服务与 Shizuku 兼容中枢…",
                        true);

                int connectPort = PrivilegeSeedManager.autoReviveAndDiscoverWirelessAdbPort(appCtx, 4200);
                SelfAdbReviver.ReviveResult reviveRes = SelfAdbReviver.autoEnsureShizukuHub(appCtx, false);

                if (reviveRes != null && reviveRes.hubAlive) {
                    WirelessAdbPairer.postPairingStatusNotification(
                            appCtx,
                            "✅ 无线调试配对与后台唤醒全部成功",
                            "🟢 本机密钥已授信且内置高权限服务 (uid=2000) 已在线"
                                    + (connectPort > 0 ? "（连接端口 " + connectPort + "）" : "")
                                    + "，可直接返回 ShellMind 使用！",
                            false);
                } else {
                    String extra = reviveRes != null ? reviveRes.detail : "请返回应用点击「唤醒无线调试」重试。";
                    WirelessAdbPairer.postPairingStatusNotification(
                            appCtx,
                            "✅ 无线调试配对成功",
                            "🟢 已完成本机无线调试配对授信"
                                    + (connectPort > 0 ? "（探测端口 " + connectPort + "）" : "")
                                    + "。" + extra,
                            false);
                }
            } catch (Throwable t) {
                SelfDiagnostics.log("ADB_PAIR", "Receiver error: " + t.getMessage());
                WirelessAdbPairer.postPairingInputNotification(
                        appCtx, "❌ 配对过程异常：" + t.getMessage() + "，请重新输入配对码重试。");
            } finally {
                if (pendingResult != null) {
                    pendingResult.finish();
                }
            }
        });
    }
}
