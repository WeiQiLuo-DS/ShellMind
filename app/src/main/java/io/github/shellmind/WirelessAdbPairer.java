package io.github.shellmind;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.ssl.SSLSockets;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 纯 Java 零依赖 Android 11+ (API 30+) 本机无线调试 SPAKE2 + TLS 1.3 配对引擎 (WirelessAdbPairer)：
 * 1. 基于 Twisted Edwards Ed25519 (BigInteger) 严格对齐 BoringSSL spake25519.cc（含 cofactor*8 与 password_scalar hack）；
 * 2. 严格对齐 AOSP adbd pairing_auth / pairing_connection / tls_connection 线协议：
 *    - 角色名 "adb pair client\0" / "adb pair server\0" (16 字节含 NUL)
 *    - TLS 1.3 Keying Material Exporter: label="adb-label\0" (10 字节), len=64
 *    - PairingPacketHeader (6 字节 big-endian): version=1, type=(SPAKE2_MSG=0 | PEER_INFO=1), payloadLen
 *    - HKDF-SHA256 (空 salt, info="adb pairing_auth aes-128-gcm key") -> 16 字节 AES-128-GCM 密钥，12 字节 LE 序号 IV
 *    - PeerInfo (8192 字节): type=0 (ADB_RSA_PUB_KEY) + NUL 结尾 zero-padded Base64 RSA 公钥串
 * 3. 提供通知栏 RemoteInput 交互配对流 + mDNS (_adb-tls-pairing._tcp.) 自动发现，无需电脑即可完成本机首次授信。
 */
public class WirelessAdbPairer {

    public static final String PAIRING_CHANNEL_ID = "sm_wireless_pair";
    public static final int PAIRING_NOTIF_ID = 3072;
    public static final String PAIRING_SERVICE_TYPE = "_adb-tls-pairing._tcp.";

    public static final byte PACKET_VERSION = 1;
    public static final byte PACKET_TYPE_SPAKE2_MSG = 0;
    public static final byte PACKET_TYPE_PEER_INFO = 1;
    public static final int PACKET_HEADER_SIZE = 6;
    public static final int MAX_PAYLOAD_SIZE = 8192 * 2;

    public static final int PEER_INFO_SIZE = 8192;
    public static final byte PEER_INFO_TYPE_ADB_RSA_PUB_KEY = 0;
    public static final byte PEER_INFO_TYPE_ADB_DEVICE_GUID = 1;

    static final String EXPORTED_KEY_LABEL = "adb-label\0";
    static final int EXPORTED_KEY_SIZE = 64;

    static final byte[] ADB_CLIENT_NAME = "adb pair client\0".getBytes(StandardCharsets.US_ASCII);
    static final byte[] ADB_SERVER_NAME = "adb pair server\0".getBytes(StandardCharsets.US_ASCII);
    static final byte[] HKDF_INFO = "adb pairing_auth aes-128-gcm key".getBytes(StandardCharsets.US_ASCII);

    // ---- Twisted Edwards Ed25519 & BoringSSL SPAKE2 Constants ----

    static final BigInteger FIELD_P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    static final BigInteger GROUP_L = BigInteger.ONE.shiftLeft(252)
            .add(new BigInteger("27742317777372353535851937790883648493"));
    static final BigInteger CURVE_D = BigInteger.valueOf(-121665)
            .multiply(BigInteger.valueOf(121666).modInverse(FIELD_P))
            .mod(FIELD_P);
    static final BigInteger CURVE_TWO_D = CURVE_D.shiftLeft(1).mod(FIELD_P);
    static final BigInteger SQRT_M1 = BigInteger.valueOf(2)
            .modPow(FIELD_P.subtract(BigInteger.ONE).shiftRight(2), FIELD_P);
    static final BigInteger P_MINUS_5_DIV_8 = FIELD_P.subtract(BigInteger.valueOf(5)).shiftRight(3);

    static final ExtendedPoint BASE_B = ExtendedPoint.fromAffine(
            new BigInteger("15112221349535400772501151409588531511454012693041857206046113283949847762202"),
            new BigInteger("46316835694926478169428394003475163141307993866256225615783033603165251855960")
    );

    // BoringSSL kSpakeMSmallPrecomp base point M
    static final ExtendedPoint SPAKE_M = ExtendedPoint.fromAffine(
            new BigInteger("31406539342727633121250288103050113562375374900226415211311216773867585644232"),
            new BigInteger("21177308356423958466833845032658859666296341766942662650232962324899758529114")
    );

    // BoringSSL kSpakeNSmallPrecomp base point N
    static final ExtendedPoint SPAKE_N = ExtendedPoint.fromAffine(
            new BigInteger("49918732221787544735331783592030787422991506689877079631459872391322455579424"),
            new BigInteger("54629554431565467720832445949441049581317094546788069926228343916274969994000")
    );

    public enum Role {
        CLIENT,
        SERVER
    }

    public static final class DiscoveredEndpoint {
        public final InetAddress host;
        public final int port;

