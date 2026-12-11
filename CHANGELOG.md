# 更新日志 (CHANGELOG)

本文件记录 **ShellMind（随身外骨骼）** 从 `v2.5.0` 到 `v3.2.4` 的完整演进历程。

---

## v3.2.4 (2026-12-12)

### 协同体验与异常补救升级
- **独立「📱 ShellMind 随身主脑」固定复用、后台查 App 更清爽**：电脑端独立「📱 ShellMind 随身主脑」固定复用同一会话不刷屏，并将手机后台翻 App 查信息任务派给氢/Flash 轻量模型专员在后台干净执行、只回传精炼结果。
- **实时进度提示 + 后台通知不漏消息**：手机端实时显示电脑执行进度与后台副屏轻提示，切到后台自动发系统通知、切回界面自动补刷。
- **清理冗余转发文本 + 5 项一键补救状态卡**：清理「升维交主脑」转发时的冗余状态文本；遇到异常或需要人工操作时弹出清晰状态卡，提供「改由手机本机后台查 / 允许电脑执行 / 切前台登录完点继续 / 换轻量模型重跑 / 跳过翻 App 直接推荐」5 条互不冲突的一键补救按钮。

---

## v3.2.3 (2026-12-12)

### 优化与协同稳定性升级
- **独立「📱 ShellMind 随身大脑」对话，彻底隔离不再串台**：手机聊天与「升维交主脑」自动进入电脑端独立的 **「📱 ShellMind 随身大脑」** 对话，彻底隔离工程工单与开发会话，聊天记录更清爽、不再串台。
- **电脑完整回复自动推回手机原气泡（双保险 + 去重）**：电脑端无论思考几秒还是几十秒，生成完整正文后都会自动推回手机原对话气泡（推送 + 轮询双保险、自动去重），不等断线也不重复刷屏。

---

## v3.2.2 (2026-12-11)

### 修复与体验优化
- **解决开 VPN 与本地代理时的模型超时**：修复手机同时开启系统 VPN 与本地代理端口时导致的模型请求超时问题。
- **电脑首次配对即连即用，异常提示不再静默**：修复首次电脑配对后误带主机名工作区引发的电脑端拒收问题；手机直连受阻时不再静默失败，而是清晰切由电脑接力或说明具体原因。
- **AI 状态提示一眼看懂**：明确区分模型已下线、临时高负载排队与真实网络超时提示，排查问题不盲猜。
- **语音转文字更顺手**：优化无本地离线语音引擎时电脑优先模式下的语音转文字触发体验。

---

## [v3.2.1] - 2026-12-11

### 优化与双向协同升级
- **第 2 标签升级为「🖥 电脑联动」双向驾驶舱（折叠连接设置 + 3 张协同卡片 + `📷 拍照飞进电脑窗口`）**：
  - 将原「🖥 桌面外骨骼」提拔至顶部第 2 个标签并重命名为 **`🖥 电脑联动`**，平时将配对码、动态端口、引导卡与地址配置收纳进可折叠的 **`⚙ 连接设置`** 抽屉，未连电脑时聚焦「10 秒无线连上电脑」，连上后直观展示 3 张双向协同卡片：
    1. **`📱 手机遥控电脑 & 📷 拍照飞进电脑窗口`**：躺床上用手机遥控电脑干活，并新增 **`📷 拍照飞进电脑窗口`** 一键直拍飞传桌面外骨骼原型沙盘；
    2. **`💻 电脑指挥手机后台查 App`**：电脑 AI 经标准 `/mcp` 借用手机后台副屏查应用、核对详情（遇付款自动交还机主）；
    3. **`🧠 手机聊天借用电脑大脑`**：手机免填付费 API 密钥即可借用电脑四级算力思考作答。
- **手机直连受限自动故障转移（Failover）与大白话地区限制报错**：
  - 当手机直连模型接口因地区限制或网络异常不可达时，`AiRouterClient` 自动故障转移（Failover）至已配对的 **DSH 外骨骼工作台** 电脑大脑接力完成回答，并把晦涩的 HTTP/地域拦截错误翻译为清晰易懂的中文提示。
- **本地语音识别（ASR）优先策略与 `"🎙 [语音指令]"` 会话标题自愈**：
  - 优化 `UniversalVoiceEngine` 本地 ASR 优先调度（本地快速识别成功即秒出文字与响应，无本地可用引擎或优先桌面路由时无缝回落 WAV 直传）；
  - 强化 `HarnessSessionStore` 会话标题自愈逻辑：后续真实语音转写或文字指令到达时，自动替换 `"🎙 [语音指令]"` 占位标题。
