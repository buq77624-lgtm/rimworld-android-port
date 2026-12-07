package com.local.waylith.port;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * "重新导入游戏" desktop shortcut — routes directly into LauncherActivity's bright/dark Apple UI
 * (Tab: 版本与存档) instead of launching a black NativeActivity surface.
 */
public final class ReimportActivity extends Activity
{
    static final String ASIDE = "game/port-setup.reimport.txt";

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        Intent i = new Intent(this, LauncherActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(LauncherActivity.EXTRA_OPEN_TAB, 1);
        i.putExtra(LauncherActivity.EXTRA_PROMPT_IMPORT_GAME, true);
        startActivity(i);
        finish();
    }
}
