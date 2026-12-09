package io.github.shellmind;

import android.content.Context;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * 运行在 Shizuku 高权限进程（uid=2000 shell 或 uid=0 root）内的官方 UserService。
 * 无需任何反射即可稳定兼容 Android 15 / 16，并限制单次 Binder 返回体积防止 TransactionTooLargeException。
 */
public class ShellUserService extends IShellService.Stub {

    private static final int MAX_IPC_CHARS = 48000;

    public ShellUserService() {
    }

    public ShellUserService(Context context) {
    }

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public String execCommand(String cmd, int timeoutSec) {
        return runLocalProcess(new String[]{"/system/bin/sh", "-c", cmd}, timeoutSec > 0 ? timeoutSec : 45);
    }

    static String runLocalProcess(String[] argv, int timeoutSec) {
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(argv);
            pb.redirectErrorStream(true);
            process = pb.start();

            final InputStream is = process.getInputStream();
            final StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                int n;
                try {
                    while ((n = is.read(buf)) != -1) {
                        if (out.length() < MAX_IPC_CHARS) {
                            String chunk = new String(buf, 0, n, StandardCharsets.UTF_8);
                            int remain = MAX_IPC_CHARS - out.length();
                            out.append(chunk.length() <= remain ? chunk : chunk.substring(0, remain));
                        }
                    }
                } catch (Throwable ignored) {}
            });
            reader.setDaemon(true);
            reader.start();

            boolean finished = process.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                reader.join(500);
                String partial = out.toString().trim();
                return (partial.isEmpty() ? "" : partial + "\n")
                        + "⚠ 命令执行超过 " + timeoutSec + " 秒已自动终止（若执行 logcat/ping/top 等持续命令，请加 -d 或 -c 参数）。";
            }
            reader.join(1000);
            int code = process.exitValue();
            String res = out.toString().trim();
            if (out.length() >= MAX_IPC_CHARS) {
                res += "\n...(输出超过 48KB 已安全截断)";
            }
            if (res.isEmpty()) {
                return code == 0 ? "(执行完成，退出码 0，无输出)" : "(执行结束，退出码 " + code + "，无输出)";
            }
            return res;
        } catch (Throwable e) {
            return "执行失败: " + e.getMessage();
        } finally {
            if (process != null) {
                try { process.destroy(); } catch (Throwable ignored) {}
            }
        }
    }
}
