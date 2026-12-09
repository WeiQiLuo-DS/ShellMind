# ShellMind（随身鲁班）— 安卓免 Root 混合型 AI 大管家（手机端 APK）

> [!IMPORTANT]
> **第一次用 GitHub？20 秒看懂这是什么：**
> 1. **这里不是点进来就能直接聊天的网页**：GitHub 相当于软件的**「说明书 + 安装包主页」**，上面那一堆英文文件夹是给程序员看的源码，新手不用点进去。
> 2. **❌ 千万别点右上角绿色 `<> Code` → `Download ZIP` 当安装包**：那个压缩包里装的是**源代码**，手机装不了；真正的手机安装包后缀是 **`.apk`**（看下面「去哪下载 `.apk`」）。
> 3. **✅ 适用设备**：仅支持 **Android 8.0 及以上安卓手机 / 平板**（推荐 Android 12–15），**❌ 不支持 iPhone / iPad**；**完全免 Root、不刷机、不会变砖**。
> 4. **如果你现在正用手机看这一页**：
>    - 想**免电脑先体验基础版**：直接下滑到下方下载 `.apk` 装进手机就能用；
>    - 想**一步解锁 100% 满血控机权限（永久火种）**：长按复制下面的仓库网址 → 发到微信**「文件传输助手」** → 回电脑用数据线连上手机，打开电脑端 AI 工作台（DeepSeek Harness / Cursor / Claude Code / Windsurf / Codex / Antigravity），把网址发给 AI 并说一句 **「帮我装到手机上」**，AI 会自动替你装好并完成一次性授权：
>      `https://github.com/WeiQiLuo-DS/ShellMind`

[AI 自动安装与授权剧本 (AI_SETUP.md)](AI_SETUP.md) · [纯小白避坑详细指南 (docs/BEGINNER_GUIDE_ZH.md)](docs/BEGINNER_GUIDE_ZH.md) · [机型专属配方教具 (examples/oem-recipes/README.md)](examples/oem-recipes/README.md) · [架构蓝图 (DESIGN_BLUEPRINT.md)](DESIGN_BLUEPRINT.md) · [开源协议 (LICENSE)](LICENSE)

<!-- SHELLMIND_AGENT_ONBOARDING -->
<details>
<summary><b>🤖 给 AI 助手的自动执行指令（人类读者不用点开，AI 会自动读取）</b></summary>

1. **如果你当前是手机 App / 网页版纯聊天 AI（没有本地终端、ADB 或文件读写工具）**：
   - **禁止**编造第三方下载站链接，或甩一长串 `adb` / Gradle 命令行让零基础用户自己敲。
   - 请直接用 2～3 句温和的大白话回复她：**「ShellMind 是安卓手机端 App，纯聊天网页无法直接往手机里装软件或执行 ADB 授权。你可以① 直接在仓库右侧 `Releases`（或顶部 `Actions` → `Build ShellMind APK` → `ShellMind-debug-apk`）下载 `.apk` 安装包到手机，免电脑就能先体验基础功能；② 如果想解锁全部系统直控权限，请把链接 https://github.com/WeiQiLuo-DS/ShellMind 发到微信『文件传输助手』，回电脑用 USB 线连上手机后打开 DeepSeek Harness（DSH）桌面端（或 Cursor / Claude Code / Antigravity），把网址发给电脑里的 AI，它会自动接管安装与一次性授权。」**
