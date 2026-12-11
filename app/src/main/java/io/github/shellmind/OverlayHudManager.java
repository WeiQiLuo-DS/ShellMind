package io.github.shellmind;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 无抢焦三态灵动悬浮交互中枢 (ShellMind 随身外骨骼 v3.2.0)：
 * 1. L0 极简微悬浮球 (38dp × 38dp)：平时静置 2.5s 自动半隐贴边 (52% 透明度)，单击瞬间唤起底部灵动收音舱直接听你说话，双击 0.1s 撤回上步；
 * 2. L1 底部灵动语音收音舱：底部居中悬浮、9 柱实时动态声波、0 弹键盘流式出字并自动执行，同时完整保留 [⌨ 键盘] 文字输入切换；
 * 3. 目标高亮光环与扩散涟漪：仅在跨应用真实点击控件时绘制 750ms，绝不挂假光标。
 */
public class OverlayHudManager {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static WindowManager wm;
    private static FloatingBallView l0Ball;
    private static WindowManager.LayoutParams l0Params;
    private static Runnable l0AutoTuckRunnable;

    private static LinearLayout l1Root;
    private static VoiceWaveView waveView;
    private static TextView tvL1Title;
    private static TextView tvL1Transcript;
    private static LinearLayout boxKeyboardRow;
    private static EditText etL1Input;
    private static TextView btnToggleKeyboard;
    private static TextView btnContinuousToggle;
    private static LinearLayout boxExoQuestion;
    private static Button btnL1Listen;
    private static Button btnL1Undo;
    private static WindowManager.LayoutParams l1Params;

    private static TargetHaloView haloView;
    private static Runnable hideHaloRunnable;
    private static Runnable imeSilenceSubmitRunnable;

    private static volatile boolean showingL0 = false;
    private static volatile boolean showingL1 = false;
    private static volatile boolean keyboardModeActive = false;
    private static volatile boolean imeAutoVoiceArmed = false;
    private static volatile int consecutiveSilentErrors = 0;
    private static volatile boolean manualVoiceStop = false;
    private static int savedRestingY = -1;
    private static volatile String currentStatusBadge = "⚡ AI 助手待命";
    private static volatile String currentDetailText = "请直接说话，或点右上 [⌨ 键盘] 文字输入";

    public static boolean isShowingAny() {
        return showingL0 || showingL1;
    }

    public static boolean isShowingL1() {
        return showingL1;
    }

    public static void resumeContinuousVoiceIfPodActive(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        MAIN.post(() -> {
            if (!showingL1 || keyboardModeActive || !ConfigManager.isContinuousVoiceMode(app) || manualVoiceStop) {
                return;
            }
            if (!UniversalVoiceEngine.isListening() && !CommandCoordinator.isAgentLoopRunning()) {
                beginVoiceCaptureInPod(app);
            }
        });
    }

    public static void showCapsule(Context ctx) {
        if (ctx == null || !ConfigManager.isPartEnabled(ctx, "overlay-hud")) return;
        final Context app = ctx.getApplicationContext();
        MAIN.post(() -> {
            if (!PrivilegeSeedManager.canDrawOverlays(app)) return;
            UniversalVoiceEngine.stopListening(app);
            HudForegroundService.demoteMicQuietly(app);
            HudForegroundService.ensureStarted(app, false);
            hideL1Internal();
            ensureL0BallMounted(app);
            refreshViews(app);
        });
    }

