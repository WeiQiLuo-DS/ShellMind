package io.github.shellmind;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.media.MediaMetadataRetriever;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * 分享短链与网页内容纯 HTTP 解析器 (ShareLinkResolver v3.2)：
 * 无需启动第三方 App 抢屏，直接跟随短链重定向并提取网页标题、描述、图文/视频流、内嵌字幕及 2×2 关键帧故事板。
 */
public class ShareLinkResolver {

    private static final String GENERIC_ANDROID_UA =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";

    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int READ_TIMEOUT_MS = 6000;
    private static final int MAX_REDIRECT_HOPS = 6;
    private static final int MAX_BODY_BYTES = 512 * 1024;
    private static final int MAX_COVER_BYTES = 2 * 1024 * 1024;
    private static final int MAX_COVER_JPEG_BYTES = 250 * 1024;
    private static final int MAX_SNIPPET_CHARS = 2400;
    private static final int MAX_VIDEO_URLS = 12;
    private static final int STORYBOARD_TIMEOUT_SEC = 8;
    private static final int STORYBOARD_MAX_WIDTH = 960;
    private static final int STORYBOARD_JPEG_QUALITY = 76;

    private static final Pattern URL_PATTERN = Pattern.compile("https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]+");
    private static final String TRAILING_PUNCTUATION = "，。！？）】~,.!?;:'\"》」』、…";

    private static final Pattern TITLE_PATTERN = Pattern.compile(
            "<title\\b[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern META_TAG_PATTERN = Pattern.compile(
            "<meta\\b([^>]*)>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern VIDEO_TAG_PATTERN = Pattern.compile(
            "<video\\b([^>]*)>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SOURCE_TAG_PATTERN = Pattern.compile(
            "<source\\b([^>]*)>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern ATTR_PATTERN = Pattern.compile(
            "([a-zA-Z0-9_:-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))");

    private static final Pattern SCRIPT_BLOCK_PATTERN = Pattern.compile(
            "<script\\b[^>]*>(.*?)</script>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern STRIP_NOISE_TAGS_PATTERN = Pattern.compile(
            "<!--.*?-->|<script\\b[^>]*>.*?</script>|<style\\b[^>]*>.*?</style>|<noscript\\b[^>]*>.*?</noscript>|<svg\\b[^>]*>.*?</svg>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern BLOCK_TAG_PATTERN = Pattern.compile(
            "</?(?:p|div|br|li|h[1-6]|tr|section|article|header|footer)\\b[^>]*>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ANY_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern JSON_READABLE_FIELD_PATTERN = Pattern.compile(
            "\"(?:title|shareTitle|desc|description|content|note|text|summary|price|poiName|shopName|hotelName)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern VIDEO_JSON_STRING_FIELD_PATTERN = Pattern.compile(
            "\"(?:masterUrl|contentUrl|playAddr|play_addr|h264|videoUrl|video_url)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern VIDEO_JSON_CONTAINER_KEY_PATTERN = Pattern.compile(
            "\"(backupUrls|url_list|h264|playAddr|play_addr)\"\\s*:");
    private static final Pattern QUOTED_STRING_PATTERN = Pattern.compile(
            "\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern CAPTION_JSON_KEY_PATTERN = Pattern.compile(
            "\"(subtitle|subtitles|captions|caption|ocrText|ocr_text|transcript|chapters|desc|description|comments|comment)\"\\s*:");
    private static final Pattern STRONG_VIDEO_CAPTION_KEY_PATTERN = Pattern.compile(
            "\"(?:subtitle|subtitles|captions|caption|ocrText|ocr_text|transcript|chapters)\"\\s*:");
    private static final Pattern NUMERIC_ENTITY_PATTERN = Pattern.compile("&#(x?[0-9a-fA-F]+);");

    /**
     * 从文本中提取首个 HTTP/HTTPS 链接，并自动剥离尾部中英文标点。
     */
    public static String extractFirstUrl(String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = URL_PATTERN.matcher(text);
        if (!m.find()) return "";
        String url = m.group();
        int end = url.length();
        while (end > 0 && TRAILING_PUNCTUATION.indexOf(url.charAt(end - 1)) >= 0) {
            end--;
        }
        return end > 0 ? url.substring(0, end) : "";
    }