- **更清爽的 1 行底部输入栏**：
  - 精简主界面底部输入栏为单行紧凑布局（`说句话或输入指令…`），`🖼` 附图、`🎙` 语音直听与发送按钮视觉重心更集中，留出更多聊天阅读空间。

---

## [v3.2.0] - 2026-12-11

### 新增与全面统一
- **品牌、协议与交互全链路统一至「ShellMind（随身外骨骼）」与「DSH 外骨骼工作台（`dsh-exoskeleton`）」**：
  - 移动端客户端、唤醒接收器与所有交互标签页全面切换为 `ExoRemoteClient` / `ExoBridgeReceiver` / **`🖥 桌面外骨骼`**，协议发现标识统一为 `_dsh-exoskeleton._tcp.`、`DSH_EXOSKELETON_DISCOVER`、`DSH_EXOSKELETON_FIND_HUB`，配对字段全面对齐 `hubUrl` / `hubUrls` / `hubToken`。
  - 统一 App UI、`/companion/manifest`、`/companion/skill.md`、`/mcp` `serverInfo.version`、`README.md`、`README_EN.md`、`docs/BEGINNER_GUIDE_ZH.md`、`AI_SETUP.md`、`DESIGN_BLUEPRINT.md`、CI 发布模板及离线演示页面，零历史旧名残留、零固定端口硬编码。
- **主界面 `🎙` 语音直听 + `🗣 连续语音对话` + 0-API 语音直传桌面外骨骼**：
  - `MainActivity` 输入栏左侧新增 `🎙` 语音直听按钮；`OverlayHudManager` 与快捷开关新增 **`🗣 连续语音对话`** 开关，TTS 播报结束后自动继续收音。
  - `UniversalVoiceEngine` 支持在无本地付费 API Key 且优先桌面外骨骼路由时，直接录制 WAV 音频通过 `ExoRemoteClient` 0-API 直传 `dsh-exoskeleton` 处理。
- **聊天 `🖼` 附图、视频链接 `2×2` 关键帧故事板与沙盘直传**：
  - `MainActivity` 新增 `🖼` 附图按钮，支持聊天附图或直接将手机截图/相册图片送入桌面外骨骼原型沙盘。
  - `ShareLinkResolver` 新增视频流探测、内嵌字幕抽取与 `MediaMetadataRetriever` **`2×2` 关键帧故事板**拼接，让图文与短视频分享链接都能在本地视觉或桌面外骨骼沙盘中一次看懂。
- **后台副屏 0 节点自动截图视觉兜底 & 原厂助手闭环监督**：
  - `BgVirtualDisplayManager` 在后台虚拟副屏返回 0 个无障碍节点时自动附带真实 JPEG 截图触发视觉兜底识别。
  - `StockAssistantScaffold` 与 `ShellMindAccessibilityService` 补全跨品牌原厂语音助手单句原子指令编译与闭环回读监督，自动过滤回显与瞬态提示。
- **纯手机 6 位码无线调试免电脑配对 (`WirelessAdbPairer` + `WirelessAdbPairReceiver`)**：
  - 纯 Java 实现 Twisted Edwards Ed25519 SPAKE2 + TLS 1.3 Keying Material Exporter + HKDF-SHA256 AES-128-GCM 对齐 AOSP `adbd` 配对协议，支持 Android 11+ 通过 `_adb-tls-pairing._tcp.` mDNS 与通知栏 `RemoteInput` 免电脑输入 6 位配对码完成本机首次授信。
  - 新增 `ShellMindV32Test` 覆盖 SPAKE2/HKDF 密码原语、线协议、`dsh-exoskeleton` 发现与 `/companion/pair`、`BgVirtualDisplayManager` 0 节点视觉兜底、回显过滤与 `ShellMindDoctor` 体检。

---

## [v3.1.1] - 2026-12-10

### 优化与修复
- **消除固定端口硬编码假定与动态配对体验升级**：
  - `ConfigManager` 首次安装默认留空桌面端地址，不再预设假固定地址；新增 `describeHubUrlLabel` 与 `formatCompanionServiceBanner` 实时展示当前自动分配的伴侣端口与桌面端动态地址状态。
  - 远控客户端与 `ShellMindDoctor` 优化未配对状态下的检测提示与空配置自适应发现，新增 `ShellMindV31Test` 对应回归单测；`SelfDiagnostics` 动态读取 `BuildConfig.VERSION_NAME`。
