package io.github.shellmind;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import rikka.shizuku.Shizuku;

/**
 * 面向新手的交互式首次安装引导向导：
 * 1. 自动体检当前设备状态（API Key / Shizuku UserService / Root）并监听授权实时刷新
 * 2. 一键跳转领取免费 Gemini API Key + 一键从剪贴板粘贴
 * 3. 一键下载、拉起或授权 Shizuku，或一键进入开发者选项开启无线调试
 */
public class OnboardingWizard {

    public interface OnCompleteListener {
        void onComplete(PrivilegeExecutor.Mode recommendedMode);
    }

    public static void show(Activity activity, ThemeManager theme, OnCompleteListener listener) {
        SharedPreferences sp = activity.getSharedPreferences("shellmind_cfg", Activity.MODE_PRIVATE);
        float density = activity.getResources().getDisplayMetrics().density;
        int p12 = Math.round(12 * density);
        int p8 = Math.round(8 * density);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(p12 * 2, p12 + p8, p12 * 2, p12);
        root.setBackgroundColor(ThemeManager.parseColorSafe(theme.surface, Color.parseColor("#11131A")));
        scroll.addView(root);

        TextView header = new TextView(activity);
        header.setText("欢迎使用 ShellMind（随身外骨骼）· 2 分钟快速上手");
        header.setTextColor(Color.parseColor("#F3F4F6"));
        header.setTextSize(16.5f);
        header.setTypeface(null, Typeface.BOLD);
        root.addView(header);

        TextView statusView = new TextView(activity);
        statusView.setTextColor(Color.parseColor("#E2E8F0"));
        statusView.setTextSize(12.5f);
        GradientDrawable statusBg = new GradientDrawable();
        statusBg.setColor(ThemeManager.parseColorSafe(theme.bg, Color.parseColor("#08090C")));
        statusBg.setStroke(Math.max(1, Math.round(density)), ThemeManager.parseColorSafe(theme.border, Color.parseColor("#282C3A")));
        statusBg.setCornerRadius(Math.round(10 * density));
        statusView.setBackground(statusBg);
        statusView.setPadding(p12, p8 + 2, p12, p8 + 2);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, p8, 0, p8);
        statusView.setLayoutParams(slp);
        root.addView(statusView);

        // --- 步骤 1：配置模型接口与 API Key（支持任意厂商/模型） ---
        root.addView(makeSectionTitle(activity, "第 1 步：配置模型接口与 API Key", theme.accent, p8));
        TextView keyHint = new TextView(activity);
        keyHint.setText("如搭配电脑端「桌面外骨骼 (DSH 外骨骼工作台)」免费 ACP 使用，手机端可不填 API Key；如需手机独立对话，选下方模板填好地址与密钥（仅存本机）。");
        keyHint.setTextColor(Color.parseColor("#94A3B8"));
        keyHint.setTextSize(12f);
        root.addView(keyHint);

        final String[] selectedProto = {ModelProfileManager.inferProtocol(
                sp.getString("base_url", "https://generativelanguage.googleapis.com/v1beta"),
                ConfigManager.getApiProtocol(activity))};
        final String[] selectedLabel = {"当前配置"};

        EditText etBase = makeStyledEdit(activity, sp.getString("base_url", "https://generativelanguage.googleapis.com/v1beta"),
                "Base URL（如 https://ark.cn-beijing.volces.com/api/v3）", false, density);
        EditText etModel = makeStyledEdit(activity, sp.getString("preferred_model", "gemini-3.8-flash"),
                "模型 ID / 豆包 ep-xxxx", false, density);

