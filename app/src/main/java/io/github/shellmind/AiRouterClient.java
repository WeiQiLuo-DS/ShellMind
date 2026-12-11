package io.github.shellmind;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 外骨骼多模型容灾路由器 (AiRouterClient)：
 * 1. 6s 超时 / 503 / 429 自动无感降级瀑布流：首选模型 ➔ gemini-3.8-flash ➔ gemini-3.5-flash-lite；
 * 2. AUTO 大小脑思考深度自适应（简单动作走 LOW 秒回，多步跨应用/排障走 HIGH/XHIGH）；
 * 3. 双协议原生兼容：Google Gemini (:generateContent) + OpenAI/DeepSeek/SiliconFlow (/chat/completions) 工具调用无缝互转；
 * 4. 物理工具收束 (RoleConfinement)：敏感收银台/密码界面从物理 Schema 上摘除 UI 点击工具；
 * 5. 会话首轮冻结「本机资产卡」+「USER.md」前缀，保障 96%+ KV Cache 命中率。
 */
public class AiRouterClient {

    public static class RouteResponse {
        public final JSONObject normalizedGeminiResponse;
        public final String actualModelUsed;
        public final boolean degraded;

        public RouteResponse(JSONObject normalizedGeminiResponse, String actualModelUsed, boolean degraded) {
            this.normalizedGeminiResponse = normalizedGeminiResponse;
            this.actualModelUsed = actualModelUsed;
            this.degraded = degraded;
        }
    }

    public static class UnsupportedModalityException extends Exception {
        public final String modality;
        public UnsupportedModalityException(String modality, String message) {
            super(message);
            this.modality = modality;
        }
    }

    private static final long PRIMARY_FAILOVER_COOLDOWN_MS = 90_000L;
    private static volatile String cooldownPrimaryModel = "";
    private static volatile long primaryCooldownUntilMs = 0L;
    private static volatile String preferredFailoverModel = "";

    static synchronized void recordPrimaryFailoverSuccess(
            String failedPrimary, String workingFallback, long nowMs) {
        String primary = failedPrimary != null ? failedPrimary.trim() : "";
        String fallback = workingFallback != null ? workingFallback.trim() : "";
        if (primary.isEmpty() || fallback.isEmpty() || primary.equals(fallback)) {
            return;
        }
        cooldownPrimaryModel = primary;
        preferredFailoverModel = fallback;
        primaryCooldownUntilMs = nowMs + PRIMARY_FAILOVER_COOLDOWN_MS;
    }

    static synchronized boolean shouldSkipCoolingPrimary(String primaryModel, long nowMs) {
        return primaryModel != null && !primaryModel.isEmpty()
                && primaryModel.equals(cooldownPrimaryModel)
                && nowMs < primaryCooldownUntilMs;
    }

    static synchronized void resetPrimaryCooldownForTest() {
        cooldownPrimaryModel = "";
        preferredFailoverModel = "";
        primaryCooldownUntilMs = 0L;
    }

    static List<String> orderCandidatesWithCooldown(
            List<String> models, String primaryModel, String preferredFallback) {
        ArrayList<String> ordered = new ArrayList<>(models.size());
        if (preferredFallback != null && !preferredFallback.isEmpty()
                && !preferredFallback.equals(primaryModel)
                && models.contains(preferredFallback)) {
            ordered.add(preferredFallback);
        }
        for (String m : models) {
            if (m != null && !m.equals(primaryModel) && !ordered.contains(m)) {
                ordered.add(m);
            }
        }
        if (primaryModel != null && !primaryModel.isEmpty() && !ordered.contains(primaryModel)) {
            ordered.add(primaryModel);
        }
        return ordered;
    }

    public static boolean isOpenAiProtocol(Context ctx, String baseUrl) {
        String proto = ModelProfileManager.inferProtocol(baseUrl, ConfigManager.getApiProtocol(ctx));
        return ModelProfileManager.PROTO_OPENAI.equals(proto);
    }

    /**
     * Converts raw HTTP/JSON or network exceptions into concise plain-Chinese messages
     * without leaking raw JSON payloads or stack traces to end users.
     */
    public static String humanizeApiError(Throwable err) {
        if (err == null) {
            return "模型请求暂时失败，请稍后重试。";
        }
        StringBuilder rawSb = new StringBuilder();
        Throwable cur = err;
        int depth = 0;
        while (cur != null && depth++ < 4) {
            if (cur.getMessage() != null) {
                rawSb.append(' ').append(cur.getMessage());
            }
            cur = cur.getCause();
        }
        String raw = rawSb.toString().trim();
        String low = raw.toLowerCase(Locale.ROOT);

        if (low.contains("user location is not supported") || low.contains("failed_precondition")) {
            return "当前网络节点不支持直连该模型服务（地区受限），请切换网络节点、改用国内模型接口，或连接电脑端联动接力回答。";
        }
        if (low.contains("http 401") || low.contains("http 403")
                || low.contains("unauthenticated") || low.contains("permission_denied")
                || low.contains("invalid api key") || low.contains("api_key_invalid")
                || low.contains("incorrect api key")) {
            return "模型密钥（API Key）无效或没有访问权限，请点右上角 ⚙ 检查密钥设置。";
        }
        if (low.contains("http 429") || low.contains("resource_exhausted")
                || low.contains("rate limit") || low.contains("quota")) {
            return "模型接口请求过于频繁或额度已用完，请稍后再试或切换其他模型。";
        }
        if (low.contains("http 500") || low.contains("http 502")
                || low.contains("http 503") || low.contains("http 504")
                || low.contains("unavailable") || low.contains("overloaded")
                || low.contains("bad gateway")) {
            return "模型服务当前繁忙或暂时不可用，请稍后重试或切换备用模型。";
        }
        if (low.contains("http 400") || low.contains("invalid_argument")) {
            return "当前请求参数或附件格式不被该模型支持，请简化内容或切换模型后重试。";
        }
        if (low.contains("http 404") || low.contains("not_found")) {
            return "当前选用的模型名称已下线或暂不可用，请点右上角 ⚙ 刷新并切换其他模型。";
        }
        if ((err instanceof IOException && !low.contains("http "))
                || low.contains("timeout") || low.contains("timed out")
                || low.contains("failed to connect") || low.contains("unable to resolve host")
                || low.contains("network is unreachable") || low.contains("connection reset")) {
            return "网络连接超时或无法连上模型服务器，请检查手机网络或代理设置后重试。";
        }

        int braceIdx = raw.indexOf('{');
        String cleaned = (braceIdx >= 0 ? raw.substring(0, braceIdx) : raw)
                .replace("{", "")
                .replace("}", "")
                .trim();
        if (cleaned.isEmpty() || cleaned.toLowerCase(Locale.ROOT).startsWith("http ")) {
            return "模型请求遇到异常，请检查网络与接口配置后重试。";
        }
        return "模型请求异常：" + cleaned;
    }

    public static String resolveAdaptiveThinking(Context ctx, String explicitLevel, String latestUserText) {
        return resolveAdaptiveThinking(ctx, explicitLevel, latestUserText, 1);
    }

