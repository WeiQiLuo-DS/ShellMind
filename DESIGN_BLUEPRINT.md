# ShellMind（随身外骨骼）架构设计蓝图 (`v3.2.0`)

> 本文件描述 **ShellMind（随身外骨骼）`v3.2.0`** 的真实工程架构、纯本机 SPAKE2 无线调试配对、零硬编码设备原生应用解析与 0 节点视觉兜底、零固定端口假设的动态端口协商、通用标准 Streamable-HTTP MCP (`/mcp`) 与自描述伴侣网关、安全红线及电脑端 **[DSH 外骨骼工作台（dsh-exoskeleton）](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)** 联合契约（Joint Contract v2）。

---

## 1. 设计哲学与核心定位

- **核心定位**：免 Root Android 原生多会话随身外骨骼 AI 助手、**通用自描述 MCP 手机伴侣** & **DSH 外骨骼工作台（`dsh-exoskeleton`）** 无线协同端，纯 Java 原生构建（零 Termux 依赖、零遥测上报、零商业包名硬编码、零固定端口硬编码假定）。
- **四大设计哲学**：
  1. **动作层真红线（不搞形式主义弹窗墙）**：浏览页面、查看价格、点击返回与翻页一律放行；仅在真正点击「立即支付 / 确认付款」按钮或系统安全密码键盘弹出时，在动作执行层物理冻结并挂起为可恢复检查点（MCP 中对应 `mobile_handoff`）。
  2. **100% 零商业包名硬编码**：核心引擎不内置任何商业包名白名单或别名映射表，完全依赖设备端 `PackageManager` 实时应用标签、`DeviceAssetCard`、按需 `bg_catalog` 目录检索与用户自己沉淀的 `AppRecipeVault` 配方；遇 0 节点自绘页面自动截图兜底识图。
  3. **自描述通用 MCP 与客户端无关接入**：手机端直接暴露 `/mcp`、`/companion/manifest` 与 `/companion/skill.md`，配合「📋 复制 AI 接入引导卡」，让任意 MCP 兼容客户端按自身原生方式接入，不硬编码任何外部外部工具目录或路径。
  4. **省 Token 与上下文卫生**：首轮冻结静态《本机资产卡》与 `USER.md` 保护 KV Cache；`bg_snapshot` 默认返回紧凑 `pageDigest` 与 JPEG 截图（MCP 中自动分离 `text` 块与标准 `image/jpeg` 块），支持多模态图文、`2×2` 视频关键帧故事板与 0-API WAV 语音直传桌面外骨骼。

---

## 2. 移动端原生多会话调度底座 (`HarnessSessionStore` & 多模态输入)

- **持久化目录结构**：
  - `files/harness_sessions/index.json`：维护全量会话元数据（`id`、`title`、状态 `idle/running/paused_checkpoint`、断点上下文 `checkpoint`、消息计数、时间戳）与 `activeSessionId`。
  - `files/harness_sessions/<sessionId>/timeline.jsonl`：单调追加渲染事件流（`user` / `thought` / `tool` / `checkpoint` / `assistant` / `system`），超大 base64 多模态附件落盘前外部归档，避免撑爆索引。
  - `files/harness_sessions/<sessionId>/llm_history.json`：标准多轮模型上下文。
- **上下文压缩 (`/compact`) 与 Markdown 导出 (`/export`)**：
  - `compactLlmHistory(rootDir, sessionId, keepRecentTurns)` 严格在「干净的用户纯文本轮次（`isCleanTextUserTurn`）」处切分保留边界，**绝不切片到孤立的 `functionResponse` 或 `model` 轮次上**；被裁剪的历史自动生成 `[前序会话归档摘要]` 对话头并写入时间轴系统事件。
  - `exportSessionMarkdown(rootDir, sessionId)` 将会话元信息与 `timeline.jsonl` 导出为可分享的结构化 Markdown 文档。
- **主界面 `🎙` 语音、`🗣 连续语音对话` 与 `🖼` 附图直通**：
  - `MainActivity` 底栏内置 `🎙` 语音直听按钮与 `🖼` 附图选择器（支持相册选图与直传桌面外骨骼沙盘）；`OverlayHudManager` 与快捷开关支持 **`🗣 连续语音对话`** 开关，TTS 播报结束后自动续录下一句。
  - 当手机未配置本地 API Key 且路由处于 `prefer_exo` 时，`UniversalVoiceEngine` 录制 WAV 音频并通过 `ExoRemoteClient` 0-API 直传 **DSH 外骨骼工作台（`dsh-exoskeleton`）** 转写处理。
  - `MainActivity` 与悬浮窗 `OverlayHudManager` 读写同一 `activeSessionId`，遇到登录/付款检查点挂起为 **`▶ 我处理完了，继续执行`** 卡片。

