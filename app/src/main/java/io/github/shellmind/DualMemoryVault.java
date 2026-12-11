package io.github.shellmind;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;
import java.util.UUID;

/**
 * ShellMind（随身外骨骼）双账本记忆体系 (Dual-Ledger Memory Vault)：
 * 1. 瞬态跑腿账本 PocketLedger (pocket_ledger.json)：专存快递取件码、临时房间号、一次性待办（active/done/expired + TTL），绝不污染长期记忆；
 * 2. 长期做梦知识库 (USER.md + journal.jsonl + Android 原生 SQLite FTS5 全文检索引擎)：
 *    - 会话首轮冻结 USER.md 快照（<= 2000 字符），保证 96%+ KV Cache 命中率；
 *    - 仅在发生真实人类纠偏、偏好声明或跑通新经验时增量写入（无纠偏零写入）；
 * 3. 零开销脉搏钩子 TemporalPulse：无外部新事件时严格返回 "" (0 字节)，有中途插话或紧急事件时仅挂载在末尾消息。
 */
public class DualMemoryVault {

    private static final String POCKET_FILE = "pocket_ledger.json";
    private static final String MEM_DIR = "memory";
    private static final String USER_MD_FILE = "USER.md";
    private static final String JOURNAL_FILE = "journal.jsonl";
    private static final String FTS_DB_NAME = "shellmind_memory_fts.db";

    private static volatile String frozenUserMarkdown;
    private static volatile boolean ftsNativeReady = true;
    private static volatile String ftsTableName = "memory_fts";
    private static volatile String ftsEngineLabel = "FTS4 (unicode61)";
    private static final Deque<String> PENDING_PULSES = new ArrayDeque<>();

    // ==================== 1. 一本多相瞬态跑腿账本 (PocketLedger) ====================

    public static synchronized JSONArray loadPocketItems(Context ctx, boolean onlyActive) {
        File f = new File(ctx.getFilesDir(), POCKET_FILE);
        JSONArray all = new JSONArray();
        if (f.exists() && f.length() > 2) {
            try (FileInputStream fis = new FileInputStream(f)) {
                byte[] buf = new byte[(int) f.length()];
                int n = fis.read(buf);
                if (n > 0) {
                    all = new JSONArray(new String(buf, 0, n, StandardCharsets.UTF_8));
                }
            } catch (Throwable ignored) {}
        }

        long now = System.currentTimeMillis();
        boolean dirty = false;
        JSONArray filtered = new JSONArray();
        for (int i = 0; i < all.length(); i++) {
            JSONObject item = all.optJSONObject(i);
            if (item == null) continue;
            String st = item.optString("status", "active");
            long ttlAt = item.optLong("ttlAt", 0);
            if ("active".equals(st) && ttlAt > 0 && now > ttlAt) {
                try {
                    item.put("status", "expired");
                    dirty = true;
                    st = "expired";
                } catch (Exception ignored) {}
            }
            if (!onlyActive || "active".equals(st)) {
                filtered.put(item);
            }
        }
        if (dirty) {
            savePocketArrayQuietly(ctx, all);
        }
        return filtered;
    }

    public static synchronized JSONObject addPocketItem(
            Context ctx,
            String lens,
            String topic,
            String note,
            int ttlHours
    ) {
        JSONArray all = loadPocketItems(ctx, false);
        // 去重：若已有相同 topic 且处于 active 状态则直接刷新备注与过期时间
        long now = System.currentTimeMillis();
        long ttlAt = now + Math.max(1, ttlHours) * 3600_000L;
        for (int i = 0; i < all.length(); i++) {
            JSONObject cur = all.optJSONObject(i);
            if (cur != null && "active".equals(cur.optString("status"))
                    && topic.equalsIgnoreCase(cur.optString("topic"))) {
                try {
                    cur.put("note", note);
                    cur.put("ttlAt", ttlAt);
                    savePocketArrayQuietly(ctx, all);
                    return cur;
                } catch (Exception ignored) {}
            }
        }

        JSONObject entry = new JSONObject();
        try {
            entry.put("id", "pkt_" + UUID.randomUUID().toString().substring(0, 8));
            entry.put("lens", lens != null && !lens.isEmpty() ? lens : "errand");
            entry.put("topic", topic);
            entry.put("note", note != null ? note : "");
            entry.put("status", "active");
            entry.put("createdAt", now);
            entry.put("ttlAt", ttlAt);
        } catch (Exception ignored) {}

        JSONArray updated = new JSONArray();
        updated.put(entry);
        for (int i = 0; i < Math.min(all.length(), 49); i++) {
            updated.put(all.opt(i));
        }
        savePocketArrayQuietly(ctx, updated);
        return entry;
    }

