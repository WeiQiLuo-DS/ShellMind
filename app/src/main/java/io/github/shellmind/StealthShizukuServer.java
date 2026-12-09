package io.github.shellmind;

import android.content.AttributionSource;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.system.Os;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import moe.shizuku.api.BinderContainer;
import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuApplication;
import moe.shizuku.server.IShizukuService;
import moe.shizuku.server.IShizukuServiceConnection;
import rikka.shizuku.ShizukuApiConstants;

/**
 * 运行在 uid=2000 (shell) 或 uid=0 进程空间的「隐身寄生型 Shizuku 服务端」(StealthShizukuServer)：
 * 无需安装原版 moe.shizuku.privileged.api，直接向本机白名单应用 (如 Key Mapper、AppOps) 的
 * content://<pkg>.shizuku 投递标准 IShizukuService Binder，并在素机净空时支持 0ms exit() 无痕消隐。
 */
public class StealthShizukuServer extends IShizukuService.Stub {

    private static final String EXTRA_BINDER = "moe.shizuku.privileged.api.intent.extra.BINDER";
    private static final int SERVER_VERSION = 13;

    private final Set<String> allowedPackages = Collections.synchronizedSet(new HashSet<>());
    private final Map<Integer, String> uidToPkg = new ConcurrentHashMap<>();
    private final Map<Integer, IShizukuApplication> attachedApps = new ConcurrentHashMap<>();
    private final IShellService.Stub embeddedShellService = new ShellUserService() {
        @Override
        public void destroy() {
            // 保持 sm_shz_hub 宿主机存活，仅由 exit() 统一退出
        }
    };

    public StealthShizukuServer(String csvAllowed) {
        allowedPackages.add("io.github.shellmind");
        if (csvAllowed != null && !csvAllowed.isEmpty()) {
            for (String p : csvAllowed.split(",")) {
                if (!p.trim().isEmpty()) allowedPackages.add(p.trim());
            }
        }
    }

    public static void main(String[] args) {
        try {
            try {
                Class<?> vmRuntimeCls = Class.forName("dalvik.system.VMRuntime");
                Object runtime = vmRuntimeCls.getDeclaredMethod("getRuntime").invoke(null);
                vmRuntimeCls.getDeclaredMethod("setHiddenApiExemptions", String[].class)
                        .invoke(runtime, new Object[]{new String[]{"L"}});
            } catch (Throwable ignored) {}
            Looper.prepareMainLooper();
            ShellUserService.prewarmSystemContextOnMainLooper();
            System.out.println("[sm_shz_hub] systemContext prewarm: " + ShellUserService.getContextInitStatus());
            String csv = (args != null && args.length > 0) ? args[0] : "io.github.shellmind";
            System.out.println("[sm_shz_hub] starting uid=" + Os.getuid() + " allowed=" + csv);
            StealthShizukuServer server = new StealthShizukuServer(csv);
            server.dispatchBinderToAllClients();

            // 后台轻量心跳：若目标客户端稍后冷启动，自动补发一次 Binder
            Thread watcher = new Thread(() -> {
                while (true) {
                    try {
                        Thread.sleep(6000);
                        server.dispatchBinderToAllClients();
                    } catch (Throwable ignored) {}
                }
            }, "sm_shz_dispatch");
            watcher.setDaemon(true);
            watcher.start();

            Looper.loop();
        } catch (Throwable t) {
            System.exit(1);
        }
    }

    private void dispatchBinderToAllClients() {
        Bundle payload = new Bundle();
        payload.putParcelable(EXTRA_BINDER, new BinderContainer(this.asBinder()));
        for (String pkg : allowedPackages) {
            sendBinderToAuthority(pkg + ".shizuku", payload);
        }
    }

