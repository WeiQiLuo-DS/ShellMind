package io.github.shellmind;

interface IShellService {
    void destroy() = 16777114;
    String execCommand(String cmd, int timeoutSec) = 1;
    int ensureBgDisplay(int width, int height, int dpi) = 2;
    int getActiveBgDisplayId() = 3;
    String captureBgDisplayJpegBase64(int maxSide, int quality) = 4;
    void releaseBgDisplay() = 5;
    String getBgDisplayDiag() = 6;
    int getBgDisplayWidth() = 7;
    int getBgDisplayHeight() = 8;
}
