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
 * Runs setup/PortSetup.dll (setup/Setup.cs) on the player's imported game, in a process of its own (":setup" in the
 * manifest): the .NET runtime can be started only once in a process, and the game's own process still has to start it
 * for the game afterwards. MainActivity.prepareGame starts this and waits for setup/result.txt; this writes a result of
 * its own when the runtime did not even start. The process ends when the work is done.
 */
public final class SetupService extends Service
{
    private static final AtomicBoolean workerStarted = new AtomicBoolean(false);
    private static native int runSetup(String ext, String root, String libdir, String tmp, boolean safe);

    private static void writeResultAtomic(File ext, String content)
    {
        File dir = new File(ext, "setup");
        dir.mkdirs();
        File dst = new File(dir, "result.txt");
        File tmp = new File(dir, "result.txt.tmp");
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
        // A foreground service, so that the system keeps this (large) process while the player looks at another app.
        ImportService.goForeground(this, ImportService.SETUP_ID, "正在处理游戏文件，请稍候");
        if (intent == null)
        {
            Diagnostics.trail(this, "setup started with null intent: ignored");
            stopSelf();
            return START_NOT_STICKY;
        }
        // CoreCLR can only be initialized once per process; ignore duplicate deliveries instead of returning 0x80131022
        // and clobbering the active run's setup/result.txt.
        if (!workerStarted.compareAndSet(false, true))
        {
            Diagnostics.trail(this, "setup already started in this process: ignoring duplicate start");
            return START_NOT_STICKY;
        }
        final String root = intent.getStringExtra("root") != null ? intent.getStringExtra("root") : "";
        final File ext = getExternalFilesDir(null);
        final String libdir = getApplicationInfo().nativeLibraryDir;
        final boolean safe = intent.getBooleanExtra("safe", false);
        final String tmp = new File(getFilesDir(), "tmp").getPath();
        new Thread(new Runnable()
        {
            @Override
            public void run()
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
                            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "port17:setup");
                            wl.setReferenceCounted(false);
                            wl.acquire(15L * 60L * 1000L);
                        }
                    }
                    catch (Throwable ignored) {}

                    new File(ext, "setup/init-error.txt").delete();
                    try
                    {
                        // The runtime's crypto shim (Cecil hashes public keys with SHA1 when it writes an assembly) has to be
                        // loaded through Java first, so that its JNI_OnLoad gets the VM and this app's class loader; the
                        // game's process does the same (host.c, java_load_library). Without it: a null pointer in the shim.
                        System.load(libdir + "/libSystem.Security.Cryptography.Native.Android.so");
                        System.loadLibrary("porthost");
                        code = runSetup(ext.getPath(), root, libdir, tmp, safe);
                    }
                    catch (Throwable problem)
                    {
                        Log.e("port17", "setup could not run", problem);
                        code = -10;
                    }
                    if (code < 0)
                    {
                        String hresult = MainActivity.readText(new File(ext, "setup/init-error.txt")).trim();
                        writeResultAtomic(ext, "error\n处理程序没能启动（" + code + (hresult.isEmpty() ? "" : "，" + hresult) + "）。");
                    }
                    Diagnostics.trail(SetupService.this, "setup process finished: " + code + (safe ? " (second try)" : ""));
                }
                finally
                {
                    try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) {}
                    stopSelf();
                    // The runtime does not go away by itself; the process has done its job.
                    android.os.Process.killProcess(android.os.Process.myPid());
                }
            }
        }, "PortSetup").start();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent)
    {
        // MainActivity binds as important while the work runs (the process is then scheduled as the app on the screen).
        return new android.os.Binder();
    }

    @Override
    public void onCreate()
    {
        super.onCreate();
        Diagnostics.recordJavaCrashes(this);
    }
}
