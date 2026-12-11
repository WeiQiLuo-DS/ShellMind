package io.github.shellmind;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import android.graphics.Insets;
import android.os.Build;
import android.view.WindowInsets;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import rikka.shizuku.Shizuku;

/**
 * ShellMind（随身外骨骼）全景界面 - L2 Panorama Exoskeleton UI：
 * 包含 6 大模块化标签页：
 * 1. 💬 AI 助手（<1ms 快反射 + 多模型容灾 Agent 时间轴 + [↩ 撤回] + [✋ 插话] + 🎙 语音直听 + 🖼 附图）
 * 2. 🗂 功能清单（通用硬件与系统直控面板 + 深链传送门 + 原厂助手 3 秒自学习）
 * 3. 🎛 快捷开关（常用开关 + 🗣 连续语音对话 + OEM 能力 + 内置权限共享 + 📱 纯手机 6 位码配对）
 * 4. 📒 备忘与习惯（一本多相瞬态跑腿账本 PocketLedger + SQLite FTS5 秒搜 + USER.md 编辑）
 * 5. 🖥 桌面外骨骼（直连电脑 dsh-exoskeleton 动态端口实时状态、剪贴板一键配对与拍板决策）
 * 6. 🩺 体检与开关（ShellMind Doctor 6 缝体检 + 脉冲无障碍实测 + 三档预设 + 12零件独立开关 + 脱敏导出）
 */
public class MainActivity extends Activity implements CommandCoordinator.UiSink {

    private static final String DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta";
    private static final String EXO_SPINNER_ITEM = "🖥 桌面外骨骼接力";
    private static final int REQ_PICK_IMAGE = 2001;
    private static final int REQ_RECORD_AUDIO = 2002;
    private static final int REQ_POST_NOTIFICATIONS = 2003;
    private static final int REQ_CAPTURE_CAMERA = 2004;
    private static final int REQ_SCAN_QR = 2005;
    private static final int CAMERA_MODE_CHAT = 1;
    private static final int CAMERA_MODE_EXO = 2;
    private static final String[] THINK_LEVELS = {"LOW", "HIGH", "XHIGH"};
    private static final String[] TTS_MODES = {
            ConfigManager.TTS_OFF,
            ConfigManager.TTS_HEADSET_ONLY,
            ConfigManager.TTS_VOICE_WAKE_ONLY,
            ConfigManager.TTS_ALWAYS
    };
    private static final String[][] TABS = {
            {"chat", "💬 AI 助手"},
            {"exo", "🖥 电脑联动"},
            {"console", "🎛 快捷开关"},
            {"assets", "🗂 功能清单"},
            {"memory", "📒 备忘与习惯"},
            {"doctor", "🩺 体检与开关"}
    };

    private static final String[][] ASSET_FILTERS = {
            {"all", "全部"},
            {"self", "应用状态"},
            {"oem", "手机自带 AI"},
            {"portals", "应用快捷入口"},
            {"learned", "已学会的快捷操作"},
            {"recipes", "🧩 应用配方"}
    };

    private LinearLayout rootContainer, topBar, tabBar, harnessSessionBar, bottomBar, layoutMessages, layoutTabPanel;
    private LinearLayout bgProgressBanner, handoffResumeBanner;
    private TextView tvBgProgressPill, activePendingStatusView;
    private Button btnHandoffContinue;
    private HorizontalScrollView tabScroll;
    private View accentBar, accentDivider;
    private Spinner spinnerModel;
    private Button btnMode, btnHudToggle, btnLogs, btnSettings, btnSessionList, btnNewSession, btnUndoQuick, btnAttachImage, btnVoiceInput, btnSend;
    private TextView tvSessionTitle;
    private ScrollView scrollView;
    private EditText etInput;

    private static volatile boolean sChatForegroundVisible = false;

    public static boolean isChatForegroundVisible() {
        return sChatForegroundVisible;
    }

    private PrivilegeExecutor.Mode currentMode = PrivilegeExecutor.Mode.SHIZUKU;
    private ThemeManager theme;
    private String activeTab = "chat";
    private String activeAssetFilter = "all";
    private final List<String> auditLogs = Collections.synchronizedList(new ArrayList<>());
    private final List<CountDownLatch> pendingLatches = new CopyOnWriteArrayList<>();
    private final List<String> spinnerModelItems = new ArrayList<>();
    private volatile String pendingImageJpegB64 = null;
    private volatile boolean pendingSandboxUploadAfterPick = false;
    private volatile Uri pendingCameraUri = null;
    private volatile int pendingCameraMode = 0;
    private volatile boolean startVoiceAfterRecordPerm = false;
    private volatile boolean activityVisible = false;
    private volatile int consecutiveSilentVoiceTimeouts = 0;
    private volatile boolean manualVoiceStop = false;
    private boolean suppressModelSpinnerEvent = false;
    private volatile boolean busy = false;
    private boolean exoManualDrawerExpanded = false;
    private boolean exoSettingsOpen = false;
    private boolean exoAdvancedDrawerOpen = false;
    private String exoRemoteInputDraft = "";
    private String exoRoleTargetDraft = "@coordinator";
    private String exoTicketDraft = "";
    private String exoLastDynSummary = "";
    private String lastRenderedSessionId = null;
    private long lastRenderedUpdatedAt = -1L;
    private int lastRenderedMsgCount = -1;
    private int lastRenderedTimelineCount = -1;
    private long lastRenderedLastEventTs = -1L;
    private String lastRenderedStatus = null;
    private String lastTrackedUserPrompt = "";
    private String pendingHandoffResumePrompt = "";
    private String exoDialogueFeedCache = "点击「🔄 刷新对话流」拉取电脑端角色协作消息…";

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = () -> {
        PrivilegeExecutor.ensureUserServiceAsync();
        runOnUiThread(this::updateModeButton);
    };

    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> runOnUiThread(this::updateModeButton);

