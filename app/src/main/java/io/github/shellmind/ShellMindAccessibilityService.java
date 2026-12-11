package io.github.shellmind;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.util.SparseArray;
import android.view.Display;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 脉冲幽灵语义感知服务：
 * 1. 平时保持关闭（0 驻留），仅在 PrivilegeSeedManager.withAccessibilityPulse 期间瞬时挂载；
 * 2. 10ms 抽取精简语义控件树（坐标/文本/ID/可点击态），并识别收银台/密码键盘触发物理工具收束；
 * 3. 支持节点点击、文本注入、剪贴板粘贴、手势点击/滑动（联动 OverlayHudManager 目标光环）；
 * 4. 监听物理「音量下键」作为自动化执行期硬件急停断路器，并支持 L3 原厂助手闭环监督与回复回读。
 */
public class ShellMindAccessibilityService extends AccessibilityService {

    private static volatile ShellMindAccessibilityService instance;
    private static volatile CountDownLatch connectLatch = new CountDownLatch(1);
    private static volatile String lastForegroundPackage = "";
    private static volatile boolean lastScreenSensitive = false;
    private static volatile String latestAssistantSubtitle = "";

    private static final Object ASSISTANT_SUPERVISION_LOCK = new Object();
    private static volatile String supervisionTargetPackage = "";
    private static volatile String supervisionSentQuery = "";
    private static volatile String observedAssistantReply = "";
    private static volatile String observedAssistantPackage = "";
    private static volatile long assistantObservationSeq = 0L;

    private static final String[] TRANSIENT_ASSISTANT_PROMPTS = {
            "正在听", "请说话", "聆听中", "思考中", "正在思考", "点击说话", "按住说话",
            "正在聆听", "长按说话"
    };

    // Only true PIN/password/biometric payment modals block reading UI nodes
    private static final String[] PIN_ENTRY_KEYWORDS = {
            "支付密码", "输入密码", "交易密码", "银行卡密码", "安全键盘", "指纹验证", "面容验证"
    };

    // Action-level click red-line: blocks clicking confirm/pay buttons, never blocks reading/scrolling/back
    private static final String[] PAYMENT_CONFIRM_BUTTON_KEYWORDS = {
            "确认付款", "确认支付", "立即付款", "立即支付", "去支付", "免密支付", "开通免密", "立即开通并支付"
    };

    private static final String[] CAPTCHA_OR_LOGIN_KEYWORDS = {
            "拖动滑块", "滑块验证", "人机验证", "安全验证", "图形验证码",
            "请完成验证", "点击验证", "登录过期", "请先登录", "账号密码登录"
    };

    private static final String[] AD_SKIP_TEXT_KEYWORDS = {
            "跳过", "跳过广告", "暂不更新", "以后再说", "残忍拒绝", "关闭广告"
    };

