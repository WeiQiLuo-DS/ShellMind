package io.github.shellmind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.*;

/**
 * Pure-JVM unit tests for ShellMind v3.1.0:
 * dynamic port fallback, multi-channel companion auth, Streamable-HTTP MCP (/mcp),
 * dynamic skill & manifest generation, zero-hardcode / zero-leak invariants,
 * bg_snapshot screenshot defaults, AppRecipeVault aliases, and LubanRemoteClient URL/discovery helpers.
 */
public class ShellMindV31Test {

    private static final List<String> FORBIDDEN_TOKENS = Arrays.asList(
            "meituan", "sankuai", "ctrip", "xiaohongshu", "xingin", "taobao", "dianping",
            "jingdong", "pinduoduo", "autonavi", "mobileticket", "qunar", "idlefish", "me.ele",
            ".gemini", ".claude", ".cursor",
            "flash", "claude", "gemini", "deepseek", "openai", "氢", "碳", "氖"
    );

    private static void assertZeroLeakText(String label, String text) {
        assertNotNull(label + " must not be null", text);
        String low = text.toLowerCase(Locale.ROOT);
        for (String tok : FORBIDDEN_TOKENS) {
            assertFalse(label + " must not contain forbidden token: " + tok, low.contains(tok));
        }
    }

    private static final class MockBridge implements MobileCompanionServer.ConfigBridge {
        String pairCode = "654321";
        String token = "tok_v31_secret";
        String savedLubanUrl = "";
        JSONArray savedLubanUrls = new JSONArray();
        int savedLanPort = -1;
        String lastOp = "";
        JSONObject lastParams = new JSONObject();
        JSONObject nextExecResult = null;

        @Override public String getPairCode() { return pairCode; }
        @Override public String getLubanToken() { return token; }
        @Override public void savePairing(String lubanUrl, String lubanToken, String desktopName) {
            this.savedLubanUrl = lubanUrl;
            if (lubanToken != null && !lubanToken.isEmpty()) this.token = lubanToken;
        }
        @Override public void savePairingWithCandidates(
                String lubanUrl, JSONArray lubanUrls, int lanPort, String lubanToken, String desktopName) {
            this.savedLubanUrl = lubanUrl;
            this.savedLubanUrls = lubanUrls != null ? lubanUrls : new JSONArray();
            this.savedLanPort = lanPort;
            if (lubanToken != null && !lubanToken.isEmpty()) this.token = lubanToken;
        }
        @Override public String getDeviceId() { return "dev_v31_01"; }
        @Override public String getDeviceName() { return "Android-Device"; }
        @Override public JSONArray getCapabilities() {
            return new JSONArray().put("virtual_display").put("mcp_streamable_http");
        }
        @Override public boolean isVirtualDisplayReady() { return true; }
        @Override public JSONObject executeMobileOp(String op, JSONObject params) {
            this.lastOp = op;
            this.lastParams = params != null ? params : new JSONObject();
            if (nextExecResult != null) return nextExecResult;
            try {
                return new JSONObject().put("ok", true).put("op", op);
            } catch (Exception e) {
                return new JSONObject();
            }
        }
    }

    @Test
    public void dynamicPortFallbackWorksWhenRequestedPortBusy() throws Exception {
        MockBridge bridge = new MockBridge();
        try (ServerSocket blocker = new ServerSocket()) {
            blocker.setReuseAddress(false);
            blocker.bind(new InetSocketAddress("0.0.0.0", 0));
            int busyPort = blocker.getLocalPort();

            MobileCompanionServer server = new MobileCompanionServer(busyPort, false, bridge);
            server.start();
            try {
                int actual = server.getPort();
                assertTrue(actual > 0);
                assertNotEquals("Server must fall back when requested port is busy", busyPort, actual);

                HttpResp ping = request("GET", "http://127.0.0.1:" + actual + "/companion/ping", null, null, null);
                assertEquals(200, ping.code);
                JSONObject pingJson = new JSONObject(ping.body);
                assertEquals(actual, pingJson.getInt("port"));
                assertEquals("/mcp", pingJson.getString("mcpPath"));
                assertEquals("/companion/skill.md", pingJson.getString("skillPath"));
                assertTrue(pingJson.getJSONArray("companionUrls").length() >= 1);
                assertFalse(pingJson.getString("manifestSummary").isEmpty());
            } finally {
                server.stop();
            }
        }
    }

