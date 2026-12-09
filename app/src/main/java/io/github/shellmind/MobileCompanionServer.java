package io.github.shellmind;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 反向免防火墙手机端伴侣服务端 (MobileCompanionServer :8953 HTTP + :8954 UDP + mDNS)：
 * 1. 让电脑端 dsh-luban 主动连接手机（绕开 Windows 入站防火墙对 :8952 的拦截）；
 * 2. 提供 6 位一次性配对码交换 Bearer Token (/companion/pair)、状态探测 (/companion/ping)、
 *    手机后台副屏执行 (/companion/exec) 与反向请求队列 (/companion/outbox + /companion/inbox)。
 */
public class MobileCompanionServer {

    public static final int DEFAULT_HTTP_PORT = 8953;
    public static final int DEFAULT_DISCOVERY_PORT = 8954;
    private static final int MAX_REQUEST_BODY_BYTES = 2 * 1024 * 1024;
    private static final String DISCOVERY_MAGIC = "DSH_LUBAN_DISCOVER";

    public interface ConfigBridge {
        String getPairCode();
        String getLubanToken();
        void savePairing(String lubanUrl, String lubanToken, String desktopName);
        String getDeviceId();
        String getDeviceName();
        JSONArray getCapabilities();
        boolean isVirtualDisplayReady();
        JSONObject executeMobileOp(String op, JSONObject params);
    }

    private static final class PendingRequest {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile JSONObject response;
    }

    private static volatile MobileCompanionServer sActiveInstance;

    private final int requestedPort;
    private final boolean enableDiscovery;
    private final ConfigBridge bridge;
    private final Context appContext;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ConcurrentLinkedQueue<JSONObject> pendingOutbox = new ConcurrentLinkedQueue<>();
    private final ConcurrentHashMap<String, PendingRequest> pendingAwaiters = new ConcurrentHashMap<>();

    private volatile ServerSocket serverSocket;
    private volatile DatagramSocket udpSocket;
    private volatile int actualPort = -1;
    private volatile ExecutorService workerPool;
    private volatile Thread acceptThread;
    private volatile Thread udpThread;
    private volatile NsdManager.RegistrationListener nsdListener;

    public MobileCompanionServer(Context ctx) {
        this(ctx, DEFAULT_HTTP_PORT, true);
    }

    public MobileCompanionServer(Context ctx, int port, boolean enableDiscovery) {
        this.appContext = ctx != null ? ctx.getApplicationContext() : null;
        this.requestedPort = port;
        this.enableDiscovery = enableDiscovery;
        this.bridge = new AndroidConfigBridge(this.appContext);
    }

    public MobileCompanionServer(int port, boolean enableDiscovery, ConfigBridge bridge) {
        if (bridge == null) throw new IllegalArgumentException("bridge must not be null");
        this.appContext = null;
        this.requestedPort = port;
        this.enableDiscovery = enableDiscovery;
        this.bridge = bridge;
    }

    public static synchronized void ensureStarted(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        if (!ConfigManager.isPartEnabled(app, "luban-remote")) return;
        if (sActiveInstance != null && sActiveInstance.isAlive()) return;
        MobileCompanionServer srv = new MobileCompanionServer(app, DEFAULT_HTTP_PORT, true);
        try {
            srv.start();
            sActiveInstance = srv;
        } catch (Throwable t) {
            SelfDiagnostics.log("COMPANION_SRV", "Failed to start :8953 listener: " + t.getMessage());
            srv.stop();
        }
    }

    public static synchronized void stopQuietly() {
        MobileCompanionServer srv = sActiveInstance;
        sActiveInstance = null;
        if (srv != null) {
            srv.stop();
        }
    }

    public static boolean isRunning() {
        MobileCompanionServer srv = sActiveInstance;
        return srv != null && srv.isAlive();
    }

    public static int getActivePort() {
        MobileCompanionServer srv = sActiveInstance;
        return srv != null && srv.isAlive() ? srv.getPort() : -1;
    }

    public static JSONObject enqueueReverseCommandAndAwait(JSONObject payload, long timeoutMs) {
        MobileCompanionServer srv = sActiveInstance;
        if (srv == null || !srv.isAlive()) return null;
        return srv.enqueueAndAwaitReverse(payload, timeoutMs);
    }

    public synchronized void start() throws IOException {
        if (running.get()) return;
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(requestedPort));
        this.serverSocket = ss;
        this.actualPort = ss.getLocalPort();
        this.running.set(true);
        sActiveInstance = this;

