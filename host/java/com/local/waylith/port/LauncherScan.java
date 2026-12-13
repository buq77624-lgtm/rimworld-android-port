package com.local.waylith.port;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * The other copies of this launcher: the ones installed beside it, and the installation packages lying in folders (the
 * launcher's own, and the folders the player added with the system's chooser). A copy is told by its package name or
 * by the port's host library in its package (libporthost.so), so a copy that was given another package name is found
 * as well.
 */
final class LauncherScan
{
    static final String FAMILY = "com.local.waylith.port";
    private static final String HOST_LIB = "libporthost.so";
    private static final int MAX_DEPTH = 6;
    private static final int MAX_ENTRIES = 6000;
    private static final int MAX_APKS = 40;
    private static final long MAX_APK_BYTES = 600L * 1024L * 1024L;

    interface Progress
    {
        void onLine(String line);
    }

    /** One copy: an installed app, or an installation package on disk or in a folder the player added. */
    static final class Copy
    {
        String label = "";
        String pkg = "";
        String versionName = "";
        String where = "";
        long versionCode;
        long size;
        long lastModified;
        boolean installed;   // the package is installed on the phone
        boolean self;        // it is this very app
        boolean isFile;      // an installation package, not an installed app
        File file;           // the package, when it is a file this app can read
        Uri doc;             // the package, when it is a document of a folder the player added
    }

    // ---- the installed copies ----