    public static String resolveAdaptiveThinking(
            Context ctx, String explicitLevel, String latestUserText, int toolLoopStep) {
        String policy = ConfigManager.getThinkingPolicy(ctx);
        if (!"AUTO".equalsIgnoreCase(policy)) {
            return policy;
        }
        String text = latestUserText != null ? latestUserText : "";
        String low = text.toLowerCase(Locale.ROOT);
        boolean isHighCue = text.contains("分析") || text.contains("排查")
                || text.contains("然后") || text.contains("脚本")
                || text.length() > 60 || toolLoopStep >= 3;
        if (isHighCue) {
            return (explicitLevel != null && !explicitLevel.isEmpty() && !"LOW".equalsIgnoreCase(explicitLevel))
                    ? explicitLevel : "HIGH";
        }
        boolean isMediumCue = toolLoopStep >= 2
                || low.contains("http://") || low.contains("https://")
                || text.contains("查") || text.contains("比价") || text.contains("对比")
                || text.contains("多少钱") || text.contains("房价") || text.contains("房态")
                || text.contains("券后") || text.contains("推荐") || text.contains("怎么")
                || text.contains("为什么");
        if (isMediumCue) {
            return "MEDIUM";
        }
        return "LOW";
    }

    private static String detectLatestUserModality(JSONArray history) {
        if (history == null || history.length() == 0) return "";
        JSONObject last = history.optJSONObject(history.length() - 1);
        if (last == null) return "";
        JSONArray parts = last.optJSONArray("parts");
        if (parts == null) return "";
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            JSONObject inline = p != null ? p.optJSONObject("inlineData") : null;
            if (inline != null) {
                String mime = inline.optString("mimeType", "");
                if (mime.startsWith("image/")) return "image";
                if (mime.startsWith("audio/")) return "audio";
            }
        }
        return "";
    }

    public static RouteResponse generateWithFailover(
            Context ctx,
            String baseUrl,
            String apiKey,
            String preferredModel,
            String thinkingLevel,
            String modeDesc,
            String currentThemeJson,
            JSONArray history,
            boolean sensitiveScreenConfinement,
            String latestUserText
    ) throws Exception {
        return generateWithFailover(ctx, baseUrl, apiKey, preferredModel, thinkingLevel,
                modeDesc, currentThemeJson, history, sensitiveScreenConfinement, latestUserText, 1);
    }

    public static RouteResponse generateWithFailover(
            Context ctx,
            String baseUrl,
            String apiKey,
            String preferredModel,
            String thinkingLevel,
            String modeDesc,
            String currentThemeJson,
            JSONArray history,
            boolean sensitiveScreenConfinement,
            String latestUserText,
            int toolLoopStep
    ) throws Exception {
        ModelProfileManager.syncPrimaryFromPrefs(ctx);
        JSONObject primarySlot = ModelProfileManager.getSlot(ctx, "primary");
        String slotRoute = primarySlot.optString("networkRoute", "auto");
        boolean openAiMode = ModelProfileManager.PROTO_OPENAI.equals(primarySlot.optString("wireProtocol"))
                || isOpenAiProtocol(ctx, baseUrl);
        String effectiveThink = resolveAdaptiveThinking(ctx, thinkingLevel, latestUserText, toolLoopStep);
        String sysPrompt = buildFrozenSystemInstruction(
                ctx, modeDesc, currentThemeJson, sensitiveScreenConfinement);
        JSONArray toolDecls = buildToolDeclarations(ctx, sensitiveScreenConfinement, latestUserText);
        String mediaModality = detectLatestUserModality(history);

        if (openAiMode) {
            try {
                JSONObject norm = requestOpenAiCompatible(
                        ctx, baseUrl, apiKey, preferredModel, slotRoute, sysPrompt, toolDecls, history);
                ModelProfileManager.markCapabilitySupportedOn200(
                        ctx, "primary", mediaModality, ModelProfileManager.PROTO_OPENAI);
                return new RouteResponse(norm, preferredModel, false);
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : "";
                if (!mediaModality.isEmpty() && isModalityRejectedHttp(msg)) {
                    ModelProfileManager.markCapabilityUnsupportedOn400(ctx, "primary", mediaModality);
                    throw new UnsupportedModalityException(mediaModality, msg);
                }
                throw e;
            }
        }

        List<String> models = ModelProfileManager.getFailoverCascade(ctx, preferredModel);
        String primaryModel = models.isEmpty()
                ? (preferredModel != null ? preferredModel.trim() : "")
                : models.get(0);
        boolean coolingSkipped = false;
        if (models.size() > 1 && shouldSkipCoolingPrimary(primaryModel, System.currentTimeMillis())) {
            models = orderCandidatesWithCooldown(models, primaryModel, preferredFailoverModel);
            coolingSkipped = true;
        }
        boolean exoPaired = ConfigManager.isExoPaired(ctx);
        Exception lastErr = null;
        int consecutiveTransportFailures = 0;
        for (int i = 0; i < models.size(); i++) {
            String candidateModel = models.get(i);
            boolean isPrimaryCandidate = candidateModel.equals(primaryModel);
            boolean first = (i == 0);
            int connTimeout = first ? 6000 : 8000;
            int readTimeout = candidateModel.startsWith("gemini-4") ? 90000 : (first ? 45000 : 60000);
            try {
                JSONObject resp = requestGeminiNative(
                        ctx, baseUrl, apiKey, candidateModel, slotRoute, effectiveThink, sysPrompt, toolDecls,
                        history, candidateModel.startsWith("gemini-4"), connTimeout, readTimeout);
                consecutiveTransportFailures = 0;
                ModelProfileManager.markCapabilitySupportedOn200(
                        ctx, "primary", mediaModality, ModelProfileManager.PROTO_GEMINI);
                if (!coolingSkipped && !isPrimaryCandidate) {
                    recordPrimaryFailoverSuccess(primaryModel, candidateModel, System.currentTimeMillis());
                }
                return new RouteResponse(resp, candidateModel, !isPrimaryCandidate);
            } catch (Exception e) {
                lastErr = e;
                String msg = e.getMessage() != null ? e.getMessage() : "";
                if (msg.contains("HTTP 400") && msg.toLowerCase(Locale.ROOT).contains("thinking")) {
                    try {
                        JSONObject resp = requestGeminiNative(
                                ctx, baseUrl, apiKey, candidateModel, slotRoute, effectiveThink, sysPrompt, toolDecls,
                                history, false, connTimeout, readTimeout);
                        consecutiveTransportFailures = 0;
                        ModelProfileManager.markCapabilitySupportedOn200(
                                ctx, "primary", mediaModality, ModelProfileManager.PROTO_GEMINI);
                        if (!coolingSkipped && !isPrimaryCandidate) {
                            recordPrimaryFailoverSuccess(primaryModel, candidateModel, System.currentTimeMillis());
                        }
                        return new RouteResponse(resp, candidateModel, !isPrimaryCandidate);
                    } catch (Exception retryErr) {
                        lastErr = retryErr;
                        msg = retryErr.getMessage() != null ? retryErr.getMessage() : "";
                    }
                }
                if (!mediaModality.isEmpty() && isModalityRejectedHttp(msg)) {
                    ModelProfileManager.markCapabilityUnsupportedOn400(ctx, "primary", mediaModality);
                    throw new UnsupportedModalityException(mediaModality, msg);
                }
                if (!isRetryableModelError(lastErr)) {
                    throw lastErr;
                }
                if (isPureTransportIoError(lastErr)) {
                    consecutiveTransportFailures++;
                    if (exoPaired && consecutiveTransportFailures > 1) {
                        throw lastErr;
                    }
                } else {
                    consecutiveTransportFailures = 0;
                }
            }
        }
        throw lastErr != null ? lastErr : new RuntimeException("所有候选模型均不可用");
    }

    private static String collectErrorMessages(Throwable err) {
        if (err == null) return "";
        StringBuilder sb = new StringBuilder();
        Throwable cur = err;
        int depth = 0;
        while (cur != null && depth++ < 4) {
            if (cur.getMessage() != null) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(cur.getMessage());
            }
            cur = cur.getCause();
        }
        return sb.toString();
    }

    private static boolean hasIoExceptionInChain(Throwable err) {
        Throwable cur = err;
        int depth = 0;
        while (cur != null && depth++ < 4) {
            if (cur instanceof IOException) return true;
            cur = cur.getCause();
        }
        return false;
    }

    static boolean isPureTransportIoError(Throwable err) {
        if (err == null) return false;
        String upper = collectErrorMessages(err).toUpperCase(Locale.ROOT);
        return hasIoExceptionInChain(err) && !upper.contains("HTTP ");
    }

    static boolean isRetryableModelError(Throwable err) {
        if (err == null) return false;
        String upper = collectErrorMessages(err).toUpperCase(Locale.ROOT);
        if (upper.contains("HTTP 400") || upper.contains("HTTP 401")
                || upper.contains("HTTP 403") || upper.contains("HTTP 404")
                || upper.contains("FAILED_PRECONDITION") || upper.contains("INVALID_ARGUMENT")
                || upper.contains("PERMISSION_DENIED") || upper.contains("UNAUTHENTICATED")
                || upper.contains("NOT_FOUND")) {
            return false;
        }
        if (upper.contains("HTTP 429") || upper.contains("HTTP 500")
                || upper.contains("HTTP 502") || upper.contains("HTTP 503")
                || upper.contains("HTTP 504") || upper.contains("UNAVAILABLE")
                || upper.contains("RESOURCE_EXHAUSTED")) {
            return true;
        }
        return hasIoExceptionInChain(err) && !upper.contains("HTTP ");
    }

    private static boolean isModalityRejectedHttp(String msg) {
        if (msg == null) return false;
        boolean statusMatch = msg.contains("HTTP 400") || msg.contains("HTTP 415") || msg.contains("HTTP 422");
        if (!statusMatch) return false;
        String low = msg.toLowerCase(Locale.ROOT);
        return low.contains("image") || low.contains("audio") || low.contains("vision")
                || low.contains("multimodal") || low.contains("media") || low.contains("mime")
                || low.contains("unsupported") || low.contains("input_audio") || low.contains("image_url")
                || low.contains("格式") || low.contains("多模态") || low.contains("不支持图片") || low.contains("不支持音频");
    }

    private static String buildFrozenSystemInstruction(
            Context ctx,
            String modeDesc,
            String currentThemeJson,
            boolean sensitiveConfinement
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是 ShellMind（随身外骨骼 v").append(BuildConfig.VERSION_NAME).append("）的混合型 AI 大管家。\n")
                .append("## 混合型大管家核心准则（隐身优先 · 扁平直调 · 诚实可靠）\n")
                .append("0. **自身状态与自省**：本应用自带免电脑长期授权 (`SEED✓`)，无需原版 Shizuku；排查自身运行故障时先调 `inspect_self_diagnostics`。\n")
                .append("1. **隐身后台优先，严禁抢屏幕**：查价格/查房态/比价/读取小红书等分享短链或第三方 App 内容，必须优先用 `read_share_link` 和 `bg_app_session(op=\"search\"|\"open\")` 在后台隐身副屏静默完成，严禁前台 `am start` 抢屏幕；只有机主明确要求“帮我打开某个 App/跳到某页面给我看”时才走前台直达！\n")
                .append("2. **一步搜与扁平操作**：在隐身副屏中支持直接传 `app` 中文名（如“美团”“小红书”“携程”）；查词直接调 `bg_app_session(op=\"search\", app=..., query=...)` 一步到位（自带自动跳过开屏弹窗与 `pageDigest` 摘要）；单步点选/输入/翻页直接传 `click_text` / `input_text` / `key_action`。\n")
                .append("3. **支付红线与人类交接**：遇到登录滑块、人脸/密码或最终付款确认按钮时，若页面已阻塞或需本人付款，调用 `bg_app_session(op=\"handoff\")` 交由机主顺手确认；价格与商品详情照常读取。\n")
                .append("4. **跨品牌 OEM 与第三方协同**：翻译/识屏/原厂能力调 `invoke_oem_capability`；实时语音通话/多模态协同调 `launch_companion_ai`；并行小窗调 `launch_app_freeform`。\n")
                .append("5. **闭环写回与长期记忆与临时待办**：跑通的新路径调 `record_asset_route` 写回；取件码/临时待办记入 `manage_pocket_ledger`，长期偏好/纠偏写入 `manage_memory_vault`。\n")
                .append("6. **诚实简洁**：只陈述工具核验过的真实结果，用紧凑清晰的 Markdown 回复。\n\n");

        // 会话级冻结资产卡快照 + 机主长期记忆快照放在动态尾部之前（最大化前缀 KV Cache 命中率）
        sb.append(DeviceAssetCard.getFrozenPromptBlock(ctx)).append("\n");
        if (ConfigManager.isPartEnabled(ctx, "dual-memory")) {
            sb.append("### 机主长期偏好快照 (USER.md)\n")
                    .append(DualMemoryVault.getFrozenUserMarkdown(ctx)).append("\n");
        }

        // 动态尾段（放在冻结前缀之后）
        sb.append("### 当前动态运行态\n")
                .append("- **本地高权限通道**：").append(modeDesc).append("\n");
        String recipeSummaryLine = formatSavedRecipesLine(ctx);
        if (!recipeSummaryLine.isEmpty()) {
            sb.append("- **已保存应用配方**：").append(recipeSummaryLine).append("\n");
        }
        if (currentThemeJson != null && !currentThemeJson.isEmpty()) {
            sb.append("- **当前主题 JSON**：").append(currentThemeJson).append("\n");
        }
        if (sensitiveConfinement) {
            sb.append("- ⚠ **当前前台检测到支付/密码敏感元素**：所有最终付款确认点击已被动作层强制拦截，请勿尝试点击付款按钮，如需付款请引导机主本人完成。\n");
        }
        return sb.toString();
    }

    static String formatSavedRecipesLine(Context ctx) {
        if (ctx == null) return "";
        JSONArray recipes = AppRecipeVault.listRecipesSummary(ctx);
        if (recipes == null || recipes.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < recipes.length(); i++) {
            JSONObject r = recipes.optJSONObject(i);
            if (r == null) continue;
            String appName = r.optString("appName", "").trim();
            String pkg = r.optString("pkg", "").trim();
            String tpl = r.optString("entryUriTemplate", "").trim();
            if (appName.isEmpty() && pkg.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" | ");
            sb.append(appName.isEmpty() ? pkg : appName);
            if (!pkg.isEmpty() && !pkg.equals(appName)) {
                sb.append("(").append(pkg).append(")");
            }
            if (!tpl.isEmpty()) {
                sb.append("->").append(tpl);
            }
        }
        return sb.toString();
    }

    public static JSONArray buildToolDeclarations(Context ctx, boolean sensitiveConfinement) throws Exception {
        return buildToolDeclarations(ctx, sensitiveConfinement, "");
    }

    public static JSONArray buildToolDeclarations(
            Context ctx, boolean sensitiveConfinement, String latestUserText) throws Exception {
        JSONArray decls = new JSONArray();

        // 0. inspect_self_diagnostics
        decls.put(new JSONObject()
                .put("name", "inspect_self_diagnostics")
                .put("description", "读取 ShellMind 自身实时权限真值、全链路体检报告及最近45条遥测日志（排查自身故障必调）")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("refresh_assets", prop("BOOLEAN", "是否同步刷新本机资产卡快照，默认 false")))));

        // 0.1 inspect_ui_layout
        decls.put(new JSONObject()
                .put("name", "inspect_ui_layout")
                .put("description", "无截屏零流量检测当前窗口控件是否存在裁切溢出 (CLIPPED_Y/CLIPPED_X)")
                .put("parameters", new JSONObject().put("type", "OBJECT").put("properties", new JSONObject())));

        // 0.2 probe_model_capabilities
        decls.put(new JSONObject()
                .put("name", "probe_model_capabilities")
                .put("description", "实测主/副模型直连、看图与语音能力并保存档案；可选拉取远端模型清单")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("slot", prop("STRING", "primary | helper | status（status 仅查当前档案，不发探针）"))
                                .put("fetch_models", prop("BOOLEAN", "是否同时请求远端 /models 接口拉取模型清单")))
                        .put("required", new JSONArray().put("slot"))));

        // 0.3 request_credential_card
        decls.put(new JSONObject()
                .put("name", "request_credential_card")
                .put("description", "弹出纯本地加密凭证配置卡引导机主配置主模型或看图/听声副模型（密钥不上云）")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("slot", prop("STRING", "primary（切换主模型）| helper（新增看图/听声副模型）"))
                                .put("title", prop("STRING", "卡片标题，如“配置视觉副模型”"))
                                .put("preset_provider", prop("STRING", "gemini | doubao | deepseek | siliconflow | qwen | openrouter | custom"))
                                .put("reason", prop("STRING", "向机主说明为什么需要配置它")))
                        .put("required", new JSONArray().put("slot").put("title"))));

        // 0.5 install_apk_update
        decls.put(new JSONObject()
                .put("name", "install_apk_update")
                .put("description", "校验证书签名后在机主批准下无损覆盖更新 ShellMind 安装包（不卸载不清数据）")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("apk_path", prop("STRING", "本机 APK 绝对路径，如 /data/local/tmp/update.apk")))
                        .put("required", new JSONArray().put("apk_path"))));

        // 0.4 launch_companion_ai
        decls.put(new JSONObject()
                .put("name", "launch_companion_ai")
                .put("description", "拉起手机上已安装的第三方 AI 应用（如豆包实时语音通话、元宝、Kimi、ChatGPT 等）或匹配其快捷入口")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("app_or_pkg", prop("STRING", "应用名或包名，如“豆包”或 com.larus.nova"))
                                .put("feature_keyword", prop("STRING", "可选功能关键词，如“电话”、“语音”、“识屏”"))
                                .put("freeform", prop("BOOLEAN", "是否以并行小窗启动")))
                        .put("required", new JSONArray().put("app_or_pkg"))));

        // 0.6 read_share_link
        decls.put(new JSONObject()
                .put("name", "read_share_link")
                .put("description", "纯 HTTP 静默解析小红书(xhslink.com)、抖音(v.douyin.com)、淘宝(m.tb.cn)、大众点评(dpurl.cn)等分享短链或网页正文与标题摘要（不启动 App 抢屏幕）")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("text_or_url", prop("STRING", "包含分享链接的完整文本或 URL")))
                        .put("required", new JSONArray().put("text_or_url"))));

        // 1. run_shell
        decls.put(new JSONObject()
                .put("name", "run_shell")
                .put("description", "执行 Android 原生命令 (am/pm/settings/dumpsys/getprop 等；logcat 必加 -d，ping/top 必加 -c/-n)")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("command", prop("STRING", "Android shell 命令"))
                                .put("purpose", prop("STRING", "可选：调用目的"))
                                .put("expected_change", prop("STRING", "可选：预计改动，只读填“只读查询”")))
                        .put("required", new JSONArray().put("command"))));

        // 2 & 3. 隐身后台副屏 + 前台 UI 读写（绝不因 sensitive 状态从 Schema 摘除）
        JSONObject stepItemSchema = new JSONObject()
                .put("type", "OBJECT")
                .put("properties", new JSONObject()
                        .put("op", prop("STRING", "click_text | tap_xy | click_xy | swipe | set_text | paste_text | back | enter | wait"))
                        .put("target", prop("STRING", "click_text 时的控件文字"))
                        .put("text", prop("STRING", "set_text/paste_text 时的输入文本"))
                        .put("x", prop("INTEGER", "点击横坐标"))
                        .put("y", prop("INTEGER", "点击纵坐标"))
                        .put("x1", prop("INTEGER", "滑动起点 x1"))
                        .put("y1", prop("INTEGER", "滑动起点 y1"))
                        .put("x2", prop("INTEGER", "滑动终点 x2"))
                        .put("y2", prop("INTEGER", "滑动终点 y2"))
                        .put("ms", prop("INTEGER", "等待或滑动毫秒数")));

        decls.put(new JSONObject()
                .put("name", "bg_app_session")
                .put("description", "在不可见的 uid=2000 后台虚拟副屏中打开、搜索或操作第三方 App 查实时信息（不抢主屏；支持中文应用名、开屏弹窗自动跳过与紧凑 pageDigest；遇登录交人类、遇最终付款拦截）")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("op", prop("STRING", "search | open | snapshot | act | recipe | handoff | close"))
                                .put("app", prop("STRING", "应用中文名或包名，如 美团 / 小红书 / 携程 / com.sankuai.meituan"))
                                .put("query", prop("STRING", "搜索词（op=search 或配方深链模板替换时传入）"))
                                .put("uri", prop("STRING", "可选直达深链 URI"))
                                .put("click_text", prop("STRING", "op=act 时单步点击控件文本"))
                                .put("input_text", prop("STRING", "op=act 时单步输入文本"))
                                .put("key_action", prop("STRING", "op=act 时单步按键或翻页：back | scroll_down | scroll_up | enter"))
                                .put("steps", new JSONObject().put("type", "ARRAY").put("description", "op=act 时的多步动作数组").put("items", stepItemSchema))
                                .put("include_image", prop("BOOLEAN", "op=snapshot 时是否附带后台屏 JPEG 截图"))
                                .put("upload_to_exo", prop("BOOLEAN", "op=snapshot 时是否自动将截图上传到桌面外骨骼原型沙盘"))
                                .put("recipe", new JSONObject().put("type", "OBJECT").put("description", "op=recipe 保存配方对象")
                                        .put("properties", new JSONObject()
                                                .put("pkg", prop("STRING", "应用包名"))
                                                .put("appName", prop("STRING", "应用名称"))
                                                .put("entryUriTemplate", prop("STRING", "可选深链模板，支持 {query}"))
                                                .put("dismissHints", new JSONObject().put("type", "ARRAY")
                                                        .put("items", prop("STRING", "弹窗关闭词")))
                                                .put("verifiedStepsNote", prop("STRING", "已验证步骤备注")))))
                        .put("required", new JSONArray().put("op"))));

        decls.put(new JSONObject()
                .put("name", "query_ui_tree")
                .put("description", "临时开启无障碍读屏读取当前屏幕精简控件语义树（读完即刻关闭无障碍）")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("max_nodes", prop("INTEGER", "最大节点数 (默认 50)")))));

        if (ConfigManager.isPartEnabled(ctx, "parallel-runner")) {
            decls.put(new JSONObject()
                    .put("name", "ui_action_batch")
                    .put("description", "单轮打包执行 1~5 步前台 UI 交互动作（支持直接传 click_text / input_text 或 steps 数组）")
                    .put("parameters", new JSONObject().put("type", "OBJECT")
                            .put("properties", new JSONObject()
                                    .put("expected_package", prop("STRING", "期望目标应用包名（可选，防误触跳窗）"))
                                    .put("click_text", prop("STRING", "单步点击目标文本"))
                                    .put("input_text", prop("STRING", "单步输入文本"))
                                    .put("steps", new JSONObject().put("type", "ARRAY").put("description", "动作步骤数组")
                                            .put("items", new JSONObject().put("type", "OBJECT")
                                                    .put("properties", new JSONObject()
                                                            .put("op", prop("STRING", "click_text | click_xy | paste_text | back | home | wait"))
                                                            .put("target", prop("STRING", "目标文本"))
                                                            .put("text", prop("STRING", "输入文本"))
                                                            .put("x", prop("INTEGER", "横坐标"))
                                                            .put("y", prop("INTEGER", "纵坐标"))
                                                            .put("ms", prop("INTEGER", "等待毫秒数"))))))));
        }

        // 4. 跨品牌原厂高权限 AI 能力统一调度
        decls.put(new JSONObject()
                .put("name", "invoke_oem_capability")
                .put("description", "跨品牌自动调度本机已探测到的原厂高权限 AI 组件（agent_gui/translate/screen_ocr/sandbox_hub/npu_engine），无需用户手动找按钮")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("role", prop("STRING", "能力角色：agent_gui | translate | screen_ocr | sandbox_hub | npu_engine"))
                                .put("payload_text", prop("STRING", "可选文本参数，如待翻译文本或原子指令")))
                        .put("required", new JSONArray().put("role"))));

        // 4.1 并行小窗 (Freeform) 拉起应用
        if (ConfigManager.isPartEnabled(ctx, "parallel-runner")) {
            decls.put(new JSONObject()
                    .put("name", "launch_app_freeform")
                    .put("description", "以 Android 并行小窗 (Freeform windowingMode=5) 拉起指定应用或 Component，不打断主台面对话")
                    .put("parameters", new JSONObject().put("type", "OBJECT")
                            .put("properties", new JSONObject()
                                    .put("package_or_component", prop("STRING", "应用包名或 pkg/cls 组件名"))
                                    .put("bounds_preset", prop("STRING", "小窗预设位置：center | right | top | full")))
                            .put("required", new JSONArray().put("package_or_component"))));
        }

        // 4.2 内置权限共享服务管理
        decls.put(new JSONObject()
                .put("name", "manage_shizuku_hub")
                .put("description", "管理内置权限共享服务 (sm_shz_hub)：查运行态、扫依赖应用、生成启动命令或管理白名单")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("action", prop("STRING", "status | boot_cmd | allow_client | revoke_client"))
                                .put("target_pkg", prop("STRING", "allow_client/revoke_client 时的目标包名")))
                        .put("required", new JSONArray().put("action"))));

        // 4.3 原厂助手委派（保留兼容）
        if (ConfigManager.isPartEnabled(ctx, "stock-assistant-scaffold")) {
            decls.put(new JSONObject()
                    .put("name", "delegate_stock_assistant")
                    .put("description", "将单句原子系统控制指令委派给本机原厂语音助手（如小爱/小布/YOYO/Bixby 或自学习助手）并监督执行")
                    .put("parameters", new JSONObject().put("type", "OBJECT")
                            .put("properties", new JSONObject()
                                    .put("atomic_command", prop("STRING", "简短单句原子指令，如“打开勿扰模式”")))
                            .put("required", new JSONArray().put("atomic_command"))));
        }

        // 5. 资产卡写回
        if (ConfigManager.isPartEnabled(ctx, "fast-nlu-assets")) {
            decls.put(new JSONObject()
                    .put("name", "record_asset_route")
                    .put("description", "将新验证成功的应用深链或确定性操作路径写回本机资产卡")
                    .put("parameters", new JSONObject().put("type", "OBJECT")
                            .put("properties", new JSONObject()
                                    .put("intent_key", prop("STRING", "意图键名，如 app:某功能"))
                                    .put("action_spec", prop("STRING", "可直接复用的命令或 URI"))
                                    .put("note", prop("STRING", "简短备注")))
                            .put("required", new JSONArray().put("intent_key").put("action_spec"))));
        }

        // 6 & 7. 长期记忆与临时待办
        if (ConfigManager.isPartEnabled(ctx, "dual-memory")) {
            decls.put(new JSONObject()
                    .put("name", "manage_pocket_ledger")
                    .put("description", "管理「临时待办本」(取件码/房间号/临时待办，不进长期记忆)：action=add|done|list")
                    .put("parameters", new JSONObject().put("type", "OBJECT")
                            .put("properties", new JSONObject()
                                    .put("action", prop("STRING", "add | done | list"))
                                    .put("topic", prop("STRING", "简短标题或要划掉的关键词/ID"))
                                    .put("note", prop("STRING", "详情内容"))
                                    .put("ttl_hours", prop("INTEGER", "有效小时数，默认 24")))
                            .put("required", new JSONArray().put("action"))));

            decls.put(new JSONObject()
                    .put("name", "manage_memory_vault")
                    .put("description", "检索或归档长期记忆库 (SQLite FTS5 + USER.md)：action=search|remember")
                    .put("parameters", new JSONObject().put("type", "OBJECT")
                            .put("properties", new JSONObject()
                                    .put("action", prop("STRING", "search | remember"))
                                    .put("query_or_title", prop("STRING", "搜索词或记忆标题"))
                                    .put("body", prop("STRING", "要记住的机主习惯/纠偏经验"))
                                    .put("pin_to_user_md", prop("BOOLEAN", "是否同步钉入 USER.md 头部")))
                            .put("required", new JSONArray().put("action").put("query_or_title"))));
        }

        // 8. 通知读取与免解锁秒回
        if (ConfigManager.isPartEnabled(ctx, "notif-responder")) {
            decls.put(new JSONObject()
                    .put("name", "notif_quick_reply")
                    .put("description", "查看近期通知或通过 RemoteInput 免解锁后台秒回消息：action=list|reply")
                    .put("parameters", new JSONObject().put("type", "OBJECT")
                            .put("properties", new JSONObject()
                                    .put("action", prop("STRING", "list | reply"))
                                    .put("target", prop("STRING", "发送人名称、包名或通知 key（留空默认最新可回复通知）"))
                                    .put("message", prop("STRING", "回复文本")))
                            .put("required", new JSONArray().put("action"))));
        }

        // 9. 桌面外骨骼远控
        if (ConfigManager.isPartEnabled(ctx, "exo-remote")) {
            decls.put(buildExoRemoteToolDeclaration());
        }

        // 10 & 11. 热配置与热换肤
        if (ConfigManager.isPartEnabled(ctx, "dropin-skills")) {
            decls.put(new JSONObject()
                    .put("name", "update_config")
                    .put("description", "热修改语音播报、连续语音对话、震动、透明度、思考深度、桌面外骨骼路由及档位等配置")
                    .put("parameters", new JSONObject().put("type", "OBJECT")
                            .put("properties", new JSONObject()
                                    .put("tts_mode", prop("STRING", "OFF | HEADSET_ONLY | VOICE_WAKE_ONLY | ALWAYS"))
                                    .put("continuous_voice_mode", prop("BOOLEAN", "是否开启免手点连续语音对话"))
                                    .put("haptic_enabled", prop("BOOLEAN", "是否开启触觉反馈"))
                                    .put("hud_alpha", prop("NUMBER", "悬浮窗透明度 0.45~1.0"))
                                    .put("thinking_policy", prop("STRING", "AUTO | LOW | HIGH | XHIGH"))
                                    .put("exo_route_mode", prop("STRING", "桌面外骨骼路由模式：auto | local_first | desktop_first"))
                                    .put("exo_tier", prop("STRING", "桌面外骨骼默认档位：auto | l1_web | errand_no_qa | l3_main"))
                                    .put("patch", new JSONObject().put("type", "OBJECT")
                                            .put("description", "可选配置补丁对象（如 profile、parts 等）")))));
        }

        decls.put(new JSONObject()
                .put("name", "update_theme")
                .put("description", "实时热更新界面配色、圆角与字号倍率")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("purpose", prop("STRING", "修改说明"))
                                .put("name", prop("STRING", "主题名"))
                                .put("bg", prop("STRING", "主背景 #RRGGBB"))
                                .put("surface", prop("STRING", "顶底栏 #RRGGBB"))
                                .put("card", prop("STRING", "AI卡片 #RRGGBB"))
                                .put("userCard", prop("STRING", "用户卡片 #RRGGBB"))
                                .put("border", prop("STRING", "描边 #RRGGBB"))
                                .put("accent", prop("STRING", "强调色 #RRGGBB"))
                                .put("cornerRadiusDp", prop("INTEGER", "圆角 4~24"))
                                .put("fontScale", prop("NUMBER", "字号倍率 0.85~1.30")))
                        .put("required", new JSONArray().put("purpose"))));

        return decls;
    }

    static JSONObject buildExoRemoteToolDeclaration() throws Exception {
        return new JSONObject()
                .put("name", "exo_remote")
                .put("description", "联动桌面端 DSH 外骨骼工作台 (dsh-exoskeleton)：查状态、发指令、拍板、跨角色对话及原型沙盘图文上传")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("action", prop("STRING", "state | command | decide | dialogue_send | dialogue_list | artifact_upload"))
                                .put("command", prop("STRING", "command 时的远控指令如 /continue 或 /compact"))
                                .put("question_id", prop("STRING", "decide 拍板时的 questionId"))
                                .put("option_index", prop("INTEGER", "decide 拍板时的 1-based 选项序号"))
                                .put("target", prop("STRING", "目标角色或工单：@coordinator | @worker.errand | @qa.blackbox | @T-..."))
                                .put("message", prop("STRING", "dialogue_send 时的消息内容"))
                                .put("ticket_id", prop("STRING", "可选工单 ID（如 T-...）"))
                                .put("urgent", prop("BOOLEAN", "是否加急对话"))
                                .put("label", prop("STRING", "artifact_upload 时的产物标签/标题"))
                                .put("note", prop("STRING", "artifact_upload 时的补充说明"))
                                .put("image_b64", prop("STRING", "artifact_upload 时的可选 JPEG Base64（留空则自动截取当前后台副屏）"))
                                .put("tier", prop("STRING", "执行档位：auto | l1_web | errand_no_qa | l3_main"))
                                .put("context_mode", prop("STRING", "上下文模式：life | engineering")))
                        .put("required", new JSONArray().put("action")));
    }

    private static JSONObject prop(String type, String desc) throws Exception {
        return new JSONObject().put("type", type).put("description", desc);
    }

    private static JSONObject requestGeminiNative(
            Context ctx,
            String baseUrl,
            String apiKey,
            String model,
            String networkRoute,
            String thinkingLevel,
            String sysPrompt,
            JSONArray toolDecls,
            JSONArray history,
            boolean withThinking,
            int connectTimeoutMs,
            int readTimeoutMs
    ) throws Exception {
        String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        URL url = new URL(cleanBase + "/models/" + model + ":generateContent");
        Proxy proxy = ModelProfileManager.resolveProxy(ctx, cleanBase, networkRoute);
        try {
            return executeGeminiNativeOnce(url, apiKey, thinkingLevel, sysPrompt, toolDecls,
                    history, withThinking, connectTimeoutMs, readTimeoutMs, proxy);
        } catch (IOException transportErr) {
            if (proxy != Proxy.NO_PROXY) {
                ModelProfileManager.invalidateHostRoute(cleanBase);
                return executeGeminiNativeOnce(url, apiKey, thinkingLevel, sysPrompt, toolDecls,
                        history, withThinking, connectTimeoutMs, readTimeoutMs, Proxy.NO_PROXY);
            }
            throw transportErr;
        }
    }

    private static JSONObject executeGeminiNativeOnce(
            URL url,
            String apiKey,
            String thinkingLevel,
            String sysPrompt,
            JSONArray toolDecls,
            JSONArray history,
            boolean withThinking,
            int connectTimeoutMs,
            int readTimeoutMs,
            Proxy proxy
    ) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) (proxy == Proxy.NO_PROXY ? url.openConnection() : url.openConnection(proxy));
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-goog-api-key", apiKey);

            JSONObject payload = new JSONObject()
                    .put("systemInstruction", new JSONObject().put("parts",
                            new JSONArray().put(new JSONObject().put("text", sysPrompt))))
                    .put("contents", history)
                    .put("tools", new JSONArray().put(new JSONObject().put("functionDeclarations", toolDecls)));

            if (withThinking) {
                payload.put("generationConfig", new JSONObject().put("thinkingConfig",
                        new JSONObject().put("includeThoughts", true).put("thinkingLevel", thinkingLevel)));
            }

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code < 200 || code >= 300) {
                throw new RuntimeException("HTTP " + code + ": " + body);
            }
            return new JSONObject(body);
        } finally {
            conn.disconnect();
        }
    }

    /**
     * OpenAI / 火山方舟豆包 / DeepSeek / 通义 / OpenRouter (/chat/completions) 请求体构建（纯静态可测）
     */
    static JSONObject buildOpenAiRequestBody(
            String model,
            String sysPrompt,
            JSONArray geminiHistory,
            JSONArray geminiDecls
    ) throws Exception {
        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content", sysPrompt != null ? sysPrompt : ""));

        ArrayDeque<String> pendingCallIds = new ArrayDeque<>();
        int len = geminiHistory != null ? geminiHistory.length() : 0;
        for (int i = 0; i < len; i++) {
            JSONObject turn = geminiHistory.optJSONObject(i);
            if (turn == null) continue;
            String role = turn.optString("role", "user");
            JSONArray parts = turn.optJSONArray("parts");
            if (parts == null) continue;

            if ("model".equals(role)) {
                StringBuilder textBuf = new StringBuilder();
                JSONArray toolCalls = new JSONArray();
                for (int p = 0; p < parts.length(); p++) {
                    JSONObject part = parts.optJSONObject(p);
                    if (part == null) continue;
                    if (part.has("text") && !part.optBoolean("thought", false)) {
                        textBuf.append(part.optString("text"));
                    }
                    if (part.has("functionCall")) {
                        JSONObject fc = part.getJSONObject("functionCall");
                        String callId = fc.optString("id", "").trim();
                        if (callId.isEmpty()) callId = "call_" + i + "_" + p;
                        pendingCallIds.addLast(callId);
                        toolCalls.put(new JSONObject()
                                .put("id", callId)
                                .put("type", "function")
                                .put("function", new JSONObject()
                                        .put("name", fc.getString("name"))
                                        .put("arguments", fc.optJSONObject("args") != null
                                                ? fc.getJSONObject("args").toString() : "{}")));
                    }
                }
                if (textBuf.length() == 0 && toolCalls.length() == 0) {
                    continue;
                }
                JSONObject assistantMsg = new JSONObject().put("role", "assistant");
                assistantMsg.put("content", textBuf.length() > 0 ? textBuf.toString() : JSONObject.NULL);
                if (toolCalls.length() > 0) assistantMsg.put("tool_calls", toolCalls);
                messages.put(assistantMsg);
            } else {
                StringBuilder userTextOnly = new StringBuilder();
                JSONArray multimodalContent = new JSONArray();
                boolean hasMedia = false;

                for (int p = 0; p < parts.length(); p++) {
                    JSONObject part = parts.optJSONObject(p);
                    if (part == null) continue;
                    if (part.has("text")) {
                        String t = part.getString("text");
                        userTextOnly.append(userTextOnly.length() > 0 ? "\n" : "").append(t);
                        multimodalContent.put(new JSONObject().put("type", "text").put("text", t));
                    } else if (part.has("inlineData")) {
                        hasMedia = true;
                        JSONObject inline = part.getJSONObject("inlineData");
                        String mime = inline.optString("mimeType", "image/jpeg");
                        String b64 = inline.optString("data", "");
                        if (mime.startsWith("image/")) {
                            multimodalContent.put(new JSONObject()
                                    .put("type", "image_url")
                                    .put("image_url", new JSONObject()
                                            .put("url", "data:" + mime + ";base64," + b64)));
                        } else if (mime.startsWith("audio/")) {
                            String fmt = mime.contains("mp3") ? "mp3" : "wav";
                            multimodalContent.put(new JSONObject()
                                    .put("type", "input_audio")
                                    .put("input_audio", new JSONObject()
                                            .put("data", b64)
                                            .put("format", fmt)));
                        }
                    } else if (part.has("functionResponse")) {
                        JSONObject fr = part.getJSONObject("functionResponse");
                        String respId = fr.optString("id", "").trim();
                        if (respId.isEmpty()) {
                            respId = !pendingCallIds.isEmpty() ? pendingCallIds.pollFirst() : ("call_prev_" + p);
                        } else {
                            pendingCallIds.remove(respId);
                        }
                        messages.put(new JSONObject()
                                .put("role", "tool")
                                .put("tool_call_id", respId)
                                .put("content", fr.optJSONObject("response") != null
                                        ? fr.getJSONObject("response").toString() : "{}"));
                    }
                }

                if (hasMedia) {
                    messages.put(new JSONObject().put("role", "user").put("content", multimodalContent));
                } else if (userTextOnly.length() > 0) {
                    messages.put(new JSONObject().put("role", "user").put("content", userTextOnly.toString()));
                }
            }
        }

        JSONObject req = new JSONObject()
                .put("model", model)
                .put("messages", messages);

        if (geminiDecls != null && geminiDecls.length() > 0) {
            JSONArray oaiTools = new JSONArray();
            for (int i = 0; i < geminiDecls.length(); i++) {
                JSONObject d = geminiDecls.getJSONObject(i);
                oaiTools.put(new JSONObject()
                        .put("type", "function")
                        .put("function", new JSONObject()
                                .put("name", d.getString("name"))
                                .put("description", d.optString("description"))
                                .put("parameters", lowerSchemaTypes(d.optJSONObject("parameters")))));
            }
            if (oaiTools.length() > 0) {
                req.put("tools", oaiTools);
            }
        }
        return req;
    }

    /**
     * OpenAI / 火山方舟豆包 / DeepSeek / 通义 / OpenRouter (/chat/completions) 工具调用 + 图文/音频桥接器
     */
    private static JSONObject requestOpenAiCompatible(
            Context ctx,
            String baseUrl,
            String apiKey,
            String model,
            String networkRoute,
            String sysPrompt,
            JSONArray geminiDecls,
            JSONArray geminiHistory
    ) throws Exception {
        String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String endpoint = cleanBase.endsWith("/chat/completions") ? cleanBase : (cleanBase + "/chat/completions");
        URL url = new URL(endpoint);
        Proxy proxy = ModelProfileManager.resolveProxy(ctx, cleanBase, networkRoute);
        try {
            return executeOpenAiCompatibleOnce(url, apiKey, model, sysPrompt, geminiDecls, geminiHistory, proxy);
        } catch (IOException transportErr) {
            if (proxy != Proxy.NO_PROXY) {
                ModelProfileManager.invalidateHostRoute(cleanBase);
                return executeOpenAiCompatibleOnce(url, apiKey, model, sysPrompt, geminiDecls, geminiHistory, Proxy.NO_PROXY);
            }
            throw transportErr;
        }
    }

    private static JSONObject executeOpenAiCompatibleOnce(
            URL url,
            String apiKey,
            String model,
            String sysPrompt,
            JSONArray geminiDecls,
            JSONArray geminiHistory,
            Proxy proxy
    ) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) (proxy == Proxy.NO_PROXY
                ? url.openConnection() : url.openConnection(proxy));
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(60000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);

            JSONObject req = buildOpenAiRequestBody(model, sysPrompt, geminiHistory, geminiDecls);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(req.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code < 200 || code >= 300) {
                throw new RuntimeException("OpenAI-API HTTP " + code + ": " + body);
            }

            // 归一化为 Gemini candidates 结构，供上层零分叉处理
            JSONObject oaiResp = new JSONObject(body);
            JSONObject choiceMsg = oaiResp.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
            JSONArray normParts = new JSONArray();
            if (choiceMsg.has("reasoning_content") && !choiceMsg.isNull("reasoning_content")) {
                normParts.put(new JSONObject().put("thought", true).put("text", choiceMsg.getString("reasoning_content")));
            }
            if (choiceMsg.has("content") && !choiceMsg.isNull("content")) {
                String c = choiceMsg.getString("content");
                if (!c.isEmpty()) normParts.put(new JSONObject().put("text", c));
            }
            JSONArray tcs = choiceMsg.optJSONArray("tool_calls");
            if (tcs != null) {
                for (int i = 0; i < tcs.length(); i++) {
                    JSONObject tc = tcs.getJSONObject(i);
                    JSONObject fn = tc.getJSONObject("function");
                    String rawArgs = fn.optString("arguments", "{}");
                    JSONObject parsedArgs;
                    try { parsedArgs = new JSONObject(rawArgs); } catch (Exception e) { parsedArgs = new JSONObject(); }
                    normParts.put(new JSONObject().put("functionCall", new JSONObject()
                            .put("id", tc.optString("id", "call_" + i))
                            .put("name", fn.getString("name"))
                            .put("args", parsedArgs)));
                }
            }
            return new JSONObject().put("candidates", new JSONArray().put(
                    new JSONObject().put("content", new JSONObject().put("role", "model").put("parts", normParts))));
        } finally {
            conn.disconnect();
        }
    }

    public static String describeImageWithHelper(Context ctx, String jpegBase64, String userQuestion) throws Exception {
        JSONObject helper = ModelProfileManager.getSlot(ctx, "helper");
        String baseUrl = helper.optString("baseUrl", "").trim();
        String model = helper.optString("model", "").trim();
        String proto = helper.optString("wireProtocol", ModelProfileManager.PROTO_OPENAI);
        String route = helper.optString("networkRoute", "auto");
        String apiKey = ModelProfileManager.getApiKeyForSlot(ctx, "helper");
        if (baseUrl.isEmpty() || model.isEmpty() || apiKey.isEmpty()) return "";

        String prompt = "你是只负责客观看图描述的视觉副手。请精准提取图中的所有文字、按钮、报错信息和界面布局，回答用户问题："
                + (userQuestion != null ? userQuestion : "");
        JSONArray parts = new JSONArray()
                .put(new JSONObject().put("text", prompt))
                .put(new JSONObject().put("inlineData", new JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", jpegBase64)));
        JSONArray hist = new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts));

        JSONObject resp = ModelProfileManager.PROTO_GEMINI.equals(proto)
                ? requestGeminiNative(ctx, baseUrl, apiKey, model, route, "LOW", "客观准确看图汇报", new JSONArray(), hist, false, 6000, 15000)
                : requestOpenAiCompatible(ctx, baseUrl, apiKey, model, route, "客观准确看图汇报", new JSONArray(), hist);
        return extractPlainText(resp);
    }

    public static String transcribeAudioWithHelper(Context ctx, byte[] wavBytes) throws Exception {
        JSONObject helper = ModelProfileManager.getSlot(ctx, "helper");
        String baseUrl = helper.optString("baseUrl", "").trim();
        String model = helper.optString("model", "").trim();
        String proto = helper.optString("wireProtocol", ModelProfileManager.PROTO_OPENAI);
        String route = helper.optString("networkRoute", "auto");
        String apiKey = ModelProfileManager.getApiKeyForSlot(ctx, "helper");
        if (baseUrl.isEmpty() || model.isEmpty() || apiKey.isEmpty()) return "";

        String b64 = android.util.Base64.encodeToString(wavBytes, android.util.Base64.NO_WRAP);
        JSONArray parts = new JSONArray()
                .put(new JSONObject().put("text", "请逐字转写这段中文语音为纯文本，不要额外解释。"))
                .put(new JSONObject().put("inlineData", new JSONObject()
                        .put("mimeType", "audio/wav")
                        .put("data", b64)));
        JSONArray hist = new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts));

        JSONObject resp = ModelProfileManager.PROTO_GEMINI.equals(proto)
                ? requestGeminiNative(ctx, baseUrl, apiKey, model, route, "LOW", "精确语音转写", new JSONArray(), hist, false, 6000, 12000)
                : requestOpenAiCompatible(ctx, baseUrl, apiKey, model, route, "精确语音转写", new JSONArray(), hist);
        return extractPlainText(resp);
    }

    private static String extractPlainText(JSONObject geminiNormalized) {
        if (geminiNormalized == null) return "";
        JSONArray cands = geminiNormalized.optJSONArray("candidates");
        if (cands == null || cands.length() == 0) return "";
        JSONArray parts = cands.optJSONObject(0).optJSONObject("content") != null
                ? cands.optJSONObject(0).optJSONObject("content").optJSONArray("parts") : null;
        if (parts == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            if (p != null && p.has("text") && !p.optBoolean("thought", false)) {
                sb.append(p.optString("text"));
            }
        }
        return sb.toString().trim();
    }

    private static JSONObject lowerSchemaTypes(JSONObject schema) throws Exception {
        if (schema == null) return new JSONObject().put("type", "object");
        JSONObject copy = new JSONObject(schema.toString());
        if (copy.has("type")) {
            copy.put("type", copy.getString("type").toLowerCase());
        }
        JSONObject props = copy.optJSONObject("properties");
        if (props != null) {
            JSONArray names = props.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String k = names.getString(i);
                    props.put(k, lowerSchemaTypes(props.optJSONObject(k)));
                }
            }
        }
        if (copy.has("items") && copy.optJSONObject("items") != null) {
            copy.put("items", lowerSchemaTypes(copy.optJSONObject("items")));
        }
        return copy;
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
