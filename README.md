# ShellMind（随身外骨骼）

**免 Root 安卓随身 AI 管家 · 手机无线联动电脑端 AI 与 [DSH 外骨骼工作台（dsh-exoskeleton）](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton) (`v3.2.0`)**

装到手机里就能直接用，不依赖 Root 权限、不收集上传你的个人隐私，也没有乱七八糟的广告推送。平时在手机桌面边缘挂一枚半透明悬浮球，或者直接点主界面底部的 `🎙` 语音按钮与 **`🗣 连续语音对话`**，随时语音或打字使唤它：开关手电筒、调亮度、静音等本地操作一秒完成；发图或丢给它图文/视频分享链接，自动提取关键帧和图文要点（可直传电脑端桌面外骨骼沙盘）；需要时还能在不打扰主屏幕的隐身后台副屏里帮你操作手机上装着的各种应用（纯自绘界面也会自动截图看图操作），遇到登录或最终付款前自动停手交给你把关；支持 **Android 11+ 纯手机 6 位配对码免电脑激活**，而且只需点一下引导卡或输入 6 位配对码，就能让电脑上的 AI 助手或 **[🖥 DSH 外骨骼工作台（dsh-exoskeleton）](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)** 无线接管协同，手机端不用填任何付费密钥也能跑（连说话录音都能直传电脑端处理）！

