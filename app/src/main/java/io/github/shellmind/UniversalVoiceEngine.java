package io.github.shellmind;

import android.Manifest;
import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;

import com.iflytek.inputmethod.depend.speech.entity.SpeechResult;
import com.iflytek.inputmethod.depend.speech.interfaces.ISpeechListener;
import com.iflytek.inputmethod.depend.speech.interfaces.ISpeechRecognizer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 全机型跨输入法 4 级自适应「唤起即直听」引擎 (UniversalVoiceEngine v2.2)：
 * 1. 全链路接入 SelfDiagnostics 遥测日志，任何错误码 100% 透明可查；
 * 2. 修复 Android 15 下讯飞后台 SpeechService 受限或返回非 20006 错误码时未降级的问题（1.1s 首帧看门狗 + 全错误码无条件瞬时降级）；
 * 3. 原生 AudioRecord VAD 直听支持蓝牙耳机麦克风自动路由 (SCO / BLE Headset)、自适应环境底噪阈值，
 *    以及 gemini-3.8-flash -> gemini-3.5-flash-lite -> gemini-4-hydrogen 三模型无感容灾转写！
 */
public class UniversalVoiceEngine {

    public static final String MODE_AUTO = "AUTO";
    public static final String MODE_IFLYTEK = "IFLYTEK_BINDER";
    public static final String MODE_SYSTEM = "SYSTEM_RECOGNIZER";
    public static final String MODE_IME_PANEL = "IME_AUTO_VOICE";
    public static final String MODE_CLOUD_VAD = "CLOUD_MIC_VAD";

    public interface VoiceCallback {
        void onListeningStarted(String engineBadge);
        void onVolumeLevel(int level0To100);
        void onPartialTranscript(String partialText);
        void onFinalTranscript(String finalText, String engineBadge);
        default void onRawAudioReadyForOnePass(byte[] wavBytes, String engineBadge) {}
        void onSwitchToImeAutoVoice();
        void onVoiceError(String errorMsg);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile boolean listening = false;
    private static volatile boolean userCancelled = false;
    private static volatile ISpeechRecognizer iflyBoundService;
    private static volatile ServiceConnection iflyConn;
    private static volatile Context iflyBoundCtx;
    private static volatile SpeechRecognizer sysRecognizer;
    private static volatile Thread vadMicThread;
    private static volatile AtomicBoolean activeVadStopToken = new AtomicBoolean(true);
    private static final Object VAD_THREAD_LOCK = new Object();
    private static final StringBuilder iflySessionBuf = new StringBuilder();

    public static boolean isListening() {
        return listening;
    }

    public static String detectBestEngineSummary(Context ctx) {
        String pref = ConfigManager.prefs(ctx).getString("voice_engine_mode", MODE_AUTO);
        String defaultIme = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        boolean iflySpeechAvailable = hasIflytekSpeechService(ctx);
        ComponentName extRec = findExternalRecognitionService(ctx, defaultIme);
        boolean hasApiKey = !ModelProfileManager.getApiKeyForSlot(ctx, "primary").isEmpty()
                || !ModelProfileManager.getApiKeyForSlot(ctx, "helper").isEmpty();
        boolean exoReady = ConfigManager.isExoPaired(ctx) || ConfigManager.hasUsableHubConfig(ctx);

        if (MODE_IFLYTEK.equals(pref) && iflySpeechAvailable) return "讯飞引擎直连 -> 输入法/VAD容灾";
        if (MODE_SYSTEM.equals(pref) && extRec != null) return "系统语音直连 (" + extRec.getPackageName() + ")";
        if (MODE_IME_PANEL.equals(pref)) return "输入法语音面板自点亮 (" + shortImeName(defaultIme) + ")";
        if (MODE_CLOUD_VAD.equals(pref)) return "原生麦克风/蓝牙耳机 VAD 直听";

        if (extRec != null) {
            return "系统语音静默直连 (" + shortPkgLabel(extRec.getPackageName()) + ")";
        }
        if (iflySpeechAvailable) {
            return "讯飞直连 + 系统/本地VAD兜底";
        }
        if (hasApiKey) {
            return "无抢焦原生直听 (VAD + 一步音频直调)";
        }
        if (exoReady) {
            return "无抢焦原生直听 (0-API 电脑联动语音直传)";
        }
        return "输入法语音面板 (" + shortImeName(defaultIme) + ")";
    }

    public static void startDirectListening(Context ctx, VoiceCallback cb) {
        if (ctx == null || cb == null) return;
        final Context app = ctx.getApplicationContext();
        stopListening(app);

        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            SelfDiagnostics.log("VOICE", "RECORD_AUDIO permission missing");
            cb.onVoiceError("尚未授予麦克风录音权限 (RECORD_AUDIO)");
            return;
        }

