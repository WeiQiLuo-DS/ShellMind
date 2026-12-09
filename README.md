# ShellMind（随身鲁班）

**免 Root 的安卓随身 AI 助手** —— 轻巧原生 APK，装到手机即可使用：悬浮球随时呼出说话、常用开关本地秒执行、一键隐藏调试痕迹防游戏/银行风控，还能 **无线/插线双向联动电脑端 [桌面鲁班（DSH 鲁班工作台）](https://github.com/WeiQiLuo-DS/dsh-luban)**。

> [!IMPORTANT]
> **第一次用 GitHub？20 秒看懂怎么在手机上安装：**
> 1. **不要点绿色的 `Code -> Download ZIP`！** 那里是源码工程，直接下载到手机里**没有安装包**也没法点开运行。
> 2. **直接去右边的 [Releases 正式发布页](https://github.com/WeiQiLuo-DS/ShellMind/releases)**，下载名字叫 **`ShellMind-vX.Y.Z.apk`** 的安装包文件，点开即可安装到 Android 8.0+ 手机。
> 3. **升级不丢配置**：所有正式版 `.apk` 都由 GitHub Actions 自动使用同一套正式证书签名打包；以后更新直接点新包**覆盖安装**即可保留你本机的密钥、备忘和电脑授权（**千万不要先卸载**）。
> 4. **电脑用户一键配置**：把这串网址发给电脑上的 AI 助手并说一句 **「帮我把这个手机助手装好并授权」**，AI 会自动照着 [AI 自动装机与一次性授权剧本](AI_SETUP.md) 帮你全流程搞定：`https://github.com/WeiQiLuo-DS/ShellMind`

- [纯小白手机下载、安装与避坑指南](docs/BEGINNER_GUIDE_ZH.md)
- [AI 自动装机与一次性授权剧本（发给电脑端 AI 即可自动跑）](AI_SETUP.md)
- [社区机型适配配方示例（含多品牌游戏手机开关示范）](examples/oem-recipes/README.md)
- [配套电脑端桌面鲁班：DSH 鲁班工作台 (dsh-luban)](https://github.com/WeiQiLuo-DS/dsh-luban)

---

## 它能帮你做什么？（全大白话版）

| 功能 | 一句话说明 |
| :--- | :--- |
| **💬 AI 对话 + 多模型兼容** | 支持 Google Gemini、火山方舟豆包、DeepSeek、硅基流动、阿里通义、OpenRouter 等；连主模型不支持看图或听语音时，还能在本地弹卡配一个辅助模型分担。 |
| **🛸 悬浮球与语音小窗** | 平时贴边半透明待命不挡屏幕，点一下就能直接说话或打字，不会像普通弹窗那样强行抢走当前应用的输入焦点。 |
| **⚡ 常用指令本地秒执行** | 开关手电筒、调亮度、调音量/静音、定闹钟/倒计时、打开勿扰、扫码/付款码、淘宝/京东/B站/美团/高德搜词等，**不用联网等待**，且支持一键撤回上一步。 |
| **🔐 一次授权，拔线也一直有效** | 只需连接电脑执行一次 ADB 授权，拔掉数据线、重启手机后高级权限依然有效；不用长期装原版 Shizuku，玩需要权限的工具时可按需开启「内置权限共享」。 |
| **🛡 防检测隐身模式** | 玩游戏或打开银行/金融 App 前，点一下桌面快捷方式或下拉控制中心按钮，立刻自动关闭无障碍与无线调试开关，降低风控误判。 |
| **📒 临时备忘 vs 长期偏好** | 快递取件码、临时待办会自动过期清理，不混入你的长期习惯 (`USER.md`)；支持本地全文检索。 |
| **🤖 手机自带系统 AI 入口扫描** | 自动扫描本机已装的厂商系统 AI 入口（零单一品牌硬编码），遇到需要手机深层能力的任务可按需调度或通过外部 JSON 扩展。 |
| **🖥 桌面鲁班（DSH 鲁班工作台）联动** | 与开源电脑端项目 **[DSH 鲁班工作台 (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)** 原生打通，支持插线或同 Wi-Fi / 热点双向远程查看进度、拍板审批或协同下达指令。 |

---

## 配套项目：桌面鲁班（DSH 鲁班工作台）

如果你在电脑上也用 AI 助手干活，强烈建议搭配同一套体系下的开源电脑端项目：

👉 **[WeiQiLuo-DS/dsh-luban · DSH 鲁班工作台](https://github.com/WeiQiLuo-DS/dsh-luban)**

连上 **桌面鲁班** 后可以做到：
- **离开电脑也能管任务**：在手机端「🖥 桌面鲁班」页面或悬浮窗直接看电脑上多智能体任务跑到哪一步、一键拍板确认或发 `/status`、`/continue`、`/compact` 指令。
- **支持全无线互控**：手机和电脑只要连在同一个 Wi-Fi，或手机开热点给电脑，配合 Token 验证即可免数据线无线互通。
- **手机无付费 API 也能搭配使用**：当手机只做客户端或搭配电脑端免费 ACP 渠道时，可直接在桌面鲁班侧统一调度（完整跨端免 API 协同协议正随下一版本推进）。

---

## v2.9.0 更新了什么？

- **免数据线按需 RSA + TLS 本地自复活 (`SelfAdbReviver` & `BgVirtualDisplayManager`)**：补全 Android 标准 524 字节小端序 `RSAPublicKey` 编码与 SHA-1 DigestInfo PKCS#1 签名，新增 `autoEnsureShizukuHub` 同时兼容经典 `127.0.0.1:5555` (`A_AUTH`) 与无线调试 (`A_STLS` TLSv1.3)；`bg_open` / `bg_search` 在未授权或建屏失败时自动唤醒隐身供血中枢后无缝重试；
- **反向免防火墙伴侣通道 (`MobileCompanionServer :8953` & `LubanRemoteClient`)**：新增纯 Java `:8953` HTTP 伴侣服务（含 `:8954` UDP 发现与 `_shellmind._tcp.` mDNS 广播）与 `6` 位随机配对码（`/companion/ping`、`/companion/pair`、`/companion/exec`、`/companion/outbox`、`/companion/inbox`），支持桌面端主动反连手机绕过电脑入站防火墙；手机向 `:8952` 直连失败时自动经 `:8953` 反向队列完成请求与回执（开启「防检测隐身模式」时同步静默关停）；
- **面板升级 (`MainActivity`)**：内置权限共享卡片「⚡ 本机无线调试唤醒」升级为 `autoEnsureShizukuHub` 双栈唤醒；「🖥 桌面鲁班」卡片新增 `:8953` 伴侣端口状态与 `6` 位配对码一键刷新。

---

## v2.8.2 更新了什么？

- **手机 VPN 共存物理 Wi-Fi 直连绕过 (`LubanRemoteClient`)**：新增纯 Java IPv4 CIDR 匹配 (`ipv4InCidr`) 与 `ConnectivityManager` 物理局域网绑定 (`openLanAwareConnection`)；当手机开启全局 TUN VPN 但桌面端位于同物理 Wi-Fi / 有线 / USB 子网时，自动通过非 VPN 物理网卡 `Network.openConnection(url)` 直连，绕过 VPN 隧道黑洞，同时保留 `127.0.0.1` ADB 反向端口与跨网段虚拟局域网的默认回退路由；
- **桌面鲁班 `/dialogue` 双向角色对话接口**：在 `LubanRemoteClient` 新增 `sendRoleDialogue`（`POST /dialogue`）与 `fetchRoleDialogue`（`GET /dialogue`），支持按 `target` 与 `ticketId` 进行手机端 ↔ `dsh-luban` 角色消息直连互通；
- **Shizuku 宿主机上下文预热诊断日志**：在 `ShellUserService` 新增 `getContextInitStatus()`，并在 `StealthShizukuServer.main()` 启动预热后打印 `[sm_shz_hub] systemContext prewarm: ...` 便于现场排障确认。

---

## v2.8.1 更新了什么？

- **无感离屏副屏 `no_system_context` 根治修复**：在 `StealthShizukuServer` 主 `Looper` 启动阶段即刻预热系统上下文（`prewarmSystemContextOnMainLooper`），并在 Binder 工作线程未命中缓存时跨线程同步到主 `Looper` 初始化（附带 2000ms 超时保护与精简 `ContextWrapper(null)` 安全兜底），同时在 `bgDiag` 中透传真实初始化诊断信息，彻底消除部分机型出现的 `no_system_context` 建屏失败；
- **主模型超时 90 秒软熔断 (`AiRouterClient`)**：当首选模型在网络/超时/5xx/429 场景降级至可用备选模型成功后，记录 90 秒冷却窗口并自动将已验证可用的备选模型前置，显著加速多轮工具链连续调用（90 秒后自动恢复探测首选模型）；
- **分享链接 `og:image` 原图列表提取 (`ShareLinkResolver`)**：新增 `extractImageUrls(html)` 自动提取并去重清洗最多 8 张 `og:image` 原图 URL（兼容 `property`/`name` 与 `content` 任意属性顺序、`&amp;` 与 `\u002F` 反转义，及 `xhscdn.com` 自动升级 `https://`），写入 `resolveAndSummarize` 返回的 `imageUrls` 字段；
- **语音占位标题自动命名 (`HarnessSessionStore`)**：将 `"🎙 [语音指令]"` 及所有 `"🎙 [语音"` 前缀标题视为可替换占位标题，在下一轮真实用户文字指令到来时自动更新为语义化会话标题。

---

## v2.8.0 更新了什么？

- **原生移动智能体调度底座 (Mobile Native Agent Harness)**：
  - **持久化多会话时间轴 (`HarnessSessionStore`)**：新增 `☰ 会话` 抽屉与 `＋ 新会话` 入口，支持从首轮用户输入自动命名、会话切换/重命名/删除与上下文压缩；完整保留思维链 (`thought`)、工具调用 (`tool`)、断点卡片 (`checkpoint`) 与最终回复的时间轴记录，且落盘前自动归档超大 base64 多模态附件；
  - **悬浮球与主界面会话统一**：悬浮球语音小窗与主控制台共享同一活动会话上下文，切出切回零割裂；
  - **人机协同断点续跑 (`▶ 我处理完了，继续执行`)**：遇到登录、人机验证或最终确认支付交由机主处理后，时间轴自动挂起可恢复断点，机主顺手操作完一键即可继续执行后续步骤；
- **真·公有离屏虚拟副屏修复 (True Public Offscreen VirtualDisplay)**：
  - **公有副屏分级策略 (`PUBLIC` Flag Tiers)**：优先尝试不含系统受限标志的通用 AOSP `PUBLIC` 虚拟副屏组合（`1|8|64|256`、`1|8|256`、`1|8`、`1`），并实时记录 `public=<true|false> dispFlags=<int>` 诊断信息，彻底避免过早跌落到 `PRIVATE` 副屏；
  - **副屏多窗口可缩放与 `singleTask` 主屏隔离**：在启动后台任务前幂等开启 `force_resizable_activities` 与 `enable_freeform_support`，统一优先使用 Shizuku 执行链路，并在目标应用未驻留副屏且非 Display 0 当前活跃前台时以 `am start -S` 隔离重启到虚拟副屏，彻底杜绝后台 `singleTask` 旧任务把主屏拉走；
  - **精准 FastNluEngine 拦截边界**：补充 `"查"`、`"搜"`、`"找"`、`"看"`、`"哪家"` 到本地快反射绕过词表并收紧 `staticShortcuts` 匹配边界，确保 `"查美团..."` / `"美团搜..."` 直通智能体调度引擎。

---

## v2.7.0 更新了什么？

- **去囚笼 · 扁平化智能体脚手架与真后台隐身快车道**：
  - **分享短链秒读 (`read_share_link`)**：收到小红书 (`xhslink.com`)、抖音 (`v.douyin.com`)、淘宝 (`m.tb.cn`)、大众点评 (`dpurl.cn`) 等分享短链时，纯 HTTP 自动跟踪重定向并提取网页标题、描述与正文摘要，再也不用打开第三方 App 抢主屏幕；
  - **真·隐身后台副屏一步搜 (`bg_app_session`)**：支持直接传中文应用名（如美团、携程、小红书、大众点评等），新增 `search` 一步直搜与自动跳过开屏广告/历史配方弹窗，每轮自动返回紧凑 `pageDigest` 摘要与控件坐标，不再额外浪费回合抓屏；
  - **工具参数全面扁平化与上下文瘦身**：去掉嵌套 `args_json`/`steps_json`/`patch_json` 等易出错字符串转义，日常对话自动隐藏低频配置/换肤工具，并将静态资产卡与 `USER.md` 前置冻结以提升前缀缓存命中率；
  - **动作层精准付款红线（放行阅读与返回）**：即使在价格/订单或登录提示页面也不再误封整页读屏与翻页，仅在真正点击「立即支付/确认付款」按钮或密码键盘弹出时拦截；
  - **驯化本地快反射 (`FastNluEngine`)**：带问号、链接、查价/比价/排障词的提问不再被本地开关误拦截；长期偏好句子不再误写入 24 小时临时账本；「🧠 升维交主脑」支持结构化透传原话与前序参考草稿（含图文/语音兜底说明）。

---

## v2.6.2 更新了什么？

- **一键退出防检测隐身，秒恢复开发者选项与 USB 调试 (`🔓 退出隐身恢复调试`)**：
  - 在「控制台」新增独立快捷按钮 **`🔓 退出隐身恢复调试`**，无需再手动去「设置 → 关于本机」连点 7 次版本号即可一键找回被隐藏的开发者选项并尝试开启 USB 调试（若系统限制应用直接打开 USB 调试开关，将自动直达「开发者选项」页面方便顺手拨开）；
  - **全入口支持**：支持通过本地语音/文字指令（如“关闭防检测隐身模式”“退出隐身模式”“恢复开发者选项”“打开USB调试”）、下拉控制中心快捷磁贴与悬浮窗「🛡 隐身」按钮双向切换退出。

---

## v2.6.1 更新了什么？

- **双端无线联调协议 (Joint Contract v2) 全面对齐 `dsh-luban`**：
  - 修复手机端后台轮询 (`/remote/mobile/poll`) 与结果回传 (`/remote/mobile/result`) 缺少 `x-workbench-remote: 1` 请求头及 `deviceId` / `capabilities` / `ticketId` / `currentApp` 字段问题；
  - 自动剥离桌面端候选地址末尾的 `/remote` 后缀，避免 `/remote/remote/...` 拼错路径；
  - 兼容桌面 `wb_mobile` 工具的 `params`、`packageName`、`recipeId` 字段及免参数自动推导查询动作，并将查价格/查房态等外勤任务直通免质检快执行层级 (`errand_no_qa`)。

---

## v2.6.0 更新了什么？

- **隐身后台副屏引擎**：在 `uid=2000` 权限在线时创建不可见的离屏副屏打开第三方应用查实时信息（不抢占手机主屏幕），支持通用 App 经验配方 (`app-recipes`) 自动沉淀、遇到验证码/登录切小窗请人类顺手处理、遇到支付/密码页面物理冻结点击。
- **微信小程序与内嵌网页深层识别**：升级无障碍扫描开关（含隐藏自定义控件与增强 Web 树）及多屏隔离读写，打通小程序与购物/旅游 App 深层房态价格页面。
- **同 Wi-Fi / 手机热点全无线联动「桌面鲁班」+「🧠 升维交主脑」**：新增一键搜寻同网络或手机热点下的电脑端 [DSH 鲁班工作台 (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)，支持手机零付费 API 无线委托桌面算力、后台接单以及一键剥离免费草稿升维唤醒高智商主脑。

---

## v2.5.0 更新了什么？

- **界面与提示全部说人话**：把“火种、素机净空、快反射、双账本、供血中枢”等内部黑话全部换成直观中文（如 `已授权✓`、`本地秒执行`、`防检测隐身模式`、`内置权限共享`、`一键体检`），并保留「🖥 桌面鲁班」入口与 DSH 鲁班工作台直达链接。
- **高危安全与权限加固**：
  - 修复 Shizuku 兼容服务未校验调用方 UID/包名与默认白名单放行风险；
  - 移除对外暴露的无权限测试广播，关闭 `allowBackup` 防备份泄露本地密钥；
  - 全量加固 Shell 拼接参数转义、Intent URI 校验、`tls` SNI 校验证书以及辅助模型 API Key 跨源隔离；
  - 支付/密码页安全护盾覆盖全部系统窗口（含输入法安全键盘），动作层强制拦截。
- **稳定性与并发修复**：修复无权限递归栈溢出、录音零字节死循环、Android 14/15 悬浮球切换导致麦克风权限丢失、Android 15 全面屏状态栏/键盘遮挡，以及模型超时与静默吞异常问题。
- **自动化单元测试**：新增 JUnit 4 核心单测并在 GitHub Actions 构建正式包前强制执行测试门禁。

---

## 从源码自己编译（给开发者）

> 普通用户不需要自己编译，直接下载 [Releases 里的 `.apk`](https://github.com/WeiQiLuo-DS/ShellMind/releases) 安装就行。

环境要求：JDK 17、Android SDK 35、`gradle` 8.7：

```bash
gradle testDebugUnitTest assembleDebug --stacktrace
```

如需构建正式签名 APK，可通过 Gradle 属性传入自己的 `.jks` 签名证书（仓库中不包含作者个人证书与密钥）。

---

## 版权与开源协议

[MIT License](LICENSE)
