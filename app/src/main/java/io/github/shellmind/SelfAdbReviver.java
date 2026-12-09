package io.github.shellmind;

import android.content.Context;
import android.util.Base64;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509TrustManager;

/**
 * 脱机无限自复活纯 Java TLS 1.3 Wireless ADB 本地握手引擎 (SelfAdbReviver v2.3)：
 * 1. 通过 PrivilegeSeedManager.autoReviveAndDiscoverWirelessAdbPort() 自动开启无线调试并发现本机 TLS 端口；
 * 2. 在 127.0.0.1 上执行标准 ADB 线协议握手：CNXN -> STLS -> 纯 Java TLSv1.3 升级（自签 DER X.509 证书 + 持久化 RSA-2048）；
 * 3. 若本机 adbd 已授权该密钥，即刻通过 OPEN shell:<cmd> 脱机拉起 Shizuku 隐身供血中枢 (sm_shz_hub)！
 */
public class SelfAdbReviver {

    private static final int A_CNXN = 0x4e584e43;
    private static final int A_AUTH = 0x48545541;
    private static final int A_OPEN = 0x4e45504f;
    private static final int A_OKAY = 0x59414b4f;
    private static final int A_CLSE = 0x45534c43;
    private static final int A_WRTE = 0x45545257;
    private static final int A_STLS = 0x534c5453;

    private static final int A_VERSION = 0x01000001;
    private static final int A_STLS_VERSION = 0x01000000;
    private static final int MAX_PAYLOAD = 1024 * 1024;

    private static final String FEATURES_STR =
            "host::features=shell_v2,cmd,stat_v2,ls_v2,fixed_push_mkdir,apex,abb,sendrecv_v2,openscreen_mdns\0";

    public static class ReviveResult {
        public final boolean portFound;
        public final int port;
        public final boolean tlsHandshakeOk;
        public final boolean hubAlive;
        public final String detail;

        public ReviveResult(boolean portFound, int port, boolean tlsHandshakeOk, boolean hubAlive, String detail) {
            this.portFound = portFound;
            this.port = port;
            this.tlsHandshakeOk = tlsHandshakeOk;
            this.hubAlive = hubAlive;
            this.detail = detail;
        }
    }

    private static class AdbPacket {
        final int cmd;
        final int arg0;
        final int arg1;
        final byte[] payload;

        AdbPacket(int cmd, int arg0, int arg1, byte[] payload) {
            this.cmd = cmd;
            this.arg0 = arg0;
            this.arg1 = arg1;
            this.payload = payload != null ? payload : new byte[0];
        }
    }

    public static ReviveResult reviveShizukuHubOverLocalTls(Context ctx) {
        if (ShizukuCompatHub.isHubAlive()) {
            return new ReviveResult(true, 0, true, true, "✅ Shizuku 隐身供血中枢 (sm_shz_hub) 已在线，无需重复唤醒。");
        }
        int port = PrivilegeSeedManager.autoReviveAndDiscoverWirelessAdbPort(ctx, 4200);
        if (port <= 0) {
            SelfDiagnostics.log("ADB_REVIVE", "autoRevive port=-1 (no wifi or adb_wifi blocked)");
            return new ReviveResult(false, -1, false, false,
                    "⚠ 未探测到本机无线调试 TLS 端口（请确认已连接 Wi-Fi 或打开过系统无线调试开关）。");
        }

        String bootCmd = ShizukuCompatHub.buildAppProcessBootCommand(ctx);
        SelfDiagnostics.log("ADB_REVIVE", "Discovered local _adb-tls-connect port=" + port);
        return executeLocalShellOverTls(ctx, port, bootCmd);
    }

