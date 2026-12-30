package com.local.waylith.port;

import java.util.*;
import com.local.waylith.port.LauncherBackend.ModInspectItem;
import com.local.waylith.port.ModWorkshop.Target;

public final class ModWorkshopTest {
    static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    static ModInspectItem mod(String pkg, String... deps) {
        ModInspectItem m = new ModInspectItem();
        m.packageId = pkg;
        m.name = pkg;
        m.dependencies.addAll(Arrays.asList(deps));
        return m;
    }

    public static void main(String[] args) throws Exception {
        ModInspectItem first = mod("First", "brrainz.harmony", "framework", "disabled",
            "ludeon.rimworld", "ludeon.rimworld.royalty", "missing");
        first.depAlternatives.put("framework", Collections.singletonList("other"));
        ModInspectItem second = mod("Second", "brrainz.harmony", "missing");
        ModWorkshop.merge(first.dependencyHints, new Target("Brrainz.Harmony", "Harmony", ""));
        ModWorkshop.merge(second.dependencyHints, new Target("Brrainz.Harmony_steam", "",
            "https://steamcommunity.com/sharedfiles/filedetails/?id=2009463077&l=schinese"));
        ModWorkshop.merge(second.dependencyHints, new Target("missing", "Example", "https://example.org/?id=12345678"));
        org.json.JSONArray encoded = ModWorkshop.encode(second.dependencyHints);
        second.dependencyHints.clear();
        ModWorkshop.decode(encoded, second.dependencyHints);

        Map<String, ModInspectItem> local = LauncherBackend.buildModLookupMap(
            Arrays.asList(first, second, mod("Other_steam"), mod("Disabled")));
        List<Target> one = ModWorkshop.missingForMod(first, local);
        check(one.size() == 2 && one.get(0).query().equals("Harmony") && one.get(1).query().equals("missing"));
        List<Target> all = ModWorkshop.missingForOrder(Arrays.asList("First_steam", "SECOND", "First", "absent"), local);
        check(all.size() == 2 && all.get(0).query().equals("2009463077") && all.get(0).label().equals("Harmony"));
        check(all.get(1).query().equals("Example"));
        check(ModWorkshop.dependencyLabel(first, "framework", local, Collections.singleton("other")).endsWith("已启用"));
        check(ModWorkshop.dependencyLabel(first, "disabled", local, Collections.emptySet()).endsWith("未启用"));
        check(ModWorkshop.dependencyLabel(first, "ludeon.rimworld.royalty", local, Collections.emptySet()).endsWith("DLC"));
        local.put("brrainz.harmony", mod("Brrainz.Harmony"));
        check(ModWorkshop.missingForMod(first,local).size() == 1);
        check(ModWorkshop.mod(mod("Ludeon.RimWorld.Odyssey")) == null);
        first.name = "搜索本地模组";
        check(ModWorkshop.mod(first).query().equals(first.name));
        first.steamId = "2009463077";
        check(ModWorkshop.mod(first).query().equals("2009463077"));
        System.out.println("Mod workshop search OK");
    }
}