---

## 3. 真 `PUBLIC` 离屏后台副屏、0 节点视觉兜底与 `2×2` 视频关键帧

- **系统上下文预热与 `PUBLIC` 标志梯队 (`ShellUserService` + `StealthShizukuServer`)**：
  - `StealthShizukuServer` 在主 `Looper` 启动阶段即调用 `prewarmSystemContextOnMainLooper()` 预热系统上下文（Binder 工作线程未命中时跨线程同步初始化并附带 `getContextInitStatus()` 诊断），消除 `no_system_context` 建屏失败。
  - `ShellUserService.ensureBgDisplay(...)` 按优先不含受限标志的通用 AOSP `PUBLIC` 标志梯队创建 `VirtualDisplay`，并实时上报 `public=<true|false> dispFlags=<int>` 诊断信息。
- **设备原生应用名解析与按需目录 (`BgVirtualDisplayManager` + `AppRecipeVault`)**：
  - `resolvePackageOrAppName(app, rawAppOrPkg)` 按本机 `PackageManager`、`AppRecipeVault`（支持 `id` / `recipeId`、`displayName`、`aliases`）与 `DeviceAssetCard` 100% 动态解析。
  - 支持 `bg_catalog`（MCP 中对应 `mobile_catalog`）按需检索本机配方与可启动应用，以及 `recordRecentTouchedApp`（写入 `manifest.recentApps`）。
- **0 节点自动截图视觉兜底与动作层红线**：
  - `shouldIncludeBgScreenshot(safeArgs)` 默认返回 `true`；当后台副屏页面无障碍节点数为 0（如游戏/自绘页面）时，`BgVirtualDisplayManager` 自动触发视觉兜底标志并附带当前真实 JPEG 截图交由视觉模型识别坐标。
  - 动作层精确冻结支付确认按钮与密码键盘，放行阅读与返回。
- **分享短链、视频流字幕与 `2×2` 关键帧故事板 (`ShareLinkResolver`)**：
  - `read_share_link` 纯 HTTP 跟踪分享短链重定向，提取标题、摘要、`og:image` 原图、视频流 URL 与内嵌字幕；遇到视频链接时使用 `MediaMetadataRetriever` 抽取并拼接 **`2×2` 关键帧故事板** JPEG，供本地多模态模型或桌面外骨骼沙盘一次看懂。
- **原厂助手闭环监督 (`StockAssistantScaffold`)**：
  - 自动探测手机预装原厂语音助手（及 3 秒自学习包名 `learned_assistant_pkg`），将复杂口语编译为单句原子指令并轮询窗口与无障碍事件，过滤回显与瞬态提示后诚实回读真实回复（`reply_captured` / `dispatched_no_reply_captured`）。

---

## 4. 纯手机 6 位码 SPAKE2 配对、无线自唤醒与防检测隐身

- **纯 Java SPAKE2 本机无线调试配对 (`WirelessAdbPairer`)**：
  - 严格实现 Twisted Edwards Ed25519 SPAKE2、`adb pair client\0` / `adb pair server\0` 角色协商、TLS 1.3 Keying Material Exporter（`label="adb-label\0"`）、HKDF-SHA256 AES-128-GCM 與 `PeerInfo` RSA 公钥帧格式；结合 `_adb-tls-pairing._tcp.` mDNS 与通知栏 `RemoteInput`，在 Android 11+ 免电脑输入 6 位配对码即可完成本机首次授信。
- **永久权限过户 (`PrivilegeSeedManager`) & 无线自唤醒 (`SelfAdbReviver`)**：
  - 通过一次性授权获得 `WRITE_SECURE_SETTINGS`、`DUMP`、`PACKAGE_USAGE_STATS`、`SYSTEM_ALERT_WINDOW` 与通知监听权限；`SelfAdbReviver` 支持 RSA-2048 + TLS 1.3 `_adb-tls-connect._tcp` 按需本地自唤醒 `uid=2000` 权限共享服务 (`ShizukuCompatHub`)。
- **防检测隐身模式 (`CleanShieldTileService` & 控制台一键恢复)**：
  - 一键关闭无障碍、无线调试、开发者选项可见性及伴侣端口；需要恢复时通过「🔓 退出隐身恢复调试」或语音口令秒级恢复。
- **快慢双轨、零假定体检与双账本记忆**：
  - `FastNluEngine`（`<1ms` 本地直控）+ `AiRouterClient`（多模型协议路由 + 90 秒软熔断 + 视觉回退）+ `DualMemoryVault`（瞬态备忘自动过期 vs `USER.md` 长期偏好）+ `ShellMindDoctor`（6 缝端到端体检与未配对动态提示）。