    public static ReviveResult executeLocalShellOverTls(Context ctx, int port, String shellCommand) {
        Socket plain = null;
        SSLSocket sslSocket = null;
        try {
            KeyPair kp = loadOrCreateKeyPair(ctx);
            X509Certificate cert = buildSelfSignedX509(kp);

            plain = new Socket();
            plain.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            plain.setSoTimeout(5000);

            InputStream in = plain.getInputStream();
            OutputStream out = plain.getOutputStream();

            // 1. 发送初始 CNXN（触发 adbd 返回 STLS 或 AUTH）
            sendPacket(out, A_CNXN, A_VERSION, MAX_PAYLOAD, FEATURES_STR.getBytes(StandardCharsets.UTF_8));
            AdbPacket first = readPacket(in);
            if (first == null) {
                return new ReviveResult(true, port, false, ShizukuCompatHub.isHubAlive(),
                        "⚠ 端口 `" + port + "` 已连通，但 adbd 无响应。");
            }

            if (first.cmd == A_STLS) {
                // 2. 回应 STLS 并升级 Socket 为纯 Java TLSv1.3 客户端握手
                sendPacket(out, A_STLS, A_STLS_VERSION, 0, null);
                SSLContext sslCtx = createTls13Context(kp.getPrivate(), cert);
                SSLSocketFactory factory = sslCtx.getSocketFactory();
                sslSocket = (SSLSocket) factory.createSocket(plain, "127.0.0.1", port, true);
                sslSocket.setEnabledProtocols(new String[]{"TLSv1.3", "TLSv1.2"});
                sslSocket.setUseClientMode(true);
                sslSocket.startHandshake();

                in = sslSocket.getInputStream();
                out = sslSocket.getOutputStream();

                // 3. TLS 加密信道内再次读取/确认 CNXN
                AdbPacket postTls = readPacket(in);
                if (postTls == null || postTls.cmd != A_CNXN) {
                    sendPacket(out, A_CNXN, A_VERSION, MAX_PAYLOAD, FEATURES_STR.getBytes(StandardCharsets.UTF_8));
                    postTls = readPacket(in);
                }
                if (postTls == null || postTls.cmd != A_CNXN) {
                    SelfDiagnostics.log("ADB_REVIVE", "TLS 1.3 handshake ok, peer closed on CNXN (unpaired key)");
                    return new ReviveResult(true, port, true, ShizukuCompatHub.isHubAlive(),
                            "🔐 端口 `" + port + "` TLSv1.3 握手成功，但本机 adbd 尚未授信 ShellMind 密钥（首次使用需在电脑 ADB 激活一次或无线调试配对授权）。");
                }
            } else if (first.cmd == A_AUTH) {
                // 兼容非 TLS 端口，直接尝试返回公钥或拒绝说明
                return new ReviveResult(true, port, false, ShizukuCompatHub.isHubAlive(),
                        "🔐 端口 `" + port + "` 处于 AUTH 鉴权模式，尚未信任本设备公钥。");
            } else if (first.cmd != A_CNXN) {
                return new ReviveResult(true, port, false, ShizukuCompatHub.isHubAlive(),
                        "⚠ 端口 `" + port + "` 返回未知 ADB 帧：0x" + Integer.toHexString(first.cmd));
            }

            // 4. OPEN shell:<command> 并接收输出
            int localId = 1;
            String dest = "shell:" + shellCommand + "\0";
            sendPacket(out, A_OPEN, localId, 0, dest.getBytes(StandardCharsets.UTF_8));

            StringBuilder output = new StringBuilder();
            long deadline = System.currentTimeMillis() + 3500;
            while (System.currentTimeMillis() < deadline) {
                AdbPacket p = readPacket(in);
                if (p == null) break;
                if (p.cmd == A_OKAY) {
                    continue;
                } else if (p.cmd == A_WRTE) {
                    if (p.payload.length > 0) {
                        output.append(new String(p.payload, StandardCharsets.UTF_8));
                    }
                    sendPacket(out, A_OKAY, localId, p.arg0, null);
                } else if (p.cmd == A_CLSE) {
                    sendPacket(out, A_CLSE, localId, p.arg0, null);
                    break;
                }
            }

            Thread.sleep(350);
            boolean alive = ShizukuCompatHub.isHubAlive();
            SelfDiagnostics.log("ADB_REVIVE", "Local TLS shell exec finished; hubAlive=" + alive);
            return new ReviveResult(true, port, true, alive,
                    (alive ? "✅ 脱机 TLSv1.3 本地无线 ADB 唤醒成功！Shizuku 供血中枢 (uid=2000) 已上线。"
                            : "⚡ TLSv1.3 命令已投递到端口 `" + port + "`，输出：" + output.toString().trim()));
        } catch (Throwable e) {
            SelfDiagnostics.log("ADB_REVIVE", "TLS revive err port=" + port + " msg=" + e.getMessage());
            return new ReviveResult(true, port, false, ShizukuCompatHub.isHubAlive(),
                    "⚠ 无线调试端口 `" + port + "` TLSv1.3 握手未完成：" + e.getMessage()
                            + "（首次脱机自复活需本机无线调试已信任设备密钥）");
        } finally {
            try { if (sslSocket != null) sslSocket.close(); } catch (Throwable ignored) {}
            try { if (plain != null) plain.close(); } catch (Throwable ignored) {}
        }
    }

