package com.local.waylith.port;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Foreground background service running in ":launcher" so AI translation continues uninterrupted
 * while the player plays RimWorld in the main process. Writes each mod's Port17_AI_*.xml sidecars
 * atomically as soon as that mod finishes so stopping or resuming never wastes completed tokens.
 */
public final class AiTranslateService extends Service
{
    private static final String CHANNEL = "ai_translate";
    private static final int NOTIF_ID = 20;

    private static final String EXTRA_ENDPOINT = "endpoint";
    private static final String EXTRA_KEY = "key";
    private static final String EXTRA_MODEL = "model";
    private static final String EXTRA_BATCH = "batch";
    private static final String EXTRA_MODE = "mode";

    private static final String MODE_ALL = "all";
    private static final String MODE_SINGLE = "single";

    static volatile boolean running = false;
    static volatile boolean scanning = false;
    static volatile int totalMods = 0;
    static volatile int doneMods = 0;
    static volatile int failedMods = 0;
    static volatile int totalTranslatedEntries = 0;
    static volatile int currentModPct = 0;
    static volatile String currentModName = "";
    static volatile String statusLine = "";
    static volatile String lastSummary = "";
    static volatile List<LauncherBackend.ModTranslationStatus> latestScanResult = null;
    static final AtomicBoolean stopRequested = new AtomicBoolean(false);

    private static volatile List<LauncherBackend.ModTranslationStatus> pendingTargets = null;
    private static volatile long lastNotifMs = 0L;
    private Thread workerThread;

    static void startAll(Context c, String endpoint, String apiKey, String model, int batchSize,
                         List<LauncherBackend.ModTranslationStatus> preScanned)
    {
        if (running) return;
        pendingTargets = (preScanned != null && !preScanned.isEmpty())
            ? new ArrayList<LauncherBackend.ModTranslationStatus>(preScanned)
            : null;
        startInternal(c, MODE_ALL, endpoint, apiKey, model, batchSize);
    }

    static void startSingle(Context c, LauncherBackend.ModTranslationStatus modStatus,
                            String endpoint, String apiKey, String model, int batchSize)
    {
        if (running || modStatus == null) return;
        List<LauncherBackend.ModTranslationStatus> one = new ArrayList<LauncherBackend.ModTranslationStatus>(1);
        one.add(modStatus);
        pendingTargets = one;
        startInternal(c, MODE_SINGLE, endpoint, apiKey, model, batchSize);
    }

    private static void startInternal(Context c, String mode, String endpoint, String apiKey, String model, int batchSize)
    {
        stopRequested.set(false);
        running = true;
        scanning = false;
        totalMods = pendingTargets != null ? pendingTargets.size() : 0;
        doneMods = 0;
        failedMods = 0;
        totalTranslatedEntries = 0;
        currentModPct = 0;
        currentModName = "";
        statusLine = "正在启动后台汉化服务…";

        Intent i = new Intent(c, AiTranslateService.class);
        i.putExtra(EXTRA_MODE, mode);
        i.putExtra(EXTRA_ENDPOINT, endpoint);
        i.putExtra(EXTRA_KEY, apiKey);
        i.putExtra(EXTRA_MODEL, model);
        i.putExtra(EXTRA_BATCH, Math.max(5, batchSize));
        try
        {
            if (Build.VERSION.SDK_INT >= 26)
            {
                c.startForegroundService(i);
            }
            else
            {
                c.startService(i);
            }
        }
        catch (Throwable t)
        {
            Log.w("port17", "AiTranslateService start failed", t);
            running = false;
            statusLine = "后台服务启动失败：" + t.getMessage();
        }
    }

    static void requestStop()
    {
        if (!running) return;
        stopRequested.set(true);
        statusLine = "正在保存已完成词条并停止…";
    }

    static int overallPercent()
    {
        if (scanning) return Math.max(2, Math.min(99, currentModPct));
        if (totalMods <= 0) return running ? 5 : 0;
        int pct = (doneMods * 100 + currentModPct) / Math.max(1, totalMods);
        return Math.max(0, Math.min(100, pct));
    }

