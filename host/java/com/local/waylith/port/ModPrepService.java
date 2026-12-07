package com.local.waylith.port;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Isolated ":modprep" process service that runs real offline ModPrep v16 precompilation
 * (setup/PortModPrep.dll -> game/PortHooks.dll) from the Port17 Launcher, then terminates
 * its process cleanly so zero RAM remains occupied.
 */
public final class ModPrepService extends Service
{
    private static native int runModPrep(String ext, String mode, boolean force, boolean safe, String libdir, String tmp);

    @Override
    public int onStartCommand(Intent intent, int flags, int startId)
    {
        final boolean safe = intent != null && intent.getBooleanExtra("safe", false);
        ImportService.goForeground(this, ImportService.SETUP_ID + 1,
            safe ? "正在离线预编译模组程序集（安全模式）" : "正在离线预编译模组程序集");
        final String mode = intent != null && intent.getStringExtra("mode") != null ? intent.getStringExtra("mode") : "active";
        final boolean force = intent != null && intent.getBooleanExtra("force", false);
        final File ext = getExternalFilesDir(null);
        final String libdir = getApplicationInfo().nativeLibraryDir;
        final String tmp = new File(getFilesDir(), "tmp").getPath();

        new Thread(new Runnable()
        {
            @Override public void run()
            {
                PowerManager.WakeLock wl = null;
                try
                {
                    PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                    if (pm != null)
                    {
                        wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "port17:modprep");
                        wl.setReferenceCounted(false);
                        wl.acquire(15L * 60L * 1000L);
                    }
                }
                catch (Throwable ignored) {}

                int code;
                try
                {
                    String payloadErr = Payload.ensure(ModPrepService.this);
                    if (payloadErr != null)
                    {
                        throw new IOException(payloadErr);
                    }
                    System.load(libdir + "/libSystem.Security.Cryptography.Native.Android.so");
                    System.loadLibrary("porthost");
                    code = runModPrep(ext.getPath(), mode, force, safe, libdir, tmp);
                }
                catch (Throwable t)
                {
                    Log.e("port17", "modprep failed", t);
                    code = -10;
                }
                finally
                {
                    try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) {}
                }
                if (code < 0)
                {
                    File res = new File(ext, "setup/modprep-result.txt");
                    try
                    {
                        String hresult = MainActivity.readText(new File(ext, "setup/modprep-init-error.txt")).trim();
                        String tag = (code == -2 && !safe) ? "retry_safe" : "error";
                        FileOutputStream out = new FileOutputStream(res);
                        out.write((tag + "\n离线预编译引擎启动失败（错误码 " + code
                            + (hresult.isEmpty() ? "" : "，" + hresult)
                            + (safe ? "，安全模式" : "") + "）。").getBytes("UTF-8"));
                        out.close();
                    }
                    catch (IOException ignored)
                    {
                    }
                }
                stopSelf();
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        }, "PortModPrep").start();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent)
    {
        return new android.os.Binder();
    }
}