- **[🎮 在线交互演示（点开网页即可体验，无需安装）](https://weiqiluo-hias.github.io/ShellMind/)** · **[纯小白安装与上手教程（从零开始）](./docs/BEGINNER_GUIDE_ZH.md)** · **[English README (`README_EN.md`)](./README_EN.md)** · **[更新日志 (`CHANGELOG.md`)](./CHANGELOG.md)** · **[AI 接入与授权剧本 (`AI_SETUP.md`)](./AI_SETUP.md)**
- **离线演示源文件**：[`docs/demo/index.html`](./docs/demo/index.html) *（提示：若在 GitHub 网页直接点源文件只会显示 HTML 代码，请点击上方在线交互演示，或下载仓库后本地双击打开）*
- **配套电脑端 & 示例**：**[DSH 外骨骼工作台（dsh-exoskeleton）](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)**（[在线体验](https://weiqiluo-hias.github.io/dsh-exoskeleton/)） · **[社区机型适配配方示例](./examples/oem-recipes/README.md)**

> [!IMPORTANT]
> **第一次用 GitHub？20 秒看懂怎么用：**
> 1. **先点着玩试试看**：不用安装软件，直接点上面的 **[🎮 在线交互演示（网页点开即玩）](https://weiqiluo-hias.github.io/ShellMind/)**，在网页里就能点开模拟手机界面体验全套流程。
> 2. **千万不要点绿色的 `Code -> Download ZIP`！** 那里下回来的是给程序员看的源码压缩包，手机上点不开也装不上。
> 3. **正确下载安装包**：点开右边的 **[Releases 正式发布页](https://github.com/WeiQiLuo-HIAS/ShellMind/releases)**，找到最新版本的 **`ShellMind-v3.2.0.apk`** 下载安装到 Android 8.0+ 手机。
> 4. **以后更新千万别卸载**：直接下载新安装包**覆盖安装**，就能完整保留你存好的密钥、备忘、历史对话、应用配方和电脑授权。
> 5. **不懂代码也能 1 分钟配通电脑**：打开手机 ShellMind 的 **「🖥 桌面外骨骼」** 标签页，点一下 **`📋 复制 AI 接入引导卡`** 发给电脑上的 AI 助手；软件会自动协商随机空闲端口并用 6 位配对码或引导卡连接，不同电脑/手机各用各的端口，不用人手改配置。

---

## 新手第一次打开怎么用？（3 步直接上手）

1. **打开先试本地秒执行、主界面语音 & 开悬浮球**：
   - 刚装好打开默认进入 **`💬 AI 助手`** 首页，直接点欢迎卡上的 **`🔦 试试本地秒执行：打开手电筒`**（零密钥即可秒亮，还能一键撤回）。
   - 输入框左侧就有 **`🎙` 语音按钮**（点一下直接说话）和 **`🖼` 附图按钮**（发图或截图给 AI）；想解放双手连续聊天，去 **`🎛 快捷开关`** 打开 **`🗣 连续语音对话`**。
   - 想在其他软件上方随时语音使唤，点 **`🛸 开启侧边悬浮球`** 或去 **`🩺 体检与开关`** 点直达按钮打开悬浮窗与麦克风权限。
2. **给它接上“大脑”（二选一）**：
   - **手机自己用**：点顶部模型下拉框 **`+ 自定义 / 切换模型…`**（或 **`🧭 打开新手引导`**），选服务商填入自己的密钥，点 **`⚡ 测通能力并切换`**。
   - **手机 0 密钥连电脑用**：手机和电脑连同一 Wi-Fi（或手机开热点给电脑），点进 **`🖥 桌面外骨骼`** 标签页，点 **`📡 自动搜寻同 Wi-Fi / 手机热点电脑`** 或输入 **6 位配对码**连上 **DSH 外骨骼工作台（dsh-exoskeleton）**，或点 **`📋 复制 AI 接入引导卡`** 发给任意电脑 AI 助手即可无线接通。连接后连 **`🎙` 说话录音**也能 0 API 密钥直传桌面外骨骼处理。
3. **（可选）解锁后台隐身副屏（Android 11+ 免电脑直接激活）**：
   - 日常对话、悬浮球、语音、发图、读视频/图文分享链接和本地开关不用解锁就能直接用。
   - 如果你希望“主屏刷视频聊天，AI 在看不见的后台副屏帮你查 App”：
     - **Android 11 及以上（免电脑）**：在引导页或 **`🎛 快捷开关`** 点 **`📱 纯手机 6 位码配对无线调试`**，跳进系统「无线调试 → 使用配对码配对设备」，下拉通知栏把 6 位配对码填进去即可本机完成激活！
     - **通用方式（或 Android 10 及以下）**：插数据线连电脑 1 分钟完成一次授权，拔线重启长期有效（详见 **[纯小白教程](./docs/BEGINNER_GUIDE_ZH.md)** 或 **[AI 授权剧本](./AI_SETUP.md)**）。

---

## 它能帮你做什么？（全大白话版）

| 功能 | 一句话说明 |
| :--- | :--- |
| **🎙 主界面直听 & 🗣 连续语音对话** | 聊天底部自带 `🎙` 语音按钮，打开「🗣 连续语音对话」后 AI 说完自动继续听你下一句；连电脑端桌面外骨骼时还可 0 密钥把录音直接送去桌面转写处理。 |
| **🖼 聊天发图 & 🎬 视频链接 2×2 关键帧识图** | 点聊天框旁的 `🖼` 可直接发图或截图给 AI 看图（或直传桌面外骨骼原型沙盘）；丢给它一条图文或短视频分享链接，自动抽取文案、配图或 **2×2 关键帧拼接图**看懂内容。 |
| **👻 后台隐身副屏 + 纯自绘界面自动识图** | 在看不见的后台屏里静默打开本机已装应用并保存 `🧩 应用配方`；遇到没有文字控件的纯图片/自绘界面时，自动截图交给视觉能力识别坐标继续操作。 |
| **📱 纯手机 6 位码免电脑激活** | Android 11+ 手机不用找电脑和数据线，直接在通知栏输入系统「无线调试」6 位配对码即可在本机完成首次授信，拔掉任何外设长期可用。 |
| **🤖 原厂语音助手闭环回读** | 需要调用手机自带语音助手（如小爱、小布、蓝心小V、YOYO、小艺、Bixby）处理硬件深度操作时，会自动监督等待并把真实回复文字回读到对话里。 |
| **🔌 电脑 AI 无线接管手机** | 在手机点一下 **`📋 复制 AI 接入引导卡`** 发给电脑上的任意 AI 助手，或用 6 位配对码连上 **DSH 外骨骼工作台**；软件会自动协商随机空闲端口，不用人手改配置。 |
| **⚡ 常用指令本地秒执行 + ↩ 一键撤回** | 开关手电筒、调亮度、调音量/静音、定闹钟/倒计时、打开勿扰、扫码/付款码等，**不用联网等 AI 思考**，点错了还能一键撤回。 |
| **⛔ 关键操作自动停手给你把关** | 浏览比价、翻页查信息全程流畅运行；真正遇到登录、验证码或「立即支付 / 确认付款」时立刻停手弹窗，你处理完点一下 **`▶ 我处理完了，继续执行`** 再接着收尾。 |
| **🛡 防检测隐身模式** | 玩游戏或打开银行/支付 App 前点一下一键隐身（可放到手机下拉快捷开关里），瞬间静默收起辅助开关、无线调试和连接服务；用完点 **`🔓 退出隐身恢复调试`** 秒级找回。 |
| **📒 临时备忘 vs 长期习惯** | 快递取件码、临时待办会自动过期清理，**不混进你的长期习惯**，找历史备忘也能一键搜索。 |
| **🖥 DSH 外骨骼工作台深度协同** | 与开源电脑端 **[DSH 外骨骼工作台（dsh-exoskeleton）](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)** 原生打通，手机 **0 密钥**直接借用电脑端四级算力（免费草稿 / 快查 / 主脑精思），支持一键 **`⚡ 发急单`**、**`📝 记草稿`**、**`🖼 截屏送沙盘`**、**`🧠 升维交主脑`** 与多角色直接沟通。 |

---

## v3.2.0 更新了什么？

1. **主界面 `🎙` 语音直听 + `🗣 连续语音对话` + 0-API 语音直传桌面外骨骼**：
   - 在聊天输入栏左侧新增 `🎙` 语音按钮；在悬浮窗与快捷开关中新增 **`🗣 连续语音对话`** 模式，AI 语音播报完成后自动继续收音。当手机未填 API Key 且开启桌面外骨骼优先路由时，直接录制 WAV 语音并直传桌面端完成转写与决策。
2. **聊天 `🖼` 附图 + 短视频链接 2×2 关键帧识图 + 沙盘直传**：
   - 聊天栏 `🖼` 支持拍照/选图/截图附带发送，且可直接送入桌面外骨骼原型沙盘；丢给它的分享链接若含视频流，会自动抽取 2×2 关键帧故事板与内嵌字幕，交由桌面外骨骼沙盘或本机多模态视觉一次看懂。
3. **后台隐身副屏 0 节点自动截图视觉兜底 & 原厂助手闭环回读**：
   - 当后台虚拟副屏打开自绘/游戏/无节点页面时，自动截取画面触发视觉兜底坐标识别；调用手机原厂语音助手时自动拆解单句原子指令并轮询回读真实回复。
4. **Android 11+ 纯手机 6 位码免电脑配对无线调试 + 品牌全面统一**：
   - 内置纯本机通知栏 6 位无线调试配对流，无需电脑即可在手机上完成首次无线激活；移动端 **ShellMind（随身外骨骼）** 与电脑端 **[DSH 外骨骼工作台（dsh-exoskeleton）](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)** 完成全链路命名、协议与交互演示统一升级。

> 更早版本（`v3.1.1`、`v3.1.0`、`v3.0.x` 等）的详细记录请查看 **[更新日志 (`CHANGELOG.md`)](./CHANGELOG.md)**。

---

<details>
<summary>🔧 开发者协议与技术细节（点击展开）</summary>

1. **通用标准 Streamable-HTTP MCP (`/mcp`) & 自描述端点**：
   - `MobileCompanionServer` 动态绑定可用端口并在被占用时自动回退系统分配空闲端口 (`port 0`)，通过 UDP 发现广播（`DSH_EXOSKELETON_DISCOVER` / `DSH_EXOSKELETON_FIND_HUB` / `SHELLMIND_DISCOVER`）与 `_shellmind._tcp.` mDNS/NSD 广播真实监听端口与 `companionUrls`。
   - 提供标准 JSON-RPC 2.0 **`POST /mcp`**（`initialize`、`notifications/initialized`、`ping`、`tools/list`、`tools/call`）与 **`GET /mcp`**，支持 `Authorization: Bearer`、`X-Companion-Token` 与 `?token=` 三通道鉴权。
   - 暴露 8 个扁平 Schema MCP 工具：`mobile_search`、`mobile_open`、`mobile_act`、`mobile_snapshot`（默认附带并分离为标准 `image/jpeg` 内容块）、`mobile_recipe`、`mobile_handoff`、`mobile_catalog` 与 `mobile_close`。
   - 提供 **`GET /companion/manifest`** 与 **`GET /companion/skill.md`** 动态自描述能力文档，实时返回当前可用基址、真实端口、已沉淀应用配方数量、上下文卫生建议与安全红线。
2. **纯 Java SPAKE2 本机无线调试配对 (`WirelessAdbPairer`)**：
   - 严格对齐 AOSP `adbd` `pairing_auth` / `pairing_connection` / `tls_connection`（Twisted Edwards Ed25519 + TLS 1.3 Keying Material Exporter `"adb-label\0"` + HKDF-SHA256 AES-128-GCM），配合 `_adb-tls-pairing._tcp.` mDNS 与通知栏 `RemoteInput`，在 Android 11+ 免 PC 完成本地 RSA 公钥授信。
3. **100% 零商业包名硬编码、`PUBLIC` 离屏副屏 0 节点视觉兜底 & 2×2 视频关键帧**：
   - `BgVirtualDisplayManager` 基于本机 `PackageManager` 已安装应用标签、`DeviceAssetCard`、按需 `bg_catalog` 与 `AppRecipeVault` 动态解析应用；遇到 0 节点界面自动附带 JPEG 截图触发视觉兜底。
   - `ShareLinkResolver` 新增视频流探测、内嵌字幕提取与 `MediaMetadataRetriever` 2×2 关键帧故事板拼图；`StockAssistantScaffold` 支持原厂助手单句原子指令编译与闭环回读监督。
4. **DSH 外骨骼工作台 (`dsh-exoskeleton`) 协同与无线自唤醒**：
   - `ExoRemoteClient` 支持 `_dsh-exoskeleton._tcp.` mDNS、UDP 动态端口发现（`DSH_EXOSKELETON_DISCOVER` / `DSH_EXOSKELETON_FIND_HUB`）、非 VPN 物理局域网网卡绑定、`hubUrl` / `hubUrls` 多候选地址配对、`hubToken` 鉴权、`/remote/mobile/artifact` 沙盘图文/WAV 语音上传、`urgent: true` 急单与 `/dialogue` 角色直聊（`@coordinator` / `@worker.errand` / `@qa.blackbox`）。
   - `SelfAdbReviver` 实现 Android 524 字节小端序 RSA + 纯 Java TLS 1.3 无线 ADB 自唤醒 `uid=2000`；`ExoBridgeReceiver` 提供受 `DUMP` 权限保护的无界面静默唤醒。
5. **从源码编译（给开发者）**：
   - 环境要求：JDK 17、Android SDK 35、`gradle` 8.7：
     ```bash
     gradle testDebugUnitTest assembleDebug assembleRelease --stacktrace
     ```
   - 如需构建正式签名 APK，可通过 Gradle 属性或 `apksigner` 传入自己的 `.jks` 签名证书（仓库中不包含作者个人证书与密钥）。

</details>

---

## 版权与开源协议

[MIT License](LICENSE)
