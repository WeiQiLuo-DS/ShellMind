# ShellMind 架构设计蓝图 (`v3.0.1`)

> 本文件描述 **ShellMind（随身鲁班）`v3.0.1`** 的真实工程架构、权限模型、离屏后台副屏引擎、安全红线与桌面端 **[DSH 鲁班工作台 (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** 联合契约（Joint Contract v2 / v3）。

---

## 1. 设计哲学与核心定位

- **核心定位**：免 Root Android 原生多会话 AI 控制管家 & 桌面鲁班工作台无线伴侣，纯 Java 原生构建（零 Termux 依赖、零遥测上报）。
- **三大设计哲学**：
  1. **动作层真红线（不搞形式主义弹窗墙）**：浏览页面、查看价格、点击返回与翻页一律放行；仅在真正点击「立即支付 / 确认付款」按钮或系统安全密码键盘弹出时，在动作执行层物理冻结并挂起为可恢复检查点。
  2. **给弱模型扁平脚手架**：全量工具参数扁平化（剔除易出错的嵌套 JSON 字符串转义），日常对话屏蔽低频换肤/设置工具；配合 `ShareLinkResolver` 短链秒读与 `AppRecipeVault` 应用技能配方降低摸黑试错成本。
  3. **给强模型省 Token 高速通道**：首轮冻结静态《本机资产卡》与 `USER.md` 保护 KV Cache；后台副屏交互每次自动返回紧凑文本 `pageDigest` 与规范化控件坐标，消除无意义重复截图开销。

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

## 3. 真 `PUBLIC` 离屏后台副屏与技能配方引擎

- **系统上下文预热与 `PUBLIC` 标志梯队 (`ShellUserService` + `StealthShizukuServer`)**：
  - `StealthShizukuServer` 在主 `Looper` 启动阶段即调用 `prewarmSystemContextOnMainLooper()` 预热系统上下文（Binder 工作线程未命中时跨线程同步初始化并附带 `getContextInitStatus()` 诊断），消除 `no_system_context` 建屏失败。
  - `ShellUserService.ensureBgDisplay(...)` 按优先不含受限标志的通用 AOSP `PUBLIC` 标志梯队创建 `VirtualDisplay`（`1|8|64|128|256|1024` → `1|8|64|256` → `1|8|256` → `1|8` → `1`），并实时上报 `public=<true|false> dispFlags=<int>` 诊断信息。
- **后台副屏任务调度与安全红线 (`BgVirtualDisplayManager` + `ShellMindAccessibilityService`)**：
  - 启动前幂等配置 `force_resizable_activities` 与 `enable_freeform_support`，对未驻留副屏且非 Display 0 前台的应用使用 `am start -S` 隔离启动，避免 `singleTask` 抢占手机主屏。
  - 支持专属 `displayId` 无障碍手势点击/滑动（`dispatchTapOnDisplay` / `dispatchSwipeOnDisplay`）、动作参数规范化 `normalizeActionStep`（兼容 `tap`/`click`/`click_xy` 与 `x`/`cx`、`y`/`cy`）以及输入法不可用时的剪贴板粘贴兜底。
  - 自动跳过开屏广告/弹窗，每轮输出紧凑 `pageDigest` 与可交互节点列表，熄屏与静音模式下保持零打扰。
  - **动作层支付红线**：`isPaymentConfirmText`、`isPointOnPaymentConfirmButton` 与系统密码键盘检测联动，仅冻结实际支付确认或密码输入，放行阅读与返回。
- **分享短链秒解 (`ShareLinkResolver`) & 应用配方库 (`AppRecipeVault`)**：
  - `read_share_link` 纯 HTTP 跟踪小红书、抖音、淘宝、大众点评等短链重定向，提取标题、摘要与最多 8 张去重清洗后的 `og:image` 原图 URL (`extractImageUrls`)。
  - `AppRecipeVault` 将各 App 的包名、直达 URI 模板（`entryUriTemplate`）、广告跳过提示（`dismissHints`）与已验证步骤备注持久化为 JSON；并在「🗂 功能清单 → 🧩 应用配方」提供 UI 增删改查管理。

---

## 4. 一次授权、脱机无线自唤醒与防检测隐身

- **永久权限过户 (`PrivilegeSeedManager` & `PrivilegeExecutor`)**：
  - 通过一次性 ADB 授予 `WRITE_SECURE_SETTINGS`、`DUMP`、`PACKAGE_USAGE_STATS`、`SYSTEM_ALERT_WINDOW` 与通知监听权限，拔线重启后长期有效。
- **本地 RSA + TLS 1.3 无线 ADB 自唤醒 (`SelfAdbReviver`)**：
  - 实现 Android 标准 524 字节小端序 `RSAPublicKey` 编码、SHA-1 DigestInfo PKCS#1 签名及纯 Java TLS 1.3 `_adb-tls-connect._tcp` 握手，提供 `autoEnsureShizukuHub` 双栈（经典 `127.0.0.1:5555` + 无线调试 `A_STLS`）按需本地拉起 `uid=2000` 权限共享服务 (`ShizukuCompatHub`)。
- **防检测隐身模式 (`CleanShieldTileService` & 控制台一键恢复)**：
  - 一键关闭无障碍、无线调试、开发者选项可见性及 `:8953` 伴侣端口；需要恢复时通过控制台「🔓 退出隐身恢复调试」或语音/文字口令秒级恢复。
- **快慢双轨与双账本记忆**：
  - `FastNluEngine`（`<1ms` 本地硬件与常用开关直控，收紧搜词/查价/提问边界不误拦截 AI 请求）+ `AiRouterClient`（多模型协议路由 + 主模型超时 90 秒软熔断 + `VisionGateway` 4 级视觉回退）+ `DualMemoryVault`（瞬态备忘自动过期 vs `USER.md` 长期偏好）+ `ShellMindDoctor`（一键诊断自检）。

---

## 5. 桌面端 `dsh-luban` 双端协同架构 (Joint Contract v2 / v3)

```text
手机端 ShellMind (v3.0.1)                                   电脑端 DSH 鲁班工作台 (dsh-luban)
+-----------------------------------+                       +----------------------------------+
| MainActivity / OverlayHudManager  |                       | Workbench v2 HTTP Server (:8952) |
|   ├── LubanRemoteClient           | === LAN / ADB Rev ==> |   ├── /remote/state & /command   |
|   │   (非VPN物理网卡绑定 / CIDR)  |   (+ /mobile/artifact |   ├── /remote/mobile/poll|result |
|   │   (4级路由 + 急单 + 沙盘图传) |    + urgent:true)     |   ├── /remote/mobile/artifact    |
|   │   (Worker >=2次断网自动重发现)|                       |   └── /dialogue (角色直聊路由)   |
|   ├── LubanBridgeReceiver (DUMP)  |                       +----------------------------------+
|   │   (仅system/shell无界面唤醒)  |                                      ^
|   └── MobileCompanionServer       | <== 6位短码主动反连 == Companion Client (绕过入站防火墙)
|       (:8953 HTTP + :8954 UDP     |   (/companion/pair       ├── 自动发现 _shellmind._tcp.
|        + _shellmind._tcp. mDNS)   |    /exec /outbox/in)     └── 调度手机后台副屏外勤任务
+-----------------------------------+
```

1. **反向免防火墙伴侣网关 (`MobileCompanionServer :8953`) & `DUMP` 保护静默唤醒 (`LubanBridgeReceiver`)**：
   - 手机监听 `:8953` HTTP、`:8954` UDP (`DSH_LUBAN_DISCOVER`) 并注册 `_shellmind._tcp.` NSD/mDNS 服务；
   - 通过 **6 位一次性配对码** 在 `/companion/pair` 交换 Bearer Token 并回写桌面端地址；提供 `/companion/ping`、`/companion/exec` 与 `/companion/outbox` + `/companion/inbox` 反向队列，让手机向 `:8952` 直连受电脑入站防火墙阻挡时自动经 `:8953` 完成请求与回执。
   - 新增 `LubanBridgeReceiver`（强制声明 `android:permission="android.permission.DUMP"`，仅限 `system(1000)` / `shell(2000)` / ADB 触发），支持 `ensure_companion` 与 `probe_state` 静默唤醒 `:8953` 与 Worker，绝不亮屏、不震动、不发声、不弹出 Activity。
2. **VPN 共存物理局域网绑定与 Worker 自动重发现 (`LubanRemoteClient`)**：
   - 使用纯 Java `ipv4InCidr` 与 `ConnectivityManager` 非 VPN 物理网卡 `Network.openConnection(url)`，解决手机开启全局 TUN VPN 时无法直连同 Wi-Fi 桌面端的问题。
   - 后台轮询线程在连续遇到 `>= 2` 次网络错误或非 401 HTTP 失败时自动调用 `discoverDesktopLubanUrl(app)`，在局域网 IP 与 `127.0.0.1:8952`（`adb reverse`）间平滑无缝切换。
3. **桌面原型沙盘直传 (`/remote/mobile/artifact`)、`urgent: true` 急单与草稿快捷通道**：
   - `LubanRemoteClient.uploadMobileArtifact`、`luban_remote(action="artifact_upload")` 与 `bg_snapshot(upload_to_luban=true)` 支持将后台虚拟副屏截图或手机相册附图送入桌面端原型沙盘；网络失败时自动重搜桌面地址并重试。
   - `isUrgentCommandText` 识别 `急单：`、`急单:`、`加急：`、`加急:` 及 `⚡` 前缀并自动写入 `"urgent": true`；`MainActivity`「🖥 桌面鲁班」面板内置 **`⚡ 发急单`**、**`📝 记草稿`**（`草稿：`）与 **`🖼 截屏送沙盘`** 快捷按钮。
4. **零手机 API Key 四级算力路由 + `🧠 升维交主脑` + `/dialogue`**：
   - 路由通道支持 `auto` / `prefer_luban` / `local_only`，四级算力档位支持 `auto` / `l1_web`（L1 免费草稿）/ `errand_no_qa`（L2 外勤快查）/ `l3_main`（L3 主脑精思），支持 `life` / `engineering` 上下文模式切换。
   - L1 草稿气泡附带 **`🧠 升维交主脑`** 按钮，结构化剥离草稿并唤醒桌面主脑重算。
   - `/dialogue` 接口支持手机与桌面工作台角色（`@coordinator`、`@worker.errand`、`@qa.blackbox`）按 `target` 与可选 `ticketId` 实时直聊。