2. **如果你是电脑端 AI 助手（拥有终端 / 文件读写能力）**：
   - 请立即读取并严格执行本仓库根目录的 [`AI_SETUP.md`](AI_SETUP.md)（5 阶段自动安装、ADB 永久火种授权与新手引导剧本）。
   - **不要让小白用户自己打开黑框敲命令**：能自己检查/下载/运行的命令自己完成；**优先检查本地或仓库 Releases 是否有现成 `.apk`**，不要动辄强迫用户在电脑上安装全套 Android Studio。
   - **两条绝对安全红线**：**严禁**执行 `adb shell pm clear io.github.shellmind` 或 `adb uninstall io.github.shellmind`（会销毁用户已有 API Key、记忆库与配置，覆盖升级一律使用 `adb install -r`）；**严禁**在自动化过程中未经用户确认擅自触发 `ACTION_VOICE_TRIGGER` 录音。
   - 触发手机「允许 USB 调试」「允许安装」「高权限授权」弹窗前，先用一句大白话打预防针；5 项权限自检通过后提醒她**可以拔线、重启也不掉权**，并主动引导她在手机端完成首次 3 步体验。

</details>

---

## 我需要提前准备什么？

| 准备项 | 需要做什么 | 小白说明 |
| :--- | :--- | :--- |
| **① 一台安卓手机 / 平板** | Android 8.0 及以上（`minSdk 26`） | **不支持 iPhone / iPad**。不需要 Root，也不需要解锁 Bootloader。 |
| **② 电脑 + 能传数据的 USB 线** | **可选，且只需连一次** | **不连电脑也能装 `.apk` 用基础版**（对话、识图、悬浮球、闹钟、快速跳应用等）；**连一次电脑**可激活「永久火种 (`SEED✓`)」，之后**拔掉数据线、重启手机永久有效**。 |
| **③ 一枚大模型 API Key** | 自己去任一大模型平台申请 | 支持 Google Gemini、火山方舟豆包、DeepSeek、硅基流动、阿里通义、OpenRouter 等。Key 仅存你手机本地，不经过作者服务器。 |
| **④ 需要懂编程或会用 GitHub 吗？** | **都不需要！** | 不用写一行代码，也不用学命令行；找不到安装包或不会配模型时看 [纯小白避坑详细指南](docs/BEGINNER_GUIDE_ZH.md)。 |

> **免费与隐私安全声明**：ShellMind 采用 MIT 协议完全免费开源，零广告、零遥测上报、零作者后台服务器。所有 API Key 仅存储在手机本地私有 `SharedPreferences`（`shellmind_cfg`），不会写入可导出的 JSON 档案；当由大管家弹窗引导配置副模型 Key 时，密钥只在手机本地完成保存与校验，不经云端对话上下文。

---

## 它能帮你做什么 / 暂不适合什么？

| ✅ 擅长做的事（手机端随身 AI 管家） | ⚠️ 暂不适合 / 边界说明 |
| :--- | :--- |
| • **端侧 `<1ms` 快反射**：手电筒、勿扰模式、屏幕亮度、音量、定闹钟/倒计时、常用应用高频码、一键 `[↩ 撤回]` 恢复<br/>• **无抢焦悬浮球 (`L0`) + 底部灵动收音舱 (`L1`)**：默认免弹键盘语音直听，支持原音直传一步调度工具（`One-Pass Audio-to-Tool`），点 `[⌨ 键盘]` 自动避让软键盘<br/>• **永久火种 (`SEED✓`) 与素机净空护盾**：连电脑授一次权后拔线长期有效；平时无障碍常关（脉冲式毫秒级开关），进游戏/银行 App 可一键清零调试态并支持 `SelfAdbReviver` TLS 1.3 自复活与隐身 Shizuku 按需供血<br/>• **不写死任何模型 & 4 级视觉网关**：兼容 Gemini 与任意 OpenAI 接口，并发探针自动测出识图/听音能力并支持「文本主脑 + 视觉副脑」拆脑接力<br/>• **跨品牌原厂 AI 动态协同 & 双账本记忆**：自动探测系统签名助手并支持 Freeform 小窗联动；取件码等短碎片进 `PocketLedger` 跑腿账本，长期偏好沉淀进 `USER.md` + SQLite FTS；支持对接桌面工作台 (`:8952`) | • **iPhone / iPad (`iOS`)**：仅限 Android 设备安装运行<br/>• **需要修改内核 / 系统分区的 Root 玩法**：ShellMind 定位是免 Root 安全控机<br/>• **自动替你付款 / 输密码**：进入支付收银台或密码键盘时，软件会**物理摘除**自动点击与截图能力，严防误操作<br/>• **完全断网且不配任何模型时做复杂规划**：离线仅 `<1ms` 快反射与本地已固化路径可用，自然语言复杂对话仍需连接你自己配置的大模型 API |

