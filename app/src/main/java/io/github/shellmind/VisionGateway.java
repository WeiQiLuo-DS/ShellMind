package io.github.shellmind;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Looper;
import android.util.Base64;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 开源多模态 4 级自适应视觉网关 (VisionGateway v2.4)：
 * L0. 纯文本界面几何排版自检（UiLayoutInspector，0 视觉 Token，针对本机 UI 比看图更准）；
 * L1. 主模型原生图文直传（压缩长边 <=1024px JPEG，遇 400 自动降级记忆）；
 * L2. 视觉副模型（Helper）看图转结构化描述再喂主大脑；
 * L3. 纯文本诚实降级与引导配置（绝不瞎猜像素，附本机状态说明）。
 */
public class VisionGateway {

    public static class ImagePayload {
        public final String base64;
        public final String mimeType;
        public final int width;
        public final int height;
        public final int byteLen;

        public ImagePayload(String base64, String mimeType, int width, int height, int byteLen) {
            this.base64 = base64;
            this.mimeType = mimeType;
            this.width = width;
            this.height = height;
            this.byteLen = byteLen;
        }
    }

    public static class VisionPartsResult {
        public final JSONArray parts;
        public final boolean usedNativeImage;
        public final String tierNote;

        public VisionPartsResult(JSONArray parts, boolean usedNativeImage, String tierNote) {
            this.parts = parts;
            this.usedNativeImage = usedNativeImage;
            this.tierNote = tierNote;
        }
    }

    public static ImagePayload compressImageToJpegBase64(Context ctx, Uri uriOrNull, Bitmap bmpOrNull) {
        return compressImageToJpegBase64(ctx, uriOrNull, bmpOrNull, 1024);
    }

