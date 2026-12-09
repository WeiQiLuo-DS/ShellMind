package com.iflytek.inputmethod.depend.speech.interfaces;

import com.iflytek.inputmethod.depend.speech.entity.SpeechResult;

interface ISpeechListener {
    void onVolumeChanged(int volume);
    void onBeginOfSpeech();
    void onEndOfSpeech();
    void onResult(in SpeechResult result);
    void onError(int errorCode);
}