        HorizontalScrollView tplScroll = new HorizontalScrollView(activity);
        tplScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tplRow = new LinearLayout(activity);
        tplRow.setOrientation(LinearLayout.HORIZONTAL);
        tplRow.setPadding(0, Math.round(6 * density), 0, Math.round(4 * density));
        for (String[] tpl : ModelProfileManager.PROVIDER_TEMPLATES) {
            Button tb = makeBtn(activity, tpl[1], "#1E293B", "#CBD5E1", density);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Math.round(32 * density));
            tlp.setMarginEnd(Math.round(6 * density));
            tb.setLayoutParams(tlp);
            tb.setOnClickListener(v -> {
                selectedLabel[0] = tpl[1];
                selectedProto[0] = tpl[3];
                if (!tpl[2].isEmpty()) etBase.setText(tpl[2]);
                if (!tpl[4].isEmpty()) etModel.setText(tpl[4]);
                Toast.makeText(activity, tpl[1] + "：" + tpl[5], Toast.LENGTH_SHORT).show();
            });
            tplRow.addView(tb);
        }
        tplScroll.addView(tplRow);
        root.addView(tplScroll);
        root.addView(etBase);
        root.addView(etModel);

        LinearLayout keyBtnRow = new LinearLayout(activity);
        keyBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnGetKey = makeBtn(activity, "免费 Gemini Key ↗", "#1E293B", "#38BDF8", density);
        Button btnPasteKey = makeBtn(activity, "📋 粘贴 Key", "#1E293B", "#F3F4F6", density);
        LinearLayout.LayoutParams rowLeft = new LinearLayout.LayoutParams(0, Math.round(36 * density), 1.3f);
        rowLeft.setMargins(0, Math.round(6 * density), Math.round(6 * density), Math.round(6 * density));
        btnGetKey.setLayoutParams(rowLeft);
        LinearLayout.LayoutParams rowRight = new LinearLayout.LayoutParams(0, Math.round(36 * density), 1f);
        rowRight.setMargins(0, Math.round(6 * density), 0, Math.round(6 * density));
        btnPasteKey.setLayoutParams(rowRight);
        keyBtnRow.addView(btnGetKey);
        keyBtnRow.addView(btnPasteKey);
        root.addView(keyBtnRow);

        EditText etKey = new EditText(activity);
        etKey.setHint("粘贴你的 API Key（仅加密存本机）...");
        etKey.setText(sp.getString("api_key", ""));
        etKey.setTextColor(Color.parseColor("#F3F4F6"));
        etKey.setHintTextColor(Color.parseColor("#64748B"));
        etKey.setTextSize(13.5f);
        etKey.setSingleLine(true);
        etKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        GradientDrawable inputBg = new GradientDrawable();
        inputBg.setColor(Color.parseColor("#141720"));
        inputBg.setStroke(Math.max(1, Math.round(density)), Color.parseColor("#2D3242"));
        inputBg.setCornerRadius(Math.round(10 * density));
        etKey.setBackground(inputBg);
        etKey.setPadding(p12, p8 + 2, p12, p8 + 2);
        root.addView(etKey);

        Button btnFetchModels = makeBtn(activity, "🔍 拉取该接口可用模型列表", "#182234", "#38BDF8", density);
        btnFetchModels.setOnClickListener(v -> {
            String u = etBase.getText().toString().trim();
            String k = etKey.getText().toString().trim();
            if (u.isEmpty() || k.isEmpty()) {
                Toast.makeText(activity, "请先填写 Base URL 和 API Key", Toast.LENGTH_SHORT).show();
                return;
            }
            new Thread(() -> {
                try {
                    java.util.List<String> list = ModelProfileManager.fetchRemoteModels(activity, u, k, selectedProto[0]);
                    activity.runOnUiThread(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        if (list.isEmpty()) {
                            Toast.makeText(activity, "接口未返回模型清单（豆包等可手填接入点 ep-xxxx）", Toast.LENGTH_LONG).show();
                            return;
                        }
                        String[] arr = list.toArray(new String[0]);
                        new AlertDialog.Builder(activity)
                                .setTitle("选择远端可用模型 (" + arr.length + ")")
                                .setItems(arr, (d2, idx) -> etModel.setText(arr[idx]))
                                .show();
                    });
                } catch (Throwable err) {
                    activity.runOnUiThread(() -> Toast.makeText(activity, "拉取失败: " + err.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        });
        root.addView(btnFetchModels);

        btnGetKey.setOnClickListener(v -> openUrl(activity, "https://aistudio.google.com/apikey"));
        btnPasteKey.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).getText();
                if (cs != null && cs.length() > 0) {
                    etKey.setText(cs.toString().trim());
                    Toast.makeText(activity, "已从剪贴板填入 API Key", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            Toast.makeText(activity, "剪贴板为空，请先复制 API Key", Toast.LENGTH_SHORT).show();
        });

        // --- 步骤 2：高级系统权限（连电脑授权一次，拔线长期有效） ---
        root.addView(makeSectionTitle(activity, "第 2 步：高级系统权限（一次授权 · 拔线有效）", theme.accent, p12));
        TextView permGuide = new TextView(activity);
        permGuide.setText(
                "• 永久免连电脑权限（推荐）：用电脑 ADB 授权一次后，拔线/重启均长期有效；无需长期开着原版 Shizuku。\n"
                        + "• 若需给本机其他工具提供权限：可在「🎛 快捷开关」启用内置权限共享。\n"
                        + "• KernelSU / Magisk 用户直接在管理器授予本应用 root 即可。");
        permGuide.setTextColor(Color.parseColor("#94A3B8"));
        permGuide.setTextSize(12f);
        permGuide.setPadding(0, 0, 0, p8 / 2);
        root.addView(permGuide);

        Button btnShizukuAction = makeBtn(activity, "检测 Shizuku 状态...", "#1E293B", "#4ADE80", density);
        root.addView(btnShizukuAction);

        Button btnPurePhonePair = makeBtn(activity, "📱 纯手机 6 位码配对无线调试（免电脑首次激活）", "#152936", "#38BDF8", density);
        btnPurePhonePair.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33
                    && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(activity, "请先允许通知权限，以便在通知栏直接输入 6 位配对码", Toast.LENGTH_LONG).show();
                activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2003);
                return;
            }
            WirelessAdbPairer.startNotificationPairingFlow(activity);
        });
        root.addView(btnPurePhonePair);

        Button btnDevOpts = makeBtn(activity, "打开手机「开发者选项 / 无线调试」↗", "#1E293B", "#CBD5E1", density);
        btnDevOpts.setOnClickListener(v -> {
            try {
                activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            } catch (Exception e) {
                activity.startActivity(new Intent(Settings.ACTION_SETTINGS));
                Toast.makeText(activity, "请先在「关于手机」连续点击版本号 7 次开启开发者选项", Toast.LENGTH_LONG).show();
            }
        });
        root.addView(btnDevOpts);

        Button btnRefresh = makeBtn(activity, "🔄 重新体检状态", "#171A24", "#94A3B8", density);
        root.addView(btnRefresh);

        Runnable refreshStatus = () -> {
            boolean hasKey = !etKey.getText().toString().trim().isEmpty();
            boolean hasSeed = PrivilegeSeedManager.hasWriteSecureSettings(activity);
            boolean hasRoot = PrivilegeExecutor.hasSuBinary();
            boolean shiInstalled = PrivilegeExecutor.isShizukuInstalled(activity);
            boolean shiRunning = PrivilegeExecutor.isShizukuRunning();
            boolean shiGranted = PrivilegeExecutor.isShizukuGranted();

            StringBuilder sb = new StringBuilder("【当前设备实时体检】\n");
            sb.append(hasKey ? "✅ API Key：已填写\n" : "⭕ API Key：未填写（如用桌面外骨骼联动可跳过）\n");
            sb.append(hasSeed ? "✅ 永久免连电脑权限已激活（无需安装原版 Shizuku）\n"
                    : "⭕ 永久免连电脑权限：待电脑 ADB 一次授权\n");
            if (shiGranted) {
                sb.append("✅ 内置权限共享 / ADB：已就绪 (uid=2000)\n");
                btnShizukuAction.setText("✅ 完整授权已就绪");
                btnShizukuAction.setOnClickListener(v -> Toast.makeText(activity, "永久权限 + ADB 完整授权已就绪！", Toast.LENGTH_SHORT).show());
            } else if (hasSeed) {
                sb.append("⚡ 内置权限共享：待命（可在「快捷开关」按需唤醒）\n");
                btnShizukuAction.setText("✅ 已激活永久授权（可免装原版 Shizuku）");
                btnShizukuAction.setOnClickListener(v -> Toast.makeText(activity, "永久权限已就绪，如需共享给其他应用请前往「快捷开关」唤醒。", Toast.LENGTH_SHORT).show());
            } else if (shiRunning) {
                sb.append("⚠️ Shizuku：服务运行中，点下方按钮一键授权\n");
                btnShizukuAction.setText("⚡ 一键授权 Shizuku 权限");
                btnShizukuAction.setOnClickListener(v -> PrivilegeExecutor.requestShizukuIfAvailable(1001));
            } else if (shiInstalled) {
                sb.append("⚠️ Shizuku：已安装但未启动\n");
                btnShizukuAction.setText("打开 Shizuku 并通过无线调试启动 ↗");
                btnShizukuAction.setOnClickListener(v -> {
                    Intent launch = activity.getPackageManager().getLaunchIntentForPackage(PrivilegeExecutor.SHIZUKU_PKG);
                    if (launch != null) activity.startActivity(launch);
                });
            } else {
                sb.append("⭕ ADB / Shizuku：未连接（可用电脑 ADB 一次授权，拔线也有效）\n");
                btnShizukuAction.setText("打开开发者选项 / 无线调试 ↗");
                btnShizukuAction.setOnClickListener(v -> {
                    try {
                        activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
                    } catch (Exception e) {
                        activity.startActivity(new Intent(Settings.ACTION_SETTINGS));
                        Toast.makeText(activity, "请先在「关于手机」连续点击版本号 7 次开启开发者选项", Toast.LENGTH_LONG).show();
                    }
                });
            }
            sb.append(hasRoot ? "✅ Root (su)：已检测到 Root 权限通道" : "⭕ Root (su)：未检测到（KernelSU 用户请在管理器授权本应用）");
            statusView.setText(sb.toString());
        };

        etKey.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { refreshStatus.run(); }
        });

        Shizuku.OnRequestPermissionResultListener permListener = (requestCode, grantResult) -> {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                PrivilegeExecutor.ensureUserServiceAsync();
            }
            activity.runOnUiThread(refreshStatus);
        };
        try {
            Shizuku.addRequestPermissionResultListener(permListener);
        } catch (Throwable ignored) {}

        btnRefresh.setOnClickListener(v -> refreshStatus.run());
        refreshStatus.run();

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(scroll)
                .setCancelable(true)
                .setPositiveButton("保存并开始使用", (d, w) -> {
                    String key = etKey.getText().toString().trim();
                    String bUrl = etBase.getText().toString().trim();
                    String mdl = etModel.getText().toString().trim();
                    String proto = ModelProfileManager.inferProtocol(bUrl, "");
                    ModelProfileManager.saveCredentialsAndEndpoint(
                            activity.getApplicationContext(), "primary", selectedLabel[0], bUrl, proto, mdl, key);
                    sp.edit().putBoolean("onboarding_done", true).apply();
                    if (listener != null) {
                        listener.onComplete(PrivilegeExecutor.detectBestMode());
                    }
                })
                .setNegativeButton("稍后再说", (d, w) -> {
                    sp.edit().putBoolean("onboarding_done", true).apply();
                    if (listener != null) {
                        listener.onComplete(PrivilegeExecutor.detectBestMode());
                    }
                })
                .create();

        dialog.setOnDismissListener(d -> {
            try {
                Shizuku.removeRequestPermissionResultListener(permListener);
            } catch (Throwable ignored) {}
        });
        dialog.show();
    }

    private static TextView makeSectionTitle(Activity act, String title, String colorHex, int topPad) {
        TextView tv = new TextView(act);
        tv.setText(title);
        tv.setTextColor(ThemeManager.parseColorSafe(colorHex, Color.parseColor("#FF1E3C")));
        tv.setTextSize(13.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, topPad, 0, topPad / 2);
        return tv;
    }

    private static Button makeBtn(Activity act, String text, String bgHex, String fgHex, float d) {
        Button b = new Button(act);
        b.setText(text);
        b.setTextColor(Color.parseColor(fgHex));
        b.setTextSize(12.5f);
        b.setAllCaps(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setIncludeFontPadding(false);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Math.round(10 * d), Math.round(2 * d), Math.round(10 * d), Math.round(2 * d));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(Math.round(8 * d));
        b.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(38 * d));
        lp.setMargins(0, Math.round(6 * d), 0, Math.round(4 * d));
        b.setLayoutParams(lp);
        return b;
    }

    private static EditText makeStyledEdit(Activity act, String val, String hint, boolean password, float d) {
        EditText et = new EditText(act);
        et.setText(val);
        et.setHint(hint);
        et.setTextColor(Color.parseColor("#F3F4F6"));
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTextSize(12.5f);
        et.setSingleLine(true);
        if (password) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#141720"));
        bg.setStroke(Math.max(1, Math.round(d)), Color.parseColor("#2D3242"));
        bg.setCornerRadius(Math.round(8 * d));
        et.setBackground(bg);
        int p = Math.round(10 * d);
        et.setPadding(p, Math.round(6 * d), p, Math.round(6 * d));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, Math.round(5 * d), 0, 0);
        et.setLayoutParams(lp);
        return et;
    }

    private static void openUrl(Activity act, String url) {
        try {
            act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(act, "请用浏览器打开: " + url, Toast.LENGTH_LONG).show();
        }
    }
}
