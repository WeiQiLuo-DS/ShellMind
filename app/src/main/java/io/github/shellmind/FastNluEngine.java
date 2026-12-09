package io.github.shellmind;

import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.provider.AlarmClock;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 端侧 <1ms 脊髓快反射引擎 (Aho-Corasick 多模自动机 + 正则时空槽位提取 + 状态机直连执行)：
 * 无需加载百兆大模型、0 云端网络请求、0 幻觉，单次扫描 <1ms 命中高频日常手机与系统控制指令，
 * 并自动压入 StateSnapshotManager 支持 0.1s [↩ 撤回]。
 */
public class FastNluEngine {

    public static class FastResult {
        public final boolean matched;
        public final String badge;
        public final String summary;
        public final long elapsedMicros;

        public FastResult(boolean matched, String badge, String summary, long elapsedMicros) {
            this.matched = matched;
            this.badge = badge;
            this.summary = summary;
            this.elapsedMicros = elapsedMicros;
        }

        public static FastResult miss() {
            return new FastResult(false, "", "", 0);
        }
    }

    private static class AcNode {
        final Map<Character, AcNode> next = new HashMap<>();
        AcNode fail;
        final List<String> outputs = new ArrayList<>();
    }

    private static volatile AcNode automatonRoot;
    private static volatile Map<String, String> dynamicRouteCache;
    private static volatile List<String[]> dynamicShortcutCache;

    public static synchronized void invalidateAutomaton() {
        automatonRoot = null;
        dynamicRouteCache = null;
        dynamicShortcutCache = null;
    }

    private static final String[][] SYNONYM_DICT = {
            {"ACT_ON", "打开", "开启", "启动", "开一下", "启用", "切到", "切换"},
            {"ACT_OFF", "关闭", "关掉", "关上", "停用", "退出", "取消", "解除"},
            {"UNDO", "撤回", "撤销", "恢复刚才", "取消刚才", "回滚", "undo"},
            {"DOCTOR", "体检", "自检", "一键体检", "6缝体检", "健康检查", "doctor"},
            {"SHIELD", "防检测", "隐身模式", "防检测隐身", "隐藏模式", "游戏隐藏", "素机净空", "净空护盾", "游戏护盾", "素机模式", "防风控净空"},
            {"RESTORE_DEV", "恢复开发者", "找回开发者", "开启开发者", "打开开发者", "恢复调试", "恢复usb调试", "开启usb调试", "打开usb调试", "退出隐身"},
            {"TORCH", "手电筒", "闪光灯", "手电"},
            {"BRIGHTNESS", "亮度", "屏幕亮度", "调亮", "调暗", "亮一点", "暗一点"},
            {"VOLUME", "音量", "声音", "媒体音量", "静音", "大声点", "小声点"},
            {"DND", "勿扰模式", "勿扰", "免打扰"},
            {"ALARM", "闹钟", "叫我起床", "定个闹钟"},
            {"TIMER", "倒计时", "计时器"},
            {"ALIPAY_SCAN", "扫一扫", "支付宝扫码", "打开扫码"},
            {"ALIPAY_PAY", "付款码", "支付码", "收付款"},
            {"ALIPAY_BUS", "乘车码", "地铁码", "公交码"},
            {"POCKET_NOTE", "记住取件码", "记一下取件码", "记入跑腿账本", "记一下待办", "记个备忘", "记个待办"}
    };

    private static final Pattern NUM_PATTERN = Pattern.compile("(\\d{1,3})");
    private static final Pattern ALARM_TIME_PATTERN = Pattern.compile("(\\d{1,2})\\s*(?:点|:|：)\\s*(半|\\d{1,2})?");
    private static final Pattern TIMER_MIN_SEC_PATTERN = Pattern.compile("(\\d{1,3})\\s*(小时|分钟|分|秒)");
    private static final Pattern SEARCH_PORTAL_PATTERN = Pattern.compile(
            "^(?:打开|跳到)(淘宝|京东|美团|B站|哔哩哔哩|高德|高德地图)(?:并|上|里)?(?:搜索|搜一下|搜|导航去|导航到|去)(.+)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final String[] BYPASS_CUES = {
            "为什么", "怎么", "如何", "哪个", "吗", "呢", "是什么", "能不能",
            "多少钱", "价格", "房价", "房态", "券后", "比价", "对比", "推荐",
            "查一下", "查查", "后台", "攻略",
            "查", "搜", "找", "看", "哪家"
    };

