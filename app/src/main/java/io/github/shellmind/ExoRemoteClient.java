package io.github.shellmind;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Proxy;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 桌面端 DSH 外骨骼工作台 (dsh-exoskeleton /api/workbench-v2) 双向无线联动客户端 (Joint Contract v2)：
 * 1. 支持同 Wi-Fi / 手机开热点免数据线自动发现（UDP 广播 + mDNS _dsh-exoskeleton._tcp. + ARP 邻居表 + 动态端口回退探测 + candidateUrls）；
 * 2. 支持手机端 0 付费 API 委托桌面端「四级算力调度（L1 网页 / L2 氢快反 / L3 主脑）」及「🧠 升维去草稿」；
 * 3. 支持后台长轮询拉取桌面外勤工单，调用 BgVirtualDisplayManager 在隐身副屏跑原生 App 并回传结果。
 */
public class ExoRemoteClient {

    private static final int DEFAULT_PORT = 8952;
    static final int[] FALLBACK_EXO_PORTS = {
            8952, 8955, 8956, 8957, 8958, 8959, 8960, 8961, 8962
    };
    private static final int HUB_UDP_DISCOVERY_PORT = 8954;
    static final String HUB_NSD_SERVICE_TYPE = "_dsh-exoskeleton._tcp.";
    static final String UDP_PROBE_FIND_HUB = "DSH_EXOSKELETON_FIND_HUB";
    static final String UDP_PROBE_DISCOVER = "DSH_EXOSKELETON_DISCOVER";
    private static final int POLL_OK_HANDLED = 1;
    private static final int POLL_OK_IDLE = 0;
    private static final int POLL_AUTH_FAIL = -1;
    private static final int POLL_HTTP_404 = -2;
    private static final int POLL_HTTP_ERR = -3;
    private static volatile long lastSeq = 0;
    private static volatile Context sAppContext;
    private static final AtomicBoolean workerLoopStarted = new AtomicBoolean(false);
    private static final Set<String> ACTIVE_REPLY_WATCHERS = ConcurrentHashMap.newKeySet();
    private static final Pattern IPV4_PATTERN = Pattern.compile("\\b((?:\\d{1,3}\\.){3}\\d{1,3})\\b");

    private static void captureAppContext(Context ctx) {
        if (ctx != null) {
            Context app = ctx.getApplicationContext();
            sAppContext = (app != null) ? app : ctx;
        }
    }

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

    public static class DelegateOptions {
        public boolean escalateToMainBrain;
        public String mobileSessionId;
        public String mobileSessionTitle;
        public boolean preferFallbackFlash;
        public boolean skipMobileTools;
        public boolean userApprovedOnce;
        public boolean resumeAfterHandoff;

        public DelegateOptions() {}

        public DelegateOptions(boolean escalateToMainBrain, String mobileSessionId, String mobileSessionTitle) {
            this.escalateToMainBrain = escalateToMainBrain;
            this.mobileSessionId = mobileSessionId;
            this.mobileSessionTitle = mobileSessionTitle;
        }
    }

    public static class DelegateResult {
        public final boolean accepted;
        public final String replyMarkdown;
        public final String tierUsed;
        public final int httpCode;
        public final boolean pending;
        public final String requestId;
        public final String desktopSessionId;
        public final String desktopSessionScope;
        public final String desktopModel;
        public final String failureKind;
        public final String stepReached;
        public final String humanReason;
        public final String handoffPackage;
        public final String approvalId;

        public DelegateResult(boolean accepted, String replyMarkdown, String tierUsed) {
            this(accepted, replyMarkdown, tierUsed, 0);
        }

        public DelegateResult(boolean accepted, String replyMarkdown, String tierUsed, int httpCode) {
            this(accepted, replyMarkdown, tierUsed, httpCode, false, "", "", "", "", "", "", "", "", "");
        }

        public DelegateResult(
                boolean accepted,
                String replyMarkdown,
                String tierUsed,
                int httpCode,
                boolean pending,
                String requestId,
                String desktopSessionId,
                String desktopSessionScope,
                String desktopModel
        ) {
            this(accepted, replyMarkdown, tierUsed, httpCode, pending, requestId,
                    desktopSessionId, desktopSessionScope, desktopModel,
                    "", "", "", "", "");
        }

        public DelegateResult(
                boolean accepted,
                String replyMarkdown,
                String tierUsed,
                int httpCode,
                boolean pending,
                String requestId,
                String desktopSessionId,
                String desktopSessionScope,
                String desktopModel,
                String failureKind,
                String stepReached,
                String humanReason,
                String handoffPackage,
                String approvalId
        ) {
            this.accepted = accepted;
            this.replyMarkdown = replyMarkdown;
            this.tierUsed = tierUsed;
            this.httpCode = httpCode;
            this.pending = pending;
            this.requestId = requestId != null ? requestId : "";
            this.desktopSessionId = desktopSessionId != null ? desktopSessionId : "";
            this.desktopSessionScope = desktopSessionScope != null ? desktopSessionScope : "";
            this.desktopModel = desktopModel != null ? desktopModel : "";
            this.failureKind = failureKind != null ? failureKind : "";
            this.stepReached = stepReached != null ? stepReached : "";
            this.humanReason = humanReason != null ? humanReason : "";
            this.handoffPackage = handoffPackage != null ? handoffPackage : "";
            this.approvalId = approvalId != null ? approvalId : "";
        }
    }

    public static class PairingParseResult {
        public final boolean ok;
        public final String kind;
        public final String hubUrl;
        public final String hubToken;
        public final String workspaceDir;
        public final String desktopName;
        public final String pairingCode;
        public final List<String> candidateUrls;
        public final String error;

        public PairingParseResult(
                boolean ok,
                String kind,
                String hubUrl,
                String hubToken,
                String workspaceDir,
                String desktopName,
                String pairingCode,
                List<String> candidateUrls,
                String error
        ) {
            this.ok = ok;
            this.kind = kind != null ? kind : "";
            this.hubUrl = hubUrl != null ? hubUrl : "";
            this.hubToken = hubToken != null ? hubToken : "";
            this.workspaceDir = workspaceDir != null ? workspaceDir : "";
            this.desktopName = desktopName != null ? desktopName : "";
            this.pairingCode = pairingCode != null ? pairingCode : "";
            this.candidateUrls = candidateUrls != null ? candidateUrls : Collections.emptyList();
            this.error = error != null ? error : "";
        }
    }

    static boolean isPrivateLanOrLoopbackHost(String host) {
        return isLocalOrVirtualLanHost(host);
    }

