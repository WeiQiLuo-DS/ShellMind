# ShellMind (Pocket Luban)

**Rootless Native Multi-Session Android AI Companion · Universal MCP Server & Wireless Counterpart to [Desktop Luban (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban) (`v3.1.0`)**

Built in pure native Java with zero Termux dependency, zero telemetry, and **zero hardcoded commercial package whitelists**. Install the standalone APK on Android 8.0+ for edge-floating voice/text control, sub-millisecond local system toggles, `PUBLIC` offscreen virtual-display automation across any installed app on your phone, and one-tap anti-detection stealth mode. In `v3.1.0`, ShellMind also acts as a **self-describing Streamable-HTTP MCP server (`/mcp`)** with dynamic **`/companion/skill.md`** and one-tap **`📋 复制 AI 接入引导卡`** onboarding so any MCP-compatible AI client — as well as **[🖥 Desktop Luban (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** — can connect cleanly over Wi-Fi or USB.

- **[中文文档 (`README.md`)](./README.md)** · **[Changelog (`CHANGELOG.md`)](./CHANGELOG.md)** · **[Interactive Web Demo (`docs/demo/index.html`)](./docs/demo/index.html)** · **[Beginner Guide (ZH)](./docs/BEGINNER_GUIDE_ZH.md)** · **[AI Setup & MCP Playbook (`AI_SETUP.md`)](./AI_SETUP.md)**
- **[Desktop Companion: DSH Luban Workbench (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** · **[Community OEM Recipes](./examples/oem-recipes/README.md)**

---

## What's New in v3.1.0

1. **Universal Streamable-HTTP MCP (`/mcp`) & Self-Describing Companion Endpoints**:
   - `MobileCompanionServer` now serves standard JSON-RPC 2.0 MCP at **`POST /mcp`** (`initialize`, `notifications/initialized`, `ping`, `tools/list`, `tools/call`) and metadata at **`GET /mcp`** (`405 Allow: POST` for `text/event-stream`), authenticated via `Authorization: Bearer`, `X-Companion-Token`, or `?token=`.
   - Exposes 8 flat-schema MCP tools (`mobile_search`, `mobile_open`, `mobile_act`, `mobile_snapshot`, `mobile_recipe`, `mobile_handoff`, `mobile_catalog`, `mobile_close`), automatically stripping JPEG base64 from `text` JSON payloads and attaching standard `image/jpeg` MCP image blocks.
   - Adds **`GET /companion/manifest`** and **`GET /companion/skill.md`** (`shellmind-mobile` skill document) returning live reachable URLs, active port, saved recipe count, context-hygiene rules, and safety boundaries.
2. **One-Tap `📋 复制 AI 接入引导卡` Universal Onboarding**:
   - Added **`📋 复制 AI 接入引导卡`** and live `MCP:` / `Skill:` endpoint status in the **🖥 桌面鲁班** tab (`MainActivity.buildAiOnboardingCardText`), generating a client-agnostic onboarding prompt with zero hardcoded IDE paths.
3. **100% Zero-Hardcode Device-Native Resolution, Organic `AppRecipeVault` & `bg_catalog`**:
   - Completely removed hardcoded commercial package alias maps (`CHINESE_APP_ALIASES` / `resolveAliasCandidate`). `BgVirtualDisplayManager.resolvePackageOrAppName` resolves natural app display names dynamically against device-local `PackageManager` launchable labels, `DeviceAssetCard`, and organic `AppRecipeVault` entries (`id` / `recipeId`, `displayName`, `aliases`, and `delete`).
   - Added on-demand **`bg_catalog`** (`mobile_catalog` in MCP) to query saved recipes and installed launchable apps by keyword without bloating initial context.
   - **`bg_snapshot`** now defaults to including a live JPEG screenshot unless explicitly disabled (`screenshot: false`, `includeImage: false`, etc.).
4. **Dynamic Free-Port Fallback, Hub Discovery & Multi-Path `lubanUrls` Pairing**:
   - `MobileCompanionServer` prefers `:8953` and automatically falls back to an OS-assigned free port (`port 0`) if busy, advertising the active port over `:8954` UDP and `_shellmind._tcp.` mDNS (`CHANGE_WIFI_MULTICAST_STATE`).
   - `LubanRemoteClient` adds `_dsh-luban._tcp.` mDNS + `:8954` UDP hub discovery with physical-LAN socket binding, and `/companion/pair` now accepts multi-candidate `lubanUrls` arrays and dynamic `lanPort` values.

*(See [`CHANGELOG.md`](./CHANGELOG.md) for the `v3.0.1` and earlier release history.)*

---

## Architecture Overview

```text
+-----------------------------------------------------------------------+
|                       ShellMind Android APK (v3.1.0)                  |
|                                                                       |
|  [Floating Pod / MainActivity] ---> [FastNluEngine (<1ms local ops)]  |
|             |                       [📋 复制 AI 接入引导卡]            |
|             v                                                         |
|  [CommandCoordinator + HarnessSessionStore (index.json/timeline)]     |
|     |                         |                          |            |
|     v                         v                          v            |
|  [AiRouterClient]     [BgVirtualDisplayManager]   [LubanRemoteClient] |
|  (OpenAI/Provider     (PUBLIC VirtualDisplay +     (Dynamic port/mDNS/|
|   Compatible)          PackageManager/RecipeVault   UDP :8954 hub     |
|                        + bg_catalog + JPEG snap +   discovery + multi |
|                        Action Payment Red-Line)     lubanUrls + tier) |
|                               |                          ^            |
|                               v                          |            |
|  [SelfAdbReviver (RSA+TLS1.3)] --> [ShellUserService]  [MobileCompanion|
|                                     (uid=2000 Hub)      Server]       |
|                                                         (:8953/port 0 |
|                                                          /mcp         |
|                                                          /companion/*)|
+-----------------------------------------------------------------------+
             ^                                             ^
             | Standard Streamable-HTTP MCP                | 6-Digit Pair
             v                                             v
   [Any MCP-Compatible AI Client]         [Desktop Luban: dsh-luban]
```

---

## Quick Start

1. **Install the APK**: Download **`ShellMind-v3.1.0.apk`** from [GitHub Releases](https://github.com/WeiQiLuo-DS/ShellMind/releases) (do **not** use `Code -> Download ZIP` if you just want the app). Always upgrade by overwriting the existing install so keys, sessions, recipes, and grants stay intact.
2. **Choose How to Connect AI**:
   - **Universal MCP Client Mode**: Open the **🖥 桌面鲁班** tab, tap **`📋 复制 AI 接入引导卡`**, and paste it into any MCP-capable AI assistant so it reads `/companion/skill.md` and mounts `/mcp` after your confirmation.
   - **Zero-API Desktop Pairing Mode**: Pair with **[DSH Luban Workbench (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** using USB `adb reverse`, mDNS/UDP `:8954` LAN discovery, or Companion + 6-digit pairing code, and set routing to **Prefer Desktop Luban**.
   - **Standalone Mobile Mode**: Configure your preferred AI provider or any OpenAI-compatible endpoint in Settings (`⚙`).
3. **One-Time ADB Privilege Grant (Optional, Persists Across Unplug & Reboot)**:
   - Follow [`AI_SETUP.md`](./AI_SETUP.md) to grant `WRITE_SECURE_SETTINGS`, `DUMP`, `PACKAGE_USAGE_STATS`, `SYSTEM_ALERT_WINDOW`, and notification listener access once over USB.
4. **Explore the Interactive Demo**: Open [`docs/demo/index.html`](./docs/demo/index.html) directly in any browser (100% offline-capable, zero external CDN dependencies) to walk through all scenarios including the live `/companion/manifest`, `/companion/skill.md`, and `/mcp` JSON-RPC flow.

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