    private void sendBinderToAuthority(String authority, Bundle extras) {
        Object am = null;
        IBinder token = new Binder();
        try {
            Class<?> amClass = Class.forName("android.app.ActivityManager");
            Method getService = amClass.getDeclaredMethod("getService");
            am = getService.invoke(null);
            if (am == null) return;

            Object holder = null;
            for (Method m : am.getClass().getMethods()) {
                if ("getContentProviderExternal".equals(m.getName())) {
                    Class<?>[] pts = m.getParameterTypes();
                    if (pts.length == 4) {
                        holder = m.invoke(am, authority, 0, token, "*sm_shz*");
                    } else if (pts.length == 3) {
                        holder = m.invoke(am, authority, 0, token);
                    }
                    break;
                }
            }
            if (holder == null) return;
            Object provider = holder.getClass().getField("provider").get(holder);
            if (provider == null) return;

            for (Method cm : provider.getClass().getMethods()) {
                if (!"call".equals(cm.getName())) continue;
                Class<?>[] pts = cm.getParameterTypes();
                if (Build.VERSION.SDK_INT >= 31 && pts.length == 5
                        && pts[0].getName().equals("android.content.AttributionSource")) {
                    AttributionSource attr = new AttributionSource.Builder(Os.getuid())
                            .setPackageName("com.android.shell")
                            .build();
                    cm.invoke(provider, attr, authority, "sendBinder", null, extras);
                    break;
                } else if (pts.length == 5 && pts[0] == String.class) {
                    cm.invoke(provider, "com.android.shell", authority, "sendBinder", null, extras);
                    break;
                } else if (pts.length == 6 && pts[0] == String.class) {
                    cm.invoke(provider, "com.android.shell", null, authority, "sendBinder", null, extras);
                    break;
                }
            }
        } catch (Throwable err) {
            System.out.println("[sm_shz_hub] dispatch err (" + authority + "): " + err.getMessage());
        } finally {
            if (am != null) {
                try {
                    for (Method rm : am.getClass().getMethods()) {
                        if ("removeContentProviderExternalAsUser".equals(rm.getName()) && rm.getParameterCount() == 3) {
                            rm.invoke(am, authority, token, 0);
                            break;
                        }
                    }
                } catch (Throwable ignored) {}
            }
        }
    }

