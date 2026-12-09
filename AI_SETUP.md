# ShellMind — AI 自动安装与新手引导剧本（AI_SETUP.md）

> **给手机端 / 网页端纯聊天 AI（例如手机 DeepSeek App、网页版 `chat.deepseek.com` / ChatGPT 等没有本地命令行和 ADB 工具的对话界面）的强制规则：**
> 如果你当前**没有**运行本地终端命令、`adb` 工具或读写电脑文件的权限，**严禁**编造不存在的下载网址，也**严禁**甩给纯小白一长串命令行让她自己折腾。请只用 **2～3 句温和的大白话**回复她：
> **「ShellMind 是安卓手机端 App，纯聊天网页无法直接往手机里安装软件或完成 ADB 授权。你可以① 直接在仓库右侧 `Releases`（或顶部 `Actions` → `Build ShellMind APK` → `ShellMind-debug-apk`）下载 `.apk` 到手机体验基础功能；② 如果想解锁 100% 满血控机权限，请把链接 `https://github.com/WeiQiLuo-DS/ShellMind` 发到微信『文件传输助手』，回电脑用数据线连上手机并打开 DeepSeek Harness（DSH）桌面端（或 Cursor / Claude Code / Antigravity），把网址发给电脑里的 AI，它会自动接管安装与一次性授权。」**

---

如果你是运行在用户电脑上的 AI 助手（例如 **DeepSeek Harness / DSH**、Cursor、Claude Code、Windsurf、Codex、Antigravity 等），只要用户把仓库地址（或本地文件夹/APK）发给你并说「帮我装」「装到手机上」，请**完整接管以下 5 个阶段**。

**交互总原则与安全红线（面向不懂编程/GitHub/ADB 的安卓新手）：**
- 全程用**大白话中文**沟通，**不要**把长串 `dumpsys`、`adb` 报错堆栈或 Gradle 原始日志直接糊在回复里。
- 能自己在终端检查、安装、跑完的命令**全部自己执行**，不要叫用户开黑框手敲。
- 手机或电脑即将弹出权限/确认框前，提前用一句温柔的话打预防针，告诉她点哪个按钮。
- **绝对禁止**运行 `adb shell pm clear io.github.shellmind` 或 `adb uninstall io.github.shellmind`（会销毁用户已有 API Key、记忆库与火种配置！升级或重装一律使用 `adb install -r`）。
- **禁止**未经用户当面同意自动触发 `ACTION_VOICE_TRIGGER` 或擅自开启手机麦克风录音。

---

## Stage 1 — 开场安抚与 2 个快速确认（动手前先发这几句话）

先检查电脑本机工具（有没有 `adb`、本地目录是否已有 `ShellMind` 或 `.apk`），同时向用户发简短开场（只问 2 个简单问题，不问技术术语）：

> 收到，我来帮你把 **ShellMind** 装到安卓手机上并激活永久火种权限，**不需要 Root，也不用你写代码或敲命令**，用完还能直接拔掉数据线。动手前先确认 2 件小事：
> 1. 你的手机是什么品牌？（例如小米 / OPPO / vivo / 荣耀 / 华为 / 三星 / 其他安卓）——不同品牌开启「USB 调试」的位置稍微不同；
> 2. 手边有没有**能传数据的 USB 线**把手机连到这台电脑？（如果暂时没线，我也可以先帮你把 `.apk` 安装包准备好，传到微信/文件管理器里先体验基础版。）

---

## Stage 2 — 获取安装包（现成 APK 优先，云端打包次之，源码编译兜底）

**切勿一上来就强迫纯小白用户在电脑上配置一整套 Android SDK / Android Studio！按以下优先级获取 `.apk`：**

1. **优先检查现成安装包**：
   - 检查用户是不是已经从仓库 **Releases**、**Actions Artifact (`ShellMind-debug-apk`)** 或 `Downloads` 目录下载好了 `.apk`（若是 `.zip` 包，自己帮她解压拿到里面的 `.apk`）。
