# ShellMind · AI 自动装机与一次性授权剧本

> **给人类用户看**：如果你自己懒得记 ADB 命令，直接把下面这句话发给你的电脑端 AI 助手（例如 **DSH 鲁班工作台**、Antigravity、Cursor、Claude Code），它会自动帮你下安装包、连手机、完成一次性授权并体检：
>
> `请帮我把 https://github.com/WeiQiLuo-DS/ShellMind 这个安卓应用装到连着电脑的手机上，完成一次性永久权限授权并体检确认。`

---

## 给执行装机的 AI 助手的标准流程

### 1. 判断获取 APK 的方式（二选一）
- **优先方案**：直接引导或下载项目 GitHub Releases 的最新签名正式包 **`ShellMind-v3.0.1.apk`**（https://github.com/WeiQiLuo-DS/ShellMind/releases）。
- **本地源码编译（仅当本机已有 JDK 17 与 Android SDK）**：
  ```bash
  gradle testDebugUnitTest assembleDebug
  # 输出路径：app/build/outputs/apk/debug/app-debug.apk
  ```

### 2. 检查手机连接并无损安装 / 覆盖升级
> ⚠️ **严禁执行 `adb uninstall io.github.shellmind` 或 `adb shell pm clear io.github.shellmind`！** 会直接清空用户本机密钥、备忘、多会话时间轴、应用配方与已授权记录。

```bash
adb devices -l
adb install -r ShellMind-v3.0.1.apk
```
*(若首次安装与旧测试包签名不同提示 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，先征得用户同意再处理，不可擅自删数据。)*

### 3. 授予「拔线后依然长期有效」的系统权限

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

### 5. 可选：联动电脑端「桌面鲁班（DSH 鲁班工作台）」
如果用户电脑安装了开源项目 **[dsh-luban (DSH 鲁班工作台)](https://github.com/WeiQiLuo-DS/dsh-luban)**：
- **插线模式**：`adb reverse tcp:8952 tcp:8952`（手机默认填 `http://127.0.0.1:8952/api/workbench-v2` 即可直接互通）；
- **同 Wi-Fi / 热点反向免防火墙配对（推荐）**：手机在「🖥 桌面鲁班」开启 `:8953` 伴侣端口与 `:8954` UDP 发现后，电脑端 `dsh-luban` 可主动反连手机并输入屏幕上显示的 **6 位随机配对码**完成互信交换（绕过 Windows 入站防火墙对 `:8952` 的拦截）；
- **同 Wi-Fi / 热点直连模式**：手机「🖥 桌面鲁班」标签页也可直接一键扫描或填入电脑局域网 `http://<电脑IP>:8952/api/workbench-v2` 与 Bearer Token，实现手机 **0 本地 API Key** 下的四级算力路由、**`⚡ 发急单`** / **`📝 记草稿`** / **`🖼 截屏送沙盘`** 与 `@coordinator` 角色直聊。
- **ADB 静默无界面唤醒伴侣（不亮屏、不弹出界面）**：已授 `DUMP` 权限且经由 ADB (`uid=2000`) 可发送受 `android.permission.DUMP` 保护的广播静默拉起 `:8953` 伴侣端口与远控 Worker：
  ```bash
  adb shell am broadcast -n io.github.shellmind/.LubanBridgeReceiver --es cmd ensure_companion
  ```

### 6. 验收（纯只读命令，禁止随意弹出录音悬浮窗）

```bash
adb shell "dumpsys package io.github.shellmind | grep -E 'WRITE_SECURE_SETTINGS|DUMP|PACKAGE_USAGE_STATS'"
adb shell "appops get io.github.shellmind SYSTEM_ALERT_WINDOW"
```

确认上述权限均为 `granted=true` / `allow` 后，通知用户拔掉数据线，打开手机上的 **ShellMind -> 🩺 体检与开关** 点一次「重新体检」即可收工。
