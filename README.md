# ShellMind（随身鲁班）

**免 Root 安卓随身 AI 管家 · 手机无线联动电脑端 AI 与 [桌面鲁班（DSH 鲁班工作台）](https://github.com/WeiQiLuo-HIAS/dsh-luban) (`v3.1.1`)**

装到手机里就能直接用，不依赖 Root 权限、不收集上传你的个人隐私，也没有乱七八糟的广告推送。平时在手机桌面边缘挂一枚半透明悬浮球，点一下就能语音或打字使唤它：开关手电筒、调亮度、静音等本地操作一秒完成；看别人发来的分享链接、记临时取件码和个人偏好井井有条；需要时还能在不打扰主屏幕的隐身后台屏幕里帮你操作手机上装着的各种应用，遇到登录或最终付款前自动停手交给你把关；而且只需点一下引导卡或输入 6 位配对码，就能让电脑上的 AI 助手或 **[🖥 桌面鲁班 (`dsh-luban`)](https://github.com/WeiQiLuo-HIAS/dsh-luban)** 无线接管协同，手机端不用填任何付费密钥也能跑！

- **[🎮 在线交互演示（点开网页即可体验，无需安装）](https://weiqiluo-hias.github.io/ShellMind/)** · **[纯小白安装与上手教程（从零开始）](./docs/BEGINNER_GUIDE_ZH.md)** · **[English README (`README_EN.md`)](./README_EN.md)** · **[更新日志 (`CHANGELOG.md`)](./CHANGELOG.md)** · **[AI 接入与授权剧本 (`AI_SETUP.md`)](./AI_SETUP.md)**
- **离线演示源文件**：[`docs/demo/index.html`](./docs/demo/index.html) *（提示：若在 GitHub 网页直接点源文件只会显示 HTML 代码，请点击上方在线交互演示，或下载仓库后本地双击打开）*
- **配套电脑端 & 示例**：**[DSH 鲁班工作台 (`dsh-luban`)](https://github.com/WeiQiLuo-HIAS/dsh-luban)**（[在线体验](https://weiqiluo-hias.github.io/dsh-luban/)） · **[社区机型适配配方示例](./examples/oem-recipes/README.md)**

> [!IMPORTANT]
> **第一次用 GitHub？20 秒看懂怎么用：**
> 1. **先点着玩试试看**：不用安装软件，直接点上面的 **[🎮 在线交互演示（网页点开即玩）](https://weiqiluo-hias.github.io/ShellMind/)**，在网页里就能点开模拟手机界面体验全套流程。
> 2. **千万不要点绿色的 `Code -> Download ZIP`！** 那里下回来的是给程序员看的源码压缩包，手机上点不开也装不上。
> 3. **正确下载安装包**：点开右边的 **[Releases 正式发布页](https://github.com/WeiQiLuo-HIAS/ShellMind/releases)**，找到最新版本的 **`ShellMind-v3.1.1.apk`** 下载安装到 Android 8.0+ 手机。
> 4. **以后更新千万别卸载**：直接下载新安装包**覆盖安装**，就能完整保留你存好的密钥、备忘、历史对话、应用配方和电脑授权。
> 5. **不懂代码也能 1 分钟配通电脑**：打开手机 ShellMind 的 **「🖥 桌面鲁班」** 标签页，点一下 **`📋 复制 AI 接入引导卡`** 发给电脑上的 AI 助手；软件会自动协商随机空闲端口并用 6 位配对码或引导卡连接，不同电脑/手机各用各的端口，不用人手改配置。

---

## 新手第一次打开怎么用？（3 步直接上手）

1. **打开先试本地秒执行 & 开悬浮球**：刚装好打开默认进入 **`💬 AI 助手`** 首页，直接点欢迎卡上的 **`🔦 试试本地秒执行：打开手电筒`**（零密钥即可秒亮，还能一键撤回）；想随时语音使唤，点 **`🛸 开启侧边悬浮球`** 或去 **`🩺 体检与开关`** 点直达按钮打开悬浮窗与麦克风权限。
2. **给它接上“大脑”（二选一）**：
   - **手机自己用**：点顶部模型下拉框 **`+ 自定义 / 切换模型…`**（或 **`🧭 打开新手引导`**），选服务商填入自己的密钥，点 **`⚡ 测通能力并切换`**；
   - **手机 0 密钥连电脑用**：手机和电脑连同一 Wi-Fi（或手机开热点给电脑），点进 **`🖥 桌面鲁班`** 标签页，点 **`📡 自动搜寻同 Wi-Fi / 手机热点电脑`** 或输入 **6 位配对码**连上桌面鲁班，或点 **`📋 复制 AI 接入引导卡`** 发给任意电脑 AI 助手即可无线接通。
3. **（可选）解锁后台隐身副屏**：日常对话、悬浮球、读分享链接和本地开关不用连电脑就能直接用；如果你希望“主屏刷视频聊天，AI 在看不见的后台屏帮你查 App”，插数据线连电脑 1 分钟完成一次授权即可，拔线重启长期有效（详见 **[纯小白教程](./docs/BEGINNER_GUIDE_ZH.md)** 或 **[AI 授权剧本](./AI_SETUP.md)**）。

---

## 它能帮你做什么？（全大白话版）

| 功能 | 一句话说明 |
| :--- | :--- |
| **🔌 电脑 AI 无线接管手机** | 在手机点一下 **`📋 复制 AI 接入引导卡`** 发给电脑上的任意 AI 助手，或用 6 位配对码连上电脑端工作台；软件会自动协商随机空闲端口，不同电脑和手机各用各的端口，不用人手改配置。 |
| **💬 多任务独立对话 & 模型自由切** | 支持主流 AI 服务商及任意兼容接口，能同时开多个独立任务窗口、随时精简旧聊天省流量，也能导出完整对话记录备份。 |
| **🛸 侧边悬浮球与语音小窗** | 平时贴边半透明待命不挡视线，逛其他软件时点一下就能直接说话或打字，不打断当前屏幕，且与主界面共享同一段对话。 |
| **👻 后台隐身副屏 + `🧩 应用配方`** | 收到各种社交/商品分享短链时，后台直接帮你读出正文和图片要点；需要进 App 实时操作时，在看不见的后台屏里静默打开本机已装的任意应用，顺手保存操作配方下次直达。 |
| **⚡ 常用指令本地秒执行** | 开关手电筒、调亮度、调音量/静音、定闹钟/倒计时、打开勿扰、扫码/付款码等，**不用联网等 AI 思考**，点错了还能一键撤回。 |
| **⛔ 关键操作自动停手给你把关** | 浏览比价、翻页查信息全程流畅运行；真正遇到登录、验证码或「立即支付 / 确认付款」时立刻停手弹窗，你处理完点一下 **`▶ 我处理完了，继续执行`** 再接着收尾。 |
| **🔐 一次授权，拔线也一直有效** | 只需插电脑完成一次授权，拔掉数据线、重启手机后高级权限依然有效；还能按需为其他需要高级权限的玩机工具提供内置共享。 |
| **🛡 防检测隐身模式** | 玩游戏或打开银行/支付 App 前点一下一键隐身（可放到手机下拉快捷开关里），瞬间静默收起辅助开关、无线调试和连接服务；用完点 **`🔓 退出隐身恢复调试`** 秒级找回。 |
| **📒 临时备忘 vs 长期习惯** | 快递取件码、临时待办会自动过期清理，**不混进你的长期习惯**，找历史备忘也能一键搜索。 |
| **🖥 桌面鲁班（DSH 鲁班工作台）深度协同** | 与开源电脑端 **[DSH 鲁班工作台 (`dsh-luban`)](https://github.com/WeiQiLuo-HIAS/dsh-luban)** 原生打通，手机 **0 密钥**直接借用电脑端四级算力（免费草稿 / 快查 / 主脑精思），支持一键 **`⚡ 发急单`**、**`📝 记草稿`**、**`🖼 截屏送沙盘`**、**`🧠 升维交主脑`** 与多角色直接沟通。 |

---

## v3.1.1 更新了什么？

1. **零固定端口假设 + 每台设备全自动动态协商**：
   - 修复初次安装时默认写死端口与地址导致的新手误报问题；手机伴侣与桌面工作台全面支持按设备动态分配空闲端口，并通过同 Wi-Fi / 手机热点自动搜寻、6 位短码配对与多候选地址互信交换自动打通，不写死任何固定端口号。
2. **纯小白引导与无障碍体验升级**：
   - 体检页与首页新手卡全面改用白话提示与一键直达权限按钮（悬浮窗权限、麦克风权限、通知读取、开发者选项一步直达），未配对桌面端时显示清晰的引导提示而非红字报错。
3. **上线在线交互演示 & 零硬编码动态端口模拟器**：
   - 新增 GitHub Pages 在线交互演示（**[点击直接体验](https://weiqiluo-hias.github.io/ShellMind/)**），新增「🎲 模拟换台电脑/手机（随机动态端口）」按钮，直观展示任意设备随机端口下依然一键互通。

> 更早版本（`v3.1.0` 通用 MCP 与零商业包名硬编码重构、`v3.0.x` 等）的详细记录请查看 **[更新日志 (`CHANGELOG.md`)](./CHANGELOG.md)**。

---

<details>
<summary>🔧 开发者协议与技术细节（点击展开）</summary>

1. **通用标准 Streamable-HTTP MCP (`/mcp`) & 自描述端点**：
   - `MobileCompanionServer` 优先尝试默认伴侣端口并在被占用时自动回退至系统分配的空闲端口 (`port 0`)，通过 UDP 发现广播与 `_shellmind._tcp.` mDNS/NSD 广播真实监听端口与 `companionUrls`。
   - 提供标准 JSON-RPC 2.0 **`POST /mcp`**（`initialize`、`notifications/initialized`、`ping`、`tools/list`、`tools/call`）与 **`GET /mcp`**，支持 `Authorization: Bearer`、`X-Companion-Token` 与 `?token=` 三通道鉴权。
   - 暴露 8 个扁平 Schema MCP 工具：`mobile_search`、`mobile_open`、`mobile_act`、`mobile_snapshot`（默认附带并分离为标准 `image/jpeg` 内容块）、`mobile_recipe`、`mobile_handoff`、`mobile_catalog` 与 `mobile_close`。
   - 提供 **`GET /companion/manifest`** 与 **`GET /companion/skill.md`** 动态自描述能力文档，实时返回当前可用基址、真实端口、已沉淀应用配方数量、上下文卫生建议与安全红线。
2. **100% 零商业包名硬编码 & `PUBLIC` 离屏副屏引擎**：
   - 彻底移除商业包名硬编码映射表；`BgVirtualDisplayManager` 直接基于本机 `PackageManager` 已安装应用标签、`DeviceAssetCard`、按需 `bg_catalog` 检索与 `AppRecipeVault`（支持 `id` / `recipeId`、`displayName`、`aliases` 别名与 `delete`）动态解析目标应用。
   - `ShellUserService` 按 AOSP `PUBLIC` 标志梯队创建离屏 `VirtualDisplay`，配合 `ShareLinkResolver` (`read_share_link`) 纯 HTTP 短链解析、动作层支付红线物理冻结与 `HarnessSessionStore` (`index.json` / `timeline.jsonl` / `/compact` / `/export`)。
3. **桌面鲁班 (`dsh-luban`) 协同与无线自唤醒**：
   - `LubanRemoteClient` 支持 `_dsh-luban._tcp.` mDNS、UDP 动态端口发现、非 VPN 物理局域网网卡绑定、`lubanUrls` 多候选地址配对、`/remote/mobile/artifact` 沙盘直传、`urgent: true` 急单与 `/dialogue` 角色直聊（`@coordinator` / `@worker.errand` / `@qa.blackbox`）。
   - `SelfAdbReviver` 实现 Android 524 字节小端序 RSA + 纯 Java TLS 1.3 无线 ADB 自唤醒 `uid=2000`；`LubanBridgeReceiver` 提供受 `DUMP` 权限保护的无界面静默唤醒。
4. **从源码编译（给开发者）**：
   - 环境要求：JDK 17、Android SDK 35、`gradle` 8.7：
     ```bash
     gradle testDebugUnitTest assembleDebug assembleRelease --stacktrace
     ```
   - 如需构建正式签名 APK，可通过 Gradle 属性或 `apksigner` 传入自己的 `.jks` 签名证书（仓库中不包含作者个人证书与密钥）。

</details>

---

## 版权与开源协议

[MIT License](LICENSE)
