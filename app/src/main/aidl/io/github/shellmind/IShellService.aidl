package io.github.shellmind;

interface IShellService {
    void destroy() = 16777114;
    String execCommand(String cmd, int timeoutSec) = 1;
}