    private static void sendPacket(OutputStream out, int cmd, int arg0, int arg1, byte[] payload) throws IOException {
        byte[] data = payload != null ? payload : new byte[0];
        int checksum = 0;
        for (byte b : data) checksum += (b & 0xff);

        ByteBuffer hdr = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        hdr.putInt(cmd);
        hdr.putInt(arg0);
        hdr.putInt(arg1);
        hdr.putInt(data.length);
        hdr.putInt(checksum);
        hdr.putInt(cmd ^ 0xffffffff);
        out.write(hdr.array());
        if (data.length > 0) out.write(data);
        out.flush();
    }

    private static AdbPacket readPacket(InputStream in) throws IOException {
        byte[] hdrBytes = new byte[24];
        DataInputStream dis = new DataInputStream(in);
        try {
            dis.readFully(hdrBytes);
        } catch (IOException e) {
            return null;
        }
        ByteBuffer bb = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN);
        int cmd = bb.getInt();
        int arg0 = bb.getInt();
        int arg1 = bb.getInt();
        int len = bb.getInt();
        bb.getInt(); // checksum
        bb.getInt(); // magic
        byte[] payload = new byte[0];
        if (len < 0 || len > MAX_PAYLOAD) {
            throw new IOException("ADB frame length out of bounds: " + len);
        }
        if (len > 0) {
            payload = new byte[len];
            dis.readFully(payload);
        }
        return new AdbPacket(cmd, arg0, arg1, payload);
    }

    private static SSLContext createTls13Context(PrivateKey privKey, X509Certificate cert) throws Exception {
        final String alias = "shellmind_adb";
        final X509Certificate[] chain = new X509Certificate[]{cert};
        KeyManager km = new X509ExtendedKeyManager() {
            @Override public String[] getClientAliases(String keyType, java.security.Principal[] issuers) { return new String[]{alias}; }
            @Override public String chooseClientAlias(String[] keyType, java.security.Principal[] issuers, Socket socket) { return alias; }
            @Override public String[] getServerAliases(String keyType, java.security.Principal[] issuers) { return null; }
            @Override public String chooseServerAlias(String keyType, java.security.Principal[] issuers, Socket socket) { return null; }
            @Override public X509Certificate[] getCertificateChain(String al) { return chain; }
            @Override public PrivateKey getPrivateKey(String al) { return privKey; }
        };
        TrustManager tm = new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] c, String a) {}
            @Override public void checkServerTrusted(X509Certificate[] c, String a) {}
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        SSLContext ctx = SSLContext.getInstance("TLSv1.3");
        ctx.init(new KeyManager[]{km}, new TrustManager[]{tm}, new SecureRandom());
        return ctx;
    }

    private static synchronized KeyPair loadOrCreateKeyPair(Context ctx) throws Exception {
        File privFile = new File(ctx.getFilesDir(), "adb_reviver.pk8");
        File pubFile = new File(ctx.getFilesDir(), "adb_reviver.pub");
        if (privFile.exists() && pubFile.exists()) {
            try {
                byte[] privBytes = readAll(privFile);
                byte[] pubBytes = readAll(pubFile);
                KeyFactory kf = KeyFactory.getInstance("RSA");
                PrivateKey priv = kf.generatePrivate(new PKCS8EncodedKeySpec(privBytes));
                PublicKey pub = kf.generatePublic(new X509EncodedKeySpec(pubBytes));
                return new KeyPair(pub, priv);
            } catch (Throwable ignored) {}
        }
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048, new SecureRandom());
        KeyPair kp = kpg.generateKeyPair();
        try (FileOutputStream fos = new FileOutputStream(privFile)) {
            fos.write(kp.getPrivate().getEncoded());
        }
        try (FileOutputStream fos = new FileOutputStream(pubFile)) {
            fos.write(kp.getPublic().getEncoded());
        }
        return kp;
    }

    public static String getPublicKeyFingerprintHint(Context ctx) {
        try {
            KeyPair kp = loadOrCreateKeyPair(ctx);
            byte[] b = kp.getPublic().getEncoded();
            String b64 = Base64.encodeToString(b, Base64.NO_WRAP);
            return b64.length() > 16 ? b64.substring(0, 16) + "..." : b64;
        } catch (Throwable t) {
            return "unknown";
        }
    }

    /**
     * 纯 Java 构建极简 DER 编码自签名 X.509 v3 证书（无任何第三方库依赖）
     */
    private static X509Certificate buildSelfSignedX509(KeyPair kp) throws Exception {
        byte[] ver = derExplicit(0, derInteger(BigInteger.valueOf(2))); // v3 = 2
        byte[] serial = derInteger(BigInteger.valueOf(System.currentTimeMillis()));
        // sha256WithRSAEncryption OID: 1.2.840.113549.1.1.11
        byte[] algId = derSequence(derConcat(new byte[]{0x06, 0x09, 0x2a, (byte) 0x86, 0x48,
                (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x0b}, new byte[]{0x05, 0x00}));
        // CN=ShellMind
        byte[] name = derSequence(derSet(derSequence(derConcat(
                new byte[]{0x06, 0x03, 0x55, 0x04, 0x03},
                derUtf8("ShellMind")))));
        // Validity: 20240101000000Z .. 20450101000000Z
        byte[] validity = derSequence(derConcat(
                derGenTime("20240101000000Z"),
                derGenTime("20450101000000Z")));
        byte[] spki = kp.getPublic().getEncoded();

        byte[] tbs = derSequence(derConcat(ver, serial, algId, name, validity, name, spki));
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(kp.getPrivate());
        signer.update(tbs);
        byte[] sigBytes = signer.sign();

        byte[] bitString = new byte[sigBytes.length + 1];
        bitString[0] = 0x00;
        System.arraycopy(sigBytes, 0, bitString, 1, sigBytes.length);

        byte[] certDer = derSequence(derConcat(tbs, algId, derWrap(0x03, bitString)));
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(certDer));
    }

    private static byte[] derInteger(BigInteger v) { return derWrap(0x02, v.toByteArray()); }
    private static byte[] derUtf8(String s) { return derWrap(0x0c, s.getBytes(StandardCharsets.UTF_8)); }
    private static byte[] derGenTime(String s) { return derWrap(0x18, s.getBytes(StandardCharsets.US_ASCII)); }
    private static byte[] derSequence(byte[] body) { return derWrap(0x30, body); }
    private static byte[] derSet(byte[] body) { return derWrap(0x31, body); }
    private static byte[] derExplicit(int tag, byte[] body) { return derWrap(0xa0 | tag, body); }

    private static byte[] derWrap(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int len = content.length;
        if (len < 128) {
            out.write(len);
        } else if (len < 256) {
            out.write(0x81);
            out.write(len);
        } else {
            out.write(0x82);
            out.write((len >> 8) & 0xff);
            out.write(len & 0xff);
        }
        out.write(content, 0, content.length);
        return out.toByteArray();
    }

    private static byte[] derConcat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.write(p, 0, p.length);
        return out.toByteArray();
    }

    private static byte[] readAll(File f) throws IOException {
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0;
            while (off < buf.length) {
                int r = fis.read(buf, off, buf.length - off);
                if (r < 0) break;
                off += r;
            }
            return buf;
        }
    }
}
