package io.github.shellmind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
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
        assertEquals("payment_blocked", ShellMindAccessibilityService.classifyGuardState(false, "立即支付 ¥199"));
        assertEquals("captcha_or_login", ShellMindAccessibilityService.classifyGuardState(false, "请完成拖动滑块验证"));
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
        assertEquals("errand_no_qa", LubanRemoteClient.inferRequestedTier("帮我去美团查价格", false));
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
}