        String mode = ConfigManager.prefs(app).getString("voice_engine_mode", MODE_AUTO);
        String defaultIme = Settings.Secure.getString(app.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        boolean iflyAvailable = hasIflytekSpeechService(app);
        ComponentName extRec = findExternalRecognitionService(app, defaultIme);
        String primaryKey = ModelProfileManager.getApiKeyForSlot(app, "primary");
        String helperKey = ModelProfileManager.getApiKeyForSlot(app, "helper");
        boolean hasApiKey = !primaryKey.isEmpty() || !helperKey.isEmpty();
        boolean exoReady = ConfigManager.isExoPaired(app) || ConfigManager.hasUsableHubConfig(app);
        boolean canUseVad = hasApiKey || exoReady;

        KeyguardManager km = (KeyguardManager) app.getSystemService(Context.KEYGUARD_SERVICE);
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        boolean keyguardLocked = km != null && km.isKeyguardLocked();
        boolean screenOff = pm != null && !pm.isInteractive();
        boolean headsetEyesFree = findHeadsetInputDevice(app) != null;

        SelfDiagnostics.log("VOICE", "startDirectListening mode=" + mode
                + " ime=" + defaultIme + " ifly=" + iflyAvailable + " hasKey=" + hasApiKey + " exo=" + exoReady
                + " locked=" + keyguardLocked + " screenOff=" + screenOff + " headset=" + headsetEyesFree
                + " extRec=" + (extRec != null ? extRec.flattenToShortString() : "none"));

        if (MODE_IME_PANEL.equals(mode)) {
            triggerImeAutoVoicePanel(app, cb, null);
            return;
        }
        if (MODE_CLOUD_VAD.equals(mode)) {
            startCloudMicVad(app, cb);
            return;
        }
        if (MODE_IFLYTEK.equals(mode) && iflyAvailable) {
            startIflytekDirectBinder(app, cb, canUseVad ? () -> startCloudMicVad(app, cb) : () -> triggerImeAutoVoicePanel(app, cb, null));
            return;
        }
        if (MODE_SYSTEM.equals(mode) && extRec != null) {
            startExternalSystemRecognizer(app, extRec, cb, canUseVad ? () -> startCloudMicVad(app, cb) : () -> triggerImeAutoVoicePanel(app, cb, null));
            return;
        }

        // AUTO 直听策略：
        // 1. 优先不弹键盘的系统级 RecognitionService（如部分厂商自带系统语音服务）
        // 2. 前台且优先电脑端协同或无本地模型 Key 时，在无感直连失败后优先唤醒输入法语音转文字面板，找不到语音键再自动回落原生 VAD
        boolean foregroundForIme = !keyguardLocked && !screenOff && !headsetEyesFree;
        boolean preferImeOverVad = foregroundForIme
                && ("prefer_exo".equals(ConfigManager.getExoRouteMode(app))
                        || (primaryKey.isEmpty() && helperKey.isEmpty()));
        final Runnable afterDirectAsrFallback = preferImeOverVad
                ? () -> triggerImeAutoVoicePanel(app, cb, () -> { if (canUseVad) startCloudMicVad(app, cb); })
                : (canUseVad ? () -> startCloudMicVad(app, cb) : () -> triggerImeAutoVoicePanel(app, cb, null));

        if (extRec != null) {
            Runnable extFallback = iflyAvailable
                    ? () -> startIflytekDirectBinder(app, cb, afterDirectAsrFallback)
                    : afterDirectAsrFallback;
            startExternalSystemRecognizer(app, extRec, cb, extFallback);
            return;
        }
        // 2. 优先本机讯飞直连 ASR（0.2s 本地/端云直出中文文本，不走海外模型节点）
        if (iflyAvailable) {
            startIflytekDirectBinder(app, cb, afterDirectAsrFallback);
            return;
        }
        // 3. 前台无 Key 或 prefer_exo 时优先输入法语音面板直转中文，找不到语音键再自动回落 VAD
        if (preferImeOverVad) {
            triggerImeAutoVoicePanel(app, cb, () -> { if (canUseVad) startCloudMicVad(app, cb); });
            return;
        }
        // 4. 有本地 API Key 或已配对电脑联动时，0ms 启动本进程原生麦克风 / 蓝牙 VAD 直听
        if (canUseVad) {
            startCloudMicVad(app, cb);
            return;
        }
        triggerImeAutoVoicePanel(app, cb, null);
    }

    public static void finishAndCommitNow(Context ctx) {
        activeVadStopToken.set(true);
        try {
            ISpeechRecognizer ifly = iflyBoundService;
            if (ifly != null) ifly.stopListening();
        } catch (Throwable ignored) {}
        MAIN.post(() -> {
            try {
                if (sysRecognizer != null) sysRecognizer.stopListening();
            } catch (Throwable ignored) {}
        });
    }

