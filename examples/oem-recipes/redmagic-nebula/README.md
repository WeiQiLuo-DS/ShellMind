# 红魔 / 努比亚 / 中兴 Nebula AIOS 外部适配教具

> [!NOTE]
> 本目录为**完全不含任何个人或特定单机隐私信息**的社区开源教具示例。主程序 `app/` 保持全品牌中立；如果你持有红魔 / 努比亚 / 中兴机型，可按需通过「对话学习」或「外置 JSON」无侵入加载这些能力，也可以对照末尾的源码扩展指引自行 Fork 定制原生按钮。
>
> 不同系统版本（MyOS / RedMagic OS / Nebula AIOS）的系统键值与包名可能存在差异，使用前建议先实机验证。

---

## 1. 原厂系统签名 AI 配方 (`oem-recipes/*.json`)

`oem-recipes/` 子目录下提供了 5 份可直接使用的单对象配方文件：

| 文件名 | 目标包名 (`pkg`) | 归一化角色 (`role`) | 能力说明 |
| :--- | :--- | :--- | :--- |
| [`zte-halo-agent.json`](./oem-recipes/zte-halo-agent.json) | `com.zte.halo.app` | `agent_gui` | 魔方智能 / 星云 GUI Agent |
| [`zte-nebula-gravitation.json`](./oem-recipes/zte-nebula-gravitation.json) | `com.zte.nebulagravitation` | `sandbox_hub` | 魔方空间站 (引力中转站) |
| [`zte-aigc-ocr.json`](./oem-recipes/zte-aigc-ocr.json) | `com.zte.aigc` | `screen_ocr` | 魔方识屏 / 融合圈搜 |
| [`zte-nebula-translation.json`](./oem-recipes/zte-nebula-translation.json) | `com.zte.nebulatranslation` | `translate` | 魔方同传 / 会议实时字幕 |
| [`zte-aiengine-npu.json`](./oem-recipes/zte-aiengine-npu.json) | `com.zte.aiengine` | `npu_engine` | 魔方/星云端侧 NPU 引擎 |

### 推送到手机（Debug 构建适用）

```powershell
# 推送 5 份配方至应用私有 files/oem-recipes/ 目录
foreach ($f in Get-ChildItem ".\examples\oem-recipes\redmagic-nebula\oem-recipes\*.json") {
  Get-Content -Raw -Encoding UTF8 $f.FullName |
    adb shell "run-as io.github.shellmind sh -c 'mkdir -p files/oem-recipes && cat > files/oem-recipes/$($f.Name)'"
}
```

推送完成后，打开 ShellMind 切到 **🗂 资产卡** 页点击 **重新扫描**，本机已存在的对应组件即会按配方名称与入口合并显示。

---

## 2. 硬件直控开关与 `<1ms` 快反射路径 (`verified-routes.sample.json`)

常见红魔/努比亚硬件控制对应的公开系统键值与直达组件如下（完整样例见 [`verified-routes.sample.json`](./verified-routes.sample.json)）：

| 功能 | 控制位置 / 路径 (`actionSpec`) | 常见值域 / 备注 |
| :--- | :--- | :--- |
| **充电分离（旁路供电）** | `Settings.Global: charge_separation_switch` | `1`=开启，`0`=关闭；阈值键参考 `charge_separation_threshold` |
| **屏幕刷新率** | `Settings.System: refresh_rate_mode` | `0`=自动，`60`/`90`/`120`/`144`；支持档位可查 `Settings.System: all_refresh_rate` |
| **主动散热风扇** | `Settings.System: fan_state_of_mode` | `1`=开启，`0`=关闭（部分版本同步存在 `Settings.Global: fan_state_of_manual`） |
| **风扇与灯效控制页** | `comp:cn.nubia.fan/cn.nubia.fan.components.GameFanSettingsActivity` | 直接拉起风扇与灯效设置界面 |

### 免电脑推荐用法：让大管家对话实测并自动固化

如果你已在电脑完成一次 `SEED✓` 永久火种授权，**不需要改任何源码，也不用连接电脑**，只需向「💬 大管家」发送类似指令（注意每条 `settings put` 需保持为**不含 `&&` 或 `;` 的单条独立命令**，才能在进程内由 `SEED✓` 直接拦截执行）：

> “帮我执行单条命令 `settings put global charge_separation_switch 1` 测试充电分离；确认生效后调用 `record_asset_route`，把意图键 `开启充电分离` 和路径 `settings put global charge_separation_switch 1` 写入本机资产卡。同时再分别把 `关闭充电分离` -> `settings put global charge_separation_switch 0`、`刷新率144` -> `settings put system refresh_rate_mode 144`、`自动刷新率` -> `settings put system refresh_rate_mode 0` 一起记录。”

记录完成后，`FastNluEngine` 会在本地第 3.5 步以 `<1ms` 自动命中这些口令。

> [!IMPORTANT]
> `FastNluEngine` 匹配规则会先做完整相等判断，当意图键长度 $\ge 3$ 时也会做子串包含匹配。因此建议把“开启/关闭”“高刷/自动”写成明确区分的键名（例如 `开启充电分离`、`关闭充电分离`、`刷新率144`、`自动刷新率`），避免彼此误触发。

---

## 3. 黑红主题配色示例 (`theme-crimson.json`)

[`theme-crimson.json`](./theme-crimson.json) 给出了与 `ThemeManager` 字段完全兼容的极暗黑红配色方案，你可以直接对大管家说：

> “请把主题更新为：bg `#08090C`、surface `#11131A`、card `#151822`、userCard `#261016`、border `#282C3A`、accent `#FF1E3C`、cornerRadiusDp `12`。”

---

## 4. 源码二开扩展参考（Fork 教具）

如果你希望在自己的 Fork 分支里把它做成**桌面硬按钮**或**带 `[↩ 撤回]` 快照的内置 AC 自动机词条**，可按以下 3 处位置快速扩展：

1. **在 `AndroidManifest.xml` `<queries>` 中声明需直查的私有包**（Android 11+ 包可见性）：
   - 按需加入 `<package android:name="com.zte.halo.app" />`、`<package android:name="cn.nubia.fan" />`、`<package android:name="cn.zte.chargeseparation" />`。
2. **在 `FastNluEngine.java` 中增加原生 AC 词条与 `StateSnapshotManager` 快照**：
   - 在 `SYNONYM_DICT` 添加同义词簇（如 `CHARGE_SEP` / `FAN`），在 `tryExecuteLocal()` 中先调用 `StateSnapshotManager.snapshotGlobalSetting(ctx, "charge_separation_switch", "充电分离")` 再调用 `PrivilegeSeedManager.putGlobal(...)`，即可支持操作后一键 `[↩ 撤回]`。
3. **在 `MainActivity.renderConsoleTab()` 中添加原生快捷按钮**：
   - 使用 `addFlexBtn(row, "⚡ 开启充电分离", "#1B2E25", "#4ADE80", v -> runQuickLocal("开启充电分离"));` 即可把高频命令放到 **🎛 控制台** 面板中。
