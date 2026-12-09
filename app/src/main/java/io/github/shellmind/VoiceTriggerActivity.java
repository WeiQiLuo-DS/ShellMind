package io.github.shellmind;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

/**
 * 0ms 透明无感唤醒跳板 Activity：
 * 承接系统数字助理 (ACTION_ASSIST)、长按快捷方式、通知栏磁贴与本地诊断广播，
 * 瞬间拉起无抢焦悬浮窗或执行快反射/体检并立即 finish()，绝不打断前台应用生命周期。
 */
public class VoiceTriggerActivity extends Activity {

    private static final String TAG = "ShellMindDiag";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        handleTriggerIntent(getIntent());
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleTriggerIntent(intent);
        finish();
        overridePendingTransition(0, 0);
    }

    private void handleTriggerIntent(Intent intent) {
        String action = intent != null ? intent.getAction() : "";
        if ("io.github.shellmind.ACTION_CLEAN_SHIELD".equals(action)) {
            boolean forceFull = intent.getBooleanExtra("force_full", false);
            String msg = PrivilegeSeedManager.enterCleanShieldMode(this, forceFull);
            OverlayHudManager.updateStatus(this, "🛡 素机净空", msg);
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            return;
        }

        if ("io.github.shellmind.ACTION_TOGGLE_HUD".equals(action)) {
            String mode = intent.getStringExtra("level");
            if ("L0".equalsIgnoreCase(mode)) {
                OverlayHudManager.showCapsule(this);
            } else if ("L1".equalsIgnoreCase(mode)) {
                OverlayHudManager.showInspector(this, false);
            } else if ("L1_KB".equalsIgnoreCase(mode)) {
                OverlayHudManager.showInspectorKeyboardTest(this);
            } else {
                OverlayHudManager.toggleHud(this);
            }
            return;
        }

        if ("io.github.shellmind.ACTION_DIAG_COMMAND".equals(action)) {
            String op = intent.getStringExtra("op");
            if ("doctor".equalsIgnoreCase(op)) {
                new Thread(() -> {
                    ShellMindDoctor.DoctorReport rep = ShellMindDoctor.runAll(getApplicationContext());
                    Log.i(TAG, "DOCTOR_JSON=" + rep.toJson().toString());
                    OverlayHudManager.updateStatus(getApplicationContext(),
                            "🩺 体检 " + rep.passCount + "/6", rep.summaryLine);
                }).start();
            } else if ("fast_cmd".equalsIgnoreCase(op)) {
                String cmd = intent.getStringExtra("text");
                if (cmd != null && !cmd.isEmpty()) {
                    CommandCoordinator.dispatchAsync(getApplicationContext(), cmd, false);
                }
            } else if ("undo".equalsIgnoreCase(op)) {
                String res = StateSnapshotManager.undoLast(getApplicationContext());
                Log.i(TAG, "UNDO_RES=" + res);
                OverlayHudManager.updateStatus(getApplicationContext(), "↩ 已撤回", res);
            } else if ("pair_luban".equalsIgnoreCase(op)) {
                String url = intent.getStringExtra("url");
                String token = intent.getStringExtra("token");
                String ws = intent.getStringExtra("ws");
                ConfigManager.saveLubanPairing(getApplicationContext(), url, token, ws);
            } else if ("pulse_a11y".equalsIgnoreCase(op)) {
                new Thread(() -> {
                    org.json.JSONObject out = new org.json.JSONObject();
                    try {
                        long t0 = System.currentTimeMillis();
                        ShellMindAccessibilityService.SemanticDump dump =
                                PrivilegeSeedManager.withAccessibilityPulse(getApplicationContext(), 1200,
                                        svc -> svc.dumpSemanticTree(40));
                        long dt = System.currentTimeMillis() - t0;
                        String after = android.provider.Settings.Secure.getString(
                                getContentResolver(), android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                        boolean zeroAfter = (after == null || !after.contains(PrivilegeSeedManager.A11Y_COMPONENT));
                        out.put("ok", true);
                        out.put("elapsedMs", dt);
                        out.put("package", dump.packageName);
                        out.put("nodeCount", dump.nodes.length());
                        out.put("zeroResidencyAfter", zeroAfter);
                    } catch (Throwable e) {
                        try {
                            out.put("ok", false);
                            out.put("error", e.getMessage());
                        } catch (Exception ignored) {}
                    }
                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(
                            new java.io.File(getFilesDir(), "last-pulse-test.json"))) {
                        fos.write(out.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    } catch (Throwable ignored) {}
                }).start();
            } else if ("layout_check".equalsIgnoreCase(op)) {
                new Thread(() -> {
                    org.json.JSONObject out = UiLayoutInspector.inspectCurrentActivityJson(null);
                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(
                            new java.io.File(getFilesDir(), "last-layout-check.json"))) {
                        fos.write(out.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    } catch (Throwable ignored) {}
                }).start();
            } else if ("probe_model".equalsIgnoreCase(op)) {
                new Thread(() -> {
                    org.json.JSONObject rep = ModelProfileManager.probeCapabilities(getApplicationContext(), "primary");
                    Log.i(TAG, "PROBE_MODEL=" + rep.toString());
                }).start();
            }
            return;
        }

        // 默认：语音唤醒入口（处于顶层 Activity 瞬间将 FGS 提权为 MICROPHONE，100% 解锁 Android 15 后台悬浮窗收音！）
        FeedbackController.pulseListen(this);
        HudForegroundService.ensureStarted(getApplicationContext(), true);
        new Thread(() -> DeviceAssetCard.ensureLoaded(getApplicationContext())).start();
        OverlayHudManager.showInspector(this, true);
    }
}
