package io.github.shellmind;

import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;

/**
 * 轻量合规 RecognitionService 桥接器：
 * 满足 Android 15 ROLE_ASSISTANT 三件套强制校验（适配部分原厂系统缺失内置 RecognitionService 的机型），
 * 并将系统语音请求路由到本机可用语音通道与无障碍兜底面板，不捆绑任何臃肿离线语音包。
 */
public class ShellMindRecognitionService extends RecognitionService {

    @Override
    protected void onStartListening(Intent recognizerIntent, Callback listener) {
        OverlayHudManager.showInspector(getApplicationContext(), true);
        try {
            if (listener != null) {
                listener.error(SpeechRecognizer.ERROR_NO_MATCH);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onCancel(Callback listener) {
    }

    @Override
    protected void onStopListening(Callback listener) {
        try {
            if (listener != null) {
                Bundle b = new Bundle();
                ArrayList<String> list = new ArrayList<>();
                b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, list);
                listener.results(b);
            }
        } catch (Throwable ignored) {}
    }
}
