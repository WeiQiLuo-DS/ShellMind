# ShellMind（随身鲁班）

**免 Root 安卓原生多会话 AI 管家 · 通用 MCP 手机伴侣 & [桌面鲁班（DSH 鲁班工作台）](https://github.com/WeiQiLuo-DS/dsh-luban)无线端 (`v3.1.0`)**

纯原生 Java 构建、零 Termux 依赖、零遥测上报、**核心代码 100% 零商业包名硬编码**。装到手机即可使用：悬浮球随时呼出说话、常用开关本地秒执行、离屏 `PUBLIC` 副屏后台自动操作本机任意已安装 App、一键隐藏调试痕迹防游戏/银行风控；同时内置**通用自描述 Streamable-HTTP MCP (`/mcp`)**、**动态 Skill 文档 (`/companion/skill.md`)** 与 **`📋 复制 AI 接入引导卡`**，无需任何客户端专用插件，即可接入任意兼容 MCP 的桌面 AI 助手或 **[🖥 桌面鲁班 (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)**，手机 **0 本地 API Key** 也能跑通四级智能调度。

- **[English README (`README_EN.md`)](./README_EN.md)** · **[更新日志 (`CHANGELOG.md`)](./CHANGELOG.md)** · **[在线交互演示 (`docs/demo/index.html`)](./docs/demo/index.html)** · **[小白安装与使用教程](./docs/BEGINNER_GUIDE_ZH.md)** · **[AI 接入与授权剧本 (`AI_SETUP.md`)](./AI_SETUP.md)**
- **[配套电脑端桌面鲁班：DSH 鲁班工作台 (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** · **[社区机型适配配方示例](./examples/oem-recipes/README.md)**

> [!IMPORTANT]
> **第一次用 GitHub？20 秒看懂怎么在手机上安装：**
> 1. **不要点绿色的 `Code -> Download ZIP`！** 那里是源码工程，直接下载到手机里**没有安装包**也没法点开运行。
> 2. **直接去右边的 [Releases 正式发布页](https://github.com/WeiQiLuo-DS/ShellMind/releases)**，下载名字叫 **`ShellMind-v3.1.0.apk`** 的安装包文件，点开即可安装到 Android 8.0+ 手机。
> 3. **升级不丢配置**：所有正式版 `.apk` 都由 GitHub Actions 自动使用同一套正式证书签名打包；以后更新直接点新包**覆盖安装**即可保留你本机的密钥、备忘、历史会话、应用配方和电脑授权（**千万不要先卸载**）。
> 4. **一键让电脑 AI 接管配置**：打开手机 ShellMind 的 **「🖥 桌面鲁班」** 标签页，点一下 **`📋 复制 AI 接入引导卡`** 发给任意支持 MCP / Skill 的电脑端 AI 助手；或者直接把本仓库地址发给 AI 让它照着 [`AI_SETUP.md`](./AI_SETUP.md) 帮你装机授权：`https://github.com/WeiQiLuo-DS/ShellMind`

---

## v3.1.0 更新了什么？

1. **通用标准 Streamable-HTTP MCP (`/mcp`) + 动态自描述 (`/companion/manifest` & `/companion/skill.md`)**：
   - 新增标准 JSON-RPC 2.0 **`/mcp`** 端点（支持 `GET /mcp` 元信息与 `POST /mcp` 的 `initialize`、`notifications/initialized`、`ping`、`tools/list`、`tools/call`），兼容任意标准 MCP 客户端；支持 `Authorization: Bearer`、`X-Companion-Token` 与 `?token=` 三通道鉴权。
   - 暴露 8 个扁平参数 MCP 工具：`mobile_search`、`mobile_open`、`mobile_act`、`mobile_snapshot`（自动将截图剥离出文本 JSON 并附带标准 `image/jpeg` 内容块）、`mobile_recipe`、`mobile_handoff`、`mobile_catalog` 与 `mobile_close`。
   - 新增 **`GET /companion/manifest`** 与 **`GET /companion/skill.md`** 动态自描述能力卡片，实时返回当前可用基址、真实端口、已沉淀应用配方数量、上下文卫生建议与安全红线说明。
2. **`📋 复制 AI 接入引导卡`：零硬编码通用引导**：
   - 在「🖥 桌面鲁班」面板新增 **`📋 复制 AI 接入引导卡`** 一键复制按钮与实时 `MCP:` / `Skill:` 地址展示；任意桌面 AI 读取 `/companion/skill.md` 后会先征得机主确认，再把 `/mcp` 接入到它自己的原生配置中，完全不绑定特定 IDE 或工作台路径。
3. **100% 零商业包名硬编码：本机应用名动态解析 + `AppRecipeVault` 有机沉淀 + `bg_catalog`**：
   - 彻底移除硬编码商业包名映射表；`BgVirtualDisplayManager` 直接结合本机 `PackageManager` 已安装应用标签、设备资产卡以及用户自己沉淀的 `AppRecipeVault` 配方（支持 `id` / `recipeId`、`displayName`、`aliases` 别名与 `delete` 删除）解析自然应用名。
   - 新增按需目录查询 **`bg_catalog`**（MCP 工具名 `mobile_catalog`），仅在需要检索已存配方或本机可启动应用列表时按关键词返回，不污染首轮上下文。
   - **`bg_snapshot` 默认附带 JPEG 截图**：默认返回真实副屏画面（仅当显式传入 `screenshot=false` / `includeImage=false` 等关闭参数时跳过）。
4. **动态空闲端口兜底 + `:8954` UDP / mDNS 双向发现 + `lubanUrls` 多候选地址配对**：
   - `MobileCompanionServer` 默认优先绑定 `:8953`，遇到端口被占用时自动回退系统分配的空闲端口，并通过 `:8954` UDP 广播与 `_shellmind._tcp.` mDNS 广播真实端口与 `companionUrls`。
   - `LubanRemoteClient` 新增 `_dsh-luban._tcp.` NSD/mDNS 与 `:8954` UDP 桌面发现，`/companion/pair` 支持接收 `lubanUrls` 多候选数组与动态 `lanPort`，切网或重连时自动挑选可达桌面地址。

> `v3.0.1` 及更早版本的历史演进请查看 **[更新日志 (`CHANGELOG.md`)](./CHANGELOG.md)**。

---

## 它能帮你做什么？（全大白话版）

| 功能 | 一句话说明 |
| :--- | :--- |
| **🔌 通用 MCP 手机外设 (`/mcp`)** | 打开 `:8953`（或动态端口）伴侣网关后，把 `📋 复制 AI 接入引导卡` 发给电脑上的任意 AI 助手，即可在后台离屏副屏中安全查应用、看截图、点按钮。 |
| **💬 多会话 AI 管家 + 多模型兼容** | 支持主流模型及任意 OpenAI 兼容接口；支持多会话切换、`/compact` 安全压缩、`/export` 导出 Markdown 与辅助视觉/听觉模型协同。 |
| **🛸 悬浮球与语音小窗** | 平时贴边半透明待命不挡屏幕，点一下就能直接说话或打字，不抢当前应用焦点，且与主界面共享同一会话流。 |
| **👻 真后台隐身副屏 + `🧩 应用配方`** | 收到各类分享短链先由纯 HTTP 秒读正文与原图（`read_share_link`）；需要进 App 实时操作时在离屏 `PUBLIC` 副屏静默打开本机任意应用，并在 UI 中沉淀可复用配方。 |
| **⚡ 常用指令本地秒执行** | 开关手电筒、调亮度、调音量/静音、定闹钟/倒计时、打开勿扰、扫码/付款码、本机搜应用等，**不用联网等待**，且支持一键撤回上一步。 |
| **🔐 一次授权，拔线也一直有效** | 只需连接电脑执行一次 ADB 授权，拔掉数据线、重启手机后高级权限依然有效；在无线调试下可按需本地自唤醒，并可按白名单向第三方工具提供内置权限共享。 |
| **🛡 防检测隐身模式** | 玩游戏或打开银行/金融 App 前，点一下桌面快捷方式或下拉控制中心按钮，立刻自动关闭无障碍、无线调试与伴侣服务端口；控制台点「🔓 退出隐身恢复调试」一键恢复。 |
| **📒 临时备忘 vs 长期偏好** | 快递取件码、临时待办会自动过期清理，不混入你的长期习惯 (`USER.md`)；支持本地全文检索。 |
| **🖥 桌面鲁班（DSH 鲁班工作台）全闭环联动** | 与开源电脑端项目 **[DSH 鲁班工作台 (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** 原生打通，支持 `:8952` 直连、动态伴侣端口 + 6 位短码零防火墙配对、四级算力路由、`⚡ 发急单` / `📝 记草稿` / `🖼 截屏送沙盘`、`🧠 升维交主脑` 与 `@coordinator` 角色直聊。 |

---

## 配套项目：桌面鲁班（DSH 鲁班工作台）

如果你在电脑上也用 AI 助手干活，强烈建议搭配同一套体系下的开源电脑端项目，也可直接用任意标准 MCP 客户端连入手机 `/mcp`：

👉 **[WeiQiLuo-DS/dsh-luban · DSH 鲁班工作台](https://github.com/WeiQiLuo-DS/dsh-luban)**

连上 **桌面鲁班** 后可以做到：
- **手机零 API Key 也能跑**：将路由设为「🖥 优先桌面鲁班（免手机 API）」，直接复用电脑端四级算力（`自动分级` / `L1 免费草稿` / `L2 外勤快查` / `L3 主脑精思`），回复不满意点一下气泡内的 **`🧠 升维交主脑`** 即可交由桌面主脑重算。
- **绕过电脑防火墙一键无线配对**：手机开启伴侣服务与 `:8954` UDP / mDNS 发现后，电脑端自动发现并输入手机上的 **6 位短码**即可完成多候选地址 (`lubanUrls`) 互信交换，无需手动折腾 Windows 入站防火墙。
- **离开电脑也能管工单 & 角色直聊**：在手机端「🖥 桌面鲁班」面板直接看任务进度、发急单/记草稿/送沙盘、拍板审批、发送 `/status` `/continue` `/compact`，或通过 **`/dialogue`** 直接与 `@coordinator`、`@worker.errand`、`@qa.blackbox` 对话。

---

## 设计哲学：真红线 + 扁平脚手架 + 上下文卫生

1. **动作层真红线（不搞形式主义弹窗墙）**：读网页、看价格、点返回、翻列表全程放行；只有当模型真正企图点击「立即支付 / 确认付款」或界面弹出系统密码键盘时，才在执行动作层物理冻结并生成 **`▶ 我处理完了，继续执行`** 检查点（MCP 中对应 `mobile_handoff`）交由机主把关。
2. **零硬编码动态脚手架**：不依赖商业包名白名单，工具参数全部扁平化；结合 `read_share_link`（短链秒解）、本机 `PackageManager` 实时应用标签匹配、`bg_catalog` 按需检索与 `AppRecipeVault` 有机配方沉淀，让手机真正适配每台设备自己的应用生态。
3. **省 Token 与上下文卫生**：首轮前置冻结静态资产卡与 `USER.md` 命中 KV Cache；`bg_snapshot` 默认返回紧凑文本 `pageDigest` 与 JPEG 截图（MCP 中自动分离 `text` 与 `image/jpeg` 块），并在 `/companion/skill.md` 中引导宿主将多步翻页委派给轻量隔离任务处理，只把精简摘要带回主上下文。

---

## 从源码自己编译（给开发者）

> 普通用户不需要自己编译，直接下载 [Releases 里的 `ShellMind-v3.1.0.apk`](https://github.com/WeiQiLuo-DS/ShellMind/releases) 安装就行。

环境要求：JDK 17、Android SDK 35、`gradle` 8.7：

```bash
gradle testDebugUnitTest assembleDebug assembleRelease --stacktrace
```

如需构建正式签名 APK，可通过 Gradle 属性或 `apksigner` 传入自己的 `.jks` 签名证书（仓库中不包含作者个人证书与密钥）。

---

## 版权与开源协议

[MIT License](LICENSE)
