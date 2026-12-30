package com.local.waylith.port;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.json.*;

/** providers v1. The source list is data only. No built-in catalog or executable recipes. */
final class ModSources {
    static final int LIST_LIMIT = 5 * 1024 * 1024;
    final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<String, Entry> packages = new HashMap<>();
    int disabled;
    final List<String> disabledNames=new ArrayList<>();

    static String field(JSONObject obj, String key) throws IOException {
        Object v = obj.opt(key);
        if (v == null || v == JSONObject.NULL) return "";
        if (!(v instanceof String)) throw new IOException("字段应为文本 · " + key);
        return ((String)v).trim();
    }

    private static List<String> strings(JSONObject obj, String key) throws Exception {
        List<String> out = new ArrayList<>();
        if (!obj.has(key)) return out;
        JSONArray array = obj.getJSONArray(key);
        if (array.length() > 500) throw new IOException("列表过长 · " + key);
        for (int i=0; i<array.length(); i++) {
            Object value = array.get(i);
            if (!(value instanceof String)) throw new IOException("列表字段无效 · " + key);
            String s = ((String)value).trim();
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    static URI https(String s) throws IOException {
        try {
            URI u = new URI(s);
            if (s.length() <= 4096 && "https".equalsIgnoreCase(u.getScheme()) && u.getHost()!=null &&
                u.getRawUserInfo()==null && u.getFragment()==null && u.getPort()!=0 && u.getPort()<=65535) return u;
        } catch (URISyntaxException ignored) {}
        throw new IOException("只接受有效的 HTTPS 地址，不能包含账号密码或片段");
    }

    static final class Entry {
        final String category, name, title, description, url, type, ref, subdir, modId, info, search;
        final List<String> authors, tags, depends, versions;
        final boolean git, pinned;
        final Repo repo;
        Entry(String group, JSONObject o) throws Exception {
            category = group;
            name = field(o,"name");
            if (!name.matches("[a-z0-9][a-z0-9-]{0,119}")) throw new IOException("模组目录名无效");
            type = field(o,"type");
            git = "git".equals(type);
            if (!git && !"zip".equals(type)) throw new IOException("仅支持 git 和 zip · " + name);
            url = field(o,"url");
            URI address = https(url);
            repo = git ? new Repo(address) : null;
            ref = field(o,"branch");
            if (ref.length()>256 || ref.contains("\n") || ref.contains("\r") || ref.matches("\\.{1,2}"))
                throw new IOException("分支名无效 · " + name);
            pinned = git && sha(ref);
            subdir = field(o,"subdir");
            if (!subdir.isEmpty()) SourceArchive.path(subdir);
            modId = ModIdentity.key(field(o,"mod_id"));
            authors = strings(o,"authors");
            depends = strings(o,"depends");
            versions = strings(o,"rimworld_versions");
            JSONObject translations = o.optJSONObject("translations");
            JSONObject zh = translations == null ? null : translations.optJSONObject("zh");
            String titleText = localized(o,zh,"display_name");
            title = titleText.isEmpty() ? name : titleText;
            description = localized(o,zh,"description");
            info = localized(o,zh,"info_url");
            tags = strings(o,"tags");
            if (zh!=null) tags.addAll(strings(zh,"tags"));
            search = (name+" "+category+" "+title+" "+modId+" "+authors+" "+tags+" "+description).toLowerCase(Locale.ROOT);
        }
        private String localized(JSONObject o, JSONObject zh, String key) throws IOException {
            String s = zh == null ? "" : field(zh,key);
            return s.isEmpty() ? field(o,key) : s;
        }
        boolean supports17() { return versions.contains("1.7"); }
        boolean matchesTarget(String pkg,String query,String boundEntry) {
            if (name.equals(boundEntry) && query.equals(name)) return true;
            if (!pkg.isEmpty() && !modId.isEmpty()) return pkg.equals(modId);
            return (name+" "+title).toLowerCase(Locale.ROOT).contains(query);
        }
        String fingerprint() throws Exception {
            return hash(new JSONArray(Arrays.asList(type,url,subdir,ref,modId)).toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    ModSources(byte[] bytes) throws Exception {
        if (bytes.length>LIST_LIMIT) throw new IOException("源列表超过 5 MB");
        String raw = new String(bytes,StandardCharsets.UTF_8).trim();
        if (raw.startsWith("\ufeff")) raw = raw.substring(1).trim();
        if (!raw.startsWith("{")) throw new IOException("请选择 providers.json，不能使用网页或 TOML");
        JSONTokener t = new JSONTokener(raw);
        JSONObject root = (JSONObject)t.nextValue();
        if (t.nextClean()!=0 || !Integer.valueOf(1).equals(root.opt("version"))) throw new IOException("仅支持 providers JSON v1");
        JSONObject providers = root.getJSONObject("providers");
        Set<String> names = new HashSet<>();
        for (Iterator<String> groups=providers.keys(); groups.hasNext();) {
            String category = groups.next();
            JSONObject group = providers.getJSONObject(category);
            for (Iterator<String> keys=group.keys(); keys.hasNext();) {
                JSONObject o=group.getJSONObject(keys.next());
                if (names.size()>=5000) throw new IOException("每个列表最多 5000 项");
                if (!names.add(field(o,"name"))) throw new IOException("重复的模组名称 · "+field(o,"name"));
                if (o.has("disabled") && !(o.get("disabled") instanceof Boolean)) throw new IOException("disabled 应为布尔值");
                if (o.optBoolean("disabled")) {
                    disabled++;
                    String title=o.optString("display_name","").trim();
                    String reason=o.optString("disabled_reason","").trim();
                    disabledNames.add((title.isEmpty() ? o.optString("name") : title)+"  ·  "+category+
                        (reason.isEmpty() ? "" : "\n"+reason));
                    continue;
                }
                Entry e=new Entry(category,o);
                entries.put(e.name,e);
                // Ambiguous package IDs must not trigger an arbitrary auto-install.
                if (!e.modId.isEmpty()) packages.put(e.modId,packages.containsKey(e.modId) ? null : e);
            }
        }
        if (entries.isEmpty()) throw new IOException("没有可用的模组条目");
    }

    static final class Plan {
        final LinkedHashSet<Entry> order=new LinkedHashSet<>();
        final Set<String> missing=new LinkedHashSet<>();
    }

    Plan plan(Collection<Entry> selection, Set<String> installed, Set<String> owned) throws IOException {
        Plan result=new Plan();
        Set<Entry> visiting=new HashSet<>();
        for (Entry e:selection) visit(e,installed,owned,visiting,result);
        return result;
    }

    private void visit(Entry e, Set<String> installed, Set<String> owned, Set<Entry> visiting, Plan result) throws IOException {
        if (result.order.contains(e)) return;
        if (visiting.size()>=128 || !visiting.add(e)) throw new IOException("前置循环或层级过深 · "+e.title);
        for (String id:e.depends) {
            String key=ModIdentity.key(id);
            if (installed.contains(key)) continue;
            Entry dep=entries.get(id);
            if (dep==null) dep=packages.get(key);
            if (dep==null) result.missing.add(id);
            else if (!owned.contains(dep.name) && !installed.contains(dep.modId)) visit(dep,installed,owned,visiting,result);
        }
        visiting.remove(e);
        result.order.add(e);
    }

    static boolean sha(String id) { return id.matches("(?i)[0-9a-f]{40}"); }
    static String hash(byte[] bytes) throws Exception { return hex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    static String hex(byte[] bytes) {
        char[] chars="0123456789abcdef".toCharArray();
        StringBuilder out=new StringBuilder(bytes.length*2);
        for (byte b:bytes) out.append(chars[(b>>4)&15]).append(chars[b&15]);
        return out.toString();
    }

    static final class Repo {
        final String host, project, api;
        final boolean gitlab, github;
        Repo(URI u) throws IOException {
            host=u.getHost().toLowerCase(Locale.ROOT);
            github=host.equals("github.com");
            gitlab=host.equals("gitlab.com") || host.equals("gitgud.io");
            if (!github && !gitlab && !host.equals("codeberg.org")) throw new IOException("暂不支持该 Git 站点 · "+host);
            String path=u.getRawPath().replaceFirst("^/","").replaceFirst("/$","").replaceFirst("\\.git$","");
            if (u.getPort()!=-1 || u.getRawQuery()!=null || !path.matches("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)+") ||
                (!gitlab && path.split("/").length!=2) || path.matches("(.*/)?\\.{1,2}(/.*)?"))
                throw new IOException("请填写仓库根地址 · "+host);
            project=path;
            api=github ? "https://api.github.com/repos/"+path :
                "https://"+host+(gitlab ? "/api/v4/projects/"+encode(path) : "/api/v1/repos/"+path);
        }
        private static String encode(String s) throws IOException {
            return URLEncoder.encode(s,"UTF-8").replace("+","%20");
        }
        String commitUrl(String ref) throws IOException {
            return api+(github ? "/commits/" : gitlab ? "/repository/commits/" : "/git/commits/")+encode(ref);
        }
        String archive(String commit) throws IOException {
            if (!sha(commit)) throw new IOException("没有取得有效的提交号");
            if (gitlab) return api+"/repository/archive.zip?sha="+commit;
            if (github) return "https://codeload.github.com/"+project+"/zip/"+commit;
            return "https://"+host+"/"+project+"/archive/"+commit+".zip";
        }
    }
}