    /** Returns true if text matches any action-level payment confirmation button keyword. */
    public static boolean isPaymentConfirmText(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (String kw : PAYMENT_CONFIRM_BUTTON_KEYWORDS) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    static boolean isCaptchaOrLoginText(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (String ck : CAPTCHA_OR_LOGIN_KEYWORDS) {
            if (text.contains(ck)) {
                return true;
            }
        }
        return false;
    }

    static String classifyGuardState(boolean passwordField, String combinedText) {
        if (passwordField) {
            return "payment_blocked";
        }
        if (combinedText == null || combinedText.isEmpty()) {
            return "normal";
        }
        for (String kw : PIN_ENTRY_KEYWORDS) {
            if (combinedText.contains(kw)) {
                return "payment_blocked";
            }
        }
        return "normal";
    }

    static boolean isAdSkipCandidate(String text, String desc, String shortId, boolean clickable) {
        String t = text != null ? text.trim() : "";
        String d = desc != null ? desc.trim() : "";
        String lowT = t.toLowerCase(java.util.Locale.ROOT);
        String lowD = d.toLowerCase(java.util.Locale.ROOT);
        for (String kw : AD_SKIP_TEXT_KEYWORDS) {
            if (t.contains(kw) || d.contains(kw)) return true;
        }
        if (lowT.equals("skip") || lowT.startsWith("skip ") || lowD.equals("skip") || lowD.startsWith("skip ")) {
            return true;
        }
        if (clickable && ("×".equals(t) || "✕".equals(t) || "关闭".equals(t) || "关闭".equals(d))) {
            return true;
        }
        if (clickable && shortId != null && !shortId.isEmpty()) {
            String lowId = shortId.toLowerCase(java.util.Locale.ROOT);
            if (lowId.matches(".*(^|[_-])(skip|ad_close|iv_close|btn_close|close_ad)([_-]|$).*")) {
                return true;
            }
        }
        return false;
    }

    public static void prepareConnectLatch() {
        if (instance == null) {
            connectLatch = new CountDownLatch(1);
        }
    }

    public static ShellMindAccessibilityService getActiveInstance() {
        return instance;
    }

    public static void markDisablingAndClearInstance() {
        instance = null;
    }

    public static ShellMindAccessibilityService awaitInstance(long timeoutMs) {
        ShellMindAccessibilityService cur = instance;
        if (cur != null) return cur;
        try {
            connectLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {}
        return instance;
    }

    public static String getLastForegroundPackage() {
        return lastForegroundPackage;
    }

    public static boolean isLastScreenSensitive() {
        return lastScreenSensitive;
    }

    public static String getLatestAssistantSubtitle() {
        return latestAssistantSubtitle;
    }

    public static void clearAssistantSubtitle() {
        latestAssistantSubtitle = "";
    }

    public static void resetAssistantSupervision(String targetPackage, String sentQuery) {
        synchronized (ASSISTANT_SUPERVISION_LOCK) {
            supervisionTargetPackage = targetPackage != null ? targetPackage.trim() : "";
            supervisionSentQuery = sentQuery != null ? sentQuery.trim() : "";
            observedAssistantReply = "";
            observedAssistantPackage = "";
            assistantObservationSeq = 0L;
            latestAssistantSubtitle = "";
        }
    }

    public static long getAssistantObservationSeq() {
        synchronized (ASSISTANT_SUPERVISION_LOCK) {
            return assistantObservationSeq;
        }
    }

    public static String getObservedAssistantReply() {
        synchronized (ASSISTANT_SUPERVISION_LOCK) {
            return observedAssistantReply;
        }
    }

    public static String getObservedAssistantPackage() {
        synchronized (ASSISTANT_SUPERVISION_LOCK) {
            return observedAssistantPackage;
        }
    }

    static boolean isTransientAssistantPrompt(String text) {
        if (text == null) return true;
        String clean = text.replaceAll("[\\s\\u00A0]+", " ").trim();
        if (clean.length() < 2) return true;
        String stripped = clean.replaceAll("[。.!！?？~…·•\\s]+$", "").trim();
        if (stripped.length() < 2) return true;
        for (String prompt : TRANSIENT_ASSISTANT_PROMPTS) {
            if (stripped.equals(prompt)) {
                return true;
            }
            if (stripped.length() <= 10 && stripped.contains(prompt)) {
                return true;
            }
        }
        return false;
    }

    static boolean isEchoOfQuery(String candidate, String sentQuery) {
        if (candidate == null || sentQuery == null) return false;
        String normC = normalizeForEchoCheck(candidate);
        String normQ = normalizeForEchoCheck(sentQuery);
        if (normC.isEmpty() || normQ.isEmpty()) return false;
        if (normC.equals(normQ)) return true;
        if (normC.equals("你说" + normQ) || normC.equals("我" + normQ) || normC.equals("问" + normQ)) {
            return true;
        }
        if (normC.length() <= normQ.length() + 6 && (normC.contains(normQ) || normQ.contains(normC))) {
            int minLen = Math.min(normC.length(), normQ.length());
            int maxLen = Math.max(normC.length(), normQ.length());
            return maxLen > 0 && ((double) minLen / maxLen) >= 0.65d;
        }
        return false;
    }

    private static String normalizeForEchoCheck(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\u00A0\"'“”‘’「」『』:：,，。.!！?？~…]+", "")
                .trim();
    }

    static String filterAssistantReplyTexts(List<String> rawCandidates, String sentQuery) {
        if (rawCandidates == null || rawCandidates.isEmpty()) return "";
        Set<String> kept = new LinkedHashSet<>();
        for (String raw : rawCandidates) {
            if (raw == null || raw.isEmpty()) continue;
            for (String piece : raw.split("\\r?\\n")) {
                String clean = piece.replaceAll("[\\s\\u00A0]+", " ").trim();
                if (clean.length() < 2) continue;
                if (clean.matches("^[\\p{Punct}\\s·•×✕…]+$")) continue;
                if (isTransientAssistantPrompt(clean)) continue;
                if (isEchoOfQuery(clean, sentQuery)) continue;
                kept.add(clean);
            }
        }
        if (kept.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String line : kept) {
            if (sb.length() + line.length() + 1 > 1200) break;
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
        }
        return sb.toString();
    }

    static String observeAssistantCandidates(String pkg, List<String> rawCandidates) {
        if (rawCandidates == null || rawCandidates.isEmpty()) {
            return getObservedAssistantReply();
        }
        synchronized (ASSISTANT_SUPERVISION_LOCK) {
            String filtered = filterAssistantReplyTexts(rawCandidates, supervisionSentQuery);
            if (!filtered.isEmpty() && !filtered.equals(observedAssistantReply)) {
                observedAssistantReply = filtered;
                observedAssistantPackage = pkg != null ? pkg : "";
                latestAssistantSubtitle = filtered;
                assistantObservationSeq++;
            }
            return observedAssistantReply;
        }
    }

    private boolean isTrackedAssistantPackage(String pkg) {
        if (pkg == null || pkg.isEmpty() || "io.github.shellmind".equals(pkg)) {
            return false;
        }
        String target = supervisionTargetPackage;
        if (!target.isEmpty() && target.equals(pkg)) {
            return true;
        }
        return StockAssistantScaffold.isKnownAssistantPackage(this, pkg);
    }

    private static void collectVisibleNodeTexts(AccessibilityNodeInfo node, List<String> out, int[] budget) {
        if (node == null || budget[0] <= 0) return;
        budget[0]--;
        if (!node.isVisibleToUser()) return;
        CharSequence t = node.getText();
        if (t != null && t.length() > 0) {
            out.add(t.toString());
        }
        CharSequence d = node.getContentDescription();
        if (d != null && d.length() > 0) {
            out.add(d.toString());
        }
        int count = node.getChildCount();
        for (int i = 0; i < count && budget[0] > 0; i++) {
            collectVisibleNodeTexts(node.getChild(i), out, budget);
        }
    }

    public String sampleKnownAssistantWindowReply(String targetPkg) {
        String cleanTarget = targetPkg != null ? targetPkg.trim() : "";
        boolean matchedAny = false;
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                for (AccessibilityWindowInfo win : windows) {
                    if (win == null) continue;
                    AccessibilityNodeInfo root = win.getRoot();
                    if (root == null) continue;
                    try { root.refresh(); } catch (Throwable ignored) {}
                    String wPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
                    if (wPkg.isEmpty() || "io.github.shellmind".equals(wPkg)) continue;
                    boolean matchesTarget = (!cleanTarget.isEmpty() && cleanTarget.equals(wPkg))
                            || isTrackedAssistantPackage(wPkg);
                    if (!matchesTarget) continue;
                    matchedAny = true;
                    List<String> candidates = new ArrayList<>();
                    collectVisibleNodeTexts(root, candidates, new int[]{400});
                    observeAssistantCandidates(wPkg, candidates);
                }
            }
            if (!matchedAny) {
                AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
                if (activeRoot != null) {
                    try { activeRoot.refresh(); } catch (Throwable ignored) {}
                    String aPkg = activeRoot.getPackageName() != null ? activeRoot.getPackageName().toString() : "";
                    if (!aPkg.isEmpty() && !"io.github.shellmind".equals(aPkg)
                            && ((!cleanTarget.isEmpty() && cleanTarget.equals(aPkg)) || isTrackedAssistantPackage(aPkg))) {
                        List<String> candidates = new ArrayList<>();
                        collectVisibleNodeTexts(activeRoot, candidates, new int[]{400});
                        observeAssistantCandidates(aPkg, candidates);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return getObservedAssistantReply();
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        CountDownLatch latch = connectLatch;
        if (latch != null) latch.countDown();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        CharSequence pkgCs = event.getPackageName();
        if (pkgCs != null && pkgCs.length() > 0) {
            String pkg = pkgCs.toString();
            if (!"io.github.shellmind".equals(pkg)) {
                lastForegroundPackage = pkg;
            }
            if (isTrackedAssistantPackage(pkg)) {
                List<String> candidates = new ArrayList<>();
                List<CharSequence> texts = event.getText();
                if (texts != null) {
                    for (CharSequence c : texts) {
                        if (c != null && c.length() > 0) {
                            candidates.add(c.toString());
                        }
                    }
                }
                CharSequence desc = event.getContentDescription();
                if (desc != null && desc.length() > 0) {
                    candidates.add(desc.toString());
                }
                AccessibilityNodeInfo source = null;
                try {
                    source = event.getSource();
                    if (source != null) {
                        collectVisibleNodeTexts(source, candidates, new int[]{120});
                    }
                } catch (Throwable ignored) {}
                if (candidates.isEmpty()) {
                    sampleKnownAssistantWindowReply(pkg);
                } else {
                    observeAssistantCandidates(pkg, candidates);
                }
            }
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event != null
                && event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN
                && event.getAction() == KeyEvent.ACTION_DOWN
                && CommandCoordinator.isAgentLoopRunning()) {
            CommandCoordinator.requestEmergencyStop(this, "检测到物理音量下键硬件急停");
            return true; // 仅在自动化循环运行中拦截一次用于急停，平时绝不影响正常调音量
        }
        return super.onKeyEvent(event);
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
    }

    public static class SemanticDump {
        public final String packageName;
        public final boolean sensitive;
        public final String sensitiveReason;
        public final JSONArray nodes;

        public SemanticDump(String packageName, boolean sensitive, String sensitiveReason, JSONArray nodes) {
            this.packageName = packageName;
            this.sensitive = sensitive;
            this.sensitiveReason = sensitiveReason;
            this.nodes = nodes;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("package", packageName);
                o.put("sensitive", sensitive);
                if (sensitive) {
                    o.put("warning", "触发物理安全收束：" + sensitiveReason + "。已禁止自动化点击，请交由用户本人操作。");
                } else {
                    o.put("nodeCount", nodes.length());
                    o.put("nodes", nodes);
                }
            } catch (Exception ignored) {}
            return o;
        }
    }

    public List<AccessibilityWindowInfo> getWindowsForDisplay(int targetDisplayId) {
        if (targetDisplayId >= 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                SparseArray<List<AccessibilityWindowInfo>> byDisplay = getWindowsOnAllDisplays();
                if (byDisplay != null) {
                    List<AccessibilityWindowInfo> list = byDisplay.get(targetDisplayId);
                    if (list != null) return list;
                }
            } catch (Throwable ignored) {}
        }
        if (targetDisplayId <= 0) {
            List<AccessibilityWindowInfo> list = getWindows();
            return list != null ? list : new ArrayList<>();
        }
        return new ArrayList<>();
    }

    public String[] evaluateGuardAcrossDisplay(int targetDisplayId) {
        String[] details = evaluateDisplayGuardDetails(targetDisplayId);
        return new String[]{details[0], details[1]};
    }

    private String[] evaluateDisplayGuardDetails(int targetDisplayId) {
        List<AccessibilityWindowInfo> windows = getWindowsForDisplay(targetDisplayId);
        boolean[] hints = new boolean[]{false, false}; // [0]=hasLoginOrCaptcha, [1]=hasPaymentButton
        if (windows.isEmpty() && targetDisplayId <= 0) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                String pkg = root.getPackageName() != null ? root.getPackageName().toString() : lastForegroundPackage;
                if ("io.github.shellmind".equals(pkg)) {
                    return new String[]{"normal", "", "false", "false"};
                }
                if (!pkg.isEmpty() && ConfigManager.isPackageBlacklisted(this, pkg)) {
                    return new String[]{"payment_blocked", "当前应用位于隐私黑名单 (" + pkg + ")", "false", "false"};
                }
                int[] budget = new int[]{1800};
                String[] res = new String[]{"normal", ""};
                scanNodeForGuard(root, budget, res, hints);
                return new String[]{res[0], res[1], String.valueOf(hints[0]), String.valueOf(hints[1])};
            }
            return new String[]{"normal", "", "false", "false"};
        }
        String[] res = new String[]{"normal", ""};
        for (AccessibilityWindowInfo win : windows) {
            if (win == null) continue;
            AccessibilityNodeInfo wRoot = win.getRoot();
            if (wRoot == null) continue;
            try { wRoot.refresh(); } catch (Throwable ignored) {}
            String wPkg = wRoot.getPackageName() != null ? wRoot.getPackageName().toString() : "";
            if ("io.github.shellmind".equals(wPkg)) continue;
            if (!wPkg.isEmpty() && ConfigManager.isPackageBlacklisted(this, wPkg)) {
                return new String[]{"payment_blocked", "当前窗口属于隐私黑名单应用 (" + wPkg + ")",
                        String.valueOf(hints[0]), String.valueOf(hints[1])};
            }
            int[] budget = new int[]{1800};
            scanNodeForGuard(wRoot, budget, res, hints);
            if ("payment_blocked".equals(res[0])) {
                return new String[]{res[0], res[1], String.valueOf(hints[0]), String.valueOf(hints[1])};
            }
        }
        return new String[]{res[0], res[1], String.valueOf(hints[0]), String.valueOf(hints[1])};
    }

    private void scanNodeForGuard(AccessibilityNodeInfo node, int[] budget, String[] outGuard, boolean[] outHints) {
        if (node == null || budget[0] <= 0) return;
        budget[0]--;
        if (!node.isVisibleToUser()) return;
        String text = node.getText() != null ? node.getText().toString().trim() : "";
        String desc = node.getContentDescription() != null ? node.getContentDescription().toString().trim() : "";
        String combined = (text + " " + desc).trim();
        if (isCaptchaOrLoginText(combined)) {
            outHints[0] = true;
        }
        if (isPaymentConfirmText(text) || isPaymentConfirmText(desc)) {
            outHints[1] = true;
        }
        String cls = classifyGuardState(node.isPassword(), combined);
        if ("payment_blocked".equals(cls)) {
            outGuard[0] = "payment_blocked";
            outGuard[1] = node.isPassword() ? "检测到密码输入框 (isPassword=true)" : ("检测到支付/密码敏感元素: " + combined);
            return;
        }
        int count = node.getChildCount();
        for (int i = 0; i < count && budget[0] > 0; i++) {
            scanNodeForGuard(node.getChild(i), budget, outGuard, outHints);
            if ("payment_blocked".equals(outGuard[0])) return;
        }
    }

    public JSONObject dumpDisplaySnapshotJson(int targetDisplayId, String preferPkg, int maxNodes) {
        JSONObject out = new JSONObject();
        try {
            out.put("displayId", targetDisplayId);
            String[] guard = evaluateDisplayGuardDetails(targetDisplayId);
            String guardState = guard[0];
            String guardReason = guard[1];
            boolean hasLoginOrCaptcha = Boolean.parseBoolean(guard[2]);
            boolean hasPaymentButton = Boolean.parseBoolean(guard[3]);
            out.put("guardState", guardState);
            out.put("loginOrCaptchaHint", hasLoginOrCaptcha);
            out.put("hasPaymentButton", hasPaymentButton);
            if (!guardReason.isEmpty()) out.put("guardReason", guardReason);

            List<AccessibilityWindowInfo> windows = getWindowsForDisplay(targetDisplayId);
            List<AccessibilityNodeInfo> targetRoots = new ArrayList<>();
            String activePkg = "";

            for (AccessibilityWindowInfo win : windows) {
                if (win == null) continue;
                AccessibilityNodeInfo r = win.getRoot();
                if (r == null) continue;
                String pkg = r.getPackageName() != null ? r.getPackageName().toString() : "";
                if ("io.github.shellmind".equals(pkg) && windows.size() > 1) continue;
                if (preferPkg != null && !preferPkg.isEmpty() && !preferPkg.equals(pkg)) continue;
                targetRoots.add(r);
                if (activePkg.isEmpty() && !pkg.isEmpty()) activePkg = pkg;
            }
            if (targetRoots.isEmpty()) {
                for (AccessibilityWindowInfo win : windows) {
                    if (win == null) continue;
                    AccessibilityNodeInfo r = win.getRoot();
                    if (r == null) continue;
                    String pkg = r.getPackageName() != null ? r.getPackageName().toString() : "";
                    if ("io.github.shellmind".equals(pkg) && windows.size() > 1) continue;
                    targetRoots.add(r);
                    if (activePkg.isEmpty() && !pkg.isEmpty()) activePkg = pkg;
                }
            }
            if (targetRoots.isEmpty() && targetDisplayId <= 0) {
                AccessibilityNodeInfo r = getRootInActiveWindow();
                if (r != null) {
                    targetRoots.add(r);
                    if (r.getPackageName() != null) activePkg = r.getPackageName().toString();
                }
            }
            out.put("package", activePkg);

            if ("payment_blocked".equals(guardState)) {
                if (targetDisplayId == Display.DEFAULT_DISPLAY) {
                    lastScreenSensitive = true;
                }
                out.put("adCandidates", new JSONArray());
                out.put("nodeCount", 0);
                out.put("nodes", new JSONArray());
                out.put("warning", "触发支付/密码安全停机：" + guardReason + "，已禁止自动化操作。");
                return out;
            }
            if (targetDisplayId == Display.DEFAULT_DISPLAY) {
                lastScreenSensitive = false;
            }

            List<JSONObject> nodes = new ArrayList<>();
            JSONArray adCandidates = new JSONArray();
            int limit = Math.max(20, Math.min(140, maxNodes));
            int[] visitBudget = new int[]{2000};
            for (AccessibilityNodeInfo r : targetRoots) {
                try { r.refresh(); } catch (Throwable ignored) {}
                traverseDeepNode(r, nodes, adCandidates, limit, visitBudget);
            }
            JSONArray nodesArr = new JSONArray();
            for (JSONObject n : nodes) nodesArr.put(n);
            out.put("adCandidates", adCandidates);
            out.put("nodeCount", nodesArr.length());
            out.put("nodes", nodesArr);
        } catch (Throwable t) {
            try { out.put("error", t.getMessage()); } catch (Throwable ignored) {}
        }
        return out;
    }

    private void traverseDeepNode(
            AccessibilityNodeInfo node,
            List<JSONObject> out,
            JSONArray adCandidates,
            int limit,
            int[] visitBudget
    ) {
        if (node == null || visitBudget[0] <= 0) return;
        visitBudget[0]--;
        if (!node.isVisibleToUser()) return;

        String text = node.getText() != null ? node.getText().toString().trim() : "";
        String desc = node.getContentDescription() != null ? node.getContentDescription().toString().trim() : "";
        boolean clickable = node.isClickable();
        boolean editable = node.isEditable();
        boolean scrollable = node.isScrollable();
        String viewId = node.getViewIdResourceName() != null ? node.getViewIdResourceName() : "";
        int slash = viewId.indexOf(":id/");
        if (slash > 0) viewId = viewId.substring(slash + 4);

        Rect rect = new Rect();
        node.getBoundsInScreen(rect);

        if ((clickable || editable || !text.isEmpty() || !desc.isEmpty())
                && rect.width() > 2 && rect.height() > 2) {
            try {
                if (adCandidates.length() < 8 && isAdSkipCandidate(text, desc, viewId, clickable)) {
                    JSONObject ad = new JSONObject();
                    if (!text.isEmpty()) ad.put("text", text);
                    if (!desc.isEmpty()) ad.put("desc", desc);
                    if (!viewId.isEmpty()) ad.put("id", viewId);
                    ad.put("cx", rect.centerX());
                    ad.put("cy", rect.centerY());
                    adCandidates.put(ad);
                }
                if (out.size() < limit) {
                    JSONObject item = new JSONObject();
                    if (!text.isEmpty()) item.put("text", text.length() > 60 ? text.substring(0, 60) : text);
                    if (!desc.isEmpty() && !desc.equals(text)) item.put("desc", desc.length() > 40 ? desc.substring(0, 40) : desc);
                    if (!viewId.isEmpty()) item.put("id", viewId);
                    if (clickable) item.put("click", true);
                    if (editable) item.put("edit", true);
                    if (scrollable) item.put("scroll", true);
                    item.put("cx", rect.centerX());
                    item.put("cy", rect.centerY());
                    item.put("bounds", rect.left + "," + rect.top + "," + rect.right + "," + rect.bottom);
                    out.add(item);
                }
            } catch (Exception ignored) {}
        }

        int count = node.getChildCount();
        for (int i = 0; i < count && visitBudget[0] > 0; i++) {
            traverseDeepNode(node.getChild(i), out, adCandidates, limit, visitBudget);
        }
    }

    /**
     * Action-level click red-line check: returns true if (x, y) on displayId lands on a visible
     * payment confirmation button (or "提交订单" when "免密" is present in the same window).
     */
    public boolean isPointOnPaymentConfirmButton(int displayId, int x, int y) {
        if (x < 0 || y < 0) return false;
        List<AccessibilityWindowInfo> windows = getWindowsForDisplay(displayId);
        if (windows.isEmpty() && displayId <= 0) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            String pkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
            if ("io.github.shellmind".equals(pkg)) return false;
            boolean hasNoPin = windowContainsVisibleText(root, "免密", new int[]{1200});
            return nodeAtPointIsPaymentConfirm(root, x, y, hasNoPin, new int[]{1500});
        }
        for (AccessibilityWindowInfo win : windows) {
            if (win == null) continue;
            AccessibilityNodeInfo wRoot = win.getRoot();
            if (wRoot == null) continue;
            String wPkg = wRoot.getPackageName() != null ? wRoot.getPackageName().toString() : "";
            if ("io.github.shellmind".equals(wPkg)) continue;
            boolean hasNoPin = windowContainsVisibleText(wRoot, "免密", new int[]{1200});
            if (nodeAtPointIsPaymentConfirm(wRoot, x, y, hasNoPin, new int[]{1500})) {
                return true;
            }
        }
        return false;
    }

    private static boolean windowContainsVisibleText(AccessibilityNodeInfo node, String needle, int[] budget) {
        if (node == null || budget[0] <= 0) return false;
        budget[0]--;
        if (!node.isVisibleToUser()) return false;
        CharSequence t = node.getText();
        if (t != null && t.toString().contains(needle)) return true;
        CharSequence d = node.getContentDescription();
        if (d != null && d.toString().contains(needle)) return true;
        int count = node.getChildCount();
        for (int i = 0; i < count && budget[0] > 0; i++) {
            if (windowContainsVisibleText(node.getChild(i), needle, budget)) return true;
        }
        return false;
    }

    private static boolean isNodePaymentConfirm(AccessibilityNodeInfo node, boolean windowHasNoPin) {
        if (node == null) return false;
        String text = node.getText() != null ? node.getText().toString().trim() : "";
        String desc = node.getContentDescription() != null ? node.getContentDescription().toString().trim() : "";
        if (isPaymentConfirmText(text) || isPaymentConfirmText(desc)) {
            return true;
        }
        return windowHasNoPin && (text.contains("提交订单") || desc.contains("提交订单"));
    }

    private static boolean subtreeHasPaymentConfirm(AccessibilityNodeInfo node, boolean windowHasNoPin, int[] budget) {
        if (node == null || budget[0] <= 0 || !node.isVisibleToUser()) return false;
        budget[0]--;
        if (isNodePaymentConfirm(node, windowHasNoPin)) return true;
        int count = node.getChildCount();
        for (int i = 0; i < count && budget[0] > 0; i++) {
            if (subtreeHasPaymentConfirm(node.getChild(i), windowHasNoPin, budget)) return true;
        }
        return false;
    }

    private static boolean nodeAtPointIsPaymentConfirm(
            AccessibilityNodeInfo node, int x, int y, boolean windowHasNoPin, int[] budget
    ) {
        if (node == null || budget[0] <= 0 || !node.isVisibleToUser()) return false;
        budget[0]--;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (bounds.width() > 0 && bounds.height() > 0) {
            Rect hitRect = new Rect(bounds);
            hitRect.inset(-6, -6);
            if (hitRect.contains(x, y)) {
                if (isNodePaymentConfirm(node, windowHasNoPin)) {
                    return true;
                }
                if (node.isClickable() && bounds.height() <= 400
                        && subtreeHasPaymentConfirm(node, windowHasNoPin, new int[]{32})) {
                    return true;
                }
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count && budget[0] > 0; i++) {
            if (nodeAtPointIsPaymentConfirm(node.getChild(i), x, y, windowHasNoPin, budget)) {
                return true;
            }
        }
        return false;
    }

    public boolean clickNodeByTextOnDisplay(int targetDisplayId, String targetText) {
        if (targetText == null || targetText.trim().isEmpty() || isPaymentConfirmText(targetText)) {
            return false;
        }
        String[] guard = evaluateGuardAcrossDisplay(targetDisplayId);
        if (!"normal".equals(guard[0])) return false;

        List<AccessibilityWindowInfo> windows = getWindowsForDisplay(targetDisplayId);
        for (AccessibilityWindowInfo win : windows) {
            if (win == null) continue;
            AccessibilityNodeInfo root = win.getRoot();
            if (root == null) continue;
            String wPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
            if ("io.github.shellmind".equals(wPkg)) continue;
            boolean hasNoPin = windowContainsVisibleText(root, "免密", new int[]{1200});
            if (hasNoPin && targetText.contains("提交订单")) continue;
            List<AccessibilityNodeInfo> matches = root.findAccessibilityNodeInfosByText(targetText);
            if (matches == null) continue;
            for (AccessibilityNodeInfo m : matches) {
                if (m == null || !m.isVisibleToUser() || m.isPassword()) continue;
                if (isNodePaymentConfirm(m, hasNoPin)) continue;
                Rect mRect = new Rect();
                m.getBoundsInScreen(mRect);
                if (mRect.width() > 0 && mRect.height() > 0
                        && isPointOnPaymentConfirmButton(targetDisplayId, mRect.centerX(), mRect.centerY())) {
                    continue;
                }
                AccessibilityNodeInfo clickable = m;
                int depth = 0;
                while (clickable != null && !clickable.isClickable() && depth < 5) {
                    clickable = clickable.getParent();
                    depth++;
                }
                Rect cRect = new Rect();
                if (clickable != null) {
                    clickable.getBoundsInScreen(cRect);
                }
                if (clickable != null && clickable.isClickable() && !clickable.isPassword()
                        && !isNodePaymentConfirm(clickable, hasNoPin)) {
                    if (cRect.width() > 0 && cRect.height() > 0
                            && isPointOnPaymentConfirmButton(targetDisplayId, cRect.centerX(), cRect.centerY())) {
                        continue;
                    }
                    if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
                }
                Rect tapRect = (mRect.width() > 0 && mRect.height() > 0) ? mRect : cRect;
                if (tapRect.width() > 0 && tapRect.height() > 0
                        && !isPointOnPaymentConfirmButton(targetDisplayId, tapRect.centerX(), tapRect.centerY())) {
                    if (dispatchTapOnDisplay(targetDisplayId, tapRect.centerX(), tapRect.centerY())) {
                        return true;
                    }
                }
            }
        }
        return targetDisplayId <= 0 && clickNodeByText(targetText, "界面操作");
    }

    public boolean inputTextOnDisplay(int targetDisplayId, String text) {
        if (text == null) return false;
        String[] guard = evaluateGuardAcrossDisplay(targetDisplayId);
        if (!"normal".equals(guard[0])) return false;

        List<AccessibilityWindowInfo> windows = getWindowsForDisplay(targetDisplayId);
        for (AccessibilityWindowInfo win : windows) {
            if (win == null) continue;
            AccessibilityNodeInfo root = win.getRoot();
            if (root == null) continue;
            String wPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
            if ("io.github.shellmind".equals(wPkg)) continue;
            AccessibilityNodeInfo target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (target == null || !target.isEditable()) target = findFirstEditable(root);
            if (target != null && !target.isPassword()) {
                Rect r = new Rect();
                target.getBoundsInScreen(r);
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true;
                if (r.width() > 0 && r.height() > 0
                        && dispatchTapOnDisplay(targetDisplayId, r.centerX(), r.centerY())) {
                    try { Thread.sleep(120); } catch (InterruptedException ignored) {}
                    target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                    if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true;
                }
            }
        }
        return targetDisplayId <= 0 && inputTextIntoEditable(text);
    }

    public String scanSensitiveAcrossAllWindows() {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows != null && !windows.isEmpty()) {
            for (AccessibilityWindowInfo win : windows) {
                if (win == null) continue;
                AccessibilityNodeInfo wRoot = win.getRoot();
                if (wRoot == null) continue;
                String wPkg = wRoot.getPackageName() != null ? wRoot.getPackageName().toString() : "";
                // Skip ShellMind's own UI / floating HUD windows so it never locks itself
                if ("io.github.shellmind".equals(wPkg)) {
                    continue;
                }
                if (!wPkg.isEmpty() && ConfigManager.isPackageBlacklisted(this, wPkg)) {
                    lastScreenSensitive = true;
                    return "当前窗口属于隐私黑名单应用 (" + wPkg + ")";
                }
                int[] budget = new int[]{1500};
                String hit = scanNodeForSensitive(wRoot, budget);
                if (hit != null) {
                    lastScreenSensitive = true;
                    return hit;
                }
            }
            lastScreenSensitive = false;
            return null;
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            lastScreenSensitive = false;
            return null;
        }
        String pkg = root.getPackageName() != null ? root.getPackageName().toString() : lastForegroundPackage;
        if ("io.github.shellmind".equals(pkg)) {
            lastScreenSensitive = false;
            return null;
        }
        if (!pkg.isEmpty() && ConfigManager.isPackageBlacklisted(this, pkg)) {
            lastScreenSensitive = true;
            return "当前应用位于隐私黑名单 (" + pkg + ")";
        }
        int[] budget = new int[]{1500};
        String hit = scanNodeForSensitive(root, budget);
        lastScreenSensitive = (hit != null);
        return hit;
    }

    private String scanNodeForSensitive(AccessibilityNodeInfo node, int[] budget) {
        if (node == null || budget[0] <= 0) return null;
        budget[0]--;
        if (!node.isVisibleToUser()) return null;
        if (node.isPassword()) {
            return "检测到密码输入框 (isPassword=true)";
        }
        String text = node.getText() != null ? node.getText().toString().trim() : "";
        String desc = node.getContentDescription() != null ? node.getContentDescription().toString().trim() : "";
        String combined = text + " " + desc;
        for (String kw : PIN_ENTRY_KEYWORDS) {
            if (combined.contains(kw)) {
                return "检测到支付/密码敏感元素「" + kw + "」";
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count && budget[0] > 0; i++) {
            String hit = scanNodeForSensitive(node.getChild(i), budget);
            if (hit != null) return hit;
        }
        return null;
    }

    public SemanticDump dumpSemanticTree(int maxNodes) {
        String sensitiveReason = scanSensitiveAcrossAllWindows();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return new SemanticDump(lastForegroundPackage, sensitiveReason != null,
                    sensitiveReason != null ? sensitiveReason : "", new JSONArray());
        }
        String pkg = root.getPackageName() != null ? root.getPackageName().toString() : lastForegroundPackage;
        lastForegroundPackage = pkg;

        if (sensitiveReason != null) {
            lastScreenSensitive = true;
            return new SemanticDump(pkg, true, sensitiveReason, new JSONArray());
        }

        List<JSONObject> collected = new ArrayList<>();
        traverseNode(root, collected, Math.max(15, Math.min(120, maxNodes)));

        lastScreenSensitive = false;
        JSONArray arr = new JSONArray();
        for (JSONObject item : collected) arr.put(item);
        return new SemanticDump(pkg, false, "", arr);
    }

    private void traverseNode(
            AccessibilityNodeInfo node,
            List<JSONObject> out,
            int limit
    ) {
        if (node == null || out.size() >= limit) return;
        if (!node.isVisibleToUser()) return;

        String text = node.getText() != null ? node.getText().toString().trim() : "";
        String desc = node.getContentDescription() != null ? node.getContentDescription().toString().trim() : "";
        boolean clickable = node.isClickable();
        boolean editable = node.isEditable();
        boolean scrollable = node.isScrollable();
        String viewId = node.getViewIdResourceName() != null ? node.getViewIdResourceName() : "";
        int slash = viewId.indexOf(":id/");
        if (slash > 0) viewId = viewId.substring(slash + 4);

        Rect rect = new Rect();
        node.getBoundsInScreen(rect);

        if ((clickable || editable || !text.isEmpty() || !desc.isEmpty())
                && rect.width() > 2 && rect.height() > 2) {
            try {
                JSONObject item = new JSONObject();
                if (!text.isEmpty()) item.put("text", text.length() > 60 ? text.substring(0, 60) : text);
                if (!desc.isEmpty() && !desc.equals(text)) item.put("desc", desc.length() > 40 ? desc.substring(0, 40) : desc);
                if (!viewId.isEmpty()) item.put("id", viewId);
                if (clickable) item.put("click", true);
                if (editable) item.put("edit", true);
                if (scrollable) item.put("scroll", true);
                item.put("cx", rect.centerX());
                item.put("cy", rect.centerY());
                item.put("bounds", rect.left + "," + rect.top + "," + rect.right + "," + rect.bottom);
                out.add(item);
            } catch (Exception ignored) {}
        }

        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            traverseNode(node.getChild(i), out, limit);
            if (out.size() >= limit) return;
        }
    }

    public boolean clickNodeByText(String targetText, String stepLabel) {
        if (isPaymentConfirmText(targetText) || scanSensitiveAcrossAllWindows() != null) return false;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || targetText == null || targetText.isEmpty()) return false;
        boolean hasNoPin = windowContainsVisibleText(root, "免密", new int[]{1200});
        if (hasNoPin && targetText.contains("提交订单")) return false;
        List<AccessibilityNodeInfo> matches = root.findAccessibilityNodeInfosByText(targetText);
        if (matches == null || matches.isEmpty()) return false;

        for (AccessibilityNodeInfo m : matches) {
            if (m == null || !m.isVisibleToUser() || m.isPassword()) continue;
            if (isNodePaymentConfirm(m, hasNoPin)) continue;
            Rect r = new Rect();
            m.getBoundsInScreen(r);
            AccessibilityNodeInfo clickable = m;
            int depth = 0;
            while (clickable != null && !clickable.isClickable() && depth < 5) {
                clickable = clickable.getParent();
                depth++;
            }
            if (clickable != null && isNodePaymentConfirm(clickable, hasNoPin)) continue;
            if (clickable != null && clickable.isClickable() && !clickable.isPassword()) {
                OverlayHudManager.showTargetHalo(this, r, "点击「" + targetText + "」", stepLabel);
                return clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            if (r.width() > 0 && r.height() > 0) {
                return dispatchTap(r.centerX(), r.centerY(), r, "点击「" + targetText + "」", stepLabel);
            }
        }
        return false;
    }

    public boolean inputTextIntoEditable(String text) {
        if (scanSensitiveAcrossAllWindows() != null) return false;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (target == null || !target.isEditable()) {
            target = findFirstEditable(root);
        }
        if (target != null && !target.isPassword()) {
            Rect r = new Rect();
            target.getBoundsInScreen(r);
            OverlayHudManager.showTargetHalo(this, r, "填入文本", text.length() > 16 ? text.substring(0, 16) + "…" : text);
            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        }
        return false;
    }

    public boolean pasteIntoFocusedNode() {
        if (scanSensitiveAcrossAllWindows() != null) return false;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (target == null || !target.isEditable()) {
            target = findFirstEditable(root);
        }
        if (target != null && !target.isPassword()) {
            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            return target.performAction(AccessibilityNodeInfo.ACTION_PASTE);
        }
        return false;
    }

    private AccessibilityNodeInfo findFirstEditable(AccessibilityNodeInfo node) {
        if (node == null || !node.isVisibleToUser()) return null;
        if (node.isEditable() && !node.isPassword()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo hit = findFirstEditable(node.getChild(i));
            if (hit != null) return hit;
        }
        return null;
    }

    /**
     * 跨输入法通用适配 (搜狗/百度/微信输入法等)：
     * 在 TYPE_INPUT_METHOD 软键盘窗口内毫秒级定位「语音输入 / 麦克风」按钮并自动触发直听，同时缓存坐标供下次秒点。
     */
    public boolean autoTriggerImeVoiceButton() {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows != null) {
            String[] voiceLabels = {"语音输入", "语音", "麦克风", "长按说话", "点击说话", "Voice input", "Voice"};
            for (AccessibilityWindowInfo win : windows) {
                if (win == null || win.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
                AccessibilityNodeInfo root = win.getRoot();
                if (root == null) continue;
                AccessibilityNodeInfo hit = findVoiceNodeInIme(root, voiceLabels);
                if (hit != null) {
                    Rect r = new Rect();
                    hit.getBoundsInScreen(r);
                    if (r.centerX() > 0 && r.centerY() > 0) {
                        ConfigManager.prefs(this).edit()
                                .putInt("learned_ime_mic_x", r.centerX())
                                .putInt("learned_ime_mic_y", r.centerY())
                                .apply();
                    }
                    if (hit.isClickable() && hit.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true;
                    }
                    AccessibilityNodeInfo p = hit.getParent();
                    if (p != null && p.isClickable() && p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true;
                    }
                    if (r.width() > 0 && r.height() > 0) {
                        return dispatchTap(r.centerX(), r.centerY(), r, "开启输入法语音", "");
                    }
                }
            }
        }
        int savedX = ConfigManager.prefs(this).getInt("learned_ime_mic_x", -1);
        int savedY = ConfigManager.prefs(this).getInt("learned_ime_mic_y", -1);
        if (savedX > 0 && savedY > 0) {
            return dispatchTap(savedX, savedY, null, "开启输入法语音", "");
        }
        return false;
    }

    private AccessibilityNodeInfo findVoiceNodeInIme(AccessibilityNodeInfo node, String[] labels) {
        if (node == null || !node.isVisibleToUser()) return null;
        String txt = node.getText() != null ? node.getText().toString() : "";
        String desc = node.getContentDescription() != null ? node.getContentDescription().toString() : "";
        String vid = node.getViewIdResourceName() != null ? node.getViewIdResourceName().toLowerCase() : "";
        for (String kw : labels) {
            if (desc.contains(kw) || txt.equals(kw)) return node;
        }
        if (vid.contains("voice") || vid.contains("speech") || vid.contains("mic")) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo c = findVoiceNodeInIme(node.getChild(i), labels);
            if (c != null) return c;
        }
        return null;
    }

    public boolean dispatchTap(int x, int y, Rect targetBounds, String title, String subtitle) {
        if (x <= 0 || y <= 0 || scanSensitiveAcrossAllWindows() != null
                || isPointOnPaymentConfirmButton(Display.DEFAULT_DISPLAY, x, y)) return false;
        Rect haloRect = (targetBounds != null && targetBounds.width() > 0)
                ? targetBounds : new Rect(x - 36, y - 36, x + 36, y + 36);
        OverlayHudManager.showTargetHalo(this, haloRect, title, subtitle);

        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, 55);
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] ok = new boolean[]{false};
        boolean accepted = dispatchGesture(new GestureDescription.Builder().addStroke(stroke).build(),
                new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gestureDescription) {
                        ok[0] = true;
                        latch.countDown();
                    }
                    @Override
                    public void onCancelled(GestureDescription gestureDescription) {
                        latch.countDown();
                    }
                }, null);
        if (!accepted) return false;
        try { latch.await(800, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        return ok[0];
    }

    public boolean dispatchSwipe(int x1, int y1, int x2, int y2, long durationMs) {
        if (scanSensitiveAcrossAllWindows() != null) return false;
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, Math.max(120, durationMs));
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] ok = new boolean[]{false};
        boolean accepted = dispatchGesture(new GestureDescription.Builder().addStroke(stroke).build(),
                new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gestureDescription) {
                        ok[0] = true;
                        latch.countDown();
                    }
                    @Override
                    public void onCancelled(GestureDescription gestureDescription) {
                        latch.countDown();
                    }
                }, null);
        if (!accepted) return false;
        try { latch.await(durationMs + 600, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        return ok[0];
    }

    public boolean dispatchTapOnDisplay(int displayId, int x, int y) {
        if (x < 0 || y < 0) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && displayId > 0) return false;
        String[] guard = evaluateGuardAcrossDisplay(displayId);
        if (!"normal".equals(guard[0])) return false;
        if (isPointOnPaymentConfirmButton(displayId, x, y)) return false;

        if (displayId == Display.DEFAULT_DISPLAY) {
            OverlayHudManager.showTargetHalo(this, new Rect(x - 36, y - 36, x + 36, y + 36), "点击目标", "");
        }

        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, 55);
        GestureDescription.Builder builder = new GestureDescription.Builder().addStroke(stroke);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && displayId >= 0) {
            builder.setDisplayId(displayId);
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] ok = new boolean[]{false};
        boolean accepted = dispatchGesture(builder.build(),
                new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gestureDescription) {
                        ok[0] = true;
                        latch.countDown();
                    }
                    @Override
                    public void onCancelled(GestureDescription gestureDescription) {
                        latch.countDown();
                    }
                }, null);
        if (!accepted) return false;
        try { latch.await(800, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        return ok[0];
    }

    public boolean dispatchSwipeOnDisplay(int displayId, int x1, int y1, int x2, int y2, long durationMs) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && displayId > 0) return false;
        String[] guard = evaluateGuardAcrossDisplay(displayId);
        if (!"normal".equals(guard[0])) return false;

        long clampedMs = Math.max(120, durationMs);
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, clampedMs);
        GestureDescription.Builder builder = new GestureDescription.Builder().addStroke(stroke);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && displayId >= 0) {
            builder.setDisplayId(displayId);
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] ok = new boolean[]{false};
        boolean accepted = dispatchGesture(builder.build(),
                new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gestureDescription) {
                        ok[0] = true;
                        latch.countDown();
                    }
                    @Override
                    public void onCancelled(GestureDescription gestureDescription) {
                        latch.countDown();
                    }
                }, null);
        if (!accepted) return false;
        try { latch.await(clampedMs + 600, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        return ok[0];
    }
}
