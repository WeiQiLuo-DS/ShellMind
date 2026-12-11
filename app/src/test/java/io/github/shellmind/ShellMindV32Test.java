package io.github.shellmind;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.crypto.AEADBadTagException;

import static org.junit.Assert.*;

/**
 * Pure-JVM unit tests for ShellMind v3.2.0:
 * 1. WirelessAdbPairer BoringSSL M/N & Spake2Session Alice <-> Bob key derivation + HKDF-SHA256 + AES-128-GCM PeerInfo round-trip;
 * 2. ShareLinkResolver.extractVideoUrlsFromHtml & extractVideoCaptionsFromHtml deterministic parsing;
 * 3. dsh-exoskeleton wire protocol (_dsh-exoskeleton._tcp., DSH_EXOSKELETON_DISCOVER, DSH_EXOSKELETON_FIND_HUB, /companion/pair);
 * 4. BgVirtualDisplayManager 0-node visionFallback trigger & MobileCompanionServer /companion/ping + /mcp version == BuildConfig.VERSION_NAME;
 * 5. ShellMindAccessibilityService.filterAssistantReplyTexts echo/transient prompt filtering;
 * 6. Zero-residue scan asserting 0 legacy hits across app/src/main/**, plus ConfigManager & audio/artifact helpers.
 */
public class ShellMindV32Test {

    @Test
    public void wirelessAdbSpake2AndPeerInfoRoundTrip() throws Exception {
        // Verify BoringSSL SPAKE2 M and N points lie on the Ed25519 curve and round-trip encode/decode
        byte[] encodedM = WirelessAdbPairer.SPAKE_M.encode();
        byte[] encodedN = WirelessAdbPairer.SPAKE_N.encode();
        assertEquals(32, encodedM.length);
        assertEquals(32, encodedN.length);
        assertArrayEquals(encodedM, WirelessAdbPairer.ExtendedPoint.decode(encodedM).encode());
        assertArrayEquals(encodedN, WirelessAdbPairer.ExtendedPoint.decode(encodedN).encode());

        byte[] password = ("482916" + "exported-tls-keying-material").getBytes(StandardCharsets.UTF_8);
        WirelessAdbPairer.Spake2Session alice =
                WirelessAdbPairer.Spake2Session.forAdbPairing(WirelessAdbPairer.Role.CLIENT, password);
        WirelessAdbPairer.Spake2Session bob =
                WirelessAdbPairer.Spake2Session.forAdbPairing(WirelessAdbPairer.Role.SERVER, password);

        byte[] aliceMsg = alice.getMyMessage();
        byte[] bobMsg = bob.getMyMessage();
        assertEquals(32, aliceMsg.length);
        assertEquals(32, bobMsg.length);

        byte[] aliceKey = alice.processPeerMessage(bobMsg);
        byte[] bobKey = bob.processPeerMessage(aliceMsg);
        assertEquals(64, aliceKey.length);
        assertArrayEquals("Alice and Bob SPAKE2 derived keys must match", aliceKey, bobKey);

        // Wrong password must yield different key material and fail GCM auth
        WirelessAdbPairer.Spake2Session wrongBob =
                WirelessAdbPairer.Spake2Session.forAdbPairing(
                        WirelessAdbPairer.Role.SERVER, "999999".getBytes(StandardCharsets.UTF_8));
        byte[] wrongKey = wrongBob.processPeerMessage(aliceMsg);
        assertFalse(Arrays.equals(aliceKey, wrongKey));

        // HKDF-SHA256 + AES-128-GCM 8192-byte PeerInfo encode/encrypt/decrypt/parse round-trip
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048, new SecureRandom());
        KeyPair kp = kpg.generateKeyPair();
        byte[] rsaPayload = SelfAdbReviver.encodeAndroidAdbPublicKeyPayload((RSAPublicKey) kp.getPublic());
        byte[] peerInfoRaw = WirelessAdbPairer.buildPeerInfoPacket(
                WirelessAdbPairer.PEER_INFO_TYPE_ADB_RSA_PUB_KEY, rsaPayload);
        assertEquals(WirelessAdbPairer.PEER_INFO_SIZE, peerInfoRaw.length);

        WirelessAdbPairer.PairingAuthCipher encCipher = new WirelessAdbPairer.PairingAuthCipher(aliceKey);
        WirelessAdbPairer.PairingAuthCipher decCipher = new WirelessAdbPairer.PairingAuthCipher(bobKey);
        byte[] encrypted = encCipher.encrypt(peerInfoRaw);
        byte[] decrypted = decCipher.decrypt(encrypted);
        assertArrayEquals(peerInfoRaw, decrypted);

        WirelessAdbPairer.PeerInfo parsed = WirelessAdbPairer.parsePeerInfoPacket(decrypted);
        assertEquals(WirelessAdbPairer.PEER_INFO_TYPE_ADB_RSA_PUB_KEY, parsed.type);
        assertTrue(parsed.textValue.endsWith(" shellmind@local"));

        byte[] header = WirelessAdbPairer.encodePairingPacketHeader(
                WirelessAdbPairer.PACKET_TYPE_PEER_INFO, encrypted.length);
        WirelessAdbPairer.PairingPacketHeader decodedHdr = WirelessAdbPairer.decodePairingPacketHeader(header);
        assertEquals(WirelessAdbPairer.PACKET_VERSION, decodedHdr.version);
        assertEquals(WirelessAdbPairer.PACKET_TYPE_PEER_INFO, decodedHdr.type);
        assertEquals(encrypted.length, decodedHdr.payloadLength);

