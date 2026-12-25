package com.local.waylith.port;

/** A saved position never changes the page ID used by intents, guides or badges. */
final class DashboardOrder {
    private final int[] ids;

    DashboardOrder(int size, String saved) {
        ids = new int[size];
        boolean[] used = new boolean[size];
        int slot = 0;
        if (saved != null && saved.length() < 256) {
            for (String item : saved.split(",")) {
                int id;
                try { id = Integer.parseInt(item); }
                catch (NumberFormatException bad) { continue; }
                if (id >= 0 && id < size && !used[id]) {
                    ids[slot++] = id;
                    used[id] = true;
                }
            }
        }
        for (int id = 0; id < size; ++id) if (!used[id]) ids[slot++] = id;
    }

    int size() { return ids.length; }
    int idAt(int slot) { return ids[slot]; }
    int slotOf(int id) {
        for (int i = 0; i < ids.length; ++i) if (ids[i] == id) return i;
        return -1;
    }

    boolean move(int from, int to) {
        if (from == to || from < 0 || from >= size() || to < 0 || to >= size()) return false;
        int id = ids[from];
        if (from < to) System.arraycopy(ids, from + 1, ids, from, to - from);
        else System.arraycopy(ids, to, ids, to + 1, from - to);
        ids[to] = id;
        return true;
    }

    String encode() {
        StringBuilder s = new StringBuilder();
        for (int id : ids) {
            if (s.length() > 0) s.append(',');
            s.append(id);
        }
        return s.toString();
    }
}
