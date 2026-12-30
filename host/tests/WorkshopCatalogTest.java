package com.local.waylith.port;

import java.io.IOException;
import java.nio.file.*;
import org.json.*;

// Run on a JVM with Android's org.json. Optionally pass a real public Steam browse HTML fixture.
public final class WorkshopCatalogTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    public static void main(String[] args) throws Exception {
        check("2009463077".equals(WorkshopCatalog.itemId("2009463077")));
        check("2009463077".equals(WorkshopCatalog.itemId("https://steamcommunity.com/sharedfiles/filedetails/?id=2009463077&l=schinese")));
        check(WorkshopCatalog.itemId("https://unknown.example/?id=2009463077").isEmpty());
        check(WorkshopCatalog.itemId("1.7").isEmpty());
        String url = WorkshopCatalog.browseUrl("汉化 & more",4,7,2,new String[]{"1.7","Translation"});
        check(url.contains("browsesort=textsearch") && url.contains("%E6%B1%89") && url.contains("%26+more"));
        check(url.contains("p=2&") && url.contains("requiredtags%5B%5D=Translation") && !url.contains("&days="));
        check(WorkshopCatalog.browseUrl("",0,7,1,new String[0]).endsWith("&days=7"));

        JSONObject item = new JSONObject().put("publishedfileid","2009463077").put("consumer_appid",294100)
            .put("title","Harmony").put("file_size","5000000000").put("creator","7654321")
            .put("children",new JSONArray().put("123456789").put(new JSONObject().put("publishedfileid","23456789")))
            .put("tags",new JSONArray().put(new JSONObject().put("tag","1.7")));
        JSONArray entries = new JSONArray().put(item).put(item)
            .put(new JSONObject().put("publishedfileid","123456789").put("consumer_appid",400))
            .put(new JSONObject().put("publishedfileid","../bad"));
        JSONObject browse = new JSONObject().put("current_page",1).put("total_pages",2).put("results",entries);
        JSONObject author = new JSONObject().put("public_data",new JSONObject().put("steamid","7654321").put("persona_name","Tester"));
        JSONArray queries = new JSONArray();
        for (JSONObject d : new JSONObject[]{browse, author}) queries.put(new JSONObject().put("state",new JSONObject().put("data",d)));
        JSONObject root = new JSONObject().put("renderContext",new JSONObject().put("queryData",new JSONObject().put("queries",queries).toString()));
        WorkshopCatalog.Page page = WorkshopCatalog.parseHtml("<script id=\"valve-ssr-data\">" + root + "</script>");
        check(page.more && page.items.size() == 1 && page.items.get(0).author.equals("Tester"));
        check(page.items.get(0).tags.equals("1.7") && page.items.get(0).bytes == 5000000000L);
        check(page.items.get(0).children.size() == 2);
        page = WorkshopCatalog.parseHost(new JSONObject().put("items",entries).put("unavailable",3).toString());
        check(!page.more && page.items.size() == 1 && page.unavailable == 3);
        try { WorkshopCatalog.parseHtml("<html>challenge</html>"); throw new AssertionError(); }
        catch (IOException expected) {}
        try { WorkshopCatalog.parseHost("{\"error\":\"offline\"}"); throw new AssertionError(); }
        catch (IOException expected) {}
        if (args.length > 0) {
            page = WorkshopCatalog.parseHtml(new String(Files.readAllBytes(Paths.get(args[0])),"UTF-8"));
            check(page.items.size() == 30 && page.more && page.items.get(0).id.equals("2009463077"));
        }
        System.out.println("Workshop catalog OK");
    }
}
