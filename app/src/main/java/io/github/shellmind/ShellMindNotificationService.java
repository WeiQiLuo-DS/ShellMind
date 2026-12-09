package io.github.shellmind;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Intent;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 实时通知感知与免解锁 RemoteInput 秒回服务：
 * 1. 自动识别快递取件码/驿站通知并写入「一本多相跑腿账本」(PocketLedger)；
 * 2. 缓存近期支持直接回复的通知动作（微信/QQ/短信等），支持锁屏或游戏悬浮态 0 切屏秒回。
 */
public class ShellMindNotificationService extends NotificationListenerService {

    public static class ReplyActionHolder {
        public final String key;
        public final String packageName;
        public final String senderTitle;
        public final String previewText;
        public final PendingIntent pendingIntent;
        public final RemoteInput[] remoteInputs;
        public final long timestamp;

        public ReplyActionHolder(String key, String packageName, String senderTitle, String previewText,
                                 PendingIntent pendingIntent, RemoteInput[] remoteInputs, long timestamp) {
            this.key = key;
            this.packageName = packageName;
            this.senderTitle = senderTitle;
            this.previewText = previewText;
            this.pendingIntent = pendingIntent;
            this.remoteInputs = remoteInputs;
            this.timestamp = timestamp;
        }
    }

    private static volatile ShellMindNotificationService instance;
    private static final Deque<JSONObject> RECENT_NOTIFS = new ArrayDeque<>();
    private static final Map<String, ReplyActionHolder> REPLY_MAP = new ConcurrentHashMap<>();

    private static final Pattern PICKUP_PATTERN = Pattern.compile(
            "(?:取件码|提货码|取货码|凭取件码|凭提货码)[：:为是\\s]*([A-Za-z0-9\\-]{3,14})");

    static String extractPickupCode(String text) {
        if (text == null || text.isEmpty()) return null;
        Matcher m = PICKUP_PATTERN.matcher(text);
        if (m.find()) {
            String code = m.group(1);
            if (code != null && !code.isEmpty()) return code;
        }
        return null;
    }

    public static boolean isServiceConnected() {
        return instance != null;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instance = this;
    }

    @Override
    public void onListenerDisconnected() {
        if (instance == this) instance = null;
        super.onListenerDisconnected();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || !ConfigManager.isPartEnabled(this, "notif-responder")) return;
        String pkg = sbn.getPackageName();
        if ("io.github.shellmind".equals(pkg)) return;

        Notification n = sbn.getNotification();
        if (n == null || n.extras == null) return;

        CharSequence titleCs = n.extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence textCs = n.extras.getCharSequence(Notification.EXTRA_TEXT);
        String title = titleCs != null ? titleCs.toString().trim() : "";
        String text = textCs != null ? textCs.toString().trim() : "";
        if (title.isEmpty() && text.isEmpty()) return;

        // 1. 记录最近 25 条通知摘要（仅驻留本地内存供本机查询）
        try {
            JSONObject item = new JSONObject();
            item.put("key", sbn.getKey());
            item.put("pkg", pkg);
            item.put("title", title);
            item.put("text", text.length() > 160 ? text.substring(0, 160) : text);
            item.put("ts", sbn.getPostTime());

            boolean canReply = extractReplyAction(sbn.getKey(), pkg, title, text, n);
            item.put("canReply", canReply);

            synchronized (RECENT_NOTIFS) {
                while (RECENT_NOTIFS.size() >= 25) RECENT_NOTIFS.pollLast();
                RECENT_NOTIFS.push(item);
            }
        } catch (Throwable ignored) {}

        // 2. 自动识别快递取件码并记入瞬态跑腿账本 PocketLedger
        if (ConfigManager.isPartEnabled(this, "dual-memory")) {
            String combined = title + " " + text;
            String code = extractPickupCode(combined);
            if (code != null) {
                DualMemoryVault.addPocketItem(
                        this,
                        "pickup",
                        "取件码 " + code,
                        combined.length() > 100 ? combined.substring(0, 100) : combined,
                        36
                );
            }
        }
    }

    private boolean extractReplyAction(String key, String pkg, String title, String text, Notification n) {
        if (n.actions == null) return false;
        for (Notification.Action act : n.actions) {
            if (act == null || act.actionIntent == null) continue;
            RemoteInput[] inputs = act.getRemoteInputs();
            if (inputs != null && inputs.length > 0) {
                ReplyActionHolder holder = new ReplyActionHolder(
                        key, pkg, title, text, act.actionIntent, inputs, System.currentTimeMillis());
                REPLY_MAP.put(key, holder);
                REPLY_MAP.put("LAST:" + pkg, holder);
                if (!title.isEmpty()) {
                    REPLY_MAP.put("SENDER:" + title, holder);
                }
                REPLY_MAP.put("LATEST_ANY", holder);
                return true;
            }
        }
        return false;
    }

    public static JSONArray getRecentNotificationsJson() {
        JSONArray arr = new JSONArray();
        synchronized (RECENT_NOTIFS) {
            for (JSONObject o : RECENT_NOTIFS) arr.put(o);
        }
        return arr;
    }

    /**
     * 免解锁后台直接通过 RemoteInput 回复通知（target 可传通知 key、发送人名称、包名或留空回复最新一条）
     */
    public static String replyDirect(android.content.Context ctx, String target, String message) {
        if (message == null || message.trim().isEmpty()) {
            return "回复内容不能为空";
        }
        ReplyActionHolder holder = null;
        if (target != null && !target.trim().isEmpty()) {
            String t = target.trim();
            holder = REPLY_MAP.get(t);
            if (holder == null) holder = REPLY_MAP.get("SENDER:" + t);
            if (holder == null) holder = REPLY_MAP.get("LAST:" + t);
            if (holder == null) {
                for (ReplyActionHolder h : REPLY_MAP.values()) {
                    if (h.senderTitle.contains(t) || h.packageName.contains(t)) {
                        holder = h;
                        break;
                    }
                }
            }
            if (holder == null) {
                return "未找到联系人或应用「" + target.trim() + "」的近期可回复通知，为避免发错人已取消。";
            }
        } else {
            holder = REPLY_MAP.get("LATEST_ANY");
        }
        if (holder == null) {
            return "当前没有可直接回复的近期通知。";
        }

        try {
            Intent localIntent = new Intent();
            Bundle bundle = new Bundle();
            for (RemoteInput ri : holder.remoteInputs) {
                bundle.putCharSequence(ri.getResultKey(), message);
            }
            RemoteInput.addResultsToIntent(holder.remoteInputs, localIntent, bundle);
            holder.pendingIntent.send(ctx, 0, localIntent);
            FeedbackController.pulseSuccess(ctx);
            return "✅ 已免切屏后台秒回「" + holder.senderTitle + "」：" + message;
        } catch (Throwable e) {
            return "⚠ 免解锁回复失败: " + e.getMessage();
        }
    }
}