    private static final String[] LONG_TERM_PREF_CUES = {
            "以后", "永远", "记住我", "我不喜欢", "我喜欢"
    };

    static boolean shouldBypassLocalReflex(String rawText) {
        if (rawText == null) return true;
        String text = rawText.trim();
        if (text.isEmpty() || text.length() > 72) return true;
        if (text.contains("?") || text.contains("？")) return true;
        String low = text.toLowerCase(Locale.ROOT);
        if (low.contains("http://") || low.contains("https://")) return true;
        if (text.contains("然后") || text.contains("接着") || text.contains("顺便") || text.contains("发给")) {
            return true;
        }
        Matcher portalM = SEARCH_PORTAL_PATTERN.matcher(text);
        String cueTarget = text;
        if (portalM.matches()) {
            String queryPart = portalM.group(2);
            cueTarget = queryPart != null ? queryPart.trim() : "";
        }
        for (String cue : BYPASS_CUES) {
            if (cueTarget.contains(cue)) return true;
        }
        return false;
    }

    static boolean isLongTermPreferenceStatement(String text) {
        if (text == null || text.isEmpty()) return false;
        for (String cue : LONG_TERM_PREF_CUES) {
            if (text.contains(cue)) return true;
        }
        return false;
    }

    static boolean isLearnedRouteMatch(String cleanLow, String routeKey) {
        if (cleanLow == null || routeKey == null) return false;
        String kl = routeKey.trim().toLowerCase(Locale.ROOT);
        if (kl.isEmpty()) return false;
        return cleanLow.equals(kl)
                || cleanLow.equals("打开" + kl)
                || cleanLow.equals("开启" + kl)
                || cleanLow.equals("关闭" + kl)
                || cleanLow.equals("启动" + kl);
    }

    static boolean isStaticShortcutMatch(String rawText, String normInput, String appLow, String scLow) {
        if (normInput == null || scLow == null || scLow.isEmpty()) return false;
        if (normInput.equals(scLow)) return true;
        if (appLow != null && !appLow.isEmpty()) {
            if (normInput.equals(appLow + scLow) || normInput.equals(appLow + "的" + scLow)) {
                return true;
            }
        }
        boolean explicitOpen = rawText != null
                && (rawText.startsWith("打开") || rawText.startsWith("启动") || rawText.startsWith("跳到"));
        return explicitOpen && scLow.length() >= 3 && normInput.contains(scLow);
    }

    static String[] matchForegroundPortalSearch(String text) {
        if (text == null || shouldBypassLocalReflex(text)) return null;
        Matcher sm = SEARCH_PORTAL_PATTERN.matcher(text.trim());
        if (!sm.find()) return null;
        String appWord = sm.group(1);
        String query = sm.group(2) != null ? sm.group(2).trim() : "";
        if (query.isEmpty()) return null;
        return new String[]{appWord, query};
    }

    static String buildJdSearchUri(String query) {
        try {
            JSONObject params = new JSONObject()
                    .put("category", "jump")
                    .put("des", "search")
                    .put("keyWord", query != null ? query : "");
            return "openapp.jdmobile://virtual?params="
                    + java.net.URLEncoder.encode(params.toString(), "UTF-8").replace("+", "%20");
        } catch (Throwable t) {
            return "openapp.jdmobile://virtual";
        }
    }

