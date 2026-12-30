package com.local.waylith.port;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

public final class ModSourcesTest {
    interface Trial { void run() throws Exception; }
    static void reject(Trial t) throws Exception {
        try { t.run(); throw new AssertionError("Invalid input accepted"); }
        catch (IOException | JSONException expected) {}
    }
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static JSONObject entry(String name) throws Exception {
        return new JSONObject().put("type","git").put("name",name).put("url","https://github.com/Test/Case.git");
    }
    static ModSources parse(JSONObject group) throws Exception {
        return new ModSources(new JSONObject().put("version",1).put("providers",new JSONObject().put("cat",group))
            .toString().getBytes(StandardCharsets.UTF_8));
    }
    static final String XML="<ModMetaData><packageId>Local.Example</packageId></ModMetaData>";
    static File zip(File root,String... names) throws Exception {
        File out=File.createTempFile("source-",".zip",root);
        try (ZipOutputStream z=new ZipOutputStream(new FileOutputStream(out))) {
            for (String name:names) {
                z.putNextEntry(new ZipEntry(name));
                z.write(XML.getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return out;
    }
    static File dest(File root) { return new File(root,UUID.randomUUID().toString()); }
    static String extract(File root,File zip) throws Exception {
        return SourceArchive.extract(zip,dest(root),"",()->{});
    }
    public static void main(String[] args) throws Exception {
        JSONObject base=entry("base").put("mod_id","Author.Base").put("rimworld_versions",new JSONArray().put("1.7"));
        JSONObject dependent=entry("mod").put("depends",new JSONArray().put("author.base").put("base").put("external"));
        JSONObject group=new JSONObject().put("base",base).put("mod",dependent).put("off",entry("off").put("disabled",true));
        ModSources s=parse(group);
        check(s.disabledNames.size()==1 && s.disabledNames.get(0).contains("off") && !s.entries.containsKey("off"));
        check(s.entries.get("base").matchesTarget("author.base","author.base",null));
        check(!s.entries.get("base").matchesTarget("other.id","base",null));
        check(s.entries.get("mod").matchesTarget("other.id","mod",null));
        check(!new ModSources.Entry("cat",entry("patch").put("description","Uses Harmony")).matchesTarget("brrainz.harmony","harmony",null));
        check(parse(new JSONObject().put("a",entry("enabled").put("disabled",false))).disabledNames.isEmpty());
        check(s.entries.size()==2 && s.disabled==1 && s.entries.get("base").supports17() && !s.entries.get("mod").supports17());
        ModSources.Plan plan=s.plan(Collections.singleton(s.entries.get("mod")),Collections.emptySet(),Collections.emptySet());
        check(plan.order.size()==2 && plan.order.iterator().next().name.equals("base") && plan.missing.equals(Collections.singleton("external")));
        check(s.plan(Collections.singleton(s.entries.get("mod")),Collections.singleton("author.base"),Collections.emptySet()).order.size()==1);
        reject(()->new ModSources("<html>".getBytes()));
        reject(()->new ModSources("{\"version\":2}".getBytes()));
        reject(()->parse(new JSONObject().put("a",new JSONObject())));
        reject(()->parse(new JSONObject().put("a",base).put("b",base)));
        reject(()->parse(new JSONObject().put("a",entry("bad").put("type","exe"))));
        reject(()->parse(new JSONObject().put("a",entry("bad").put("url","http://example.org/a"))));
        reject(()->parse(new JSONObject().put("a",entry("../name"))));
        reject(()->ModSources.https("https://user@example.com/"));
        String sha="0123456789012345678901234567890123456789";
        check(new ModSources.Entry("git",entry("pin").put("branch",sha)).pinned);
        for (String host:new String[]{"github.com","gitlab.com","gitgud.io","codeberg.org"}) {
            ModSources.Repo repo=new ModSources.Repo(ModSources.https("https://"+host+"/Test/Case.git/"));
            check(repo.commitUrl("a/b").endsWith("a%2Fb") && repo.project.equals("Test/Case") && repo.archive(sha).contains(sha));
            if (repo.gitlab) check(repo.api.contains("Test%2FCase"));
        }
        SourceNetwork.Result remote=new SourceNetwork.Result();
        JSONObject old=new JSONObject().put("etag","abc");
        check(SourceNetwork.compareZip(old,remote).startsWith("无法"));
        remote.etag="abc"; check(SourceNetwork.compareZip(old,remote).equals("已是最新"));
        remote.etag="xyz"; check(SourceNetwork.compareZip(old,remote).equals("可更新"));
        File root=Files.createTempDirectory("rg-source").toFile();
        try {
            String about="Folder/About/About.xml";
            File dest=dest(root);
            check(SourceArchive.extract(zip(root,about,"Folder/.workshop","Folder/.port17-prepared","Folder/1.7/Defs/Example.xml"),
                dest,"Folder",()->{}).equals("local.example"));
            check(!new File(dest,".workshop").exists() && !new File(dest,".port17-prepared").exists() && new File(dest,"1.7/Defs/Example.xml").isFile());
            reject(()->extract(root,zip(root)));
            reject(()->extract(root,zip(root,"readme")));
            reject(()->extract(root,zip(root,about,"Second/About/About.xml")));
            reject(()->extract(root,zip(root,about,"Folder/../other")));
            reject(()->extract(root,zip(root,about,"/absolute")));
            reject(()->extract(root,zip(root,about,"C:\\file")));
            File symlink=zip(root,about);
            byte[] data=Files.readAllBytes(symlink.toPath());
            for (int i=0;i<data.length-46;i++) if (data[i]==80 && data[i+1]==75 && data[i+2]==1 && data[i+3]==2) {
                data[i+41]=(byte)0xa0; break;
            }
            Files.write(symlink.toPath(),data);
            reject(()->extract(root,symlink));
            SourceNetwork net=new SourceNetwork(null,msg->{});
            net.cancel();
            try { net.local(new ByteArrayInputStream(data)); throw new AssertionError(); }
            catch (java.util.concurrent.CancellationException expected) {}
        } finally {
            try (java.util.stream.Stream<Path> stream=Files.walk(root.toPath())) {
                for (Path path:(Iterable<Path>)stream.sorted(Comparator.reverseOrder())::iterator) Files.delete(path);
            }
        }
        if (args.length>0) {
            ModSources real=new ModSources(Files.readAllBytes(Paths.get(args[0])));
            System.out.println("Source catalog "+real.entries.size()+" enabled, "+real.disabled+" disabled, "+
                real.entries.values().stream().filter(e->e.supports17()).count()+" for 1.7");
        }
        System.out.println("Source import, dependencies, hosts, validators and archives OK");
    }
}
