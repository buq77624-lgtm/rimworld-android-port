package com.local.waylith.port;

import java.io.File;
import com.local.waylith.port.LauncherHistory.Page;

public final class LauncherHistoryTest {
    private static void expect(LauncherHistory history, Page... expected) {
        for (Page page : expected)
            if (history.back() != page) throw new AssertionError("Expected " + page.pane);
        if (history.back() != null) throw new AssertionError("Unexpected extra return");
    }

    public static void main(String[] args) {
        LauncherHistory h = new LauncherHistory();
        Page mods = new Page(2, "active", null);
        Page tools = new Page(2, "tools", null);
        Page discover = new Page(3, "discover", null);
        Page downloads = new Page(3, "queue", null);
        Page account = new Page(3, "account", null);
        Page root = new Page(5, "browse", new File("Mods"));
        Page folder = new Page(5, "browse", new File("Mods/Test"));
        Page about = new Page(5, "browse", new File("Mods/Test/About"));

        h.visit(mods, new Page(2, "active", null));
        expect(h);
        h.visit(mods, tools);
        h.visit(tools, discover);
        h.visit(discover, downloads);
        h.visit(downloads, mods);
        expect(h);

        Page detail = new Page(2, "active", null);
        detail.detail = "Mods/Test";
        h.visit(detail, discover);
        h.visit(discover, account);
        if (!h.containsTab(3)) throw new AssertionError("Missing discovery");
        expect(h, discover, detail);

        root.filter = "Test";
        root.position = 7;
        h.visit(root, folder);
        h.visit(folder, about);
        h.visit(about, new Page(5, "browse", new File("Mods/Test")));
        expect(h, root);
        if (root.position != 7 || !"Test".equals(root.filter)) throw new AssertionError();

        h.visit(detail, folder);
        h.visit(folder, about);
        h.pause(about);
        h.resume(mods);
        expect(h);
        h.pause(mods);
        h.resume(about);
        expect(h, folder);
        h.visit(discover, downloads);
        h.pause(downloads);
        h.resume(account);
        expect(h);

        for (int i = 0; i < 80; i++)
            h.visit(new Page(5, "dir" + i, null), new Page(5, "dir" + (i + 1), null));
        for (int i = 79; i >= 16; i--)
            if (!("dir" + i).equals(h.back().pane)) throw new AssertionError();
        expect(h);
        System.out.println("LauncherHistoryTest passed");
    }
}
