package io.github.shellmind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

/**
 * Pure-JVM unit test suite covering security validators, escaping, URI/FTS query builders,
 * NLU matching/polarity tags, OpenAI request bridging, origin isolation, and theme parsing.
 */
public class ShellMindCoreTest {

    @Test
    public void privilegeValidatorsAndEscaping() {
        assertEquals("'hello'", PrivilegeExecutor.shQuote("hello"));
        assertEquals("'a'\"'\"'b'", PrivilegeExecutor.shQuote("a'b"));
        assertEquals("''", PrivilegeExecutor.shQuote(null));

        assertTrue(PrivilegeExecutor.isValidSettingKey("peak_refresh_rate"));
        assertTrue(PrivilegeExecutor.isValidSettingKey("adb_wifi_enabled"));
        assertFalse(PrivilegeExecutor.isValidSettingKey("a; rm -rf /"));
        assertFalse(PrivilegeExecutor.isValidSettingKey(""));

        assertTrue(PrivilegeExecutor.isValidPackageOrComponent("com.example.app/.MainActivity$Inner"));
        assertFalse(PrivilegeExecutor.isValidPackageOrComponent("com.example..bad"));
        assertFalse(PrivilegeExecutor.isValidPackageOrComponent("com.example;id"));

        assertEquals("abc", PrivilegeExecutor.unwrapSingleOrDoubleQuotes("\"abc\""));
        assertEquals("abc", PrivilegeExecutor.unwrapSingleOrDoubleQuotes("'abc'"));
        assertEquals("abc", PrivilegeExecutor.unwrapSingleOrDoubleQuotes("abc"));
    }

    @Test
    public void jdSearchUriEncodesQuotesSafely() throws Exception {
        String uri = FastNluEngine.buildJdSearchUri("15\"笔记本");
        assertTrue(uri.startsWith("openapp.jdmobile://virtual?params="));
        String encodedParams = uri.substring("openapp.jdmobile://virtual?params=".length());
        String decodedJson = URLDecoder.decode(encodedParams, StandardCharsets.UTF_8.name());
        JSONObject obj = new JSONObject(decodedJson);
        assertEquals("search", obj.getString("des"));
        assertEquals("15\"笔记本", obj.getString("keyWord"));
    }

    @Test
    public void resolveAppMatchPrefersExactBeforeContains() {
        Map<String, String> installed = new LinkedHashMap<>();
        installed.put("企业微信", "com.tencent.wework");
        installed.put("微信", "com.tencent.mm");

        Map.Entry<String, String> exact = FastNluEngine.resolveAppMatch(installed, "微信");
        assertNotNull(exact);
        assertEquals("com.tencent.mm", exact.getValue());

        Map.Entry<String, String> sub = FastNluEngine.resolveAppMatch(installed, "企业");
        assertNotNull(sub);
        assertEquals("com.tencent.wework", sub.getValue());

        assertNull(FastNluEngine.resolveAppMatch(installed, "不存在的应用"));
    }

    @Test
    public void nluScanTagsHandlesPlainShieldAndDoctor() {
        Set<String> offShield = FastNluEngine.scanTags("关闭防检测隐身模式");
        assertTrue(offShield.contains("ACT_OFF"));
        assertTrue(offShield.contains("SHIELD"));

        Set<String> doctor = FastNluEngine.scanTags("一键体检");
        assertTrue(doctor.contains("DOCTOR"));
    }

    @Test
    public void stockAssistantAtomicCompiler() {
        assertEquals("蓝牙打开", StockAssistantScaffold.compileAtomicCommand("帮我把蓝牙打开"));
        assertEquals("打开勿扰模式", StockAssistantScaffold.compileAtomicCommand("请帮我打开勿扰模式一下吧"));
    }

    @Test
    public void dualMemoryFtsPrefixSanitizesOperators() {
        assertEquals("\"wifi\"", "\"wifi\""); // sanity
        assertEquals("\"wifi hack  OR\"*", DualMemoryVault.buildFtsPrefixQuery("wifi \"hack\" * OR"));
        assertEquals("", DualMemoryVault.buildFtsPrefixQuery("   \"\"**  "));
    }

    @Test
    public void modelProfileSameOriginIsolation() {
        assertTrue(ModelProfileManager.isSameOrigin(
                "https://api.example.com:443/v1",
                "https://API.EXAMPLE.COM/v2/chat"));
        assertFalse(ModelProfileManager.isSameOrigin(
                "https://api.example.com/v1",
                "https://other.example.com/v1"));
        assertFalse(ModelProfileManager.isSameOrigin(
                "https://api.example.com/v1",
                "http://api.example.com/v1"));
        assertFalse(ModelProfileManager.isSameOrigin(
                "https://api.example.com:8443/v1",
                "https://api.example.com/v1"));
    }

    @Test
    public void openAiRequestBridgeOmitsEmptyToolsAndTracksToolCallIds() throws Exception {
        JSONArray history = new JSONArray();
        history.put(new JSONObject().put("role", "user")
                .put("parts", new JSONArray().put(new JSONObject().put("text", "hi"))));
        // Thought-only assistant turn should be skipped cleanly
        history.put(new JSONObject().put("role", "model")
                .put("parts", new JSONArray().put(new JSONObject().put("text", "thinking").put("thought", true))));
        // Tool call + empty id response aligned via pending queue
        history.put(new JSONObject().put("role", "model")
                .put("parts", new JSONArray().put(new JSONObject().put("functionCall", new JSONObject()
                        .put("id", "call_abc")
                        .put("name", "run_shell")
                        .put("args", new JSONObject().put("command", "id"))))));
        history.put(new JSONObject().put("role", "user")
                .put("parts", new JSONArray().put(new JSONObject().put("functionResponse", new JSONObject()
                        .put("name", "run_shell")
                        .put("response", new JSONObject().put("output", "uid=2000"))))));

        JSONObject body = AiRouterClient.buildOpenAiRequestBody("gpt-test", "sys", history, new JSONArray());
        assertFalse("Empty tools array must be omitted", body.has("tools"));

        JSONArray msgs = body.getJSONArray("messages");
        // system + user("hi") + assistant(tool_calls) + tool(tool_call_id="call_abc") = 4
        assertEquals(4, msgs.length());
        assertEquals("call_abc", msgs.getJSONObject(3).getString("tool_call_id"));
    }

    @Test
    public void themeManagerIgnoresJsonNullAndInvalidHex() throws Exception {
        ThemeManager base = ThemeManager.fromPreset(0);
        JSONObject patch = new JSONObject()
                .put("name", JSONObject.NULL)
                .put("accent", JSONObject.NULL)
                .put("bg", "not-a-color")
                .put("card", "1a2b3c");
        ThemeManager updated = ThemeManager.fromJson(patch, base);
        assertEquals(base.name, updated.name);
        assertEquals(base.accent, updated.accent);
        assertEquals(base.bg, updated.bg);
        assertEquals("#1A2B3C", updated.card);
    }

