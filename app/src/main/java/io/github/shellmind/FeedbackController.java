package io.github.shellmind;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 零打扰分段触觉反馈 + 四档受控 TTS 播报器（支持 UtteranceProgressListener 完成回调与连续语音对话）：
 * 默认 TTS_OFF 彻底静音不抢音频焦点，绝不打断游戏、音乐或语音通话；
 * 当开启「连续语音对话」或显式调用 speakAndThen 时，会在播报结束后触发回调以衔接触发下一轮收音。
 */
public class FeedbackController {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ConcurrentHashMap<String, Runnable> UTTERANCE_CALLBACKS = new ConcurrentHashMap<>();
    private static final AtomicLong UTTERANCE_SEQ = new AtomicLong(1L);

    private static volatile TextToSpeech ttsInstance;
    private static volatile boolean ttsReady = false;

    public static void pulseListen(Context ctx) {
        vibratePattern(ctx, new long[]{0, 16}, -1);
    }

    public static void pulseSuccess(Context ctx) {
        vibratePattern(ctx, new long[]{0, 14, 42, 22}, -1);
    }

    public static void pulseSuccessInteractiveOnly(Context ctx) {
        if (ctx == null) return;
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isInteractive()) {
                pulseSuccess(ctx);
            }
        } catch (Throwable ignored) {}
    }

    public static void pulseWarn(Context ctx) {
        vibratePattern(ctx, new long[]{0, 28, 38, 28, 38, 36}, -1);
    }

    private static void vibratePattern(Context ctx, long[] timings, int repeat) {
        if (ctx == null || !ConfigManager.isHapticEnabled(ctx)) return;
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) return;
            Vibrator vib;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager vm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                vib = vm != null ? vm.getDefaultVibrator() : null;
            } else {
                vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vib != null && vib.hasVibrator()) {
                vib.vibrate(VibrationEffect.createWaveform(timings, repeat));
            }
        } catch (Throwable ignored) {}
    }

    public static boolean isHeadsetConnected(Context ctx) {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            AudioDeviceInfo[] outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            for (AudioDeviceInfo d : outs) {
                int type = d.getType();
                if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                        || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                        || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                        || type == AudioDeviceInfo.TYPE_USB_HEADSET
                        || (Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_HEADSET)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static void stopSpeaking() {
        UTTERANCE_CALLBACKS.clear();
        try {
            TextToSpeech tts = ttsInstance;
            if (tts != null) {
                tts.stop();
            }
        } catch (Throwable ignored) {}
    }

    public static void speakIfAllowed(Context ctx, String text, boolean fromVoiceWake) {
        speakAndThen(ctx, text, fromVoiceWake, null);
    }

    public static void speakAndThen(Context ctx, String text, Runnable onDone) {
        speakAndThen(ctx, text, true, onDone);
    }

    public static void speakAndThen(Context ctx, String text, boolean fromVoiceWake, Runnable onDone) {
        if (ctx == null || text == null || text.trim().isEmpty()) {
            postDone(onDone);
            return;
        }
        boolean continuous = ConfigManager.isContinuousVoiceMode(ctx);
        String mode = ConfigManager.getTtsMode(ctx);
        if (!continuous) {
            if (ConfigManager.TTS_OFF.equalsIgnoreCase(mode)) {
                postDone(onDone);
                return; // 默认关闭，零音频打扰
            }
            if (ConfigManager.TTS_HEADSET_ONLY.equalsIgnoreCase(mode) && !isHeadsetConnected(ctx)) {
                postDone(onDone);
                return;
            }
            if (ConfigManager.TTS_VOICE_WAKE_ONLY.equalsIgnoreCase(mode) && !fromVoiceWake) {
                postDone(onDone);
                return;
            }
        } else if (ConfigManager.TTS_HEADSET_ONLY.equalsIgnoreCase(mode) && !isHeadsetConnected(ctx)) {
            postDone(onDone);
            return;
        }

        final Context appCtx = ctx.getApplicationContext();
        String plain = text.replaceAll("[#*`]", "").replaceAll("\\s+", " ").trim();
        if (plain.isEmpty()) {
            postDone(onDone);
            return;
        }
        int cap = continuous ? 160 : 80;
        final String clean = plain.length() > cap ? plain.substring(0, cap) : plain;
        final String uttId = "sm_tts_" + UTTERANCE_SEQ.getAndIncrement();
        if (onDone != null) {
            UTTERANCE_CALLBACKS.put(uttId, onDone);
        }

        try {
            if (ttsInstance == null) {
                synchronized (FeedbackController.class) {
                    if (ttsInstance == null) {
                        ttsInstance = new TextToSpeech(appCtx, status -> {
                            TextToSpeech cur = ttsInstance;
                            if (status == TextToSpeech.SUCCESS && cur != null) {
                                configureTtsInstance(cur);
                                ttsReady = true;
                                int rc = cur.speak(clean, TextToSpeech.QUEUE_FLUSH, null, uttId);
                                if (rc != TextToSpeech.SUCCESS) {
                                    fireUtteranceCallback(uttId);
                                }
                            } else {
                                ttsReady = false;
                                fireUtteranceCallback(uttId);
                            }
                        });
                        return;
                    }
                }
            }
            TextToSpeech cur = ttsInstance;
            if (ttsReady && cur != null) {
                int rc = cur.speak(clean, TextToSpeech.QUEUE_FLUSH, null, uttId);
                if (rc != TextToSpeech.SUCCESS) {
                    fireUtteranceCallback(uttId);
                }
            } else {
                fireUtteranceCallback(uttId);
            }
        } catch (Throwable ignored) {
            fireUtteranceCallback(uttId);
        }
    }

    private static void configureTtsInstance(TextToSpeech tts) {
        try {
            tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
            tts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {}

                @Override
                public void onDone(String utteranceId) {
                    fireUtteranceCallback(utteranceId);
                }

                @Override
                public void onError(String utteranceId) {
                    fireUtteranceCallback(utteranceId);
                }

                @Override
                public void onStop(String utteranceId, boolean interrupted) {
                    if (utteranceId != null) {
                        UTTERANCE_CALLBACKS.remove(utteranceId);
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    private static void fireUtteranceCallback(String utteranceId) {
        if (utteranceId == null) return;
        Runnable cb = UTTERANCE_CALLBACKS.remove(utteranceId);
        postDone(cb);
    }

    private static void postDone(Runnable cb) {
        if (cb != null) {
            MAIN.post(cb);
        }
    }
}
