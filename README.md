# ShellMind（随身鲁班）

**免 Root 安卓原生多会话 AI 管家 & [桌面鲁班（DSH 鲁班工作台）](https://github.com/WeiQiLuo-DS/dsh-luban)无线伴侣 (`v3.0.0`)**

纯原生 Java 构建、零 Termux 依赖、零遥测上报。装到手机即可使用：悬浮球随时呼出说话、常用开关本地秒执行、离屏公共副屏后台跑第三方 App 比价查房态、一键隐藏调试痕迹防游戏/银行风控，还能通过 **`:8953` 零防火墙反向伴侣网关 + 6 位短码配对** 与电脑端 **[🖥 桌面鲁班 (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** 全闭环无线协同，手机 **0 本地 API Key** 也能跑通四级智能调度。

- **[English README (`README_EN.md`)](./README_EN.md)** · **[更新日志 (`CHANGELOG.md`)](./CHANGELOG.md)** · **[在线交互演示 (`docs/demo/index.html`)](./docs/demo/index.html)** · **[小白安装与使用教程](./docs/BEGINNER_GUIDE_ZH.md)** · **[AI 接手引导 (`AI_SETUP.md`)](./AI_SETUP.md)**
- **[配套电脑端桌面鲁班：DSH 鲁班工作台 (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** · **[社区机型适配配方示例](./examples/oem-recipes/README.md)**

> [!IMPORTANT]
> **第一次用 GitHub？20 秒看懂怎么在手机上安装：**
> 1. **不要点绿色的 `Code -> Download ZIP`！** 那里是源码工程，直接下载到手机里**没有安装包**也没法点开运行。
> 2. **直接去右边的 [Releases 正式发布页](https://github.com/WeiQiLuo-DS/ShellMind/releases)**，下载名字叫 **`ShellMind-v3.0.0.apk`** 的安装包文件，点开即可安装到 Android 8.0+ 手机。
> 3. **升级不丢配置**：所有正式版 `.apk` 都由 GitHub Actions 自动使用同一套正式证书签名打包；以后更新直接点新包**覆盖安装**即可保留你本机的密钥、备忘、历史会话、应用配方和电脑授权（**千万不要先卸载**）。
> 4. **电脑用户一键配置**：把这串网址发给电脑上的 AI 助手并说一句 **「帮我把这个手机助手装好并授权」**，AI 会自动照着 [AI 自动装机与一次性授权剧本](./AI_SETUP.md) 帮你全流程搞定：`https://github.com/WeiQiLuo-DS/ShellMind`

---

## v3.0.0 更新了什么？

1. **原生手机端多会话 Agent Harness（`HarnessSessionStore`）**：
   - 持久化会话索引 (`index.json`) 与完整时间轴 (`timeline.jsonl`)，原生支持安全上下文压缩（`/compact`，绝不截断在孤立的 `functionResponse` 或 `model` 轮次上）与会话 Markdown 一键导出（`/export`）；
   - 悬浮球语音小窗与主界面共享同一活动会话上下文，切出切回同流同步；
   - 遇到登录、人机验证或最终确认支付交由机主处理时，自动挂起可恢复检查点，操作完轻点 **`▶ 我处理完了，继续执行`** 无缝续跑。
2. **真 `PUBLIC` 离屏后台副屏 & 应用技能配方（`ShellUserService` + `BgVirtualDisplayManager` + `AppRecipeVault`）**：
   - 按 AOSP `PUBLIC` 标志梯队创建不抢占主屏的公共后台副屏，搭配专属 `displayId` 无障碍手势点击/滑动与剪贴板粘贴兜底，熄屏/静音零打扰执行比价、查房态与页面抓取；
   - 在「🗂 功能清单 → 🧩 应用配方」新增可视化 UI 增删改查，自动沉淀与复用常见 App 直达路由与跳过开屏提示。
3. **内置无线 ADB 按需自唤醒 & 零防火墙伴侣网关（`SelfAdbReviver` + `MobileCompanionServer`）**：
   - 纯 Java 实现 Android 标准 RSA 公钥编码与 TLS 1.3 本地无线 ADB 握手，在信任无线调试环境下脱机按需唤醒 `uid=2000` 权限共享服务；
   - 新增手机端 **`:8953` HTTP + `:8954` UDP + `_shellmind._tcp.` mDNS** 反向免防火墙伴侣网关与 **6 位随机配对码**，即使电脑开启入站防火墙也能从电脑端主动反连手机。
4. **桌面端 [DSH 鲁班工作台 (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban) 全闭环联调**：
   - 支持**手机零本地 API Key** 无线接入桌面端，并在「🖥 桌面鲁班」面板切换路由通道与 **四级算力档位**（`🤖 自动分级` / `💬 L1 免费草稿` / `⚡ L2 外勤快查` / `🧠 L3 主脑精思`）；
   - 气泡内嵌一键 **`🧠 升维交主脑`**（剥离浅层草稿直达主脑深思），并内置工作台多角色直聊 **`/dialogue`**（支持 `@coordinator`、`@worker.errand`、`@qa.blackbox`）。
5. **术语全面口语化与核心设计哲学落地**：
   - 界面与提示全部使用直观大白话（`已授权✓`、`本地秒执行`、`防检测隐身模式`、`内置权限共享`、`一键体检`、`应用配方`）；
   - 全面贯彻 **「真红线 + 弱模型扁平脚手架 + 强模型省 Token 高速通道」** 设计哲学：在支付/密码输入层设置物理动作拦截红线，同时去除冗余嵌套转义与伪限制墙，让弱模型不出错、强模型少浪费 Token。

> 完整历史版本演变（`v2.5.0` → `v3.0.0`）请查看 **[更新日志 (`CHANGELOG.md`)](./CHANGELOG.md)**。

---

## 它能帮你做什么？（全大白话版）

| 功能 | 一句话说明 |
| :--- | :--- |
| **💬 多会话 AI 管家 + 多模型兼容** | 支持 Google Gemini、火山方舟豆包、DeepSeek、硅基流动、阿里通义、OpenRouter 等；支持会话切换、`/compact` 压缩、`/export` 导出 Markdown 与辅助看图/听语音模型协同。 |
| **🛸 悬浮球与语音小窗** | 平时贴边半透明待命不挡屏幕，点一下就能直接说话或打字，不抢当前应用焦点，且与主界面共享同一会话流。 |
| **👻 真后台隐身副屏 + `🧩 应用配方`** | 收到小红书/抖音/淘宝/大众点评分享短链先由纯 HTTP 秒读正文（`read_share_link`）；需要进 App 实时比价时在离屏 `PUBLIC` 副屏静默打开操作，并可在 UI 管理应用技能配方。 |
| **⚡ 常用指令本地秒执行** | 开关手电筒、调亮度、调音量/静音、定闹钟/倒计时、打开勿扰、扫码/付款码、各常用 App 搜词等，**不用联网等待**，且支持一键撤回上一步。 |
| **🔐 一次授权，拔线也一直有效** | 只需连接电脑执行一次 ADB 授权，拔掉数据线、重启手机后高级权限依然有效；在无线调试下可按需本地自唤醒，并可按白名单向第三方工具提供内置权限共享。 |
| **🛡 防检测隐身模式** | 玩游戏或打开银行/金融 App 前，点一下桌面快捷方式或下拉控制中心按钮，立刻自动关闭无障碍、无线调试与 `:8953` 伴侣端口；控制台点「🔓 退出隐身恢复调试」一键恢复。 |
| **📒 临时备忘 vs 长期偏好** | 快递取件码、临时待办会自动过期清理，不混入你的长期习惯 (`USER.md`)；支持本地全文检索。 |
| **🖥 桌面鲁班（DSH 鲁班工作台）全闭环联动** | 与开源电脑端项目 **[DSH 鲁班工作台 (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** 原生打通，支持 `:8952` 直连、`:8953` 6 位短码零防火墙反向配对、四级算力路由、`🧠 升维交主脑` 与 `@coordinator` 角色直聊。 |

---

## 配套项目：桌面鲁班（DSH 鲁班工作台）

如果你在电脑上也用 AI 助手干活，强烈建议搭配同一套体系下的开源电脑端项目：

👉 **[WeiQiLuo-DS/dsh-luban · DSH 鲁班工作台](https://github.com/WeiQiLuo-DS/dsh-luban)**

连上 **桌面鲁班** 后可以做到：
- **手机零 API Key 也能跑**：将路由设为「🖥 优先桌面鲁班（免手机 API）」，直接复用电脑端四级算力（`自动分级` / `L1 免费草稿` / `L2 外勤快查` / `L3 主脑精思`），回复不满意点一下气泡内的 **`🧠 升维交主脑`** 即可交由桌面主脑重算。
- **绕过电脑防火墙一键无线配对**：手机开启 `:8953` 伴侣端口与 `:8954` UDP 广播后，电脑端自动发现并输入手机上的 **6 位短码**即可完成互信交换，无需手动折腾 Windows 入站防火墙。
- **离开电脑也能管工单 & 角色直聊**：在手机端「🖥 桌面鲁班」面板直接看任务进度、拍板审批、发送 `/status` `/continue` `/compact`，或通过 **`/dialogue`** 直接与 `@coordinator`、`@worker.errand`、`@qa.blackbox` 对话。

---

## 设计哲学：真红线 + 弱模型扁平脚手架 + 强模型省 Token 高速通道

1. **动作层真红线（不搞形式主义弹窗墙）**：读网页、看价格、点返回、翻列表全程放行；只有当模型真正企图点击「立即支付 / 确认付款」或界面弹出系统密码键盘时，才在执行动作层物理冻结并生成 **`▶ 我处理完了，继续执行`** 检查点交由机主把关。
2. **给弱模型扁平脚手架**：工具参数全部扁平化，消除易出错的嵌套 JSON 字符串转义，日常对话隐藏低频换肤/配置工具，并提供 `read_share_link`（短链秒解）和 `AppRecipeVault`（应用配方模板）降低弱模型摸黑试错概率。
3. **给强模型省 Token 高速通道**：首轮前置冻结静态资产卡与 `USER.md` 以命中 KV Cache；`bg_app_session` 每次交互直接返回紧凑文本 `pageDigest` 与规范化控件坐标，不强迫强模型每步多花一轮额外截大图。

---

## 从源码自己编译（给开发者）

> 普通用户不需要自己编译，直接下载 [Releases 里的 `ShellMind-v3.0.0.apk`](https://github.com/WeiQiLuo-DS/ShellMind/releases) 安装就行。

环境要求：JDK 17、Android SDK 35、`gradle` 8.7：

```bash
gradle testDebugUnitTest assembleDebug assembleRelease --stacktrace
```

如需构建正式签名 APK，可通过 Gradle 属性或 `apksigner` 传入自己的 `.jks` 签名证书（仓库中不包含作者个人证书与密钥）。

---

## 版权与开源协议

[MIT License](LICENSE)
