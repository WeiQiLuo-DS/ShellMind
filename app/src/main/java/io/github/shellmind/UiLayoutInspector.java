package io.github.shellmind;

import android.app.Activity;
import android.os.Looper;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 零视觉 Token 本机 UI 几何排版自检器 (UiLayoutInspector v2.4)：
 * 直接遍历当前前台 Activity 的 View 树，对比控件可用净高度/净宽度与文字实测高度/宽度，
 * 吐出结构化 CLIPPED_Y / CLIPPED_X 诊断清单，供纯文本大模型无需看图也能精确定位控件裁切问题。
 */
public class UiLayoutInspector {

    private static volatile WeakReference<Activity> fgActivityRef = new WeakReference<>(null);

    public static void registerForeground(Activity activity) {
        fgActivityRef = new WeakReference<>(activity);
    }

    public static void clearForeground(Activity activity) {
        Activity cur = fgActivityRef.get();
        if (cur == activity) {
            fgActivityRef = new WeakReference<>(null);
        }
    }

    public static Activity getForegroundActivity() {
        Activity cur = fgActivityRef.get();
        if (cur == null || cur.isFinishing() || cur.isDestroyed()) return null;
        return cur;
    }

    public static JSONObject inspectCurrentActivityJson(Activity explicitActivity) {
        final Activity target = explicitActivity != null ? explicitActivity : getForegroundActivity();
        final JSONObject result = new JSONObject();
        if (target == null || target.getWindow() == null) {
            try {
                result.put("error", "当前无活跃的前台 ShellMind Activity 窗口");
                result.put("checkedViews", 0);
                result.put("clippedCount", 0);
                result.put("issues", new JSONArray());
            } catch (Throwable ignored) {}
            return result;
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            collectOnUiThread(target, result);
            return result;
        }

        final CountDownLatch latch = new CountDownLatch(1);
        target.runOnUiThread(() -> {
            try {
                collectOnUiThread(target, result);
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(1500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {}
        return result;
    }

    private static void collectOnUiThread(Activity activity, JSONObject out) {
        try {
            View decor = activity.getWindow().getDecorView();
            View content = decor.findViewById(android.R.id.content);
            View root = content != null ? content : decor;

            JSONArray issues = new JSONArray();
            int[] stats = new int[1]; // checkedViews
            traverseView(root, stats, issues);

            out.put("windowSize", decor.getWidth() + "x" + decor.getHeight());
            out.put("checkedViews", stats[0]);
            out.put("clippedCount", issues.length());
            out.put("issues", issues);
        } catch (Throwable e) {
            try {
                out.put("error", e.getMessage());
            } catch (Throwable ignored) {}
        }
    }

    private static void traverseView(View v, int[] stats, JSONArray issues) {
        if (v == null || v.getVisibility() != View.VISIBLE) return;
        int w = v.getWidth();
        int h = v.getHeight();
        if (w <= 0 || h <= 0) return;

        if (v instanceof TextView) {
            TextView tv = (TextView) v;
            CharSequence cs = tv.getText();
            String txt = cs != null ? cs.toString().trim() : "";
            if (!txt.isEmpty()) {
                stats[0]++;
                int padTop = tv.getCompoundPaddingTop();
                int padBot = tv.getCompoundPaddingBottom();
                int padLeft = tv.getCompoundPaddingLeft();
                int padRight = tv.getCompoundPaddingRight();

                int availH = h - padTop - padBot;
                Layout layout = tv.getLayout();
                int textH = layout != null
                        ? layout.getHeight()
                        : Math.round(tv.getPaint().getFontSpacing());

                if (textH > availH + 2) {
                    pushIssue(issues, "CLIPPED_Y", v, txt, w, h, padTop, padBot, availH, textH);
                }

                if (tv.getLineCount() == 1 && tv.getEllipsize() == null) {
                    int availW = w - padLeft - padRight;
                    float textW = tv.getPaint().measureText(txt);
                    if (textW > availW + 4) {
                        pushIssue(issues, "CLIPPED_X", v, txt, w, h, padTop, padBot, availW, Math.round(textW));
                    }
                }
            }
        }

        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                traverseView(vg.getChildAt(i), stats, issues);
            }
        }
    }

    private static void pushIssue(
            JSONArray issues,
            String kind,
            View v,
            String text,
            int w,
            int h,
            int padTop,
            int padBot,
            int availPx,
            int needPx
    ) {
        try {
            String snippet = text.length() > 28 ? text.substring(0, 28) + "…" : text;
            issues.put(new JSONObject()
                    .put("type", kind)
                    .put("viewClass", v.getClass().getSimpleName())
                    .put("text", snippet)
                    .put("widthPx", w)
                    .put("heightPx", h)
                    .put("padTopPx", padTop)
                    .put("padBottomPx", padBot)
                    .put("availPx", availPx)
                    .put("neededPx", needPx));
        } catch (Throwable ignored) {}
    }
}
