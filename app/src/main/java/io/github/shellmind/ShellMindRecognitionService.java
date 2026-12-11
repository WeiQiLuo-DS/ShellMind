package io.github.shellmind;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 标准系统 RecognitionService 实现：
 * 1. 满足 Android 15 ROLE_ASSISTANT 语音识别服务规范；
 * 2. 将系统/第三方 SpeechRecognizer 请求直接路由至 UniversalVoiceEngine 单轮语音捕获管线，
 *    完整回传 readyForSpeech -> beginningOfSpeech -> partialResults/rmsChanged -> endOfSpeech -> results；
 * 3. 若麦克风权限缺失或底层收音失败，按规范回调 Callback.error(...) 并安全清理会话资源。
 */
public class ShellMindRecognitionService extends RecognitionService {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService asrExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sm-rec-asr");
        t.setDaemon(true);
        return t;
    });

    private volatile RecognitionSession activeSession;

    private final class RecognitionSession {
        final Callback listener;
        final AtomicBoolean readySent = new AtomicBoolean(false);
        final AtomicBoolean speechBegun = new AtomicBoolean(false);
        final AtomicBoolean endSent = new AtomicBoolean(false);
        final AtomicBoolean finished = new AtomicBoolean(false);

        RecognitionSession(Callback listener) {
            this.listener = listener;
        }

        boolean isCurrent() {
            return activeSession == this && !finished.get();
        }

        void ensureReadyForSpeech() {
            if (!isCurrent()) return;
            if (readySent.compareAndSet(false, true)) {
                try {
                    listener.readyForSpeech(new Bundle());
                } catch (RemoteException ignored) {
                    finished.set(true);
                }
            }
        }

        void ensureBeginningOfSpeech() {
            if (!isCurrent()) return;
            ensureReadyForSpeech();
            if (speechBegun.compareAndSet(false, true)) {
                try {
                    listener.beginningOfSpeech();
                } catch (RemoteException ignored) {
                    finished.set(true);
                }
            }
        }

        void ensureEndOfSpeech() {
            if (!isCurrent()) return;
            ensureBeginningOfSpeech();
            if (endSent.compareAndSet(false, true)) {
                try {
                    listener.endOfSpeech();
                } catch (RemoteException ignored) {
                    finished.set(true);
                }
            }
        }

        void sendRms(float rmsdB) {
            if (!isCurrent() || !readySent.get()) return;
            try {
                listener.rmsChanged(rmsdB);
            } catch (RemoteException ignored) {
                finished.set(true);
            }
        }

        void sendPartial(String text) {
            if (!isCurrent() || text == null) return;
            String clean = text.trim();
            if (clean.isEmpty() || "正在听你说话…".equals(clean) || clean.startsWith("⚡ 正在极速识别")) {
                return;
            }
            ensureBeginningOfSpeech();
            if (!isCurrent()) return;
            Bundle b = new Bundle();
            ArrayList<String> list = new ArrayList<>();
            list.add(clean);
            b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, list);
            try {
                listener.partialResults(b);
            } catch (RemoteException ignored) {
                finished.set(true);
            }
        }

        void deliverResults(String finalText) {
            if (finished.getAndSet(true)) return;
            if (activeSession == this) activeSession = null;
            String clean = finalText != null ? finalText.trim() : "";
            if (clean.isEmpty()) {
                deliverErrorDirect(SpeechRecognizer.ERROR_NO_MATCH);
                return;
            }
            try {
                if (readySent.compareAndSet(false, true)) {
                    listener.readyForSpeech(new Bundle());
                }
                if (speechBegun.compareAndSet(false, true)) {
                    listener.beginningOfSpeech();
                }
                if (endSent.compareAndSet(false, true)) {
                    listener.endOfSpeech();
                }
                Bundle b = new Bundle();
                ArrayList<String> list = new ArrayList<>();
                list.add(clean);
                b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, list);
                b.putFloatArray(SpeechRecognizer.CONFIDENCE_SCORES, new float[]{1.0f});
                listener.results(b);
            } catch (RemoteException ignored) {}
        }

        void deliverError(int errorCode) {
            if (finished.getAndSet(true)) return;
            if (activeSession == this) activeSession = null;
            deliverErrorDirect(errorCode);
        }

        private void deliverErrorDirect(int errorCode) {
            try {
                listener.error(errorCode);
            } catch (RemoteException ignored) {}
        }

        void cancelQuietly() {
            finished.set(true);
            if (activeSession == this) activeSession = null;
        }
    }

    @Override
    protected void onStartListening(Intent recognizerIntent, Callback listener) {
        if (listener == null) return;

        RecognitionSession prev = activeSession;
        if (prev != null) {
            prev.cancelQuietly();
        }

        final Context app = getApplicationContext();
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            SelfDiagnostics.log("REC_SVC", "RECORD_AUDIO denied");
            try {
                listener.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS);
            } catch (RemoteException ignored) {}
            return;
        }

        final RecognitionSession session = new RecognitionSession(listener);
        activeSession = session;
        SelfDiagnostics.log("REC_SVC", "onStartListening -> UniversalVoiceEngine");

        UniversalVoiceEngine.startDirectListening(app, new UniversalVoiceEngine.VoiceCallback() {
            @Override
            public void onListeningStarted(String engineBadge) {
                session.ensureReadyForSpeech();
            }

            @Override
            public void onVolumeLevel(int level0To100) {
                float rmsdB = (level0To100 / 8.0f) - 2.0f;
                session.sendRms(rmsdB);
            }

            @Override
            public void onPartialTranscript(String partialText) {
                session.sendPartial(partialText);
            }

            @Override
            public void onFinalTranscript(String finalText, String engineBadge) {
                session.deliverResults(finalText);
            }

            @Override
            public void onRawAudioReadyForOnePass(byte[] wavBytes, String engineBadge) {
                if (!session.isCurrent()) return;
                session.ensureEndOfSpeech();
                if (wavBytes == null || wavBytes.length <= 44) {
                    session.deliverError(SpeechRecognizer.ERROR_NO_MATCH);
                    return;
                }
                asrExecutor.execute(() -> {
                    try {
                        String transcript = UniversalVoiceEngine.transcribeWavBytesBestEffort(app, wavBytes);
                        if (!session.isCurrent()) return;
                        if (transcript != null && !transcript.trim().isEmpty()) {
                            session.deliverResults(transcript);
                        } else {
                            session.deliverError(SpeechRecognizer.ERROR_NO_MATCH);
                        }
                    } catch (Throwable t) {
                        SelfDiagnostics.log("REC_SVC", "ASR transcribe err: " + t.getMessage());
                        if (session.isCurrent()) {
                            session.deliverError(SpeechRecognizer.ERROR_NETWORK);
                        }
                    }
                });
            }

            @Override
            public void onSwitchToImeAutoVoice() {
                SelfDiagnostics.log("REC_SVC", "IME fallback unavailable inside RecognitionService");
                session.deliverError(SpeechRecognizer.ERROR_AUDIO);
            }

            @Override
            public void onVoiceError(String errorMsg) {
                SelfDiagnostics.log("REC_SVC", "Voice error: " + errorMsg);
                session.deliverError(mapVoiceErrorCode(errorMsg));
            }
        });
    }

    @Override
    protected void onStopListening(Callback listener) {
        final RecognitionSession session = activeSession;
        UniversalVoiceEngine.finishAndCommitNow(getApplicationContext());
        if (session != null && (listener == null || session.listener == listener)) {
            session.ensureEndOfSpeech();
            mainHandler.postDelayed(() -> {
                if (session.isCurrent() && !UniversalVoiceEngine.isListening()) {
                    session.deliverError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT);
                }
            }, 3500L);
        }
    }

    @Override
    protected void onCancel(Callback listener) {
        RecognitionSession session = activeSession;
        if (session != null && (listener == null || session.listener == listener)) {
            session.cancelQuietly();
        }
        UniversalVoiceEngine.stopListening(getApplicationContext());
    }

    @Override
    public void onDestroy() {
        RecognitionSession session = activeSession;
        if (session != null) {
            session.cancelQuietly();
        }
        UniversalVoiceEngine.stopListening(getApplicationContext());
        mainHandler.removeCallbacksAndMessages(null);
        asrExecutor.shutdownNow();
        super.onDestroy();
    }

    private static int mapVoiceErrorCode(String msg) {
        if (msg == null) return SpeechRecognizer.ERROR_NO_MATCH;
        if (msg.contains("RECORD_AUDIO") || msg.contains("权限")) {
            return SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS;
        }
        if (msg.contains("网络")) {
            return SpeechRecognizer.ERROR_NETWORK;
        }
        if (msg.contains("未检测到")) {
            return SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
        }
        return SpeechRecognizer.ERROR_NO_MATCH;
    }
}
