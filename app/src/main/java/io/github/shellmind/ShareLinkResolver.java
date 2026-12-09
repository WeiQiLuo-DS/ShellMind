package io.github.shellmind;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * 分享短链与网页内容纯 HTTP 解析器 (ShareLinkResolver v2.7)：
 * 无需启动第三方 App 抢屏，直接跟随短链重定向并提取网页标题、描述及正文/内嵌 JSON 摘要。
 */
public class ShareLinkResolver {

    private static final String GENERIC_ANDROID_UA =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";

    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int READ_TIMEOUT_MS = 6000;
    private static final int MAX_REDIRECT_HOPS = 6;
    private static final int MAX_BODY_BYTES = 512 * 1024;
    private static final int MAX_SNIPPET_CHARS = 2400;

    private static final Pattern URL_PATTERN = Pattern.compile("https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]+");
    private static final String TRAILING_PUNCTUATION = "，。！？）】~,.!?;:'\"》」』、…";

    private static final Pattern TITLE_PATTERN = Pattern.compile(
            "<title\\b[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern META_TAG_PATTERN = Pattern.compile(
            "<meta\\b([^>]*)>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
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
     * 解析短链重定向并提取网页标题、描述与清洗后的可见/内嵌文本摘要。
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
                        html = readLimitedStream(decodedStream, cs);
                    }
                    break;
                } finally {
                    conn.disconnect();
                }
            }

            JSONObject parsed = parseHtmlSummary(html);
            out.put("ok", finalCode >= 200 && finalCode < 400);
            out.put("title", parsed.optString("title", ""));
            out.put("description", parsed.optString("description", ""));
            out.put("snippet", parsed.optString("snippet", ""));
            out.put("imageUrls", extractImageUrls(html));
            if (finalCode < 200 || finalCode >= 400) {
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

        Matcher tm = TITLE_PATTERN.matcher(safeHtml);
        if (tm.find()) {
            title = collapseWhitespace(unescapeHtml(ANY_TAG_PATTERN.matcher(tm.group(1)).replaceAll("")));
        }

        Matcher mm = META_TAG_PATTERN.matcher(safeHtml);
        while (mm.find()) {
            String attrs = mm.group(1);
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
            if (content.isEmpty()) continue;
            String cleanVal = collapseWhitespace(unescapeHtml(content));
            if ("description".equals(key) && description.isEmpty()) {
                description = cleanVal;
            } else if (("og:description".equals(key) || "twitter:description".equals(key)) && ogDesc.isEmpty()) {
                ogDesc = cleanVal;
            } else if (("og:title".equals(key) || "twitter:title".equals(key)) && ogTitle.isEmpty()) {
                ogTitle = cleanVal;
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

        if (snippetSb.length() < 400) {
            Set<String> seen = new LinkedHashSet<>();
            if (!title.isEmpty()) seen.add(title);
            if (!description.isEmpty()) seen.add(description);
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

        String snippet = snippetSb.toString().trim();
        if (snippet.length() > MAX_SNIPPET_CHARS) {
            snippet = snippet.substring(0, MAX_SNIPPET_CHARS) + "…";
        }

        try {
            res.put("title", title);
            res.put("description", description);
            res.put("snippet", snippet);
            res.put("imageUrls", extractImageUrls(safeHtml));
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
            String attrs = mm.group(1);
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
            if (!"og:image".equals(key) || content.isEmpty()) continue;
            String cleanUrl = normalizeExtractedImageUrl(content);
            if (!cleanUrl.isEmpty() && seen.add(cleanUrl)) {
                out.put(cleanUrl);
            }
        }
        return out;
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

    private static String readLimitedStream(InputStream is, Charset cs) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        int n;
        while (total < MAX_BODY_BYTES && (n = is.read(buf, 0, Math.min(buf.length, MAX_BODY_BYTES - total))) > 0) {
            baos.write(buf, 0, n);
            total += n;
        }
        return new String(baos.toByteArray(), cs);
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