    @Test
    public void accessibilityGuardAndAdSkipClassification() {
        assertEquals("payment_blocked", ShellMindAccessibilityService.classifyGuardState(true, "普通文本"));
        assertEquals("payment_blocked", ShellMindAccessibilityService.classifyGuardState(false, "请输入支付密码"));
        assertEquals("normal", ShellMindAccessibilityService.classifyGuardState(false, "立即支付 ¥199"));
        assertTrue(ShellMindAccessibilityService.isPaymentConfirmText("立即支付 ¥199"));
        assertEquals("normal", ShellMindAccessibilityService.classifyGuardState(false, "请完成拖动滑块验证"));
        assertTrue(ShellMindAccessibilityService.isCaptchaOrLoginText("请完成拖动滑块验证"));
        assertEquals("normal", ShellMindAccessibilityService.classifyGuardState(false, "酒店房型价格详情"));

        assertTrue(ShellMindAccessibilityService.isAdSkipCandidate("跳过 3s", "", "", true));
        assertTrue(ShellMindAccessibilityService.isAdSkipCandidate("", "", "splash_ad_close", true));
        assertFalse(ShellMindAccessibilityService.isAdSkipCandidate("立即预订", "", "btn_book", true));
    }

    @Test
    public void wirelessDiscoveryAndContractV2Helpers() throws Exception {
        String procArp = "IP address       HW type     Flags       HW address            Mask     Device\n"
                + "192.168.43.105   0x1         0x2         aa:bb:cc:dd:ee:ff     *        ap0\n"
                + "192.168.43.200   0x1         0x0         00:00:00:00:00:00     *        ap0\n";
        String ipNeigh = "192.168.1.25 dev wlan0 lladdr 11:22:33:44:55:66 REACHABLE\n"
                + "192.168.1.99 dev wlan0 FAILED\n";
        List<String> ips = LubanRemoteClient.parseNeighborIpsFromArpAndIpNeigh(procArp, ipNeigh);
        assertEquals(2, ips.size());
        assertTrue(ips.contains("192.168.43.105"));
        assertTrue(ips.contains("192.168.1.25"));

        assertTrue(LubanRemoteClient.isPrivateLanOrLoopbackHost("192.168.43.105"));
        assertTrue(LubanRemoteClient.isPrivateLanOrLoopbackHost("10.0.0.8"));
        assertTrue(LubanRemoteClient.isPrivateLanOrLoopbackHost("172.20.1.2"));
        assertFalse(LubanRemoteClient.isPrivateLanOrLoopbackHost("8.8.8.8"));

        JSONObject cmd = LubanRemoteClient.buildContractV2CommandPayload(
                "对比温泉价格", "life", "l3_main", true, true, "k1");
        assertEquals(2, cmd.getInt("contractVersion"));
        assertEquals("life", cmd.getString("contextMode"));
        assertEquals("l3_main", cmd.getString("tier"));
        assertTrue(cmd.getBoolean("escalateToMainBrain"));
        assertTrue(cmd.getBoolean("stripL1DraftAdvice"));
    }

    @Test
    public void appRecipeVaultSanitizationAndValidation() throws Exception {
        assertEquals("com.sankuai.meituan", AppRecipeVault.sanitizeRecipeKey(" com.Sankuai.Meituan "));
        assertEquals("", AppRecipeVault.sanitizeRecipeKey("../bad"));

        assertNull(AppRecipeVault.parseAndValidateRecipe(new JSONObject().put("pkg", "bad;cmd")));
        JSONObject valid = AppRecipeVault.parseAndValidateRecipe(
                new JSONObject().put("pkg", "com.example.travel").put("appName", "TravelApp"));
        assertNotNull(valid);
        assertEquals("com.example.travel", valid.getString("pkg"));
        assertTrue(valid.has("dismissHints"));
    }

    @Test
    public void lubanJointContractV2WireSeamAlignment() throws Exception {
        assertEquals("http://192.168.1.8:8952/api/workbench-v2",
                LubanRemoteClient.normalizeLubanBaseUrl("http://192.168.1.8:8952/api/workbench-v2/remote/"));
        assertEquals("http://10.0.0.2:8952/api/workbench-v2",
                LubanRemoteClient.normalizeLubanBaseUrl("http://10.0.0.2:8952/api/workbench-v2/remote"));
        assertEquals("auto", LubanRemoteClient.inferRequestedTier("帮我去美团查价格", false));
        assertEquals("l3_main", LubanRemoteClient.inferRequestedTier("查房态", true));
        assertEquals("auto", LubanRemoteClient.inferRequestedTier("今天天气怎么样", false));

        JSONObject v2Payload = LubanRemoteClient.buildContractV2CommandPayload(
                "去美团后台查价格", "life", "errand_no_qa", false, false, "k1");
        assertEquals(2, v2Payload.getInt("contractVersion"));
        assertEquals("errand_no_qa", v2Payload.getString("tier"));
        assertEquals("life", v2Payload.getString("contextMode"));

        assertEquals("com.example.meituan", BgVirtualDisplayManager.firstNonEmptyArg(
                new JSONObject().put("packageName", "com.example.meituan"),
                "pkg", "package", "packageName"));
        assertEquals("recipe_hot_spring", BgVirtualDisplayManager.firstNonEmptyArg(
                new JSONObject().put("pkg", "").put("recipeId", "recipe_hot_spring"),
                "pkg", "package", "packageName", "recipeId"));
    }

    @Test
    public void cleanShieldRestoreNluRouting() {
        Set<String> offShield = FastNluEngine.scanTags("关闭防检测隐身模式");
        assertTrue(offShield.contains("SHIELD"));
        assertTrue(offShield.contains("ACT_OFF"));

        assertTrue(FastNluEngine.scanTags("退出隐身模式").contains("RESTORE_DEV"));
        assertTrue(FastNluEngine.scanTags("恢复开发者选项").contains("RESTORE_DEV"));
        assertTrue(FastNluEngine.scanTags("打开USB调试").contains("RESTORE_DEV"));
    }

