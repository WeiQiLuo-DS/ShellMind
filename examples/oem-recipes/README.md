# ShellMind 社区机型适配配方（教具示例）

为了保持 `app/` 核心代码**零单一厂商硬编码**、全安卓机型通用，`ShellMind` 将不同品牌/机型的私有开关与系统 AI 组件扩展统一剥离至外部配方体系。本目录用于存放**不含任何个人或本机隐私信息**的社区适配教具，可直接作为各品牌机型二次定制与贡献 PR 的参考模板。

> [!TIP]
> **纯小白不用自己改 JSON！**  
> 如果你只是刚装好 ShellMind（随身外骨骼）（首次使用可先看 [纯小白避坑指南](../../docs/BEGINNER_GUIDE_ZH.md)），完全不需要看懂下面的文件结构：只要先在手机端配好任一大模型（或连上电脑端 [DSH 外骨骼工作台（dsh-exoskeleton）](https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton)），直接把你查到的机型开关或需求发给「💬 AI 助手」，让它先帮你测试一次并自动记住就行。

---

## 一、两种免重编外部扩展机制

### 1. 原厂系统 AI 配方：`files/oem-recipes/*.json`

`DeviceAssetCard.mergeExternalOemRecipes()` 在功能清单扫描或重扫时，会自动读取应用私有目录 `files/oem-recipes/` 下所有**不以下划线 `_` 开头**的 `.json` 文件（每个文件为一个 JSON 对象）：

```json
{
  "enabled": true,
  "pkg": "com.example.oem.assistant",
  "role": "agent_gui",
  "name": "示例厂商系统助手",
  "capability": "原厂系统签名跨应用智能体与自动化能力",
  "directEntry": "com.example.oem.assistant/.AgentActivity",
  "privilegedEntry": ""
}
```

- **`role` 支持的归一化角色**：
  - `agent_gui`：跨应用特权代操作 / 原厂 GUI Agent
  - `sandbox_hub`：跨沙箱图文文件中转站
  - `screen_ocr`：底层免弹窗识屏 / 圈搜
  - `translate`：系统内录同传 / 实时字幕
  - `npu_engine`：端侧 NPU 大模型推理底座
- 只有当本机真实安装了对应 `pkg` 时，ShellMind 才会将该配方合并进本机功能清单 (`oemAiMatrix`) 供 AI 调度。

### 2. 本地秒执行捷径：`verifiedRoutes`

`DeviceAssetCard` 与 `FastNluEngine` 支持把已验证成功的指令与执行载荷存入 `files/device-assets.json` 的 `verifiedRoutes` 字段中；一旦写入，下次直接说出对应口令即可 **不联网本地秒执行**。

`actionSpec` 支持以下几种原生载荷格式：

| 前缀 / 语法 | 执行路径 (`PrivilegeExecutor` / `XRayPortalScanner`) | 示例 |
| :--- | :--- | :--- |
| `settings get/put global\|secure\|system <key> <val>` | 若已授予 `WRITE_SECURE_SETTINGS` 永久授权，进程内直走 `ContentResolver` 执行（**单条命令，不可含 `&&` / `;` / `\|`**） | `settings put global charge_separation_switch 1` |
| `comp:<pkg>/<activity>` | 直接拉起指定组件页（可附带 `\|act:<ACTION>`） | `comp:cn.nubia.fan/cn.nubia.fan.components.GameFanSettingsActivity` |
| `pkg:<pkg>` | 通过 Launcher Intent 启动目标应用 | `pkg:com.android.settings` |
| `intent:...` | 解析并拉起标准 Android Intent URI | `intent:#Intent;...;end` |
| `<scheme>://...` | `ACTION_VIEW` 深链直达 | `alipays://platformapi/startapp?appId=10000007` |
| `oem:<role>:<payload>` | 按能力角色路由至动态探测到的系统 AI | `oem:agent_gui:打开蓝牙` |

> [!TIP]
> 在手机端无需手工编辑 `device-assets.json`，只要在对话里对 AI 助手说一次某条真实可用的 `settings` 命令或组件路径，并让它调用 `record_asset_route` 记下关键词，即可永久本地秒执行。

---

## 二、如何自己动手探测其他机型的私有开关？（通用方法论）

无论是小米、OPPO、vivo、荣耀、三星还是各品牌游戏手机，都可以用同一套步骤找出自己的私有系统开关并做成配方：

1. 通过 ADB 或大管家 `run_shell` 在切换系统控制中心开关**前**导出一次设置快照：

```bash
adb shell settings list global > before_global.txt
adb shell settings list system > before_system.txt
```

2. 在手机系统设置或控制中心手动切换一次目标开关（如旁路充电、高刷、性能模式、风扇等）。
3. 再导出一次设置快照并做 diff：

```bash
adb shell settings list global > after_global.txt
adb shell settings list system > after_system.txt
diff -u before_global.txt after_global.txt
diff -u before_system.txt after_system.txt
```

4. 确认变更的 `<namespace>`（`global`/`system`/`secure`）、`<key>` 与值域后，在手机上实测 `settings put <namespace> <key> <val>` 是否生效，再让大管家通过 `record_asset_route` 固化为你的本地快反射指令。

---

## 三、已收录教具示例

- [**`redmagic-nebula/`**](./redmagic-nebula/README.md)：红魔 / 努比亚 / 中兴 Nebula AIOS 外部适配配方与二开参考教具（包含 5 份 OEM AI 配方、硬件开关 `verifiedRoutes` 样例、主题配色及源码扩展示例）。
