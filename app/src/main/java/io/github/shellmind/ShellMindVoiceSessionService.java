package io.github.shellmind;

import android.app.assist.AssistContent;
import android.app.assist.AssistStructure;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;

/**
 * 官方数字助理会话服务：
 * 当通过系统数字助理手势唤醒时，0 无障碍直接收取系统投递的 AssistStructure 上下文并唤起 L1 灵动语音小窗。
 */
public class ShellMindVoiceSessionService extends VoiceInteractionSessionService {

    private static volatile String lastAssistSummary = "";

    public static String getLastAssistSummary() {
        return lastAssistSummary;
    }

    @Override
    public VoiceInteractionSession onNewSession(Bundle args) {
        return new ShellMindSession(this);
    }

    private static class ShellMindSession extends VoiceInteractionSession {
        ShellMindSession(Context context) {
            super(context);
        }

        @Override
        public void onShow(Bundle args, int showFlags) {
            super.onShow(args, showFlags);
            FeedbackController.pulseListen(getContext());
            OverlayHudManager.showInspector(getContext(), true);
            hide(); // 由我们自己的无抢焦 OverlayHudManager 接管视觉交互，不遮挡全屏
        }

        @Override
        public void onHandleAssist(AssistState state) {
            super.onHandleAssist(state);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && state != null) {
                AssistStructure structure = state.getAssistStructure();
                AssistContent content = state.getAssistContent();
                captureStructureSummary(structure, content);
            }
        }

        private void captureStructureSummary(AssistStructure structure, AssistContent content) {
            try {
                if (structure != null && structure.getActivityComponent() != null) {
                    String pkg = structure.getActivityComponent().getPackageName();
                    if (pkg != null && ConfigManager.isPackageBlacklisted(getContext(), pkg)) {
                        lastAssistSummary = "";
                        return;
                    }
                }
                StringBuilder sb = new StringBuilder();
                if (structure != null && structure.getActivityComponent() != null) {
                    sb.append("Component=").append(structure.getActivityComponent().flattenToShortString());
                    int wn = structure.getWindowNodeCount();
                    for (int i = 0; i < wn && sb.length() < 1200; i++) {
                        AssistStructure.WindowNode w = structure.getWindowNodeAt(i);
                        if (w != null && w.getRootViewNode() != null) {
                            walkViewNode(w.getRootViewNode(), sb);
                        }
                    }
                }
                if (content != null && content.getWebUri() != null) {
                    sb.append(" WebUri=").append(content.getWebUri());
                }
                lastAssistSummary = sb.toString();
            } catch (Throwable ignored) {}
        }

        private void walkViewNode(AssistStructure.ViewNode vn, StringBuilder sb) {
            if (vn == null || sb.length() >= 1200) return;
            int inputType = vn.getInputType();
            int variation = inputType & android.text.InputType.TYPE_MASK_VARIATION;
            boolean isPwd = variation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || variation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                    || variation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD;
            if (!isPwd) {
                CharSequence txt = vn.getText();
                if (txt != null && txt.length() > 0) {
                    sb.append(" [").append(txt.length() > 40 ? txt.subSequence(0, 40) : txt).append("]");
                }
            }
            for (int i = 0; i < vn.getChildCount() && sb.length() < 1200; i++) {
                walkViewNode(vn.getChildAt(i), sb);
            }
        }
    }
}
