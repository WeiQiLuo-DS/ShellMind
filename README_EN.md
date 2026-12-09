# ShellMind (Pocket Luban)

**Rootless Native Multi-Session Android AI Companion & Wireless Counterpart to [Desktop Luban (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban) (`v3.0.0`)**

Built in pure native Java with zero Termux dependency and zero telemetry. Install the standalone APK on Android 8.0+ for instant edge-floating voice/text control, sub-millisecond local system toggles, `PUBLIC` offscreen virtual-display app automation, one-tap anti-detection stealth mode, and **firewall-free wireless pairing (`:8953` + 6-digit code)** with **[🖥 Desktop Luban (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** — even with **zero paid API keys on your phone**.

- **[中文文档 (`README.md`)](./README.md)** · **[Changelog (`CHANGELOG.md`)](./CHANGELOG.md)** · **[Interactive Web Demo (`docs/demo/index.html`)](./docs/demo/index.html)** · **[Beginner Guide (ZH)](./docs/BEGINNER_GUIDE_ZH.md)** · **[AI Auto-Setup Playbook (`AI_SETUP.md`)](./AI_SETUP.md)**
- **[Desktop Companion: DSH Luban Workbench (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** · **[Community OEM Recipes](./examples/oem-recipes/README.md)**

---

## What's New in v3.0.0

1. **Mobile-Native Multi-Session Agent Harness (`HarnessSessionStore`)**:
   - Persistent `index.json` + `timeline.jsonl` per session with safe `/compact` history compaction (never slicing onto orphaned `functionResponse` or `model` turns) and one-tap Markdown export (`/export`).
   - Shared live session state between the main console and the floating voice/text overlay (`OverlayHudManager`).
   - Human-in-the-loop checkpoints: pauses cleanly for login, CAPTCHA, or final payment confirmation and resumes from **`▶ 我处理完了，继续执行` ("Resume")**.
2. **True `PUBLIC` Offscreen VirtualDisplay & `AppRecipeVault` Management**:
   - Tiered `PUBLIC` virtual display creation in `ShellUserService` + display-scoped accessibility gestures and clipboard-paste fallback in `BgVirtualDisplayManager` for silent, screen-off-friendly background app inspection.
   - Added in-app UI management (create / inspect / edit / delete) for reusable app recipes (`AppRecipeVault`) under **🗂 功能清单 → 🧩 应用配方**.
3. **Self-Bootstrapping Wireless ADB (`SelfAdbReviver`) & Zero-Firewall Companion Gateway (`MobileCompanionServer :8953`)**:
   - Pure Java Android `RSAPublicKey` encoding + TLS 1.3 `_adb-tls-connect` handshake (`autoEnsureShizukuHub`) for cable-free `uid=2000` privilege revival when wireless debugging is trusted.
   - Built-in phone HTTP gateway (`:8953`), UDP discovery (`:8954`), and `_shellmind._tcp.` mDNS broadcast with a **6-digit pairing code** (`/companion/pair`, `/companion/ping`, `/companion/exec`, `/companion/outbox`, `/companion/inbox`), allowing `dsh-luban` to initiate outbound connections to the phone and bypass restrictive desktop inbound firewalls.
4. **Full Closed-Loop Integration with [DSH Luban Workbench (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)**:
   - Zero-API-key mobile 4-tier routing (`auto` / `L1 Free Draft` / `L2 Errand Fast-Check` / `L3 Main Brain`).
   - Inline **`🧠 升维交主脑` ("Escalate to Main Brain")** button on L1 draft bubbles to strip shallow drafts and re-run on the main orchestrator.
   - Multi-role **`/dialogue`** chat (`@coordinator`, `@worker.errand`, `@qa.blackbox`) right inside the **🖥 桌面鲁班** tab, backed by LAN-aware non-VPN socket routing (`LubanRemoteClient`) and `:8953` reverse relay fallback.
5. **Core Design Philosophy & Plain-Language UX**:
   - **Scaffold for small models, Fast-lane for strong models, True action red-lines without fake prison walls**: physical click/input blocking only at real payment confirmation buttons or password keyboards; flat tool schemas; compact `pageDigest` + `ShareLinkResolver` (`read_share_link`) to cut token waste.

---

## Architecture Overview

```text
+-----------------------------------------------------------------------+
|                       ShellMind Android APK (v3.0.0)                  |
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

1. **Install the APK**: Download **`ShellMind-v3.0.0.apk`** from [GitHub Releases](https://github.com/WeiQiLuo-DS/ShellMind/releases) (do **not** use `Code -> Download ZIP` if you just want the app). Always upgrade by overwriting the existing install so keys, sessions, recipes, and grants stay intact.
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
