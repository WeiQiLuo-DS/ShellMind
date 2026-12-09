# ShellMind (`v2.4.1-luban`)

**ShellMind** 是一款面向开源社区的原生 Android **免 Root 混合型 AI 大管家与随身控制工作台**。纯 Java 原生构建（零 Termux 依赖、零遥测上报），兼顾端侧 `<1ms` 快反射执行、永久火种反风控底座、全厂商模型无硬编码适配以及与桌面端工作台的双向协同。

---

## 核心特性

- **永久火种过户 (`SEED✓`) & 素机净空护盾**
  - 通过电脑 ADB 一次性授予 `WRITE_SECURE_SETTINGS`、`DUMP`、`PACKAGE_USAGE_STATS` 等高权限，写入系统配置后**拔线与重启依然永久有效**。
  - **静息零无障碍驻留**：平时无障碍服务常关，仅在脉冲读写时毫秒级开启并在结束后自动归零；无需安装官方 Shizuku 包名 (`moe.shizuku.privileged.api`) 即可避开游戏与金融 App 黑名单。
  - **按需隐身 Shizuku 供血中枢 (`StealthShizukuServer`)**：可选通过本地 `app_process (uid=2000)` 或 `SelfAdbReviver` TLS 1.3 为 Key Mapper、AppOps 等第三方 Shizuku 兼容工具按需供血，进入游戏一键「素机净空」瞬间断供消隐。
- **快慢双轨与资产自演化 (`<1ms` FastNluEngine + XRayPortalScanner)**
  - **Aho-Corasick 多模自动机 + 正则槽位**：本地 `<1ms` 零网络拦截常见高频控机指令（手电筒、勿扰模式、亮度/音量、定时闹钟、常用应用高频码、状态快照 `[↩ 撤回]`）。
  - **X 光静态入口探测与闭环写回**：自动解析已安装应用 `shortcuts.xml` 与 URL Scheme；云端大管家首次跑通的新路径立即写回 `device-assets.json`（`verifiedRoutes`），也支持将机型专属控制放到外部 `files/oem-recipes/*.json`，无需在源码中硬编码厂商私有逻辑，下次相同口令端侧 `<1ms` 秒命中。
- **零硬编码模型档案 (`ModelProfileManager`) & 纯本地安全配 Key**
  - 运行时不写死厂商或模型名，支持 Google Gemini 原生协议以及任意 OpenAI 兼容接口（火山方舟豆包 `/api/v3`、DeepSeek、硅基流动、阿里通义、OpenRouter 或自建服务），支持 `/models` 拉取与自定义接入点（如 `ep-xxxx`）。
  - **实测能力探针 + 被动学习**：并发使用最小 `1×1 PNG`、`100ms WAV` 与真实 TLS 握手探针实测直连/代理路由及多模态支持，写入 `files/model-profile.json`（API Key 仅保存在本机 `SharedPreferences`，绝不写进 JSON 档案）。
  - **Agent 引导配置 + 密钥不上云**：当缺失视觉/语音能力或需要配副模型时，大管家通过 `request_credential_card` 在聊天流内弹出纯本地加密配置卡，密钥不经当前云端模型上下文。
- **4 级视觉网关 (`VisionGateway`) & 一步原生语音直听**
  - 支持 `L1 原生多模态直传`（HTTP 400 自动降级记忆）、`L2 视觉副模型拆脑`、`L0 UiLayoutInspector`（0 视觉 Token 本机控件裁切几何自检）与 `L3 纯文本诚实降级`。
  - 点击悬浮球默认保持 `FLAG_NOT_FOCUSABLE` 零键盘直听，支持原音直传一步调度工具（`One-Pass Audio-to-Tool`）；手动点击 `[⌨ 键盘]` 时 L1 悬浮舱自动锚定并避让到软键盘上方。
- **跨品牌 OEM 协同 & 桌面工作台互联**
  - 动态探测各品牌系统签名 AI（小米、OPPO、vivo、荣耀、华为、三星、GMS 等及通过 `FLAG_SYSTEM` 动态发现的任意品牌内置 AI 与外置 `oem-recipes/*.json` 配方）及第三方多模态协同 App（豆包、元宝、Kimi、ChatGPT 等），支持 Android Freeform 并行小窗启动。
  - 支持与桌面端 `dsh-luban (:8952)` 联动决策（`?workspaceDir=` 隔离、微胶囊一键 `/decide` 拍板与断线增量游标同步）。

---

## 快速上手

### 1. 本地编译（Windows / macOS / Linux）

要求 **JDK 17** + **Android SDK (`compileSdk 35`)** + **Gradle 8.7+**：

```powershell
# 设置 local.properties 中的 sdk.dir，或配置 ANDROID_HOME
gradle assembleDebug --console=plain
# 首次安装或同签名无损覆盖升级（切勿使用 pm clear，以免清除配置与数据）
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 2. GitHub Actions 云端编译（Fork 即用）

1. 将本仓库推送至你的 GitHub。
2. 在仓库 **Settings → Actions** 启用工作流，运行 **Build ShellMind APK**（`.github/workflows/build-apk.yml`）。
3. 零配置即可在 **Artifacts** 下载 `ShellMind-debug-apk`。
4. **（可选）同签名 Release 云端编译**：在仓库 Secrets 中填入 `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`，工作流会自动追加构建固定签名 Release 包，方便后续在手机端配合 `install_apk_update`（证书一致性校验 + `pm install -r`）实现无损覆盖更新。

### 3. 首次永久火种权限过户（连电脑只需一次）

安装 APK 后通过 USB 或无线 ADB 执行一次（拔线与重启后均永久有效）：

```bash
adb shell pm grant io.github.shellmind android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant io.github.shellmind android.permission.DUMP
adb shell appops set io.github.shellmind PACKAGE_USAGE_STATS allow
adb shell appops set io.github.shellmind SYSTEM_ALERT_WINDOW allow
```

随后在手机端打开 ShellMind，按「2 分钟快速上手」引导填入任一家模型的 Base URL 与 API Key 即可开始对话调度。

---

## 社区机型适配配方（教具示例）

核心 `app/` 源码保持 100% 厂商中立，所有品牌专属系统键值与厂商 AI 组件配方均通过外部 `files/oem-recipes/*.json` 或 `verifiedRoutes` 免重编扩展：

- [**外部配方总览与通用探针教具**](examples/oem-recipes/README.md)（含各品牌通用 `settings list` diff 探测方法）
- [**红魔 / 努比亚 / 中兴 Nebula AIOS 适配示例**](examples/oem-recipes/redmagic-nebula/README.md)（含 5 份 OEM AI 配方、充电分离 / 高刷 / 风扇开关参考及主题 JSON）

---

## 隐私与安全声明

- 本项目不包含任何硬编码密钥、服务器后台或统计 SDK。
- 所有 API Key 仅存放在设备私有 `SharedPreferences`（`shellmind_cfg`），不会写入可导出的 `device-assets.json` 或 `model-profile.json`；当通过 Agent 弹出配置卡片时，填写的密钥同样只在本地完成存储与校验。
- 敏感支付/密码界面与隐私黑名单应用会自动物理摘除屏幕自动点击能力；高危 Shell 命令与同签名 APK 覆盖更新均需机主当面二次确认。

---

## 开源协议

基于 [MIT License](LICENSE) 开源发布。
