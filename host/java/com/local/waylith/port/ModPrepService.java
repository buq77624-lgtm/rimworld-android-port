package com.local.waylith.port;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Isolated ":modprep" process service that runs real offline ModPrep v16 precompilation
 * (setup/PortModPrep.dll -> game/PortHooks.dll) from the Port17 Launcher, then terminates
 * its process cleanly so zero RAM remains occupied.
 */
public final class ModPrepService extends Service
{
    private static final AtomicBoolean workerStarted = new AtomicBoolean(false);
    private static native int runModPrep(String ext, String mode, boolean force, boolean safe, String libdir, String tmp);

    private static void writeResultAtomic(File ext, String content)
    {
        File dir = new File(ext, "setup");
        dir.mkdirs();
        File dst = new File(dir, "modprep-result.txt");
        File tmp = new File(dir, "modprep-result.txt.tmp");
        try
        {
            byte[] data = content.getBytes("UTF-8");
            FileOutputStream out = new FileOutputStream(tmp);
            try
            {
                out.write(data);
                out.getFD().sync();
            }
            finally
            {
                out.close();
            }
            if (!tmp.renameTo(dst))
            {
                FileOutputStream direct = new FileOutputStream(dst);
                try { direct.write(data); } finally { direct.close(); }
                tmp.delete();
            }
        }
        catch (IOException ignored)
        {
            tmp.delete();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId)
    {
        final boolean safe = intent != null && intent.getBooleanExtra("safe", false);
        ImportService.goForeground(this, ImportService.SETUP_ID + 1,
            safe ? "正在离线预编译模组程序集（安全模式）" : "正在离线预编译模组程序集");
        if (intent == null)
        {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!workerStarted.compareAndSet(false, true))
        {
            Log.w("port17", "modprep already started in this process: ignoring duplicate start");
            return START_NOT_STICKY;
        }
        final String mode = intent.getStringExtra("mode") != null ? intent.getStringExtra("mode") : "active";
        final boolean force = intent.getBooleanExtra("force", false);
        final File ext = getExternalFilesDir(null);
        final String libdir = getApplicationInfo().nativeLibraryDir;
        final String tmp = new File(getFilesDir(), "tmp").getPath();

        new Thread(new Runnable()
        {
            @Override public void run()
            {
                PowerManager.WakeLock wl = null;
                int code = -10;
                try
                {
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

                    new File(ext, "setup/modprep-init-error.txt").delete();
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
                    if (code < 0)
                    {
                        String hresult = MainActivity.readText(new File(ext, "setup/modprep-init-error.txt")).trim();
                        String tag = (code == -2 && !safe) ? "retry_safe" : "error";
                        writeResultAtomic(ext, tag + "\n离线预编译引擎启动失败（错误码 " + code
                            + (hresult.isEmpty() ? "" : "，" + hresult)
                            + (safe ? "，安全模式" : "") + "）。");
                    }
                }
                finally
                {
                    try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) {}
                    stopSelf();
                    android.os.Process.killProcess(android.os.Process.myPid());
                }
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
