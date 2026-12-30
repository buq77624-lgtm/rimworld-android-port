package com.local.waylith.port;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;

// Steam Community's public page and our SteamKit host return the same small set of fields.
// This class has no Activity or Android dependencies, so real response fixtures work on a JVM.
final class WorkshopCatalog {
    static final int APP = 294100;
    static final String[] SORTS = {"trend", "totaluniquesubscribers", "mostrecent", "lastupdated", "textsearch"};
    static final int[] DAYS = {1, 7, 30, -1};
    static final String[] TAGS = {"", "Mod", "Translation", "Scenario"};
    static final String[] VERSIONS = {"", "1.7", "1.6", "1.5", "1.4"};
    static final Pattern ID = Pattern.compile("[1-9][0-9]{5,19}");
    private static final Pattern LINK = Pattern.compile(
        "(?i)^https?://(?:www\\.)?steamcommunity\\.com/(?:sharedfiles|workshop)/filedetails/?" +
        "\\?(?:[^#]*&)?id=([0-9]+)(?:[&#].*)?$");
    private static final Pattern SSR = Pattern.compile(
        "(?is)<script\\b[^>]*\\bid=[\"']valve-ssr-data[\"'][^>]*>(.*?)</script>");

    static final class Entry {
        String id, title, preview, description, tags, state, author;
        long bytes, updated, subscribers;
        boolean collection;
        final List<String> children = new ArrayList<>();
    }
    static final class Page {
        final List<Entry> items = new ArrayList<>();
        boolean more;
        int unavailable;
    }

    static String itemId(String text) {
        if (ID.matcher(text).matches()) return text;
        Matcher m = LINK.matcher(text);
        return m.matches() && ID.matcher(m.group(1)).matches() ? m.group(1) : "";
    }

    static String browseUrl(String text, int sort, int days, int page, String[] tags) throws IOException {
        String order = SORTS[sort];
        StringBuilder url = new StringBuilder("https://steamcommunity.com/workshop/browse/?appid=294100&l=schinese")
            .append("&section=readytouseitems&childpublishedfileid=0&numperpage=30&p=").append(page)
            .append("&browsesort=").append(order).append("&actualsort=").append(order)
            .append("&searchtext=").append(URLEncoder.encode(text, "UTF-8"));
        if (sort == 0) url.append("&days=").append(days);
        for (String tag : tags) if (!tag.isEmpty()) url.append("&requiredtags%5B%5D=").append(URLEncoder.encode(tag, "UTF-8"));
        return url.toString();
    }

    static Page publicPage(String url, Proxy proxy) throws Exception {
        return parseHtml(request(url, null, proxy));
    }

    static Page publicItem(String id, Proxy proxy) throws Exception {
        if (!ID.matcher(id).matches()) throw new IOException("无效的工坊 ID");
        String raw = request("https://api.steampowered.com/ISteamRemoteStorage/GetPublishedFileDetails/v1/",
            "itemcount=1&appid=294100&publishedfileids%5B0%5D=" + id, proxy);
        JSONArray items = new JSONObject(raw).getJSONObject("response").getJSONArray("publishedfiledetails");
        Page result = parseItems(items, Collections.<String,String>emptyMap());
        if (result.items.isEmpty() || !id.equals(result.items.get(0).id)) throw new IOException("条目不可见或不属于 RimWorld");
        return result;
    }

