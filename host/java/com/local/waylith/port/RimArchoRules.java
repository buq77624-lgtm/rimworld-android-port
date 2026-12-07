package com.local.waylith.port;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Community sorting rules (RimSort communityRules.json) and log-corpus constraint strength table
 * (ToumanLin/RimArcho internal/order/observed.json).
 * Loaded lazily once from user cache or bundled APK assets/rules/, with atomic online update support.
 */
final class RimArchoRules
{
    static final int TIER_TOP = -1;
    static final int TIER_NORMAL = 0;
    static final int TIER_BOTTOM = 1;

    private static final String COMMUNITY_URL =
        "https://raw.githubusercontent.com/RimSort/Community-Rules-Database/main/communityRules.json";

    static final class ObservedEntry
    {
        String kind;
        String from;
        String to;
        int violated;
        int violatedSrc;
        int kept;
        int keptSrc;
        boolean harmful;
    }

    static final class RulesBundle
    {
        final Map<String, List<String>> loadAfter = new HashMap<String, List<String>>();
        final Map<String, List<String>> loadBefore = new HashMap<String, List<String>>();
        final Map<String, Integer> position = new HashMap<String, Integer>();
        int communityPkgCount;
        long communityTimestamp;
        boolean communityFromUserCache;

        final Map<String, ObservedEntry> harmless = new HashMap<String, ObservedEntry>();
        final Map<String, ObservedEntry> harmful = new HashMap<String, ObservedEntry>();
        int observedHarmlessCount;
        int observedHarmfulCount;

        int positionOf(String normPkg)
        {
            Integer v = position.get(normPkg);
            return v != null ? v : TIER_NORMAL;
        }

        ObservedEntry lookupObserved(String kind, String fromPkg, String toPkg, boolean[] outHarmful)
        {
            String k = obsKey(kind, fromPkg, toPkg);
            ObservedEntry h = harmful.get(k);
            if (h != null)
            {
                if (outHarmful != null && outHarmful.length > 0) outHarmful[0] = true;
                return h;
            }
            ObservedEntry ok = harmless.get(k);
            if (outHarmful != null && outHarmful.length > 0) outHarmful[0] = false;
            return ok;
        }
    }

    private static final Object LOCK = new Object();
    private static volatile RulesBundle cachedBundle;

    static File cachedCommunityRulesFile(Context c)
    {
        File dir = new File(LauncherBackend.extDir(c), "launcher/rules");
        dir.mkdirs();
        return new File(dir, "communityRules.json");
    }

    static void invalidateCache()
    {
        synchronized (LOCK)
        {
            cachedBundle = null;
        }
    }

    static RulesBundle get(Context c)
    {
        RulesBundle b = cachedBundle;
        if (b != null) return b;
        synchronized (LOCK)
        {
            if (cachedBundle != null) return cachedBundle;
            RulesBundle loaded = new RulesBundle();
            if (c != null)
            {
                loadCommunityInto(c, loaded);
                loadObservedInto(c, loaded);
            }
            cachedBundle = loaded;
            return loaded;
        }
    }

    private static void loadCommunityInto(Context c, RulesBundle dst)
    {
        File userFile = cachedCommunityRulesFile(c);
        if (userFile.isFile() && userFile.length() > 1024L)
        {
            String raw = readFileUtf8(userFile);
            if (parseCommunityJson(raw, dst))
            {
                dst.communityFromUserCache = true;
                return;
            }
        }
        String assetRaw = readAssetUtf8(c, "rules/communityRules.json");
        if (!assetRaw.isEmpty())
        {
            parseCommunityJson(assetRaw, dst);
        }
    }

    private static void loadObservedInto(Context c, RulesBundle dst)
    {
        String raw = readAssetUtf8(c, "rules/observed.json");
        if (raw.isEmpty()) return;
        try
        {
            raw = stripBom(raw);
            JSONObject root = new JSONObject(raw);
            parseObservedArray(root.optJSONArray("harmless"), false, dst.harmless);
            parseObservedArray(root.optJSONArray("harmful"), true, dst.harmful);
            dst.observedHarmlessCount = dst.harmless.size();
            dst.observedHarmfulCount = dst.harmful.size();
        }
        catch (Throwable ignored) {}
    }