    @Test
    public void fastNluDoesNotHijackQuestionsOrLookups() {
        assertTrue(FastNluEngine.shouldBypassLocalReflex("为什么开启防检测隐身模式后连不上电脑？"));
        assertTrue(FastNluEngine.shouldBypassLocalReflex("抖音怎么设置默认静音？"));
        assertTrue(FastNluEngine.shouldBypassLocalReflex("去美团查一下温泉今晚多少钱"));
        assertTrue(FastNluEngine.shouldBypassLocalReflex("帮我看看 https://xhslink.com/o/1Y8Nd8iSlVT"));
        assertFalse(FastNluEngine.shouldBypassLocalReflex("退出隐身模式"));
        assertTrue(FastNluEngine.scanTags("退出隐身模式").contains("RESTORE_DEV"));

        // Portal search only matches explicit foreground commands without lookup/price words
        assertNull(FastNluEngine.matchForegroundPortalSearch("去美团查一下温泉今晚多少钱"));
        assertNull(FastNluEngine.matchForegroundPortalSearch("美团搜温泉"));
        String[] explicit = FastNluEngine.matchForegroundPortalSearch("打开美团搜索温泉");
        assertNotNull(explicit);
        assertEquals("美团", explicit[0]);
        assertEquals("温泉", explicit[1]);

        // Long-term preference statements must not be swallowed into 24h PocketLedger
        assertTrue(FastNluEngine.isLongTermPreferenceStatement("记一下以后我不喜欢住一楼"));
        assertFalse(FastNluEngine.isLongTermPreferenceStatement("记一下取件码 5-2-1088"));

        // Learned route matching must be anchored (no substring hijack)
        assertTrue(FastNluEngine.isLearnedRouteMatch("打开支付宝乘车码", "支付宝乘车码"));
        assertFalse(FastNluEngine.isLearnedRouteMatch("为什么支付宝乘车码打不开", "支付宝乘车码"));
    }

    @Test
    public void shareLinkExtractorAndHtmlSummary() {
        String extracted = ShareLinkResolver.extractFirstUrl("推荐 https://xhslink.com/o/1Y8Nd8iSlVT 【小红书】");
        assertEquals("https://xhslink.com/o/1Y8Nd8iSlVT", extracted);

        String punctStripped = ShareLinkResolver.extractFirstUrl("看这个链接：https://v.douyin.com/abc123/，超划算！");
        assertEquals("https://v.douyin.com/abc123/", punctStripped);

        String sampleHtml = "<html><head><title>温泉攻略 - 小红书</title>"
                + "<meta property=\"og:description\" content=\"周末泡温泉人均198\"/></head>"
                + "<body><style>.x{color:red}</style><script>window.__STATE__={\"price\":\"198元\"};</script>"
                + "<p>环境很好，支持免费停车</p></body></html>";
        JSONObject parsed = ShareLinkResolver.parseHtmlSummary(sampleHtml);
        assertEquals("温泉攻略 - 小红书", parsed.optString("title"));
        assertEquals("周末泡温泉人均198", parsed.optString("description"));
        assertTrue(parsed.optString("snippet").contains("环境很好，支持免费停车"));
        assertFalse(parsed.optString("snippet").contains("color:red"));
    }

    @Test
    public void lubanVirtualLanHostsAndTier() {
        assertTrue(LubanRemoteClient.isLocalOrVirtualLanHost("192.168.70.22"));
        assertTrue(LubanRemoteClient.isLocalOrVirtualLanHost("26.26.26.1"));
        assertTrue(LubanRemoteClient.isLocalOrVirtualLanHost("100.88.1.5"));
        assertTrue(LubanRemoteClient.isLocalOrVirtualLanHost("my-pc.local"));
        assertFalse(LubanRemoteClient.isLocalOrVirtualLanHost("8.8.8.8"));
        assertEquals("auto", LubanRemoteClient.inferRequestedTier("分析美团财报", false));
    }

    @Test
    public void paymentConfirmTextRedLine() {
        assertTrue(ShellMindAccessibilityService.isPaymentConfirmText("立即支付"));
        assertTrue(ShellMindAccessibilityService.isPaymentConfirmText("确认付款"));
        assertFalse(ShellMindAccessibilityService.isPaymentConfirmText("查看详情"));
        assertFalse(ShellMindAccessibilityService.isPaymentConfirmText("领券减20"));
    }

    @Test
    public void pickupCodeExtractionIgnoresPromoVip() {
        assertNull(ShellMindNotificationService.extractPickupCode("凭券立减 VIP888"));
        assertEquals("5-2-1088", ShellMindNotificationService.extractPickupCode("您的包裹已到驿站，取件码 5-2-1088 请及时领取"));
    }

    @Test
    public void bgScaffoldAliasesDigestAndFlatArgs() throws Exception {
        assertEquals("bg_search", BgVirtualDisplayManager.normalizeOp("search"));
        assertEquals("bg_open", BgVirtualDisplayManager.normalizeOp("open"));
        assertEquals("bg_act_batch", BgVirtualDisplayManager.normalizeOp("act"));
        assertEquals("bg_handoff_human", BgVirtualDisplayManager.normalizeOp("handoff_human"));
        assertEquals("com.sankuai.meituan", BgVirtualDisplayManager.resolveAliasCandidate("美团"));
        assertEquals("com.xingin.xhs", BgVirtualDisplayManager.resolveAliasCandidate("小红书"));

        assertEquals("imeituan://www.meituan.com/search?q=%E6%B8%A9%E6%B3%89",
                AppRecipeVault.renderEntryUri("imeituan://www.meituan.com/search?q={query}", "温泉"));

        JSONObject snap = new JSONObject().put("nodes", new JSONArray()
                .put(new JSONObject().put("text", "温泉酒店").put("click", true).put("cx", 200).put("cy", 300))
                .put(new JSONObject().put("text", "温泉酒店").put("click", true).put("cx", 200).put("cy", 300))
                .put(new JSONObject().put("text", "").put("id", "search_box").put("edit", true).put("cx", 360).put("cy", 120)));
        JSONArray digest = BgVirtualDisplayManager.buildCompactPageDigest(snap);
        assertEquals(2, digest.length());
        assertTrue(digest.getString(0).contains("温泉酒店 [可点] [200,300]"));
        assertTrue(digest.getString(1).contains("输入框(search_box) [输入] [360,120]"));

        JSONArray flatSteps = BgVirtualDisplayManager.resolveActionSteps(new JSONObject()
                .put("click_text", "筛选")
                .put("key_action", "scroll_down"));
        assertEquals(2, flatSteps.length());
        assertEquals("click_text", flatSteps.getJSONObject(0).getString("op"));
        assertEquals("swipe", flatSteps.getJSONObject(1).getString("op"));

        JSONObject merged = CommandCoordinator.mergeBgSessionArgs(new JSONObject()
                .put("op", "search")
                .put("args_json", "{\"query\":\"旧词\"}")
                .put("app", "美团")
                .put("query", "温泉"));
        assertEquals("美团", merged.getString("app"));
        assertEquals("温泉", merged.getString("query"));

        JSONObject mergedCfg = CommandCoordinator.mergeConfigPatchArgs(new JSONObject()
                .put("tts_mode", "OFF")
                .put("luban_tier", "l1_web")
                .put("patch", new JSONObject().put("haptic_enabled", false)));
        assertEquals("OFF", mergedCfg.getString("tts_mode"));
        assertEquals("l1_web", mergedCfg.getString("luban_tier"));
        assertFalse(mergedCfg.getBoolean("haptic_enabled"));

        JSONObject unknownTool = new JSONObject(CommandCoordinator.buildUnknownToolJson("bad_tool_xyz"));
        assertFalse(unknownTool.getBoolean("ok"));
        assertEquals("unknown_tool", unknownTool.getString("error"));
        assertTrue(unknownTool.getString("message").contains("bad_tool_xyz"));
    }

