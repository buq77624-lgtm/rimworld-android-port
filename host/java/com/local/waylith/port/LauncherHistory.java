package com.local.waylith.port;

import java.io.File;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Objects;

/** Navigation within a dock destination. Never retain views, dialogs or whole mod indexes. */
final class LauncherHistory {
    static final class Page {
        final int tab;
        final String pane;
        final File dir;
        String filter = "";
        int position;
        String detail;

        Page(int tab, String pane, File dir) {
            this.tab = tab;
            this.pane = pane;
            this.dir = dir;
        }

        boolean sameLocation(Page other) {
            return tab == other.tab && pane.equals(other.pane) && Objects.equals(dir, other.dir);
        }
    }

    private final ArrayDeque<Page> pages = new ArrayDeque<>();
    private final HashMap<Integer, ArrayDeque<Page>> paused = new HashMap<>();

    // A dock switch keeps only the open tab's own path, never a link into another tab.
    void pause(Page current) {
        ArrayDeque<Page> path = new ArrayDeque<>();
        while (!pages.isEmpty() && pages.peekLast().tab == current.tab)
            path.addFirst(pages.removeLast());
        pages.clear();
        if (path.isEmpty()) paused.remove(current.tab);
        else {
            path.addLast(current);
            paused.put(current.tab, path);
        }
    }

    void resume(Page current) {
        ArrayDeque<Page> path = paused.remove(current.tab);
        if (path != null && path.removeLast().sameLocation(current)) pages.addAll(path);
    }

    Page back() { return pages.pollLast(); }
    boolean containsTab(int tab) {
        for (Page page : pages) if (page.tab == tab) return true;
        return false;
    }

    void visit(Page from, Page to) {
        if (from.sameLocation(to)) return;
        // Selecting an ancestor explicitly (e.g. Up, or Discover) must not create a back loop.
        if (from.tab != to.tab) paused.remove(to.tab);
        if (from.detail == null) {
            Page ancestor = null;
            Iterator<Page> it = pages.descendingIterator();
            while (it.hasNext()) {
                Page page = it.next();
                if (page.sameLocation(to)) { ancestor = page; break; }
            }
            if (ancestor != null) {
                while (pages.removeLast() != ancestor) { /* pop through the selected page */ }
                return;
            }
        }
        if (pages.size() >= 64) pages.removeFirst();
        pages.addLast(from);
    }
}
