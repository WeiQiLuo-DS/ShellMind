# ShellMind 架构设计蓝图 (`v2.4`)

> 本文件描述 ShellMind 开源 Android 端侧混合型 AI 大管家与随身控制工作台的整体架构、权限策略与桌面协同契约。

## 1. 核心定位与八大架构原则
- **定位**：Android 端免 Root 随身 AI 控制工作台（Mobile Luban Workbench），纯 Java 原生构建（零 Termux 依赖、零遥测上报），兼顾端侧 `<1ms` 快反射、多模型无硬编码路由、跨品牌系统 AI 动态协同与桌面端双向远控。
- **八大架构原则**：
  1. **向宿主做减法**：优先复用本机系统外部识别服务、麦克风 VAD 一步直听、可选输入法直连与原厂系统签名智能助手（小米/OPPO/vivo/荣耀/华为/三星/GMS 等动态探测），结合原生公开静默 API 与 URL Scheme 达成零冗余安装包体积。
  2. **三层注意力预算与免焦点叠层**：`FLAG_NOT_FOCUSABLE` 渲染 `L0 贴边微胶囊`（边缘吸附记忆、窗外点击穿透、**默认关闭 TTS 外放**、震动反馈）↔ `L1 迷你透视小窗`（支持语音直听一步执行、`[⌨ 键盘]` 自动避让软键盘、`[↩ 撤回]`、`[⏹ 急停]`）➔ `L2 全景台面`。
  3. **真在场无幽灵光标**：后台执行静默命令时主屏 0 假光标；仅在操作真实可见 UI 节点时绘制 `Target Halo`（高亮框）+ `Click Ripple`（波纹）+ 人类可读意图铭牌；找不到节点严禁兜底伪造坐标。
  4. **物理能力封闭替代防御提示词**：进入敏感支付界面、密码键盘或隐私黑名单应用时，物理摘除自动化点击与截图上传工具；高危 Shell 命令与同签名 APK 更新强制机主二次确认。
  5. **《本机资产卡 (`device-assets.json`)》与 `<1ms` 快慢双轨**：收录通用硬件直控能力、X 光静态 `shortcuts.xml` 与 URL Scheme 入口、`oem-recipes/*.json` 外部社区配方及后天学习到的 `verifiedRoutes`；高频指令由本地 AC 自动机 `<1ms` 零网络拦截，首轮会话冻结前缀摘要以保护云端 KV Cache，云端新跑通的路径支持机械写回闭环加速。
  6. **双账本记忆分流**：
     - 瞬态碎片（取件码/临时待办/单号）存入「一本多相瞬态跑腿账本 (`PocketLedger`)」（支持 `active/done/expired` 与 TTL）；
     - 长期偏好与经验教训经水位线增量机制写入 `USER.md`（≤2000 字）、`journal.jsonl`（≤3000 字）与 Android SQLite FTS 全文索引库。
  7. **低耦合 12 零件底板 & 全自定义配置**：各功能模块通过 `ConfigManager` 独立开关；支持自然语言热改配置、主题切换及脱敏配置导入导出（绝不导出本地 API Key）。
  8. **6 缝系统体检 (`ShellMindDoctor`)**：一键机读自检 `[PASS]/[WARN]/[FAIL]`，快速定位权限过户、语音链路、桌面联动与自复活状态。

## 2. 永久火种过户与素机净空护盾
- **永久权限过户 (`SEED✓`)**：通过电脑 ADB 一次性授予 `WRITE_SECURE_SETTINGS`、`DUMP`、`PACKAGE_USAGE_STATS`、`SYSTEM_ALERT_WINDOW` 等高权限，写入系统配置后拔线与重启依然长期有效。
- **脉冲无障碍与素机净空**：无障碍服务平时常关，仅在执行语义/触控脉冲时毫秒级开启并完事秒关；支持通过 `CleanShieldTileService` 或口令一键关闭无障碍、无线调试与开发者调试态进入「素机净空」，并在信任无线调试环境下由 `SelfAdbReviver`（纯 Java RSA-2048/X.509 v3 + TLS 1.3 `_adb-tls-connect._tcp`）按需自举恢复 `uid=2000`。
- **按需隐身 Shizuku 兼容中枢 (`StealthShizukuServer`)**：无需安装官方 Shizuku 包名，即可向白名单第三方工具（如 Key Mapper、AppOps 等）按需投递 `IShizukuService` Binder，素机净空时瞬间断供。

## 3. 多模型能力网关与一步语音交互
- **`ModelProfileManager` & 纯本地安全配 Key**：不写死任何供应商或模型名，兼容 Google Gemini 原生协议及任意 OpenAI 兼容接口；并发执行 `1×1 PNG`、`100ms WAV` 与真实 TLS 握手探针并将能力画像写入 `files/model-profile.json`（API Key 仅存 `SharedPreferences`）。缺失能力时通过 `request_credential_card` 在对话流中弹出纯本地配置卡引导用户配置，密钥不经过云端模型上下文。
- **4 级视觉网关 (`VisionGateway`)**：按 `L1 原生多模态直传`（HTTP 400 自动降级记忆）➔ `L2 视觉副模型拆脑` ➔ `L0 UiLayoutInspector` 本机布局自检 ➔ `L3 纯文本诚实降级` 顺滑路由。
- **一步语音直听 (`One-Pass Audio-to-Tool`)**：支持直接将录音交给具备音频理解能力的模型一步完成意图理解与工具调度，减少多余 ASR 中转开销。

## 4. 桌面端工作台双向协同契约 (`:8952`)
- **鉴权与工作区隔离**：手机侧 0 监听端口，主动通过配置地址与 `Authorization: Bearer <token>` 请求桌面端 `/api/workbench-v2/remote/state` 与 `/remote/command`，支持 `?workspaceDir=` 隔离。
- **增量游标与微胶囊拍板**：通过 `sinceSeq` 断线补齐 `.workbench/timeline.jsonl` 单调事件；桌面端 `question.opened` 结构化选项在手机端渲染原生按钮，点击发送 `/decide <questionId> <1..N>` 与幂等键 `q:<questionId>:<idx>`。
