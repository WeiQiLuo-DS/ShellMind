package io.github.shellmind;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 脉冲幽灵语义感知服务：
 * 1. 平时保持关闭（0 驻留），仅在 PrivilegeSeedManager.withAccessibilityPulse 期间瞬时挂载；
 * 2. 10ms 抽取精简语义控件树（坐标/文本/ID/可点击态），并识别收银台/密码键盘触发物理工具收束；
 * 3. 支持节点点击、文本注入、剪贴板粘贴、手势点击/滑动（联动 OverlayHudManager 目标光环）；
 * 4. 监听物理「音量下键」作为自动化执行期硬件急停断路器，并支持 L3 原厂助手字幕捕获。
 */
public class ShellMindAccessibilityService extends AccessibilityService {

    private static volatile ShellMindAccessibilityService instance;
    private static volatile CountDownLatch connectLatch = new CountDownLatch(1);
    private static volatile String lastForegroundPackage = "";
    private static volatile boolean lastScreenSensitive = false;
    private static volatile String latestAssistantSubtitle = "";

    private static final String[] SENSITIVE_KEYWORDS = {
            "支付密码", "输入密码", "安全键盘", "确认付款", "立即支付", "收银台",
            "指纹验证", "面容验证", "银行卡密码", "交易密码", "验证码输入"
    };

    public static void prepareConnectLatch() {
        if (instance == null) {
            connectLatch = new CountDownLatch(1);
        }
    }

    public static ShellMindAccessibilityService getActiveInstance() {
        return instance;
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
            if (StockAssistantScaffold.isKnownAssistantPackage(this, pkg)) {
                List<CharSequence> texts = event.getText();
                if (texts != null && !texts.isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    for (CharSequence c : texts) {
                        if (c != null && c.length() > 0) {
                            if (sb.length() > 0) sb.append(' ');
                            sb.append(c);
                        }
                    }
                    if (sb.length() > 0) {
                        latestAssistantSubtitle = sb.toString().trim();
                    }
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

    public String scanSensitiveAcrossAllWindows() {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows != null && !windows.isEmpty()) {
            for (AccessibilityWindowInfo win : windows) {
                if (win == null) continue;
                AccessibilityNodeInfo wRoot = win.getRoot();
                if (wRoot == null) continue;
                String wPkg = wRoot.getPackageName() != null ? wRoot.getPackageName().toString() : "";
                if (!wPkg.isEmpty() && !"io.github.shellmind".equals(wPkg) && ConfigManager.isPackageBlacklisted(this, wPkg)) {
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
        for (String kw : SENSITIVE_KEYWORDS) {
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
        if (scanSensitiveAcrossAllWindows() != null) return false;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || targetText == null || targetText.isEmpty()) return false;
        List<AccessibilityNodeInfo> matches = root.findAccessibilityNodeInfosByText(targetText);
        if (matches == null || matches.isEmpty()) return false;

        for (AccessibilityNodeInfo m : matches) {
            if (m == null || !m.isVisibleToUser() || m.isPassword()) continue;
            Rect r = new Rect();
            m.getBoundsInScreen(r);
            AccessibilityNodeInfo clickable = m;
            int depth = 0;
            while (clickable != null && !clickable.isClickable() && depth < 5) {
                clickable = clickable.getParent();
                depth++;
            }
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
        if (x <= 0 || y <= 0 || scanSensitiveAcrossAllWindows() != null) return false;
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
}
