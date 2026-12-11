# ShellMind (Pocket Exoskeleton)

**Your Rootless All-in-One AI Butler Inside Android** — no root, no ads, local-first privacy; speak or type to control your phone, digest links & screenshots, and run apps silently in the background.

👉 [Try Live Web Demo (No Install)](https://weiqiluo-hias.github.io/ShellMind/) ｜ [Download Phone App (.apk)](https://github.com/WeiQiLuo-HIAS/ShellMind/releases/latest) ｜ [Beginner Guide (ZH)](./docs/BEGINNER_GUIDE_ZH.md) ｜ [中文版](./README.md)

## Core Highlights

- **🎙 Speak Anytime, Hands-Free**: Tap the edge floating bubble or chat mic to talk, or enable continuous hands-free conversation; flashlight, brightness, mute, and pickup codes finish in a blink with one-tap undo.
- **👻 Silent Background Errands**: Keep watching videos or chatting on your main screen while your AI butler opens apps and checks details on an invisible background display; it always pauses before logins, verification codes, or payments for your approval.
- **🎬 Understands Links, Screenshots & Short Videos**: Drop in long articles, chat screenshots, or shared short-video links where the key information lives inside the video frames — it summarizes the takeaways right away.
- **🖥 Works Standalone or With Your PC**: Use your own model key directly on the phone, or connect over the same Wi-Fi / hotspot to any desktop AI or **[DSH Exoskeleton](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)** (zero phone key required; includes one-tap stealth mode before opening banking apps or games).

## Why Not Just Use Siri or Your Phone's Built-in Assistant?

| Built-in Voice Assistants (XiaoAi / Siri, etc.) | **ShellMind (Pocket Exoskeleton)** |
| :--- | :--- |
| **Takes Over Your Screen / Hits Dead Ends**: Either says "not supported" or hogs your main screen tapping slowly while you wait | **👻 Silent Background Errands**: Keep watching videos or chatting while it opens apps on an invisible background display and brings back the answer |
| **Locked-in Brain, No PC Link**: Tied to one vendor model and stalls on multi-step tasks | **🧠 Any Brain + Two-Way Phone–PC Link**: Switch freely to stronger models and link wirelessly to your PC — remote-control your PC from bed, snap photos straight into a PC window, or let your PC check phone apps in the background |
| **Forgets Everything & Tied to One Brand**: No continuous task memory; switching phone brands resets your habits | **📒 Multi-Session Memory & Gets Smarter Over Time**: Each task saves its own timeline, learns shortcut paths once verified, and works on any Android phone |
| **Locked in Vendor Cloud**: Closed ecosystem with no extensibility | **🛡 Local Privacy & Can Even Command Built-in Assistants**: Zero ads or telemetry, pauses before payment, and can delegate system toggles to your phone's built-in assistant and read back the result |

## Get Started in 3 Steps

> [!TIP]
> **Do NOT click green Code -> Download ZIP** (that downloads developer source files, not a phone installer). Download **ShellMind-v3.2.3.apk** from **[Releases](https://github.com/WeiQiLuo-HIAS/ShellMind/releases/latest)**; when upgrading later, install directly over your existing app to keep all chats and settings.

1. After installing, tap **Turn on flashlight** to test instant local control, and allow floating overlay & microphone permissions when prompted;
2. Enter your own model key on the phone, or open Tab #2 (**🖥 电脑联动 / PC Link**) to pair wirelessly in 10 seconds with a 6-digit code or onboarding card (remote-control your PC from bed, snap camera photos straight into a PC window, send voice directly, and auto-failover to your PC brain if direct phone access is blocked);
3. *(Optional)* On Android 11+, enter the 6-digit wireless debugging code directly in the notification shade (no PC needed) to unlock silent background errands (see the [Beginner Guide](./docs/BEGINNER_GUIDE_ZH.md)).

## Guides & Companion Project

- 📚 [Beginner Guide (ZH)](./docs/BEGINNER_GUIDE_ZH.md) ｜ [Full Changelog (v3.2.3)](./CHANGELOG.md) ｜ [Desktop & Multi-AI Setup](./AI_SETUP.md) ｜ [Community OEM Recipes](./examples/oem-recipes/README.md) ｜ [Offline Demo Source](./docs/demo/index.html) *(download to open locally, or use the live web demo link at the top)*
- 🖥 Desktop Companion: **[DSH Exoskeleton](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)** ([Web Demo](https://weiqiluo-hias.github.io/dsh-exoskeleton/))

---

<details>
<summary>🔧 Developer Architecture, Protocols & Build Guide (Click to Expand)</summary>

```text
+-----------------------------------------------------------------------+
|             ShellMind (Pocket Exoskeleton) Android APK (v3.2.3)       |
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
