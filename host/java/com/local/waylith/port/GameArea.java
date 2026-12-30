package com.local.waylith.port;

import android.app.Activity;
import android.content.Context;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;

/** Symmetric insets in half-percent units per edge. Never scale the decor view:
 * NativeActivity supplies the window itself to GLFW, including window-local input. */
final class GameArea {
    static final String KEY = "game_area_v1";
    static final int MAX = 24;
    final int x, y;

    GameArea(int x, int y) {
        this.x = clamp(x);
        this.y = clamp(y);
    }
    private static int clamp(int n) { return Math.min(MAX, Math.max(0,n)); }
    static GameArea parse(String saved) {
        try {
            String[] pair = saved.split(",", -1);
            if (pair.length == 2) return new GameArea(Integer.parseInt(pair[0]), Integer.parseInt(pair[1]));
        } catch (NumberFormatException ignored) {}
        return new GameArea(0,0);
    }
    static GameArea read(Context context) {
        return parse(LauncherBackend.getKv(LauncherBackend.uiConfigFile(context), KEY, "0,0"));
    }
    String encode() { return x + "," + y; }
    boolean full() { return x == 0 && y == 0; }
    static String label(int n) { return (n/2) + (n%2 == 0 ? "%" : ".5%"); }
    String summary() { return full() ? "全屏" : "左右各 " + label(x) + " · 上下各 " + label(y); }
    static int inner(int size, int steps) {
        return Math.max(1, size - 2 * Math.round(size * clamp(steps) / 200f));
    }

    void apply(Activity activity) {
        Window window = activity.getWindow();
        WindowManager.LayoutParams lp = window.getAttributes();
        if (full()) {
            lp.width = lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            lp.flags &= ~WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        } else {
            int width, height;
            if (Build.VERSION.SDK_INT >= 30) {
                Rect bounds = activity.getWindowManager().getCurrentWindowMetrics().getBounds();
                width = bounds.width();
                height = bounds.height();
            } else {
                Point size = new Point();
                activity.getWindowManager().getDefaultDisplay().getRealSize(size);
                width = size.x;
                height = size.y;
            }
            // Activity rotation can deliver a stale portrait frame during a landscape launch.
            if (width<height && !activity.isInMultiWindowMode() &&
                activity.getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
                int oldWidth=width;
                width=height;
                height=oldWidth;
            }
            lp.width = inner(width, x);
            lp.height = inner(height, y);
            lp.flags |= WindowManager.LayoutParams.FLAG_DIM_BEHIND;
            lp.dimAmount = 1f;
        }
        lp.gravity = Gravity.CENTER;
        window.setAttributes(lp);
    }
}
