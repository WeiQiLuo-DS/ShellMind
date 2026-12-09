package io.github.shellmind;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 通用 App 探索经验配方库 (AppRecipeVault · 零特定平台硬编码)：
 * 首次在隐身后台副屏探索跑通某款 App（如过弹窗、打开搜索页、定位关键控件）后，
 * 由主控/氢调用 bg_recipe 将通用路径沉淀到 files/app-recipes/*.json，后续 2 秒复用直达。
 */
public class AppRecipeVault {

    private static final String DIR_NAME = "app-recipes";

    static String sanitizeRecipeKey(String raw) {
        if (raw == null) return "";
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("..")) return "";
        String cleaned = lower
                .replaceAll("[^a-z0-9._-]", "_")
                .replaceAll("_{2,}", "_");
        while (cleaned.startsWith(".") || cleaned.startsWith("_")) {
            cleaned = cleaned.substring(1);
        }
        if (cleaned.isEmpty() || cleaned.contains("..")) return "";
        return cleaned.length() > 80 ? cleaned.substring(0, 80) : cleaned;
    }

    static JSONObject parseAndValidateRecipe(JSONObject raw) {
        if (raw == null) return null;
        String pkg = raw.optString("pkg", raw.optString("package", raw.optString("packageName", ""))).trim();
        if (pkg.isEmpty() || !PrivilegeExecutor.isValidPackageOrComponent(pkg)) {
            return null;
        }
        JSONObject out = new JSONObject();
        try {
            out.put("pkg", pkg);
            out.put("appName", raw.optString("appName", pkg).trim());
            out.put("entryUriTemplate", raw.optString("entryUriTemplate", "").trim());
            JSONArray hints = raw.optJSONArray("dismissHints");
            out.put("dismissHints", hints != null ? hints : new JSONArray());
            out.put("verifiedStepsNote", raw.optString("verifiedStepsNote", "").trim());
            long ts = raw.optLong("updatedAt", 0L);
            out.put("updatedAt", ts > 0 ? ts : System.currentTimeMillis());
        } catch (Throwable t) {
            return null;
        }
        return out;
    }

    private static File ensureDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), DIR_NAME);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static synchronized JSONObject saveRecipe(Context ctx, JSONObject raw) {
        JSONObject validated = parseAndValidateRecipe(raw);
        if (ctx == null || validated == null) return null;
        String key = sanitizeRecipeKey(validated.optString("pkg"));
        if (key.isEmpty()) return null;
        File f = new File(ensureDir(ctx), key + ".json");
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(validated.toString(2).getBytes(StandardCharsets.UTF_8));
            return validated;
        } catch (Throwable t) {
            return null;
        }
    }

    public static synchronized JSONObject getRecipe(Context ctx, String pkgOrKey) {
        if (ctx == null) return null;
        String key = sanitizeRecipeKey(pkgOrKey);
        if (key.isEmpty()) return null;
        File f = new File(ensureDir(ctx), key + ".json");
        if (!f.exists() || f.length() < 4) return null;
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(f.length(), 65536)];
            int n = fis.read(buf);
            if (n <= 0) return null;
            return new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return null;
        }
    }

    public static synchronized JSONArray listRecipesSummary(Context ctx) {
        JSONArray arr = new JSONArray();
        if (ctx == null) return arr;
        File[] files = ensureDir(ctx).listFiles();
        if (files == null) return arr;
        for (File f : files) {
            if (!f.isFile() || !f.getName().endsWith(".json")) continue;
            JSONObject r = getRecipe(ctx, f.getName().replace(".json", ""));
            if (r == null) continue;
            try {
                arr.put(new JSONObject()
                        .put("pkg", r.optString("pkg"))
                        .put("appName", r.optString("appName"))
                        .put("entryUriTemplate", r.optString("entryUriTemplate")));
            } catch (Throwable ignored) {}
        }
        return arr;
    }

    public static String renderEntryUri(String template, String query) {
        if (template == null) return "";
        String cleanTpl = template.trim();
        if (cleanTpl.isEmpty()) return "";
        String q = query != null ? query.trim() : "";
        String encoded = "";
        if (!q.isEmpty()) {
            try {
                encoded = java.net.URLEncoder.encode(q, "UTF-8").replace("+", "%20");
            } catch (Throwable ignored) {
                encoded = q;
            }
        }
        return cleanTpl.replace("{query}", encoded).replace("%s", encoded).trim();
    }
}
