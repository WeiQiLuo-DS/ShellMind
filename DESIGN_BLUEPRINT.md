# ShellMind 架构设计蓝图 (`v3.1.1`)

> 本文件描述 **ShellMind（随身鲁班）`v3.1.1`** 的真实工程架构、零硬编码设备原生应用解析、零固定端口假设的动态端口协商、通用标准 Streamable-HTTP MCP (`/mcp`) 与自描述伴侣网关、离屏后台副屏引擎、安全红线及桌面端 **[DSH 鲁班工作台 (`dsh-luban`)](https://github.com/WeiQiLuo-HIAS/dsh-luban)** 联合契约（Joint Contract v2 / v3）。

---

## 1. 设计哲学与核心定位

- **核心定位**：免 Root Android 原生多会话 AI 管家、**通用自描述 MCP 手机伴侣** & 桌面鲁班工作台无线伴侣，纯 Java 原生构建（零 Termux 依赖、零遥测上报、零商业包名硬编码、零固定端口硬编码假定）。
- **四大设计哲学**：
  1. **动作层真红线（不搞形式主义弹窗墙）**：浏览页面、查看价格、点击返回与翻页一律放行；仅在真正点击「立即支付 / 确认付款」按钮或系统安全密码键盘弹出时，在动作执行层物理冻结并挂起为可恢复检查点（MCP 中对应 `mobile_handoff`）。
  2. **100% 零商业包名硬编码**：核心引擎不内置任何商业包名白名单或别名映射表，完全依赖设备端 `PackageManager` 实时应用标签、`DeviceAssetCard`、按需 `bg_catalog` 目录检索与用户自己沉淀的 `AppRecipeVault` 配方。
  3. **自描述通用 MCP 与客户端无关接入**：手机端直接暴露 `/mcp`、`/companion/manifest` 与 `/companion/skill.md`，配合「📋 复制 AI 接入引导卡」，让任意 MCP 兼容客户端按自身原生方式接入，不硬编码任何外部 IDE 目录或工具配置路径。
  4. **省 Token 与上下文卫生**：首轮冻结静态《本机资产卡》与 `USER.md` 保护 KV Cache；`bg_snapshot` 默认返回紧凑 `pageDigest` 与 JPEG 截图（MCP 中自动分离 `text` 块与标准 `image/jpeg` 块），并建议多步 UI 探索交由隔离轻量任务执行、只返回精简摘要。

---

## 2. 移动端原生多会话调度底座 (`HarnessSessionStore`)

- **持久化目录结构**：
  - `files/harness_sessions/index.json`：维护全量会话元数据（`id`、`title`、状态 `idle/running/paused_checkpoint`、断点上下文 `checkpoint`、消息计数、时间戳）与 `activeSessionId`。
  - `files/harness_sessions/<sessionId>/timeline.jsonl`：单调追加渲染事件流（`user` / `thought` / `tool` / `checkpoint` / `assistant` / `system`），超大 base64 多模态附件落盘前外部归档，避免撑爆索引。
  - `files/harness_sessions/<sessionId>/llm_history.json`：标准多轮模型上下文。
- **上下文压缩 (`/compact`) 与 Markdown 导出 (`/export`)**：
  - `compactLlmHistory(rootDir, sessionId, keepRecentTurns)` 严格在「干净的用户纯文本轮次（`isCleanTextUserTurn`）」处切分保留边界，**绝不切片到孤立的 `functionResponse` 或 `model` 轮次上**；被裁剪的历史自动生成 `[前序会话归档摘要]` 对话头并写入时间轴系统事件。
  - `exportSessionMarkdown(rootDir, sessionId)` 将会话元信息与 `timeline.jsonl` 导出为可分享的结构化 Markdown 文档。
- **双端一致与断点续跑**：
  - `MainActivity` 与悬浮窗 `OverlayHudManager` 读写同一 `activeSessionId`，切出悬浮球继续语音/文字对话零割裂。
  - 遇到登录、滑块或最终支付确认时挂起会话并渲染 **`▶ 我处理完了，继续执行`** 检查点卡片，机主处理完后一键接续执行。
  - 语音占位标题（`"🎙 [语音"` 前缀）会在下一轮真实文字输入到来时自动升级为语义化会话标题。

---

## 3. 真 `PUBLIC` 离屏后台副屏与零硬编码应用解析引擎

- **系统上下文预热与 `PUBLIC` 标志梯队 (`ShellUserService` + `StealthShizukuServer`)**：
  - `StealthShizukuServer` 在主 `Looper` 启动阶段即调用 `prewarmSystemContextOnMainLooper()` 预热系统上下文（Binder 工作线程未命中时跨线程同步初始化并附带 `getContextInitStatus()` 诊断），消除 `no_system_context` 建屏失败。
  - `ShellUserService.ensureBgDisplay(...)` 按优先不含受限标志的通用 AOSP `PUBLIC` 标志梯队创建 `VirtualDisplay`（`1|8|64|128|256|1024` → `1|8|64|256` → `1|8|256` → `1|8` → `1`），并实时上报 `public=<true|false> dispFlags=<int>` 诊断信息。
- **设备原生应用名解析与按需目录 (`BgVirtualDisplayManager` + `AppRecipeVault`)**：
  - `resolvePackageOrAppName(app, rawAppOrPkg)` 按以下顺序 100% 动态解析目标应用：
    1. 若含 `.` 且经本机 `PackageManager` 验证已安装，直接命中；
    2. 检索用户本机 `AppRecipeVault` 沉淀配方（支持 `id` / `recipeId`、`displayName`、`appName`、`aliases` 别名数组与 `packageName`）；
    3. 匹配 `DeviceAssetCard` 与 `PackageManager` 可启动应用标签（精确匹配、`normalizeAppLabel` 标点空白归一化匹配、子串匹配）。
  - 新增 `bg_catalog`（MCP 中对应 `mobile_catalog`）：支持按 `query` 与 `limit` 按需检索本机 `savedRecipes` 与 `installedApps`，不主动把整机应用列表塞入默认系统提示。
  - 新增 `recordRecentTouchedApp` / `getRecentTouchedApps`（最多保留最近 10 个非系统应用的显示名与包名并注入 `manifest.recentApps`）。
  - `AppRecipeVault` 支持 `id` / `recipeId`、`displayName`、`aliases` 持久化及 `bg_recipe(action=delete)` 安全删除（带规范路径防目录穿越校验），并在「🗂 功能清单 → 🧩 应用配方」提供可视化管理 UI。
- **后台副屏执行、`bg_snapshot` 默认 JPEG 截图与动作层红线**：
  - 启动前幂等配置 `force_resizable_activities` 与 `enable_freeform_support`，对未驻留副屏且非 Display 0 前台的应用使用 `am start -S` 隔离启动，避免 `singleTask` 抢占主屏。
  - `shouldIncludeBgScreenshot(safeArgs)` 默认返回 `true`，`bg_snapshot` 默认同时返回紧凑 `pageDigest`、`nodes` 与真实 JPEG 截图（仅在显式传 `screenshot=false` / `includeImage=false` / `includeScreenshot=false` / `include_image=false` 时关闭）。
  - 支持专属 `displayId` 无障碍手势点击/滑动、动作参数规范化 `normalizeActionStep`、输入法不可用时的剪贴板粘贴兜底与自动跳过开屏弹窗。
  - **动作层支付红线**：`isPaymentConfirmText`、`isPointOnPaymentConfirmButton` 与系统密码键盘检测联动，仅冻结实际支付确认或密码输入，放行阅读与返回。
- **分享短链秒解 (`ShareLinkResolver`)**：
  - `read_share_link` 纯 HTTP 跟踪分享短链重定向，提取标题、摘要与最多 8 张去重清洗后的 `og:image` 原图 URL (`extractImageUrls`)。

---

## 4. 一次授权、脱机无线自唤醒与防检测隐身

- **永久权限过户 (`PrivilegeSeedManager` & `PrivilegeExecutor`)**：
  - 通过一次性 ADB 授予 `WRITE_SECURE_SETTINGS`、`DUMP`、`PACKAGE_USAGE_STATS`、`SYSTEM_ALERT_WINDOW` 与通知监听权限，拔线重启后长期有效。
- **本地 RSA + TLS 1.3 无线 ADB 自唤醒 (`SelfAdbReviver`)**：
  - 实现 Android 标准 524 字节小端序 `RSAPublicKey` 编码、SHA-1 DigestInfo PKCS#1 签名及纯 Java TLS 1.3 `_adb-tls-connect._tcp` 握手，提供 `autoEnsureShizukuHub` 双栈按需本地拉起 `uid=2000` 权限共享服务 (`ShizukuCompatHub`)。
- **防检测隐身模式 (`CleanShieldTileService` & 控制台一键恢复)**：
  - 一键关闭无障碍、无线调试、开发者选项可见性及伴侣端口；需要恢复时通过控制台「🔓 退出隐身恢复调试」或语音/文字口令秒级恢复。
- **快慢双轨、零假定体检与双账本记忆**：
  - `FastNluEngine`（`<1ms` 本地硬件与常用开关直控）+ `AiRouterClient`（多模型协议路由 + 主模型超时 90 秒软熔断 + `VisionGateway` 4 级视觉回退）+ `DualMemoryVault`（瞬态备忘自动过期 vs `USER.md` 长期偏好）+ `ShellMindDoctor`（一键诊断自检，支持直达权限开关与未配对桌面端动态提示）。

---

## 5. 通用自描述伴侣网关、`/mcp` 与桌面鲁班协同架构 (`v3.1.1`)

```text
手机端 ShellMind (v3.1.1)                                   电脑端 AI / DSH 鲁班工作台 (dsh-luban)
+-----------------------------------+                       +--------------------------------------+
| MainActivity / OverlayHudManager  |                       | 1) 任意兼容 Streamable-HTTP MCP 客户端 |
|   ├── 📋 复制 AI 接入引导卡       |                       |    └── GET /companion/skill.md       |
|   ├── LubanRemoteClient           | === LAN / ADB Rev ==> |    └── GET /companion/manifest       |
|   │   (非VPN物理网卡绑定 / CIDR)  |   (+ /mobile/artifact |    └── POST /mcp (JSON-RPC 2.0)      |
|   │   (_dsh-luban._tcp. mDNS +    |    + urgent:true)     +--------------------------------------+
|   │    UDP 发现 + 多候选动态端口) |                       | 2) DSH 鲁班工作台 (<动态端口>)        |
|   ├── LubanBridgeReceiver (DUMP)  |                       |   ├── /remote/state & /command       |
|   └── MobileCompanionServer       | <== 6位短码主动反连 ==|   ├── /remote/mobile/poll | result   |
|       (动态空闲端口 <port 0>      |   (/companion/pair       ├── /remote/mobile/artifact        |
|        + UDP 发现 + _shellmind    |    lubanUrls + /mcp      └── /dialogue (角色直聊路由)        |
|        ._tcp. mDNS)               |    /manifest /skill.md)
+-----------------------------------+
```

1. **通用标准 Streamable-HTTP MCP (`/mcp`) (`MobileCompanionServer`)**：
   - `GET /mcp`：返回 `protocol: "mcp-streamable-http"`、`protocolVersion: "2025-03-26"`、支持方法列表与 `serverInfo`；当 `Accept` 含 `text/event-stream` 时返回 `405 Method Not Allowed`（`Allow: POST`）。
   - `POST /mcp`：完整实现 JSON-RPC 2.0 `initialize`（协商 `2025-03-26` / `2024-11-05` 并下发操作与上下文卫生 `instructions`）、`notifications/initialized`（`202 Accepted`）、`ping`、`tools/list`（8 个扁平工具）与 `tools/call`。
   - `tools/call` 调用底层 `executeMobileOp` 后，将 `imageJpegB64` / `screenshotJpegB64` / `jpegBase64` 从 JSON 文本块剥离，并以标准 `{ "type": "image", "data": "<b64>", "mimeType": "image/jpeg" }` 附加在 `content` 数组末尾。
   - **三通道鉴权**：`/mcp`、`/companion/manifest`、`/companion/skill.md`（已配对时）、`/companion/exec`、`/companion/outbox` 与 `/companion/inbox` 统一支持 `Authorization: Bearer <token>`、`X-Companion-Token` 与 `?token=<token>`。
2. **动态自描述端点 (`/companion/ping`, `/companion/manifest`, `/companion/skill.md`) & `📋 复制 AI 接入引导卡`**：
   - `GET /companion/ping` 返回 `port`、`mcpPath`、`skillPath`、`companionUrls`、`manifestSummary`、`savedRecipeCount` 与 `capabilities`（包含 `mcp_streamable_http`）。
   - `GET /companion/manifest` 返回实时 `savedRecipes`、`recentApps` 与 8 个 `ops` 完整描述。
   - `GET /companion/skill.md` 动态生成 `shellmind-mobile` Skill Markdown（内含实时 URL、真实动态端口、鉴权方式、工具清单、安全红线与上下文卫生指南）。
   - `MainActivity.buildAiOnboardingCardText` 一键生成跨客户端引导卡，指导 AI 先读取 `/companion/skill.md`，征得用户确认后再挂载 `/mcp` 到自己的原生配置。
3. **零固定端口假设、mDNS/UDP 发现与 `lubanUrls` 多候选地址配对**：
   - `ConfigManager.getLubanUrl` 默认返回空字符串，不再写死本地假地址；初次安装由 `ShellMindDoctor` 与 `MainActivity` 展示清晰的未配对引导与实时动态端口标签 (`describeLubanUrlLabel` / `formatCompanionServiceBanner`)。
   - `MobileCompanionServer` 在端口被占用或随机分配时自动使用系统空闲端口 (`port 0`)，并在 UDP 发现广播与 `_shellmind._tcp.` mDNS 广播真实监听端口；`AndroidManifest.xml` 已声明 `CHANGE_WIFI_MULTICAST_STATE`。
   - `POST /companion/pair` 支持传入 `lubanUrls` 数组与动态 `lanPort`，通过 `savePairingWithCandidates` 合并持久化为多候选地址列表；`LubanRemoteClient` 新增 `_dsh-luban._tcp.` NSD/mDNS、UDP 桌面发现（物理局域网网卡绑定 + `parseHubDiscoveryReply`）及空配置自适应探测，并由 `normalizeLubanBaseUrl` 完整保留自定义或动态端口。
4. **VPN 共存物理网卡绑定、沙盘图传、急单与四级算力路由**：
   - 保留非 VPN 物理局域网绑定（`ipv4InCidr` + `ConnectivityManager`）、Worker 连续异常自动重发现、`/remote/mobile/artifact` 原型沙盘直传、`urgent: true` 急单、`DUMP` 权限隔离静默唤醒器（`LubanBridgeReceiver`）、四级算力路由（`auto` / `l1_web` / `errand_no_qa` / `l3_main`）、气泡内 **`🧠 升维交主脑`** 与 `/dialogue` 角色直聊。
