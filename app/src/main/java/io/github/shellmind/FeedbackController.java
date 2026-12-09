package io.github.shellmind;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.speech.tts.TextToSpeech;

import java.util.Locale;

/**
 * 零打扰分段触觉反馈 + 四档受控 TTS 播报器：
 * 默认 TTS_OFF 彻底静音不抢音频焦点，绝不打断游戏、音乐或语音通话。
 */
public class FeedbackController {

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

    public static void speakIfAllowed(Context ctx, String text, boolean fromVoiceWake) {
        if (ctx == null || text == null || text.trim().isEmpty()) return;
        String mode = ConfigManager.getTtsMode(ctx);
        if (ConfigManager.TTS_OFF.equalsIgnoreCase(mode)) {
            return; // 默认关闭，零音频打扰
        }
        if (ConfigManager.TTS_HEADSET_ONLY.equalsIgnoreCase(mode) && !isHeadsetConnected(ctx)) {
            return;
        }
        if (ConfigManager.TTS_VOICE_WAKE_ONLY.equalsIgnoreCase(mode) && !fromVoiceWake) {
            return;
        }

        final Context appCtx = ctx.getApplicationContext();
        final String clean = text.length() > 80 ? text.substring(0, 80) : text;
        try {
            if (ttsInstance == null) {
                synchronized (FeedbackController.class) {
                    if (ttsInstance == null) {
                        ttsInstance = new TextToSpeech(appCtx, status -> {
                            if (status == TextToSpeech.SUCCESS && ttsInstance != null) {
                                ttsInstance.setLanguage(Locale.SIMPLIFIED_CHINESE);
                                ttsInstance.setAudioAttributes(new AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                        .build());
                                ttsReady = true;
                                ttsInstance.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "sm_tts");
                            }
                        });
                        return;
                    }
                }
            }
            if (ttsReady && ttsInstance != null) {
                ttsInstance.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "sm_tts");
            }
        } catch (Throwable ignored) {}
    }
}
