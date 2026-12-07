package com.local.waylith.port;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Isolated ":workshop" foreground service hosting PortWorkshopHost.dll (SteamKit2 + ModPrep v16).
 * Keeps Steam Workshop auth, collection dependency lookup, and CDN downloads completely outside RimWorld.
 */
public final class WorkshopService extends Service
{
    static final String ACTION_START = "start";
    static final String ACTION_STOP = "stop";

    private static final AtomicBoolean workerStarted = new AtomicBoolean(false);
    private static native int runWorkshop(String ext, boolean safe, String libdir, String tmp);

    @Override
    public int onStartCommand(Intent intent, int flags, int startId)
    {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action))
        {
            requestGracefulStop();
            return START_NOT_STICKY;
        }

        final boolean safe = intent != null && intent.getBooleanExtra("safe", false);
        ImportService.goForeground(this, ImportService.SETUP_ID + 2,
            safe ? "Steam 创意工坊下载服务运行中（安全模式）" : "Steam 创意工坊下载服务运行中");
        if (!workerStarted.compareAndSet(false, true))
        {
            return START_NOT_STICKY;
        }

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
                        wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "port17:workshop");
                        wl.setReferenceCounted(false);
                        wl.acquire(30L * 60L * 1000L);
                    }
                }
                catch (Throwable ignored) {}

                int code = -1;
                boolean relaunchSafe = false;
                try
                {
                    File safeFlag = new File(ext, "workshop_ipc/.coreclr-safe");
                    boolean useSafe = safe || safeFlag.isFile();
                    writeStatusSnapshot(ext, "Connecting",
                        useSafe ? "正在校验组件（安全模式兼容天玑/39位内核）…" : "正在校验并更新工坊组件…");
                    String err = Payload.ensure(WorkshopService.this);
                    if (err != null)
                    {
                        writeErrorSnapshot(ext, err);
                    }
                    else
                    {
                        writeStatusSnapshot(ext, "Connecting", "正在启动 CoreCLR 并连接 Steam 服务器…");
                        System.load(libdir + "/libSystem.Security.Cryptography.Native.Android.so");
                        System.loadLibrary("porthost");
                        code = runWorkshop(ext.getPath(), useSafe, libdir, tmp);
                        if (code == -2 && !useSafe)
                        {
                            try
                            {
                                File ipcDir = new File(ext, "workshop_ipc");
                                ipcDir.mkdirs();
                                FileOutputStream sf = new FileOutputStream(safeFlag);
                                sf.write("1\n".getBytes("UTF-8"));
                                sf.close();
                            }
                            catch (Throwable ignored) {}
                            writeStatusSnapshot(ext, "Connecting", "CoreCLR 初始化受限，正在自动切换安全模式重试…");
                            relaunchSafe = true;
                        }
                        else if (code < 0)
                        {
                            writeErrorSnapshot(ext, "工坊 CoreCLR 启动失败（错误码 " + code + "）");
                        }
                    }
                }
                catch (Throwable t)
                {
                    Log.e("port17", "workshop service failed", t);
                    writeErrorSnapshot(ext, "工坊后台服务异常：" + t.getMessage());
                }
                finally
                {
                    try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) {}
                    Log.i("port17", "workshop service exiting (" + code + ", relaunchSafe=" + relaunchSafe + ")");
                    if (relaunchSafe)
                    {
                        try
                        {
                            Intent retry = new Intent(getApplicationContext(), WorkshopService.class);
                            retry.setAction(ACTION_START);
                            retry.putExtra("safe", true);
                            if (android.os.Build.VERSION.SDK_INT >= 26) getApplicationContext().startForegroundService(retry);
                            else getApplicationContext().startService(retry);
                        }
                        catch (Throwable ignored) {}
                    }
                    stopSelf();
                    android.os.Process.killProcess(android.os.Process.myPid());
                }
            }
        }, "PortWorkshopService").start();
        return START_NOT_STICKY;
    }

    private void requestGracefulStop()
    {
        try
        {
            File ipc = new File(getExternalFilesDir(null), "workshop_ipc");
            ipc.mkdirs();
            File tmp = new File(ipc, "cmd_9999999999999_stop.json.tmp");
            File dst = new File(ipc, "cmd_9999999999999_stop.json");
            FileOutputStream fos = new FileOutputStream(tmp);
            try
            {
                fos.write("{\"cmd\":\"shutdown\"}".getBytes("UTF-8"));
            }
            finally
            {
                fos.close();
            }
            tmp.renameTo(dst);
        }
        catch (Throwable ignored) {}

        new Handler(Looper.getMainLooper()).postDelayed(new Runnable()
        {
            @Override public void run()
            {
                stopSelf();
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        }, 2500L);
    }

    private static void writeStatusSnapshot(File ext, String sessionState, String message)
    {
        try
        {
            File ipc = new File(ext, "workshop_ipc");
            ipc.mkdirs();
            File dst = new File(ipc, "state.json");
            String escaped = message != null ? message.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") : "";
            String json = "{\"sessionState\":\"" + sessionState + "\",\"account\":\"\",\"message\":\"" + escaped
                + "\",\"codePrompt\":\"\",\"qrUrl\":\"\",\"qrSize\":0,\"qrBits\":\"\",\"busy\":false,\"status\":\""
                + escaped + "\",\"shuttingDown\":false,\"items\":[]}";
            FileOutputStream fos = new FileOutputStream(dst);
            try { fos.write(json.getBytes("UTF-8")); } finally { fos.close(); }
        }
        catch (Throwable ignored) {}
    }

    private static void writeErrorSnapshot(File ext, String message)
    {
        try
        {
            File ipc = new File(ext, "workshop_ipc");
            ipc.mkdirs();
            File dst = new File(ipc, "state.json");
            String escaped = message != null ? message.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") : "未知错误";
            String json = "{\"sessionState\":\"Off\",\"account\":\"\",\"message\":\"" + escaped
                + "\",\"codePrompt\":\"\",\"qrUrl\":\"\",\"qrSize\":0,\"qrBits\":\"\",\"busy\":false,\"status\":\""
                + escaped + "\",\"shuttingDown\":true,\"items\":[]}";
            FileOutputStream fos = new FileOutputStream(dst);
            try { fos.write(json.getBytes("UTF-8")); } finally { fos.close(); }
        }
        catch (Throwable ignored) {}
    }

    @Override
    public IBinder onBind(Intent intent)
    {
        return new android.os.Binder();
    }
}