    static Map.Entry<String, String> resolveAppMatch(Map<String, String> installed, String targetApp) {
        if (installed == null || targetApp == null || targetApp.trim().isEmpty()) return null;
        String clean = targetApp.trim();
        String cleanLow = clean.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> entry : installed.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(clean)) {
                return entry;
            }
        }
        if (clean.length() >= 2) {
            for (Map.Entry<String, String> entry : installed.entrySet()) {
                if (entry.getKey() != null && entry.getKey().toLowerCase(Locale.ROOT).contains(cleanLow)) {
                    return entry;
                }
            }
        }
        return null;
    }

    private static synchronized AcNode ensureAutomaton() {
        if (automatonRoot != null) return automatonRoot;
        AcNode root = new AcNode();
        for (String[] row : SYNONYM_DICT) {
            String tag = row[0];
            for (int i = 1; i < row.length; i++) {
                String word = row[i].toLowerCase(Locale.ROOT);
                AcNode cur = root;
                for (int c = 0; c < word.length(); c++) {
                    cur = cur.next.computeIfAbsent(word.charAt(c), k -> new AcNode());
                }
                cur.outputs.add(tag);
            }
        }
        Queue<AcNode> q = new ArrayDeque<>();
        for (AcNode child : root.next.values()) {
            child.fail = root;
            q.add(child);
        }
        while (!q.isEmpty()) {
            AcNode u = q.poll();
            for (Map.Entry<Character, AcNode> entry : u.next.entrySet()) {
                char ch = entry.getKey();
                AcNode v = entry.getValue();
                AcNode f = u.fail;
                while (f != null && !f.next.containsKey(ch)) {
                    f = f.fail;
                }
                v.fail = (f == null) ? root : f.next.get(ch);
                v.outputs.addAll(v.fail.outputs);
                q.add(v);
            }
        }
        automatonRoot = root;
        return root;
    }

    public static Set<String> scanTags(String text) {
        Set<String> hits = new LinkedHashSet<>();
        if (text == null || text.isEmpty()) return hits;
        AcNode root = ensureAutomaton();
        AcNode cur = root;
        String lower = text.toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            while (cur != root && !cur.next.containsKey(ch)) {
                cur = cur.fail;
            }
            cur = cur.next.getOrDefault(ch, root);
            if (!cur.outputs.isEmpty()) {
                hits.addAll(cur.outputs);
            }
        }
        return hits;
    }

    public static FastResult tryExecuteLocal(Context ctx, String rawInput) {
        if (ctx == null || rawInput == null || !ConfigManager.isPartEnabled(ctx, "fast-nlu-assets")) {
            return FastResult.miss();
        }
        String text = rawInput.trim();
        if (shouldBypassLocalReflex(text)) {
            return FastResult.miss();
        }

        long t0 = System.nanoTime();
        Set<String> tags = scanTags(text);
        boolean wantOff = tags.contains("ACT_OFF") || text.startsWith("关");
        boolean wantOn = tags.contains("ACT_ON") || (!wantOff);

        try {
            // 1. 一键撤回
            if (tags.contains("UNDO") && text.length() <= 10) {
                String msg = StateSnapshotManager.undoLast(ctx);
                return done(t0, "↩ 本地秒撤回", msg);
            }

            // 2. 一键体检
            if (tags.contains("DOCTOR") && text.length() <= 14) {
                ShellMindDoctor.DoctorReport rep = ShellMindDoctor.runAll(ctx);
                return done(t0, "🩺 体检 " + rep.passCount + "/6", rep.toMarkdown());
            }

            // 3. 防检测隐身模式
            if (tags.contains("RESTORE_DEV") || (tags.contains("SHIELD") && wantOff)) {
                String msg = PrivilegeSeedManager.exitCleanShieldMode(ctx, true);
                return done(t0, "🔓 已退出防检测隐身模式", msg);
            }
            if (tags.contains("SHIELD")) {
                String msg = PrivilegeSeedManager.enterCleanShieldMode(ctx, false);
                return done(t0, "🛡 已进入防检测隐身模式", msg);
            }

            // 3.5 已学会的快捷操作闭环（仅精确或带动作前缀的完整匹配，禁止宽松 contains 误劫持）
            Map<String, String> learned = getDynamicRouteCache(ctx);
            String cleanLow = text.replaceAll("[。！？，、\\s]+$", "").toLowerCase(Locale.ROOT);
            for (Map.Entry<String, String> e : learned.entrySet()) {
                String k = e.getKey();
                if (isLearnedRouteMatch(cleanLow, k)) {
                    if (DeviceAssetCard.launchActionSpec(ctx, e.getValue())) {
                        FeedbackController.pulseSuccess(ctx);
                        return done(t0, "🧠 已学会的快捷操作 · " + k, "已直接打开 `" + e.getValue() + "`");
                    }
                }
            }

            // 4. 临时备忘快速记账（长期偏好交由 AI 写入 USER.md）
            if (!isLongTermPreferenceStatement(text)
                    && (tags.contains("POCKET_NOTE") || text.startsWith("记住取件码")
                    || text.startsWith("记一下") || text.startsWith("记个"))) {
                String body = text.replaceFirst("^(记住取件码|记一下取件码|记一下待办|记一下|记个备忘|记个待办)[：:\\s]*", "").trim();
                if (!body.isEmpty()) {
                    DualMemoryVault.addPocketItem(ctx, "errand",
                            body.length() > 18 ? body.substring(0, 18) : body, body, 24);
                    FeedbackController.pulseSuccess(ctx);
                    return done(t0, "📒 已记入临时备忘", "已记下（24h 到期自动清理，不占用长期偏好）：" + body);
                }
            }

            // 5. 手电筒
            if (tags.contains("TORCH")) {
                StateSnapshotManager.setTorchWithSnapshot(ctx, !wantOff && wantOn);
                FeedbackController.pulseSuccess(ctx);
                return done(t0, "🔦 手电筒" + (wantOff ? "已关" : "已开"),
                        "已通过 CameraManager 原生控制闪光灯（可点 ↩ 撤回）");
            }

            // 6. 屏幕亮度
            if (tags.contains("BRIGHTNESS")) {
                StateSnapshotManager.snapshotBrightness(ctx);
                int cur = Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
                int nextVal;
                Matcher m = NUM_PATTERN.matcher(text);
                if (m.find()) {
                    int pct = Math.max(1, Math.min(100, Integer.parseInt(m.group(1))));
                    nextVal = Math.round(pct * 255f / 100f);
                } else if (text.contains("暗") || text.contains("低") || text.contains("小") || text.contains("减") || text.contains("降") || wantOff) {
                    nextVal = Math.max(12, cur - 55);
                } else {
                    nextVal = Math.min(255, cur + 55);
                }
                PrivilegeSeedManager.putSystem(ctx, Settings.System.SCREEN_BRIGHTNESS_MODE, "0");
                PrivilegeSeedManager.putSystem(ctx, Settings.System.SCREEN_BRIGHTNESS, String.valueOf(nextVal));
                int shownPct = Math.round(nextVal * 100f / 255f);
                FeedbackController.pulseSuccess(ctx);
                return done(t0, "☀ 亮度 ➔ " + shownPct + "%", "屏幕亮度已调至 " + shownPct + "%（可点 ↩ 撤回）");
            }

            // 10. 媒体音量与静音
            if (tags.contains("VOLUME")) {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    StateSnapshotManager.snapshotStreamVolume(ctx, AudioManager.STREAM_MUSIC, "媒体音量");
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    int next;
                    if (text.contains("取消静音") || text.contains("解除静音") || text.contains("关闭静音") || text.contains("恢复声音")) {
                        next = Math.max(1, Math.round(max * 0.5f));
                    } else if (text.contains("静音") || wantOff) {
                        next = 0;
                    } else {
                        Matcher m = NUM_PATTERN.matcher(text);
                        if (m.find()) {
                            int pct = Math.max(0, Math.min(100, Integer.parseInt(m.group(1))));
                            next = Math.round(pct * max / 100f);
                        } else if (text.contains("小") || text.contains("低") || text.contains("降") || text.contains("减")) {
                            next = Math.max(0, cur - Math.max(1, max / 6));
                        } else {
                            next = Math.min(max, cur + Math.max(1, max / 6));
                        }
                    }
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0);
                    int pct = Math.round(next * 100f / max);
                    FeedbackController.pulseSuccess(ctx);
                    return done(t0, "🔊 音量 ➔ " + pct + "%", "媒体音量已调至 " + next + "/" + max + "（可点 ↩ 撤回）");
                }
            }

            // 11. 勿扰模式
            if (tags.contains("DND")) {
                StateSnapshotManager.snapshotGlobalSetting(ctx, "zen_mode", "勿扰模式");
                String zen = wantOff ? "0" : "1";
                PrivilegeSeedManager.putGlobal(ctx, "zen_mode", zen);
                NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null && nm.isNotificationPolicyAccessGranted()) {
                    nm.setInterruptionFilter(wantOff
                            ? NotificationManager.INTERRUPTION_FILTER_ALL
                            : NotificationManager.INTERRUPTION_FILTER_PRIORITY);
                }
                FeedbackController.pulseSuccess(ctx);
                return done(t0, "🌙 勿扰" + (wantOff ? "已关" : "已开"), "已静默切换系统勿扰状态（可点 ↩ 撤回）");
            }

            // 12. 静默定闹钟 (P0 EXTRA_SKIP_UI=true)
            if (tags.contains("ALARM")) {
                Matcher tm = ALARM_TIME_PATTERN.matcher(text);
                if (tm.find()) {
                    int hour = Integer.parseInt(tm.group(1));
                    String minPart = tm.group(2);
                    int minute = "半".equals(minPart) ? 30 : (minPart != null ? Integer.parseInt(minPart) : 0);
                    if ((text.contains("下午") || text.contains("晚上") || text.contains("今晚")) && hour < 12) {
                        hour += 12;
                    }
                    if (hour >= 0 && hour <= 23 && minute >= 0 && minute <= 59) {
                        Intent ai = new Intent(AlarmClock.ACTION_SET_ALARM)
                                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                                .putExtra(AlarmClock.EXTRA_MESSAGE, "ShellMind 闹钟")
                                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        ctx.startActivity(ai);
                        FeedbackController.pulseSuccess(ctx);
                        String fmt = String.format(Locale.ROOT, "%02d:%02d", hour, minute);
                        return done(t0, "⏰ 闹钟已定 " + fmt, "已通过 ⚡ 快捷直达设定 " + fmt + " 闹钟（免跳时钟界面）");
                    }
                }
            }

            // 13. 静默倒计时
            if (tags.contains("TIMER")) {
                Matcher mm = TIMER_MIN_SEC_PATTERN.matcher(text);
                if (mm.find()) {
                    int val = Integer.parseInt(mm.group(1));
                    String unit = mm.group(2);
                    int secs = unit.startsWith("小时") ? val * 3600 : (unit.startsWith("分") ? val * 60 : val);
                    Intent ti = new Intent(AlarmClock.ACTION_SET_TIMER)
                            .putExtra(AlarmClock.EXTRA_LENGTH, secs)
                            .putExtra(AlarmClock.EXTRA_MESSAGE, "ShellMind 倒计时")
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(ti);
                    FeedbackController.pulseSuccess(ctx);
                    return done(t0, "⏱ 倒计时 " + val + unit, "已后台启动 " + val + unit + " 倒计时");
                }
            }

            // 14. 支付宝高频快捷直达（扫一扫 / 付款码 / 乘车码）
            if (tags.contains("ALIPAY_SCAN")) {
                if (DeviceAssetCard.launchUriPortal(ctx, "alipays://platformapi/startapp?appId=10000007")) {
                    FeedbackController.pulseSuccess(ctx);
                    return done(t0, "📷 直达支付宝扫一扫", "已跳过开屏 ⚡ 快捷直达扫码页");
                }
            }
            if (tags.contains("ALIPAY_PAY")) {
                if (DeviceAssetCard.launchUriPortal(ctx, "alipays://platformapi/startapp?appId=20000056")) {
                    FeedbackController.pulseSuccess(ctx);
                    return done(t0, "💳 直达支付宝付款码", "已跳过开屏 ⚡ 快捷直达付款码");
                }
            }
            if (tags.contains("ALIPAY_BUS")) {
                if (DeviceAssetCard.launchUriPortal(ctx, "alipays://platformapi/startapp?appId=200011235")) {
                    FeedbackController.pulseSuccess(ctx);
                    return done(t0, "🚇 直达支付宝乘车码", "已跳过开屏 ⚡ 快捷直达乘车码");
                }
            }

            // 15. 跨应用深链带词直搜（仅当机主明确以“打开/跳到”发起前台直达时）
            if (ConfigManager.isPartEnabled(ctx, "x-ray-portal")) {
                String[] portal = matchForegroundPortalSearch(text);
                if (portal != null) {
                    String appWord = portal[0];
                    String query = portal[1];
                    String enc = Uri.encode(query);
                    String uri = null;
                    if ("淘宝".equals(appWord)) {
                        uri = "taobao://s.taobao.com/?q=" + enc;
                    } else if ("京东".equals(appWord)) {
                        uri = buildJdSearchUri(query);
                    } else if ("美团".equals(appWord)) {
                        uri = "imeituan://www.meituan.com/search?q=" + enc;
                    } else if ("B站".equalsIgnoreCase(appWord) || "哔哩哔哩".equals(appWord)) {
                        uri = "bilibili://search?keyword=" + enc;
                    } else if (appWord.startsWith("高德")) {
                        uri = "androidamap://poi?sourceApplication=shellmind&keywords=" + enc + "&dev=0";
                    }
                    if (uri != null && DeviceAssetCard.launchUriPortal(ctx, uri)) {
                        FeedbackController.pulseSuccess(ctx);
                        return done(t0, "🚀 " + appWord + "直达：「" + query + "」",
                                "已通过资产卡深链跳过开屏直达结果页");
                    }
                }
            }

            // 15.5 X 光静态 shortcuts.xml 捷径直达（在打开应用首页前优先尝试直达内部二级功能）
            if (ConfigManager.isPartEnabled(ctx, "x-ray-portal")) {
                List<String[]> scList = getDynamicShortcutCache(ctx);
                String normInput = text.replaceFirst("^(打开|启动|进入|跳到)", "").trim().toLowerCase(Locale.ROOT);
                for (String[] sc : scList) {
                    String appLabel = sc[0];
                    String scLabel = sc[1];
                    String actionSpec = sc[2];
                    String appLow = appLabel.toLowerCase(Locale.ROOT);
                    String scLow = scLabel.toLowerCase(Locale.ROOT);
                    boolean match = isStaticShortcutMatch(text, normInput, appLow, scLow);
                    if (match && DeviceAssetCard.launchActionSpec(ctx, actionSpec)) {
                        FeedbackController.pulseSuccess(ctx);
                        return done(t0, "🔍 应用快捷入口 · " + appLabel + "·" + scLabel,
                                "通过 shortcuts.xml 直达内部功能 `" + actionSpec + "`");
                    }
                }
            }

            // 16. 秒开本机任意已安装应用（"打开微信" / "启动设置"）
            if ((text.startsWith("打开") || text.startsWith("启动")) && text.length() <= 16) {
                String targetApp = text.substring(2).trim();
                Map.Entry<String, String> hit = resolveAppMatch(DeviceAssetCard.getInstalledAppMap(ctx), targetApp);
                if (hit != null) {
                    Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(hit.getValue());
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        ctx.startActivity(launch);
                        FeedbackController.pulseSuccess(ctx);
                        return done(t0, "🚀 已打开 " + hit.getKey(), "已直接启动 `" + hit.getValue() + "`");
                    }
                }
            }
        } catch (Throwable ignored) {}

        return FastResult.miss();
    }

    private static synchronized Map<String, String> getDynamicRouteCache(Context ctx) {
        if (dynamicRouteCache != null) return dynamicRouteCache;
        Map<String, String> map = new HashMap<>();
        try {
            JSONObject root = DeviceAssetCard.ensureLoaded(ctx);
            JSONObject routes = root.optJSONObject("verifiedRoutes");
            if (routes != null) {
                JSONArray names = routes.names();
                if (names != null) {
                    for (int i = 0; i < names.length(); i++) {
                        String key = names.optString(i, "").trim();
                        JSONObject item = routes.optJSONObject(key);
                        if (!key.isEmpty() && item != null) {
                            String spec = item.optString("actionSpec", "").trim();
                            if (!spec.isEmpty()) map.put(key, spec);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        dynamicRouteCache = map;
        return map;
    }

    private static synchronized List<String[]> getDynamicShortcutCache(Context ctx) {
        if (dynamicShortcutCache != null) return dynamicShortcutCache;
        List<String[]> list = new ArrayList<>();
        try {
            JSONObject root = DeviceAssetCard.ensureLoaded(ctx);
            JSONArray sc = root.optJSONArray("staticShortcuts");
            if (sc != null) {
                for (int i = 0; i < sc.length(); i++) {
                    JSONObject item = sc.optJSONObject(i);
                    if (item == null) continue;
                    String appLabel = item.optString("appLabel", "").trim();
                    String label = item.optString("label", "").trim();
                    String spec = item.optString("actionSpec", "").trim();
                    if (!label.isEmpty() && !spec.isEmpty()) {
                        list.add(new String[]{appLabel, label, spec});
                    }
                }
            }
        } catch (Throwable ignored) {}
        dynamicShortcutCache = list;
        return list;
    }

    private static FastResult done(long startNano, String badge, String detail) {
        long micros = Math.max(1, (System.nanoTime() - startNano) / 1000L);
        return new FastResult(true, badge, detail + " · `" + micros + "μs`", micros);
    }
}
