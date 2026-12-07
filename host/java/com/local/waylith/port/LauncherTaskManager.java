package com.local.waylith.port;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Process-wide background task scheduler & live state registry for the Port17 launcher.
 * Replaces the single-threaded modal blocking worker so scans, AI queries, texture ops,
 * log exports and mod imports run asynchronously while updating the top-right pill & task center.
 */
final class LauncherTaskManager
{
    static final int STATE_RUNNING   = 0;
    static final int STATE_DONE      = 1;
    static final int STATE_ERROR     = 2;
    static final int STATE_CANCELLED = 3;

    private static final int MAX_HISTORY = 15;
    private static final long NOTIFY_THROTTLE_MS = 90L;

    interface TaskBody
    {
        void run(TaskItem item) throws Throwable;
    }

    interface Listener
    {
        void onTasksChanged();
    }

    static final class TaskItem
    {
        final int id;
        final String key;
        final boolean exclusiveGameCore;
        final boolean cancellable;
        final int targetTab;
        final AtomicBoolean cancelFlag = new AtomicBoolean(false);
        final long startedAt = System.currentTimeMillis();

        volatile String title;
        volatile String status;
        volatile int progress; // -1 = indeterminate, 0..100 = determinate
        volatile int state = STATE_RUNNING;
        volatile Runnable onCancelExtra;
        volatile String resultSummary = "";
        final StringBuilder details = new StringBuilder();
        volatile String actionLabel;
        volatile Runnable actionRunnable;
        volatile long finishedAt;
        volatile boolean unread = false;

        TaskItem(int id, String key, String title, String initialStatus, boolean indeterminate,
                 boolean cancellable, boolean exclusiveGameCore, int targetTab)
        {
            this.id = id;
            this.key = key;
            this.title = title;
            this.status = initialStatus != null ? initialStatus : "";
            this.progress = indeterminate ? -1 : 0;
            this.cancellable = cancellable;
            this.exclusiveGameCore = exclusiveGameCore;
            this.targetTab = targetTab;
        }

        boolean isRunning()
        {
            return state == STATE_RUNNING;
        }

        boolean isCancelled()
        {
            return cancelFlag.get();
        }

        void update(int pct, String statusLine)
        {
            if (state != STATE_RUNNING) return;
            if (pct < 0)
            {
                this.progress = -1;
            }
            else
            {
                this.progress = Math.max(0, Math.min(100, pct));
            }
            if (statusLine != null && !statusLine.isEmpty())
            {
                this.status = statusLine;
            }
            notifyChanged(false);
        }

        void appendDetail(String line)
        {
            if (line == null || line.isEmpty()) return;
            synchronized (details)
            {
                if (details.length() > 8000)
                {
                    details.delete(0, details.length() - 4000);
                }
                if (details.length() > 0) details.append('\n');
                details.append(line);
            }
            notifyChanged(false);
        }

        String getDetailsSnapshot()
        {
            synchronized (details)
            {
                return details.toString();
            }
        }

        void complete(String summary, String actLabel, Runnable actRun)
        {
            if (state != STATE_RUNNING) return;
            this.progress = 100;
            this.resultSummary = summary != null ? summary : "已完成";
            this.status = this.resultSummary;
            this.actionLabel = actLabel;
            this.actionRunnable = actRun;
            this.state = STATE_DONE;
            this.finishedAt = System.currentTimeMillis();
            this.unread = true;
            notifyChanged(true);
        }

        void cancelled(String summary)
        {
            if (state != STATE_RUNNING) return;
            this.resultSummary = summary != null ? summary : "已停止";
            this.status = this.resultSummary;
            this.state = STATE_CANCELLED;
            this.finishedAt = System.currentTimeMillis();
            this.unread = true;
            notifyChanged(true);
        }

