package io.github.shellmind;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.net.Uri;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 跨应用无障碍 X 光入口探测引擎 (XRayPortalScanner)：
 * 1. X 光透视已安装应用清单中的静态 `android.app.shortcuts` (`shortcuts.xml`)，提取无需开屏直达的功能入口；
 * 2. 通过 `PackageManager.queryIntentActivities` 探测主流高频应用真实可跳转 URL Scheme；
 * 3. 与 `DeviceAssetCard` + `FastNluEngine` 联动：发现即入卡，首次验证即固化为 <1ms 本地快反射捷径。
 */
public class XRayPortalScanner {

    private static final String[][] COMMON_SCHEME_PROBES = {
            {"alipays://platformapi/startapp?appId=20000056", "支付宝付款码"},
            {"weixin://", "微信主界面"},
            {"taobao://s.taobao.com/?q=test", "淘宝直搜"},
            {"openapp.jdmobile://virtual", "京东传送门"},
            {"imeituan://www.meituan.com/search?q=test", "美团直搜"},
            {"bilibili://search?keyword=test", "哔哩哔哩直搜"},
            {"androidamap://poi?sourceApplication=shellmind&keywords=test&dev=0", "高德地图导航"},
            {"baidumap://map/place/search?query=test", "百度地图直搜"},
            {"snssdk1128://feed", "抖音直达"},
            {"xhsdiscover://search/result?keyword=test", "小红书搜索"},
            {"zhihu://search?q=test", "知乎搜索"},
            {"pinduoduo://com.xunmeng.pinduoduo/", "拼多多直达"},
            {"eleme://home", "饿了么直达"},
            {"orpheus://open", "网易云音乐直达"},
            {"qqmusic://qq.com/ui/myTab", "QQ音乐直达"}
    };

