package com.local.waylith.port;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Toast;

/**
 * "导出日志" desktop shortcut entry — now unified with LauncherUi's Apple-style modal sheet.
 */
public final class ExportLogsActivity extends Activity
{
    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        new Thread(new Runnable()
        {
            @Override
            public void run()
            {
                final String where = Diagnostics.export(ExportLogsActivity.this, null);
                runOnUiThread(new Runnable()
                {
                    @Override
                    public void run()
                    {
                        String text = where != null
                            ? "日志已保存到：\n" + where + "\n\n敏感密钥已自动脱敏。"
                            : "日志导出失败，请检查存储空间。";
                        if (isFinishing() || isDestroyed())
                        {
                            Toast.makeText(getApplicationContext(), text, Toast.LENGTH_LONG).show();
                            return;
                        }
                        try
                        {
                            LauncherUi.showAppleDialog(ExportLogsActivity.this, "导出诊断日志", text,
                                null, "好", false, null, null, new Runnable()
                                {
                                    @Override public void run() { finish(); }
                                });
                        }
                        catch (RuntimeException gone)
                        {
                            Toast.makeText(getApplicationContext(), text, Toast.LENGTH_LONG).show();
                            finish();
                        }
                    }
                });
            }
        }, "ExportLogs").start();
    }
}
