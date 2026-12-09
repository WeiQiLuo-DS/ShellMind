# ShellMind (Pocket Luban)

**Rootless Native Multi-Session Android AI Companion & Wireless Counterpart to [Desktop Luban (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban) (`v3.0.1`)**

Built in pure native Java with zero Termux dependency and zero telemetry. Install the standalone APK on Android 8.0+ for instant edge-floating voice/text control, sub-millisecond local system toggles, `PUBLIC` offscreen virtual-display app automation, one-tap anti-detection stealth mode, and **firewall-free wireless pairing (`:8953` + 6-digit code)** with **[🖥 Desktop Luban (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** — even with **zero paid API keys on your phone**.

- **[中文文档 (`README.md`)](./README.md)** · **[Changelog (`CHANGELOG.md`)](./CHANGELOG.md)** · **[Interactive Web Demo (`docs/demo/index.html`)](./docs/demo/index.html)** · **[Beginner Guide (ZH)](./docs/BEGINNER_GUIDE_ZH.md)** · **[AI Auto-Setup Playbook (`AI_SETUP.md`)](./AI_SETUP.md)**
- **[Desktop Companion: DSH Luban Workbench (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** · **[Community OEM Recipes](./examples/oem-recipes/README.md)**

---

## What's New in v3.0.1

1. **Desktop Sandbox Artifact Upload (`POST /api/workbench-v2/remote/mobile/artifact`)**:
   - Added `LubanRemoteClient.uploadMobileArtifact(...)`, `luban_remote(action="artifact_upload")`, and `bg_snapshot(upload_to_luban=true)` to send VirtualDisplay screenshots or attached images straight to the Desktop Prototype Sandbox, with automatic desktop rediscovery retry on `IOException`.
2. **Urgent Errand / Draft Shortcuts & Worker Auto-Rediscovery**:
   - Added **`⚡ 发急单`** (prefixes `"急单："` and sets `"urgent": true` for `"急单："`/`"急单:"`/`"加急："`/`"加急:"`/`"⚡"` commands to bypass offpeak throttling), **`📝 记草稿`** (`"草稿："`), and **`🖼 截屏送沙盘`** quick-action buttons on the **🖥 桌面鲁班** tab.
   - `LubanRemoteClient`'s background worker loop now tracks consecutive network/non-401 HTTP failures (`>= 2`) and automatically invokes `discoverDesktopLubanUrl(...)` to switch seamlessly between LAN and `127.0.0.1:8952` (`adb reverse`).
3. **`DUMP`-Guarded Headless Companion Receiver (`LubanBridgeReceiver`)**:
   - Added `LubanBridgeReceiver` protected by `android:permission="android.permission.DUMP"` (`system`/`shell`/ADB only; blocked for 3rd-party apps) to silently start `:8953` `MobileCompanionServer` and the worker loop (`ensure_companion` / `probe_state`) with zero Activities, zero screen wake, zero audio, and zero vibration.

*(See [`CHANGELOG.md`](./CHANGELOG.md) for the full `v3.0.0` feature breakdown and earlier release history.)*

---

## Architecture Overview

```text
+-----------------------------------------------------------------------+
|                       ShellMind Android APK (v3.0.1)                  |
|                                                                       |
|  [Floating Pod / MainActivity] ---> [FastNluEngine (<1ms local ops)]  |
|             |                                                         |
|             v                                                         |
|  [CommandCoordinator + HarnessSessionStore (index.json/timeline)]     |
|     |                         |                          |            |
|     v                         v                          v            |
|  [AiRouterClient]     [BgVirtualDisplayManager]   [LubanRemoteClient] |
|  (Gemini/OpenAI)      (PUBLIC VirtualDisplay +     (:8952 LAN/VPN-    |
|                        ShareLinkResolver +          bypass + /dialogue|
|                        AppRecipeVault +             + 4-tier routing) |
|                        Action Payment Red-Line)          ^            |
|                               |                          |            |
|                               v                          v            |
|  [SelfAdbReviver (RSA+TLS1.3)] --> [ShellUserService]  [Companion :8953|
|                                     (uid=2000 Hub)      + UDP :8954]  |
+-----------------------------------------------------------------------+
                                                           ^
                                  6-Digit Pair / Relay     |
                                                           v
                     [Desktop Luban: WeiQiLuo-DS/dsh-luban (:8952)]
```

---

## Quick Start

1. **Install the APK**: Download **`ShellMind-v3.0.1.apk`** from [GitHub Releases](https://github.com/WeiQiLuo-DS/ShellMind/releases) (do **not** use `Code -> Download ZIP` if you just want the app). Always upgrade by overwriting the existing install so keys, sessions, recipes, and grants stay intact.
2. **Choose AI Mode**:
   - **Standalone Mobile Mode**: Configure Gemini, DeepSeek, Ark/Doubao, SiliconFlow, Qwen, or any OpenAI-compatible endpoint in Settings (`⚙`).
   - **Zero-API Desktop Pairing Mode**: Open the **🖥 桌面鲁班** tab, pair with **[DSH Luban Workbench (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** using either USB `adb reverse tcp:8952 tcp:8952`, LAN IP `:8952`, or `:8953` + 6-digit pairing code, and set routing to **Prefer Desktop Luban**.
3. **One-Time ADB Privilege Grant (Optional, Persists Across Unplug & Reboot)**:
   - Follow [`AI_SETUP.md`](./AI_SETUP.md) (or paste the repo URL to your desktop AI assistant) to grant `WRITE_SECURE_SETTINGS`, `DUMP`, `PACKAGE_USAGE_STATS`, `SYSTEM_ALERT_WINDOW`, and notification listener access once over USB.
4. **Explore the Interactive Demo**: Open [`docs/demo/index.html`](./docs/demo/index.html) directly in any browser (100% offline-capable, zero external CDN dependencies) to walk through 4 live scenarios.

---

## Building from Source

Requirements: **JDK 17**, **Android SDK 35**, **Gradle 8.7**:

```bash
gradle testDebugUnitTest assembleDebug assembleRelease --stacktrace
```

Sign release builds with your own `.jks` keystore using Android `apksigner` (signing secrets are never committed to the repository).

---

## License

[MIT License](LICENSE)
