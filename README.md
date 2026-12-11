# ShellMind（随身外骨骼）

**住进你安卓手机里的全能 AI 大管家** —— 免 Root、零广告、不上传隐私，动动嘴就能替你管手机、看链接、在后台隐身跑腿查信息。

👉 [点开网页直接体验（免安装）](https://weiqiluo-hias.github.io/ShellMind/) ｜ [下载手机安装包 (.apk)](https://github.com/WeiQiLuo-HIAS/ShellMind/releases/latest) ｜ [纯小白 3 分钟上手教程](./docs/BEGINNER_GUIDE_ZH.md) ｜ [English](./README_EN.md)

## 核心亮点

- **🎙 随时动嘴使唤，解放双手**：贴边悬浮球或聊天框一键说话，支持免按键连续对话；开手电筒、调亮度、静音、记取件码眨眼完成，点错还能一键撤回。
- **👻 后台隐身跑腿，不抢主屏幕**：你照常刷视频、回消息，大管家在看不见的后台屏幕里替你打开应用查信息；遇到登录、验证码或付款前自动停手交给你把关。
- **🎬 丢链接、发截图都能直接看懂**：长文章、聊天截图，甚至干货全在画面里的短视频分享链接，发给它就能直接提炼重点。
- **🖥 手机能独立用，也能连电脑协同**：既可在手机里填自己的模型密钥独立使用，也能同 Wi-Fi / 热点一键连上电脑端 AI 或配套的 **[DSH 外骨骼工作台](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)**（手机不填密钥也能借力电脑；玩游戏或开银行软件前还支持一键隐身防误报）。

## 3 步装进手机

> [!TIP]
> **千万别点绿色的 `Code -> Download ZIP`**（那是给程序员看的源码压缩包，手机上装不了）！请前往 **[Releases 发布页](https://github.com/WeiQiLuo-HIAS/ShellMind/releases/latest)** 下载 **`ShellMind-v3.2.0.apk`**；以后升级直接**覆盖安装**，对话和设置都会完整保留。

1. 装好后点「打开手电筒」秒测基础能力，并按提示开启悬浮窗和麦克风权限；
2. 填自己的模型密钥，或在「🖥 桌面外骨骼」页用 6 位配对码 / 引导卡无线连上电脑；
3. （可选）Android 11+ 免电脑直接在通知栏输入 6 位无线调试码，解锁后台隐身跑腿（详细图文见 [纯小白教程](./docs/BEGINNER_GUIDE_ZH.md)）。

## 更多指南与配套项目

- 📚 [纯小白安装与上手教程](./docs/BEGINNER_GUIDE_ZH.md) ｜ [完整更新日志 (`v3.2.0`)](./CHANGELOG.md) ｜ [电脑与多 AI 接入说明](./AI_SETUP.md) ｜ [社区机型适配示例](./examples/oem-recipes/README.md) ｜ [离线演示源文件](./docs/demo/index.html) *（提示：下载后本地双击打开；在线直接体验请点顶部链接）*
- 🖥 配套电脑端拍档：**[DSH 外骨骼工作台（dsh-exoskeleton）](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)**（[网页演示](https://weiqiluo-hias.github.io/dsh-exoskeleton/)）

---

<details>
<summary>🔧 开发者架构、协议与编译说明（程序员点击展开）</summary>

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
