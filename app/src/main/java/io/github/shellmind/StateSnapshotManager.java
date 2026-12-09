package io.github.shellmind;

import android.content.Context;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.provider.Settings;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 5ms 状态快照栈与一键 [↩ 撤回] 回滚器：
 * 每次执行系统设置、设备开关、音量、亮度或手电筒动作前自动压栈，
 * 用户点击悬浮胶囊 [↩ 撤回] 或说出“撤回”时 0.1 秒原地回滚到修改前状态。
 */
public class StateSnapshotManager {

    public interface RollbackAction {
        void rollback(Context ctx) throws Exception;
    }

    public static class SnapshotEntry {
        public final String label;
        public final long createdAt;
        public final RollbackAction action;

        public SnapshotEntry(String label, RollbackAction action) {
            this.label = label;
            this.createdAt = System.currentTimeMillis();
            this.action = action;
        }
    }

    private static final int MAX_STACK = 20;
    private static final Deque<SnapshotEntry> STACK = new ArrayDeque<>();
    private static volatile boolean torchActive = false;

    public static synchronized void push(String label, RollbackAction action) {
        if (action == null) return;
        while (STACK.size() >= MAX_STACK) {
            STACK.pollLast();
        }
        STACK.push(new SnapshotEntry(label, action));
    }

    public static synchronized boolean canUndo() {
        return !STACK.isEmpty();
    }

    public static synchronized String peekLabel() {
        SnapshotEntry top = STACK.peek();
        return top != null ? top.label : "";
    }

    public static synchronized String undoLast(Context ctx) {
        SnapshotEntry top = STACK.poll();
        if (top == null) {
            return "当前没有可撤回的近期操作。";
        }
        try {
            top.action.rollback(ctx);
            FeedbackController.pulseSuccess(ctx);
            return "↩ 已撤回：" + top.label;
        } catch (Throwable t) {
            return "⚠ 撤回失败 (" + top.label + "): " + t.getMessage();
        }
    }

    public static void snapshotGlobalSetting(Context ctx, String key, String humanName) {
        final String prev = Settings.Global.getString(ctx.getContentResolver(), key);
        push(humanName + " 恢复为 " + (prev != null ? prev : "默认值"), c -> {
            PrivilegeSeedManager.putGlobal(c, key, prev != null ? prev : "0");
        });
    }

    public static void snapshotSystemSetting(Context ctx, String key, String humanName) {
        final String prev = Settings.System.getString(ctx.getContentResolver(), key);
        push(humanName + " 恢复为 " + (prev != null ? prev : "默认值"), c -> {
            PrivilegeSeedManager.putSystem(c, key, prev != null ? prev : "0");
        });
    }

    public static void snapshotBrightness(Context ctx) {
        try {
            final int prevVal = Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
            final int prevMode = Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            push("屏幕亮度恢复为 " + Math.round(prevVal * 100f / 255f) + "%", c -> {
                PrivilegeSeedManager.putSystem(c, Settings.System.SCREEN_BRIGHTNESS_MODE, String.valueOf(prevMode));
                PrivilegeSeedManager.putSystem(c, Settings.System.SCREEN_BRIGHTNESS, String.valueOf(prevVal));
            });
        } catch (Throwable ignored) {}
    }

    public static void snapshotStreamVolume(Context ctx, int streamType, String streamLabel) {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            final int prev = am.getStreamVolume(streamType);
            push(streamLabel + "恢复为 " + prev, c -> {
                AudioManager a = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
                if (a != null) a.setStreamVolume(streamType, prev, 0);
            });
        } catch (Throwable ignored) {}
    }

    public static void setTorchWithSnapshot(Context ctx, boolean turnOn) throws Exception {
        CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) throw new IllegalStateException("未找到相机闪光灯服务");
        String[] ids = cm.getCameraIdList();
        if (ids.length == 0) throw new IllegalStateException("无可用闪光灯单元");
        String chosen = null;
        for (String id : ids) {
            try {
                Boolean hasFlash = cm.getCameraCharacteristics(id)
                        .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (Boolean.TRUE.equals(hasFlash)) {
                    chosen = id;
                    break;
                }
            } catch (Throwable ignored) {}
        }
        if (chosen == null) chosen = ids[0];
        final String camId = chosen;
        final boolean prev = torchActive;
        cm.setTorchMode(camId, turnOn);
        torchActive = turnOn;
        push("手电筒恢复为" + (prev ? "开启" : "关闭"), c -> {
            CameraManager m = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
            if (m != null) {
                m.setTorchMode(camId, prev);
                torchActive = prev;
            }
        });
    }
}