    /**
     * 解析短链重定向并提取网页标题、描述、视频流/字幕及硬件关键帧故事板。
     */
    public static JSONObject resolveAndSummarize(String rawTextOrUrl) {
        JSONObject out = new JSONObject();
        String originalUrl = extractFirstUrl(rawTextOrUrl);
        try {
            out.put("ok", false);
            out.put("originalUrl", originalUrl);
            out.put("finalUrl", originalUrl);
            out.put("httpCode", 0);
            out.put("title", "");
            out.put("description", "");
            out.put("snippet", "");
            out.put("imageUrls", new JSONArray());
            out.put("isVideoNote", false);
            out.put("videoUrls", new JSONArray());
            out.put("videoCaptions", "");
            out.put("storyboardJpegB64", "");
            out.put("coverJpegB64", "");
        } catch (Throwable ignored) {}

        if (originalUrl.isEmpty()) {
            try { out.put("error", "no_url_found"); } catch (Throwable ignored) {}
            return out;
        }

        String current = originalUrl;
        int finalCode = 0;
        String html = "";

        try {
            for (int hop = 0; hop <= MAX_REDIRECT_HOPS; hop++) {
                URL urlObj = new URL(current);
                String proto = urlObj.getProtocol().toLowerCase(Locale.ROOT);
                if (!"http".equals(proto) && !"https".equals(proto)) {
                    out.put("error", "unsupported_protocol: " + proto);
                    return out;
                }

                HttpURLConnection conn = (HttpURLConnection) urlObj.openConnection();
                try {
                    conn.setInstanceFollowRedirects(false);
                    conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                    conn.setReadTimeout(READ_TIMEOUT_MS);
                    conn.setRequestMethod("GET");
                    conn.setRequestProperty("User-Agent", GENERIC_ANDROID_UA);
                    conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
                    conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
                    conn.setRequestProperty("Accept-Encoding", "gzip, identity");

                    finalCode = conn.getResponseCode();
                    out.put("finalUrl", current);
                    out.put("httpCode", finalCode);

                    if (finalCode == 301 || finalCode == 302 || finalCode == 303
                            || finalCode == 307 || finalCode == 308) {
                        String loc = conn.getHeaderField("Location");
                        if (loc == null || loc.trim().isEmpty() || hop == MAX_REDIRECT_HOPS) {
                            break;
                        }
                        loc = loc.trim();
                        if (loc.startsWith("//")) {
                            current = proto + ":" + loc;
                        } else {
                            current = new URL(urlObj, loc).toString();
                        }
                        continue;
                    }

                    InputStream rawStream = finalCode >= 200 && finalCode < 400
                            ? conn.getInputStream() : conn.getErrorStream();
                    if (rawStream != null) {
                        String encoding = conn.getContentEncoding();
                        InputStream decodedStream = (encoding != null && encoding.toLowerCase(Locale.ROOT).contains("gzip"))
                                ? new GZIPInputStream(rawStream)
                                : rawStream;
                        Charset cs = resolveCharset(conn.getContentType());
                        html = new String(readLimitedBytes(decodedStream, MAX_BODY_BYTES), cs);
                    }
                    break;
                } finally {
                    conn.disconnect();
                }
            }

            JSONObject parsed = parseHtmlSummary(html);
            JSONArray imageUrls = parsed.optJSONArray("imageUrls");
            if (imageUrls == null) imageUrls = extractImageUrls(html);
            JSONArray videoUrls = parsed.optJSONArray("videoUrls");
            if (videoUrls == null) videoUrls = new JSONArray();
            boolean isVideoNote = parsed.optBoolean("isVideoNote", false);
            String videoCaptions = parsed.optString("videoCaptions", "");

            boolean httpOk = finalCode >= 200 && finalCode < 400;
            out.put("ok", httpOk);
            out.put("title", parsed.optString("title", ""));
            out.put("description", parsed.optString("description", ""));
            out.put("snippet", parsed.optString("snippet", ""));
            out.put("imageUrls", imageUrls);
            out.put("isVideoNote", isVideoNote);
            out.put("videoUrls", videoUrls);
            out.put("videoCaptions", videoCaptions);

            if (httpOk && isAndroidRuntime()) {
                String storyboardB64 = "";
                for (int i = 0; i < Math.min(2, videoUrls.length()); i++) {
                    String candidateVideo = videoUrls.optString(i, "");
                    if (!candidateVideo.isEmpty()) {
                        storyboardB64 = buildVideoStoryboardJpegB64(candidateVideo, current);
                        if (!storyboardB64.isEmpty()) break;
                    }
                }
                out.put("storyboardJpegB64", storyboardB64);
                if (storyboardB64.isEmpty() && isVideoNote && imageUrls.length() > 0) {
                    out.put("coverJpegB64", fetchCoverJpegB64(imageUrls.optString(0, ""), current));
                }
            }
            if (!httpOk) {
                out.put("error", "http_" + finalCode);
            }
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            } catch (Throwable ignored) {}
        }
        return out;
    }

    static JSONObject parseHtmlSummary(String html) {
        JSONObject res = new JSONObject();
        String safeHtml = html != null ? html : "";
        String title = "";
        String description = "";
        String ogTitle = "";
        String ogDesc = "";
        boolean hasVideoMetaType = false;

        Matcher tm = TITLE_PATTERN.matcher(safeHtml);
        if (tm.find()) {
            title = collapseWhitespace(unescapeHtml(ANY_TAG_PATTERN.matcher(tm.group(1)).replaceAll("")));
        }

        Matcher mm = META_TAG_PATTERN.matcher(safeHtml);
        while (mm.find()) {
            String[] kv = parseMetaKeyAndContent(mm.group(1));
            String key = kv[0];
            String content = kv[1];
            if (content.isEmpty()) continue;
            String cleanVal = collapseWhitespace(unescapeHtml(content));
            if ("description".equals(key) && description.isEmpty()) {
                description = cleanVal;
            } else if (("og:description".equals(key) || "twitter:description".equals(key)) && ogDesc.isEmpty()) {
                ogDesc = cleanVal;
            } else if (("og:title".equals(key) || "twitter:title".equals(key)) && ogTitle.isEmpty()) {
                ogTitle = cleanVal;
            } else if ("og:type".equals(key) && cleanVal.toLowerCase(Locale.ROOT).contains("video")) {
                hasVideoMetaType = true;
            } else if ("twitter:card".equals(key) && "player".equalsIgnoreCase(cleanVal)) {
                hasVideoMetaType = true;
            }
        }

        if (title.isEmpty()) title = ogTitle;
        if (description.isEmpty()) description = ogDesc;
        else if (!ogDesc.isEmpty() && ogDesc.length() > description.length()) description = ogDesc;

        String visible = STRIP_NOISE_TAGS_PATTERN.matcher(safeHtml).replaceAll(" ");
        visible = BLOCK_TAG_PATTERN.matcher(visible).replaceAll("\n");
        visible = ANY_TAG_PATTERN.matcher(visible).replaceAll(" ");
        visible = unescapeHtml(visible);
        visible = normalizeLines(visible);

        StringBuilder snippetSb = new StringBuilder();
        if (!visible.isEmpty()) {
            snippetSb.append(visible);
        }

        Set<String> seen = new LinkedHashSet<>();
        if (!title.isEmpty()) seen.add(title);
        if (!description.isEmpty()) seen.add(description);

        if (snippetSb.length() < 400) {
            Matcher sm = SCRIPT_BLOCK_PATTERN.matcher(safeHtml);
            while (sm.find() && snippetSb.length() < MAX_SNIPPET_CHARS) {
                String scriptBody = sm.group(1);
                if (scriptBody == null || scriptBody.isEmpty()) continue;
                Matcher jm = JSON_READABLE_FIELD_PATTERN.matcher(scriptBody);
                while (jm.find() && snippetSb.length() < MAX_SNIPPET_CHARS) {
                    String decoded = collapseWhitespace(unescapeJsonString(jm.group(1)));
                    if (decoded.length() >= 2 && !decoded.startsWith("http") && seen.add(decoded)
                            && !visible.contains(decoded)) {
                        if (snippetSb.length() > 0) snippetSb.append('\n');
                        snippetSb.append(decoded);
                    }
                }
            }
        }

        JSONArray imageUrls = extractImageUrls(safeHtml);
        JSONArray videoUrls = extractVideoUrlsFromHtml(safeHtml);
        String videoCaptions = extractVideoCaptionsFromHtml(safeHtml);
        boolean isVideoNote = hasVideoMetaType
                || videoUrls.length() > 0
                || safeHtml.contains("\"VideoObject\"")
                || (!videoCaptions.isEmpty() && STRONG_VIDEO_CAPTION_KEY_PATTERN.matcher(safeHtml).find());

        if (!videoCaptions.isEmpty() && snippetSb.length() < MAX_SNIPPET_CHARS) {
            for (String capLine : videoCaptions.split("\\r?\\n")) {
                if (snippetSb.length() >= MAX_SNIPPET_CHARS) break;
                String cleanCap = collapseWhitespace(capLine);
                if (cleanCap.length() >= 2 && seen.add(cleanCap) && !visible.contains(cleanCap)) {
                    if (snippetSb.length() > 0) snippetSb.append('\n');
                    snippetSb.append(cleanCap);
                }
            }
        }

        String snippet = snippetSb.toString().trim();
        if (snippet.length() > MAX_SNIPPET_CHARS) {
            snippet = snippet.substring(0, MAX_SNIPPET_CHARS) + "…";
        }

        try {
            res.put("title", title);
            res.put("description", description);
            res.put("snippet", snippet);
            res.put("imageUrls", imageUrls);
            res.put("isVideoNote", isVideoNote);
            res.put("videoUrls", videoUrls);
            res.put("videoCaptions", videoCaptions);
        } catch (Throwable ignored) {}
        return res;
    }

    /**
     * 从 HTML 的 og:image meta 标签提取最多 8 张去重清洗后的图片 URL。
     */
    public static JSONArray extractImageUrls(String html) {
        JSONArray out = new JSONArray();
        if (html == null || html.isEmpty()) return out;
        Set<String> seen = new LinkedHashSet<>();
        Matcher mm = META_TAG_PATTERN.matcher(html);
        while (mm.find() && seen.size() < 8) {
            String[] kv = parseMetaKeyAndContent(mm.group(1));
            if (!"og:image".equals(kv[0]) || kv[1].isEmpty()) continue;
            String cleanUrl = normalizeExtractedImageUrl(kv[1]);
            if (!cleanUrl.isEmpty() && seen.add(cleanUrl)) {
                out.put(cleanUrl);
            }
        }
        return out;
    }

    /**
     * 纯 JVM 可测试：从 HTML meta、video/source 标签及内联 script JSON 中提取去重清洗后的视频流 URL。
     */
    public static JSONArray extractVideoUrlsFromHtml(String html) {
        JSONArray out = new JSONArray();
        if (html == null || html.isEmpty()) return out;
        Set<String> seen = new LinkedHashSet<>();

        Matcher mm = META_TAG_PATTERN.matcher(html);
        while (mm.find() && seen.size() < MAX_VIDEO_URLS) {
            String[] kv = parseMetaKeyAndContent(mm.group(1));
            String key = kv[0];
            if ("og:video".equals(key)
                    || "og:video:url".equals(key)
                    || "og:video:secure_url".equals(key)
                    || "twitter:player:stream".equals(key)) {
                addCleanVideoUrl(kv[1], seen, false);
            }
        }

        Matcher vm = VIDEO_TAG_PATTERN.matcher(html);
        while (vm.find() && seen.size() < MAX_VIDEO_URLS) {
            String src = findTagAttr(vm.group(1), "src");
            if (!src.isEmpty()) addCleanVideoUrl(src, seen, false);
        }

        Matcher smTag = SOURCE_TAG_PATTERN.matcher(html);
        while (smTag.find() && seen.size() < MAX_VIDEO_URLS) {
            String attrs = smTag.group(1);
            String type = findTagAttr(attrs, "type").toLowerCase(Locale.ROOT);
            String src = findTagAttr(attrs, "src");
            if (src.isEmpty()) continue;
            if (type.startsWith("image/") || type.startsWith("audio/")) continue;
            if (type.contains("video") || type.contains("mpegurl") || type.contains("mp4") || type.isEmpty()) {
                addCleanVideoUrl(src, seen, true);
            }
        }

        Matcher scriptM = SCRIPT_BLOCK_PATTERN.matcher(html);
        while (scriptM.find() && seen.size() < MAX_VIDEO_URLS) {
            String rawScript = scriptM.group(1);
            if (rawScript == null || rawScript.isEmpty()) continue;
            for (String body : expandScriptVariants(rawScript)) {
                extractVideoUrlsFromJsonScript(body, seen);
                if (seen.size() >= MAX_VIDEO_URLS) break;
            }
        }

        for (String url : seen) {
            out.put(url);
        }
        return out;
    }

    /**
     * 纯 JVM 可测试：从 HTML 内联 script JSON 提取视频字幕、OCR、口播转录、章节及简介片段。
     */
    public static String extractVideoCaptionsFromHtml(String html) {
        if (html == null || html.isEmpty()) return "";
        Set<String> seen = new LinkedHashSet<>();
        Matcher scriptM = SCRIPT_BLOCK_PATTERN.matcher(html);
        while (scriptM.find()) {
            String rawScript = scriptM.group(1);
            if (rawScript == null || rawScript.isEmpty()) continue;
            for (String body : expandScriptVariants(rawScript)) {
                boolean isVideoObjectBlock = body.contains("VideoObject");
                Matcher km = CAPTION_JSON_KEY_PATTERN.matcher(body);
                while (km.find()) {
                    String key = km.group(1);
                    if ("description".equals(key) && !isVideoObjectBlock) {
                        continue;
                    }
                    int valIdx = skipWhitespace(body, km.end());
                    if (valIdx >= body.length()) continue;
                    char ch = body.charAt(valIdx);
                    if (ch == '"') {
                        String literal = readJsonStringLiteral(body, valIdx);
                        addCaptionText(literal, seen, true);
                    } else if (ch == '[' || ch == '{') {
                        String slice = readBalancedJsonSlice(body, valIdx, 32768);
                        if (!slice.isEmpty()) {
                            extractCaptionsFromJsonSlice(slice, seen);
                        }
                    }
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        for (String line : seen) {
            if (sb.length() + line.length() + 1 > MAX_SNIPPET_CHARS) break;
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
        }
        return sb.toString();
    }

    static boolean isAndroidRuntime() {
        String vm = System.getProperty("java.vm.name", "");
        String rt = System.getProperty("java.runtime.name", "");
        boolean hasAndroidProp = "Dalvik".equalsIgnoreCase(vm)
                || (rt != null && rt.toLowerCase(Locale.ROOT).contains("android"));
        return hasAndroidProp && android.os.Build.VERSION.SDK_INT > 0;
    }

    /**
     * Android 运行时硬件关键帧故事板：8 秒超时 Future + try/finally 释放 MediaMetadataRetriever，
     * 抽取 4 帧（12%/38%/64%/88% 或 1s/4s/8s/14s 兜底）合成为 2×2 网格 JPEG（最大宽 960px，质量 76）。
     */
    public static String buildVideoStoryboardJpegB64(String videoUrl, String refererUrl) {
        if (!isAndroidRuntime() || videoUrl == null || videoUrl.trim().isEmpty()) {
            return "";
        }
        final String targetUrl = videoUrl.trim();
        final String safeReferer = refererUrl != null ? refererUrl.trim() : "";
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<String> future = executor.submit(new Callable<String>() {
            @Override
            public String call() {
                return extractStoryboardFramesSync(targetUrl, safeReferer);
            }
        });
        try {
            String result = future.get(STORYBOARD_TIMEOUT_SEC, TimeUnit.SECONDS);
            return result != null ? result : "";
        } catch (Throwable ignored) {
            future.cancel(true);
            return "";
        } finally {
            executor.shutdownNow();
        }
    }

    private static String extractStoryboardFramesSync(String videoUrl, String refererUrl) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        Bitmap[] frames = new Bitmap[4];
        Bitmap canvasBmp = null;
        try {
            Map<String, String> headers = new HashMap<>();
            headers.put("User-Agent", GENERIC_ANDROID_UA);
            if (!refererUrl.isEmpty()) {
                headers.put("Referer", refererUrl);
            }
            retriever.setDataSource(videoUrl, headers);

            long durationMs = 0L;
            String durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (durStr != null && !durStr.trim().isEmpty()) {
                try {
                    durationMs = Long.parseLong(durStr.trim());
                } catch (NumberFormatException ignored) {}
            }

            long[] sampleUs;
            if (durationMs > 0L) {
                sampleUs = new long[]{
                        (long) (durationMs * 0.12d) * 1000L,
                        (long) (durationMs * 0.38d) * 1000L,
                        (long) (durationMs * 0.64d) * 1000L,
                        (long) (durationMs * 0.88d) * 1000L
                };
            } else {
                sampleUs = new long[]{1_000_000L, 4_000_000L, 8_000_000L, 14_000_000L};
            }

            Bitmap firstValid = null;
            for (int i = 0; i < 4; i++) {
                if (Thread.currentThread().isInterrupted()) return "";
                Bitmap frame = retriever.getFrameAtTime(sampleUs[i], MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (frame != null && frame.getWidth() > 0 && frame.getHeight() > 0) {
                    frames[i] = frame;
                    if (firstValid == null) firstValid = frame;
                }
            }
            if (firstValid == null) return "";

            int cellW = STORYBOARD_MAX_WIDTH / 2;
            int cellH = Math.max(120, Math.min(854,
                    Math.round((float) cellW * firstValid.getHeight() / Math.max(1, firstValid.getWidth()))));

            canvasBmp = Bitmap.createBitmap(cellW * 2, cellH * 2, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(canvasBmp);
            canvas.drawColor(Color.rgb(18, 18, 18));

            Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            pillPaint.setColor(Color.argb(175, 0, 0, 0));
            Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            textPaint.setColor(Color.WHITE);
            textPaint.setTextSize(22f);
            textPaint.setFakeBoldText(true);
            Paint gridPaint = new Paint();
            gridPaint.setColor(Color.rgb(42, 42, 42));
            gridPaint.setStrokeWidth(2f);

            for (int i = 0; i < 4; i++) {
                int col = i % 2;
                int row = i / 2;
                int left = col * cellW;
                int top = row * cellH;
                Rect dst = new Rect(left, top, left + cellW, top + cellH);

                if (frames[i] != null) {
                    canvas.drawBitmap(frames[i], null, dst, bitmapPaint);
                    frames[i].recycle();
                    frames[i] = null;
                }

                String tsLabel = formatTimestampMs(sampleUs[i] / 1000L);
                float tw = textPaint.measureText(tsLabel);
                float padX = 10f;
                float padY = 6f;
                float pillLeft = left + 12f;
                float pillBottom = top + cellH - 12f;
                float pillTop = pillBottom - 26f - padY;
                RectF pillRect = new RectF(pillLeft, pillTop, pillLeft + tw + padX * 2f, pillBottom);
                canvas.drawRoundRect(pillRect, 6f, 6f, pillPaint);
                canvas.drawText(tsLabel, pillLeft + padX, pillBottom - 8f, textPaint);
            }

            canvas.drawLine(cellW, 0, cellW, cellH * 2f, gridPaint);
            canvas.drawLine(0, cellH, cellW * 2f, cellH, gridPaint);

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            if (!canvasBmp.compress(Bitmap.CompressFormat.JPEG, STORYBOARD_JPEG_QUALITY, baos)) {
                return "";
            }
            return Base64.getEncoder().encodeToString(baos.toByteArray());
        } catch (Throwable ignored) {
            return "";
        } finally {
            for (int i = 0; i < frames.length; i++) {
                if (frames[i] != null && !frames[i].isRecycled()) {
                    frames[i].recycle();
                    frames[i] = null;
                }
            }
            if (canvasBmp != null && !canvasBmp.isRecycled()) {
                canvasBmp.recycle();
            }
            try {
                retriever.release();
            } catch (Throwable ignored) {}
        }
    }

    private static String fetchCoverJpegB64(String imageUrl, String refererUrl) {
        if (!isAndroidRuntime() || imageUrl == null || imageUrl.trim().isEmpty()) {
            return "";
        }
        HttpURLConnection conn = null;
        Bitmap decoded = null;
        Bitmap scaled = null;
        try {
            URL url = new URL(imageUrl.trim());
            String proto = url.getProtocol().toLowerCase(Locale.ROOT);
            if (!"http".equals(proto) && !"https".equals(proto)) return "";

            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", GENERIC_ANDROID_UA);
            if (refererUrl != null && !refererUrl.trim().isEmpty()) {
                conn.setRequestProperty("Referer", refererUrl.trim());
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 400) return "";

            byte[] raw;
            try (InputStream is = conn.getInputStream()) {
                if (is == null) return "";
                raw = readLimitedBytes(is, MAX_COVER_BYTES);
            }
            if (raw.length == 0) return "";
            decoded = BitmapFactory.decodeByteArray(raw, 0, raw.length);
            if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0) return "";

            Bitmap target = decoded;
            if (decoded.getWidth() > STORYBOARD_MAX_WIDTH) {
                int newH = Math.max(1, Math.round((float) STORYBOARD_MAX_WIDTH * decoded.getHeight() / decoded.getWidth()));
                scaled = Bitmap.createScaledBitmap(decoded, STORYBOARD_MAX_WIDTH, newH, true);
                target = scaled;
            }

            int[] qualities = {80, 68, 55, 42};
            for (int q : qualities) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                if (!target.compress(Bitmap.CompressFormat.JPEG, q, baos)) return "";
                byte[] jpeg = baos.toByteArray();
                if (jpeg.length <= MAX_COVER_JPEG_BYTES || q == qualities[qualities.length - 1]) {
                    if (jpeg.length <= MAX_COVER_JPEG_BYTES) {
                        return Base64.getEncoder().encodeToString(jpeg);
                    }
                    return "";
                }
            }
            return "";
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (scaled != null && scaled != decoded && !scaled.isRecycled()) {
                scaled.recycle();
            }
            if (decoded != null && !decoded.isRecycled()) {
                decoded.recycle();
            }
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String formatTimestampMs(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long hours = totalSec / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        if (hours > 0) {
            return String.format(Locale.US, "%02d:%02d:%02d", hours, mins, secs);
        }
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }

    private static String[] parseMetaKeyAndContent(String attrs) {
        String key = "";
        String content = "";
        Matcher am = ATTR_PATTERN.matcher(attrs);
        while (am.find()) {
            String attrName = am.group(1).toLowerCase(Locale.ROOT);
            String attrVal = am.group(2) != null ? am.group(2)
                    : (am.group(3) != null ? am.group(3) : am.group(4));
            if (attrVal == null) attrVal = "";
            if ("name".equals(attrName) || "property".equals(attrName)) {
                key = attrVal.trim().toLowerCase(Locale.ROOT);
            } else if ("content".equals(attrName)) {
                content = attrVal;
            }
        }
        return new String[]{key, content};
    }

    private static String findTagAttr(String attrs, String targetAttr) {
        if (attrs == null || targetAttr == null) return "";
        Matcher am = ATTR_PATTERN.matcher(attrs);
        while (am.find()) {
            String attrName = am.group(1).toLowerCase(Locale.ROOT);
            if (targetAttr.equalsIgnoreCase(attrName)) {
                String attrVal = am.group(2) != null ? am.group(2)
                        : (am.group(3) != null ? am.group(3) : am.group(4));
                return attrVal != null ? attrVal : "";
            }
        }
        return "";
    }

    private static List<String> expandScriptVariants(String rawScript) {
        List<String> variants = new ArrayList<>(2);
        variants.add(rawScript);
        String trimmed = rawScript.trim();
        if (trimmed.contains("%7B") || trimmed.contains("%22") || trimmed.contains("%3A")) {
            try {
                String safePct = trimmed.replaceAll("%(?![0-9a-fA-F]{2})", "%25");
                String decoded = URLDecoder.decode(safePct, "UTF-8");
                if (!decoded.equals(rawScript)) {
                    variants.add(decoded);
                }
            } catch (Throwable ignored) {}
        }
        return variants;
    }

    private static void extractVideoUrlsFromJsonScript(String body, Set<String> seen) {
        Matcher directM = VIDEO_JSON_STRING_FIELD_PATTERN.matcher(body);
        while (directM.find() && seen.size() < MAX_VIDEO_URLS) {
            addCleanVideoUrl(directM.group(1), seen, false);
        }

        Matcher containerM = VIDEO_JSON_CONTAINER_KEY_PATTERN.matcher(body);
        while (containerM.find() && seen.size() < MAX_VIDEO_URLS) {
            int valIdx = skipWhitespace(body, containerM.end());
            if (valIdx >= body.length()) continue;
            char ch = body.charAt(valIdx);
            if (ch == '[' || ch == '{') {
                String slice = readBalancedJsonSlice(body, valIdx, 32768);
                if (slice.isEmpty()) continue;
                Matcher qm = QUOTED_STRING_PATTERN.matcher(slice);
                while (qm.find() && seen.size() < MAX_VIDEO_URLS) {
                    addCleanVideoUrl(qm.group(1), seen, true);
                }
            }
        }
    }

    private static void addCleanVideoUrl(String raw, Set<String> seen, boolean filterOutImages) {
        if (seen.size() >= MAX_VIDEO_URLS) return;
        String cleanUrl = normalizeExtractedVideoUrl(raw);
        if (cleanUrl.isEmpty()) return;
        if (filterOutImages && isLikelyImageOrStaticUrl(cleanUrl)) return;
        seen.add(cleanUrl);
    }

    private static boolean isLikelyImageOrStaticUrl(String url) {
        String low = url.toLowerCase(Locale.ROOT);
        int q = low.indexOf('?');
        String path = q >= 0 ? low.substring(0, q) : low;
        if (path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png")
                || path.endsWith(".webp") || path.endsWith(".gif") || path.endsWith(".svg")
                || path.endsWith(".ico") || path.endsWith(".avif") || path.endsWith(".bmp")
                || path.endsWith(".css") || path.endsWith(".js")) {
            return true;
        }
        return (low.contains("/avatar") || low.contains("headimg"))
                && !path.endsWith(".mp4") && !path.endsWith(".m3u8");
    }

    private static String normalizeExtractedVideoUrl(String raw) {
        if (raw == null) return "";
        String u = raw.trim();
        u = stripWrappingQuotes(u);
        u = unescapeJsonString(u);
        u = unescapeHtml(u).trim();
        u = stripWrappingQuotes(u).trim();
        if (u.isEmpty() || u.matches(".*\\s.*")) return "";
        String lower = u.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return "";
        }
        return u;
    }

    private static int skipWhitespace(String s, int idx) {
        while (idx < s.length() && Character.isWhitespace(s.charAt(idx))) {
            idx++;
        }
        return idx;
    }

    private static String readJsonStringLiteral(String s, int openQuoteIdx) {
        if (openQuoteIdx >= s.length() || s.charAt(openQuoteIdx) != '"') return "";
        StringBuilder sb = new StringBuilder();
        boolean escaped = false;
        for (int i = openQuoteIdx + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (escaped) {
                sb.append('\\').append(c);
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == '"') {
                return sb.toString();
            } else {
                sb.append(c);
            }
        }
        return "";
    }

    private static String readBalancedJsonSlice(String s, int startIdx, int maxLen) {
        if (startIdx >= s.length()) return "";
        char open = s.charAt(startIdx);
        char close = open == '[' ? ']' : (open == '{' ? '}' : '\0');
        if (close == '\0') return "";
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        int limit = Math.min(s.length(), startIdx + maxLen);
        for (int i = startIdx; i < limit; i++) {
            char c = s.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
            } else {
                if (c == '"') {
                    inString = true;
                } else if (c == open) {
                    depth++;
                } else if (c == close) {
                    depth--;
                    if (depth == 0) {
                        return s.substring(startIdx, i + 1);
                    }
                }
            }
        }
        return "";
    }

    private static void extractCaptionsFromJsonSlice(String slice, Set<String> seen) {
        try {
            if (slice.startsWith("[")) {
                collectReadableJsonValues(new JSONArray(slice), seen);
                return;
            } else if (slice.startsWith("{")) {
                collectReadableJsonValues(new JSONObject(slice), seen);
                return;
            }
        } catch (Throwable ignored) {}

        Matcher qm = QUOTED_STRING_PATTERN.matcher(slice);
        while (qm.find()) {
            int afterQuote = skipWhitespace(slice, qm.end());
            if (afterQuote < slice.length() && slice.charAt(afterQuote) == ':') {
                continue; // skip JSON object keys in fallback scan
            }
            addCaptionText(qm.group(1), seen, true);
        }
    }

    private static void collectReadableJsonValues(Object node, Set<String> seen) {
        if (node == null) return;
        if (node instanceof String) {
            addCaptionText((String) node, seen, false);
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectReadableJsonValues(arr.opt(i), seen);
            }
        } else if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object val = obj.opt(k);
                if (val instanceof String) {
                    String kl = k.toLowerCase(Locale.ROOT);
                    if ("text".equals(kl) || "content".equals(kl) || "title".equals(kl)
                            || "desc".equals(kl) || "description".equals(kl) || "caption".equals(kl)
                            || "subtitle".equals(kl) || "transcript".equals(kl) || "ocrtext".equals(kl)
                            || "ocr_text".equals(kl) || "label".equals(kl) || "summary".equals(kl)
                            || "word".equals(kl)) {
                        addCaptionText((String) val, seen, false);
                    }
                } else if (val instanceof JSONArray || val instanceof JSONObject) {
                    collectReadableJsonValues(val, seen);
                }
            }
        }
    }

    private static void addCaptionText(String raw, Set<String> seen, boolean unescapeJson) {
        if (raw == null || raw.isEmpty()) return;
        String decoded = unescapeJson ? unescapeJsonString(raw) : raw;
        String clean = collapseWhitespace(unescapeHtml(decoded));
        if (clean.length() < 2) return;
        String low = clean.toLowerCase(Locale.ROOT);
        if (low.startsWith("http://") || low.startsWith("https://") || low.startsWith("//")) return;
        if (clean.matches("^[0-9.:\\-_/]+$")) return;
        seen.add(clean);
    }

    private static String normalizeExtractedImageUrl(String raw) {
        if (raw == null) return "";
        String u = raw.trim();
        u = stripWrappingQuotes(u);
        u = u.replace("\\u002F", "/").replace("\\u002f", "/").replace("\\/", "/");
        u = unescapeHtml(u).trim();
        u = stripWrappingQuotes(u).trim();
        if (u.isEmpty() || u.matches(".*\\s.*")) return "";
        String lower = u.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return "";
        }
        if (lower.startsWith("http://") && lower.contains("xhscdn.com")) {
            u = "https://" + u.substring("http://".length());
        }
        return u;
    }

    private static String stripWrappingQuotes(String s) {
        if (s == null) return "";
        String out = s.trim();
        while (out.length() >= 2) {
            char first = out.charAt(0);
            char last = out.charAt(out.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                out = out.substring(1, out.length() - 1).trim();
            } else {
                break;
            }
        }
        return out;
    }

    private static Charset resolveCharset(String contentType) {
        if (contentType != null) {
            Matcher m = Pattern.compile("charset\\s*=\\s*([A-Za-z0-9_\\-]+)", Pattern.CASE_INSENSITIVE)
                    .matcher(contentType);
            if (m.find()) {
                try {
                    return Charset.forName(m.group(1).trim());
                } catch (Throwable ignored) {}
            }
        }
        return StandardCharsets.UTF_8;
    }

    private static byte[] readLimitedBytes(InputStream is, int maxBytes) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        int n;
        while (total < maxBytes && (n = is.read(buf, 0, Math.min(buf.length, maxBytes - total))) > 0) {
            baos.write(buf, 0, n);
            total += n;
        }
        return baos.toByteArray();
    }

    private static String unescapeHtml(String s) {
        if (s == null || s.isEmpty()) return "";
        String out = s.replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'");
        Matcher m = NUMERIC_ENTITY_PATTERN.matcher(out);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String tok = m.group(1);
            String repl = m.group(0);
            try {
                int cp = tok.startsWith("x") || tok.startsWith("X")
                        ? Integer.parseInt(tok.substring(1), 16)
                        : Integer.parseInt(tok, 10);
                if (cp > 0 && cp <= 0x10FFFF) {
                    repl = new String(Character.toChars(cp));
                }
            } catch (Throwable ignored) {}
            m.appendReplacement(sb, Matcher.quoteReplacement(repl));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String unescapeJsonString(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char next = s.charAt(i + 1);
                if (next == 'n' || next == 'r') {
                    sb.append(' ');
                    i++;
                    continue;
                } else if (next == 't') {
                    sb.append(' ');
                    i++;
                    continue;
                } else if (next == '"' || next == '\\' || next == '/') {
                    sb.append(next);
                    i++;
                    continue;
                } else if (next == 'u' && i + 5 < s.length()) {
                    try {
                        int cp = Integer.parseInt(s.substring(i + 2, i + 6), 16);
                        sb.append((char) cp);
                        i += 5;
                        continue;
                    } catch (Throwable ignored) {}
                }
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static String collapseWhitespace(String s) {
        return s == null ? "" : s.replaceAll("[\\s\\u00A0]+", " ").trim();
    }

    private static String normalizeLines(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String line : s.split("\\r?\\n")) {
            String clean = collapseWhitespace(line);
            if (clean.length() >= 2) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(clean);
            }
        }
        return sb.toString();
    }
}
