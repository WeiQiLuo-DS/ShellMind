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
            OverlayHudManager.updateStatus(this, "🛡 防检测隐私模式", msg);
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            return;
        }

        if ("io.github.shellmind.ACTION_TOGGLE_HUD".equals(action)) {
            String mode = intent.getStringExtra("level");
            if ("L0".equalsIgnoreCase(mode)) {
                OverlayHudManager.showCapsule(this);
            } else if ("L1".equalsIgnoreCase(mode)) {
                OverlayHudManager.showInspector(this, false);
            } else {
                OverlayHudManager.toggleHud(this);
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
