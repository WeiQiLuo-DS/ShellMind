# ShellMind（随身外骨骼）· AI 接入与一次性授权剧本

> **给人类用户看**：不管你用的是 **[🖥 DSH 外骨骼工作台（dsh-exoskeleton）](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)**，还是电脑上任意支持 MCP / Skill 的 AI 助手，都可以用两句话让它帮你自动完成配置：
> - **已有手机安装包想直接连 AI 操控手机**：打开手机 ShellMind 第 2 个标签 **「🖥 电脑联动」**（未连接时直接展示，已连接时点开折叠的 **`⚙ 连接设置`**），点一下 **`📋 复制 AI 接入引导卡`** 发给你的电脑 AI 助手即可；
> - **还没装到手机上，想让电脑 AI 帮你下载安装并授权**：把下面这句话发给你的电脑端 AI 助手：
>
> `请帮我把 https://github.com/WeiQiLuo-HIAS/ShellMind 这个安卓应用装到连着电脑的手机上，完成一次性永久权限授权并体检确认。`

---

## 一、通用 MCP 接入流程（任意 MCP 兼容 AI 客户端适用）

`ShellMind（随身外骨骼）v3.2.4` 内置了标准 **Streamable-HTTP MCP 服务端 (`/mcp`)** 与自描述动态能力文档，无需额外安装特定插件即可直接接入，且每台手机自动分配空闲端口（零固定端口配置）：

### 1. 获取手机端引导卡（推荐）
1. 在手机打开 **ShellMind → 第 2 个标签「🖥 电脑联动」**（若已连上电脑，点开顶部折叠的 **`⚙ 连接设置`**），确认伴侣网关已运行（系统会自动绑定可用空闲端口，界面会实时显示当前实际端口及 `MCP:` / `Skill:` 地址）。
2. 点击 **`📋 复制 AI 接入引导卡`** 并粘贴发给你的电脑端 AI 助手。
3. AI 助手会按引导卡自动执行以下步骤：
   - 若尚未配对：通过屏幕上的 **6 位配对码**调用 `POST <baseUrl>/companion/pair` 换取或校验访问 Token；
   - 读取动态能力说明 **`GET <baseUrl>/companion/skill.md`** 与自描述清单元数据 **`GET <baseUrl>/companion/manifest`**；
   - **先征得机主确认**，再把 **`<baseUrl>/mcp`** 挂载到该 AI 客户端自己的原生 MCP / Skill 配置中（不使用任何硬编码外部路径）。

### 2. 手动配置标准 Streamable-HTTP MCP 客户端
如果你的 MCP 客户端支持直接填写远程 HTTP 端点，使用引导卡或界面中显示的实时地址即可接入：
- **Endpoint URL**：`http://<手机局域网IP或127.0.0.1>:<动态端口>/mcp`（若使用 USB 插线，可执行 `adb forward tcp:<动态端口> tcp:<动态端口>` 转发到本地）
- **Transport**：Streamable-HTTP (`GET /mcp` 返回服务元数据，`POST /mcp` 处理 JSON-RPC 2.0 `initialize` / `tools/list` / `tools/call`)
- **Authentication（三选一即可）**：
  - `Authorization: Bearer <token>`
  - `X-Companion-Token: <token>`
  - 查询参数 `?token=<token>`
- **暴露的 8 个核心 MCP 工具**：
  - `mobile_search(app, query, recipeId?, registerPreview?)`：直接传自然应用显示名（本机 `PackageManager` 动态解析，零硬编码包名），后台离屏副屏启动、跳过开屏广告并搜索。
  - `mobile_open(app?, packageName?, recipeId?, uri?)`：在后台离屏副屏打开指定应用或深链。
  - `mobile_act(steps, app?, packageName?)`：批量执行点击、滑动、输入、返回等动作。
  - `mobile_snapshot(includeImage?, registerPreview?, previewLabel?)`：默认同时返回紧凑页面文本摘要与标准 MCP `image/jpeg` 截图块（遇到 0 节点自绘界面时自动截图供视觉识别）。
  - `mobile_recipe(action, app?, packageName?, recipeId?, recipe?)`：管理本机沉淀的应用操作配方（`list` / `get` / `save` / `delete`）。
  - `mobile_handoff(app?, packageName?, reason?)`：遇到登录、验证码或确认付款时安全挂起并交由机主处理。
  - `mobile_catalog(query?, limit?)`：按需检索已存配方与本机可启动应用列表。
  - `mobile_close()`：释放离屏后台副屏会话。

---

## 二、给执行装机的 AI 助手的标准流程

### 1. 判断获取 APK 的方式（二选一）
- **优先方案**：直接引导或下载项目 GitHub Releases 的最新签名正式包 **`ShellMind-v3.2.4.apk`**（<https://github.com/WeiQiLuo-HIAS/ShellMind/releases>）。
- **本地源码编译（仅当本机已有 JDK 17 与 Android SDK）**：
  ```bash
  gradle testDebugUnitTest assembleDebug
  # 输出路径：app/build/outputs/apk/debug/app-debug.apk
  ```

### 2. 检查手机连接并无损安装 / 覆盖升级
> ⚠️ **严禁执行 `adb uninstall io.github.shellmind` 或 `adb shell pm clear io.github.shellmind`！** 会直接清空用户本机密钥、备忘、多会话时间轴、应用配方与已授权记录。