    static boolean isLocalOrVirtualLanHost(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase(java.util.Locale.ROOT);
        if (h.isEmpty()) return false;
        if (h.startsWith("[") && h.endsWith("]") && h.length() > 2) {
            h = h.substring(1, h.length() - 1);
        }
        int zoneIdx = h.indexOf('%');
        if (zoneIdx > 0) {
            h = h.substring(0, zoneIdx);
        }
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if ("localhost".equals(h) || "127.0.0.1".equals(h) || "::1".equals(h)) return true;
        if (h.contains(":")) {
            return "::1".equals(h) || h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80:");
        }
        if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home")
                || h.endsWith(".internal") || h.endsWith(".ts.net")) {
            return true;
        }
        String[] parts = h.split("\\.");
        if (parts.length != 4) return false;
        try {
            int a = Integer.parseInt(parts[0]);
            int b = Integer.parseInt(parts[1]);
            int c = Integer.parseInt(parts[2]);
            int d = Integer.parseInt(parts[3]);
            if (a < 0 || a > 255 || b < 0 || b > 255 || c < 0 || c > 255 || d < 0 || d > 255) return false;
            if (a == 127 || a == 10 || a == 25 || a == 26) return true;
            if (a == 192 && b == 168) return true;
            if (a == 172 && b >= 16 && b <= 31) return true;
            if (a == 100 && b >= 64 && b <= 127) return true;
            if (a == 169 && b == 254) return true;
        } catch (NumberFormatException ignored) {
            return false;
        }
        return false;
    }

    private static Integer parseIpv4Int(String ip) {
        if (ip == null) return null;
        String trimmed = ip.trim();
        String[] parts = trimmed.split("\\.", -1);
        if (parts.length != 4) return null;
        int acc = 0;
        for (String p : parts) {
            if (p.isEmpty() || p.length() > 3) return null;
            for (int i = 0; i < p.length(); i++) {
                char ch = p.charAt(i);
                if (ch < '0' || ch > '9') return null;
            }
            int v;
            try {
                v = Integer.parseInt(p);
            } catch (NumberFormatException ignored) {
                return null;
            }
            if (v < 0 || v > 255) return null;
            acc = (acc << 8) | (v & 0xFF);
        }
        return acc;
    }

    static boolean ipv4InCidr(String targetIp, String ifaceIp, int prefixLen) {
        if (prefixLen < 1 || prefixLen > 32) return false;
        Integer a = parseIpv4Int(targetIp);
        Integer b = parseIpv4Int(ifaceIp);
        if (a == null || b == null) return false;
        int mask = (prefixLen == 32) ? -1 : (~0 << (32 - prefixLen));
        return (a & mask) == (b & mask);
    }

    private static HttpURLConnection openLanAwareConnection(URL url) throws Exception {
        String host = url != null ? url.getHost() : null;
        Context app = sAppContext;
        if (app != null && host != null && !host.startsWith("127.") && parseIpv4Int(host) != null) {
            try {
                ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) {
                    Network[] networks = cm.getAllNetworks();
                    if (networks != null) {
                        for (Network net : networks) {
                            if (net == null) continue;
                            NetworkCapabilities nc = cm.getNetworkCapabilities(net);
                            if (nc == null || nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                                continue;
                            }
                            boolean isPhysicalLan = nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                                    || nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                                    || nc.hasTransport(NetworkCapabilities.TRANSPORT_USB);
                            if (!isPhysicalLan) continue;

                            LinkProperties lp = cm.getLinkProperties(net);
                            if (lp == null) continue;
                            List<LinkAddress> linkAddrs = lp.getLinkAddresses();
                            if (linkAddrs == null) continue;
                            for (LinkAddress la : linkAddrs) {
                                if (la == null || !(la.getAddress() instanceof Inet4Address)) continue;
                                String ifaceIp = la.getAddress().getHostAddress();
                                if (ipv4InCidr(host, ifaceIp, la.getPrefixLength())) {
                                    return (HttpURLConnection) net.openConnection(url, Proxy.NO_PROXY);
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        return (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
    }

    static List<String> parseNeighborIpsFromArpAndIpNeigh(String procArpText, String ipNeighText) {
        Set<String> ips = new LinkedHashSet<>();
        for (String src : new String[]{procArpText, ipNeighText}) {
            if (src == null || src.isEmpty()) continue;
            for (String line : src.split("\\r?\\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("IP address")) continue;
                if (trimmed.contains("00:00:00:00:00:00") || trimmed.contains("FAILED") || trimmed.contains("INCOMPLETE")) {
                    continue;
                }
                Matcher m = IPV4_PATTERN.matcher(trimmed);
                if (m.find()) {
                    String ip = m.group(1);
                    if (!"0.0.0.0".equals(ip) && isLocalOrVirtualLanHost(ip)) {
                        ips.add(ip);
                    }
                }
            }
        }
        return new ArrayList<>(ips);
    }

    static boolean isUrgentCommandText(String cmd) {
        if (cmd == null) return false;
        String trimmed = cmd.trim();
        if (trimmed.isEmpty()) return false;
        return trimmed.startsWith("⚡")
                || trimmed.contains("急单：")
                || trimmed.contains("急单:")
                || trimmed.contains("加急：")
                || trimmed.contains("加急:");
    }

    static JSONObject buildContractV2CommandPayload(
            String text,
            String contextMode,
            String tier,
            boolean escalateToMainBrain,
            boolean stripL1DraftAdvice,
            String idempotencyKey
    ) {
        return buildContractV2CommandPayload(
                text, contextMode, tier, escalateToMainBrain, stripL1DraftAdvice, idempotencyKey, false);
    }

    static JSONObject buildContractV2CommandPayload(
            String text,
            String contextMode,
            String tier,
            boolean escalateToMainBrain,
            boolean stripL1DraftAdvice,
            String idempotencyKey,
            boolean urgent
    ) {
        return buildContractV2CommandPayload(
                text, contextMode, tier, escalateToMainBrain, stripL1DraftAdvice, idempotencyKey, urgent,
                null, null, null, 0);
    }

    static JSONObject buildContractV2CommandPayload(
            String text,
            String contextMode,
            String tier,
            boolean escalateToMainBrain,
            boolean stripL1DraftAdvice,
            String idempotencyKey,
            boolean urgent,
            String requestId,
            String mobileSessionId,
            String mobileSessionTitle,
            int waitMs
    ) {
        return buildContractV2CommandPayload(
                text, contextMode, tier, escalateToMainBrain, stripL1DraftAdvice, idempotencyKey,
                urgent, requestId, mobileSessionId, mobileSessionTitle, waitMs, null);
    }

    static JSONObject buildContractV2CommandPayload(
            String text,
            String contextMode,
            String tier,
            boolean escalateToMainBrain,
            boolean stripL1DraftAdvice,
            String idempotencyKey,
            boolean urgent,
            String requestId,
            String mobileSessionId,
            String mobileSessionTitle,
            int waitMs,
            DelegateOptions options
    ) {
        JSONObject payload = new JSONObject();
        try {
            String cmd = text != null ? text.trim() : "";
            String resolvedReqId = (requestId != null && !requestId.trim().isEmpty())
                    ? requestId.trim() : UUID.randomUUID().toString();
            payload.put("path", "/remote/command");
            payload.put("text", cmd);
            payload.put("command", cmd);
            payload.put("channel", "shellmind");
            payload.put("contractVersion", 2);
            payload.put("contextMode", contextMode != null && !contextMode.isEmpty() ? contextMode : "life");
            payload.put("tier", tier != null && !tier.isEmpty() ? tier : "auto");
            payload.put("escalateToMainBrain", escalateToMainBrain);
            payload.put("stripL1DraftAdvice", stripL1DraftAdvice);
            payload.put("urgent", urgent || isUrgentCommandText(cmd));
            payload.put("requestId", resolvedReqId);
            if (mobileSessionId != null && !mobileSessionId.trim().isEmpty()) {
                payload.put("mobileSessionId", mobileSessionId.trim());
            }
            if (mobileSessionTitle != null && !mobileSessionTitle.trim().isEmpty()) {
                payload.put("mobileSessionTitle", mobileSessionTitle.trim());
            }
            if (waitMs > 0) {
                payload.put("waitMs", waitMs);
            }
            if (options != null) {
                if (options.preferFallbackFlash) {
                    payload.put("preferFallbackFlash", true);
                }
                if (options.skipMobileTools) {
                    payload.put("skipMobileTools", true);
                }
                if (options.userApprovedOnce) {
                    payload.put("userApprovedOnce", true);
                }
                if (options.resumeAfterHandoff) {
                    payload.put("resumeAfterHandoff", true);
                }
            }
            try {
                if (android.os.Build.MODEL != null) payload.put("senderId", android.os.Build.MODEL);
            } catch (Throwable ignored) {}
            payload.put("idempotencyKey", (idempotencyKey != null && !idempotencyKey.isEmpty())
                    ? idempotencyKey : ("cmd:" + UUID.randomUUID().toString().substring(0, 12)));
        } catch (Throwable ignored) {}
        return payload;
    }

    static List<String> parseHubDiscoveryReply(String jsonBody, String senderIp) {
        Set<String> out = new LinkedHashSet<>();
        if (jsonBody == null || jsonBody.trim().isEmpty()) return new ArrayList<>();
        try {
            JSONObject obj = new JSONObject(jsonBody.trim());
            int lanPort = obj.optInt("lanPort", obj.optInt("port", -1));
            JSONArray urlsArr = obj.optJSONArray("urls");
            if (urlsArr == null) urlsArr = obj.optJSONArray("hubUrls");
            if (urlsArr != null) {
                for (int i = 0; i < urlsArr.length(); i++) {
                    String raw = urlsArr.optString(i, "").trim();
                    if (!raw.isEmpty()) {
                        String norm = normalizeExoBaseUrl(raw);
                        if (norm.startsWith("http://") || norm.startsWith("https://")) {
                            out.add(norm);
                        }
                    }
                }
            }
            String singleUrl = obj.optString("apiBase",
                    obj.optString("url", obj.optString("hubUrl", ""))).trim();
            if (!singleUrl.isEmpty()) {
                String norm = normalizeExoBaseUrl(singleUrl);
                if (norm.startsWith("http://") || norm.startsWith("https://")) {
                    out.add(norm);
                }
            }
            if (lanPort > 0 && lanPort <= 65535 && senderIp != null && isLocalOrVirtualLanHost(senderIp)) {
                out.add("http://" + senderIp.trim() + ":" + lanPort + "/api/workbench-v2");
            }
        } catch (Throwable ignored) {}
        return new ArrayList<>(out);
    }

    static void mergeAndSaveCandidateUrls(Context ctx, List<String> newUrls) {
        if (ctx == null || newUrls == null || newUrls.isEmpty()) return;
        Set<String> merged = new LinkedHashSet<>();
        for (String u : newUrls) {
            if (u != null && !u.trim().isEmpty()) {
                String norm = normalizeExoBaseUrl(u);
                if (!norm.isEmpty()) merged.add(norm);
            }
        }
        String existing = ConfigManager.getHubCandidates(ctx);
        if (!existing.isEmpty()) {
            for (String u : existing.split(",")) {
                if (u != null && !u.trim().isEmpty()) {
                    String norm = normalizeExoBaseUrl(u);
                    if (!norm.isEmpty()) merged.add(norm);
                }
            }
        }
        if (!merged.isEmpty()) {
            StringBuilder csv = new StringBuilder();
            for (String u : merged) {
                if (csv.length() > 0) csv.append(',');
                csv.append(u);
            }
            ConfigManager.saveHubCandidates(ctx, csv.toString());
        }
    }

    static List<Integer> collectFallbackProbePorts(String savedUrl, String savedCandidatesCsv) {
        Set<Integer> ports = new LinkedHashSet<>();
        List<String> rawUrls = new ArrayList<>();
        if (savedUrl != null && !savedUrl.trim().isEmpty()) {
            rawUrls.add(savedUrl.trim());
        }
        if (savedCandidatesCsv != null && !savedCandidatesCsv.trim().isEmpty()) {
            for (String u : savedCandidatesCsv.split(",")) {
                if (u != null && !u.trim().isEmpty()) {
                    rawUrls.add(u.trim());
                }
            }
        }
        for (String raw : rawUrls) {
            try {
                String norm = normalizeExoBaseUrl(raw);
                if (!norm.isEmpty()) {
                    int p = new URL(norm).getPort();
                    if (p > 0 && p <= 65535) {
                        ports.add(p);
                    }
                }
            } catch (Throwable ignored) {}
        }
        for (int p : FALLBACK_EXO_PORTS) {
            ports.add(p);
        }
        return new ArrayList<>(ports);
    }

    private static void bindDatagramSocketToPhysicalLan(Context ctx, DatagramSocket ds) {
        if (ctx == null || ds == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            Network[] networks = cm.getAllNetworks();
            if (networks == null) return;
            for (Network net : networks) {
                if (net == null) continue;
                NetworkCapabilities nc = cm.getNetworkCapabilities(net);
                if (nc == null || nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                        || nc.hasTransport(NetworkCapabilities.TRANSPORT_USB)) {
                    net.bindSocket(ds);
                    return;
                }
            }
        } catch (Throwable ignored) {}
    }

    private static List<InetAddress> collectBroadcastAddresses() {
        Set<InetAddress> addrs = new LinkedHashSet<>();
        try {
            addrs.add(InetAddress.getByName("255.255.255.255"));
        } catch (Throwable ignored) {}
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InterfaceAddress ia : nif.getInterfaceAddresses()) {
                    if (ia != null && ia.getBroadcast() != null) {
                        addrs.add(ia.getBroadcast());
                    }
                }
            }
        } catch (Throwable ignored) {}
        return new ArrayList<>(addrs);
    }

    private static List<String> discoverHubViaUdpBroadcast(Context ctx) {
        Set<String> found = new LinkedHashSet<>();
        DatagramSocket ds = null;
        try {
            ds = new DatagramSocket();
            ds.setBroadcast(true);
            ds.setSoTimeout(350);
            bindDatagramSocketToPhysicalLan(ctx, ds);

            List<InetAddress> bcasts = collectBroadcastAddresses();
            byte[][] probes = new byte[][]{
                    UDP_PROBE_FIND_HUB.getBytes(StandardCharsets.UTF_8),
                    UDP_PROBE_DISCOVER.getBytes(StandardCharsets.UTF_8)
            };
            for (InetAddress bcast : bcasts) {
                for (byte[] probe : probes) {
                    try {
                        ds.send(new DatagramPacket(probe, probe.length, bcast, HUB_UDP_DISCOVERY_PORT));
                    } catch (Throwable ignored) {}
                }
            }

            long deadline = System.currentTimeMillis() + 900L;
            byte[] buf = new byte[4096];
            while (System.currentTimeMillis() < deadline) {
                try {
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                    ds.receive(pkt);
                    String body = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), StandardCharsets.UTF_8);
                    String senderIp = pkt.getAddress() != null ? pkt.getAddress().getHostAddress() : "";
                    found.addAll(parseHubDiscoveryReply(body, senderIp));
                } catch (Throwable timeoutOrErr) {
                    if (System.currentTimeMillis() >= deadline) break;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (ds != null) {
                try { ds.close(); } catch (Throwable ignored) {}
            }
        }
        return new ArrayList<>(found);
    }

    private static List<String> discoverHubViaNsd(Context ctx) {
        final Set<String> found = Collections.synchronizedSet(new LinkedHashSet<>());
        if (ctx == null) return new ArrayList<>();
        NsdManager nsd = null;
        NsdManager.DiscoveryListener listener = null;
        try {
            nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
            if (nsd == null) return new ArrayList<>();
            final NsdManager finalNsd = nsd;
            final CountDownLatch latch = new CountDownLatch(1);
            listener = new NsdManager.DiscoveryListener() {
                @Override public void onDiscoveryStarted(String regType) {}
                @Override public void onStartDiscoveryFailed(String serviceType, int errorCode) { latch.countDown(); }
                @Override public void onStopDiscoveryFailed(String serviceType, int errorCode) {}
                @Override public void onDiscoveryStopped(String serviceType) {}
                @Override public void onServiceLost(NsdServiceInfo serviceInfo) {}
                @Override
                public void onServiceFound(NsdServiceInfo serviceInfo) {
                    if (serviceInfo == null) return;
                    try {
                        finalNsd.resolveService(serviceInfo, new NsdManager.ResolveListener() {
                            @Override public void onResolveFailed(NsdServiceInfo si, int errorCode) {}
                            @Override
                            public void onServiceResolved(NsdServiceInfo resolved) {
                                if (resolved != null && resolved.getHost() != null && resolved.getPort() > 0) {
                                    String ip = resolved.getHost().getHostAddress();
                                    if (ip != null && !ip.trim().isEmpty()) {
                                        found.add("http://" + ip.trim() + ":" + resolved.getPort() + "/api/workbench-v2");
                                        latch.countDown();
                                    }
                                }
                            }
                        });
                    } catch (Throwable ignored) {}
                }
            };
            nsd.discoverServices(HUB_NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener);
            latch.await(1200L, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        } finally {
            if (nsd != null && listener != null) {
                try { nsd.stopServiceDiscovery(listener); } catch (Throwable ignored) {}
            }
        }
        return new ArrayList<>(found);
    }

    public static String discoverDesktopExoUrl(Context ctx) {
        if (ctx == null) return "未找到有效上下文";
        captureAppContext(ctx);
        Set<String> fastCandidates = new LinkedHashSet<>();
        Set<String> explicitSavedBases = new LinkedHashSet<>();

        // 0. 优先动态探测：Wi-Fi 物理网卡 UDP 广播 + mDNS (_dsh-exoskeleton._tcp.) 自动发现动态端口
        List<String> dynamicDiscovered = new ArrayList<>();
        dynamicDiscovered.addAll(discoverHubViaUdpBroadcast(ctx));
        dynamicDiscovered.addAll(discoverHubViaNsd(ctx));
        if (!dynamicDiscovered.isEmpty()) {
            mergeAndSaveCandidateUrls(ctx, dynamicDiscovered);
            for (String u : dynamicDiscovered) {
                String clean = trimSlash(u);
                if (!clean.isEmpty()) {
                    fastCandidates.add(clean);
                    explicitSavedBases.add(clean);
                }
            }
        }

        String rawSaved = ConfigManager.getHubUrl(ctx);
        String saved = trimSlash(rawSaved);
        if (!saved.isEmpty()) {
            fastCandidates.add(saved);
            explicitSavedBases.add(saved);
        }

        String savedCandidates = ConfigManager.getHubCandidates(ctx);
        if (!savedCandidates.isEmpty()) {
            for (String u : savedCandidates.split(",")) {
                String clean = trimSlash(u.trim());
                if (!clean.isEmpty()) {
                    fastCandidates.add(clean);
                    explicitSavedBases.add(clean);
                }
            }
        }

        List<Integer> fallbackPorts = collectFallbackProbePorts(rawSaved, savedCandidates);

        // 1. USB adb reverse 回环地址全端口组快速探测（覆盖动态滚动端口 8952 + 8955..8962 + 已学端口）
        for (int port : fallbackPorts) {
            fastCandidates.add("http://127.0.0.1:" + port + "/api/workbench-v2");
        }

        // 2. 手机热点/Wi-Fi 邻居 ARP 秒级扫描（优先 via uid=2000 突破非 root 应用对 ip neigh 的权限限制）
        String arpProc = readFileTextQuietly("/proc/net/arp");
        PrivilegeExecutor.Mode m = PrivilegeExecutor.detectBestMode();
        String ipNeighOut = (m == PrivilegeExecutor.Mode.SHIZUKU || m == PrivilegeExecutor.Mode.ROOT)
                ? PrivilegeExecutor.execute(m, "ip neigh 2>/dev/null")
                : ShellUserService.runLocalProcess(new String[]{"/system/bin/sh", "-c", "ip neigh 2>/dev/null"}, 2);
        List<String> neighborIps = parseNeighborIpsFromArpAndIpNeigh(arpProc, ipNeighOut);
        for (String ip : neighborIps) {
            for (int port : fallbackPorts) {
                fastCandidates.add("http://" + ip + ":" + port + "/api/workbench-v2");
            }
        }

        String winner = probeFirstReachableBase(new ArrayList<>(fastCandidates), explicitSavedBases, 1800L);

        // 3. 若直连/ARP 均未命中，再对当前局域网/热点子网做分层探测
        if (winner == null || winner.isEmpty()) {
            Set<String> subnetCandidates = new LinkedHashSet<>();
            List<String> subnetIps = enumerateLocalSubnetCandidates(260);
            for (int port : fallbackPorts) {
                for (String ip : subnetIps) {
                    subnetCandidates.add("http://" + ip + ":" + port + "/api/workbench-v2");
                }
            }
            winner = probeFirstReachableBase(new ArrayList<>(subnetCandidates), explicitSavedBases, 2500L);
        }

        if (winner != null && !winner.isEmpty()) {
            ConfigManager.saveExoPairing(ctx, winner, null, null);
            mergeAndSaveCandidateUrls(ctx, Collections.singletonList(winner));
            startOrEnsureMobileWorkerLoop(ctx);
            return "✅ 已自动发现桌面外骨骼并切换至: " + winner;
        }
        return "⚠ 暂未扫到在线桌面外骨骼。请确认电脑已启动 dsh-exoskeleton 且手机与电脑连着同一 Wi-Fi、手机热点或 USB 数据线。";
    }

    private static String probeFirstReachableBase(List<String> bases) {
        return probeFirstReachableBase(bases, Collections.emptySet(), 3500L);
    }

    private static String probeFirstReachableBase(List<String> bases, Set<String> explicitSavedBases, long budgetMs) {
        if (bases == null || bases.isEmpty()) return null;
        int poolSize = Math.max(1, Math.min(36, bases.size()));
        ExecutorService pool = Executors.newFixedThreadPool(poolSize);
        CompletionService<String> ecs = new ExecutorCompletionService<>(pool);
        try {
            for (final String base : bases) {
                final boolean allowAny = explicitSavedBases != null && explicitSavedBases.contains(base);
                ecs.submit(() -> checkExoPingOrState(base, allowAny) ? base : null);
            }
            long deadline = System.currentTimeMillis() + Math.max(500L, budgetMs);
            int remaining = bases.size();
            while (remaining > 0) {
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) break;
                Future<String> f = ecs.poll(remain, TimeUnit.MILLISECONDS);
                if (f == null) break;
                remaining--;
                try {
                    String hit = f.get();
                    if (hit != null) return hit;
                } catch (Throwable ignored) {}
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } finally {
            pool.shutdownNow();
        }
        return null;
    }

    private static boolean checkExoPingOrState(String base) {
        return checkExoPingOrState(base, false);
    }

    private static boolean checkExoPingOrState(String base, boolean allowAnyExplicitUrl) {
        int pingCode = probeSingleEndpoint(base + "/remote/ping", allowAnyExplicitUrl);
        if (pingCode == 200 || pingCode == 401 || pingCode == 403) {
            return true;
        }
        // Only fall back to /remote/state when /remote/ping explicitly returned 404 (never double-wait on timeout)
        if (pingCode == 404) {
            int stateCode = probeSingleEndpoint(base + "/remote/state?sinceSeq=0", allowAnyExplicitUrl);
            return stateCode == 200 || stateCode == 401 || stateCode == 403;
        }
        return false;
    }

    static boolean isValidPingBody(String body) {
        if (body == null || body.isEmpty()) return false;
        return body.contains("dsh-exoskeleton") || body.contains("seq") || body.contains("contractVersion");
    }

    private static int probeSingleEndpoint(String urlStr, boolean allowAnyExplicitUrl) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(urlStr);
            String proto = u.getProtocol();
            if (!"http".equalsIgnoreCase(proto) && !"https".equalsIgnoreCase(proto)) {
                return -1;
            }
            String host = u.getHost();
            if (!allowAnyExplicitUrl && !isLocalOrVirtualLanHost(host)) {
                return -1;
            }
            conn = openLanAwareConnection(u);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(280);
            conn.setReadTimeout(380);
            int code = conn.getResponseCode();
            if (code == 200) {
                String body = readStream(conn.getInputStream());
                if (isValidPingBody(body)) {
                    return 200;
                }
                return -1;
            }
            return code;
        } catch (Throwable ignored) {
            return -1;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static List<String> enumerateLocalSubnetCandidates(int cap) {
        Set<String> out = new LinkedHashSet<>();
        List<String[]> subnets = new ArrayList<>();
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
                    if (!isLocalOrVirtualLanHost(ip)) continue;
                    int lastDot = ip.lastIndexOf('.');
                    if (lastDot <= 0) continue;
                    subnets.add(new String[]{ip.substring(0, lastDot + 1), ip.substring(lastDot + 1)});
                }
            }
        } catch (Throwable ignored) {}

        // Pass 1: priority hosts (1..30, 100..145) across active interfaces
        for (String[] sn : subnets) {
            if (out.size() >= cap) break;
            emitRange(out, sn[0], sn[1], 1, 30, cap);
            emitRange(out, sn[0], sn[1], 100, 145, cap);
        }
        // Pass 2: remaining hosts (31..99, 146..254) so 100% of .1..254 DHCP leases are covered
        for (String[] sn : subnets) {
            if (out.size() >= cap) break;
            emitRange(out, sn[0], sn[1], 31, 99, cap);
            emitRange(out, sn[0], sn[1], 146, 254, cap);
        }
        return new ArrayList<>(out);
    }

    private static void emitRange(Set<String> out, String prefix, String selfLast, int start, int end, int cap) {
        for (int h = start; h <= end && out.size() < cap; h++) {
            if (!String.valueOf(h).equals(selfLast)) {
                out.add(prefix + h);
            }
        }
    }

    public static ProbeStatus probeAndFetchState(Context ctx, boolean resetSeq) {
        captureAppContext(ctx);
        if (ctx == null) {
            return new ProbeStatus(false, false, 0,
                    "尚未配对桌面端（可在「桌面外骨骼」自动搜寻动态端口或导入配对）", null);
        }
        if (!ConfigManager.isPartEnabled(ctx, "exo-remote")) {
            return new ProbeStatus(false, false, 0, "桌面外骨骼远控开关已关闭", null);
        }
        if (resetSeq) lastSeq = 0;
        String base = trimSlash(ConfigManager.getHubUrl(ctx));
        if (base.isEmpty()) {
            return new ProbeStatus(false, false, 0,
                    "尚未配对桌面端（可在「桌面外骨骼」自动搜寻动态端口或导入配对）", null);
        }
        String token = ConfigManager.getHubToken(ctx);
        String ws = ConfigManager.getHubWorkspace(ctx);

        ProbeStatus first = fetchRemoteStateOnce(ctx, base, token, ws);
        if (first.httpCode == 404 && !ws.isEmpty()) {
            ConfigManager.saveHubConfig(ctx, null, null, "", null);
            return fetchRemoteStateOnce(ctx, base, token, "");
        }
        return first;
    }

    private static ProbeStatus fetchRemoteStateOnce(Context ctx, String base, String token, String ws) {
        StringBuilder urlSb = new StringBuilder(base)
                .append("/remote/state?sinceSeq=").append(lastSeq);
        if (ws != null && !ws.isEmpty()) {
            urlSb.append("&workspaceDir=").append(encodeQueryParam(ws));
        }

        HttpURLConnection conn = null;
        try {
            conn = openLanAwareConnection(new URL(urlSb.toString()));
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(1500);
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
                    OverlayHudManager.renderExoQuestion(ctx, activeQ);
                }
                return new ProbeStatus(true, true, code,
                        "桌面端 dsh-exoskeleton 在线已连接 (seq=" + lastSeq + ")", json);
            }

            if (code == 401 || code == 403) {
                return new ProbeStatus(true, false, code,
                        "桌面端 dsh-exoskeleton 在线（端口已通，等待填写或更新配对 Token）", null);
            }

            return new ProbeStatus(true, false, code, "桌面端返回 HTTP " + code + ": " + body, null);
        } catch (Throwable e) {
            return new ProbeStatus(false, false, -1,
                    "未连上桌面外骨骼 (" + base + ": " + e.getMessage() + ")", null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String encodeQueryParam(String val) {
        if (val == null) return "";
        try {
            String androidEncoded = Uri.encode(val);
            if (androidEncoded != null) return androidEncoded;
        } catch (Throwable ignored) {}
        try {
            return URLEncoder.encode(val, "UTF-8").replace("+", "%20");
        } catch (Throwable ignored) {
            return val;
        }
    }

    public static String sendRemoteCommand(Context ctx, String command, String idempotencyKey) {
        return sendRemoteCommand(ctx, command, "life", "auto", idempotencyKey);
    }

    public static String sendRemoteCommand(
            Context ctx,
            String command,
            String contextMode,
            String tier,
            String idempotencyKey
    ) {
        captureAppContext(ctx);
        String cleanCtx = (contextMode != null && !contextMode.trim().isEmpty()) ? contextMode.trim() : "life";
        String cleanTier = (tier != null && !tier.trim().isEmpty()) ? tier.trim() : "auto";
        DelegateResult res = sendContractCommandInternal(ctx, command, cleanCtx, cleanTier, false, false, idempotencyKey);
        return res.replyMarkdown;
    }

    static String inferRequestedTier(String prompt, boolean escalateToMainBrain) {
        return escalateToMainBrain ? "l3_main" : "auto";
    }

    public static DelegateResult delegatePromptToExo(Context ctx, String prompt, boolean escalateToMainBrain) {
        return delegatePromptToExo(ctx, prompt, escalateToMainBrain, null, null);
    }

    public static DelegateResult delegatePromptToExo(
            Context ctx,
            String prompt,
            boolean escalateToMainBrain,
            String mobileSessionId,
            String mobileSessionTitle
    ) {
        DelegateOptions opts = new DelegateOptions(escalateToMainBrain, mobileSessionId, mobileSessionTitle);
        return delegatePromptWithOptions(ctx, prompt, opts);
    }

    public static DelegateResult delegatePromptWithOptions(
            Context ctx,
            String prompt,
            DelegateOptions options
    ) {
        captureAppContext(ctx);
        DelegateOptions safeOpts = options != null ? options : new DelegateOptions();
        String configuredTier = (ctx != null) ? ConfigManager.getExoPreferredTier(ctx) : "auto";
        String tier = safeOpts.escalateToMainBrain
                ? "l3_main"
                : ((configuredTier != null && !configuredTier.trim().isEmpty()) ? configuredTier.trim() : "auto");
        if (safeOpts.preferFallbackFlash && !safeOpts.escalateToMainBrain) {
            tier = "flash";
        }
        String contextMode = (ctx != null) ? ConfigManager.getExoContextMode(ctx) : "life";
        return sendContractCommandInternal(
                ctx, prompt, contextMode, tier, safeOpts.escalateToMainBrain, false, null,
                safeOpts.mobileSessionId, safeOpts.mobileSessionTitle, safeOpts);
    }

    private static DelegateResult sendContractCommandInternal(
            Context ctx,
            String command,
            String contextMode,
            String tier,
            boolean escalateToMainBrain,
            boolean stripL1DraftAdvice,
            String idempotencyKey
    ) {
        return sendContractCommandInternal(
                ctx, command, contextMode, tier, escalateToMainBrain, stripL1DraftAdvice, idempotencyKey, null, null, null);
    }

    private static DelegateResult sendContractCommandInternal(
            Context ctx,
            String command,
            String contextMode,
            String tier,
            boolean escalateToMainBrain,
            boolean stripL1DraftAdvice,
            String idempotencyKey,
            String mobileSessionId,
            String mobileSessionTitle,
            DelegateOptions options
    ) {
        if (command == null || command.trim().isEmpty()) {
            return new DelegateResult(false, "空远控命令", tier);
        }
        final String requestId = UUID.randomUUID().toString();
        String base = trimSlash(ConfigManager.getHubUrl(ctx));
        if (base.isEmpty()) {
            String disc = discoverDesktopExoUrl(ctx);
            if (disc.startsWith("✅")) {
                base = trimSlash(ConfigManager.getHubUrl(ctx));
            }
        }
        if (base.isEmpty()) {
            if (MobileCompanionServer.isRunning()) {
                JSONObject payload = buildContractV2CommandPayload(
                        command, contextMode, tier, escalateToMainBrain, stripL1DraftAdvice, idempotencyKey,
                        false, requestId, mobileSessionId, mobileSessionTitle, 8000, options);
                DelegateResult rev = tryReverseRelay(payload, command, tier, escalateToMainBrain);
                if (rev != null) {
                    return rev;
                }
            }
            return new DelegateResult(false, "❌ 尚未配对桌面端（请先自动搜寻或导入桌面外骨骼配对信息）", tier);
        }
        String token = ConfigManager.getHubToken(ctx);
        String ws = ConfigManager.getHubWorkspace(ctx);

        DelegateResult firstAttempt = postCommandToBase(ctx, base, token, ws, command,
                contextMode, tier, escalateToMainBrain, stripL1DraftAdvice, idempotencyKey,
                requestId, mobileSessionId, mobileSessionTitle, false, options);
        if (firstAttempt.accepted) {
            return firstAttempt;
        }
        boolean shouldDiscoverOrRelay = firstAttempt.replyMarkdown.startsWith("❌")
                || firstAttempt.httpCode >= 500
                || firstAttempt.httpCode == 408
                || firstAttempt.httpCode == 404
                || firstAttempt.replyMarkdown.contains("HTTP 5")
                || firstAttempt.replyMarkdown.contains("HTTP 408")
                || firstAttempt.replyMarkdown.contains("HTTP 404");
        if (shouldDiscoverOrRelay) {
            String disc = discoverDesktopExoUrl(ctx);
            if (disc.startsWith("✅")) {
                String newBase = trimSlash(ConfigManager.getHubUrl(ctx));
                String freshWs = ConfigManager.getHubWorkspace(ctx);
                DelegateResult retry = postCommandToBase(ctx, newBase, token, freshWs, command,
                        contextMode, tier, escalateToMainBrain, stripL1DraftAdvice, idempotencyKey,
                        requestId, mobileSessionId, mobileSessionTitle, false, options);
                if (retry.accepted) {
                    return retry;
                }
                firstAttempt = retry;
            }
            if (MobileCompanionServer.isRunning()) {
                JSONObject payload = buildContractV2CommandPayload(
                        command, contextMode, tier, escalateToMainBrain, stripL1DraftAdvice, idempotencyKey,
                        false, requestId, mobileSessionId, mobileSessionTitle, 8000, options);
                DelegateResult rev = tryReverseRelay(payload, command, tier, escalateToMainBrain);
                if (rev != null) {
                    return rev;
                }
            }
        }
        return firstAttempt;
    }

    static String summarizeCommandPreview(String command) {
        if (command == null) return "";
        String s = command.trim();
        if (s.isEmpty()) return "";
        boolean hadAudioHint = s.contains("语音") || s.contains("audio/wav") || s.contains("录音");
        boolean hadImageHint = s.contains("图片") || s.contains("image/jpeg");
        // Strip internal bracketed upload wrappers and artifact reference lines
        int bracketIdx = s.indexOf("\n\n[");
        if (bracketIdx >= 0) {
            s = s.substring(0, bracketIdx).trim();
        }
        s = s.replaceAll("(?m)^\\s*(artifactPath|previewUrl|artifactId):.*$", "").trim();
        s = s.replaceAll("(?s)\\[手机已上传[^\\]]*\\]", "").trim();
        s = s.replaceAll("请结合本机资产卡[^。\\n]*[。.]?", "").trim();
        s = s.replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) {
            if (hadAudioHint) return "语音指令";
            if (hadImageHint) return "图片指令";
            return "";
        }
        if (s.length() > 36) {
            return s.substring(0, 35) + "…";
        }
        return s;
    }

    static DelegateResult formatCommandSuccess(
            String command, String tier, boolean escalateToMainBrain, JSONObject obj, String rawFallback) {
        String shown = rawFallback != null ? rawFallback : "";
        String respTier = tier;
        boolean pending = false;
        boolean hasPendingField = false;
        String requestId = "";
        String desktopSessionId = "";
        String desktopSessionScope = "";
        String desktopModel = "";
        String failureKind = "";
        String stepReached = "";
        String humanReason = "";
        String handoffPackage = "";
        String approvalId = "";
        boolean okFlag = true;
        String status = "";
        if (obj != null) {
            respTier = obj.optString("effectiveTier", obj.optString("tier", tier));
            JSONObject dataObj = obj.optJSONObject("data");
            if (dataObj != null) {
                String dataTier = dataObj.optString("effectiveTier", dataObj.optString("tier", "")).trim();
                if (!dataTier.isEmpty() && (respTier == null || respTier.isEmpty()
                        || "remote".equalsIgnoreCase(respTier) || "route".equalsIgnoreCase(respTier))) {
                    respTier = dataTier;
                }
            }
            okFlag = !obj.has("ok") || obj.optBoolean("ok", true);
            status = firstNonEmpty(
                    obj.optString("status", ""),
                    dataObj != null ? dataObj.optString("status", "") : "").toLowerCase(java.util.Locale.ROOT);
            hasPendingField = obj.has("pending") || (dataObj != null && dataObj.has("pending"));
            pending = obj.has("pending")
                    ? obj.optBoolean("pending", false)
                    : (dataObj != null && dataObj.optBoolean("pending", false));
            requestId = firstNonEmpty(
                    obj.optString("requestId", ""),
                    dataObj != null ? dataObj.optString("requestId", "") : "");
            desktopSessionId = firstNonEmpty(
                    obj.optString("sessionId", ""),
                    dataObj != null ? dataObj.optString("sessionId", "") : "");
            desktopSessionScope = firstNonEmpty(
                    obj.optString("sessionScope", ""),
                    dataObj != null ? dataObj.optString("sessionScope", "") : "");
            desktopModel = firstNonEmpty(
                    obj.optString("model", ""),
                    dataObj != null ? dataObj.optString("model", "") : "");
            failureKind = firstNonEmpty(
                    obj.optString("failureKind", ""),
                    dataObj != null ? dataObj.optString("failureKind", "") : "");
            stepReached = firstNonEmpty(
                    obj.optString("stepReached", ""),
                    dataObj != null ? dataObj.optString("stepReached", "") : "");
            humanReason = firstNonEmpty(
                    obj.optString("humanReason", ""),
                    obj.optString("error", ""),
                    dataObj != null ? dataObj.optString("humanReason", "") : "",
                    dataObj != null ? dataObj.optString("error", "") : "");
            handoffPackage = firstNonEmpty(
                    obj.optString("handoffPackage", ""),
                    dataObj != null ? dataObj.optString("handoffPackage", "") : "");
            approvalId = firstNonEmpty(
                    obj.optString("approvalId", ""),
                    dataObj != null ? dataObj.optString("approvalId", "") : "");
            String txt = firstNonEmpty(
                    obj.optString("reply", ""),
                    obj.optString("answer", ""),
                    obj.optString("summary", ""),
                    obj.optString("message", ""),
                    dataObj != null ? dataObj.optString("reply", "") : "",
                    dataObj != null ? dataObj.optString("answer", "") : "",
                    dataObj != null ? dataObj.optString("summary", "") : "",
                    dataObj != null ? dataObj.optString("message", "") : "");
            if (!txt.isEmpty()) shown = txt;
        }
        boolean isFailure = !okFlag || "error".equals(status) || "input_required".equals(status);
        if (isFailure) {
            if ("input_required".equals(status) && failureKind.isEmpty()) {
                failureKind = !approvalId.isEmpty() ? "permission_or_approval"
                        : (!handoffPackage.isEmpty() ? "handoff_human" : "input_required");
            }
            String errText = !humanReason.isEmpty() ? humanReason : (!shown.isEmpty() ? shown : "电脑端未能完成执行");
            return new DelegateResult(false, errText, respTier, 200,
                    false, requestId, desktopSessionId, desktopSessionScope, desktopModel,
                    failureKind, stepReached, humanReason, handoffPackage, approvalId);
        }
        boolean isRealAiReply = !pending && ("life".equals(desktopSessionScope) || hasPendingField);
        String finalMarkdown;
        if (pending) {
            finalMarkdown = !shown.isEmpty() ? shown : "⏳ 电脑端独立大脑正在思考中…";
        } else if (isRealAiReply) {
            finalMarkdown = !shown.isEmpty() ? shown : "已完成";
        } else {
            String preview = summarizeCommandPreview(command);
            String prefix = escalateToMainBrain
                    ? "✅ 已升维并发送至桌面外骨骼高智商主脑：\n"
                    : (!preview.isEmpty()
                            ? ("✅ 桌面外骨骼已接收 `" + preview + "`：\n")
                            : "✅ 桌面外骨骼已接收指令：\n");
            finalMarkdown = shown.isEmpty() ? prefix + "OK" : (prefix + shown);
        }
        return new DelegateResult(true, finalMarkdown, respTier, 200,
                pending, requestId, desktopSessionId, desktopSessionScope, desktopModel,
                failureKind, stepReached, humanReason, handoffPackage, approvalId);
    }

    private static DelegateResult tryReverseRelay(
            JSONObject payload, String command, String tier, boolean escalateToMainBrain) {
        if (!MobileCompanionServer.isRunning()) return null;
        try {
            if (payload != null) payload.put("waitMs", 8000);
        } catch (Throwable ignored) {}
        JSONObject revResp = MobileCompanionServer.enqueueReverseCommandAndAwait(payload, 16000L);
        if (revResp == null) return null;
        String err = revResp.optString("error", "").trim();
        String status = revResp.optString("status", "").trim();
        int httpStatus = revResp.optInt("status", 200);
        boolean okFlag = !revResp.has("ok") || revResp.optBoolean("ok", true);
        if (!err.isEmpty() || !okFlag || httpStatus >= 400
                || "error".equalsIgnoreCase(status) || "failed".equalsIgnoreCase(status)) {
            String detail = !err.isEmpty() ? err : revResp.optString("reply", status);
            return new DelegateResult(false,
                    "⚠ 桌面外骨骼反向通道返回错误: " + (detail.isEmpty() ? "unknown" : detail), tier, httpStatus,
                    false, revResp.optString("requestId", ""), "", "", "",
                    revResp.optString("failureKind", ""),
                    revResp.optString("stepReached", ""),
                    revResp.optString("humanReason", detail),
                    revResp.optString("handoffPackage", ""),
                    revResp.optString("approvalId", ""));
        }
        return formatCommandSuccess(command, tier, escalateToMainBrain, revResp, "");
    }

    private static DelegateResult postCommandToBase(
            Context ctx,
            String base,
            String token,
            String ws,
            String command,
            String contextMode,
            String tier,
            boolean escalateToMainBrain,
            boolean stripL1DraftAdvice,
            String idempotencyKey,
            String requestId,
            String mobileSessionId,
            String mobileSessionTitle,
            boolean allowReverseRelay,
            DelegateOptions options
    ) {
        String cleanWs = ws != null ? ws.trim() : "";
        DelegateResult first = postCommandToBaseOnce(base, token, cleanWs, command,
                contextMode, tier, escalateToMainBrain, stripL1DraftAdvice, idempotencyKey,
                requestId, mobileSessionId, mobileSessionTitle, allowReverseRelay, options);
        if (!first.accepted && first.httpCode == 404 && !cleanWs.isEmpty()) {
            if (ctx != null) {
                ConfigManager.saveHubConfig(ctx, null, null, "", null);
            }
            return postCommandToBaseOnce(base, token, "", command,
                    contextMode, tier, escalateToMainBrain, stripL1DraftAdvice, idempotencyKey,
                    requestId, mobileSessionId, mobileSessionTitle, allowReverseRelay, options);
        }
        return first;
    }

    private static DelegateResult postCommandToBaseOnce(
            String base,
            String token,
            String ws,
            String command,
            String contextMode,
            String tier,
            boolean escalateToMainBrain,
            boolean stripL1DraftAdvice,
            String idempotencyKey,
            String requestId,
            String mobileSessionId,
            String mobileSessionTitle,
            boolean allowReverseRelay,
            DelegateOptions options
    ) {
        StringBuilder urlSb = new StringBuilder(base).append("/remote/command");
        if (ws != null && !ws.isEmpty()) {
            urlSb.append("?workspaceDir=").append(encodeQueryParam(ws));
        }

        JSONObject payload = buildContractV2CommandPayload(
                command, contextMode, tier, escalateToMainBrain, stripL1DraftAdvice, idempotencyKey,
                false, requestId, mobileSessionId, mobileSessionTitle, 10000, options);
        HttpURLConnection conn = null;
        try {
            conn = openLanAwareConnection(new URL(urlSb.toString()));
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(2200);
            conn.setReadTimeout(18000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-workbench-remote", "1");
            if (!token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code >= 200 && code < 300) {
                JSONObject obj = null;
                try {
                    obj = new JSONObject(body);
                } catch (Throwable ignored) {}
                return formatCommandSuccess(command, tier, escalateToMainBrain, obj, body);
            }
            JSONObject errObj = null;
            try {
                errObj = new JSONObject(body);
            } catch (Throwable ignored) {}
            if (errObj != null) {
                return new DelegateResult(
                        false,
                        "⚠ 桌面外骨骼返回 HTTP " + code + ": " + body,
                        tier,
                        code,
                        false,
                        firstNonEmpty(errObj.optString("requestId", ""), requestId),
                        errObj.optString("sessionId", ""),
                        errObj.optString("sessionScope", ""),
                        errObj.optString("model", ""),
                        errObj.optString("failureKind", ""),
                        errObj.optString("stepReached", ""),
                        firstNonEmpty(errObj.optString("humanReason", ""), errObj.optString("error", "")),
                        errObj.optString("handoffPackage", ""),
                        errObj.optString("approvalId", "")
                );
            }
            return new DelegateResult(false, "⚠ 桌面外骨骼返回 HTTP " + code + ": " + body, tier, code);
        } catch (IOException ioe) {
            if (allowReverseRelay && MobileCompanionServer.isRunning()) {
                DelegateResult rev = tryReverseRelay(payload, command, tier, escalateToMainBrain);
                if (rev != null) return rev;
            }
            return new DelegateResult(false, "❌ 桌面外骨骼连接失败: " + ioe.getMessage(), tier, -1);
        } catch (Throwable e) {
            return new DelegateResult(false, "❌ 桌面外骨骼连接失败: " + e.getMessage(), tier, -1);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static void startOrEnsureMobileWorkerLoop(Context ctx) {
        captureAppContext(ctx);
        if (ctx == null || !ConfigManager.isPartEnabled(ctx, "exo-remote")) return;
        final Context app = ctx.getApplicationContext();
        MobileCompanionServer.ensureStarted(app);
        String token = ConfigManager.getHubToken(ctx);
        if (token.isEmpty()) return;
        if (!workerLoopStarted.compareAndSet(false, true)) return;

        Thread t = new Thread(() -> {
            int backoffMs = 4000;
            int consecutiveNetFailures = 0;
            while (ConfigManager.isPartEnabled(app, "exo-remote")) {
                try {
                    String tkn = ConfigManager.getHubToken(app);
                    if (tkn.isEmpty()) {
                        Thread.sleep(10000);
                        continue;
                    }
                    int pollState = pollAndExecuteOnce(app);
                    if (pollState == POLL_OK_HANDLED || pollState == POLL_OK_IDLE) {
                        consecutiveNetFailures = 0;
                        backoffMs = (pollState == POLL_OK_HANDLED) ? 300 : 3500;
                    } else if (pollState == POLL_AUTH_FAIL) {
                        consecutiveNetFailures = 0;
                        backoffMs = 8000;
                    } else {
                        consecutiveNetFailures++;
                        if (consecutiveNetFailures >= 2) {
                            try {
                                discoverDesktopExoUrl(app);
                            } catch (Throwable ignored) {}
                            consecutiveNetFailures = 0;
                        }
                        backoffMs = (pollState == POLL_HTTP_404)
                                ? 10000
                                : Math.min(20000, backoffMs + 4000);
                    }
                    Thread.sleep(backoffMs);
                } catch (InterruptedException ie) {
                    break;
                } catch (Throwable err) {
                    consecutiveNetFailures++;
                    if (consecutiveNetFailures >= 2) {
                        try {
                            discoverDesktopExoUrl(app);
                        } catch (Throwable ignored) {}
                        consecutiveNetFailures = 0;
                    }
                    backoffMs = Math.min(20000, backoffMs + 4000);
                    try { Thread.sleep(backoffMs); } catch (InterruptedException ignored) { break; }
                }
            }
            workerLoopStarted.set(false);
        }, "sm_exo_mobile_worker");
        t.setDaemon(true);
        t.start();
    }

    private static int pollAndExecuteOnce(Context app) throws Exception {
        String base = trimSlash(ConfigManager.getHubUrl(app));
        if (base.isEmpty()) {
            return POLL_HTTP_ERR;
        }
        String token = ConfigManager.getHubToken(app);
        String deviceName = android.os.Build.MODEL != null && !android.os.Build.MODEL.trim().isEmpty()
                ? android.os.Build.MODEL.trim() : "Android-Phone";
        String deviceId = "";
        try {
            deviceId = android.provider.Settings.Secure.getString(
                    app.getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
        } catch (Throwable ignored) {
        }
        if (deviceId == null || deviceId.trim().isEmpty()) {
            deviceId = "shellmind-" + Math.abs(deviceName.hashCode());
        }
        JSONArray capList = new JSONArray();
        if (PrivilegeExecutor.isShizukuGranted()) capList.put("virtual_display");
        capList.put("a11y_enhanced_web");
        capList.put("app_recipes");
        capList.put("handoff_human");

        int activeCompanionPort = MobileCompanionServer.getActivePort();
        JSONArray companionUrls = MobileCompanionServer.collectCompanionUrls(activeCompanionPort);
        JSONObject manifest = BgVirtualDisplayManager.buildCompanionManifest(
                app, activeCompanionPort, companionUrls);

        JSONObject caps = new JSONObject()
                .put("contractVersion", 2)
                .put("deviceId", deviceId)
                .put("deviceName", deviceName)
                .put("capabilities", capList)
                .put("virtualDisplayReady", PrivilegeExecutor.isShizukuGranted())
                .put("activeBgDisplayId", PrivilegeExecutor.getActiveBgDisplayId())
                .put("a11yEnhancedWebReady", true)
                .put("hasLocalApiKey", !ModelProfileManager.getApiKeyForSlot(app, "primary").isEmpty())
                .put("appRecipes", AppRecipeVault.listRecipesSummary(app))
                .put("companionPort", activeCompanionPort)
                .put("companionUrls", companionUrls)
                .put("manifest", manifest)
                .put("waitMs", 12000);

        HttpURLConnection conn = null;
        try {
            conn = openLanAwareConnection(new URL(base + "/remote/mobile/poll"));
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(2000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-workbench-remote", "1");
            if (!token.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + token);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(caps.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            if (code == 401 || code == 403) {
                return POLL_AUTH_FAIL;
            }
            if (code == 404) {
                // 兼容尚未升级 /remote/mobile/poll 的 v1 桌面端
                return POLL_HTTP_404;
            }
            if (code < 200 || code >= 300) return POLL_HTTP_ERR;
            String body = readStream(conn.getInputStream());
            if (body.isEmpty()) return POLL_OK_IDLE;
            JSONObject resp = new JSONObject(body);
            JSONObject action = resp.has("op") ? resp : resp.optJSONObject("action");
            if (action == null || !action.has("op")) return POLL_OK_IDLE;

            String actionId = action.optString("actionId", "");
            String taskId = action.optString("taskId", "");
            String ticketId = action.optString("ticketId", "");
            String op = action.optString("op", "");
            JSONObject args = action.optJSONObject("params");
            if (args == null) args = action.optJSONObject("args");
            if (args == null) args = action;
            JSONObject res = BgVirtualDisplayManager.executeMobileOp(app, op, args);
            res.put("actionId", actionId);
            if (!taskId.isEmpty()) res.put("taskId", taskId);
            if (!ticketId.isEmpty()) res.put("ticketId", ticketId);
            String currentApp = res.optString("currentApp",
                    res.optString("packageName", res.optString("pkg", "")));
            if (!currentApp.isEmpty()) res.put("currentApp", currentApp);
            postMobileResult(base, token, res);
            return POLL_OK_HANDLED;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void postMobileResult(String base, String token, JSONObject resultPayload) {
        HttpURLConnection conn = null;
        try {
            conn = openLanAwareConnection(new URL(base + "/remote/mobile/result"));
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(2000);
            conn.setReadTimeout(6000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-workbench-remote", "1");
            if (!token.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + token);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(resultPayload.toString().getBytes(StandardCharsets.UTF_8));
            }
            conn.getResponseCode();
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static String decideQuestion(Context ctx, String questionId, int oneBasedOptionIndex) {
        String cmd = "/decide " + questionId + " " + oneBasedOptionIndex;
        String idem = "q:" + questionId + ":" + oneBasedOptionIndex;
        return sendRemoteCommand(ctx, cmd, idem);
    }

    private static String stripDataUriPrefix(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.startsWith("data:")) {
            int comma = s.indexOf(',');
            if (comma >= 0 && comma + 1 < s.length()) {
                return s.substring(comma + 1).trim();
            }
        }
        return s;
    }

    public static JSONObject uploadMobileArtifact(
            Context ctx,
            String mediaBase64,
            String mimeType,
            String filename,
            String note
    ) {
        captureAppContext(ctx);
        String rawB64 = stripDataUriPrefix(mediaBase64);
        if (rawB64.isEmpty()) {
            return buildDialogueErrorJson("empty_artifact_payload");
        }
        if (ctx == null) {
            return buildDialogueErrorJson("missing_context");
        }
        String cleanMime = (mimeType != null && !mimeType.trim().isEmpty())
                ? mimeType.trim() : "application/octet-stream";
        String cleanName = filename != null ? filename.trim() : "";
        String cleanNote = note != null ? note.trim() : "";

        JSONObject body = new JSONObject();
        try {
            body.put("mimeType", cleanMime);
            if (!cleanName.isEmpty()) {
                body.put("filename", cleanName);
                body.put("label", cleanName);
            } else if (!cleanNote.isEmpty()) {
                body.put("label", cleanNote);
            }
            if (!cleanNote.isEmpty()) body.put("note", cleanNote);
            body.put("mediaBase64", rawB64);
            if (cleanMime.startsWith("image/")) {
                body.put("imageJpegB64", rawB64);
            } else if (cleanMime.startsWith("audio/")) {
                body.put("audioWavB64", rawB64);
            }
        } catch (Throwable ignored) {}

        return postArtifactBody(ctx, body);
    }

    public static JSONObject uploadMobileArtifact(
            Context ctx,
            String imageJpegB64,
            String label,
            String ticketId,
            String note,
            String html
    ) {
        captureAppContext(ctx);
        String img = stripDataUriPrefix(imageJpegB64);
        String htmlStr = html != null ? html.trim() : "";
        if (img.isEmpty() && htmlStr.isEmpty()) {
            return buildDialogueErrorJson("empty_artifact_payload");
        }
        if (ctx == null) {
            return buildDialogueErrorJson("missing_context");
        }

        JSONObject body = new JSONObject();
        try {
            body.put("imageJpegB64", img);
            if (!img.isEmpty()) {
                body.put("mimeType", "image/jpeg");
            }
            if (label != null && !label.trim().isEmpty()) body.put("label", label.trim());
            if (ticketId != null && !ticketId.trim().isEmpty()) body.put("ticketId", ticketId.trim());
            if (note != null && !note.trim().isEmpty()) body.put("note", note.trim());
            if (!htmlStr.isEmpty()) body.put("html", htmlStr);
        } catch (Throwable ignored) {}

        return postArtifactBody(ctx, body);
    }

    private static JSONObject postArtifactBody(Context ctx, JSONObject body) {
        String base = trimSlash(ConfigManager.getHubUrl(ctx));
        if (base.isEmpty()) {
            String disc = discoverDesktopExoUrl(ctx);
            if (disc.startsWith("✅")) {
                base = trimSlash(ConfigManager.getHubUrl(ctx));
            }
        }
        if (base.isEmpty()) {
            JSONObject rev = tryReverseArtifactRelay(body);
            if (rev != null) {
                return rev;
            }
            return buildDialogueErrorJson("not_paired_with_desktop");
        }
        String token = ConfigManager.getHubToken(ctx);
        String ws = ConfigManager.getHubWorkspace(ctx);
        try {
            return postArtifactOnceWithWorkspaceHeal(ctx, base, token, ws, body);
        } catch (IOException firstIoErr) {
            String disc = discoverDesktopExoUrl(ctx);
            if (disc.startsWith("✅")) {
                String newBase = trimSlash(ConfigManager.getHubUrl(ctx));
                String freshWs = ConfigManager.getHubWorkspace(ctx);
                try {
                    return postArtifactOnceWithWorkspaceHeal(ctx, newBase, token, freshWs, body);
                } catch (IOException retryIoErr) {
                    JSONObject rev = tryReverseArtifactRelay(body);
                    if (rev != null) {
                        return rev;
                    }
                    String errMsg = retryIoErr.getMessage() != null ? retryIoErr.getMessage() : retryIoErr.getClass().getSimpleName();
                    return buildDialogueErrorJson(errMsg);
                } catch (Throwable retryErr) {
                    String errMsg = retryErr.getMessage() != null ? retryErr.getMessage() : retryErr.getClass().getSimpleName();
                    return buildDialogueErrorJson(errMsg);
                }
            }
            JSONObject rev = tryReverseArtifactRelay(body);
            if (rev != null) {
                return rev;
            }
            String errMsg = firstIoErr.getMessage() != null ? firstIoErr.getMessage() : firstIoErr.getClass().getSimpleName();
            return buildDialogueErrorJson(errMsg);
        } catch (Throwable err) {
            String errMsg = err.getMessage() != null ? err.getMessage() : err.getClass().getSimpleName();
            return buildDialogueErrorJson(errMsg);
        }
    }

    private static JSONObject postArtifactOnceWithWorkspaceHeal(
            Context ctx, String base, String token, String ws, JSONObject body) throws Exception {
        String urlStr = base + "/remote/mobile/artifact"
                + (ws != null && !ws.isEmpty() ? ("?workspaceDir=" + encodeQueryParam(ws)) : "");
        JSONObject res = postJsonWithHeaders(urlStr, token, body, 2500, 12000);
        if (ws != null && !ws.isEmpty() && res.optInt("httpCode", 0) == 404) {
            if (ctx != null) {
                ConfigManager.saveHubConfig(ctx, null, null, "", null);
            }
            return postJsonWithHeaders(base + "/remote/mobile/artifact", token, body, 2500, 12000);
        }
        return res;
    }

    private static JSONObject tryReverseArtifactRelay(JSONObject body) {
        if (!MobileCompanionServer.isRunning() || body == null) return null;
        JSONObject relayPayload = new JSONObject();
        try {
            relayPayload.put("path", "/remote/mobile/artifact");
            relayPayload.put("method", "POST");
            relayPayload.put("body", body);
        } catch (Throwable ignored) {}
        JSONObject revResp = MobileCompanionServer.enqueueReverseCommandAndAwait(relayPayload, 12000L);
        return normalizeReverseDialogueResponse(revResp);
    }

    private static JSONObject postJsonWithHeaders(
            String urlStr,
            String token,
            JSONObject body,
            int connectTimeoutMs,
            int readTimeoutMs
    ) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = openLanAwareConnection(new URL(urlStr));
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-workbench-remote", "1");
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            return parseDialogueResponse(conn);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static JSONObject sendRoleDialogue(
            Context ctx,
            String target,
            String message,
            String ticketId,
            boolean urgent
    ) {
        captureAppContext(ctx);
        if (ctx == null) return buildDialogueErrorJson("missing_context");
        String msg = message != null ? message.trim() : "";
        if (msg.isEmpty()) return buildDialogueErrorJson("empty_message");

        String cleanTarget = target != null ? target.trim() : "";
        String cleanTicket = ticketId != null ? ticketId.trim() : "";
        JSONObject bodyPayload = new JSONObject();
        try {
            bodyPayload.put("target", cleanTarget);
            bodyPayload.put("message", msg);
            if (!cleanTicket.isEmpty()) bodyPayload.put("ticketId", cleanTicket);
            bodyPayload.put("urgent", urgent);
            bodyPayload.put("actor", "shellmind");
        } catch (Throwable ignored) {}

        JSONObject relayPayload = new JSONObject();
        try {
            relayPayload.put("path", "/dialogue");
            relayPayload.put("method", "POST");
            relayPayload.put("body", bodyPayload);
            relayPayload.put("target", cleanTarget);
            relayPayload.put("message", msg);
            if (!cleanTicket.isEmpty()) relayPayload.put("ticketId", cleanTicket);
            relayPayload.put("urgent", urgent);
            relayPayload.put("actor", "shellmind");
        } catch (Throwable ignored) {}

        return executeDialogueWithFallback(ctx, "POST", "/dialogue", bodyPayload, relayPayload);
    }

    public static JSONObject fetchRoleDialogue(
            Context ctx,
            String target,
            String ticketId,
            int limit
    ) {
        captureAppContext(ctx);
        if (ctx == null) return buildDialogueErrorJson("missing_context");

        int clampLimit = Math.max(1, Math.min(200, limit <= 0 ? 50 : limit));
        StringBuilder pathSb = new StringBuilder("/dialogue?limit=").append(clampLimit);
        if (target != null && !target.trim().isEmpty()) {
            pathSb.append("&target=").append(Uri.encode(target.trim()));
        }
        if (ticketId != null && !ticketId.trim().isEmpty()) {
            pathSb.append("&ticketId=").append(Uri.encode(ticketId.trim()));
        }
        String relPath = pathSb.toString();

        JSONObject relayPayload = new JSONObject();
        try {
            relayPayload.put("path", relPath);
            relayPayload.put("method", "GET");
        } catch (Throwable ignored) {}

        return executeDialogueWithFallback(ctx, "GET", relPath, null, relayPayload);
    }

    public static JSONObject approveRemoteAction(Context ctx, String approvalId, boolean approved) {
        captureAppContext(ctx);
        if (ctx == null) return buildDialogueErrorJson("missing_context");
        String cleanId = approvalId != null ? approvalId.trim() : "";
        if (cleanId.isEmpty()) return buildDialogueErrorJson("missing_approval_id");
        String decision = approved ? "approve" : "reject";

        JSONObject bodyPayload = new JSONObject();
        try {
            bodyPayload.put("approvalId", cleanId);
            bodyPayload.put("decision", decision);
            bodyPayload.put("approved", approved);
        } catch (Throwable ignored) {}

        JSONObject relayPayload = new JSONObject();
        try {
            relayPayload.put("path", "/remote/approve");
            relayPayload.put("method", "POST");
            relayPayload.put("body", bodyPayload);
            relayPayload.put("approvalId", cleanId);
            relayPayload.put("decision", decision);
            relayPayload.put("approved", approved);
        } catch (Throwable ignored) {}

        return executeDialogueWithFallback(ctx, "POST", "/remote/approve", bodyPayload, relayPayload);
    }

    public static void approveRemoteActionAsync(Context ctx, String approvalId, boolean approved) {
        if (ctx == null || approvalId == null || approvalId.trim().isEmpty()) return;
        final Context appCtx = ctx.getApplicationContext();
        final String cleanId = approvalId.trim();
        Thread t = new Thread(() -> {
            JSONObject resp = approveRemoteAction(appCtx, cleanId, approved);
            boolean ok = resp != null && resp.optBoolean("ok", false);
            if (ok) {
                OverlayHudManager.updateStatus(appCtx,
                        approved ? "✅ 已批准电脑执行" : "🚫 已拒绝电脑执行",
                        "电脑端将继续处理…");
            } else {
                String err = resp != null ? resp.optString("error", "请求未成功") : "请求未成功";
                OverlayHudManager.updateStatus(appCtx, "⚠ 审批发送异常", err);
            }
        }, "sm_exo_approve_" + cleanId.substring(0, Math.min(8, cleanId.length())));
        t.setDaemon(true);
        t.start();
    }

    public static JSONObject fetchRemoteReply(Context ctx, String requestId) {
        captureAppContext(ctx);
        if (ctx == null) return buildDialogueErrorJson("missing_context");
        String cleanReqId = requestId != null ? requestId.trim() : "";
        if (cleanReqId.isEmpty()) return buildDialogueErrorJson("missing_request_id");

        String relPath = "/remote/replies?requestId=" + encodeQueryParam(cleanReqId);
        JSONObject relayPayload = new JSONObject();
        try {
            relayPayload.put("path", "/remote/replies");
            relayPayload.put("method", "GET");
            relayPayload.put("requestId", cleanReqId);
        } catch (Throwable ignored) {}

        return executeDialogueWithFallback(ctx, "GET", relPath, null, relayPayload);
    }

    public static void watchPendingReplyAsync(Context app, String requestId) {
        captureAppContext(app);
        if (app == null || requestId == null || requestId.trim().isEmpty()) return;
        final Context appCtx = app.getApplicationContext();
        final String cleanReqId = requestId.trim();
        if (CommandCoordinator.isDesktopRequestDelivered(cleanReqId)) return;
        if (!ACTIVE_REPLY_WATCHERS.add(cleanReqId)) return;

        Thread t = new Thread(() -> {
            long startMs = System.currentTimeMillis();
            long deadlineMs = startMs + 5L * 60L * 1000L;
            String lastProgressStep = "";
            try {
                while (!CommandCoordinator.isDesktopRequestDelivered(cleanReqId)) {
                    long now = System.currentTimeMillis();
                    if (now >= deadlineMs) break;
                    long sleepMs = (now - startMs < 30_000L) ? 2500L : 4000L;
                    try {
                        Thread.sleep(sleepMs);
                    } catch (InterruptedException ie) {
                        break;
                    }
                    if (CommandCoordinator.isDesktopRequestDelivered(cleanReqId)) break;

                    JSONObject resp = fetchRemoteReply(appCtx, cleanReqId);
                    if (resp == null || !resp.optBoolean("ok", false)) continue;

                    JSONObject item = resp.optJSONObject("item");
                    if (item == null) {
                        JSONArray items = resp.optJSONArray("items");
                        if (items != null && items.length() > 0) {
                            for (int i = 0; i < items.length(); i++) {
                                JSONObject cand = items.optJSONObject(i);
                                if (cand != null && (cleanReqId.equals(cand.optString("requestId", "")) || items.length() == 1)) {
                                    item = cand;
                                    break;
                                }
                            }
                        }
                    }
                    JSONObject src = item != null ? item : resp;
                    String status = firstNonEmpty(
                            src.optString("status", ""),
                            resp.optString("status", "")).toLowerCase(java.util.Locale.ROOT);
                    boolean isPendingStatus = "pending".equals(status)
                            || (status.isEmpty() && src.optBoolean("pending", resp.optBoolean("pending", false)));
                    if (isPendingStatus) {
                        String progressText = firstNonEmpty(
                                src.optString("progressText", ""),
                                src.optString("stepText", ""),
                                resp.optString("progressText", ""),
                                resp.optString("stepText", ""));
                        if (!progressText.isEmpty() && !progressText.equals(lastProgressStep)) {
                            lastProgressStep = progressText;
                            String mobileSessionId = firstNonEmpty(
                                    src.optString("mobileSessionId", ""),
                                    resp.optString("mobileSessionId", ""));
                            boolean backgroundAppActive = src.has("backgroundAppActive")
                                    ? src.optBoolean("backgroundAppActive", false)
                                    : resp.optBoolean("backgroundAppActive", false);
                            String appName = firstNonEmpty(
                                    src.optString("appName", ""),
                                    resp.optString("appName", ""));
                            CommandCoordinator.onDesktopProgress(
                                    appCtx, cleanReqId, mobileSessionId, progressText, backgroundAppActive, appName);
                        }
                    } else if ("done".equals(status) || "error".equals(status) || "input_required".equals(status)) {
                        boolean replyOk = "done".equals(status) && src.optBoolean("ok", true);
                        String mobileSessionId = firstNonEmpty(
                                src.optString("mobileSessionId", ""),
                                resp.optString("mobileSessionId", ""));
                        String reply = firstNonEmpty(
                                src.optString("reply", ""),
                                src.optString("answer", ""),
                                src.optString("summary", ""),
                                src.optString("message", ""),
                                resp.optString("reply", ""),
                                resp.optString("answer", ""));
                        String model = firstNonEmpty(
                                src.optString("model", ""),
                                resp.optString("model", ""));
                        String tier = firstNonEmpty(
                                src.optString("tier", ""),
                                src.optString("effectiveTier", ""),
                                resp.optString("tier", ""));
                        String sessionScope = firstNonEmpty(
                                src.optString("sessionScope", ""),
                                resp.optString("sessionScope", ""));
                        String error = firstNonEmpty(
                                src.optString("error", ""),
                                resp.optString("error", ""));
                        String failureKind = firstNonEmpty(
                                src.optString("failureKind", ""),
                                resp.optString("failureKind", ""));
                        String stepReached = firstNonEmpty(
                                src.optString("stepReached", ""),
                                resp.optString("stepReached", ""));
                        String humanReason = firstNonEmpty(
                                src.optString("humanReason", ""),
                                resp.optString("humanReason", ""));
                        String handoffPackage = firstNonEmpty(
                                src.optString("handoffPackage", ""),
                                resp.optString("handoffPackage", ""));
                        String approvalId = firstNonEmpty(
                                src.optString("approvalId", ""),
                                resp.optString("approvalId", ""));
                        if ("input_required".equals(status)) {
                            if (failureKind.isEmpty()) {
                                failureKind = !approvalId.isEmpty() ? "permission_or_approval"
                                        : (!handoffPackage.isEmpty() ? "handoff_human" : "input_required");
                            }
                            if (reply.isEmpty() && humanReason.isEmpty()) {
                                reply = !error.isEmpty() ? error : "电脑端需要您进一步确认或接手，请选择下方通道处理。";
                            }
                        }
                        CommandCoordinator.onDesktopAsyncReply(
                                appCtx, cleanReqId, mobileSessionId, replyOk, reply, model, tier, sessionScope, error,
                                failureKind, stepReached, humanReason, handoffPackage, approvalId);
                        break;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                ACTIVE_REPLY_WATCHERS.remove(cleanReqId);
            }
        }, "sm_exo_reply_watcher_" + cleanReqId.substring(0, Math.min(8, cleanReqId.length())));
        t.setDaemon(true);
        t.start();
    }

    private static JSONObject executeDialogueWithFallback(
            Context ctx,
            String method,
            String relPath,
            JSONObject postBody,
            JSONObject relayPayload
    ) {
        String base = trimSlash(ConfigManager.getHubUrl(ctx));
        if (base.isEmpty()) {
            String disc = discoverDesktopExoUrl(ctx);
            if (disc.startsWith("✅")) {
                base = trimSlash(ConfigManager.getHubUrl(ctx));
            }
        }
        if (base.isEmpty()) {
            if (MobileCompanionServer.isRunning() && relayPayload != null) {
                JSONObject revResp = MobileCompanionServer.enqueueReverseCommandAndAwait(relayPayload, 10000L);
                JSONObject normalized = normalizeReverseDialogueResponse(revResp);
                if (normalized != null) {
                    return normalized;
                }
            }
            return buildDialogueErrorJson("not_paired_with_desktop");
        }
        String token = ConfigManager.getHubToken(ctx);
        try {
            return requestDialogueOnce(base + relPath, method, token, postBody);
        } catch (Throwable firstErr) {
            String disc = discoverDesktopExoUrl(ctx);
            if (disc.startsWith("✅")) {
                String newBase = trimSlash(ConfigManager.getHubUrl(ctx));
                try {
                    return requestDialogueOnce(newBase + relPath, method, token, postBody);
                } catch (Throwable ignored) {}
            }
            if (MobileCompanionServer.isRunning() && relayPayload != null) {
                JSONObject revResp = MobileCompanionServer.enqueueReverseCommandAndAwait(relayPayload, 10000L);
                JSONObject normalized = normalizeReverseDialogueResponse(revResp);
                if (normalized != null) {
                    return normalized;
                }
            }
            String errMsg = firstErr.getMessage() != null ? firstErr.getMessage() : firstErr.getClass().getSimpleName();
            return buildDialogueErrorJson(errMsg);
        }
    }

    private static JSONObject requestDialogueOnce(
            String urlStr,
            String method,
            String token,
            JSONObject postBody
    ) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = openLanAwareConnection(new URL(urlStr));
            conn.setRequestMethod(method);
            conn.setConnectTimeout(2200);
            conn.setReadTimeout("GET".equals(method) ? 6000 : 8000);
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (!"GET".equals(method) && postBody != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("x-workbench-remote", "1");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(postBody.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            return parseDialogueResponse(conn);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static JSONObject normalizeReverseDialogueResponse(JSONObject revResp) {
        if (revResp == null) return null;
        boolean ok = !revResp.has("ok") || revResp.optBoolean("ok", true);
        int status = revResp.optInt("status", ok ? 200 : 500);
        if (status >= 400) ok = false;

        JSONObject out = new JSONObject();
        JSONObject dataObj = revResp.optJSONObject("data");
        if (dataObj != null) {
            java.util.Iterator<String> it = dataObj.keys();
            while (it.hasNext()) {
                String k = it.next();
                try {
                    out.put(k, dataObj.get(k));
                } catch (Throwable ignored) {}
            }
        }
        try {
            out.put("ok", ok);
            out.put("httpCode", status);
            out.put("viaReverseRelay", true);
            if (revResp.has("reply") && !out.has("reply")) {
                out.put("reply", revResp.optString("reply", ""));
            }
            for (String k : new String[]{
                    "artifactPath", "path", "previewUrl", "url", "id", "assetId",
                    "entryFile", "imageFile", "audioFile",
                    "item", "items", "requestId", "mobileSessionId", "sessionId",
                    "sessionScope", "model", "tier", "effectiveTier", "pending", "error",
                    "progressText", "stepText", "backgroundAppActive", "appName",
                    "failureKind", "stepReached", "humanReason", "handoffPackage", "approvalId"
            }) {
                if (revResp.has(k) && !out.has(k)) {
                    out.put(k, revResp.get(k));
                }
            }
            Object rawStatus = revResp.opt("status");
            if (rawStatus instanceof String && !out.has("status")) {
                out.put("status", rawStatus);
            }
            if (!ok && !out.has("error")) {
                String errTxt = revResp.optString("error", revResp.optString("reply", "HTTP " + status));
                out.put("error", errTxt);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static JSONObject buildDialogueErrorJson(String message) {
        JSONObject err = new JSONObject();
        try {
            err.put("ok", false)
                    .put("httpCode", -1)
                    .put("error", message != null ? message : "unknown");
        } catch (Throwable ignored) {}
        return err;
    }

    private static JSONObject parseDialogueResponse(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        boolean isSuccess = code >= 200 && code < 300;
        String body = readStream(isSuccess ? conn.getInputStream() : conn.getErrorStream());
        JSONObject out = null;
        if (!body.isEmpty()) {
            try {
                out = new JSONObject(body);
            } catch (Throwable ignored) {}
        }
        if (out == null) {
            out = new JSONObject();
            if (!body.isEmpty()) {
                out.put(isSuccess ? "body" : "error", body);
            }
        }
        if (!out.has("ok")) {
            out.put("ok", isSuccess);
        } else if (!isSuccess) {
            out.put("ok", false);
        }
        out.put("httpCode", code);
        if (!isSuccess && !out.has("error")) {
            out.put("error", body.isEmpty() ? ("HTTP " + code) : body);
        }
        return out;
    }

    static List<JSONObject> extractPendingQuestions(JSONObject state) {
        List<JSONObject> out = new ArrayList<>();
        if (state == null) return out;
        Set<String> seenIds = new LinkedHashSet<>();
        JSONObject q = state.optJSONObject("openQuestion");
        if (q != null) {
            String qid = q.optString("questionId", q.optString("id", "")).trim();
            if (!qid.isEmpty()) seenIds.add(qid);
            out.add(q);
        }
        JSONArray questions = state.optJSONArray("questions");
        if (questions != null) {
            for (int i = 0; i < questions.length(); i++) {
                JSONObject qi = questions.optJSONObject(i);
                if (qi == null) continue;
                String status = qi.optString("status", "").trim().toLowerCase(java.util.Locale.ROOT);
                if ("answered".equals(status) || "resolved".equals(status) || "closed".equals(status)) continue;
                String qid = qi.optString("questionId", qi.optString("id", "")).trim();
                if (!qid.isEmpty() && !seenIds.add(qid)) continue;
                out.add(qi);
            }
        }
        if (out.isEmpty()) {
            JSONArray events = state.optJSONArray("events");
            if (events != null) {
                for (int i = events.length() - 1; i >= 0; i--) {
                    JSONObject ev = events.optJSONObject(i);
                    if (ev != null && "question.opened".equals(ev.optString("type"))) {
                        out.add(ev.optJSONObject("payload") != null ? ev.optJSONObject("payload") : ev);
                        break;
                    }
                }
            }
        }
        return out;
    }

    private static JSONObject extractOpenQuestion(JSONObject state) {
        List<JSONObject> list = extractPendingQuestions(state);
        return list.isEmpty() ? null : list.get(0);
    }

    static PairingParseResult parsePairingPayload(String rawInput) {
        if (rawInput == null || rawInput.trim().isEmpty()) {
            return new PairingParseResult(false, "", "", "", "", "", "", null, "输入内容为空");
        }
        String trimmed = rawInput.trim();
        if (trimmed.matches("^\\d{6}$")) {
            return new PairingParseResult(true, "pairing_code", "", "", "", "", trimmed, null, "");
        }

        // 1. JSON payload from dsh-exoskeleton / companion pair
        if (trimmed.startsWith("{")) {
            try {
                JSONObject j = new JSONObject(trimmed);
                String rawUrl = firstNonEmpty(
                        j.optString("hubUrl", ""),
                        j.optString("apiBase", ""),
                        j.optString("url", ""),
                        j.optString("companionUrl", ""));
                String hubToken = firstNonEmpty(
                        j.optString("hubToken", ""),
                        j.optString("token", ""),
                        j.optString("bearerToken", ""));
                String workspace = firstNonEmpty(
                        j.optString("workspaceDir", ""),
                        j.optString("workspace", ""));
                String desktopName = j.optString("desktopName", "").trim();
                String pairingCode = firstNonEmpty(
                        j.optString("pairingCode", ""),
                        j.optString("code", ""));
                Set<String> cands = new LinkedHashSet<>();
                String normPrimary = normalizeExoBaseUrl(rawUrl);
                if (!normPrimary.isEmpty()) cands.add(normPrimary);
                for (String arrKey : new String[]{"hubUrls", "candidateUrls", "urls"}) {
                    JSONArray arr = j.optJSONArray(arrKey);
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            String norm = normalizeExoBaseUrl(arr.optString(i, ""));
                            if (!norm.isEmpty()) cands.add(norm);
                        }
                    }
                }
                if (normPrimary.isEmpty() && !cands.isEmpty()) {
                    normPrimary = cands.iterator().next();
                }
                if (normPrimary.isEmpty() && hubToken.isEmpty() && cands.isEmpty() && pairingCode.isEmpty()) {
                    return new PairingParseResult(false, "json", "", "", "", "", "", null, "JSON 中未包含连接地址或密钥");
                }
                return new PairingParseResult(true, "json", normPrimary, hubToken, workspace, desktopName,
                        pairingCode, new ArrayList<>(cands), "");
            } catch (Throwable ignored) {}
        }

        // 2. Single URL or custom scheme URI (http(s)://.../remote/ui, .../skill.md?token=..., shellmind://, dsh-exoskeleton://)
        if (!trimmed.contains("\n") && (trimmed.startsWith("http://") || trimmed.startsWith("https://")
                || trimmed.startsWith("dsh-exoskeleton://") || trimmed.startsWith("shellmind://"))) {
            PairingParseResult uriRes = parseSinglePairingUri(trimmed);
            if (uriRes != null && uriRes.ok) {
                return uriRes;
            }
        }

        // 3. Multi-line AI Bootstrap Card markdown (37-companion-pair.js buildRemoteAiBootstrapCard)
        Set<String> cardUrls = new LinkedHashSet<>();
        String extractedToken = "";
        String extractedWs = "";
        String extractedCode = "";

        Matcher bearerMatcher = Pattern.compile("(?i)Authorization\\s*:\\s*Bearer\\s+([^\\s`\"'<>]+)").matcher(trimmed);
        if (bearerMatcher.find()) {
            String tok = bearerMatcher.group(1).trim();
            if (!tok.isEmpty() && !tok.startsWith("<")) {
                extractedToken = tok;
            }
        }
        Matcher urlMatcher = Pattern.compile("https?://[^\\s\\)\\]\"'<>]+").matcher(trimmed);
        while (urlMatcher.find()) {
            String foundUrl = urlMatcher.group();
            PairingParseResult sub = parseSinglePairingUri(foundUrl);
            if (sub != null && sub.ok) {
                if (!sub.hubUrl.isEmpty()) cardUrls.add(sub.hubUrl);
                cardUrls.addAll(sub.candidateUrls);
                if (extractedToken.isEmpty() && !sub.hubToken.isEmpty()) extractedToken = sub.hubToken;
                if (extractedWs.isEmpty() && !sub.workspaceDir.isEmpty()) extractedWs = sub.workspaceDir;
                if (extractedCode.isEmpty() && !sub.pairingCode.isEmpty()) extractedCode = sub.pairingCode;
            }
        }
        if (!cardUrls.isEmpty() || !extractedToken.isEmpty()) {
            String primary = cardUrls.isEmpty() ? "" : cardUrls.iterator().next();
            return new PairingParseResult(true, "bootstrap_card", primary, extractedToken, extractedWs,
                    "", extractedCode, new ArrayList<>(cardUrls), "");
        }

        return new PairingParseResult(false, "", "", "", "", "", "", null,
                "未识别到有效配对信息（支持配对 JSON、QR 扫码链接或 AI 引导卡）");
    }

    private static PairingParseResult parseSinglePairingUri(String rawUri) {
        try {
            String trimmed = rawUri.trim();
            String query = "";
            String fragment = "";
            int hashIdx = trimmed.indexOf('#');
            String noFrag = hashIdx >= 0 ? trimmed.substring(0, hashIdx) : trimmed;
            if (hashIdx >= 0 && hashIdx + 1 < trimmed.length()) {
                fragment = trimmed.substring(hashIdx + 1);
            }
            int qIdx = noFrag.indexOf('?');
            String basePart = qIdx >= 0 ? noFrag.substring(0, qIdx) : noFrag;
            if (qIdx >= 0 && qIdx + 1 < noFrag.length()) {
                query = noFrag.substring(qIdx + 1);
            }

            java.util.Map<String, String> params = new java.util.LinkedHashMap<>();
            parseQueryIntoMap(query, params);
            parseQueryIntoMap(fragment, params);

            String token = firstNonEmpty(params.get("hubToken"), params.get("token"), params.get("auth"));
            String ws = firstNonEmpty(params.get("workspaceDir"), params.get("workspace"));
            String desktopName = firstNonEmpty(params.get("desktopName"), params.get("name"));
            String pairCode = firstNonEmpty(params.get("pairingCode"), params.get("code"));
            String explicitHub = firstNonEmpty(params.get("hubUrl"), params.get("apiBase"), params.get("url"));

            Set<String> cands = new LinkedHashSet<>();
            String normHub = normalizeExoBaseUrl(explicitHub);
            if (!normHub.isEmpty()) cands.add(normHub);
            if (basePart.startsWith("http://") || basePart.startsWith("https://")) {
                String normSelf = normalizeExoBaseUrl(basePart);
                if (!normSelf.isEmpty()) {
                    if (normHub.isEmpty()) normHub = normSelf;
                    cands.add(normSelf);
                }
            }
            if (normHub.isEmpty() && token.isEmpty() && pairCode.isEmpty()) {
                return null;
            }
            return new PairingParseResult(true, "uri", normHub, token, ws, desktopName, pairCode,
                    new ArrayList<>(cands), "");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void parseQueryIntoMap(String rawQuery, java.util.Map<String, String> out) {
        if (rawQuery == null || rawQuery.trim().isEmpty()) return;
        for (String pair : rawQuery.split("&")) {
            if (pair == null || pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            try {
                if (eq > 0) {
                    String k = java.net.URLDecoder.decode(pair.substring(0, eq), "UTF-8").trim();
                    String v = java.net.URLDecoder.decode(pair.substring(eq + 1), "UTF-8").trim();
                    if (!k.isEmpty() && !v.isEmpty()) out.put(k, v);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static String firstNonEmpty(String... vals) {
        if (vals == null) return "";
        for (String v : vals) {
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    static void applyPairingPayload(Context ctx, PairingParseResult parsed) {
        if (ctx == null || parsed == null || !parsed.ok) return;
        String urlToSave = !parsed.hubUrl.isEmpty() ? parsed.hubUrl : null;
        String tokenToSave = !parsed.hubToken.isEmpty() ? parsed.hubToken : null;
        String wsToSave = !parsed.workspaceDir.isEmpty() ? parsed.workspaceDir : null;
        ConfigManager.saveExoPairing(ctx, urlToSave, tokenToSave, wsToSave);
        if (!parsed.desktopName.isEmpty()) {
            ConfigManager.prefs(ctx).edit().putString("hub_desktop_name", parsed.desktopName).apply();
        }
        if (!parsed.candidateUrls.isEmpty()) {
            mergeAndSaveCandidateUrls(ctx, parsed.candidateUrls);
        }
    }

    static String normalizeExoBaseUrl(String url) {
        if (url == null) return "";
        String trimmed = url.trim();
        if (trimmed.isEmpty()) return "";
        int hashIdx = trimmed.indexOf('#');
        if (hashIdx >= 0) trimmed = trimmed.substring(0, hashIdx);
        int qIdx = trimmed.indexOf('?');
        if (qIdx >= 0) trimmed = trimmed.substring(0, qIdx);
        if (!trimmed.contains("://")) {
            trimmed = "http://" + trimmed;
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        String[] stripSuffixes = {
                "/remote/skill.md", "/remote/mcp", "/remote/ui",
                "/companion/skill.md", "/skill.md", "/mcp", "/ui", "/remote"
        };
        boolean stripped = true;
        while (stripped) {
            stripped = false;
            for (String sfx : stripSuffixes) {
                if (trimmed.endsWith(sfx)) {
                    trimmed = trimmed.substring(0, trimmed.length() - sfx.length());
                    while (trimmed.endsWith("/")) {
                        trimmed = trimmed.substring(0, trimmed.length() - 1);
                    }
                    stripped = true;
                    break;
                }
            }
        }
        try {
            URL u = new URL(trimmed);
            String proto = u.getProtocol().toLowerCase(java.util.Locale.ROOT);
            if (!"http".equals(proto) && !"https".equals(proto)) {
                return "";
            }
            String host = u.getHost();
            if (host == null || host.isEmpty()) {
                return "";
            }
            int port = u.getPort();
            String path = u.getPath();
            if (path == null || path.isEmpty() || "/".equals(path)) {
                path = "/api/workbench-v2";
            }
            StringBuilder sb = new StringBuilder();
            sb.append(proto).append("://").append(host);
            if (port > 0) {
                sb.append(':').append(port);
            }
            sb.append(path);
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String trimSlash(String url) {
        return normalizeExoBaseUrl(url);
    }

    private static String readFileTextQuietly(String path) {
        try (FileInputStream fis = new FileInputStream(path);
             BufferedReader br = new BufferedReader(new InputStreamReader(fis, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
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
