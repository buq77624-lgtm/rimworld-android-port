package com.local.waylith.port;

import android.content.Context;
import java.io.*;
import java.util.UUID;
import org.json.JSONObject;

/** A choice overrides, but never fabricates, the version receipt supplied by an installer. */
final class ModBinding {
    static final String CHOICE = ".rg-update.json";
    static final String SOURCE = ".rg-source.json";
    static final String STEAM = ".workshop";

    private static String small(File f) throws IOException {
        if (!f.isFile() || f.length()>65536) throw new IOException("来源记录不可读");
        return new String(java.nio.file.Files.readAllBytes(f.toPath()),java.nio.charset.StandardCharsets.UTF_8);
    }

    static JSONObject read(File dir) {
        try {
            File choice = new File(dir,CHOICE);
            if (choice.exists()) {
                JSONObject o=new JSONObject(small(choice));
                if (!dir.getName().equals(o.getString("folder")) || !ModIdentity.matches(dir,o.getString("packageId")))
                    throw new IOException();
                return o;
            }
            File source = new File(dir,SOURCE), steam = new File(dir,STEAM);
            if (source.exists()) {
                JSONObject o=new JSONObject(small(source));
                if (steam.exists() || !dir.getName().equals(o.optString("folder",o.getString("name"))) ||
                    !ModIdentity.matches(dir,o.getString("packageId"))) throw new IOException();
                return o.put("kind","source");
            }
            if (steam.exists()) {
                String[] parts=small(steam).split("\\r?\\n");
                if (parts.length<3 || !WorkshopCatalog.ID.matcher(parts[0]).matches() ||
                    !parts[1].matches("[0-9]+") || !parts[2].matches("[0-9]+")) throw new IOException();
                return new JSONObject().put("kind","steam").put("steamId",parts[0]);
            }
        } catch (Exception ex) {
            try { return new JSONObject().put("kind","invalid"); } catch (Exception ignored) {}
        }
        return new JSONObject();
    }

    static String label(JSONObject o) {
        String kind=o.optString("kind"), suffix=o.optBoolean("pending") ? " · 版本未知" : "";
        if ("steam".equals(kind)) return "Steam " + o.optString("steamId") + suffix;
        if ("source".equals(kind)) return "模组源 · " + o.optString("name") + suffix;
        return "invalid".equals(kind) ? "记录异常 · 请重新绑定" : "本地管理";
    }

    static JSONObject source(ModSources.Entry e,String list) throws Exception {
        return new JSONObject().put("kind","source").put("listId",list).put("name",e.name)
            .put("url",e.url).put("type",e.type).put("subdir",e.subdir).put("ref",e.ref)
            .put("modId",e.modId);
    }

    static void choose(Context c,File dir,String pkg,String version,JSONObject next) throws Exception {
        try (GameFiles lock=new GameFiles(c)) {
            String id=ModIdentity.key(pkg);
            File mods=LauncherBackend.modsDir(c);
            if (!LaunchProfile.historyContext(c).equals(version) ||
                new File(LauncherBackend.versionsDir(c),".switch-pending").exists())
                throw new IOException("游戏版本已变化，请重新打开详情");
            if (ModWorkshop.official(id) || dir.getName().startsWith(".") ||
                !mods.getCanonicalFile().equals(dir.getCanonicalFile().getParentFile()) ||
                !dir.getCanonicalFile().equals(new File(mods.getCanonicalFile(),dir.getName())) || !ModIdentity.matches(dir,id))
                throw new IOException("本地模组信息已变化或缺少有效的 packageId");
            String kind=next.getString("kind");
            if ("steam".equals(kind)) {
                String steam=next.getString("steamId");
                if (!WorkshopCatalog.ID.matcher(steam).matches() || new java.math.BigInteger(steam).bitLength()>64)
                    throw new IOException("无效的工坊 ID");
            } else if ("source".equals(kind)) {
                if (!next.optString("modId").isEmpty() && !id.equals(next.optString("modId")))
                    throw new IOException("条目的 packageId 与本地不符");
            } else if (!"local".equals(kind)) throw new IOException("未知来源");
            if (!"local".equals(kind)) {
                File[] dirs=mods.listFiles();
                if (dirs==null) throw new IOException("无法核对模组目录");
                for (File other:dirs) {
                    if (other.equals(dir) || !other.isDirectory() || other.getName().startsWith(".")) continue;
                    if (ModIdentity.matches(other,id)) throw new IOException("存在重复的 packageId · "+other.getName());
                    JSONObject record=read(other);
                    if (kind.equals(record.optString("kind")) && ("steam".equals(kind)
                        ? next.getString("steamId").equals(record.optString("steamId"))
                        : next.getString("listId").equals(record.optString("listId")) &&
                          next.getString("name").equals(record.optString("name"))))
                        throw new IOException("此条目已绑定到 "+other.getName());
                }
            }
            next.put("packageId",id).put("folder",dir.getName()).put("pending",!"local".equals(kind))
                .put("nonce",UUID.randomUUID().toString()).put("installedAt",System.currentTimeMillis());
            if (!LauncherBackend.writeUtf8Atomic(new File(dir,CHOICE),next.toString()))
                throw new IOException("保存更新来源失败");
        }
    }
}