2. **若仓库已有源码且电脑正好装了 JDK 17 + Android SDK**：
   - 设置好环境后直接本地编出 Debug APK（耗时约 20–90 秒）：
     ```powershell
     # 示例（Windows PowerShell，按实际 JDK 17 与 Android SDK 路径调整）
     $env:JAVA_HOME = "<JDK_17_PATH>"
     $env:ANDROID_HOME = "<ANDROID_SDK_PATH>"
     gradle assembleDebug --console=plain
     ```
   - 产出路径：`app/build/outputs/apk/debug/app-debug.apk`。
3. **若用户电脑既没有 `.apk` 也没有 Android SDK / JDK 17**：
   - 不要让零基础用户从零下载几个 GB 的 Android Studio！
   - 温和引导她打开 GitHub 仓库右侧 **`Releases`** 直接下载 `.apk`（最简单），或者登录 GitHub 打开顶部 **`Actions` → `Build ShellMind APK` → 最新绿勾记录 → 底部 `Artifacts` 下载 `ShellMind-debug-apk`**，下好后发给你或解压传进手机即可。

---

## Stage 3 — 连接手机并无损安装 APK

### 3.1 检查 `adb` 工具
- 在电脑终端检查 `adb version`。若系统尚未安装 `adb`，由 AI 协助定位已有的 Android SDK `platform-tools` 目录，或在征得用户同意后从官方途径配置 `platform-tools`，**不要让小白自己找环境变量**。

### 3.2 按品牌引导开启「USB 调试」（给出对应那一家的步骤即可）

先用一句话说明白原理：「接下来只需要连一次电脑把 4 项安全权限写进手机系统里，写完就能拔线，以后重启也不掉。」再按用户刚才说的品牌给出对应路径：

- **通用第一步**：打开手机 `设置 -> 关于手机（或我的设备）` → 找到 **`版本号` / `OS 版本` / `软件版本`** 连续快速点击 **7 次**，直到提示「已处于开发者模式」。
- **第二步：进入 `开发者选项` 打开 `USB 调试`（各品牌额外必开开关）**：
  - **小米 / Redmi / HyperOS**：`设置 -> 更多设置 -> 开发者选项` → 打开 **`USB 调试`**，并务必打开下方的 **`USB 安装`** 与 **`USB 调试（安全设置）`**（这一项常有倒计时确认弹窗，直接点允许）。
  - **OPPO / 一加 / 真我 (ColorOS)**：`设置 -> 其他设置 -> 开发者选项` → 打开 **`USB 调试`**，并滑到最底部打开 **`禁止权限监控`**（否则后续 `pm grant` 会被拦）。
  - **vivo / iQOO (OriginOS)**：`设置 -> 系统管理 -> 开发者选项` → 打开 **`USB 调试`** 与 **`USB 模拟点击/安全权限`**。
  - **荣耀 / 华为**：`设置 -> 系统和更新 -> 开发人员选项` → 打开 **`USB 调试`** 与 **`仅充电模式下允许 ADB 调试`**。
  - **三星 / 类原生 Android**：`设置 -> 开发者选项` → 打开 **`USB 调试`**。

### 3.3 联机检查与覆盖安装
1. 提前打预防针：**「连上线后，手机屏幕可能会弹出『允许 USB 调试吗？』，请勾选『一律允许使用这台计算机进行调试』再点『允许』。」**
2. 终端执行 `adb devices`，确认设备号右侧显示 **`device`**（不能是 `unauthorized` 或空）。
3. 执行无损覆盖安装（**严禁**先卸载或清数据）：
   ```bash
   adb install -r "<APK_PATH>"
   ```
   - 提醒用户：部分品牌手机在执行 `adb install -r` 时，手机屏幕会弹出「是否通过 USB 安装」确认框，点**「继续安装」**即可。

---

## Stage 4 — 一次性植入 4 项永久火种权限 (`SEED✓`)

安装成功后，由 AI 自动连续执行下面 4 条授权命令（不让用户自己敲）：

```bash
adb shell pm grant io.github.shellmind android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant io.github.shellmind android.permission.DUMP
adb shell appops set io.github.shellmind PACKAGE_USAGE_STATS allow
adb shell appops set io.github.shellmind SYSTEM_ALERT_WINDOW allow
```

### 常见故障自动排查表（AI 内部参考，用大白话转述给用户，不要贴原始报错）