    public static void stopListening(Context ctx) {
        listening = false;
        userCancelled = true;
        activeVadStopToken.set(true);
        try {
            ISpeechRecognizer ifly = iflyBoundService;
            if (ifly != null) ifly.cancel();
        } catch (Throwable ignored) {}
        unbindIflyQuietly();
        if (ctx != null) {
            HudForegroundService.demoteMicQuietly(ctx.getApplicationContext());
        }
        MAIN.post(() -> {
            if (sysRecognizer != null) {
                try {
                    sysRecognizer.cancel();
                    sysRecognizer.destroy();
                } catch (Throwable ignored) {}
                sysRecognizer = null;
            }
        });
    }

    private static void unbindIflyQuietly() {
        ServiceConnection conn = iflyConn;
        Context c = iflyBoundCtx;
        iflyConn = null;
        iflyBoundCtx = null;
        iflyBoundService = null;
        if (conn != null && c != null) {
            try { c.unbindService(conn); } catch (Throwable ignored) {}
        }
    }

    // ==================== Tier 1: 讯飞输入法原生 SpeechService AIDL 直连（带 1.1s 首帧看门狗无感降级） ====================

    public static boolean hasIflytekSpeechService(Context ctx) {
        try {
            Intent i = new Intent("com.iflytek.inputmethod.speech");
            i.setPackage("com.iflytek.inputmethod");
            List<ResolveInfo> res = ctx.getPackageManager().queryIntentServices(i, 0);
            return res != null && !res.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    private static void startIflytekDirectBinder(Context app, VoiceCallback cb, Runnable onFallback) {
        userCancelled = false;
        iflySessionBuf.setLength(0);
        final AtomicBoolean fallbackFired = new AtomicBoolean(false);
        final AtomicBoolean gotLiveSignal = new AtomicBoolean(false);
        final AtomicBoolean sessionDone = new AtomicBoolean(false);

        final Runnable triggerSafeFallback = () -> {
            if (userCancelled || sessionDone.get()) return;
            if (fallbackFired.compareAndSet(false, true)) {
                listening = false;
                try {
                    if (iflyBoundService != null) iflyBoundService.cancel();
                } catch (Throwable ignored) {}
                unbindIflyQuietly();
                SelfDiagnostics.log("VOICE", "iFlytek background binder inactive/restricted -> seamless fallback");
                MAIN.post(onFallback);
            }
        };

        final ISpeechListener listener = new ISpeechListener.Stub() {
            @Override
            public void onVolumeChanged(int volume) {
                if (sessionDone.get() || fallbackFired.get()) return;
                gotLiveSignal.set(true);
                int scaled = Math.max(5, Math.min(100, volume * 4));
                MAIN.post(() -> cb.onVolumeLevel(scaled));
            }

            @Override
            public void onBeginOfSpeech() {
                if (sessionDone.get() || fallbackFired.get()) return;
                gotLiveSignal.set(true);
                listening = true;
                SelfDiagnostics.log("VOICE", "iFlytek onBeginOfSpeech OK");
                MAIN.post(() -> cb.onListeningStarted("讯飞直听"));
            }

            @Override
            public void onEndOfSpeech() {
            }

            @Override
            public void onResult(SpeechResult result) {
                gotLiveSignal.set(true);
                if (result == null || fallbackFired.get() || sessionDone.get()) return;
                String piece = parseIflyResultText(result.getResult());
                if (!piece.isEmpty()) {
                    iflySessionBuf.append(piece);
                }
                final String currentFull = iflySessionBuf.toString().trim();
                final boolean last = result.isLast();
                if (last) {
                    sessionDone.set(true);
                    unbindIflyQuietly();
                }
                MAIN.post(() -> {
                    if (!last) {
                        if (!currentFull.isEmpty()) cb.onPartialTranscript(currentFull);
                    } else {
                        listening = false;
                        if (!currentFull.isEmpty()) {
                            SelfDiagnostics.log("VOICE", "iFlytek final result len=" + currentFull.length());
                            cb.onFinalTranscript(currentFull, "讯飞直听");
                        } else {
                            cb.onVoiceError("未听清语音，点击声波可重说");
                        }
                    }
                });
            }

            @Override
            public void onError(int errorCode) {
                listening = false;
                if (userCancelled || sessionDone.get() || fallbackFired.get()) {
                    unbindIflyQuietly();
                    return;
                }
                SelfDiagnostics.log("VOICE", "iFlytek onError code=" + errorCode);
                String partial = iflySessionBuf.toString().trim();
                if (!partial.isEmpty()) {
                    sessionDone.set(true);
                    unbindIflyQuietly();
                    MAIN.post(() -> cb.onFinalTranscript(partial, "讯飞直听"));
                } else {
                    triggerSafeFallback.run();
                }
            }
        };

        try {
            unbindIflyQuietly();
            Intent bindIntent = new Intent("com.iflytek.inputmethod.speech");
            bindIntent.setPackage("com.iflytek.inputmethod");

            iflyConn = new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder service) {
                    if (userCancelled || sessionDone.get() || fallbackFired.get()) {
                        unbindIflyQuietly();
                        return;
                    }
                    try {
                        iflyBoundService = ISpeechRecognizer.Stub.asInterface(service);
                        listening = true;
                        SelfDiagnostics.log("VOICE", "iFlytek SpeechService bound, calling startListening");
                        MAIN.post(() -> cb.onListeningStarted("讯飞直听"));
                        iflyBoundService.startListening(new Intent(), listener);
                    } catch (Throwable t) {
                        SelfDiagnostics.log("VOICE", "iFlytek startListening exception: " + t.getMessage());
                        triggerSafeFallback.run();
                    }
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    iflyBoundService = null;
                }
            };
            iflyBoundCtx = app;

            boolean bound = app.bindService(bindIntent, iflyConn, Context.BIND_AUTO_CREATE);
            if (!bound) {
                SelfDiagnostics.log("VOICE", "bindService com.iflytek.inputmethod.speech returned false");
                triggerSafeFallback.run();
                return;
            }
            MAIN.postDelayed(() -> {
                if (!userCancelled && !sessionDone.get() && !gotLiveSignal.get() && !fallbackFired.get()) {
                    triggerSafeFallback.run();
                }
            }, 1150);
        } catch (Throwable t) {
            SelfDiagnostics.log("VOICE", "iFlytek bind error: " + t.getMessage());
            triggerSafeFallback.run();
        }
    }

