package io.github.shellmind;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 原生移动 Harness 多会话持久化脊梁 (HarnessSessionStore)：
 * - 零外部依赖、线程安全（synchronized），支持纯 File rootDir 签名以供 JVM 单元测试直连；
 * - 目录结构：
 *   - index.json: activeSessionId + sessions 元数据列表
 *   - <sessionId>/timeline.jsonl: UI 时间轴事件流（上限保留最近 250 条）
 *   - <sessionId>/llm_history.json: 多轮 LLM 上下文（落盘前非破坏性剥离超大 base64 inlineData）
 */
public class HarnessSessionStore {

    public static final String DEFAULT_SESSION_TITLE = "默认工作区";
    public static final String NEW_SESSION_TITLE = "新会话";

    public static final String STATUS_IDLE = "idle";
    public static final String STATUS_RUNNING = "running";
    public static final String STATUS_WAITING_HUMAN = "waiting_human";

    public static final String TYPE_USER = "user";
    public static final String TYPE_THOUGHT = "thought";
    public static final String TYPE_TOOL = "tool";
    public static final String TYPE_FAST_REFLEX = "fast_reflex";
    public static final String TYPE_ASSISTANT = "assistant";
    public static final String TYPE_SYSTEM = "system";
    public static final String TYPE_CHECKPOINT = "checkpoint";
    public static final String TYPE_FAILURE_CARD = "failure_card";

    public static final int MAX_TIMELINE_EVENTS = 250;
    public static final int INLINE_DATA_SCRUB_THRESHOLD = 256;
    public static final String ARCHIVED_MEDIA_PLACEHOLDER = "[历史多模态附件已归档]";

    private static final String INDEX_FILE = "index.json";
    private static final String TIMELINE_FILE = "timeline.jsonl";
    private static final String LLM_HISTORY_FILE = "llm_history.json";
    private static final AtomicInteger ID_SEQ = new AtomicInteger(1);

    public static class SessionMeta {
        public String id;
        public String title;
        public long createdAt;
        public long updatedAt;
        public String status;
        public int messageCount;
        public JSONObject checkpoint;

        public SessionMeta() {
            this.status = STATUS_IDLE;
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("id", id != null ? id : "");
                obj.put("title", title != null ? title : DEFAULT_SESSION_TITLE);
                obj.put("createdAt", createdAt);
                obj.put("updatedAt", updatedAt);
                obj.put("status", status != null && !status.isEmpty() ? status : STATUS_IDLE);
                obj.put("messageCount", Math.max(0, messageCount));
                if (checkpoint != null) {
                    obj.put("checkpoint", checkpoint);
                } else {
                    obj.put("checkpoint", JSONObject.NULL);
                }
            } catch (Throwable ignored) {}
            return obj;
        }

        public static SessionMeta fromJson(JSONObject obj) {
            if (obj == null) return null;
            SessionMeta meta = new SessionMeta();
            meta.id = obj.optString("id", "").trim();
            if (meta.id.isEmpty()) return null;
            meta.title = obj.optString("title", DEFAULT_SESSION_TITLE);
            if (meta.title.trim().isEmpty()) meta.title = DEFAULT_SESSION_TITLE;
            meta.createdAt = obj.optLong("createdAt", 0L);
            meta.updatedAt = obj.optLong("updatedAt", meta.createdAt);
            meta.status = obj.optString("status", STATUS_IDLE);
            if (meta.status.trim().isEmpty()) meta.status = STATUS_IDLE;
            meta.messageCount = Math.max(0, obj.optInt("messageCount", 0));
            meta.checkpoint = obj.isNull("checkpoint") ? null : obj.optJSONObject("checkpoint");
            return meta;
        }