- **零门槛小白体检与授权直达按钮**：
  - `MainActivity`「🩺 体检与开关」页新增 4 颗权限直达按钮（`👉 去开启悬浮窗权限（侧边悬浮球）`、`👉 去允许麦克风权限（语音对话）`、`👉 去开启通知读取`、`👉 去打开开发者选项`），并在 `ShellMindDoctor` 中把硬编码命令行提示改为清晰的大白话操作提示。
- **GitHub Pages 在线交互演示上线 & 全文零硬编码重构**：
  - 新增 `.github/workflows/pages.yml` 自动部署交互演示页至 GitHub Pages（`https://weiqiluo-hias.github.io/ShellMind/`）。
  - 升级 `docs/demo/index.html`：彻底移除所有硬编码端口，开屏随机生成手机/桌面动态端口，并新增 **「🎲 模拟换台电脑/手机（随机动态端口）」** 演示按钮。

---

## [v3.1.0] - 2026-12-10

### 新增与重大重构
- **通用标准 Streamable-HTTP MCP (`/mcp`) & 自描述端点 (`/companion/manifest`, `/companion/skill.md`)**：
  - `MobileCompanionServer` 新增标准 JSON-RPC 2.0 **`/mcp`** 端点（支持 `GET /mcp` 元信息查询与 `POST /mcp` 的 `initialize`、`notifications/initialized`、`ping`、`tools/list`、`tools/call`；支持 `2025-03-26` 与 `2024-11-05` 协议协商；对 `Accept: text/event-stream` 按规范返回 `405 Allow: POST`）。
  - 暴露 8 个扁平 Schema MCP 工具：`mobile_search`、`mobile_open`、`mobile_act`、`mobile_snapshot`、`mobile_recipe`、`mobile_handoff`、`mobile_catalog` 与 `mobile_close`；`tools/call` 自动从 JSON `text` 块中剥离原始 JPEG base64，并附加标准 MCP `image/jpeg` 图片内容块。
  - 新增 **`GET /companion/manifest`** 与 **`GET /companion/skill.md`**（输出 `shellmind-mobile` 动态 Skill 文档），并支持 `Authorization: Bearer <token>`、`X-Companion-Token: <token>` 与 `?token=<token>` 三通道鉴权。
- **`📋 复制 AI 接入引导卡`：零硬编码跨客户端接入**：
  - `MainActivity` 在「🖥 桌面外骨骼」面板新增 **`📋 复制 AI 接入引导卡`**（`buildAiOnboardingCardText`）并实时显示 `MCP:` 与 `Skill:` 地址；任意兼容 MCP 的桌面 AI 读取 `/companion/skill.md` 后会先征得用户确认，再把 `/mcp` 与该说明挂载到自己的原生配置中，不绑定任何特定外部目录。
- **100% 零商业包名硬编码：本机应用名动态解析 + `AppRecipeVault` 有机沉淀 + `bg_catalog`**：
  - 彻底删除 `BgVirtualDisplayManager` 中的硬编码商业应用别名表；`resolvePackageOrAppName` 改为完全基于本机 `PackageManager` 已安装应用标签、`DeviceAssetCard` 与用户自己沉淀的 `AppRecipeVault` 配方动态解析。
  - `AppRecipeVault` 新增 `id` / `recipeId`、`displayName`、`aliases` 别名数组支持，并在 `bg_recipe` 中补齐 `delete` 动作；新增 `recentTouchedApps` 最近触达应用记忆（写入 `manifest.recentApps`）。
  - 新增按需目录查询 **`bg_catalog`**（MCP 工具名 `mobile_catalog`），按关键词检索已保存配方（`savedRecipes`）与本机可启动应用（`installedApps`），避免首轮上下文膨胀。
- **`bg_snapshot` 默认返回 JPEG 截图**：
  - `BgVirtualDisplayManager.shouldIncludeBgScreenshot` 默认返回 `true`（仅当显式传入 `screenshot=false` / `includeImage=false` / `includeScreenshot=false` / `include_image=false` 时才跳过图片），确保 MCP 客户端与桌面端无需隐藏参数即可拿到实时副屏图像。
- **动态空闲端口兜底 + mDNS/UDP 双向发现 + 多候选地址配对**：
  - `MobileCompanionServer` 优先监听默认伴侣端口并在被占用时自动回退系统分配空闲端口（`port 0`），并通过 UDP 发现广播与 `_shellmind._tcp.` NSD/mDNS 广播真实端口与 `companionUrls`（`AndroidManifest.xml` 新增 `CHANGE_WIFI_MULTICAST_STATE` 权限）。
  - `POST /companion/pair` 支持多候选地址数组与动态 `lanPort`（`savePairingWithCandidates`）；支持 mDNS、UDP 桌面发现与物理局域网网卡绑定，保持自定义动态端口不被覆盖。

