package com.iflytek.inputmethod.depend.speech.interfaces;

import android.content.Intent;
import com.iflytek.inputmethod.depend.speech.interfaces.ISpeechListener;

interface ISpeechRecognizer {
    void startListening(in Intent intent, ISpeechListener listener);
    void stopListening();
    void cancel();
}