    static List<Copy> installed(Context context, Progress progress)
    {
        List<Copy> found = new ArrayList<Copy>();
        PackageManager pm = context.getPackageManager();
        List<PackageInfo> all;
        try
        {
            all = pm.getInstalledPackages(0);
        }
        catch (Throwable e)
        {
            return found;
        }
        String me = context.getPackageName();
        for (PackageInfo info : all)
        {
            if (info == null || info.packageName == null) continue;
            ApplicationInfo app = info.applicationInfo;
            if (app == null) continue;
            boolean family = info.packageName.startsWith(FAMILY);
            if (!family)
            {
                if ((app.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    && (app.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0)
                {
                    continue;
                }
                boolean hasLib = app.nativeLibraryDir != null && new File(app.nativeLibraryDir, HOST_LIB).isFile();
                if (!hasLib && (app.sourceDir == null || !hasHostLib(new File(app.sourceDir))))
                {
                    continue;
                }
            }
            String label = String.valueOf(app.loadLabel(pm));
            Copy copy = new Copy();
            copy.pkg = info.packageName;
            copy.label = label;
            copy.versionName = info.versionName == null ? "" : info.versionName;
            copy.versionCode = versionCode(info);
            copy.installed = true;
            copy.self = info.packageName.equals(me);
            copy.where = app.sourceDir != null ? app.sourceDir : "";
            found.add(copy);
        }
        if (progress != null) progress.onLine("已安装：" + found.size() + " 个");
        return found;
    }

    // ---- the packages in a folder this app can read ----

    static List<Copy> inFolder(Context context, File folder, Progress progress, AtomicBoolean cancel)
    {
        List<Copy> found = new ArrayList<Copy>();
        if (folder == null || !folder.isDirectory()) return found;
        int[] budget = { MAX_ENTRIES };
        walkFolder(context, folder, 0, budget, found, progress, cancel);
        return found;
    }

    private static void walkFolder(Context context, File folder, int depth, int[] budget, List<Copy> found, Progress progress, AtomicBoolean cancel)
    {
        if (depth > MAX_DEPTH || budget[0] <= 0 || found.size() >= MAX_APKS) return;
        if (cancel != null && cancel.get()) return;
        File[] children = folder.listFiles();
        if (children == null) return;
        for (File child : children)
        {
            if (budget[0]-- <= 0 || found.size() >= MAX_APKS) return;
            if (cancel != null && cancel.get()) return;
            if (child.isDirectory())
            {
                walkFolder(context, child, depth + 1, budget, found, progress, cancel);
            }
            else if (isApkName(child.getName()) && child.length() > 0 && child.length() <= MAX_APK_BYTES)
            {
                Copy copy = identify(context, child);
                if (copy != null)
                {
                    found.add(copy);
                    if (progress != null) progress.onLine("找到 " + child.getName());
                }
            }
        }
    }

    // ---- the packages in a folder the player added (the system's chooser) ----

    static List<Copy> inTree(Context context, Uri tree, Progress progress, AtomicBoolean cancel)
    {
        List<Copy> found = new ArrayList<Copy>();
        if (tree == null) return found;
        try
        {
            String root = DocumentsContract.getTreeDocumentId(tree);
            int[] budget = { MAX_ENTRIES };
            walkTree(context, tree, root, 0, budget, found, progress, cancel);
        }
        catch (Throwable e)
        {
            if (progress != null) progress.onLine("无法读取该文件夹：" + e.getMessage());
        }
        return found;
    }

    private static void walkTree(Context context, Uri tree, String documentId, int depth, int[] budget, List<Copy> found, Progress progress, AtomicBoolean cancel)
    {
        if (depth > MAX_DEPTH || budget[0] <= 0 || found.size() >= MAX_APKS) return;
        if (cancel != null && cancel.get()) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId);
        Cursor cursor = null;
        try
        {
            cursor = context.getContentResolver().query(children, new String[]
            {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            }, null, null, null);
            if (cursor == null) return;
            while (cursor.moveToNext())
            {
                if (budget[0]-- <= 0 || found.size() >= MAX_APKS) return;
                if (cancel != null && cancel.get()) return;
                String id = cursor.getString(0);
                String name = cursor.getString(1);
                String mime = cursor.getString(2);
                if (id == null) continue;
                boolean folder = DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                if (folder)
                {
                    walkTree(context, tree, id, depth + 1, budget, found, progress, cancel);
                    continue;
                }
                if (name == null || !isApkName(name)) continue;
                long size = cursor.isNull(3) ? 0 : cursor.getLong(3);
                long when = cursor.isNull(4) ? 0 : cursor.getLong(4);
                if (size <= 0 || size > MAX_APK_BYTES) continue;
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                Copy copy = identifyDocument(context, doc, name, size, when, progress);
                if (copy != null)
                {
                    found.add(copy);
                    if (progress != null) progress.onLine("找到 " + name);
                }
            }
        }
        catch (Throwable e)
        {
            if (progress != null) progress.onLine("读取文件夹出错：" + e.getMessage());
        }
        finally
        {
            if (cursor != null) cursor.close();
        }
    }

    // ---- what a package is ----

    private static Copy identify(Context context, File apk)
    {
        try
        {
            PackageManager pm = context.getPackageManager();
            PackageInfo info = pm.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (info == null || info.packageName == null) return null;
            boolean family = info.packageName.startsWith(FAMILY);
            if (!family && !hasHostLib(apk)) return null;
            Copy copy = new Copy();
            copy.isFile = true;
            copy.file = apk;
            copy.pkg = info.packageName;
            copy.label = apk.getName();
            copy.versionName = info.versionName == null ? "" : info.versionName;
            copy.versionCode = versionCode(info);
            copy.size = apk.length();
            copy.lastModified = apk.lastModified();
            copy.where = apk.getAbsolutePath();
            copy.installed = isInstalled(pm, info.packageName);
            copy.self = info.packageName.equals(context.getPackageName());
            return copy;
        }
        catch (Throwable e)
        {
            return null;
        }
    }

    /**
     * A document of a folder the player added: it is read as a stream, so the package is first told by the port's host
     * library in it (no copy of the whole file), and only then copied aside to read its name and version.
     */
    private static Copy identifyDocument(Context context, Uri doc, String name, long size, long when, Progress progress)
    {
        int fast = hasHostLibFast(context, doc);
        if (fast == 0) return null;
        if (fast < 0)
        {
            InputStream in = null;
            try
            {
                in = context.getContentResolver().openInputStream(doc);
                if (in == null) return null;
                if (!hasHostLib(in)) return null;
            }
            catch (Throwable e)
            {
                return null;
            }
            finally
            {
                close(in);
            }
        }
        File aside = null;
        try
        {
            File dir = new File(context.getCacheDir(), "launcher-scan");
            if (!dir.isDirectory() && !dir.mkdirs()) return null;
            aside = new File(dir, "probe.apk");
            InputStream source = context.getContentResolver().openInputStream(doc);
            if (source == null) return null;
            OutputStream out = new FileOutputStream(aside);
            try
            {
                byte[] buffer = new byte[1 << 16];
                for (int n; (n = source.read(buffer)) > 0; ) out.write(buffer, 0, n);
            }
            finally
            {
                out.close();
                source.close();
            }
            Copy copy = identify(context, aside);
            if (copy == null) return null;
            copy.file = null;
            copy.doc = doc;
            copy.label = name;
            copy.size = size;
            copy.lastModified = when;
            copy.where = name;
            return copy;
        }
        catch (Throwable e)
        {
            return null;
        }
        finally
        {
            if (aside != null) aside.delete();
        }
    }

    private static boolean isApkName(String name)
    {
        return name != null && name.length() > 4 && name.regionMatches(true, name.length() - 4, ".apk", 0, 4);
    }

    private static boolean isInstalled(PackageManager pm, String pkg)
    {
        try
        {
            pm.getPackageInfo(pkg, 0);
            return true;
        }
        catch (Throwable e)
        {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private static long versionCode(PackageInfo info)
    {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    /** Whether the package holds the port's host library (lib/&lt;abi&gt;/libporthost.so): what every copy of the launcher has. */
    private static boolean hasHostLib(File apk)
    {
        ZipFile zip = null;
        try
        {
            zip = new ZipFile(apk);
            if (zip.getEntry("lib/arm64-v8a/" + HOST_LIB) != null) return true;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements())
            {
                String name = entries.nextElement().getName();
                if (name != null && name.startsWith("lib/") && name.endsWith("/" + HOST_LIB)) return true;
            }
            return false;
        }
        catch (Throwable e)
        {
            return false;
        }
        finally
        {
            if (zip != null)
            {
                try { zip.close(); } catch (IOException ignored) { }
            }
        }
    }

    /**
     * Fast Central Directory probe over a seekable SAF document FD: avoids streaming gigabytes of unrelated APKs.
     * Returns 1 if libporthost.so is present, 0 if confirmed absent, -1 if unavailable/unsupported (caller falls back to stream).
     */
    private static int hasHostLibFast(Context context, Uri doc)
    {
        ParcelFileDescriptor pfd = null;
        FileInputStream fis = null;
        try
        {
            pfd = context.getContentResolver().openFileDescriptor(doc, "r");
            if (pfd == null) return -1;
            fis = new FileInputStream(pfd.getFileDescriptor());
            return hasHostLibChannel(fis.getChannel());
        }
        catch (Throwable e)
        {
            return -1;
        }
        finally
        {
            close(fis);
            if (pfd != null)
            {
                try { pfd.close(); } catch (IOException ignored) { }
            }
        }
    }

    static int hasHostLibChannel(FileChannel ch)
    {
        try
        {
            long size = ch.size();
            if (size < 22L) return -1;
            int tailLen = (int) Math.min(size, 65557L);
            long tailOffset = size - tailLen;
            ByteBuffer tail = readFully(ch, tailOffset, tailLen);
            if (tail == null) return -1;
            tail.order(ByteOrder.LITTLE_ENDIAN);
            int eocd = -1;
            for (int i = tailLen - 22; i >= 0; i--)
            {
                if (tail.getInt(i) == 0x06054b50)
                {
                    int commentLen = tail.getShort(i + 20) & 0xFFFF;
                    if (i + 22 + commentLen == tailLen)
                    {
                        eocd = i;
                        break;
                    }
                }
            }
            if (eocd < 0) return -1;
            long cdSize = tail.getInt(eocd + 12) & 0xFFFFFFFFL;
            long cdOffset = tail.getInt(eocd + 16) & 0xFFFFFFFFL;
            if (cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL || cdSize <= 0L
                || cdSize > 32L * 1024L * 1024L || cdSize > size || cdOffset > size - cdSize)
            {
                return -1;
            }
            ByteBuffer cd = readFully(ch, cdOffset, (int) cdSize);
            if (cd == null) return -1;
            cd.order(ByteOrder.LITTLE_ENDIAN);
            byte[] nameBytes = null;
            int pos = 0;
            int limit = (int) cdSize;
            int minNameLen = 6 + HOST_LIB.length();
            while (pos + 46 <= limit)
            {
                if (cd.getInt(pos) != 0x02014b50) return -1;
                int nameLen = cd.getShort(pos + 28) & 0xFFFF;
                int extraLen = cd.getShort(pos + 30) & 0xFFFF;
                int commentLen = cd.getShort(pos + 32) & 0xFFFF;
                int next = pos + 46 + nameLen + extraLen + commentLen;
                if (next < pos + 46 || next > limit) return -1;
                if (nameLen >= minNameLen)
                {
                    if (nameBytes == null || nameBytes.length < nameLen)
                    {
                        nameBytes = new byte[Math.max(nameLen, 128)];
                    }
                    cd.position(pos + 46);
                    cd.get(nameBytes, 0, nameLen);
                    String name = new String(nameBytes, 0, nameLen, StandardCharsets.UTF_8);
                    if (name.startsWith("lib/") && name.endsWith("/" + HOST_LIB))
                    {
                        return 1;
                    }
                }
                pos = next;
            }
            return pos == limit ? 0 : -1;
        }
        catch (Throwable e)
        {
            return -1;
        }
    }

    private static ByteBuffer readFully(FileChannel ch, long offset, int len) throws IOException
    {
        ByteBuffer buf = ByteBuffer.allocate(len);
        long pos = offset;
        while (buf.hasRemaining())
        {
            int n = ch.read(buf, pos);
            if (n <= 0) return null;
            pos += n;
        }
        buf.flip();
        return buf;
    }

    /** The same, from a stream: the entries are walked until the library turns up (most of a package is skipped). */
    private static boolean hasHostLib(InputStream in)
    {
        ZipInputStream zip = new ZipInputStream(in);
        try
        {
            for (int seen = 0; seen < 4000; seen++)
            {
                ZipEntry entry = zip.getNextEntry();
                if (entry == null) return false;
                String name = entry.getName();
                if (name != null && name.startsWith("lib/") && name.endsWith("/" + HOST_LIB)) return true;
                zip.closeEntry();
            }
            return false;
        }
        catch (Throwable e)
        {
            return false;
        }
    }

    private static void close(InputStream in)
    {
        if (in != null)
        {
            try { in.close(); } catch (IOException ignored) { }
        }
    }

    static List<Copy> deduplicateAndSort(List<Copy> raw)
    {
        List<Copy> result = new ArrayList<Copy>();
        if (raw == null || raw.isEmpty()) return result;
        Set<String> seenInstalled = new HashSet<String>();
        Set<String> seenLocations = new HashSet<String>();
        Set<String> seenSignatures = new HashSet<String>();
        for (Copy c : raw)
        {
            if (c == null) continue;
            if (!c.isFile)
            {
                String pkgKey = c.pkg == null ? "" : c.pkg;
                if (!seenInstalled.add(pkgKey)) continue;
                result.add(c);
                continue;
            }
            String locKey = canonicalLocation(c);
            if (!locKey.isEmpty() && !seenLocations.add(locKey)) continue;
            String sigKey = (c.pkg == null ? "" : c.pkg) + "|" + c.versionCode + "|" + c.size;
            if (c.pkg != null && !c.pkg.isEmpty() && c.size > 0 && !seenSignatures.add(sigKey)) continue;
            result.add(c);
        }
        Collections.sort(result, new Comparator<Copy>()
        {
            @Override public int compare(Copy a, Copy b)
            {
                int ga = sortGroup(a);
                int gb = sortGroup(b);
                if (ga != gb) return ga < gb ? -1 : 1;
                if (a.versionCode != b.versionCode) return a.versionCode > b.versionCode ? -1 : 1;
                if (a.lastModified != b.lastModified) return a.lastModified > b.lastModified ? -1 : 1;
                String la = a.label == null ? "" : a.label.toLowerCase(Locale.US);
                String lb = b.label == null ? "" : b.label.toLowerCase(Locale.US);
                return la.compareTo(lb);
            }
        });
        return result;
    }

    private static String canonicalLocation(Copy c)
    {
        if (c.file != null)
        {
            try { return "file:" + c.file.getCanonicalPath(); }
            catch (IOException e) { return "file:" + c.file.getAbsolutePath(); }
        }
        if (c.doc != null)
        {
            return "doc:" + c.doc.toString();
        }
        return c.where == null ? "" : c.where;
    }

    private static int sortGroup(Copy c)
    {
        if (!c.isFile) return c.self ? 0 : 1;
        return 2;
    }

    // ---- starting one ----

    /** The intent that starts an installed copy (its own launcher activity, whatever the package is called). */
    static Intent launchIntent(Context context, String pkg)
    {
        PackageManager pm = context.getPackageManager();
        Intent intent = null;
        try
        {
            intent = pm.getLaunchIntentForPackage(pkg);
        }
        catch (Throwable ignored) { }
        if (intent == null)
        {
            intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(new ComponentName(pkg, FAMILY + ".LauncherActivity"));
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    /** The intent that hands a package to the system's installer, staged through ApkProvider for ColorOS/MIUI compatibility. */
    static Intent installIntent(Context context, Copy copy)
    {
        if (copy == null) return null;
        Uri uri = null;
        File dir = new File(context.getCacheDir(), "launcher-scan");
        File aside = new File(dir, "install.apk");
        if (copy.doc != null || copy.file != null)
        {
            if (dir.isDirectory() || dir.mkdirs())
            {
                File tmp = new File(dir, "install.tmp.apk");
                try
                {
                    if (copy.doc != null)
                    {
                        InputStream in = context.getContentResolver().openInputStream(copy.doc);
                        if (in == null) throw new IOException("openInputStream returned null");
                        try { copyStream(in, tmp); }
                        finally { close(in); }
                    }
                    else
                    {
                        copyTo(copy.file, tmp);
                    }
                    if (aside.exists()) aside.delete();
                    if (!tmp.renameTo(aside))
                    {
                        copyTo(tmp, aside);
                        tmp.delete();
                    }
                    if (aside.isFile() && aside.length() > 0)
                    {
                        uri = ApkProvider.uriFor(context, aside);
                    }
                }
                catch (Throwable e)
                {
                    tmp.delete();
                    if (copy.doc != null)
                    {
                        uri = copy.doc;
                    }
                    else
                    {
                        return null;
                    }
                }
            }
            else if (copy.doc != null)
            {
                uri = copy.doc;
            }
        }
        if (uri == null) return null;
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    private static void copyTo(File from, File to) throws IOException
    {
        InputStream in = new FileInputStream(from);
        try
        {
            copyStream(in, to);
        }
        finally
        {
            close(in);
        }
    }

    private static void copyStream(InputStream in, File to) throws IOException
    {
        OutputStream out = new FileOutputStream(to);
        try
        {
            byte[] buffer = new byte[1 << 16];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        }
        finally
        {
            out.close();
        }
    }
}
