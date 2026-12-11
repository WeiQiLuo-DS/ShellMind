# ShellMind (Pocket Exoskeleton)

**Rootless Native Android AI Companion · Wireless Phone Bridge for Any Desktop AI & [DSH Exoskeleton (`dsh-exoskeleton`)](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton) (`v3.2.0`)**

Install directly on any Android 8.0+ phone — no root, no Termux, no telemetry, and **zero hardcoded commercial app lists**. Keep a semi-transparent floating voice/text bubble on the edge of your screen, or tap the main-screen `🎙` mic button and **`🗣 连续语音对话`** hands-free toggle for effortless voice control. Instant local actions (flashlight, brightness, Do Not Disturb, one-tap undo) execute offline in under 1 ms; attaching images (`🖼`) or sharing video/article links extracts key text and **2×2 video keyframe storyboards** (ready to send straight to Desktop Exoskeleton Sandbox or local multimodal vision); silent offscreen app automation automatically falls back to screenshot vision when a UI tree has zero nodes and pauses before login or payment confirmation so you stay in control. On Android 11+, you can even pair Wireless Debugging purely on-phone with a **6-digit code in the notification shade** (no PC required), and wire up wirelessly to **[🖥 DSH Exoskeleton (`dsh-exoskeleton`)](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)** or any desktop AI assistant with one tap — **no mobile API key required** (even voice WAV recordings forward cleanly to your desktop).