    @Test
    public void harnessSessionStoreLifecycleAndIsolation() throws Exception {
        File tmpRoot = Files.createTempDirectory("sm_harness_test").toFile();
        try {
            HarnessSessionStore.SessionMeta def = HarnessSessionStore.ensureActiveSession(tmpRoot);
            assertNotNull(def);
            assertEquals(HarnessSessionStore.DEFAULT_SESSION_TITLE, def.title);

            // Auto-title from first user turn
            HarnessSessionStore.appendTimelineEvent(
                    tmpRoot, def.id, HarnessSessionStore.TYPE_USER, "我", "帮我对比一下杭州西湖附近酒店价格", true, null);
            HarnessSessionStore.appendTimelineEvent(
                    tmpRoot, def.id, HarnessSessionStore.TYPE_THOUGHT, "思考", "先在后台副屏打开美团查询", true, null);
            HarnessSessionStore.appendTimelineEvent(
                    tmpRoot, def.id, HarnessSessionStore.TYPE_TOOL, "bg_app_session", "ok", true, null);
            HarnessSessionStore.appendTimelineEvent(
                    tmpRoot, def.id, HarnessSessionStore.TYPE_ASSISTANT, "助手", "已找到三家候选酒店。", true, null);
            JSONObject cp = new JSONObject().put("pkg", "com.sankuai.meituan").put("reason", "请完成登录");
            HarnessSessionStore.appendTimelineEvent(
                    tmpRoot, def.id, HarnessSessionStore.TYPE_CHECKPOINT, "断点", "等待机主处理", true, cp);

            List<HarnessSessionStore.SessionMeta> list1 = HarnessSessionStore.listSessions(tmpRoot);
            assertEquals(1, list1.size());
            assertTrue(list1.get(0).title.startsWith("帮我对比一下杭州西湖附近酒店"));

            List<HarnessSessionStore.TimelineEvent> events = HarnessSessionStore.loadTimelineEvents(tmpRoot, def.id);
            assertEquals(5, events.size());
            assertEquals(HarnessSessionStore.TYPE_USER, events.get(0).type);
            assertEquals(HarnessSessionStore.TYPE_THOUGHT, events.get(1).type);
            assertEquals(HarnessSessionStore.TYPE_TOOL, events.get(2).type);
            assertEquals(HarnessSessionStore.TYPE_ASSISTANT, events.get(3).type);
            assertEquals(HarnessSessionStore.TYPE_CHECKPOINT, events.get(4).type);
            assertNotNull(events.get(4).checkpoint);
            assertEquals("com.sankuai.meituan", events.get(4).checkpoint.getString("pkg"));

            // Scrub >256-char base64 inlineData when persisting llm_history.json
            StringBuilder bigB64 = new StringBuilder();
            for (int i = 0; i < 320; i++) bigB64.append('A');
            JSONArray hist = new JSONArray();
            hist.put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                    .put(new JSONObject().put("text", "看图"))
                    .put(new JSONObject().put("inlineData", new JSONObject()
                            .put("mimeType", "image/jpeg")
                            .put("data", bigB64.toString())))));
            hist.put(new JSONObject().put("role", "model").put("parts", new JSONArray()
                    .put(new JSONObject().put("text", "收到"))));
            hist.put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                    .put(new JSONObject().put("text", "第二轮"))));
            hist.put(new JSONObject().put("role", "model").put("parts", new JSONArray()
                    .put(new JSONObject().put("text", "第二轮回复"))));
            HarnessSessionStore.saveLlmHistory(tmpRoot, def.id, hist);

            JSONArray loadedHist = HarnessSessionStore.loadLlmHistory(tmpRoot, def.id);
            assertEquals(4, loadedHist.length());
            JSONArray scrubbedParts = loadedHist.getJSONObject(0).getJSONArray("parts");
            assertEquals(HarnessSessionStore.ARCHIVED_MEDIA_PLACEHOLDER,
                    scrubbedParts.getJSONObject(1).getString("text"));
            assertFalse(scrubbedParts.getJSONObject(1).has("inlineData"));

            // Switch between 2 sessions without cross-talk
            HarnessSessionStore.SessionMeta s2 = HarnessSessionStore.createNewSession(tmpRoot, "旅行规划");
            assertNotNull(s2);
            assertNotEquals(def.id, s2.id);
            HarnessSessionStore.appendTimelineEvent(
                    tmpRoot, s2.id, HarnessSessionStore.TYPE_USER, "我", "查一下周末天气", true, null);
            assertEquals(1, HarnessSessionStore.loadTimelineEvents(tmpRoot, s2.id).size());
            assertEquals(5, HarnessSessionStore.loadTimelineEvents(tmpRoot, def.id).size());

            HarnessSessionStore.SessionMeta switched = HarnessSessionStore.switchSession(tmpRoot, def.id);
            assertNotNull(switched);
            assertEquals(def.id, switched.id);

            // Rename, compact, and delete
            assertTrue(HarnessSessionStore.renameSession(tmpRoot, s2.id, "周末天气专席"));
            boolean foundRenamed = false;
            for (HarnessSessionStore.SessionMeta m : HarnessSessionStore.listSessions(tmpRoot)) {
                if (s2.id.equals(m.id) && "周末天气专席".equals(m.title)) foundRenamed = true;
            }
            assertTrue(foundRenamed);

            int removed = HarnessSessionStore.compactLlmHistory(tmpRoot, def.id, 2);
            assertEquals(2, removed);
            JSONArray afterCompact = HarnessSessionStore.loadLlmHistory(tmpRoot, def.id);
            // 2 synthetic summary turns + 2 kept turns = 4
            assertEquals(4, afterCompact.length());
            assertEquals("user", afterCompact.getJSONObject(0).getString("role"));
            assertTrue(afterCompact.getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text")
                    .startsWith("[前序会话归档摘要]"));
            assertEquals("model", afterCompact.getJSONObject(1).getString("role"));
            assertEquals("user", afterCompact.getJSONObject(2).getString("role"));
            assertEquals("第二轮", afterCompact.getJSONObject(2).getJSONArray("parts").getJSONObject(0).getString("text"));

            String exportedMd = HarnessSessionStore.exportSessionMarkdown(tmpRoot, def.id);
            assertTrue(exportedMd.contains("# "));
            assertTrue(exportedMd.contains("帮我对比一下杭州西湖附近酒店价格"));
            assertTrue(exportedMd.contains("已找到三家候选酒店。"));
            assertTrue(exportedMd.contains("com.sankuai.meituan"));

            HarnessSessionStore.SessionMeta afterDel = HarnessSessionStore.deleteSession(tmpRoot, s2.id);
            assertNotNull(afterDel);
            assertEquals(1, HarnessSessionStore.listSessions(tmpRoot).size());
            assertFalse(new File(tmpRoot, s2.id).exists());
        } finally {
            deleteDirRecursively(tmpRoot);
        }
    }

    private static void deleteDirRecursively(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteDirRecursively(c);
            }
        }
        f.delete();
    }

    @Test
    public void virtualDisplayFlagTiersPreferPublicBeforePrivate() {
        int[] tiers = ShellUserService.getVirtualDisplayFlagTiers();
        assertTrue(tiers.length >= 6);
        int idxClean1 = -1, idxClean2 = -1, idxClean3 = -1, idxPrivate = -1;
        for (int i = 0; i < tiers.length; i++) {
            int f = tiers[i];
            if (f == (1 | 8 | 256)) idxClean1 = i;
            if (f == (1 | 8)) idxClean2 = i;
            if (f == 1) idxClean3 = i;
            if ((f & 1) == 0) {
                if (idxPrivate == -1) idxPrivate = i;
            }
        }
        assertTrue("Clean public tier (1|8|256) must exist", idxClean1 >= 0);
        assertTrue("Universal public tier (1|8) must exist", idxClean2 >= 0);
        assertTrue("Minimal public tier (1) must exist", idxClean3 >= 0);
        assertTrue("Private fallback (8|256) must be last", idxPrivate == tiers.length - 1);
        assertTrue(idxClean1 < idxPrivate);
        assertTrue(idxClean2 < idxPrivate);
        assertTrue(idxClean3 < idxPrivate);
    }

    @Test
    public void fastNluBypassesSingleCharLookupCuesAndLooseShortcuts() {
        assertTrue(FastNluEngine.shouldBypassLocalReflex("查美团酒店"));
        assertTrue(FastNluEngine.shouldBypassLocalReflex("美团搜温泉"));
        assertTrue(FastNluEngine.shouldBypassLocalReflex("找附近咖啡店"));
        assertTrue(FastNluEngine.shouldBypassLocalReflex("看看今天日程"));
        assertTrue(FastNluEngine.shouldBypassLocalReflex("哪家温泉评价好"));

        FastNluEngine.FastResult miss1 = FastNluEngine.tryExecuteLocal(null, "查美团酒店");
        assertFalse(miss1.matched);
        FastNluEngine.FastResult miss2 = FastNluEngine.tryExecuteLocal(null, "美团搜温泉");
        assertFalse(miss2.matched);

        // Rule 15.5 shortcut boundary: reject unanchored app+shortcut contains, allow exact / explicit open
        assertFalse(FastNluEngine.isStaticShortcutMatch("去美团搜酒店看看", "去美团搜酒店看看", "美团", "搜酒店"));
        assertTrue(FastNluEngine.isStaticShortcutMatch("打开美团的搜酒店", "美团的搜酒店", "美团", "搜酒店"));
        assertTrue(FastNluEngine.isStaticShortcutMatch("支付宝付款码", "支付宝付款码", "支付宝", "付款码"));
    }

    @Test
    public void aiRouterPrimaryTimeoutCircuitBreakerLifecycleAndIsolation() {
        AiRouterClient.resetPrimaryCooldownForTest();
        try {
            long t0 = 1_700_000_000_000L;
            assertFalse(AiRouterClient.shouldSkipCoolingPrimary("gemini-4-pro", t0));

            AiRouterClient.recordPrimaryFailoverSuccess("gemini-4-pro", "gemini-3.8-flash", t0);

            // Active before 90_000ms expiry
            assertTrue(AiRouterClient.shouldSkipCoolingPrimary("gemini-4-pro", t0));
            assertTrue(AiRouterClient.shouldSkipCoolingPrimary("gemini-4-pro", t0 + 89_999L));

            // Model change isolation: other primaries must not be skipped
            assertFalse(AiRouterClient.shouldSkipCoolingPrimary("gemini-3.8-flash", t0 + 1_000L));
            assertFalse(AiRouterClient.shouldSkipCoolingPrimary("deepseek-chat", t0 + 1_000L));

            // Candidate ordering promotes working fallback first and moves cooling primary last
            List<String> ordered = AiRouterClient.orderCandidatesWithCooldown(
                    java.util.Arrays.asList("gemini-4-pro", "gemini-3.5-flash-lite", "gemini-3.8-flash"),
                    "gemini-4-pro",
                    "gemini-3.8-flash"
            );
            assertEquals(java.util.Arrays.asList("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-4-pro"), ordered);

            // Expired at >= 90_000ms
            assertFalse(AiRouterClient.shouldSkipCoolingPrimary("gemini-4-pro", t0 + 90_000L));
            assertFalse(AiRouterClient.shouldSkipCoolingPrimary("gemini-4-pro", t0 + 120_000L));
        } finally {
            AiRouterClient.resetPrimaryCooldownForTest();
        }
    }

    @Test
    public void shareLinkResolverExtractsAndDeduplicatesOgImages() {
        String html = "<html><head>"
                + "<meta name=\"og:image\" content=\"http://sns-webpic-qc.xhscdn.com/abc/1.jpg?imageView2&amp;format=jpg\">"
                + "<meta property=\"og:image\" content=\"https://sns-webpic-qc.xhscdn.com/abc/1.jpg?imageView2&amp;format=jpg\">"
                + "<meta content=\"https:\\u002F\\u002Fexample.com\\u002Fpic2.png?w=800&amp;h=600\" property=\"og:image\">"
                + "<meta content=\"https://example.com/pic3.webp\" name=\"og:image\">"
                + "<meta property=\"og:image\" content=\"ftp://ignored.example.com/bad.png\">"
                + "</head></html>";

        JSONArray urls = ShareLinkResolver.extractImageUrls(html);
        assertEquals(3, urls.length());
        assertEquals("https://sns-webpic-qc.xhscdn.com/abc/1.jpg?imageView2&format=jpg", urls.optString(0));
        assertEquals("https://example.com/pic2.png?w=800&h=600", urls.optString(1));
        assertEquals("https://example.com/pic3.webp", urls.optString(2));
    }

    @Test
    public void harnessSessionStoreReplacesVoicePlaceholderTitleOnRealPrompt() throws Exception {
        File tmpDir = Files.createTempDirectory("sm_voice_title_test").toFile();
        try {
            HarnessSessionStore.SessionMeta s1 = HarnessSessionStore.createNewSession(tmpDir, "🎙 [语音指令]");
            HarnessSessionStore.appendTimelineEvent(
                    tmpDir, s1.id, HarnessSessionStore.TYPE_USER, "我", "帮我查明天去上海的高铁票", true, null);
            HarnessSessionStore.SessionMeta loaded1 = findSessionById(HarnessSessionStore.listSessions(tmpDir), s1.id);
            assertNotNull(loaded1);
            assertEquals("帮我查明天去上海的高铁票", loaded1.title);

            HarnessSessionStore.SessionMeta s2 = HarnessSessionStore.createNewSession(tmpDir, null);
            HarnessSessionStore.appendTimelineEvent(
                    tmpDir, s2.id, HarnessSessionStore.TYPE_USER, "我", "🎙 [语音指令]", true, null);
            HarnessSessionStore.appendTimelineEvent(
                    tmpDir, s2.id, HarnessSessionStore.TYPE_USER, "我", "打开手电筒并调亮屏幕", true, null);
            HarnessSessionStore.SessionMeta loaded2 = findSessionById(HarnessSessionStore.listSessions(tmpDir), s2.id);
            assertNotNull(loaded2);
            assertEquals("打开手电筒并调亮屏幕", loaded2.title);
        } finally {
            deleteDirRecursively(tmpDir);
        }
    }

    @Test
    public void lanCidrMatchingBypassesPhoneVpnOnlyForPhysicalSubnet() {
        assertTrue(LubanRemoteClient.ipv4InCidr("192.168.1.188", "192.168.1.189", 24));
        assertFalse(LubanRemoteClient.ipv4InCidr("10.197.17.111", "192.168.1.189", 24));
        assertFalse(LubanRemoteClient.ipv4InCidr("100.88.1.5", "192.168.1.189", 24));
        assertTrue(LubanRemoteClient.ipv4InCidr("192.168.70.22", "192.168.70.242", 24));
    }

    @Test
    public void selfAdbReviverRsaEncodingAndTokenSigning() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048, new SecureRandom());
        KeyPair kp = kpg.generateKeyPair();
        RSAPublicKey pub = (RSAPublicKey) kp.getPublic();

        byte[] rawKey = SelfAdbReviver.encodeAndroidRsaPublicKeyBytes(pub);
        assertEquals(524, rawKey.length);

        ByteBuffer bb = ByteBuffer.wrap(rawKey).order(ByteOrder.LITTLE_ENDIAN);
        int words = bb.getInt();
        assertEquals(64, words);

        long n0inv = bb.getInt() & 0xFFFFFFFFL;
        BigInteger two32 = BigInteger.ONE.shiftLeft(32);
        long nLow = pub.getModulus().mod(two32).longValue();
        long modProduct = BigInteger.valueOf(n0inv).multiply(BigInteger.valueOf(nLow)).mod(two32).longValue();
        assertEquals(two32.subtract(BigInteger.ONE).longValue(), modProduct);

        bb.position(8 + 256 + 256);
        int exponent = bb.getInt();
        assertEquals(pub.getPublicExponent().intValue(), exponent);

        byte[] payload = SelfAdbReviver.encodeAndroidAdbPublicKeyPayload(pub);
        String payloadStr = new String(payload, StandardCharsets.UTF_8);
        assertTrue(payloadStr.endsWith(" shellmind@local\0"));

        byte[] challenge = "shellmind-adb-challenge-v290".getBytes(StandardCharsets.UTF_8);
        byte[] sha1Token20 = MessageDigest.getInstance("SHA-1").digest(challenge);
        assertEquals(20, sha1Token20.length);

        byte[] sig = SelfAdbReviver.signAdbAuthToken(kp.getPrivate(), sha1Token20);
        Signature verifier = Signature.getInstance("SHA1withRSA");
        verifier.initVerify(pub);
        verifier.update(challenge);
        assertTrue(verifier.verify(sig));
    }

    @Test
    public void mobileCompanionServerPairingAndReverseRelay() throws Exception {
        final String[] savedUrl = {""};
        final String[] savedToken = {""};
        MobileCompanionServer.ConfigBridge bridge = new MobileCompanionServer.ConfigBridge() {
            @Override public String getPairCode() { return "482915"; }
            @Override public String getLubanToken() { return savedToken[0]; }
            @Override public void savePairing(String lubanUrl, String lubanToken, String desktopName) {
                savedUrl[0] = lubanUrl;
                savedToken[0] = lubanToken;
            }
            @Override public String getDeviceId() { return "dev_test_01"; }
            @Override public String getDeviceName() { return "TestPhone"; }
            @Override public JSONArray getCapabilities() { return new JSONArray().put("reverse_companion"); }
            @Override public boolean isVirtualDisplayReady() { return false; }
            @Override public JSONObject executeMobileOp(String op, JSONObject params) {
                try {
                    return new JSONObject().put("ok", true).put("op", op);
                } catch (Exception e) {
                    return new JSONObject();
                }
            }
        };

        MobileCompanionServer server = new MobileCompanionServer(0, false, bridge);
        server.start();
        try {
            int port = server.getPort();
            assertTrue(port > 0);
            String base = "http://127.0.0.1:" + port;

            HttpResult ping = httpRequest("GET", base + "/companion/ping", null, null);
            assertEquals(200, ping.code);
            JSONObject pingJson = new JSONObject(ping.body);
            assertTrue(pingJson.getBoolean("ok"));
            assertEquals("shellmind-mobile", pingJson.getString("service"));
            assertEquals(port, pingJson.getInt("port"));
            assertFalse(pingJson.getBoolean("paired"));

            HttpResult badPair = httpRequest("POST", base + "/companion/pair", null,
                    new JSONObject().put("pairingCode", "000000")
                            .put("lubanUrl", "http://127.0.0.1:8952/api/workbench-v2")
                            .put("lubanToken", "tok_test_123").toString());
            assertEquals(403, badPair.code);

            HttpResult goodPair = httpRequest("POST", base + "/companion/pair", null,
                    new JSONObject().put("pairingCode", "482915")
                            .put("lubanUrl", "http://127.0.0.1:8952/api/workbench-v2")
                            .put("lubanToken", "tok_test_123")
                            .put("desktopName", "Desktop-PC").toString());
            assertEquals(200, goodPair.code);
            assertEquals("tok_test_123", savedToken[0]);
            assertEquals("http://127.0.0.1:8952/api/workbench-v2", savedUrl[0]);

            Thread desktopSim = new Thread(() -> {
                try {
                    long deadline = System.currentTimeMillis() + 4000L;
                    while (System.currentTimeMillis() < deadline) {
                        HttpResult ob = httpRequest("GET", base + "/companion/outbox", "tok_test_123", null);
                        if (ob.code == 200) {
                            JSONArray reqs = new JSONObject(ob.body).optJSONArray("requests");
                            if (reqs != null && reqs.length() > 0) {
                                String reqId = reqs.getJSONObject(0).getString("reqId");
                                JSONObject inboxBody = new JSONObject()
                                        .put("reqId", reqId)
                                        .put("status", "ok")
                                        .put("reply", "反向通道执行完成")
                                        .put("tier", "l2_hydrogen");
                                httpRequest("POST", base + "/companion/inbox", "tok_test_123", inboxBody.toString());
                                return;
                            }
                        }
                        Thread.sleep(40L);
                    }
                } catch (Throwable ignored) {}
            });
            desktopSim.start();

            JSONObject revResp = MobileCompanionServer.enqueueReverseCommandAndAwait(
                    new JSONObject().put("text", "/status"), 5000L);
            desktopSim.join(2000L);
            assertNotNull(revResp);
            assertEquals("ok", revResp.getString("status"));
            assertEquals("反向通道执行完成", revResp.getString("reply"));
            assertEquals("l2_hydrogen", revResp.getString("tier"));
        } finally {
            server.stop();
        }
    }

    private static final class HttpResult {
        final int code;
        final String body;
        HttpResult(int code, String body) { this.code = code; this.body = body; }
    }

    private static HttpResult httpRequest(String method, String urlStr, String bearer, String body) throws Exception {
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
            return new HttpResult(code, sb.toString());
        } finally {
            conn.disconnect();
        }
    }

    @Test
    public void compactLlmHistoryAvoidsFunctionResponseAndModelBoundary() throws Exception {
        File tmpRoot = Files.createTempDirectory("sm_compact_boundary").toFile();
        try {
            HarnessSessionStore.SessionMeta s = HarnessSessionStore.createNewSession(tmpRoot, "工具边界测试");
            JSONArray hist = new JSONArray();
            // 0: clean user
            hist.put(new JSONObject().put("role", "user").put("parts",
                    new JSONArray().put(new JSONObject().put("text", "第一问"))));
            // 1: model text
            hist.put(new JSONObject().put("role", "model").put("parts",
                    new JSONArray().put(new JSONObject().put("text", "第一答"))));
            // 2: clean user
            hist.put(new JSONObject().put("role", "user").put("parts",
                    new JSONArray().put(new JSONObject().put("text", "帮我查酒店"))));
            // 3: model functionCall
            hist.put(new JSONObject().put("role", "model").put("parts",
                    new JSONArray().put(new JSONObject().put("functionCall",
                            new JSONObject().put("name", "bg_app_session").put("args", new JSONObject())))));
            // 4: user functionResponse (MUST NOT be sliced as turn 0!)
            hist.put(new JSONObject().put("role", "user").put("parts",
                    new JSONArray().put(new JSONObject().put("functionResponse",
                            new JSONObject().put("name", "bg_app_session").put("response", new JSONObject())))));
            // 5: model final answer
            hist.put(new JSONObject().put("role", "model").put("parts",
                    new JSONArray().put(new JSONObject().put("text", "酒店结果如下"))));

            HarnessSessionStore.saveLlmHistory(tmpRoot, s.id, hist);
            // total=6, keep=2 -> targetStart=4 (functionResponse), forward=5 (model), backward=2 (clean user)
            int removed = HarnessSessionStore.compactLlmHistory(tmpRoot, s.id, 2);
            assertEquals(2, removed);

            JSONArray compacted = HarnessSessionStore.loadLlmHistory(tmpRoot, s.id);
            assertEquals(6, compacted.length());
            assertTrue(HarnessSessionStore.isCleanTextUserTurn(compacted.getJSONObject(0)));
            assertEquals("model", compacted.getJSONObject(1).getString("role"));
            assertTrue(HarnessSessionStore.isCleanTextUserTurn(compacted.getJSONObject(2)));
            assertEquals("帮我查酒店",
                    compacted.getJSONObject(2).getJSONArray("parts").getJSONObject(0).getString("text"));
            assertTrue(compacted.getJSONObject(4).getJSONArray("parts").getJSONObject(0).has("functionResponse"));
        } finally {
            deleteDirRecursively(tmpRoot);
        }
    }

    @Test
    public void appRecipeVaultListFullAndDelete() throws Exception {
        File tmpDir = Files.createTempDirectory("sm_recipe_vault").toFile();
        try {
            JSONObject saved = AppRecipeVault.saveRecipe(tmpDir, new JSONObject()
                    .put("pkg", "com.example.shop")
                    .put("appName", "示例商城")
                    .put("entryUriTemplate", "shop://search?q={query}")
                    .put("dismissHints", new JSONArray().put("跳过"))
                    .put("verifiedStepsNote", "首页直接搜"));
            assertNotNull(saved);

            JSONArray full = AppRecipeVault.listRecipesFull(tmpDir);
            assertEquals(1, full.length());
            assertEquals("com.example.shop", full.getJSONObject(0).getString("pkg"));
            assertEquals("首页直接搜", full.getJSONObject(0).getString("verifiedStepsNote"));
            assertTrue(full.getJSONObject(0).getLong("updatedAt") > 0);

            assertFalse(AppRecipeVault.deleteRecipe(tmpDir, "../escape"));
            assertTrue(AppRecipeVault.deleteRecipe(tmpDir, "com.example.shop"));
            assertFalse(AppRecipeVault.deleteRecipe(tmpDir, "com.example.shop"));
            assertEquals(0, AppRecipeVault.listRecipesFull(tmpDir).length());
        } finally {
            deleteDirRecursively(tmpDir);
        }
    }

    @Test
    public void lubanV3RoutingNormalizersAndDialogueRelayFormat() throws Exception {
        assertEquals("auto", ConfigManager.normalizeLubanRouteMode(null));
        assertEquals("prefer_luban", ConfigManager.normalizeLubanRouteMode("PREFER_LUBAN"));
        assertEquals("prefer_luban", ConfigManager.normalizeLubanRouteMode("desktop_first"));
        assertEquals("local_only", ConfigManager.normalizeLubanRouteMode("local_only"));
        assertEquals("auto", ConfigManager.normalizeLubanRouteMode("unknown"));

        assertEquals("auto", ConfigManager.normalizeLubanPreferredTier("anything"));
        assertEquals("l1_web", ConfigManager.normalizeLubanPreferredTier("L1_WEB"));
        assertEquals("errand_no_qa", ConfigManager.normalizeLubanPreferredTier("errand_no_qa"));
        assertEquals("l3_main", ConfigManager.normalizeLubanPreferredTier("l3_main"));

        assertEquals("life", ConfigManager.normalizeLubanContextMode(null));
        assertEquals("engineering", ConfigManager.normalizeLubanContextMode("ENGINEERING"));
        assertEquals("life", ConfigManager.normalizeLubanContextMode("other"));

        assertEquals("桌面鲁班 · 主脑", CommandCoordinator.formatLubanModelTag("l3_main", false));
        assertEquals("桌面鲁班 · 主脑", CommandCoordinator.formatLubanModelTag("l1_web", true));
        assertEquals("桌面鲁班 · 快查", CommandCoordinator.formatLubanModelTag("errand_no_qa", false));
        assertEquals("桌面鲁班 · 免费草稿", CommandCoordinator.formatLubanModelTag("l1_web", false));
        assertEquals("桌面鲁班 · 智能分级", CommandCoordinator.formatLubanModelTag("auto", false));

        JSONObject relayResp = new JSONObject()
                .put("reqId", "rev_abc")
                .put("ok", true)
                .put("status", 200)
                .put("reply", "已投递给 @coordinator")
                .put("tier", "dialogue")
                .put("data", new JSONObject()
                        .put("ok", true)
                        .put("items", new JSONArray().put(new JSONObject()
                                .put("actor", "human:mobile")
                                .put("to", "@coordinator")
                                .put("message", "查进度"))));
        JSONObject normalized = LubanRemoteClient.normalizeReverseDialogueResponse(relayResp);
        assertNotNull(normalized);
        assertTrue(normalized.getBoolean("ok"));
        assertEquals(200, normalized.getInt("httpCode"));
        assertTrue(normalized.getBoolean("viaReverseRelay"));
        assertEquals(1, normalized.getJSONArray("items").length());

        JSONObject relayErr = new JSONObject()
                .put("ok", false)
                .put("status", 400)
                .put("reply", "dialogue 需要非空的 message 内容");
        JSONObject normalizedErr = LubanRemoteClient.normalizeReverseDialogueResponse(relayErr);
        assertNotNull(normalizedErr);
        assertFalse(normalizedErr.getBoolean("ok"));
        assertEquals(400, normalizedErr.getInt("httpCode"));
        assertEquals("dialogue 需要非空的 message 内容", normalizedErr.getString("error"));
    }

    @Test
    public void bgVirtualDisplayNormalizeActionStepHandlesAliasesAndCoords() throws Exception {
        JSONObject tapCxCy = BgVirtualDisplayManager.normalizeActionStep(new JSONObject()
                .put("op", "tap").put("cx", 420).put("cy", 860));
        assertEquals("tap_xy", tapCxCy.getString("op"));
        assertEquals(420, tapCxCy.getInt("x"));
        assertEquals(860, tapCxCy.getInt("y"));

        JSONObject clickWithText = BgVirtualDisplayManager.normalizeActionStep(new JSONObject()
                .put("op", "click").put("text", "立即预订"));
        assertEquals("click_text", clickWithText.getString("op"));
        assertEquals("立即预订", clickWithText.getString("target"));

        JSONObject clickWithCoords = BgVirtualDisplayManager.normalizeActionStep(new JSONObject()
                .put("op", "CLICK").put("cx", 180).put("cy", 320));
        assertEquals("tap_xy", clickWithCoords.getString("op"));
        assertEquals(180, clickWithCoords.getInt("x"));
        assertEquals(320, clickWithCoords.getInt("y"));

        JSONObject clickXy = BgVirtualDisplayManager.normalizeActionStep(new JSONObject()
                .put("op", "click_xy").put("x", 99).put("y", 200));
        assertEquals("tap_xy", clickXy.getString("op"));
        assertEquals(99, clickXy.getInt("x"));
        assertEquals(200, clickXy.getInt("y"));

        JSONObject empty = BgVirtualDisplayManager.normalizeActionStep(null);
        assertEquals(0, empty.length());
    }

    @Test
    public void urgentCommandDetectionAndPayloadFlag() throws Exception {
        assertTrue(LubanRemoteClient.isUrgentCommandText("急单：查酒店"));
        assertTrue(LubanRemoteClient.isUrgentCommandText("急单:查机票"));
        assertTrue(LubanRemoteClient.isUrgentCommandText("  加急：修bug"));
        assertTrue(LubanRemoteClient.isUrgentCommandText("请加急:核对订单"));
        assertTrue(LubanRemoteClient.isUrgentCommandText("⚡ 修bug"));
        assertFalse(LubanRemoteClient.isUrgentCommandText("普通问题"));
        assertFalse(LubanRemoteClient.isUrgentCommandText(""));
        assertFalse(LubanRemoteClient.isUrgentCommandText(null));

        JSONObject urgentPayload = LubanRemoteClient.buildContractV2CommandPayload(
                "急单：查酒店", "life", "auto", false, false, "k_urg");
        assertTrue(urgentPayload.getBoolean("urgent"));

        JSONObject normalPayload = LubanRemoteClient.buildContractV2CommandPayload(
                "普通问题", "life", "auto", false, false, "k_norm");
        assertFalse(normalPayload.getBoolean("urgent"));

        JSONObject forcedUrgentPayload = LubanRemoteClient.buildContractV2CommandPayload(
                "普通问题", "life", "auto", false, false, "k_force", true);
        assertTrue(forcedUrgentPayload.getBoolean("urgent"));
    }

    @Test
    public void artifactUploadValidationAndSchema() throws Exception {
        JSONObject emptyRes = LubanRemoteClient.uploadMobileArtifact(
                null, "", "测试截图", "T-1", "note", "");
        assertNotNull(emptyRes);
        assertFalse(emptyRes.getBoolean("ok"));
        assertEquals("empty_artifact_payload", emptyRes.getString("error"));

        JSONObject missingCtxRes = LubanRemoteClient.uploadMobileArtifact(
                null, "ZmFrZS1qcGVn", "测试截图", "T-1", "note", null);
        assertNotNull(missingCtxRes);
        assertFalse(missingCtxRes.getBoolean("ok"));
        assertEquals("missing_context", missingCtxRes.getString("error"));

        JSONObject lubanDecl = AiRouterClient.buildLubanRemoteToolDeclaration();
        assertEquals("luban_remote", lubanDecl.getString("name"));
        JSONObject props = lubanDecl.getJSONObject("parameters").getJSONObject("properties");
        assertTrue(props.getJSONObject("action").getString("description").contains("artifact_upload"));
        assertTrue(props.has("label"));
        assertTrue(props.has("note"));
        assertTrue(props.has("image_b64"));
    }

    private static HarnessSessionStore.SessionMeta findSessionById(
            List<HarnessSessionStore.SessionMeta> list, String id) {
        for (HarnessSessionStore.SessionMeta m : list) {
            if (id.equals(m.id)) return m;
        }
        return null;
    }
}