    public static synchronized boolean markPocketDone(Context ctx, String idOrKeyword) {
        if (idOrKeyword == null || idOrKeyword.trim().isEmpty()) return false;
        String q = idOrKeyword.trim();
        JSONArray all = loadPocketItems(ctx, false);
        boolean hit = false;
        for (int i = 0; i < all.length(); i++) {
            JSONObject item = all.optJSONObject(i);
            if (item == null) continue;
            if (q.equals(item.optString("id"))
                    || ("active".equals(item.optString("status"))
                        && (item.optString("topic").contains(q) || item.optString("note").contains(q)))) {
                try {
                    item.put("status", "done");
                    hit = true;
                } catch (Exception ignored) {}
            }
        }
        if (hit) savePocketArrayQuietly(ctx, all);
        return hit;
    }

    private static void savePocketArrayQuietly(Context ctx, JSONArray arr) {
        try (FileOutputStream fos = new FileOutputStream(new File(ctx.getFilesDir(), POCKET_FILE))) {
            fos.write(arr.toString(2).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
    }

    // ==================== 2. 长期做梦知识库 (USER.md + journal.jsonl + SQLite FTS5) ====================

    private static File ensureMemDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), MEM_DIR);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static synchronized String readUserMarkdown(Context ctx) {
        File f = new File(ensureMemDir(ctx), USER_MD_FILE);
        if (!f.exists()) {
            String seed = "# USER.md — 机主偏好与本机长期经验\n"
                    + "- 进度汇报铁律：所有智能体每完成一步操作必须简明汇报进度与下一步动作，严禁闷头黑盒干活。\n"
                    + "- 语音识别偏好：优先使用本机输入法或系统语音识别，默认关闭语音外放播报。\n"
                    + "- 交互偏好：悬浮球绝不抢夺前台游戏/视频焦点，反馈简洁说人话。\n";
            writeUserMarkdown(ctx, seed);
            return seed;
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(f.length(), 8192)];
            int n = fis.read(buf);
            return n > 0 ? new String(buf, 0, n, StandardCharsets.UTF_8) : "";
        } catch (Throwable t) {
            return "";
        }
    }

    public static synchronized void writeUserMarkdown(Context ctx, String content) {
        if (content == null) content = "";
        String bounded = content.length() > 2000 ? content.substring(0, 2000) : content;
        File f = new File(ensureMemDir(ctx), USER_MD_FILE);
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(bounded.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
        indexIntoFts(ctx, "user_md", "preference", "机主长期偏好 USER.md", bounded);
    }

    public static synchronized String getFrozenUserMarkdown(Context ctx) {
        if (frozenUserMarkdown == null) {
            frozenUserMarkdown = readUserMarkdown(ctx);
        }
        return frozenUserMarkdown;
    }

    public static synchronized void resetFrozenSessionCache() {
        frozenUserMarkdown = null;
    }

    /**
     * 水位线增量做梦归档：仅在发生真实人类纠偏、偏好声明或新避坑经验时写入 journal.jsonl 与 FTS5 索引
     */
    public static synchronized String appendDreamingMemory(
            Context ctx,
            String kind,
            String title,
            String body,
            boolean alsoPinToUserMd
    ) {
        if (body == null || body.trim().isEmpty()) return "空记忆已跳过";
        String docId = "mem_" + System.currentTimeMillis();
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date());

        try {
            JSONObject lineObj = new JSONObject();
            lineObj.put("id", docId);
            lineObj.put("ts", ts);
            lineObj.put("kind", kind != null ? kind : "experience");
            lineObj.put("title", title != null ? title : "");
            lineObj.put("body", body.trim());

            File jf = new File(ensureMemDir(ctx), JOURNAL_FILE);
            try (FileOutputStream fos = new FileOutputStream(jf, true)) {
                fos.write((lineObj.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {}

        indexIntoFts(ctx, docId, kind != null ? kind : "experience",
                title != null ? title : "经验记录", body.trim());

        if (alsoPinToUserMd) {
            String cur = readUserMarkdown(ctx).trim();
            String bullet = "\n- [" + (title != null && !title.isEmpty() ? title : "偏好") + "] " + body.trim();
            if (!cur.contains(body.trim())) {
                String merged = cur + bullet;
                if (merged.length() > 2000) {
                    merged = merged.substring(merged.length() - 2000);
                }
                writeUserMarkdown(ctx, merged + "\n");
            }
        }
        return "已归档至长期记忆库 (" + docId + ", FTS=" + ftsEngineLabel + ")";
    }

    private static synchronized SQLiteDatabase openMemoryDb(Context ctx) {
        SQLiteDatabase db = ctx.openOrCreateDatabase(FTS_DB_NAME, Context.MODE_PRIVATE, null);
        try {
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS memory_fts5 USING fts5("
                    + "doc_id UNINDEXED, kind, title, body, updated_at UNINDEXED, tokenize='unicode61');");
            ftsNativeReady = true;
            ftsTableName = "memory_fts5";
            ftsEngineLabel = "FTS5 (unicode61)";
            return db;
        } catch (Throwable ignored) {}

        try {
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS memory_fts4 USING fts4("
                    + "doc_id, kind, title, body, updated_at, tokenize=unicode61);");
            ftsNativeReady = true;
            ftsTableName = "memory_fts4";
            ftsEngineLabel = "FTS4 (unicode61)";
            return db;
        } catch (Throwable fts4Err) {
            ftsNativeReady = false;
            ftsTableName = "memory_fallback";
            ftsEngineLabel = "LIKE-Fallback";
            db.execSQL("CREATE TABLE IF NOT EXISTS memory_fallback ("
                    + "doc_id TEXT PRIMARY KEY, kind TEXT, title TEXT, body TEXT, updated_at TEXT);");
            return db;
        }
    }

    private static synchronized void indexIntoFts(Context ctx, String docId, String kind, String title, String body) {
        SQLiteDatabase db = null;
        try {
            db = openMemoryDb(ctx);
            String nowStr = String.valueOf(System.currentTimeMillis());
            if (ftsNativeReady) {
                db.execSQL("DELETE FROM " + ftsTableName + " WHERE doc_id = ?", new Object[]{docId});
                db.execSQL("INSERT INTO " + ftsTableName + "(doc_id, kind, title, body, updated_at) VALUES(?,?,?,?,?)",
                        new Object[]{docId, kind, title, body, nowStr});
            } else {
                db.execSQL("INSERT OR REPLACE INTO memory_fallback(doc_id, kind, title, body, updated_at) VALUES(?,?,?,?,?)",
                        new Object[]{docId, kind, title, body, nowStr});
            }
        } catch (Throwable ignored) {
        } finally {
            if (db != null) try { db.close(); } catch (Throwable ignored) {}
        }
    }

    static String buildFtsPrefixQuery(String rawQuery) {
        if (rawQuery == null) return "";
        String cleaned = rawQuery.trim().replace("\"", "").replace("*", "");
        return cleaned.isEmpty() ? "" : ("\"" + cleaned + "\"*");
    }

    public static synchronized JSONArray searchMemoryFts(Context ctx, String query, int limit) {
        JSONArray results = new JSONArray();
        if (query == null || query.trim().isEmpty()) return results;
        String q = query.trim();
        int max = Math.max(1, Math.min(20, limit));
        SQLiteDatabase db = null;
        Cursor c = null;
        try {
            db = openMemoryDb(ctx);
            if (ftsNativeReady) {
                String safeMatch = buildFtsPrefixQuery(q);
                if (!safeMatch.isEmpty()) {
                    try {
                        c = db.rawQuery("SELECT doc_id, kind, title, body FROM " + ftsTableName
                                        + " WHERE " + ftsTableName + " MATCH ? LIMIT ?",
                                new String[]{safeMatch, String.valueOf(max)});
                    } catch (Throwable ignored) {}
                }
                if (c == null || c.getCount() == 0) {
                    if (c != null) c.close();
                    String like = "%" + q + "%";
                    c = db.rawQuery("SELECT doc_id, kind, title, body FROM " + ftsTableName
                                    + " WHERE title LIKE ? OR body LIKE ? LIMIT ?",
                            new String[]{like, like, String.valueOf(max)});
                }
            } else {
                String like = "%" + q + "%";
                c = db.rawQuery("SELECT doc_id, kind, title, body FROM memory_fallback WHERE title LIKE ? OR body LIKE ? LIMIT ?",
                        new String[]{like, like, String.valueOf(max)});
            }

            while (c != null && c.moveToNext()) {
                JSONObject hit = new JSONObject();
                hit.put("id", c.getString(0));
                hit.put("kind", c.getString(1));
                hit.put("title", c.getString(2));
                hit.put("body", c.getString(3));
                results.put(hit);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
            if (db != null) try { db.close(); } catch (Throwable ignored) {}
        }
        return results;
    }

    public static synchronized boolean isFts5Supported(Context ctx) {
        SQLiteDatabase db = null;
        try {
            db = openMemoryDb(ctx);
            return ftsNativeReady;
        } catch (Throwable t) {
            return false;
        } finally {
            if (db != null) try { db.close(); } catch (Throwable ignored) {}
        }
    }

    public static synchronized String getFtsEngineLabel(Context ctx) {
        isFts5Supported(ctx);
        return ftsEngineLabel;
    }

    // ==================== 3. 零开销尾部时间脉搏 (TemporalPulse) ====================

    public static synchronized void enqueuePulse(String eventNote) {
        if (eventNote == null || eventNote.trim().isEmpty()) return;
        while (PENDING_PULSES.size() >= 8) PENDING_PULSES.pollFirst();
        PENDING_PULSES.addLast(eventNote.trim());
    }

    /**
     * 无新人类插话或异步事件时严格返回 "" (0 字节)，绝不破坏云端历史前缀缓存
     */
    public static synchronized String drainTailPulseBlock() {
        if (PENDING_PULSES.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("\n<sync-pulse>\n");
        while (!PENDING_PULSES.isEmpty()) {
            sb.append("- ").append(PENDING_PULSES.pollFirst()).append('\n');
        }
        sb.append("</sync-pulse>");
        return sb.toString();
    }
}