    private static String parseIflyResultText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String t = raw.trim();
        if (t.startsWith("{") && t.contains("\"ws\"")) {
            try {
                JSONObject j = new JSONObject(t);
                JSONArray ws = j.optJSONArray("ws");
                if (ws != null) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < ws.length(); i++) {
                        JSONArray cw = ws.getJSONObject(i).optJSONArray("cw");
                        if (cw != null && cw.length() > 0) {
                            sb.append(cw.getJSONObject(0).optString("w", ""));
                        }
                    }
                    return sb.toString();
                }
            } catch (Exception ignored) {}
        }
        return raw;
    }

    // ==================== Tier 2: 跨品牌系统标准 RecognitionService 直连 ====================

    public static ComponentName findExternalRecognitionService(Context ctx, String preferredIme) {
        try {
            List<ResolveInfo> list = ctx.getPackageManager().queryIntentServices(
                    new Intent(RecognitionService.SERVICE_INTERFACE), 0);
            if (list == null || list.isEmpty()) return null;
            String imePkg = "";
            if (preferredIme != null && preferredIme.contains("/")) {
                imePkg = preferredIme.substring(0, preferredIme.indexOf('/'));
            }
            ComponentName fallback = null;
            for (ResolveInfo ri : list) {
                if (ri == null || ri.serviceInfo == null || !ri.serviceInfo.enabled || !ri.serviceInfo.exported) continue;
                String pkg = ri.serviceInfo.packageName;
                if (ctx.getPackageName().equals(pkg)) continue;
                ComponentName cn = new ComponentName(pkg, ri.serviceInfo.name);
                if (!imePkg.isEmpty() && pkg.equals(imePkg)) {
                    return cn;
                }
                if (fallback == null) fallback = cn;
            }
            return fallback;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void startExternalSystemRecognizer(
            Context app,
            ComponentName serviceComp,
            VoiceCallback cb,
            Runnable onFallback
    ) {
        userCancelled = false;
        final AtomicBoolean readyOrFinished = new AtomicBoolean(false);
        final AtomicBoolean fallbackFired = new AtomicBoolean(false);
        final Runnable fireFallbackOnce = () -> {
            if (userCancelled) return;
            if (fallbackFired.compareAndSet(false, true)) {
                readyOrFinished.set(true);
                listening = false;
                MAIN.post(() -> {
                    if (sysRecognizer != null) {
                        try {
                            sysRecognizer.cancel();
                            sysRecognizer.destroy();
                        } catch (Throwable ignored) {}
                        sysRecognizer = null;
                    }
                    if (!userCancelled && onFallback != null) {
                        onFallback.run();
                    }
                });
            }
        };

        MAIN.post(() -> {
            try {
                if (sysRecognizer != null) {
                    try { sysRecognizer.destroy(); } catch (Throwable ignored) {}
                }
                sysRecognizer = SpeechRecognizer.createSpeechRecognizer(app, serviceComp);
                final String badge = shortPkgLabel(serviceComp.getPackageName()) + "直听";
                sysRecognizer.setRecognitionListener(new RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle params) {
                        readyOrFinished.set(true);
                        listening = true;
                        SelfDiagnostics.log("VOICE", "External RecognitionService ready: " + serviceComp);
                        cb.onListeningStarted(badge);
                    }
                    @Override public void onBeginningOfSpeech() {
                        readyOrFinished.set(true);
                    }
                    @Override public void onRmsChanged(float rmsdB) {
                        int lvl = Math.max(5, Math.min(100, Math.round((rmsdB + 2f) * 8f)));
                        cb.onVolumeLevel(lvl);
                    }
                    @Override public void onBufferReceived(byte[] buffer) {}
                    @Override public void onEndOfSpeech() {}
                    @Override public void onError(int error) {
                        readyOrFinished.set(true);
                        listening = false;
                        SelfDiagnostics.log("VOICE", "External RecognitionService err=" + error);
                        fireFallbackOnce.run();
                    }
                    @Override public void onResults(Bundle results) {
                        readyOrFinished.set(true);
                        listening = false;
                        ArrayList<String> matches = results != null
                                ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                        if (matches != null && !matches.isEmpty() && !matches.get(0).trim().isEmpty()) {
                            cb.onFinalTranscript(matches.get(0).trim(), badge);
                        } else {
                            cb.onVoiceError("未听清指令，点击声波可重说");
                        }
                    }
                    @Override public void onPartialResults(Bundle partialResults) {
                        readyOrFinished.set(true);
                        ArrayList<String> matches = partialResults != null
                                ? partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                        if (matches != null && !matches.isEmpty() && !matches.get(0).trim().isEmpty()) {
                            cb.onPartialTranscript(matches.get(0).trim());
                        }
                    }
                    @Override public void onEvent(int eventType, Bundle params) {}
                });

                Intent recIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                recIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                recIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
                recIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
                sysRecognizer.startListening(recIntent);
                MAIN.postDelayed(() -> {
                    if (!userCancelled && !readyOrFinished.get()) {
                        SelfDiagnostics.log("VOICE", "External RecognitionService 1500ms ready-watchdog -> fallback");
                        fireFallbackOnce.run();
                    }
                }, 1500);
            } catch (Throwable t) {
                SelfDiagnostics.log("VOICE", "External RecognitionService exception: " + t.getMessage());
                fireFallbackOnce.run();
            }
        });
    }

    // ==================== Tier 3: 搜狗/百度/微信输入法软键盘语音面板毫秒自点亮 ====================

    private static void triggerImeAutoVoicePanel(Context app, VoiceCallback cb) {
        triggerImeAutoVoicePanel(app, cb, null);
    }

    private static void triggerImeAutoVoicePanel(Context app, VoiceCallback cb, Runnable onFallbackIfNoButton) {
        SelfDiagnostics.log("VOICE", "Activating IME_AUTO_VOICE panel (IME-First)");
        MAIN.post(cb::onSwitchToImeAutoVoice);
        if (PrivilegeSeedManager.hasWriteSecureSettings(app)) {
            new Thread(() -> {
                try {
                    Thread.sleep(360);
                    boolean clicked = PrivilegeSeedManager.withAccessibilityPulse(app, 950,
                            ShellMindAccessibilityService::autoTriggerImeVoiceButton);
                    SelfDiagnostics.log("VOICE", "IME voice button auto-clicked=" + clicked);
                    if (!clicked && onFallbackIfNoButton != null) {
                        SelfDiagnostics.log("VOICE", "IME voice button missing -> fallback to VAD");
                        MAIN.post(onFallbackIfNoButton);
                    }
                } catch (Throwable e) {
                    SelfDiagnostics.log("VOICE", "IME auto-click err: " + e.getMessage());
                    if (onFallbackIfNoButton != null) {
                        MAIN.post(onFallbackIfNoButton);
                    }
                }
            }).start();
        }
    }

    // ==================== Tier 4: 全机型原生麦克风 / 蓝牙耳机 VAD 直听 + 3 模型容灾秒转写 ====================

    private static AudioDeviceInfo findHeadsetInputDevice(Context app) {
        try {
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return null;
            AudioDeviceInfo[] inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS);
            for (AudioDeviceInfo d : inputs) {
                int type = d.getType();
                if ((Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                        || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                        || type == AudioDeviceInfo.TYPE_USB_HEADSET) {
                    return d;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static void startCloudMicVad(Context app, VoiceCallback cb) {
        final String apiKey = ModelProfileManager.getApiKeyForSlot(app, "primary");
        final String helperKey = ModelProfileManager.getApiKeyForSlot(app, "helper");
        final boolean exoReady = ConfigManager.isExoPaired(app) || ConfigManager.hasUsableHubConfig(app);
        if (apiKey.isEmpty() && helperKey.isEmpty() && !exoReady) {
            triggerImeAutoVoicePanel(app, cb);
            return;
        }
        userCancelled = false;
        final AtomicBoolean sessionStop = new AtomicBoolean(false);
        final Thread prevThread;
        synchronized (VAD_THREAD_LOCK) {
            activeVadStopToken.set(true);
            activeVadStopToken = sessionStop;
            prevThread = vadMicThread;
        }
        listening = true;
        AudioDeviceInfo headsetMic = findHeadsetInputDevice(app);
        final String badge = headsetMic != null ? "蓝牙/耳机直听" : "直接语音";
        SelfDiagnostics.log("VOICE", "Starting AudioRecord VAD, headsetMic=" + (headsetMic != null ? headsetMic.getProductName() : "builtin"));
        MAIN.post(() -> cb.onListeningStarted(badge));

        Thread newThread = new Thread(() -> {
            if (prevThread != null && prevThread.isAlive()) {
                try { prevThread.join(700); } catch (InterruptedException ignored) {}
            }
            if (sessionStop.get()) {
                listening = false;
                return;
            }
            final int sampleRate = 16000;
            int minBuf = AudioRecord.getMinBufferSize(
                    sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) minBuf = 3200;
            AudioRecord recorder = null;
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            boolean scoStarted = false;
            ByteArrayOutputStream pcmOut = new ByteArrayOutputStream();
            try {
                recorder = new AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(minBuf * 2, 6400)
                );
                if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                    listening = false;
                    SelfDiagnostics.log("VOICE", "AudioRecord STATE_UNINITIALIZED -> fallback IME panel");
                    if (!sessionStop.get()) MAIN.post(() -> triggerImeAutoVoicePanel(app, cb));
                    return;
                }

                if (headsetMic != null) {
                    try {
                        recorder.setPreferredDevice(headsetMic);
                        if (am != null && headsetMic.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                            am.startBluetoothSco();
                            am.setBluetoothScoOn(true);
                            scoStarted = true;
                        }
                    } catch (Throwable ignored) {}
                }

                recorder.startRecording();

                short[] frame = new short[1600]; // 100ms per frame
                boolean speechDetected = false;
                int silentFramesAfterSpeech = 0;
                int totalFrames = 0;
                int zeroReads = 0;
                double ambientFloor = 160.0;
                double peakRms = 0.0;

                while (!sessionStop.get() && totalFrames < 120) {
                    int read = recorder.read(frame, 0, frame.length);
                    if (read < 0) {
                        SelfDiagnostics.log("VOICE", "AudioRecord read error=" + read);
                        break;
                    }
                    if (read == 0) {
                        if (++zeroReads >= 10) {
                            SelfDiagnostics.log("VOICE", "AudioRecord consecutive zero reads=" + zeroReads);
                            break;
                        }
                        try { Thread.sleep(10); } catch (InterruptedException ie) { break; }
                        continue;
                    }
                    zeroReads = 0;
                    totalFrames++;

                    double sumSq = 0;
                    byte[] rawBytes = new byte[read * 2];
                    for (int i = 0; i < read; i++) {
                        short s = frame[i];
                        sumSq += (double) s * s;
                        rawBytes[i * 2] = (byte) (s & 0xff);
                        rawBytes[i * 2 + 1] = (byte) ((s >> 8) & 0xff);
                    }
                    pcmOut.write(rawBytes);

                    double rms = Math.sqrt(sumSq / read);
                    if (rms > peakRms) peakRms = rms;
                    if (totalFrames <= 2 && rms > 10 && rms < 600) {
                        ambientFloor = (ambientFloor + rms) * 0.5;
                    }
                    double triggerThreshold = Math.max(190.0, Math.min(520.0, ambientFloor * 1.9));

                    int level = Math.max(6, Math.min(100, (int) (rms / 26.0)));
                    MAIN.post(() -> cb.onVolumeLevel(level));

                    if (rms > triggerThreshold) {
                        if (!speechDetected) {
                            speechDetected = true;
                            MAIN.post(() -> cb.onPartialTranscript("正在听你说话…"));
                        }
                        silentFramesAfterSpeech = 0;
                    } else if (speechDetected) {
                        silentFramesAfterSpeech++;
                        if (silentFramesAfterSpeech >= 9) { // 说话后停顿 0.9s 自动完成
                            break;
                        }
                    } else if (totalFrames >= 55) { // 5.5s 未开口自动收起
                        break;
                    }
                }

                recorder.stop();
                listening = false;
                SelfDiagnostics.log("VOICE", "AudioRecord done frames=" + totalFrames
                        + " peakRms=" + Math.round(peakRms) + " speechDetected=" + speechDetected);

                if (peakRms < 5.0) {
                    // 峰值接近 0 说明系统拦截了后台麦克风，自动无缝切换至输入法语音直拉面板！
                    SelfDiagnostics.log("VOICE", "Zero-amplitude mic stream -> auto-switching to IME voice panel");
                    MAIN.post(() -> triggerImeAutoVoicePanel(app, cb));
                    return;
                }

                if (!speechDetected || pcmOut.size() < 3200) {
                    MAIN.post(() -> cb.onVoiceError("未检测到说话声音，点击声波可重说"));
                    return;
                }

                byte[] wavBytes = wrapPcm16MonoAsWav(pcmOut.toByteArray(), sampleRate);
                if (apiKey.isEmpty() && helperKey.isEmpty() && exoReady) {
                    SelfDiagnostics.log("VOICE", "0-API Exoskeleton voice route bytes=" + wavBytes.length);
                    MAIN.post(() -> cb.onRawAudioReadyForOnePass(wavBytes, "🖥 外骨骼语音"));
                    return;
                }
                String audioMode = ModelProfileManager.getEffectiveAudioMode(app);
                if ("native_inline".equals(audioMode) || "native_input_audio".equals(audioMode)) {
                    SelfDiagnostics.log("VOICE", "One-pass audio direct route mode=" + audioMode + " bytes=" + wavBytes.length);
                    MAIN.post(() -> cb.onRawAudioReadyForOnePass(wavBytes, badge + "·一步直通"));
                    return;
                }
                if ("unsupported".equals(audioMode)) {
                    SelfDiagnostics.log("VOICE", "Audio unsupported on current profile");
                    MAIN.post(() -> cb.onVoiceError("当前主模型仅支持纯文本，亮屏请用输入法语音键，或在台面让大管家配个语音副手"));
                    return;
                }

                MAIN.post(() -> cb.onPartialTranscript("⚡ 正在极速识别…"));
                String transcript = transcribeWavBytesBestEffort(app, wavBytes);
                if (transcript != null && !transcript.trim().isEmpty()) {
                    final String clean = transcript.trim();
                    SelfDiagnostics.log("VOICE", "VAD transcribed OK: " + clean);
                    MAIN.post(() -> cb.onFinalTranscript(clean, badge));
                } else {
                    MAIN.post(() -> cb.onVoiceError("网络拥塞导致转写为空，点击声波重说或点右上 [⌨键盘]"));
                }
            } catch (Throwable e) {
                listening = false;
                SelfDiagnostics.log("VOICE", "VAD exception: " + e.getMessage());
                MAIN.post(() -> cb.onVoiceError("语音识别异常: " + e.getMessage()));
            } finally {
                if (scoStarted && am != null) {
                    try {
                        am.setBluetoothScoOn(false);
                        am.stopBluetoothSco();
                    } catch (Throwable ignored) {}
                }
                if (recorder != null) {
                    try { recorder.release(); } catch (Throwable ignored) {}
                }
                HudForegroundService.demoteMicQuietly(app);
            }
        }, "sm_vad_mic");
        synchronized (VAD_THREAD_LOCK) {
            vadMicThread = newThread;
        }
        newThread.setDaemon(true);
        newThread.start();
    }

    private static byte[] wrapPcm16MonoAsWav(byte[] pcm, int sampleRate) {
        int totalDataLen = pcm.length + 36;
        int byteRate = sampleRate * 2;
        byte[] header = new byte[44];
        header[0] = 'R'; header[1] = 'I'; header[2] = 'F'; header[3] = 'F';
        writeIntLE(header, 4, totalDataLen);
        header[8] = 'W'; header[9] = 'A'; header[10] = 'V'; header[11] = 'E';
        header[12] = 'f'; header[13] = 'm'; header[14] = 't'; header[15] = ' ';
        writeIntLE(header, 16, 16);
        header[20] = 1; header[21] = 0;
        header[22] = 1; header[23] = 0;
        writeIntLE(header, 24, sampleRate);
        writeIntLE(header, 28, byteRate);
        header[32] = 2; header[33] = 0;
        header[34] = 16; header[35] = 0;
        header[36] = 'd'; header[37] = 'a'; header[38] = 't'; header[39] = 'a';
        writeIntLE(header, 40, pcm.length);

        byte[] wav = new byte[44 + pcm.length];
        System.arraycopy(header, 0, wav, 0, 44);
        System.arraycopy(pcm, 0, wav, 44, pcm.length);
        return wav;
    }

    public static byte[] buildSilenceWavBytes(int durationMs) {
        int clamped = Math.max(50, Math.min(2000, durationMs));
        int sampleCount = (16000 * clamped) / 1000;
        byte[] silencePcm = new byte[sampleCount * 2];
        return wrapPcm16MonoAsWav(silencePcm, 16000);
    }

    private static void writeIntLE(byte[] buf, int off, int val) {
        buf[off] = (byte) (val & 0xff);
        buf[off + 1] = (byte) ((val >> 8) & 0xff);
        buf[off + 2] = (byte) ((val >> 16) & 0xff);
        buf[off + 3] = (byte) ((val >> 24) & 0xff);
    }

    /**
     * 按 ModelProfileManager 档案执行多协议语音转写（支持辅助模型、OpenAI /audio/transcriptions 及 Gemini 原生级联）
     */
    public static String transcribeWavBytesBestEffort(Context app, byte[] wavBytes) throws Exception {
        if ("helper_audio".equals(ModelProfileManager.getEffectiveAudioMode(app))) {
            String h = AiRouterClient.transcribeAudioWithHelper(app, wavBytes);
            if (h != null && !h.trim().isEmpty()) return h.trim();
        }

        JSONObject primary = ModelProfileManager.getSlot(app, "primary");
        String baseUrl = primary.optString("baseUrl",
                ConfigManager.prefs(app).getString("base_url", "https://generativelanguage.googleapis.com/v1beta")).trim();
        if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        String proto = primary.optString("wireProtocol", ModelProfileManager.PROTO_GEMINI);
        String route = primary.optString("networkRoute", "auto");
        String apiKey = ModelProfileManager.getApiKeyForSlot(app, "primary");
        if (apiKey.isEmpty() || baseUrl.isEmpty()) return "";

        Proxy proxy = ModelProfileManager.resolveProxy(app, baseUrl, route);

        if (ModelProfileManager.PROTO_OPENAI.equals(proto)) {
            String boundary = "----ShellMindWav" + System.currentTimeMillis();
            String asrModel = primary.optString("asrModel", "").trim();
            if (asrModel.isEmpty()) {
                asrModel = baseUrl.contains("siliconflow") ? "FunAudioLLM/SenseVoiceSmall" : "whisper-1";
            }
            URL u = new URL(baseUrl + "/audio/transcriptions");
            HttpURLConnection c = (HttpURLConnection) (proxy == Proxy.NO_PROXY ? u.openConnection() : u.openConnection(proxy));
            try {
                c.setRequestMethod("POST");
                c.setConnectTimeout(5000);
                c.setReadTimeout(12000);
                c.setDoOutput(true);
                c.setRequestProperty("Authorization", "Bearer " + apiKey);
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

                try (OutputStream os = c.getOutputStream()) {
                    String p1 = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n" + asrModel + "\r\n"
                            + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"cmd.wav\"\r\n"
                            + "Content-Type: audio/wav\r\n\r\n";
                    os.write(p1.getBytes(StandardCharsets.UTF_8));
                    os.write(wavBytes);
                    os.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
                }
                if (c.getResponseCode() >= 200 && c.getResponseCode() < 300) {
                    JSONObject j = new JSONObject(readStream(c.getInputStream()));
                    return j.optString("text", "").trim();
                }
            } finally {
                c.disconnect();
            }
            return "";
        }

        String b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP);
        JSONArray parts = new JSONArray()
                .put(new JSONObject().put("text", "请将这段中文语音指令逐字准确转写为纯文本，只输出识别出的话本身，不要标点解释。"))
                .put(new JSONObject().put("inlineData", new JSONObject()
                        .put("mimeType", "audio/wav")
                        .put("data", b64)));
        String payloadStr = new JSONObject().put("contents",
                new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts))).toString();

        List<String> models = ModelProfileManager.getFailoverCascade(app, primary.optString("model"));
        Exception lastErr = null;
        for (String m : models) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(baseUrl + "/models/" + m + ":generateContent");
                conn = (HttpURLConnection) (proxy == Proxy.NO_PROXY ? url.openConnection() : url.openConnection(proxy));
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(4500);
                conn.setReadTimeout(11000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("x-goog-api-key", apiKey);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payloadStr.getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    JSONObject resp = new JSONObject(readStream(conn.getInputStream()));
                    JSONArray cands = resp.optJSONArray("candidates");
                    if (cands != null && cands.length() > 0) {
                        JSONArray rParts = cands.getJSONObject(0).getJSONObject("content").optJSONArray("parts");
                        if (rParts != null && rParts.length() > 0) {
                            return rParts.getJSONObject(0).optString("text", "").trim();
                        }
                    }
                } else {
                    SelfDiagnostics.log("VOICE", "ASR HTTP " + code + " on " + m);
                }
            } catch (Exception e) {
                lastErr = e;
                SelfDiagnostics.log("VOICE", "ASR err on " + m + ": " + e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        if (lastErr != null) throw lastErr;
        return "";
    }

    private static String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private static String shortImeName(String ime) {
        if (ime == null) return "未知输入法";
        String low = ime.toLowerCase();
        if (low.contains("iflytek")) return "讯飞输入法";
        if (low.contains("sogou")) return "搜狗输入法";
        if (low.contains("baidu")) return "百度输入法";
        if (low.contains("wetype") || low.contains("tencent")) return "微信输入法";
        if (low.contains("google") || low.contains("latin")) return "Gboard";
        return ime;
    }

    private static String shortPkgLabel(String pkg) {
        if (pkg == null) return "系统";
        String low = pkg.toLowerCase();
        if (low.contains("iflytek")) return "讯飞";
        if (low.contains("sogou")) return "搜狗";
        if (low.contains("baidu")) return "百度";
        if (low.contains("miui") || low.contains("xiaomi")) return "小米";
        if (low.contains("heytap") || low.contains("oppo")) return "小布";
        if (low.contains("vivo")) return "蓝心";
        if (low.contains("hihonor") || low.contains("huawei")) return "荣耀/华为";
        if (low.contains("google")) return "Google";
        return pkg;
    }
}
