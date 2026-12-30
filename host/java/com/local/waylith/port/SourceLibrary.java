package com.local.waylith.port;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import com.local.waylith.port.ModSources.Entry;

/** Worker-thread operations. Each list and its HTTP validators are published in one atomic move. */
final class SourceLibrary {
    private static final String STAMP=ModBinding.SOURCE;
    private final Map<String,File> destinations=new HashMap<>();
    File destination(Entry e) {
        return destinations.getOrDefault(e.name,new File(LauncherBackend.modsDir(app),e.name));
    }
    private static final long TTL=6*60*60*1000L;
    final Context app;
    final File base, lists;
    final Map<String,JSONObject> catalogs=new LinkedHashMap<>();
    final Map<String,JSONObject> owned=new HashMap<>();
    final Map<String,List<ModHistory.Item>> backups=new HashMap<>();
    final Map<String,String> states=new HashMap<>();
    final Set<String> installed=new HashSet<>();
    ModSources source;
    String active="", version="";
    private JSONObject checks;
    SourceLibrary(Context c) {
        app=c.getApplicationContext();
        base=new File(app.getFilesDir(),"mod_sources");
        lists=new File(base,"lists");
    }

    private static void write(File f,String data) throws IOException {
        if (!LauncherBackend.writeUtf8Atomic(f,data)) throw new IOException("无法保存记录，请检查剩余空间");
    }

    static String id(String address) throws Exception {
        return ModSources.hash(address.getBytes(StandardCharsets.UTF_8));
    }

    File listFile(String key) throws IOException {
        if (!key.matches("[a-f0-9]{64}")) throw new IOException("无效的源记录");
        return new File(lists,key+".json");
    }

    String save(String key,String label,String url,SourceNetwork.Result result) throws Exception {
        JSONObject meta=result.metadata().put("label",label).put("url",url);
        String raw;
        if (result.same) {
            JSONObject old=new JSONObject(LauncherBackend.readUtf8(listFile(key)));
            meta=old.getJSONObject("meta").put("checked",System.currentTimeMillis());
            raw=old.getString("raw");
        } else raw=new String(result.bytes,StandardCharsets.UTF_8);
        ModSources parsed=new ModSources(raw.getBytes(StandardCharsets.UTF_8));
        meta.put("count",parsed.entries.size());
        write(listFile(key),new JSONObject().put("meta",meta).put("raw",raw).toString());
        return key;
    }

    void remove(String key) throws Exception {
        if (!listFile(key).delete()) throw new IOException("无法移除列表");
    }

    private File checkFile() { return new File(base,active+".checks"); }
    private static JSONObject stamp(File folder) {
        JSONObject s=ModBinding.read(folder);
        return "source".equals(s.optString("kind")) ? s : null;
    }

