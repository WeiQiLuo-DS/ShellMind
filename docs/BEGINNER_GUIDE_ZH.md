# 纯小白指南：怎么把 ShellMind 装到手机并用起来？

这份指南写给**从来没用过 GitHub、也不会写代码**的普通安卓手机用户。全程用大白话讲清楚，照着点就行。

---

## 第 1 步：在手机上下载并安装（不要下错成源码！）

1. 用手机浏览器打开项目主页：<https://github.com/WeiQiLuo-DS/ShellMind>
2. **千万不要点绿色 `Code -> Download ZIP`！**
   - `Download ZIP` 下回来的是开发源码，点不开也装不上手机。
3. **正确做法**：在页面右侧（手机竖屏通常要往下划一点，或者点页面导航）找到 **`Releases`**（正式发布版），点最新一条版本，在最下面的 **`Assets`** 列表里找到 **`ShellMind-v2.6.1.apk`** 点一下下载。
4. 下载完成后在通知栏或「文件管理 -> Download」里点开这个 `.apk` 文件安装（若系统提示“允许来自此来源的应用”，点一次允许即可）。

> 💡 **以后更新怎么装？**  
> 直接下新版本 `.apk` **覆盖安装**就行，**千万不要先卸载**！卸载会把你存好的 API Key、备忘和电脑授权记录全部清掉。

---

## 第 2 步：初次打开，选一种方式连上 AI

打开桌面的 **ShellMind** 图标，先看新手向导：

- **方式 A（手机独立使用）**：选你手头有的模型（支持 Google Gemini、火山方舟豆包、DeepSeek、硅基流动、通义千问等），点「免费 Gemini Key」或粘贴你的 API Key。密钥**只保存在你的手机本地**，不会传给别人。
- **方式 B（联动电脑端「桌面鲁班」，可省掉手机配 Key）**：如果你电脑上装了开源的 **[DSH 鲁班工作台 (`dsh-luban`)](https://github.com/WeiQiLuo-DS/dsh-luban)**，可以在 app 顶部的 **「🖥 桌面鲁班」** 标签页填好电脑局域网地址和 Token（或一键粘贴配对信息），就能在手机上远程查看电脑任务进度、拍板确认、发控制指令。

> 哪怕暂时不配任何 AI 模型，**「打开手电筒」「打开勿扰」「调亮屏幕」「防检测隐身模式」「一键体检」** 这些常用本地功能照样可以 0 延迟秒执行。

---

## 第 3 步（可选）：用电脑授一次权，解锁全部高级控制

不连电脑也能用基础对话和本地功能；如果想让 ShellMind **自动读取/点击屏幕、自动清理调试痕迹、长期保持高级控制权**，只要借用电脑插线做**一次**授权（约 1 分钟，**后续拔掉数据线、重启手机都一直有效**）：

1. 在手机「设置 -> 关于手机」里连续点击「版本号」7 次，打开「开发者选项」。
2. 进「开发者选项」，打开 **「USB 调试」**（部分手机如果是小米/红米，顺手把下面的「USB 调试（安全设置）」也打开）。
3. 用数据线连电脑，手机弹框选「传输文件」并在弹窗点「始终允许这台电脑调试」。
4. 电脑打开命令行（或直接把 [AI 自动装机剧本](../AI_SETUP.md) 交给电脑 AI 助手让它帮你跑），执行下面几行一次授权命令：

```bash
adb shell pm grant io.github.shellmind android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant io.github.shellmind android.permission.DUMP
adb shell pm grant io.github.shellmind android.permission.PACKAGE_USAGE_STATS
adb shell appops set io.github.shellmind SYSTEM_ALERT_WINDOW allow
adb shell settings put secure enabled_notification_listeners io.github.shellmind/io.github.shellmind.ShellMindNotificationService
```

完成后打开 ShellMind，点顶部右下「🩺 体检与开关 -> 重新体检」，看到通过项亮绿灯，就可以放心拔掉数据线了！

---

## 常见问题快答

1. **玩游戏或打开银行 App 前担心被检测到调试/无障碍怎么办？**  
   在「🎛 快捷开关」里点一下 **「🛡 防检测隐身模式」**（或者把它添加到手机下拉控制中心开关里），0.1 秒自动把无障碍和无线调试全部关掉；而我们前面授过的权限不会丢失。
2. **以前装过原版 Shizuku，还要留着吗？**  
   如果你只是为了日常控制，用上面的 ADB 一次授权后就可以卸掉原版 Shizuku；需要给其他第三方玩机软件提供 Shizuku 权限时，再在「🎛 快捷开关」里打开 **「内置权限共享」** 就行。
3. **不想每次从桌面找图标打开，怎么最快说话？**  
   点右上角「悬浮球」挂到屏幕侧边，平时几乎不挡视线，想用时点一下就能直接说话或打字，不用时缩回边缘，长按关闭键 0.6 秒才彻底退出，不易误触。