    public static ImagePayload compressImageToJpegBase64(
            Context ctx, Uri uriOrNull, Bitmap bmpOrNull, int maxEdgePx) {
        int capEdge = Math.max(256, maxEdgePx);
        Bitmap src = bmpOrNull;
        try {
            int exifRotationDeg = 0;
            if (src == null && uriOrNull != null && ctx != null) {
                try (InputStream exifIs = ctx.getContentResolver().openInputStream(uriOrNull)) {
                    if (exifIs != null) {
                        ExifInterface exif = new ExifInterface(exifIs);
                        int orient = exif.getAttributeInt(
                                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                        if (orient == ExifInterface.ORIENTATION_ROTATE_90) exifRotationDeg = 90;
                        else if (orient == ExifInterface.ORIENTATION_ROTATE_180) exifRotationDeg = 180;
                        else if (orient == ExifInterface.ORIENTATION_ROTATE_270) exifRotationDeg = 270;
                    }
                } catch (Throwable ignored) {}

                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                try (InputStream is = ctx.getContentResolver().openInputStream(uriOrNull)) {
                    BitmapFactory.decodeStream(is, null, bounds);
                }
                int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
                int sample = 1;
                while (maxDim / sample > Math.max(2048, capEdge * 2)) {
                    sample *= 2;
                }
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = sample;
                try (InputStream is = ctx.getContentResolver().openInputStream(uriOrNull)) {
                    src = BitmapFactory.decodeStream(is, null, opts);
                }
            }
            if (src == null) return null;

            if (exifRotationDeg != 0) {
                Matrix m = new Matrix();
                m.postRotate(exifRotationDeg);
                Bitmap rotated = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
                if (rotated != src && bmpOrNull == null) src.recycle();
                src = rotated;
            }

            int w = src.getWidth();
            int h = src.getHeight();
            int maxSide = Math.max(w, h);
            Bitmap scaled = src;
            if (maxSide > capEdge) {
                float ratio = (float) capEdge / maxSide;
                int nw = Math.max(1, Math.round(w * ratio));
                int nh = Math.max(1, Math.round(h * ratio));
                scaled = Bitmap.createScaledBitmap(src, nw, nh, true);
            }

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos);
            byte[] jpeg = baos.toByteArray();
            String b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP);
            int outW = scaled.getWidth();
            int outH = scaled.getHeight();
            if (scaled != src) scaled.recycle();
            if (bmpOrNull == null || exifRotationDeg != 0) src.recycle();
            return new ImagePayload(b64, "image/jpeg", outW, outH, jpeg.length);
        } catch (Throwable e) {
            SelfDiagnostics.log("VISION", "compress err: " + e.getMessage());
            return null;
        }
    }

    public static Bitmap captureAppOrDeviceScreen(Context ctx, Activity fgActivity) {
        PrivilegeExecutor.Mode mode = PrivilegeExecutor.detectBestMode();
        if (mode == PrivilegeExecutor.Mode.SHIZUKU || mode == PrivilegeExecutor.Mode.ROOT) {
            try {
                String b64 = PrivilegeExecutor.execute(mode,
                        "screencap -p | base64 | tr -d '\\n\\r'");
                if (b64 != null && b64.length() > 200 && !b64.contains("Permission denied")) {
                    byte[] raw = Base64.decode(b64.trim(), Base64.DEFAULT);
                    Bitmap decoded = BitmapFactory.decodeByteArray(raw, 0, raw.length);
                    if (decoded != null) return decoded;
                }
            } catch (Throwable ignored) {}
        }

        final Activity target = fgActivity != null ? fgActivity : UiLayoutInspector.getForegroundActivity();
        if (target == null || target.getWindow() == null) return null;

        final Bitmap[] out = new Bitmap[1];
        Runnable captureTask = () -> {
            try {
                View decor = target.getWindow().getDecorView();
                int w = decor.getWidth();
                int h = decor.getHeight();
                if (w > 0 && h > 0) {
                    Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(bmp);
                    decor.draw(canvas);
                    out[0] = bmp;
                }
            } catch (Throwable ignored) {}
        };

        if (Looper.myLooper() == Looper.getMainLooper()) {
            captureTask.run();
        } else {
            CountDownLatch latch = new CountDownLatch(1);
            target.runOnUiThread(() -> {
                try {
                    captureTask.run();
                } finally {
                    latch.countDown();
                }
            });
            try {
                latch.await(1500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {}
        }
        return out[0];
    }

    public static VisionPartsResult buildMultimodalUserParts(
            Context ctx,
            Activity fgActivity,
            String userText,
            String jpegBase64
    ) {
        JSONArray parts = new JSONArray();
        String safeText = (userText != null && !userText.trim().isEmpty())
                ? userText.trim()
                : "请帮我分析这张图片里的问题并给出处理方案。";
        try {
            if (jpegBase64 == null || jpegBase64.isEmpty()) {
                parts.put(new JSONObject().put("text", safeText));
                return new VisionPartsResult(parts, false, "text-only");
            }

            JSONObject primary = ModelProfileManager.getSlot(ctx, "primary");
            String imgCap = primary.optString("imageCapability", "unknown");

            // L1: 原生视觉直传（支持或待实测时直传）
            if (!"unsupported".equals(imgCap)) {
                parts.put(new JSONObject().put("text", safeText));
                parts.put(new JSONObject().put("inlineData", new JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", jpegBase64)));
                return new VisionPartsResult(parts, true, "L1-native-vision");
            }

            // L2: 主模型不支持看图，若有视觉副模型则拆脑协作
            if (ModelProfileManager.isHelperImageReady(ctx)) {
                try {
                    String helperDesc = AiRouterClient.describeImageWithHelper(ctx, jpegBase64, safeText);
                    if (helperDesc != null && !helperDesc.trim().isEmpty()) {
                        parts.put(new JSONObject().put("text",
                                safeText + "\n\n[L2 视觉副模型看图描述]:\n" + helperDesc.trim()));
                        return new VisionPartsResult(parts, false, "L2-helper-vision");
                    }
                } catch (Throwable helperErr) {
                    SelfDiagnostics.log("VISION", "Helper vision failed: " + helperErr.getMessage());
                }
            }

            // L0 + L3: 纯文本兜底，附带 ShellMind 本机 UI 几何自检与诚实提示
            JSONObject layoutReport = UiLayoutInspector.inspectCurrentActivityJson(fgActivity);
            StringBuilder fallback = new StringBuilder();
            fallback.append(safeText).append("\n\n")
                    .append("[系统视觉网关诚实降级提示：当前主模型不支持图片直传，且尚未配置视觉副模型，无法直接识别图片像素。]\n")
                    .append("- 如果机主在反馈 ShellMind 自身界面文字截断/排版问题，请直接参考下方 L0 结构化几何自检 JSON：\n")
                    .append(layoutReport.toString()).append("\n")
                    .append("- 如果需要识别外部应用/照片内容，请诚实告知当前通道是纯文本模式，并可调用 `request_credential_card(slot=\"helper\")` 引导机主本地配置一个视觉副模型（如豆包/Gemini/硅基流动视觉）。");
            parts.put(new JSONObject().put("text", fallback.toString()));
            return new VisionPartsResult(parts, false, "L0/L3-text-fallback");
        } catch (Throwable ignored) {
            return new VisionPartsResult(parts, false, "error-fallback");
        }
    }
}