    void open(String preferred) throws Exception {
        catalogs.clear(); owned.clear(); backups.clear(); states.clear(); installed.clear(); active=""; source=null;
        destinations.clear();
        File[] files=lists.listFiles((d,n)->n.matches("[a-f0-9]{64}\\.json"));
        if (files==null || files.length==0) return;
        Arrays.sort(files,(a,b)->Long.compare(b.lastModified(),a.lastModified()));
        for (File f:files) {
            String key=f.getName().substring(0,64);
            try {
                JSONObject obj=new JSONObject(LauncherBackend.readUtf8(f));
                catalogs.put(key,obj.getJSONObject("meta"));
                if (active.isEmpty() || key.equals(preferred)) {
                    source=new ModSources(obj.getString("raw").getBytes(StandardCharsets.UTF_8));
                    active=key;
                }
            } catch (Exception ex) { catalogs.remove(key); }
        }
        if (source==null) throw new IOException("源列表不可读，请重新导入");
        version=LaunchProfile.historyContext(app);
        checks=new JSONObject();
        File cache=checkFile();
        if (cache.isFile() && cache.length()<ModSources.LIST_LIMIT) {
            try { checks=new JSONObject(LauncherBackend.readUtf8(cache)); } catch (JSONException ignored) {}
        }
        JSONObject index=new JSONObject();
        for (File root:Arrays.asList(new File(LauncherBackend.gameDir(app),"Data"),LauncherBackend.modsDir(app))) {
            File[] dirs=root.listFiles();
            if (dirs==null) continue;
            for (File dir:dirs) {
                if (!dir.isDirectory() || dir.getName().startsWith(".")) continue;
                try { installed.add(ModIdentity.read(dir).id); } catch (IOException ignored) {}
                if (!root.equals(LauncherBackend.modsDir(app)) ||
                    (!new File(dir,STAMP).exists() && !new File(dir,ModBinding.CHOICE).exists())) continue;
                JSONObject record=stamp(dir);
                if (record==null) continue;
                index.put(dir.getName(),record);
                if (active.equals(record.optString("listId"))) {
                    String key=record.getString("name");
                    if (owned.containsKey(key)) throw new IOException("多个目录绑定了同一条目 · "+key);
                    owned.put(key,record);
                    destinations.put(key,dir);
                    backups.put(key,ModHistory.list(LaunchProfile.previous(app),dir,record.getString("packageId")));
                }
            }
        }
        write(new File(base,"installed.json"),index.toString());
        for (Entry e:source.entries.values()) {
            JSONObject old=owned.get(e.name);
            if (old==null) {
                if (installed.contains(e.modId) || new File(LauncherBackend.modsDir(app),e.name).exists())
                    states.put(e.name,"其他来源");
                continue;
            }
            JSONObject hit=checks.optJSONObject(e.name);
            String state="已安装";
            if (!e.url.equals(old.optString("url")) || !e.type.equals(old.optString("type")) ||
                !e.subdir.equals(old.optString("subdir")) || !e.ref.equals(old.optString("ref"))) state="来源变更";
            else if (!e.modId.isEmpty() && !e.modId.equals(old.optString("packageId"))) state="来源变更";
            else if (old.optBoolean("pending")) state="版本未知";
            else if (e.pinned) state="已锁定";
            else if (hit!=null && cacheKey(e,old).equals(hit.optString("key"))) state=hit.optString("state","已安装");
            states.put(e.name,state);
        }
    }

    private String cacheKey(Entry e,JSONObject old) throws Exception {
        return e.fingerprint()+":"+old.optString("installedAt")+":"+old.optString("sha256");
    }

    String state(Entry e) { return states.containsKey(e.name) ? states.get(e.name) : "未安装"; }

    String updates(SourceNetwork net,boolean force,SourceNetwork.Progress progress) throws Exception {
        List<Entry> jobs=new ArrayList<>();
        for (Entry e:source.entries.values()) {
            if (!owned.containsKey(e.name) || e.pinned || owned.get(e.name).optBoolean("pending") || state(e).equals("来源变更")) continue;
            JSONObject hit=checks.optJSONObject(e.name);
            if (!force && hit!=null && cacheKey(e,owned.get(e.name)).equals(hit.optString("key")) &&
                System.currentTimeMillis()-hit.optLong("time")<TTL) continue;
            jobs.add(e);
        }
        if (jobs.isEmpty()) return force ? "没有需要联网检查的模组" : "";
        ExecutorService workers=Executors.newFixedThreadPool(2);
        int failed=0, changed=0, done=0;
        try {
            Map<Entry,Future<String>> work=new LinkedHashMap<>();
            for (Entry e:jobs) {
                JSONObject old=owned.get(e.name);
                work.put(e,workers.submit(()->{
                    net.check();
                    if (e.git) return net.commit(e).equals(old.getString("commit")) ? "已是最新" : "可更新";
                    return SourceNetwork.compareZip(old,net.fetch(e.url,old,true,null,0));
                }));
            }
            for (Entry e:jobs) {
                net.check();
                progress.report("检查更新 "+(++done)+"/"+jobs.size()+" · "+e.title);
                String state;
                try { state=work.get(e).get(); }
                catch (ExecutionException ex) { net.check(); state="检查失败 · "+message(ex.getCause()); failed++; }
                if (!force) states.put(e.name,state);
                if (state.equals("可更新")) changed++;
                checks.put(e.name,new JSONObject().put("key",cacheKey(e,owned.get(e.name)))
                    .put("state",state).put("time",System.currentTimeMillis()));
            }
        } finally {
            workers.shutdownNow();
            write(checkFile(),checks.toString());
        }
        return "已检查 "+done+" 项，可更新 "+changed+" 项"+(failed>0 ? "，失败 "+failed+" 项" : "");
    }