        public DiscoveredEndpoint(InetAddress host, int port) {
            this.host = host;
            this.port = port;
        }
    }

    public static final class PairingPacketHeader {
        public final byte version;
        public final byte type;
        public final int payloadLength;

        public PairingPacketHeader(byte version, byte type, int payloadLength) {
            this.version = version;
            this.type = type;
            this.payloadLength = payloadLength;
        }
    }

    public static final class PeerInfo {
        public final byte type;
        public final byte[] data;
        public final String textValue;

        public PeerInfo(byte type, byte[] data) {
            this.type = type;
            this.data = data != null ? data : new byte[PEER_INFO_SIZE - 1];
            int nul = 0;
            while (nul < this.data.length && this.data[nul] != 0) {
                nul++;
            }
            this.textValue = new String(this.data, 0, nul, StandardCharsets.UTF_8);
        }
    }

    public static final class PairResult {
        public final boolean success;
        public final String host;
        public final int port;
        public final String detail;
        public final PeerInfo peerInfo;

        public PairResult(boolean success, String host, int port, String detail, PeerInfo peerInfo) {
            this.success = success;
            this.host = host;
            this.port = port;
            this.detail = detail;
            this.peerInfo = peerInfo;
        }
    }

    // ---- NSD Discovery Cache for Notification Flow ----

    private static final Object NSD_LOCK = new Object();
    private static NsdManager activeNsdManager;
    private static NsdManager.DiscoveryListener activeDiscoveryListener;
    private static ExecutorService nsdResolveExecutor;
    private static volatile DiscoveredEndpoint discoveredEndpoint;
    private static volatile boolean discoveryActive = false;

    static final class ExtendedPoint {
        static final ExtendedPoint IDENTITY = new ExtendedPoint(
                BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO);

        final BigInteger x;
        final BigInteger y;
        final BigInteger z;
        final BigInteger t;

        ExtendedPoint(BigInteger x, BigInteger y, BigInteger z, BigInteger t) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.t = t;
        }

        static ExtendedPoint fromAffine(BigInteger ax, BigInteger ay) {
            BigInteger nx = ax.mod(FIELD_P);
            BigInteger ny = ay.mod(FIELD_P);
            return new ExtendedPoint(nx, ny, BigInteger.ONE, nx.multiply(ny).mod(FIELD_P));
        }

        ExtendedPoint negate() {
            return new ExtendedPoint(
                    FIELD_P.subtract(x).mod(FIELD_P),
                    y,
                    z,
                    FIELD_P.subtract(t).mod(FIELD_P)
            );
        }

        ExtendedPoint add(ExtendedPoint q) {
            BigInteger yMinusX1 = y.subtract(x).mod(FIELD_P);
            BigInteger yMinusX2 = q.y.subtract(q.x).mod(FIELD_P);
            BigInteger a = yMinusX1.multiply(yMinusX2).mod(FIELD_P);

            BigInteger yPlusX1 = y.add(x).mod(FIELD_P);
            BigInteger yPlusX2 = q.y.add(q.x).mod(FIELD_P);
            BigInteger b = yPlusX1.multiply(yPlusX2).mod(FIELD_P);

            BigInteger c = t.multiply(CURVE_TWO_D).mod(FIELD_P).multiply(q.t).mod(FIELD_P);
            BigInteger d = z.multiply(q.z).shiftLeft(1).mod(FIELD_P);

            BigInteger e = b.subtract(a).mod(FIELD_P);
            BigInteger f = d.subtract(c).mod(FIELD_P);
            BigInteger g = d.add(c).mod(FIELD_P);
            BigInteger h = b.add(a).mod(FIELD_P);

            return new ExtendedPoint(
                    e.multiply(f).mod(FIELD_P),
                    g.multiply(h).mod(FIELD_P),
                    f.multiply(g).mod(FIELD_P),
                    e.multiply(h).mod(FIELD_P)
            );
        }

        ExtendedPoint sub(ExtendedPoint q) {
            return add(q.negate());
        }

        ExtendedPoint scalarMult(BigInteger k) {
            if (k.signum() < 0) {
                throw new IllegalArgumentException("Negative scalar not supported");
            }
            ExtendedPoint res = IDENTITY;
            for (int i = k.bitLength() - 1; i >= 0; i--) {
                res = res.add(res);
                if (k.testBit(i)) {
                    res = res.add(this);
                }
            }
            return res;
        }

        byte[] encode() {
            BigInteger zInv = z.modInverse(FIELD_P);
            BigInteger ax = x.multiply(zInv).mod(FIELD_P);
            BigInteger ay = y.multiply(zInv).mod(FIELD_P);
            byte[] out = toLittleEndian32(ay);
            if (ax.testBit(0)) {
                out[31] |= (byte) 0x80;
            }
            return out;
        }

