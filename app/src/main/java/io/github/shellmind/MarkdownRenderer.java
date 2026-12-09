package io.github.shellmind;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 轻量零依赖原生 Markdown 渲染器：
 * 支持代码块（带语言标签与一键复制）、标题（# / ## / ###）、无序/有序列表、引用块、粗体、斜体与行内代码。
 */
public class MarkdownRenderer {

    public static void renderInto(
            Context ctx,
            LinearLayout container,
            String rawMarkdown,
            ThemeManager theme,
            float baseTextSp,
            String defaultTextHex
    ) {
        container.removeAllViews();
        if (rawMarkdown == null || rawMarkdown.isEmpty()) return;

        float density = ctx.getResources().getDisplayMetrics().density;
        float scaledSp = baseTextSp * theme.fontScale;
        int defaultColor = ThemeManager.parseColorSafe(defaultTextHex, Color.parseColor("#F3F4F6"));

        String normalized = rawMarkdown.replace("\r\n", "\n");
        String[] lines = normalized.split("\n", -1);

        boolean inCodeBlock = false;
        String codeLang = "";
        StringBuilder codeBuf = new StringBuilder();
        StringBuilder proseBuf = new StringBuilder();

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                if (!inCodeBlock) {
                    flushProse(ctx, container, proseBuf, theme, scaledSp, defaultColor, density);
                    inCodeBlock = true;
                    codeLang = trimmed.substring(3).trim();
                    codeBuf.setLength(0);
                } else {
                    addCodeBlockView(ctx, container, codeLang, codeBuf.toString(), theme, scaledSp, density);
                    inCodeBlock = false;
                    codeLang = "";
                    codeBuf.setLength(0);
                }
            } else if (inCodeBlock) {
                if (codeBuf.length() > 0) codeBuf.append('\n');
                codeBuf.append(line);
            } else {
                if (proseBuf.length() > 0) proseBuf.append('\n');
                proseBuf.append(line);
            }
        }

        if (inCodeBlock) {
            addCodeBlockView(ctx, container, codeLang, codeBuf.toString(), theme, scaledSp, density);
        } else {
            flushProse(ctx, container, proseBuf, theme, scaledSp, defaultColor, density);
        }
    }

    private static void flushProse(
            Context ctx,
            LinearLayout container,
            StringBuilder proseBuf,
            ThemeManager theme,
            float scaledSp,
            int defaultColor,
            float density
    ) {
        String text = proseBuf.toString().trim();
        proseBuf.setLength(0);
        if (text.isEmpty()) return;

        String[] lines = text.split("\n");
        SpannableStringBuilder ssb = new SpannableStringBuilder();

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();

            if (trimmed.equals("---") || trimmed.equals("***")) {
                if (ssb.length() > 0) {
                    addSelectableTextView(ctx, container, ssb, scaledSp, defaultColor, density);
                    ssb = new SpannableStringBuilder();
                }
                View hr = new View(ctx);
                hr.setBackgroundColor(ThemeManager.parseColorSafe(theme.border, Color.parseColor("#282C3A")));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(density)));
                int vMargin = Math.round(6 * density);
                lp.setMargins(0, vMargin, 0, vMargin);
                hr.setLayoutParams(lp);
                container.addView(hr);
                continue;
            }

            if (trimmed.startsWith("> ")) {
                if (ssb.length() > 0) {
                    addSelectableTextView(ctx, container, ssb, scaledSp, defaultColor, density);
                    ssb = new SpannableStringBuilder();
                }
                addQuoteView(ctx, container, trimmed.substring(2), theme, scaledSp, density);
                continue;
            }

            if (ssb.length() > 0) ssb.append('\n');

            if (trimmed.startsWith("### ")) {
                appendHeading(ssb, trimmed.substring(4), 1.06f, "#FFFFFF", theme);
            } else if (trimmed.startsWith("## ")) {
                appendHeading(ssb, trimmed.substring(3), 1.14f, "#FFFFFF", theme);
            } else if (trimmed.startsWith("# ")) {
                appendHeading(ssb, trimmed.substring(2), 1.22f, theme.accent, theme);
            } else if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                int bulletStart = ssb.length();
                ssb.append("  • ");
                ssb.setSpan(new ForegroundColorSpan(ThemeManager.parseColorSafe(theme.accent, Color.RED)),
                        bulletStart, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new StyleSpan(Typeface.BOLD),
                        bulletStart, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                appendInline(ssb, trimmed.substring(2), theme);
            } else if (trimmed.matches("^\\d+\\.\\s+.*")) {
                int dotIdx = trimmed.indexOf('.');
                int numStart = ssb.length();
                ssb.append("  ").append(trimmed, 0, dotIdx + 1).append(' ');
                ssb.setSpan(new ForegroundColorSpan(Color.parseColor("#38BDF8")),
                        numStart, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new StyleSpan(Typeface.BOLD),
                        numStart, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                appendInline(ssb, trimmed.substring(dotIdx + 1).trim(), theme);
            } else {
                appendInline(ssb, line, theme);
            }
        }

        if (ssb.length() > 0) {
            addSelectableTextView(ctx, container, ssb, scaledSp, defaultColor, density);
        }
    }

    private static void appendHeading(SpannableStringBuilder ssb, String content, float scale, String colorHex, ThemeManager theme) {
        int start = ssb.length();
        appendInline(ssb, content, theme);
        int end = ssb.length();
        if (end > start) {
            ssb.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ssb.setSpan(new RelativeSizeSpan(scale), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ssb.setSpan(new ForegroundColorSpan(ThemeManager.parseColorSafe(colorHex, Color.WHITE)),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static void appendInline(SpannableStringBuilder ssb, String text, ThemeManager theme) {
        int i = 0;
        int n = text.length();
        while (i < n) {
            // 行内代码 `code`
            if (text.charAt(i) == '`') {
                int close = text.indexOf('`', i + 1);
                if (close > i + 1) {
                    int start = ssb.length();
                    ssb.append('\u00A0').append(text, i + 1, close).append('\u00A0');
                    int end = ssb.length();
                    ssb.setSpan(new TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new BackgroundColorSpan(Color.parseColor("#1D2230")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new ForegroundColorSpan(Color.parseColor("#38BDF8")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new RelativeSizeSpan(0.92f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = close + 1;
                    continue;
                }
            }
            // 粗体 **bold**
            if (i + 1 < n && text.charAt(i) == '*' && text.charAt(i + 1) == '*') {
                int close = text.indexOf("**", i + 2);
                if (close > i + 2) {
                    int start = ssb.length();
                    appendInline(ssb, text.substring(i + 2, close), theme);
                    int end = ssb.length();
                    ssb.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new ForegroundColorSpan(Color.parseColor("#FFFFFF")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = close + 2;
                    continue;
                }
            }
            // 斜体 *italic*
            if (text.charAt(i) == '*' && (i + 1 < n && text.charAt(i + 1) != ' ')) {
                int close = text.indexOf('*', i + 1);
                if (close > i + 1) {
                    int start = ssb.length();
                    ssb.append(text, i + 1, close);
                    int end = ssb.length();
                    ssb.setSpan(new StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = close + 1;
                    continue;
                }
            }
            ssb.append(text.charAt(i));
            i++;
        }
    }

    private static void addSelectableTextView(
            Context ctx,
            LinearLayout container,
            CharSequence text,
            float sizeSp,
            int textColor,
            float density
    ) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(sizeSp);
        tv.setLineSpacing(Math.round(3 * density), 1.0f);
        tv.setPadding(0, Math.round(2 * density), 0, Math.round(2 * density));
        tv.setTextIsSelectable(true);
        container.addView(tv);
    }

    private static void addQuoteView(
            Context ctx,
            LinearLayout container,
            String content,
            ThemeManager theme,
            float sizeSp,
            float density
    ) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, Math.round(4 * density), 0, Math.round(4 * density));
        row.setLayoutParams(rlp);

        View bar = new View(ctx);
        bar.setBackgroundColor(ThemeManager.parseColorSafe(theme.accent, Color.RED));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                Math.round(3 * density), LinearLayout.LayoutParams.MATCH_PARENT);
        blp.setMarginEnd(Math.round(8 * density));
        bar.setLayoutParams(blp);

        SpannableStringBuilder ssb = new SpannableStringBuilder();
        appendInline(ssb, content, theme);

        TextView tv = new TextView(ctx);
        tv.setText(ssb);
        tv.setTextColor(Color.parseColor("#CBD5E1"));
        tv.setTextSize(sizeSp * 0.95f);
        tv.setTextIsSelectable(true);

        row.addView(bar);
        row.addView(tv);
        container.addView(row);
    }

    private static void addCodeBlockView(
            Context ctx,
            LinearLayout container,
            String lang,
            String code,
            ThemeManager theme,
            float baseSp,
            float density
    ) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#08090C"));
        bg.setStroke(Math.max(1, Math.round(density)), ThemeManager.parseColorSafe(theme.border, Color.parseColor("#282C3A")));
        bg.setCornerRadius(Math.round(8 * density));
        card.setBackground(bg);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, Math.round(6 * density), 0, Math.round(6 * density));
        card.setLayoutParams(clp);

        // Top header bar
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int hp = Math.round(10 * density);
        int vp = Math.round(5 * density);
        header.setPadding(hp, vp, hp, vp);

        GradientDrawable hbg = new GradientDrawable();
        hbg.setColor(Color.parseColor("#111520"));
        float r = Math.round(8 * density);
        hbg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        header.setBackground(hbg);

        TextView tvLang = new TextView(ctx);
        tvLang.setText(lang == null || lang.isEmpty() ? "code" : lang.toLowerCase());
        tvLang.setTextColor(Color.parseColor("#94A3B8"));
        tvLang.setTextSize(11f);
        tvLang.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvLang.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnCopy = new TextView(ctx);
        btnCopy.setText("复制");
        btnCopy.setTextColor(Color.parseColor("#38BDF8"));
        btnCopy.setTextSize(11.5f);
        btnCopy.setTypeface(null, Typeface.BOLD);
        btnCopy.setPadding(Math.round(6 * density), Math.round(2 * density), Math.round(2 * density), Math.round(2 * density));
        btnCopy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("ShellMind Code", code));
                btnCopy.setText("已复制 ✓");
                btnCopy.postDelayed(() -> btnCopy.setText("复制"), 1600);
            } else {
                Toast.makeText(ctx, "复制失败", Toast.LENGTH_SHORT).show();
            }
        });

        header.addView(tvLang);
        header.addView(btnCopy);
        card.addView(header);

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);

        TextView tvCode = new TextView(ctx);
        tvCode.setText(code);
        tvCode.setTextColor(Color.parseColor("#E2E8F0"));
        tvCode.setTextSize(Math.max(11f, baseSp * 0.86f));
        tvCode.setTypeface(Typeface.MONOSPACE);
        tvCode.setPadding(hp, Math.round(8 * density), hp, Math.round(8 * density));
        tvCode.setTextIsSelectable(true);

        hsv.addView(tvCode);
        card.addView(hsv);
        container.addView(card);
    }
}
