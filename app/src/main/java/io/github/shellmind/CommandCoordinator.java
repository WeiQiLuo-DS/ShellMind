package io.github.shellmind;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ShellMind（随身外骨骼）统一指令协调中枢 (CommandCoordinator)：
 * 同时服务 L0/L1 无抢焦悬浮窗与 L2 全景外骨骼台面：
 * 1. 第 0 层：<1ms 端侧 AC 自动机快反射直连拦截（0 云端耗时、自动快照支持 [↩ 撤回]）；
 * 2. 第 1 层：云端/外骨骼多步 Agent 循环（支持 10+ 模块化工具、敏感界面物理收束、中途 [✋ 插话纠偏] <sync-pulse> 注入、
 *    以及悬浮窗 [⏹ 急停] / 物理音量下键硬件急停断路器）。
 */
public class CommandCoordinator {

    public interface UiSink {
        void onUserTurn(String text);
        void onFastReflexHit(FastNluEngine.FastResult result);
        void onSystemNote(String note);
        void onThought(String thought);
        void onAssistantMessage(String markdown, String modelTag);
        void onToolAudit(boolean approved, String title, String detail);
        void onThemeUpdated();
        void onConfigUpdated();
        boolean requestHighRiskApproval(String purpose, String cmd, String expectedChange);
        void onBusyStateChanged(boolean busy);
        default void onCheckpoint(String pkg, String reason, String resumePrompt) {}
        default void onSessionTimelineReplaced() {}
        default void onContinuousVoiceNextTurnRequested() {}
        default void onDesktopProgressUpdate(String requestId, String stepText, boolean backgroundAppActive, String appName) {}
        default void onStructuredFailureCard(HarnessSessionStore.FailureMeta meta) {}
        default String requestCredentialCard(String slot, String title, String presetProvider, String reason) {
            return "当前无交互界面，请打开 ShellMind 主台面进行安全配置。";
        }
        default android.app.Activity getHostActivity() {
            return UiLayoutInspector.getForegroundActivity();
        }
    }

    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final long CONTINUOUS_ECHO_GUARD_MS = 350L;
    private static final int MAX_DELIVERED_REQUEST_IDS = 200;
    private static volatile Runnable pendingContinuousTurnRunnable;
    private static volatile UiSink activeSink;
    private static final AtomicBoolean agentLoopRunning = new AtomicBoolean(false);
    private static volatile boolean emergencyStopRequested = false;
    private static final JSONArray SESSION_HISTORY = new JSONArray();
    private static volatile String loadedSessionId = null;
    private static volatile boolean sessionLoadedFromDisk = false;

    public interface DesktopReplyListener {
        void onDesktopReply(
                String requestId,
                String mobileSessionId,
                boolean ok,
                String replyMarkdown,
                String modelTag
        );
    }

    private static final class PendingDesktopTurn {
        final String requestId;
        final String sessionId;
        final String userPrompt;
        final String modelTag;
        final boolean fromVoiceWake;
        final boolean fromFailover;
        final String failoverReason;
        final boolean escalateToMainBrain;
        final boolean appendAudioNoteIfNeeded;

        PendingDesktopTurn(
                String requestId,
                String sessionId,
                String userPrompt,
                String modelTag,
                boolean fromVoiceWake,
                boolean fromFailover,
                String failoverReason,
                boolean escalateToMainBrain,
                boolean appendAudioNoteIfNeeded
        ) {
            this.requestId = requestId;
            this.sessionId = sessionId;
            this.userPrompt = userPrompt;
            this.modelTag = modelTag;
            this.fromVoiceWake = fromVoiceWake;
            this.fromFailover = fromFailover;
            this.failoverReason = failoverReason;
            this.escalateToMainBrain = escalateToMainBrain;
            this.appendAudioNoteIfNeeded = appendAudioNoteIfNeeded;
        }
    }

    private static final ConcurrentHashMap<String, PendingDesktopTurn> PENDING_DESKTOP_TURNS =
            new ConcurrentHashMap<>();
    private static final Set<String> DELIVERED_REQUEST_IDS =
            Collections.synchronizedSet(new LinkedHashSet<>());
    private static final ConcurrentHashMap<String, DesktopReplyListener> DESKTOP_REPLY_LISTENERS =
            new ConcurrentHashMap<>();

    public static boolean isDesktopRequestDelivered(String requestId) {
        if (requestId == null || requestId.trim().isEmpty()) return false;
        synchronized (DELIVERED_REQUEST_IDS) {
            return DELIVERED_REQUEST_IDS.contains(requestId.trim());
        }
    }

    public static void registerDesktopReplyListener(String requestId, DesktopReplyListener listener) {
        if (requestId == null || requestId.trim().isEmpty()) return;
        String key = requestId.trim();
        if (listener == null) {
            DESKTOP_REPLY_LISTENERS.remove(key);
        } else {
            DESKTOP_REPLY_LISTENERS.put(key, listener);
        }
    }

    public static void unregisterDesktopReplyListener(String requestId) {
        if (requestId == null || requestId.trim().isEmpty()) return;
        DESKTOP_REPLY_LISTENERS.remove(requestId.trim());
    }

    public static void attachSink(UiSink sink) {
        activeSink = sink;
    }

    public static void detachSink(UiSink sink) {
        if (activeSink == sink) activeSink = null;
    }

    public static void notifyConfigUpdated() {
        UiSink s = activeSink;
        if (s != null) s.onConfigUpdated();
    }

    public static boolean isAgentLoopRunning() {
        return agentLoopRunning.get();
    }

    public static synchronized void reloadActiveSessionIntoMemory(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        HarnessSessionStore.SessionMeta meta = HarnessSessionStore.ensureActiveSession(app);
        while (SESSION_HISTORY.length() > 0) {
            SESSION_HISTORY.remove(SESSION_HISTORY.length() - 1);
        }
        JSONArray saved = HarnessSessionStore.loadLlmHistory(app, meta.id);
        for (int i = 0; i < saved.length(); i++) {
            Object item = saved.opt(i);
            if (item != null) SESSION_HISTORY.put(item);
        }
        DeviceAssetCard.resetFrozenSessionCache();
        DualMemoryVault.resetFrozenSessionCache();
        loadedSessionId = meta.id;
        sessionLoadedFromDisk = true;
    }

    private static synchronized String ensureSessionLoaded(Context ctx) {
        Context app = ctx.getApplicationContext();
        HarnessSessionStore.SessionMeta meta = HarnessSessionStore.ensureActiveSession(app);
        if (!sessionLoadedFromDisk || !meta.id.equals(loadedSessionId)) {
            reloadActiveSessionIntoMemory(app);
        }
        return meta.id;
    }

    public static synchronized void clearSessionHistory() {
        while (SESSION_HISTORY.length() > 0) {
            SESSION_HISTORY.remove(SESSION_HISTORY.length() - 1);
        }
        DeviceAssetCard.resetFrozenSessionCache();
        DualMemoryVault.resetFrozenSessionCache();
    }

    public static synchronized void clearSessionHistory(Context ctx) {
        clearSessionHistory();
        if (ctx != null) {
            Context app = ctx.getApplicationContext();
            HarnessSessionStore.SessionMeta meta = HarnessSessionStore.ensureActiveSession(app);
            HarnessSessionStore.clearSessionMessages(app, meta.id);
            loadedSessionId = meta.id;
            sessionLoadedFromDisk = true;
        }
    }

    private static synchronized JSONArray snapshotHistory() {
        JSONArray copy = new JSONArray();
        for (int i = 0; i < SESSION_HISTORY.length(); i++) {
            Object item = SESSION_HISTORY.opt(i);
            if (item != null) copy.put(item);
        }
        return copy;
    }

    private static synchronized void appendTextPairToHistory(String userText, String modelText) {
        try {
            if (userText != null && !userText.trim().isEmpty()) {
                SESSION_HISTORY.put(new JSONObject()
                        .put("role", "user")
                        .put("parts", new JSONArray().put(new JSONObject().put("text", userText.trim()))));
            }
            if (modelText != null && !modelText.trim().isEmpty()) {
                SESSION_HISTORY.put(new JSONObject()
                        .put("role", "model")
                        .put("parts", new JSONArray().put(new JSONObject().put("text", modelText.trim()))));
            }
        } catch (Throwable ignored) {}
    }

    private static synchronized void appendSingleTurnToHistory(String role, String text) {
        try {
            if (text != null && !text.trim().isEmpty()) {
                SESSION_HISTORY.put(new JSONObject()
                        .put("role", role)
                        .put("parts", new JSONArray().put(new JSONObject().put("text", text.trim()))));
            }
        } catch (Throwable ignored) {}
    }

    private static void emitUserTurn(Context app, String sessionId, String text) {
        HarnessSessionStore.appendTimelineEvent(app, sessionId, HarnessSessionStore.TYPE_USER, "你", text, true, null);
        UiSink sink = activeSink;
        if (sink != null) sink.onUserTurn(text);
    }

    private static void emitFastReflexHit(Context app, String sessionId, FastNluEngine.FastResult result) {
        String body = "**" + result.badge + "**\n" + result.summary;
        HarnessSessionStore.appendTimelineEvent(app, sessionId, HarnessSessionStore.TYPE_FAST_REFLEX, "⚡ 本地秒执行", body, true, null);
        UiSink sink = activeSink;
        if (sink != null) sink.onFastReflexHit(result);
    }

    private static void emitSystemNote(Context app, String sessionId, String note) {
        HarnessSessionStore.appendTimelineEvent(app, sessionId, HarnessSessionStore.TYPE_SYSTEM, "系统提示", note, true, null);
        UiSink sink = activeSink;
        if (sink != null) sink.onSystemNote(note);
    }

    private static void emitThought(Context app, String sessionId, String thought) {
        HarnessSessionStore.appendTimelineEvent(app, sessionId, HarnessSessionStore.TYPE_THOUGHT, "💡 思考过程", thought, true, null);
        UiSink sink = activeSink;
        if (sink != null) sink.onThought(thought);
    }

    private static void emitAssistantMessage(Context app, String sessionId, String markdown, String modelTag) {
        HarnessSessionStore.appendTimelineEvent(app, sessionId, HarnessSessionStore.TYPE_ASSISTANT, "ShellMind · " + modelTag, markdown, true, null);
        UiSink sink = activeSink;
        if (sink != null) sink.onAssistantMessage(markdown, modelTag);
    }

    private static void emitToolAudit(Context app, String sessionId, boolean approved, String title, String detail) {
        HarnessSessionStore.appendTimelineEvent(app, sessionId, HarnessSessionStore.TYPE_TOOL, title, detail, approved, null);
        UiSink sink = activeSink;
        if (sink != null) sink.onToolAudit(approved, title, detail);
    }

    private static void emitCheckpoint(Context app, String sessionId, String pkg, String reason, String resumePrompt, JSONObject cp) {
        HarnessSessionStore.appendTimelineEvent(app, sessionId, HarnessSessionStore.TYPE_CHECKPOINT, "⏸ 待人工接手", reason, true, cp);
        HarnessSessionStore.updateStatus(app, sessionId, HarnessSessionStore.STATUS_WAITING_HUMAN, cp);
        UiSink sink = activeSink;
        if (sink != null) sink.onCheckpoint(pkg, reason, resumePrompt);
    }

    private static void emitFailureCard(Context app, String sessionId, HarnessSessionStore.FailureMeta meta) {
        if (app == null || meta == null) return;
        HarnessSessionStore.appendFailureCardEvent(app, sessionId, meta);
        boolean waitingHuman = "handoff_human".equals(meta.failureKind)
                || (meta.approvalId != null && !meta.approvalId.isEmpty());
        HarnessSessionStore.updateStatus(
                app,
                sessionId,
                waitingHuman ? HarnessSessionStore.STATUS_WAITING_HUMAN : HarnessSessionStore.STATUS_IDLE,
                null
        );
        String activeSid = HarnessSessionStore.getActiveSessionId(app);
        UiSink sink = activeSink;
        if (sink != null && (sessionId == null || sessionId.equals(activeSid))) {
            sink.onStructuredFailureCard(meta);
        }
    }

    public static void injectUserSteer(Context ctx, String steerText) {
        if (steerText == null || steerText.trim().isEmpty()) return;
        Context app = ctx.getApplicationContext();
        String sid = ensureSessionLoaded(app);
        DualMemoryVault.enqueuePulse("机主中途插话纠偏：" + steerText.trim());
        FeedbackController.pulseListen(app);
        OverlayHudManager.updateStatus(app, "✋ 已注入插话", steerText.trim());
        emitSystemNote(app, sid, "✋ 已向下一轮推理尾部注入插话纠偏：" + steerText.trim());
    }

    public static void cancelPendingContinuousVoiceTurn() {
        Runnable r = pendingContinuousTurnRunnable;
        pendingContinuousTurnRunnable = null;
        if (r != null) MAIN.removeCallbacks(r);
        FeedbackController.stopSpeaking();
    }

