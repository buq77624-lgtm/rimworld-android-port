package com.local.waylith.port;
import java.nio.file.*;
import java.util.*;
public class SaveOrderTest {
    public static void main(String[] args) throws Exception {
        Path d = Files.createTempDirectory("savecheck");
        Path f = d.resolve("a.rws");
        Path x = Files.createFile(d.resolve("a.xml"));
        Path r = Files.createFile(d.resolve("a (2).rml"));
        try {
            assert SaveOrder.availableName(d.toFile(),d.toFile(),"a").equals("a (3)");
            String xml="<savegame><meta><gameVersion>1.7</gameVersion><modIds><li>A</li><li>B</li></modIds><modNames><li>甲</li><li>乙</li></modNames></meta><game>unfinished";
            Files.write(f,xml.getBytes("UTF-8"));
            assert SaveOrder.compare(f.toFile(),Arrays.asList("a_steam","B")).contains("顺序一致");
            assert SaveOrder.compare(f.toFile(),Arrays.asList("b","a")).contains("顺序不同");
            String diff=SaveOrder.compare(f.toFile(),Arrays.asList("c","a"));
            assert diff.contains("未启用 · 乙") && diff.contains("额外启用 · c") && !diff.contains("顺序不同");
            assert SaveOrder.compare(f.toFile(),Arrays.asList("a","a","b")).contains("重复");
            Files.write(f,"<savegame><meta></meta>".getBytes("UTF-8"));
            try { SaveOrder.compare(f.toFile(),Arrays.asList("a")); throw new AssertionError(); }
            catch(java.io.IOException expected) {}
            System.out.println("PASS save metadata, order, membership, duplicates, empty, name collisions");
        } finally {Files.delete(f);Files.delete(x);Files.delete(r);Files.delete(d);}
    }
}