---

## [v3.0.1] - 2026-12-10

### 新增与优化
- **桌面原型沙盘直传 (`POST /api/workbench-v2/remote/mobile/artifact`)**：
  - 支持将后台虚拟副屏截图或相册附图附带 `label`/`ticketId`/`note`/`html` 直传桌面端原型沙盘，若当前桌面端地址 `IOException` 失联则自动重搜桌面端并重试一次。
  - `BgVirtualDisplayManager`、`AiRouterClient` 与 `CommandCoordinator` 全链路打通，在无活跃后台副屏且未传 `image_b64` 时返回明确错误提示。
- **急单直通 / 草稿快捷按钮与 Worker 自动重发现**：
  - 新增 `isUrgentCommandText`（识别 `急单：`、`急单:`、`加急：`、`加急:` 或 `⚡` 前缀）并在 `buildContractV2CommandPayload` 自动注入 `"urgent": true`；后台 Worker 轮询连续遇到网络或非 401 HTTP 异常时自动重搜桌面端。
  - `MainActivity`「🖥 桌面外骨骼」面板新增 **`⚡ 发急单`**、**`📝 记草稿`** 与 **`🖼 截屏送沙盘`** 快捷操作按钮。
- **受 `DUMP` 权限保护的无界面伴侣唤醒器**：
  - 新增受 `android.permission.DUMP` 保护的静态广播接收器（仅限 `system(1000)` / `shell(2000)` / ADB 调用），纯后台拉起伴侣网关与远控 Worker，不亮屏、不震动、不发声、不拉起任何 Activity。

---

## [v3.0.0] - 2026-12-10

### 新增与重大重构
- **手机端原生多会话 Agent Harness (`HarnessSessionStore`)**：
  - 持久化 `index.json` 会话列表与 `timeline.jsonl` 完整事件流（支持思考链、工具调用、断点卡片、多模态附件外部归档）。
  - 新增安全上下文压缩 **`/compact`**（严格对齐 `user` 纯文本轮次边界，绝不截断在孤立的 `functionResponse` 或 `model` 轮次上，并自动生成 `[前序会话归档摘要]`）与 **`/export`** 会话 Markdown 一键导出。
  - 悬浮球语音/文字小窗与主界面共享同一活动会话，并支持遇到登录/验证码/支付确认时生成 **`▶ 我处理完了，继续执行`** 检查点续跑。
- **真 `PUBLIC` 离屏后台副屏 & 应用技能配方管理 (`ShellUserService` + `BgVirtualDisplayManager` + `AppRecipeVault`)**：
  - 优先按 AOSP `PUBLIC` 标志梯队创建后台副屏，消除过早跌落 `PRIVATE` 导致部分应用黑屏或拒绝渲染的问题。
  - 补全 `normalizeActionStep` 动作参数规范化（兼容 `tap`/`click`/`click_xy` 与 `x`/`cx`、`y`/`cy`）、专属 `displayId` 无障碍手势与剪贴板粘贴兜底。
  - 在「🗂 功能清单 → 🧩 应用配方」上线可视化应用配方增删改查 UI。
- **零防火墙无线伴侣网关 (`MobileCompanionServer`) & 脱机自唤醒 (`SelfAdbReviver`)**：
  - 支持手机端主动监听动态端口 HTTP + UDP + `_shellmind._tcp.` mDNS 广播与 **6 位随机配对码**，方便电脑端 **[DSH 外骨骼工作台（dsh-exoskeleton）](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)** 主动反连并绕过入站防火墙。
  - `SelfAdbReviver` 支持 RSA-2048 + TLS 1.3 本地无线 ADB 握手按需自唤醒 `uid=2000` 权限共享服务。
- **DSH 外骨骼工作台四级算力联动、`🧠 升维交主脑` 与 `/dialogue` 角色直聊**：
  - 支持手机零本地 API Key 切换算力路由（`auto` / `prefer_exo` / `local_only`）与四级档位（`自动分级` / `L1 免费草稿` / `L2 外勤快查` / `L3 主脑精思`）。
  - 对话气泡内置 **`🧠 升维交主脑`** 按钮，桌面外骨骼面板内置 **`/dialogue`** 多角色直聊（`@coordinator` / `@worker.errand` / `@qa.blackbox`）。
- **文档、交互演示与单测体系升级**：
  - 新增英文文档 [`README_EN.md`](./README_EN.md)、独立离线可交互演示 [`docs/demo/index.html`](./docs/demo/index.html) 与 `ShellMindCoreTest` 全套核心单测。