        void fail(String err)
        {
            if (state != STATE_RUNNING) return;
            this.resultSummary = (err != null && !err.trim().isEmpty()) ? err.trim() : "执行失败";
            this.status = this.resultSummary;
            this.state = STATE_ERROR;
            this.finishedAt = System.currentTimeMillis();
            this.unread = true;
            notifyChanged(true);
        }
    }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);
    private static final CopyOnWriteArrayList<TaskItem> ITEMS = new CopyOnWriteArrayList<TaskItem>();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<Listener>();

    private static final Object NOTIFY_LOCK = new Object();
    private static boolean notifyScheduled = false;
    private static long lastNotifyMs = 0L;
    private static final Runnable DISPATCH_NOTIFY = new Runnable()
    {
        @Override public void run()
        {
            synchronized (NOTIFY_LOCK)
            {
                notifyScheduled = false;
                lastNotifyMs = android.os.SystemClock.uptimeMillis();
            }
            for (Listener l : LISTENERS)
            {
                try { l.onTasksChanged(); }
                catch (Throwable ignored) {}
            }
        }
    };

    private static void notifyChanged(boolean immediate)
    {
        if (immediate)
        {
            synchronized (NOTIFY_LOCK)
            {
                notifyScheduled = false;
            }
            MAIN.removeCallbacks(DISPATCH_NOTIFY);
            MAIN.post(DISPATCH_NOTIFY);
            return;
        }
        long delay;
        synchronized (NOTIFY_LOCK)
        {
            if (notifyScheduled) return;
            long elapsed = android.os.SystemClock.uptimeMillis() - lastNotifyMs;
            delay = Math.max(0L, NOTIFY_THROTTLE_MS - elapsed);
            notifyScheduled = true;
        }
        MAIN.postDelayed(DISPATCH_NOTIFY, delay);
    }

    static void addListener(Listener l)
    {
        if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l);
    }

    static void removeListener(Listener l)
    {
        if (l != null) LISTENERS.remove(l);
    }

    /**
     * Enqueues a background task unless a task with the same key is already running.
     * Returns the TaskItem, or null if deduplicated.
     */
    static synchronized TaskItem startTask(
        String key,
        String title,
        String initialStatus,
        boolean indeterminate,
        boolean cancellable,
        boolean exclusiveGameCore,
        int targetTab,
        final TaskBody body)
    {
        if (key != null && !key.isEmpty() && findRunningByKey(key) != null)
        {
            return null;
        }
        if (exclusiveGameCore && hasExclusiveGameCoreTask())
        {
            return null;
        }

        final TaskItem item = new TaskItem(
            NEXT_ID.getAndIncrement(), key != null ? key : "", title, initialStatus,
            indeterminate, cancellable, exclusiveGameCore, targetTab);
        ITEMS.add(0, item);
        pruneHistoryLocked();
        notifyChanged(true);

        POOL.execute(new Runnable()
        {
            @Override public void run()
            {
                try
                {
                    if (body != null) body.run(item);
                    if (item.isRunning())
                    {
                        if (item.isCancelled()) item.cancelled("已中止");
                        else item.complete("已完成", null, null);
                    }
                }
                catch (Throwable t)
                {
                    if (item.isRunning())
                    {
                        if (item.isCancelled()) item.cancelled("已中止");
                        else item.fail(t.getMessage());
                    }
                }
            }
        });
        return item;
    }

    private static void pruneHistoryLocked()
    {
        int finished = 0;
        List<TaskItem> toRemove = new ArrayList<TaskItem>();
        for (TaskItem it : ITEMS)
        {
            if (!it.isRunning())
            {
                finished++;
                if (finished > MAX_HISTORY) toRemove.add(it);
            }
        }
        if (!toRemove.isEmpty()) ITEMS.removeAll(toRemove);
    }

    static TaskItem findRunningByKey(String key)
    {
        if (key == null || key.isEmpty()) return null;
        for (TaskItem it : ITEMS)
        {
            if (it.isRunning() && key.equals(it.key)) return it;
        }
        return null;
    }

    static boolean hasRunningTasks()
    {
        for (TaskItem it : ITEMS)
        {
            if (it.isRunning()) return true;
        }
        return false;
    }

    static boolean hasExclusiveGameCoreTask()
    {
        for (TaskItem it : ITEMS)
        {
            if (it.isRunning() && it.exclusiveGameCore) return true;
        }
        return false;
    }

    static int runningCount()
    {
        int c = 0;
        for (TaskItem it : ITEMS)
        {
            if (it.isRunning()) c++;
        }
        return c;
    }

    static int unreadCount()
    {
        int c = 0;
        for (TaskItem it : ITEMS)
        {
            if (!it.isRunning() && it.unread) c++;
        }
        return c;
    }

    static boolean hasAnyHistory()
    {
        return !ITEMS.isEmpty();
    }

    /** Returns running tasks first, followed by finished history newest-first. */
    static List<TaskItem> snapshot()
    {
        List<TaskItem> running = new ArrayList<TaskItem>();
        List<TaskItem> finished = new ArrayList<TaskItem>();
        for (TaskItem it : ITEMS)
        {
            if (it.isRunning()) running.add(it);
            else finished.add(it);
        }
        running.addAll(finished);
        return running;
    }

    static boolean cancelTask(int id)
    {
        for (TaskItem it : ITEMS)
        {
            if (it.id == id && it.isRunning() && it.cancellable)
            {
                it.cancelFlag.set(true);
                it.status = "正在停止…";
                Runnable extra = it.onCancelExtra;
                if (extra != null)
                {
                    try { extra.run(); }
                    catch (Throwable ignored) {}
                }
                notifyChanged(true);
                return true;
            }
        }
        return false;
    }

    static void markAllRead()
    {
        boolean changed = false;
        for (TaskItem it : ITEMS)
        {
            if (it.unread)
            {
                it.unread = false;
                changed = true;
            }
        }
        if (changed) notifyChanged(true);
    }

    static void clearFinished()
    {
        List<TaskItem> done = new ArrayList<TaskItem>();
        for (TaskItem it : ITEMS)
        {
            if (!it.isRunning()) done.add(it);
        }
        if (!done.isEmpty())
        {
            ITEMS.removeAll(done);
            notifyChanged(true);
        }
    }
}
