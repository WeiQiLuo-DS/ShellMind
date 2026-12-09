package io.github.shellmind;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;

/**
 * 鲁班多模型容灾路由器 (AiRouterClient)：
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

    public static boolean isOpenAiProtocol(Context ctx, String baseUrl) {
        String proto = ModelProfileManager.inferProtocol(baseUrl, ConfigManager.getApiProtocol(ctx));
        return ModelProfileManager.PROTO_OPENAI.equals(proto);
    }

    public static String resolveAdaptiveThinking(Context ctx, String explicitLevel, String latestUserText) {
        String policy = ConfigManager.getThinkingPolicy(ctx);
        if (!"AUTO".equalsIgnoreCase(policy)) {
            return policy;
        }
        if (latestUserText == null || latestUserText.length() < 22) {
            return "LOW";
        }
        if (latestUserText.contains("分析") || latestUserText.contains("排查")
                || latestUserText.contains("然后") || latestUserText.contains("脚本")
                || latestUserText.length() > 60) {
            return explicitLevel != null && !explicitLevel.isEmpty() ? explicitLevel : "HIGH";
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
        ModelProfileManager.syncPrimaryFromPrefs(ctx);
        JSONObject primarySlot = ModelProfileManager.getSlot(ctx, "primary");
        String slotRoute = primarySlot.optString("networkRoute", "auto");
        boolean openAiMode = ModelProfileManager.PROTO_OPENAI.equals(primarySlot.optString("wireProtocol"))
                || isOpenAiProtocol(ctx, baseUrl);
        String effectiveThink = resolveAdaptiveThinking(ctx, thinkingLevel, latestUserText);
        String sysPrompt = buildFrozenSystemInstruction(ctx, modeDesc, currentThemeJson, sensitiveScreenConfinement);
        JSONArray toolDecls = buildToolDeclarations(ctx, sensitiveScreenConfinement);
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
        Exception lastErr = null;
        for (int i = 0; i < models.size(); i++) {
            String candidateModel = models.get(i);
            boolean first = (i == 0);
            int connTimeout = first ? 6000 : 8000;
            int readTimeout = candidateModel.startsWith("gemini-4") ? 90000 : (first ? 45000 : 60000);
            try {
                JSONObject resp = requestGeminiNative(
                        ctx, baseUrl, apiKey, candidateModel, slotRoute, effectiveThink, sysPrompt, toolDecls,
                        history, candidateModel.startsWith("gemini-4"), connTimeout, readTimeout);
                ModelProfileManager.markCapabilitySupportedOn200(
                        ctx, "primary", mediaModality, ModelProfileManager.PROTO_GEMINI);
                return new RouteResponse(resp, candidateModel, !first);
            } catch (Exception e) {
                lastErr = e;
                String msg = e.getMessage() != null ? e.getMessage() : "";
                if (msg.contains("HTTP 400") && msg.toLowerCase().contains("thinking")) {
                    try {
                        JSONObject resp = requestGeminiNative(
                                ctx, baseUrl, apiKey, candidateModel, slotRoute, effectiveThink, sysPrompt, toolDecls,
                                history, false, connTimeout, readTimeout);
                        ModelProfileManager.markCapabilitySupportedOn200(
                                ctx, "primary", mediaModality, ModelProfileManager.PROTO_GEMINI);
                        return new RouteResponse(resp, candidateModel, !first);
                    } catch (Exception retryErr) {
                        lastErr = retryErr;
                        msg = retryErr.getMessage() != null ? retryErr.getMessage() : "";
                    }
                }
                if (!mediaModality.isEmpty() && isModalityRejectedHttp(msg)) {
                    ModelProfileManager.markCapabilityUnsupportedOn400(ctx, "primary", mediaModality);
                    throw new UnsupportedModalityException(mediaModality, msg);
                }
                boolean retryable = (e instanceof SocketTimeoutException)
                        || msg.contains("HTTP 503") || msg.contains("HTTP 429")
                        || msg.contains("HTTP 502") || msg.contains("HTTP 504")
                        || msg.contains("UNAVAILABLE") || msg.contains("RESOURCE_EXHAUSTED");
                if (!retryable) {
                    throw e;
                }
            }
        }
        throw lastErr != null ? lastErr : new RuntimeException("所有候选模型均不可用");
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
        sb.append("你是手机版鲁班工作台 (ShellMind v2.4) 的混合型 AI 大管家，运行在 Android 本地高权限通道：").append(modeDesc).append("。\n")
                .append("## 混合型大管家核心准则（对话即调度 · 引导人类配置）\n")
                .append("0. **自身家底与声明档案**：原版 Shizuku 已卸载，本应用自带永久火种 (`SEED✓`)；排障自身问题必先调 `inspect_self_diagnostics`（含实时 `modelProfile` 能力真值）；排查本机界面裁切/重叠时必调 `inspect_ui_layout`（0 视觉 Token 精准定位）。\n")
                .append("1. **直达优先 (P0/P1)**：优先 URL Scheme、X 光静态 shortcuts、`am start`、`settings put` 一步直达，省去 UI 摸索。\n")
                .append("2. **能力探针与引导配 Key 红线**：当主模型不支持看图/直听，或机主要切换豆包/DeepSeek/自定义模型时，先调 `probe_model_capabilities` 测通；**严禁让机主在聊天框发送明文 API Key**，必须调 `request_credential_card` 弹出纯本地加密配置卡。\n")
                .append("3. **跨品牌 OEM 与第三方协同**：翻译/识屏/中转/原厂任务调 `invoke_oem_capability`；需要跟手机里已装的豆包/ChatGPT/Kimi 实时语音通话或协同识图时调 `launch_companion_ai`。\n")
                .append("4. **并行小窗与隐身中枢**：第三方应用并行操作调 `launch_app_freeform`；Shizuku 白名单/供血调 `manage_shizuku_hub`；同签名 APK 升级调 `install_apk_update`。\n")
                .append("5. **闭环写回与双账本**：跑通的新路径调 `record_asset_route` 写回实现 `<1ms` 端侧快反射；临时事项记入 `manage_pocket_ledger`，长期偏好/纠偏写入 `manage_memory_vault`。\n")
                .append("6. **诚实简洁**：只陈述工具核验过的真实结果，用紧凑清晰的 Markdown 回复，当前主题 JSON：").append(currentThemeJson).append("\n\n");

        if (sensitiveConfinement) {
            sb.append("⚠ **当前处于支付收银台/密码键盘安全收束态**：已从物理上禁用屏幕自动点击工具，请引导机主本人完成支付或密码验证。\n\n");
        }

        // 会话级冻结资产卡快照 + 机主长期记忆快照（保护 96%+ KV Cache）
        sb.append(DeviceAssetCard.getFrozenPromptBlock(ctx)).append("\n");
        if (ConfigManager.isPartEnabled(ctx, "dual-memory")) {
            sb.append("### 机主长期偏好快照 (USER.md)\n")
                    .append(DualMemoryVault.getFrozenUserMarkdown(ctx)).append("\n");
        }
        return sb.toString();
    }

    public static JSONArray buildToolDeclarations(Context ctx, boolean sensitiveConfinement) throws Exception {
        JSONArray decls = new JSONArray();

        // 0. inspect_self_diagnostics (应用自身架构、火种权限真值、6缝体检与内部语音/悬浮球错误日志自省工具)
        decls.put(new JSONObject()
                .put("name", "inspect_self_diagnostics")
                .put("description", "读取 ShellMind 自身实时权限真值、6缝全链路体检报告及内部语音引擎/悬浮球最近45条毫秒级遥测日志（排查自身故障必调）")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("refresh_assets", prop("BOOLEAN", "是否同步刷新本机资产卡快照，默认 false")))));

        // 0.1 inspect_ui_layout (0 视觉 Token 本机 UI 几何排版自检)
        decls.put(new JSONObject()
                .put("name", "inspect_ui_layout")
                .put("description", "无需截屏和视觉Token，直接检测当前 ShellMind 前台窗口所有按钮和文字控件是否存在上下/左右裁切溢出 (CLIPPED_Y/CLIPPED_X)")
                .put("parameters", new JSONObject().put("type", "OBJECT").put("properties", new JSONObject())));

        // 0.2 probe_model_capabilities (模型协议与多模态能力实测探针)
        decls.put(new JSONObject()
                .put("name", "probe_model_capabilities")
                .put("description", "实测当前主模型或视觉/语音副手模型的网络直连、看图、语音直听与ASR能力并持久化到 model-profile.json；可选拉取可用模型列表")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("slot", prop("STRING", "primary | helper | status（status 仅查当前档案，不发探针）"))
                                .put("fetch_models", prop("BOOLEAN", "是否同时请求远端 /models 接口拉取模型清单")))
                        .put("required", new JSONArray().put("slot"))));

        // 0.3 request_credential_card (纯本地安全凭证配置卡，保护 Key 绝不进云端上下文)
        decls.put(new JSONObject()
                .put("name", "request_credential_card")
                .put("description", "在聊天流中弹出纯本地加密凭证配置卡引导机主配置主模型或视觉/语音副模型（密钥仅存本机，绝不上云）。仅返回脱敏能力结论")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("slot", prop("STRING", "primary（切换主模型）| helper（新增看图/听声副模型）"))
                                .put("title", prop("STRING", "卡片标题，如“配置视觉副模型”"))
                                .put("preset_provider", prop("STRING", "gemini | doubao | deepseek | siliconflow | qwen | openrouter | custom"))
                                .put("reason", prop("STRING", "向机主说明为什么需要配置它")))
                        .put("required", new JSONArray().put("slot").put("title"))));

        // 0.4 launch_companion_ai (调度本机第三方多模态/实时通话 AI 应用)
        decls.put(new JSONObject()
                .put("name", "launch_companion_ai")
                .put("description", "拉起手机上已安装的第三方 AI 应用（如豆包实时语音通话、元宝、Kimi、ChatGPT 等）或匹配其快捷入口")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("app_or_pkg", prop("STRING", "应用名或包名，如“豆包”或 com.larus.nova"))
                                .put("feature_keyword", prop("STRING", "可选功能关键词，如“电话”、“语音”、“识屏”"))
                                .put("freeform", prop("BOOLEAN", "是否以并行小窗启动")))
                        .put("required", new JSONArray().put("app_or_pkg"))));

        // 0.5 install_apk_update (同签名安全覆盖安装自更新)
        decls.put(new JSONObject()
                .put("name", "install_apk_update")
                .put("description", "校验证书签名与文件存在后，在机主当面批准下调用 pm install -r 无损覆盖更新 ShellMind 安装包（严禁卸载清数据）")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("apk_path", prop("STRING", "本机 APK 绝对路径，如 /data/local/tmp/update.apk")))
                        .put("required", new JSONArray().put("apk_path"))));

        // 1. run_shell
        decls.put(new JSONObject()
                .put("name", "run_shell")
                .put("description", "执行 Android 原生命令 (am/pm/settings/dumpsys/getprop 等；logcat 必加 -d，ping/top 必加 -c/-n)")
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject()
                                .put("purpose", prop("STRING", "调用目的"))
                                .put("command", prop("STRING", "Android shell 命令"))
                                .put("expected_change", prop("STRING", "预计改动，只读填“只读查询”")))
                        .put("required", new JSONArray().put("purpose").put("command").put("expected_change"))));

        // 2 & 3. UI 树读取与批量动作 + 隐身后台副屏会话（敏感密码/收银台界面物理摘除！）
        if (!sensitiveConfinement) {
            decls.put(new JSONObject()
                    .put("name", "bg_app_session")
                    .put("description", "在不可见的 uid=2000 后台虚拟副屏中打开并操作第三方 App 查实时信息（不抢用户主屏；支持深层 H5/小程序控件读取、内存抓图及经验配方读写；遇验证交人类、遇支付停机）")
                    .put("parameters", new JSONObject().put("type", "OBJECT")
                            .put("properties", new JSONObject()
                                    .put("op", prop("STRING", "bg_open | bg_snapshot | bg_act_batch | bg_recipe | bg_handoff_human | bg_close"))
                                    .put("args_json", prop("STRING", "JSON 参数对象字符串，如 {\"pkg\":\"com.sankuai.meituan\",\"uri\":\"...\"}")))
                            .put("required", new JSONArray().put("op"))));

            decls.put(new JSONObject()
                    .put("name", "query_ui_tree")
                    .put("description", "毫秒级脉冲开启无障碍读取当前屏幕精简控件语义树（读完即刻归零关闭无障碍）")
                    .put("parameters", new JSONObject().put("type", "OBJECT")
                            .put("properties", new JSONObject()
                                    .put("max_nodes", prop("INTEGER", "最大节点数 (默认 50)")))));

            if (ConfigManager.isPartEnabled(ctx, "parallel-runner")) {
                decls.put(new JSONObject()
                        .put("name", "ui_action_batch")
                        .put("description", "单轮打包执行 1~5 步 UI 交互动作（联动目标光环；若中途窗口包名异常跳变自动中止剩余步骤）")
                        .put("parameters", new JSONObject().put("type", "OBJECT")
                                .put("properties", new JSONObject()
                                        .put("expected_package", prop("STRING", "期望目标应用包名（可选，防误触跳窗）"))
                                        .put("steps_json", prop("STRING", "JSON 数组字符串，每项形如 {\"op\":\"click_text|click_xy|paste_text|back|home|wait\",\"target\":\"搜索\",\"x\":540,\"y\":960}")))
                                .put("required", new JSONArray().put("steps_json"))));
            }
        }

        // 4. 跨品牌原厂高权限 AI 能力统一调度（混合大管家核心工具）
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

        // 4.2 Shizuku 隐身兼容中枢管理
        decls.put(new JSONObject()
                .put("name", "manage_shizuku_hub")
                .put("description", "管理 Shizuku 隐身供血中枢 (sm_shz_hub)：查询运行态、扫描依赖 Shizuku 的本机应用、生成启动命令或管理白名单")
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

        // 6 & 7. 双账本记忆
        if (ConfigManager.isPartEnabled(ctx, "dual-memory")) {
            decls.put(new JSONObject()
                    .put("name", "manage_pocket_ledger")
                    .put("description", "管理「一本多相瞬态跑腿账本」(取件码/房间号/临时待办，不进长期记忆)：action=add|done|list")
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

        // 9. 桌面鲁班远控
        if (ConfigManager.isPartEnabled(ctx, "luban-remote")) {
            decls.put(new JSONObject()
                    .put("name", "luban_remote")
                    .put("description", "联动电脑桌面端鲁班工作台 (dsh-luban :8952)：action=state|command|decide")
                    .put("parameters", new JSONObject().put("type", "OBJECT")
                            .put("properties", new JSONObject()
                                    .put("action", prop("STRING", "state | command | decide"))
                                    .put("command", prop("STRING", "远控指令如 /continue 或 /compact"))
                                    .put("question_id", prop("STRING", "decide 拍板时的 questionId"))
                                    .put("option_index", prop("INTEGER", "decide 拍板时的 1-based 选项序号")))
                            .put("required", new JSONArray().put("action"))));
        }

        // 10 & 11. 热配置与热换肤
        if (ConfigManager.isPartEnabled(ctx, "dropin-skills")) {
            decls.put(new JSONObject()
                    .put("name", "update_config")
                    .put("description", "实时热修改 ShellMind 档位、TTS 播报模式(OFF/HEADSET_ONLY/VOICE_WAKE_ONLY/ALWAYS)、12零件开关或透明度")
                    .put("parameters", new JSONObject().put("type", "OBJECT")
                            .put("properties", new JSONObject()
                                    .put("patch_json", prop("STRING", "配置补丁 JSON，如 {\"tts_mode\":\"HEADSET_ONLY\",\"profile\":\"HEADSET_VOICE\"}")))
                            .put("required", new JSONArray().put("patch_json"))));
        }

        decls.put(new JSONObject()
                .put("name", "update_theme")
                .put("description", "实时热更新界面主题颜色、圆角与字号倍率")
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
        Proxy proxy = ModelProfileManager.resolveProxy(ctx, cleanBase, networkRoute);
        HttpURLConnection conn = (HttpURLConnection) (proxy == Proxy.NO_PROXY
                ? new URL(endpoint).openConnection() : new URL(endpoint).openConnection(proxy));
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
