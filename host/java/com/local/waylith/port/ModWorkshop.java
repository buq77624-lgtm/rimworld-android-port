package com.local.waylith.port;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import com.local.waylith.port.LauncherBackend.ModInspectItem;

/** Search hints from About.xml. Never open a URL supplied by a mod. */
final class ModWorkshop {
    private ModWorkshop() {}

    static final class Target {
        final String pkg, name, steamId;

        Target(String pkg, String name, String link) {
            this.pkg = ModIdentity.key(pkg);
            this.name = name == null ? "" : name.trim();
            this.steamId = link == null ? "" : WorkshopCatalog.itemId(link.trim());
        }

        String label() { return name.isEmpty() ? pkg : name; }
        String query() { return steamId.isEmpty() ? label() : steamId; }
    }

    static boolean official(String pkg) {
        return "ludeon.rimworld".equals(pkg) || pkg.startsWith("ludeon.rimworld.");
    }

    static Target mod(ModInspectItem m) {
        if (m.isOfficial || official(ModIdentity.key(m.packageId))) return null;
        Target target = new Target(m.packageId, m.name, m.steamId);
        return target.query().isEmpty() ? null : target;
    }

    // A package can be required by several mods with different amounts of metadata.
    static void merge(Map<String, Target> into, Target t) {
        Target old = into.get(t.pkg);
        if (old == null) into.put(t.pkg, t);
        else if ((old.steamId.isEmpty() && !t.steamId.isEmpty()) || (old.name.isEmpty() && !t.name.isEmpty()))
            into.put(t.pkg, new Target(t.pkg, old.name.isEmpty() ? t.name : old.name,
                old.steamId.isEmpty() ? t.steamId : old.steamId));
    }

    static String installedDependency(String pkg, List<String> alternatives, Map<String, ModInspectItem> local) {
        if (local.containsKey(pkg)) return pkg;
        if (alternatives != null) for (String alt : alternatives)
            if (local.containsKey(alt)) return alt;
        return null;
    }

    static String dependencyLabel(ModInspectItem mod, String pkg, Map<String, ModInspectItem> local, Set<String> enabled) {
        Target hint = mod.dependencyHints.get(pkg);
        String label = hint == null || hint.name.isEmpty() ? pkg : hint.name + " (" + pkg + ")";
        List<String> alternatives = mod.depAlternatives.get(pkg);
        String found = installedDependency(pkg, alternatives, local);
        if (found == null) return label + (official(pkg) ? " · 需导入本体或 DLC" : " · 未安装");
        if (!enabled.contains(found) && alternatives != null) {
            for (String alt : alternatives)
                if (local.containsKey(alt) && enabled.contains(alt)) { found = alt; break; }
        }
        if (!pkg.equals(found)) label += " · 替代项 " + local.get(found).name;
        return label + (enabled.contains(found) ? " · 已启用" : " · 已安装，未启用");
    }

    private static void collect(ModInspectItem m, Map<String, ModInspectItem> local, Map<String, Target> out) {
        if (m == null) return;
        for (String dep : m.dependencies) {
            if (official(dep) || installedDependency(dep, m.depAlternatives.get(dep), local) != null) continue;
            Target t = m.dependencyHints.get(dep);
            merge(out, t == null ? new Target(dep, "", "") : t);
        }
    }

    static List<Target> missingForMod(ModInspectItem m, Map<String, ModInspectItem> local) {
        Map<String, Target> out = new LinkedHashMap<>();
        collect(m, local, out);
        return new ArrayList<>(out.values());
    }

    static List<Target> missingForOrder(List<String> order, Map<String, ModInspectItem> local) {
        Map<String, Target> out = new LinkedHashMap<>();
        for (String id : order) collect(local.get(ModIdentity.key(id)), local, out);
        return new ArrayList<>(out.values());
    }

    static JSONArray encode(Map<String, Target> hints) {
        JSONArray array = new JSONArray();
        for (Target t : hints.values()) array.put(new JSONArray().put(t.pkg).put(t.name).put(t.steamId));
        return array;
    }

    static void decode(JSONArray array, Map<String, Target> hints) throws JSONException {
        if (array == null) return;
        for (int i = 0; i < array.length(); ++i) {
            JSONArray row = array.getJSONArray(i);
            merge(hints, new Target(row.getString(0), row.getString(1), row.getString(2)));
        }
    }
}