    private static void maybeSpeakAndScheduleContinuousTurn(
            Context app,
            String conciseReply,
            boolean fromVoiceWake,
            boolean waitingHumanCheckpoint
    ) {
        if (app == null || conciseReply == null || conciseReply.trim().isEmpty()) return;
        if (fromVoiceWake && ConfigManager.isContinuousVoiceMode(app)
                && !emergencyStopRequested && !waitingHumanCheckpoint) {
            FeedbackController.speakAndThen(app, conciseReply, true, () -> {
                if (emergencyStopRequested || !ConfigManager.isContinuousVoiceMode(app)) return;
                Runnable next = () -> {
                    pendingContinuousTurnRunnable = null;
                    if (emergencyStopRequested || !ConfigManager.isContinuousVoiceMode(app)) return;
                    if (OverlayHudManager.isShowingL1()) {
                        OverlayHudManager.resumeContinuousVoiceIfPodActive(app);
                    } else {
                        UiSink s = activeSink;
                        if (s != null) s.onContinuousVoiceNextTurnRequested();
                    }
                };
                cancelPendingContinuousVoiceTurn();
                pendingContinuousTurnRunnable = next;
                MAIN.postDelayed(next, CONTINUOUS_ECHO_GUARD_MS);
            });
        } else {
            FeedbackController.speakIfAllowed(app, conciseReply, fromVoiceWake);
        }
    }

    public static void requestEmergencyStop(Context ctx, String reason) {
        emergencyStopRequested = true;
        cancelPendingContinuousVoiceTurn();
        Context app = ctx.getApplicationContext();
        String sid = ensureSessionLoaded(app);
        PrivilegeSeedManager.forceDisableOwnAccessibility(app);
        FeedbackController.pulseWarn(app);
        String msg = "⏹ 已紧急制动：" + (reason != null ? reason : "人工中止");
        OverlayHudManager.updateStatus(app, "⏹ 已急停", msg);
        emitSystemNote(app, sid, msg);
    }

    public static void dispatchAsync(Context ctx, String rawInput, boolean fromVoiceWake) {
        dispatchMultimodalAsync(ctx, rawInput, null, null, fromVoiceWake, false);
    }

    private static synchronized String extractLastRoleTextFromHistory(String targetRole) {
        for (int i = SESSION_HISTORY.length() - 1; i >= 0; i--) {
            JSONObject turn = SESSION_HISTORY.optJSONObject(i);
            if (turn == null || !targetRole.equals(turn.optString("role"))) continue;
            JSONArray parts = turn.optJSONArray("parts");
            if (parts == null) continue;
            StringBuilder sb = new StringBuilder();
            for (int p = 0; p < parts.length(); p++) {
                JSONObject part = parts.optJSONObject(p);
                if (part != null && part.has("text") && !part.optBoolean("thought", false)) {
                    String t = part.optString("text", "").trim();
                    if (!t.isEmpty()) {
                        if (sb.length() > 0) sb.append('\n');
                        sb.append(t);
                    }
                }
            }
            if (sb.length() > 0) return sb.toString();
        }
        return "";
    }

