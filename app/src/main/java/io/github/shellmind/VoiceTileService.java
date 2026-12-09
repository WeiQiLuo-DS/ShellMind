package io.github.shellmind;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * 下拉控制中心快捷磁贴 #1：🎤 ShellMind 语音
 * 任意全屏游戏/视频下拉一点，即刻弹出无抢焦 L1 灵动语音指令栏。
 */
public class VoiceTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        Tile t = getQsTile();
        if (t != null) {
            t.setState(OverlayHudManager.isShowingAny() ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            t.updateTile();
        }
    }

    @Override
    public void onClick() {
        super.onClick();
        FeedbackController.pulseListen(this);
        OverlayHudManager.showInspector(getApplicationContext(), true);
        Tile t = getQsTile();
        if (t != null) {
            t.setState(Tile.STATE_ACTIVE);
            t.updateTile();
        }
    }
}