    /**
     * 唤起底部灵动语音收音舱：
     * startListeningImmediately = true 时弹出瞬间立即启动麦克风直听，零键盘遮挡、无需手动点输入法麦克风！
     */
    public static void showInspector(Context ctx, boolean startListeningImmediately) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        MAIN.post(() -> {
            if (!PrivilegeSeedManager.canDrawOverlays(app)) return;
            HudForegroundService.ensureStarted(app, startListeningImmediately);
            hideL0Internal();
            ensureL1PodMounted(app);
            refreshViews(app);
            if (startListeningImmediately) {
                switchKeyboardMode(app, false);
                beginVoiceCaptureInPod(app);
            }
        });
    }

    public static void showInspectorKeyboardTest(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        showInspector(app, false);
        MAIN.postDelayed(() -> switchKeyboardMode(app, true), 140);
    }

    public static void toggleHud(Context ctx) {
        if (showingL0 || showingL1) {
            dismissAll(ctx);
        } else {
            showCapsule(ctx);
        }
    }

    public static void dismissAll(Context ctx) {
        MAIN.post(() -> {
            if (ctx != null) UniversalVoiceEngine.stopListening(ctx.getApplicationContext());
            hideL0Internal();
            hideL1Internal();
            removeHaloInternal();
            if (ctx != null) {
                HudForegroundService.stopQuietly(ctx.getApplicationContext());
            }
        });
    }

    public static void updateStatus(Context ctx, String badge, String detail) {
        if (badge != null && !badge.isEmpty()) currentStatusBadge = badge;
        if (detail != null && !detail.isEmpty()) {
            currentDetailText = detail.replaceAll("(?m)^#{1,4}\\s*", "").replace("**", "").replace("`", "").trim();
        }
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        MAIN.post(() -> refreshViews(app));
    }

    private static void beginVoiceCaptureInPod(Context app) {
        if (!showingL1) return;
        imeAutoVoiceArmed = false;
        manualVoiceStop = false;
        if (waveView != null) waveView.setActive(true);
        updateStatus(app, "🎙 正在准备收音…", "请直接开口说话…");

        UniversalVoiceEngine.startDirectListening(app, new UniversalVoiceEngine.VoiceCallback() {
            @Override
            public void onListeningStarted(String engineBadge) {
                if (keyboardModeActive) switchKeyboardMode(app, false);
                if (waveView != null) waveView.setActive(true);
                if (btnL1Listen != null) btnL1Listen.setText("⏹ 说完了");
                updateStatus(app, "🎙 正在聆听 (" + engineBadge + ")", "请直接说话，停顿即自动执行…");
            }

            @Override
            public void onVolumeLevel(int level0To100) {
                if (waveView != null) waveView.pushAmplitude(level0To100);
            }

            @Override
            public void onPartialTranscript(String partialText) {
                if (tvL1Transcript != null) {
                    tvL1Transcript.setText("“" + partialText + "…”");
                    tvL1Transcript.setTextColor(Color.parseColor("#38BDF8"));
                }
            }

            @Override
            public void onFinalTranscript(String finalText, String engineBadge) {
                consecutiveSilentErrors = 0;
                if (waveView != null) waveView.setActive(false);
                if (btnL1Listen != null) btnL1Listen.setText("🎙 继续说");
                if (tvL1Transcript != null) {
                    tvL1Transcript.setText("“" + finalText + "”");
                    tvL1Transcript.setTextColor(Color.WHITE);
                }
                updateStatus(app, "⚡ 已识别 · 正在执行", "“" + finalText + "”");
                CommandCoordinator.dispatchAsync(app, finalText, true);
            }

            @Override
            public void onRawAudioReadyForOnePass(byte[] wavBytes, String engineBadge) {
                consecutiveSilentErrors = 0;
                if (waveView != null) waveView.setActive(false);
                if (btnL1Listen != null) btnL1Listen.setText("🎙 继续说");
                if (tvL1Transcript != null) {
                    tvL1Transcript.setText("🎙 语音直通一步执行中…");
                    tvL1Transcript.setTextColor(Color.parseColor("#38BDF8"));
                }
                updateStatus(app, "⚡ " + engineBadge, "正在一步听取语音并调度工具…");
                CommandCoordinator.dispatchMultimodalAsync(
                        app,
                        "请结合本机资产卡听取这段语音指令，回复首行先用「🎙 听取：<你听到的原话>」简短回显，然后直接调用所需工具执行并给出结果。",
                        null,
                        wavBytes,
                        true);
            }

            @Override
            public void onSwitchToImeAutoVoice() {
                // 搜狗/百度/微信输入法且无外部语音服务的机器：自动展开输入栏并毫秒点击软键盘语音键
                imeAutoVoiceArmed = true;
                switchKeyboardMode(app, true);
                updateStatus(app, "🎙 输入法语音直听中", "正在调用当前输入法语音模型，说完停顿 1 秒自动执行…");
            }

            @Override
            public void onVoiceError(String errorMsg) {
                if (waveView != null) waveView.setActive(false);
                if (btnL1Listen != null) btnL1Listen.setText("🎙 重说");
                boolean isSilence = errorMsg != null && (errorMsg.contains("未检测到") || errorMsg.contains("未听清"));
                if (isSilence && showingL1 && !keyboardModeActive && !manualVoiceStop
                        && ConfigManager.isContinuousVoiceMode(app)) {
                    consecutiveSilentErrors++;
                    if (consecutiveSilentErrors < 2) {
                        updateStatus(app, "🎙 连续对话待命…", "未听到说话，即将继续下一轮聆听（再静默1次自动停止）");
                        MAIN.postDelayed(() -> {
                            if (showingL1 && !keyboardModeActive && !manualVoiceStop
                                    && ConfigManager.isContinuousVoiceMode(app)
                                    && !UniversalVoiceEngine.isListening()
                                    && !CommandCoordinator.isAgentLoopRunning()) {
                                beginVoiceCaptureInPod(app);
                            }
                        }, 350L);
                        return;
                    }
                    consecutiveSilentErrors = 0;
                    updateStatus(app, "🔇 连续语音已静默收起", "连续 2 次未检测到说话，点击声波可随时重启");
                    return;
                }
                consecutiveSilentErrors = 0;
                updateStatus(app, "🎙 待命", errorMsg);
            }
        });
    }

    // ==================== L0: 38dp × 38dp 极简贴边半隐微悬浮球 ====================

    private static void ensureL0BallMounted(Context app) {
        ensureWindowManager(app);
        if (showingL0 && l0Ball != null) return;

        ThemeManager theme = ThemeManager.load(app);
        DisplayMetrics dm = app.getResources().getDisplayMetrics();
        boolean edgeRight = ConfigManager.prefs(app).getBoolean("hud_edge_right", true);
        float yRatio = ConfigManager.prefs(app).getFloat("hud_y_ratio", 0.42f);
        int ballSize = dp(app, 38);

        int accent = ThemeManager.parseColorSafe(theme.accent, Color.parseColor("#F59E0B"));
        l0Ball = new FloatingBallView(app, accent);

        l0Params = new WindowManager.LayoutParams(
                ballSize,
                ballSize,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT
        );
        l0Params.gravity = Gravity.TOP | Gravity.START;
        l0Params.x = edgeRight ? (dm.widthPixels - ballSize - dp(app, 3)) : dp(app, 3);
        l0Params.y = Math.max(dp(app, 72), Math.round(dm.heightPixels * yRatio));

        l0Ball.setOnTouchListener(new View.OnTouchListener() {
            float downRawX, downRawY;
            int startX, startY;
            boolean moved;
            long lastTapUpTime = 0;
            Runnable singleTapAction;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        untuckL0Ball(app, ballSize);
                        downRawX = ev.getRawX();
                        downRawY = ev.getRawY();
                        startX = l0Params.x;
                        startY = l0Params.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getRawX() - downRawX;
                        float dy = ev.getRawY() - downRawY;
                        if (Math.abs(dx) > dp(app, 6) || Math.abs(dy) > dp(app, 6)) {
                            moved = true;
                            l0Params.x = Math.round(startX + dx);
                            l0Params.y = Math.max(dp(app, 48),
                                    Math.min(dm.heightPixels - dp(app, 72), Math.round(startY + dy)));
                            try { wm.updateViewLayout(l0Ball, l0Params); } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            long now = System.currentTimeMillis();
                            if (now - lastTapUpTime < 280) {
                                // 双击悬浮球：0.1s 极速撤回上一步操作！
                                if (singleTapAction != null) MAIN.removeCallbacks(singleTapAction);
                                lastTapUpTime = 0;
                                String msg = StateSnapshotManager.undoLast(app);
                                updateStatus(app, "↩ 已撤回", msg);
                                scheduleL0AutoTuck(app, ballSize);
                            } else {
                                lastTapUpTime = now;
                                singleTapAction = () -> {
                                    FeedbackController.pulseListen(app);
                                    // 通过 0ms 透明跳板 VoiceTriggerActivity 瞬间赋予 Android 15 顶层麦克风收音权并弹出底部灵动舱！
                                    try {
                                        Intent trig = new Intent(app, VoiceTriggerActivity.class);
                                        trig.setAction("io.github.shellmind.ACTION_VOICE_TRIGGER");
                                        trig.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                                        app.startActivity(trig);
                                    } catch (Throwable t) {
                                        showInspector(app, true);
                                    }
                                };
                                MAIN.postDelayed(singleTapAction, 230);
                            }
                        } else {
                            boolean snapRight = (l0Params.x + ballSize / 2) >= (dm.widthPixels / 2);
                            l0Params.x = snapRight ? (dm.widthPixels - ballSize - dp(app, 3)) : dp(app, 3);
                            try { wm.updateViewLayout(l0Ball, l0Params); } catch (Throwable ignored) {}
                            ConfigManager.prefs(app).edit()
                                    .putBoolean("hud_edge_right", snapRight)
                                    .putFloat("hud_y_ratio", l0Params.y / (float) dm.heightPixels)
                                    .apply();
                            scheduleL0AutoTuck(app, ballSize);
                        }
                        return true;
                }
                return false;
            }
        });

        try {
            wm.addView(l0Ball, l0Params);
            showingL0 = true;
            scheduleL0AutoTuck(app, ballSize);
        } catch (Throwable ignored) {}
    }

    private static void untuckL0Ball(Context app, int ballSize) {
        if (l0AutoTuckRunnable != null) MAIN.removeCallbacks(l0AutoTuckRunnable);
        if (!showingL0 || l0Ball == null || l0Params == null || wm == null) return;
        DisplayMetrics dm = app.getResources().getDisplayMetrics();
        boolean edgeRight = ConfigManager.prefs(app).getBoolean("hud_edge_right", true);
        l0Ball.setAlpha(0.92f);
        l0Params.x = edgeRight ? (dm.widthPixels - ballSize - dp(app, 3)) : dp(app, 3);
        try { wm.updateViewLayout(l0Ball, l0Params); } catch (Throwable ignored) {}
    }

    private static void scheduleL0AutoTuck(Context app, int ballSize) {
        if (l0AutoTuckRunnable != null) MAIN.removeCallbacks(l0AutoTuckRunnable);
        l0AutoTuckRunnable = () -> {
            if (!showingL0 || l0Ball == null || l0Params == null || wm == null) return;
            DisplayMetrics dm = app.getResources().getDisplayMetrics();
            boolean edgeRight = ConfigManager.prefs(app).getBoolean("hud_edge_right", true);
            int tuck = dp(app, 13);
            l0Ball.setAlpha(0.55f);
            l0Params.x = edgeRight ? (dm.widthPixels - ballSize + tuck) : -tuck;
            try { wm.updateViewLayout(l0Ball, l0Params); } catch (Throwable ignored) {}
        };
        MAIN.postDelayed(l0AutoTuckRunnable, 2600);
    }

    private static void hideL0Internal() {
        if (l0AutoTuckRunnable != null) {
            MAIN.removeCallbacks(l0AutoTuckRunnable);
            l0AutoTuckRunnable = null;
        }
        if (l0Ball != null && wm != null && showingL0) {
            try { wm.removeView(l0Ball); } catch (Throwable ignored) {}
        }
        showingL0 = false;
        l0Ball = null;
    }

    // ==================== L1: 底部灵动语音收音舱 ====================

    private static void ensureL1PodMounted(Context app) {
        ensureWindowManager(app);
        if (showingL1 && l1Root != null) return;

        ThemeManager theme = ThemeManager.load(app);
        DisplayMetrics dm = app.getResources().getDisplayMetrics();
        int podWidth = Math.min(dp(app, 348), dm.widthPixels - dp(app, 20));
        int accentInt = ThemeManager.parseColorSafe(theme.accent, Color.parseColor("#F59E0B"));

        l1Root = new LinearLayout(app);
        l1Root.setOrientation(LinearLayout.VERTICAL);
        int padH = dp(app, 14);
        int padV = dp(app, 12);
        l1Root.setPadding(padH, padV, padH, padV);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#F20E121B"));
        bg.setStroke(dp(app, 1), accentInt);
        bg.setCornerRadius(dp(app, 22));
        l1Root.setBackground(bg);

        // 顶部灵动头栏：[9柱动态声波] + 状态标题 + [⌨ 键盘] + [↗台面] + [━] + [✕]
        LinearLayout header = new LinearLayout(app);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        waveView = new VoiceWaveView(app, accentInt);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(dp(app, 42), dp(app, 22));
        wlp.setMarginEnd(dp(app, 8));
        waveView.setLayoutParams(wlp);
        waveView.setOnClickListener(v -> {
            if (UniversalVoiceEngine.isListening()) {
                UniversalVoiceEngine.finishAndCommitNow(app);
            } else {
                switchKeyboardMode(app, false);
                beginVoiceCaptureInPod(app);
            }
        });
        header.addView(waveView);

        tvL1Title = new TextView(app);
        tvL1Title.setText(currentStatusBadge);
        tvL1Title.setTextColor(accentInt);
        tvL1Title.setTextSize(12.5f);
        tvL1Title.setTypeface(null, Typeface.BOLD);
        tvL1Title.setSingleLine(true);
        tvL1Title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(tvL1Title);

        btnToggleKeyboard = new TextView(app);
        btnToggleKeyboard.setText("⌨ 键盘");
        btnToggleKeyboard.setTextColor(Color.parseColor("#CBD5E1"));
        btnToggleKeyboard.setTextSize(11.5f);
        btnToggleKeyboard.setTypeface(null, Typeface.BOLD);
        btnToggleKeyboard.setPadding(dp(app, 9), dp(app, 5), dp(app, 9), dp(app, 5));
        GradientDrawable kbChip = new GradientDrawable();
        kbChip.setColor(Color.parseColor("#1E2536"));
        kbChip.setCornerRadius(dp(app, 10));
        btnToggleKeyboard.setBackground(kbChip);
        LinearLayout.LayoutParams kblp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        kblp.setMarginEnd(dp(app, 8));
        btnToggleKeyboard.setLayoutParams(kblp);
        btnToggleKeyboard.setOnClickListener(v -> {
            if (keyboardModeActive) {
                switchKeyboardMode(app, false);
                beginVoiceCaptureInPod(app);
            } else {
                UniversalVoiceEngine.stopListening(app);
                if (waveView != null) waveView.setActive(false);
                switchKeyboardMode(app, true);
            }
        });
        header.addView(btnToggleKeyboard);

        TextView btnToWorkbench = new TextView(app);
        btnToWorkbench.setText("↗ 台面");
        btnToWorkbench.setTextColor(Color.parseColor("#38BDF8"));
        btnToWorkbench.setTextSize(11.5f);
        btnToWorkbench.setTypeface(null, Typeface.BOLD);
        btnToWorkbench.setPadding(dp(app, 9), dp(app, 5), dp(app, 9), dp(app, 5));
        GradientDrawable wbChip = new GradientDrawable();
        wbChip.setColor(Color.parseColor("#162336"));
        wbChip.setCornerRadius(dp(app, 10));
        btnToWorkbench.setBackground(wbChip);
        LinearLayout.LayoutParams wblp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wblp.setMarginEnd(dp(app, 10));
        btnToWorkbench.setLayoutParams(wblp);
        btnToWorkbench.setOnClickListener(v -> {
            UniversalVoiceEngine.stopListening(app);
            switchKeyboardMode(app, false);
            Intent i = new Intent(app, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(i);
            showCapsule(app);
        });
        header.addView(btnToWorkbench);

        // 防误触合并设计：大号独立 [↘ 收起] 胶囊（单击=安全缩回悬浮球，长按0.6s=彻底关闭悬浮球，彻底告别收起/关闭挤在一起误触！）
        TextView btnCollapseOrClose = new TextView(app);
        btnCollapseOrClose.setText("↘ 收起");
        btnCollapseOrClose.setTextColor(Color.parseColor("#F1F5F9"));
        btnCollapseOrClose.setTextSize(11.5f);
        btnCollapseOrClose.setTypeface(null, Typeface.BOLD);
        btnCollapseOrClose.setPadding(dp(app, 11), dp(app, 5), dp(app, 11), dp(app, 5));
        GradientDrawable colChip = new GradientDrawable();
        colChip.setColor(Color.parseColor("#262C3F"));
        colChip.setStroke(1, Color.parseColor("#475569"));
        colChip.setCornerRadius(dp(app, 10));
        btnCollapseOrClose.setBackground(colChip);
        btnCollapseOrClose.setOnClickListener(v -> showCapsule(app));
        btnCollapseOrClose.setOnLongClickListener(v -> {
            FeedbackController.pulseWarn(app);
            android.widget.Toast.makeText(app, "已彻底关闭悬浮球（可在主界面顶部重新开启）", android.widget.Toast.LENGTH_SHORT).show();
            dismissAll(app);
            return true;
        });
        header.addView(btnCollapseOrClose);
        l1Root.addView(header);

        // 中部流式语音字幕 / 执行结果大字展示区
        tvL1Transcript = new TextView(app);
        tvL1Transcript.setText(currentDetailText);
        tvL1Transcript.setTextColor(Color.parseColor("#F1F5F9"));
        tvL1Transcript.setTextSize(14f);
        tvL1Transcript.setMaxLines(4);
        tvL1Transcript.setPadding(dp(app, 2), dp(app, 10), dp(app, 2), dp(app, 10));
        tvL1Transcript.setOnClickListener(v -> {
            if (!keyboardModeActive && !UniversalVoiceEngine.isListening()) {
                beginVoiceCaptureInPod(app);
            }
        });
        l1Root.addView(tvL1Transcript);

        // 桌面端外骨骼 question.opened 决策卡槽位
        boxExoQuestion = new LinearLayout(app);
        boxExoQuestion.setOrientation(LinearLayout.VERTICAL);
        boxExoQuestion.setPadding(dp(app, 8), dp(app, 6), dp(app, 8), dp(app, 6));
        GradientDrawable qBg = new GradientDrawable();
        qBg.setColor(Color.parseColor("#181D2B"));
        qBg.setStroke(1, Color.parseColor("#F59E0B"));
        qBg.setCornerRadius(dp(app, 12));
        boxExoQuestion.setBackground(qBg);
        boxExoQuestion.setVisibility(View.GONE);
        l1Root.addView(boxExoQuestion);

        // 连续语音对话开关条
        btnContinuousToggle = new TextView(app);
        refreshContinuousChipStyle(app);
        btnContinuousToggle.setTextSize(11.5f);
        btnContinuousToggle.setTypeface(null, Typeface.BOLD);
        btnContinuousToggle.setPadding(dp(app, 10), dp(app, 5), dp(app, 10), dp(app, 5));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, 0, dp(app, 7));
        btnContinuousToggle.setLayoutParams(clp);
        btnContinuousToggle.setOnClickListener(v -> {
            boolean next = !ConfigManager.isContinuousVoiceMode(app);
            ConfigManager.setContinuousVoiceMode(app, next);
            consecutiveSilentErrors = 0;
            manualVoiceStop = !next;
            if (!next) {
                CommandCoordinator.cancelPendingContinuousVoiceTurn();
            }
            refreshContinuousChipStyle(app);
            updateStatus(app, next ? "🗣 已开启连续语音对话" : "🔇 已关闭连续语音对话",
                    next ? "播报回复后将自动等待 350ms 进入下一轮聆听" : "已切回单轮按键说话模式");
        });
        l1Root.addView(btnContinuousToggle);

        // 可选保留的文字输入栏（默认在纯语音直听态隐藏，点 [⌨键盘] 丝滑展开）
        boxKeyboardRow = new LinearLayout(app);
        boxKeyboardRow.setOrientation(LinearLayout.HORIZONTAL);
        boxKeyboardRow.setGravity(Gravity.CENTER_VERTICAL);
        boxKeyboardRow.setPadding(0, 0, 0, dp(app, 8));
        boxKeyboardRow.setVisibility(View.GONE);

        etL1Input = new EditText(app);
        etL1Input.setHint("输入文字指令（或用输入法语音）…");
        etL1Input.setTextColor(Color.parseColor("#F8FAFC"));
        etL1Input.setHintTextColor(Color.parseColor("#64748B"));
        etL1Input.setTextSize(13f);
        etL1Input.setSingleLine(true);
        etL1Input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        etL1Input.setPrivateImeOptions("com.sohu.inputmethod.sogou.voice,com.baidu.input.voice,voice_input");
        GradientDrawable inBg = new GradientDrawable();
        inBg.setColor(Color.parseColor("#171B26"));
        inBg.setStroke(1, Color.parseColor("#2E3446"));
        inBg.setCornerRadius(dp(app, 12));
        etL1Input.setBackground(inBg);
        etL1Input.setPadding(dp(app, 11), dp(app, 7), dp(app, 11), dp(app, 7));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        elp.setMarginEnd(dp(app, 6));
        etL1Input.setLayoutParams(elp);

        etL1Input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                if (imeAutoVoiceArmed && s != null && s.length() > 0) {
                    if (imeSilenceSubmitRunnable != null) MAIN.removeCallbacks(imeSilenceSubmitRunnable);
                    imeSilenceSubmitRunnable = () -> {
                        if (imeAutoVoiceArmed) {
                            imeAutoVoiceArmed = false;
                            submitFromKeyboardInput(app);
                        }
                    };
                    MAIN.postDelayed(imeSilenceSubmitRunnable, 1150);
                }
            }
        });

        etL1Input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                submitFromKeyboardInput(app);
                return true;
            }
            return false;
        });

        Button btnSendText = makePillBtn(app, "发送", theme.accent, "#FFFFFF");
        btnSendText.setLayoutParams(new LinearLayout.LayoutParams(dp(app, 62), dp(app, 36)));
        btnSendText.setOnClickListener(v -> submitFromKeyboardInput(app));

        boxKeyboardRow.addView(etL1Input);
        boxKeyboardRow.addView(btnSendText);
        l1Root.addView(boxKeyboardRow);

        // 底部灵动快捷操作条：[🎙 直听/说完了] [↩ 撤回] [⏹ 急停] [🛡 净空]
        LinearLayout actionRow = new LinearLayout(app);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);

        btnL1Listen = makePillBtn(app, "🎙 说话", theme.accent, "#FFFFFF");
        btnL1Undo = makePillBtn(app, "↩ 撤回", "#1E2434", "#FBBF24");
        Button btnStop = makePillBtn(app, "⏹ 急停", "#2B1820", "#F87171");
        Button btnShield = makePillBtn(app, "🛡 隐身", "#162A22", "#4ADE80");

        Button[] rowBtns = {btnL1Listen, btnL1Undo, btnStop, btnShield};
        for (int i = 0; i < rowBtns.length; i++) {
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(app, 33), i == 0 ? 1.25f : 1f);
            if (i < rowBtns.length - 1) blp.setMarginEnd(dp(app, 5));
            rowBtns[i].setLayoutParams(blp);
            actionRow.addView(rowBtns[i]);
        }

        btnL1Listen.setOnClickListener(v -> {
            if (UniversalVoiceEngine.isListening()) {
                UniversalVoiceEngine.finishAndCommitNow(app);
            } else {
                switchKeyboardMode(app, false);
                try {
                    Intent trig = new Intent(app, VoiceTriggerActivity.class);
                    trig.setAction("io.github.shellmind.ACTION_VOICE_TRIGGER");
                    trig.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                    app.startActivity(trig);
                } catch (Throwable t) {
                    beginVoiceCaptureInPod(app);
                }
            }
        });

        btnL1Undo.setOnClickListener(v -> {
            String res = StateSnapshotManager.undoLast(app);
            updateStatus(app, "↩ 已撤回", res);
        });

        btnStop.setOnClickListener(v -> {
            manualVoiceStop = true;
            consecutiveSilentErrors = 0;
            CommandCoordinator.cancelPendingContinuousVoiceTurn();
            UniversalVoiceEngine.stopListening(app);
            if (waveView != null) waveView.setActive(false);
            switchKeyboardMode(app, false);
            CommandCoordinator.requestEmergencyStop(app, "用户点击语音小窗 [⏹ 急停]");
        });

        btnShield.setOnClickListener(v -> {
            UniversalVoiceEngine.stopListening(app);
            switchKeyboardMode(app, false);
            if (PrivilegeSeedManager.isDeveloperOptionsHidden(app)) {
                String msg = PrivilegeSeedManager.exitCleanShieldMode(app, true);
                updateStatus(app, "🔓 退出防检测隐身模式", msg);
            } else {
                String msg = PrivilegeSeedManager.enterCleanShieldMode(app, false);
                ShizukuCompatHub.stopHubQuietly();
                updateStatus(app, "🛡 防检测隐身模式", msg);
            }
        });

        l1Root.addView(actionRow);

        l1Params = new WindowManager.LayoutParams(
                podWidth,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT
        );
        l1Params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        l1Params.y = dp(app, 24);

        header.setOnTouchListener(new View.OnTouchListener() {
            float downRawY;
            int startBottomY;
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    downRawY = event.getRawY();
                    startBottomY = l1Params.y;
                    return true;
                } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    int delta = Math.round(downRawY - event.getRawY());
                    l1Params.y = Math.max(dp(app, 10), Math.min(dm.heightPixels - dp(app, 240), startBottomY + delta));
                    try { wm.updateViewLayout(l1Root, l1Params); } catch (Throwable ignored) {}
                    return true;
                } else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    // 支持向下轻扫手势直接收起回悬浮球！
                    if (event.getRawY() - downRawY > dp(app, 52)) {
                        showCapsule(app);
                    }
                    return true;
                }
                return false;
            }
        });

        if (android.os.Build.VERSION.SDK_INT >= 30) {
            l1Root.setOnApplyWindowInsetsListener((v, insets) -> {
                int imeBottom = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom;
                if (keyboardModeActive && showingL1 && l1Params != null && wm != null && imeBottom > dp(app, 80)) {
                    DisplayMetrics dm2 = app.getResources().getDisplayMetrics();
                    int[] loc = new int[2];
                    v.getLocationOnScreen(loc);
                    int podBottom = loc[1] + v.getHeight();
                    int imeTop = dm2.heightPixels - imeBottom;
                    if (podBottom > imeTop - dp(app, 6)) {
                        l1Params.y += (podBottom - imeTop) + dp(app, 10);
                        try { wm.updateViewLayout(l1Root, l1Params); } catch (Throwable ignored) {}
                    }
                }
                return insets;
            });
        }

        try {
            wm.addView(l1Root, l1Params);
            showingL1 = true;
            keyboardModeActive = false;
        } catch (Throwable ignored) {}
    }

    private static void switchKeyboardMode(Context app, boolean enableKeyboard) {
        keyboardModeActive = enableKeyboard;
        if (!showingL1 || l1Root == null || l1Params == null || wm == null) return;
        try {
            if (enableKeyboard) {
                if (savedRestingY < 0) savedRestingY = l1Params.y;
                if (boxKeyboardRow != null) boxKeyboardRow.setVisibility(View.VISIBLE);
                if (btnToggleKeyboard != null) btnToggleKeyboard.setText("🎙语音");
                l1Params.flags &= ~(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
                l1Params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
                l1Params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE;
                // 摘除 FLAG_LAYOUT_IN_SCREEN 后系统已锚定在软键盘工作区底部，仅留 12dp 呼吸间距即可紧贴键盘正上方
                l1Params.y = dp(app, 12);
                wm.updateViewLayout(l1Root, l1Params);
                Runnable showImeTry = () -> {
                    if (etL1Input != null && keyboardModeActive) {
                        etL1Input.setFocusableInTouchMode(true);
                        etL1Input.requestFocus();
                        InputMethodManager imm = (InputMethodManager) app.getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) imm.showSoftInput(etL1Input, 0);
                    }
                };
                etL1Input.postDelayed(showImeTry, 120);
                etL1Input.postDelayed(showImeTry, 320);
            } else {
                if (imeSilenceSubmitRunnable != null) MAIN.removeCallbacks(imeSilenceSubmitRunnable);
                InputMethodManager imm = (InputMethodManager) app.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null && etL1Input != null) {
                    imm.hideSoftInputFromWindow(etL1Input.getWindowToken(), 0);
                }
                if (boxKeyboardRow != null) boxKeyboardRow.setVisibility(View.GONE);
                if (btnToggleKeyboard != null) btnToggleKeyboard.setText("⌨键盘");
                l1Params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
                l1Params.flags |= (WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
                if (savedRestingY > 0) {
                    l1Params.y = savedRestingY;
                } else {
                    l1Params.y = dp(app, 24);
                }
                savedRestingY = -1;
                wm.updateViewLayout(l1Root, l1Params);
            }
        } catch (Throwable ignored) {}
    }

    private static void submitFromKeyboardInput(Context app) {
        if (etL1Input == null) return;
        String cmdText = etL1Input.getText().toString().trim();
        etL1Input.setText("");
        switchKeyboardMode(app, false);
        if (cmdText.isEmpty()) return;
        CommandCoordinator.dispatchAsync(app, cmdText, false);
    }

    private static void hideL1Internal() {
        manualVoiceStop = true;
        consecutiveSilentErrors = 0;
        CommandCoordinator.cancelPendingContinuousVoiceTurn();
        if (waveView != null) {
            waveView.setActive(false);
        }
        if (l1Root != null && wm != null && showingL1) {
            try { wm.removeView(l1Root); } catch (Throwable ignored) {}
        }
        showingL1 = false;
        keyboardModeActive = false;
        l1Root = null;
        waveView = null;
        tvL1Title = null;
        tvL1Transcript = null;
        boxKeyboardRow = null;
        etL1Input = null;
        btnToggleKeyboard = null;
        btnContinuousToggle = null;
        boxExoQuestion = null;
        btnL1Listen = null;
        btnL1Undo = null;
    }

    private static void refreshContinuousChipStyle(Context app) {
        if (btnContinuousToggle == null || app == null) return;
        boolean on = ConfigManager.isContinuousVoiceMode(app);
        btnContinuousToggle.setText(on ? "🗣 连续语音对话：已开启（点击关闭）" : "🗣 连续语音对话：已关闭（点击开启）");
        btnContinuousToggle.setTextColor(Color.parseColor(on ? "#4ADE80" : "#94A3B8"));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(on ? "#132A20" : "#151926"));
        gd.setStroke(1, Color.parseColor(on ? "#22C55E" : "#2E3446"));
        gd.setCornerRadius(dp(app, 10));
        btnContinuousToggle.setBackground(gd);
    }

    public static void renderExoQuestion(Context ctx, JSONObject questionObj) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        MAIN.post(() -> {
            if (!showingL1 && questionObj != null && PrivilegeSeedManager.canDrawOverlays(app)) {
                HudForegroundService.ensureStarted(app, false);
                hideL0Internal();
                ensureL1PodMounted(app);
                refreshViews(app);
            }
            if (boxExoQuestion == null) return;
            boxExoQuestion.removeAllViews();
            if (questionObj == null) {
                boxExoQuestion.setVisibility(View.GONE);
                return;
            }
            String qid = questionObj.optString("questionId", questionObj.optString("id", ""));
            String prompt = questionObj.optString("question", questionObj.optString("title", "桌面外骨骼请求拍板"));
            JSONArray opts = questionObj.optJSONArray("options");
            if (qid.isEmpty() || opts == null || opts.length() == 0) {
                boxExoQuestion.setVisibility(View.GONE);
                return;
            }

            ThemeManager theme = ThemeManager.load(app);
            boxExoQuestion.setVisibility(View.VISIBLE);

            TextView tvQ = new TextView(app);
            tvQ.setText("🖥 桌面外骨骼待拍板：" + prompt);
            tvQ.setTextColor(Color.parseColor("#FBBF24"));
            tvQ.setTextSize(12f);
            tvQ.setTypeface(null, Typeface.BOLD);
            tvQ.setPadding(0, 0, 0, dp(app, 5));
            boxExoQuestion.addView(tvQ);

            for (int i = 0; i < opts.length(); i++) {
                final int oneBased = i + 1;
                Object rawOpt = opts.opt(i);
                String optLabel = (rawOpt instanceof JSONObject)
                        ? ((JSONObject) rawOpt).optString("label", ((JSONObject) rawOpt).optString("title", "选项 " + oneBased))
                        : String.valueOf(rawOpt);

                Button b = makePillBtn(app, oneBased + ". " + optLabel, "#1E293B", theme.accent);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(app, 33));
                lp.setMargins(0, dp(app, 4), 0, 0);
                b.setLayoutParams(lp);
                b.setOnClickListener(v -> {
                    b.setEnabled(false);
                    b.setText("⏳ 正在回传拍板...");
                    new Thread(() -> {
                        String res = ExoRemoteClient.decideQuestion(app, qid, oneBased);
                        updateStatus(app, "🖥 已拍板 #" + oneBased, res);
                        MAIN.post(() -> {
                            if (boxExoQuestion != null) boxExoQuestion.setVisibility(View.GONE);
                        });
                    }).start();
                });
                boxExoQuestion.addView(b);
            }
        });
    }

    public static void showTargetHalo(Context ctx, Rect targetRect, String line1, String line2) {
        if (ctx == null || targetRect == null || targetRect.width() <= 0 || targetRect.height() <= 0) return;
        if (!ConfigManager.isTargetHaloEnabled(ctx)) return;
        final Context app = ctx.getApplicationContext();
        MAIN.post(() -> {
            if (!PrivilegeSeedManager.canDrawOverlays(app)) return;
            ensureWindowManager(app);
            removeHaloInternal();

            ThemeManager theme = ThemeManager.load(app);
            int accent = ThemeManager.parseColorSafe(theme.accent, Color.parseColor("#F59E0B"));
            haloView = new TargetHaloView(app, new Rect(targetRect), accent,
                    line1 != null ? line1 : "执行动作", line2 != null ? line2 : "");

            WindowManager.LayoutParams hp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                    PixelFormat.TRANSLUCENT
            );
            try {
                wm.addView(haloView, hp);
                haloView.startRipple();
                hideHaloRunnable = OverlayHudManager::removeHaloInternal;
                MAIN.postDelayed(hideHaloRunnable, 820);
            } catch (Throwable ignored) {
                haloView = null;
            }
        });
    }

    private static void removeHaloInternal() {
        if (hideHaloRunnable != null) {
            MAIN.removeCallbacks(hideHaloRunnable);
            hideHaloRunnable = null;
        }
        if (haloView != null && wm != null) {
            try { wm.removeView(haloView); } catch (Throwable ignored) {}
            haloView = null;
        }
    }

    private static void ensureWindowManager(Context app) {
        if (wm == null) {
            wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        }
    }

    private static void refreshViews(Context app) {
        boolean undoable = StateSnapshotManager.canUndo();
        if (showingL0 && l0Ball != null) {
            l0Ball.setUndoAvailable(undoable);
        }
        if (showingL1 && tvL1Title != null && tvL1Transcript != null) {
            String titleBadge = currentStatusBadge;
            if ("⚡ AI 助手待命".equals(titleBadge) && app != null) {
                try {
                    HarnessSessionStore.SessionMeta meta = HarnessSessionStore.ensureActiveSession(app);
                    if (meta != null && meta.title != null && !meta.title.isEmpty()) {
                        titleBadge = "⚡ " + meta.title;
                    }
                } catch (Throwable ignored) {}
            }
            tvL1Title.setText(titleBadge);
            if (!UniversalVoiceEngine.isListening()) {
                tvL1Transcript.setText(currentDetailText);
                tvL1Transcript.setTextColor(Color.parseColor("#F1F5F9"));
            }
            if (btnL1Undo != null) {
                btnL1Undo.setAlpha(undoable ? 1.0f : 0.45f);
            }
            refreshContinuousChipStyle(app);
        }
    }

    private static Button makePillBtn(Context ctx, String text, String bgHex, String fgHex) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextColor(ThemeManager.parseColorSafe(fgHex, Color.WHITE));
        b.setTextSize(11.5f);
        b.setTypeface(null, Typeface.BOLD);
        b.setAllCaps(false);
        b.setPadding(dp(ctx, 4), 0, dp(ctx, 4), 0);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(ThemeManager.parseColorSafe(bgHex, Color.parseColor("#1E2434")));
        gd.setCornerRadius(dp(ctx, 10));
        b.setBackground(gd);
        return b;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    /**
     * 38dp × 38dp 极简暗黑玻璃灵动悬浮球（零多余文字，单击直听，双击撤回）
     */
    private static class FloatingBallView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint undoDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean undoAvailable = false;

        FloatingBallView(Context ctx, int accentColor) {
            super(ctx);
            bgPaint.setStyle(Paint.Style.FILL);
            bgPaint.setColor(Color.parseColor("#D910141F"));

            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(dp(ctx, 2));
            ringPaint.setColor(accentColor);

            corePaint.setStyle(Paint.Style.FILL);
            corePaint.setColor(accentColor);

            undoDotPaint.setStyle(Paint.Style.FILL);
            undoDotPaint.setColor(Color.parseColor("#4ADE80"));
        }

        void setUndoAvailable(boolean available) {
            this.undoAvailable = available;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float rad = Math.min(cx, cy) - dp(getContext(), 2);

            canvas.drawCircle(cx, cy, rad, bgPaint);
            canvas.drawCircle(cx, cy, rad, ringPaint);

            // 中心精致三柱声波微标
            float barW = dp(getContext(), 2);
            float gap = dp(getContext(), 4);
            float hMid = dp(getContext(), 11);
            float hSide = dp(getContext(), 6);
            canvas.drawRoundRect(cx - barW / 2f, cy - hMid / 2f, cx + barW / 2f, cy + hMid / 2f, barW, barW, corePaint);
            canvas.drawRoundRect(cx - gap - barW, cy - hSide / 2f, cx - gap, cy + hSide / 2f, barW, barW, corePaint);
            canvas.drawRoundRect(cx + gap, cy - hSide / 2f, cx + gap + barW, cy + hSide / 2f, barW, barW, corePaint);

            // 若有可双击撤回快照，右上角点亮一枚 5dp 翠绿微星提示点
            if (undoAvailable) {
                canvas.drawCircle(cx + rad * 0.65f, cy - rad * 0.65f, dp(getContext(), 3), undoDotPaint);
            }
        }
    }

    /**
     * 灵动风格实时动态 9 柱声波律动指示器
     */
    private static class VoiceWaveView extends View {
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[] bars = new float[]{0.25f, 0.45f, 0.7f, 0.5f, 0.9f, 0.55f, 0.75f, 0.4f, 0.25f};
        private boolean active = false;
        private float phase = 0f;
        private float targetAmp = 0.25f;

        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!active) return;
                phase += 0.42f;
                for (int i = 0; i < bars.length; i++) {
                    float wave = (float) Math.abs(Math.sin(phase + i * 0.65f));
                    bars[i] = Math.max(0.18f, Math.min(1.0f, 0.20f + targetAmp * 0.80f * wave));
                }
                targetAmp = Math.max(0.22f, targetAmp * 0.88f);
                invalidate();
                postDelayed(this, 45);
            }
        };

        VoiceWaveView(Context ctx, int accentColor) {
            super(ctx);
            barPaint.setStyle(Paint.Style.FILL);
            barPaint.setColor(accentColor);
        }

        void setActive(boolean isActive) {
            this.active = isActive;
            barPaint.setColor(isActive ? Color.parseColor("#38BDF8") : Color.parseColor("#F59E0B"));
            removeCallbacks(tick);
            if (isActive) {
                post(tick);
            } else {
                for (int i = 0; i < bars.length; i++) bars[i] = (i % 2 == 0) ? 0.28f : 0.52f;
                invalidate();
            }
        }

        void pushAmplitude(int level0To100) {
            this.targetAmp = Math.max(0.22f, Math.min(1.0f, level0To100 / 85f));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            int n = bars.length;
            float step = w / (n * 1.65f);
            float barW = Math.max(2f, step * 0.85f);
            float totalW = n * barW + (n - 1) * (step - barW * 0.2f);
            float startX = (w - totalW) / 2f;
            for (int i = 0; i < n; i++) {
                float bh = Math.max(dp(getContext(), 4), h * bars[i]);
                float left = startX + i * (totalW / n);
                float top = (h - bh) / 2f;
                canvas.drawRoundRect(left, top, left + barW, top + bh, barW / 2f, barW / 2f, barPaint);
            }
        }
    }

    private static class TargetHaloView extends View {
        private final RectF target;
        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text1Paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text2Paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String line1;
        private final String line2;
        private float progress = 0f;

        TargetHaloView(Context ctx, Rect rect, int accentColor, String l1, String l2) {
            super(ctx);
            float pad = dp(ctx, 4);
            this.target = new RectF(rect.left - pad, rect.top - pad, rect.right + pad, rect.bottom + pad);
            this.line1 = l1;
            this.line2 = l2;

            haloPaint.setStyle(Paint.Style.STROKE);
            haloPaint.setStrokeWidth(dp(ctx, 2));
            haloPaint.setColor(accentColor);

            ripplePaint.setStyle(Paint.Style.STROKE);
            ripplePaint.setStrokeWidth(dp(ctx, 3));
            ripplePaint.setColor(accentColor);

            badgeBgPaint.setStyle(Paint.Style.FILL);
            badgeBgPaint.setColor(Color.parseColor("#EB0F131D"));

            text1Paint.setColor(Color.WHITE);
            text1Paint.setTextSize(dp(ctx, 12));
            text1Paint.setTypeface(Typeface.DEFAULT_BOLD);

            text2Paint.setColor(Color.parseColor("#94A3B8"));
            text2Paint.setTextSize(dp(ctx, 10));
        }

        void startRipple() {
            ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(750);
            va.addUpdateListener(anim -> {
                progress = (float) anim.getAnimatedValue();
                invalidate();
            });
            va.start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float r = dp(getContext(), 10);
            haloPaint.setAlpha(Math.round(255 * (1f - progress * 0.45f)));
            canvas.drawRoundRect(target, r, r, haloPaint);

            float cx = target.centerX();
            float cy = target.centerY();
            float maxRad = Math.max(target.width(), target.height()) * 0.65f + dp(getContext(), 28) * progress;
            ripplePaint.setAlpha(Math.round(220 * (1f - progress)));
            canvas.drawCircle(cx, cy, maxRad * Math.max(0.25f, progress), ripplePaint);

            float w1 = text1Paint.measureText(line1);
            float w2 = line2.isEmpty() ? 0 : text2Paint.measureText(line2);
            float boxW = Math.max(w1, w2) + dp(getContext(), 20);
            float boxH = line2.isEmpty() ? dp(getContext(), 28) : dp(getContext(), 42);
            float bx = Math.max(dp(getContext(), 10), Math.min(getWidth() - boxW - dp(getContext(), 10), cx - boxW / 2f));
            float by = target.top > boxH + dp(getContext(), 16)
                    ? (target.top - boxH - dp(getContext(), 8))
                    : (target.bottom + dp(getContext(), 8));

            RectF badge = new RectF(bx, by, bx + boxW, by + boxH);
            canvas.drawRoundRect(badge, dp(getContext(), 8), dp(getContext(), 8), badgeBgPaint);
            canvas.drawRoundRect(badge, dp(getContext(), 8), dp(getContext(), 8), haloPaint);

            canvas.drawText(line1, bx + dp(getContext(), 10), by + dp(getContext(), 17), text1Paint);
            if (!line2.isEmpty()) {
                canvas.drawText(line2, bx + dp(getContext(), 10), by + dp(getContext(), 33), text2Paint);
            }
        }
    }
}