```bash
adb devices -l
adb install -r ShellMind-v3.2.4.apk
```
*(若首次安装与旧测试包签名不同提示 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，先征得用户同意再处理，不可擅自删数据。)*

### 3. 授予「拔线后依然长期有效」的系统权限

> 提示：若用户使用的是 **Android 11+** 手机且身边没有电脑，也可直接引导用户在手机 **ShellMind** 点击 **`📱 纯手机 6 位码配对无线调试`**，通过系统通知栏完成纯本机 SPAKE2 6 位码配对。

```bash
adb shell pm grant io.github.shellmind android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant io.github.shellmind android.permission.DUMP
adb shell pm grant io.github.shellmind android.permission.PACKAGE_USAGE_STATS
adb shell appops set io.github.shellmind SYSTEM_ALERT_WINDOW allow
adb shell cmd notification allow_listener io.github.shellmind/io.github.shellmind.ShellMindNotificationService
```

*(兼容性说明：如果旧版系统不支持 `cmd notification allow_listener`，可先读取现有 `settings get secure enabled_notification_listeners` 后拼接追加 `io.github.shellmind/io.github.shellmind.ShellMindNotificationService`，不要粗暴覆盖用户原有的其他通知监听器。)*

### 4. 可选：为第三方 Shizuku 工具开启「内置权限共享」
如果用户同时使用第三方需要 Shizuku 的玩机工具，可以用当前连接的 ADB 拉起 ShellMind 内置的轻量权限共享服务（`uid=2000`），并引导用户在 ShellMind「🎛 快捷开关」里单独勾选白名单：

```bash
# 具体启动命令可在手机 ShellMind 的「快捷开关 -> 复制电脑启动命令」直接一键复制
```

### 5. 可选：联动电脑端「🖥 DSH 外骨骼工作台（`dsh-exoskeleton`）」
如果用户电脑安装了开源项目 **[DSH 外骨骼工作台（dsh-exoskeleton）](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)**：
- **双态「🖥 电脑联动」驾驶舱（第 2 个标签）**：配对成功后，连接参数自动收进 **`⚙ 连接设置`**，界面直接呈现 3 张双向协同卡片：
  1. **`📱 手机遥控电脑 & 📷 拍照飞进电脑窗口`**：手机端直接给电脑发指令、急单、草稿，或随手拍照直飞桌面端窗口（`/remote/mobile/artifact`）；
  2. **`💻 电脑指挥手机后台查 App`**：桌面 AI 经 `/mcp` 调用手机离屏后台副屏查应用、汇总信息；
  3. **`🧠 手机聊天借用电脑大脑`**：手机免密钥调用电脑四级算力，并在电脑端固定复用独立的「📱 ShellMind 随身主脑」会话不刷屏（手机后台翻 App 查信息任务派给氢/Flash 轻量模型专员干净执行、只回传精炼结果）；手机端实时显示电脑执行进度、切后台自动发系统通知、切回自动补刷，遇到异常时弹出清晰状态卡提供 5 条一键补救按钮；且当手机直连模型接口因地区限制或网络异常受阻时，**自动故障转移（Failover）至已配对的电脑大脑接力作答**。
- **同 Wi-Fi / 热点反向免防火墙自动发现与配对（推荐）**：手机伴侣服务会自动分配空闲动态端口，并通过 UDP 发现广播（`DSH_EXOSKELETON_DISCOVER` / `DSH_EXOSKELETON_FIND_HUB`）与 `_shellmind._tcp.` mDNS 广播真实地址；同时手机也通过 `_dsh-exoskeleton._tcp.` mDNS 与 UDP 广播自动发现桌面端真实动态端口。在 `dsh-exoskeleton` 输入手机屏幕上的 **6 位随机配对码**，或点击手机上的 **`📡 自动搜寻同 Wi-Fi / 手机热点电脑`**，即可通过 `POST /companion/pair` 完成 `hubUrl` / `hubUrls` 多候选地址与 `hubToken` 互信交换，**完全绕过电脑入站防火墙、零固定端口依赖**。
- **插线兜底模式**：若设备间无法走局域网，可按桌面端实际监听端口执行 `adb reverse tcp:<桌面动态端口> tcp:<桌面动态端口>`，并在配对框填入 `http://127.0.0.1:<桌面动态端口>/api/workbench-v2`。
- **ADB 静默无界面唤醒伴侣（不亮屏、不弹出界面）**：已授 `DUMP` 权限且经由 ADB (`uid=2000`) 可发送受 `android.permission.DUMP` 保护的广播静默拉起伴侣网关与远控 Worker：
  ```bash
  adb shell am broadcast -n io.github.shellmind/.ExoBridgeReceiver --es cmd ensure_companion
  ```

### 6. 验收（纯只读命令，禁止随意弹出录音悬浮窗）

```bash
adb shell "dumpsys package io.github.shellmind | grep -E 'WRITE_SECURE_SETTINGS|DUMP|PACKAGE_USAGE_STATS'"
adb shell "appops get io.github.shellmind SYSTEM_ALERT_WINDOW"
```

确认上述权限均为 `granted=true` / `allow` 后，通知用户拔掉数据线，打开手机上的 **ShellMind -> 🩺 体检与开关** 点一次「🩺 重新体检」即可收工。