    private final Shizuku.OnRequestPermissionResultListener permResultListener = (requestCode, grantResult) -> {
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            PrivilegeExecutor.ensureUserServiceAsync();
            currentMode = PrivilegeExecutor.Mode.SHIZUKU;
        }
        runOnUiThread(this::updateModeButton);
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        PrivilegeExecutor.init(this);
        CommandCoordinator.attachSink(this);
        new Thread(() -> DeviceAssetCard.ensureLoaded(getApplicationContext())).start();

        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
            Shizuku.addBinderDeadListener(binderDeadListener);
            Shizuku.addRequestPermissionResultListener(permResultListener);
        } catch (Throwable ignored) {}

        rootContainer = findViewById(R.id.rootContainer);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && rootContainer != null) {
            rootContainer.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        topBar = findViewById(R.id.topBar);
        tabScroll = findViewById(R.id.tabScroll);
        tabBar = findViewById(R.id.tabBar);
        harnessSessionBar = findViewById(R.id.harnessSessionBar);
        btnSessionList = findViewById(R.id.btnSessionList);
        tvSessionTitle = findViewById(R.id.tvSessionTitle);
        btnNewSession = findViewById(R.id.btnNewSession);
        bottomBar = findViewById(R.id.bottomBar);
        accentBar = findViewById(R.id.accentBar);
        accentDivider = findViewById(R.id.accentDivider);
        spinnerModel = findViewById(R.id.spinnerModel);
        btnMode = findViewById(R.id.btnMode);
        btnHudToggle = findViewById(R.id.btnHudToggle);
        btnLogs = findViewById(R.id.btnLogs);
        btnSettings = findViewById(R.id.btnSettings);
        btnUndoQuick = findViewById(R.id.btnUndoQuick);
        btnAttachImage = findViewById(R.id.btnAttachImage);
        btnVoiceInput = findViewById(R.id.btnVoiceInput);
        btnSend = findViewById(R.id.btnSend);
        scrollView = findViewById(R.id.scrollView);
        layoutMessages = findViewById(R.id.layoutMessages);
        layoutTabPanel = findViewById(R.id.layoutTabPanel);
        etInput = findViewById(R.id.etInput);

        setupChatOverlayBanners();

        if (btnSessionList != null) btnSessionList.setOnClickListener(v -> showSessionManagerDialog());
        if (tvSessionTitle != null) tvSessionTitle.setOnClickListener(v -> showSessionManagerDialog());
        if (btnNewSession != null) btnNewSession.setOnClickListener(v -> createAndSwitchNewSession());

        ModelProfileManager.syncPrimaryFromPrefs(this);
        refreshModelSpinner();
        spinnerModel.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (suppressModelSpinnerEvent) return;
                if (position < 0 || position >= spinnerModelItems.size()) return;
                String chosen = spinnerModelItems.get(position);
                if (EXO_SPINNER_ITEM.equals(chosen)) {
                    ConfigManager.setExoRouteMode(MainActivity.this, "prefer_exo");
                    Toast.makeText(MainActivity.this, "已切换为 🖥 桌面外骨骼接力（优先电脑端协同）", Toast.LENGTH_SHORT).show();
                    if ("exo".equals(activeTab)) renderActiveTabPanel();
                } else if (ModelProfileManager.CUSTOM_SPINNER_ITEM.equals(chosen)) {
                    refreshModelSpinner();
                    showCustomModelSwitcherDialog();
                } else {
                    ModelProfileManager.selectPrimaryModel(MainActivity.this, chosen);
                    ConfigManager.setExoRouteMode(MainActivity.this, "auto");
                    if (ModelProfileManager.getApiKeyForSlot(MainActivity.this, "primary").isEmpty()) {
                        Toast.makeText(MainActivity.this,
                                "提示：本机未配置 API Key，可点右上角 ⚙ 填写，或选「🖥 桌面外骨骼接力」免 Key 对话",
                                Toast.LENGTH_LONG).show();
                    }
                    if ("exo".equals(activeTab)) renderActiveTabPanel();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        btnAttachImage.setOnClickListener(v -> openAttachmentMenu());
        if (btnVoiceInput != null) {
            btnVoiceInput.setOnClickListener(v -> handleVoiceButtonClick());
        }

        currentMode = PrivilegeExecutor.detectBestMode();
        applyTheme();
        updateModeButton();
        rebuildTabStrip();

        btnMode.setOnClickListener(v -> {
            if (currentMode == PrivilegeExecutor.Mode.SHIZUKU) {
                currentMode = PrivilegeExecutor.Mode.ROOT;
            } else if (currentMode == PrivilegeExecutor.Mode.ROOT) {
                currentMode = PrivilegeExecutor.Mode.SHELL;
            } else {
                currentMode = PrivilegeExecutor.Mode.SHIZUKU;
                PrivilegeExecutor.requestShizukuIfAvailable(1001);
            }
            updateModeButton();
            addSystemNote("权限通道状态：" + PrivilegeSeedManager.describeBestPrivilegeSummary(this)
                    + " · Shell执行器=" + currentMode.tag);
        });

        btnHudToggle.setOnClickListener(v -> {
            if (!Settings.canDrawOverlays(this)) {
                openOverlayPermissionSettings();
                return;
            }
            OverlayHudManager.toggleHud(this);
            Toast.makeText(this, OverlayHudManager.isShowingAny()
                    ? "正在收起悬浮球" : "已开启悬浮球", Toast.LENGTH_SHORT).show();
        });

        btnUndoQuick.setOnClickListener(v -> {
            String msg = StateSnapshotManager.undoLast(this);
            switchTab("chat");
            addSystemNote(msg);
        });

        btnLogs.setOnClickListener(v -> showAuditLogs());
        btnSettings.setOnClickListener(v -> showSettingsDialog());
        btnSend.setOnClickListener(v -> submitInputFromWorkbench());

        CommandCoordinator.reloadActiveSessionIntoMemory(this);
        renderActiveHarnessTimeline();
        handleIncomingTabIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIncomingTabIntent(intent);
    }

    private void handleIncomingTabIntent(Intent intent) {
        if (intent != null && intent.hasExtra("tab")) {
            String tab = intent.getStringExtra("tab");
            if ("tab_exo".equals(tab)) {
                tab = "exo";
            }
            if (tab != null && !tab.isEmpty()) {
                switchTab(tab);
            }
        }
    }

    private void updateChatForegroundVisible() {
        sChatForegroundVisible = activityVisible && "chat".equals(activeTab);
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityVisible = true;
        updateChatForegroundVisible();
        UiLayoutInspector.registerForeground(this);
        CommandCoordinator.attachSink(this);
        PrivilegeExecutor.ensureUserServiceAsync();
        ExoRemoteClient.startOrEnsureMobileWorkerLoop(getApplicationContext());
        updateModeButton();
        refreshTimelineFromDiskIfStale();
        if (!"chat".equals(activeTab)) {
            renderActiveTabPanel();
        }
    }

    @Override
    protected void onPause() {
        activityVisible = false;
        updateChatForegroundVisible();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        activityVisible = false;
        updateChatForegroundVisible();
        for (CountDownLatch l : pendingLatches) {
            l.countDown();
        }
        pendingLatches.clear();
        UiLayoutInspector.clearForeground(this);
        CommandCoordinator.detachSink(this);
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener);
            Shizuku.removeBinderDeadListener(binderDeadListener);
            Shizuku.removeRequestPermissionResultListener(permResultListener);
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    // ==================== Tab 导航与 6 大随身外骨骼视图 ====================

    private void rebuildTabStrip() {
        tabBar.removeAllViews();
        for (String[] t : TABS) {
            final String id = t[0];
            boolean sel = id.equals(activeTab);
            Button b = makeActionBtn(t[1],
                    sel ? theme.accent : "#181C28",
                    sel ? "#FFFFFF" : "#CBD5E1");
            b.setTextSize(12f);
            b.setPadding(dp(11), 0, dp(11), 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
            lp.setMarginEnd(dp(6));
            b.setLayoutParams(lp);
            b.setOnClickListener(v -> switchTab(id));
            tabBar.addView(b);
        }
    }

    private void switchTab(String tabId) {
        activeTab = tabId;
        updateChatForegroundVisible();
        rebuildTabStrip();
        if ("chat".equals(activeTab)) {
            if (harnessSessionBar != null) harnessSessionBar.setVisibility(View.VISIBLE);
            layoutTabPanel.setVisibility(View.GONE);
            layoutMessages.setVisibility(View.VISIBLE);
            bottomBar.setVisibility(View.VISIBLE);
            refreshTimelineFromDiskIfStale();
        } else {
            if (harnessSessionBar != null) harnessSessionBar.setVisibility(View.GONE);
            if (bgProgressBanner != null) bgProgressBanner.setVisibility(View.GONE);
            layoutMessages.setVisibility(View.GONE);
            layoutTabPanel.setVisibility(View.VISIBLE);
            bottomBar.setVisibility(View.GONE);
            renderActiveTabPanel();
        }
    }

    private void renderActiveTabPanel() {
        layoutTabPanel.removeAllViews();
        if (getCurrentFocus() != null) {
            getCurrentFocus().clearFocus();
        }
        boolean allowEditFocus = "memory".equals(activeTab) || "exo".equals(activeTab);
        layoutTabPanel.setDescendantFocusability(
                allowEditFocus ? ViewGroup.FOCUS_BEFORE_DESCENDANTS : ViewGroup.FOCUS_BLOCK_DESCENDANTS);

        if ("assets".equals(activeTab)) {
            renderAssetsTab();
        } else if ("console".equals(activeTab)) {
            renderConsoleTab();
        } else if ("memory".equals(activeTab)) {
            renderMemoryTab();
        } else if ("exo".equals(activeTab)) {
            renderExoTab();
        } else if ("doctor".equals(activeTab)) {
            renderDoctorAndPartsTab();
        }
        scrollView.post(() -> scrollView.scrollTo(0, 0));
    }

    /**
     * Tab 2: 🗂 纯静态与已学习资产卡（只读展示，彻底与交互按钮隔离）
     */
    private void renderAssetsTab() {
        LinearLayout mdCard = makeCard(theme.card, theme.border, theme.cornerRadiusDp);
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvT = makeSectionHeader("🗂 本机功能清单（已扫描到的快捷入口，只读）");
        tvT.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button btnRescan = makeActionBtn("🔄 重扫", "#1E293B", "#38BDF8");
        btnRescan.setLayoutParams(new LinearLayout.LayoutParams(dp(78), dp(32)));
        btnRescan.setOnClickListener(v -> {
            DeviceAssetCard.rescanAndPersist(this);
            renderActiveTabPanel();
            Toast.makeText(this, "已重新扫描本机功能清单", Toast.LENGTH_SHORT).show();
        });
        topRow.addView(tvT);
        topRow.addView(btnRescan);
        mdCard.addView(topRow);

        HorizontalScrollView filterScroll = new HorizontalScrollView(this);
        filterScroll.setHorizontalScrollBarEnabled(false);
        filterScroll.setPadding(0, dp(8), 0, dp(4));
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] f : ASSET_FILTERS) {
            final String fid = f[0];
            boolean sel = fid.equals(activeAssetFilter);
            Button fb = makeActionBtn(f[1], sel ? theme.accent : "#181C28", sel ? "#FFFFFF" : "#CBD5E1");
            fb.setTextSize(11.5f);
            fb.setPadding(dp(10), 0, dp(10), 0);
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(28));
            flp.setMarginEnd(dp(6));
            fb.setLayoutParams(flp);
            fb.setOnClickListener(v -> {
                activeAssetFilter = fid;
                renderActiveTabPanel();
            });
            filterRow.addView(fb);
        }
        filterScroll.addView(filterRow);
        mdCard.addView(filterScroll);

        LinearLayout mdBox = new LinearLayout(this);
        mdBox.setOrientation(LinearLayout.VERTICAL);
        mdBox.setPadding(0, dp(6), 0, 0);
        if (!"recipes".equals(activeAssetFilter)) {
            MarkdownRenderer.renderInto(this, mdBox,
                    DeviceAssetCard.renderFilteredMarkdown(this, activeAssetFilter), theme, 13f, "#E2E8F0");
            mdCard.addView(mdBox);
        }
        layoutTabPanel.addView(mdCard);

        if ("recipes".equals(activeAssetFilter) || "learned".equals(activeAssetFilter) || "all".equals(activeAssetFilter)) {
            renderAppRecipesSection();
        }
    }

    private void renderAppRecipesSection() {
        LinearLayout recipeCard = makeCard(theme.card, theme.border, theme.cornerRadiusDp);
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvTitle = makeSectionHeader("🧩 应用探索经验配方库 (AppRecipeVault)");
        tvTitle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button btnAdd = makeActionBtn("➕ 新增/编辑配方", theme.accent, "#FFFFFF");
        btnAdd.setTextSize(11.5f);
        btnAdd.setPadding(dp(10), 0, dp(10), 0);
        btnAdd.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)));
        btnAdd.setOnClickListener(v -> showRecipeEditorDialog(null));
        headerRow.addView(tvTitle);
        headerRow.addView(btnAdd);
        recipeCard.addView(headerRow);

        TextView tvSub = new TextView(this);
        tvSub.setText("在隐身后台副屏跑通新 App 后自动沉淀，后续复用可 2 秒直达。也可手动录入或维护包名配方。");
        tvSub.setTextColor(Color.parseColor("#94A3B8"));
        tvSub.setTextSize(11.5f);
        tvSub.setPadding(0, dp(4), 0, dp(6));
        recipeCard.addView(tvSub);

        JSONArray recipes = AppRecipeVault.listRecipesFull(this);
        if (recipes.length() == 0) {
            TextView tvEmpty = new TextView(this);
            tvEmpty.setText("暂无已保存的应用配方，点击右上角「➕ 新增/编辑配方」可手动添加。");
            tvEmpty.setTextColor(Color.parseColor("#64748B"));
            tvEmpty.setTextSize(12f);
            tvEmpty.setPadding(0, dp(4), 0, dp(4));
            recipeCard.addView(tvEmpty);
        } else {
            for (int i = 0; i < recipes.length(); i++) {
                final JSONObject r = recipes.optJSONObject(i);
                if (r == null) continue;
                final String pkg = r.optString("pkg", "");
                final String appName = r.optString("appName", pkg);
                final String entryUri = r.optString("entryUriTemplate", "");
                final String stepsNote = r.optString("verifiedStepsNote", "");
                JSONArray hintsArr = r.optJSONArray("dismissHints");
                StringBuilder hintsSb = new StringBuilder();
                if (hintsArr != null) {
                    for (int h = 0; h < hintsArr.length(); h++) {
                        String hv = hintsArr.optString(h, "").trim();
                        if (!hv.isEmpty()) {
                            if (hintsSb.length() > 0) hintsSb.append(", ");
                            hintsSb.append(hv);
                        }
                    }
                }

                LinearLayout itemCard = makeCard("#151926", "#273046", 10);
                TextView tvName = new TextView(this);
                tvName.setText("📦 " + (appName.isEmpty() ? pkg : appName) + " (" + pkg + ")");
                tvName.setTextColor(Color.parseColor("#F8FAFC"));
                tvName.setTextSize(13f);
                tvName.setTypeface(null, Typeface.BOLD);
                itemCard.addView(tvName);

                StringBuilder meta = new StringBuilder();
                if (!entryUri.isEmpty()) meta.append("直达模板: ").append(entryUri).append('\n');
                if (hintsSb.length() > 0) meta.append("弹窗消除词: ").append(hintsSb).append('\n');
                if (!stepsNote.isEmpty()) meta.append("验证步骤: ").append(stepsNote);
                if (meta.length() > 0) {
                    TextView tvMeta = new TextView(this);
                    tvMeta.setText(meta.toString().trim());
                    tvMeta.setTextColor(Color.parseColor("#CBD5E1"));
                    tvMeta.setTextSize(11.8f);
                    tvMeta.setPadding(0, dp(4), 0, dp(4));
                    itemCard.addView(tvMeta);
                }

                LinearLayout btnRow = new LinearLayout(this);
                btnRow.setOrientation(LinearLayout.HORIZONTAL);
                btnRow.setGravity(Gravity.END);
                btnRow.setPadding(0, dp(4), 0, 0);

                Button btnEdit = makeActionBtn("✏ 编辑", "#1E293B", "#38BDF8");
                btnEdit.setTextSize(11.5f);
                btnEdit.setPadding(dp(10), 0, dp(10), 0);
                btnEdit.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)));
                btnEdit.setOnClickListener(v -> showRecipeEditorDialog(r));

                Button btnDel = makeActionBtn("🗑 删除", "#2D1820", "#F87171");
                btnDel.setTextSize(11.5f);
                btnDel.setPadding(dp(10), 0, dp(10), 0);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, dp(28));
                dlp.setMarginStart(dp(6));
                btnDel.setLayoutParams(dlp);
                btnDel.setOnClickListener(v -> {
                    boolean ok = AppRecipeVault.deleteRecipe(MainActivity.this, pkg);
                    Toast.makeText(MainActivity.this,
                            ok ? "已删除配方: " + pkg : "删除失败: " + pkg, Toast.LENGTH_SHORT).show();
                    renderActiveTabPanel();
                });

                btnRow.addView(btnEdit);
                btnRow.addView(btnDel);
                itemCard.addView(btnRow);
                recipeCard.addView(itemCard);
            }
        }
        layoutTabPanel.addView(recipeCard);
    }

    private void showRecipeEditorDialog(JSONObject existing) {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(10));
        box.setBackgroundColor(ThemeManager.parseColorSafe(theme.surface, Color.parseColor("#11131A")));
        sv.addView(box);

        String initPkg = existing != null ? existing.optString("pkg", "") : "";
        String initName = existing != null ? existing.optString("appName", "") : "";
        String initUri = existing != null ? existing.optString("entryUriTemplate", "") : "";
        String initNote = existing != null ? existing.optString("verifiedStepsNote", "") : "";
        StringBuilder initHints = new StringBuilder();
        if (existing != null) {
            JSONArray ha = existing.optJSONArray("dismissHints");
            if (ha != null) {
                for (int i = 0; i < ha.length(); i++) {
                    String s = ha.optString(i, "").trim();
                    if (!s.isEmpty()) {
                        if (initHints.length() > 0) initHints.append(", ");
                        initHints.append(s);
                    }
                }
            }
        }

        box.addView(makeFieldLabel("Android 包名（必填，如 com.example.shop）"));
        EditText etPkg = makeStyledEdit(initPkg, "com.example.app", false);
        box.addView(etPkg);

        box.addView(makeFieldLabel("应用显示名"));
        EditText etName = makeStyledEdit(initName, "应用名称", false);
        box.addView(etName);

        box.addView(makeFieldLabel("直达 URI 模板（可选，支持 {query} 占位符）"));
        EditText etUri = makeStyledEdit(initUri, "scheme://search?q={query}", false);
        box.addView(etUri);

        box.addView(makeFieldLabel("弹窗自动消除词（英文逗号分隔）"));
        EditText etHints = makeStyledEdit(initHints.toString(), "跳过, 暂不, 关闭", false);
        box.addView(etHints);

        box.addView(makeFieldLabel("已验证操作步骤备注"));
        EditText etSteps = makeStyledEdit(initNote, "描述如何直达或避坑", false);
        etSteps.setSingleLine(false);
        etSteps.setMinLines(2);
        box.addView(etSteps);

        new AlertDialog.Builder(this)
                .setTitle(existing == null ? "➕ 新增应用配方" : "✏ 编辑应用配方")
                .setView(sv)
                .setPositiveButton("💾 保存配方", (d, w) -> {
                    String pkg = etPkg.getText().toString().trim();
                    String appName = etName.getText().toString().trim();
                    String uri = etUri.getText().toString().trim();
                    String hintsRaw = etHints.getText().toString();
                    String note = etSteps.getText().toString().trim();

                    JSONArray hintsArr = new JSONArray();
                    for (String part : hintsRaw.split("[,，]")) {
                        String p = part.trim();
                        if (!p.isEmpty()) hintsArr.put(p);
                    }
                    try {
                        JSONObject raw = new JSONObject()
                                .put("pkg", pkg)
                                .put("appName", appName.isEmpty() ? pkg : appName)
                                .put("entryUriTemplate", uri)
                                .put("dismissHints", hintsArr)
                                .put("verifiedStepsNote", note);
                        JSONObject saved = AppRecipeVault.saveRecipe(MainActivity.this, raw);
                        if (saved == null) {
                            Toast.makeText(MainActivity.this,
                                    "保存失败：请填写合法包名（如 com.example.app）", Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(MainActivity.this,
                                    "已保存配方: " + saved.optString("appName"), Toast.LENGTH_SHORT).show();
                            renderActiveTabPanel();
                        }
                    } catch (Throwable t) {
                        Toast.makeText(MainActivity.this, "保存异常: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * Tab 3: 🎛 控制台（硬件直控 + 跨品牌动态 OEM 调试入口 + Shizuku 隐身供血中枢 & 脱机 TLS 自复活探针）
     */
    private void renderConsoleTab() {
        LinearLayout ctrlCard = makeCard(theme.card, theme.accent, theme.cornerRadiusDp);
        ctrlCard.addView(makeSectionHeader("⚡ 常用系统快捷开关（均支持一键撤回）"));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, dp(6), 0, 0);
        addFlexBtn(row1, "🔦 开启手电筒", "#1B2E25", "#4ADE80",
                v -> runQuickLocal("打开手电筒"));
        addFlexBtn(row1, "🔦 关闭手电筒", "#232736", "#CBD5E1",
                v -> runQuickLocal("关闭手电筒"));
        ctrlCard.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, dp(6), 0, 0);
        addFlexBtn(row2, "🌙 开启勿扰", "#1E2538", "#38BDF8",
                v -> runQuickLocal("开启勿扰"));
        addFlexBtn(row2, "☀ 关闭勿扰", "#1E2538", "#CBD5E1",
                v -> runQuickLocal("关闭勿扰"));
        addFlexBtn(row2, "↩ 撤回上步", "#2C2415", "#FBBF24", v -> {
            Toast.makeText(this, StateSnapshotManager.undoLast(this), Toast.LENGTH_SHORT).show();
            DeviceAssetCard.rescanAndPersist(this);
            renderActiveTabPanel();
        });
        ctrlCard.addView(row2);

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.setPadding(0, dp(6), 0, 0);
        addFlexBtn(row3, "🛡 防检测隐身模式", "#162A22", "#4ADE80",
                v -> runQuickLocal("开启防检测隐身模式"));
        addFlexBtn(row3, "🔓 退出隐身恢复调试", "#17253B", "#38BDF8",
                v -> runQuickLocal("关闭防检测隐身模式"));
        ctrlCard.addView(row3);

        LinearLayout row4 = new LinearLayout(this);
        row4.setOrientation(LinearLayout.HORIZONTAL);
        row4.setPadding(0, dp(6), 0, 0);
        addFlexBtn(row4, "🎯 3秒学习原厂助手", "#251E34", "#C084FC", v -> {
            Toast.makeText(this, "请在 3 秒内呼出你的原厂语音助手窗口...", Toast.LENGTH_LONG).show();
            new Thread(() -> {
                String res = StockAssistantScaffold.learnForegroundAssistantAfterDelay(getApplicationContext(), 3200);
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, res, Toast.LENGTH_LONG).show();
                    renderActiveTabPanel();
                });
            }).start();
        });
        ctrlCard.addView(row4);

        LinearLayout contRow = new LinearLayout(this);
        contRow.setOrientation(LinearLayout.HORIZONTAL);
        contRow.setGravity(Gravity.CENTER_VERTICAL);
        contRow.setPadding(0, dp(10), 0, dp(2));

        LinearLayout contTextCol = new LinearLayout(this);
        contTextCol.setOrientation(LinearLayout.VERTICAL);
        contTextCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvContTitle = new TextView(this);
        tvContTitle.setText("🗣 连续语音对话");
        tvContTitle.setTextColor(Color.parseColor("#F1F5F9"));
        tvContTitle.setTextSize(12.5f);
        tvContTitle.setTypeface(null, Typeface.BOLD);

        TextView tvContDesc = new TextView(this);
        tvContDesc.setText("播报精简回复并在 350ms 回声保护后自动进入下一轮聆听（连续 2 次静默自动停止）");
        tvContDesc.setTextColor(Color.parseColor("#94A3B8"));
        tvContDesc.setTextSize(11f);
        contTextCol.addView(tvContTitle);
        contTextCol.addView(tvContDesc);

        Switch swContVoice = new Switch(this);
        swContVoice.setChecked(ConfigManager.isContinuousVoiceMode(this));
        swContVoice.setOnCheckedChangeListener((btn, checked) -> {
            ConfigManager.setContinuousVoiceMode(this, checked);
            if (!checked) {
                manualVoiceStop = true;
                CommandCoordinator.cancelPendingContinuousVoiceTurn();
            }
            Toast.makeText(this,
                    checked ? "🗣 已开启连续语音对话" : "🔇 已关闭连续语音对话",
                    Toast.LENGTH_SHORT).show();
        });
        contRow.addView(contTextCol);
        contRow.addView(swContVoice);
        ctrlCard.addView(contRow);

        TextView tvHwTip = new TextView(this);
        tvHwTip.setText("提示：机型专属硬件开关无需硬编码，直接让 AI 助手实测并写入「已学会的快捷操作」或放入 oem-recipes/*.json 即可本地秒执行。");
        tvHwTip.setTextColor(Color.parseColor("#64748B"));
        tvHwTip.setTextSize(11f);
        tvHwTip.setPadding(0, dp(6), 0, 0);
        ctrlCard.addView(tvHwTip);

        layoutTabPanel.addView(ctrlCard);

        // 动态跨品牌 OEM 特权协同调试区（零硬编码单一品牌，日常由 AI 助手在对话中自动调度）
        LinearLayout oemCard = makeCard(theme.card, "#C084FC", theme.cornerRadiusDp);
        oemCard.addView(makeSectionHeader("🤖 手机自带系统 AI 入口（自动扫描）"));
        TextView oemHint = new TextView(this);
        oemHint.setText("日常只需直接跟「💬 AI 助手」对话即可自动调度，无需手动点按钮；下方仅展示本机探测到的系统 AI 入口用于调试。");
        oemHint.setTextColor(Color.parseColor("#94A3B8"));
        oemHint.setTextSize(11.5f);
        oemHint.setPadding(0, dp(4), 0, dp(6));
        oemCard.addView(oemHint);

        JSONArray oemMatrix = OemPrivilegeDiscovery.discoverAll(this);
        if (oemMatrix.length() == 0) {
            TextView tvEmptyOem = new TextView(this);
            tvEmptyOem.setText("当前机型未探测到厂商预装高权限 AI 包，将全量走 ShellMind 自有底层通道。");
            tvEmptyOem.setTextColor(Color.parseColor("#94A3B8"));
            tvEmptyOem.setTextSize(12f);
            oemCard.addView(tvEmptyOem);
        } else {
            for (int i = 0; i < oemMatrix.length(); i++) {
                JSONObject item = oemMatrix.optJSONObject(i);
                if (item == null) continue;
                final String role = item.optString("role", OemPrivilegeDiscovery.ROLE_AGENT_GUI);
                final String label = item.optString("name", item.optString("pkg"));
                boolean callable = item.optBoolean("callable", false);

                LinearLayout oRow = new LinearLayout(this);
                oRow.setOrientation(LinearLayout.HORIZONTAL);
                oRow.setGravity(Gravity.CENTER_VERTICAL);
                oRow.setPadding(0, dp(4), 0, dp(4));

                TextView tvO = new TextView(this);
                tvO.setText("• " + label + " [" + role + "]\n  " + item.optString("pkg"));
                tvO.setTextColor(Color.parseColor("#E2E8F0"));
                tvO.setTextSize(11.5f);
                tvO.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                oRow.addView(tvO);

                if (callable) {
                    Button btnInvoke = makeActionBtn("调试", "#1F2238", "#C084FC");
                    btnInvoke.setLayoutParams(new LinearLayout.LayoutParams(dp(64), dp(32)));
                    btnInvoke.setOnClickListener(v -> new Thread(() -> {
                        String msg = OemPrivilegeDiscovery.invokeByRole(getApplicationContext(), role, "");
                        runOnUiThread(() -> Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show());
                    }).start());
                    oRow.addView(btnInvoke);
                }
                oemCard.addView(oRow);
            }
        }
        layoutTabPanel.addView(oemCard);

        // 内置权限共享（可免装原版 Shizuku）
        LinearLayout shzCard = makeCard(theme.card, "#38BDF8", theme.cornerRadiusDp);
        boolean hubAlive = ShizukuCompatHub.isHubAlive();
        shzCard.addView(makeSectionHeader("🔌 内置权限共享（可免装 Shizuku）· " + (hubAlive ? "🟢 运行中 (uid=2000)" : "⚪ 待命（进游戏零驻留）")));

        TextView tvShzHint = new TextView(this);
        tvShzHint.setText("无需安装原版 Shizuku 即可规避部分检测；勾选下方需要权限的应用即可共享，点击「防检测隐身模式」可立即断供隐藏，需要连电脑调试时点击「退出隐身恢复调试」即可一键恢复隐藏的开发者选项与 USB 调试。");
        tvShzHint.setTextColor(Color.parseColor("#94A3B8"));
        tvShzHint.setTextSize(11.5f);
        tvShzHint.setPadding(0, dp(4), 0, dp(6));
        shzCard.addView(tvShzHint);

        LinearLayout reviveRow = new LinearLayout(this);
        reviveRow.setOrientation(LinearLayout.HORIZONTAL);
        reviveRow.setPadding(0, dp(2), 0, dp(8));
        addFlexBtn(reviveRow, "⚡ 本机无线调试唤醒", "#152936", "#38BDF8", v -> {
            Toast.makeText(this, "正在扫描本机调试端口并唤醒共享权限...", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                SelfAdbReviver.ReviveResult r = SelfAdbReviver.autoEnsureShizukuHub(getApplicationContext(), true);
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, r.detail, Toast.LENGTH_LONG).show();
                    updateModeButton();
                    renderActiveTabPanel();
                });
            }).start();
        });
        addFlexBtn(reviveRow, "📋 复制电脑启动命令", "#1E2538", "#CBD5E1", v -> {
            String cmd = "adb shell \"" + ShizukuCompatHub.buildAppProcessBootCommand(this) + "\"";
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("shizuku_hub_boot", cmd));
            }
            Toast.makeText(this, "已复制内置权限共享启动命令到剪贴板", Toast.LENGTH_SHORT).show();
        });
        shzCard.addView(reviveRow);

        Button btnPurePhonePairConsole = makeActionBtn("📱 纯手机 6 位码配对无线调试（免电脑首次激活）", "#162A22", "#4ADE80");
        LinearLayout.LayoutParams pplp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        pplp.setMargins(0, 0, 0, dp(8));
        btnPurePhonePairConsole.setLayoutParams(pplp);
        btnPurePhonePairConsole.setOnClickListener(v -> startWirelessAdbPairingWithPermissionCheck());
        shzCard.addView(btnPurePhonePairConsole);

        List<ShizukuCompatHub.ClientAppInfo> shzClients = ShizukuCompatHub.scanShizukuClientApps(this);
        for (ShizukuCompatHub.ClientAppInfo client : shzClients) {
            if ("io.github.shellmind".equals(client.packageName)) continue;
            LinearLayout cRow = new LinearLayout(this);
            cRow.setOrientation(LinearLayout.HORIZONTAL);
            cRow.setGravity(Gravity.CENTER_VERTICAL);
            cRow.setPadding(0, dp(4), 0, dp(4));

            TextView tvC = new TextView(this);
            tvC.setText("• " + client.label + "  (" + client.packageName + ")");
            tvC.setTextColor(Color.parseColor("#E2E8F0"));
            tvC.setTextSize(12f);
            tvC.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Switch swC = new Switch(this);
            swC.setChecked(client.allowed);
            swC.setOnCheckedChangeListener((btn, checked) ->
                    ShizukuCompatHub.setClientAllowed(this, client.packageName, checked));

            cRow.addView(tvC);
            cRow.addView(swC);
            shzCard.addView(cRow);
        }
        layoutTabPanel.addView(shzCard);
    }

    /**
     * Tab 3: 📒 双账本记忆 (一本多相瞬态跑腿账本 PocketLedger + SQLite FTS5 + USER.md)
     */
    private void renderMemoryTab() {
        // 1. 临时备忘与取件码
        LinearLayout pktCard = makeCard(theme.card, theme.accent, theme.cornerRadiusDp);
        pktCard.addView(makeSectionHeader("📦 临时备忘与取件码（到期自动清理，不占长期记忆）"));

        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setPadding(0, dp(8), 0, dp(6));
        EditText etPkt = makeStyledEdit("", "输入取件码或临时待办（如 菜鸟驿站 5-2-1088）...", false);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        elp.setMarginEnd(dp(6));
        etPkt.setLayoutParams(elp);
        Button btnAddPkt = makeActionBtn("+ 记下来", theme.accent, "#FFFFFF");
        btnAddPkt.setLayoutParams(new LinearLayout.LayoutParams(dp(88), dp(38)));
        btnAddPkt.setOnClickListener(v -> {
            String txt = etPkt.getText().toString().trim();
            if (!txt.isEmpty()) {
                DualMemoryVault.addPocketItem(this, "pickup",
                        txt.length() > 18 ? txt.substring(0, 18) : txt, txt, 24);
                renderActiveTabPanel();
            }
        });
        addRow.addView(etPkt);
        addRow.addView(btnAddPkt);
        pktCard.addView(addRow);

        JSONArray activePkts = DualMemoryVault.loadPocketItems(this, true);
        if (activePkts.length() == 0) {
            TextView empty = new TextView(this);
            empty.setText("当前暂无待办或取件码（收到快递通知时也会自动帮你记下来）。");
            empty.setTextColor(Color.parseColor("#94A3B8"));
            empty.setTextSize(12f);
            pktCard.addView(empty);
        } else {
            for (int i = 0; i < activePkts.length(); i++) {
                JSONObject item = activePkts.optJSONObject(i);
                if (item == null) continue;
                final String id = item.optString("id");
                LinearLayout itemRow = new LinearLayout(this);
                itemRow.setOrientation(LinearLayout.HORIZONTAL);
                itemRow.setGravity(Gravity.CENTER_VERTICAL);
                itemRow.setPadding(0, dp(4), 0, dp(4));

                TextView tvInfo = new TextView(this);
                tvInfo.setText("• [" + item.optString("lens") + "] " + item.optString("topic")
                        + "\n  " + item.optString("note"));
                tvInfo.setTextColor(Color.parseColor("#F1F5F9"));
                tvInfo.setTextSize(12.5f);
                tvInfo.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                Button btnDone = makeActionBtn("✓ 划掉", "#1B2E25", "#4ADE80");
                btnDone.setLayoutParams(new LinearLayout.LayoutParams(dp(64), dp(32)));
                btnDone.setOnClickListener(v -> {
                    DualMemoryVault.markPocketDone(this, id);
                    renderActiveTabPanel();
                });

                itemRow.addView(tvInfo);
                itemRow.addView(btnDone);
                pktCard.addView(itemRow);
            }
        }
        layoutTabPanel.addView(pktCard);

        // 2. SQLite FTS 全文检索测试 + USER.md 机主长期记忆编辑
        LinearLayout memCard = makeCard(theme.card, theme.border, theme.cornerRadiusDp);
        boolean ftsOk = DualMemoryVault.isFts5Supported(this);
        String ftsLabel = DualMemoryVault.getFtsEngineLabel(this);
        memCard.addView(makeSectionHeader("🧠 长期偏好与习惯（USER.md + 本地全文搜索 " + ftsLabel + "=" + (ftsOk ? "已启用" : "降级") + "）"));

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setPadding(0, dp(6), 0, dp(6));
        EditText etFts = makeStyledEdit("", "输入关键词搜索长期记忆 (" + ftsLabel + ")...", false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        slp.setMarginEnd(dp(6));
        etFts.setLayoutParams(slp);
        Button btnSearch = makeActionBtn("全文检索", "#1E293B", "#38BDF8");
        btnSearch.setLayoutParams(new LinearLayout.LayoutParams(dp(86), dp(38)));
        TextView tvSearchRes = new TextView(this);
        tvSearchRes.setTextColor(Color.parseColor("#38BDF8"));
        tvSearchRes.setTextSize(11.5f);
        tvSearchRes.setTypeface(Typeface.MONOSPACE);
        btnSearch.setOnClickListener(v -> {
            String q = etFts.getText().toString().trim();
            JSONArray hits = DualMemoryVault.searchMemoryFts(this, q, 5);
            tvSearchRes.setText("检索命中 " + hits.length() + " 条:\n" + hits.toString());
        });
        searchRow.addView(etFts);
        searchRow.addView(btnSearch);
        memCard.addView(searchRow);
        memCard.addView(tvSearchRes);

        memCard.addView(makeFieldLabel("USER.md（记录你的个人习惯，可直接编辑，最多 2000 字）"));
        EditText etUserMd = makeStyledEdit(DualMemoryVault.readUserMarkdown(this), "编辑 USER.md...", false);
        etUserMd.setSingleLine(false);
        etUserMd.setMinLines(5);
        etUserMd.setMaxLines(10);
        etUserMd.setTextSize(12f);
        memCard.addView(etUserMd);

        Button btnSaveMd = makeActionBtn("💾 保存习惯设置", theme.accent, "#FFFFFF");
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(38));
        mlp.setMargins(0, dp(8), 0, 0);
        btnSaveMd.setLayoutParams(mlp);
        btnSaveMd.setOnClickListener(v -> {
            DualMemoryVault.writeUserMarkdown(this, etUserMd.getText().toString());
            DualMemoryVault.resetFrozenSessionCache();
            Toast.makeText(this, "个人习惯已保存并更新本地索引", Toast.LENGTH_SHORT).show();
        });
        memCard.addView(btnSaveMd);
        layoutTabPanel.addView(memCard);
    }

    /**
     * Tab 2: 🖥 电脑联动 (dsh-exoskeleton 双向无线联动中心)
     */
    private void renderExoTab() {
        if (ConfigManager.isPartEnabled(this, "exo-remote")) {
            MobileCompanionServer.ensureStarted(getApplicationContext());
        }
        if (!ConfigManager.isExoPaired(this)) {
            renderExoUnpairedState();
        } else {
            renderExoPairedState();
        }
    }

    private void renderExoUnpairedState() {
        LinearLayout card = makeCard(theme.card, theme.accent, theme.cornerRadiusDp);
        card.addView(makeSectionHeader("🔗 第 1 步：10 秒无线连上你的电脑（同 Wi-Fi 或手机开热点）"));

        TextView tvSub = new TextView(this);
        tvSub.setText("手机和电脑连同一个 Wi-Fi（或手机开热点给电脑）即可无线配对，无需记 IP 或端口。");
        tvSub.setTextColor(Color.parseColor("#CBD5E1"));
        tvSub.setTextSize(12f);
        tvSub.setPadding(0, dp(4), 0, dp(8));
        card.addView(tvSub);

        final TextView tvScanStatus = new TextView(this);
        tvScanStatus.setText("准备就绪：点击下方按钮自动搜寻同网络电脑，或用 6 位配对码直连");
        tvScanStatus.setTextColor(Color.parseColor("#94A3B8"));
        tvScanStatus.setTextSize(11.8f);
        tvScanStatus.setPadding(0, 0, 0, dp(8));

        Button btnAutoFind = makeActionBtn("📡 自动搜寻并连接同网络电脑", theme.accent, "#FFFFFF");
        LinearLayout.LayoutParams aflp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
        aflp.setMargins(0, 0, 0, dp(8));
        btnAutoFind.setLayoutParams(aflp);
        btnAutoFind.setOnClickListener(v -> {
            tvScanStatus.setText("📡 正在搜寻同 Wi-Fi / 热点局域网中的电脑...");
            tvScanStatus.setTextColor(Color.parseColor("#FBBF24"));
            new Thread(() -> {
                String res = ExoRemoteClient.discoverDesktopExoUrl(getApplicationContext());
                ExoRemoteClient.ProbeStatus ps = ExoRemoteClient.probeAndFetchState(getApplicationContext(), false);
                runOnUiThread(() -> {
                    if (ConfigManager.isExoPaired(MainActivity.this) && ps.authorized) {
                        Toast.makeText(MainActivity.this, "✅ 已连上电脑！", Toast.LENGTH_SHORT).show();
                        refreshModelSpinner();
                        renderActiveTabPanel();
                        return;
                    }
                    String tip = res;
                    if (ps.reachable && !ps.authorized) {
                        tip = "🟢 已找到同网络电脑！请在电脑端点「搜寻手机」并输入下方 6 位配对码，或点击「剪贴板导入配对 / 扫码连接」。";
                    }
                    tvScanStatus.setText(tip);
                    tvScanStatus.setTextColor(Color.parseColor(ps.reachable ? "#38BDF8" : "#FBBF24"));
                    Toast.makeText(MainActivity.this, tip, Toast.LENGTH_LONG).show();
                });
            }).start();
        });
        card.addView(btnAutoFind);
        card.addView(tvScanStatus);

        // Clear 6-digit pairing code box
        LinearLayout codeBox = makeCard("#0F1522", "#26334D", 10);
        TextView tvCodeTitle = new TextView(this);
        tvCodeTitle.setText("🔑 6 位数字配对码");
        tvCodeTitle.setTextColor(Color.parseColor("#E2E8F0"));
        tvCodeTitle.setTextSize(12.5f);
        tvCodeTitle.setTypeface(null, Typeface.BOLD);
        codeBox.addView(tvCodeTitle);

        TextView tvCodeHint = new TextView(this);
        tvCodeHint.setText("电脑端装了 DSH 外骨骼工作台？在电脑上点搜寻手机、输入这 6 位数字即可，无需查 IP 或端口");
        tvCodeHint.setTextColor(Color.parseColor("#94A3B8"));
        tvCodeHint.setTextSize(11.5f);
        tvCodeHint.setPadding(0, dp(3), 0, dp(6));
        codeBox.addView(tvCodeHint);

        LinearLayout codeRow = new LinearLayout(this);
        codeRow.setOrientation(LinearLayout.HORIZONTAL);
        codeRow.setGravity(Gravity.CENTER_VERTICAL);

        final TextView tvBigCode = new TextView(this);
        tvBigCode.setText(ConfigManager.getOrCreateHubPairCode(this));
        tvBigCode.setTextColor(Color.parseColor("#38BDF8"));
        tvBigCode.setTextSize(22f);
        tvBigCode.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvBigCode.setLetterSpacing(0.18f);
        tvBigCode.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnRefreshCode = makeActionBtn("刷新", "#1E293B", "#38BDF8");
        btnRefreshCode.setTextSize(12f);
        btnRefreshCode.setLayoutParams(new LinearLayout.LayoutParams(dp(68), dp(34)));
        btnRefreshCode.setOnClickListener(v -> {
            String nextCode = ConfigManager.regenerateHubPairCode(MainActivity.this);
            tvBigCode.setText(nextCode);
            Toast.makeText(MainActivity.this, "已刷新 6 位配对码: " + nextCode, Toast.LENGTH_SHORT).show();
        });
        codeRow.addView(tvBigCode);
        codeRow.addView(btnRefreshCode);
        codeBox.addView(codeRow);
        card.addView(codeBox);

        Button btnCopyAiCard = makeActionBtn("📋 复制一句话，连电脑上的任意 AI（Claude / Cursor / 反重力等）", "#172536", "#38BDF8");
        btnCopyAiCard.setTextSize(12f);
        LinearLayout.LayoutParams aclp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
        aclp.setMargins(0, dp(8), 0, dp(6));
        btnCopyAiCard.setLayoutParams(aclp);
        btnCopyAiCard.setOnClickListener(v -> {
            if (ConfigManager.isPartEnabled(this, "exo-remote")) {
                MobileCompanionServer.ensureStarted(getApplicationContext());
            }
            copyPlainTextToClipboard("shellmind_ai_onboarding", buildAiOnboardingCardText(this),
                    "已复制！直接粘贴发送给电脑上的任意 AI 即可无线连接手机");
        });
        card.addView(btnCopyAiCard);

        Button btnImportOrScan = makeActionBtn("📥 剪贴板导入配对 / 扫码连接", "#1A2233", "#E2E8F0");
        btnImportOrScan.setTextSize(12f);
        LinearLayout.LayoutParams islp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(38));
        islp.setMargins(0, 0, 0, dp(8));
        btnImportOrScan.setLayoutParams(islp);
        btnImportOrScan.setOnClickListener(v -> openImportPairingOrScanDialog());
        card.addView(btnImportOrScan);

        // Collapsed manual drawer
        Button btnToggleManual = makeActionBtn(
                (exoManualDrawerExpanded ? "▴ " : "▾ ") + "手动填写连接地址（仅自动搜寻失败时使用）",
                "#141824", "#94A3B8");
        btnToggleManual.setTextSize(11.5f);
        btnToggleManual.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(34)));
        btnToggleManual.setOnClickListener(v -> {
            exoManualDrawerExpanded = !exoManualDrawerExpanded;
            renderActiveTabPanel();
        });
        card.addView(btnToggleManual);

        if (exoManualDrawerExpanded) {
            card.addView(buildManualConnectionForm(false));
        }
        layoutTabPanel.addView(card);

        // Preview of 3 ways to collaborate once paired
        LinearLayout previewCard = makeCard(theme.card, theme.border, theme.cornerRadiusDp);
        previewCard.addView(makeSectionHeader("✨ 连上电脑后，你可以这样双向配合"));
        String[] ways = {
                "1️⃣ 手机遥控电脑干活 & 随手拍传电脑\n躺在床头或出门在外，打字/说话指挥电脑做事；拍照或选图直接飞进电脑预览窗口。",
                "2️⃣ 电脑指挥手机后台隐身查 App\n坐在电脑前对电脑 AI 开口，这台手机会在看不见的后台屏幕里自动查好软件并回传截图，绝不抢手机屏幕。",
                "3️⃣ 手机日常聊天借用电脑大脑\n无需单独给手机买模型密钥，海外节点受限时自动切换电脑接力回答。"
        };
        for (String w : ways) {
            TextView tvWay = new TextView(this);
            tvWay.setText(w);
            tvWay.setTextColor(Color.parseColor("#CBD5E1"));
            tvWay.setTextSize(12f);
            tvWay.setPadding(0, dp(7), 0, dp(2));
            previewCard.addView(tvWay);
        }
        layoutTabPanel.addView(previewCard);
    }

    private void renderExoPairedState() {
        // Slim green status bar with right toggle ⚙ 连接设置
        LinearLayout headerStrip = makeCard("#10251B", "#22C55E", theme.cornerRadiusDp);
        headerStrip.setOrientation(LinearLayout.HORIZONTAL);
        headerStrip.setGravity(Gravity.CENTER_VERTICAL);
        headerStrip.setPadding(dp(12), dp(8), dp(10), dp(8));

        TextView tvConnected = new TextView(this);
        tvConnected.setText("🟢 已连上你的电脑（双向无线联动已就绪）");
        tvConnected.setTextColor(Color.parseColor("#4ADE80"));
        tvConnected.setTextSize(12.5f);
        tvConnected.setTypeface(null, Typeface.BOLD);
        tvConnected.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnConnSettings = makeActionBtn(exoSettingsOpen ? "✕ 收起" : "⚙ 连接设置", "#183326", "#E2E8F0");
        btnConnSettings.setTextSize(11.5f);
        btnConnSettings.setPadding(dp(10), 0, dp(10), 0);
        btnConnSettings.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)));
        btnConnSettings.setOnClickListener(v -> {
            exoSettingsOpen = !exoSettingsOpen;
            renderActiveTabPanel();
        });
        headerStrip.addView(tvConnected);
        headerStrip.addView(btnConnSettings);
        layoutTabPanel.addView(headerStrip);

        if (exoSettingsOpen) {
            LinearLayout cfgCard = makeCard(theme.card, "#38BDF8", theme.cornerRadiusDp);
            cfgCard.addView(makeSectionHeader("⚙ 连接与配对设置"));
            cfgCard.addView(buildManualConnectionForm(true));
            layoutTabPanel.addView(cfgCard);
        }

        // Card 1: 手机遥控电脑干活 & 随手拍传电脑
        renderExoRemoteAndPhotoCard();

        // Card 2: 从电脑指挥这台手机后台查 App
        renderExoPhoneErrandCard();

        // Card 3: 手机日常聊天借用电脑大脑
        renderExoBrainShareCard();

        // Collapsed Bottom Drawer
        renderExoAdvancedDrawer();
    }

    private LinearLayout buildManualConnectionForm(boolean includePairedActions) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(8), 0, 0);

        if (includePairedActions) {
            LinearLayout topTools = new LinearLayout(this);
            topTools.setOrientation(LinearLayout.HORIZONTAL);
            topTools.setPadding(0, 0, 0, dp(6));
            addFlexBtn(topTools, "📡 重新搜寻电脑", "#152936", "#38BDF8", v -> {
                Toast.makeText(this, "📡 正在重新搜寻同网络电脑...", Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    String res = ExoRemoteClient.discoverDesktopExoUrl(getApplicationContext());
                    runOnUiThread(() -> {
                        Toast.makeText(MainActivity.this, res, Toast.LENGTH_LONG).show();
                        renderActiveTabPanel();
                    });
                }).start();
            });
            addFlexBtn(topTools, "📥 导入 / 扫码", "#1E293B", "#E2E8F0", v -> openImportPairingOrScanDialog());
            box.addView(topTools);

            LinearLayout pairBar = new LinearLayout(this);
            pairBar.setOrientation(LinearLayout.HORIZONTAL);
            pairBar.setGravity(Gravity.CENTER_VERTICAL);
            pairBar.setPadding(0, dp(2), 0, dp(6));
            final TextView tvCodeInline = new TextView(this);
            tvCodeInline.setText("6 位配对码：" + ConfigManager.getOrCreateHubPairCode(this));
            tvCodeInline.setTextColor(Color.parseColor("#38BDF8"));
            tvCodeInline.setTextSize(12.5f);
            tvCodeInline.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tvCodeInline.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Button btnReCode = makeActionBtn("刷新码", "#1E293B", "#38BDF8");
            btnReCode.setTextSize(11f);
            btnReCode.setLayoutParams(new LinearLayout.LayoutParams(dp(64), dp(28)));
            btnReCode.setOnClickListener(v -> {
                String nc = ConfigManager.regenerateHubPairCode(MainActivity.this);
                tvCodeInline.setText("6 位配对码：" + nc);
            });
            pairBar.addView(tvCodeInline);
            pairBar.addView(btnReCode);
            box.addView(pairBar);

            Button btnCard = makeActionBtn("📋 复制 AI 接入引导卡", "#172536", "#38BDF8");
            btnCard.setTextSize(11.5f);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(34));
            clp.setMargins(0, 0, 0, dp(6));
            btnCard.setLayoutParams(clp);
            btnCard.setOnClickListener(v -> copyPlainTextToClipboard(
                    "shellmind_ai_onboarding",
                    buildAiOnboardingCardText(this),
                    "已复制 AI 接入引导卡"));
            box.addView(btnCard);
        }

        box.addView(makeFieldLabel("电脑端连接地址 (URL)"));
        EditText etUrl = makeStyledEdit(ConfigManager.getHubUrl(this), "如 http://192.168.1.50:8952/api/workbench-v2", false);
        box.addView(etUrl);

        box.addView(makeFieldLabel("访问密钥 (Bearer Token)"));
        EditText etToken = makeStyledEdit(ConfigManager.getHubToken(this), "填入电脑端配对密钥", true);
        box.addView(etToken);

        box.addView(makeFieldLabel("指定工作区目录 (Workspace，可选)"));
        EditText etWs = makeStyledEdit(ConfigManager.getHubWorkspace(this), "留空默认当前活跃工作区", false);
        box.addView(etWs);

        LinearLayout saveRow = new LinearLayout(this);
        saveRow.setOrientation(LinearLayout.HORIZONTAL);
        saveRow.setPadding(0, dp(8), 0, 0);
        addFlexBtn(saveRow, "💾 保存连接参数", theme.accent, "#FFFFFF", v -> {
            ConfigManager.saveExoPairing(this,
                    etUrl.getText().toString(), etToken.getText().toString(), etWs.getText().toString());
            ExoRemoteClient.startOrEnsureMobileWorkerLoop(getApplicationContext());
            refreshModelSpinner();
            Toast.makeText(this, "连接参数已保存", Toast.LENGTH_SHORT).show();
            renderActiveTabPanel();
        });
        if (includePairedActions) {
            addFlexBtn(saveRow, "🔓 断开配对", "#2D1820", "#F87171", v -> {
                ConfigManager.saveExoPairing(this, "", "", "");
                exoSettingsOpen = false;
                exoAdvancedDrawerOpen = false;
                refreshModelSpinner();
                Toast.makeText(this, "已清除本地电脑配对参数", Toast.LENGTH_SHORT).show();
                renderActiveTabPanel();
            });
        }
        box.addView(saveRow);

        Button btnGetExo = makeActionBtn("🌐 获取电脑端 DSH 外骨骼工作台 ↗", "#182234", "#38BDF8");
        btnGetExo.setTextSize(11.5f);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(34));
        glp.setMargins(0, dp(8), 0, 0);
        btnGetExo.setLayoutParams(glp);
        btnGetExo.setOnClickListener(v -> {
            String url = "https://github.com/WeiQiLuo-HIAS/dsh-exoskeleton";
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Throwable t) {
                Toast.makeText(this, "请用浏览器打开: " + url, Toast.LENGTH_LONG).show();
            }
        });
        box.addView(btnGetExo);
        return box;
    }

    private void renderExoRemoteAndPhotoCard() {
        LinearLayout card = makeCard(theme.card, theme.accent, theme.cornerRadiusDp);
        card.addView(makeSectionHeader("📱 手机遥控电脑干活 & 随手拍传电脑"));

        TextView tvGuide = new TextView(this);
        tvGuide.setText("直接在这里打字或说话给电脑派活；或拍下手写草图、白板笔记、报错画面，照片会直接飞进电脑右侧预览窗口并叫醒电脑 AI 处理。");
        tvGuide.setTextColor(Color.parseColor("#CBD5E1"));
        tvGuide.setTextSize(12f);
        tvGuide.setPadding(0, dp(4), 0, dp(8));
        card.addView(tvGuide);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(0, 0, 0, dp(8));

        final EditText etRemote = makeStyledEdit(exoRemoteInputDraft,
                "给电脑下指令，如：帮我跑下测试 / 按刚拍的草图改界面…", false);
        etRemote.setSingleLine(false);
        etRemote.setMaxLines(3);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        rlp.setMarginEnd(dp(6));
        etRemote.setLayoutParams(rlp);
        etRemote.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                exoRemoteInputDraft = s != null ? s.toString() : "";
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });

        final Button btnMicRemote = makeActionBtn("🎙", "#182420", "#4ADE80");
        btnMicRemote.setTextSize(15f);
        btnMicRemote.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        inputRow.addView(etRemote);
        inputRow.addView(btnMicRemote);
        card.addView(inputRow);

        // Live dynamic & pending question container inside Card 1
        final LinearLayout dynBox = makeCard("#0E1420", "#22304A", 10);
        LinearLayout dynHeader = new LinearLayout(this);
        dynHeader.setOrientation(LinearLayout.HORIZONTAL);
        dynHeader.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvDynTitle = new TextView(this);
        tvDynTitle.setText("📺 电脑当前动态 & 待你拍板");
        tvDynTitle.setTextColor(Color.parseColor("#38BDF8"));
        tvDynTitle.setTextSize(12.5f);
        tvDynTitle.setTypeface(null, Typeface.BOLD);
        tvDynTitle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnRefreshDyn = makeActionBtn("🔄 刷新动态", "#182234", "#38BDF8");
        btnRefreshDyn.setTextSize(11f);
        btnRefreshDyn.setPadding(dp(10), 0, dp(10), 0);
        btnRefreshDyn.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)));
        dynHeader.addView(tvDynTitle);
        dynHeader.addView(btnRefreshDyn);
        dynBox.addView(dynHeader);

        final TextView tvDynSummary = new TextView(this);
        tvDynSummary.setText(exoLastDynSummary.isEmpty() ? "⏳ 正在同步电脑最新状态..." : exoLastDynSummary);
        tvDynSummary.setTextColor(Color.parseColor("#E2E8F0"));
        tvDynSummary.setTextSize(12f);
        tvDynSummary.setPadding(0, dp(6), 0, dp(2));
        dynBox.addView(tvDynSummary);

        final LinearLayout boxPendingQuestions = new LinearLayout(this);
        boxPendingQuestions.setOrientation(LinearLayout.VERTICAL);
        boxPendingQuestions.setVisibility(View.GONE);
        dynBox.addView(boxPendingQuestions);

        btnMicRemote.setOnClickListener(v -> startExoVoiceRemoteCapture(etRemote, btnMicRemote, tvDynSummary));

        LinearLayout actionRow1 = new LinearLayout(this);
        actionRow1.setOrientation(LinearLayout.HORIZONTAL);
        actionRow1.setPadding(0, 0, 0, dp(6));
        addFlexBtn(actionRow1, "🚀 发给电脑立即执行", theme.accent, "#FFFFFF", v -> {
            String cmd = etRemote.getText().toString().trim();
            if (cmd.isEmpty()) {
                Toast.makeText(this, "请先输入或说出要让电脑执行的指令", Toast.LENGTH_SHORT).show();
                return;
            }
            etRemote.setText("");
            exoRemoteInputDraft = "";
            tvDynSummary.setText("⏳ 正在发往电脑立即执行：" + cmd);
            new Thread(() -> {
                HarnessSessionStore.SessionMeta meta =
                        HarnessSessionStore.ensureActiveSession(getApplicationContext());
                ExoRemoteClient.DelegateResult dr = ExoRemoteClient.delegatePromptToExo(
                        getApplicationContext(), cmd, false, meta.id, meta.title);
                handleCard1DelegateResult(meta.id, dr, tvDynSummary, true, true);
            }).start();
        });
        addFlexBtn(actionRow1, "📝 记入电脑待办草稿", "#13232C", "#38BDF8", v -> {
            String draft = etRemote.getText().toString().trim();
            if (!draft.isEmpty()) {
                etRemote.setText("");
                exoRemoteInputDraft = "";
                sendPrefixedExoCommandAsync("草稿：", draft, tvDynSummary);
            } else {
                dispatchExoQuickPrefixedCommand(
                        "草稿：",
                        "📝 记入电脑待办草稿",
                        "输入想记下的想法或待办事项，会直接保存到电脑端",
                        tvDynSummary);
            }
        });
        card.addView(actionRow1);

        LinearLayout actionRow2 = new LinearLayout(this);
        actionRow2.setOrientation(LinearLayout.HORIZONTAL);
        actionRow2.setPadding(0, 0, 0, dp(8));
        addFlexBtn(actionRow2, "📷 拍照飞进电脑窗口", "#162A22", "#4ADE80",
                v -> launchCameraCapture(CAMERA_MODE_EXO));
        addFlexBtn(actionRow2, "🖼 选相册图传电脑", "#1E2538", "#CBD5E1", v -> {
            pendingSandboxUploadAfterPick = true;
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
            pick.setType("image/*");
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(pick, "选择要传给电脑的图片"), REQ_PICK_IMAGE);
        });
        card.addView(actionRow2);
        card.addView(dynBox);
        layoutTabPanel.addView(card);

        final Runnable refreshAction = () -> {
            tvDynSummary.setText("⏳ 正在刷新电脑最新动态...");
            new Thread(() -> {
                ExoRemoteClient.ProbeStatus ps = ExoRemoteClient.probeAndFetchState(getApplicationContext(), false);
                String summary = formatHumanExoDynamics(ps);
                runOnUiThread(() -> {
                    exoLastDynSummary = summary;
                    tvDynSummary.setText(summary);
                    renderPendingQuestionsBox(boxPendingQuestions, ps, tvDynSummary);
                });
            }).start();
        };
        btnRefreshDyn.setOnClickListener(v -> refreshAction.run());
        refreshAction.run();
    }

    private void renderExoPhoneErrandCard() {
        LinearLayout card = makeCard(theme.card, theme.border, theme.cornerRadiusDp);
        card.addView(makeSectionHeader("💻 从电脑指挥这台手机后台查 App"));

        TextView tvGuide = new TextView(this);
        tvGuide.setText("不用碰手机！直接坐在电脑前对你的电脑 AI 说下面这类话，这台手机就会在看不见的后台屏幕里自动打开软件查好并把截图传回电脑：");
        tvGuide.setTextColor(Color.parseColor("#CBD5E1"));
        tvGuide.setTextSize(12f);
        tvGuide.setPadding(0, dp(4), 0, dp(8));
        card.addView(tvGuide);

        final String ex1 = "用我连着的手机在后台打开【某应用】搜一下【关键词】，把结果和截图带回来";
        final String ex2 = "在手机后台打开指定页面，截张真机画面传回电脑预览窗口核对排版";

        Button btnEx1 = makeActionBtn("📋 示例 1：“" + ex1 + "”", "#151B28", "#93C5FD");
        btnEx1.setTextSize(11.5f);
        btnEx1.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        btnEx1.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams e1lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        e1lp.setMargins(0, 0, 0, dp(6));
        btnEx1.setLayoutParams(e1lp);
        btnEx1.setOnClickListener(v -> copyPlainTextToClipboard("exo_errand_1", ex1, "已复制示例话术 1，可直接发给电脑 AI"));
        card.addView(btnEx1);

        Button btnEx2 = makeActionBtn("📋 示例 2：“" + ex2 + "”", "#151B28", "#93C5FD");
        btnEx2.setTextSize(11.5f);
        btnEx2.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        btnEx2.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams e2lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        e2lp.setMargins(0, 0, 0, dp(8));
        btnEx2.setLayoutParams(e2lp);
        btnEx2.setOnClickListener(v -> copyPlainTextToClipboard("exo_errand_2", ex2, "已复制示例话术 2，可直接发给电脑 AI"));
        card.addView(btnEx2);

        boolean bgReady = PrivilegeExecutor.isShizukuGranted();
        if (bgReady) {
            TextView tvReady = new TextView(this);
            tvReady.setText("✅ 本机后台隐身屏幕已就绪（查 App 时绝不抢你当前手机屏幕）");
            tvReady.setTextColor(Color.parseColor("#4ADE80"));
            tvReady.setTextSize(12f);
            tvReady.setTypeface(null, Typeface.BOLD);
            tvReady.setBackgroundColor(Color.parseColor("#11261C"));
            tvReady.setPadding(dp(10), dp(8), dp(10), dp(8));
            card.addView(tvReady);
        } else {
            Button btnEnableBg = makeActionBtn("👉 去开启后台隐身屏幕（开启后查 App 不抢手机屏幕）", "#291E12", "#FBBF24");
            btnEnableBg.setTextSize(12f);
            btnEnableBg.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(38)));
            btnEnableBg.setOnClickListener(v -> {
                switchTab("console");
                Toast.makeText(this, "请点击「本机无线调试唤醒」或「纯手机 6 位码配对」激活后台隐身屏幕", Toast.LENGTH_LONG).show();
            });
            card.addView(btnEnableBg);
        }
        layoutTabPanel.addView(card);
    }

    private void renderExoBrainShareCard() {
        LinearLayout card = makeCard(theme.card, theme.border, theme.cornerRadiusDp);
        card.addView(makeSectionHeader("🧠 手机日常聊天借用电脑大脑（免手机密钥 · 自动防地区拦截）"));

        TextView tvDesc = new TextView(this);
        tvDesc.setText("在「💬 AI 助手」聊天时，可自由选择优先使用电脑端大模型，或优先本机并在网络受限时自动切换电脑兜底。");
        tvDesc.setTextColor(Color.parseColor("#94A3B8"));
        tvDesc.setTextSize(11.5f);
        tvDesc.setPadding(0, dp(4), 0, dp(6));
        card.addView(tvDesc);

        String curRoute = ConfigManager.getExoRouteMode(this);
        String effectiveChip = "prefer_exo".equals(curRoute) ? "prefer_exo" : "auto";
        String[][] routeOptions = {
                {"prefer_exo", "🖥 优先让电脑大脑回答（免手机密钥）"},
                {"auto", "📱 优先手机密钥（失败自动切电脑兜底）"}
        };
        addSelectableChipRow(card, routeOptions, effectiveChip, val -> {
            ConfigManager.setExoRouteMode(MainActivity.this, val);
            refreshModelSpinner();
            renderActiveTabPanel();
        });
        layoutTabPanel.addView(card);
    }

    private void renderExoAdvancedDrawer() {
        Button btnToggleAdv = makeActionBtn(
                (exoAdvancedDrawerOpen ? "▴ 收起进阶控制" : "▾ 展开进阶控制：找电脑特定角色单聊 / 算力档位 / 连接设置"),
                "#141824", "#94A3B8");
        btnToggleAdv.setTextSize(11.5f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        tlp.setMargins(0, dp(4), 0, dp(6));
        btnToggleAdv.setLayoutParams(tlp);
        btnToggleAdv.setOnClickListener(v -> {
            exoAdvancedDrawerOpen = !exoAdvancedDrawerOpen;
            renderActiveTabPanel();
        });
        layoutTabPanel.addView(btnToggleAdv);

        if (!exoAdvancedDrawerOpen) {
            return;
        }

        // 1. 4-tier selector & context mode
        LinearLayout tierCard = makeCard(theme.card, theme.border, theme.cornerRadiusDp);
        tierCard.addView(makeSectionHeader("⚡ 电脑端算力档位与工作模式"));

        tierCard.addView(makeFieldLabel("算力档位"));
        String curTier = ConfigManager.getExoPreferredTier(this);
        String[][] tierOptions = {
                {"auto", "🤖 自动分级"},
                {"l1_web", "💬 免费草稿"},
                {"errand_no_qa", "⚡ 外勤快查"},
                {"l3_main", "🧠 主脑精思"}
        };
        addSelectableChipRow(tierCard, tierOptions, curTier, val -> {
            ConfigManager.setExoPreferredTier(MainActivity.this, val);
            renderActiveTabPanel();
        });

        tierCard.addView(makeFieldLabel("工作上下文模式"));
        String curCtxMode = ConfigManager.getExoContextMode(this);
        String[][] ctxOptions = {
                {"life", "🏠 日常生活"},
                {"engineering", "🛠 代码工程"}
        };
        addSelectableChipRow(tierCard, ctxOptions, curCtxMode, val -> {
            ConfigManager.setExoContextMode(MainActivity.this, val);
            renderActiveTabPanel();
        });
        layoutTabPanel.addView(tierCard);

        // 2. Role dialogue (总指挥 / 外勤跑腿 / 独立质检, optional ticketId hidden behind toggle)
        LinearLayout dlgCard = makeCard(theme.card, theme.border, theme.cornerRadiusDp);
        dlgCard.addView(makeSectionHeader("🎭 找电脑特定角色单聊"));

        String[][] roleChips = {
                {"@coordinator", "总指挥"},
                {"@worker.errand", "外勤跑腿"},
                {"@qa.blackbox", "独立质检"}
        };
        addSelectableChipRow(dlgCard, roleChips, exoRoleTargetDraft, val -> {
            exoRoleTargetDraft = val;
            renderActiveTabPanel();
        });

        final EditText etDialogueMsg = makeStyledEdit("", "输入发给该角色的消息...", false);
        etDialogueMsg.setSingleLine(false);
        etDialogueMsg.setMinLines(2);
        etDialogueMsg.setMaxLines(4);
        dlgCard.addView(etDialogueMsg);

        final EditText etTicketId = makeStyledEdit(exoTicketDraft, "可选：指定工单编号（一般留空即可）", false);
        etTicketId.setVisibility(exoTicketDraft.isEmpty() ? View.GONE : View.VISIBLE);
        Button btnShowTicket = makeActionBtn(
                etTicketId.getVisibility() == View.VISIBLE ? "▴ 隐藏可选工单编号" : "▸ 指定工单编号（可选）",
                "#151822", "#64748B");
        btnShowTicket.setTextSize(11f);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(28));
        stlp.setMargins(0, dp(6), 0, dp(4));
        btnShowTicket.setLayoutParams(stlp);
        btnShowTicket.setOnClickListener(v -> {
            boolean vis = etTicketId.getVisibility() == View.VISIBLE;
            etTicketId.setVisibility(vis ? View.GONE : View.VISIBLE);
            btnShowTicket.setText(vis ? "▸ 指定工单编号（可选）" : "▴ 隐藏可选工单编号");
        });
        dlgCard.addView(btnShowTicket);
        dlgCard.addView(etTicketId);

        final TextView tvDialogueFeed = new TextView(this);
        tvDialogueFeed.setText(exoDialogueFeedCache);
        tvDialogueFeed.setTextColor(Color.parseColor("#CBD5E1"));
        tvDialogueFeed.setTextSize(11.5f);
        tvDialogueFeed.setTextIsSelectable(true);
        tvDialogueFeed.setBackgroundColor(Color.parseColor("#0D111A"));
        tvDialogueFeed.setPadding(dp(10), dp(8), dp(10), dp(8));

        LinearLayout dlgBtnRow = new LinearLayout(this);
        dlgBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        dlgBtnRow.setPadding(0, dp(8), 0, dp(8));
        addFlexBtn(dlgBtnRow, "📤 发送消息", theme.accent, "#FFFFFF", v -> {
            String ticket = etTicketId.getText().toString().trim();
            exoTicketDraft = ticket;
            String msg = etDialogueMsg.getText().toString().trim();
            if (msg.isEmpty()) {
                Toast.makeText(this, "请先输入消息内容", Toast.LENGTH_SHORT).show();
                return;
            }
            tvDialogueFeed.setText("⏳ 正在发送给 " + exoRoleTargetDraft + "...");
            new Thread(() -> {
                JSONObject sendRes = ExoRemoteClient.sendRoleDialogue(
                        getApplicationContext(), exoRoleTargetDraft, msg, ticket, false);
                JSONObject listRes = sendRes.optBoolean("ok", false)
                        ? ExoRemoteClient.fetchRoleDialogue(getApplicationContext(), exoRoleTargetDraft, ticket, 30)
                        : null;
                String formatted = (listRes != null && listRes.optBoolean("ok", false))
                        ? formatDialogueFeed(listRes)
                        : formatDialogueFeed(sendRes);
                runOnUiThread(() -> {
                    exoDialogueFeedCache = formatted;
                    tvDialogueFeed.setText(formatted);
                    if (sendRes.optBoolean("ok", false)) {
                        etDialogueMsg.setText("");
                        Toast.makeText(MainActivity.this, "消息已投递", Toast.LENGTH_SHORT).show();
                    }
                });
            }).start();
        });
        addFlexBtn(dlgBtnRow, "🔄 刷新对话流", "#1E293B", "#38BDF8", v -> {
            String ticket = etTicketId.getText().toString().trim();
            exoTicketDraft = ticket;
            tvDialogueFeed.setText("⏳ 正在拉取角色对话流...");
            new Thread(() -> {
                JSONObject listRes = ExoRemoteClient.fetchRoleDialogue(
                        getApplicationContext(), exoRoleTargetDraft, ticket, 30);
                String formatted = formatDialogueFeed(listRes);
                runOnUiThread(() -> {
                    exoDialogueFeedCache = formatted;
                    tvDialogueFeed.setText(formatted);
                });
            }).start();
        });
        dlgCard.addView(dlgBtnRow);
        dlgCard.addView(tvDialogueFeed);
        layoutTabPanel.addView(dlgCard);

        // 3. Connection & Pairing settings inside drawer
        LinearLayout advConnCard = makeCard(theme.card, theme.border, theme.cornerRadiusDp);
        advConnCard.addView(makeSectionHeader("🔗 连接与配对参数"));
        advConnCard.addView(buildManualConnectionForm(true));
        layoutTabPanel.addView(advConnCard);
    }

    private void renderPendingQuestionsBox(
            LinearLayout container, ExoRemoteClient.ProbeStatus ps, TextView tvDynSummary) {
        container.removeAllViews();
        if (ps == null || ps.statePayload == null) {
            container.setVisibility(View.GONE);
            return;
        }
        List<JSONObject> pending = ExoRemoteClient.extractPendingQuestions(ps.statePayload);
        if (pending.isEmpty()) {
            container.setVisibility(View.GONE);
            return;
        }
        boolean hasRenderable = false;
        for (JSONObject q : pending) {
            if (q == null) continue;
            final String qid = q.optString("questionId", q.optString("id", "")).trim();
            String prompt = q.optString("question", q.optString("title", "电脑端有决策需要你拍板")).trim();
            JSONArray opts = q.optJSONArray("options");
            if (qid.isEmpty() || opts == null || opts.length() == 0) continue;
            hasRenderable = true;

            LinearLayout qCard = makeCard("#1C160C", "#F59E0B", 8);
            TextView tvQ = new TextView(this);
            tvQ.setText("⏳ 待你拍板：" + prompt);
            tvQ.setTextColor(Color.parseColor("#FBBF24"));
            tvQ.setTextSize(12.5f);
            tvQ.setTypeface(null, Typeface.BOLD);
            tvQ.setPadding(0, 0, 0, dp(6));
            qCard.addView(tvQ);

            for (int i = 0; i < opts.length(); i++) {
                final int oneBased = i + 1;
                Object rawOpt = opts.opt(i);
                String optLabel = (rawOpt instanceof JSONObject)
                        ? ((JSONObject) rawOpt).optString("label",
                                ((JSONObject) rawOpt).optString("title", "选项 " + oneBased))
                        : String.valueOf(rawOpt);
                Button b = makeActionBtn("✅ 点选拍板：" + oneBased + ". " + optLabel, "#166534", "#FFFFFF");
                b.setTextSize(12f);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
                blp.setMargins(0, dp(4), 0, 0);
                b.setLayoutParams(blp);
                b.setOnClickListener(v -> {
                    b.setEnabled(false);
                    b.setText("⏳ 正在回传拍板...");
                    new Thread(() -> {
                        String res = ExoRemoteClient.decideQuestion(getApplicationContext(), qid, oneBased);
                        ExoRemoteClient.ProbeStatus nextPs = ExoRemoteClient.probeAndFetchState(getApplicationContext(), false);
                        String nextSummary = formatHumanExoDynamics(nextPs);
                        runOnUiThread(() -> {
                            exoLastDynSummary = nextSummary;
                            tvDynSummary.setText(nextSummary);
                            renderPendingQuestionsBox(container, nextPs, tvDynSummary);
                            Toast.makeText(MainActivity.this, "✅ 已拍板：" + res, Toast.LENGTH_SHORT).show();
                        });
                    }).start();
                });
                qCard.addView(b);
            }
            container.addView(qCard);
        }
        container.setVisibility(hasRenderable ? View.VISIBLE : View.GONE);
    }

    private String formatHumanExoDynamics(ExoRemoteClient.ProbeStatus ps) {
        if (ps == null) {
            return "暂未拉取到电脑状态，点击右上角「🔄 刷新动态」同步。";
        }
        if (!ps.reachable) {
            return "⚪ 暂未连上电脑端（请确认电脑和手机在同一 Wi-Fi 或热点下，或点右上角「⚙ 连接设置」重新搜寻）。";
        }
        if (!ps.authorized) {
            return "🟡 已探测到电脑端，但需要更新配对密钥，请点右上角「⚙ 连接设置」重新导入配对。";
        }
        String desktopName = ConfigManager.prefs(this).getString("hub_desktop_name", "").trim();
        String hostText = desktopName.isEmpty() ? "你的电脑" : desktopName;
        if (ps.statePayload == null) {
            return "🟢 " + hostText + " 在线，随时待命接收指令。";
        }
        JSONObject st = ps.statePayload;
        JSONArray workers = st.optJSONArray("workers");
        if (workers == null) workers = st.optJSONArray("members");
        if (workers == null && st.optJSONObject("swarm") != null) {
            workers = st.optJSONObject("swarm").optJSONArray("members");
        }
        JSONArray tasks = st.optJSONArray("tasks");
        if (tasks == null) tasks = st.optJSONArray("tickets");
        int workerCount = workers != null ? workers.length() : 0;
        int taskCount = tasks != null ? tasks.length() : 0;
        List<JSONObject> pending = ExoRemoteClient.extractPendingQuestions(st);

        StringBuilder sb = new StringBuilder();
        sb.append("🟢 ").append(hostText).append(" 在线待命中");
        if (workerCount > 0 || taskCount > 0) {
            sb.append(" · 协同成员 ").append(workerCount).append(" 位 · 当前任务 ").append(taskCount).append(" 项");
        }
        if (!pending.isEmpty()) {
            sb.append("\n⏳ 有 ").append(pending.size()).append(" 项问题正等你拍板（请看下方按钮）");
        } else {
            sb.append("\n✅ 当前没有需要你审批的卡点，可以直接在上方派活或传图。");
        }
        return sb.toString();
    }

    private void startExoVoiceRemoteCapture(EditText etRemote, Button btnMic, TextView tvStatus) {
        if (UniversalVoiceEngine.isListening()) {
            manualVoiceStop = true;
            UniversalVoiceEngine.finishAndCommitNow(this);
            btnMic.setText("🎙");
            btnMic.setTextColor(Color.parseColor("#4ADE80"));
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestMicrophonePermission();
            return;
        }
        manualVoiceStop = false;
        UniversalVoiceEngine.startDirectListening(getApplicationContext(), new UniversalVoiceEngine.VoiceCallback() {
            @Override public void onListeningStarted(String engineBadge) {
                runOnUiThread(() -> {
                    btnMic.setText("⏹");
                    btnMic.setTextColor(Color.parseColor("#F87171"));
                    tvStatus.setText("🎙 正在听你说话（" + engineBadge + "）…");
                });
            }
            @Override public void onVolumeLevel(int level0To100) {}
            @Override public void onPartialTranscript(String partialText) {
                runOnUiThread(() -> {
                    if (partialText != null && !partialText.trim().isEmpty()) {
                        etRemote.setText(partialText.trim());
                        etRemote.setSelection(etRemote.getText().length());
                    }
                });
            }
            @Override public void onFinalTranscript(String finalText, String engineBadge) {
                runOnUiThread(() -> {
                    btnMic.setText("🎙");
                    btnMic.setTextColor(Color.parseColor("#4ADE80"));
                    String clean = finalText != null ? finalText.trim() : "";
                    if (!clean.isEmpty()) {
                        exoRemoteInputDraft = clean;
                        etRemote.setText(clean);
                        etRemote.setSelection(clean.length());
                        tvStatus.setText("✅ 已识别语音指令，点击「🚀 发给电脑立即执行」即可发送");
                    }
                });
            }
            @Override public void onRawAudioReadyForOnePass(byte[] wavBytes, String engineBadge) {
                runOnUiThread(() -> {
                    btnMic.setText("🎙");
                    btnMic.setTextColor(Color.parseColor("#4ADE80"));
                    tvStatus.setText("⏳ 正在上传语音并转交电脑执行…");
                });
                new Thread(() -> {
                    long ts = System.currentTimeMillis();
                    String wavB64 = android.util.Base64.encodeToString(wavBytes, android.util.Base64.NO_WRAP);
                    JSONObject art = ExoRemoteClient.uploadMobileArtifact(
                            getApplicationContext(), wavB64, "audio/wav", "remote_voice_" + ts + ".wav", "语音遥控指令");
                    String cmd = CommandCoordinator.appendArtifactReference(
                            "请听取手机刚录制的语音指令并直接执行与回复",
                            art,
                            "手机遥控录音附件");
                    HarnessSessionStore.SessionMeta meta =
                            HarnessSessionStore.ensureActiveSession(getApplicationContext());
                    ExoRemoteClient.DelegateResult dr = ExoRemoteClient.delegatePromptToExo(
                            getApplicationContext(), cmd, false, meta.id, meta.title);
                    handleCard1DelegateResult(meta.id, dr, tvStatus, false, false);
                }).start();
            }
            @Override public void onSwitchToImeAutoVoice() {
                runOnUiThread(() -> {
                    btnMic.setText("🎙");
                    btnMic.setTextColor(Color.parseColor("#4ADE80"));
                    etRemote.requestFocus();
                    android.view.inputmethod.InputMethodManager imm =
                            (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(etRemote, 0);
                });
            }
            @Override public void onVoiceError(String errorMsg) {
                runOnUiThread(() -> {
                    btnMic.setText("🎙");
                    btnMic.setTextColor(Color.parseColor("#4ADE80"));
                    if (errorMsg != null && !errorMsg.trim().isEmpty()) {
                        Toast.makeText(MainActivity.this, errorMsg, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void handleCard1DelegateResult(
            String sid,
            ExoRemoteClient.DelegateResult dr,
            TextView tvStatus,
            boolean appendTimelineEvent,
            boolean showToast
    ) {
        if (dr.accepted && dr.pending) {
            String reqId = dr.requestId != null ? dr.requestId.trim() : "";
            if (!reqId.isEmpty()) {
                CommandCoordinator.registerDesktopReplyListener(reqId, (id, mSid, ok, replyMd, mTag) ->
                        runOnUiThread(() -> {
                            exoLastDynSummary = replyMd;
                            if (tvStatus != null) tvStatus.setText(replyMd);
                            syncSessionBarFromDiskQuietly();
                        }));
                ExoRemoteClient.watchPendingReplyAsync(getApplicationContext(), reqId);
            }
            String waitMsg = (dr.replyMarkdown != null && !dr.replyMarkdown.trim().isEmpty())
                    ? dr.replyMarkdown
                    : "⏳ 电脑端独立大脑正在思考，完成后会自动更新…";
            if (appendTimelineEvent) {
                HarnessSessionStore.appendTimelineEvent(
                        getApplicationContext(),
                        sid,
                        HarnessSessionStore.TYPE_SYSTEM,
                        "📱 遥控电脑执行",
                        waitMsg,
                        true,
                        null);
            }
            runOnUiThread(() -> {
                exoLastDynSummary = waitMsg;
                if (tvStatus != null) tvStatus.setText(waitMsg);
                syncSessionBarFromDiskQuietly();
                if (showToast) {
                    Toast.makeText(MainActivity.this, "⏳ 已发给电脑，思考中…", Toast.LENGTH_SHORT).show();
                }
            });
            return;
        }

        if (appendTimelineEvent) {
            String evType = dr.accepted ? HarnessSessionStore.TYPE_ASSISTANT : HarnessSessionStore.TYPE_SYSTEM;
            String evTitle = dr.accepted
                    ? ("ShellMind · " + CommandCoordinator.formatExoModelTag(
                            dr.tierUsed, false, dr.desktopModel, dr.desktopSessionScope))
                    : "📱 遥控电脑执行";
            HarnessSessionStore.appendTimelineEvent(
                    getApplicationContext(),
                    sid,
                    evType,
                    evTitle,
                    dr.replyMarkdown,
                    dr.accepted,
                    null);
        }
        runOnUiThread(() -> {
            exoLastDynSummary = dr.replyMarkdown;
            if (tvStatus != null) tvStatus.setText(dr.replyMarkdown);
            syncSessionBarFromDiskQuietly();
            if (showToast) {
                Toast.makeText(MainActivity.this,
                        dr.accepted ? "✅ 已发给电脑执行" : "⚠ 发送未成功，请检查电脑连接",
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void openImportPairingOrScanDialog() {
        String clipText = readClipboardPlainText();
        ExoRemoteClient.PairingParseResult clipParsed = ExoRemoteClient.parsePairingPayload(clipText);
        boolean hasUsableClip = clipParsed != null && clipParsed.ok && !"pairing_code".equals(clipParsed.kind);

        List<String> items = new ArrayList<>();
        if (hasUsableClip) {
            items.add("✅ 立即导入剪贴板里的配对信息");
        } else {
            items.add("📋 从剪贴板导入配对信息");
        }
        items.add("📷 扫码连接电脑（调用扫码器）");
        items.add("✏ 手动粘贴配对链接 / JSON / 引导卡");

        new AlertDialog.Builder(this)
                .setTitle("导入电脑配对或扫码连接")
                .setItems(items.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        if (clipText.isEmpty()) {
                            Toast.makeText(this, "剪贴板为空，请先在电脑端复制配对信息或引导卡", Toast.LENGTH_LONG).show();
                        } else {
                            importPairingStringAndRefresh(clipText);
                        }
                    } else if (which == 1) {
                        launchQrScannerWithFallback();
                    } else {
                        showManualPairingPasteDialog();
                    }
                })
                .show();
    }

    private void launchQrScannerWithFallback() {
        Intent scan = new Intent("com.google.zxing.client.android.SCAN");
        scan.putExtra("SCAN_MODE", "QR_CODE_MODE");
        try {
            startActivityForResult(scan, REQ_SCAN_QR);
        } catch (ActivityNotFoundException e) {
            new AlertDialog.Builder(this)
                    .setTitle("📷 未检测到独立扫码器")
                    .setMessage("本机未安装支持直接回传结果的扫码应用。你可以用系统相机/微信扫一扫识别电脑二维码后复制链接，再点下方按钮直接粘贴连接。")
                    .setPositiveButton("✏ 粘贴扫码链接", (d, w) -> showManualPairingPasteDialog())
                    .setNegativeButton("取消", null)
                    .show();
        } catch (Throwable t) {
            Toast.makeText(this, "打开扫码器失败: " + t.getMessage(), Toast.LENGTH_SHORT).show();
            showManualPairingPasteDialog();
        }
    }

    private void showManualPairingPasteDialog() {
        EditText et = makeStyledEdit("", "粘贴配对 JSON、扫码链接或 AI 引导卡内容...", false);
        et.setSingleLine(false);
        et.setMinLines(3);
        new AlertDialog.Builder(this)
                .setTitle("粘贴电脑配对信息")
                .setView(et)
                .setPositiveButton("立即连接", (d, w) -> importPairingStringAndRefresh(et.getText().toString()))
                .setNegativeButton("取消", null)
                .show();
    }

    private void importPairingStringAndRefresh(String rawText) {
        ExoRemoteClient.PairingParseResult parsed = ExoRemoteClient.parsePairingPayload(rawText);
        if (parsed == null || !parsed.ok) {
            Toast.makeText(this, parsed != null && !parsed.error.isEmpty()
                    ? parsed.error : "未识别到有效配对信息", Toast.LENGTH_LONG).show();
            return;
        }
        if ("pairing_code".equals(parsed.kind)) {
            Toast.makeText(this,
                    "请在电脑端点击「搜寻手机」并输入本机显示的 6 位配对码: " + ConfigManager.getOrCreateHubPairCode(this),
                    Toast.LENGTH_LONG).show();
            return;
        }
        ExoRemoteClient.applyPairingPayload(this, parsed);
        ExoRemoteClient.startOrEnsureMobileWorkerLoop(getApplicationContext());
        refreshModelSpinner();
        Toast.makeText(this, "✅ 已导入电脑端配对信息", Toast.LENGTH_SHORT).show();
        renderActiveTabPanel();
    }

    private String readClipboardPlainText() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null
                    && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).getText();
                if (cs != null) return cs.toString().trim();
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private void copyPlainTextToClipboard(String label, String text, String toastMsg) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text != null ? text : ""));
            Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "无法访问系统剪贴板", Toast.LENGTH_SHORT).show();
        }
    }

    private void launchCameraCapture(int cameraMode) {
        Uri uri = CameraCaptureProvider.createCaptureUri(this);
        if (uri == null) {
            Toast.makeText(this, "无法创建临时拍照文件路径", Toast.LENGTH_SHORT).show();
            return;
        }
        pendingCameraUri = uri;
        pendingCameraMode = cameraMode;
        Intent cap = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        cap.putExtra(MediaStore.EXTRA_OUTPUT, uri);
        cap.setClipData(ClipData.newRawUri("camera_capture", uri));
        cap.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
            startActivityForResult(cap, REQ_CAPTURE_CAMERA);
        } catch (ActivityNotFoundException e) {
            pendingCameraUri = null;
            pendingCameraMode = 0;
            Toast.makeText(this, "未找到可用的系统相机应用，请改用相册选图", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            pendingCameraUri = null;
            pendingCameraMode = 0;
            Toast.makeText(this, "启动相机失败: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void promptNoteAndSendToExo(final String imageB64, final String defaultLabel) {
        final EditText etNote = makeStyledEdit("", "可选：写一句说明（如：按这张草图改界面），留空直接发送", false);
        etNote.setSingleLine(false);
        etNote.setMinLines(2);
        new AlertDialog.Builder(this)
                .setTitle("📷 传图到电脑预览窗口")
                .setView(etNote)
                .setPositiveButton("🚀 发送并唤醒电脑", (d, w) -> {
                    final String note = etNote.getText().toString().trim();
                    Toast.makeText(MainActivity.this, "⏳ 正在飞传照片到电脑窗口...", Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        JSONObject art = ExoRemoteClient.uploadMobileArtifact(
                                getApplicationContext(),
                                imageB64,
                                defaultLabel,
                                "",
                                note.isEmpty() ? defaultLabel : note,
                                null);
                        boolean ok = art.optBoolean("ok", false);
                        if (ok) {
                            String wakePrompt = CommandCoordinator.appendArtifactReference(
                                    note.isEmpty() ? "我刚用手机传了一张照片进预览窗口，请查看并处理" : note,
                                    art,
                                    "手机现场传图附件");
                            ExoRemoteClient.sendRoleDialogue(
                                    getApplicationContext(), "@coordinator", wakePrompt, "", false);
                        }
                        String msg = ok
                                ? "✅ 照片已飞进电脑预览窗口并唤醒总指挥"
                                : ("⚠ 传图失败: " + art.optString("error", "请检查电脑连接"));
                        runOnUiThread(() -> {
                            exoLastDynSummary = msg;
                            Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                            if ("exo".equals(activeTab)) renderActiveTabPanel();
                        });
                    }).start();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void dispatchExoQuickPrefixedCommand(
            String prefix,
            String dialogTitle,
            String hint,
            TextView tvStatus
    ) {
        String existing = etInput != null ? etInput.getText().toString().trim() : "";
        if (!existing.isEmpty()) {
            etInput.setText("");
            sendPrefixedExoCommandAsync(prefix, existing, tvStatus);
            return;
        }
        EditText et = makeStyledEdit("", hint, false);
        et.setSingleLine(false);
        et.setMinLines(2);
        new AlertDialog.Builder(this)
                .setTitle(dialogTitle)
                .setView(et)
                .setPositiveButton("发送", (d, w) -> {
                    String raw = et.getText().toString().trim();
                    if (raw.isEmpty()) {
                        Toast.makeText(MainActivity.this, "内容为空，已取消", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    sendPrefixedExoCommandAsync(prefix, raw, tvStatus);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void sendPrefixedExoCommandAsync(String prefix, String rawText, TextView tvStatus) {
        String clean = rawText != null ? rawText.trim() : "";
        if (clean.isEmpty()) return;
        String altPrefix = prefix.replace("：", ":");
        String fullCmd = (clean.startsWith(prefix) || clean.startsWith(altPrefix) || clean.startsWith("⚡"))
                ? clean
                : (prefix + clean);
        if (tvStatus != null) {
            tvStatus.setText("⏳ 正在发送 " + fullCmd + "...");
        }
        new Thread(() -> {
            String ctxMode = ConfigManager.getExoContextMode(getApplicationContext());
            String tier = ConfigManager.getExoPreferredTier(getApplicationContext());
            String res = ExoRemoteClient.sendRemoteCommand(
                    getApplicationContext(), fullCmd, ctxMode, tier, null);
            String sid = HarnessSessionStore.ensureActiveSession(getApplicationContext()).id;
            boolean ok = !res.startsWith("❌") && !res.startsWith("⚠");
            HarnessSessionStore.appendTimelineEvent(
                    getApplicationContext(),
                    sid,
                    HarnessSessionStore.TYPE_SYSTEM,
                    "🖥 桌面外骨骼 · " + prefix.replace("：", ""),
                    res,
                    ok,
                    null);
            runOnUiThread(() -> {
                if (tvStatus != null) tvStatus.setText(res);
                syncSessionBarFromDiskQuietly();
                Toast.makeText(MainActivity.this,
                        ok ? "✅ 已投递至桌面外骨骼" : "⚠ 投递异常，请检查状态",
                        Toast.LENGTH_SHORT).show();
            });
        }).start();
    }

    private void uploadArtifactToExoSandbox(
            String imageJpegB64,
            String label,
            String note,
            TextView tvStatus
    ) {
        JSONObject res = ExoRemoteClient.uploadMobileArtifact(
                getApplicationContext(), imageJpegB64, label, "", note, null);
        boolean ok = res.optBoolean("ok", false);
        String msg = ok
                ? "✅ 已送入桌面原型沙盘 (" + res.optString("assetId", res.optString("label", "OK")) + ")"
                : ("⚠ 上传沙盘失败: " + res.optString("error", "unknown"));
        runOnUiThread(() -> {
            if (tvStatus != null) tvStatus.setText(msg);
            Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
        });
    }

    private interface ChipSelectCallback {
        void onSelect(String value);
    }

    private void addSelectableChipRow(
            LinearLayout parent,
            String[][] options,
            String currentValue,
            ChipSelectCallback callback
    ) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setPadding(0, dp(4), 0, dp(4));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] opt : options) {
            final String val = opt[0];
            boolean sel = val.equalsIgnoreCase(currentValue);
            Button b = makeActionBtn(opt[1], sel ? theme.accent : "#181C28", sel ? "#FFFFFF" : "#CBD5E1");
            b.setTextSize(11.5f);
            b.setPadding(dp(10), 0, dp(10), 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
            lp.setMarginEnd(dp(6));
            b.setLayoutParams(lp);
            b.setOnClickListener(v -> callback.onSelect(val));
            row.addView(b);
        }
        hs.addView(row);
        parent.addView(hs);
    }

    private static String buildAiOnboardingCardText(Context ctx) {
        int activePort = MobileCompanionServer.getActivePort();
        int port = activePort > 0 ? activePort : MobileCompanionServer.DEFAULT_HTTP_PORT;
        JSONArray urls = MobileCompanionServer.collectCompanionUrls(port);
        String baseUrl = (urls != null && urls.length() > 0)
                ? urls.optString(0, "http://127.0.0.1:" + port)
                : ("http://127.0.0.1:" + port);
        String token = ConfigManager.getHubToken(ctx);
        String pairCode = ConfigManager.getOrCreateHubPairCode(ctx);
        String skillUrl = token.isEmpty()
                ? (baseUrl + "/companion/skill.md")
                : (baseUrl + "/companion/skill.md?token=" + Uri.encode(token));
        String mcpUrl = baseUrl + "/mcp";
        String authHint = token.isEmpty()
                ? ("请先用 6 位配对码 " + pairCode + " 调 POST " + baseUrl + "/companion/pair 换取或填入访问 Token")
                : ("认证 Header: Authorization: Bearer " + token + " 或 X-Companion-Token: " + token + "（也可在 URL 附带 ?token=" + token + "）");
        String hubUrl = ConfigManager.getHubUrl(ctx);
        String workbenchNote = (!token.isEmpty() && !hubUrl.isEmpty())
                ? (" 已配对 DSH 外骨骼工作台: " + hubUrl)
                : "";

        return "请连接我的手机 ShellMind：先读取动态说明 " + skillUrl + "（" + authHint + "）了解手机后台副屏与全部操作能力；\n"
                + "请先征得我确认，再将标准 MCP 端点 " + mcpUrl + " 与该说明挂载到你自己的原生 Skill 或 MCP 配置中；\n"
                + "挂载后直接用自然应用名和紧凑参数安全操作手机，并返回精简摘要或截图。" + workbenchNote;
    }

    private static String formatCompanionBanner(int activePort, String pairCode) {
        return ConfigManager.formatCompanionServiceBanner(activePort) + " · 🔑 6位配对码: " + pairCode;
    }

    private String formatExoLiveStateSummary(ExoRemoteClient.ProbeStatus ps) {
        String url = ConfigManager.getHubUrl(this);
        boolean hasDiscoveryHints = !ConfigManager.getHubToken(this).isEmpty()
                || !ConfigManager.getHubCandidates(this).isEmpty();
        String hostLabel = ConfigManager.describeHubUrlLabel(url, hasDiscoveryHints);
        String desktopName = ConfigManager.prefs(this).getString("hub_desktop_name", "").trim();
        int activePort = MobileCompanionServer.getActivePort();
        String bridgeState = (MobileCompanionServer.isRunning() && activePort > 0)
                ? ("当前端口 " + activePort + " · 自动分配")
                : "启动中";
        JSONArray companionUrls = activePort > 0
                ? MobileCompanionServer.collectCompanionUrls(activePort)
                : new JSONArray();
        String primaryCompanion = companionUrls.length() > 0 ? companionUrls.optString(0, "") : "";

        StringBuilder sb = new StringBuilder();
        sb.append("直连地址: ").append(hostLabel);
        if (!desktopName.isEmpty()) sb.append(" · 主机: ").append(desktopName);
        sb.append('\n');
        sb.append("伴侣桥接: ").append(bridgeState);
        sb.append(" · 路由: ").append(ConfigManager.getExoRouteMode(this))
                .append(" / ").append(ConfigManager.getExoPreferredTier(this))
                .append(" / ").append(ConfigManager.getExoContextMode(this));
        if (!primaryCompanion.isEmpty()) {
            sb.append('\n').append("MCP: ").append(primaryCompanion).append("/mcp");
            sb.append('\n').append("Skill: ").append(primaryCompanion).append("/companion/skill.md");
        }

        if (ps != null && ps.statePayload != null) {
            JSONObject st = ps.statePayload;
            long seq = st.optLong("seq", 0);
            JSONArray workers = st.optJSONArray("workers");
            if (workers == null) workers = st.optJSONArray("members");
            if (workers == null && st.optJSONObject("swarm") != null) {
                workers = st.optJSONObject("swarm").optJSONArray("members");
            }
            JSONArray tasks = st.optJSONArray("tasks");
            if (tasks == null) tasks = st.optJSONArray("tickets");
            int workerCount = workers != null ? workers.length() : -1;
            int taskCount = tasks != null ? tasks.length() : -1;
            sb.append("\n外骨骼序列: seq=").append(seq);
            if (workerCount >= 0) sb.append(" · 成员=").append(workerCount);
            if (taskCount >= 0) sb.append(" · 任务=").append(taskCount);
            JSONObject openQ = st.optJSONObject("openQuestion");
            if (openQ != null) {
                String qTitle = openQ.optString("question", openQ.optString("title", "")).trim();
                if (!qTitle.isEmpty()) {
                    sb.append("\n待拍板: ").append(qTitle.length() > 60 ? qTitle.substring(0, 60) + "…" : qTitle);
                }
            }
        }
        return sb.toString();
    }

    private String formatDialogueFeed(JSONObject resp) {
        if (resp == null) return "暂无返回数据";
        if (!resp.optBoolean("ok", false)) {
            String err = resp.optString("error", resp.optString("reply", "请求失败"));
            int code = resp.optInt("httpCode", -1);
            return "❌ 对话请求失败 (HTTP " + code + "): " + err;
        }
        JSONArray items = resp.optJSONArray("items");
        if (items == null) items = resp.optJSONArray("messages");
        if (items == null) items = resp.optJSONArray("dialogue");
        if (items == null) items = resp.optJSONArray("events");
        if (items == null) items = resp.optJSONArray("entries");
        if (items != null) {
            if (items.length() == 0) {
                return "📭 当前暂无角色对话记录。";
            }
            StringBuilder sb = new StringBuilder();
            int start = Math.max(0, items.length() - 25);
            for (int i = start; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                String from = it.optString("actor", it.optString("fromRole", it.optString("from", "?")));
                String to = it.optString("to", it.optString("target", ""));
                String text = it.optString("message", it.optString("summary", it.optString("text", "")));
                String tid = it.optString("ticketId", "");
                if (sb.length() > 0) sb.append('\n');
                sb.append("[").append(from);
                if (!to.isEmpty()) sb.append(" -> ").append(to);
                if (!tid.isEmpty()) sb.append(" #").append(tid);
                sb.append("] ").append(text);
            }
            return sb.length() > 0 ? sb.toString() : resp.toString();
        }
        String reply = resp.optString("reply", resp.optString("body", "")).trim();
        if (!reply.isEmpty()) return "✅ " + reply;
        return resp.toString();
    }

    /**
     * Tab 5: 🧩 12 零件独立开关 & ShellMind Doctor 6 缝全链路体检
     */
    private void renderDoctorAndPartsTab() {
        // 1. 一键体检面板
        LinearLayout docCard = makeCard(theme.card, theme.accent, theme.cornerRadiusDp);
        docCard.addView(makeSectionHeader("🩺 一键体检 · 6 项核心能力检查"));

        LinearLayout permGuideBox = new LinearLayout(this);
        permGuideBox.setOrientation(LinearLayout.VERTICAL);
        permGuideBox.setPadding(0, dp(8), 0, dp(4));

        LinearLayout permRow1 = new LinearLayout(this);
        permRow1.setOrientation(LinearLayout.HORIZONTAL);
        addPermHelperBtn(permRow1, "👉 去开启悬浮窗权限（侧边悬浮球）", v -> openOverlayPermissionSettings());
        addPermHelperBtn(permRow1, "👉 去允许麦克风权限（语音对话）", v -> requestMicrophonePermission());
        permGuideBox.addView(permRow1);

        LinearLayout permRow2 = new LinearLayout(this);
        permRow2.setOrientation(LinearLayout.HORIZONTAL);
        permRow2.setPadding(0, dp(6), 0, 0);
        addPermHelperBtn(permRow2, "👉 去开启通知读取（可选，读验证码/通知）",
                v -> launchSettingsIntentWithFallback(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        addPermHelperBtn(permRow2, "👉 去打开开发者选项（进阶可选）",
                v -> launchSettingsIntentWithFallback(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)));
        permGuideBox.addView(permRow2);

        Button btnPurePhonePairDoc = makeActionBtn("📱 纯手机 6 位码配对无线调试（免电脑首次激活）", "#162A22", "#4ADE80");
        LinearLayout.LayoutParams ppDocLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        ppDocLp.setMargins(0, dp(6), 0, 0);
        btnPurePhonePairDoc.setLayoutParams(ppDocLp);
        btnPurePhonePairDoc.setOnClickListener(v -> startWirelessAdbPairingWithPermissionCheck());
        permGuideBox.addView(btnPurePhonePairDoc);
        docCard.addView(permGuideBox);

        final LinearLayout reportBox = new LinearLayout(this);
        reportBox.setOrientation(LinearLayout.VERTICAL);
        reportBox.setPadding(0, dp(6), 0, dp(6));
        TextView tvLoading = new TextView(this);
        tvLoading.setText("⏳ 正在逐项检查 6 项核心能力...");
        tvLoading.setTextColor(Color.parseColor("#94A3B8"));
        reportBox.addView(tvLoading);
        docCard.addView(reportBox);

        LinearLayout docBtnRow = new LinearLayout(this);
        docBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        addFlexBtn(docBtnRow, "🩺 重新体检", theme.accent, "#FFFFFF", v -> renderActiveTabPanel());
        addFlexBtn(docBtnRow, "⚡ 实测临时无障碍（用完自动关闭）", "#1E293B", "#38BDF8", v -> {
            Toast.makeText(this, "正在测试临时无障碍读取屏幕...", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                try {
                    long t0 = System.currentTimeMillis();
                    ShellMindAccessibilityService.SemanticDump dump =
                            PrivilegeSeedManager.withAccessibilityPulse(getApplicationContext(), 850,
                                    svc -> svc.dumpSemanticTree(30));
                    long dt = System.currentTimeMillis() - t0;
                    String after = android.provider.Settings.Secure.getString(
                            getContentResolver(), android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                    boolean cleanAfter = (after == null || !after.contains(PrivilegeSeedManager.A11Y_COMPONENT));
                    final String msg = "✅ 临时读屏成功 (" + dt + "ms)：抓取控件 " + dump.nodes.length()
                            + " 个，用完自动关闭=" + cleanAfter;
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show());
                } catch (Throwable e) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "⚠ 临时读屏测试失败: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        });
        docCard.addView(docBtnRow);
        layoutTabPanel.addView(docCard);

        new Thread(() -> {
            ShellMindDoctor.DoctorReport rep = ShellMindDoctor.runAll(getApplicationContext());
            runOnUiThread(() -> MarkdownRenderer.renderInto(
                    MainActivity.this, reportBox, rep.toMarkdown(), theme, 12.5f, "#E2E8F0"));
        }).start();

        // 1.5 语音唤醒与识别引擎
        LinearLayout nicheCard = makeCard(theme.card, "#38BDF8", theme.cornerRadiusDp);
        nicheCard.addView(makeSectionHeader("🎙 语音唤醒与识别引擎"));

        LinearLayout nicheRow = new LinearLayout(this);
        nicheRow.setOrientation(LinearLayout.HORIZONTAL);
        nicheRow.setGravity(Gravity.CENTER_VERTICAL);
        nicheRow.setPadding(0, dp(6), 0, dp(6));

        TextView tvNiche = new TextView(this);
        boolean heldNow = PrivilegeSeedManager.isAssistantRoleHeld(this);
        tvNiche.setText("设为系统默认语音助手（可选）\n开启后可用系统手势直接唤起底部语音小窗说话；关闭后恢复手机原厂助手");
        tvNiche.setTextColor(Color.parseColor("#E2E8F0"));
        tvNiche.setTextSize(12f);
        tvNiche.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch swNiche = new Switch(this);
        swNiche.setChecked(heldNow);
        swNiche.setOnCheckedChangeListener((btn, checked) -> {
            String msg = PrivilegeSeedManager.setAssistantNicheTakeover(this, checked);
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        });
        nicheRow.addView(tvNiche);
        nicheRow.addView(swNiche);
        nicheCard.addView(nicheRow);

        nicheCard.addView(makeFieldLabel("当前直听通道：" + UniversalVoiceEngine.detectBestEngineSummary(this)));
        LinearLayout veRow = new LinearLayout(this);
        veRow.setOrientation(LinearLayout.HORIZONTAL);
        String curVe = prefs().getString("voice_engine_mode", UniversalVoiceEngine.MODE_AUTO);
        String[][] veModes = {
                {UniversalVoiceEngine.MODE_AUTO, "智能最优"},
                {UniversalVoiceEngine.MODE_IFLYTEK, "讯飞直连"},
                {UniversalVoiceEngine.MODE_SYSTEM, "系统服务"},
                {UniversalVoiceEngine.MODE_IME_PANEL, "输入法面板"},
                {UniversalVoiceEngine.MODE_CLOUD_VAD, "原生VAD"}
        };
        for (String[] vm : veModes) {
            final String mKey = vm[0];
            addFlexBtn(veRow, vm[1], mKey.equals(curVe) ? theme.accent : "#181C28", "#F1F5F9", v -> {
                prefs().edit().putString("voice_engine_mode", mKey).apply();
                renderActiveTabPanel();
            });
        }
        nicheCard.addView(veRow);
        layoutTabPanel.addView(nicheCard);

        // 2. 使用模式预设与语音播报设置
        LinearLayout profCard = makeCard(theme.card, theme.border, theme.cornerRadiusDp);
        String curProf = ConfigManager.getProfile(this);
        profCard.addView(makeSectionHeader("🎛 使用模式预设（当前：" + curProf + "）"));

        LinearLayout profRow = new LinearLayout(this);
        profRow.setOrientation(LinearLayout.HORIZONTAL);
        profRow.setPadding(0, dp(6), 0, dp(6));
        addFlexBtn(profRow, "🥷 静默无感", ConfigManager.PROFILE_SILENT.equals(curProf) ? theme.accent : "#1A202E", "#FFFFFF", v -> {
            ConfigManager.applyProfile(this, ConfigManager.PROFILE_SILENT);
            renderActiveTabPanel();
        });
        addFlexBtn(profRow, "🎧 耳机动嘴", ConfigManager.PROFILE_HEADSET.equals(curProf) ? theme.accent : "#1A202E", "#FFFFFF", v -> {
            ConfigManager.applyProfile(this, ConfigManager.PROFILE_HEADSET);
            renderActiveTabPanel();
        });
        addFlexBtn(profRow, "🛠 极客台面", ConfigManager.PROFILE_GEEK.equals(curProf) ? theme.accent : "#1A202E", "#FFFFFF", v -> {
            ConfigManager.applyProfile(this, ConfigManager.PROFILE_GEEK);
            renderActiveTabPanel();
        });
        profCard.addView(profRow);

        profCard.addView(makeFieldLabel("语音播报设置（默认关闭，不打断音乐或游戏）"));
        LinearLayout ttsRow = new LinearLayout(this);
        ttsRow.setOrientation(LinearLayout.HORIZONTAL);
        String curTts = ConfigManager.getTtsMode(this);
        String[][] ttsLabels = {
                {ConfigManager.TTS_OFF, "关闭[默认]"},
                {ConfigManager.TTS_HEADSET_ONLY, "仅耳机"},
                {ConfigManager.TTS_VOICE_WAKE_ONLY, "仅唤醒"},
                {ConfigManager.TTS_ALWAYS, "始终"}
        };
        for (String[] tl : ttsLabels) {
            final String modeVal = tl[0];
            addFlexBtn(ttsRow, tl[1], modeVal.equals(curTts) ? "#2563EB" : "#181C28", "#F1F5F9", v -> {
                ConfigManager.setTtsMode(this, modeVal);
                renderActiveTabPanel();
            });
        }
        profCard.addView(ttsRow);
        layoutTabPanel.addView(profCard);

        // 3. 12 项功能模块独立开关
        LinearLayout partsCard = makeCard(theme.card, theme.border, theme.cornerRadiusDp);
        partsCard.addView(makeSectionHeader("🧩 12 项功能模块独立开关"));

        for (String[] part : ConfigManager.PARTS) {
            final String pid = part[0];
            LinearLayout pRow = new LinearLayout(this);
            pRow.setOrientation(LinearLayout.HORIZONTAL);
            pRow.setGravity(Gravity.CENTER_VERTICAL);
            pRow.setPadding(0, dp(6), 0, dp(6));

            LinearLayout txtCol = new LinearLayout(this);
            txtCol.setOrientation(LinearLayout.VERTICAL);
            txtCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView tvName = new TextView(this);
            tvName.setText(part[1] + "  (" + pid + ")");
            tvName.setTextColor(Color.parseColor("#F1F5F9"));
            tvName.setTextSize(12.5f);
            tvName.setTypeface(null, Typeface.BOLD);

            TextView tvDesc = new TextView(this);
            tvDesc.setText(part[2]);
            tvDesc.setTextColor(Color.parseColor("#94A3B8"));
            tvDesc.setTextSize(11f);

            txtCol.addView(tvName);
            txtCol.addView(tvDesc);

            Switch sw = new Switch(this);
            sw.setChecked(ConfigManager.isPartEnabled(this, pid));
            sw.setOnCheckedChangeListener((buttonView, isChecked) -> ConfigManager.setPartEnabled(this, pid, isChecked));

            pRow.addView(txtCol);
            pRow.addView(sw);
            partsCard.addView(pRow);
        }

        LinearLayout ioRow = new LinearLayout(this);
        ioRow.setOrientation(LinearLayout.HORIZONTAL);
        ioRow.setPadding(0, dp(10), 0, 0);
        addFlexBtn(ioRow, "📤 脱敏导出配置到剪贴板", "#1E293B", "#38BDF8", v -> {
            String json = ConfigManager.exportSanitizedJson(this).toString();
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("ShellMind Sanitized Config", json));
                Toast.makeText(this, "已导出脱敏 JSON（已自动剥离 API Key 与 Token）", Toast.LENGTH_LONG).show();
            }
        });
        addFlexBtn(ioRow, "📥 从剪贴板导入配置", "#1E293B", "#4ADE80", v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                try {
                    CharSequence cs = cm.getPrimaryClip().getItemAt(0).getText();
                    if (cs != null) {
                        ConfigManager.importSanitizedJson(this, new JSONObject(cs.toString().trim()));
                        applyTheme();
                        renderActiveTabPanel();
                        Toast.makeText(this, "配置与主题已成功导入并实时生效", Toast.LENGTH_SHORT).show();
                        return;
                    }
                } catch (Exception ignored) {}
            }
            Toast.makeText(this, "剪贴板中未找到合法的 ShellMind 配置 JSON", Toast.LENGTH_SHORT).show();
        });
        partsCard.addView(ioRow);
        layoutTabPanel.addView(partsCard);
    }

    private void runQuickLocal(String phrase) {
        switchTab("chat");
        CommandCoordinator.dispatchAsync(this, phrase, false);
    }

    private void addPermHelperBtn(LinearLayout row, String label, View.OnClickListener listener) {
        Button b = makeActionBtn(label, "#172536", "#38BDF8");
        b.setTextSize(11.5f);
        b.setPadding(dp(8), dp(6), dp(8), dp(6));
        b.setMinimumHeight(dp(38));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (row.getChildCount() > 0) lp.setMarginStart(dp(6));
        b.setLayoutParams(lp);
        b.setOnClickListener(listener);
        row.addView(b);
    }

    private void openOverlayPermissionSettings() {
        Toast.makeText(this, "首次使用悬浮球请先打开系统的『显示在其他应用上层』开关，已为你打开设置页", Toast.LENGTH_LONG).show();
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        launchSettingsIntentWithFallback(intent);
    }

    private void requestMicrophonePermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "✅ 麦克风权限已开启，可以直接语音对话了", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean askedBefore = prefs().getBoolean("asked_record_audio_perm", false);
        if (askedBefore && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            Toast.makeText(this, "麦克风权限已被系统拦截，请在应用权限页开启『麦克风』", Toast.LENGTH_LONG).show();
            Intent appSettings = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            launchSettingsIntentWithFallback(appSettings);
            return;
        }
        prefs().edit().putBoolean("asked_record_audio_perm", true).apply();
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
    }

    private void launchSettingsIntentWithFallback(Intent intent) {
        try {
            startActivity(intent);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Throwable ignored) {}
        }
    }

    private void addFlexBtn(LinearLayout row, String label, String bgHex, String fgHex, View.OnClickListener listener) {
        Button b = makeActionBtn(label, bgHex, fgHex);
        b.setTextSize(11.5f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        if (row.getChildCount() > 0) lp.setMarginStart(dp(6));
        b.setLayoutParams(lp);
        b.setOnClickListener(listener);
        row.addView(b);
    }

    private TextView makeSectionHeader(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#F8FAFC"));
        tv.setTextSize(13.5f);
        tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    // ==================== Chat 台面欢迎卡与消息流 ====================

    private void addWelcomeCard() {
        LinearLayout card = makeCard(theme.card, theme.border, theme.cornerRadiusDp);
        card.setTag("welcome_card");
        TextView title = new TextView(this);
        title.setText("ShellMind（随身外骨骼）v" + BuildConfig.VERSION_NAME + " · 你的免 Root 安卓随身 AI 助手");
        title.setTextColor(Color.parseColor("#F3F4F6"));
        title.setTextSize(14f * theme.fontScale);
        title.setTypeface(null, Typeface.BOLD);
        card.addView(title);

        TextView sub = new TextView(this);
        sub.setText("悬浮球随时唤起 · 常用指令本地秒执行 · 支持无 API 联动电脑端「桌面外骨骼」");
        sub.setTextColor(Color.parseColor("#94A3B8"));
        sub.setTextSize(11.5f);
        sub.setPadding(0, dp(3), 0, dp(4));
        card.addView(sub);

        String[][] starters = {
                {"🩺 一键体检：检查 6 项核心权限与功能", "一键体检"},
                {"🔦 试试本地秒执行：打开手电筒（支持一键撤回）", "打开手电筒"},
                {"🤖 看看我这台手机自带哪些可调用的系统 AI", "查一下本机有哪些厂商内置高权限 AI 组件，随时待命调起"},
                {"🛸 开启侧边悬浮球（点一下说话 · 长按关闭）", "__TOGGLE_HUD__"},
                {"🧭 打开新手引导（配置桌面外骨骼或模型 API）", "__OPEN_WIZARD__"}
        };

        for (String[] item : starters) {
            Button b = makeActionBtn(item[0], "#1D2230", "#38BDF8");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(38));
            lp.setMargins(0, dp(7), 0, 0);
            b.setLayoutParams(lp);
            b.setOnClickListener(v -> {
                if ("__OPEN_WIZARD__".equals(item[1])) {
                    OnboardingWizard.show(this, theme, mode -> {
                        currentMode = mode;
                        updateModeButton();
                        refreshModelSpinner();
                    });
                } else if ("__TOGGLE_HUD__".equals(item[1])) {
                    if (!Settings.canDrawOverlays(this)) {
                        openOverlayPermissionSettings();
                        return;
                    }
                    OverlayHudManager.showCapsule(this);
                    Toast.makeText(this, "已开启侧边悬浮球（点一下即可说话或打字）", Toast.LENGTH_LONG).show();
                } else {
                    CommandCoordinator.dispatchAsync(this, item[1], false);
                }
            });
            card.addView(b);
        }
        layoutMessages.addView(card);
    }

    private void submitInputFromWorkbench() {
        String text = etInput.getText().toString().trim();
        String img = pendingImageJpegB64;
        if (text.isEmpty() && (img == null || img.isEmpty())) return;
        etInput.setText("");
        pendingImageJpegB64 = null;
        if (btnAttachImage != null) btnAttachImage.setText("🖼");
        CommandCoordinator.dispatchMultimodalAsync(this, text, img, null, false);
    }

    private void refreshModelSpinner() {
        List<String> rawItems = ModelProfileManager.getSpinnerItems(this);
        boolean exoEnabled = ConfigManager.isPartEnabled(this, "exo-remote");
        String routeMode = ConfigManager.getExoRouteMode(this);
        boolean emptyLocalKey = ModelProfileManager.getApiKeyForSlot(this, "primary").isEmpty();
        boolean preferExoFirst = exoEnabled && (emptyLocalKey || "prefer_exo".equals(routeMode));

        spinnerModelItems.clear();
        if (preferExoFirst) {
            spinnerModelItems.add(EXO_SPINNER_ITEM);
        }
        for (String m : rawItems) {
            if (exoEnabled && emptyLocalKey && "gemini-4-hydrogen".equals(m)) {
                continue;
            }
            spinnerModelItems.add(m);
        }
        if (exoEnabled && !preferExoFirst) {
            int customIdx = spinnerModelItems.indexOf(ModelProfileManager.CUSTOM_SPINNER_ITEM);
            if (customIdx >= 0) {
                spinnerModelItems.add(customIdx, EXO_SPINNER_ITEM);
            } else {
                spinnerModelItems.add(EXO_SPINNER_ITEM);
            }
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.spinner_item, spinnerModelItems);
        adapter.setDropDownViewResource(R.layout.spinner_item);
        suppressModelSpinnerEvent = true;
        spinnerModel.setAdapter(adapter);

        int selIdx = 0;
        if (preferExoFirst) {
            selIdx = 0;
        } else {
            String curModel = ModelProfileManager.getSlot(this, "primary").optString("model", "");
            for (int i = 0; i < spinnerModelItems.size(); i++) {
                if (spinnerModelItems.get(i).equals(curModel)) {
                    selIdx = i;
                    break;
                }
            }
        }
        if (!spinnerModelItems.isEmpty()) {
            spinnerModel.setSelection(selIdx, false);
        }
        spinnerModel.post(() -> suppressModelSpinnerEvent = false);
    }

    private void handleVoiceButtonClick() {
        if (UniversalVoiceEngine.isListening()) {
            manualVoiceStop = true;
            CommandCoordinator.cancelPendingContinuousVoiceTurn();
            UniversalVoiceEngine.finishAndCommitNow(this);
            resetVoiceInputButtonUi();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startVoiceAfterRecordPerm = true;
            requestMicrophonePermission();
            return;
        }
        startChatVoiceCapture(false);
    }

    private void resetVoiceInputButtonUi() {
        runOnUiThread(() -> {
            if (btnVoiceInput != null) {
                btnVoiceInput.setText("🎙");
                btnVoiceInput.setTextColor(Color.parseColor("#4ADE80"));
            }
            if (etInput != null) {
                etInput.setHint("说句话或输入指令…");
            }
        });
    }

    private void startChatVoiceCapture(boolean isContinuousContinuation) {
        if (isFinishing() || isDestroyed()) return;
        manualVoiceStop = false;
        if (!isContinuousContinuation) {
            consecutiveSilentVoiceTimeouts = 0;
        }
        UniversalVoiceEngine.startDirectListening(getApplicationContext(), new UniversalVoiceEngine.VoiceCallback() {
            @Override
            public void onListeningStarted(String engineBadge) {
                runOnUiThread(() -> {
                    if (btnVoiceInput != null) {
                        btnVoiceInput.setText("⏹");
                        btnVoiceInput.setTextColor(Color.parseColor("#F87171"));
                    }
                    if (etInput != null) {
                        etInput.setHint("🎙 正在聆听（" + engineBadge + "），说完自动执行…");
                    }
                });
            }

            @Override
            public void onVolumeLevel(int level0To100) {}

            @Override
            public void onPartialTranscript(String partialText) {
                runOnUiThread(() -> {
                    if (etInput != null && partialText != null && !partialText.trim().isEmpty()) {
                        etInput.setHint("“" + partialText.trim() + "…”");
                    }
                });
            }

            @Override
            public void onFinalTranscript(String finalText, String engineBadge) {
                consecutiveSilentVoiceTimeouts = 0;
                resetVoiceInputButtonUi();
                runOnUiThread(() -> CommandCoordinator.dispatchAsync(MainActivity.this, finalText, true));
            }

            @Override
            public void onRawAudioReadyForOnePass(byte[] wavBytes, String engineBadge) {
                consecutiveSilentVoiceTimeouts = 0;
                resetVoiceInputButtonUi();
                runOnUiThread(() -> CommandCoordinator.dispatchMultimodalAsync(
                        MainActivity.this,
                        "请结合本机资产卡听取这段语音指令，简短回显原话并直接执行与回复。",
                        null,
                        wavBytes,
                        true));
            }

            @Override
            public void onSwitchToImeAutoVoice() {
                resetVoiceInputButtonUi();
                runOnUiThread(() -> {
                    if (etInput != null) {
                        etInput.requestFocus();
                        android.view.inputmethod.InputMethodManager imm =
                                (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) imm.showSoftInput(etInput, 0);
                    }
                    Toast.makeText(MainActivity.this, "已呼出输入法语音面板，说完直接发送即可", Toast.LENGTH_SHORT).show();
                });
            }

            @Override
            public void onVoiceError(String errorMsg) {
                resetVoiceInputButtonUi();
                boolean isSilence = errorMsg != null && (errorMsg.contains("未检测到") || errorMsg.contains("未听清"));
                if (isSilence && activityVisible && !manualVoiceStop
                        && ConfigManager.isContinuousVoiceMode(MainActivity.this)) {
                    consecutiveSilentVoiceTimeouts++;
                    if (consecutiveSilentVoiceTimeouts < 2) {
                        runOnUiThread(() -> {
                            if (etInput != null) {
                                etInput.setHint("🎙 连续对话等待中，即将重新聆听…");
                            }
                            if (etInput != null) {
                                etInput.postDelayed(() -> {
                                    if (activityVisible && !manualVoiceStop
                                            && ConfigManager.isContinuousVoiceMode(MainActivity.this)
                                            && !UniversalVoiceEngine.isListening()
                                            && !CommandCoordinator.isAgentLoopRunning()) {
                                        startChatVoiceCapture(true);
                                    }
                                }, 350L);
                            }
                        });
                        return;
                    }
                    consecutiveSilentVoiceTimeouts = 0;
                    runOnUiThread(() -> Toast.makeText(
                            MainActivity.this,
                            "🔇 连续语音已静默收起（连续 2 次未检测到说话）",
                            Toast.LENGTH_SHORT).show());
                    return;
                }
                consecutiveSilentVoiceTimeouts = 0;
                if (!manualVoiceStop && errorMsg != null && !errorMsg.trim().isEmpty()) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, errorMsg, Toast.LENGTH_SHORT).show());
                }
            }
        });
    }

    private void startWirelessAdbPairingWithPermissionCheck() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "请先授予通知权限，以便在通知栏输入 6 位无线调试配对码", Toast.LENGTH_LONG).show();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_POST_NOTIFICATIONS);
            return;
        }
        WirelessAdbPairer.startNotificationPairingFlow(this);
    }

    private void openAttachmentMenu() {
        List<String> labels = new ArrayList<>();
        labels.add("📷 现场拍照（发给 AI）");
        labels.add("🖼 从相册选择图片 / 截图");
        labels.add("📸 立即抓取当前画面");
        labels.add("📐 0 流量自检当前界面排版裁切");
        labels.add("🧠 升维交主脑（剥离免费草稿 · 唤醒桌面主脑/反重力）");
        if (pendingImageJpegB64 != null) {
            labels.add("❌ 清除已附加的图片");
        }
        new AlertDialog.Builder(this)
                .setTitle("多模态与智能调度工具")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        launchCameraCapture(CAMERA_MODE_CHAT);
                    } else if (which == 1) {
                        pendingSandboxUploadAfterPick = false;
                        Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                        pick.setType("image/*");
                        pick.addCategory(Intent.CATEGORY_OPENABLE);
                        startActivityForResult(Intent.createChooser(pick, "选择要发送给 AI 助手的图片"), REQ_PICK_IMAGE);
                    } else if (which == 2) {
                        Toast.makeText(this, "正在抓取并压缩画面...", Toast.LENGTH_SHORT).show();
                        new Thread(() -> {
                            Bitmap bmp = VisionGateway.captureAppOrDeviceScreen(getApplicationContext(), MainActivity.this);
                            VisionGateway.ImagePayload payload = VisionGateway.compressImageToJpegBase64(
                                    getApplicationContext(), null, bmp);
                            runOnUiThread(() -> {
                                if (payload != null) {
                                    pendingImageJpegB64 = payload.base64;
                                    btnAttachImage.setText("🖼✓");
                                    addSystemNote("📸 已附带截屏（" + payload.width + "x" + payload.height
                                            + ", " + Math.max(1, payload.byteLen / 1024) + "KB），输入问题点「执行」即可发送。");
                                } else {
                                    Toast.makeText(MainActivity.this, "抓屏失败，请改从相册选图", Toast.LENGTH_SHORT).show();
                                }
                            });
                        }).start();
                    } else if (which == 3) {
                        switchTab("chat");
                        new Thread(() -> {
                            JSONObject rep = UiLayoutInspector.inspectCurrentActivityJson(MainActivity.this);
                            runOnUiThread(() -> addBubble("📐 UI 几何排版自检",
                                    "```json\n" + rep.toString() + "\n```", false));
                        }).start();
                    } else if (which == 4) {
                        String cur = etInput.getText().toString().trim();
                        etInput.setText("");
                        switchTab("chat");
                        CommandCoordinator.dispatchEscalatedToMainBrainAsync(this, cur);
                    } else if (which == 5) {
                        pendingImageJpegB64 = null;
                        btnAttachImage.setText("🖼");
                        Toast.makeText(this, "已取消图片附件", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_IMAGE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            final boolean uploadToSandbox = pendingSandboxUploadAfterPick;
            pendingSandboxUploadAfterPick = false;
            new Thread(() -> {
                VisionGateway.ImagePayload payload = VisionGateway.compressImageToJpegBase64(
                        getApplicationContext(), uri, null, uploadToSandbox ? 1440 : 1024);
                if (uploadToSandbox) {
                    runOnUiThread(() -> {
                        if (payload != null) {
                            promptNoteAndSendToExo(payload.base64, "手机相册附图");
                        } else {
                            Toast.makeText(MainActivity.this, "图片读取失败", Toast.LENGTH_SHORT).show();
                        }
                    });
                    return;
                }
                runOnUiThread(() -> {
                    if (payload != null) {
                        pendingImageJpegB64 = payload.base64;
                        if (btnAttachImage != null) btnAttachImage.setText("🖼✓");
                        addSystemNote("🖼 已压缩并附加图片（" + payload.width + "x" + payload.height
                                + ", " + Math.max(1, payload.byteLen / 1024) + "KB），输入描述后点「执行」即可发送。");
                    } else {
                        Toast.makeText(MainActivity.this, "图片读取失败", Toast.LENGTH_SHORT).show();
                    }
                });
            }).start();
        } else if (requestCode == REQ_PICK_IMAGE) {
            pendingSandboxUploadAfterPick = false;
        } else if (requestCode == REQ_CAPTURE_CAMERA) {
            final Uri capUri = pendingCameraUri;
            final int camMode = pendingCameraMode;
            pendingCameraUri = null;
            pendingCameraMode = 0;
            if (resultCode != RESULT_OK) {
                if (capUri != null) {
                    File f = CameraCaptureProvider.resolveCaptureFile(getApplicationContext(), capUri);
                    if (f != null && f.exists()) f.delete();
                }
                return;
            }
            new Thread(() -> {
                VisionGateway.ImagePayload payload = null;
                if (capUri != null) {
                    payload = VisionGateway.compressImageToJpegBase64(
                            getApplicationContext(), capUri, null, 1440);
                }
                if (payload == null && data != null && data.getExtras() != null) {
                    Object rawThumb = data.getExtras().get("data");
                    if (rawThumb instanceof Bitmap) {
                        payload = VisionGateway.compressImageToJpegBase64(
                                getApplicationContext(), null, (Bitmap) rawThumb, 1440);
                    }
                }
                if (capUri != null) {
                    File f = CameraCaptureProvider.resolveCaptureFile(getApplicationContext(), capUri);
                    if (f != null && f.exists()) f.delete();
                }
                final VisionGateway.ImagePayload finalPayload = payload;
                runOnUiThread(() -> {
                    if (finalPayload == null) {
                        Toast.makeText(MainActivity.this, "拍照读取失败，请重试", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (camMode == CAMERA_MODE_EXO) {
                        promptNoteAndSendToExo(finalPayload.base64, "手机现场拍照");
                    } else {
                        pendingImageJpegB64 = finalPayload.base64;
                        if (btnAttachImage != null) btnAttachImage.setText("🖼✓");
                        addSystemNote("📷 已拍照并压缩附加（" + finalPayload.width + "x" + finalPayload.height
                                + ", " + Math.max(1, finalPayload.byteLen / 1024) + "KB），输入描述后点「执行」即可发送。");
                    }
                });
            }).start();
        } else if (requestCode == REQ_SCAN_QR && resultCode == RESULT_OK && data != null) {
            String scanned = data.getStringExtra("SCAN_RESULT");
            if (scanned != null && !scanned.trim().isEmpty()) {
                importPairingStringAndRefresh(scanned.trim());
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RECORD_AUDIO) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                Toast.makeText(this, "✅ 已允许麦克风权限，现在可以语音对话了", Toast.LENGTH_SHORT).show();
                if (startVoiceAfterRecordPerm) {
                    startVoiceAfterRecordPerm = false;
                    startChatVoiceCapture(false);
                } else if ("doctor".equals(activeTab)) {
                    renderActiveTabPanel();
                }
            } else {
                startVoiceAfterRecordPerm = false;
                if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                    Toast.makeText(this, "麦克风权限未开启，可再次点击按钮前往系统权限页开启", Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, "未允许麦克风权限，语音对话暂不可用", Toast.LENGTH_SHORT).show();
                }
            }
        } else if (requestCode == REQ_POST_NOTIFICATIONS) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                WirelessAdbPairer.startNotificationPairingFlow(this);
            } else {
                Toast.makeText(this, "需要通知权限才能在通知栏输入 6 位无线配对码", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    public void onContinuousVoiceNextTurnRequested() {
        runOnUiThread(() -> {
            if (!activityVisible || isFinishing() || isDestroyed()) return;
            if (!ConfigManager.isContinuousVoiceMode(this) || manualVoiceStop) return;
            if (!UniversalVoiceEngine.isListening() && !CommandCoordinator.isAgentLoopRunning()) {
                startChatVoiceCapture(true);
            }
        });
    }

    private void showCustomModelSwitcherDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(10));
        box.setBackgroundColor(ThemeManager.parseColorSafe(theme.surface, Color.parseColor("#11131A")));
        sv.addView(box);

        TextView title = makeSectionHeader("🔄 自定义或切换主模型（支持全厂商/豆包接入点）");
        box.addView(title);

        JSONObject primary = ModelProfileManager.getSlot(this, "primary");
        final String[] selLabel = {primary.optString("label", "主模型")};
        final String[] selProto = {primary.optString("wireProtocol", ModelProfileManager.PROTO_OPENAI)};

        EditText etUrl = makeStyledEdit(primary.optString("baseUrl", DEFAULT_BASE_URL), "API Base URL", false);
        EditText etMdl = makeStyledEdit(primary.optString("model", ""), "模型名 或 豆包 ep-xxxx", false);
        EditText etK = makeStyledEdit("", "API Key（留空则沿用当前本机密钥）", true);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setPadding(0, dp(8), 0, dp(4));
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] tpl : ModelProfileManager.PROVIDER_TEMPLATES) {
            Button cb = makeActionBtn(tpl[1], "#1E293B", "#CBD5E1");
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
            clp.setMarginEnd(dp(6));
            cb.setLayoutParams(clp);
            cb.setOnClickListener(v -> {
                selLabel[0] = tpl[1];
                selProto[0] = tpl[3];
                if (!tpl[2].isEmpty()) etUrl.setText(tpl[2]);
                if (!tpl[4].isEmpty()) etMdl.setText(tpl[4]);
            });
            chips.addView(cb);
        }
        hs.addView(chips);
        box.addView(hs);

        box.addView(makeFieldLabel("Base URL"));
        box.addView(etUrl);
        box.addView(makeFieldLabel("模型 ID / 接入点 (如 doubao-seed-1-6 / ep-xxxx / deepseek-chat)"));
        box.addView(etMdl);

        Button btnFetch = makeActionBtn("🔍 拉取远端 /models 列表", "#182234", "#38BDF8");
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(34));
        flp.setMargins(0, dp(6), 0, 0);
        btnFetch.setLayoutParams(flp);
        btnFetch.setOnClickListener(v -> {
            String u = etUrl.getText().toString().trim();
            String k = etK.getText().toString().trim();
            if (k.isEmpty()) k = ModelProfileManager.getApiKeyForSlot(this, "primary");
            if (u.isEmpty() || k.isEmpty()) {
                Toast.makeText(this, "请先确保 Base URL 与 API Key 非空", Toast.LENGTH_SHORT).show();
                return;
            }
            final String useK = k;
            new Thread(() -> {
                try {
                    List<String> list = ModelProfileManager.fetchRemoteModels(
                            getApplicationContext(), u, useK, ModelProfileManager.inferProtocol(u, ""));
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (list.isEmpty()) {
                            Toast.makeText(MainActivity.this, "未返回模型清单，可直接手动输入模型名", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        String[] arr = list.toArray(new String[0]);
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("选择模型 (" + arr.length + ")")
                                .setItems(arr, (d2, i) -> etMdl.setText(arr[i]))
                                .show();
                    });
                } catch (Throwable err) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "拉取失败: " + err.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        });
        box.addView(btnFetch);

        box.addView(makeFieldLabel("API Key（留空表示保留原密钥，绝对只存本机）"));
        box.addView(etK);

        new AlertDialog.Builder(this)
                .setView(sv)
                .setPositiveButton("⚡ 测通能力并切换", (d, w) -> {
                    String u = etUrl.getText().toString().trim();
                    String m = etMdl.getText().toString().trim();
                    String k = etK.getText().toString().trim();
                    String proto = ModelProfileManager.inferProtocol(u, "");
                    ModelProfileManager.saveCredentialsAndEndpoint(
                            getApplicationContext(), "primary", selLabel[0], u, proto, m, k);
                    refreshModelSpinner();
                    addSystemNote("🔬 正在后台实测 `" + m + "` 的直连、看图与语音能力...");
                    new Thread(() -> {
                        JSONObject rep = ModelProfileManager.probeCapabilities(getApplicationContext(), "primary");
                        runOnUiThread(() -> addSystemNote("✅ 模型能力档案已更新：" + rep.toString()));
                    }).start();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ==================== CommandCoordinator.UiSink 回调实现 ====================

    private void trackUserPrompt(String text) {
        if (text == null) return;
        String t = text.trim();
        if (t.isEmpty()) return;
        if (!t.startsWith("🧠 [升维交主脑]")) {
            lastTrackedUserPrompt = t;
        } else if (lastTrackedUserPrompt.isEmpty()) {
            lastTrackedUserPrompt = t;
        }
    }

    @Override
    public void onUserTurn(String text) {
        runOnUiThread(() -> {
            if (!"chat".equals(activeTab)) switchTab("chat");
            removeWelcomeCardIfPresent();
            activePendingStatusView = null;
            if (bgProgressBanner != null) bgProgressBanner.setVisibility(View.GONE);
            trackUserPrompt(text);
            addBubble("你", text, true);
            syncSessionBarFromDiskQuietly();
        });
    }

    @Override
    public void onFastReflexHit(FastNluEngine.FastResult result) {
        recordAudit(true, "本地秒执行", result.badge, "已自动备份操作前状态", result.summary);
        runOnUiThread(() -> {
            activePendingStatusView = null;
            if (bgProgressBanner != null) bgProgressBanner.setVisibility(View.GONE);
            addBubble("⚡ 本地秒执行", "**" + result.badge + "**\n" + result.summary, false);
            syncSessionBarFromDiskQuietly();
        });
    }

    @Override
    public void onSystemNote(String note) {
        runOnUiThread(() -> {
            TextView tv = addSystemNote(note);
            if (note != null && (note.contains("⏳") || note.contains("思考中") || note.contains("电脑端"))) {
                activePendingStatusView = tv;
            }
            syncSessionBarFromDiskQuietly();
        });
    }

    @Override
    public void onThought(String thought) {
        runOnUiThread(() -> {
            addThoughtCard(thought);
            syncSessionBarFromDiskQuietly();
        });
    }

    @Override
    public void onAssistantMessage(String markdown, String modelTag) {
        runOnUiThread(() -> {
            activePendingStatusView = null;
            if (bgProgressBanner != null) bgProgressBanner.setVisibility(View.GONE);
            addBubble("ShellMind · " + modelTag, markdown, false);
            syncSessionBarFromDiskQuietly();
        });
    }

    @Override
    public void onDesktopProgressUpdate(
            String requestId, String stepText, boolean backgroundAppActive, String appName) {
        runOnUiThread(() -> {
            if (bgProgressBanner != null && tvBgProgressPill != null) {
                if (backgroundAppActive) {
                    String extra = (stepText != null && !stepText.trim().isEmpty())
                            ? (" · " + stepText.trim())
                            : ((appName != null && !appName.trim().isEmpty()) ? (" · " + appName.trim()) : "");
                    tvBgProgressPill.setText("🖥 电脑正在后台副屏帮你查信息（不影响当前屏幕）" + extra);
                    bgProgressBanner.setVisibility("chat".equals(activeTab) ? View.VISIBLE : View.GONE);
                } else {
                    bgProgressBanner.setVisibility(View.GONE);
                }
            }
            if (stepText != null && !stepText.trim().isEmpty() && layoutMessages != null) {
                String line = (backgroundAppActive ? "🖥 " : "⏳ ") + stepText.trim();
                if (activePendingStatusView != null && activePendingStatusView.getParent() == layoutMessages) {
                    activePendingStatusView.setText(line);
                } else if ("chat".equals(activeTab)) {
                    activePendingStatusView = addSystemNote(line, true);
                }
            }
        });
    }

    @Override
    public void onStructuredFailureCard(HarnessSessionStore.FailureMeta meta) {
        runOnUiThread(() -> {
            if (!"chat".equals(activeTab)) switchTab("chat");
            activePendingStatusView = null;
            if (bgProgressBanner != null) bgProgressBanner.setVisibility(View.GONE);
            renderFailureRecoveryCard(meta, true);
            syncSessionBarFromDiskQuietly();
        });
    }

    @Override
    public void onToolAudit(boolean approved, String title, String detail) {
        recordAudit(approved, title, title, "", detail);
        runOnUiThread(() -> {
            addCmdResultCard(approved, title, detail);
            syncSessionBarFromDiskQuietly();
        });
    }

    @Override
    public void onCheckpoint(String pkg, String reason, String resumePrompt) {
        runOnUiThread(() -> {
            if (!"chat".equals(activeTab)) switchTab("chat");
            try {
                JSONObject cp = new JSONObject()
                        .put("pkg", pkg != null ? pkg : "")
                        .put("reason", reason != null ? reason : "")
                        .put("resumePrompt", resumePrompt != null ? resumePrompt : "");
                addCheckpointCard(cp, true);
            } catch (Throwable ignored) {}
            syncSessionBarFromDiskQuietly();
        });
    }

    @Override
    public void onSessionTimelineReplaced() {
        runOnUiThread(() -> {
            if (!"chat".equals(activeTab)) switchTab("chat");
            renderActiveHarnessTimeline();
        });
    }

    @Override
    public void onThemeUpdated() {
        runOnUiThread(this::applyTheme);
    }

    @Override
    public void onConfigUpdated() {
        runOnUiThread(() -> {
            refreshModelSpinner();
            updateModeButton();
            if (!"chat".equals(activeTab)) renderActiveTabPanel();
        });
    }

    @Override
    public boolean requestHighRiskApproval(String purpose, String cmd, String expectedChange) {
        return askUserApproval(purpose, cmd, expectedChange);
    }

    @Override
    public void onBusyStateChanged(boolean isBusy) {
        this.busy = isBusy;
        runOnUiThread(() -> {
            btnSend.setText(isBusy ? "插话" : "执行");
            if (!isBusy) {
                activePendingStatusView = null;
                if (bgProgressBanner != null) bgProgressBanner.setVisibility(View.GONE);
            }
            syncSessionBarFromDiskQuietly();
        });
    }

    @Override
    public Activity getHostActivity() {
        return this;
    }

    @Override
    public String requestCredentialCard(String slot, String title, String presetProvider, String reason) {
        if (isFinishing() || isDestroyed()) {
            return "{\"cancelled\":true,\"message\":\"当前界面已关闭，请打开 ShellMind 主界面重试\"}";
        }
        CountDownLatch latch = new CountDownLatch(1);
        pendingLatches.add(latch);
        final String[] resultHolder = {"{\"cancelled\":true,\"message\":\"机主暂不配置\"}"};
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                latch.countDown();
                return;
            }
            switchTab("chat");
            String targetSlot = "helper".equals(slot) ? "helper" : "primary";
            LinearLayout card = makeCard("#101724", "#38BDF8", theme.cornerRadiusDp);
            card.addView(makeSectionHeader("🔐 " + title + "（仅存本机 · 密钥绝不上云）"));

            if (reason != null && !reason.trim().isEmpty()) {
                TextView tvReason = new TextView(this);
                tvReason.setText(reason.trim());
                tvReason.setTextColor(Color.parseColor("#CBD5E1"));
                tvReason.setTextSize(12f);
                tvReason.setPadding(0, dp(4), 0, dp(6));
                card.addView(tvReason);
            }

            final String[] selProto = {ModelProfileManager.PROTO_OPENAI};
            final String[] selLabel = {title};

            String defUrl = "";
            String defModel = "";
            for (String[] tpl : ModelProfileManager.PROVIDER_TEMPLATES) {
                if (tpl[0].equalsIgnoreCase(presetProvider)) {
                    selLabel[0] = tpl[1];
                    defUrl = tpl[2];
                    selProto[0] = tpl[3];
                    defModel = tpl[4];
                    break;
                }
            }

            EditText etUrl = makeStyledEdit(defUrl, "Base URL (如 https://ark.cn-beijing.volces.com/api/v3)", false);
            EditText etModel = makeStyledEdit(defModel, "模型 ID / 豆包 ep-xxxx", false);
            EditText etKey = makeStyledEdit("", "粘贴 API Key（纯本地保存，绝不回传对话）", true);

            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout chips = new LinearLayout(this);
            chips.setOrientation(LinearLayout.HORIZONTAL);
            chips.setPadding(0, dp(4), 0, dp(6));
            for (String[] tpl : ModelProfileManager.PROVIDER_TEMPLATES) {
                Button cb = makeActionBtn(tpl[1], "#1E293B", "#CBD5E1");
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
                clp.setMarginEnd(dp(6));
                cb.setLayoutParams(clp);
                cb.setOnClickListener(v -> {
                    selLabel[0] = tpl[1];
                    selProto[0] = tpl[3];
                    if (!tpl[2].isEmpty()) etUrl.setText(tpl[2]);
                    if (!tpl[4].isEmpty()) etModel.setText(tpl[4]);
                });
                chips.addView(cb);
            }
            hs.addView(chips);
            card.addView(hs);

            card.addView(etUrl);
            LinearLayout mLpRow = new LinearLayout(this);
            mLpRow.setOrientation(LinearLayout.HORIZONTAL);
            mLpRow.setPadding(0, dp(6), 0, dp(6));
            etModel.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            Button btnFetch = makeActionBtn("🔍 拉取", "#1E293B", "#38BDF8");
            LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(dp(72), dp(36));
            fLp.setMarginStart(dp(6));
            btnFetch.setLayoutParams(fLp);
            mLpRow.addView(etModel);
            mLpRow.addView(btnFetch);
            card.addView(mLpRow);

            LinearLayout kRow = new LinearLayout(this);
            kRow.setOrientation(LinearLayout.HORIZONTAL);
            etKey.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            Button btnPaste = makeActionBtn("📋 粘贴", "#1E293B", "#CBD5E1");
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(dp(72), dp(36));
            pLp.setMarginStart(dp(6));
            btnPaste.setLayoutParams(pLp);
            kRow.addView(etKey);
            kRow.addView(btnPaste);
            card.addView(kRow);

            btnPaste.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                    CharSequence cs = cm.getPrimaryClip().getItemAt(0).getText();
                    if (cs != null) etKey.setText(cs.toString().trim());
                }
            });

            btnFetch.setOnClickListener(v -> {
                String u = etUrl.getText().toString().trim();
                String k = etKey.getText().toString().trim();
                if (u.isEmpty() || k.isEmpty()) {
                    Toast.makeText(this, "请先填写 Base URL 和 API Key", Toast.LENGTH_SHORT).show();
                    return;
                }
                new Thread(() -> {
                    try {
                        List<String> list = ModelProfileManager.fetchRemoteModels(
                                getApplicationContext(), u, k, ModelProfileManager.inferProtocol(u, ""));
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (list.isEmpty()) {
                                Toast.makeText(MainActivity.this, "无模型列表返回，可手填模型名", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            String[] arr = list.toArray(new String[0]);
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("选择模型")
                                    .setItems(arr, (d2, i) -> etModel.setText(arr[i]))
                                    .show();
                        });
                    } catch (Throwable err) {
                        runOnUiThread(() -> Toast.makeText(MainActivity.this, "拉取失败: " + err.getMessage(), Toast.LENGTH_SHORT).show());
                    }
                }).start();
            });

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setPadding(0, dp(10), 0, 0);
            Button btnSave = makeActionBtn("✅ 本地测通并保存", "#166534", "#FFFFFF");
            Button btnCancel = makeActionBtn("暂不配置", "#252936", "#CBD5E1");
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, dp(38), 1.4f);
            sLp.setMarginEnd(dp(8));
            btnSave.setLayoutParams(sLp);
            btnCancel.setLayoutParams(new LinearLayout.LayoutParams(0, dp(38), 1f));

            btnSave.setOnClickListener(v -> {
                String u = etUrl.getText().toString().trim();
                String m = etModel.getText().toString().trim();
                String k = etKey.getText().toString().trim();
                if (u.isEmpty() || m.isEmpty() || k.isEmpty()) {
                    Toast.makeText(this, "请填写完整 URL、模型与 Key", Toast.LENGTH_SHORT).show();
                    return;
                }
                btnSave.setEnabled(false);
                btnSave.setText("测通中...");
                new Thread(() -> {
                    try {
                        String proto = ModelProfileManager.inferProtocol(u, "");
                        ModelProfileManager.saveCredentialsAndEndpoint(
                                getApplicationContext(), targetSlot, selLabel[0], u, proto, m, k);
                        JSONObject rep = ModelProfileManager.probeCapabilities(getApplicationContext(), targetSlot);
                        resultHolder[0] = rep.toString();
                    } catch (Throwable t) {
                        resultHolder[0] = "{\"error\":\"测通异常\"}";
                    } finally {
                        runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed()) {
                                refreshModelSpinner();
                                layoutMessages.removeView(card);
                                addSystemNote("🔐 已在本地完成「" + selLabel[0] + " / " + m + "」配置与测通（密钥未上传云端）。");
                            }
                            latch.countDown();
                        });
                    }
                }).start();
            });

            btnCancel.setOnClickListener(v -> {
                layoutMessages.removeView(card);
                latch.countDown();
            });

            btnRow.addView(btnSave);
            btnRow.addView(btnCancel);
            card.addView(btnRow);
            layoutMessages.addView(card);
            scrollToBottom();
        });
        try {
            latch.await(5, TimeUnit.MINUTES);
        } catch (InterruptedException ignored) {
        } finally {
            pendingLatches.remove(latch);
        }
        return resultHolder[0];
    }

    // ==================== 主题、设置与 UI 组件方法 ====================

    private void applyTheme() {
        theme = ThemeManager.load(this);
        int bgColor = ThemeManager.parseColorSafe(theme.bg, Color.parseColor("#08090C"));
        int surfaceColor = ThemeManager.parseColorSafe(theme.surface, Color.parseColor("#11131A"));
        int accentColor = ThemeManager.parseColorSafe(theme.accent, Color.parseColor("#FF1E3C"));

        rootContainer.setBackgroundColor(bgColor);
        topBar.setBackgroundColor(surfaceColor);
        tabScroll.setBackgroundColor(surfaceColor);
        if (harnessSessionBar != null) harnessSessionBar.setBackgroundColor(surfaceColor);
        bottomBar.setBackgroundColor(surfaceColor);
        accentBar.setBackgroundColor(accentColor);
        accentDivider.setBackgroundColor(accentColor);
        btnLogs.setTextColor(accentColor);

        Window win = getWindow();
        if (win != null) {
            win.setStatusBarColor(surfaceColor);
            win.setNavigationBarColor(surfaceColor);
        }

        GradientDrawable sendBg = new GradientDrawable();
        sendBg.setColor(accentColor);
        sendBg.setCornerRadius(dp(Math.min(18, theme.cornerRadiusDp + 2)));
        btnSend.setBackground(sendBg);
        rebuildTabStrip();
    }

    private void updateModeButton() {
        boolean hasSeed = PrivilegeSeedManager.hasWriteSecureSettings(this);
        boolean shiReady = PrivilegeExecutor.isShizukuGranted();
        if (hasSeed && shiReady) {
            btnMode.setText("完整授权✓");
            btnMode.setTextColor(Color.parseColor("#4ADE80"));
        } else if (hasSeed) {
            btnMode.setText("已授权✓");
            btnMode.setTextColor(Color.parseColor("#4ADE80"));
        } else if (currentMode == PrivilegeExecutor.Mode.SHIZUKU) {
            btnMode.setText(shiReady ? "调试已连✓" : "待授权");
            btnMode.setTextColor(Color.parseColor(shiReady ? "#4ADE80" : "#38BDF8"));
        } else if (currentMode == PrivilegeExecutor.Mode.ROOT) {
            btnMode.setText("Root");
            btnMode.setTextColor(Color.parseColor("#FF4D64"));
        } else {
            btnMode.setText("基础模式");
            btnMode.setTextColor(Color.parseColor("#94A3B8"));
        }
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("shellmind_cfg", MODE_PRIVATE);
    }

    private String getApiKey() {
        return prefs().getString("api_key", "").trim();
    }

    private void showSettingsDialog() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(10));
        box.setBackgroundColor(ThemeManager.parseColorSafe(theme.surface, Color.parseColor("#11131A")));
        scroll.addView(box);

        TextView title = new TextView(this);
        title.setText("⚙ ShellMind（随身外骨骼）v" + BuildConfig.VERSION_NAME + " 模型与外观设置");
        title.setTextColor(Color.parseColor("#F3F4F6"));
        title.setTextSize(15.5f);
        title.setTypeface(null, Typeface.BOLD);
        box.addView(title);

        box.addView(makeFieldLabel("API Key（支持 Gemini / 火山方舟豆包 / DeepSeek / 自定义，密钥仅存本机）"));
        EditText etKey = makeStyledEdit(getApiKey(), "填入 API Key", true);
        box.addView(etKey);

        box.addView(makeFieldLabel("API Base URL（非谷歌地址自动走 OpenAI 兼容协议，支持 /api/v3 等任意路径）"));
        EditText etBase = makeStyledEdit(prefs().getString("base_url", DEFAULT_BASE_URL), "API Base URL", false);
        box.addView(etBase);

        box.addView(makeFieldLabel("思考深度策略（默认 AUTO 大小脑自动切换）"));
        String[] thinkPolicies = {"AUTO", "LOW", "HIGH", "XHIGH"};
        Spinner spThink = new Spinner(this);
        ArrayAdapter<String> thinkAdapter = new ArrayAdapter<>(this, R.layout.spinner_item, thinkPolicies);
        thinkAdapter.setDropDownViewResource(R.layout.spinner_item);
        spThink.setAdapter(thinkAdapter);
        spThink.setBackgroundResource(R.drawable.bg_input);
        String curPolicy = ConfigManager.getThinkingPolicy(this);
        for (int i = 0; i < thinkPolicies.length; i++) {
            if (thinkPolicies[i].equalsIgnoreCase(curPolicy)) spThink.setSelection(i);
        }
        box.addView(spThink);

        box.addView(makeFieldLabel("预设主题切换（或直接在对话中让 AI 热修改）"));
        String[] themeItems = new String[ThemeManager.PRESET_NAMES.length + 1];
        System.arraycopy(ThemeManager.PRESET_NAMES, 0, themeItems, 0, ThemeManager.PRESET_NAMES.length);
        themeItems[ThemeManager.PRESET_NAMES.length] = "自定义 JSON 主题 (" + theme.name + ")";

        Spinner spTheme = new Spinner(this);
        ArrayAdapter<String> themeAdapter = new ArrayAdapter<>(this, R.layout.spinner_item, themeItems);
        themeAdapter.setDropDownViewResource(R.layout.spinner_item);
        spTheme.setAdapter(themeAdapter);
        spTheme.setBackgroundResource(R.drawable.bg_input);
        int savedPreset = prefs().getInt("theme_preset", 0);
        spTheme.setSelection(savedPreset >= 0 && savedPreset < ThemeManager.PRESET_NAMES.length
                ? savedPreset : ThemeManager.PRESET_NAMES.length);
        box.addView(spTheme);

        box.addView(makeFieldLabel("当前主题 JSON 配置"));
        EditText etThemeJson = makeStyledEdit(theme.toJsonString(), "{ ... }", false);
        etThemeJson.setSingleLine(false);
        etThemeJson.setMinLines(4);
        etThemeJson.setMaxLines(7);
        etThemeJson.setTypeface(Typeface.MONOSPACE);
        etThemeJson.setTextSize(11.5f);
        box.addView(etThemeJson);

        final String initialJson = theme.toJsonString().trim();

        new AlertDialog.Builder(this)
                .setView(scroll)
                .setPositiveButton("保存生效", (d, w) -> {
                    prefs().edit()
                            .putString("api_key", etKey.getText().toString().trim())
                            .putString("base_url", etBase.getText().toString().trim())
                            .putString("thinking_policy", thinkPolicies[spThink.getSelectedItemPosition()])
                            .apply();
                    ModelProfileManager.syncPrimaryFromPrefs(this);
                    refreshModelSpinner();

                    String editedJson = etThemeJson.getText().toString().trim();
                    int selectedThemePos = spTheme.getSelectedItemPosition();
                    if (!editedJson.equals(initialJson)) {
                        try {
                            ThemeManager.applyPatchAndSave(this, new JSONObject(editedJson));
                        } catch (Exception e) {
                            Toast.makeText(this, "主题 JSON 格式有误，已保留原主题", Toast.LENGTH_LONG).show();
                        }
                    } else if (selectedThemePos < ThemeManager.PRESET_NAMES.length) {
                        ThemeManager.savePreset(this, selectedThemePos);
                    }
                    applyTheme();
                    addSystemNote("✨ 设置与主题（" + theme.name + "）已实时生效。");
                })
                .setNeutralButton("清空会话记忆缓存", (d, w) -> {
                    CommandCoordinator.clearSessionHistory(this);
                    renderActiveHarnessTimeline();
                    Toast.makeText(this, "已重置当前会话上下文与时间轴", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private TextView makeFieldLabel(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.parseColor("#94A3B8"));
        tv.setTextSize(12f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, dp(10), 0, dp(4));
        return tv;
    }

    private EditText makeStyledEdit(String value, String hint, boolean password) {
        EditText et = new EditText(this);
        et.setText(value);
        et.setHint(hint);
        et.setTextColor(Color.parseColor("#F3F4F6"));
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTextSize(13f);
        if (password) {
            et.setSingleLine(true);
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        et.setBackgroundResource(R.drawable.bg_input);
        et.setPadding(dp(11), dp(7), dp(11), dp(7));
        return et;
    }

    private boolean askUserApproval(String purpose, String cmd, String change) {
        if (isFinishing() || isDestroyed()) return false;
        CountDownLatch latch = new CountDownLatch(1);
        pendingLatches.add(latch);
        AtomicBoolean result = new AtomicBoolean(false);
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                latch.countDown();
                return;
            }
            switchTab("chat");
            LinearLayout card = makeCard("#191217", theme.accent, theme.cornerRadiusDp);
            TextView title = new TextView(this);
            title.setText("⚠ 高危命令拦截 [" + currentMode.tag + "]");
            title.setTextColor(ThemeManager.parseColorSafe(theme.accent, Color.parseColor("#FF1E3C")));
            title.setTypeface(null, Typeface.BOLD);
            card.addView(title);

            TextView meta = new TextView(this);
            meta.setText("调用目的：" + purpose + "\n预计改动：" + change);
            meta.setTextColor(Color.parseColor("#E2E8F0"));
            meta.setPadding(0, dp(6), 0, dp(6));
            card.addView(meta);

            TextView code = new TextView(this);
            code.setText(cmd);
            code.setTextColor(Color.parseColor("#38BDF8"));
            code.setTypeface(Typeface.MONOSPACE);
            code.setBackgroundColor(Color.parseColor("#08090C"));
            code.setPadding(dp(10), dp(8), dp(10), dp(8));
            card.addView(code);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(10), 0, 0);

            Button ok = makeActionBtn("允许执行", theme.accent, "#FFFFFF");
            Button no = makeActionBtn("拒绝执行", "#252936", "#CBD5E1");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            lp.setMarginEnd(dp(8));
            ok.setLayoutParams(lp);
            no.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1f));

            ok.setOnClickListener(v -> { layoutMessages.removeView(card); result.set(true); latch.countDown(); });
            no.setOnClickListener(v -> { layoutMessages.removeView(card); result.set(false); latch.countDown(); });

            row.addView(ok);
            row.addView(no);
            card.addView(row);
            layoutMessages.addView(card);
            scrollToBottom();
        });
        try {
            latch.await(5, TimeUnit.MINUTES);
        } catch (InterruptedException ignored) {
        } finally {
            pendingLatches.remove(latch);
        }
        return result.get();
    }

    // ==================== Harness 会话栏与时间轴持久化恢复 ====================

    private void removeWelcomeCardIfPresent() {
        if (layoutMessages == null) return;
        for (int i = layoutMessages.getChildCount() - 1; i >= 0; i--) {
            View child = layoutMessages.getChildAt(i);
            if ("welcome_card".equals(child.getTag())) {
                layoutMessages.removeViewAt(i);
            }
        }
    }

    private void runCommandWithCurrentContext(String prompt) {
        if (prompt == null || prompt.trim().isEmpty()) return;
        if (!"chat".equals(activeTab)) switchTab("chat");
        CommandCoordinator.dispatchAsync(this, prompt.trim(), false);
    }

    private void updateHarnessSessionBar(HarnessSessionStore.SessionMeta meta) {
        if (meta == null) return;
        if (tvSessionTitle != null) {
            String badge;
            if (HarnessSessionStore.STATUS_RUNNING.equals(meta.status)) {
                badge = "🟢 运行中";
            } else if (HarnessSessionStore.STATUS_WAITING_HUMAN.equals(meta.status)) {
                badge = "⏸ 待接手";
            } else {
                badge = meta.messageCount + "条";
            }
            tvSessionTitle.setText(meta.title + " · " + badge);
            if (HarnessSessionStore.STATUS_WAITING_HUMAN.equals(meta.status)) {
                tvSessionTitle.setTextColor(Color.parseColor("#FBBF24"));
            } else if (HarnessSessionStore.STATUS_RUNNING.equals(meta.status)) {
                tvSessionTitle.setTextColor(Color.parseColor("#4ADE80"));
            } else {
                tvSessionTitle.setTextColor(Color.parseColor("#CBD5E1"));
            }
        }
        lastRenderedSessionId = meta.id;
        lastRenderedUpdatedAt = meta.updatedAt;
        lastRenderedMsgCount = meta.messageCount;
        lastRenderedStatus = meta.status;
    }

    private void setupChatOverlayBanners() {
        if (rootContainer == null || scrollView == null) return;
        int insertIdx = rootContainer.indexOfChild(scrollView);
        if (insertIdx < 0) insertIdx = rootContainer.getChildCount();

        bgProgressBanner = new LinearLayout(this);
        bgProgressBanner.setOrientation(LinearLayout.HORIZONTAL);
        bgProgressBanner.setGravity(Gravity.CENTER_VERTICAL);
        bgProgressBanner.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable bgPill = new GradientDrawable();
        bgPill.setColor(Color.parseColor("#0F2338"));
        bgPill.setStroke(dp(1), Color.parseColor("#38BDF8"));
        bgPill.setCornerRadius(dp(10));
        bgProgressBanner.setBackground(bgPill);
        LinearLayout.LayoutParams bgLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bgLp.setMargins(dp(12), dp(6), dp(12), dp(2));
        bgProgressBanner.setLayoutParams(bgLp);
        bgProgressBanner.setVisibility(View.GONE);

        tvBgProgressPill = new TextView(this);
        tvBgProgressPill.setText("🖥 电脑正在后台副屏帮你查信息（不影响当前屏幕）");
        tvBgProgressPill.setTextColor(Color.parseColor("#BAE6FD"));
        tvBgProgressPill.setTextSize(12f);
        tvBgProgressPill.setTypeface(null, Typeface.BOLD);
        bgProgressBanner.addView(tvBgProgressPill);
        rootContainer.addView(bgProgressBanner, insertIdx);

        handoffResumeBanner = new LinearLayout(this);
        handoffResumeBanner.setOrientation(LinearLayout.HORIZONTAL);
        handoffResumeBanner.setGravity(Gravity.CENTER_VERTICAL);
        handoffResumeBanner.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable hPill = new GradientDrawable();
        hPill.setColor(Color.parseColor("#1D190C"));
        hPill.setStroke(dp(1), Color.parseColor("#F59E0B"));
        hPill.setCornerRadius(dp(10));
        handoffResumeBanner.setBackground(hPill);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hLp.setMargins(dp(12), dp(6), dp(12), dp(2));
        handoffResumeBanner.setLayoutParams(hLp);
        handoffResumeBanner.setVisibility(View.GONE);

        TextView tvHandoffHint = new TextView(this);
        tvHandoffHint.setText("👋 正在等待你登录或验证");
        tvHandoffHint.setTextColor(Color.parseColor("#FDE68A"));
        tvHandoffHint.setTextSize(12f);
        tvHandoffHint.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        handoffResumeBanner.addView(tvHandoffHint);

        btnHandoffContinue = makeActionBtn("✅ 我已弄好，让电脑继续", "#F59E0B", "#0B0F19");
        btnHandoffContinue.setTextSize(11.5f);
        btnHandoffContinue.setPadding(dp(10), dp(4), dp(10), dp(4));
        btnHandoffContinue.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)));
        btnHandoffContinue.setOnClickListener(v -> {
            handoffResumeBanner.setVisibility(View.GONE);
            String promptToResume = !pendingHandoffResumePrompt.isEmpty()
                    ? pendingHandoffResumePrompt
                    : lastTrackedUserPrompt;
            CommandCoordinator.dispatchRecoveryToExoAsync(
                    MainActivity.this,
                    promptToResume,
                    "✅ 我已弄好，让电脑继续",
                    false,
                    false,
                    false,
                    true);
        });
        handoffResumeBanner.addView(btnHandoffContinue);
        rootContainer.addView(handoffResumeBanner, insertIdx + 1);
    }

    private void refreshTimelineFromDiskIfStale() {
        HarnessSessionStore.SessionMeta latest = HarnessSessionStore.ensureActiveSession(this);
        int diskCount = HarnessSessionStore.getTimelineCount(this, latest.id);
        long diskLastTs = HarnessSessionStore.getLastEventTs(this, latest.id);
        if (!latest.id.equals(lastRenderedSessionId)
                || latest.updatedAt != lastRenderedUpdatedAt
                || latest.messageCount != lastRenderedMsgCount
                || diskCount != lastRenderedTimelineCount
                || diskLastTs != lastRenderedLastEventTs
                || !Objects.equals(latest.status, lastRenderedStatus)) {
            CommandCoordinator.reloadActiveSessionIntoMemory(this);
            renderActiveHarnessTimeline();
        }
    }

    private void syncSessionBarFromDiskQuietly() {
        HarnessSessionStore.SessionMeta meta = HarnessSessionStore.ensureActiveSession(this);
        updateHarnessSessionBar(meta);
    }

    private void renderActiveHarnessTimeline() {
        HarnessSessionStore.SessionMeta meta = HarnessSessionStore.ensureActiveSession(this);
        updateHarnessSessionBar(meta);
        if (layoutMessages == null) return;
        layoutMessages.removeAllViews();
        activePendingStatusView = null;
        if (bgProgressBanner != null) bgProgressBanner.setVisibility(View.GONE);
        lastTrackedUserPrompt = "";

        List<HarnessSessionStore.TimelineEvent> events = HarnessSessionStore.loadTimelineEvents(this, meta.id);
        lastRenderedTimelineCount = events.size();
        lastRenderedLastEventTs = events.isEmpty() ? 0L : events.get(events.size() - 1).ts;
        if (events.isEmpty()) {
            addWelcomeCard();
            return;
        }
        for (HarnessSessionStore.TimelineEvent ev : events) {
            String t = ev.type != null ? ev.type : HarnessSessionStore.TYPE_SYSTEM;
            if (HarnessSessionStore.TYPE_USER.equals(t)) {
                String speaker = (ev.title != null && !ev.title.isEmpty()) ? ev.title : "你";
                trackUserPrompt(ev.body);
                addBubble(speaker, ev.body, true, false);
            } else if (HarnessSessionStore.TYPE_THOUGHT.equals(t)) {
                addThoughtCard(ev.body, false);
            } else if (HarnessSessionStore.TYPE_TOOL.equals(t)) {
                addCmdResultCard(ev.ok, ev.title, ev.body, false);
            } else if (HarnessSessionStore.TYPE_FAST_REFLEX.equals(t)) {
                String speaker = (ev.title != null && !ev.title.isEmpty()) ? ev.title : "⚡ 本地秒执行";
                addBubble(speaker, ev.body, false, false);
            } else if (HarnessSessionStore.TYPE_ASSISTANT.equals(t)) {
                String speaker = (ev.title != null && !ev.title.isEmpty()) ? ev.title : "ShellMind";
                addBubble(speaker, ev.body, false, false);
            } else if (HarnessSessionStore.TYPE_CHECKPOINT.equals(t)) {
                JSONObject cp = ev.checkpoint;
                if (cp == null) {
                    cp = new JSONObject();
                    try {
                        cp.put("reason", ev.body);
                        cp.put("resumePrompt", "我已在小窗处理完登录/验证，请继续刚才的后台任务");
                    } catch (Throwable ignored) {}
                }
                addCheckpointCard(cp, false);
            } else if (HarnessSessionStore.TYPE_FAILURE_CARD.equals(t)) {
                renderFailureRecoveryCard(ev.getFailureMeta(), false);
            } else {
                addSystemNote(ev.body, false);
            }
        }
        scrollToBottom();
    }

    private void createAndSwitchNewSession() {
        if (CommandCoordinator.isAgentLoopRunning()) {
            Toast.makeText(this, "⏳ 当前有任务正在执行，请先等待完成或点 [⏹ 急停]", Toast.LENGTH_SHORT).show();
            return;
        }
        HarnessSessionStore.createNewSession(this, null);
        CommandCoordinator.reloadActiveSessionIntoMemory(this);
        if (!"chat".equals(activeTab)) switchTab("chat");
        renderActiveHarnessTimeline();
        Toast.makeText(this, "已新建独立会话", Toast.LENGTH_SHORT).show();
    }

    private void showSessionManagerDialog() {
        HarnessSessionStore.SessionMeta active = HarnessSessionStore.ensureActiveSession(this);
        List<HarnessSessionStore.SessionMeta> sessions = HarnessSessionStore.listSessions(this);

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));
        root.setBackgroundColor(ThemeManager.parseColorSafe(theme.surface, Color.parseColor("#11131A")));
        sv.addView(root);

        TextView sub = new TextView(this);
        sub.setText("当前会话：" + active.title + "（" + active.messageCount + " 条事件）");
        sub.setTextColor(Color.parseColor("#94A3B8"));
        sub.setTextSize(12f);
        sub.setPadding(0, 0, 0, dp(8));
        root.addView(sub);

        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        quickRow.setPadding(0, 0, 0, dp(10));

        Button btnRename = makeActionBtn("✏ 重命名", "#1E293B", "#E2E8F0");
        Button btnCompact = makeActionBtn("🗜 压缩 (/compact)", "#162A3A", "#38BDF8");
        Button btnDelete = makeActionBtn("🗑 删除当前", "#2D1820", "#F87171");

        LinearLayout.LayoutParams q1 = new LinearLayout.LayoutParams(0, dp(34), 1f);
        q1.setMarginEnd(dp(6));
        LinearLayout.LayoutParams q2 = new LinearLayout.LayoutParams(0, dp(34), 1.25f);
        q2.setMarginEnd(dp(6));
        LinearLayout.LayoutParams q3 = new LinearLayout.LayoutParams(0, dp(34), 1f);
        btnRename.setLayoutParams(q1);
        btnCompact.setLayoutParams(q2);
        btnDelete.setLayoutParams(q3);
        btnRename.setTextSize(11.5f);
        btnCompact.setTextSize(11.5f);
        btnDelete.setTextSize(11.5f);

        quickRow.addView(btnRename);
        quickRow.addView(btnCompact);
        quickRow.addView(btnDelete);
        root.addView(quickRow);

        Button btnExportMd = makeActionBtn("📤 导出会话 Markdown", "#182234", "#38BDF8");
        btnExportMd.setTextSize(12f);
        LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(34));
        exLp.setMargins(0, 0, 0, dp(10));
        btnExportMd.setLayoutParams(exLp);
        btnExportMd.setOnClickListener(v -> {
            String md = HarnessSessionStore.exportSessionMarkdown(MainActivity.this, active.id);
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("ShellMind Session", md));
            }
            String savedPath = "";
            try {
                File exportDir = getExternalFilesDir("exports");
                if (exportDir == null) exportDir = new File(getFilesDir(), "exports");
                if (!exportDir.exists()) exportDir.mkdirs();
                String safeId = active.id.replaceAll("[^a-zA-Z0-9._-]", "_");
                File outFile = new File(exportDir, safeId + ".md");
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    fos.write(md.getBytes(StandardCharsets.UTF_8));
                }
                savedPath = outFile.getAbsolutePath();
            } catch (Throwable ignored) {}
            Toast.makeText(MainActivity.this,
                    savedPath.isEmpty()
                            ? "已复制会话 Markdown 到剪贴板"
                            : ("已复制并导出 Markdown:\n" + savedPath),
                    Toast.LENGTH_LONG).show();
        });
        root.addView(btnExportMd);

        final AlertDialog[] dlgHolder = new AlertDialog[1];

        btnRename.setOnClickListener(v -> {
            if (dlgHolder[0] != null) dlgHolder[0].dismiss();
            EditText etName = makeStyledEdit(active.title, "输入新会话标题", false);
            new AlertDialog.Builder(this)
                    .setTitle("重命名当前会话")
                    .setView(etName)
                    .setPositiveButton("保存", (d, w) -> {
                        String nt = etName.getText().toString().trim();
                        if (!nt.isEmpty()) {
                            HarnessSessionStore.renameSession(this, active.id, nt);
                            syncSessionBarFromDiskQuietly();
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });

        btnCompact.setOnClickListener(v -> {
            if (CommandCoordinator.isAgentLoopRunning()) {
                Toast.makeText(this, "⏳ 任务执行中，请稍后再压缩上下文", Toast.LENGTH_SHORT).show();
                return;
            }
            int removed = HarnessSessionStore.compactLlmHistory(this, active.id, 8);
            CommandCoordinator.reloadActiveSessionIntoMemory(this);
            renderActiveHarnessTimeline();
            if (dlgHolder[0] != null) dlgHolder[0].dismiss();
            Toast.makeText(this,
                    removed > 0 ? "已压缩上下文（清理 " + removed + " 条旧消息）" : "当前上下文已足够精简",
                    Toast.LENGTH_SHORT).show();
        });

        btnDelete.setOnClickListener(v -> {
            if (CommandCoordinator.isAgentLoopRunning()) {
                Toast.makeText(this, "⏳ 任务执行中，请先停止再删除会话", Toast.LENGTH_SHORT).show();
                return;
            }
            HarnessSessionStore.deleteSession(this, active.id);
            CommandCoordinator.reloadActiveSessionIntoMemory(this);
            renderActiveHarnessTimeline();
            if (dlgHolder[0] != null) dlgHolder[0].dismiss();
            Toast.makeText(this, "已删除会话并切换到最近会话", Toast.LENGTH_SHORT).show();
        });

        TextView listHeader = new TextView(this);
        listHeader.setText("全部会话（点击切换）：");
        listHeader.setTextColor(Color.parseColor("#CBD5E1"));
        listHeader.setTextSize(12f);
        listHeader.setTypeface(null, Typeface.BOLD);
        listHeader.setPadding(0, dp(2), 0, dp(6));
        root.addView(listHeader);

        for (HarnessSessionStore.SessionMeta s : sessions) {
            boolean isCur = s.id.equals(active.id);
            String stLabel;
            if (HarnessSessionStore.STATUS_RUNNING.equals(s.status)) {
                stLabel = "🟢 运行中";
            } else if (HarnessSessionStore.STATUS_WAITING_HUMAN.equals(s.status)) {
                stLabel = "⏸ 待接手";
            } else {
                stLabel = "空闲";
            }

            LinearLayout row = makeCard(
                    isCur ? "#1B2436" : "#151822",
                    isCur ? theme.accent : "#282C3A",
                    10);
            TextView tvTitle = new TextView(this);
            tvTitle.setText((isCur ? "▶ " : "") + s.title);
            tvTitle.setTextColor(Color.parseColor(isCur ? "#FFFFFF" : "#E2E8F0"));
            tvTitle.setTextSize(13f);
            tvTitle.setTypeface(null, Typeface.BOLD);
            row.addView(tvTitle);

            TextView tvMeta = new TextView(this);
            tvMeta.setText(s.messageCount + " 条事件 · " + stLabel);
            tvMeta.setTextColor(Color.parseColor("#94A3B8"));
            tvMeta.setTextSize(11.5f);
            tvMeta.setPadding(0, dp(2), 0, 0);
            row.addView(tvMeta);

            row.setOnClickListener(v -> {
                if (!isCur && CommandCoordinator.isAgentLoopRunning()) {
                    Toast.makeText(this, "⏳ 当前有任务正在执行，请先等待完成或点 [⏹ 急停]", Toast.LENGTH_SHORT).show();
                    return;
                }
                HarnessSessionStore.switchSession(this, s.id);
                CommandCoordinator.reloadActiveSessionIntoMemory(this);
                if (!"chat".equals(activeTab)) switchTab("chat");
                renderActiveHarnessTimeline();
                if (dlgHolder[0] != null) dlgHolder[0].dismiss();
            });
            root.addView(row);
        }

        dlgHolder[0] = new AlertDialog.Builder(this)
                .setTitle("☰ Harness 多会话管理")
                .setView(sv)
                .setPositiveButton("＋ 新建会话", (d, w) -> createAndSwitchNewSession())
                .setNegativeButton("关闭", null)
                .show();
    }

    private void addCheckpointCard(JSONObject cp, boolean scroll) {
        String pkg = cp != null ? cp.optString("pkg", "").trim() : "";
        String reason = cp != null ? cp.optString("reason", "").trim() : "";
        if (reason.isEmpty()) reason = "遇到登录、验证或最终确认界面，请顺手处理后点下方按钮继续";
        String resumePrompt = cp != null ? cp.optString("resumePrompt", "").trim() : "";
        if (resumePrompt.isEmpty()) resumePrompt = "我已在小窗处理完登录/验证，请继续刚才的后台任务";

        LinearLayout card = makeCard("#1A1710", "#F59E0B", theme.cornerRadiusDp);
        TextView header = new TextView(this);
        header.setText("⏸ 待人工接手（Checkpoint）" + (!pkg.isEmpty() ? " · " + pkg : ""));
        header.setTextColor(Color.parseColor("#FBBF24"));
        header.setTextSize(12.5f);
        header.setTypeface(null, Typeface.BOLD);
        card.addView(header);

        TextView body = new TextView(this);
        body.setText(reason);
        body.setTextColor(Color.parseColor("#E2E8F0"));
        body.setTextSize(12.5f);
        body.setPadding(0, dp(5), 0, dp(8));
        card.addView(body);

        final String finalPrompt = resumePrompt;
        Button btnResume = makeActionBtn("▶ 我处理完了，继续执行", "#F59E0B", "#0B0F19");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(38));
        btnResume.setLayoutParams(lp);
        btnResume.setOnClickListener(v -> runCommandWithCurrentContext(finalPrompt));
        card.addView(btnResume);

        layoutMessages.addView(card);
        if (scroll) scrollToBottom();
    }

    private void renderFailureRecoveryCard(HarnessSessionStore.FailureMeta meta) {
        renderFailureRecoveryCard(meta, true);
    }

    private void renderFailureRecoveryCard(HarnessSessionStore.FailureMeta meta, boolean scroll) {
        if (layoutMessages == null) return;
        final HarnessSessionStore.FailureMeta safe = meta != null ? meta : new HarnessSessionStore.FailureMeta();
        final String kind = safe.failureKind != null ? safe.failureKind.trim() : "";
        final String stepReached = safe.stepReached != null ? safe.stepReached.trim() : "";
        final String reason = (safe.humanReason != null && !safe.humanReason.trim().isEmpty())
                ? safe.humanReason.trim()
                : "电脑端本次未能完整走完";
        final String effectivePrompt = (safe.originalPrompt != null && !safe.originalPrompt.trim().isEmpty())
                ? safe.originalPrompt.trim()
                : lastTrackedUserPrompt;
        final String handoffPkg = safe.handoffPackage != null ? safe.handoffPackage.trim() : "";
        final String approvalId = safe.approvalId != null ? safe.approvalId.trim() : "";

        boolean isActionPause = "handoff_human".equals(kind)
                || "permission_or_approval".equals(kind)
                || "input_required".equals(kind)
                || !approvalId.isEmpty()
                || !handoffPkg.isEmpty();

        LinearLayout card = makeCard(
                isActionPause ? "#21190F" : "#241317",
                isActionPause ? "#F59E0B" : "#EF4444",
                theme.cornerRadiusDp);

        TextView header = new TextView(this);
        header.setText("⚠ 电脑端本次未走完");
        header.setTextColor(Color.parseColor(isActionPause ? "#FBBF24" : "#F87171"));
        header.setTextSize(13f);
        header.setTypeface(null, Typeface.BOLD);
        card.addView(header);

        if (!stepReached.isEmpty()) {
            TextView tvStep = new TextView(this);
            tvStep.setText("已执行到：" + stepReached);
            tvStep.setTextColor(Color.parseColor("#CBD5E1"));
            tvStep.setTextSize(12f);
            tvStep.setPadding(0, dp(4), 0, 0);
            card.addView(tvStep);
        }

        TextView tvReason = new TextView(this);
        tvReason.setText("卡住原因：" + reason);
        tvReason.setTextColor(Color.parseColor("#F1F5F9"));
        tvReason.setTextSize(12.5f);
        tvReason.setPadding(0, dp(4), 0, dp(8));
        card.addView(tvReason);

        Button b1Local = makeActionBtn(
                "📱 改由手机本机后台查", "#162A3A", "#38BDF8");
        b1Local.setOnClickListener(v -> {
            if (!"chat".equals(activeTab)) switchTab("chat");
            CommandCoordinator.dispatchLocalOnlyOverrideAsync(MainActivity.this, effectivePrompt);
        });

        Button b2Approve = makeActionBtn(
                "✅ 允许电脑本次执行",
                !approvalId.isEmpty() || "permission_or_approval".equals(kind) ? "#166534" : "#1B2A22",
                !approvalId.isEmpty() || "permission_or_approval".equals(kind) ? "#FFFFFF" : "#4ADE80");
        b2Approve.setOnClickListener(v -> {
            if (!approvalId.isEmpty()) {
                ExoRemoteClient.approveRemoteActionAsync(MainActivity.this, approvalId, true);
                addSystemNote("✅ 已发送授权批准，等待电脑端继续执行…");
            } else {
                CommandCoordinator.dispatchRecoveryToExoAsync(
                        MainActivity.this, effectivePrompt, "✅ 允许电脑本次执行",
                        false, false, true, false);
            }
        });

        Button b3Handoff = makeActionBtn(
                "👋 切前台我来登录/验证",
                "handoff_human".equals(kind) || !handoffPkg.isEmpty() ? "#B45309" : "#292014",
                "handoff_human".equals(kind) || !handoffPkg.isEmpty() ? "#FFFFFF" : "#FBBF24");
        b3Handoff.setOnClickListener(v -> {
            pendingHandoffResumePrompt = effectivePrompt;
            if (handoffResumeBanner != null) {
                handoffResumeBanner.setVisibility(View.VISIBLE);
            }
            boolean launched = false;
            if (!handoffPkg.isEmpty()) {
                try {
                    Intent launch = getPackageManager().getLaunchIntentForPackage(handoffPkg);
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(launch);
                        launched = true;
                    }
                } catch (Throwable ignored) {}
            }
            Toast.makeText(
                    MainActivity.this,
                    launched
                            ? "已为你打开应用，完成后点顶部「我已弄好，让电脑继续」"
                            : "请切到目标应用完成登录/验证，回来后点顶部「我已弄好，让电脑继续」",
                    Toast.LENGTH_LONG).show();
        });

        Button b4Flash = makeActionBtn(
                "🔄 换备用轻量模型重跑",
                "model_error".equals(kind) || "timeout".equals(kind) || "rate_limit".equals(kind) ? "#312E81" : "#1E2235",
                "model_error".equals(kind) || "timeout".equals(kind) || "rate_limit".equals(kind) ? "#FFFFFF" : "#A5B4FC");
        b4Flash.setOnClickListener(v ->
                CommandCoordinator.dispatchRecoveryToExoAsync(
                        MainActivity.this, effectivePrompt, "🔄 换备用轻量模型重跑",
                        true, false, false, false));

        Button b5SkipApp = makeActionBtn(
                "💬 跳过翻 App 直接推荐", "#1F2433", "#E2E8F0");
        b5SkipApp.setOnClickListener(v ->
                CommandCoordinator.dispatchRecoveryToExoAsync(
                        MainActivity.this, effectivePrompt, "💬 跳过翻 App 直接推荐",
                        false, true, false, false));

        List<Button> ordered = new ArrayList<>();
        if ("permission_or_approval".equals(kind) || !approvalId.isEmpty()) {
            ordered.add(b2Approve);
            ordered.add(b1Local);
            ordered.add(b3Handoff);
            ordered.add(b4Flash);
            ordered.add(b5SkipApp);
        } else if ("handoff_human".equals(kind) || !handoffPkg.isEmpty()) {
            ordered.add(b3Handoff);
            ordered.add(b1Local);
            ordered.add(b2Approve);
            ordered.add(b4Flash);
            ordered.add(b5SkipApp);
        } else if ("model_error".equals(kind) || "timeout".equals(kind) || "rate_limit".equals(kind)) {
            ordered.add(b4Flash);
            ordered.add(b1Local);
            ordered.add(b5SkipApp);
            ordered.add(b2Approve);
            ordered.add(b3Handoff);
        } else {
            ordered.add(b1Local);
            ordered.add(b5SkipApp);
            ordered.add(b4Flash);
            ordered.add(b2Approve);
            ordered.add(b3Handoff);
        }

        for (int i = 0; i < ordered.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, dp(3), 0, dp(3));
            row.setLayoutParams(rlp);

            Button left = ordered.get(i);
            left.setTextSize(11.5f);
            left.setPadding(dp(8), dp(6), dp(8), dp(6));
            if (i + 1 < ordered.size()) {
                LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
                lLp.setMarginEnd(dp(6));
                left.setLayoutParams(lLp);
                row.addView(left);

                Button right = ordered.get(i + 1);
                right.setTextSize(11.5f);
                right.setPadding(dp(8), dp(6), dp(8), dp(6));
                right.setLayoutParams(new LinearLayout.LayoutParams(0, dp(36), 1f));
                row.addView(right);
            } else {
                left.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(36)));
                row.addView(left);
            }
            card.addView(row);
        }

        layoutMessages.addView(card);
        if (scroll) scrollToBottom();
    }

    private void addThoughtCard(String thought) {
        addThoughtCard(thought, true);
    }

    private void addThoughtCard(String thought, boolean scroll) {
        LinearLayout card = makeCard("#12151E", theme.border, Math.max(8, theme.cornerRadiusDp - 2));
        TextView header = new TextView(this);
        header.setText("💡 思考过程（点击展开 / 折叠）");
        header.setTextColor(Color.parseColor("#94A3B8"));
        header.setTextSize(12f);
        header.setTypeface(null, Typeface.BOLD);

        LinearLayout bodyBox = new LinearLayout(this);
        bodyBox.setOrientation(LinearLayout.VERTICAL);
        bodyBox.setPadding(0, dp(6), 0, 0);
        bodyBox.setVisibility(View.GONE);
        MarkdownRenderer.renderInto(this, bodyBox, thought, theme, 12f, "#8B92A5");

        header.setOnClickListener(v -> bodyBox.setVisibility(bodyBox.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        card.setOnClickListener(v -> bodyBox.setVisibility(bodyBox.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        card.addView(header);
        card.addView(bodyBox);
        layoutMessages.addView(card);
        if (scroll) scrollToBottom();
    }

    private void addCmdResultCard(boolean approved, String cmd, String output) {
        addCmdResultCard(approved, cmd, output, true);
    }

    private void addCmdResultCard(boolean approved, String cmd, String output, boolean scroll) {
        LinearLayout card = makeCard("#11141C", approved ? "#1F3B2C" : "#3F1D24", Math.max(8, theme.cornerRadiusDp - 2));
        TextView header = new TextView(this);
        header.setText((approved ? "✅ 已执行：" : "❌ 已拦截：") + cmd);
        header.setTextColor(Color.parseColor(approved ? "#4ADE80" : "#F87171"));
        header.setTextSize(11.8f);
        header.setTypeface(Typeface.MONOSPACE);

        TextView body = new TextView(this);
        body.setText(output.length() > 2000 ? output.substring(0, 2000) + "\n...(已截断)" : output);
        body.setTextColor(Color.parseColor("#CBD5E1"));
        body.setTextSize(11f);
        body.setTypeface(Typeface.MONOSPACE);
        body.setPadding(0, dp(6), 0, 0);
        body.setTextIsSelectable(true);
        body.setVisibility(View.GONE);

        header.setOnClickListener(v -> body.setVisibility(body.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        card.setOnClickListener(v -> body.setVisibility(body.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        card.addView(header);
        card.addView(body);
        layoutMessages.addView(card);
        if (scroll) scrollToBottom();
    }

    private void addBubble(String sender, String text, boolean isUser) {
        addBubble(sender, text, isUser, true);
    }

    private void addBubble(String sender, String text, boolean isUser, boolean scroll) {
        final String associatedUserPrompt = lastTrackedUserPrompt;
        LinearLayout card = makeCard(isUser ? theme.userCard : theme.card,
                isUser ? theme.accent : theme.border, theme.cornerRadiusDp);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) card.getLayoutParams();
        lp.gravity = isUser ? Gravity.END : Gravity.START;
        card.setLayoutParams(lp);

        TextView label = new TextView(this);
        label.setText(sender);
        label.setTextColor(isUser
                ? ThemeManager.parseColorSafe(theme.accent, Color.parseColor("#FF1E3C"))
                : Color.parseColor("#38BDF8"));
        label.setTextSize(11.5f);
        label.setTypeface(null, Typeface.BOLD);
        card.addView(label);

        LinearLayout mdBox = new LinearLayout(this);
        mdBox.setOrientation(LinearLayout.VERTICAL);
        mdBox.setPadding(0, dp(4), 0, 0);
        MarkdownRenderer.renderInto(this, mdBox, text, theme, 13.8f, "#F3F4F6");
        card.addView(mdBox);

        if (!isUser) {
            LinearLayout actionRow = new LinearLayout(this);
            actionRow.setOrientation(LinearLayout.HORIZONTAL);
            actionRow.setGravity(Gravity.END);
            actionRow.setPadding(0, dp(6), 0, 0);

            Button btnCopy = makeActionBtn("📋 复制", "#181C28", "#94A3B8");
            btnCopy.setTextSize(11f);
            btnCopy.setPadding(dp(10), dp(2), dp(10), dp(2));
            btnCopy.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(26)));
            btnCopy.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("ShellMind", text != null ? text : ""));
                }
                Toast.makeText(MainActivity.this, "已复制回复", Toast.LENGTH_SHORT).show();
            });
            actionRow.addView(btnCopy);

            if (ConfigManager.isPartEnabled(this, "exo-remote")) {
                Button btnEscalate = makeActionBtn("🧠 升维交主脑", "#231936", "#E879F9");
                btnEscalate.setTextSize(11f);
                btnEscalate.setPadding(dp(10), dp(2), dp(10), dp(2));
                LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, dp(26));
                elp.setMarginStart(dp(6));
                btnEscalate.setLayoutParams(elp);
                btnEscalate.setOnClickListener(v -> {
                    switchTab("chat");
                    CommandCoordinator.dispatchEscalatedToMainBrainAsync(
                            MainActivity.this, associatedUserPrompt, text);
                });
                actionRow.addView(btnEscalate);
            }
            card.addView(actionRow);
        }

        layoutMessages.addView(card);
        if (scroll) scrollToBottom();
    }

    private TextView addSystemNote(String text) {
        return addSystemNote(text, true);
    }

    private TextView addSystemNote(String text, boolean scroll) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#8B92A5"));
        tv.setTextSize(12f);
        tv.setPadding(dp(4), dp(5), dp(4), dp(5));
        layoutMessages.addView(tv);
        if (scroll) scrollToBottom();
        return tv;
    }

    private LinearLayout makeCard(String fillHex, String strokeHex, int radiusDp) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(ThemeManager.parseColorSafe(fillHex, Color.parseColor("#151822")));
        gd.setStroke(dp(1), ThemeManager.parseColorSafe(strokeHex, Color.parseColor("#282C3A")));
        gd.setCornerRadius(dp(radiusDp));
        box.setBackground(gd);
        box.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(5), 0, dp(5));
        box.setLayoutParams(lp);
        return box;
    }

    private Button makeActionBtn(String text, String bgHex, String fgHex) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(ThemeManager.parseColorSafe(fgHex, Color.WHITE));
        b.setTextSize(12.5f);
        b.setTypeface(null, Typeface.BOLD);
        b.setAllCaps(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setIncludeFontPadding(false);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(ThemeManager.parseColorSafe(bgHex, Color.parseColor("#1F2433")));
        gd.setCornerRadius(dp(8));
        b.setBackground(gd);
        return b;
    }

    private void recordAudit(boolean ok, String purpose, String cmd, String change, String output) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        auditLogs.add("[" + ts + "] " + (ok ? "✅" : "❌") + "\n"
                + "动作: " + purpose + "\n详情: "
                + (output != null && output.length() > 220 ? output.substring(0, 220) + "..." : output));
    }

    private void showAuditLogs() {
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        StringBuilder sb = new StringBuilder();
        synchronized (auditLogs) {
            if (auditLogs.isEmpty()) sb.append("本次会话暂无操作与改动记录。");
            else for (String s : auditLogs) sb.append(s).append("\n\n");
        }
        tv.setText(sb.toString());
        tv.setTextColor(Color.parseColor("#E2E8F0"));
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setPadding(dp(18), dp(14), dp(18), dp(14));
        tv.setBackgroundColor(ThemeManager.parseColorSafe(theme.surface, Color.parseColor("#11131A")));
        tv.setTextIsSelectable(true);
        sv.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle("📋 操作记录日志")
                .setView(sv)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void scrollToBottom() {
        scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
