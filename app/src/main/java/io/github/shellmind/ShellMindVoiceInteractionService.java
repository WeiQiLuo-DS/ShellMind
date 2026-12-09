package io.github.shellmind;

import android.service.voice.VoiceInteractionService;

/**
 * Android 15 官方 ROLE_ASSISTANT 数字助理主服务：
 * 配合 ShellMindVoiceSessionService 与 ShellMindRecognitionService 组成完整三件套，
 * 支持免无障碍获取当前屏幕 AssistStructure 与系统级手势/电源键唤醒。
 */
public class ShellMindVoiceInteractionService extends VoiceInteractionService {
    @Override
    public void onReady() {
        super.onReady();
    }
}