    public static boolean handleUserCommand(Context ctx, String rawInput) {
        if (ctx == null || rawInput == null) return false;
        String trimmed = rawInput.trim();
        if (!trimmed.startsWith("/")) return false;
        String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
        String cmd = lower;
        String arg = "";
        int spIdx = trimmed.indexOf(' ');
        if (spIdx > 0) {
            cmd = lower.substring(0, spIdx);
            arg = trimmed.substring(spIdx + 1).trim();
        }
        if (!"/compact".equals(cmd) && !"/new".equals(cmd) && !"/export".equals(cmd) && !"/clear".equals(cmd)) {
            return false;
        }

        Context app = ctx.getApplicationContext();
        String sessionId = ensureSessionLoaded(app);

        if ("/export".equals(cmd)) {
            String md = HarnessSessionStore.exportSessionMarkdown(app, sessionId);
            String savedPath = "";
            try {
                java.io.File exportDir = new java.io.File(app.getFilesDir(), "exports");
                if (!exportDir.exists()) exportDir.mkdirs();
                java.io.File outFile = new java.io.File(exportDir, sessionId + "_" + System.currentTimeMillis() + ".md");
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(outFile)) {
                    fos.write(md.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                savedPath = outFile.getAbsolutePath();
            } catch (Throwable ignored) {}
            String preview = md.length() > 1800 ? md.substring(0, 1800) + "\n\n…(已截断，完整内容已保存至导出文件)" : md;
            String note = "📄 会话已导出为 Markdown"
                    + (savedPath.isEmpty() ? "" : "（`" + savedPath + "`）")
                    + "：\n\n" + preview;
            OverlayHudManager.updateStatus(app, "📄 已导出 Markdown", savedPath.isEmpty() ? "会话导出完成" : savedPath);
            emitSystemNote(app, sessionId, note);
            return true;
        }

        if (agentLoopRunning.get()) {
            emitSystemNote(app, sessionId, "⏳ 任务执行中，请等待完成或先点 [⏹ 急停] 后再执行 `" + cmd + "`。");
            return true;
        }

        if ("/compact".equals(cmd)) {
            int keep = 8;
            if (!arg.isEmpty()) {
                try {
                    keep = Math.max(0, Math.min(40, Integer.parseInt(arg)));
                } catch (Throwable ignored) {}
            }
            int removed = HarnessSessionStore.compactLlmHistory(app, sessionId, keep);
            reloadActiveSessionIntoMemory(app);
            String msg = removed > 0
                    ? "🗜 上下文压缩完成：已归档 " + removed + " 条早期消息。"
                    : "🗜 当前上下文已足够精简，无需压缩。";
            if (removed == 0) {
                emitSystemNote(app, sessionId, msg);
            } else {
                UiSink sink = activeSink;
                if (sink != null) sink.onSessionTimelineReplaced();
            }
            OverlayHudManager.updateStatus(app, "🗜 上下文压缩", msg);
            return true;
        }

        if ("/new".equals(cmd)) {
            HarnessSessionStore.SessionMeta created = HarnessSessionStore.createNewSession(app, arg.isEmpty() ? null : arg);
            reloadActiveSessionIntoMemory(app);
            String msg = "✨ 已新建并切换至独立会话：" + created.title;
            emitSystemNote(app, created.id, msg);
            UiSink sink = activeSink;
            if (sink != null) sink.onSessionTimelineReplaced();
            OverlayHudManager.updateStatus(app, "✨ 新建会话", created.title);
            return true;
        }

        // /clear
        clearSessionHistory(app);
        String msg = "🧹 已清空当前会话对话记录与模型上下文。";
        emitSystemNote(app, sessionId, msg);
        UiSink sink = activeSink;
        if (sink != null) sink.onSessionTimelineReplaced();
        OverlayHudManager.updateStatus(app, "🧹 已清空会话", msg);
        return true;
    }

    static boolean isBoilerplateDraft(String draft) {
        if (draft == null) return true;
        String clean = draft.trim();
        if (clean.isEmpty()) return true;
        String[] boilerplateMarkers = {
                "桌面外骨骼已接收",
                "已把你的话转达",
                "暂时受阻",
                "未完成",
                "网络连接超时",
                "正在思考",
                "电脑端正在",
                "⏳",
                "❌",
                "⚠"
        };
        for (String marker : boilerplateMarkers) {
            if (clean.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    static String buildEscalatedPrompt(String originalUserPrompt, String previousDraft) {
        String userText = (originalUserPrompt != null && !originalUserPrompt.trim().isEmpty())
                ? originalUserPrompt.trim()
                : "";
        if (userText.isEmpty()) {
            userText = "请接管当前上下文并给出最优解决路径";
        }
        String draftText = (previousDraft != null) ? previousDraft.trim() : "";
        if (isBoilerplateDraft(draftText)) {
            return userText;
        }
        String clipped = draftText.length() > 800 ? draftText.substring(0, 800) + "…" : draftText;
        return "[机主原话]\n" + userText + "\n\n[前序参考草稿（供主脑审视甄别）]\n" + clipped;
    }

    public static void dispatchEscalatedToMainBrainAsync(Context ctx, String rawInput) {
        dispatchEscalatedToMainBrainAsync(ctx, rawInput, null);
    }

    public static void dispatchEscalatedToMainBrainAsync(Context ctx, String rawInput, String draftReplyMarkdown) {
        String userText = (rawInput != null && !rawInput.trim().isEmpty())
                ? rawInput.trim()
                : extractLastRoleTextFromHistory("user");
        if (userText.isEmpty()) {
            userText = "请接管当前上下文并给出最优解决路径";
        }
        String draftText = (draftReplyMarkdown != null && !draftReplyMarkdown.trim().isEmpty())
                ? draftReplyMarkdown.trim()
                : extractLastRoleTextFromHistory("model");
        String escalatedPrompt = buildEscalatedPrompt(userText, draftText);
        dispatchMultimodalAsync(ctx, escalatedPrompt, null, null, false, true);
    }

    public static void dispatchLocalOnlyOverrideAsync(Context ctx, String originalPrompt) {
        if (ctx == null) return;
        String clean = (originalPrompt != null && !originalPrompt.trim().isEmpty())
                ? originalPrompt.trim()
                : extractLastRoleTextFromHistory("user");
        if (clean.isEmpty()) {
            clean = "请用手机本机后台继续完成刚才的查询";
        }
        dispatchMultimodalInternal(
                ctx, clean, null, null, false, false, true, "📱 [改由手机本机后台查] " + clean);
    }

    public static void dispatchRecoveryToExoAsync(
            Context ctx,
            String originalPrompt,
            String modeTag,
            boolean preferFallbackFlash,
            boolean skipMobileTools,
            boolean userApprovedOnce,
            boolean resumeAfterHandoff
    ) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        final String cleanPrompt = (originalPrompt != null && !originalPrompt.trim().isEmpty())
                ? originalPrompt.trim()
                : extractLastRoleTextFromHistory("user");
        final String promptToSend = !cleanPrompt.isEmpty() ? cleanPrompt : "请继续处理刚才未完成的任务";
        final String tag = (modeTag != null && !modeTag.trim().isEmpty()) ? modeTag.trim() : "🔄 恢复执行";
        final String sessionId = ensureSessionLoaded(app);

        emitUserTurn(app, sessionId, tag + "：" + promptToSend);

        new Thread(() -> {
            HarnessSessionStore.updateStatus(app, sessionId, HarnessSessionStore.STATUS_RUNNING, null);
            UiSink sStart = activeSink;
            if (sStart != null) sStart.onBusyStateChanged(true);
            OverlayHudManager.updateStatus(app, tag, promptToSend);

            try {
                ExoRemoteClient.DelegateOptions opts = new ExoRemoteClient.DelegateOptions(
                        false, sessionId, resolveSessionTitleForDesktop(app, sessionId, promptToSend));
                opts.preferFallbackFlash = preferFallbackFlash;
                opts.skipMobileTools = skipMobileTools;
                opts.userApprovedOnce = userApprovedOnce;
                opts.resumeAfterHandoff = resumeAfterHandoff;

                ExoRemoteClient.DelegateResult dr = ExoRemoteClient.delegatePromptWithOptions(app, promptToSend, opts);
                if (dr.accepted) {
                    String modelTag = formatExoModelTag(
                            dr.tierUsed, false, dr.desktopModel, dr.desktopSessionScope);
                    if (dr.pending) {
                        String reqId = (dr.requestId != null && !dr.requestId.trim().isEmpty())
                                ? dr.requestId.trim()
                                : ("pending_" + UUID.randomUUID().toString());
                        PENDING_DESKTOP_TURNS.put(reqId, new PendingDesktopTurn(
                                reqId, sessionId, promptToSend, modelTag, false,
                                false, "", false, false));
                        OverlayHudManager.updateStatus(app, "⏳ 电脑端重新处理中…", promptToSend);
                        emitSystemNote(app, sessionId, "⏳ " + tag + "：电脑端已接单处理，完成后会自动送回本对话…");
                        ExoRemoteClient.watchPendingReplyAsync(app, reqId);
                        return;
                    }
                    appendTextPairToHistory(promptToSend, dr.replyMarkdown);
                    HarnessSessionStore.saveLlmHistory(app, sessionId, snapshotHistory());
                    OverlayHudManager.updateStatus(app, "✅ " + modelTag,
                            dr.replyMarkdown.length() > 100 ? dr.replyMarkdown.substring(0, 100) + "…" : dr.replyMarkdown);
                    emitAssistantMessage(app, sessionId, dr.replyMarkdown, modelTag);
                    HarnessSessionStore.updateStatus(app, sessionId, HarnessSessionStore.STATUS_IDLE, null);
                    UiSink sDone = activeSink;
                    if (sDone != null) sDone.onBusyStateChanged(false);
                    return;
                }

                String reason = firstNonEmptyStr(
                        dr.humanReason,
                        simplifyFailoverReason(dr.replyMarkdown != null ? dr.replyMarkdown : ""),
                        "电脑端暂未受理恢复请求");
                String kind = !dr.failureKind.isEmpty() ? dr.failureKind : "desktop_dispatch_failed";
                HarnessSessionStore.FailureMeta meta = new HarnessSessionStore.FailureMeta(
                        kind,
                        dr.stepReached,
                        reason,
                        promptToSend,
                        dr.handoffPackage,
                        dr.approvalId,
                        dr.requestId
                );
                emitFailureCard(app, sessionId, meta);
                OverlayHudManager.updateStatus(app, "⚠ 恢复未完成", reason);
            } catch (Throwable t) {
                String reason = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                HarnessSessionStore.FailureMeta meta = new HarnessSessionStore.FailureMeta(
                        "desktop_dispatch_failed", "", reason, promptToSend, "", "", "");
                emitFailureCard(app, sessionId, meta);
                OverlayHudManager.updateStatus(app, "⚠ 恢复未完成", reason);
            }
            UiSink sEnd = activeSink;
            if (sEnd != null) sEnd.onBusyStateChanged(false);
        }, "sm_exo_recovery").start();
    }

    public static void dispatchMultimodalAsync(
            Context ctx,
            String rawInput,
            String imageJpegB64,
            byte[] audioWavBytes,
            boolean fromVoiceWake
    ) {
        dispatchMultimodalAsync(ctx, rawInput, imageJpegB64, audioWavBytes, fromVoiceWake, false);
    }

    public static void dispatchMultimodalAsync(
            Context ctx,
            String rawInput,
            String imageJpegB64,
            byte[] audioWavBytes,
            boolean fromVoiceWake,
            boolean forceEscalateMainBrain
    ) {
        dispatchMultimodalInternal(
                ctx, rawInput, imageJpegB64, audioWavBytes, fromVoiceWake, forceEscalateMainBrain, false, null);
    }

    private static void dispatchMultimodalInternal(
            Context ctx,
            String rawInput,
            String imageJpegB64,
            byte[] audioWavBytes,
            boolean fromVoiceWake,
            boolean forceEscalateMainBrain,
            boolean bypassExoForThisTurn,
            String userDisplayOverride
    ) {
        boolean hasImage = imageJpegB64 != null && !imageJpegB64.isEmpty();
        boolean hasAudio = audioWavBytes != null && audioWavBytes.length > 0;
        if (ctx == null || (!hasImage && !hasAudio && (rawInput == null || rawInput.trim().isEmpty()))) return;

        final Context app = ctx.getApplicationContext();
        final String text = (rawInput != null && !rawInput.trim().isEmpty())
                ? rawInput.trim()
                : (hasImage ? "请帮我查看并处理这张图片里的内容" : "请听取并执行语音指令");
        if (!hasImage && !hasAudio && !forceEscalateMainBrain && handleUserCommand(app, text)) {
            return;
        }
        final String sessionId = ensureSessionLoaded(app);

        if (agentLoopRunning.get()) {
            if (!hasImage && !hasAudio) {
                injectUserSteer(app, text);
            } else {
                String msg = "⏳ 上一轮任务还在执行中，请等几秒完成或先点 [⏹ 急停] 再发送图片/语音。";
                emitSystemNote(app, sessionId, msg);
                OverlayHudManager.updateStatus(app, "⏳ 任务执行中", msg);
            }
            return;
        }

        String displayTurn = text;
        if (userDisplayOverride != null && !userDisplayOverride.trim().isEmpty()) {
            displayTurn = userDisplayOverride.trim();
        } else {
            if (forceEscalateMainBrain) displayTurn = "🧠 [升维交主脑] " + text;
            if (hasImage) displayTurn = "🖼 [附图片] " + text;
            else if (hasAudio) displayTurn = "🎙 [语音指令]";
        }

        emitUserTurn(app, sessionId, displayTurn);

        new Thread(() -> {
            // Stage 0: <1ms 本地快匹配拦截（仅纯文本直达，强制升维时不拦截）
            if (!hasImage && !hasAudio && !forceEscalateMainBrain) {
                FastNluEngine.FastResult fast = FastNluEngine.tryExecuteLocal(app, text);
                if (fast.matched) {
                    appendTextPairToHistory(text, "[⚡ 本地秒执行] " + fast.badge + "：" + fast.summary);
                    HarnessSessionStore.saveLlmHistory(app, sessionId, snapshotHistory());
                    OverlayHudManager.updateStatus(app, fast.badge, fast.summary);
                    emitFastReflexHit(app, sessionId, fast);
                    HarnessSessionStore.updateStatus(app, sessionId, HarnessSessionStore.STATUS_IDLE, null);
                    maybeSpeakAndScheduleContinuousTurn(app, fast.badge + "，" + fast.summary, fromVoiceWake, false);
                    return;
                }
            }

            // Stage 1: 根据 exo_route_mode / 无本地 API Key / 主动升维，通过无线路由联动桌面端 DSH 外骨骼工作台
            ModelProfileManager.syncPrimaryFromPrefs(app);
            final String apiKey = ModelProfileManager.getApiKeyForSlot(app, "primary");
            final String routeMode = ConfigManager.getExoRouteMode(app);
            final boolean exoEnabled = ConfigManager.isPartEnabled(app, "exo-remote");
            final boolean hasExoPair = !ConfigManager.getHubToken(app).isEmpty();
            final boolean shouldRouteExo = !bypassExoForThisTurn && (forceEscalateMainBrain
                    || "prefer_exo".equals(routeMode)
                    || (!"local_only".equals(routeMode) && apiKey.isEmpty()));
            String exoFailDetail = "";
            ExoRemoteClient.DelegateResult failedDr = null;

            if (shouldRouteExo && exoEnabled && hasExoPair) {
                String exoPrompt = buildExoPromptWithAttachments(app, text, imageJpegB64, audioWavBytes);
                String sessionTitle = resolveSessionTitleForDesktop(app, sessionId, text);
                ExoRemoteClient.DelegateResult dr = ExoRemoteClient.delegatePromptToExo(
                        app, exoPrompt, forceEscalateMainBrain, sessionId, sessionTitle);
                if (dr.accepted) {
                    String modelTag = formatExoModelTag(
                            dr.tierUsed, forceEscalateMainBrain, dr.desktopModel, dr.desktopSessionScope);
                    if (dr.pending) {
                        String reqId = (dr.requestId != null && !dr.requestId.trim().isEmpty())
                                ? dr.requestId.trim()
                                : ("pending_" + UUID.randomUUID().toString());
                        PENDING_DESKTOP_TURNS.put(reqId, new PendingDesktopTurn(
                                reqId, sessionId, exoPrompt, modelTag, fromVoiceWake,
                                false, "", forceEscalateMainBrain, false));
                        HarnessSessionStore.updateStatus(app, sessionId, HarnessSessionStore.STATUS_RUNNING, null);
                        UiSink sBusy = activeSink;
                        if (sBusy != null) sBusy.onBusyStateChanged(true);
                        OverlayHudManager.updateStatus(app, "⏳ 电脑端思考中…", text);
                        emitSystemNote(app, sessionId, "⏳ 电脑端独立大脑正在思考，完成后会自动把完整回答送回本对话…");
                        ExoRemoteClient.watchPendingReplyAsync(app, reqId);
                        return;
                    }
                    appendTextPairToHistory(exoPrompt, dr.replyMarkdown);
                    HarnessSessionStore.saveLlmHistory(app, sessionId, snapshotHistory());
                    OverlayHudManager.updateStatus(app, "✅ " + modelTag,
                            dr.replyMarkdown.length() > 100 ? dr.replyMarkdown.substring(0, 100) + "…" : dr.replyMarkdown);
                    emitAssistantMessage(app, sessionId, dr.replyMarkdown, modelTag);
                    HarnessSessionStore.updateStatus(app, sessionId, HarnessSessionStore.STATUS_IDLE, null);
                    maybeSpeakAndScheduleContinuousTurn(app, dr.replyMarkdown, fromVoiceWake, false);
                    return;
                }
                failedDr = dr;
                exoFailDetail = dr.replyMarkdown != null ? dr.replyMarkdown : "";
                boolean hasStructuredBlocker = !dr.failureKind.isEmpty() || !dr.approvalId.isEmpty();
                if (hasStructuredBlocker || "prefer_exo".equals(routeMode) || forceEscalateMainBrain) {
                    String humanReason = firstNonEmptyStr(
                            dr.humanReason,
                            simplifyFailoverReason(exoFailDetail),
                            "电脑端本次未能完成");
                    String kind = !dr.failureKind.isEmpty() ? dr.failureKind : "desktop_dispatch_failed";
                    HarnessSessionStore.FailureMeta meta = new HarnessSessionStore.FailureMeta(
                            kind, dr.stepReached, humanReason, text,
                            dr.handoffPackage, dr.approvalId, dr.requestId);
                    emitFailureCard(app, sessionId, meta);
                    OverlayHudManager.updateStatus(app, "⚠ 电脑端未走完", humanReason);
                    return;
                }
                if (!apiKey.isEmpty()) {
                    emitSystemNote(app, sessionId, "⚠ 电脑端暂未响应，已回退本机模型继续执行。");
                }
            } else if (shouldRouteExo && !apiKey.isEmpty() && "prefer_exo".equals(routeMode)) {
                emitSystemNote(app, sessionId, !exoEnabled
                        ? "ℹ 「电脑联动」开关当前已关闭，已改用本机模型执行。"
                        : "ℹ 电脑端尚未完成配对，已改用本机模型执行。");
            }

            if (apiKey.isEmpty()) {
                if (failedDr != null || !exoFailDetail.isEmpty()) {
                    String humanReason = firstNonEmptyStr(
                            failedDr != null ? failedDr.humanReason : "",
                            simplifyFailoverReason(exoFailDetail),
                            "电脑端连接或执行受阻，且本机尚未配置 API Key");
                    String kind = (failedDr != null && !failedDr.failureKind.isEmpty())
                            ? failedDr.failureKind : "desktop_dispatch_failed";
                    HarnessSessionStore.FailureMeta meta = new HarnessSessionStore.FailureMeta(
                            kind,
                            failedDr != null ? failedDr.stepReached : "",
                            humanReason,
                            text,
                            failedDr != null ? failedDr.handoffPackage : "",
                            failedDr != null ? failedDr.approvalId : "",
                            failedDr != null ? failedDr.requestId : "");
                    emitFailureCard(app, sessionId, meta);
                    OverlayHudManager.updateStatus(app, "⚠ 电脑端未走完", humanReason);
                    return;
                }
                String warn;
                if ("local_only".equals(routeMode)) {
                    warn = "⚠ 当前已设为「仅本机执行」，但本机尚未配置 API Key。请点右上角 ⚙ 填入密钥，或在「🖥 电脑联动」切回自动/电脑优先模式。";
                } else {
                    warn = "⚠ 本地常用开关可直接控制，复杂对话请点右上角 ⚙ 配本机 API Key，或在「🖥 电脑联动」自动搜寻并无线连接电脑端（零手机付费 API 即可协同）。";
                }
                OverlayHudManager.updateStatus(app, "⚠ 未连电脑 / 缺 Key", warn);
                emitSystemNote(app, sessionId, warn);
                HarnessSessionStore.updateStatus(app, sessionId, HarnessSessionStore.STATUS_IDLE, null);
                return;
            }

            if (!agentLoopRunning.compareAndSet(false, true)) {
                emitSystemNote(app, sessionId, "⏳ 上一轮任务仍在执行中，请稍后再试或先点 [⏹ 急停]。");
                return;
            }
            emergencyStopRequested = false;
            boolean waitingHumanCheckpoint = false;
            boolean handedOffPendingToDesktop = false;
            HarnessSessionStore.updateStatus(app, sessionId, HarnessSessionStore.STATUS_RUNNING, null);
            UiSink sStart = activeSink;
            if (sStart != null) sStart.onBusyStateChanged(true);
            OverlayHudManager.updateStatus(app, hasAudio ? "🎙 正在原生听声规划..." : "🧠 思考规划中...",
                    hasImage ? "正在分析图片并调度工具..." : text);

            try {
                org.json.JSONObject primarySlot = ModelProfileManager.getSlot(app, "primary");
                String baseUrl = primarySlot.optString("baseUrl",
                        ConfigManager.prefs(app).getString("base_url", "https://generativelanguage.googleapis.com/v1beta"));
                String preferredModel = primarySlot.optString("model",
                        ConfigManager.prefs(app).getString("preferred_model", "gemini-4-hydrogen"));
                String[] levels = {"LOW", "HIGH", "XHIGH"};
                int thinkIdx = forceEscalateMainBrain ? 2 : Math.max(0, Math.min(2, ConfigManager.prefs(app).getInt("think_idx", 1)));
                String thinkLevel = levels[thinkIdx];
                String modeDesc = PrivilegeSeedManager.describeBestPrivilegeSummary(app);

                String pulseTail = DualMemoryVault.drainTailPulseBlock();
                JSONArray userParts = new JSONArray();
                if (hasImage) {
                    android.app.Activity fg = activeSink != null ? activeSink.getHostActivity() : UiLayoutInspector.getForegroundActivity();
                    VisionGateway.VisionPartsResult vr = VisionGateway.buildMultimodalUserParts(app, fg, text + pulseTail, imageJpegB64);
                    userParts = vr.parts;
                } else if (hasAudio) {
                    userParts.put(new JSONObject().put("text", text + pulseTail));
                    userParts.put(new JSONObject().put("inlineData", new JSONObject()
                            .put("mimeType", "audio/wav")
                            .put("data", android.util.Base64.encodeToString(audioWavBytes, android.util.Base64.NO_WRAP))));
                } else {
                    userParts.put(new JSONObject().put("text", text + pulseTail));
                }

                synchronized (CommandCoordinator.class) {
                    SESSION_HISTORY.put(new JSONObject()
                            .put("role", "user")
                            .put("parts", userParts));
                }

                int stepGuard = 0;
                boolean emittedAssistantReply = false;
                String lastAssistantReply = "";
                String lastTurnImageB64 = hasImage ? imageJpegB64 : null;
                while (!emergencyStopRequested && stepGuard++ < 16) {
                    boolean sensitive = ShellMindAccessibilityService.isLastScreenSensitive();
                    String themeJson = ThemeManager.load(app).toJson().toString();

                    AiRouterClient.RouteResponse routeResp;
                    try {
                        routeResp = AiRouterClient.generateWithFailover(
                                app, baseUrl, apiKey, preferredModel, thinkLevel, modeDesc,
                                themeJson, SESSION_HISTORY, sensitive, text, stepGuard);
                    } catch (AiRouterClient.UnsupportedModalityException ume) {
                        if ("image".equals(ume.modality) && lastTurnImageB64 != null && !lastTurnImageB64.isEmpty()) {
                            android.app.Activity fg = activeSink != null ? activeSink.getHostActivity() : UiLayoutInspector.getForegroundActivity();
                            VisionGateway.VisionPartsResult fallbackVr = VisionGateway.buildMultimodalUserParts(
                                    app, fg, text + pulseTail, lastTurnImageB64);
                            synchronized (CommandCoordinator.class) {
                                int lastIdx = SESSION_HISTORY.length() - 1;
                                if (lastIdx >= 0) {
                                    JSONObject prevTurn = SESSION_HISTORY.optJSONObject(lastIdx);
                                    JSONArray prevParts = prevTurn != null ? prevTurn.optJSONArray("parts") : null;
                                    JSONArray rebuilt = new JSONArray();
                                    if (prevParts != null) {
                                        for (int pi = 0; pi < prevParts.length(); pi++) {
                                            JSONObject pp = prevParts.optJSONObject(pi);
                                            if (pp != null && !pp.has("inlineData")) {
                                                rebuilt.put(pp);
                                            }
                                        }
                                    }
                                    for (int fi = 0; fi < fallbackVr.parts.length(); fi++) {
                                        rebuilt.put(fallbackVr.parts.opt(fi));
                                    }
                                    SESSION_HISTORY.put(lastIdx, new JSONObject()
                                            .put("role", "user").put("parts", rebuilt));
                                }
                            }
                            emitSystemNote(app, sessionId, "⚡ 已自动探测到当前主模型不支持直传图片，已无感降级为 `" + fallbackVr.tierNote + "` 重试。");
                            routeResp = AiRouterClient.generateWithFailover(
                                    app, baseUrl, apiKey, preferredModel, thinkLevel, modeDesc,
                                    themeJson, SESSION_HISTORY, sensitive, text, stepGuard);
                        } else if ("audio".equals(ume.modality) && hasAudio) {
                            String transcribed = UniversalVoiceEngine.transcribeWavBytesBestEffort(app, audioWavBytes);
                            if (transcribed != null && !transcribed.trim().isEmpty()) {
                                String cleanVoice = transcribed.trim();
                                synchronized (CommandCoordinator.class) {
                                    int lastIdx = SESSION_HISTORY.length() - 1;
                                    if (lastIdx >= 0) {
                                        SESSION_HISTORY.put(lastIdx, new JSONObject().put("role", "user")
                                                .put("parts", new JSONArray().put(new JSONObject().put("text", cleanVoice))));
                                    }
                                }
                                FastNluEngine.FastResult voiceFast = FastNluEngine.tryExecuteLocal(app, cleanVoice);
                                if (voiceFast.matched) {
                                    appendSingleTurnToHistory("model", "[⚡ 本地秒执行] " + voiceFast.badge + "：" + voiceFast.summary);
                                    OverlayHudManager.updateStatus(app, voiceFast.badge, voiceFast.summary);
                                    emitFastReflexHit(app, sessionId, voiceFast);
                                    maybeSpeakAndScheduleContinuousTurn(app, voiceFast.badge + "，" + voiceFast.summary, fromVoiceWake, false);
                                    break;
                                }
                                routeResp = AiRouterClient.generateWithFailover(
                                        app, baseUrl, apiKey, preferredModel, thinkLevel, modeDesc,
                                        themeJson, SESSION_HISTORY, sensitive, cleanVoice, stepGuard);
                            } else {
                                emitSystemNote(app, sessionId, "⚠ 当前模型不支持原生语音直听，且未配转写副手。亮屏请用输入法语音键，或在台面让大管家弹出配 Key 卡。");
                                break;
                            }
                        } else {
                            throw ume;
                        }
                    }

                    if (emergencyStopRequested) break;

                    if (routeResp.degraded) {
                        emitSystemNote(app, sessionId, "⚡ 主模型超时或繁忙，已自动切换至备用模型 `" + routeResp.actualModelUsed + "`");
                    }

                    JSONArray cands = routeResp.normalizedGeminiResponse.optJSONArray("candidates");
                    if (cands == null || cands.length() == 0) break;

                    JSONObject content = cands.getJSONObject(0).getJSONObject("content");
                    synchronized (CommandCoordinator.class) {
                        SESSION_HISTORY.put(content);
                    }

                    JSONArray parts = content.optJSONArray("parts");
                    List<JSONObject> calls = new ArrayList<>();
                    StringBuilder thoughts = new StringBuilder();
                    StringBuilder answers = new StringBuilder();

                    if (parts != null) {
                        for (int i = 0; i < parts.length(); i++) {
                            JSONObject p = parts.getJSONObject(i);
                            if (p.has("text")) {
                                if (p.optBoolean("thought", false)) thoughts.append(p.getString("text")).append("\n");
                                else answers.append(p.getString("text")).append("\n");
                            }
                            if (p.has("functionCall")) calls.add(p.getJSONObject("functionCall"));
                        }
                    }

                    String th = thoughts.toString().trim();
                    String an = answers.toString().trim();
                    if (!th.isEmpty()) emitThought(app, sessionId, th);
                    if (!an.isEmpty()) {
                        emittedAssistantReply = true;
                        lastAssistantReply = an;
                        emitAssistantMessage(app, sessionId, an, routeResp.actualModelUsed);
                        String plainPreview = an.replaceAll("[#*`]", "").trim();
                        OverlayHudManager.updateStatus(app, "✅ " + routeResp.actualModelUsed,
                                plainPreview.length() > 110 ? plainPreview.substring(0, 110) + "…" : plainPreview);
                        if (calls.isEmpty()) {
                            maybeSpeakAndScheduleContinuousTurn(app, plainPreview, fromVoiceWake, waitingHumanCheckpoint);
                        } else {
                            FeedbackController.speakIfAllowed(app, plainPreview, fromVoiceWake);
                        }
                    }

                    if (calls.isEmpty()) {
                        FeedbackController.pulseSuccessInteractiveOnly(app);
                        break;
                    }

                    JSONArray replyParts = new JSONArray();
                    List<String> toolVisuals = new ArrayList<>();
                    for (int cIdx = 0; cIdx < calls.size(); cIdx++) {
                        if (emergencyStopRequested) break;
                        JSONObject fc = calls.get(cIdx);
                        String callId = fc.optString("id", "call_" + stepGuard + "_" + cIdx);
                        String name = fc.getString("name");
                        JSONObject args = fc.optJSONObject("args");
                        if (args == null) args = new JSONObject();

                        String plainStep = describeToolInPlainChinese(name, args);
                        OverlayHudManager.updateStatus(app, plainStep, "第 " + stepGuard + " 步执行中");
                        String toolOut = executeSingleTool(app, sessionId, name, args, toolVisuals);
                        if (detectAndEmitCheckpointIfNeeded(app, sessionId, name, args, toolOut)) {
                            waitingHumanCheckpoint = true;
                        }

                        JSONObject fr = new JSONObject()
                                .put("id", callId)
                                .put("name", name)
                                .put("response", new JSONObject().put("output",
                                        toolOut.length() > 6000 ? toolOut.substring(0, 6000) + "\n...(截断)" : toolOut));
                        replyParts.put(new JSONObject().put("functionResponse", fr));
                    }

                    if (!toolVisuals.isEmpty()) {
                        String visualB64 = toolVisuals.get(0);
                        lastTurnImageB64 = visualB64;
                        android.app.Activity fg = activeSink != null ? activeSink.getHostActivity() : UiLayoutInspector.getForegroundActivity();
                        VisionGateway.VisionPartsResult vrTool = VisionGateway.buildMultimodalUserParts(
                                app,
                                fg,
                                "以上为分享视频链接自动抽取的 2×2 关键帧故事板/封面图，请结合 videoCaptions、isVideoNote 与摘要一并解读。",
                                visualB64);
                        for (int vi = 0; vi < vrTool.parts.length(); vi++) {
                            replyParts.put(vrTool.parts.opt(vi));
                        }
                    } else {
                        lastTurnImageB64 = null;
                    }

                    String midPulse = DualMemoryVault.drainTailPulseBlock();
                    if (!midPulse.isEmpty()) {
                        replyParts.put(new JSONObject().put("text", midPulse));
                    }
                    synchronized (CommandCoordinator.class) {
                        SESSION_HISTORY.put(new JSONObject().put("role", "user").put("parts", replyParts));
                    }
                }
                if (!emergencyStopRequested && !emittedAssistantReply) {
                    OverlayHudManager.updateStatus(app, "⚠ 执行未输出正文", "已达步骤上限或模型返回空结果");
                    emitSystemNote(app, sessionId, "⚠ 本轮执行已达到步骤上限或模型未返回正文，请查看上方工具记录或直接继续追问。");
                }
            } catch (Throwable e) {
                boolean canFailoverToExo = !bypassExoForThisTurn
                        && !emergencyStopRequested
                        && exoEnabled
                        && !"local_only".equals(routeMode)
                        && ConfigManager.isExoPaired(app);
                String exoFailNote = "";
                if (canFailoverToExo) {
                    try {
                        OverlayHudManager.updateStatus(app, "⚡ 正在切由电脑端接力...", text);
                        String exoPrompt = buildExoPromptWithAttachments(app, text, imageJpegB64, audioWavBytes, true);
                        String sessionTitle = resolveSessionTitleForDesktop(app, sessionId, text);
                        ExoRemoteClient.DelegateResult dr = ExoRemoteClient.delegatePromptToExo(
                                app, exoPrompt, forceEscalateMainBrain, sessionId, sessionTitle);
                        if (dr.accepted) {
                            String conciseReason = summarizeHumanErrorForFailover(e);
                            boolean hasAudioInput = audioWavBytes != null && audioWavBytes.length > 0;
                            boolean hasTranscriptOrArtifact = exoPrompt.contains("[由手机本地语音转写提供]")
                                    || exoPrompt.contains("artifactPath:")
                                    || exoPrompt.contains("previewUrl:")
                                    || exoPrompt.contains("artifactId:");
                            boolean appendAudioHint = hasAudioInput && !hasTranscriptOrArtifact;
                            String modelTag = formatExoModelTag(
                                    dr.tierUsed, forceEscalateMainBrain, dr.desktopModel, dr.desktopSessionScope);
                            if (dr.pending) {
                                String reqId = (dr.requestId != null && !dr.requestId.trim().isEmpty())
                                        ? dr.requestId.trim()
                                        : ("pending_" + UUID.randomUUID().toString());
                                PENDING_DESKTOP_TURNS.put(reqId, new PendingDesktopTurn(
                                        reqId, sessionId, exoPrompt, modelTag, fromVoiceWake,
                                        true, conciseReason, forceEscalateMainBrain, appendAudioHint));
                                handedOffPendingToDesktop = true;
                                HarnessSessionStore.updateStatus(app, sessionId, HarnessSessionStore.STATUS_RUNNING, null);
                                OverlayHudManager.updateStatus(app, "⏳ 电脑端接力思考中…", text);
                                emitSystemNote(app, sessionId,
                                        "⚡ 手机直连模型暂时受阻（" + conciseReason + "），⏳ 电脑端独立大脑正在思考，完成后会自动把完整回答送回本对话…");
                                ExoRemoteClient.watchPendingReplyAsync(app, reqId);
                                return;
                            }
                            String failoverReply = "⚡ 手机直连模型暂时受阻（" + conciseReason + "），已自动交由已连接的电脑端接力处理：\n\n"
                                    + (dr.replyMarkdown != null ? dr.replyMarkdown : "已完成");
                            if (appendAudioHint) {
                                failoverReply = failoverReply
                                        + "\n\n（本次录音未能先转为文字，如需语音操控电脑，建议点输入框使用讯飞/搜狗输入法语音键直接转文字）";
                            }
                            scrubBinaryInlineDataFromHistory();
                            appendSingleTurnToHistory("model", failoverReply);
                            OverlayHudManager.updateStatus(app, "✅ " + modelTag,
                                    failoverReply.length() > 100 ? failoverReply.substring(0, 100) + "…" : failoverReply);
                            emitAssistantMessage(app, sessionId, failoverReply, modelTag);
                            maybeSpeakAndScheduleContinuousTurn(app, failoverReply, fromVoiceWake, false);
                            return;
                        }
                        String rawReason = dr.replyMarkdown != null ? dr.replyMarkdown : "电脑端暂未受理";
                        SelfDiagnostics.log("EXO_FAILOVER", "accepted=false reason=" + rawReason);
                        exoFailNote = "\n\nℹ 同时尝试切由电脑端接力未成功：" + simplifyFailoverReason(rawReason);
                    } catch (Throwable exoErr) {
                        String rawReason = exoErr.getMessage() != null ? exoErr.getMessage() : exoErr.getClass().getSimpleName();
                        SelfDiagnostics.log("EXO_FAILOVER", "exception=" + rawReason);
                        exoFailNote = "\n\nℹ 同时尝试切由电脑端接力未成功：" + simplifyFailoverReason(rawReason);
                    }
                }
                String humanMsg = AiRouterClient.humanizeApiError(e);
                OverlayHudManager.updateStatus(app, "❌ 请求受阻", humanMsg);
                emitSystemNote(app, sessionId, "❌ " + humanMsg + exoFailNote);
            } finally {
                scrubBinaryInlineDataFromHistory();
                HarnessSessionStore.saveLlmHistory(app, sessionId, snapshotHistory());
                if (!waitingHumanCheckpoint && !handedOffPendingToDesktop) {
                    HarnessSessionStore.updateStatus(app, sessionId, HarnessSessionStore.STATUS_IDLE, null);
                }
                agentLoopRunning.set(false);
                PrivilegeSeedManager.forceDisableOwnAccessibility(app);
                if (!handedOffPendingToDesktop) {
                    UiSink s = activeSink;
                    if (s != null) s.onBusyStateChanged(false);
                }
            }
        }).start();
    }

    private static void scrubBinaryInlineDataFromHistory() {
        synchronized (CommandCoordinator.class) {
            for (int i = 0; i < SESSION_HISTORY.length(); i++) {
                JSONObject turn = SESSION_HISTORY.optJSONObject(i);
                if (turn == null) continue;
                JSONArray parts = turn.optJSONArray("parts");
                if (parts == null) continue;
                for (int p = 0; p < parts.length(); p++) {
                    JSONObject part = parts.optJSONObject(p);
                    if (part != null && part.has("inlineData")) {
                        try {
                            JSONObject inline = part.optJSONObject("inlineData");
                            String mime = inline != null ? inline.optString("mimeType", "media") : "media";
                            parts.put(p, new JSONObject().put("text", "[已处理的媒体附件: " + mime + "]"));
                        } catch (Throwable ignored) {}
                    }
                }
            }
        }
    }

    private static String describeToolInPlainChinese(String name, JSONObject args) {
        if ("inspect_self_diagnostics".equals(name)) {
            return "🩺 正在查看自身运行状态...";
        } else if ("inspect_ui_layout".equals(name)) {
            return "📐 正在零流量自检界面排版与裁切...";
        } else if ("probe_model_capabilities".equals(name)) {
            return "🔬 正在实测模型接口与多模态能力...";
        } else if ("request_credential_card".equals(name)) {
            return "🔐 正在为您弹出本地安全配置卡...";
        } else if ("launch_companion_ai".equals(name)) {
            return "📞 正在拉起第三方协同 AI 应用...";
        } else if ("install_apk_update".equals(name)) {
            return "📦 正在校验证书并准备无损覆盖安装...";
        } else if ("record_asset_route".equals(name)) {
            return "🧠 正在把学到的捷径写回本机资产卡...";
        } else if ("manage_pocket_ledger".equals(name) || "manage_memory_vault".equals(name)) {
            return "📒 正在整理本地记忆与待办...";
        } else if ("notif_quick_reply".equals(name)) {
            return "💬 正在处理通知快捷消息...";
        } else if ("update_config".equals(name) || "update_theme".equals(name)) {
            return "⚙ 正在实时调整外骨骼配置...";
        } else if ("query_ui_tree".equals(name) || "ui_action_batch".equals(name)) {
            return "👁 正在按步骤协同操作屏幕...";
        } else if ("read_share_link".equals(name)) {
            return "🔗 正在解析并读取分享链接内容...";
        } else if ("bg_app_session".equals(name)) {
            return "📱 正在后台隐身副屏操作应用...";
        } else if ("run_shell".equals(name)) {
            String cmd = args != null ? args.optString("command", "") : "";
            if (cmd.contains("dumpsys") || cmd.contains("getprop")) {
                return "🔍 正在读取系统真实状态...";
            }
            return "⚡ 正在调用系统底层执行命令...";
        } else if ("delegate_stock_assistant".equals(name) || "invoke_oem_capability".equals(name)) {
            return "🤖 正在调度原厂高权限组件协同处理...";
        } else if ("launch_app_freeform".equals(name)) {
            return "🪟 正在用并行小窗打开目标应用...";
        } else if ("manage_shizuku_hub".equals(name)) {
            return "🔌 正在管理内置高权限共享...";
        } else if ("exo_remote".equals(name)) {
            return "🖥 正在连接桌面外骨骼协同执行...";
        }
        return "🤖 大管家正在处理...";
    }

    private static String executeSingleTool(Context app, String sessionId, String name, JSONObject args) {
        return executeSingleTool(app, sessionId, name, args, null);
    }

    private static String executeSingleTool(
            Context app, String sessionId, String name, JSONObject args, List<String> toolVisualsOut) {
        UiSink sink = activeSink;
        try {
            if ("inspect_self_diagnostics".equals(name)) {
                if (args.optBoolean("refresh_assets", false)) {
                    DeviceAssetCard.rescanAndPersist(app);
                    DeviceAssetCard.resetFrozenSessionCache();
                }
                String out = SelfDiagnostics.runFullSelfInspection(app).toString(2);
                emitToolAudit(app, sessionId, true, "🩺 自检当前权限与运行日志", out);
                return out;
            }

            if ("inspect_ui_layout".equals(name)) {
                android.app.Activity fg = sink != null ? sink.getHostActivity() : UiLayoutInspector.getForegroundActivity();
                String out = UiLayoutInspector.inspectCurrentActivityJson(fg).toString(2);
                emitToolAudit(app, sessionId, true, "📐 界面排版自检", out);
                return out;
            }

            if ("probe_model_capabilities".equals(name)) {
                String slot = args.optString("slot", "primary");
                boolean fetchModels = args.optBoolean("fetch_models", false);
                JSONObject res = "status".equalsIgnoreCase(slot)
                        ? ModelProfileManager.buildPublicSummaryJson(app)
                        : ModelProfileManager.probeCapabilities(app, slot);
                if (fetchModels) {
                    String targetSlot = "helper".equals(slot) ? "helper" : "primary";
                    JSONObject sObj = ModelProfileManager.getSlot(app, targetSlot);
                    String bUrl = sObj.optString("baseUrl", "");
                    String proto = sObj.optString("wireProtocol", ModelProfileManager.PROTO_OPENAI);
                    String k = ModelProfileManager.getApiKeyForSlot(app, targetSlot);
                    try {
                        List<String> remote = ModelProfileManager.fetchRemoteModels(app, bUrl, k, proto);
                        JSONArray arr = new JSONArray();
                        for (int i = 0; i < Math.min(30, remote.size()); i++) arr.put(remote.get(i));
                        res.put("remoteModels", arr);
                    } catch (Throwable fe) {
                        res.put("fetchModelsError", fe.getMessage());
                    }
                }
                String out = res.toString(2);
                emitToolAudit(app, sessionId, true, "🔬 模型能力实测 [" + slot + "]", out);
                return out;
            }

            if ("request_credential_card".equals(name)) {
                String slot = args.optString("slot", "primary");
                String title = args.optString("title", "配置模型凭证");
                String preset = args.optString("preset_provider", "doubao");
                String reason = args.optString("reason", "本地安全填写 API 信息");
                String out = sink != null
                        ? sink.requestCredentialCard(slot, title, preset, reason)
                        : "当前无交互界面，请打开 ShellMind 主台面进行本地配置。";
                emitToolAudit(app, sessionId, true, "🔐 本地安全配置卡 [" + slot + "]", out);
                return out;
            }

            if ("launch_companion_ai".equals(name)) {
                String appOrPkg = args.optString("app_or_pkg", "");
                String kw = args.optString("feature_keyword", "");
                boolean ff = args.optBoolean("freeform", false);
                String out = OemPrivilegeDiscovery.launchCompanionAi(app, appOrPkg, kw, ff);
                emitToolAudit(app, sessionId, out.startsWith("✅"), "📞 协同 AI [" + appOrPkg + "]", out);
                return out;
            }

            if ("install_apk_update".equals(name)) {
                String apkPath = args.optString("apk_path", "").trim();
                java.io.File apkFile = new java.io.File(apkPath);
                if (apkPath.isEmpty() || !apkFile.exists()) {
                    return "❌ 更新失败：APK 文件不存在 (" + apkPath + ")";
                }
                String canonical = apkFile.getCanonicalPath();
                if (!canonical.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")
                        || canonical.indexOf('\n') >= 0 || canonical.indexOf('\r') >= 0 || canonical.indexOf('\0') >= 0) {
                    return "❌ 安全拦截：非法的 APK 文件路径";
                }
                String sigCheck = verifySameSignature(app, canonical);
                if (sigCheck != null) {
                    emitToolAudit(app, sessionId, false, "📦 签名校验拦截", sigCheck);
                    return sigCheck;
                }
                String cmd = "pm install -r " + PrivilegeExecutor.shQuote(canonical);
                boolean approved = sink != null && sink.requestHighRiskApproval(
                        "同签名覆盖更新 ShellMind（保留全部配置、记忆与系统授权）",
                        cmd,
                        "覆盖安装 " + apkFile.getName());
                String out = approved
                        ? PrivilegeExecutor.execute(PrivilegeExecutor.detectBestMode(), cmd)
                        : "已取消覆盖更新。";
                emitToolAudit(app, sessionId, approved, "📦 APK 覆盖更新", out);
                return out;
            }

            if ("update_theme".equals(name)) {
                ThemeManager updated = ThemeManager.applyPatchAndSave(app, args);
                if (sink != null) sink.onThemeUpdated();
                emitToolAudit(app, sessionId, true, "🎨 热换肤 [" + updated.name + "]", updated.toJsonString());
                return "主题已实时生效: " + updated.toJson().toString();
            }

            if ("read_share_link".equals(name)) {
                String textOrUrl = args.optString("text_or_url", args.optString("url", ""));
                JSONObject res = ShareLinkResolver.resolveAndSummarize(textOrUrl);
                String storyboardB64 = res.optString("storyboardJpegB64", "").trim();
                String coverB64 = res.optString("coverJpegB64", "").trim();
                String visualB64 = !storyboardB64.isEmpty() ? storyboardB64 : coverB64;
                String visualKind = !storyboardB64.isEmpty() ? "storyboard" : (!coverB64.isEmpty() ? "cover" : "");
                res.remove("storyboardJpegB64");
                res.remove("coverJpegB64");
                if (!storyboardB64.isEmpty()) res.put("hasStoryboard", true);
                if (!coverB64.isEmpty()) res.put("hasCover", true);
                if (!visualKind.isEmpty()) res.put("visualKind", visualKind);
                if (!visualB64.isEmpty()) {
                    if (toolVisualsOut != null) {
                        toolVisualsOut.add(visualB64);
                    }
                    if (ConfigManager.isExoPaired(app)) {
                        String titleNote = res.optString("title", "分享视频关键帧");
                        JSONObject art = ExoRemoteClient.uploadMobileArtifact(
                                app,
                                visualB64,
                                "image/jpeg",
                                "share_" + visualKind + "_" + System.currentTimeMillis() + ".jpg",
                                titleNote);
                        if (art != null) res.put("exoArtifact", art);
                    }
                }
                String out = res.toString();
                emitToolAudit(app, sessionId, true, "🔗 解析分享链接", out);
                return out;
            }

            if ("update_config".equals(name)) {
                JSONObject patch = mergeConfigPatchArgs(args);
                String out = ConfigManager.applyConfigPatch(app, patch);
                if (sink != null) sink.onConfigUpdated();
                emitToolAudit(app, sessionId, true, "⚙ 热修改配置", out);
                return "配置已实时生效: " + out;
            }

            if ("bg_app_session".equals(name)) {
                String op = args.optString("op", "bg_snapshot");
                JSONObject bgArgs = mergeBgSessionArgs(args);
                String out = BgVirtualDisplayManager.executeMobileOp(app, op, bgArgs).toString();
                emitToolAudit(app, sessionId, true, "📱 隐身副屏 [" + op + "]", out);
                return out;
            }

            if ("query_ui_tree".equals(name)) {
                int maxNodes = args.optInt("max_nodes", 50);
                ShellMindAccessibilityService.SemanticDump dump =
                        PrivilegeSeedManager.withAccessibilityPulse(app, 850, svc -> svc.dumpSemanticTree(maxNodes));
                String out = dump.toJson().toString();
                emitToolAudit(app, sessionId, true, "👁 临时读屏 (" + dump.packageName + ")", out);
                return out;
            }

            if ("ui_action_batch".equals(name)) {
                String expectedPkg = args.optString("expected_package", "").trim();
                JSONArray steps = resolveForegroundUiSteps(args);
                String out = PrivilegeSeedManager.withAccessibilityPulse(app, 1000, svc -> {
                    StringBuilder log = new StringBuilder();
                    for (int i = 0; i < steps.length() && !emergencyStopRequested; i++) {
                        JSONObject st = steps.getJSONObject(i);
                        String op = st.optString("op", "");
                        String sensitiveReason = svc.scanSensitiveAcrossAllWindows();
                        if (sensitiveReason != null) {
                            log.append("Step ").append(i + 1).append(" 检测到敏感界面（").append(sensitiveReason)
                                    .append("），已安全停机并交由用户本人操作。\n");
                            break;
                        }
                        if (!expectedPkg.isEmpty()) {
                            ShellMindAccessibilityService.SemanticDump check = svc.dumpSemanticTree(10);
                            if (check.sensitive) {
                                log.append("Step ").append(i + 1).append(" 检测到敏感界面，已安全停机。\n");
                                break;
                            }
                            if (!check.packageName.isEmpty() && !check.packageName.equals(expectedPkg)) {
                                log.append("Step ").append(i + 1).append(" 窗口跳变为 ").append(check.packageName)
                                        .append(" (!=").append(expectedPkg).append(")，已中止剩余步骤重新对齐。\n");
                                break;
                            }
                        }
                        String stepTag = "批处理 " + (i + 1) + "/" + steps.length();
                        boolean ok = true;
                        if ("click_text".equals(op)) {
                            ok = svc.clickNodeByText(st.optString("target"), stepTag);
                        } else if ("click_xy".equals(op)) {
                            ok = svc.dispatchTap(st.optInt("x"), st.optInt("y"), null, "坐标点击", stepTag);
                        } else if ("paste_text".equals(op)) {
                            String txt = st.optString("target", st.optString("text", ""));
                            ok = svc.inputTextIntoEditable(txt);
                            if (!ok) PrivilegeSeedManager.pasteTextZeroFlicker(app, txt);
                            ok = true;
                        } else if ("back".equals(op)) {
                            ok = svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
                        } else if ("home".equals(op)) {
                            ok = svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
                        } else if ("wait".equals(op)) {
                            Thread.sleep(Math.min(3000, Math.max(100, st.optInt("ms", 400))));
                        }
                        log.append("Step ").append(i + 1).append(" [").append(op).append("]: ").append(ok ? "OK" : "MISS").append('\n');
                        Thread.sleep(260);
                    }
                    return log.toString();
                });
                emitToolAudit(app, sessionId, true, "⚡ 批量 UI 步进 (" + steps.length() + "步)", out);
                return out;
            }

            if ("invoke_oem_capability".equals(name)) {
                String role = args.optString("role", OemPrivilegeDiscovery.ROLE_AGENT_GUI);
                String payload = args.optString("payload_text", "");
                String out = OemPrivilegeDiscovery.invokeByRole(app, role, payload);
                emitToolAudit(app, sessionId, out.startsWith("✅"), "🤖 OEM 特权调度 [" + role + "]", out);
                return out;
            }

            if ("launch_app_freeform".equals(name)) {
                String target = args.optString("package_or_component", "");
                String preset = args.optString("bounds_preset", "center");
                String out = ParallelWindowRunner.launchFreeform(app, target, preset);
                emitToolAudit(app, sessionId, out.startsWith("✅"), "🪟 并行小窗 [" + target + "]", out);
                return out;
            }

            if ("manage_shizuku_hub".equals(name)) {
                String act = args.optString("action", "status");
                String targetPkg = args.optString("target_pkg", "").trim();
                String out;
                if ("boot_cmd".equalsIgnoreCase(act)) {
                    out = ShizukuCompatHub.buildAppProcessBootCommand(app);
                } else if ("allow_client".equalsIgnoreCase(act) && !targetPkg.isEmpty()) {
                    ShizukuCompatHub.setClientAllowed(app, targetPkg, true);
                    out = "✅ 已将 `" + targetPkg + "` 加入内置权限共享白名单。";
                } else if ("revoke_client".equalsIgnoreCase(act) && !targetPkg.isEmpty()) {
                    ShizukuCompatHub.setClientAllowed(app, targetPkg, false);
                    out = "🛡 已撤销 `" + targetPkg + "` 的内置权限共享白名单。";
                } else {
                    boolean alive = ShizukuCompatHub.isHubAlive();
                    java.util.List<ShizukuCompatHub.ClientAppInfo> clients = ShizukuCompatHub.scanShizukuClientApps(app);
                    StringBuilder sb = new StringBuilder();
                    sb.append("hub_alive=").append(alive)
                            .append(", mode=").append(PrivilegeExecutor.detectBestMode().name())
                            .append(", clients=").append(clients.size()).append("\n");
                    for (ShizukuCompatHub.ClientAppInfo c : clients) {
                        sb.append("- ").append(c.label).append(" (").append(c.packageName)
                                .append("): allowed=").append(c.allowed).append('\n');
                    }
                    out = sb.toString();
                }
                emitToolAudit(app, sessionId, true, "🔌 内置权限共享 [" + act + "]", out);
                return out;
            }

            if ("delegate_stock_assistant".equals(name)) {
                String atomic = args.optString("atomic_command", "");
                String out = StockAssistantScaffold.delegateAndSupervise(app, atomic);
                emitToolAudit(app, sessionId, true, "🤖 委派原厂助手: " + atomic, out);
                return out;
            }

            if ("record_asset_route".equals(name)) {
                String k = args.optString("intent_key");
                String spec = args.optString("action_spec");
                String note = args.optString("note");
                DeviceAssetCard.writebackVerifiedRoute(app, k, spec, note);
                emitToolAudit(app, sessionId, true, "🗂 写回本机资产卡: " + k, spec);
                return "已持久化写回本机资产卡: " + k + " -> " + spec;
            }

            if ("manage_pocket_ledger".equals(name)) {
                String act = args.optString("action", "list");
                String out;
                if ("add".equalsIgnoreCase(act)) {
                    JSONObject item = DualMemoryVault.addPocketItem(app, "errand",
                            args.optString("topic", "临时事项"),
                            args.optString("note", ""),
                            args.optInt("ttl_hours", 24));
                    out = "已记入临时待办: " + item.toString();
                } else if ("done".equalsIgnoreCase(act)) {
                    boolean ok = DualMemoryVault.markPocketDone(app, args.optString("topic"));
                    out = ok ? "已划掉完成事项" : "未找到匹配的活跃待办事项";
                } else {
                    out = DualMemoryVault.loadPocketItems(app, true).toString(2);
                }
                emitToolAudit(app, sessionId, true, "📒 临时待办 [" + act + "]", out);
                return out;
            }

            if ("manage_memory_vault".equals(name)) {
                String act = args.optString("action", "search");
                String qt = args.optString("query_or_title", "");
                String out;
                if ("remember".equalsIgnoreCase(act)) {
                    out = DualMemoryVault.appendDreamingMemory(app, "correction", qt,
                            args.optString("body", qt), args.optBoolean("pin_to_user_md", true));
                } else {
                    out = DualMemoryVault.searchMemoryFts(app, qt, 8).toString(2);
                }
                emitToolAudit(app, sessionId, true, "🧠 长期记忆库 [" + act + "]", out);
                return out;
            }

            if ("notif_quick_reply".equals(name)) {
                String act = args.optString("action", "list");
                String out = "reply".equalsIgnoreCase(act)
                        ? ShellMindNotificationService.replyDirect(app, args.optString("target"), args.optString("message"))
                        : ShellMindNotificationService.getRecentNotificationsJson().toString(2);
                emitToolAudit(app, sessionId, true, "💬 通知快回 [" + act + "]", out);
                return out;
            }

            if ("exo_remote".equals(name)) {
                String act = args.optString("action", "state");
                String out;
                if ("decide".equalsIgnoreCase(act)) {
                    out = ExoRemoteClient.decideQuestion(app,
                            args.optString("question_id"), args.optInt("option_index", 1));
                } else if ("command".equalsIgnoreCase(act)) {
                    out = ExoRemoteClient.sendRemoteCommand(
                            app,
                            args.optString("command"),
                            args.optString("context_mode", "life"),
                            args.optString("tier", "auto"),
                            null);
                } else if ("dialogue_send".equalsIgnoreCase(act)) {
                    String msg = args.optString("message", args.optString("command", ""));
                    out = ExoRemoteClient.sendRoleDialogue(
                            app,
                            args.optString("target", ""),
                            msg,
                            args.optString("ticket_id", ""),
                            args.optBoolean("urgent", false)
                    ).toString(2);
                } else if ("dialogue_list".equalsIgnoreCase(act)) {
                    out = ExoRemoteClient.fetchRoleDialogue(
                            app,
                            args.optString("target", ""),
                            args.optString("ticket_id", ""),
                            args.optInt("limit", 30)
                    ).toString(2);
                } else if ("artifact_upload".equalsIgnoreCase(act)) {
                    String b64 = args.optString("image_b64", "").trim();
                    if (b64.isEmpty()) {
                        int activeDid = PrivilegeExecutor.getActiveBgDisplayId();
                        if (activeDid > 0) {
                            PrivilegeExecutor.ensureBgDisplay(720, 1600, 320);
                            b64 = PrivilegeExecutor.captureBgDisplayJpegBase64(1080, 78);
                        }
                    }
                    if (b64 == null || b64.trim().isEmpty()) {
                        out = new JSONObject()
                                .put("ok", false)
                                .put("error", "no_image_or_active_bg_display")
                                .put("message", "未提供 image_b64 且当前没有活跃后台副屏画面，请先启动后台副屏或传入图片")
                                .toString(2);
                    } else {
                        String label = args.optString("label", "");
                        String ticketId = args.optString("ticket_id", args.optString("ticketId", ""));
                        String note = args.optString("note", "");
                        out = ExoRemoteClient.uploadMobileArtifact(
                                app, b64, label, ticketId, note, null).toString(2);
                    }
                } else {
                    ExoRemoteClient.ProbeStatus ps = ExoRemoteClient.probeAndFetchState(app, false);
                    out = ps.message + (ps.statePayload != null ? ("\n" + ps.statePayload.toString()) : "");
                }
                emitToolAudit(app, sessionId, true, "🖥 桌面外骨骼 [" + act + "]", out);
                return out;
            }

            if ("run_shell".equals(name)) {
                String purpose = args.optString("purpose", "执行命令");
                String cmd = args.optString("command", "");
                String change = args.optString("expected_change", "无写入改动");
                boolean risky = PrivilegeExecutor.isHighRisk(cmd);
                boolean approved = !risky || (sink != null && sink.requestHighRiskApproval(purpose, cmd, change));
                String out = approved
                        ? PrivilegeExecutor.execute(PrivilegeExecutor.detectBestMode(), cmd)
                        : "高危命令已被拦截（需机主在界面当面确认）。";
                emitToolAudit(app, sessionId, approved, cmd, out);
                return out;
            }

            String errJson = buildUnknownToolJson(name);
            emitToolAudit(app, sessionId, false, "❓ 未知工具 [" + name + "]", errJson);
            return errJson;
        } catch (Throwable t) {
            return "工具执行错误 (" + name + "): " + t.getMessage();
        }
    }

    private static boolean detectAndEmitCheckpointIfNeeded(
            Context app,
            String sessionId,
            String toolName,
            JSONObject args,
            String toolOut
    ) {
        if (toolOut == null || toolOut.isEmpty()) return false;
        if ("inspect_self_diagnostics".equals(toolName)
                || "inspect_ui_layout".equals(toolName)
                || "probe_model_capabilities".equals(toolName)
                || "manage_memory_vault".equals(toolName)
                || "manage_pocket_ledger".equals(toolName)
                || "update_config".equals(toolName)
                || "update_theme".equals(toolName)
                || "record_asset_route".equals(toolName)
                || "request_credential_card".equals(toolName)
                || "read_share_link".equals(toolName)) {
            return false;
        }

        String op = args != null ? args.optString("op", "") : "";
        boolean isHandoffOp = "bg_app_session".equals(toolName)
                && op.toLowerCase(java.util.Locale.ROOT).contains("handoff");
        String lowerOut = toolOut.toLowerCase(java.util.Locale.ROOT);
        boolean hasHandoffText = lowerOut.contains("handoff");

        String pkg = "";
        String reason = "";
        boolean triggered = false;

        if (toolOut.trim().startsWith("{")) {
            try {
                JSONObject res = new JSONObject(toolOut);
                String guardState = res.optString("guardState", "");
                boolean handedOff = res.optBoolean("handedOff", false);
                boolean loginOrCaptcha = res.optBoolean("loginOrCaptchaHint", false);
                boolean okFlag = res.optBoolean("ok", true);
                boolean stalled = res.optBoolean("stalled", false) || !okFlag || "captcha_or_login".equals(guardState);

                triggered = isHandoffOp
                        || handedOff
                        || "payment_blocked".equals(guardState)
                        || (loginOrCaptcha && (stalled || hasHandoffText))
                        || ("bg_app_session".equals(toolName) && hasHandoffText);

                if (triggered) {
                    pkg = firstNonEmptyStr(
                            res.optString("pkg", ""),
                            res.optString("package", ""),
                            res.optString("packageName", ""),
                            args != null ? args.optString("pkg", "") : "",
                            args != null ? args.optString("package", "") : "",
                            args != null ? args.optString("packageName", "") : "",
                            args != null ? args.optString("app", "") : ""
                    );
                    reason = firstNonEmptyStr(
                            res.optString("reason", ""),
                            res.optString("message", ""),
                            args != null ? args.optString("reason", "") : ""
                    );
                }
            } catch (Throwable ignored) {}
        } else if (isHandoffOp || hasHandoffText) {
            triggered = true;
            if (args != null) {
                pkg = firstNonEmptyStr(
                        args.optString("pkg", ""),
                        args.optString("package", ""),
                        args.optString("packageName", ""),
                        args.optString("app", "")
                );
                reason = args.optString("reason", "");
            }
            if (reason.isEmpty()) reason = toolOut;
        }

        if (!triggered) return false;
        if (reason.trim().isEmpty()) {
            reason = "遇到登录、验证或最终确认支付界面，请顺手处理后点下方按钮继续";
        }
        String resumePrompt = "我已在小窗处理完登录/验证，请继续刚才的后台任务";
        try {
            JSONObject cp = new JSONObject();
            cp.put("pkg", pkg);
            cp.put("reason", reason);
            cp.put("resumePrompt", resumePrompt);
            emitCheckpoint(app, sessionId, pkg, reason, resumePrompt, cp);
        } catch (Throwable ignored) {}
        return true;
    }

    private static String summarizeHumanErrorForFailover(Throwable err) {
        String h = AiRouterClient.humanizeApiError(err);
        if (h == null) return "连接受阻";
        String clean = h.replace("\r", " ").replace("\n", " ").trim();
        while (clean.endsWith("。") || clean.endsWith(".")) {
            clean = clean.substring(0, clean.length() - 1).trim();
        }
        return clean.isEmpty() ? "连接受阻" : clean;
    }

    private static String simplifyFailoverReason(String raw) {
        if (raw == null) return "电脑端连接不可用";
        String s = raw.replace("❌", "").replace("⚠", "").trim();
        int braceIdx = s.indexOf('{');
        if (braceIdx >= 0) {
            s = s.substring(0, braceIdx).trim();
        }
        s = s.replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) return "电脑端连接不可用";
        if (s.length() > 72) {
            return s.substring(0, 71) + "…";
        }
        return s;
    }

    private static String buildExoPromptWithAttachments(
            Context app, String text, String imageJpegB64, byte[] audioWavBytes) {
        return buildExoPromptWithAttachments(app, text, imageJpegB64, audioWavBytes, false);
    }

    private static String buildExoPromptWithAttachments(
            Context app, String text, String imageJpegB64, byte[] audioWavBytes, boolean skipLocalModelAsr) {
        String exoPrompt = text != null ? text : "";
        boolean hasImage = imageJpegB64 != null && !imageJpegB64.isEmpty();
        boolean hasAudio = audioWavBytes != null && audioWavBytes.length > 0;
        if (hasAudio) {
            if (!skipLocalModelAsr) {
                String voiceText = "";
                try {
                    voiceText = UniversalVoiceEngine.transcribeWavBytesBestEffort(app, audioWavBytes);
                } catch (Throwable ignored) {}
                if (voiceText != null && !voiceText.trim().isEmpty()) {
                    return voiceText.trim() + " [由手机本地语音转写提供]";
                }
            }
            long ts = System.currentTimeMillis();
            String wavB64 = android.util.Base64.encodeToString(
                    audioWavBytes, android.util.Base64.NO_WRAP);
            JSONObject art = ExoRemoteClient.uploadMobileArtifact(
                    app, wavB64, "audio/wav", "voice_" + ts + ".wav", "语音指令");
            return appendArtifactReference(
                    exoPrompt,
                    art,
                    "手机已上传语音 WAV 音频（本地未配转写模型），请电脑端先听取/转写该语音指令并直接执行与回复");
        }
        if (hasImage) {
            long ts = System.currentTimeMillis();
            JSONObject art = ExoRemoteClient.uploadMobileArtifact(
                    app, imageJpegB64, "image/jpeg", "chat_" + ts + ".jpg", exoPrompt);
            return appendArtifactReference(
                    exoPrompt,
                    art,
                    "手机已上传聊天图片附件，请结合图片内容与文字指令一并处理");
        }
        return exoPrompt;
    }

    static String appendArtifactReference(String basePrompt, JSONObject art, String instruction) {
        StringBuilder sb = new StringBuilder();
        if (basePrompt != null && !basePrompt.trim().isEmpty()) {
            sb.append(basePrompt.trim());
        }
        if (instruction != null && !instruction.trim().isEmpty()) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append("[").append(instruction.trim()).append("]");
        }
        if (art != null && art.optBoolean("ok", false)) {
            String artifactPath = firstNonEmptyStr(
                    art.optString("artifactPath", ""),
                    art.optString("path", ""),
                    art.optString("entryFile", ""),
                    art.optString("imageFile", ""),
                    art.optString("audioFile", ""));
            String previewUrl = firstNonEmptyStr(
                    art.optString("previewUrl", ""),
                    art.optString("url", ""));
            String artifactId = firstNonEmptyStr(
                    art.optString("id", ""),
                    art.optString("assetId", ""));
            if (!artifactPath.isEmpty()) sb.append("\nartifactPath: ").append(artifactPath);
            if (!previewUrl.isEmpty()) sb.append("\npreviewUrl: ").append(previewUrl);
            if (!artifactId.isEmpty()) sb.append("\nartifactId: ").append(artifactId);
        } else if (art != null) {
            String err = art.optString("error", "").trim();
            if (!err.isEmpty()) {
                sb.append("\n[媒体上传异常: ").append(err).append("]");
            }
        }
        return sb.toString();
    }

    static String formatExoModelTag(String tierUsed, boolean forceEscalateMainBrain) {
        String t = tierUsed != null ? tierUsed.trim().toLowerCase(java.util.Locale.ROOT) : "";
        if (forceEscalateMainBrain || "l3_main".equals(t) || "l3".equals(t) || "main".equals(t)) {
            return "桌面外骨骼 · 主脑";
        }
        if ("errand_no_qa".equals(t) || "l2_hydrogen".equals(t) || "l2".equals(t) || "errand".equals(t)) {
            return "桌面外骨骼 · 快查";
        }
        if ("l1_web".equals(t) || "l1".equals(t) || "web".equals(t)) {
            return "桌面外骨骼 · 免费草稿";
        }
        return "桌面外骨骼 · 智能分级";
    }

    static String formatExoModelTag(
            String tierUsed, boolean forceEscalateMainBrain, String model, String sessionScope) {
        String cleanModel = model != null ? model.trim() : "";
        String cleanScope = sessionScope != null ? sessionScope.trim() : "";
        if ("life".equalsIgnoreCase(cleanScope)) {
            return !cleanModel.isEmpty() ? ("电脑独立大脑 · " + cleanModel) : "电脑独立大脑";
        }
        if (!cleanModel.isEmpty()) {
            return "桌面外骨骼 · " + cleanModel;
        }
        return formatExoModelTag(tierUsed, forceEscalateMainBrain);
    }

    private static String resolveSessionTitleForDesktop(Context app, String sessionId, String fallbackText) {
        if (app != null && sessionId != null && !sessionId.trim().isEmpty()) {
            HarnessSessionStore.SessionMeta meta = HarnessSessionStore.getSessionMeta(app, sessionId);
            if (meta != null && meta.title != null && !meta.title.trim().isEmpty()
                    && !HarnessSessionStore.isPlaceholderTitle(meta.title)) {
                return meta.title.trim();
            }
        }
        if (fallbackText != null && !fallbackText.trim().isEmpty()) {
            String derived = HarnessSessionStore.deriveAutoTitle(fallbackText);
            if (!derived.isEmpty()) return derived;
            String trimmed = fallbackText.trim().replaceAll("\\s+", " ");
            return trimmed.length() > 24 ? (trimmed.substring(0, 24) + "…") : trimmed;
        }
        return HarnessSessionStore.DEFAULT_SESSION_TITLE;
    }

    public static void onDesktopProgress(
            Context ctx,
            String requestId,
            String mobileSessionId,
            String stepText,
            boolean backgroundAppActive,
            String appName
    ) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        String cleanReqId = requestId != null ? requestId.trim() : "";
        String cleanStep = stepText != null ? stepText.trim() : "";
        String cleanApp = appName != null ? appName.trim() : "";
        if (cleanStep.isEmpty() && !backgroundAppActive) return;

        if (backgroundAppActive) {
            String hudDetail = !cleanStep.isEmpty()
                    ? cleanStep
                    : (!cleanApp.isEmpty() ? ("正在后台副屏操作 " + cleanApp) : "不影响当前屏幕");
            OverlayHudManager.updateStatus(app, "🖥 电脑正在后台副屏帮你查信息（不影响当前屏幕）", hudDetail);
        } else {
            OverlayHudManager.updateStatus(app, "⏳ 电脑端执行中", cleanStep);
        }

        PendingDesktopTurn pending = !cleanReqId.isEmpty() ? PENDING_DESKTOP_TURNS.get(cleanReqId) : null;
        String targetSid = (pending != null && pending.sessionId != null && !pending.sessionId.trim().isEmpty())
                ? pending.sessionId.trim()
                : (mobileSessionId != null ? mobileSessionId.trim() : "");
        String activeSid = HarnessSessionStore.getActiveSessionId(app);
        UiSink sink = activeSink;
        if (sink != null && (targetSid.isEmpty() || targetSid.equals(activeSid))) {
            sink.onDesktopProgressUpdate(cleanReqId, cleanStep, backgroundAppActive, cleanApp);
        }
    }

