package io.github.shellmind;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.util.DisplayMetrics;

import java.lang.reflect.Method;

/**
 * 鲁班多相并行小窗与无抢焦物理触控运行器 (ParallelWindowRunner v2.3)：
 * 1. 支持在 Android Freeform (windowingMode=5) 并行小窗中拉起第三方应用或特定 Component，避免主台面对话被打断；
 * 2. 结合 PrivilegeSeedManager.findPhysicalTouchDeviceId() 构建 /dev/input/event<id> 物理触控事件序列，
 *    当拥有 uid=2000/root 通道时可在不篡改 IME 焦点的前提下完成背景小窗点击。
 */
public class ParallelWindowRunner {

    private static final int WINDOWING_MODE_FREEFORM = 5;

    public static String launchFreeform(Context ctx, String pkgOrComponent, String boundsPreset) {
        if (ctx == null || pkgOrComponent == null || pkgOrComponent.trim().isEmpty()) {
            return "未指定要拉起的应用包名或组件名。";
        }
        String target = pkgOrComponent.trim();
        Rect bounds = computePresetBounds(ctx, boundsPreset);

        Intent intent;
        if (target.contains("/")) {
            ComponentName cn = ComponentName.unflattenFromString(target);
            if (cn == null) {
                return "无效组件名：" + target;
            }
            intent = new Intent(Intent.ACTION_VIEW);
            intent.setComponent(cn);
        } else {
            intent = ctx.getPackageManager().getLaunchIntentForPackage(target);
            if (intent == null) {
                return "未在本机找到可启动应用：" + target;
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);

        // 1. 若特权通道可用，优先用 am start --windowingMode 5 强制 Freeform 小窗（部分 OEM 会忽略普通进程的 launchWindowingMode）
        PrivilegeExecutor.Mode mode = PrivilegeExecutor.detectBestMode();
        if (mode == PrivilegeExecutor.Mode.SHIZUKU || mode == PrivilegeExecutor.Mode.ROOT) {
            String compArg = intent.getComponent() != null
                    ? ("-n " + intent.getComponent().flattenToShortString())
                    : ("-p " + target + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER");
            String cmd = "am start --windowingMode " + WINDOWING_MODE_FREEFORM + " " + compArg;
            String out = PrivilegeExecutor.execute(mode, cmd);
            if (out != null && !out.contains("Error") && !out.contains("Exception")) {
                return "✅ 已通过特权并行小窗拉起 `" + target + "` (" + boundsPreset + ")：\n" + out.trim();
            }
        }

        // 2. 本进程 ActivityOptions + setLaunchWindowingMode(5) + setLaunchBounds
        try {
            ActivityOptions opts = ActivityOptions.makeBasic();
            try {
                Method setMode = ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class);
                setMode.invoke(opts, WINDOWING_MODE_FREEFORM);
            } catch (Throwable ignored) {}
            opts.setLaunchBounds(bounds);
            ctx.startActivity(intent, opts.toBundle());
            return "✅ 已拉起并行小窗 `" + target + "` (区域 `" + bounds.toShortString() + "`)";
        } catch (Throwable e) {
            try {
                ctx.startActivity(intent);
                return "✅ 已拉起 `" + target + "`（系统回落为标准窗口）";
            } catch (Throwable ex) {
                return "⚠ 拉起失败 (" + target + "): " + ex.getMessage();
            }
        }
    }

    public static Rect computePresetBounds(Context ctx, String preset) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int w = dm.widthPixels > 0 ? dm.widthPixels : 1080;
        int h = dm.heightPixels > 0 ? dm.heightPixels : 2400;
        String p = preset == null ? "center" : preset.trim().toLowerCase();
        if ("top".equals(p)) {
            return new Rect(Math.round(w * 0.06f), Math.round(h * 0.08f),
                    Math.round(w * 0.94f), Math.round(h * 0.52f));
        }
        if ("right".equals(p)) {
            return new Rect(Math.round(w * 0.30f), Math.round(h * 0.14f),
                    Math.round(w * 0.96f), Math.round(h * 0.72f));
        }
        if ("full".equals(p)) {
            return new Rect(0, 0, w, h);
        }
        return new Rect(Math.round(w * 0.08f), Math.round(h * 0.18f),
                Math.round(w * 0.92f), Math.round(h * 0.76f));
    }

    /**
     * 基于 PrivilegeSeedManager.findPhysicalTouchDeviceId() 生成物理电容屏注入脚本（不抢输入法焦点）
     */
    public static String buildPhysicalTapCommand(int x, int y) {
        int devId = PrivilegeSeedManager.findPhysicalTouchDeviceId();
        if (devId < 0) {
            return "input tap " + x + " " + y;
        }
        String dev = "/dev/input/event" + devId;
        return "sendevent " + dev + " 3 57 1 && "
                + "sendevent " + dev + " 3 53 " + x + " && "
                + "sendevent " + dev + " 3 54 " + y + " && "
                + "sendevent " + dev + " 1 330 1 && "
                + "sendevent " + dev + " 0 0 0 && "
                + "sendevent " + dev + " 3 57 -1 && "
                + "sendevent " + dev + " 1 330 0 && "
                + "sendevent " + dev + " 0 0 0";
    }
}