    static String message(Throwable t) {
        if (t instanceof CancellationException) return "任务已取消";
        if (t instanceof JSONException) return "JSON 格式或字段有误，请检查列表";
        String s=t.getMessage();
        return s!=null && s.length()<160 && !s.contains("://") ? s : "操作失败，请检查文件与网络";
    }

    private void verifyTarget(Entry e, File dest, String id) throws Exception {
        if (!version.equals(LaunchProfile.historyContext(app))) throw new IOException("游戏版本已变化，请重新打开模组源");
        JSONObject old=owned.get(e.name);
        if (old==null && dest.exists()) throw new IOException("同名目录属于其他来源");
        if (old!=null) {
            JSONObject live=stamp(dest);
            if (live==null || !active.equals(live.optString("listId")) || !e.name.equals(live.optString("name")) ||
                !old.optString("nonce").equals(live.optString("nonce")) || state(e).equals("来源变更") ||
                !old.getString("installedAt").equals(live.optString("installedAt")) || !ModIdentity.matches(dest,id))
                throw new IOException("原模组或 packageId 已变化，已保留旧版");
        }
        for (File root:Arrays.asList(LauncherBackend.modsDir(app),new File(LauncherBackend.gameDir(app),"Data"))) {
            File[] dirs=root.listFiles();
            if (dirs==null) continue;
            for (File dir:dirs)
                if (!dir.equals(dest) && dir.isDirectory() && !dir.getName().startsWith(".") && ModIdentity.matches(dir,id))
                    throw new IOException("其他目录已安装相同 packageId · "+dir.getName());
        }
    }

    void install(Entry e, SourceNetwork net, SourceNetwork.Progress progress) throws Exception {
        net.check();
        File ext=LauncherBackend.extDir(app);
        File stage=Files.createTempDirectory(ext.toPath(),".source-").toFile();
        try {
            String commit=e.git ? net.commit(e) : "";
            String address=e.git ? e.repo.archive(commit) : e.url;
            File zip=new File(stage,"source.zip");
            SourceNetwork.Result download=net.fetch(address,null,false,zip,(int)SourceArchive.MAX_DOWNLOAD);
            progress.report("正在校验 · "+e.title);
            File next=new File(stage,"content"), dest=destination(e);
            String id=SourceArchive.extract(zip,next,e.subdir,net::check);
            if (!e.modId.isEmpty() && !e.modId.equals(id)) throw new IOException("与列表的 packageId 不符 · "+id);
            JSONObject meta=download.metadata().put("name",e.name).put("folder",dest.getName()).put("listId",active).put("type",e.type)
                .put("url",e.url).put("subdir",e.subdir).put("ref",e.ref).put("pinned",e.pinned)
                .put("commit",commit).put("installedAt",System.currentTimeMillis()).put("packageId",id)
                .put("rimworld_versions",new JSONArray(e.versions));
            write(new File(next,STAMP),meta.toString());
            net.check();
            try (GameFiles lock=new GameFiles(app)) {
                verifyTarget(e,dest,id);
                net.check();
                VersionMoves tx=new VersionMoves(ext,LauncherBackend.versionsDir(app));
                tx.begin();
                try {
                    if (dest.exists()) LaunchProfile.archive(tx,app,dest);
                    tx.move(next,dest);
                    tx.finish();
                } catch (Exception ex) { tx.recover(); throw ex; }
                LauncherBackend.invalidateModIndexCache(app);
            }
        } finally {
            if (!new File(LauncherBackend.versionsDir(app),".switch-pending").exists()) LauncherBackend.deleteRecursive(stage);
        }
    }
}
