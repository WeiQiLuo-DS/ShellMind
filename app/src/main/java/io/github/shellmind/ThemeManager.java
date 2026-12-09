package io.github.shellmind;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

import org.json.JSONObject;

public class ThemeManager {
    public static final String[] PRESET_NAMES = {
            "暗夜猩红 (Obsidian Crimson)",
            "曜石暗金 (Obsidian Gold)",
            "赛博青 (Cyber Cyan)",
            "深空极简 (DeepSlate)"
    };

    public final String name;
    public final String bg;
    public final String surface;
    public final String card;
    public final String userCard;
    public final String border;
    public final String accent;
    public final int cornerRadiusDp;
    public final float fontScale;

    public ThemeManager(
            String name,
            String bg,
            String surface,
            String card,
            String userCard,
            String border,
            String accent,
            int cornerRadiusDp,
            float fontScale
    ) {
        this.name = name != null && !name.isEmpty() ? name : "Custom";
        this.bg = normalizeHex(bg, "#08090C");
        this.surface = normalizeHex(surface, "#11131A");
        this.card = normalizeHex(card, "#151822");
        this.userCard = normalizeHex(userCard, "#261016");
        this.border = normalizeHex(border, "#282C3A");
        this.accent = normalizeHex(accent, "#FF1E3C");
        this.cornerRadiusDp = Math.max(4, Math.min(24, cornerRadiusDp));
        this.fontScale = Math.max(0.85f, Math.min(1.30f, fontScale));
    }

    public static ThemeManager fromPreset(int preset) {
        if (preset == 1) {
            return new ThemeManager("曜石暗金", "#09090B", "#121216", "#18181E", "#292112", "#2E2A22", "#F59E0B", 12, 1.0f);
        }
        if (preset == 2) {
            return new ThemeManager("赛博青", "#060B12", "#0D1520", "#121E2E", "#0C2938", "#1E3A52", "#00E5FF", 12, 1.0f);
        }
        if (preset == 3) {
            return new ThemeManager("深空极简", "#0F1115", "#171A21", "#1D212B", "#222B45", "#2E3440", "#60A5FA", 14, 1.0f);
        }
        return new ThemeManager("暗夜猩红", "#08090C", "#11131A", "#151822", "#261016", "#282C3A", "#FF1E3C", 12, 1.0f);
    }

    public static ThemeManager load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences("shellmind_cfg", Context.MODE_PRIVATE);
        int preset = sp.getInt("theme_preset", 0);
        if (preset == -1) {
            String raw = sp.getString("theme_json", "");
            if (!raw.isEmpty()) {
                try {
                    return fromJson(new JSONObject(raw), fromPreset(0));
                } catch (Exception ignored) {}
            }
        }
        return fromPreset(preset);
    }

    public static void savePreset(Context ctx, int preset) {
        ThemeManager t = fromPreset(preset);
        ctx.getSharedPreferences("shellmind_cfg", Context.MODE_PRIVATE)
                .edit()
                .putInt("theme_preset", preset)
                .putString("theme_json", t.toJsonString())
                .apply();
    }

    public static ThemeManager applyPatchAndSave(Context ctx, JSONObject patch) {
        ThemeManager base = load(ctx);
        ThemeManager updated = fromJson(patch, base);
        ctx.getSharedPreferences("shellmind_cfg", Context.MODE_PRIVATE)
                .edit()
                .putInt("theme_preset", -1)
                .putString("theme_json", updated.toJsonString())
                .apply();
        return updated;
    }

    private static String optNonNullString(JSONObject obj, String key, String fallback) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return fallback;
        String v = obj.optString(key, "").trim();
        return v.isEmpty() ? fallback : v;
    }

    public static ThemeManager fromJson(JSONObject obj, ThemeManager fallback) {
        if (obj == null) return fallback;
        return new ThemeManager(
                optNonNullString(obj, "name", fallback.name),
                optNonNullString(obj, "bg", fallback.bg),
                optNonNullString(obj, "surface", fallback.surface),
                optNonNullString(obj, "card", fallback.card),
                optNonNullString(obj, "userCard", fallback.userCard),
                optNonNullString(obj, "border", fallback.border),
                optNonNullString(obj, "accent", fallback.accent),
                obj.has("cornerRadiusDp") && !obj.isNull("cornerRadiusDp") ? obj.optInt("cornerRadiusDp", fallback.cornerRadiusDp) : fallback.cornerRadiusDp,
                obj.has("fontScale") && !obj.isNull("fontScale") ? (float) obj.optDouble("fontScale", fallback.fontScale) : fallback.fontScale
        );
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("name", name);
            o.put("bg", bg);
            o.put("surface", surface);
            o.put("card", card);
            o.put("userCard", userCard);
            o.put("border", border);
            o.put("accent", accent);
            o.put("cornerRadiusDp", cornerRadiusDp);
            o.put("fontScale", Math.round(fontScale * 100.0) / 100.0);
        } catch (Exception ignored) {}
        return o;
    }

    public String toJsonString() {
        try {
            return toJson().toString(2);
        } catch (Exception e) {
            return toJson().toString();
        }
    }

    public static int parseColorSafe(String hex, int fallbackColor) {
        try {
            return Color.parseColor(hex);
        } catch (Exception e) {
            return fallbackColor;
        }
    }

    public static String normalizeHex(String raw, String fallback) {
        if (raw == null) return fallback;
        String s = raw.trim();
        if (s.isEmpty()) return fallback;
        if (!s.startsWith("#")) s = "#" + s;
        if (s.matches("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")) {
            return s.toUpperCase(java.util.Locale.ROOT);
        }
        return fallback;
    }
}
