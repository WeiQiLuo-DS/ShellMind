# 更新日志 (CHANGELOG)

本文件记录 **ShellMind（随身鲁班）** 从 `v2.5.0` 到 `v3.0.1` 的完整演进历程。

---

## [v3.0.1] - 2026-12-10

### 新增与优化
- **桌面原型沙盘直传 (`POST /api/workbench-v2/remote/mobile/artifact`)**：
  - `LubanRemoteClient.uploadMobileArtifact` 支持将后台虚拟副屏截图或相册附图附带 `label`/`ticketId`/`note`/`html` 直传桌面端原型沙盘，若当前桌面端地址 `IOException` 失联则自动重搜桌面端并重试一次。
  - `BgVirtualDisplayManager`（`bg_snapshot` 支持 `upload_to_luban=true`）、`AiRouterClient` 与 `CommandCoordinator`（`luban_remote` 新增 `artifact_upload` 动作）全链路打通，在无活跃后台副屏且未传 `image_b64` 时返回明确错误提示。
- **急单直通 / 草稿快捷按钮与 Worker 自动重发现**：
  - `LubanRemoteClient` 新增 `isUrgentCommandText`（识别 `急单：`、`急单:`、`加急：`、`加急:` 或 `⚡` 前缀）并在 `buildContractV2CommandPayload` 自动注入 `"urgent": true`；后台 Worker 轮询连续遇到 `>= 2` 次网络或非 401 HTTP 异常时自动触发 `discoverDesktopLubanUrl`，无缝在局域网直连与 `127.0.0.1:8952` (`adb reverse`) 间切换。
  - `MainActivity`「🖥 桌面鲁班」面板新增 **`⚡ 发急单`**、**`📝 记草稿`** 与 **`🖼 截屏送沙盘`** 快捷操作按钮。
- **受 `DUMP` 权限保护的无界面伴侣唤醒器 (`LubanBridgeReceiver`)**：
  - 新增 `LubanBridgeReceiver`（注册于 `AndroidManifest.xml`，`android:exported="true"` 且强制要求 `android:permission="android.permission.DUMP"`，仅限 `system(1000)` / `shell(2000)` / ADB 调用），仅接受空指令、`ensure_companion` 或 `probe_state`，纯后台拉起 `:8953` 伴侣网关与远控 Worker，不亮屏、不震动、不发声、不拉起任何 Activity。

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
- **零防火墙无线伴侣网关 (`MobileCompanionServer :8953` & `:8954`) & 脱机自唤醒 (`SelfAdbReviver`)**：
  - 支持手机端主动监听 `:8953` HTTP + `:8954` UDP + `_shellmind._tcp.` mDNS 广播与 **6 位随机配对码**，方便电脑端 `[dsh-luban](https://github.com/WeiQiLuo-DS/dsh-luban)` 主动反连并绕过入站防火墙。
  - `SelfAdbReviver` 支持 RSA-2048 + TLS 1.3 本地无线 ADB 握手按需自唤醒 `uid=2000` 权限共享服务。
- **桌面鲁班 (`dsh-luban`) 四级算力联动、`🧠 升维交主脑` 与 `/dialogue` 角色直聊**：
  - 支持手机零本地 API Key 切换算力路由（`auto` / `prefer_luban` / `local_only`）与四级档位（`自动分级` / `L1 免费草稿` / `L2 外勤快查` / `L3 主脑精思`）。
  - 对话气泡内置 **`🧠 升维交主脑`** 按钮，工作台面板内置 **`/dialogue`** 多角色直聊（`@coordinator` / `@worker.errand` / `@qa.blackbox`）。
- **文档、交互演示与单测体系升级**：
  - 新增英文文档 [`README_EN.md`](./README_EN.md)、独立离线可交互演示 [`docs/demo/index.html`](./docs/demo/index.html) 与 `ShellMindCoreTest` 全套核心单测。

---

## [v2.9.0]

- 新增 `SelfAdbReviver` Android 标准 524 字节小端序 `RSAPublicKey` 编码与 SHA-1 DigestInfo PKCS#1 签名，新增 `autoEnsureShizukuHub` 双栈唤醒（兼容经典 `127.0.0.1:5555` 与无线调试 `A_STLS` TLS 1.3）。
- 新增 `MobileCompanionServer`（`:8953` HTTP / `:8954` UDP / mDNS）反向免防火墙伴侣通道与 6 位随机配对码（`/companion/ping`、`/companion/pair`、`/companion/exec`、`/companion/outbox`、`/companion/inbox`）。
- 防检测隐身模式开启时同步静默停掉 `:8953` 伴侣端口与后台副屏。

---

## [v2.8.2]

- `LubanRemoteClient` 新增纯 Java IPv4 CIDR 匹配（`ipv4InCidr`）与 `ConnectivityManager` 非 VPN 物理局域网绑定（`openLanAwareConnection`），解决手机开全局 TUN VPN 时无法直连同 Wi-Fi 桌面端的问题。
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

- 新增 `ShareLinkResolver`（`read_share_link`）纯 HTTP 秒解小红书、抖音、淘宝、大众点评等分享短链。
- `BgVirtualDisplayManager` 新增 `bg_app_session` 一步直搜与自动跳过开屏广告/历史配方弹窗，每轮返回紧凑 `pageDigest`。
- 工具参数全面扁平化，取消 `args_json`/`steps_json`/`patch_json` 嵌套转义，前置冻结静态资产卡与 `USER.md`。
- 动作层精准付款红线（放行阅读与返回，仅拦截真正支付确认与密码键盘）。

---

## [v2.6.2]

- 在「🎛 快捷开关」新增 **`🔓 退出隐身恢复调试`**，一键找回被隐藏的开发者选项并尝试恢复 USB 调试，同步支持语音/文字指令与控制中心磁贴双向切换。

---

## [v2.6.1]

- 对齐桌面端 `dsh-luban` Joint Contract v2：补全 `x-workbench-remote: 1` 请求头、`deviceId`/`capabilities`/`ticketId`/`currentApp` 字段，自动剥离候选地址末尾 `/remote`，支持外勤任务直通 `errand_no_qa`。

---

## [v2.6.0]

- 上线隐身后台副屏引擎（`uid=2000` 在线创建不可见离屏副屏）与 `app-recipes` 经验沉淀。
- 升级无障碍扫描开关以支持微信小程序与内嵌 Web 树深层识别。
- 上线同 Wi-Fi / 热点无线联动 `dsh-luban` 与 **`🧠 升维交主脑`** 机制。

---

## [v2.5.0]

- 全界面与提示语口语化重构（替换内部生僻代号为直观中文）。
- 高危安全加固：Shizuku 兼容服务调用方 UID/包名与白名单校验、移除测试广播、关闭 `allowBackup`、加固 Shell 转义/Intent URI/TLS SNI 校验与跨源 Key 隔离。
- 新增 JUnit 4 核心单测（`ShellMindCoreTest`）与 GitHub Actions 构建门禁。
