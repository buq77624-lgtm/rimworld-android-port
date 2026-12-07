package com.local.waylith.port;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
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
    private static native int runWorkshop(String ext, String libdir, String tmp);

    @Override
    public int onStartCommand(Intent intent, int flags, int startId)
    {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action))
        {
            requestGracefulStop();
            return START_NOT_STICKY;
        }

        ImportService.goForeground(this, ImportService.SETUP_ID + 2, "Steam 创意工坊下载服务运行中");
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
                int code = -1;
                try
                {
                    writeStatusSnapshot(ext, "Connecting", "正在校验并更新工坊组件…");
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
                        code = runWorkshop(ext.getPath(), libdir, tmp);
                    }
                }
                catch (Throwable t)
                {
                    Log.e("port17", "workshop service failed", t);
                    writeErrorSnapshot(ext, "工坊后台服务异常：" + t.getMessage());
                }
                finally
                {
                    Log.i("port17", "workshop service exiting (" + code + ")");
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