    private static String[] resolvePackagesForUid(int uid) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder pmBinder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "package");
            if (pmBinder == null) return new String[0];
            Class<?> stub = Class.forName("android.content.pm.IPackageManager$Stub");
            Object ipm = stub.getMethod("asInterface", IBinder.class).invoke(null, pmBinder);
            if (ipm == null) return new String[0];
            String[] pkgs = (String[]) ipm.getClass().getMethod("getPackagesForUid", int.class).invoke(ipm, uid);
            return pkgs != null ? pkgs : new String[0];
        } catch (Throwable t) {
            return new String[0];
        }
    }

    private boolean isManagerOrShellUid(int uid) {
        if (uid == 0 || uid == 2000 || uid == Os.getuid()) return true;
        for (String p : resolvePackagesForUid(uid)) {
            if ("io.github.shellmind".equals(p)) return true;
        }
        return false;
    }

    private boolean isUidAllowed(int uid) {
        if (isManagerOrShellUid(uid)) return true;
        String[] realPkgs = resolvePackagesForUid(uid);
        for (String real : realPkgs) {
            if (real != null && allowedPackages.contains(real)) {
                uidToPkg.put(uid, real);
                return true;
            }
        }
        return false;
    }

    @Override public int getVersion() { return SERVER_VERSION; }
    @Override public int getUid() { return Os.getuid(); }
    @Override public int checkPermission(String permission) { return 0; }
    @Override public String getSELinuxContext() { return "u:r:shell:s0"; }

    @Override
    public String getSystemProperty(String name, String defaultValue) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            return (String) sp.getMethod("get", String.class, String.class).invoke(null, name, defaultValue);
        } catch (Throwable t) {
            return defaultValue;
        }
    }

    @Override
    public void setSystemProperty(String name, String value) throws RemoteException {
        if (!isUidAllowed(Binder.getCallingUid())) throw new RemoteException("Permission denied");
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            sp.getMethod("set", String.class, String.class).invoke(null, name, value);
        } catch (Throwable t) {
            throw new RemoteException(t.getMessage());
        }
    }

    @Override
    public IRemoteProcess newProcess(String[] cmd, String[] env, String dir) throws RemoteException {
        if (!isUidAllowed(Binder.getCallingUid())) {
            throw new RemoteException("ShellMind Shizuku Hub: caller UID not authorized");
        }
        try {
            Process proc = Runtime.getRuntime().exec(cmd, env, dir != null ? new File(dir) : null);
            return new RemoteProcessHolder(proc);
        } catch (IOException e) {
            throw new RemoteException(e.getMessage());
        }
    }

    @Override
    public int addUserService(IShizukuServiceConnection conn, Bundle args) {
        if (!isUidAllowed(Binder.getCallingUid())) {
            throw new SecurityException("ShellMind StealthShizukuServer: caller UID not authorized");
        }
        try {
            ComponentName cn = args != null ? args.getParcelable(ShizukuApiConstants.USER_SERVICE_ARG_COMPONENT) : null;
            if (conn != null && cn != null && "io.github.shellmind.ShellUserService".equals(cn.getClassName())) {
                conn.connected(embeddedShellService.asBinder());
                System.out.println("[sm_shz_hub] fast-connected embedded ShellUserService");
            }
        } catch (Throwable t) {
            System.out.println("[sm_shz_hub] addUserService err: " + t.getMessage());
        }
        return 0;
    }

    @Override
    public int removeUserService(IShizukuServiceConnection conn, Bundle args) {
        return 0;
    }

    @Override
    public boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        // 支持 ShizukuBinderWrapper.transactRemote (code = 1)，使 Key Mapper / AppOps 等第三方应用 100% 满血直通系统 Binder！
        if (code == ShizukuApiConstants.BINDER_TRANSACTION_transact) {
            if (!isUidAllowed(Binder.getCallingUid())) {
                throw new SecurityException("ShellMind StealthShizukuServer: caller UID not authorized");
            }
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            IBinder targetBinder = data.readStrongBinder();
            int targetCode = data.readInt();
            int targetFlags = data.readInt();
            Parcel newData = Parcel.obtain();
            try {
                int pos = data.dataPosition();
                int avail = data.dataAvail();
                if (avail > 0) {
                    newData.appendFrom(data, pos, avail);
                }
                long ident = Binder.clearCallingIdentity();
                try {
                    return targetBinder.transact(targetCode, newData, reply, targetFlags);
                } finally {
                    Binder.restoreCallingIdentity(ident);
                }
            } finally {
                newData.recycle();
            }
        }
        return super.onTransact(code, data, reply, flags);
    }

    @Override
    public void requestPermission(int requestCode) {
        int uid = Binder.getCallingUid();
        boolean allowed = isUidAllowed(uid);
        IShizukuApplication app = attachedApps.get(uid);
        if (app != null) {
            try {
                Bundle b = new Bundle();
                b.putBoolean(ShizukuApiConstants.REQUEST_PERMISSION_REPLY_ALLOWED, allowed);
                app.dispatchRequestPermissionResult(requestCode, b);
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public boolean checkSelfPermission() {
        return isUidAllowed(Binder.getCallingUid());
    }

    @Override
    public boolean shouldShowRequestPermissionRationale() {
        return false;
    }

    @Override
    public void attachApplication(IShizukuApplication application, Bundle args) {
        int uid = Binder.getCallingUid();
        String claimedPkg = args != null ? args.getString(ShizukuApiConstants.ATTACH_APPLICATION_PACKAGE_NAME, "") : "";
        String[] realPkgs = resolvePackagesForUid(uid);
        String verifiedPkg = "";
        for (String real : realPkgs) {
            if (real != null && real.equals(claimedPkg)) {
                verifiedPkg = real;
                break;
            }
        }
        if (verifiedPkg.isEmpty()) {
            for (String real : realPkgs) {
                if (real != null && allowedPackages.contains(real)) {
                    verifiedPkg = real;
                    break;
                }
            }
        }
        if (verifiedPkg.isEmpty() && realPkgs.length > 0 && realPkgs[0] != null) {
            verifiedPkg = realPkgs[0];
        }
        if (!verifiedPkg.isEmpty()) {
            uidToPkg.put(uid, verifiedPkg);
        }
        boolean granted = isUidAllowed(uid);
        System.out.println("[sm_shz_hub] attached uid=" + uid + " pkg=" + verifiedPkg + " granted=" + granted);
        if (application != null) {
            attachedApps.put(uid, application);
            try {
                Bundle reply = new Bundle();
                reply.putInt(ShizukuApiConstants.BIND_APPLICATION_SERVER_VERSION, SERVER_VERSION);
                reply.putInt(ShizukuApiConstants.BIND_APPLICATION_SERVER_PATCH_VERSION, ShizukuApiConstants.SERVER_PATCH_VERSION);
                reply.putInt(ShizukuApiConstants.BIND_APPLICATION_SERVER_UID, Os.getuid());
                reply.putString(ShizukuApiConstants.BIND_APPLICATION_SERVER_SECONTEXT, "u:r:shell:s0");
                reply.putBoolean(ShizukuApiConstants.BIND_APPLICATION_PERMISSION_GRANTED, granted);
                reply.putBoolean(ShizukuApiConstants.BIND_APPLICATION_SHOULD_SHOW_REQUEST_PERMISSION_RATIONALE, false);
                application.bindApplication(reply);
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public void exit() {
        if (!isManagerOrShellUid(Binder.getCallingUid())) {
            throw new SecurityException("ShellMind StealthShizukuServer: exit denied");
        }
        try {
            embeddedShellService.releaseBgDisplay();
        } catch (Throwable ignored) {}
        System.exit(0);
    }

    @Override public void attachUserService(IBinder binder, Bundle options) {}
    @Override public void dispatchPackageChanged(Intent intent) {}
    @Override public boolean isHidden(int uid) { return false; }
    @Override public void dispatchPermissionConfirmationResult(int requestUid, int requestPid, int requestCode, Bundle data) {}
    @Override public int getFlagsForUid(int uid, int mask) { return isUidAllowed(uid) ? (1 & mask) : 0; }
    @Override
    public void updateFlagsForUid(int uid, int mask, int value) {
        if (!isManagerOrShellUid(Binder.getCallingUid())) {
            throw new SecurityException("ShellMind StealthShizukuServer: updateFlagsForUid denied");
        }
        String pkg = uidToPkg.get(uid);
        if (pkg == null) {
            String[] realPkgs = resolvePackagesForUid(uid);
            if (realPkgs.length > 0) pkg = realPkgs[0];
        }
        if (pkg != null && !"io.github.shellmind".equals(pkg)) {
            if ((value & 1) != 0) allowedPackages.add(pkg);
            else allowedPackages.remove(pkg);
        }
    }

    private static class RemoteProcessHolder extends IRemoteProcess.Stub {
        private final Process proc;

        RemoteProcessHolder(Process p) {
            this.proc = p;
        }

        @Override
        public ParcelFileDescriptor getOutputStream() throws RemoteException {
            try {
                ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                final InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pipe[0]);
                final OutputStream out = proc.getOutputStream();
                Thread t = new Thread(() -> {
                    byte[] buf = new byte[4096];
                    int n;
                    try {
                        while ((n = in.read(buf)) != -1) {
                            out.write(buf, 0, n);
                            out.flush();
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        try { out.close(); } catch (Throwable ignored) {}
                        try { in.close(); } catch (Throwable ignored) {}
                    }
                });
                t.setDaemon(true);
                t.start();
                return pipe[1];
            } catch (IOException e) {
                throw new RemoteException(e.getMessage());
            }
        }

        @Override
        public ParcelFileDescriptor getInputStream() throws RemoteException {
            return streamToPipe(proc.getInputStream());
        }

        @Override
        public ParcelFileDescriptor getErrorStream() throws RemoteException {
            return streamToPipe(proc.getErrorStream());
        }

        private ParcelFileDescriptor streamToPipe(final InputStream src) throws RemoteException {
            try {
                ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                final OutputStream sink = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]);
                Thread t = new Thread(() -> {
                    byte[] buf = new byte[4096];
                    int n;
                    try {
                        while ((n = src.read(buf)) != -1) {
                            sink.write(buf, 0, n);
                            sink.flush();
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        try { sink.close(); } catch (Throwable ignored) {}
                    }
                });
                t.setDaemon(true);
                t.start();
                return pipe[0];
            } catch (IOException e) {
                throw new RemoteException(e.getMessage());
            }
        }

        @Override public int waitFor() {
            try { return proc.waitFor(); } catch (InterruptedException e) { return -1; }
        }
        @Override public int exitValue() { return proc.exitValue(); }
        @Override public void destroy() { proc.destroy(); }
        @Override public boolean alive() { return proc.isAlive(); }
        @Override
        public boolean waitForTimeout(long timeout, String unitName) {
            try {
                TimeUnit unit = unitName != null ? TimeUnit.valueOf(unitName) : TimeUnit.MILLISECONDS;
                return proc.waitFor(timeout, unit);
            } catch (Throwable t) {
                return false;
            }
        }
    }
}
