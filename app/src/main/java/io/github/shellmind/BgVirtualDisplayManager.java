package io.github.shellmind;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 手机隐身后台副屏总控引擎 (BgVirtualDisplayManager v2.6)：
 * 为桌面鲁班（氢外勤子脑）与本地大模型提供统一的 6 项隐身后台原子操作：
 * bg_open / bg_snapshot / bg_act_batch / bg_recipe / bg_handoff_human / bg_close。
 */
public class BgVirtualDisplayManager {

    static String firstNonEmptyArg(JSONObject obj, String... keys) {
        if (obj == null || keys == null) return "";
        for (String key : keys) {
            if (key == null) continue;
            String val = obj.optString(key, "").trim();
            if (!val.isEmpty()) return val;
        }
        return "";
    }

    public static JSONObject executeMobileOp(Context ctx, String op, JSONObject args) {
        JSONObject out = new JSONObject();
        if (ctx == null || op == null) {
            try { out.put("ok", false).put("error", "invalid_args"); } catch (Throwable ignored) {}
            return out;
        }
        Context app = ctx.getApplicationContext();
        JSONObject safeArgs = args != null ? args : new JSONObject();

        try {
            if ("bg_open".equals(op)) {
                int w = safeArgs.optInt("width", 720);
                int h = safeArgs.optInt("height", 1600);
                int dpi = safeArgs.optInt("dpi", 320);
                int displayId = PrivilegeExecutor.ensureBgDisplay(w, h, dpi);
                if (displayId <= 0) {
                    out.put("ok", false);
                    out.put("virtualDisplayReady", false);
                    out.put("diag", PrivilegeExecutor.getBgDisplayDiag());
                    out.put("message", "当前未唤醒 uid=2000 权限共享或系统限制虚拟副屏，请先在「快捷开关」或连无线调试唤醒后再试");
                    return out;
                }

                String pkg = firstNonEmptyArg(safeArgs, "pkg", "package", "packageName");
                String uri = safeArgs.optString("uri", "").trim();
                String launchOut = "";
                PrivilegeExecutor.Mode mode = PrivilegeExecutor.detectBestMode();
                if (!uri.isEmpty() && uri.indexOf('\n') < 0 && uri.indexOf('\r') < 0 && uri.indexOf('\0') < 0) {
                    String pkgFlag = (!pkg.isEmpty() && PrivilegeExecutor.isValidPackageOrComponent(pkg))
                            ? (" -p " + PrivilegeExecutor.shQuote(pkg)) : "";
                    String cmd = "am start --user 0 --display " + displayId + pkgFlag
                            + " -a android.intent.action.VIEW -d " + PrivilegeExecutor.shQuote(uri);
                    launchOut = PrivilegeExecutor.execute(mode, cmd);
                } else if (!pkg.isEmpty() && PrivilegeExecutor.isValidPackageOrComponent(pkg)) {
                    String comp = pkg;
                    if (!pkg.contains("/")) {
                        Intent li = app.getPackageManager().getLaunchIntentForPackage(pkg);
                        if (li != null && li.getComponent() != null) {
                            comp = li.getComponent().flattenToShortString();
                        }
                    }
                    String startArg = comp.contains("/")
                            ? ("-n " + PrivilegeExecutor.shQuote(comp))
                            : ("-p " + PrivilegeExecutor.shQuote(pkg) + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER");
                    String cmd = "am start --user 0 --display " + displayId + " " + startArg;
                    launchOut = PrivilegeExecutor.execute(mode, cmd);
                }
                Thread.sleep(750);
                out.put("ok", !launchOut.contains("Error") && !launchOut.contains("Exception"));
                out.put("virtualDisplayReady", true);
                out.put("displayId", displayId);
                out.put("packageName", pkg);
                out.put("launchOutput", launchOut);
                JSONObject recipe = !pkg.isEmpty() ? AppRecipeVault.getRecipe(app, pkg) : null;
                if (recipe != null) out.put("recipe", recipe);
                return out;
            }

            if ("bg_snapshot".equals(op)) {
                int displayId = safeArgs.optInt("displayId", PrivilegeExecutor.getActiveBgDisplayId());
                if (displayId <= 0) {
                    out.put("ok", false).put("error", "no_active_bg_display");
                    return out;
                }
                final String preferPkg = firstNonEmptyArg(safeArgs, "prefer_pkg", "package", "packageName");
                int maxNodes = safeArgs.optInt("max_nodes", 70);
                boolean includeImage = safeArgs.optBoolean("include_image", false);

                JSONObject tree = PrivilegeSeedManager.withAccessibilityPulse(app, 1000,
                        svc -> svc.dumpDisplaySnapshotJson(displayId, preferPkg, maxNodes));
                String guardState = tree.optString("guardState", "normal");

                out.put("ok", true);
                out.put("displayId", displayId);
                out.put("packageName", tree.optString("package", preferPkg));
                out.put("guardState", guardState);
                if (tree.has("guardReason")) out.put("guardReason", tree.optString("guardReason"));
                out.put("adCandidates", tree.optJSONArray("adCandidates"));
                out.put("uiTree", tree);

                if (includeImage && !"payment_blocked".equals(guardState)) {
                    String b64 = PrivilegeExecutor.captureBgDisplayJpegBase64(1024, 76);
                    if (b64 != null && !b64.isEmpty()) {
                        out.put("screenshotJpegB64", b64);
                    }
                }
                return out;
            }

            if ("bg_act_batch".equals(op)) {
                int displayId = safeArgs.optInt("displayId", PrivilegeExecutor.getActiveBgDisplayId());
                if (displayId <= 0) {
                    out.put("ok", false).put("error", "no_active_bg_display");
                    return out;
                }
                final String preferPkg = firstNonEmptyArg(safeArgs, "prefer_pkg", "package", "packageName");
                JSONArray steps = safeArgs.optJSONArray("steps");
                if (steps == null) {
                    steps = new JSONArray(safeArgs.optString("steps_json", "[]"));
                }

                final JSONArray finalSteps = steps;
                PrivilegeExecutor.Mode mode = PrivilegeExecutor.detectBestMode();
                JSONObject actResult = PrivilegeSeedManager.withAccessibilityPulse(app, 1100, svc -> {
                    JSONObject res = new JSONObject();
                    JSONObject pre = svc.dumpDisplaySnapshotJson(displayId, preferPkg, 12);
                    String guard = pre.optString("guardState", "normal");
                    if (!"normal".equals(guard)) {
                        res.put("ok", false);
                        res.put("guardState", guard);
                        res.put("guardReason", pre.optString("guardReason", "安全状态拦截"));
                        res.put("message", "payment_blocked".equals(guard)
                                ? "检测到支付/密码界面，已物理冻结点击"
                                : "检测到滑块或登录验证，请先调用 bg_handoff_human 请机主顺手处理");
                        return res;
                    }

                    StringBuilder log = new StringBuilder();
                    int limit = Math.min(8, finalSteps.length());
                    for (int i = 0; i < limit; i++) {
                        JSONObject st = finalSteps.optJSONObject(i);
                        if (st == null) continue;
                        String actOp = st.optString("op", "");
                        boolean stepOk = false;

                        JSONObject midGuardCheck = svc.dumpDisplaySnapshotJson(displayId, preferPkg, 6);
                        String midGuard = midGuardCheck.optString("guardState", "normal");
                        if (!"normal".equals(midGuard)) {
                            res.put("ok", false);
                            res.put("guardState", midGuard);
                            res.put("guardReason", midGuardCheck.optString("guardReason"));
                            res.put("log", log.toString());
                            return res;
                        }

                        if ("click_text".equals(actOp)) {
                            stepOk = svc.clickNodeByTextOnDisplay(displayId, st.optString("target"));
                        } else if ("tap_xy".equals(actOp) || "click_xy".equals(actOp)) {
                            int x = st.optInt("x", -1);
                            int y = st.optInt("y", -1);
                            if (x >= 0 && y >= 0) {
                                String r = PrivilegeExecutor.execute(mode, "input -d " + displayId + " tap " + x + " " + y);
                                stepOk = !r.contains("失败") && !r.contains("Error");
                            }
                        } else if ("swipe".equals(actOp)) {
                            int x1 = st.optInt("x1", 360), y1 = st.optInt("y1", 1100);
                            int x2 = st.optInt("x2", 360), y2 = st.optInt("y2", 420);
                            int ms = Math.min(1800, Math.max(120, st.optInt("ms", 320)));
                            String r = PrivilegeExecutor.execute(mode,
                                    "input -d " + displayId + " swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + ms);
                            stepOk = !r.contains("失败") && !r.contains("Error");
                        } else if ("set_text".equals(actOp) || "paste_text".equals(actOp)) {
                            stepOk = svc.inputTextOnDisplay(displayId, st.optString("text", st.optString("target", "")));
                        } else if ("back".equals(actOp)) {
                            String r = PrivilegeExecutor.execute(mode, "input -d " + displayId + " keyevent 4");
                            stepOk = !r.contains("失败") && !r.contains("Error");
                        } else if ("wait".equals(actOp)) {
                            Thread.sleep(Math.min(3000, Math.max(100, st.optInt("ms", 450))));
                            stepOk = true;
                        }
                        log.append("Step ").append(i + 1).append(" [").append(actOp).append("]: ")
                                .append(stepOk ? "OK" : "MISS").append('\n');
                        Thread.sleep(240);
                    }
                    res.put("ok", true);
                    res.put("displayId", displayId);
                    res.put("guardState", "normal");
                    res.put("log", log.toString());
                    return res;
                });
                return actResult;
            }

            if ("bg_recipe".equals(op)) {
                String targetPkg = firstNonEmptyArg(safeArgs, "pkg", "package", "packageName", "recipeId");
                String defaultAction = safeArgs.has("recipe") ? "save" : (!targetPkg.isEmpty() ? "get" : "list");
                String action = safeArgs.optString("action", defaultAction);
                if (action.trim().isEmpty()) action = defaultAction;
                if ("save".equalsIgnoreCase(action)) {
                    JSONObject saved = AppRecipeVault.saveRecipe(app, safeArgs.optJSONObject("recipe") != null
                            ? safeArgs.optJSONObject("recipe") : safeArgs);
                    out.put("ok", saved != null);
                    if (saved != null) out.put("recipe", saved);
                } else if ("get".equalsIgnoreCase(action)) {
                    JSONObject found = AppRecipeVault.getRecipe(app, targetPkg);
                    out.put("ok", found != null);
                    if (found != null) out.put("recipe", found);
                } else {
                    out.put("ok", true);
                    out.put("recipes", AppRecipeVault.listRecipesSummary(app));
                }
                return out;
            }

            if ("bg_handoff_human".equals(op)) {
                String pkg = firstNonEmptyArg(safeArgs, "pkg", "package", "packageName");
                String reason = safeArgs.optString("reason", "遇到登录或验证界面，请顺手操作一下").trim();
                if (PrivilegeSeedManager.hasWriteSecureSettings(app)) {
                    PrivilegeSeedManager.putGlobal(app, "enable_freeform_support", "1");
                }
                String launchRes = !pkg.isEmpty()
                        ? ParallelWindowRunner.launchFreeform(app, pkg, "center")
                        : "请直接切到目标应用处理";
                OverlayHudManager.updateStatus(app, "🙋 需您顺手处理", reason);
                out.put("ok", true);
                out.put("handedOff", true);
                out.put("guardState", "captcha_or_login");
                out.put("message", launchRes);
                return out;
            }

            if ("bg_close".equals(op)) {
                PrivilegeExecutor.releaseBgDisplay();
                out.put("ok", true).put("displayId", -1);
                return out;
            }

            out.put("ok", false).put("error", "unsupported_op: " + op);
        } catch (Throwable t) {
            try { out.put("ok", false).put("error", t.getMessage()); } catch (Throwable ignored) {}
        }
        return out;
    }
}