    public static void onDesktopAsyncReply(
            Context ctx,
            String requestId,
            String mobileSessionId,
            boolean ok,
            String reply,
            String model,
            String tier,
            String sessionScope,
            String error
    ) {
        onDesktopAsyncReply(
                ctx, requestId, mobileSessionId, ok, reply, model, tier, sessionScope, error,
                "", "", "", "", "");
    }

    public static void onDesktopAsyncReply(
            Context ctx,
            String requestId,
            String mobileSessionId,
            boolean ok,
            String reply,
            String model,
            String tier,
            String sessionScope,
            String error,
            String failureKind,
            String stepReached,
            String humanReason,
            String handoffPackage,
            String approvalId
    ) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        String cleanReqId = requestId != null ? requestId.trim() : "";
        if (cleanReqId.isEmpty()) {
            cleanReqId = "anon_" + UUID.randomUUID().toString();
        }
        synchronized (DELIVERED_REQUEST_IDS) {
            if (!DELIVERED_REQUEST_IDS.add(cleanReqId)) {
                return;
            }
            while (DELIVERED_REQUEST_IDS.size() > MAX_DELIVERED_REQUEST_IDS) {
                Iterator<String> it = DELIVERED_REQUEST_IDS.iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove();
                } else {
                    break;
                }
            }
        }

        PendingDesktopTurn pending = PENDING_DESKTOP_TURNS.remove(cleanReqId);
        String cleanMobileSid = mobileSessionId != null ? mobileSessionId.trim() : "";
        String targetSid;
        if (pending != null && pending.sessionId != null && !pending.sessionId.trim().isEmpty()) {
            targetSid = pending.sessionId.trim();
        } else if (!cleanMobileSid.isEmpty()) {
            targetSid = cleanMobileSid;
        } else {
            targetSid = HarnessSessionStore.ensureActiveSession(app).id;
        }

        String modelTag = formatExoModelTag(
                tier,
                pending != null && pending.escalateToMainBrain,
                model,
                sessionScope);
        String rawReply = reply != null ? reply.trim() : "";
        String cleanErr = error != null ? error.trim() : "";
        String cleanFailureKind = failureKind != null ? failureKind.trim() : "";
        String cleanStepReached = stepReached != null ? stepReached.trim() : "";
        String cleanHumanReason = humanReason != null ? humanReason.trim() : "";
        String cleanHandoffPkg = handoffPackage != null ? handoffPackage.trim() : "";
        String cleanApprovalId = approvalId != null ? approvalId.trim() : "";

        boolean isStructuredFailure = !ok || !cleanFailureKind.isEmpty() || !cleanApprovalId.isEmpty();
        String activeSid = HarnessSessionStore.getActiveSessionId(app);
        UiSink sink = activeSink;

        if (isStructuredFailure) {
            String resolvedReason = firstNonEmptyStr(
                    cleanHumanReason,
                    cleanErr,
                    rawReply,
                    "电脑端本次未能完整执行");
            String resolvedKind = !cleanFailureKind.isEmpty()
                    ? cleanFailureKind
                    : (!cleanApprovalId.isEmpty() ? "permission_or_approval" : "desktop_error");
            String originalPrompt = resolveOriginalPromptFallback(app, targetSid, pending);
            HarnessSessionStore.FailureMeta meta = new HarnessSessionStore.FailureMeta(
                    resolvedKind,
                    cleanStepReached,
                    resolvedReason,
                    originalPrompt,
                    cleanHandoffPkg,
                    cleanApprovalId,
                    cleanReqId
            );
            HarnessSessionStore.appendFailureCardEvent(app, targetSid, meta);
            boolean waitingHuman = "handoff_human".equals(resolvedKind) || !cleanApprovalId.isEmpty();
            HarnessSessionStore.updateStatus(
                    app,
                    targetSid,
                    waitingHuman ? HarnessSessionStore.STATUS_WAITING_HUMAN : HarnessSessionStore.STATUS_IDLE,
                    null);

            if (sink != null && targetSid.equals(activeSid)) {
                sink.onStructuredFailureCard(meta);
                sink.onBusyStateChanged(false);
            }

            String hudBadge = waitingHuman ? "⏸ 电脑端待你接手" : ("⚠ " + modelTag);
            String hudDetail = resolvedReason.length() > 100 ? resolvedReason.substring(0, 100) + "…" : resolvedReason;
            OverlayHudManager.updateStatus(app, hudBadge, hudDetail);

            if (!MainActivity.isChatForegroundVisible()) {
                postDesktopReplyNotification(
                        app,
                        cleanReqId,
                        waitingHuman ? "⏸ 电脑端需要你接手/确认" : "⚠ 电脑端本次未走完",
                        resolvedReason);
            }

            DesktopReplyListener listener = DESKTOP_REPLY_LISTENERS.remove(cleanReqId);
            if (listener != null) {
                try {
                    listener.onDesktopReply(cleanReqId, targetSid, false, "⚠ " + resolvedReason, modelTag);
                } catch (Throwable ignored) {}
            }
            return;
        }

        String finalReply;
        String body = !rawReply.isEmpty() ? rawReply : "已完成";
        if (pending != null && pending.fromFailover) {
            String reasonPart = (pending.failoverReason != null && !pending.failoverReason.isEmpty())
                    ? ("（" + pending.failoverReason + "）") : "";
            finalReply = "⚡ 手机直连模型暂时受阻" + reasonPart + "，已由电脑端接力完成：\n\n" + body;
        } else {
            finalReply = body;
        }
        if (pending != null && pending.appendAudioNoteIfNeeded) {
            finalReply = finalReply
                    + "\n\n（本次录音未能先转为文字，如需语音操控电脑，建议点输入框使用讯飞/搜狗输入法语音键直接转文字）";
        }

        persistDesktopTurnToLlmHistory(app, targetSid, pending, finalReply);

        HarnessSessionStore.appendTimelineEvent(
                app,
                targetSid,
                HarnessSessionStore.TYPE_ASSISTANT,
                "ShellMind · " + modelTag,
                finalReply,
                true,
                null);
        HarnessSessionStore.updateStatus(app, targetSid, HarnessSessionStore.STATUS_IDLE, null);

        if (sink != null && targetSid.equals(activeSid)) {
            sink.onAssistantMessage(finalReply, modelTag);
            sink.onBusyStateChanged(false);
        }

        String hudBadge = "✅ " + modelTag;
        String hudDetail = finalReply.length() > 100 ? finalReply.substring(0, 100) + "…" : finalReply;
        OverlayHudManager.updateStatus(app, hudBadge, hudDetail);

        if (!MainActivity.isChatForegroundVisible()) {
            String plainNotif = finalReply.replaceAll("[#*`\\n]+", " ").trim();
            postDesktopReplyNotification(app, cleanReqId, "✅ 电脑端已完成任务", plainNotif);
        }

        if (pending != null && pending.fromVoiceWake) {
            maybeSpeakAndScheduleContinuousTurn(app, finalReply, true, false);
        }

        DesktopReplyListener listener = DESKTOP_REPLY_LISTENERS.remove(cleanReqId);
        if (listener != null) {
            try {
                listener.onDesktopReply(cleanReqId, targetSid, true, finalReply, modelTag);
            } catch (Throwable ignored) {}
        }
    }

    private static String resolveOriginalPromptFallback(Context app, String targetSid, PendingDesktopTurn pending) {
        if (pending != null && pending.userPrompt != null && !pending.userPrompt.trim().isEmpty()) {
            return pending.userPrompt.trim();
        }
        String histUser = extractLastRoleTextFromHistory("user");
        if (!histUser.isEmpty()) return histUser;
        if (app != null && targetSid != null && !targetSid.isEmpty()) {
            List<HarnessSessionStore.TimelineEvent> events = HarnessSessionStore.loadTimelineEvents(app, targetSid);
            for (int i = events.size() - 1; i >= 0; i--) {
                HarnessSessionStore.TimelineEvent ev = events.get(i);
                if (ev != null && HarnessSessionStore.TYPE_USER.equals(ev.type)
                        && ev.body != null && !ev.body.trim().isEmpty()) {
                    return ev.body.trim();
                }
            }
        }
        return "";
    }

    private static void postDesktopReplyNotification(Context app, String requestId, String title, String detail) {
        if (app == null) return;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                if (app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    return;
                }
            }
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            final String channelId = "shellmind_exo_replies";
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(
                        channelId,
                        "电脑端协同结果提醒",
                        android.app.NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("电脑端在后台完成对话、进度或需接手确认时发出提醒");
                nm.createNotificationChannel(ch);
            }

            android.content.Intent intent = new android.content.Intent(app, MainActivity.class);
            intent.setAction("io.github.shellmind.ACTION_OPEN_TAB");
            intent.putExtra("tab", "chat");
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                    | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int piFlags = android.app.PendingIntent.FLAG_UPDATE_CURRENT
                    | (android.os.Build.VERSION.SDK_INT >= 23 ? android.app.PendingIntent.FLAG_IMMUTABLE : 0);
            int reqCode = (requestId != null ? Math.abs(requestId.hashCode()) : 1) & 0x0fffffff;
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(app, reqCode, intent, piFlags);

            String body = detail != null ? detail.trim() : "";
            if (body.length() > 140) body = body.substring(0, 140) + "…";
            if (body.isEmpty()) body = "点击返回 ShellMind 查看详情";

            android.app.Notification.Builder builder =
                    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
                            ? new android.app.Notification.Builder(app, channelId)
                            : new android.app.Notification.Builder(app);
            builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title != null && !title.isEmpty() ? title : "ShellMind")
                    .setContentText(body)
                    .setStyle(new android.app.Notification.BigTextStyle().bigText(body))
                    .setContentIntent(pi)
                    .setAutoCancel(true);

            nm.notify(32000 + (reqCode % 10000), builder.build());
        } catch (Throwable ignored) {}
    }

    private static synchronized void persistDesktopTurnToLlmHistory(
            Context app,
            String targetSid,
            PendingDesktopTurn pending,
            String finalReply
    ) {
        if (app == null || targetSid == null || targetSid.trim().isEmpty()) return;
        boolean targetIsLoaded = sessionLoadedFromDisk && targetSid.equals(loadedSessionId);
        JSONArray hist = targetIsLoaded
                ? SESSION_HISTORY
                : HarnessSessionStore.loadLlmHistory(app, targetSid);
        if (hist == null) hist = new JSONArray();
        try {
            if (pending != null && pending.fromFailover && pending.userPrompt != null) {
                int len = hist.length();
                JSONObject last = len > 0 ? hist.optJSONObject(len - 1) : null;
                if (last != null && "user".equals(last.optString("role"))) {
                    String cleanPrompt = pending.userPrompt.trim();
                    if (!cleanPrompt.isEmpty()) {
                        hist.put(len - 1, new JSONObject()
                                .put("role", "user")
                                .put("parts", new JSONArray().put(new JSONObject().put("text", cleanPrompt))));
                    }
                } else if (!pending.userPrompt.trim().isEmpty()) {
                    hist.put(new JSONObject()
                            .put("role", "user")
                            .put("parts", new JSONArray().put(new JSONObject().put("text", pending.userPrompt.trim()))));
                }
                if (finalReply != null && !finalReply.trim().isEmpty()) {
                    hist.put(new JSONObject()
                            .put("role", "model")
                            .put("parts", new JSONArray().put(new JSONObject().put("text", finalReply.trim()))));
                }
            } else {
                if (pending != null && pending.userPrompt != null && !pending.userPrompt.trim().isEmpty()) {
                    hist.put(new JSONObject()
                            .put("role", "user")
                            .put("parts", new JSONArray().put(new JSONObject().put("text", pending.userPrompt.trim()))));
                }
                if (finalReply != null && !finalReply.trim().isEmpty()) {
                    hist.put(new JSONObject()
                            .put("role", "model")
                            .put("parts", new JSONArray().put(new JSONObject().put("text", finalReply.trim()))));
                }
            }
            HarnessSessionStore.saveLlmHistory(app, targetSid, targetIsLoaded ? snapshotHistory() : hist);
        } catch (Throwable ignored) {}
    }

    private static String firstNonEmptyStr(String... candidates) {
        if (candidates == null) return "";
        for (String c : candidates) {
            if (c != null && !c.trim().isEmpty()) return c.trim();
        }
        return "";
    }

    private static String verifySameSignature(Context ctx, String apkPath) {
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            int flags = android.os.Build.VERSION.SDK_INT >= 28
                    ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                    : android.content.pm.PackageManager.GET_SIGNATURES;
            android.content.pm.PackageInfo curPi = pm.getPackageInfo(ctx.getPackageName(), flags);
            android.content.pm.PackageInfo newPi = pm.getPackageArchiveInfo(apkPath, flags);
            if (newPi == null) {
                return "❌ 无法解析 APK 包体，已中止安装：" + apkPath;
            }
            if (!ctx.getPackageName().equals(newPi.packageName)) {
                return "❌ 包名不匹配（预期 `" + ctx.getPackageName() + "`，实际 `" + newPi.packageName + "`），已拦截！";
            }
            String curSig = extractPrimarySignerHex(curPi);
            String newSig = extractPrimarySignerHex(newPi);
            if (curSig.isEmpty() || !curSig.equals(newSig)) {
                return "❌ 安全拦截：目标 APK 证书签名与本机已装 ShellMind 不一致，禁止覆盖安装以防损坏长期授权与本地数据！";
            }
            return null;
        } catch (Throwable t) {
            return "❌ 签名校验异常：" + t.getMessage();
        }
    }

    private static String extractPrimarySignerHex(android.content.pm.PackageInfo pi) {
        if (pi == null) return "";
        if (android.os.Build.VERSION.SDK_INT >= 28 && pi.signingInfo != null) {
            android.content.pm.Signature[] sigs = pi.signingInfo.getApkContentsSigners();
            if (sigs != null && sigs.length > 0) return sigs[0].toCharsString();
        }
        if (pi.signatures != null && pi.signatures.length > 0) {
            return pi.signatures[0].toCharsString();
        }
        return "";
    }

    static JSONObject mergeConfigPatchArgs(JSONObject args) {
        JSONObject merged = new JSONObject();
        if (args == null) return merged;
        try {
            String patchJson = args.optString("patch_json", "").trim();
            if (!patchJson.isEmpty()) {
                copyFlatKeys(new JSONObject(patchJson), merged);
            }
        } catch (Throwable ignored) {}
        JSONObject nested = args.optJSONObject("patch");
        if (nested != null) {
            copyFlatKeys(nested, merged);
        }
        JSONArray names = args.names();
        if (names != null) {
            for (int i = 0; i < names.length(); i++) {
                String k = names.optString(i, "");
                if (k.isEmpty() || "patch".equals(k) || "patch_json".equals(k)) continue;
                try {
                    merged.put(k, args.get(k));
                } catch (Throwable ignored) {}
            }
        }
        return merged;
    }

    private static void copyFlatKeys(JSONObject src, JSONObject dst) {
        if (src == null || dst == null) return;
        JSONArray names = src.names();
        if (names == null) return;
        for (int i = 0; i < names.length(); i++) {
            String k = names.optString(i, "");
            if (k.isEmpty()) continue;
            try {
                dst.put(k, src.get(k));
            } catch (Throwable ignored) {}
        }
    }

    static String buildUnknownToolJson(String name) {
        try {
            return new JSONObject()
                    .put("ok", false)
                    .put("error", "unknown_tool")
                    .put("message", "未知工具名: " + name + "，请使用已声明的工具如 bg_app_session, read_share_link, run_shell, exo_remote 等")
                    .toString();
        } catch (Throwable t) {
            return "{\"ok\":false,\"error\":\"unknown_tool\"}";
        }
    }

    static JSONObject mergeBgSessionArgs(JSONObject args) {
        JSONObject merged = new JSONObject();
        if (args == null) return merged;
        try {
            String legacyJson = args.optString("args_json", "").trim();
            if (!legacyJson.isEmpty()) {
                copyJsonKeys(new JSONObject(legacyJson), merged, false);
            }
        } catch (Throwable ignored) {}
        JSONObject params = args.optJSONObject("params");
        if (params != null) {
            copyJsonKeys(params, merged, false);
        }
        copyJsonKeys(args, merged, true);
        return merged;
    }

    private static void copyJsonKeys(JSONObject src, JSONObject dst, boolean skipWrapperKeys) {
        if (src == null || dst == null) return;
        JSONArray names = src.names();
        if (names == null) return;
        for (int i = 0; i < names.length(); i++) {
            String k = names.optString(i, "");
            if (k.isEmpty()) continue;
            if (skipWrapperKeys && ("op".equals(k) || "args_json".equals(k) || "params".equals(k))) {
                continue;
            }
            try {
                dst.put(k, src.get(k));
            } catch (Throwable ignored) {}
        }
    }

    static JSONArray resolveForegroundUiSteps(JSONObject args) {
        if (args == null) return new JSONArray();
        JSONArray steps = args.optJSONArray("steps");
        if (steps == null) {
            try {
                String raw = args.optString("steps_json", "").trim();
                if (!raw.isEmpty()) steps = new JSONArray(raw);
            } catch (Throwable ignored) {}
        }
        if (steps != null && steps.length() > 0) return steps;

        JSONArray synth = new JSONArray();
        try {
            String clickText = args.optString("click_text", "").trim();
            if (!clickText.isEmpty()) {
                synth.put(new JSONObject().put("op", "click_text").put("target", clickText));
            }
            String inputText = args.optString("input_text", "").trim();
            if (!inputText.isEmpty()) {
                synth.put(new JSONObject().put("op", "paste_text").put("text", inputText));
            }
        } catch (Throwable ignored) {}
        return synth;
    }
}