---

## 5. 通用自描述伴侣网关、`/mcp` 与 DSH 外骨骼工作台协同架构 (`v3.2.0`)

```text
手机端 ShellMind（随身外骨骼 v3.2.0）                  电脑端 AI / DSH 外骨骼工作台 (dsh-exoskeleton)
+-----------------------------------+                       +--------------------------------------+
| MainActivity (🎙/🖼) / OverlayHud |                       | 1) 任意兼容 Streamable-HTTP MCP 客户端 |
|   ├── 📋 复制 AI 接入引导卡       |                       |    └── GET /companion/skill.md       |
|   ├── ExoRemoteClient             | === LAN / ADB Rev ==> |    └── GET /companion/manifest       |
|   │   (非VPN物理网卡绑定 / CIDR)  |   (+ /mobile/artifact |    └── POST /mcp (JSON-RPC 2.0)      |
|   │   (_dsh-exoskeleton._tcp.     |    + WAV语音 + 2x2帧  +--------------------------------------+
|   │    mDNS + UDP + hubUrls)      |    + urgent:true)     | 2) DSH 外骨骼工作台 (<动态端口>)        |
|   ├── ExoBridgeReceiver (DUMP)    |                       |   ├── /api/workbench-v2              |
|   └── MobileCompanionServer       | <== 6位短码主动反连 ==|   ├── /remote/mobile/poll | result   |
|       (动态空闲端口 <port 0>      |   (/companion/pair       ├── /remote/mobile/artifact        |
|        + DSH_EXOSKELETON_DISCOVER |    hubUrls + hubToken    └── /dialogue (角色直聊路由)        |
|        + _shellmind._tcp. mDNS)   |    + /mcp + /skill.md)
+-----------------------------------+
```

1. **通用标准 Streamable-HTTP MCP (`/mcp`) (`MobileCompanionServer`)**：
   - `GET /mcp` 返回服务元信息与 `serverInfo`（版本同步 `BuildConfig.VERSION_NAME`）；`POST /mcp` 实现 JSON-RPC 2.0 `initialize`、`notifications/initialized`、`ping`、`tools/list`（8 个扁平工具）与 `tools/call`（自动分离 `text` 与 `image/jpeg` 块）。
   - 三通道鉴权：`Authorization: Bearer <token>`、`X-Companion-Token: <token>` 与 `?token=<token>`。
2. **动态自描述端点 (`/companion/ping`, `/companion/manifest`, `/companion/skill.md`) & `📋 复制 AI 接入引导卡`**：
   - `GET /companion/ping` 返回实时 `port`、`mcpPath`、`skillPath`、`companionUrls`、`manifestSummary`、`savedRecipeCount` 与 `capabilities`；`GET /companion/manifest` 与 `GET /companion/skill.md` 实时输出当前动态端点、配方数量、安全红线与上下文卫生指南。
3. **零固定端口假设、mDNS/UDP 发现与 `hubUrl` / `hubUrls` / `hubToken` 配对**：
   - `ConfigManager.getHubUrl` 默认返回空字符串，不预设任何假固定地址；`MobileCompanionServer` 在端口占用时自动回退系统分配空闲端口 (`port 0`)，并在 UDP 广播（`DSH_EXOSKELETON_DISCOVER` / `DSH_EXOSKELETON_FIND_HUB` / `SHELLMIND_DISCOVER`）与 `_shellmind._tcp.` mDNS 广播真实端口。
   - `POST /companion/pair` 支持接收 `hubUrl`、`hubUrls`、`hubToken` 与动态 `lanPort`，通过 `savePairingWithCandidates` 合并持久化；`ExoRemoteClient` 支持 `_dsh-exoskeleton._tcp.` NSD/mDNS、UDP 桌面发现（物理局域网网卡绑定 + `parseHubDiscoveryReply`）及空配置自适应探测。
4. **VPN 共存物理网卡绑定、沙盘图文/WAV 语音直传、急单与四级算力路由**：
   - 保留非 VPN 物理局域网绑定（`ipv4InCidr` + `ConnectivityManager`）、Worker 连续异常自动重发现、`/remote/mobile/artifact` 原型沙盘直传（支持附图、2×2 视频故事板及 WAV 语音）、`urgent: true` 急单、`DUMP` 权限隔离静默唤醒器（`ExoBridgeReceiver`）、四级算力路由（`auto` / `l1_web` / `errand_no_qa` / `l3_main`）、气泡内 **`🧠 升维交主脑`** 与 `/dialogue` 角色直聊。