---

## [v2.9.0]

- 新增 `SelfAdbReviver` Android 标准 524 字节小端序 `RSAPublicKey` 编码与 SHA-1 DigestInfo PKCS#1 签名，新增 `autoEnsureShizukuHub` 双栈唤醒（兼容经典本地端口与无线调试 `A_STLS` TLS 1.3）。
- 新增 `MobileCompanionServer`（动态 HTTP / UDP / mDNS）反向免防火墙伴侣通道与 6 位随机配对码（`/companion/ping`、`/companion/pair`、`/companion/exec`、`/companion/outbox`、`/companion/inbox`）。
- 防检测隐身模式开启时同步静默停掉伴侣端口与后台副屏。

---

## [v2.8.2]

- 远控客户端新增纯 Java IPv4 CIDR 匹配（`ipv4InCidr`）与 `ConnectivityManager` 非 VPN 物理局域网绑定（`openLanAwareConnection`），解决手机开全局 TUN VPN 时无法直连同 Wi-Fi 桌面端的问题。
- 新增 `sendRoleDialogue` / `fetchRoleDialogue`（`POST/GET /dialogue`）支持按 `target` 与 `ticketId` 角色直聊。
- `ShellUserService` 新增 `getContextInitStatus()` 预热诊断状态输出。

---

## [v2.8.1]

- 在 `StealthShizukuServer` 主 `Looper` 启动阶段即刻预热系统上下文（`prewarmSystemContextOnMainLooper`）并支持 Binder 线程跨线程同步初始化，根治部分机型 `no_system_context` 建屏失败。
- `AiRouterClient` 新增主模型超时 90 秒软熔断，降级成功期间优先使用可用备选模型。
- `ShareLinkResolver` 新增 `extractImageUrls(html)` 提取并清洗最多 8 张 `og:image` 原图 URL。
- `HarnessSessionStore` 支持在真实文字指令到来时自动替换 `"🎙 [语音"` 占位会话标题。

---

## [v2.8.0]

- 上线 **Mobile Native Agent Harness**：`HarnessSessionStore` 多会话持久化、悬浮球与主界面会话统一、`▶ 我处理完了，继续执行` 检查点续跑。
- `ShellUserService` 落地真 `PUBLIC` 离屏虚拟副屏分级策略，开启 `force_resizable_activities` / `enable_freeform_support` 并通过 `am start -S` 隔离 `singleTask` 主屏抢占。
- 收紧 `FastNluEngine` 查价/搜词拦截边界，避免误拦截真实检索请求。

---

## [v2.7.0]

- 新增 `ShareLinkResolver`（`read_share_link`）纯 HTTP 秒解社交/电商分享短链。
- `BgVirtualDisplayManager` 新增 `bg_app_session` 一步直搜与自动跳过开屏广告/历史配方弹窗，每轮返回紧凑 `pageDigest`。
- 工具参数全面扁平化，取消 `args_json`/`steps_json`/`patch_json` 嵌套转义，前置冻结静态资产卡与 `USER.md`。
- 动作层精准付款红线（放行阅读与返回，仅拦截真正支付确认与密码键盘）。

---

## [v2.6.2]

- 在「🎛 快捷开关」新增 **`🔓 退出隐身恢复调试`**，一键找回被隐藏的开发者选项并尝试恢复 USB 调试，同步支持语音/文字指令与控制中心磁贴双向切换。

---

## [v2.6.1]

- 对齐桌面端 Joint Contract v2：补全 `x-workbench-remote: 1` 请求头、`deviceId`/`capabilities`/`ticketId`/`currentApp` 字段，自动剥离候选地址末尾 `/remote`，支持外勤任务直通 `errand_no_qa`。

---

## [v2.6.0]

- 上线隐身后台副屏引擎（`uid=2000` 在线创建不可见离屏副屏）与 `app-recipes` 经验沉淀。
- 升级无障碍扫描开关以支持内嵌页面与 Web 树深层识别。
- 上线同 Wi-Fi / 热点无线联动桌面外骨骼与 **`🧠 升维交主脑`** 机制。

---

## [v2.5.0]

- 全界面与提示语口语化重构（替换内部生僻代号为直观中文）。
- 高危安全加固：Shizuku 兼容服务调用方 UID/包名与白名单校验、移除测试广播、关闭 `allowBackup`、加固 Shell 转义/Intent URI/TLS SNI 校验与跨源 Key 隔离。
- 新增 JUnit 4 核心单测（`ShellMindCoreTest`）与 GitHub Actions 构建门禁。