        this.workerPool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "sm_companion_http_worker");
            t.setDaemon(true);
            return t;
        });

        Thread at = new Thread(this::acceptLoop, "sm_companion_http_accept");
        at.setDaemon(true);
        this.acceptThread = at;
        at.start();

        if (enableDiscovery) {
            startUdpDiscovery();
            registerNsdServiceQuietly();
        }
    }

    public synchronized void stop() {
        running.set(false);
        if (sActiveInstance == this) {
            sActiveInstance = null;
        }
        unregisterNsdServiceQuietly();
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (Throwable ignored) {}
        try {
            if (udpSocket != null) udpSocket.close();
        } catch (Throwable ignored) {}
        serverSocket = null;
        udpSocket = null;
        actualPort = -1;

        for (Map.Entry<String, PendingRequest> entry : pendingAwaiters.entrySet()) {
            entry.getValue().latch.countDown();
        }
        pendingAwaiters.clear();
        pendingOutbox.clear();

        if (workerPool != null) {
            workerPool.shutdownNow();
            workerPool = null;
        }
    }

    public boolean isAlive() {
        ServerSocket ss = serverSocket;
        return running.get() && ss != null && !ss.isClosed();
    }

    public int getPort() {
        return actualPort;
    }

    public JSONObject enqueueAndAwaitReverse(JSONObject payload, long timeoutMs) {
        if (!isAlive() || payload == null) return null;
        String reqId = "rev_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        PendingRequest pending = new PendingRequest();
        pendingAwaiters.put(reqId, pending);
        try {
            JSONObject item = new JSONObject();
            item.put("reqId", reqId);
            item.put("payload", payload);
            pendingOutbox.offer(item);

            boolean done = pending.latch.await(Math.max(100L, timeoutMs), TimeUnit.MILLISECONDS);
            return done ? pending.response : null;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Throwable ignored) {
            return null;
        } finally {
            pendingAwaiters.remove(reqId);
        }
    }

    private void acceptLoop() {
        while (running.get()) {
            ServerSocket ss = serverSocket;
            if (ss == null || ss.isClosed()) break;
            try {
                Socket client = ss.accept();
                ExecutorService pool = workerPool;
                if (pool != null && !pool.isShutdown()) {
                    pool.execute(() -> handleClient(client));
                } else {
                    client.close();
                }
            } catch (IOException ioe) {
                if (!running.get()) break;
            }
        }
    }

    private void handleClient(Socket client) {
        try (Socket sock = client) {
            sock.setSoTimeout(10000);
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = sock.getOutputStream();

            String requestLine = readHeaderLine(in);
            if (requestLine == null || requestLine.trim().isEmpty()) {
                return;
            }
            String[] reqParts = requestLine.trim().split("\\s+");
            if (reqParts.length < 2) {
                writeJsonResponse(out, 400, errorJson("bad_request"));
                return;
            }
            String method = reqParts[0].toUpperCase(Locale.ROOT);
            String rawPath = reqParts[1];
            int qIdx = rawPath.indexOf('?');
            String path = qIdx >= 0 ? rawPath.substring(0, qIdx) : rawPath;

            int contentLength = 0;
            boolean chunked = false;
            String authHeader = "";
            String line;
            while ((line = readHeaderLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon <= 0) continue;
                String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String val = line.substring(colon + 1).trim();
                if ("content-length".equals(name)) {
                    try {
                        contentLength = Math.max(0, Integer.parseInt(val));
                    } catch (NumberFormatException ignored) {}
                } else if ("transfer-encoding".equals(name) && val.toLowerCase(Locale.ROOT).contains("chunked")) {
                    chunked = true;
                } else if ("authorization".equals(name)) {
                    authHeader = val;
                }
            }

            byte[] bodyBytes = new byte[0];
            if (chunked) {
                bodyBytes = readChunkedBody(in);
            } else if (contentLength > 0) {
                if (contentLength > MAX_REQUEST_BODY_BYTES) {
                    writeJsonResponse(out, 413, errorJson("payload_too_large"));
                    return;
                }
                bodyBytes = readExactBytes(in, contentLength);
            }

            routeRequest(method, path, extractBearerToken(authHeader),
                    new String(bodyBytes, StandardCharsets.UTF_8), out);
        } catch (Throwable ignored) {
        }
    }

    private void routeRequest(String method, String path, String bearer, String bodyStr, OutputStream out)
            throws IOException {
        if ("GET".equals(method) && "/companion/ping".equals(path)) {
            JSONObject resp = new JSONObject();
            try {
                String tok = safeTrim(bridge.getLubanToken());
                resp.put("ok", true);
                resp.put("service", "shellmind-mobile");
                resp.put("contractVersion", 2);
                resp.put("port", getPort());
                resp.put("deviceId", safeTrim(bridge.getDeviceId()));
                resp.put("deviceName", safeTrim(bridge.getDeviceName()));
                resp.put("capabilities", bridge.getCapabilities());
                resp.put("virtualDisplayReady", bridge.isVirtualDisplayReady());
                resp.put("paired", !tok.isEmpty());
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, resp);
            return;
        }

        if ("POST".equals(method) && "/companion/pair".equals(path)) {
            JSONObject req = parseJsonObjectSafe(bodyStr);
            if (req == null) {
                SelfDiagnostics.log("COMPANION", "pair failed: invalid_json");
                writeJsonResponse(out, 400, errorJson("invalid_json"));
                return;
            }
            String pairingCode = safeTrim(req.optString("pairingCode", ""));
            String savedCode = safeTrim(bridge.getPairCode());
            String savedToken = safeTrim(bridge.getLubanToken());
            boolean codeMatch = !savedCode.isEmpty() && !pairingCode.isEmpty()
                    && constantTimeEquals(savedCode, pairingCode);
            boolean bearerMatch = !savedToken.isEmpty() && !bearer.isEmpty()
                    && constantTimeEquals(savedToken, bearer);
            String desktopName = safeTrim(req.optString("desktopName", ""));
            if (!codeMatch && !bearerMatch) {
                SelfDiagnostics.log("COMPANION", "pair failed: invalid_pairing_code desktop="
                        + (desktopName.isEmpty() ? "-" : desktopName));
                writeJsonResponse(out, 403, errorJson("invalid_pairing_code"));
                return;
            }

            String lubanUrl = safeTrim(req.optString("lubanUrl", ""));
            String lubanToken = safeTrim(req.optString("lubanToken", ""));
            bridge.savePairing(lubanUrl, lubanToken, desktopName);
            SelfDiagnostics.log("COMPANION", "pair ok: desktop="
                    + (desktopName.isEmpty() ? "-" : desktopName)
                    + " url=" + (lubanUrl.isEmpty() ? "-" : lubanUrl));
            CommandCoordinator.notifyConfigUpdated();

            JSONObject resp = new JSONObject();
            try {
                resp.put("ok", true);
                resp.put("deviceId", safeTrim(bridge.getDeviceId()));
                resp.put("deviceName", safeTrim(bridge.getDeviceName()));
                resp.put("capabilities", bridge.getCapabilities());
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, resp);
            return;
        }

        if ("POST".equals(method) && "/companion/exec".equals(path)) {
            if (!isAuthorized(bearer)) {
                SelfDiagnostics.log("COMPANION", "exec failed: unauthorized");
                writeJsonResponse(out, 401, errorJson("unauthorized"));
                return;
            }
            JSONObject req = parseJsonObjectSafe(bodyStr);
            if (req == null) {
                SelfDiagnostics.log("COMPANION", "exec failed: invalid_json");
                writeJsonResponse(out, 400, errorJson("invalid_json"));
                return;
            }
            String actionId = safeTrim(req.optString("actionId", ""));
            String ticketId = safeTrim(req.optString("ticketId", ""));
            String op = safeTrim(req.optString("op", ""));
            JSONObject params = req.optJSONObject("params");
            if (params == null) params = req.optJSONObject("args");
            if (params == null) params = new JSONObject();

            JSONObject res = bridge.executeMobileOp(op, params);
            if (res == null) res = errorJson("exec_returned_null");
            boolean ok = res.optBoolean("ok", !res.has("error"));
            SelfDiagnostics.log("COMPANION", "exec op=" + (op.isEmpty() ? "-" : op)
                    + " ticketId=" + (ticketId.isEmpty() ? "-" : ticketId)
                    + " ok=" + ok);
            try {
                if (!actionId.isEmpty()) res.put("actionId", actionId);
                if (!ticketId.isEmpty()) res.put("ticketId", ticketId);
                String currentApp = res.optString("currentApp",
                        res.optString("packageName", res.optString("pkg", "")));
                if (!currentApp.isEmpty()) res.put("currentApp", currentApp);
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, res);
            return;
        }

        if ("GET".equals(method) && "/companion/outbox".equals(path)) {
            if (!isAuthorized(bearer)) {
                writeJsonResponse(out, 401, errorJson("unauthorized"));
                return;
            }
            JSONArray requests = new JSONArray();
            for (int i = 0; i < 32; i++) {
                JSONObject next = pendingOutbox.poll();
                if (next == null) break;
                requests.put(next);
            }
            JSONObject resp = new JSONObject();
            try {
                resp.put("ok", true);
                resp.put("requests", requests);
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, resp);
            return;
        }

        if ("POST".equals(method) && "/companion/inbox".equals(path)) {
            if (!isAuthorized(bearer)) {
                writeJsonResponse(out, 401, errorJson("unauthorized"));
                return;
            }
            JSONObject req = parseJsonObjectSafe(bodyStr);
            if (req == null) {
                writeJsonResponse(out, 400, errorJson("invalid_json"));
                return;
            }
            String reqId = safeTrim(req.optString("reqId", ""));
            if (reqId.isEmpty()) {
                writeJsonResponse(out, 400, errorJson("missing_reqId"));
                return;
            }
            PendingRequest pending = pendingAwaiters.get(reqId);
            if (pending != null) {
                pending.response = req;
                pending.latch.countDown();
            }
            JSONObject resp = new JSONObject();
            try {
                resp.put("ok", true);
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, resp);
            return;
        }

        writeJsonResponse(out, 404, errorJson("not_found"));
    }

    private boolean isAuthorized(String bearer) {
        String savedToken = safeTrim(bridge.getLubanToken());
        if (savedToken.isEmpty()) return false;
        return !bearer.isEmpty() && constantTimeEquals(savedToken, bearer);
    }

    static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }

    private void startUdpDiscovery() {
        try {
            DatagramSocket ds = new DatagramSocket(null);
            ds.setReuseAddress(true);
            ds.bind(new InetSocketAddress(DEFAULT_DISCOVERY_PORT));
            this.udpSocket = ds;
            Thread ut = new Thread(() -> {
                byte[] buf = new byte[512];
                while (running.get() && !ds.isClosed()) {
                    try {
                        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                        ds.receive(pkt);
                        String msg = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), StandardCharsets.UTF_8).trim();
                        if (msg.contains(DISCOVERY_MAGIC)) {
                            JSONObject reply = new JSONObject();
                            reply.put("service", "shellmind-mobile");
                            reply.put("contractVersion", 2);
                            reply.put("port", getPort());
                            reply.put("deviceId", safeTrim(bridge.getDeviceId()));
                            reply.put("deviceName", safeTrim(bridge.getDeviceName()));
                            byte[] outBytes = reply.toString().getBytes(StandardCharsets.UTF_8);
                            DatagramPacket respPkt = new DatagramPacket(
                                    outBytes, outBytes.length, pkt.getAddress(), pkt.getPort());
                            ds.send(respPkt);
                        }
                    } catch (Throwable ignored) {
                        if (!running.get()) break;
                    }
                }
            }, "sm_companion_udp_discovery");
            ut.setDaemon(true);
            this.udpThread = ut;
            ut.start();
        } catch (Throwable t) {
            SelfDiagnostics.log("COMPANION_SRV", "UDP discovery bind skipped: " + t.getMessage());
        }
    }

    private void registerNsdServiceQuietly() {
        if (appContext == null || actualPort <= 0) return;
        try {
            NsdManager nsd = (NsdManager) appContext.getSystemService(Context.NSD_SERVICE);
            if (nsd == null) return;
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceName("ShellMind-" + safeTrim(bridge.getDeviceId()));
            info.setServiceType("_shellmind._tcp.");
            info.setPort(actualPort);
            NsdManager.RegistrationListener listener = new NsdManager.RegistrationListener() {
                @Override public void onRegistrationFailed(NsdServiceInfo si, int errorCode) {}
                @Override public void onUnregistrationFailed(NsdServiceInfo si, int errorCode) {}
                @Override public void onServiceRegistered(NsdServiceInfo si) {}
                @Override public void onServiceUnregistered(NsdServiceInfo si) {}
            };
            this.nsdListener = listener;
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (Throwable ignored) {}
    }

    private void unregisterNsdServiceQuietly() {
        if (appContext == null || nsdListener == null) return;
        try {
            NsdManager nsd = (NsdManager) appContext.getSystemService(Context.NSD_SERVICE);
            if (nsd != null) nsd.unregisterService(nsdListener);
        } catch (Throwable ignored) {
        } finally {
            nsdListener = null;
        }
    }

    private static String extractBearerToken(String authHeader) {
        if (authHeader == null) return "";
        String trimmed = authHeader.trim();
        if (trimmed.length() >= 7 && trimmed.substring(0, 7).equalsIgnoreCase("Bearer ")) {
            return trimmed.substring(7).trim();
        }
        return "";
    }

    private static JSONObject parseJsonObjectSafe(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new JSONObject();
        try {
            return new JSONObject(raw);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static JSONObject errorJson(String err) {
        JSONObject j = new JSONObject();
        try {
            j.put("ok", false);
            j.put("error", err);
        } catch (Throwable ignored) {}
        return j;
    }

    private static String safeTrim(String s) {
        return s != null ? s.trim() : "";
    }

    private static void writeJsonResponse(OutputStream out, int statusCode, JSONObject body) throws IOException {
        byte[] bodyBytes = (body != null ? body.toString() : "{}").getBytes(StandardCharsets.UTF_8);
        String statusText;
        switch (statusCode) {
            case 200: statusText = "OK"; break;
            case 400: statusText = "Bad Request"; break;
            case 401: statusText = "Unauthorized"; break;
            case 403: statusText = "Forbidden"; break;
            case 404: statusText = "Not Found"; break;
            case 413: statusText = "Payload Too Large"; break;
            default: statusText = "Error"; break;
        }
        String headers = "HTTP/1.1 " + statusCode + " " + statusText + "\r\n"
                + "Content-Type: application/json; charset=UTF-8\r\n"
                + "Content-Length: " + bodyBytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.write(bodyBytes);
        out.flush();
    }

    private static String readHeaderLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
            if (buf.size() > 8192) throw new IOException("HTTP header line too long");
        }
        if (b == -1 && buf.size() == 0) return null;
        return new String(buf.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static byte[] readExactBytes(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) break;
            off += n;
        }
        if (off < len) {
            byte[] partial = new byte[off];
            System.arraycopy(buf, 0, partial, 0, off);
            return partial;
        }
        return buf;
    }

    private static byte[] readChunkedBody(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readHeaderLine(in);
            if (sizeLine == null) break;
            int semi = sizeLine.indexOf(';');
            String hex = (semi >= 0 ? sizeLine.substring(0, semi) : sizeLine).trim();
            if (hex.isEmpty()) continue;
            int chunkSize = Integer.parseInt(hex, 16);
            if (chunkSize <= 0) {
                readHeaderLine(in);
                break;
            }
            if (out.size() + chunkSize > MAX_REQUEST_BODY_BYTES) {
                throw new IOException("Chunked payload too large");
            }
            byte[] chunk = readExactBytes(in, chunkSize);
            out.write(chunk);
            readHeaderLine(in);
        }
        return out.toByteArray();
    }

    private static final class AndroidConfigBridge implements ConfigBridge {
        private final Context appCtx;

        AndroidConfigBridge(Context appCtx) {
            this.appCtx = appCtx;
        }

        @Override
        public String getPairCode() {
            return appCtx != null ? ConfigManager.getOrCreateLubanPairCode(appCtx) : "";
        }

        @Override
        public String getLubanToken() {
            return appCtx != null ? ConfigManager.getLubanToken(appCtx) : "";
        }

        @Override
        public void savePairing(String lubanUrl, String lubanToken, String desktopName) {
            if (appCtx == null) return;
            ConfigManager.saveLubanPairing(appCtx, lubanUrl, lubanToken, null);
            if (desktopName != null && !desktopName.isEmpty()) {
                ConfigManager.prefs(appCtx).edit().putString("luban_desktop_name", desktopName).apply();
            }
            if (lubanToken != null && !lubanToken.isEmpty()) {
                LubanRemoteClient.startOrEnsureMobileWorkerLoop(appCtx);
            }
        }

        @Override
        public String getDeviceId() {
            String name = getDeviceName();
            if (appCtx == null) return "shellmind-android";
            String id = "";
            try {
                id = Settings.Secure.getString(appCtx.getContentResolver(), Settings.Secure.ANDROID_ID);
            } catch (Throwable ignored) {}
            if (id == null || id.trim().isEmpty()) {
                id = "shellmind-" + Math.abs(name.hashCode());
            }
            return id.trim();
        }

        @Override
        public String getDeviceName() {
            String m = Build.MODEL;
            return (m != null && !m.trim().isEmpty()) ? m.trim() : "Android-Phone";
        }

        @Override
        public JSONArray getCapabilities() {
            JSONArray capList = new JSONArray();
            if (PrivilegeExecutor.isShizukuGranted()) capList.put("virtual_display");
            capList.put("a11y_enhanced_web");
            capList.put("app_recipes");
            capList.put("handoff_human");
            capList.put("reverse_companion");
            return capList;
        }

        @Override
        public boolean isVirtualDisplayReady() {
            return PrivilegeExecutor.isShizukuGranted();
        }

        @Override
        public JSONObject executeMobileOp(String op, JSONObject params) {
            return BgVirtualDisplayManager.executeMobileOp(appCtx, op, params);
        }
    }
}