    static String readLastSummary(Context c)
    {
        if (lastSummary != null && !lastSummary.isEmpty()) return lastSummary;
        File f = new File(new File(LauncherBackend.extDir(c), "launcher"), "ai_job_last.txt");
        String s = LauncherBackend.readUtf8(f).trim();
        if (!s.isEmpty()) lastSummary = s;
        return s;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId)
    {
        ImportService.goForeground(this, NOTIF_ID, buildNotif("准备后台智能汉化，可切回游戏游玩…"));
        if (intent == null)
        {
            finishService("后台汉化已空闲");
            return START_NOT_STICKY;
        }
        if (workerThread != null && workerThread.isAlive())
        {
            return START_NOT_STICKY;
        }

        final String endpoint = intent.getStringExtra(EXTRA_ENDPOINT);
        final String apiKey = intent.getStringExtra(EXTRA_KEY);
        final String model = intent.getStringExtra(EXTRA_MODEL);
        final int batchSize = intent.getIntExtra(EXTRA_BATCH, 25);
        final List<LauncherBackend.ModTranslationStatus> initialList = pendingTargets;
        pendingTargets = null;

        workerThread = new Thread(new Runnable()
        {
            @Override
            public void run()
            {
                runJob(endpoint, apiKey, model, batchSize, initialList);
            }
        }, "Port17AiBg");
        workerThread.start();
        return START_NOT_STICKY;
    }

    private void runJob(String endpoint, String apiKey, String model, int batchSize,
                        List<LauncherBackend.ModTranslationStatus> initialList)
    {
        try
        {
            List<LauncherBackend.ModTranslationStatus> targets = initialList;
            if (targets == null || targets.isEmpty())
            {
                scanning = true;
                currentModPct = 5;
                statusLine = "正在扫描所有启用模组的未汉化词条…";
                updateNotif(statusLine, true);
                targets = LauncherBackend.scanUntranslatedMods(this, new LauncherBackend.ProgressCallback()
                {
                    @Override
                    public void onProgress(int pct, String line)
                    {
                        currentModPct = pct;
                        statusLine = line;
                        updateNotif(line, false);
                    }
                });
                latestScanResult = targets;
                scanning = false;
                if (stopRequested.get())
                {
                    finishService("已在扫描阶段停止");
                    return;
                }
                if (targets == null || targets.isEmpty())
                {
                    finishService("全部启用模组已完成中文覆盖，无需补翻");
                    return;
                }
            }

            totalMods = targets.size();
            doneMods = 0;
            failedMods = 0;
            totalTranslatedEntries = 0;
            int consecutiveErrors = 0;
            String lastErrorMsg = null;

            for (int i = 0; i < targets.size(); i++)
            {
                if (stopRequested.get()) break;
                final LauncherBackend.ModTranslationStatus st = targets.get(i);
                if (st == null || st.mod == null || st.missingEntries.isEmpty())
                {
                    doneMods = i + 1;
                    continue;
                }
                final int idx = i;
                currentModName = st.mod.name;
                currentModPct = 0;
                statusLine = "(" + (idx + 1) + "/" + totalMods + ") 正在翻译：" + st.mod.name + "（" + st.missingEntriesCount + " 条）";
                updateNotif("后台汉化 " + (idx + 1) + "/" + totalMods + " · " + st.mod.name + "（已写入 " + totalTranslatedEntries + " 条）", true);

                LauncherBackend.TranslateModResult res = LauncherBackend.translateModEntriesDetailed(
                    this, st, endpoint, apiKey, model, batchSize, stopRequested,
                    new LauncherBackend.ProgressCallback()
                    {
                        @Override
                        public void onProgress(int pct, String line)
                        {
                            currentModPct = pct;
                            statusLine = "(" + (idx + 1) + "/" + totalMods + ") " + line;
                            updateNotif("后台汉化 " + (idx + 1) + "/" + totalMods + " · 已写入 " + (totalTranslatedEntries) + " 条", false);
                        }
                    });

                totalTranslatedEntries += res.translatedEntries;
                if (st.missingEntries.isEmpty() && latestScanResult != null)
                {
                    List<LauncherBackend.ModTranslationStatus> pruned = new ArrayList<LauncherBackend.ModTranslationStatus>();
                    for (LauncherBackend.ModTranslationStatus prev : latestScanResult)
                    {
                        if (prev != null && prev.mod != null && !prev.mod.dir.equals(st.mod.dir)) pruned.add(prev);
                    }
                    latestScanResult = pruned;
                }
                if (res.error != null)
                {
                    failedMods++;
                    consecutiveErrors++;
                    lastErrorMsg = res.error;
                    if (consecutiveErrors >= 3)
                    {
                        doneMods = i + 1;
                        finishService("因接口连续失败自动停止（已落盘 " + totalTranslatedEntries + " 条）：" + lastErrorMsg);
                        return;
                    }
                    try { Thread.sleep(1500L); } catch (InterruptedException ignored) {}
                }
                else
                {
                    consecutiveErrors = 0;
                }
                doneMods = i + 1;
                currentModPct = 0;
            }

            String summary;
            if (stopRequested.get())
            {
                summary = "已手动停止：完成 " + doneMods + "/" + totalMods + " 个模组，写入 " + totalTranslatedEntries + " 条（下次启动生效）";
            }
            else if (failedMods > 0)
            {
                summary = "后台全部汉化完成：" + (doneMods - failedMods) + "/" + totalMods + " 成功，写入 " + totalTranslatedEntries + " 条（" + failedMods + " 个异常，下次启动生效）";
            }
            else
            {
                summary = "后台全部汉化完成：共 " + doneMods + " 个模组，写入 " + totalTranslatedEntries + " 条（下次启动游戏生效）";
            }
            finishService(summary);
        }
        catch (Throwable t)
        {
            Log.w("port17", "AiTranslateService crashed", t);
            finishService("后台汉化异常中止：" + t.getMessage());
        }
    }