    private static String request(String address, String post, Proxy proxy) throws IOException {
        URL url = new URL(address);
        HttpURLConnection conn = (HttpURLConnection)(proxy == null ? url.openConnection() : url.openConnection(proxy));
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Mobile Safari/537.36");
            if (post != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                try (OutputStream out = conn.getOutputStream()) { out.write(post.getBytes("UTF-8")); }
            }
            int status = conn.getResponseCode();
            if (status != 200) throw new IOException("Steam 返回 HTTP " + status);
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] block = new byte[16384];
                for (int n; (n = in.read(block)) != -1;) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                    if (out.size() + n > 6 * 1024 * 1024) throw new IOException("工坊页面过大");
                    out.write(block, 0, n);
                }
                return out.toString("UTF-8");
            }
        } finally { conn.disconnect(); }
    }

    static Page parseHtml(String html) throws Exception {
        Matcher match = SSR.matcher(html);
        if (!match.find()) throw new IOException("未识别 Steam 页面，请检查网络或登录后重试");
        JSONObject context = new JSONObject(match.group(1)).getJSONObject("renderContext");
        JSONArray queries = new JSONObject(context.getString("queryData")).getJSONArray("queries");
        Map<String,String> authors = new HashMap<>();
        JSONObject data = null;
        for (int i = 0; i < queries.length(); ++i) {
            JSONObject q = queries.optJSONObject(i);
            if (q == null || q.optJSONObject("state") == null) continue;
            JSONObject d = q.getJSONObject("state").optJSONObject("data");
            if (d == null) continue;
            if (d.has("current_page") && d.has("total_pages") && d.has("results")) data = d;
            JSONObject person = d.optJSONObject("public_data");
            if (person != null) authors.put(person.optString("steamid"), person.optString("persona_name"));
        }
        if (data == null || data.optInt("eresult", 1) != 1) throw new IOException("未取得工坊列表，请重试");
        Page result = parseItems(data.getJSONArray("results"), authors);
        result.more = data.optInt("current_page") < data.optInt("total_pages");
        return result;
    }

    static Page parseHost(String raw) throws Exception {
        JSONObject data = new JSONObject(raw);
        if (data.has("error")) throw new IOException(data.optString("error"));
        Page result = parseItems(data.getJSONArray("items"), Collections.<String,String>emptyMap());
        result.more = data.optBoolean("more");
        result.unavailable = data.optInt("unavailable");
        return result;
    }

    static Page parseItems(JSONArray items, Map<String,String> authors) {
        Page page = new Page();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < items.length(); ++i) {
            JSONObject d = items.optJSONObject(i);
            if (d == null || d.optInt("result", 1) != 1 || d.optInt("consumer_appid", APP) != APP) continue;
            Entry e = new Entry();
            e.id = d.optString("publishedfileid");
            if (!ID.matcher(e.id).matches() || !seen.add(e.id)) continue;
            e.title = d.optString("title", e.id);
            e.author = authors.getOrDefault(d.optString("creator"), "");
            e.collection = d.optInt("file_type") == 2;
            e.state = d.optString("state", "");
            e.preview = d.optString("preview_url");
            if (!e.preview.startsWith("https://")) e.preview = "";
            e.description = d.isNull("short_description") ? d.optString("description", "") : d.optString("short_description");
            if (e.description.length() > 16000) e.description = e.description.substring(0,16000) + "…";
            e.description = e.description.replaceAll("\\[/?[A-Za-z0-9*=_:\\s\"'-]{1,60}\\]", "").trim();
            e.bytes = d.optLong("file_size");
            e.updated = d.optLong("time_updated");
            e.subscribers = d.optLong("subscriptions");
            e.tags = d.optString("tagNames", "");
            JSONArray tags = d.optJSONArray("tags");
            for (int j = 0; tags != null && j < Math.min(20, tags.length()); j++) {
                JSONObject t = tags.optJSONObject(j);
                if (t != null && !t.optString("tag").isEmpty()) e.tags += (e.tags.isEmpty() ? "" : ",") + t.optString("tag");
            }
            JSONArray children = d.optJSONArray("children");
            for (int j = 0; children != null && j < Math.min(500, children.length()); ++j) {
                JSONObject child = children.optJSONObject(j);
                String id = child == null ? children.optString(j) : child.optString("publishedfileid");
                if (ID.matcher(id).matches() && !id.equals(e.id)) e.children.add(id);
            }
            page.items.add(e);
        }
        return page;
    }
}
