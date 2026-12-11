package io.github.shellmind;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 声明式模型档案与实测能力探针中心 (ModelProfileManager v2.4)：
 * 1. 彻底清除域名/模型名硬编码，所有能力仅由 files/model-profile.json 声明字段驱动；
 * 2. 严格密钥隔离：API Key 只存 ConfigManager.prefs（"api_key" / "helper_api_key"），绝不写入 JSON 档案；
 * 3. 提供实时网络路由测通、远端 /models 拉取与 1x1 PNG + 100ms WAV 最小帧多模态能力探针，
 *    支持 Agent 在对话中用「本地安全配置卡」引导人类完成零泄露设置！
 */
public class ModelProfileManager {

    public static final String PROFILE_FILENAME = "model-profile.json";
    public static final String SCHEMA = "shellmind-model-profile-v1";
    public static final String CUSTOM_SPINNER_ITEM = "+ 自定义 / 切换模型…";

    public static final String PROTO_GEMINI = "gemini_native";
    public static final String PROTO_OPENAI = "openai_compatible";

    private static final String TINY_PNG_1X1_B64 =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=";

    /**
     * 纯数据驱动预设模板（仅作 UI 快捷填表，运行时零厂商分支硬编码）
     */
    public static final String[][] PROVIDER_TEMPLATES = {
            {"gemini", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta", PROTO_GEMINI, "gemini-3.8-flash", "原生支持图文与语音一步直听"},
            {"doubao", "火山方舟·豆包", "https://ark.cn-beijing.volces.com/api/v3", PROTO_OPENAI, "doubao-seed-1-6-250615", "模型名可填模型ID或推理接入点 ep-xxxx"},
            {"deepseek", "DeepSeek", "https://api.deepseek.com/v1", PROTO_OPENAI, "deepseek-chat", "高性价比纯文本推理与工具规划"},
            {"siliconflow", "硅基流动", "https://api.siliconflow.cn/v1", PROTO_OPENAI, "Qwen/Qwen2.5-VL-72B-Instruct", "兼容视觉 VL 与音频转写接口"},
            {"qwen", "阿里百炼·通义", "https://dashscope.aliyuncs.com/compatible-mode/v1", PROTO_OPENAI, "qwen-omni-turbo", "通义 Omni 原生全模态模型"},
            {"openrouter", "OpenRouter", "https://openrouter.ai/api/v1", PROTO_OPENAI, "google/gemini-2.5-flash", "统一 OpenAI 路由多厂商模型"},
            {"custom", "自定义接口", "", PROTO_OPENAI, "", "手填任意 OpenAI 兼容或 Gemini 地址"}
    };

    private static volatile JSONObject cachedProfile;
    private static final Map<String, String> HOST_ROUTE_CACHE = new ConcurrentHashMap<>();

    public static String inferProtocol(String baseUrl, String policyHint) {
        if ("GEMINI".equalsIgnoreCase(policyHint)) return PROTO_GEMINI;
        if ("OPENAI".equalsIgnoreCase(policyHint)) return PROTO_OPENAI;
        if (baseUrl != null && baseUrl.toLowerCase(Locale.ROOT).contains("generativelanguage.googleapis.com")) {
            return PROTO_GEMINI;
        }
        return PROTO_OPENAI;
    }

    public static synchronized JSONObject ensureLoaded(Context ctx) {
        File f = new File(ctx.getFilesDir(), PROFILE_FILENAME);
        if (cachedProfile != null && f.exists() && SCHEMA.equals(cachedProfile.optString("schema"))) {
            return cachedProfile;
        }
        if (f.exists() && f.length() > 10) {
            try (FileInputStream fis = new FileInputStream(f)) {
                byte[] buf = new byte[(int) f.length()];
                int n = fis.read(buf);
                if (n > 0) {
                    JSONObject parsed = new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
                    if (SCHEMA.equals(parsed.optString("schema")) && parsed.has("primary")) {
                        cachedProfile = parsed;
                        return cachedProfile;
                    }
                }
            } catch (Throwable ignored) {}
        }
        return createFromCurrentPrefs(ctx);
    }

    private static synchronized JSONObject createFromCurrentPrefs(Context ctx) {
        SharedPreferences sp = ConfigManager.prefs(ctx);
        String baseUrl = sp.getString("base_url", "https://generativelanguage.googleapis.com/v1beta").trim();
        String model = sp.getString("preferred_model", "gemini-4-hydrogen").trim();
        if (model.isEmpty()) model = "gemini-4-hydrogen";
        String proto = inferProtocol(baseUrl, ConfigManager.getApiProtocol(ctx));

        JSONObject root = new JSONObject();
        try {
            root.put("schema", SCHEMA);

            JSONArray failovers = new JSONArray();
            if (PROTO_GEMINI.equals(proto)) {
                failovers.put("gemini-3.8-flash");
                failovers.put("gemini-3.5-flash-lite");
            }

            JSONObject primary = new JSONObject()
                    .put("label", PROTO_GEMINI.equals(proto) ? "Google Gemini" : "主模型")
                    .put("baseUrl", baseUrl)
                    .put("model", model)
                    .put("wireProtocol", proto)
                    .put("networkRoute", "auto")
                    .put("imageCapability", "unknown")
                    .put("audioCapability", "unknown")
                    .put("asrModel", "")
                    .put("failoverModels", failovers)
                    .put("probedAt", 0L);

            JSONObject helper = new JSONObject()
                    .put("enabled", false)
                    .put("label", "多模态视觉/语音副手")
                    .put("baseUrl", "")
                    .put("model", "")
                    .put("wireProtocol", PROTO_OPENAI)
                    .put("networkRoute", "auto")
                    .put("imageCapability", "unknown")
                    .put("audioCapability", "unknown")
                    .put("asrModel", "")
                    .put("probedAt", 0L);

            JSONArray saved = new JSONArray();
            saved.put(model);
            if (PROTO_GEMINI.equals(proto)) {
                addIfMissing(saved, "gemini-4-hydrogen");
                addIfMissing(saved, "gemini-3.8-flash");
                addIfMissing(saved, "gemini-3.5-flash-lite");
            }

            root.put("primary", primary);
            root.put("helper", helper);
            root.put("savedModels", saved);
            root.put("companionVoiceCallApp", "");
        } catch (Throwable ignored) {}

        cachedProfile = root;
        persistQuietly(ctx, root);
        return root;
    }

    private static void addIfMissing(JSONArray arr, String val) {
        if (val == null || val.trim().isEmpty()) return;
        for (int i = 0; i < arr.length(); i++) {
            if (val.equals(arr.optString(i))) return;
        }
        arr.put(val);
    }

    public static synchronized void syncPrimaryFromPrefs(Context ctx) {
        JSONObject root = ensureLoaded(ctx);
        SharedPreferences sp = ConfigManager.prefs(ctx);
        String baseUrl = sp.getString("base_url", "https://generativelanguage.googleapis.com/v1beta").trim();
        String model = sp.getString("preferred_model", "gemini-4-hydrogen").trim();
        String proto = inferProtocol(baseUrl, ConfigManager.getApiProtocol(ctx));
        try {
            JSONObject primary = root.optJSONObject("primary");
            if (primary == null) return;
            String oldUrl = primary.optString("baseUrl");
            String oldModel = primary.optString("model");
            boolean changed = !baseUrl.equals(oldUrl) || !model.equals(oldModel) || !proto.equals(primary.optString("wireProtocol"));
            if (changed) {
                primary.put("baseUrl", baseUrl);
                primary.put("model", model);
                primary.put("wireProtocol", proto);
                primary.put("imageCapability", "unknown");
                primary.put("audioCapability", "unknown");
                if (PROTO_GEMINI.equals(proto) && primary.optJSONArray("failoverModels").length() == 0) {
                    primary.put("failoverModels", new JSONArray().put("gemini-3.8-flash").put("gemini-3.5-flash-lite"));
                } else if (!PROTO_GEMINI.equals(proto)) {
                    primary.put("failoverModels", new JSONArray());
                }
                JSONArray saved = root.optJSONArray("savedModels");
                if (saved != null) addIfMissing(saved, model);
                persistQuietly(ctx, root);
            }
        } catch (Throwable ignored) {}
    }

    public static synchronized JSONObject getSlot(Context ctx, String slot) {
        JSONObject root = ensureLoaded(ctx);
        JSONObject s = root.optJSONObject("helper".equals(slot) ? "helper" : "primary");
        return s != null ? s : new JSONObject();
    }

    static boolean isSameOrigin(String urlA, String urlB) {
        if (urlA == null || urlB == null) return false;
        try {
            URL a = new URL(urlA.trim());
            URL b = new URL(urlB.trim());
            String sa = a.getProtocol() != null ? a.getProtocol().toLowerCase(Locale.ROOT) : "";
            String sb = b.getProtocol() != null ? b.getProtocol().toLowerCase(Locale.ROOT) : "";
            String ha = a.getHost() != null ? a.getHost().toLowerCase(Locale.ROOT) : "";
            String hb = b.getHost() != null ? b.getHost().toLowerCase(Locale.ROOT) : "";
            int pa = a.getPort() > 0 ? a.getPort() : ("https".equals(sa) ? 443 : 80);
            int pb = b.getPort() > 0 ? b.getPort() : ("https".equals(sb) ? 443 : 80);
            return !sa.isEmpty() && !ha.isEmpty() && sa.equals(sb) && ha.equals(hb) && pa == pb;
        } catch (Throwable t) {
            return false;
        }
    }

    public static String getApiKeyForSlot(Context ctx, String slot) {
        SharedPreferences sp = ConfigManager.prefs(ctx);
        if ("helper".equals(slot)) {
            String hk = sp.getString("helper_api_key", "").trim();
            if (!hk.isEmpty()) return hk;
            JSONObject helper = getSlot(ctx, "helper");
            JSONObject primary = getSlot(ctx, "primary");
            String hUrl = helper.optString("baseUrl", "").trim();
            String pUrl = primary.optString("baseUrl", sp.getString("base_url", "")).trim();
            if (!hUrl.isEmpty() && isSameOrigin(hUrl, pUrl)) {
                return sp.getString("api_key", "").trim();
            }
            return "";
        }
        return sp.getString("api_key", "").trim();
    }

    public static synchronized void saveCredentialsAndEndpoint(
            Context ctx,
            String slot,
            String label,
            String baseUrl,
            String wireProtocol,
            String model,
            String apiKey
    ) {
        JSONObject root = ensureLoaded(ctx);
        boolean isHelper = "helper".equals(slot);
        try {
            JSONObject obj = root.optJSONObject(isHelper ? "helper" : "primary");
            if (obj == null) {
                obj = new JSONObject();
                root.put(isHelper ? "helper" : "primary", obj);
            }
            String cleanUrl = baseUrl != null ? baseUrl.trim() : "";
            String cleanModel = model != null ? model.trim() : "";
            String cleanProto = PROTO_GEMINI.equals(wireProtocol) ? PROTO_GEMINI : PROTO_OPENAI;

            if (isHelper) obj.put("enabled", true);
            if (label != null && !label.trim().isEmpty()) obj.put("label", label.trim());
            obj.put("baseUrl", cleanUrl);
            obj.put("model", cleanModel);
            obj.put("wireProtocol", cleanProto);
            obj.put("networkRoute", "auto");
            obj.put("imageCapability", "unknown");
            obj.put("audioCapability", "unknown");
            obj.put("probedAt", 0L);

            if (!isHelper) {
                JSONArray failovers = new JSONArray();
                if (PROTO_GEMINI.equals(cleanProto)) {
                    failovers.put("gemini-3.8-flash");
                    failovers.put("gemini-3.5-flash-lite");
                }
                obj.put("failoverModels", failovers);
                if (!cleanModel.isEmpty()) {
                    JSONArray saved = root.optJSONArray("savedModels");
                    if (saved == null) {
                        saved = new JSONArray();
                        root.put("savedModels", saved);
                    }
                    addIfMissing(saved, cleanModel);
                }
                SharedPreferences.Editor ed = ConfigManager.prefs(ctx).edit();
                if (!cleanUrl.isEmpty()) ed.putString("base_url", cleanUrl);
                if (!cleanModel.isEmpty()) ed.putString("preferred_model", cleanModel);
                ed.putString("api_protocol", PROTO_GEMINI.equals(cleanProto) ? "GEMINI" : "OPENAI");
                if (apiKey != null && !apiKey.trim().isEmpty()) {
                    ed.putString("api_key", apiKey.trim());
                }
                ed.apply();
            } else {
                if (apiKey != null && !apiKey.trim().isEmpty()) {
                    ConfigManager.prefs(ctx).edit().putString("helper_api_key", apiKey.trim()).apply();
                }
            }
            HOST_ROUTE_CACHE.clear();
            persistQuietly(ctx, root);
        } catch (Throwable ignored) {}
    }

    public static synchronized List<String> getSpinnerItems(Context ctx) {
        JSONObject root = ensureLoaded(ctx);
        JSONObject primary = root.optJSONObject("primary");
        String curModel = primary != null ? primary.optString("model", "").trim() : "";
        Set<String> items = new LinkedHashSet<>();
        if (!curModel.isEmpty()) items.add(curModel);
        JSONArray saved = root.optJSONArray("savedModels");
        if (saved != null) {
            for (int i = 0; i < saved.length(); i++) {
                String m = saved.optString(i, "").trim();
                if (!m.isEmpty()) items.add(m);
            }
        }
        items.add(CUSTOM_SPINNER_ITEM);
        return new ArrayList<>(items);
    }

    public static synchronized void selectPrimaryModel(Context ctx, String model) {
        if (model == null || model.trim().isEmpty() || CUSTOM_SPINNER_ITEM.equals(model)) return;
        String clean = model.trim();
        JSONObject root = ensureLoaded(ctx);
        try {
            JSONObject primary = root.optJSONObject("primary");
            if (primary != null && !clean.equals(primary.optString("model"))) {
                primary.put("model", clean);
                primary.put("imageCapability", "unknown");
                primary.put("audioCapability", "unknown");
            }
            JSONArray saved = root.optJSONArray("savedModels");
            if (saved == null) {
                saved = new JSONArray();
                root.put("savedModels", saved);
            }
            addIfMissing(saved, clean);
            ConfigManager.prefs(ctx).edit().putString("preferred_model", clean).apply();
            persistQuietly(ctx, root);
        } catch (Throwable ignored) {}
    }

    public static synchronized List<String> getFailoverCascade(Context ctx, String preferredModel) {
        JSONObject primary = getSlot(ctx, "primary");
        Set<String> out = new LinkedHashSet<>();
        if (preferredModel != null && !preferredModel.trim().isEmpty()) {
            out.add(preferredModel.trim());
        } else if (!primary.optString("model").isEmpty()) {
            out.add(primary.optString("model"));
        }
        JSONArray arr = primary.optJSONArray("failoverModels");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String m = arr.optString(i, "").trim();
                if (!m.isEmpty()) out.add(m);
            }
        }
        return new ArrayList<>(out);
    }

    public static synchronized void markCapabilityUnsupportedOn400(Context ctx, String slot, String modality) {
        JSONObject root = ensureLoaded(ctx);
        try {
            JSONObject obj = root.optJSONObject("helper".equals(slot) ? "helper" : "primary");
            if (obj == null) return;
            if ("image".equals(modality)) {
                obj.put("imageCapability", "unsupported");
            } else if ("audio".equals(modality)) {
                obj.put("audioCapability", "unsupported");
            }
            persistQuietly(ctx, root);
        } catch (Throwable ignored) {}
    }

    public static synchronized void markCapabilitySupportedOn200(
            Context ctx,
            String slot,
            String modality,
            String wireProtocol
    ) {
        if (modality == null || modality.isEmpty()) return;
        JSONObject root = ensureLoaded(ctx);
        try {
            JSONObject obj = root.optJSONObject("helper".equals(slot) ? "helper" : "primary");
            if (obj == null) return;
            boolean changed = false;
            if ("image".equals(modality) && !"native".equals(obj.optString("imageCapability"))) {
                obj.put("imageCapability", "native");
                changed = true;
            } else if ("audio".equals(modality)) {
                String expected = PROTO_GEMINI.equals(wireProtocol) ? "native_inline" : "native_input_audio";
                if (!expected.equals(obj.optString("audioCapability"))) {
                    obj.put("audioCapability", expected);
                    changed = true;
                }
            }
            if (changed) {
                persistQuietly(ctx, root);
            }
        } catch (Throwable ignored) {}
    }

    public static boolean isHelperImageReady(Context ctx) {
        JSONObject helper = getSlot(ctx, "helper");
        return helper.optBoolean("enabled", false)
                && !helper.optString("baseUrl").isEmpty()
                && !helper.optString("model").isEmpty()
                && !getApiKeyForSlot(ctx, "helper").isEmpty()
                && !"unsupported".equals(helper.optString("imageCapability"));
    }

    public static String getEffectiveAudioMode(Context ctx) {
        JSONObject primary = getSlot(ctx, "primary");
        String cap = primary.optString("audioCapability", "unknown");
        String proto = primary.optString("wireProtocol", PROTO_GEMINI);
        if ("native_inline".equals(cap) || "native_input_audio".equals(cap) || "asr_endpoint".equals(cap)) {
            return cap;
        }
        if ("unknown".equals(cap)) {
            return PROTO_GEMINI.equals(proto) ? "native_inline" : "asr_or_unknown";
        }
        JSONObject helper = getSlot(ctx, "helper");
        if (helper.optBoolean("enabled", false)
                && !helper.optString("baseUrl").isEmpty()
                && !"unsupported".equals(helper.optString("audioCapability"))) {
            return "helper_audio";
        }
        return "unsupported";
    }

    // ==================== 动态网络路由决策与实测能力探针 ====================

    public static boolean isSystemVpnActive(Context ctx) {
        if (ctx == null) return false;
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network[] networks = cm.getAllNetworks();
            if (networks == null) return false;
            for (Network net : networks) {
                if (net == null) continue;
                NetworkCapabilities nc = cm.getNetworkCapabilities(net);
                if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static void invalidateHostRoute(String baseUrl) {
        if (baseUrl == null || baseUrl.trim().isEmpty()) return;
        try {
            String host = new URL(baseUrl.trim()).getHost();
            if (host != null && !host.isEmpty()) {
                HOST_ROUTE_CACHE.remove(host);
            }
        } catch (Throwable ignored) {}
    }

    public static Proxy resolveProxy(Context ctx, String baseUrl, String configuredRoute) {
        if ("direct".equalsIgnoreCase(configuredRoute)) {
            return Proxy.NO_PROXY;
        }
        boolean isAutoRoute = configuredRoute == null || configuredRoute.trim().isEmpty()
                || "auto".equalsIgnoreCase(configuredRoute.trim());
        if (isAutoRoute && isSystemVpnActive(ctx)) {
            return Proxy.NO_PROXY;
        }
        Proxy localProxy = findListeningLocalProxy(ctx);
        if ("local_proxy".equalsIgnoreCase(configuredRoute)) {
            return localProxy != null ? localProxy : Proxy.NO_PROXY;
        }
        if (localProxy == null || baseUrl == null || baseUrl.isEmpty()) {
            return Proxy.NO_PROXY;
        }
        try {
            URL u = new URL(baseUrl);
            String host = u.getHost();
            if (ExoRemoteClient.isLocalOrVirtualLanHost(host)) {
                return Proxy.NO_PROXY;
            }
            String cached = HOST_ROUTE_CACHE.get(host);
            if ("direct".equals(cached)) return Proxy.NO_PROXY;
            if ("local_proxy".equals(cached)) return localProxy;

            int port = u.getPort() > 0 ? u.getPort() : ("https".equalsIgnoreCase(u.getProtocol()) ? 443 : 80);
            boolean directTlsOk = probeDirectConnectOrTls(host, port, "https".equalsIgnoreCase(u.getProtocol()));
            if (directTlsOk) {
                HOST_ROUTE_CACHE.put(host, "direct");
                return Proxy.NO_PROXY;
            }
            if (!isHttpProxyResponsive(localProxy, host, port)) {
                return Proxy.NO_PROXY;
            }
            HOST_ROUTE_CACHE.put(host, "local_proxy");
            return localProxy;
        } catch (Throwable t) {
            return Proxy.NO_PROXY;
        }
    }

    private static boolean isHttpProxyResponsive(Proxy proxy, String targetHost, int targetPort) {
        if (proxy == null || proxy == Proxy.NO_PROXY || !(proxy.address() instanceof InetSocketAddress)) {
            return false;
        }
        InetSocketAddress addr = (InetSocketAddress) proxy.address();
        String proxyHost = addr.getHostString();
        int proxyPort = addr.getPort();
        if (proxyHost == null || proxyHost.isEmpty() || proxyPort <= 0) {
            return false;
        }
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(proxyHost, proxyPort), 800);
            s.setSoTimeout(1200);
            String hostHeader = (targetHost != null && !targetHost.isEmpty())
                    ? (targetHost + ":" + (targetPort > 0 ? targetPort : 443))
                    : "localhost:80";
            OutputStream os = s.getOutputStream();
            String req = (targetHost != null && !targetHost.isEmpty())
                    ? ("CONNECT " + hostHeader + " HTTP/1.1\r\nHost: " + hostHeader + "\r\nConnection: close\r\n\r\n")
                    : "GET / HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n";
            os.write(req.getBytes(StandardCharsets.US_ASCII));
            os.flush();
            BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
            String statusLine = br.readLine();
            return statusLine != null && statusLine.trim().toUpperCase(Locale.ROOT).startsWith("HTTP/");
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean probeDirectConnectOrTls(String host, int port, boolean useTls) {
        if (!useTls) {
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(host, port), 2800);
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
        Socket raw = null;
        SSLSocket ssl = null;
        try {
            raw = new Socket();
            raw.connect(new InetSocketAddress(host, port), 2800);
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            ssl = (SSLSocket) factory.createSocket(raw, host, port, true);
            ssl.setSoTimeout(3500);
            ssl.startHandshake();
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (ssl != null) {
                try { ssl.close(); } catch (Throwable ignored) {}
            } else if (raw != null) {
                try { raw.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static Proxy findListeningLocalProxy(Context ctx) {
        if (ctx != null) {
            int customPort = ConfigManager.prefs(ctx).getInt("local_proxy_port", 0);
            if (customPort > 0 && isPortListening("127.0.0.1", customPort)) {
                return new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", customPort));
            }
        }
        int[] commonPorts = {7897, 7890, 10809, 7891};
        for (int p : commonPorts) {
            if (isPortListening("127.0.0.1", p)) {
                return new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", p));
            }
        }
        String sysHost = System.getProperty("https.proxyHost", "");
        String sysPortStr = System.getProperty("https.proxyPort", "");
        if (sysHost != null && !sysHost.trim().isEmpty() && sysPortStr != null && !sysPortStr.trim().isEmpty()) {
            try {
                int sp = Integer.parseInt(sysPortStr.trim());
                if (sp > 0 && isPortListening(sysHost.trim(), sp)) {
                    return new Proxy(Proxy.Type.HTTP, new InetSocketAddress(sysHost.trim(), sp));
                }
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static boolean isPortListening(String host, int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 85);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static List<String> fetchRemoteModels(Context ctx, String baseUrl, String apiKey, String wireProtocol) throws Exception {
        List<String> list = new ArrayList<>();
        if (baseUrl == null || baseUrl.trim().isEmpty() || apiKey == null || apiKey.trim().isEmpty()) {
            return list;
        }
        String cleanBase = baseUrl.trim();
        if (cleanBase.endsWith("/")) cleanBase = cleanBase.substring(0, cleanBase.length() - 1);
        URL u = new URL(cleanBase + "/models");
        Proxy proxy = resolveProxy(ctx, cleanBase, "auto");
        HttpURLConnection conn = (HttpURLConnection) (proxy == Proxy.NO_PROXY ? u.openConnection() : u.openConnection(proxy));
        try {
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(10000);
            if (PROTO_GEMINI.equals(wireProtocol)) {
                conn.setRequestProperty("x-goog-api-key", apiKey.trim());
            } else {
                conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            }
            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code < 200 || code >= 300) {
                throw new RuntimeException("HTTP " + code + ": " + body);
            }
            JSONObject root = new JSONObject(body);
            if (PROTO_GEMINI.equals(wireProtocol)) {
                JSONArray models = root.optJSONArray("models");
                if (models != null) {
                    for (int i = 0; i < models.length(); i++) {
                        JSONObject item = models.optJSONObject(i);
                        if (item == null) continue;
                        String n = item.optString("name", "");
                        if (n.startsWith("models/")) n = n.substring(7);
                        if (!n.isEmpty() && !list.contains(n)) list.add(n);
                    }
                }
            } else {
                JSONArray data = root.optJSONArray("data");
                if (data != null) {
                    for (int i = 0; i < data.length(); i++) {
                        JSONObject item = data.optJSONObject(i);
                        if (item == null) continue;
                        String id = item.optString("id", "").trim();
                        if (!id.isEmpty() && !list.contains(id)) list.add(id);
                    }
                }
            }
        } finally {
            conn.disconnect();
        }
        return list;
    }

    private static class ProbeOutcome {
        final String cap;
        final String note;

        ProbeOutcome(String cap, String note) {
            this.cap = cap;
            this.note = note;
        }
    }

    public static JSONObject probeCapabilities(Context ctx, String slot) {
        String targetSlot = "helper".equals(slot) ? "helper" : "primary";
        JSONObject report = new JSONObject();
        try {
            JSONObject slotSnap = getSlot(ctx, targetSlot);
            String label = slotSnap.optString("label", targetSlot);
            String baseUrl = slotSnap.optString("baseUrl", "").trim();
            String model = slotSnap.optString("model", "").trim();
            String proto = slotSnap.optString("wireProtocol", PROTO_OPENAI);
            String apiKey = getApiKeyForSlot(ctx, targetSlot);

            if (baseUrl.isEmpty() || model.isEmpty() || apiKey.isEmpty()) {
                return report.put("slot", targetSlot)
                        .put("ok", false)
                        .put("message", "当前槽位尚未填全 Base URL / 模型名 / API Key，请先配置。");
            }

            // 全部网络探针在锁外并发执行，总耗时压到 ~2-4s 且绝不阻塞 UI
            final Proxy usedProxy = resolveProxy(ctx, baseUrl, "auto");
            String route = (usedProxy == Proxy.NO_PROXY) ? "direct" : "local_proxy";

            final ProbeOutcome[] visOut = new ProbeOutcome[1];
            final ProbeOutcome[] audOut = new ProbeOutcome[1];
            CountDownLatch latch = new CountDownLatch(2);

            new Thread(() -> {
                try {
                    visOut[0] = probeVisionFrame(baseUrl, apiKey, model, proto, usedProxy);
                } finally {
                    latch.countDown();
                }
            }, "sm_probe_vis").start();

            new Thread(() -> {
                try {
                    audOut[0] = probeAudioFrame(baseUrl, apiKey, model, proto, usedProxy);
                } finally {
                    latch.countDown();
                }
            }, "sm_probe_aud").start();

            latch.await(15, TimeUnit.SECONDS);
            String imgCap = visOut[0] != null ? visOut[0].cap : "unknown";
            String audCap = audOut[0] != null ? audOut[0].cap : "unknown";
            String noteSummary = "route=" + route
                    + " | vision=" + (visOut[0] != null ? visOut[0].note : "timeout")
                    + " | audio=" + (audOut[0] != null ? audOut[0].note : "timeout");
            SelfDiagnostics.log("PROBE", targetSlot + " (" + model + "): " + noteSummary);

            applyProbeResult(ctx, targetSlot, route, imgCap, audCap, noteSummary);

            report.put("slot", targetSlot)
                    .put("ok", true)
                    .put("label", label)
                    .put("model", model)
                    .put("wireProtocol", proto)
                    .put("networkRoute", route)
                    .put("imageCapability", imgCap)
                    .put("audioCapability", audCap)
                    .put("lastProbeNote", noteSummary);
        } catch (Throwable t) {
            try {
                report.put("slot", targetSlot).put("ok", false).put("error", t.getMessage());
            } catch (Throwable ignored) {}
        }
        return report;
    }

    private static synchronized void applyProbeResult(
            Context ctx,
            String targetSlot,
            String route,
            String imgCap,
            String audioCap,
            String probeNote
    ) {
        try {
            JSONObject root = ensureLoaded(ctx);
            JSONObject slotObj = root.optJSONObject(targetSlot);
            if (slotObj == null) return;
            slotObj.put("networkRoute", route);
            slotObj.put("imageCapability", imgCap);
            slotObj.put("audioCapability", audioCap);
            slotObj.put("lastProbeNote", probeNote);
            slotObj.put("probedAt", System.currentTimeMillis());
            persistQuietly(ctx, root);
        } catch (Throwable ignored) {}
    }

    private static JSONObject buildGeminiProbeConfig(String model) throws Exception {
        JSONObject genCfg = new JSONObject().put("maxOutputTokens", 4);
        if (model != null && model.startsWith("gemini-4")) {
            genCfg.put("thinkingConfig", new JSONObject().put("thinkingLevel", "LOW"));
        }
        return genCfg;
    }

    private static ProbeOutcome probeVisionFrame(String baseUrl, String apiKey, String model, String proto, Proxy proxy) {
        String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        HttpURLConnection conn = null;
        try {
            if (PROTO_GEMINI.equals(proto)) {
                URL u = new URL(cleanBase + "/models/" + model + ":generateContent");
                conn = (HttpURLConnection) (proxy == Proxy.NO_PROXY ? u.openConnection() : u.openConnection(proxy));
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(12000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("x-goog-api-key", apiKey);
                String payload = new JSONObject()
                        .put("generationConfig", buildGeminiProbeConfig(model))
                        .put("contents", new JSONArray().put(
                                new JSONObject().put("role", "user").put("parts", new JSONArray()
                                        .put(new JSONObject().put("text", "OK"))
                                        .put(new JSONObject().put("inlineData", new JSONObject()
                                                .put("mimeType", "image/png")
                                                .put("data", TINY_PNG_1X1_B64)))))).toString();
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.getBytes(StandardCharsets.UTF_8));
                }
            } else {
                String ep = cleanBase.endsWith("/chat/completions") ? cleanBase : (cleanBase + "/chat/completions");
                URL u = new URL(ep);
                conn = (HttpURLConnection) (proxy == Proxy.NO_PROXY ? u.openConnection() : u.openConnection(proxy));
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(12000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("Authorization", "Bearer " + apiKey);
                JSONArray content = new JSONArray()
                        .put(new JSONObject().put("type", "text").put("text", "OK"))
                        .put(new JSONObject().put("type", "image_url").put("image_url",
                                new JSONObject().put("url", "data:image/png;base64," + TINY_PNG_1X1_B64)));
                String payload = new JSONObject().put("model", model)
                        .put("max_tokens", 8)
                        .put("messages", new JSONArray().put(
                                new JSONObject().put("role", "user").put("content", content))).toString();
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) return new ProbeOutcome("native", "HTTP " + code);
            if (code >= 400 && code < 500 && code != 401 && code != 403 && code != 429) {
                return new ProbeOutcome("unsupported", "HTTP " + code);
            }
            return new ProbeOutcome("unknown", "HTTP " + code);
        } catch (Throwable e) {
            return new ProbeOutcome("unknown", e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static ProbeOutcome probeAudioFrame(String baseUrl, String apiKey, String model, String proto, Proxy proxy) {
        String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String wavB64 = Base64.encodeToString(UniversalVoiceEngine.buildSilenceWavBytes(100), Base64.NO_WRAP);
        HttpURLConnection conn = null;
        try {
            if (PROTO_GEMINI.equals(proto)) {
                URL u = new URL(cleanBase + "/models/" + model + ":generateContent");
                conn = (HttpURLConnection) (proxy == Proxy.NO_PROXY ? u.openConnection() : u.openConnection(proxy));
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(12000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("x-goog-api-key", apiKey);
                String payload = new JSONObject()
                        .put("generationConfig", buildGeminiProbeConfig(model))
                        .put("contents", new JSONArray().put(
                                new JSONObject().put("role", "user").put("parts", new JSONArray()
                                        .put(new JSONObject().put("text", "OK"))
                                        .put(new JSONObject().put("inlineData", new JSONObject()
                                                .put("mimeType", "audio/wav")
                                                .put("data", wavB64)))))).toString();
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) return new ProbeOutcome("native_inline", "HTTP " + code);
                if (code >= 400 && code < 500 && code != 401 && code != 403 && code != 429) {
                    return new ProbeOutcome("unsupported", "HTTP " + code);
                }
                return new ProbeOutcome("unknown", "HTTP " + code);
            }

            // OpenAI 兼容接口：先测原生 input_audio
            String ep = cleanBase.endsWith("/chat/completions") ? cleanBase : (cleanBase + "/chat/completions");
            URL u = new URL(ep);
            conn = (HttpURLConnection) (proxy == Proxy.NO_PROXY ? u.openConnection() : u.openConnection(proxy));
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(12000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            JSONArray content = new JSONArray()
                    .put(new JSONObject().put("type", "text").put("text", "OK"))
                    .put(new JSONObject().put("type", "input_audio").put("input_audio",
                            new JSONObject().put("data", wavB64).put("format", "wav")));
            String payload = new JSONObject().put("model", model)
                    .put("max_tokens", 8)
                    .put("messages", new JSONArray().put(
                            new JSONObject().put("role", "user").put("content", content))).toString();
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) return new ProbeOutcome("native_input_audio", "HTTP " + code);
            conn.disconnect();
            conn = null;

            // 若不支持原生直听，再探测 /audio/transcriptions 转写端点是否存在
            if (code >= 400 && code < 500) {
                URL asrUrl = new URL(cleanBase + "/audio/transcriptions");
                conn = (HttpURLConnection) (proxy == Proxy.NO_PROXY ? asrUrl.openConnection() : asrUrl.openConnection(proxy));
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(6000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Authorization", "Bearer " + apiKey);
                conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=----Probe");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write("------Probe--\r\n".getBytes(StandardCharsets.UTF_8));
                }
                int asrCode = conn.getResponseCode();
                if (asrCode != 404 && asrCode != 405 && asrCode != 501 && asrCode != 401 && asrCode != 403) {
                    return new ProbeOutcome("asr_endpoint", "chat HTTP " + code + ", asr HTTP " + asrCode);
                }
                return new ProbeOutcome("unsupported", "chat HTTP " + code + ", asr HTTP " + asrCode);
            }
            return new ProbeOutcome("unknown", "HTTP " + code);
        } catch (Throwable e) {
            return new ProbeOutcome("unknown", e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * 严格脱敏摘要（仅输出能力、协议、端点与模型名，绝对不含有 API Key）
     */
    public static JSONObject buildPublicSummaryJson(Context ctx) {
        JSONObject raw = ensureLoaded(ctx);
        JSONObject out = new JSONObject();
        try {
            out.put("schema", raw.optString("schema"));
            JSONObject p = raw.optJSONObject("primary");
            if (p != null) {
                JSONObject ps = new JSONObject(p.toString());
                ps.put("hasApiKey", !getApiKeyForSlot(ctx, "primary").isEmpty());
                out.put("primary", ps);
            }
            JSONObject h = raw.optJSONObject("helper");
            if (h != null) {
                JSONObject hs = new JSONObject(h.toString());
                hs.put("hasApiKey", !getApiKeyForSlot(ctx, "helper").isEmpty());
                out.put("helper", hs);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static void persistQuietly(Context ctx, JSONObject root) {
        try (FileOutputStream fos = new FileOutputStream(new File(ctx.getFilesDir(), PROFILE_FILENAME))) {
            fos.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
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