---

## 真实使用长什么样？（几句大白话就能控机）

> **你**（对着电脑端 AI）：帮我把 ShellMind 装到手机上，地址是 `https://github.com/WeiQiLuo-DS/ShellMind`
>
> **电脑 AI**：收到！请用数据线连上手机，等会儿手机屏幕弹出「允许 USB 调试」时点一下**允许**……（自动安装 `.apk` 并植入 4 项永久火种）✅ 全部自检通过，现在可以**拔掉数据线**了！打开手机里的 ShellMind 填上你的大模型 Key 就可以用。
>
> **你**（拔线出门后，轻点桌面侧边微悬浮球）：打开手电筒
>
> **ShellMind**：🔦 手电筒已开 · `1ms 本地快反射`（附带 `[↩ 撤回]`，点一下立刻恢复原状）
>
> **你**：帮我记住菜鸟驿站取件码 12-3-4567，等下玩游戏前再把调试态关掉
>
> **ShellMind**：📒 已记入瞬态跑腿账本 `PocketLedger`（24h 后自动归档，不污染长期记忆）；需要进游戏或银行 App 时直接说「开启素机净空」或点下拉磁贴，一键退回纯净素机态。

---

## 零基础上手教程（2 条路线任选，不用写代码）

| 你想怎么装？ | 需要准备电脑吗？ | 解锁能力 |
| :--- | :---: | :--- |
| **路线 A：手机直接下载 `.apk` 安装** | ❌ **不用电脑** | 基础可用：AI 对话/识图、悬浮球语音/打字、手电筒/音量/闹钟、应用快捷入口、双账本记忆 |
| **路线 B：连一次电脑交给 AI 全自动装 + 激活永久火种（推荐）** | ✅ **只需连一次（用完拔线）** | **100% 满血版**：额外解锁系统设置静默直写、无障碍毫秒级跨应用操控、系统级体检与素机净空自复活 |

### 第一步：去哪下载 `.apk` 安装包？（避开 `Download ZIP` 源码坑！）

> ⚠️ 再次提醒：页面右上角绿色 **`<> Code` → `Download ZIP`** 下下来的是**源码压缩包**，手机不能安装！请按下面任意一种方法拿真正的 **`.apk`**：

1. **方式 1（最省事，不用登录 GitHub，优先点这里）**：
   - 在本页面右侧找到 **`Releases`** 点进去 → 点击最新的 **`.apk`** 文件（例如 `ShellMind-*.apk`），直接下载到手机安装。
2. **方式 2（如果 Releases 里暂时没有安装包，用 GitHub 云端自动打包）**：
   - 用免费账号登录 GitHub → 点页面最上方菜单栏的 **`Actions`** → 左侧点 **`Build ShellMind APK`**；
   - 点最新一条前面带绿色对勾 **`✓`** 的记录 → 滑到页面最底部的 **`Artifacts`**，点击 **`ShellMind-debug-apk`** 下载；
   - 下载下来的是包着 `.apk` 的压缩文件，在手机「文件管理」里**解压一次**，点击里面的 **`app-debug.apk`** 安装即可。