    @Test
    public void authAcceptsBearerHeaderCompanionHeaderAndQueryToken() throws Exception {
        MockBridge bridge = new MockBridge();
        MobileCompanionServer server = new MobileCompanionServer(0, false, bridge);
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getPort();

            // Missing or wrong token rejected across protected routes
            assertEquals(401, request("GET", base + "/companion/manifest", null, null, null).code);
            assertEquals(401, request("GET", base + "/companion/skill.md", "wrong_tok", null, null).code);
            assertEquals(401, request("POST", base + "/mcp", null, null, "{}").code);
            assertEquals(401, request("POST", base + "/companion/exec", null, "wrong_tok", "{}").code);

            // Bearer auth
            assertEquals(200, request("GET", base + "/companion/manifest", bridge.token, null, null).code);
            // X-Companion-Token header auth
            assertEquals(200, request("GET", base + "/companion/skill.md", null, bridge.token, null).code);
            // ?token= query parameter auth
            assertEquals(200, request("GET", base + "/companion/manifest?token=" + bridge.token, null, null, null).code);
            assertEquals(200, request("GET", base + "/companion/skill.md?token=" + bridge.token, null, null, null).code);
            assertEquals(200, request("POST", base + "/companion/exec?token=" + bridge.token, null, null,
                    new JSONObject().put("op", "bg_catalog").toString()).code);
        } finally {
            server.stop();
        }
    }

    @Test
    public void mcpStreamableHttpLifecycleAndImageSeparation() throws Exception {
        MockBridge bridge = new MockBridge();
        MobileCompanionServer server = new MobileCompanionServer(0, false, bridge);
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getPort();

            // GET /mcp metadata vs 405 on text/event-stream
            HttpResp getMeta = request("GET", base + "/mcp", bridge.token, null, null);
            assertEquals(200, getMeta.code);
            assertEquals("mcp-streamable-http", new JSONObject(getMeta.body).getString("protocol"));

            HttpResp getSse = requestWithAccept("GET", base + "/mcp", bridge.token, "text/event-stream");
            assertEquals(405, getSse.code);
            assertEquals("POST", getSse.allowHeader);

            // initialize
            HttpResp initResp = request("POST", base + "/mcp", bridge.token, null, new JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", 1)
                    .put("method", "initialize")
                    .put("params", new JSONObject().put("protocolVersion", "2025-03-26"))
                    .toString());
            assertEquals(200, initResp.code);
            JSONObject initResult = new JSONObject(initResp.body).getJSONObject("result");
            assertEquals("2025-03-26", initResult.getString("protocolVersion"));
            assertEquals("ShellMind", initResult.getJSONObject("serverInfo").getString("name"));
            assertEquals("3.1.0", initResult.getJSONObject("serverInfo").getString("version"));
            assertZeroLeakText("MCP instructions", initResult.getString("instructions"));

            // notifications/initialized -> 202 Accepted
            HttpResp notifResp = request("POST", base + "/mcp", bridge.token, null, new JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("method", "notifications/initialized")
                    .toString());
            assertEquals(202, notifResp.code);

            // tools/list -> 8 flat-schema tools
            HttpResp listResp = request("POST", base + "/mcp", bridge.token, null, new JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", 2)
                    .put("method", "tools/list")
                    .toString());
            assertEquals(200, listResp.code);
            JSONArray tools = new JSONObject(listResp.body).getJSONObject("result").getJSONArray("tools");
            assertEquals(8, tools.length());
            assertZeroLeakText("MCP tools/list", tools.toString());

            // tools/call mobile_snapshot -> strips base64 from text JSON block & appends image block
            String fakeJpegB64 = "ZmFrZS1qcGVnLWJhc2U2NC1wYXlsb2Fk";
            bridge.nextExecResult = new JSONObject()
                    .put("ok", true)
                    .put("displayId", 2)
                    .put("packageName", "com.example.demo")
                    .put("imageJpegB64", fakeJpegB64)
                    .put("screenshotJpegB64", fakeJpegB64)
                    .put("jpegBase64", fakeJpegB64)
                    .put("pageDigest", new JSONArray().put("Search [100,200]"));

            HttpResp callResp = request("POST", base + "/mcp", null, bridge.token, new JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", 3)
                    .put("method", "tools/call")
                    .put("params", new JSONObject()
                            .put("name", "mobile_snapshot")
                            .put("arguments", new JSONObject().put("includeImage", true)))
                    .toString());
            assertEquals(200, callResp.code);
            assertEquals("bg_snapshot", bridge.lastOp);

            JSONObject callResult = new JSONObject(callResp.body).getJSONObject("result");
            assertFalse(callResult.getBoolean("isError"));
            JSONArray content = callResult.getJSONArray("content");
            assertEquals(2, content.length());

            JSONObject textBlock = content.getJSONObject(0);
            assertEquals("text", textBlock.getString("type"));
            String textJsonStr = textBlock.getString("text");
            assertFalse("Base64 must be stripped from text block", textJsonStr.contains(fakeJpegB64));
            JSONObject parsedTextJson = new JSONObject(textJsonStr);
            assertFalse(parsedTextJson.has("imageJpegB64"));
            assertFalse(parsedTextJson.has("screenshotJpegB64"));
            assertFalse(parsedTextJson.has("jpegBase64"));

            JSONObject imgBlock = content.getJSONObject(1);
            assertEquals("image", imgBlock.getString("type"));
            assertEquals("image/jpeg", imgBlock.getString("mimeType"));
            assertEquals(fakeJpegB64, imgBlock.getString("data"));
        } finally {
            server.stop();
        }
    }

    @Test
    public void dynamicSkillAndManifestRespectZeroHardcodeAndZeroLeak() throws Exception {
        MockBridge bridge = new MockBridge();
        MobileCompanionServer server = new MobileCompanionServer(0, false, bridge);
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getPort();

            HttpResp manifestResp = request("GET", base + "/companion/manifest", bridge.token, null, null);
            assertEquals(200, manifestResp.code);
            JSONObject manifest = new JSONObject(manifestResp.body);
            assertEquals("ShellMind", manifest.getString("name"));
            assertEquals("3.1.0", manifest.getString("version"));
            assertEquals(2, manifest.getInt("contractVersion"));
            assertEquals(server.getPort(), manifest.getInt("port"));
            assertEquals("/mcp", manifest.getString("mcpPath"));
            assertEquals("/companion/skill.md", manifest.getString("skillPath"));
            assertTrue(manifest.getJSONObject("ops").has("bg_catalog"));
            assertTrue(manifest.getJSONObject("ops").has("bg_search"));
            assertEquals(0, manifest.getJSONArray("recentApps").length());
            assertZeroLeakText("manifest", manifestResp.body);

            HttpResp skillResp = request("GET", base + "/companion/skill.md?token=" + bridge.token, null, null, null);
            assertEquals(200, skillResp.code);
            assertTrue(skillResp.body.startsWith("---\nname: shellmind-mobile"));
            assertTrue(skillResp.body.contains(":" + server.getPort() + "/mcp"));
            assertTrue(skillResp.body.contains("mobile_search"));
            assertTrue(skillResp.body.contains("mobile_catalog"));
            assertZeroLeakText("skill.md", skillResp.body);
        } finally {
            server.stop();
        }
    }

    @Test
    public void companionPairAcceptsLubanUrlsArrayAndDynamicLanPort() throws Exception {
        MockBridge bridge = new MockBridge();
        MobileCompanionServer server = new MobileCompanionServer(0, false, bridge);
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getPort();
            JSONObject pairBody = new JSONObject()
                    .put("pairingCode", bridge.pairCode)
                    .put("lanPort", 8955)
                    .put("lubanUrl", "http://192.168.50.10:8955/api/workbench-v2")
                    .put("lubanUrls", new JSONArray()
                            .put("http://192.168.50.10:8955/api/workbench-v2")
                            .put("http://10.0.0.5:54321/api/workbench-v2"))
                    .put("token", "new_dyn_tok_999")
                    .put("desktopName", "Workstation");

            HttpResp pairResp = request("POST", base + "/companion/pair", null, null, pairBody.toString());
            assertEquals(200, pairResp.code);
            assertEquals("http://192.168.50.10:8955/api/workbench-v2", bridge.savedLubanUrl);
            assertEquals(2, bridge.savedLubanUrls.length());
            assertEquals(8955, bridge.savedLanPort);
            assertEquals("new_dyn_tok_999", bridge.token);
        } finally {
            server.stop();
        }
    }

    @Test
    public void lubanUrlNormalizationAndDiscoveryPreserveDynamicPorts() {
        assertEquals("http://192.168.10.20:8955/api/workbench-v2",
                LubanRemoteClient.normalizeLubanBaseUrl("http://192.168.10.20:8955"));
        assertEquals("http://192.168.10.20:54321/api/workbench-v2",
                LubanRemoteClient.normalizeLubanBaseUrl("http://192.168.10.20:54321/api/workbench-v2/remote/"));
        assertEquals("https://hub.example.lan:43210/api/workbench-v2",
                LubanRemoteClient.normalizeLubanBaseUrl("https://hub.example.lan:43210/"));
        assertEquals("https://hub.example.lan/api/workbench-v2",
                LubanRemoteClient.normalizeLubanBaseUrl("https://hub.example.lan"));

        String hubJson = "{\"lanPort\":8955,\"urls\":[\"http://192.168.10.20:8955/api/workbench-v2\",\"http://10.0.0.8:8955\"]}";
        List<String> parsed = LubanRemoteClient.parseHubDiscoveryReply(hubJson, "192.168.10.20");
        assertTrue(parsed.contains("http://192.168.10.20:8955/api/workbench-v2"));
        assertTrue(parsed.contains("http://10.0.0.8:8955/api/workbench-v2"));

        assertEquals("", LubanRemoteClient.normalizeLubanBaseUrl(""));
        assertEquals("", LubanRemoteClient.normalizeLubanBaseUrl(null));
    }

    @Test
    public void lubanFallbackPortsCoverDynamicRolloverRangeAndLearnedCandidates() {
        List<Integer> defaults = LubanRemoteClient.collectFallbackProbePorts("", "");
        assertTrue(defaults.contains(8952));
        for (int port = 8955; port <= 8962; port++) {
            assertTrue("Fallback ports must include " + port, defaults.contains(port));
        }

        List<Integer> withLearned = LubanRemoteClient.collectFallbackProbePorts(
                "http://127.0.0.1:43210/api/workbench-v2",
                "http://192.168.50.10:8959/api/workbench-v2,http://10.0.0.2:55123/api/workbench-v2");
        assertEquals(Integer.valueOf(43210), withLearned.get(0));
        assertTrue(withLearned.contains(8959));
        assertTrue(withLearned.contains(55123));
        for (int port = 8955; port <= 8962; port++) {
            assertTrue(withLearned.contains(port));
        }
    }

    @Test
    public void unconfiguredDoctorAndStatusLabelsHaveNoHardcodedLegacyPorts() {
        LubanRemoteClient.ProbeStatus unconfiguredProbe = LubanRemoteClient.probeAndFetchState(null, false);
        assertFalse(unconfiguredProbe.reachable);
        assertFalse(unconfiguredProbe.authorized);
        assertFalse(unconfiguredProbe.message.contains(":8952"));
        assertFalse(unconfiguredProbe.message.contains(":8953"));

        ShellMindDoctor.SeamResult seam6 = ShellMindDoctor.buildLubanBridgeSeam("", unconfiguredProbe);
        assertEquals("检查 6 · 桌面端协同通道", seam6.title);
        assertFalse(seam6.title.contains(":8952"));
        assertFalse(seam6.title.contains(":8953"));
        assertFalse(seam6.detail.contains(":8952"));
        assertFalse(seam6.detail.contains(":8953"));

        ShellMindDoctor.DoctorReport report = new ShellMindDoctor.DoctorReport(
                Arrays.asList(seam6), 0, 1, "0/1 项通过");
        String md = report.toMarkdown();
        assertFalse(md.contains(":8952"));
        assertFalse(md.contains(":8953"));

        assertEquals("检查 6 · 桌面端协同通道 (192.168.10.20:8957)",
                ShellMindDoctor.formatLubanSeamTitle("http://192.168.10.20:8957/api/workbench-v2"));
        assertEquals("尚未配对桌面端", ConfigManager.describeLubanUrlLabel("", false));
        assertEquals("桌面端（自动协商动态端口）", ConfigManager.describeLubanUrlLabel("", true));
        assertEquals("📡 手机伴侣服务（启动中）", ConfigManager.formatCompanionServiceBanner(0));
        assertEquals("📡 手机伴侣服务（当前端口 45123 · 自动分配）",
                ConfigManager.formatCompanionServiceBanner(45123));
        assertFalse(ConfigManager.formatCompanionServiceBanner(0).contains(":8953"));
    }

    @Test
    public void bgVirtualDisplayZeroHardcodeAndSnapshotDefaultFlags() throws Exception {
        // Verify CHINESE_APP_ALIASES and resolveAliasCandidate were completely removed
        for (Field f : BgVirtualDisplayManager.class.getDeclaredFields()) {
            assertNotEquals("CHINESE_APP_ALIASES must be removed", "CHINESE_APP_ALIASES", f.getName());
        }
        for (Method m : BgVirtualDisplayManager.class.getDeclaredMethods()) {
            assertNotEquals("resolveAliasCandidate must be removed", "resolveAliasCandidate", m.getName());
        }

        // Verify shouldIncludeBgScreenshot defaults to true (for Workbench stripped registerPreview)
        assertTrue(BgVirtualDisplayManager.shouldIncludeBgScreenshot(new JSONObject()));
        assertTrue(BgVirtualDisplayManager.shouldIncludeBgScreenshot(new JSONObject().put("registerPreview", true)));
        assertFalse(BgVirtualDisplayManager.shouldIncludeBgScreenshot(new JSONObject().put("screenshot", false)));
        assertFalse(BgVirtualDisplayManager.shouldIncludeBgScreenshot(new JSONObject().put("includeImage", false)));
        assertFalse(BgVirtualDisplayManager.shouldIncludeBgScreenshot(new JSONObject().put("includeScreenshot", false)));
        assertFalse(BgVirtualDisplayManager.shouldIncludeBgScreenshot(new JSONObject().put("include_image", false)));
    }

    @Test
    public void appRecipeVaultSupportsAliasesDisplayNameAndId() throws Exception {
        File tmpDir = Files.createTempDirectory("sm_v31_recipes").toFile();
        try {
            JSONObject saved = AppRecipeVault.saveRecipe(tmpDir, new JSONObject()
                    .put("recipeId", "demo_travel")
                    .put("packageName", "com.example.travel")
                    .put("displayName", "Example Travel")
                    .put("aliases", new JSONArray().put("TravelApp").put("ExampleTrip"))
                    .put("entryUriTemplate", "example://search?q={query}"));
            assertNotNull(saved);
            assertEquals("demo_travel", saved.getString("id"));
            assertEquals("Example Travel", saved.getString("displayName"));
            assertEquals("com.example.travel", saved.getString("packageName"));

            assertNotNull(AppRecipeVault.getRecipe(tmpDir, "demo_travel"));
            assertNotNull(AppRecipeVault.getRecipe(tmpDir, "Example Travel"));
            assertNotNull(AppRecipeVault.getRecipe(tmpDir, "TravelApp"));

            JSONArray summary = AppRecipeVault.listRecipesSummary(tmpDir);
            assertEquals(1, summary.length());
            assertEquals("demo_travel", summary.getJSONObject(0).getString("id"));
            assertEquals("Example Travel", summary.getJSONObject(0).getString("displayName"));

            assertTrue(AppRecipeVault.deleteRecipe(tmpDir, "demo_travel"));
            assertNull(AppRecipeVault.getRecipe(tmpDir, "com.example.travel"));
        } finally {
            deleteRecursive(tmpDir);
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursive(c);
            }
        }
        f.delete();
    }

    private static final class HttpResp {
        final int code;
        final String body;
        final String allowHeader;
        HttpResp(int code, String body, String allowHeader) {
            this.code = code;
            this.body = body;
            this.allowHeader = allowHeader;
        }
    }

    private static HttpResp request(
            String method, String urlStr, String bearer, String companionToken, String body) throws Exception {
        return requestInternal(method, urlStr, bearer, companionToken, null, body);
    }

    private static HttpResp requestWithAccept(
            String method, String urlStr, String bearer, String acceptHeader) throws Exception {
        return requestInternal(method, urlStr, bearer, null, acceptHeader, null);
    }

    private static HttpResp requestInternal(
            String method, String urlStr, String bearer, String companionToken, String accept, String body)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(2000);
            conn.setReadTimeout(4000);
            if (bearer != null && !bearer.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + bearer);
            }
            if (companionToken != null && !companionToken.isEmpty()) {
                conn.setRequestProperty("X-Companion-Token", companionToken);
            }
            if (accept != null && !accept.isEmpty()) {
                conn.setRequestProperty("Accept", accept);
            }
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            String allow = conn.getHeaderField("Allow");
            InputStream is = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    char[] buf = new char[1024];
                    int n;
                    while ((n = br.read(buf)) != -1) sb.append(buf, 0, n);
                }
            }
            return new HttpResp(code, sb.toString(), allow);
        } finally {
            conn.disconnect();
        }
    }
}