        public SessionMeta copy() {
            SessionMeta c = new SessionMeta();
            c.id = this.id;
            c.title = this.title;
            c.createdAt = this.createdAt;
            c.updatedAt = this.updatedAt;
            c.status = this.status;
            c.messageCount = this.messageCount;
            if (this.checkpoint != null) {
                try {
                    c.checkpoint = new JSONObject(this.checkpoint.toString());
                } catch (Throwable ignored) {}
            }
            return c;
        }
    }

    public static class FailureMeta {
        public String failureKind;
        public String stepReached;
        public String humanReason;
        public String originalPrompt;
        public String handoffPackage;
        public String approvalId;
        public String requestId;

        public FailureMeta() {}

        public FailureMeta(
                String failureKind,
                String stepReached,
                String humanReason,
                String originalPrompt,
                String handoffPackage,
                String approvalId,
                String requestId
        ) {
            this.failureKind = failureKind != null ? failureKind.trim() : "";
            this.stepReached = stepReached != null ? stepReached.trim() : "";
            this.humanReason = humanReason != null ? humanReason.trim() : "";
            this.originalPrompt = originalPrompt != null ? originalPrompt.trim() : "";
            this.handoffPackage = handoffPackage != null ? handoffPackage.trim() : "";
            this.approvalId = approvalId != null ? approvalId.trim() : "";
            this.requestId = requestId != null ? requestId.trim() : "";
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("failureKind", failureKind != null ? failureKind : "");
                obj.put("stepReached", stepReached != null ? stepReached : "");
                obj.put("humanReason", humanReason != null ? humanReason : "");
                obj.put("originalPrompt", originalPrompt != null ? originalPrompt : "");
                obj.put("handoffPackage", handoffPackage != null ? handoffPackage : "");
                obj.put("approvalId", approvalId != null ? approvalId : "");
                obj.put("requestId", requestId != null ? requestId : "");
            } catch (Throwable ignored) {}
            return obj;
        }

        public static FailureMeta fromJson(JSONObject obj) {
            if (obj == null) return null;
            return new FailureMeta(
                    obj.optString("failureKind", ""),
                    obj.optString("stepReached", ""),
                    obj.optString("humanReason", ""),
                    obj.optString("originalPrompt", ""),
                    obj.optString("handoffPackage", ""),
                    obj.optString("approvalId", ""),
                    obj.optString("requestId", "")
            );
        }
    }

    public static class TimelineEvent {
        public String type;
        public long ts;
        public String title;
        public String body;
        public boolean ok;
        public JSONObject checkpoint;
        public JSONObject metaJson;

        public TimelineEvent() {}

        public TimelineEvent(String type, long ts, String title, String body, boolean ok, JSONObject checkpoint) {
            this(type, ts, title, body, ok, checkpoint, null);
        }

        public TimelineEvent(String type, long ts, String title, String body, boolean ok, JSONObject checkpoint, JSONObject metaJson) {
            this.type = type != null ? type : TYPE_SYSTEM;
            this.ts = ts;
            this.title = title != null ? title : "";
            this.body = body != null ? body : "";
            this.ok = ok;
            this.checkpoint = checkpoint;
            this.metaJson = metaJson;
        }

        public FailureMeta getFailureMeta() {
            FailureMeta m = FailureMeta.fromJson(metaJson);
            if (m != null) return m;
            return new FailureMeta("", "", body, "", "", "", "");
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("type", type != null ? type : TYPE_SYSTEM);
                obj.put("ts", ts);
                obj.put("title", title != null ? title : "");
                obj.put("body", body != null ? body : "");
                obj.put("ok", ok);
                if (checkpoint != null) {
                    obj.put("checkpoint", checkpoint);
                }
                if (metaJson != null) {
                    obj.put("metaJson", metaJson);
                }
            } catch (Throwable ignored) {}
            return obj;
        }

        public static TimelineEvent fromJson(JSONObject obj) {
            if (obj == null) return null;
            TimelineEvent ev = new TimelineEvent();
            ev.type = obj.optString("type", TYPE_SYSTEM);
            ev.ts = obj.optLong("ts", 0L);
            ev.title = obj.optString("title", "");
            ev.body = obj.optString("body", "");
            ev.ok = obj.optBoolean("ok", true);
            ev.checkpoint = obj.isNull("checkpoint") ? null : obj.optJSONObject("checkpoint");
            if (!obj.isNull("metaJson")) {
                Object rawMeta = obj.opt("metaJson");
                if (rawMeta instanceof JSONObject) {
                    ev.metaJson = (JSONObject) rawMeta;
                } else if (rawMeta instanceof String && !((String) rawMeta).trim().isEmpty()) {
                    try {
                        ev.metaJson = new JSONObject(((String) rawMeta).trim());
                    } catch (Throwable ignored) {}
                }
            }
            return ev;
        }
    }

    private static class IndexState {
        String activeSessionId = "";
        final List<SessionMeta> sessions = new ArrayList<>();
    }

    public static File getDefaultRootDir(Context ctx) {
        return new File(ctx.getFilesDir(), "harness_sessions");
    }

    // ==================== Context 便捷封装 ====================

    public static SessionMeta ensureActiveSession(Context ctx) {
        return ensureActiveSession(getDefaultRootDir(ctx));
    }

    public static String getActiveSessionId(Context ctx) {
        if (ctx == null) return "";
        SessionMeta meta = ensureActiveSession(ctx);
        return meta != null && meta.id != null ? meta.id : "";
    }

    public static SessionMeta getSessionMeta(Context ctx, String sessionId) {
        if (ctx == null) return null;
        return getSessionMeta(getDefaultRootDir(ctx), sessionId);
    }

    public static synchronized SessionMeta getSessionMeta(File rootDir, String sessionId) {
        if (rootDir == null || sessionId == null || sessionId.trim().isEmpty()) return null;
        ensureDir(rootDir);
        IndexState state = loadIndex(rootDir);
        SessionMeta m = findSession(state, sessionId.trim());
        return m != null ? m.copy() : null;
    }

    public static List<SessionMeta> listSessions(Context ctx) {
        return listSessions(getDefaultRootDir(ctx));
    }

    public static SessionMeta createNewSession(Context ctx, String optionalTitle) {
        return createNewSession(getDefaultRootDir(ctx), optionalTitle);
    }

    public static SessionMeta switchSession(Context ctx, String sessionId) {
        return switchSession(getDefaultRootDir(ctx), sessionId);
    }

    public static boolean renameSession(Context ctx, String sessionId, String newTitle) {
        return renameSession(getDefaultRootDir(ctx), sessionId, newTitle);
    }

    public static SessionMeta deleteSession(Context ctx, String sessionId) {
        return deleteSession(getDefaultRootDir(ctx), sessionId);
    }

    public static void appendTimelineEvent(Context ctx, String sessionId, String type, String title, String body, boolean ok, JSONObject checkpoint) {
        appendTimelineEvent(getDefaultRootDir(ctx), sessionId, type, title, body, ok, checkpoint, null);
    }

    public static void appendTimelineEvent(Context ctx, String sessionId, String type, String title, String body, boolean ok, JSONObject checkpoint, JSONObject metaJson) {
        appendTimelineEvent(getDefaultRootDir(ctx), sessionId, type, title, body, ok, checkpoint, metaJson);
    }

    public static void appendFailureCardEvent(Context ctx, String sessionId, FailureMeta meta) {
        appendFailureCardEvent(getDefaultRootDir(ctx), sessionId, meta);
    }

    public static int getTimelineCount(Context ctx, String sessionId) {
        if (ctx == null) return 0;
        return getTimelineCount(getDefaultRootDir(ctx), sessionId);
    }

    public static long getLastEventTs(Context ctx, String sessionId) {
        if (ctx == null) return 0L;
        return getLastEventTs(getDefaultRootDir(ctx), sessionId);
    }

    public static List<TimelineEvent> loadTimelineEvents(Context ctx, String sessionId) {
        return loadTimelineEvents(getDefaultRootDir(ctx), sessionId);
    }

    public static void saveLlmHistory(Context ctx, String sessionId, JSONArray history) {
        saveLlmHistory(getDefaultRootDir(ctx), sessionId, history);
    }

    public static JSONArray loadLlmHistory(Context ctx, String sessionId) {
        return loadLlmHistory(getDefaultRootDir(ctx), sessionId);
    }

    public static void updateStatus(Context ctx, String sessionId, String status, JSONObject checkpoint) {
        updateStatus(getDefaultRootDir(ctx), sessionId, status, checkpoint);
    }

    public static void clearSessionMessages(Context ctx, String sessionId) {
        clearSessionMessages(getDefaultRootDir(ctx), sessionId);
    }

    public static int compactLlmHistory(Context ctx, String sessionId, int keepRecentTurns) {
        return compactLlmHistory(getDefaultRootDir(ctx), sessionId, keepRecentTurns);
    }

    public static String exportSessionMarkdown(Context ctx, String sessionId) {
        return exportSessionMarkdown(getDefaultRootDir(ctx), sessionId);
    }

    // ==================== File rootDir 核心 API ====================

    public static synchronized SessionMeta ensureActiveSession(File rootDir) {
        ensureDir(rootDir);
        IndexState state = loadIndex(rootDir);
        SessionMeta active = ensureActiveSessionInternal(rootDir, state);
        return active.copy();
    }

    public static synchronized List<SessionMeta> listSessions(File rootDir) {
        ensureDir(rootDir);
        IndexState state = loadIndex(rootDir);
        if (state.sessions.isEmpty()) {
            ensureActiveSessionInternal(rootDir, state);
        }
        List<SessionMeta> sorted = new ArrayList<>();
        for (SessionMeta m : state.sessions) {
            sorted.add(m.copy());
        }
        sortSessionsDesc(sorted);
        return sorted;
    }

    public static synchronized SessionMeta createNewSession(File rootDir, String optionalTitle) {
        ensureDir(rootDir);
        IndexState state = loadIndex(rootDir);
        String title = (optionalTitle != null && !optionalTitle.trim().isEmpty())
                ? optionalTitle.trim() : NEW_SESSION_TITLE;
        SessionMeta created = createSessionInternal(rootDir, state, title);
        saveIndex(rootDir, state);
        return created.copy();
    }

    public static synchronized SessionMeta switchSession(File rootDir, String sessionId) {
        ensureDir(rootDir);
        if (sessionId == null || sessionId.trim().isEmpty()) return null;
        IndexState state = loadIndex(rootDir);
        SessionMeta target = findSession(state, sessionId.trim());
        if (target == null) return null;
        state.activeSessionId = target.id;
        saveIndex(rootDir, state);
        return target.copy();
    }

    public static synchronized boolean renameSession(File rootDir, String sessionId, String newTitle) {
        ensureDir(rootDir);
        if (sessionId == null || newTitle == null || newTitle.trim().isEmpty()) return false;
        IndexState state = loadIndex(rootDir);
        SessionMeta target = findSession(state, sessionId.trim());
        if (target == null) return false;
        target.title = newTitle.trim();
        target.updatedAt = System.currentTimeMillis();
        saveIndex(rootDir, state);
        return true;
    }

    public static synchronized SessionMeta deleteSession(File rootDir, String sessionId) {
        ensureDir(rootDir);
        IndexState state = loadIndex(rootDir);
        if (sessionId != null && !sessionId.trim().isEmpty()) {
            String targetId = sessionId.trim();
            for (int i = state.sessions.size() - 1; i >= 0; i--) {
                if (targetId.equals(state.sessions.get(i).id)) {
                    state.sessions.remove(i);
                    break;
                }
            }
            deleteRecursively(new File(rootDir, targetId));
            if (targetId.equals(state.activeSessionId)) {
                state.activeSessionId = "";
            }
        }
        SessionMeta nextActive = ensureActiveSessionInternal(rootDir, state);
        saveIndex(rootDir, state);
        return nextActive.copy();
    }

    public static synchronized void appendTimelineEvent(
            File rootDir,
            String sessionId,
            String type,
            String title,
            String body,
            boolean ok,
            JSONObject checkpoint
    ) {
        appendTimelineEvent(rootDir, sessionId, type, title, body, ok, checkpoint, null);
    }

    public static synchronized void appendTimelineEvent(
            File rootDir,
            String sessionId,
            String type,
            String title,
            String body,
            boolean ok,
            JSONObject checkpoint,
            JSONObject metaJson
    ) {
        ensureDir(rootDir);
        IndexState state = loadIndex(rootDir);
        SessionMeta meta = findSession(state, sessionId);
        if (meta == null) {
            meta = ensureActiveSessionInternal(rootDir, state);
        }

        long now = System.currentTimeMillis();
        TimelineEvent ev = new TimelineEvent(type, now, title, body, ok, checkpoint, metaJson);
        File sessionDir = new File(rootDir, meta.id);
        ensureDir(sessionDir);
        File timelineFile = new File(sessionDir, TIMELINE_FILE);

        appendUtf8Line(timelineFile, ev.toJson().toString());
        meta.messageCount = meta.messageCount + 1;
        if (meta.messageCount > MAX_TIMELINE_EVENTS) {
            int trimmed = trimTimelineFile(timelineFile, MAX_TIMELINE_EVENTS);
            if (trimmed >= 0) {
                meta.messageCount = trimmed;
            }
        }
        meta.updatedAt = now;

        if (TYPE_USER.equals(type)) {
            autoTitleIfPlaceholder(meta, body);
        }

        saveIndex(rootDir, state);
    }

    public static synchronized void appendFailureCardEvent(File rootDir, String sessionId, FailureMeta failureMeta) {
        FailureMeta safe = failureMeta != null ? failureMeta : new FailureMeta();
        String body = (safe.humanReason != null && !safe.humanReason.isEmpty())
                ? safe.humanReason
                : "电脑端本次未能完整执行";
        appendTimelineEvent(
                rootDir,
                sessionId,
                TYPE_FAILURE_CARD,
                "⚠ 电脑端本次未走完",
                body,
                false,
                null,
                safe.toJson()
        );
    }

    public static synchronized int getTimelineCount(File rootDir, String sessionId) {
        if (rootDir == null || sessionId == null || sessionId.trim().isEmpty()) return 0;
        File timelineFile = new File(new File(rootDir, sessionId.trim()), TIMELINE_FILE);
        if (!timelineFile.exists()) return 0;
        int count = 0;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(timelineFile), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.trim().isEmpty()) count++;
            }
        } catch (Throwable ignored) {}
        return count;
    }

    public static synchronized long getLastEventTs(File rootDir, String sessionId) {
        if (rootDir == null || sessionId == null || sessionId.trim().isEmpty()) return 0L;
        File timelineFile = new File(new File(rootDir, sessionId.trim()), TIMELINE_FILE);
        if (!timelineFile.exists()) return 0L;
        String lastLine = "";
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(timelineFile), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String t = line.trim();
                if (!t.isEmpty()) lastLine = t;
            }
        } catch (Throwable ignored) {}
        if (lastLine.isEmpty()) return 0L;
        try {
            return new JSONObject(lastLine).optLong("ts", 0L);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static synchronized List<TimelineEvent> loadTimelineEvents(File rootDir, String sessionId) {
        List<TimelineEvent> out = new ArrayList<>();
        if (rootDir == null || sessionId == null || sessionId.trim().isEmpty()) return out;
        File timelineFile = new File(new File(rootDir, sessionId.trim()), TIMELINE_FILE);
        if (!timelineFile.exists()) return out;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(timelineFile), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                try {
                    TimelineEvent ev = TimelineEvent.fromJson(new JSONObject(trimmed));
                    if (ev != null) out.add(ev);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static synchronized void saveLlmHistory(File rootDir, String sessionId, JSONArray history) {
        ensureDir(rootDir);
        IndexState state = loadIndex(rootDir);
        SessionMeta meta = findSession(state, sessionId);
        if (meta == null) {
            meta = ensureActiveSessionInternal(rootDir, state);
        }
        File sessionDir = new File(rootDir, meta.id);
        ensureDir(sessionDir);
        JSONArray scrubbedCopy = deepCopyAndScrubHistory(history);
        writeUtf8Atomic(new File(sessionDir, LLM_HISTORY_FILE), scrubbedCopy.toString());
    }

    public static synchronized JSONArray loadLlmHistory(File rootDir, String sessionId) {
        if (rootDir == null || sessionId == null || sessionId.trim().isEmpty()) {
            return new JSONArray();
        }
        File histFile = new File(new File(rootDir, sessionId.trim()), LLM_HISTORY_FILE);
        if (!histFile.exists()) return new JSONArray();
        try {
            String raw = readUtf8(histFile).trim();
            if (raw.isEmpty()) return new JSONArray();
            return new JSONArray(raw);
        } catch (Throwable ignored) {
            return new JSONArray();
        }
    }

    public static synchronized void updateStatus(File rootDir, String sessionId, String status, JSONObject checkpoint) {
        ensureDir(rootDir);
        IndexState state = loadIndex(rootDir);
        SessionMeta meta = findSession(state, sessionId);
        if (meta == null) {
            meta = ensureActiveSessionInternal(rootDir, state);
        }
        meta.status = (status != null && !status.trim().isEmpty()) ? status.trim() : STATUS_IDLE;
        if (checkpoint != null) {
            try {
                meta.checkpoint = new JSONObject(checkpoint.toString());
            } catch (Throwable ignored) {
                meta.checkpoint = checkpoint;
            }
        } else if (STATUS_IDLE.equals(meta.status) || STATUS_RUNNING.equals(meta.status)) {
            meta.checkpoint = null;
        }
        meta.updatedAt = System.currentTimeMillis();
        saveIndex(rootDir, state);
    }

    public static synchronized void clearSessionMessages(File rootDir, String sessionId) {
        ensureDir(rootDir);
        IndexState state = loadIndex(rootDir);
        SessionMeta meta = findSession(state, sessionId);
        if (meta == null) {
            meta = ensureActiveSessionInternal(rootDir, state);
        }
        File sessionDir = new File(rootDir, meta.id);
        ensureDir(sessionDir);
        File timelineFile = new File(sessionDir, TIMELINE_FILE);
        if (timelineFile.exists()) {
            timelineFile.delete();
        }
        writeUtf8Atomic(new File(sessionDir, LLM_HISTORY_FILE), "[]");
        meta.messageCount = 0;
        meta.status = STATUS_IDLE;
        meta.checkpoint = null;
        meta.updatedAt = System.currentTimeMillis();
        saveIndex(rootDir, state);
    }

    public static synchronized int compactLlmHistory(File rootDir, String sessionId, int keepRecentTurns) {
        ensureDir(rootDir);
        IndexState state = loadIndex(rootDir);
        SessionMeta meta = findSession(state, sessionId);
        if (meta == null) {
            meta = ensureActiveSessionInternal(rootDir, state);
        }

        JSONArray history = loadLlmHistory(rootDir, meta.id);
        int total = history.length();
        int keep = Math.max(0, keepRecentTurns);
        int cutIndex = resolveCompactionCutIndex(history, total, keep);
        int removed = cutIndex;

        if (removed > 0) {
            String summaryLines = summarizeDroppedTurns(history, 0, cutIndex);
            JSONArray compacted = new JSONArray();
            try {
                compacted.put(new JSONObject()
                        .put("role", "user")
                        .put("parts", new JSONArray().put(new JSONObject()
                                .put("text", "[前序会话归档摘要]\n" + summaryLines))));
                compacted.put(new JSONObject()
                        .put("role", "model")
                        .put("parts", new JSONArray().put(new JSONObject()
                                .put("text", "已收到前序上下文摘要，将继续基于最新状态协助处理。"))));
            } catch (Throwable ignored) {}

            for (int i = cutIndex; i < total; i++) {
                Object item = history.opt(i);
                if (item != null) compacted.put(item);
            }
            saveLlmHistory(rootDir, meta.id, compacted);
        }

        File sessionDir = new File(rootDir, meta.id);
        File timelineFile = new File(sessionDir, TIMELINE_FILE);
        if (timelineFile.exists()) {
            int trimmed = trimTimelineFile(timelineFile, MAX_TIMELINE_EVENTS);
            if (trimmed >= 0) {
                meta.messageCount = trimmed;
            }
        }

        if (removed > 0) {
            int keptCount = total - cutIndex;
            long now = System.currentTimeMillis();
            TimelineEvent note = new TimelineEvent(
                    TYPE_SYSTEM,
                    now,
                    "上下文压缩",
                    "🗜 已压缩对话上下文：归档 " + removed + " 条早期消息，保留最近 " + keptCount + " 条（已生成前序摘要）。",
                    true,
                    null
            );
            ensureDir(sessionDir);
            appendUtf8Line(timelineFile, note.toJson().toString());
            meta.messageCount = meta.messageCount + 1;
            if (meta.messageCount > MAX_TIMELINE_EVENTS) {
                int trimmed = trimTimelineFile(timelineFile, MAX_TIMELINE_EVENTS);
                if (trimmed >= 0) meta.messageCount = trimmed;
            }
            meta.updatedAt = now;
        }
        saveIndex(rootDir, state);
        return removed;
    }

    public static synchronized String exportSessionMarkdown(File rootDir, String sessionId) {
        ensureDir(rootDir);
        IndexState state = loadIndex(rootDir);
        SessionMeta meta = (sessionId != null && !sessionId.trim().isEmpty())
                ? findSession(state, sessionId.trim())
                : ensureActiveSessionInternal(rootDir, state);
        String targetId = meta != null ? meta.id : (sessionId != null ? sessionId.trim() : "");
        String title = (meta != null && meta.title != null && !meta.title.isEmpty())
                ? meta.title : DEFAULT_SESSION_TITLE;
        List<TimelineEvent> events = loadTimelineEvents(rootDir, targetId);

        SimpleDateFormat fullFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);

        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(title).append("\n\n");
        sb.append("- **会话 ID**: `").append(targetId).append("`\n");
        if (meta != null) {
            sb.append("- **状态**: `").append(meta.status != null ? meta.status : STATUS_IDLE).append("`\n");
            if (meta.createdAt > 0) {
                sb.append("- **创建时间**: ").append(fullFmt.format(new Date(meta.createdAt))).append("\n");
            }
            if (meta.updatedAt > 0) {
                sb.append("- **更新时间**: ").append(fullFmt.format(new Date(meta.updatedAt))).append("\n");
            }
        }
        sb.append("- **事件总数**: ").append(events.size()).append("\n\n---\n\n");

        if (events.isEmpty()) {
            sb.append("_暂无时间轴事件记录。_\n");
            return sb.toString();
        }

        for (TimelineEvent ev : events) {
            if (ev == null) continue;
            String type = ev.type != null ? ev.type : TYPE_SYSTEM;
            String tsStr = ev.ts > 0 ? timeFmt.format(new Date(ev.ts)) : "--:--:--";
            String heading;
            if (TYPE_USER.equals(type)) {
                heading = "### 👤 用户" + formatEventTitleSuffix(ev.title, "你");
            } else if (TYPE_THOUGHT.equals(type)) {
                heading = "### 💡 思考过程";
            } else if (TYPE_TOOL.equals(type)) {
                String badge = ev.ok ? "✅" : "❌";
                heading = "### 🔧 工具调用 " + badge + formatEventTitleSuffix(ev.title, "");
            } else if (TYPE_FAST_REFLEX.equals(type)) {
                heading = "### ⚡ 本地秒执行" + formatEventTitleSuffix(ev.title, "⚡ 本地秒执行");
            } else if (TYPE_ASSISTANT.equals(type)) {
                heading = "### 🤖 助手" + formatEventTitleSuffix(ev.title, "");
            } else if (TYPE_CHECKPOINT.equals(type)) {
                heading = "### ⏸ 人工接手断点" + formatEventTitleSuffix(ev.title, "⏸ 待人工接手");
            } else if (TYPE_FAILURE_CARD.equals(type)) {
                heading = "### ⚠ 执行未走完 / 恢复通道" + formatEventTitleSuffix(ev.title, "⚠ 电脑端本次未走完");
            } else {
                heading = "### ℹ 系统提示" + formatEventTitleSuffix(ev.title, "系统提示");
            }
            sb.append(heading).append(" (`").append(tsStr).append("`)\n\n");
            if (ev.body != null && !ev.body.trim().isEmpty()) {
                if (TYPE_TOOL.equals(type) && ev.body.length() > 800) {
                    sb.append(ev.body, 0, 800).append("\n…(已截断)\n\n");
                } else {
                    sb.append(ev.body.trim()).append("\n\n");
                }
            }
            if (ev.checkpoint != null) {
                String cpPkg = ev.checkpoint.optString("pkg", "").trim();
                String cpReason = ev.checkpoint.optString("reason", "").trim();
                if (!cpPkg.isEmpty() || !cpReason.isEmpty()) {
                    sb.append("> 检查点");
                    if (!cpPkg.isEmpty()) sb.append(" · 应用 `").append(cpPkg).append("`");
                    if (!cpReason.isEmpty()) sb.append(" · ").append(cpReason);
                    sb.append("\n\n");
                }
            }
        }
        return sb.toString();
    }

    private static String formatEventTitleSuffix(String title, String redundantLabel) {
        if (title == null) return "";
        String clean = title.trim();
        if (clean.isEmpty() || clean.equals(redundantLabel)) return "";
        return " · " + clean;
    }

    private static int resolveCompactionCutIndex(JSONArray history, int total, int keep) {
        if (total <= 0) return 0;
        if (keep <= 0) return total;
        int targetStart = Math.max(0, total - keep);
        if (targetStart == 0) return 0;

        for (int i = targetStart; i < total; i++) {
            if (isCleanTextUserTurn(history.optJSONObject(i))) {
                return i;
            }
        }
        for (int i = targetStart - 1; i > 0; i--) {
            if (isCleanTextUserTurn(history.optJSONObject(i))) {
                return i;
            }
        }
        return 0;
    }

    static boolean isCleanTextUserTurn(JSONObject turn) {
        if (turn == null || !"user".equals(turn.optString("role"))) return false;
        JSONArray parts = turn.optJSONArray("parts");
        if (parts == null || parts.length() == 0) return false;
        boolean hasPlainText = false;
        for (int p = 0; p < parts.length(); p++) {
            JSONObject part = parts.optJSONObject(p);
            if (part == null) continue;
            if (part.has("functionResponse")) return false;
            if (part.has("text") && !part.optBoolean("thought", false)) {
                String t = part.optString("text", "").trim();
                if (!t.isEmpty()) hasPlainText = true;
            }
        }
        return hasPlainText;
    }

    private static String summarizeDroppedTurns(JSONArray history, int fromIdx, int toIdx) {
        List<String> lines = new ArrayList<>();
        for (int i = fromIdx; i < toIdx; i++) {
            JSONObject turn = history.optJSONObject(i);
            if (turn == null) continue;
            String role = turn.optString("role", "");
            JSONArray parts = turn.optJSONArray("parts");
            if (parts == null) continue;

            StringBuilder textSb = new StringBuilder();
            List<String> callNames = new ArrayList<>();
            List<String> respNames = new ArrayList<>();
            for (int p = 0; p < parts.length(); p++) {
                JSONObject part = parts.optJSONObject(p);
                if (part == null) continue;
                if (part.has("text") && !part.optBoolean("thought", false)) {
                    String t = part.optString("text", "").replaceAll("\\s+", " ").trim();
                    if (!t.isEmpty()) {
                        if (textSb.length() > 0) textSb.append(' ');
                        textSb.append(t);
                    }
                } else if (part.has("functionCall")) {
                    JSONObject fc = part.optJSONObject("functionCall");
                    if (fc != null) {
                        String n = fc.optString("name", "").trim();
                        if (!n.isEmpty()) callNames.add(n);
                    }
                } else if (part.has("functionResponse")) {
                    JSONObject fr = part.optJSONObject("functionResponse");
                    if (fr != null) {
                        String n = fr.optString("name", "").trim();
                        if (!n.isEmpty()) respNames.add(n);
                    }
                }
            }

            String text = clipSnippet(textSb.toString(), 96);
            if ("user".equals(role)) {
                if (!text.isEmpty()) {
                    lines.add("- 用户: " + text);
                } else if (!respNames.isEmpty()) {
                    lines.add("- 工具回执: " + joinCsv(respNames));
                }
            } else if ("model".equals(role)) {
                if (!text.isEmpty()) {
                    lines.add("- 助手: " + text);
                } else if (!callNames.isEmpty()) {
                    lines.add("- 调用工具: " + joinCsv(callNames));
                }
            }
        }
        if (lines.isEmpty()) {
            return "- 已归档前序 " + Math.max(0, toIdx - fromIdx) + " 轮历史对话。";
        }
        int maxLines = 12;
        StringBuilder out = new StringBuilder();
        if (lines.size() <= maxLines) {
            for (String line : lines) {
                if (out.length() > 0) out.append('\n');
                out.append(line);
            }
        } else {
            for (int i = 0; i < 4; i++) {
                if (out.length() > 0) out.append('\n');
                out.append(lines.get(i));
            }
            out.append("\n- ...(省略中间 ").append(lines.size() - 10).append(" 条历史要点)...");
            for (int i = lines.size() - 6; i < lines.size(); i++) {
                out.append('\n').append(lines.get(i));
            }
        }
        return out.toString();
    }

    private static String clipSnippet(String raw, int maxLen) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.length() <= maxLen) return s;
        return s.substring(0, maxLen) + "…";
    }

    private static String joinCsv(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    // ==================== 内部工具方法 ====================

    private static SessionMeta ensureActiveSessionInternal(File rootDir, IndexState state) {
        SessionMeta active = findSession(state, state.activeSessionId);
        if (active != null) return active;

        if (!state.sessions.isEmpty()) {
            List<SessionMeta> copy = new ArrayList<>(state.sessions);
            sortSessionsDesc(copy);
            active = copy.get(0);
            state.activeSessionId = active.id;
            saveIndex(rootDir, state);
            return active;
        }

        SessionMeta initial = createSessionInternal(rootDir, state, DEFAULT_SESSION_TITLE);
        saveIndex(rootDir, state);
        return initial;
    }

    private static SessionMeta createSessionInternal(File rootDir, IndexState state, String title) {
        long now = System.currentTimeMillis();
        SessionMeta meta = new SessionMeta();
        meta.id = "s_" + now + "_" + ID_SEQ.getAndIncrement();
        meta.title = title;
        meta.createdAt = now;
        meta.updatedAt = now;
        meta.status = STATUS_IDLE;
        meta.messageCount = 0;
        meta.checkpoint = null;

        state.sessions.add(0, meta);
        state.activeSessionId = meta.id;
        ensureDir(new File(rootDir, meta.id));
        return meta;
    }

    private static SessionMeta findSession(IndexState state, String sessionId) {
        if (sessionId == null || sessionId.trim().isEmpty()) return null;
        String target = sessionId.trim();
        for (SessionMeta m : state.sessions) {
            if (target.equals(m.id)) return m;
        }
        return null;
    }

    private static void sortSessionsDesc(List<SessionMeta> list) {
        Collections.sort(list, (a, b) -> {
            int cmp = Long.compare(b.updatedAt, a.updatedAt);
            if (cmp != 0) return cmp;
            return Long.compare(b.createdAt, a.createdAt);
        });
    }

    static boolean isPlaceholderTitle(String title) {
        if (title == null) return true;
        String clean = title.trim();
        return clean.isEmpty()
                || DEFAULT_SESSION_TITLE.equals(clean)
                || NEW_SESSION_TITLE.equals(clean)
                || "🎙 [语音指令]".equals(clean)
                || clean.startsWith("🎙 [语音");
    }

    private static void autoTitleIfPlaceholder(SessionMeta meta, String body) {
        if (meta == null || !isPlaceholderTitle(meta.title)) return;
        String autoTitle = deriveAutoTitle(body);
        if (!autoTitle.isEmpty() && !isPlaceholderTitle(autoTitle)) {
            meta.title = autoTitle;
        }
    }

    static String deriveAutoTitle(String rawBody) {
        if (rawBody == null) return "";
        String clean = rawBody.trim();
        if (clean.startsWith("🧠 [升维交主脑] ")) {
            clean = clean.substring("🧠 [升维交主脑] ".length()).trim();
        } else if (clean.startsWith("🖼 [附图片] ")) {
            clean = clean.substring("🖼 [附图片] ".length()).trim();
        }
        if ("🎙 [语音指令]".equals(clean) || clean.startsWith("🎙 [语音")) {
            return "";
        }
        if (clean.isEmpty()) clean = rawBody.trim();
        if ("🎙 [语音指令]".equals(clean) || clean.startsWith("🎙 [语音")) {
            return "";
        }
        clean = clean.replaceAll("\\s+", " ").trim();
        if (clean.isEmpty() || isPlaceholderTitle(clean)) return "";

        StringBuilder out = new StringBuilder();
        int nonWsCount = 0;
        boolean truncated = false;
        for (int i = 0; i < clean.length(); ) {
            int cp = clean.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (!Character.isWhitespace(cp)) {
                if (nonWsCount >= 16) {
                    truncated = true;
                    break;
                }
                nonWsCount++;
            }
            out.appendCodePoint(cp);
            i += charCount;
        }
        String res = out.toString().trim();
        if (truncated && !res.isEmpty()) {
            res = res + "…";
        }
        return res;
    }

    static JSONArray deepCopyAndScrubHistory(JSONArray history) {
        JSONArray out = new JSONArray();
        if (history == null) return out;
        for (int i = 0; i < history.length(); i++) {
            JSONObject turn = history.optJSONObject(i);
            if (turn == null) continue;
            try {
                JSONObject turnCopy = new JSONObject();
                JSONArray keys = turn.names();
                if (keys != null) {
                    for (int k = 0; k < keys.length(); k++) {
                        String key = keys.optString(k, "");
                        if (key.isEmpty()) continue;
                        if ("parts".equals(key)) {
                            JSONArray parts = turn.optJSONArray("parts");
                            turnCopy.put("parts", scrubPartsCopy(parts));
                        } else {
                            Object val = turn.get(key);
                            if (val instanceof JSONObject) {
                                turnCopy.put(key, new JSONObject(val.toString()));
                            } else if (val instanceof JSONArray) {
                                turnCopy.put(key, new JSONArray(val.toString()));
                            } else {
                                turnCopy.put(key, val);
                            }
                        }
                    }
                }
                out.put(turnCopy);
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static JSONArray scrubPartsCopy(JSONArray parts) {
        JSONArray out = new JSONArray();
        if (parts == null) return out;
        for (int p = 0; p < parts.length(); p++) {
            JSONObject part = parts.optJSONObject(p);
            if (part == null) continue;
            try {
                JSONObject inline = part.optJSONObject("inlineData");
                if (inline != null && inline.optString("data", "").length() > INLINE_DATA_SCRUB_THRESHOLD) {
                    out.put(new JSONObject().put("text", ARCHIVED_MEDIA_PLACEHOLDER));
                } else {
                    out.put(new JSONObject(part.toString()));
                }
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static IndexState loadIndex(File rootDir) {
        IndexState state = new IndexState();
        File idxFile = new File(rootDir, INDEX_FILE);
        if (!idxFile.exists()) return state;
        try {
            String raw = readUtf8(idxFile).trim();
            if (raw.isEmpty()) return state;
            JSONObject root = new JSONObject(raw);
            state.activeSessionId = root.optString("activeSessionId", "").trim();
            JSONArray arr = root.optJSONArray("sessions");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    SessionMeta m = SessionMeta.fromJson(arr.optJSONObject(i));
                    if (m != null) state.sessions.add(m);
                }
            }
        } catch (Throwable ignored) {}
        return state;
    }

    private static void saveIndex(File rootDir, IndexState state) {
        try {
            JSONObject root = new JSONObject();
            root.put("activeSessionId", state.activeSessionId != null ? state.activeSessionId : "");
            JSONArray arr = new JSONArray();
            for (SessionMeta m : state.sessions) {
                arr.put(m.toJson());
            }
            root.put("sessions", arr);
            writeUtf8Atomic(new File(rootDir, INDEX_FILE), root.toString(2));
        } catch (Throwable ignored) {}
    }

    private static int trimTimelineFile(File file, int maxLines) {
        if (file == null || !file.exists()) return 0;
        List<String> lines = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String t = line.trim();
                if (!t.isEmpty()) lines.add(t);
            }
        } catch (Throwable ignored) {
            return -1;
        }
        if (lines.size() <= maxLines) return lines.size();
        int from = lines.size() - maxLines;
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.size(); i++) {
            sb.append(lines.get(i)).append('\n');
        }
        writeUtf8Atomic(file, sb.toString());
        return lines.size() - from;
    }

    private static void appendUtf8Line(File file, String line) {
        try (FileOutputStream fos = new FileOutputStream(file, true)) {
            fos.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            fos.flush();
        } catch (Throwable ignored) {}
    }

    private static void writeUtf8Atomic(File target, String content) {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File tmp = new File(parent, target.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp, false)) {
            fos.write((content != null ? content : "").getBytes(StandardCharsets.UTF_8));
            fos.flush();
        } catch (Throwable ignored) {
            return;
        }
        if (target.exists() && !tmp.renameTo(target)) {
            // Windows / some filesystems require deleting target before rename
            target.delete();
            if (!tmp.renameTo(target)) {
                try (FileOutputStream fos = new FileOutputStream(target, false)) {
                    fos.write((content != null ? content : "").getBytes(StandardCharsets.UTF_8));
                    fos.flush();
                } catch (Throwable ignored) {}
                tmp.delete();
            }
        } else if (!target.exists()) {
            tmp.renameTo(target);
        }
    }

    private static String readUtf8(File file) {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toString("UTF-8");
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void ensureDir(File dir) {
        if (dir != null && !dir.exists()) {
            dir.mkdirs();
        }
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteRecursively(c);
                }
            }
        }
        f.delete();
    }
}
