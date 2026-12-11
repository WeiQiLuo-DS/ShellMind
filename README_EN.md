# ShellMind (Pocket Luban)

**Rootless Native Android AI Companion · Wireless Phone Bridge for Any Desktop AI & [Desktop Luban (`dsh-luban`)](https://github.com/WeiQiLuo-HIAS/dsh-luban) (`v3.1.1`)**

Install directly on any Android 8.0+ phone — no root, no Termux, no telemetry, and **zero hardcoded commercial app lists**. Keep a semi-transparent floating voice/text bubble on the edge of your screen for instant local controls (flashlight, brightness, Do Not Disturb, one-tap undo), clean separation between expiring errands and long-term preferences, share-link summaries, and silent offscreen app automation that automatically pauses before login or payment confirmation so you stay in control. You can also connect wirelessly to **[🖥 Desktop Luban (`dsh-luban`)](https://github.com/WeiQiLuo-HIAS/dsh-luban)** or any desktop AI assistant with one tap — **no mobile API key required**.

- **[🎮 Interactive Web Demo (Play Online, No Install Needed)](https://weiqiluo-hias.github.io/ShellMind/)** · **[中文文档 (`README.md`)](./README.md)** · **[Beginner Guide (ZH)](./docs/BEGINNER_GUIDE_ZH.md)** · **[Changelog (`CHANGELOG.md`)](./CHANGELOG.md)** · **[AI Setup & MCP Playbook (`AI_SETUP.md`)](./AI_SETUP.md)**
- **Offline Demo Source File**: [`docs/demo/index.html`](./docs/demo/index.html) *(Note: opening this source file directly on GitHub shows HTML code — click the live Interactive Web Demo link above to play in your browser, or download the repo and open the file locally)*
- **Desktop Companion & Examples**: **[DSH Luban Workbench (`dsh-luban`)](https://github.com/WeiQiLuo-HIAS/dsh-luban)** ([Web Demo](https://weiqiluo-hias.github.io/dsh-luban/)) · **[Community OEM Recipes](./examples/oem-recipes/README.md)**

> [!IMPORTANT]
> **New to GitHub? 20-Second Orientation:**
> 1. **Try the UI right in your browser first**: Open **[🎮 Interactive Web Demo](https://weiqiluo-hias.github.io/ShellMind/)** — no app installation needed.
> 2. **Do NOT click `Code -> Download ZIP`!** That downloads developer source files, not an installable phone app.
> 3. **Download the real installer**: Go to **[Releases](https://github.com/WeiQiLuo-HIAS/ShellMind/releases)** and download **`ShellMind-v3.1.1.apk`** on your Android 8.0+ phone.
> 4. **Never uninstall before upgrading**: Always install newer `.apk` releases directly over your existing installation so your API keys, notes, chat sessions, saved app recipes, and desktop pairings stay intact.
> 5. **Automatic port negotiation**: Every phone and computer negotiates free dynamic ports automatically via local network discovery, a 6-digit pairing code, or a one-tap onboarding card — you never need to type IP addresses or port numbers manually.

---

## Fresh-Install Quick Start (3 Simple Steps)

1. **Try Instant Local Controls & Turn On the Floating Bubble**:
   - Open **ShellMind** (`💬 AI Chat` tab) and tap **`🔦 试试本地秒执行：打开手电筒`** on the welcome card to verify instant local execution (no API key or computer required, with one-tap undo).
   - Tap **`🛸 开启侧边悬浮球`**, or open the **`🩺 体检与开关`** tab and tap the direct permission buttons for **Overlay** (floating bubble) and **Microphone** (voice input).
2. **Connect an AI Brain (Pick Either Path)**:
   - **Standalone Mobile Mode**: Tap **`+ 自定义 / 切换模型…`** in the top model picker (or **`🧭 打开新手引导`** on the welcome card), choose your AI provider, paste your API key (stored strictly locally), and tap **`⚡ 测通能力并切换`**.
   - **Zero-Key Desktop Wireless Mode**: Keep your phone and computer on the same Wi-Fi (or phone hotspot), open the **`🖥 桌面鲁班`** tab, and either:
     - Enter the **6-digit pairing code** or tap **`📡 自动搜寻同 Wi-Fi / 手机热点电脑`** to pair with **[DSH Luban Workbench (`dsh-luban`)](https://github.com/WeiQiLuo-HIAS/dsh-luban)**; or
     - Tap **`📋 复制 AI 接入引导卡`** and paste the message to any desktop AI assistant (Claude, Cursor, etc.) — once you confirm, it configures the connection automatically.
3. **Optional (1-Minute USB Unlock for Background Offscreen Apps)**:
   - Chat, floating bubble, voice input, share-link reading, notes, and local toggles all work immediately without a PC cable.
   - If you also want ShellMind to open and inspect other apps silently on an invisible offscreen display while you keep using your main screen, plug in a USB cable once for 1 minute (see [`AI_SETUP.md`](./AI_SETUP.md)) — the grant persists across unplugging and phone reboots.

---

## What Can ShellMind Do?

| Capability | Plain-Language Overview |
| :--- | :--- |
| **🔌 Wireless Desktop AI Bridge** | Copy the one-tap onboarding card to any desktop AI assistant or pair with a 6-digit code; dynamic ports are negotiated automatically per device with zero manual network setup. |
| **💬 Multi-Session Chat & Flexible Models** | Works with major AI providers or any OpenAI-compatible endpoint; run multiple separate task threads, compact long chats safely, or export full session transcripts. |
| **🛸 Edge Floating Voice & Text Bubble** | Stays unobtrusively docked at the edge of your screen; tap anytime to speak or type without leaving your current app, synced live with the main chat window. |
| **👻 Invisible Offscreen Display & App Recipes** | Summarizes shared social/shopping links in the background and, when needed, operates any installed app on an invisible offscreen display while saving reusable shortcuts. |
| **⚡ Sub-Millisecond Local Actions** | Flashlight, brightness, volume/mute, alarms/timers, Do Not Disturb, QR shortcuts — instant offline execution with one-tap rollback. |
| **⛔ Human-in-the-Loop Safety Checkpoints** | Browsing and comparison run smoothly, while logins, CAPTCHAs, password keyboards, and final payment confirmation buttons pause automatically until you tap **`▶ 我处理完了，继续执行`**. |
| **🛡 One-Tap Anti-Detection Stealth Mode** | Before launching banking or gaming apps, tap Stealth Mode (or the Quick Settings tile) to silently hide debugging indicators and pause companion services without losing granted permissions; tap one button to restore afterward. |
| **📒 Expiring Errands vs. Long-Term Habits** | Pickup codes and temporary reminders expire automatically instead of cluttering your long-term preferences. |

---

## What's New in v3.1.1

1. **Zero Fixed-Port Assumptions & Per-Device Dynamic Port Negotiation**:
   - Eliminated stale default port assumptions on fresh installs; phone companion and desktop workbench automatically bind free dynamic ports and discover each other over same-Wi-Fi / hotspot mDNS + UDP and 6-digit pairing codes.
2. **Beginner-Friendly Diagnostics & Fresh-Install Onboarding**:
   - Replaced developer-centric error hints with plain-language permission deep-link buttons (Overlay, Microphone, Notification Listener, Developer Options) and clean unpaired status messages.
3. **Live GitHub Pages Demo + Dynamic Port Simulator**:
   - Published the interactive browser demo at **[weiqiluo-hias.github.io/ShellMind](https://weiqiluo-hias.github.io/ShellMind/)** with a **"🎲 模拟换台电脑/手机（随机动态端口）"** button demonstrating zero-config dynamic port handshakes.

*(See [`CHANGELOG.md`](./CHANGELOG.md) for `v3.1.0` and earlier releases.)*

---

<details>
<summary>🔧 Developer Protocol & Technical Details (Click to Expand)</summary>

```text
+-----------------------------------------------------------------------+
|                       ShellMind Android APK (v3.1.1)                  |
|                                                                       |
|  [Floating Pod / MainActivity] ---> [FastNluEngine (<1ms local ops)]  |
|             |                       [📋 复制 AI 接入引导卡]            |
|             v                                                         |
|  [CommandCoordinator + HarnessSessionStore (index.json/timeline)]     |
|     |                         |                          |            |
|     v                         v                          v            |
|  [AiRouterClient]     [BgVirtualDisplayManager]   [LubanRemoteClient] |
|  (OpenAI/Provider     (PUBLIC VirtualDisplay +     (Dynamic port/mDNS/|
|   Compatible)          PackageManager/RecipeVault   UDP hub discovery |
|                        + bg_catalog + JPEG snap +   + multi lubanUrls |
|                        Action Payment Red-Line)     + 4-tier routing) |
|                               |                          ^            |
|                               v                          |            |
|  [SelfAdbReviver (RSA+TLS1.3)] --> [ShellUserService]  [MobileCompanion|
|                                     (uid=2000 Hub)      Server]       |
|                                                         (Dynamic port |
|                                                          /mcp         |
|                                                          /companion/*)|
+-----------------------------------------------------------------------+
             ^                                             ^
             | Standard Streamable-HTTP MCP                | 6-Digit Pair
             v                                             v
   [Any MCP-Compatible AI Client]         [Desktop Luban: dsh-luban]
```

1. **Universal Streamable-HTTP MCP (`/mcp`) & Self-Describing Endpoints**:
   - `MobileCompanionServer` binds an available port (falling back to OS-assigned `port 0` whenever busy) and advertises the active port over UDP discovery and `_shellmind._tcp.` mDNS (`CHANGE_WIFI_MULTICAST_STATE`).
   - Serves JSON-RPC 2.0 MCP at **`POST /mcp`** (`initialize`, `notifications/initialized`, `ping`, `tools/list`, `tools/call`) and metadata at **`GET /mcp`**, authenticated via `Authorization: Bearer`, `X-Companion-Token`, or `?token=`.
   - Exposes 8 flat-schema MCP tools (`mobile_search`, `mobile_open`, `mobile_act`, `mobile_snapshot`, `mobile_recipe`, `mobile_handoff`, `mobile_catalog`, `mobile_close`), automatically detaching `image/jpeg` blocks from text JSON payloads.
   - Provides **`GET /companion/manifest`** and **`GET /companion/skill.md`** returning live reachable URLs, active dynamic port, saved recipe counts, context-hygiene rules, and safety boundaries.
2. **100% Zero-Hardcode Device-Native Resolution & `PUBLIC` Virtual Display**:
   - `BgVirtualDisplayManager` resolves natural app display names dynamically via device `PackageManager`, `DeviceAssetCard`, on-demand `bg_catalog`, and organic `AppRecipeVault` entries (`id` / `recipeId`, `displayName`, `aliases`, `delete`).
   - `ShellUserService` creates offscreen `VirtualDisplay` instances using the AOSP `PUBLIC` flag ladder, paired with `ShareLinkResolver` (`read_share_link`), action-level payment freezing, and `HarnessSessionStore` (`index.json` / `timeline.jsonl` / `/compact` / `/export`).
3. **One-Time Optional ADB Privilege Grant & Source Build**:
   - Optional ADB grants (`WRITE_SECURE_SETTINGS`, `DUMP`, `PACKAGE_USAGE_STATS`, `SYSTEM_ALERT_WINDOW`, notification listener) are documented in [`AI_SETUP.md`](./AI_SETUP.md).
   - Build from source with **JDK 17**, **Android SDK 35**, **Gradle 8.7**:
     ```bash
     gradle testDebugUnitTest assembleDebug assembleRelease --stacktrace
     ```
   - Sign release builds with your own `.jks` keystore using Android `apksigner` (signing secrets are never committed to the repository).

</details>

---

## License

[MIT License](LICENSE)