    private static void parseObservedArray(org.json.JSONArray arr, boolean harmful, Map<String, ObservedEntry> out)
    {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++)
        {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            ObservedEntry e = new ObservedEntry();
            e.kind = o.optString("kind", "");
            e.from = LauncherBackend.normalizePkgId(o.optString("from", ""));
            e.to = LauncherBackend.normalizePkgId(o.optString("to", ""));
            e.violated = o.optInt("violated", 0);
            e.violatedSrc = o.optInt("violatedSrc", 0);
            e.kept = o.optInt("kept", 0);
            e.keptSrc = o.optInt("keptSrc", 0);
            e.harmful = harmful;
            if (!e.kind.isEmpty() && !e.from.isEmpty() && !e.to.isEmpty())
            {
                out.put(obsKey(e.kind, e.from, e.to), e);
            }
        }
    }

    static String obsKey(String kind, String fromPkg, String toPkg)
    {
        return kind + " " + fromPkg + " " + toPkg;
    }

    private static boolean parseCommunityJson(String raw, RulesBundle dst)
    {
        if (raw == null || raw.isEmpty()) return false;
        try
        {
            raw = stripBom(raw);
            JSONObject root = new JSONObject(raw);
            JSONObject rules = root.optJSONObject("rules");
            if (rules == null) return false;

            long ts = 0L;
            String tsStr = root.optString("timestamp", "").trim();
            if (!tsStr.isEmpty())
            {
                try { ts = (long) Double.parseDouble(tsStr); }
                catch (NumberFormatException ignored) {}
            }
            dst.communityTimestamp = ts;

            int pkgs = 0;
            Iterator<String> it = rules.keys();
            while (it.hasNext())
            {
                String pkgRaw = it.next();
                String pkg = LauncherBackend.normalizePkgId(pkgRaw);
                if (pkg.isEmpty()) continue;
                try
                {
                    JSONObject body = rules.optJSONObject(pkgRaw);
                    if (body == null) continue;
                    boolean anyRule = false;
                    List<String> afterList = extractRuleKeyList(body.optJSONObject("loadAfter"));
                    if (!afterList.isEmpty())
                    {
                        dst.loadAfter.put(pkg, afterList);
                        anyRule = true;
                    }
                    List<String> beforeList = extractRuleKeyList(body.optJSONObject("loadBefore"));
                    if (!beforeList.isEmpty())
                    {
                        dst.loadBefore.put(pkg, beforeList);
                        anyRule = true;
                    }
                    boolean top = isFlagTrue(body.optJSONObject("loadTop"));
                    boolean bot = isFlagTrue(body.optJSONObject("loadBottom"));
                    if (top && !bot)
                    {
                        dst.position.put(pkg, TIER_TOP);
                        anyRule = true;
                    }
                    else if (bot && !top)
                    {
                        dst.position.put(pkg, TIER_BOTTOM);
                        anyRule = true;
                    }
                    if (anyRule) pkgs++;
                }
                catch (Throwable ignored)
                {
                    // Skip malformed single record cleanly, just like RimArcho rules.Load()
                }
            }
            dst.communityPkgCount = pkgs;
            return pkgs > 0;
        }
        catch (Throwable ignored)
        {
            return false;
        }
    }

    private static List<String> extractRuleKeyList(JSONObject obj)
    {
        if (obj == null || obj.length() == 0) return Collections.emptyList();
        List<String> out = new ArrayList<String>(obj.length());
        Iterator<String> it = obj.keys();
        while (it.hasNext())
        {
            String k = LauncherBackend.normalizePkgId(it.next());
            if (!k.isEmpty()) out.add(k);
        }
        Collections.sort(out);
        return out;
    }

    private static boolean isFlagTrue(JSONObject flag)
    {
        if (flag == null) return false;
        Object v = flag.opt("value");
        if (v instanceof Boolean) return ((Boolean) v).booleanValue();
        if (v instanceof String) return "true".equalsIgnoreCase(((String) v).trim());
        return false;
    }

    /** Downloads fresh RimSort communityRules.json, validates it, and atomically replaces local cache. */
    static String updateCommunityRulesOnline(Context c)
    {
        HttpURLConnection conn = null;
        try
        {
            URL url = new URL(COMMUNITY_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(25000);
            conn.setRequestProperty("User-Agent", "Port17Launcher/0.7");
            int code = conn.getResponseCode();
            if (code != 200)
            {
                return "更新失败：服务器返回 HTTP " + code;
            }
            String body = readStreamUtf8(conn.getInputStream());
            RulesBundle test = new RulesBundle();
            if (!parseCommunityJson(body, test) || test.communityPkgCount < 100)
            {
                return "更新失败：下载的规则格式异常，已保留现有规则库";
            }
            File dst = cachedCommunityRulesFile(c);
            File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp");
            if (!LauncherBackend.writeUtf8(tmp, body))
            {
                return "更新失败：写入本地缓存失败";
            }
            if (!tmp.renameTo(dst))
            {
                LauncherBackend.writeUtf8(dst, body);
                tmp.delete();
            }
            invalidateCache();
            get(c);
            return "社区规则已更新：共 " + test.communityPkgCount + " 个模组规则";
        }
        catch (Throwable e)
        {
            return "更新失败：" + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
        finally
        {
            if (conn != null) conn.disconnect();
        }
    }

    private static String stripBom(String s)
    {
        return (s != null && !s.isEmpty() && s.charAt(0) == '\uFEFF') ? s.substring(1) : s;
    }

    private static String readAssetUtf8(Context c, String assetPath)
    {
        try
        {
            InputStream in = c.getAssets().open(assetPath);
            try { return readStreamUtf8(in); }
            finally { in.close(); }
        }
        catch (IOException e)
        {
            return "";
        }
    }

    private static String readFileUtf8(File f)
    {
        try
        {
            FileInputStream in = new FileInputStream(f);
            try { return readStreamUtf8(in); }
            finally { in.close(); }
        }
        catch (IOException e)
        {
            return "";
        }
    }

    private static String readStreamUtf8(InputStream in) throws IOException
    {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return new String(out.toByteArray(), "UTF-8");
    }
}