    public static JSONObject scanAllPortalsAndShortcuts(Context ctx) {
        JSONObject res = new JSONObject();
        JSONArray staticShortcuts = new JSONArray();
        JSONArray discoveredSchemes = new JSONArray();

        try {
            PackageManager pm = ctx.getPackageManager();

            // 1. 静态 shortcuts.xml 透视（遍历带桌面启动器入口的已安装应用）
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> launchers = pm.queryIntentActivities(mainIntent, PackageManager.GET_META_DATA);

            Set<String> scannedPkgs = new LinkedHashSet<>();
            if (launchers != null) {
                for (ResolveInfo ri : launchers) {
                    if (ri == null || ri.activityInfo == null) continue;
                    ActivityInfo ai = ri.activityInfo;
                    String pkg = ai.packageName;
                    if (pkg == null || scannedPkgs.contains(pkg) || ctx.getPackageName().equals(pkg)) continue;
                    scannedPkgs.add(pkg);

                    // 优先用户应用与常用系统独立工具，跳过庞大纯系统底层框架以保持秒扫速度
                    boolean isSystem = ai.applicationInfo != null
                            && (ai.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                            && (ai.applicationInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                    if (isSystem && !pkg.contains("android.settings") && !pkg.contains("deskclock")) {
                        continue;
                    }

                    Bundle meta = ai.metaData;
                    if (meta == null) continue;
                    int xmlResId = meta.getInt("android.app.shortcuts", 0);
                    if (xmlResId == 0) continue;

                    String appLabel = ri.loadLabel(pm) != null ? ri.loadLabel(pm).toString().trim() : pkg;
                    extractShortcutsFromXml(pm, pkg, appLabel, xmlResId, staticShortcuts);
                    if (staticShortcuts.length() >= 80) break;
                }
            }

            // 2. 真实可跳转 URL Scheme 探测
            Map<String, JSONObject> schemeMap = new LinkedHashMap<>();
            for (String[] probe : COMMON_SCHEME_PROBES) {
                try {
                    Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(probe[0]));
                    List<ResolveInfo> hits = pm.queryIntentActivities(view, 0);
                    if (hits != null && !hits.isEmpty()) {
                        ResolveInfo top = hits.get(0);
                        String pkg = top.activityInfo != null ? top.activityInfo.packageName : "";
                        String scheme = Uri.parse(probe[0]).getScheme();
                        JSONObject item = new JSONObject()
                                .put("label", probe[1])
                                .put("scheme", scheme != null ? scheme : "")
                                .put("pkg", pkg)
                                .put("probeUri", probe[0]);
                        schemeMap.put(probe[1], item);
                    }
                } catch (Throwable ignored) {}
            }
            for (JSONObject item : schemeMap.values()) {
                discoveredSchemes.put(item);
            }

            res.put("staticShortcuts", staticShortcuts);
            res.put("discoveredSchemes", discoveredSchemes);
        } catch (Throwable ignored) {}
        return res;
    }

    private static void extractShortcutsFromXml(
            PackageManager pm,
            String pkg,
            String appLabel,
            int xmlResId,
            JSONArray out
    ) {
        XmlResourceParser parser = null;
        try {
            Resources res = pm.getResourcesForApplication(pkg);
            parser = res.getXml(xmlResId);

            String currentId = "";
            String currentLabel = "";
            String intentAction = "";
            String targetPkg = "";
            String targetCls = "";
            String intentData = "";
            boolean enabled = true;
            boolean inShortcut = false;

            int eventType = parser.getEventType();
            while (eventType != XmlPullParser.END_DOCUMENT) {
                String tag = parser.getName();
                if (eventType == XmlPullParser.START_TAG) {
                    if ("shortcut".equals(tag)) {
                        inShortcut = true;
                        currentId = attr(parser, res, "shortcutId");
                        currentLabel = attr(parser, res, "shortcutShortLabel");
                        if (currentLabel.isEmpty()) {
                            currentLabel = attr(parser, res, "shortcutLongLabel");
                        }
                        String enStr = attrRaw(parser, "enabled");
                        enabled = enStr.isEmpty() || !"false".equalsIgnoreCase(enStr);
                        intentAction = "";
                        targetPkg = "";
                        targetCls = "";
                        intentData = "";
                    } else if (inShortcut && "intent".equals(tag)) {
                        String act = attr(parser, res, "action");
                        if (!act.isEmpty()) intentAction = act;
                        String tp = attr(parser, res, "targetPackage");
                        if (!tp.isEmpty()) targetPkg = tp;
                        String tc = attr(parser, res, "targetClass");
                        if (!tc.isEmpty()) targetCls = tc;
                        String d = attr(parser, res, "data");
                        if (!d.isEmpty()) intentData = d;
                    }
                } else if (eventType == XmlPullParser.END_TAG && "shortcut".equals(tag)) {
                    if (inShortcut && enabled && !currentLabel.isEmpty()
                            && (!targetCls.isEmpty() || !intentData.isEmpty())) {
                        String spec;
                        if (!intentData.isEmpty()) {
                            spec = intentData;
                        } else {
                            String usePkg = targetPkg.isEmpty() ? pkg : targetPkg;
                            String fullCls = targetCls.startsWith(".") ? (usePkg + targetCls) : targetCls;
                            spec = "comp:" + usePkg + "/" + fullCls
                                    + (intentAction.isEmpty() ? "" : "|act:" + intentAction);
                        }
                        out.put(new JSONObject()
                                .put("appLabel", appLabel)
                                .put("pkg", pkg)
                                .put("shortcutId", currentId)
                                .put("label", currentLabel)
                                .put("actionSpec", spec));
                    }
                    inShortcut = false;
                }
                eventType = parser.next();
            }
        } catch (Throwable ignored) {
        } finally {
            if (parser != null) {
                try { parser.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static String attr(XmlResourceParser parser, Resources res, String name) {
        for (int i = 0; i < parser.getAttributeCount(); i++) {
            if (name.equals(parser.getAttributeName(i))) {
                int resId = parser.getAttributeResourceValue(i, 0);
                if (resId != 0) {
                    try {
                        return res.getString(resId).trim();
                    } catch (Throwable ignored) {}
                }
                String v = parser.getAttributeValue(i);
                return v != null ? v.trim() : "";
            }
        }
        return "";
    }

    private static String attrRaw(XmlResourceParser parser, String name) {
        for (int i = 0; i < parser.getAttributeCount(); i++) {
            if (name.equals(parser.getAttributeName(i))) {
                String v = parser.getAttributeValue(i);
                return v != null ? v.trim() : "";
            }
        }
        return "";
    }

    public static boolean launchActionSpec(Context ctx, String actionSpec) {
        if (ctx == null || actionSpec == null || actionSpec.trim().isEmpty()) return false;
        String spec = actionSpec.trim();
        try {
            if (spec.startsWith("comp:")) {
                String compPart = spec.substring(5);
                String action = Intent.ACTION_VIEW;
                int sep = compPart.indexOf("|act:");
                if (sep > 0) {
                    action = compPart.substring(sep + 5).trim();
                    compPart = compPart.substring(0, sep).trim();
                }
                ComponentName cn = ComponentName.unflattenFromString(compPart);
                if (cn != null) {
                    Intent i = new Intent(action);
                    i.setComponent(cn);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    return true;
                }
            }
            if (spec.startsWith("pkg:")) {
                String pkg = spec.substring(4).trim();
                Intent li = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (li != null) {
                    li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(li);
                    return true;
                }
            }
            if (spec.startsWith("intent:")) {
                Intent parsed = Intent.parseUri(spec, Intent.URI_INTENT_SCHEME);
                ComponentName targetComp = parsed.getComponent();
                if (targetComp != null && "io.github.shellmind".equals(targetComp.getPackageName())) {
                    try {
                        android.content.pm.ActivityInfo ai = ctx.getPackageManager().getActivityInfo(targetComp, 0);
                        if (ai == null || !ai.exported) {
                            return false;
                        }
                    } catch (Throwable ignored) {
                        return false;
                    }
                }
                parsed.setSelector(null);
                int strip = Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;
                parsed.setFlags((parsed.getFlags() & ~strip) | Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(parsed);
                return true;
            }
            if (spec.contains("://")) {
                Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(spec));
                view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(view);
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }
}
