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
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 反向免防火墙手机端伴侣服务端 (MobileCompanionServer v3.2.0 · 动态 HTTP 端口 + UDP + mDNS + MCP)：
 * 1. 默认优先绑定 8953，端口占用时自动回退系统可用动态端口 (port 0)，并通过 mDNS/UDP 广播真实端口；
 * 2. 提供 6 位一次性配对码交换 Token (/companion/pair)、自描述 Manifest (/companion/manifest)、
 *    动态 Skill 文档 (/companion/skill.md)、标准 Streamable-HTTP MCP (/mcp) 与后台执行 (/companion/exec)。
 */
public class MobileCompanionServer {

    public static final int DEFAULT_HTTP_PORT = 8953;
    public static final int DEFAULT_DISCOVERY_PORT = 8954;
    private static final int MAX_REQUEST_BODY_BYTES = 2 * 1024 * 1024;
    static final String DISCOVERY_MAGIC = "DSH_EXOSKELETON_DISCOVER";
    static final String DISCOVERY_FIND_HUB = "DSH_EXOSKELETON_FIND_HUB";
    static final String DISCOVERY_SHELLMIND = "SHELLMIND_DISCOVER";

    public interface ConfigBridge {
        String getPairCode();
        String getHubToken();
        void savePairing(String hubUrl, String hubToken, String desktopName);
        String getDeviceId();
        String getDeviceName();
        JSONArray getCapabilities();
        boolean isVirtualDisplayReady();
        JSONObject executeMobileOp(String op, JSONObject params);

        default JSONArray getCompanionUrls(int activePort) {
            return collectCompanionUrls(activePort);
        }

        default JSONObject getCompanionManifest(int activePort, JSONArray companionUrls) {
            return BgVirtualDisplayManager.buildCompanionManifest(null, activePort, companionUrls);
        }

        default void savePairingWithCandidates(
                String hubUrl, JSONArray hubUrls, int lanPort, String hubToken, String desktopName) {
            String primary = hubUrl;
            if ((primary == null || primary.trim().isEmpty()) && hubUrls != null && hubUrls.length() > 0) {
                primary = hubUrls.optString(0, "").trim();
            }
            savePairing(primary != null ? primary : "", hubToken, desktopName);
        }

        default void onDesktopProgress(
                String requestId,
                String mobileSessionId,
                String stepText,
                boolean backgroundAppActive,
                String appName
        ) {}

        default void onDesktopAsyncReply(
                String requestId,
                String mobileSessionId,
                boolean ok,
                String reply,
                String model,
                String tier,
                String sessionScope,
                String error
        ) {}

        default void onDesktopAsyncReply(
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
            onDesktopAsyncReply(requestId, mobileSessionId, ok, reply, model, tier, sessionScope, error);
        }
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
        if (!ConfigManager.isPartEnabled(app, "exo-remote")) return;
        if (sActiveInstance != null && sActiveInstance.isAlive()) return;
        MobileCompanionServer srv = new MobileCompanionServer(app, DEFAULT_HTTP_PORT, true);
        try {
            srv.start();
            sActiveInstance = srv;
            SelfDiagnostics.log("COMPANION_SRV", "Companion listener started on :" + srv.getPort());
        } catch (Throwable t) {
            SelfDiagnostics.log("COMPANION_SRV", "Failed to start companion listener: " + t.getMessage());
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

    public static JSONArray collectCompanionUrls(int port) {
        JSONArray arr = new JSONArray();
        if (port <= 0) return arr;
        Set<String> urls = new LinkedHashSet<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!(addr instanceof Inet4Address)) continue;
                    String ip = addr.getHostAddress();
                    if (ip != null && !ip.startsWith("127.") && ExoRemoteClient.isLocalOrVirtualLanHost(ip)) {
                        urls.add("http://" + ip + ":" + port);
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (urls.isEmpty()) {
            urls.add("http://127.0.0.1:" + port);
        }
        for (String u : urls) {
            arr.put(u);
        }
        return arr;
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
        try {
            ss.bind(new InetSocketAddress(requestedPort));
        } catch (IOException bindErr) {
            if (requestedPort == 0) {
                try { ss.close(); } catch (Throwable ignored) {}
                throw bindErr;
            }
            try { ss.close(); } catch (Throwable ignored) {}
            ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(0));
            SelfDiagnostics.log("COMPANION_SRV",
                    "Port :" + requestedPort + " busy, dynamically fell back to :" + ss.getLocalPort());
        }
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
            String queryStr = qIdx >= 0 ? rawPath.substring(qIdx + 1) : "";

            int contentLength = 0;
            boolean chunked = false;
            String authHeader = "";
            String companionTokenHeader = "";
            String acceptHeader = "";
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
                } else if ("x-companion-token".equals(name)) {
                    companionTokenHeader = val;
                } else if ("accept".equals(name)) {
                    acceptHeader = val;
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

            String resolvedToken = resolveRequestToken(authHeader, companionTokenHeader, queryStr);
            routeRequest(method, path, resolvedToken, acceptHeader,
                    new String(bodyBytes, StandardCharsets.UTF_8), out);
        } catch (Throwable ignored) {
        }
    }