        WirelessAdbPairer.PairingAuthCipher wrongCipher = new WirelessAdbPairer.PairingAuthCipher(wrongKey);
        try {
            wrongCipher.decrypt(encrypted);
            fail("Decrypting with wrong SPAKE2 key must fail GCM tag verification");
        } catch (AEADBadTagException expected) {
            // expected
        }
    }

    @Test
    public void shareLinkResolverParsesVideoUrlsAndCaptionsDeterministically() {
        String html = "<html><head>"
                + "<title>Travel Vlog</title>"
                + "<meta property=\"og:type\" content=\"video.other\"/>"
                + "<meta property=\"og:video:url\" content=\"https://cdn.example.com/clip-main.mp4?v=1&amp;fmt=hd\"/>"
                + "</head><body>"
                + "<video src=\"https://cdn.example.com/clip-fallback.mp4\"></video>"
                + "<source src=\"https://cdn.example.com/clip-hls.m3u8\" type=\"application/x-mpegURL\"/>"
                + "<source src=\"https://cdn.example.com/poster.jpg\" type=\"image/jpeg\"/>"
                + "<script>window.__DATA__={\"VideoObject\":true,\"masterUrl\":\"https:\\/\\/cdn.example.com\\/master.mp4\","
                + "\"subtitle\":[\"First stop mountain overlook\",\"Check in before 6pm\"],"
                + "\"ocrText\":\"Day 1 Route Map\"};</script>"
                + "</body></html>";

        JSONArray videoUrls = ShareLinkResolver.extractVideoUrlsFromHtml(html);
        assertTrue(videoUrls.length() >= 3);
        String joined = videoUrls.toString();
        assertTrue(joined.contains("https://cdn.example.com/clip-main.mp4?v=1&fmt=hd"));
        assertTrue(joined.contains("https://cdn.example.com/clip-fallback.mp4"));
        assertTrue(joined.contains("https://cdn.example.com/master.mp4"));
        assertFalse(joined.contains("poster.jpg"));

        String captions = ShareLinkResolver.extractVideoCaptionsFromHtml(html);
        assertTrue(captions.contains("First stop mountain overlook"));
        assertTrue(captions.contains("Check in before 6pm"));
        assertTrue(captions.contains("Day 1 Route Map"));

        JSONObject summary = ShareLinkResolver.parseHtmlSummary(html);
        assertTrue(summary.optBoolean("isVideoNote", false));
        assertTrue(summary.optString("videoCaptions", "").contains("First stop mountain overlook"));
    }

    @Test
    public void dshExoskeletonWireProtocolAndPairContract() throws Exception {
        assertEquals("_dsh-exoskeleton._tcp.", ExoRemoteClient.HUB_NSD_SERVICE_TYPE);
        assertEquals("DSH_EXOSKELETON_DISCOVER", ExoRemoteClient.UDP_PROBE_DISCOVER);
        assertEquals("DSH_EXOSKELETON_FIND_HUB", ExoRemoteClient.UDP_PROBE_FIND_HUB);
        assertTrue(ExoRemoteClient.isValidPingBody("{\"ok\":true,\"service\":\"dsh-exoskeleton\"}"));

        assertTrue(MobileCompanionServer.shouldRespondToUdpDiscovery("DSH_EXOSKELETON_DISCOVER"));
        assertTrue(MobileCompanionServer.shouldRespondToUdpDiscovery("DSH_EXOSKELETON_FIND_HUB"));
        assertTrue(MobileCompanionServer.shouldRespondToUdpDiscovery("{\"op\":\"discover_hub\"}"));
        assertFalse(MobileCompanionServer.shouldRespondToUdpDiscovery("RANDOM_NOISE"));

        final String[] savedUrl = {""};
        final JSONArray[] savedUrls = {new JSONArray()};
        final int[] savedPort = {-1};
        final String[] savedToken = {""};
        final String[] savedDesktop = {""};
        MobileCompanionServer.ConfigBridge bridge = new MobileCompanionServer.ConfigBridge() {
            @Override public String getPairCode() { return "778899"; }
            @Override public String getHubToken() { return savedToken[0]; }
            @Override public void savePairing(String hubUrl, String hubToken, String desktopName) {
                savedUrl[0] = hubUrl;
                savedToken[0] = hubToken;
                savedDesktop[0] = desktopName;
            }
            @Override public void savePairingWithCandidates(
                    String hubUrl, JSONArray hubUrls, int lanPort, String hubToken, String desktopName) {
                savedUrl[0] = hubUrl;
                savedUrls[0] = hubUrls != null ? hubUrls : new JSONArray();
                savedPort[0] = lanPort;
                savedToken[0] = hubToken;
                savedDesktop[0] = desktopName;
            }
            @Override public String getDeviceId() { return "dev_v32_exo"; }
            @Override public String getDeviceName() { return "ExoPhone"; }
            @Override public JSONArray getCapabilities() { return new JSONArray().put("virtual_display"); }
            @Override public boolean isVirtualDisplayReady() { return true; }
            @Override public JSONObject executeMobileOp(String op, JSONObject params) { return new JSONObject(); }
        };

        MobileCompanionServer server = new MobileCompanionServer(0, false, bridge);
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getPort();
            JSONObject pairReq = new JSONObject()
                    .put("pairingCode", "778899")
                    .put("hubUrl", "http://192.168.1.50:8952/api/workbench-v2")
                    .put("hubUrls", new JSONArray()
                            .put("http://192.168.1.50:8952/api/workbench-v2")
                            .put("http://10.0.0.12:8955/api/workbench-v2"))
                    .put("lanPort", 8955)
                    .put("hubToken", "exo_tok_v32")
                    .put("desktopName", "ExoWorkstation");
            HttpResp pairResp = httpCall("POST", base + "/companion/pair", null, pairReq.toString());
            assertEquals(200, pairResp.code);
            assertEquals("http://192.168.1.50:8952/api/workbench-v2", savedUrl[0]);
            assertEquals(2, savedUrls[0].length());
            assertEquals(8955, savedPort[0]);
            assertEquals("exo_tok_v32", savedToken[0]);
            assertEquals("ExoWorkstation", savedDesktop[0]);
        } finally {
            server.stop();
        }
    }

    @Test
    public void visionFallbackAndDynamicVersionInPingAndMcp() throws Exception {
        assertEquals("3.2.4", BuildConfig.VERSION_NAME);

        // 0-node snapshot triggers visionFallback
        JSONObject zeroNodeOut = new JSONObject();
        JSONObject zeroSnap = new JSONObject().put("guardState", "normal").put("nodeCount", 0).put("nodes", new JSONArray());
        assertTrue(BgVirtualDisplayManager.needsVisionFallback(zeroSnap));
        BgVirtualDisplayManager.applyVisionFallback(zeroNodeOut, zeroSnap, "ZmFrZS1qcGVn");
        assertTrue(zeroNodeOut.getBoolean("visionFallback"));
        assertTrue(zeroNodeOut.getString("visionHint").contains("当前界面无可读取文字节点"));
        assertEquals("ZmFrZS1qcGVn", zeroNodeOut.getString("imageJpegB64"));
        assertEquals("ZmFrZS1qcGVn", zeroNodeOut.getString("screenshotJpegB64"));

        // Nodes with empty text & desc also trigger visionFallback
        JSONObject unlabeledSnap = new JSONObject()
                .put("guardState", "normal")
                .put("nodeCount", 2)
                .put("nodes", new JSONArray()
                        .put(new JSONObject().put("text", "").put("desc", ""))
                        .put(new JSONObject().put("text", "   ").put("desc", "")));
        assertTrue(BgVirtualDisplayManager.needsVisionFallback(unlabeledSnap));

        // Payment-blocked screen must NOT attach visionFallback screenshot
        JSONObject paySnap = new JSONObject().put("guardState", "payment_blocked").put("nodeCount", 0);
        assertFalse(BgVirtualDisplayManager.needsVisionFallback(paySnap));
        JSONObject payOut = new JSONObject();
        BgVirtualDisplayManager.applyVisionFallback(payOut, paySnap, "ZmFrZS1qcGVn");
        assertFalse(payOut.has("visionFallback"));
        assertFalse(payOut.has("imageJpegB64"));

        // Companion /companion/ping & /mcp serverInfo.version == BuildConfig.VERSION_NAME
        MobileCompanionServer.ConfigBridge bridge = new MobileCompanionServer.ConfigBridge() {
            @Override public String getPairCode() { return "123456"; }
            @Override public String getHubToken() { return "tok_ver_32"; }
            @Override public void savePairing(String hubUrl, String hubToken, String desktopName) {}
            @Override public String getDeviceId() { return "dev_ver"; }
            @Override public String getDeviceName() { return "Phone"; }
            @Override public JSONArray getCapabilities() { return new JSONArray(); }
            @Override public boolean isVirtualDisplayReady() { return true; }
            @Override public JSONObject executeMobileOp(String op, JSONObject params) { return new JSONObject(); }
        };
        MobileCompanionServer server = new MobileCompanionServer(0, false, bridge);
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getPort();
            HttpResp ping = httpCall("GET", base + "/companion/ping", null, null);
            assertEquals(200, ping.code);
            JSONObject pingJson = new JSONObject(ping.body);
            assertEquals(BuildConfig.VERSION_NAME, pingJson.getString("version"));

            HttpResp mcpInit = httpCall("POST", base + "/mcp", "tok_ver_32", new JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", 1)
                    .put("method", "initialize")
                    .put("params", new JSONObject().put("protocolVersion", "2025-03-26"))
                    .toString());
            assertEquals(200, mcpInit.code);
            JSONObject initRes = new JSONObject(mcpInit.body).getJSONObject("result");
            assertEquals(BuildConfig.VERSION_NAME, initRes.getJSONObject("serverInfo").getString("version"));
        } finally {
            server.stop();
        }
    }

    @Test
    public void accessibilityFilterDropsEchoesAndTransientPrompts() {
        List<String> candidates = Arrays.asList(
                "帮我打开蓝牙",
                "你说帮我打开蓝牙",
                "正在思考",
                "思考中...",
                "...",
                "已为您打开系统蓝牙设置。"
        );
        String filtered = ShellMindAccessibilityService.filterAssistantReplyTexts(candidates, "帮我打开蓝牙");
        assertEquals("已为您打开系统蓝牙设置。", filtered);

        // Echo check tolerates punctuation differences
        assertTrue(ShellMindAccessibilityService.isEchoOfQuery("“打开客厅灯！”", "打开客厅灯"));
        assertFalse(ShellMindAccessibilityService.isEchoOfQuery("客厅灯已开启，当前亮度 80%", "打开客厅灯"));
    }

    @Test
    public void artifactReferenceFormatterAndZeroLegacyResidueInMainSrc() throws Exception {
        JSONObject art = new JSONObject()
                .put("ok", true)
                .put("artifactPath", "/tmp/exo/chat_1.jpg")
                .put("previewUrl", "http://127.0.0.1:8952/artifacts/chat_1.jpg")
                .put("id", "art_001");
        String decorated = CommandCoordinator.appendArtifactReference("看下这张图", art, "图片附件");
        assertTrue(decorated.contains("/tmp/exo/chat_1.jpg"));
        assertTrue(decorated.contains("http://127.0.0.1:8952/artifacts/chat_1.jpg"));
        assertTrue(decorated.contains("art_001"));

        // Verify 5-arg uploadMobileArtifact validation on empty/null payload and missing context
        JSONObject empty5 = ExoRemoteClient.uploadMobileArtifact(null, "", "audio/wav", "v.wav", "语音指令");
        assertFalse(empty5.getBoolean("ok"));
        assertEquals("empty_artifact_payload", empty5.getString("error"));

        JSONObject dataUriMissingCtx = ExoRemoteClient.uploadMobileArtifact(
                null, "data:image/jpeg;base64,ZmFrZQ==", "image/jpeg", "chat_1.jpg", "附图");
        assertFalse(dataUriMissingCtx.getBoolean("ok"));
        assertEquals("missing_context", dataUriMissingCtx.getString("error"));

        // Scan app/src/main/** for zero legacy residue
        File mainDir = new File("src/main");
        if (!mainDir.exists()) {
            mainDir = new File("app/src/main");
        }
        assertTrue("app/src/main directory must exist for residue scan", mainDir.exists());

        String legacyAscii = new String(new char[]{'l', 'u', 'b', 'a', 'n'});
        String legacyCjk = "\u9c81\u73ed";
        Pattern forbidden = Pattern.compile(legacyAscii + "|" + legacyCjk, Pattern.CASE_INSENSITIVE);
        try (Stream<Path> walk = Files.walk(mainDir.toPath())) {
            List<Path> files = walk.filter(Files::isRegularFile)
                    .collect(java.util.stream.Collectors.toList());
            assertFalse(files.isEmpty());
            for (Path p : files) {
                String fileName = p.getFileName().toString();
                assertFalse("Legacy filename must be removed: " + p, forbidden.matcher(fileName).find());
                String lowerName = fileName.toLowerCase(Locale.ROOT);
                if (lowerName.endsWith(".java") || lowerName.endsWith(".xml")
                        || lowerName.endsWith(".aidl") || lowerName.endsWith(".json")
                        || lowerName.endsWith(".md")) {
                    String content = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
                    assertFalse("Legacy residue found in " + p, forbidden.matcher(content).find());
                }
            }
        }
    }

    @Test
    public void configManagerNullGuardsAndExoDefaults() {
        assertFalse(ConfigManager.isContinuousVoiceMode(null));
        assertFalse(ConfigManager.isExoPaired(null));
        assertFalse(ConfigManager.hasUsableHubConfig(null));
        assertEquals("auto", ConfigManager.getExoRouteMode(null));
        assertEquals("auto", ConfigManager.getExoPreferredTier(null));
        assertEquals("life", ConfigManager.getExoContextMode(null));
        assertEquals("", ConfigManager.getHubUrl(null));
        assertEquals("", ConfigManager.getHubToken(null));
        assertEquals("", ConfigManager.getHubWorkspace(null));
        assertEquals("000000", ConfigManager.getOrCreateHubPairCode(null));
    }

    @Test
    public void silenceWavHeaderIsValid16kMonoPcm16() {
        byte[] wav = UniversalVoiceEngine.buildSilenceWavBytes(200);
        // 44-byte RIFF header + 200ms * 16000Hz * 2B = 6400B -> 6444B
        assertEquals(6444, wav.length);
        assertEquals('R', wav[0]);
        assertEquals('I', wav[1]);
        assertEquals('F', wav[2]);
        assertEquals('F', wav[3]);
        assertEquals('W', wav[8]);
        assertEquals('A', wav[9]);
        assertEquals('V', wav[10]);
        assertEquals('E', wav[11]);
        assertEquals('d', wav[36]);
        assertEquals('a', wav[37]);
        assertEquals('t', wav[38]);
        assertEquals('a', wav[39]);
    }

    @Test
    public void companionPairSupportsTokenFallbackAndRejectsWrongCode() throws Exception {
        final String[] savedToken = {""};
        final String[] savedUrl = {""};
        MobileCompanionServer.ConfigBridge bridge = new MobileCompanionServer.ConfigBridge() {
            @Override public String getPairCode() { return "314159"; }
            @Override public String getHubToken() { return savedToken[0]; }
            @Override public void savePairing(String hubUrl, String hubToken, String desktopName) {
                savedUrl[0] = hubUrl;
                savedToken[0] = hubToken;
            }
            @Override public String getDeviceId() { return "dev_tok_fb"; }
            @Override public String getDeviceName() { return "TestDevice"; }
            @Override public JSONArray getCapabilities() { return new JSONArray(); }
            @Override public boolean isVirtualDisplayReady() { return false; }
            @Override public JSONObject executeMobileOp(String op, JSONObject params) { return new JSONObject(); }
        };
        MobileCompanionServer server = new MobileCompanionServer(0, false, bridge);
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getPort();
            HttpResp wrong = httpCall("POST", base + "/companion/pair", null,
                    new JSONObject().put("pairingCode", "000000").put("token", "t1").toString());
            assertEquals(403, wrong.code);

            HttpResp ok = httpCall("POST", base + "/companion/pair", null,
                    new JSONObject()
                            .put("pairingCode", "314159")
                            .put("hubUrl", "http://192.168.10.5:8952")
                            .put("token", "fallback_tok_abc")
                            .toString());
            assertEquals(200, ok.code);
            assertEquals("fallback_tok_abc", savedToken[0]);
            assertEquals("http://192.168.10.5:8952", savedUrl[0]);
        } finally {
            server.stop();
        }
    }

    @Test
    public void exoBridgeSeamFormattingForAuthorizedAndReachableStates() {
        ExoRemoteClient.ProbeStatus auth = new ExoRemoteClient.ProbeStatus(
                true, true, 200, "桌面端 dsh-exoskeleton 在线已连接 (seq=9)", new JSONObject());
        ShellMindDoctor.SeamResult passSeam =
                ShellMindDoctor.buildExoBridgeSeam("http://192.168.2.5:8955/api/workbench-v2", auth);
        assertEquals("PASS", passSeam.status);
        assertEquals("seam-6:exo-bridge", passSeam.id);
        assertEquals("检查 6 · 桌面端协同通道 (192.168.2.5:8955)", passSeam.title);

        ExoRemoteClient.ProbeStatus unauth = new ExoRemoteClient.ProbeStatus(
                true, false, 401, "桌面端 dsh-exoskeleton 在线（端口已通，等待填写或更新配对 Token）", null);
        ShellMindDoctor.SeamResult warnSeam = ShellMindDoctor.buildExoBridgeSeam("", unauth);
        assertEquals("WARN", warnSeam.status);
        assertTrue(warnSeam.detail.contains("dsh-exoskeleton"));
    }

    @Test
    public void exoRemoteToolDeclarationMatchesCutoverContract() throws Exception {
        JSONObject decl = AiRouterClient.buildExoRemoteToolDeclaration();
        assertEquals("exo_remote", decl.getString("name"));
        assertTrue(decl.getString("description").contains("dsh-exoskeleton"));
        JSONArray tools = AiRouterClient.buildToolDeclarations(null, false, "");
        String allTools = tools.toString();
        assertTrue(allTools.contains("exo_remote"));
        assertTrue(allTools.contains("upload_to_exo"));
        assertTrue(allTools.contains("continuous_voice_mode"));
        assertTrue(allTools.contains("exo_route_mode"));
        assertTrue(allTools.contains("exo_tier"));
    }

    @Test
    public void humanizeApiErrorPlainChineseForLocationBlocked() {
        String msg = AiRouterClient.humanizeApiError(new RuntimeException(
                "HTTP 400: {\"error\":{\"message\":\"User location is not supported for the API use.\",\"status\":\"FAILED_PRECONDITION\"}}"));
        assertTrue("Expected plain Chinese mentioning node or region, got: " + msg,
                msg.contains("节点") || msg.contains("地区"));
        assertFalse("Unexpected raw JSON brace in: " + msg, msg.contains("{"));
        assertFalse("Unexpected raw status code in: " + msg, msg.contains("FAILED_PRECONDITION"));
    }

    @Test
    public void harnessSessionStoreVoicePlaceholderAndAutoTitleOnRealText() throws Exception {
        assertEquals("", HarnessSessionStore.deriveAutoTitle("🎙 [语音指令]"));
        Path tempDir = Files.createTempDirectory("shellmind-v321-title-");
        File rootDir = tempDir.toFile();
        try {
            HarnessSessionStore.SessionMeta session =
                    HarnessSessionStore.createNewSession(rootDir, "🎙 [语音指令]");
            assertEquals("🎙 [语音指令]", session.title);

            HarnessSessionStore.appendTimelineEvent(
                    rootDir,
                    session.id,
                    HarnessSessionStore.TYPE_USER,
                    "用户",
                    "帮我整理今天的工作待办",
                    true,
                    null);

            HarnessSessionStore.SessionMeta active = HarnessSessionStore.ensureActiveSession(rootDir);
            assertEquals(session.id, active.id);
            assertEquals("帮我整理今天的工作待办", active.title);
        } finally {
            try (Stream<Path> walk = Files.walk(tempDir)) {
                walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                });
            }
        }
    }

    @Test
    public void exoRemoteParsePairingPayloadHandlesJsonAndSixDigitCode() {
        ExoRemoteClient.PairingParseResult jsonResult = ExoRemoteClient.parsePairingPayload(
                "{\"hubUrl\":\"https://192.168.50.10:9001/api/workbench-v2\",\"hubToken\":\"tok_123\"}");
        assertTrue(jsonResult.ok);
        assertEquals("json", jsonResult.kind);
        assertEquals("https://192.168.50.10:9001/api/workbench-v2", jsonResult.hubUrl);
        assertEquals("tok_123", jsonResult.hubToken);

        ExoRemoteClient.PairingParseResult codeResult = ExoRemoteClient.parsePairingPayload("654321");
        assertTrue(codeResult.ok);
        assertEquals("pairing_code", codeResult.kind);
        assertEquals("654321", codeResult.pairingCode);
    }

    @Test
    public void humanizeApiErrorDistinguishes404And503AndTransportTimeout() {
        String msg404 = AiRouterClient.humanizeApiError(new RuntimeException(
                "HTTP 404: {\"error\":{\"message\":\"models/old-model is not found\",\"status\":\"NOT_FOUND\"}}"));
        assertTrue("Expected model offline message for 404, got: " + msg404,
                msg404.contains("下线") || msg404.contains("不可用"));
        assertTrue(msg404.contains("切换"));
        assertFalse(msg404.contains("网络连接超时"));

        String msg503 = AiRouterClient.humanizeApiError(new RuntimeException(
                "HTTP 503: {\"error\":{\"message\":\"The model is overloaded\",\"status\":\"UNAVAILABLE\"}}"));
        assertTrue("Expected busy/unavailable message for 503, got: " + msg503,
                msg503.contains("繁忙") || msg503.contains("不可用"));
        assertFalse(msg503.contains("网络连接超时"));

        String msgLoc = AiRouterClient.humanizeApiError(new RuntimeException(
                "HTTP 400: {\"error\":{\"message\":\"User location is not supported for the API use.\",\"status\":\"FAILED_PRECONDITION\"}}"));
        assertTrue(msgLoc.contains("节点") || msgLoc.contains("地区"));

        String msgTimeout = AiRouterClient.humanizeApiError(new IOException("Read timed out"));
        assertTrue("Expected timeout message for IOException, got: " + msgTimeout,
                msgTimeout.contains("网络连接超时"));

        String ioWrappedHttp = AiRouterClient.humanizeApiError(new IOException("HTTP 404: NOT_FOUND"));
        assertFalse("HTTP IOException must not falsely report timeout: " + ioWrappedHttp,
                ioWrappedHttp.contains("网络连接超时"));

        assertFalse(AiRouterClient.isRetryableModelError(new RuntimeException("HTTP 400: INVALID_ARGUMENT")));
        assertFalse(AiRouterClient.isRetryableModelError(new RuntimeException("HTTP 401: UNAUTHENTICATED")));
        assertFalse(AiRouterClient.isRetryableModelError(new RuntimeException("HTTP 403: PERMISSION_DENIED")));
        assertFalse(AiRouterClient.isRetryableModelError(new RuntimeException("HTTP 404: NOT_FOUND")));
        assertFalse(AiRouterClient.isRetryableModelError(new RuntimeException("FAILED_PRECONDITION")));

        assertTrue(AiRouterClient.isRetryableModelError(new RuntimeException("HTTP 429: RESOURCE_EXHAUSTED")));
        assertTrue(AiRouterClient.isRetryableModelError(new RuntimeException("HTTP 500: internal")));
        assertTrue(AiRouterClient.isRetryableModelError(new RuntimeException("HTTP 502: bad gateway")));
        assertTrue(AiRouterClient.isRetryableModelError(new RuntimeException("HTTP 503: UNAVAILABLE")));
        assertTrue(AiRouterClient.isRetryableModelError(new RuntimeException("HTTP 504: gateway timeout")));
        assertTrue(AiRouterClient.isRetryableModelError(new IOException("SocketTimeoutException: connect timed out")));
        assertFalse(AiRouterClient.isRetryableModelError(new IOException("HTTP 404: NOT_FOUND")));
    }

    @Test
    public void configManagerIgnoresHostnameSavedAsHubWorkspace() {
        Context ctx = createInMemoryPrefsContext();
        ConfigManager.prefs(ctx).edit()
                .putString("hub_desktop_name", "MyWorkstation-PC")
                .putString("hub_workspace", "myworkstation-pc")
                .apply();
        assertEquals("", ConfigManager.getHubWorkspace(ctx));

        ConfigManager.saveHubConfig(ctx, null, null, "C:/work/proj", "MyWorkstation-PC");
        assertEquals("C:/work/proj", ConfigManager.getHubWorkspace(ctx));

        ConfigManager.saveHubConfig(ctx, null, null, "MyWorkstation-PC", "MyWorkstation-PC");
        assertEquals("", ConfigManager.getHubWorkspace(ctx));
        assertEquals("", ConfigManager.prefs(ctx).getString("hub_workspace", "unexpected"));
    }

    @Test
    public void exoRemoteClearsStaleWorkspaceAndRetriesOn404() throws Exception {
        Context ctx = createInMemoryPrefsContext();
        AtomicInteger callCount = new AtomicInteger(0);
        List<String> queries = java.util.Collections.synchronizedList(new ArrayList<>());

        try (ServerSocket server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            Thread acceptThread = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket sock = server.accept()) {
                        sock.setSoTimeout(3000);
                        InputStream is = sock.getInputStream();
                        java.io.ByteArrayOutputStream hdrBuf = new java.io.ByteArrayOutputStream();
                        int prev3 = 0, prev2 = 0, prev1 = 0, b;
                        while ((b = is.read()) != -1) {
                            hdrBuf.write(b);
                            if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && b == '\n') {
                                break;
                            }
                            prev3 = prev2;
                            prev2 = prev1;
                            prev1 = b;
                        }
                        String rawHeaders = new String(hdrBuf.toByteArray(), StandardCharsets.US_ASCII);
                        String[] headerLines = rawHeaders.split("\\r\\n");
                        String requestLine = headerLines.length > 0 ? headerLines[0] : "";
                        if (requestLine.isEmpty()) continue;
                        int contentLen = 0;
                        for (int i = 1; i < headerLines.length; i++) {
                            String low = headerLines[i].toLowerCase(Locale.ROOT);
                            if (low.startsWith("content-length:")) {
                                contentLen = Integer.parseInt(headerLines[i].substring("content-length:".length()).trim());
                            }
                        }
                        if (contentLen > 0) {
                            byte[] bodyBuf = new byte[contentLen];
                            int readTotal = 0;
                            while (readTotal < contentLen) {
                                int n = is.read(bodyBuf, readTotal, contentLen - readTotal);
                                if (n < 0) break;
                                readTotal += n;
                            }
                        }
                        String[] parts = requestLine.split(" ");
                        String target = parts.length >= 2 ? parts[1] : "";
                        int qIdx = target.indexOf('?');
                        String q = qIdx >= 0 ? target.substring(qIdx + 1) : "";
                        callCount.incrementAndGet();
                        queries.add(q);

                        int status;
                        String reason;
                        byte[] respBytes;
                        if (q.contains("workspaceDir=")) {
                            status = 404;
                            reason = "Not Found";
                            respBytes = "{\"error\":\"未找到目标工作区\"}".getBytes(StandardCharsets.UTF_8);
                        } else {
                            status = 200;
                            reason = "OK";
                            respBytes = "{\"ok\":true,\"reply\":\"已在桌面端执行\",\"tier\":\"l2_fast\"}"
                                    .getBytes(StandardCharsets.UTF_8);
                        }
                        OutputStream os = sock.getOutputStream();
                        String hdr = "HTTP/1.1 " + status + " " + reason + "\r\n"
                                + "Content-Type: application/json; charset=UTF-8\r\n"
                                + "Content-Length: " + respBytes.length + "\r\n"
                                + "Connection: close\r\n\r\n";
                        os.write(hdr.getBytes(StandardCharsets.US_ASCII));
                        os.write(respBytes);
                        os.flush();
                    } catch (Throwable ignored) {
                        if (server.isClosed()) break;
                    }
                }
            }, "test-exo-loopback");
            acceptThread.setDaemon(true);
            acceptThread.start();

            String hubUrl = "http://127.0.0.1:" + server.getLocalPort() + "/api/workbench-v2";
            ConfigManager.saveHubConfig(ctx, hubUrl, "tok_v322_test", "C:/stale/workspace", "DeskPC");
            assertEquals("C:/stale/workspace", ConfigManager.getHubWorkspace(ctx));

            ExoRemoteClient.DelegateResult res =
                    ExoRemoteClient.delegatePromptToExo(ctx, "整理今天待办", false);
            assertTrue("Expected accepted==true after 404 retry without workspaceDir, got: " + res.replyMarkdown,
                    res.accepted);
            assertEquals("", ConfigManager.getHubWorkspace(ctx));
            assertEquals(2, callCount.get());
            assertTrue(queries.get(0).contains("workspaceDir="));
            assertFalse(queries.get(1).contains("workspaceDir="));
        }
    }

    @Test
    public void companionReplyEndpointDeliversAuthorizedAsyncReply() throws Exception {
        final String[] captured = new String[7];
        final boolean[] capturedOk = {false};
        final int[] callCount = {0};
        MobileCompanionServer.ConfigBridge bridge = new MobileCompanionServer.ConfigBridge() {
            @Override public String getPairCode() { return "112233"; }
            @Override public String getHubToken() { return "tok_reply_push_323"; }
            @Override public void savePairing(String hubUrl, String hubToken, String desktopName) {}
            @Override public String getDeviceId() { return "dev_push"; }
            @Override public String getDeviceName() { return "PhonePush"; }
            @Override public JSONArray getCapabilities() { return new JSONArray(); }
            @Override public boolean isVirtualDisplayReady() { return false; }
            @Override public JSONObject executeMobileOp(String op, JSONObject params) { return new JSONObject(); }
            @Override public void onDesktopAsyncReply(
                    String requestId,
                    String mobileSessionId,
                    boolean ok,
                    String reply,
                    String model,
                    String tier,
                    String sessionScope,
                    String error
            ) {
                callCount[0]++;
                captured[0] = requestId;
                captured[1] = mobileSessionId;
                capturedOk[0] = ok;
                captured[2] = reply;
                captured[3] = model;
                captured[4] = tier;
                captured[5] = sessionScope;
                captured[6] = error;
            }
        };

        MobileCompanionServer server = new MobileCompanionServer(0, false, bridge);
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getPort();
            JSONObject payload = new JSONObject()
                    .put("requestId", "req-push-1")
                    .put("mobileSessionId", "s_mobile_1")
                    .put("ok", true)
                    .put("reply", "## 最终答复\n已完成整理")
                    .put("model", "gemini-2.5-pro")
                    .put("tier", "l3_main")
                    .put("sessionScope", "life")
                    .put("error", "");

            HttpResp unauth = httpCall("POST", base + "/companion/reply", null, payload.toString());
            assertEquals(401, unauth.code);
            assertEquals(0, callCount[0]);

            HttpResp authOk = httpCall("POST", base + "/companion/reply", "tok_reply_push_323", payload.toString());
            assertEquals(200, authOk.code);
            JSONObject respJson = new JSONObject(authOk.body);
            assertTrue(respJson.getBoolean("ok"));
            assertTrue(respJson.getBoolean("delivered"));

            assertEquals(1, callCount[0]);
            assertEquals("req-push-1", captured[0]);
            assertEquals("s_mobile_1", captured[1]);
            assertTrue(capturedOk[0]);
            assertEquals("## 最终答复\n已完成整理", captured[2]);
            assertEquals("gemini-2.5-pro", captured[3]);
            assertEquals("l3_main", captured[4]);
            assertEquals("life", captured[5]);
            assertEquals("", captured[6]);
        } finally {
            server.stop();
        }
    }

    @Test
    public void commandCoordinatorDeduplicatesPushAndPullDesktopReplies() throws Exception {
        Path tempDir = Files.createTempDirectory("shellmind-v323-dedup-");
        try {
            Context ctx = createInMemoryPrefsContext(tempDir.toFile());
            HarnessSessionStore.SessionMeta target =
                    HarnessSessionStore.createNewSession(ctx, "异步去重测试会话");
            HarnessSessionStore.updateStatus(ctx, target.id, HarnessSessionStore.STATUS_RUNNING, null);

            String reqId = "req-dedup-" + System.nanoTime();
            assertFalse(CommandCoordinator.isDesktopRequestDelivered(reqId));

            final AtomicInteger listenerCount = new AtomicInteger(0);
            final String[] listenerReply = {""};
            CommandCoordinator.registerDesktopReplyListener(reqId, (id, sid, ok, md, tag) -> {
                listenerCount.incrementAndGet();
                listenerReply[0] = md;
            });

            // First delivery (e.g. push)
            CommandCoordinator.onDesktopAsyncReply(
                    ctx, reqId, target.id, true, "这是唯一一次落盘的回答", "deepseek-r1", "l3_main", "life", "");
            assertTrue(CommandCoordinator.isDesktopRequestDelivered(reqId));

            // Duplicate delivery (e.g. pull)
            CommandCoordinator.onDesktopAsyncReply(
                    ctx, reqId, target.id, true, "重复推送应被幂等丢弃", "deepseek-r1", "l3_main", "life", "");

            List<HarnessSessionStore.TimelineEvent> events =
                    HarnessSessionStore.loadTimelineEvents(ctx, target.id);
            int assistantCount = 0;
            for (HarnessSessionStore.TimelineEvent ev : events) {
                if (HarnessSessionStore.TYPE_ASSISTANT.equals(ev.type)) {
                    assistantCount++;
                    assertEquals("这是唯一一次落盘的回答", ev.body);
                    assertEquals("ShellMind · 电脑独立大脑 · deepseek-r1", ev.title);
                }
            }
            assertEquals(1, assistantCount);
            assertEquals(1, listenerCount.get());
            assertEquals("这是唯一一次落盘的回答", listenerReply[0]);

            HarnessSessionStore.SessionMeta after = HarnessSessionStore.getSessionMeta(ctx, target.id);
            assertNotNull(after);
            assertEquals(HarnessSessionStore.STATUS_IDLE, after.status);
        } finally {
            try (Stream<Path> walk = Files.walk(tempDir)) {
                walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                });
            }
        }
    }

    @Test
    public void exoRemoteParsesPendingAndCleanFinalReply() throws Exception {
        Context ctx = createInMemoryPrefsContext();
        List<String> capturedRequests = java.util.Collections.synchronizedList(new ArrayList<>());
        AtomicInteger postSeq = new AtomicInteger(0);

        try (ServerSocket server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            Thread acceptThread = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket sock = server.accept()) {
                        sock.setSoTimeout(3000);
                        InputStream is = sock.getInputStream();
                        java.io.ByteArrayOutputStream hdrBuf = new java.io.ByteArrayOutputStream();
                        int prev3 = 0, prev2 = 0, prev1 = 0, b;
                        while ((b = is.read()) != -1) {
                            hdrBuf.write(b);
                            if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && b == '\n') {
                                break;
                            }
                            prev3 = prev2;
                            prev2 = prev1;
                            prev1 = b;
                        }
                        String rawHeaders = new String(hdrBuf.toByteArray(), StandardCharsets.US_ASCII);
                        String[] headerLines = rawHeaders.split("\\r\\n");
                        String requestLine = headerLines.length > 0 ? headerLines[0] : "";
                        if (requestLine.isEmpty()) continue;
                        int contentLen = 0;
                        for (int i = 1; i < headerLines.length; i++) {
                            String low = headerLines[i].toLowerCase(Locale.ROOT);
                            if (low.startsWith("content-length:")) {
                                contentLen = Integer.parseInt(headerLines[i].substring("content-length:".length()).trim());
                            }
                        }
                        String reqBody = "";
                        if (contentLen > 0) {
                            byte[] bodyBuf = new byte[contentLen];
                            int readTotal = 0;
                            while (readTotal < contentLen) {
                                int n = is.read(bodyBuf, readTotal, contentLen - readTotal);
                                if (n < 0) break;
                                readTotal += n;
                            }
                            reqBody = new String(bodyBuf, StandardCharsets.UTF_8);
                        }
                        capturedRequests.add(requestLine + "\n" + reqBody);

                        String respStr;
                        if (requestLine.startsWith("GET ") && requestLine.contains("/remote/replies")) {
                            respStr = new JSONObject()
                                    .put("ok", true)
                                    .put("status", "done")
                                    .put("item", new JSONObject()
                                            .put("requestId", "req-1")
                                            .put("mobileSessionId", "s_mob_9")
                                            .put("status", "done")
                                            .put("ok", true)
                                            .put("reply", "这是拉取到的完整 Markdown 回答")
                                            .put("model", "gemini-2.5-pro")
                                            .put("sessionScope", "life"))
                                    .toString();
                        } else {
                            int seq = postSeq.incrementAndGet();
                            if (seq == 1) {
                                respStr = new JSONObject()
                                        .put("ok", true)
                                        .put("pending", true)
                                        .put("requestId", "req-1")
                                        .put("sessionId", "desk-sess-1")
                                        .put("sessionScope", "life")
                                        .put("reply", "⏳ 电脑端正在处理中")
                                        .toString();
                            } else {
                                respStr = new JSONObject()
                                        .put("ok", true)
                                        .put("pending", false)
                                        .put("requestId", "req-2")
                                        .put("sessionId", "desk-sess-2")
                                        .put("sessionScope", "life")
                                        .put("model", "deepseek-r1")
                                        .put("reply", "干净直出的最终答案")
                                        .toString();
                            }
                        }

                        byte[] respBytes = respStr.getBytes(StandardCharsets.UTF_8);
                        OutputStream os = sock.getOutputStream();
                        String hdr = "HTTP/1.1 200 OK\r\n"
                                + "Content-Type: application/json; charset=UTF-8\r\n"
                                + "Content-Length: " + respBytes.length + "\r\n"
                                + "Connection: close\r\n\r\n";
                        os.write(hdr.getBytes(StandardCharsets.US_ASCII));
                        os.write(respBytes);
                        os.flush();
                    } catch (Throwable ignored) {
                        if (server.isClosed()) break;
                    }
                }
            }, "test-exo-async-loopback");
            acceptThread.setDaemon(true);
            acceptThread.start();

            String hubUrl = "http://127.0.0.1:" + server.getLocalPort() + "/api/workbench-v2";
            ConfigManager.saveHubConfig(ctx, hubUrl, "tok_v323_async", "", "DeskPC");

            ExoRemoteClient.DelegateResult pendingRes = ExoRemoteClient.delegatePromptToExo(
                    ctx, "帮我写周报", false, "s_mob_9", "周报会话");
            assertTrue(pendingRes.accepted);
            assertTrue(pendingRes.pending);
            assertEquals("req-1", pendingRes.requestId);
            assertEquals("desk-sess-1", pendingRes.desktopSessionId);
            assertEquals("life", pendingRes.desktopSessionScope);

            // Verify outgoing JSON carried requestId, mobileSessionId, mobileSessionTitle, waitMs=10000
            String firstReq = capturedRequests.get(0);
            String firstJsonStr = firstReq.substring(firstReq.indexOf('\n') + 1);
            JSONObject firstPayload = new JSONObject(firstJsonStr);
            assertFalse(firstPayload.optString("requestId", "").isEmpty());
            assertEquals("s_mob_9", firstPayload.getString("mobileSessionId"));
            assertEquals("周报会话", firstPayload.getString("mobileSessionTitle"));
            assertEquals(10000, firstPayload.getInt("waitMs"));

            JSONObject polled = ExoRemoteClient.fetchRemoteReply(ctx, "req-1");
            assertTrue(polled.optBoolean("ok", false));
            assertEquals("done", polled.optString("status", ""));
            assertEquals("这是拉取到的完整 Markdown 回答", polled.getJSONObject("item").getString("reply"));

            ExoRemoteClient.DelegateResult cleanRes = ExoRemoteClient.delegatePromptToExo(
                    ctx, "直接回答问题", false, "s_mob_9", "周报会话");
            assertTrue(cleanRes.accepted);
            assertFalse(cleanRes.pending);
            assertEquals("req-2", cleanRes.requestId);
            assertEquals("deepseek-r1", cleanRes.desktopModel);
            assertEquals("life", cleanRes.desktopSessionScope);
            assertEquals("干净直出的最终答案", cleanRes.replyMarkdown);
            assertFalse(cleanRes.replyMarkdown.contains("桌面外骨骼已接收"));
        }
    }

    @Test
    public void companionProgressEndpointDeliversStepAndBgIndicator() throws Exception {
        final int[] count = {0};
        final String[] captured = new String[4];
        final boolean[] capturedBg = {false};

        MobileCompanionServer.ConfigBridge bridge = new MobileCompanionServer.ConfigBridge() {
            @Override public String getPairCode() { return "112233"; }
            @Override public String getHubToken() { return "tok_progress_324"; }
            @Override public void savePairing(String hubUrl, String hubToken, String desktopName) {}
            @Override public String getDeviceId() { return "dev_prog"; }
            @Override public String getDeviceName() { return "PhoneProg"; }
            @Override public JSONArray getCapabilities() { return new JSONArray(); }
            @Override public boolean isVirtualDisplayReady() { return true; }
            @Override public JSONObject executeMobileOp(String op, JSONObject params) { return new JSONObject(); }
            @Override public void onDesktopProgress(
                    String requestId,
                    String mobileSessionId,
                    String stepText,
                    boolean backgroundAppActive,
                    String appName
            ) {
                count[0]++;
                captured[0] = requestId;
                captured[1] = mobileSessionId;
                captured[2] = stepText;
                capturedBg[0] = backgroundAppActive;
                captured[3] = appName;
            }
        };

        MobileCompanionServer server = new MobileCompanionServer(0, false, bridge);
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getPort();
            JSONObject payload = new JSONObject()
                    .put("requestId", "req-prog-1")
                    .put("mobileSessionId", "s_prog_1")
                    .put("stepText", "正在美团后台比价中…")
                    .put("backgroundAppActive", true)
                    .put("appName", "美团");

            HttpResp unauth = httpCall("POST", base + "/companion/progress", null, payload.toString());
            assertEquals(401, unauth.code);
            assertEquals(0, count[0]);

            HttpResp okResp = httpCall("POST", base + "/companion/progress", "tok_progress_324", payload.toString());
            assertEquals(200, okResp.code);
            JSONObject respJson = new JSONObject(okResp.body);
            assertTrue(respJson.getBoolean("ok"));

            assertEquals(1, count[0]);
            assertEquals("req-prog-1", captured[0]);
            assertEquals("s_prog_1", captured[1]);
            assertEquals("正在美团后台比价中…", captured[2]);
            assertTrue(capturedBg[0]);
            assertEquals("美团", captured[3]);
        } finally {
            server.stop();
        }
    }

    @Test
    public void escalationSanitizerDropsBoilerplateAckDrafts() {
        String original = "帮我找附近4.8分以上且能停车的火锅店";

        assertEquals(original, CommandCoordinator.buildEscalatedPrompt(original, null));
        assertEquals(original, CommandCoordinator.buildEscalatedPrompt(original, "   "));
        assertEquals(original, CommandCoordinator.buildEscalatedPrompt(original, "✅ 桌面外骨骼已接收指令：\nOK"));
        assertEquals(original, CommandCoordinator.buildEscalatedPrompt(original, "已把你的话转达给电脑端"));
        assertEquals(original, CommandCoordinator.buildEscalatedPrompt(original, "❌ 网络连接超时，请稍后重试"));
        assertEquals(original, CommandCoordinator.buildEscalatedPrompt(original, "⏳ 电脑端正在思考中…"));
        assertEquals(original, CommandCoordinator.buildEscalatedPrompt(original, "⚠ 暂时受阻：上次任务未完成"));

        String realDraft = "初步筛选出海底捞（人民广场店）和凑凑火锅，均支持地下停车场。";
        String escalatedWithDraft = CommandCoordinator.buildEscalatedPrompt(original, realDraft);
        assertTrue(escalatedWithDraft.contains("[机主原话]\n" + original));
        assertTrue(escalatedWithDraft.contains("[前序参考草稿（供主脑审视甄别）]\n" + realDraft));
    }

    @Test
    public void failureCardPersistenceAndRecoveryFlagsSerializeCleanly() throws Exception {
        Path tempDir = Files.createTempDirectory("shellmind-v324-failure-");
        try {
            File rootDir = tempDir.toFile();
            HarnessSessionStore.SessionMeta session =
                    HarnessSessionStore.createNewSession(rootDir, "恢复卡片持久化测试");

            assertEquals(0, HarnessSessionStore.getTimelineCount(rootDir, session.id));
            assertEquals(0L, HarnessSessionStore.getLastEventTs(rootDir, session.id));

            HarnessSessionStore.FailureMeta meta = new HarnessSessionStore.FailureMeta(
                    "handoff_human",
                    "第 3 步：打开淘宝搜索商品",
                    "遇到登录滑块验证，需本人顺手完成验证",
                    "帮我查淘宝上这款降噪耳机的最低到手价",
                    "com.taobao.taobao",
                    "apr-991",
                    "req-fail-324"
            );
            HarnessSessionStore.appendFailureCardEvent(rootDir, session.id, meta);

            assertEquals(1, HarnessSessionStore.getTimelineCount(rootDir, session.id));
            assertTrue(HarnessSessionStore.getLastEventTs(rootDir, session.id) > 0L);

            List<HarnessSessionStore.TimelineEvent> loaded =
                    HarnessSessionStore.loadTimelineEvents(rootDir, session.id);
            assertEquals(1, loaded.size());
            HarnessSessionStore.TimelineEvent ev = loaded.get(0);
            assertEquals(HarnessSessionStore.TYPE_FAILURE_CARD, ev.type);
            assertFalse(ev.ok);

            HarnessSessionStore.FailureMeta restored = ev.getFailureMeta();
            assertNotNull(restored);
            assertEquals("handoff_human", restored.failureKind);
            assertEquals("第 3 步：打开淘宝搜索商品", restored.stepReached);
            assertEquals("遇到登录滑块验证，需本人顺手完成验证", restored.humanReason);
            assertEquals("帮我查淘宝上这款降噪耳机的最低到手价", restored.originalPrompt);
            assertEquals("com.taobao.taobao", restored.handoffPackage);
            assertEquals("apr-991", restored.approvalId);
            assertEquals("req-fail-324", restored.requestId);

            ExoRemoteClient.DelegateOptions defaultOpts = new ExoRemoteClient.DelegateOptions();
            JSONObject plainPayload = ExoRemoteClient.buildContractV2CommandPayload(
                    "测试命令", "life", "auto", false, false, "idem-1", false,
                    "req-1", session.id, "会话", 10000, defaultOpts);
            assertFalse(plainPayload.has("preferFallbackFlash"));
            assertFalse(plainPayload.has("skipMobileTools"));
            assertFalse(plainPayload.has("userApprovedOnce"));
            assertFalse(plainPayload.has("resumeAfterHandoff"));

            ExoRemoteClient.DelegateOptions recoveryOpts = new ExoRemoteClient.DelegateOptions();
            recoveryOpts.preferFallbackFlash = true;
            recoveryOpts.skipMobileTools = true;
            recoveryOpts.userApprovedOnce = true;
            recoveryOpts.resumeAfterHandoff = true;
            JSONObject recoveryPayload = ExoRemoteClient.buildContractV2CommandPayload(
                    "测试恢复", "life", "flash", false, false, "idem-2", false,
                    "req-2", session.id, "会话", 10000, recoveryOpts);
            assertTrue(recoveryPayload.getBoolean("preferFallbackFlash"));
            assertTrue(recoveryPayload.getBoolean("skipMobileTools"));
            assertTrue(recoveryPayload.getBoolean("userApprovedOnce"));
            assertTrue(recoveryPayload.getBoolean("resumeAfterHandoff"));
        } finally {
            try (Stream<Path> walk = Files.walk(tempDir)) {
                walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                });
            }
        }
    }

    private static Context createInMemoryPrefsContext() {
        return createInMemoryPrefsContext(null);
    }

    private static Context createInMemoryPrefsContext(final File filesDir) {
        final Map<String, Object> store = new ConcurrentHashMap<>();
        final SharedPreferences sp = (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getString".equals(name)) {
                        Object v = store.get(args[0]);
                        return v instanceof String ? (String) v : (String) args[1];
                    } else if ("getBoolean".equals(name)) {
                        Object v = store.get(args[0]);
                        return v instanceof Boolean ? (Boolean) v : (Boolean) args[1];
                    } else if ("getInt".equals(name)) {
                        Object v = store.get(args[0]);
                        return v instanceof Integer ? (Integer) v : (Integer) args[1];
                    } else if ("getLong".equals(name)) {
                        Object v = store.get(args[0]);
                        return v instanceof Long ? (Long) v : (Long) args[1];
                    } else if ("getFloat".equals(name)) {
                        Object v = store.get(args[0]);
                        return v instanceof Float ? (Float) v : (Float) args[1];
                    } else if ("getStringSet".equals(name)) {
                        Object v = store.get(args[0]);
                        return v instanceof Set ? (Set<?>) v : (Set<?>) args[1];
                    } else if ("contains".equals(name)) {
                        return store.containsKey(args[0]);
                    } else if ("getAll".equals(name)) {
                        return new HashMap<>(store);
                    } else if ("edit".equals(name)) {
                        final Map<String, Object> pending = new HashMap<>();
                        final Set<String> removals = new HashSet<>();
                        final boolean[] clearFlag = {false};
                        return Proxy.newProxyInstance(
                                SharedPreferences.Editor.class.getClassLoader(),
                                new Class<?>[]{SharedPreferences.Editor.class},
                                (ep, em, ea) -> {
                                    String en = em.getName();
                                    if ("putString".equals(en) || "putBoolean".equals(en)
                                            || "putInt".equals(en) || "putLong".equals(en)
                                            || "putFloat".equals(en) || "putStringSet".equals(en)) {
                                        if (ea[1] == null) {
                                            removals.add((String) ea[0]);
                                            pending.remove(ea[0]);
                                        } else {
                                            pending.put((String) ea[0], ea[1]);
                                            removals.remove(ea[0]);
                                        }
                                        return ep;
                                    } else if ("remove".equals(en)) {
                                        removals.add((String) ea[0]);
                                        pending.remove(ea[0]);
                                        return ep;
                                    } else if ("clear".equals(en)) {
                                        clearFlag[0] = true;
                                        pending.clear();
                                        removals.clear();
                                        return ep;
                                    } else if ("apply".equals(en) || "commit".equals(en)) {
                                        if (clearFlag[0]) store.clear();
                                        for (String r : removals) store.remove(r);
                                        store.putAll(pending);
                                        return "commit".equals(en) ? Boolean.TRUE : null;
                                    }
                                    return null;
                                });
                    }
                    return null;
                });
        return new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public SharedPreferences getSharedPreferences(String name, int mode) {
                return sp;
            }

            @Override
            public File getFilesDir() {
                return filesDir != null ? filesDir : super.getFilesDir();
            }
        };
    }

    private static final class HttpResp {
        final int code;
        final String body;
        HttpResp(int code, String body) { this.code = code; this.body = body; }
    }

    private static HttpResp httpCall(String method, String urlStr, String bearer, String body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(2000);
            conn.setReadTimeout(4000);
            if (bearer != null && !bearer.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + bearer);
            }
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            InputStream is = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
            }
            return new HttpResp(code, sb.toString());
        } finally {
            conn.disconnect();
        }
    }
}