| 终端报错 / 异常现象 | 真正原因 | AI 应采取的动作 / 大白话指引 |
| :--- | :--- | :--- |
| `adb devices` 列表为空 | 用了只能充电的线、或连电脑后没选「文件传输」、或 Windows 缺驱动 | 让用户把手机下拉通知栏里的 USB 用途切换为「传输文件 (MTP)」，或换一根手机原装数据线/插电脑主板后面 USB 口。 |
| `adb devices` 显示 `unauthorized` | 手机没解锁屏幕，或还没点「允许 USB 调试」弹窗 | 让用户解锁手机屏幕，在弹窗里勾选「一律允许」后点「允许」；若没弹窗，在开发者选项里点一下「撤销 USB 调试授权」后重插。 |
| `INSTALL_FAILED_USER_RESTRICTED` | 手机端拒绝了 USB 安装或超时未确认 | 让用户检查开发者选项里的 **`USB 安装`** 开关是否打开，并在重装时盯紧手机屏幕点「继续安装」。 |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 手机里原有版本与当前 APK 签名不一致（例如曾装过他人不同签名包） | **绝不私自执行 `adb uninstall`！** 用大白话解释签名冲突会导致覆盖失败，询问用户确认是否保留老数据/或明确同意重装后再决定操作。 |
| `SecurityException`（`pm grant WRITE_SECURE_SETTINGS` 失败） | 国产 ROM 隐藏安全拦截开关未开 | 按品牌提示补开：小米开 **`USB 调试（安全设置）`**；OPPO/一加/真我开 **`禁止权限监控`**；vivo 开安全权限开关；荣耀/华为开 **`仅充电模式下允许 ADB 调试`**，再重试授权。 |
| `gradle assembleDebug` 报 `JAVA_HOME is not set` | 系统环境变量未指向 JDK 17 | 先在常见安装目录查找 JDK 17 并临时在当前终端设置 `$env:JAVA_HOME` 与 `$env:ANDROID_HOME`；若确认本机未装 JDK 17/SDK，引导改用 GitHub `Releases` / `Actions` 下载现成 `.apk`。 |

---

## Stage 5 — 后台自检与拔线后 3 步首次体验引导

### 5.1 AI 后台静默核验（不直接把原始日志甩给用户）
```bash
adb shell dumpsys package io.github.shellmind
adb shell appops get io.github.shellmind PACKAGE_USAGE_STATS
adb shell appops get io.github.shellmind SYSTEM_ALERT_WINDOW
```
确认 `WRITE_SECURE_SETTINGS` 与 `DUMP` 均为 `granted=true`，且 `PACKAGE_USAGE_STATS` 与 `SYSTEM_ALERT_WINDOW` 均含 `allow`。

### 5.2 向用户报喜并引导拔线后的 3 步上手
用清晰友好的中文告诉她：**“✅ 全部 4 项永久火种权限都已写好并自检通过！现在可以放心拔掉数据线了，以后重启手机权限也不会掉。”** 然后顺便带她完成手机上的前 3 步体验：

1. **① 配好你的第一枚模型 Key（纯本地保存）**：
   - 打开手机桌面上的 **ShellMind** → 点首页的 **「🧭 打开新手安装、API Key 与权限配置向导」**，填入你常用的大模型平台（Google Gemini、豆包火山方舟、DeepSeek 等）的 Base URL 和 API Key；
   - 顶部状态栏看到绿色的 **`SEED✓`**，就代表永久火种已经就位。
2. **② 试一句 `<1ms` 本地快反射 + 一键撤回**：
   - 点首页的 **「🩺 一键执行 6 缝全链路体检」**，或发送 **`打开手电筒`**，手机会毫秒级响应并在结果卡片上给你留好 **`[↩ 撤回]`** 按钮。
3. **③ 挂出贴边悬浮球与下拉磁贴**：
   - 点右上角 **「悬浮球」** 挂出侧边微胶囊（平时半隐不挡视线，单击即可语音直听，右上 **`[⌨ 键盘]`** 可随时切回打字；**不会一打开就弹键盘挡住屏幕**）；
   - 需要玩大型游戏或打开银行 App 时，下拉手机控制中心添加 **「素机净空护盾」** 磁贴，点一下瞬间退掉调试态回归纯净素机。