        static ExtendedPoint decode(byte[] encoded) {
            if (encoded == null || encoded.length != 32) {
                throw new IllegalArgumentException("Ed25519 point must be 32 bytes");
            }
            int sign = (encoded[31] >> 7) & 1;
            byte[] yLe = Arrays.copyOf(encoded, 32);
            yLe[31] &= 0x7f;
            BigInteger ay = fromLittleEndian(yLe).mod(FIELD_P);

            BigInteger y2 = ay.multiply(ay).mod(FIELD_P);
            BigInteger u = y2.subtract(BigInteger.ONE).mod(FIELD_P);
            BigInteger v = CURVE_D.multiply(y2).add(BigInteger.ONE).mod(FIELD_P);

            BigInteger uv = u.multiply(v).mod(FIELD_P);
            BigInteger ax = u.multiply(uv.modPow(P_MINUS_5_DIV_8, FIELD_P)).mod(FIELD_P);

            BigInteger vx2 = v.multiply(ax).mod(FIELD_P).multiply(ax).mod(FIELD_P);
            if (!vx2.equals(u)) {
                BigInteger negU = FIELD_P.subtract(u).mod(FIELD_P);
                if (!vx2.equals(negU)) {
                    throw new IllegalArgumentException("Point is not on Ed25519 curve");
                }
                ax = ax.multiply(SQRT_M1).mod(FIELD_P);
            }

            if (ax.testBit(0) != (sign == 1)) {
                ax = FIELD_P.subtract(ax).mod(FIELD_P);
            }
            return fromAffine(ax, ay);
        }
    }

    /**
     * BoringSSL spake25519.cc 精确等价的 SPAKE2 会话状态机（支持纯 JVM 单元测试与真机 ADB 配对）。
     */
    public static final class Spake2Session {
        private final Role role;
        private final byte[] myName;
        private final byte[] theirName;
        private final BigInteger privateScalar;
        private final byte[] passwordHash;
        private final BigInteger passwordScalar;
        private final byte[] myMsg;
        private boolean processed = false;

        public static Spake2Session forAdbPairing(Role role, byte[] password) {
            if (role == Role.CLIENT) {
                return new Spake2Session(Role.CLIENT, ADB_CLIENT_NAME, ADB_SERVER_NAME, password);
            }
            return new Spake2Session(Role.SERVER, ADB_SERVER_NAME, ADB_CLIENT_NAME, password);
        }

        public Spake2Session(Role role, byte[] myName, byte[] theirName, byte[] password) {
            this(role, myName, theirName, password, null);
        }

        Spake2Session(Role role, byte[] myName, byte[] theirName, byte[] password, byte[] random64Seed) {
            if (role == null || myName == null || theirName == null || password == null || password.length == 0) {
                throw new IllegalArgumentException("Invalid SPAKE2 parameters");
            }
            this.role = role;
            this.myName = Arrays.copyOf(myName, myName.length);
            this.theirName = Arrays.copyOf(theirName, theirName.length);

            byte[] rand = new byte[64];
            if (random64Seed != null) {
                if (random64Seed.length != 64) {
                    throw new IllegalArgumentException("random64Seed must be 64 bytes");
                }
                System.arraycopy(random64Seed, 0, rand, 0, 64);
            } else {
                new SecureRandom().nextBytes(rand);
            }

            // x25519_sc_reduce(private_tmp) + left_shift_3 (multiply by cofactor 8)
            this.privateScalar = fromLittleEndian(rand).mod(GROUP_L).shiftLeft(3);

            this.passwordHash = sha512(password);
            BigInteger pwScalar = fromLittleEndian(this.passwordHash).mod(GROUP_L);
            // BoringSSL password_scalar cofactor-8 hack: add L, 2L, 4L so bottom 3 bits are 0
            if (pwScalar.testBit(0)) pwScalar = pwScalar.add(GROUP_L);
            if (pwScalar.testBit(1)) pwScalar = pwScalar.add(GROUP_L.shiftLeft(1));
            if (pwScalar.testBit(2)) pwScalar = pwScalar.add(GROUP_L.shiftLeft(2));
            this.passwordScalar = pwScalar;

            ExtendedPoint p = BASE_B.scalarMult(this.privateScalar);
            ExtendedPoint maskPoint = (role == Role.CLIENT ? SPAKE_M : SPAKE_N).scalarMult(this.passwordScalar);
            this.myMsg = p.add(maskPoint).encode();
        }

        public byte[] getMyMessage() {
            return Arrays.copyOf(myMsg, myMsg.length);
        }

        public byte[] processPeerMessage(byte[] theirMsg) {
            if (processed) {
                throw new IllegalStateException("SPAKE2 peer message already processed");
            }
            if (theirMsg == null || theirMsg.length != 32) {
                throw new IllegalArgumentException("SPAKE2 peer message must be 32 bytes");
            }
            processed = true;

            ExtendedPoint qStar = ExtendedPoint.decode(theirMsg);
            ExtendedPoint peersMask = (role == Role.CLIENT ? SPAKE_N : SPAKE_M).scalarMult(passwordScalar);
            ExtendedPoint q = qStar.sub(peersMask);
            byte[] dhShared = q.scalarMult(privateScalar).encode();

            try {
                MessageDigest md = MessageDigest.getInstance("SHA-512");
                if (role == Role.CLIENT) {
                    updateWithLengthPrefix(md, myName);
                    updateWithLengthPrefix(md, theirName);
                    updateWithLengthPrefix(md, myMsg);
                    updateWithLengthPrefix(md, theirMsg);
                } else {
                    updateWithLengthPrefix(md, theirName);
                    updateWithLengthPrefix(md, myName);
                    updateWithLengthPrefix(md, theirMsg);
                    updateWithLengthPrefix(md, myMsg);
                }
                updateWithLengthPrefix(md, dhShared);
                updateWithLengthPrefix(md, passwordHash);
                return md.digest();
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-512 unavailable", e);
            }
        }
    }

    /**
     * AOSP aes_128_gcm.cpp 精确等价的会话加密器：
     * HKDF-SHA256(ikm=spake2KeyMaterial, salt="", info="adb pairing_auth aes-128-gcm key") -> 16B key,
     * 12B nonce = 8B little-endian sequence + 4B 0x00, 16B GCM tag, empty AAD.
     */
    public static final class PairingAuthCipher {
        private final SecretKeySpec keySpec;
        private long encSequence = 0L;
        private long decSequence = 0L;

        public PairingAuthCipher(byte[] spake2KeyMaterial) {
            if (spake2KeyMaterial == null || spake2KeyMaterial.length == 0) {
                throw new IllegalArgumentException("Empty SPAKE2 key material");
            }
            byte[] aesKey = hkdfSha256(spake2KeyMaterial, null, HKDF_INFO, 16);
            this.keySpec = new SecretKeySpec(aesKey, "AES");
        }

        public byte[] encrypt(byte[] plaintext) throws GeneralSecurityException {
            byte[] nonce = buildLeSequenceNonce(encSequence);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(128, nonce));
            byte[] out = cipher.doFinal(plaintext);
            encSequence++;
            return out;
        }

        public byte[] decrypt(byte[] ciphertext) throws GeneralSecurityException {
            byte[] nonce = buildLeSequenceNonce(decSequence);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(128, nonce));
            byte[] out = cipher.doFinal(ciphertext);
            decSequence++;
            return out;
        }

        private static byte[] buildLeSequenceNonce(long seq) {
            byte[] nonce = new byte[12];
            ByteBuffer.wrap(nonce).order(ByteOrder.LITTLE_ENDIAN).putLong(0, seq);
            return nonce;
        }
    }

    // ---- Crypto & Packet Helpers ----

    public static byte[] hkdfSha256(byte[] ikm, byte[] salt, byte[] info, int outLen) {
        if (ikm == null || outLen <= 0 || outLen > 255 * 32) {
            throw new IllegalArgumentException("Invalid HKDF parameters");
        }
        try {
            byte[] actualSalt = (salt == null || salt.length == 0) ? new byte[32] : salt;
            Mac extractMac = Mac.getInstance("HmacSHA256");
            extractMac.init(new SecretKeySpec(actualSalt, "HmacSHA256"));
            byte[] prk = extractMac.doFinal(ikm);

            Mac expandMac = Mac.getInstance("HmacSHA256");
            expandMac.init(new SecretKeySpec(prk, "HmacSHA256"));

            byte[] okm = new byte[outLen];
            byte[] t = new byte[0];
            int offset = 0;
            byte counter = 1;
            while (offset < outLen) {
                expandMac.reset();
                expandMac.update(t);
                if (info != null && info.length > 0) {
                    expandMac.update(info);
                }
                expandMac.update(counter);
                t = expandMac.doFinal();
                int toCopy = Math.min(t.length, outLen - offset);
                System.arraycopy(t, 0, okm, offset, toCopy);
                offset += toCopy;
                counter++;
            }
            return okm;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    public static byte[] encodePairingPacketHeader(byte type, int payloadLength) {
        if (payloadLength <= 0 || payloadLength > MAX_PAYLOAD_SIZE) {
            throw new IllegalArgumentException("Invalid pairing payload length: " + payloadLength);
        }
        ByteBuffer bb = ByteBuffer.allocate(PACKET_HEADER_SIZE).order(ByteOrder.BIG_ENDIAN);
        bb.put(PACKET_VERSION);
        bb.put(type);
        bb.putInt(payloadLength);
        return bb.array();
    }

    public static PairingPacketHeader decodePairingPacketHeader(byte[] hdrBytes) throws IOException {
        if (hdrBytes == null || hdrBytes.length != PACKET_HEADER_SIZE) {
            throw new IOException("Invalid pairing header size");
        }
        ByteBuffer bb = ByteBuffer.wrap(hdrBytes).order(ByteOrder.BIG_ENDIAN);
        byte version = bb.get();
        byte type = bb.get();
        int len = bb.getInt();
        if (version != PACKET_VERSION) {
            throw new IOException("Unsupported pairing packet version: " + version);
        }
        if (type != PACKET_TYPE_SPAKE2_MSG && type != PACKET_TYPE_PEER_INFO) {
            throw new IOException("Unknown pairing packet type: " + type);
        }
        if (len <= 0 || len > MAX_PAYLOAD_SIZE) {
            throw new IOException("Invalid pairing payload length: " + len);
        }
        return new PairingPacketHeader(version, type, len);
    }

    public static byte[] buildPeerInfoPacket(byte type, byte[] payload) {
        byte[] packet = new byte[PEER_INFO_SIZE];
        packet[0] = type;
        if (payload != null && payload.length > 0) {
            int copyLen = Math.min(payload.length, PEER_INFO_SIZE - 1);
            System.arraycopy(payload, 0, packet, 1, copyLen);
        }
        return packet;
    }

    public static PeerInfo parsePeerInfoPacket(byte[] raw) throws IOException {
        if (raw == null || raw.length != PEER_INFO_SIZE) {
            throw new IOException("Unexpected PeerInfo size: " + (raw == null ? -1 : raw.length));
        }
        byte type = raw[0];
        byte[] data = Arrays.copyOfRange(raw, 1, PEER_INFO_SIZE);
        return new PeerInfo(type, data);
    }

    // ---- Network Pairing Execution ----

    public static PairResult pairWithCode(Context ctx, String host, int port, String pairingCode) {
        if (ctx == null) {
            return new PairResult(false, host, port, "内部上下文为空。", null);
        }
        if (port <= 0 || port > 65535) {
            return new PairResult(false, host, port, "配对端口号无效 (" + port + ")。", null);
        }
        String code = pairingCode != null ? pairingCode.trim() : "";
        if (code.isEmpty()) {
            return new PairResult(false, host, port, "请输入屏幕上显示的 6 位配对码。", null);
        }
        String targetHost = (host == null || host.trim().isEmpty()) ? "127.0.0.1" : host.trim();

        Socket plain = null;
        SSLSocket sslSocket = null;
        try {
            KeyPair kp = SelfAdbReviver.getOrCreateKeyPair(ctx);
            SSLContext sslCtx = SelfAdbReviver.createTls13Context(kp);

            plain = new Socket();
            plain.connect(new InetSocketAddress(targetHost, port), 5000);
            plain.setTcpNoDelay(true);
            plain.setSoTimeout(12000);

            SSLSocketFactory factory = sslCtx.getSocketFactory();
            sslSocket = (SSLSocket) factory.createSocket(plain, targetHost, port, true);
            sslSocket.setEnabledProtocols(new String[]{"TLSv1.3", "TLSv1.2"});
            sslSocket.setUseClientMode(true);
            sslSocket.startHandshake();

            byte[] exportedKeyMaterial = exportKeyingMaterial(sslSocket);
            if (exportedKeyMaterial == null || exportedKeyMaterial.length != EXPORTED_KEY_SIZE) {
                return new PairResult(false, targetHost, port,
                        "TLS 1.3 密钥导出失败（无法提取 adb-label Keying Material）。", null);
            }

            byte[] codeBytes = code.getBytes(StandardCharsets.UTF_8);
            byte[] spakePassword = new byte[codeBytes.length + exportedKeyMaterial.length];
            System.arraycopy(codeBytes, 0, spakePassword, 0, codeBytes.length);
            System.arraycopy(exportedKeyMaterial, 0, spakePassword, codeBytes.length, exportedKeyMaterial.length);

            Spake2Session spake2 = Spake2Session.forAdbPairing(Role.CLIENT, spakePassword);
            DataInputStream in = new DataInputStream(sslSocket.getInputStream());
            OutputStream out = sslSocket.getOutputStream();

            // 1. Exchange SPAKE2_MSG
            byte[] ourSpakeMsg = spake2.getMyMessage();
            writePairingPacket(out, PACKET_TYPE_SPAKE2_MSG, ourSpakeMsg);

            PairingPacketHeader theirSpakeHdr = readPairingHeader(in);
            if (theirSpakeHdr.type != PACKET_TYPE_SPAKE2_MSG) {
                return new PairResult(false, targetHost, port,
                        "服务端返回了非预期的握手帧类型：" + theirSpakeHdr.type, null);
            }
            byte[] theirSpakeMsg = new byte[theirSpakeHdr.payloadLength];
            in.readFully(theirSpakeMsg);

            byte[] sharedSecret = spake2.processPeerMessage(theirSpakeMsg);
            PairingAuthCipher cipher = new PairingAuthCipher(sharedSecret);

            // 2. Exchange encrypted PeerInfo (our RSA public key <-> peer device GUID)
            byte[] adbPubBytes = SelfAdbReviver.buildAdbPublicKeyPayloadBytes((RSAPublicKey) kp.getPublic());
            byte[] ourPeerInfo = buildPeerInfoPacket(PEER_INFO_TYPE_ADB_RSA_PUB_KEY, adbPubBytes);
            byte[] encryptedPeerInfo = cipher.encrypt(ourPeerInfo);
            writePairingPacket(out, PACKET_TYPE_PEER_INFO, encryptedPeerInfo);

            PairingPacketHeader theirInfoHdr = readPairingHeader(in);
            if (theirInfoHdr.type != PACKET_TYPE_PEER_INFO) {
                return new PairResult(false, targetHost, port,
                        "服务端未返回 PeerInfo 帧（type=" + theirInfoHdr.type + "）。", null);
            }
            byte[] theirEncPeerInfo = new byte[theirInfoHdr.payloadLength];
            in.readFully(theirEncPeerInfo);

            byte[] decryptedPeerInfo;
            try {
                decryptedPeerInfo = cipher.decrypt(theirEncPeerInfo);
            } catch (AEADBadTagException badTag) {
                return new PairResult(false, targetHost, port,
                        "配对码错误或校验失败，请核对屏幕上最新的 6 位数字配对码后重试。", null);
            } catch (GeneralSecurityException gse) {
                return new PairResult(false, targetHost, port,
                        "配对密钥解密失败（可能配对码输入有误）：" + gse.getMessage(), null);
            }

            PeerInfo peerInfo = parsePeerInfoPacket(decryptedPeerInfo);
            SelfDiagnostics.log("ADB_PAIR", "Pairing succeeded host=" + targetHost + " port=" + port
                    + " peerType=" + peerInfo.type + " guid=" + peerInfo.textValue);
            return new PairResult(true, targetHost, port,
                    "✅ 无线调试配对成功！本机密钥已写入系统信任列表。", peerInfo);
        } catch (Throwable t) {
            SelfDiagnostics.log("ADB_PAIR", "Pairing error host=" + targetHost + " port=" + port
                    + " err=" + t.getClass().getSimpleName() + ": " + t.getMessage());
            return new PairResult(false, targetHost, port,
                    "配对连接失败（" + targetHost + ":" + port + "）：" + t.getMessage(), null);
        } finally {
            try { if (sslSocket != null) sslSocket.close(); } catch (Throwable ignored) {}
            try { if (plain != null) plain.close(); } catch (Throwable ignored) {}
        }
    }

    private static void writePairingPacket(OutputStream out, byte type, byte[] payload) throws IOException {
        out.write(encodePairingPacketHeader(type, payload.length));
        out.write(payload);
        out.flush();
    }

    private static PairingPacketHeader readPairingHeader(DataInputStream in) throws IOException {
        byte[] hdr = new byte[PACKET_HEADER_SIZE];
        in.readFully(hdr);
        return decodePairingPacketHeader(hdr);
    }

    static byte[] exportKeyingMaterial(SSLSocket sslSocket) throws Exception {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                byte[] res = SSLSockets.exportKeyingMaterial(
                        sslSocket, EXPORTED_KEY_LABEL, null, EXPORTED_KEY_SIZE);
                if (res != null && res.length == EXPORTED_KEY_SIZE) {
                    return res;
                }
            } catch (Throwable t) {
                SelfDiagnostics.log("ADB_PAIR", "SSLSockets.exportKeyingMaterial fallback: " + t.getMessage());
            }
        }
        // Reflection fallback for Conscrypt hidden API / JVM compatibility
        try {
            Class<?> conscryptCls = Class.forName("com.android.org.conscrypt.Conscrypt");
            Method m = conscryptCls.getMethod("exportKeyingMaterial",
                    SSLSocket.class, String.class, byte[].class, int.class);
            Object res = m.invoke(null, sslSocket, EXPORTED_KEY_LABEL, null, EXPORTED_KEY_SIZE);
            if (res instanceof byte[]) {
                return (byte[]) res;
            }
        } catch (Throwable ignored) {}
        Method direct = sslSocket.getClass().getMethod("exportKeyingMaterial",
                String.class, byte[].class, int.class);
        Object res = direct.invoke(sslSocket, EXPORTED_KEY_LABEL, null, EXPORTED_KEY_SIZE);
        return (res instanceof byte[]) ? (byte[]) res : null;
    }

    // ---- Android 11+ Notification RemoteInput + NSD Discovery Flow ----

    static boolean hasNotificationPermission(Context ctx) {
        if (ctx == null) return false;
        if (Build.VERSION.SDK_INT < 33) return true;
        return ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    public static void startNotificationPairingFlow(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            showToastMain(app, "无线调试配对需要 Android 11 (API 30) 及以上系统，当前系统请使用电脑 USB 执行一次授权。");
            return;
        }

        if (!hasNotificationPermission(app)) {
            showToastMain(app, "请先授予「通知权限」，以便在通知栏输入 6 位无线配对码。");
            return;
        }

        ensurePairingChannel(app);
        startPairingDiscovery(app);
        postPairingInputNotification(app, null);
        openWirelessDebuggingSettings(app);
    }

    public static void startPairingDiscovery(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        final NsdManager nsd = (NsdManager) app.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) return;

        synchronized (NSD_LOCK) {
            stopPairingDiscoveryLocked();
            discoveredEndpoint = null;
            discoveryActive = true;
            activeNsdManager = nsd;
            nsdResolveExecutor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "sm-pair-nsd");
                t.setDaemon(true);
                return t;
            });

            NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
                @Override
                public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                    SelfDiagnostics.log("ADB_PAIR", "NSD startDiscoveryFailed err=" + errorCode);
                }

                @Override
                public void onStopDiscoveryFailed(String serviceType, int errorCode) {}

                @Override
                public void onDiscoveryStarted(String serviceType) {
                    SelfDiagnostics.log("ADB_PAIR", "NSD pairing discovery started");
                }

                @Override
                public void onDiscoveryStopped(String serviceType) {}

                @Override
                public void onServiceFound(NsdServiceInfo serviceInfo) {
                    if (serviceInfo == null || !discoveryActive) return;
                    ExecutorService exec;
                    synchronized (NSD_LOCK) {
                        exec = nsdResolveExecutor;
                    }
                    if (exec == null || exec.isShutdown()) return;
                    exec.execute(() -> resolveCandidateSynchronously(app, nsd, serviceInfo));
                }

                @Override
                public void onServiceLost(NsdServiceInfo serviceInfo) {
                    SelfDiagnostics.log("ADB_PAIR", "NSD pairing service lost: "
                            + (serviceInfo != null ? serviceInfo.getServiceName() : "null"));
                }
            };

            activeDiscoveryListener = listener;
            try {
                nsd.discoverServices(PAIRING_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener);
            } catch (Throwable t) {
                SelfDiagnostics.log("ADB_PAIR", "NSD discoverServices err: " + t.getMessage());
            }
        }
    }

    private static void resolveCandidateSynchronously(Context app, NsdManager nsd, NsdServiceInfo candidate) {
        final Object doneLock = new Object();
        final AtomicBoolean done = new AtomicBoolean(false);
        try {
            nsd.resolveService(candidate, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo si, int errorCode) {
                    synchronized (doneLock) {
                        done.set(true);
                        doneLock.notifyAll();
                    }
                }

                @Override
                public void onServiceResolved(NsdServiceInfo si) {
                    try {
                        if (si != null && si.getPort() > 0 && si.getHost() != null) {
                            if (isLocalHostAddress(si.getHost()) || discoveredEndpoint == null) {
                                DiscoveredEndpoint ep = new DiscoveredEndpoint(si.getHost(), si.getPort());
                                synchronized (NSD_LOCK) {
                                    discoveredEndpoint = ep;
                                    NSD_LOCK.notifyAll();
                                }
                                SelfDiagnostics.log("ADB_PAIR", "Resolved _adb-tls-pairing._tcp: "
                                        + ep.host.getHostAddress() + ":" + ep.port);
                                postPairingInputNotification(app, null);
                            }
                        }
                    } finally {
                        synchronized (doneLock) {
                            done.set(true);
                            doneLock.notifyAll();
                        }
                    }
                }
            });
            synchronized (doneLock) {
                long deadline = System.currentTimeMillis() + 1800L;
                while (!done.get()) {
                    long rem = deadline - System.currentTimeMillis();
                    if (rem <= 0) break;
                    doneLock.wait(rem);
                }
            }
        } catch (Throwable t) {
            SelfDiagnostics.log("ADB_PAIR", "resolveService err: " + t.getMessage());
        }
    }

    public static DiscoveredEndpoint getDiscoveredEndpoint() {
        return discoveredEndpoint;
    }

    public static DiscoveredEndpoint awaitDiscoveredEndpoint(long timeoutMs) {
        DiscoveredEndpoint current = discoveredEndpoint;
        if (current != null) return current;
        synchronized (NSD_LOCK) {
            long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
            while (discoveredEndpoint == null) {
                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0) break;
                try {
                    NSD_LOCK.wait(rem);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return discoveredEndpoint;
        }
    }

    public static void stopPairingDiscovery() {
        synchronized (NSD_LOCK) {
            stopPairingDiscoveryLocked();
        }
    }

    private static void stopPairingDiscoveryLocked() {
        discoveryActive = false;
        if (activeNsdManager != null && activeDiscoveryListener != null) {
            try {
                activeNsdManager.stopServiceDiscovery(activeDiscoveryListener);
            } catch (Throwable ignored) {}
        }
        activeDiscoveryListener = null;
        activeNsdManager = null;
        if (nsdResolveExecutor != null) {
            nsdResolveExecutor.shutdownNow();
            nsdResolveExecutor = null;
        }
    }

    static void ensurePairingChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                PAIRING_CHANNEL_ID, "无线调试本机配对", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("在通知栏直接输入 6 位无线调试配对码完成本机免电脑授权");
        nm.createNotificationChannel(ch);
    }

    static void postPairingInputNotification(Context ctx, String errorHint) {
        if (ctx == null) return;
        if (!hasNotificationPermission(ctx)) {
            SelfDiagnostics.log("ADB_PAIR", "POST_NOTIFICATIONS missing; skip input notification");
            return;
        }
        ensurePairingChannel(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        DiscoveredEndpoint ep = discoveredEndpoint;
        String title = ep != null
                ? "无线调试配对 · 已发现端口 " + ep.port
                : "无线调试配对 · 等待系统配对弹窗";
        String body;
        if (errorHint != null && !errorHint.trim().isEmpty()) {
            body = errorHint.trim();
        } else if (ep != null) {
            body = "请展开本通知点「输入配对码」，填入屏幕上显示的 6 位数字配对码即可完成本机授权。";
        } else {
            body = "请在开发者选项→无线调试中点「使用配对码配对设备」，然后直接在本通知输入 6 位配对码（若未自动发现端口可输入「配对码 端口」）。";
        }

        RemoteInput remoteInput = new RemoteInput.Builder(WirelessAdbPairReceiver.KEY_PAIRING_CODE)
                .setLabel("输入屏幕上的 6 位配对码")
                .build();

        Intent submitIntent = new Intent(ctx, WirelessAdbPairReceiver.class);
        submitIntent.setAction(WirelessAdbPairReceiver.ACTION_SUBMIT_CODE);
        int submitFlags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        PendingIntent submitPi = PendingIntent.getBroadcast(ctx, 30721, submitIntent, submitFlags);

        Notification.Action replyAction = new Notification.Action.Builder(
                null, "输入配对码", submitPi)
                .addRemoteInput(remoteInput)
                .build();

        Intent cancelIntent = new Intent(ctx, WirelessAdbPairReceiver.class);
        cancelIntent.setAction(WirelessAdbPairReceiver.ACTION_CANCEL);
        PendingIntent cancelPi = PendingIntent.getBroadcast(
                ctx, 30722, cancelIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Action cancelAction = new Notification.Action.Builder(
                null, "取消", cancelPi).build();

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(ctx, PAIRING_CHANNEL_ID)
                : new Notification.Builder(ctx);
        Notification n = builder
                .setSmallIcon(R.drawable.ic_tile_shield)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setOngoing(true)
                .setOnlyAlertOnce(errorHint == null)
                .addAction(replyAction)
                .addAction(cancelAction)
                .build();
        nm.notify(PAIRING_NOTIF_ID, n);
    }

    static void postPairingStatusNotification(Context ctx, String title, String body, boolean ongoing) {
        if (ctx == null) return;
        if (!hasNotificationPermission(ctx)) {
            SelfDiagnostics.log("ADB_PAIR", "POST_NOTIFICATIONS missing; skip status notification");
            return;
        }
        ensurePairingChannel(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(ctx, PAIRING_CHANNEL_ID)
                : new Notification.Builder(ctx);
        Notification n = builder
                .setSmallIcon(R.drawable.ic_tile_shield)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
                .build();
        nm.notify(PAIRING_NOTIF_ID, n);
    }

    static void cancelPairingNotification(Context ctx) {
        if (ctx == null) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(PAIRING_NOTIF_ID);
        }
    }

    private static void openWirelessDebuggingSettings(Context app) {
        try {
            Intent dev = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
            dev.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(dev);
        } catch (Throwable t) {
            try {
                Intent fallback = new Intent(Settings.ACTION_SETTINGS);
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                app.startActivity(fallback);
            } catch (Throwable ignored) {}
        }
    }

    private static void showToastMain(Context app, String msg) {
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(app, msg, Toast.LENGTH_LONG).show());
    }

    private static boolean isLocalHostAddress(InetAddress host) {
        if (host == null) return false;
        if (host.isLoopbackAddress()) return true;
        try {
            byte[] targetBytes = host.getAddress();
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return false;
            while (ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (nif == null) continue;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress local = addrs.nextElement();
                    if (local != null && (local.equals(host) || Arrays.equals(local.getAddress(), targetBytes))) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    // ---- Low-level Byte / BigInteger / Hash Utilities ----

    private static byte[] sha512(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-512").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-512 unavailable", e);
        }
    }

    private static void updateWithLengthPrefix(MessageDigest md, byte[] data) {
        byte[] lenLe = new byte[8];
        ByteBuffer.wrap(lenLe).order(ByteOrder.LITTLE_ENDIAN).putLong(0, data.length);
        md.update(lenLe);
        md.update(data);
    }

    static BigInteger fromLittleEndian(byte[] le) {
        byte[] be = new byte[le.length];
        for (int i = 0; i < le.length; i++) {
            be[i] = le[le.length - 1 - i];
        }
        return new BigInteger(1, be);
    }

    static byte[] toLittleEndian32(BigInteger v) {
        byte[] be = v.toByteArray();
        byte[] out = new byte[32];
        int copyLen = Math.min(32, be.length);
        for (int i = 0; i < copyLen; i++) {
            out[i] = be[be.length - 1 - i];
        }
        return out;
    }

    /**
     * Helper to concatenate byte arrays cleanly.
     */
    static byte[] concat(byte[]... arrays) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        for (byte[] a : arrays) {
            if (a != null && a.length > 0) {
                bos.write(a, 0, a.length);
            }
        }
        return bos.toByteArray();
    }
}
