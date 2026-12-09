package io.github.shellmind;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * 桌面端鲁班工作台 (dsh-luban, 默认 127.0.0.1:8952/api/workbench-v2) 双向远控客户端 (Joint Contract v1)：
 * 1. GET  /remote/state?sinceSeq=<N>&workspaceDir=<encoded> (Bearer <token>) 增量拉取状态与 question.opened；
 * 2. POST /remote/command?workspaceDir=<encoded> 发送远控指令（如 /continue, /compact, /decide <qid> <1..N>）；
 * 3. 自动为拍板指令附加幂等键 idempotencyKey = "q:" + questionId + ":" + oneBasedIdx，防止弱网重复触发。
 */
public class LubanRemoteClient {

    private static volatile long lastSeq = 0;

    public static class ProbeStatus {
        public final boolean reachable;
        public final boolean authorized;
        public final int httpCode;
        public final String message;
        public final JSONObject statePayload;

        public ProbeStatus(boolean reachable, boolean authorized, int httpCode, String message, JSONObject statePayload) {
            this.reachable = reachable;
            this.authorized = authorized;
            this.httpCode = httpCode;
            this.message = message;
            this.statePayload = statePayload;
        }
    }

    public static ProbeStatus probeAndFetchState(Context ctx, boolean resetSeq) {
        if (!ConfigManager.isPartEnabled(ctx, "luban-remote")) {
            return new ProbeStatus(false, false, 0, "桌面鲁班远控零件已关闭", null);
        }
        if (resetSeq) lastSeq = 0;
        String base = trimSlash(ConfigManager.getLubanUrl(ctx));
        String token = ConfigManager.getLubanToken(ctx);
        String ws = ConfigManager.getLubanWorkspace(ctx);

        StringBuilder urlSb = new StringBuilder(base)
                .append("/remote/state?sinceSeq=").append(lastSeq);
        if (!ws.isEmpty()) {
            urlSb.append("&workspaceDir=").append(Uri.encode(ws));
        }

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlSb.toString()).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(1800);
            conn.setReadTimeout(3500);
            if (!token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }

            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());

            if (code >= 200 && code < 300) {
                JSONObject json = body.isEmpty() ? new JSONObject() : new JSONObject(body);
                long seq = json.optLong("seq", lastSeq);
                if (seq > lastSeq) lastSeq = seq;

                JSONObject activeQ = extractOpenQuestion(json);
                if (activeQ != null) {
                    OverlayHudManager.renderLubanQuestion(ctx, activeQ);
                }
                return new ProbeStatus(true, true, code,
                        "桌面端 dsh-luban 在线已鉴权 (seq=" + lastSeq + ")", json);
            }

            if (code == 401 || code == 403) {
                return new ProbeStatus(true, false, code,
                        "桌面端 dsh-luban 在线 (:8952 端口已通，HTTP " + code + " 等待配对 Token 或在桌面端开启 remote-commander)",
                        null);
            }

            return new ProbeStatus(true, false, code, "桌面端返回 HTTP " + code + ": " + body, null);
        } catch (Throwable e) {
            return new ProbeStatus(false, false, -1,
                    "未探测到桌面端 (:8952 离线或未配置局域网地址: " + e.getMessage() + ")", null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static String sendRemoteCommand(Context ctx, String command, String idempotencyKey) {
        if (command == null || command.trim().isEmpty()) return "空远控命令";
        String base = trimSlash(ConfigManager.getLubanUrl(ctx));
        String token = ConfigManager.getLubanToken(ctx);
        String ws = ConfigManager.getLubanWorkspace(ctx);

        StringBuilder urlSb = new StringBuilder(base).append("/remote/command");
        if (!ws.isEmpty()) {
            urlSb.append("?workspaceDir=").append(Uri.encode(ws));
        }

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlSb.toString()).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(8000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-workbench-remote", "1");
            if (!token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }

            JSONObject payload = new JSONObject();
            payload.put("text", command.trim());
            payload.put("command", command.trim());
            payload.put("channel", "shellmind");
            payload.put("senderId", android.os.Build.MODEL);
            payload.put("idempotencyKey", (idempotencyKey != null && !idempotencyKey.isEmpty())
                    ? idempotencyKey : ("cmd:" + UUID.randomUUID().toString().substring(0, 12)));

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code >= 200 && code < 300) {
                FeedbackController.pulseSuccess(ctx);
                return "✅ 桌面鲁班已接收指令 `" + command.trim() + "` -> " + (body.isEmpty() ? "OK" : body);
            }
            return "⚠ 桌面鲁班返回 HTTP " + code + ": " + body;
        } catch (Throwable e) {
            return "❌ 桌面鲁班连接失败: " + e.getMessage();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Joint Contract v1 规范拍板：command = "/decide <questionId> <1..N>"，幂等键 = "q:<questionId>:<idx>"
     */
    public static String decideQuestion(Context ctx, String questionId, int oneBasedOptionIndex) {
        String cmd = "/decide " + questionId + " " + oneBasedOptionIndex;
        String idem = "q:" + questionId + ":" + oneBasedOptionIndex;
        return sendRemoteCommand(ctx, cmd, idem);
    }

    private static JSONObject extractOpenQuestion(JSONObject state) {
        if (state == null) return null;
        JSONObject q = state.optJSONObject("openQuestion");
        if (q != null) return q;
        JSONArray questions = state.optJSONArray("questions");
        if (questions != null && questions.length() > 0) {
            return questions.optJSONObject(0);
        }
        JSONArray events = state.optJSONArray("events");
        if (events != null) {
            for (int i = events.length() - 1; i >= 0; i--) {
                JSONObject ev = events.optJSONObject(i);
                if (ev != null && "question.opened".equals(ev.optString("type"))) {
                    return ev.optJSONObject("payload") != null ? ev.optJSONObject("payload") : ev;
                }
            }
        }
        return null;
    }

    private static String trimSlash(String url) {
        if (url == null || url.isEmpty()) return "http://127.0.0.1:8952/api/workbench-v2";
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }
}
