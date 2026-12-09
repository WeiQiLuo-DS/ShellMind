package io.github.shellmind;

import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/**
 * 下拉控制中心快捷磁贴 #2：🛡️ 素机净空护盾
 * 启动对调试态敏感的游戏或银行/金融 App 前点一下，
 * 一键清零无障碍与无线调试（拔线状态下同步关闭 USB 调试与开发者选项），保留永久过户火种随时自复活。
 */
public class CleanShieldTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        refreshTileState();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (PrivilegeSeedManager.isDeveloperOptionsHidden(getApplicationContext())) {
            String msg = PrivilegeSeedManager.exitCleanShieldMode(getApplicationContext(), true);
            OverlayHudManager.updateStatus(getApplicationContext(), "🔓 退出防检测隐身模式", msg);
            Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show();
        } else {
            String msg = PrivilegeSeedManager.enterCleanShieldMode(getApplicationContext(), false);
            OverlayHudManager.updateStatus(getApplicationContext(), "🛡 防检测隐身模式", msg);
            Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show();
        }
        refreshTileState();
    }

    private void refreshTileState() {
        Tile t = getQsTile();
        if (t == null) return;
        String wifiAdb = Settings.Global.getString(getContentResolver(), "adb_wifi_enabled");
        String a11y = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean clean = PrivilegeSeedManager.isDeveloperOptionsHidden(getApplicationContext())
                || (!"1".equals(wifiAdb)
                && (a11y == null || !a11y.contains(PrivilegeSeedManager.A11Y_COMPONENT)));
        t.setState(clean ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.updateTile();
    }
}
