package com.local.waylith.port;

import android.content.SharedPreferences;

/** Keep the old global choice only for the style active at migration. */
final class ThemeMode {
    private static String key(String style) { return "appearance.dark." + style; }
    static boolean read(SharedPreferences prefs) {
        String style = prefs.getString("ui_style", "default");
        return prefs.getBoolean(key(style), prefs.getBoolean("dark_theme", false));
    }
    static void save(SharedPreferences prefs, String style, boolean dark) {
        prefs.edit().putString("ui_style",style).putBoolean(key(style),dark)
            .remove("dark_theme").apply();
    }
    static void select(SharedPreferences prefs, String style) {
        String previous = prefs.getString("ui_style", "default");
        if (previous.equals(style)) return;
        prefs.edit().putBoolean(key(previous),read(prefs)).remove("dark_theme")
            .putString("ui_style",style).apply();
    }
}