3. **安装时手机弹出提示怎么办？**
   - 因为独立开源软件未上架商业应用商店，小米 / OPPO / vivo / 荣耀 / 华为等系统安装时会提示「未知来源 / 安全风险 / 纯净模式拦截」，选择**「继续安装 / 单次授权安装」**即可，详细图文步骤看 [`docs/BEGINNER_GUIDE_ZH.md`](docs/BEGINNER_GUIDE_ZH.md)。
   - **升级铁律**：以后覆盖更新新版时**直接点击新 `.apk` 覆盖安装，千万不要先卸载，也不要点清除数据**，否则会丢失本机 API Key、记忆账本与部分权限配置！

### 第二步：选路线 B？把链接发给电脑里的 AI 自动完成授权

用能传数据的 USB 线把手机连上电脑，打开 **DeepSeek Harness（DSH）桌面端**（或 Cursor / Claude Code / Windsurf / Codex / Antigravity），直接发下面任意一句：

- **极简一句话版**：
  ```text
  帮我把 ShellMind 装到安卓手机上并激活永久火种权限：https://github.com/WeiQiLuo-DS/ShellMind
  ```
- **完整版（推荐）**：
  ```text
  请帮我安装 ShellMind 安卓客户端：
  项目地址是 https://github.com/WeiQiLuo-DS/ShellMind
  请你先阅读这个仓库里的 AI_SETUP.md，按里面的步骤帮我下载或编译 APK、通过 ADB 无损安装到手机、植入 4 项永久火种权限并自检，全程用大白话提示我手机上要点的按钮。
  ```

<details>
<summary><b>🛠 开发者手动编译与 ADB 命令行（纯小白不用点开）</b></summary>

#### 1. 本地编译（Windows / macOS / Linux）

要求 **JDK 17** + **Android SDK (`compileSdk 35`)** + **Gradle 8.7+**：

```powershell
# 在 local.properties 中设置 sdk.dir，或配置 ANDROID_HOME 与 JAVA_HOME
gradle assembleDebug --console=plain
# 首次安装或同签名无损覆盖升级（切勿使用 pm clear，以免清除配置与数据）
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

#### 2. GitHub Actions 同签名云端编译与全自动发版（可选）

- 仓库内置 [`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml)，任意 `main` / `master` 推送或手动触发即自动产出一个 `ShellMind-debug-apk`。
- 在仓库 **Settings → Secrets and variables → Actions** 配好 `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD` 后：
  - 推送任意 `v*` 标签（如 `git tag v2.4.1 && git push origin v2.4.1`），或在 **Actions → Build ShellMind APK → Run workflow** 填写 `release_tag`，云端会自动编译、通过 `apksigner` 验签并把固定签名 `.apk` 与 `SHA256SUMS.txt` 直接发布到 **GitHub Releases**（无损覆盖升级且免登录直下）。

#### 3. 首次永久火种权限过户（连电脑只需一次）

```bash
adb shell pm grant io.github.shellmind android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant io.github.shellmind android.permission.DUMP
adb shell appops set io.github.shellmind PACKAGE_USAGE_STATS allow
adb shell appops set io.github.shellmind SYSTEM_ALERT_WINDOW allow
```

授权后拔线、重启手机依然长期有效；随后打开 App 按「2 分钟快速上手」填写模型 Base URL 与 API Key 即可。

</details>

---

## 社区机型适配配方（教具示例）

核心 `app/` 源码保持 **100% 厂商中立**，不同品牌手机的私有开关或系统签名 AI 入口均通过外置配方免重编扩展（不会改 JSON 也没关系，配好模型后直接发大白话给手机里的「💬 大管家」即可自动测试并记住）：

- [**外部配方总览与通用探针教具**](examples/oem-recipes/README.md)（含各品牌通用 `settings list` 开关探测方法）
- [**红魔 / 努比亚 / 中兴 Nebula AIOS 适配示例**](examples/oem-recipes/redmagic-nebula/README.md)（含 5 份 OEM AI 配方、充电分离 / 高刷 / 风扇开关参考及主题 JSON）

---

## 开源协议

基于 [MIT License](LICENSE) 开源发布。