    private void finishService(String summary)
    {
        lastSummary = summary != null ? summary : "";
        statusLine = lastSummary;
        running = false;
        scanning = false;
        currentModPct = 100;
        try
        {
            LauncherBackend.writeUtf8(new File(new File(LauncherBackend.extDir(this), "launcher"), "ai_job_last.txt"), lastSummary);
        }
        catch (Throwable ignored) {}
        try
        {
            stopForeground(true);
        }
        catch (Throwable ignored) {}
        stopSelf();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable()
        {
            @Override public void run()
            {
                if (!LauncherActivity.isAnyInstanceAlive() && !running)
                {
                    android.os.Process.killProcess(android.os.Process.myPid());
                }
            }
        }, 1000L);
    }

    private Notification buildNotif(String text)
    {
        Notification base = ImportService.notification(this, CHANNEL, "后台智能汉化", android.R.drawable.stat_sys_download, text);
        try
        {
            Intent openIntent = new Intent(this, LauncherActivity.class);
            openIntent.putExtra(LauncherActivity.EXTRA_OPEN_TAB, 4);
            openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int pFlags = Build.VERSION.SDK_INT >= 23
                ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                : PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent pi = PendingIntent.getActivity(this, 20, openIntent, pFlags);
            Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("RimeGua 后台智能汉化")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true);
            if (totalMods > 0 && !scanning)
            {
                b.setProgress(100, overallPercent(), false);
            }
            return b.build();
        }
        catch (Throwable ignored)
        {
            return base;
        }
    }

    private void updateNotif(String text, boolean force)
    {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotifMs < 900L) return;
        lastNotifMs = now;
        try
        {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.notify(NOTIF_ID, buildNotif(text));
        }
        catch (Throwable ignored) {}
    }

    @Override
    public void onDestroy()
    {
        stopRequested.set(true);
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent)
    {
        return null;
    }
}