- **[🎮 Interactive Web Demo (Play Online, No Install Needed)](https://weiqiluo-hias.github.io/ShellMind/)** · **[中文文档 (`README.md`)](./README.md)** · **[Beginner Guide (ZH)](./docs/BEGINNER_GUIDE_ZH.md)** · **[Changelog (`CHANGELOG.md`)](./CHANGELOG.md)** · **[AI Setup & MCP Playbook (`AI_SETUP.md`)](./AI_SETUP.md)**
- **Offline Demo Source File**: [`docs/demo/index.html`](./docs/demo/index.html) *(Note: opening this source file directly on GitHub shows HTML code — click the live Interactive Web Demo link above to play in your browser, or download the repo and open the file locally)*
- **Desktop Companion & Examples**: **[DSH Exoskeleton (`dsh-exoskeleton`)](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)** ([Web Demo](https://weiqiluo-hias.github.io/dsh-exoskeleton/)) · **[Community OEM Recipes](./examples/oem-recipes/README.md)**

> [!IMPORTANT]
> **New to GitHub? 20-Second Orientation:**
> 1. **Try the UI right in your browser first**: Open **[🎮 Interactive Web Demo](https://weiqiluo-hias.github.io/ShellMind/)** — no app installation needed.
> 2. **Do NOT click `Code -> Download ZIP`!** That downloads developer source files, not an installable phone app.
> 3. **Download the real installer**: Go to **[Releases](https://github.com/WeiQiLuo-HIAS/ShellMind/releases)** and download **`ShellMind-v3.2.0.apk`** on your Android 8.0+ phone.
> 4. **Never uninstall before upgrading**: Always install newer `.apk` releases directly over your existing installation so your API keys, notes, chat sessions, saved app recipes, and desktop pairings stay intact.
> 5. **Automatic port negotiation**: Every phone and computer negotiates free dynamic ports automatically via local network discovery, a 6-digit pairing code, or a one-tap onboarding card — you never need to type IP addresses or port numbers manually.

---

## Fresh-Install Quick Start (3 Simple Steps)

1. **Try Instant Local Controls, Main-Screen Voice & Floating Bubble**:
   - Open **ShellMind** (`💬 AI Chat` tab) and tap **`🔦 试试本地秒执行：打开手电筒`** on the welcome card to verify instant local execution (no API key or computer required, with one-tap undo).
   - Use **`🎙`** next to the input bar for quick voice commands (or enable **`🗣 连续语音对话`** in `🎛 快捷开关` for hands-free continuous conversation), and **`🖼`** to attach images or screenshots.
   - Tap **`🛸 开启侧边悬浮球`**, or open **`🩺 体检与开关`** and tap the direct permission buttons for **Overlay** (floating bubble) and **Microphone** (voice input).
2. **Connect an AI Brain (Pick Either Path)**:
   - **Standalone Mobile Mode**: Tap **`+ 自定义 / 切换模型…`** in the top model picker (or **`🧭 打开新手引导`** on the welcome card), choose your AI provider, paste your API key (stored strictly locally), and tap **`⚡ 测通能力并切换`**.
   - **Zero-Key Desktop Wireless Mode**: Keep your phone and computer on the same Wi-Fi (or phone hotspot), open the **`🖥 桌面外骨骼`** tab, and either:
     - Enter the **6-digit pairing code** or tap **`📡 自动搜寻同 Wi-Fi / 手机热点电脑`** to pair with **[DSH Exoskeleton (`dsh-exoskeleton`)](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)** (which also enables 0-API voice WAV forwarding); or
     - Tap **`📋 复制 AI 接入引导卡`** and paste the message to any desktop AI assistant — once you confirm, it configures the connection automatically.
3. **Optional (Unlock Background Offscreen Apps — Pure-Phone 6-Digit Pairing on Android 11+!)**:
   - Chat, floating bubble, voice input, image attachments, share/video-link reading, notes, and local toggles all work immediately without pairing Wireless Debugging.
   - If you also want ShellMind to operate other apps silently on an invisible offscreen display while keeping your main screen untouched:
     - **Pure-Phone Mode (Android 11+, no PC needed)**: Tap **`📱 纯手机 6 位码配对无线调试`** in onboarding or **`🎛 快捷开关`**, tap *Pair device with pairing code* in Wireless Debugging settings, then pull down your notification shade and type the 6 digits!
     - **USB PC Mode (all Android versions)**: Plug in a USB cable once for 1 minute (see [`AI_SETUP.md`](./AI_SETUP.md)) — the grant persists across unplugging and phone reboots.

---

## What Can ShellMind Do?

| Capability | Plain-Language Overview |
| :--- | :--- |
| **🎙 Main-Screen Voice & Continuous Hands-Free Mode** | Built-in `🎙` mic button on the chat bar plus **`🗣 连续语音对话`** continuous listening mode after TTS playback; forwards raw WAV voice cleanly to Desktop Exoskeleton when using zero-API mode. |
| **🖼 Chat Images & 🎬 2×2 Video Keyframe Storyboards** | Attach photos/screenshots in chat (`🖼`) or send straight to Desktop Exoskeleton Sandbox; paste shared video links to automatically extract captions and **2×2 keyframe storyboards** for visual understanding. |
| **👻 Invisible Offscreen Display & 0-Node Vision Fallback** | Operates any installed app on an invisible offscreen display with saved `AppRecipeVault` shortcuts, and automatically falls back to screenshot vision whenever a custom-drawn screen reports zero accessibility nodes. |
| **📱 Pure-Phone 6-Digit Wireless Debugging Pairing** | On Android 11+, complete first-time Wireless Debugging pairing directly in your notification shade with no PC or USB cable required. |
| **🤖 Closed-Loop Stock Assistant Supervision** | Compiles crisp single-step commands for built-in OEM assistants and supervises/reads back their actual reply into your chat timeline. |
| **🔌 Wireless Desktop AI Bridge** | Copy the one-tap onboarding card to any desktop AI assistant or pair with a 6-digit code; dynamic ports are negotiated automatically per device with zero manual network setup. |
| **⚡ Sub-Millisecond Local Actions** | Flashlight, brightness, volume/mute, alarms/timers, Do Not Disturb, QR shortcuts — instant offline execution with one-tap rollback. |
| **⛔ Human-in-the-Loop Safety Checkpoints** | Browsing and comparison run smoothly, while logins, CAPTCHAs, password keyboards, and final payment confirmation buttons pause automatically until you tap **`▶ 我处理完了，继续执行`**. |
| **🛡 One-Tap Anti-Detection Stealth Mode** | Before launching banking or gaming apps, tap Stealth Mode (or the Quick Settings tile) to silently hide debugging indicators and pause companion services without losing granted permissions; tap one button to restore afterward. |
| **📒 Expiring Errands vs. Long-Term Habits** | Pickup codes and temporary reminders expire automatically instead of cluttering your long-term preferences. |

---

## What's New in v3.2.0

1. **Main-Screen `🎙` Voice Input + `🗣 连续语音对话` + 0-API Voice WAV Forwarding**:
   - Added a dedicated `🎙` button on the main chat input bar, hands-free continuous conversation mode (`🗣 连续语音对话`), and direct WAV voice forwarding to **DSH Exoskeleton (`dsh-exoskeleton`)** when running without a mobile API key.
2. **Chat `🖼` Image Attachments + 2×2 Video Keyframe Storyboards (`ShareLinkResolver`)**:
   - Added `🖼` image/screenshot attachment in chat (with direct Desktop Exoskeleton Sandbox upload) and automatic 2×2 keyframe storyboard + embedded caption extraction for shared video links.
3. **Offscreen Display 0-Node Auto-Screenshot Vision Fallback & Closed-Loop OEM Read-Back**:
   - `BgVirtualDisplayManager` automatically captures screenshots for multimodal vision fallback when offscreen UI trees return zero nodes; `StockAssistantScaffold` supervises and reads back OEM assistant replies cleanly.
4. **Pure-Phone 6-Digit Wireless Debugging Pairing (`WirelessAdbPairer`) & Full Brand Unification**:
   - Built-in pure-Java SPAKE2 + TLS 1.3 Wireless Debugging pairing via Android notification `RemoteInput` (Android 11+, zero PC required), plus 100% consistent branding between **ShellMind (Pocket Exoskeleton)** and **[DSH Exoskeleton (`dsh-exoskeleton`)](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)**.

*(See [`CHANGELOG.md`](./CHANGELOG.md) for `v3.1.1`, `v3.1.0`, and earlier releases.)*

---

<details>
<summary>🔧 Developer Protocol & Technical Details (Click to Expand)</summary>

```text
+-----------------------------------------------------------------------+
|             ShellMind (Pocket Exoskeleton) Android APK (v3.2.0)       |
|                                                                       |
|  [Floating Pod / MainActivity (🎙/🖼)] -> [FastNluEngine (<1ms ops)]  |
|             |                             [📋 复制 AI 接入引导卡]      |
|             v                                                         |
|  [CommandCoordinator + HarnessSessionStore (index.json/timeline)]     |
|     |                         |                          |            |
|     v                         v                          v            |
|  [AiRouterClient]     [BgVirtualDisplayManager]   [ExoRemoteClient]   |
|  (OpenAI/Provider     (PUBLIC VirtualDisplay +     (Dynamic port/mDNS/|
|   Compatible +         PackageManager/RecipeVault   UDP hub discovery |
|   0-API WAV Voice +    + bg_catalog + 0-node        + multi hubUrls   |
|   2x2 Video Frames)    vision fallback + RedLine)   + 4-tier routing) |
|                               |                          ^            |
|                               v                          |            |
|  [WirelessAdbPairer (SPAKE2)  -> [ShellUserService]  [MobileCompanion |
|   & SelfAdbReviver (TLS1.3)]      (uid=2000 Hub)      Server]         |
|                                                       (Dynamic port   |
|                                                        /mcp           |
|                                                        /companion/*)  |
+-----------------------------------------------------------------------+
             ^                                             ^
             | Standard Streamable-HTTP MCP                | 6-Digit Pair
             v                                             v
   [Any MCP-Compatible AI Client]         [DSH Exoskeleton: dsh-exoskeleton]
```

1. **Universal Streamable-HTTP MCP (`/mcp`) & Self-Describing Endpoints**:
   - `MobileCompanionServer` binds an available port (falling back to OS-assigned `port 0` whenever busy) and advertises the active port over UDP discovery (`DSH_EXOSKELETON_DISCOVER` / `DSH_EXOSKELETON_FIND_HUB` / `SHELLMIND_DISCOVER`) and `_shellmind._tcp.` mDNS (`CHANGE_WIFI_MULTICAST_STATE`).
   - Serves JSON-RPC 2.0 MCP at **`POST /mcp`** (`initialize`, `notifications/initialized`, `ping`, `tools/list`, `tools/call`) and metadata at **`GET /mcp`**, authenticated via `Authorization: Bearer`, `X-Companion-Token`, or `?token=`.
   - Exposes 8 flat-schema MCP tools (`mobile_search`, `mobile_open`, `mobile_act`, `mobile_snapshot`, `mobile_recipe`, `mobile_handoff`, `mobile_catalog`, `mobile_close`), automatically detaching `image/jpeg` blocks from text JSON payloads.
   - Provides **`GET /companion/manifest`** and **`GET /companion/skill.md`** returning live reachable URLs, active dynamic port, saved recipe counts, context-hygiene rules, and safety boundaries.
2. **Pure-Java On-Device SPAKE2 Wireless Debugging (`WirelessAdbPairer`)**:
   - Implements Twisted Edwards Ed25519 SPAKE2 + TLS 1.3 Keying Material Exporter (`"adb-label\0"`) + HKDF-SHA256 AES-128-GCM matching AOSP `adbd` pairing wire format, paired with `_adb-tls-pairing._tcp.` mDNS and notification `RemoteInput`.
3. **100% Zero-Hardcode Device-Native Resolution, 0-Node Vision Fallback & 2×2 Video Frames**:
   - `BgVirtualDisplayManager` resolves natural app display names dynamically via device `PackageManager`, `DeviceAssetCard`, on-demand `bg_catalog`, and organic `AppRecipeVault` entries (`id` / `recipeId`, `displayName`, `aliases`, `delete`), and automatically triggers screenshot vision fallback on 0-node UI trees.
   - `ShareLinkResolver` extracts video streams, embedded captions, and `MediaMetadataRetriever` 2×2 keyframe storyboards; `StockAssistantScaffold` supervises OEM assistant reply read-back.
4. **Source Build**:
   - Build from source with **JDK 17**, **Android SDK 35**, **Gradle 8.7**:
     ```bash
     gradle testDebugUnitTest assembleDebug assembleRelease --stacktrace
     ```
   - Sign release builds with your own `.jks` keystore using Android `apksigner` (signing secrets are never committed to the repository).

</details>

---

## License

[MIT License](LICENSE)
