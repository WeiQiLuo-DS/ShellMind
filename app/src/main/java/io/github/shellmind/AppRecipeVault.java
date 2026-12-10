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
 * 由前端/子智能体调用 bg_recipe 将通用路径沉淀到 files/app-recipes/*.json，后续快速复用直达。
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
            String appName = raw.optString("appName", raw.optString("displayName", pkg)).trim();
            if (appName.isEmpty()) appName = pkg;
            String displayName = raw.optString("displayName", appName).trim();
            if (displayName.isEmpty()) displayName = appName;
            String rawId = raw.optString("recipeId", raw.optString("id", "")).trim();
            String safeId = sanitizeRecipeKey(rawId.isEmpty() ? pkg : rawId);
            if (safeId.isEmpty()) safeId = sanitizeRecipeKey(pkg);

            out.put("id", safeId);
            out.put("recipeId", safeId);
            out.put("pkg", pkg);
            out.put("packageName", pkg);
            out.put("appName", appName);
            out.put("displayName", displayName);

            JSONArray rawAliases = raw.optJSONArray("aliases");
            JSONArray cleanAliases = new JSONArray();
            if (rawAliases != null) {
                for (int i = 0; i < rawAliases.length(); i++) {
                    String a = rawAliases.optString(i, "").trim();
                    if (!a.isEmpty()) cleanAliases.put(a);
                }
            }
            out.put("aliases", cleanAliases);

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
        if (ctx == null) return null;
        return saveRecipe(ensureDir(ctx), raw);
    }

    public static synchronized JSONObject saveRecipe(File dir, JSONObject raw) {
        JSONObject validated = parseAndValidateRecipe(raw);
        if (dir == null || validated == null) return null;
        if (!dir.exists()) dir.mkdirs();
        String key = sanitizeRecipeKey(validated.optString("pkg"));
        if (key.isEmpty()) return null;
        File f = new File(dir, key + ".json");
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(validated.toString(2).getBytes(StandardCharsets.UTF_8));
            return validated;
        } catch (Throwable t) {
            return null;
        }
    }

    public static synchronized JSONObject getRecipe(Context ctx, String pkgOrKey) {
        if (ctx == null) return null;
        return getRecipe(ensureDir(ctx), pkgOrKey);
    }

    private static JSONObject readRecipeFile(File f) {
        if (f == null || !f.exists() || f.length() < 4) return null;
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(f.length(), 65536)];
            int n = fis.read(buf);
            if (n <= 0) return null;
            return new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return null;
        }
    }

    public static synchronized JSONObject getRecipe(File dir, String pkgOrKey) {
        if (dir == null || pkgOrKey == null) return null;
        String trimmed = pkgOrKey.trim();
        if (trimmed.isEmpty()) return null;
        String key = sanitizeRecipeKey(trimmed);
        if (!key.isEmpty()) {
            File f = new File(dir, key + ".json");
            JSONObject direct = parseAndValidateRecipe(readRecipeFile(f));
            if (direct != null) return direct;
        }
        JSONArray all = listRecipesFull(dir);
        for (int i = 0; i < all.length(); i++) {
            JSONObject r = all.optJSONObject(i);
            if (r == null) continue;
            if (matchesRecipeIdentifier(r, trimmed)) {
                return r;
            }
        }
        return null;
    }

    static boolean matchesRecipeIdentifier(JSONObject recipe, String query) {
        if (recipe == null || query == null) return false;
        String q = query.trim();
        if (q.isEmpty()) return false;
        if (q.equalsIgnoreCase(recipe.optString("pkg", ""))
                || q.equalsIgnoreCase(recipe.optString("packageName", ""))
                || q.equalsIgnoreCase(recipe.optString("id", ""))
                || q.equalsIgnoreCase(recipe.optString("recipeId", ""))
                || q.equalsIgnoreCase(recipe.optString("displayName", ""))
                || q.equalsIgnoreCase(recipe.optString("appName", ""))) {
            return true;
        }
        JSONArray aliases = recipe.optJSONArray("aliases");
        if (aliases != null) {
            for (int j = 0; j < aliases.length(); j++) {
                if (q.equalsIgnoreCase(aliases.optString(j, "").trim())) {
                    return true;
                }
            }
        }
        return false;
    }

    public static synchronized JSONArray listRecipesSummary(Context ctx) {
        if (ctx == null) return new JSONArray();
        return listRecipesSummary(ensureDir(ctx));
    }

    public static synchronized JSONArray listRecipesSummary(File dir) {
        JSONArray arr = new JSONArray();
        JSONArray full = listRecipesFull(dir);
        for (int i = 0; i < full.length(); i++) {
            JSONObject r = full.optJSONObject(i);
            if (r == null) continue;
            try {
                JSONObject item = new JSONObject()
                        .put("id", r.optString("id", sanitizeRecipeKey(r.optString("pkg"))))
                        .put("recipeId", r.optString("recipeId", sanitizeRecipeKey(r.optString("pkg"))))
                        .put("pkg", r.optString("pkg"))
                        .put("packageName", r.optString("packageName", r.optString("pkg")))
                        .put("appName", r.optString("appName"))
                        .put("displayName", r.optString("displayName", r.optString("appName")))
                        .put("entryUriTemplate", r.optString("entryUriTemplate"));
                JSONArray aliases = r.optJSONArray("aliases");
                if (aliases != null && aliases.length() > 0) {
                    item.put("aliases", aliases);
                }
                arr.put(item);
            } catch (Throwable ignored) {}
        }
        return arr;
    }

    public static synchronized JSONArray listRecipesFull(Context ctx) {
        if (ctx == null) return new JSONArray();
        return listRecipesFull(ensureDir(ctx));
    }

    public static synchronized JSONArray listRecipesFull(File dir) {
        JSONArray arr = new JSONArray();
        if (dir == null || !dir.exists() || !dir.isDirectory()) return arr;
        File[] files = dir.listFiles();
        if (files == null) return arr;
        java.util.Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File f : files) {
            if (!f.isFile() || !f.getName().endsWith(".json")) continue;
            JSONObject raw = readRecipeFile(f);
            JSONObject normalized = parseAndValidateRecipe(raw);
            if (normalized != null) {
                arr.put(normalized);
            }
        }
        return arr;
    }

    public static synchronized boolean deleteRecipe(Context ctx, String pkg) {
        if (ctx == null) return false;
        return deleteRecipe(ensureDir(ctx), pkg);
    }

    public static synchronized boolean deleteRecipe(File dir, String pkgOrKey) {
        if (dir == null || !dir.exists() || !dir.isDirectory() || pkgOrKey == null) return false;
        String trimmed = pkgOrKey.trim();
        if (trimmed.isEmpty() || trimmed.contains("..")) return false;
        String key = sanitizeRecipeKey(trimmed);
        if (key.isEmpty()) return false;
        File f = new File(dir, key + ".json");
        if (!f.exists()) {
            JSONObject matched = getRecipe(dir, trimmed);
            if (matched != null) {
                String resolvedKey = sanitizeRecipeKey(matched.optString("pkg", ""));
                if (!resolvedKey.isEmpty()) {
                    f = new File(dir, resolvedKey + ".json");
                }
            }
        }
        try {
            File canonicalDir = dir.getCanonicalFile();
            File canonicalFile = f.getCanonicalFile();
            if (!canonicalDir.equals(canonicalFile.getParentFile())) {
                return false;
            }
        } catch (Throwable t) {
            return false;
        }
        return f.exists() && f.isFile() && f.delete();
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