    private void routeRequest(
            String method,
            String path,
            String authToken,
            String acceptHeader,
            String bodyStr,
            OutputStream out
    ) throws IOException {
        if ("GET".equals(method) && "/companion/ping".equals(path)) {
            JSONObject resp = new JSONObject();
            try {
                String tok = safeTrim(bridge.getHubToken());
                int port = getPort();
                JSONArray urls = bridge.getCompanionUrls(port);
                JSONObject manifest = bridge.getCompanionManifest(port, urls);
                JSONArray savedRecipes = manifest != null ? manifest.optJSONArray("savedRecipes") : null;
                int recipeCount = savedRecipes != null ? savedRecipes.length() : 0;

                resp.put("ok", true);
                resp.put("service", "shellmind-mobile");
                resp.put("version", BuildConfig.VERSION_NAME);
                resp.put("contractVersion", 2);
                resp.put("port", port);
                resp.put("mcpPath", "/mcp");
                resp.put("skillPath", "/companion/skill.md");
                resp.put("companionUrls", urls);
                resp.put("manifestSummary", "ShellMind (Pocket Exoskeleton) v" + BuildConfig.VERSION_NAME + " offscreen Android virtual display & MCP companion");
                resp.put("savedRecipeCount", recipeCount);
                resp.put("deviceId", safeTrim(bridge.getDeviceId()));
                resp.put("deviceName", safeTrim(bridge.getDeviceName()));
                resp.put("capabilities", bridge.getCapabilities());
                resp.put("virtualDisplayReady", bridge.isVirtualDisplayReady());
                resp.put("paired", !tok.isEmpty());
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, resp);
            return;
        }

        if ("GET".equals(method) && "/companion/manifest".equals(path)) {
            if (!isAuthorized(authToken)) {
                writeJsonResponse(out, 401, errorJson("unauthorized"));
                return;
            }
            int port = getPort();
            JSONArray urls = bridge.getCompanionUrls(port);
            JSONObject manifest = bridge.getCompanionManifest(port, urls);
            if (manifest == null) manifest = new JSONObject();
            try {
                if (!manifest.has("ok")) manifest.put("ok", true);
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, manifest);
            return;
        }

        if ("GET".equals(method) && "/companion/skill.md".equals(path)) {
            String savedToken = safeTrim(bridge.getHubToken());
            if (!savedToken.isEmpty() && !isAuthorized(authToken)) {
                writeJsonResponse(out, 401, errorJson("unauthorized"));
                return;
            }
            int port = getPort();
            JSONArray urls = bridge.getCompanionUrls(port);
            JSONObject manifest = bridge.getCompanionManifest(port, urls);
            String md = buildDynamicSkillMarkdown(port, urls, manifest);
            writeTextResponse(out, 200, "text/markdown; charset=UTF-8", md);
            return;
        }

        if ("/mcp".equals(path)) {
            if (!isAuthorized(authToken)) {
                writeJsonResponse(out, 401, errorJson("unauthorized"));
                return;
            }
            if ("GET".equals(method)) {
                if (acceptHeader != null && acceptHeader.toLowerCase(Locale.ROOT).contains("text/event-stream")) {
                    writeMethodNotAllowedResponse(out, "POST");
                    return;
                }
                JSONObject meta = new JSONObject();
                try {
                    meta.put("ok", true);
                    meta.put("protocol", "mcp-streamable-http");
                    meta.put("protocolVersion", "2025-03-26");
                    meta.put("endpoint", "/mcp");
                    meta.put("port", getPort());
                    meta.put("methods", new JSONArray()
                            .put("initialize")
                            .put("notifications/initialized")
                            .put("ping")
                            .put("tools/list")
                            .put("tools/call"));
                    meta.put("serverInfo", new JSONObject()
                            .put("name", "ShellMind")
                            .put("version", BuildConfig.VERSION_NAME));
                } catch (Throwable ignored) {}
                writeJsonResponse(out, 200, meta);
                return;
            }
            if ("POST".equals(method)) {
                handleMcpPost(bodyStr, out);
                return;
            }
            writeMethodNotAllowedResponse(out, "GET, POST");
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
            String savedToken = safeTrim(bridge.getHubToken());
            boolean codeMatch = !savedCode.isEmpty() && !pairingCode.isEmpty()
                    && constantTimeEquals(savedCode, pairingCode);
            boolean bearerMatch = !savedToken.isEmpty() && !authToken.isEmpty()
                    && constantTimeEquals(savedToken, authToken);
            String desktopName = safeTrim(req.optString("desktopName", ""));
            if (!codeMatch && !bearerMatch) {
                SelfDiagnostics.log("COMPANION", "pair failed: invalid_pairing_code desktop="
                        + (desktopName.isEmpty() ? "-" : desktopName));
                writeJsonResponse(out, 403, errorJson("invalid_pairing_code"));
                return;
            }

            String hubUrl = safeTrim(req.optString("hubUrl",
                    req.optString("apiBase", req.optString("url", ""))));
            JSONArray hubUrls = req.optJSONArray("hubUrls");
            if (hubUrls == null) hubUrls = req.optJSONArray("candidateUrls");
            int lanPort = req.optInt("lanPort", -1);
            String hubToken = safeTrim(req.optString("hubToken", req.optString("token", "")));
            bridge.savePairingWithCandidates(hubUrl, hubUrls, lanPort, hubToken, desktopName);
            SelfDiagnostics.log("COMPANION", "pair ok: desktop="
                    + (desktopName.isEmpty() ? "-" : desktopName)
                    + " url=" + (hubUrl.isEmpty() ? "-" : hubUrl));
            CommandCoordinator.notifyConfigUpdated();

            JSONObject resp = new JSONObject();
            try {
                resp.put("ok", true);
                resp.put("port", getPort());
                resp.put("mcpPath", "/mcp");
                resp.put("skillPath", "/companion/skill.md");
                resp.put("deviceId", safeTrim(bridge.getDeviceId()));
                resp.put("deviceName", safeTrim(bridge.getDeviceName()));
                resp.put("capabilities", bridge.getCapabilities());
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, resp);
            return;
        }

        if ("POST".equals(method) && "/companion/exec".equals(path)) {
            if (!isAuthorized(authToken)) {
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
            if (!isAuthorized(authToken)) {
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
            if (!isAuthorized(authToken)) {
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

        if ("POST".equals(method) && "/companion/progress".equals(path)) {
            if (!isAuthorized(authToken)) {
                SelfDiagnostics.log("COMPANION", "progress failed: unauthorized");
                writeJsonResponse(out, 401, errorJson("unauthorized"));
                return;
            }
            JSONObject req = parseJsonObjectSafe(bodyStr);
            if (req == null) {
                SelfDiagnostics.log("COMPANION", "progress failed: invalid_json");
                writeJsonResponse(out, 400, errorJson("invalid_json"));
                return;
            }
            String requestId = safeTrim(req.optString("requestId", ""));
            String mobileSessionId = safeTrim(req.optString("mobileSessionId", ""));
            String stepText = safeTrim(req.optString("stepText",
                    req.optString("progressText", req.optString("step", req.optString("message", "")))));
            boolean backgroundAppActive = req.optBoolean("backgroundAppActive", false);
            String appName = safeTrim(req.optString("appName", req.optString("app", "")));

            bridge.onDesktopProgress(requestId, mobileSessionId, stepText, backgroundAppActive, appName);

            JSONObject resp = new JSONObject();
            try {
                resp.put("ok", true);
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, resp);
            return;
        }

        if ("POST".equals(method) && "/companion/reply".equals(path)) {
            if (!isAuthorized(authToken)) {
                SelfDiagnostics.log("COMPANION", "reply failed: unauthorized");
                writeJsonResponse(out, 401, errorJson("unauthorized"));
                return;
            }
            JSONObject req = parseJsonObjectSafe(bodyStr);
            if (req == null) {
                SelfDiagnostics.log("COMPANION", "reply failed: invalid_json");
                writeJsonResponse(out, 400, errorJson("invalid_json"));
                return;
            }
            String requestId = safeTrim(req.optString("requestId", ""));
            String mobileSessionId = safeTrim(req.optString("mobileSessionId", ""));
            boolean ok = req.optBoolean("ok", true);
            String reply = req.optString("reply", "");
            String model = safeTrim(req.optString("model", ""));
            String tier = safeTrim(req.optString("tier", req.optString("effectiveTier", "")));
            String sessionScope = safeTrim(req.optString("sessionScope", ""));
            String error = safeTrim(req.optString("error", ""));
            String failureKind = safeTrim(req.optString("failureKind", ""));
            String stepReached = safeTrim(req.optString("stepReached", ""));
            String humanReason = safeTrim(req.optString("humanReason", ""));
            String handoffPackage = safeTrim(req.optString("handoffPackage", ""));
            String approvalId = safeTrim(req.optString("approvalId", ""));

            SelfDiagnostics.log("COMPANION", "reply push requestId="
                    + (requestId.isEmpty() ? "-" : requestId)
                    + " ok=" + ok + " scope=" + (sessionScope.isEmpty() ? "-" : sessionScope));
            bridge.onDesktopAsyncReply(
                    requestId, mobileSessionId, ok, reply, model, tier, sessionScope, error,
                    failureKind, stepReached, humanReason, handoffPackage, approvalId);

            JSONObject resp = new JSONObject();
            try {
                resp.put("ok", true);
                resp.put("delivered", true);
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, resp);
            return;
        }

        writeJsonResponse(out, 404, errorJson("not_found"));
    }

    private void handleMcpPost(String bodyStr, OutputStream out) throws IOException {
        JSONObject req = parseJsonObjectSafe(bodyStr);
        if (req == null) {
            writeJsonResponse(out, 400, mcpErrorJson(JSONObject.NULL, -32700, "Parse error"));
            return;
        }
        boolean hasId = req.has("id") && !req.isNull("id");
        Object id = hasId ? req.opt("id") : JSONObject.NULL;
        String method = safeTrim(req.optString("method", ""));
        JSONObject params = req.optJSONObject("params");
        if (params == null) params = new JSONObject();

        if (!hasId || method.startsWith("notifications/")) {
            writeEmptyResponse(out, 202, "Accepted");
            return;
        }

        if ("initialize".equals(method)) {
            String reqProto = safeTrim(params.optString("protocolVersion", ""));
            String proto = "2024-11-05".equals(reqProto) ? "2024-11-05" : "2025-03-26";
            JSONObject result = new JSONObject();
            try {
                result.put("protocolVersion", proto);
                result.put("capabilities", new JSONObject()
                        .put("tools", new JSONObject().put("listChanged", false)));
                result.put("serverInfo", new JSONObject()
                        .put("name", "ShellMind")
                        .put("version", BuildConfig.VERSION_NAME));
                result.put("instructions",
                        "Isolated offscreen Android virtual display MCP server. "
                                + "Pass natural app display names directly to mobile_search or mobile_open. "
                                + "Prefer delegating multi-step UI navigation to an isolated lightweight worker/subagent when supported so only compact summaries and screenshots return to the main context. "
                                + "Call mobile_handoff on login or verification prompts; payment confirmation clicks are physically guarded.");
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, mcpSuccessJson(id, result));
            return;
        }

        if ("ping".equals(method)) {
            writeJsonResponse(out, 200, mcpSuccessJson(id, new JSONObject()));
            return;
        }

        if ("tools/list".equals(method)) {
            JSONObject result = new JSONObject();
            try {
                result.put("tools", buildMcpToolsList());
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, mcpSuccessJson(id, result));
            return;
        }

        if ("tools/call".equals(method)) {
            String toolName = safeTrim(params.optString("name", ""));
            String mappedOp = mapMcpToolToMobileOp(toolName);
            if (mappedOp.isEmpty()) {
                writeJsonResponse(out, 200, mcpErrorJson(id, -32602, "Unknown tool: " + toolName));
                return;
            }
            JSONObject args = params.optJSONObject("arguments");
            if (args == null) args = new JSONObject();

            JSONObject rawRes = bridge.executeMobileOp(mappedOp, args);
            if (rawRes == null) rawRes = errorJson("exec_returned_null");

            String imageB64 = safeTrim(rawRes.optString("imageJpegB64", ""));
            if (imageB64.isEmpty()) imageB64 = safeTrim(rawRes.optString("screenshotJpegB64", ""));
            if (imageB64.isEmpty()) imageB64 = safeTrim(rawRes.optString("jpegBase64", ""));

            JSONObject textPayload = new JSONObject();
            try {
                java.util.Iterator<String> keys = rawRes.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    if ("imageJpegB64".equals(k) || "screenshotJpegB64".equals(k) || "jpegBase64".equals(k)) {
                        continue;
                    }
                    textPayload.put(k, rawRes.opt(k));
                }
            } catch (Throwable ignored) {}

            JSONArray content = new JSONArray();
            try {
                content.put(new JSONObject()
                        .put("type", "text")
                        .put("text", textPayload.toString()));
                if (!imageB64.isEmpty()) {
                    content.put(new JSONObject()
                            .put("type", "image")
                            .put("data", imageB64)
                            .put("mimeType", "image/jpeg"));
                }
            } catch (Throwable ignored) {}

            boolean isErr = !rawRes.optBoolean("ok", !rawRes.has("error"));
            JSONObject toolResult = new JSONObject();
            try {
                toolResult.put("content", content);
                toolResult.put("isError", isErr);
            } catch (Throwable ignored) {}
            writeJsonResponse(out, 200, mcpSuccessJson(id, toolResult));
            return;
        }

        writeJsonResponse(out, 200, mcpErrorJson(id, -32601, "Method not found: " + method));
    }

    static String mapMcpToolToMobileOp(String toolName) {
        if (toolName == null) return "";
        switch (toolName.trim()) {
            case "mobile_search": return "bg_search";
            case "mobile_open": return "bg_open";
            case "mobile_act": return "bg_act_batch";
            case "mobile_snapshot": return "bg_snapshot";
            case "mobile_recipe": return "bg_recipe";
            case "mobile_handoff": return "bg_handoff_human";
            case "mobile_catalog": return "bg_catalog";
            case "mobile_close": return "bg_close";
            default: return "";
        }
    }

    private static JSONObject makeMcpTool(
            String name, String description, JSONObject properties, String... required) throws Exception {
        JSONObject schema = new JSONObject()
                .put("type", "object")
                .put("properties", properties != null ? properties : new JSONObject());
        if (required != null && required.length > 0) {
            JSONArray reqArr = new JSONArray();
            for (String r : required) reqArr.put(r);
            schema.put("required", reqArr);
        }
        return new JSONObject()
                .put("name", name)
                .put("description", description)
                .put("inputSchema", schema);
    }

    private static JSONObject prop(String type, String desc) throws Exception {
        return new JSONObject().put("type", type).put("description", desc);
    }

    static JSONArray buildMcpToolsList() {
        JSONArray tools = new JSONArray();
        try {
            tools.put(makeMcpTool(
                    "mobile_search",
                    "Launch an app by natural display name on the isolated offscreen virtual display, dismiss splash popups, and search a query.",
                    new JSONObject()
                            .put("app", prop("string", "Natural app display name or package name"))
                            .put("query", prop("string", "Search keywords"))
                            .put("recipeId", prop("string", "Optional saved recipe id"))
                            .put("registerPreview", prop("boolean", "Whether to prepare preview screenshot")),
                    "app", "query"));

            tools.put(makeMcpTool(
                    "mobile_open",
                    "Open an app or deep-link URI on the isolated offscreen virtual display without disturbing Display 0.",
                    new JSONObject()
                            .put("app", prop("string", "Natural app display name"))
                            .put("packageName", prop("string", "Optional Android package name"))
                            .put("recipeId", prop("string", "Optional saved recipe id"))
                            .put("uri", prop("string", "Optional deep-link URI"))));

            tools.put(makeMcpTool(
                    "mobile_act",
                    "Execute batched UI actions (click_text, tap_xy, set_text, swipe, back, enter, wait) on the offscreen virtual display.",
                    new JSONObject()
                            .put("steps", new JSONObject()
                                    .put("type", "array")
                                    .put("description", "Ordered list of UI steps")
                                    .put("items", new JSONObject().put("type", "object")))
                            .put("app", prop("string", "Optional app display name if auto-boot needed"))
                            .put("packageName", prop("string", "Optional Android package name")),
                    "steps"));

            tools.put(makeMcpTool(
                    "mobile_snapshot",
                    "Capture the current offscreen virtual display UI tree digest and JPEG screenshot.",
                    new JSONObject()
                            .put("includeImage", prop("boolean", "Include JPEG screenshot (defaults to true)"))
                            .put("registerPreview", prop("boolean", "Whether caller requests preview image"))
                            .put("previewLabel", prop("string", "Optional label for the captured snapshot"))));

            tools.put(makeMcpTool(
                    "mobile_recipe",
                    "List, get, save, or delete device-local app navigation recipes.",
                    new JSONObject()
                            .put("action", new JSONObject()
                                    .put("type", "string")
                                    .put("enum", new JSONArray().put("list").put("get").put("save").put("delete"))
                                    .put("description", "Recipe action"))
                            .put("app", prop("string", "Natural app display name"))
                            .put("packageName", prop("string", "Android package name"))
                            .put("recipeId", prop("string", "Saved recipe id"))
                            .put("recipe", new JSONObject().put("type", "object").put("description", "Recipe payload when action=save")),
                    "action"));

            tools.put(makeMcpTool(
                    "mobile_handoff",
                    "Hand off login, verification, or manual confirmation safely to the phone user.",
                    new JSONObject()
                            .put("app", prop("string", "Natural app display name"))
                            .put("packageName", prop("string", "Android package name"))
                            .put("reason", prop("string", "Short explanation shown to the user"))));

            tools.put(makeMcpTool(
                    "mobile_catalog",
                    "On-demand discovery of saved app recipes and installed launchable apps on the device.",
                    new JSONObject()
                            .put("query", prop("string", "Optional filter text"))
                            .put("limit", prop("integer", "Maximum installed apps to return (default 50)"))));

            tools.put(makeMcpTool(
                    "mobile_close",
                    "Close and release the offscreen virtual display session.",
                    new JSONObject()));
        } catch (Throwable ignored) {}
        return tools;
    }

    private static JSONObject mcpSuccessJson(Object id, JSONObject result) {
        JSONObject resp = new JSONObject();
        try {
            resp.put("jsonrpc", "2.0");
            resp.put("id", id != null ? id : JSONObject.NULL);
            resp.put("result", result != null ? result : new JSONObject());
        } catch (Throwable ignored) {}
        return resp;
    }

    private static JSONObject mcpErrorJson(Object id, int code, String message) {
        JSONObject resp = new JSONObject();
        try {
            resp.put("jsonrpc", "2.0");
            resp.put("id", id != null ? id : JSONObject.NULL);
            resp.put("error", new JSONObject()
                    .put("code", code)
                    .put("message", message != null ? message : "error"));
        } catch (Throwable ignored) {}
        return resp;
    }

    static String buildDynamicSkillMarkdown(int activePort, JSONArray companionUrls, JSONObject manifest) {
        String primaryUrl = (companionUrls != null && companionUrls.length() > 0)
                ? companionUrls.optString(0, "http://127.0.0.1:" + activePort)
                : ("http://127.0.0.1:" + Math.max(1, activePort));
        StringBuilder urlList = new StringBuilder();
        if (companionUrls != null && companionUrls.length() > 0) {
            for (int i = 0; i < companionUrls.length(); i++) {
                String u = companionUrls.optString(i, "").trim();
                if (!u.isEmpty()) {
                    urlList.append("- `").append(u).append("`\n");
                }
            }
        } else {
            urlList.append("- `").append(primaryUrl).append("`\n");
        }

        int recipeCount = 0;
        if (manifest != null && manifest.optJSONArray("savedRecipes") != null) {
            recipeCount = manifest.optJSONArray("savedRecipes").length();
        }

        return "---\n"
                + "name: shellmind-mobile\n"
                + "description: Operate the user's paired Android device in an isolated offscreen virtual display via ShellMind's universal MCP and companion HTTP endpoints.\n"
                + "---\n\n"
                + "# ShellMind (Pocket Exoskeleton) Mobile Companion (v" + BuildConfig.VERSION_NAME + ")\n\n"
                + "## Live Endpoints\n"
                + "- Active HTTP Port: `" + activePort + "`\n"
                + "- Streamable HTTP MCP: `" + primaryUrl + "/mcp`\n"
                + "- Dynamic Manifest: `" + primaryUrl + "/companion/manifest`\n"
                + "- Companion Exec RPC: `" + primaryUrl + "/companion/exec`\n"
                + "- Reachable Base URLs:\n"
                + urlList
                + "\n## Authentication\n"
                + "Send the pairing token using any of:\n"
                + "- `Authorization: Bearer <token>`\n"
                + "- `X-Companion-Token: <token>`\n"
                + "- Query parameter `?token=<token>`\n\n"
                + "## MCP Tools\n"
                + "- `mobile_search(app, query, recipeId?, registerPreview?)`: Open any installed app by its natural display name (`app: \"<App Display Name>\"`, `query: \"<Search Terms>\"`), dismiss splash popups, and search offscreen.\n"
                + "- `mobile_open(app?, packageName?, recipeId?, uri?)`: Open an app or deep link on the offscreen virtual display.\n"
                + "- `mobile_act(steps, app?, packageName?)`: Run batched UI actions (`click_text`, `tap_xy`, `set_text`, `swipe`, `back`, `enter`, `wait`).\n"
                + "- `mobile_snapshot(includeImage?, registerPreview?, previewLabel?)`: Capture compact UI digest plus JPEG screenshot.\n"
                + "- `mobile_recipe(action, app?, packageName?, recipeId?, recipe?)`: Manage device-local navigation recipes (`list` / `get` / `save` / `delete`; currently `" + recipeCount + "` saved on device).\n"
                + "- `mobile_handoff(app?, packageName?, reason?)`: Hand off login, verification, or manual confirmation safely to the user.\n"
                + "- `mobile_catalog(query?, limit?)`: On-demand discovery of saved recipes and installed launchable apps.\n"
                + "- `mobile_close()`: Release the offscreen virtual display.\n\n"
                + "## Context Hygiene & Safety Rules\n"
                + "1. Single quick checks can run directly with `mobile_search` or `mobile_snapshot`.\n"
                + "2. Multi-step UI exploration generates large accessibility trees and screenshots; if your host supports isolated lightweight workers or subagents, delegate multi-step phone navigation there and return only compact summaries and key screenshots to the main context.\n"
                + "3. Pass natural display names directly (`app: \"<App Display Name>\"`); call `mobile_catalog` only if an app name fails to resolve.\n"
                + "4. Never attempt to click final payment confirmation buttons (physically blocked by ShellMind); always call `mobile_handoff` on login, verification, or payment steps.\n";
    }

    private boolean isAuthorized(String bearer) {
        String savedToken = safeTrim(bridge.getHubToken());
        if (savedToken.isEmpty()) return false;
        return !bearer.isEmpty() && constantTimeEquals(savedToken, bearer);
    }

    static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }

    static boolean shouldRespondToUdpDiscovery(String msg) {
        if (msg == null) return false;
        String trimmed = msg.trim();
        if (trimmed.contains(DISCOVERY_MAGIC)
                || trimmed.contains(DISCOVERY_FIND_HUB)
                || trimmed.contains(DISCOVERY_SHELLMIND)) {
            return true;
        }
        if (trimmed.startsWith("{")) {
            try {
                JSONObject j = new JSONObject(trimmed);
                return "discover_hub".equals(j.optString("op", ""));
            } catch (Throwable ignored) {}
        }
        return trimmed.contains("\"discover_hub\"");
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
                        if (shouldRespondToUdpDiscovery(msg)) {
                            int port = getPort();
                            JSONObject reply = new JSONObject();
                            reply.put("service", "dsh-exoskeleton");
                            reply.put("version", BuildConfig.VERSION_NAME);
                            reply.put("contractVersion", 2);
                            reply.put("port", port);
                            reply.put("mcpPath", "/mcp");
                            reply.put("skillPath", "/companion/skill.md");
                            reply.put("urls", bridge.getCompanionUrls(port));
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

    private static String resolveRequestToken(String authHeader, String companionHeader, String queryStr) {
        String bearer = extractBearerToken(authHeader);
        if (!bearer.isEmpty()) return bearer;
        String xTok = safeTrim(companionHeader);
        if (!xTok.isEmpty()) return xTok;
        return extractQueryToken(queryStr);
    }

    private static String extractQueryToken(String queryStr) {
        if (queryStr == null || queryStr.isEmpty()) return "";
        String[] pairs = queryStr.split("&");
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String k = pair.substring(0, eq).trim();
            if ("token".equals(k)) {
                String rawVal = pair.substring(eq + 1);
                try {
                    return URLDecoder.decode(rawVal, StandardCharsets.UTF_8.name()).trim();
                } catch (Throwable ignored) {
                    return rawVal.trim();
                }
            }
        }
        return "";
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

    private static String statusTextFor(int statusCode) {
        switch (statusCode) {
            case 200: return "OK";
            case 202: return "Accepted";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 413: return "Payload Too Large";
            default: return "Error";
        }
    }

    private static void writeJsonResponse(OutputStream out, int statusCode, JSONObject body) throws IOException {
        byte[] bodyBytes = (body != null ? body.toString() : "{}").getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + statusCode + " " + statusTextFor(statusCode) + "\r\n"
                + "Content-Type: application/json; charset=UTF-8\r\n"
                + "Content-Length: " + bodyBytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.write(bodyBytes);
        out.flush();
    }

    private static void writeTextResponse(
            OutputStream out, int statusCode, String contentType, String text) throws IOException {
        byte[] bodyBytes = (text != null ? text : "").getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + statusCode + " " + statusTextFor(statusCode) + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bodyBytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.write(bodyBytes);
        out.flush();
    }

    private static void writeEmptyResponse(OutputStream out, int statusCode, String reason) throws IOException {
        String headers = "HTTP/1.1 " + statusCode + " " + (reason != null ? reason : statusTextFor(statusCode)) + "\r\n"
                + "Content-Length: 0\r\n"
                + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static void writeMethodNotAllowedResponse(OutputStream out, String allow) throws IOException {
        byte[] bodyBytes = errorJson("method_not_allowed").toString().getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 405 Method Not Allowed\r\n"
                + "Allow: " + allow + "\r\n"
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
            return appCtx != null ? ConfigManager.getOrCreateHubPairCode(appCtx) : "";
        }

        @Override
        public String getHubToken() {
            return appCtx != null ? ConfigManager.getHubToken(appCtx) : "";
        }

        @Override
        public void savePairing(String hubUrl, String hubToken, String desktopName) {
            savePairingWithCandidates(hubUrl, null, -1, hubToken, desktopName);
        }

        @Override
        public void savePairingWithCandidates(
                String hubUrl, JSONArray hubUrls, int lanPort, String hubToken, String desktopName) {
            if (appCtx == null) return;
            List<String> candidates = new ArrayList<>();
            String cleanPrimary = (hubUrl != null && !hubUrl.trim().isEmpty())
                    ? ExoRemoteClient.normalizeExoBaseUrl(hubUrl)
                    : "";
            if (!cleanPrimary.isEmpty()) {
                candidates.add(cleanPrimary);
            }
            if (hubUrls != null) {
                for (int i = 0; i < hubUrls.length(); i++) {
                    String raw = hubUrls.optString(i, "").trim();
                    if (!raw.isEmpty()) {
                        String norm = ExoRemoteClient.normalizeExoBaseUrl(raw);
                        if (!norm.isEmpty()) candidates.add(norm);
                    }
                }
            }
            if (cleanPrimary.isEmpty() && !candidates.isEmpty()) {
                cleanPrimary = candidates.get(0);
            }
            if (!candidates.isEmpty()) {
                ExoRemoteClient.mergeAndSaveCandidateUrls(appCtx, candidates);
            }
            ConfigManager.saveExoPairing(appCtx, cleanPrimary, hubToken, null);
            if (desktopName != null && !desktopName.isEmpty()) {
                ConfigManager.prefs(appCtx).edit().putString("hub_desktop_name", desktopName).apply();
            }
            if (hubToken != null && !hubToken.isEmpty()) {
                ExoRemoteClient.startOrEnsureMobileWorkerLoop(appCtx);
            }
        }

        @Override
        public JSONObject getCompanionManifest(int activePort, JSONArray companionUrls) {
            return BgVirtualDisplayManager.buildCompanionManifest(appCtx, activePort, companionUrls);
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
            capList.put("mcp_streamable_http");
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

        @Override
        public void onDesktopProgress(
                String requestId,
                String mobileSessionId,
                String stepText,
                boolean backgroundAppActive,
                String appName
        ) {
            if (appCtx != null) {
                CommandCoordinator.onDesktopProgress(
                        appCtx, requestId, mobileSessionId, stepText, backgroundAppActive, appName);
            }
        }

        @Override
        public void onDesktopAsyncReply(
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
                    requestId, mobileSessionId, ok, reply, model, tier, sessionScope, error,
                    "", "", "", "", "");
        }

        @Override
        public void onDesktopAsyncReply(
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
            if (appCtx != null) {
                CommandCoordinator.onDesktopAsyncReply(
                        appCtx, requestId, mobileSessionId, ok, reply, model, tier, sessionScope, error,
                        failureKind, stepReached, humanReason, handoffPackage, approvalId);
            }
        }
    }
}
