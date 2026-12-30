package com.local.waylith.port;

import android.app.ActivityManager;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.ProxyInfo;
import android.net.Uri;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Build;
import android.os.Debug;
import android.os.Environment;
import android.os.StatFs;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Pure-Java backend for Port17 Launcher:
 *   1. Key-value config management for game/mobile.txt and game/runtime.env (GC/JIT/memory/ASTC/FPS).
 *   2. Modpack profile manager (save/switch/import .xml & .rml/delete) + dependency & ModPrep v16 pre-check.
 *   3. Smart texture compression: ASTC 4x4 settings + reversible offline oversized-PNG compressor with backup/restore.
 *   4. Built-in offline AI translation scanner & OpenAI-compatible batch translator (writes Port17_AI_*.xml sidecars).
 */
final class LauncherBackend
{
    static final String AI_FILE_PREFIX = "Port17_AI_";

    interface ProgressCallback
    {
        void onProgress(int percent, String logLine);
    }

    static final String RECOMMENDED_GAME = "1.7.5041";

    static final class DashboardStats
    {
        String gameVersion;
        GameVersionInfo activeVersion;
        List<SaveFileInfo> saves = Collections.emptyList();
        String rulesHash;
        boolean gameReady;
        int activeModCount;
        int installedModCount;
        int saveCount;
        long saveBytes;
        long availRamMb;
        long totalRamMb;
        long launcherPssMb;
        boolean gameProcessRunning;
        long freeStorageMb;
        long totalStorageMb;
        long textureCacheBytes;
        long shaderCacheBytes;
        long bundleCacheBytes;
        long patchCacheBytes;
        long vkPipelineBytes;
        String lastBootSeconds;
        boolean detailsLoaded;
    }

    static final class DuplicateCopy
    {
        File dir;
        String folderName;
        long sizeBytes;
        long lastModified;
        boolean has17;
        boolean keepRecommended;
    }

    static final class DuplicateGroup
    {
        String packageId;
        String displayName;
        final List<DuplicateCopy> copies = new ArrayList<DuplicateCopy>();
    }

    static final class ModImportResult
    {
        int importedMods;
        String failure="";
        int extractedFiles;
        long extractedBytes;
        final List<String> modNames = new ArrayList<String>();
    }

    static final class ModpackInfo
    {
        String name;
        File file;
        int modCount;
        long lastModified;
        boolean isRml;
    }

    static final class ModMeta
    {
        String packageId;
        String name;
        File dir;
        boolean hasPrepStamp;
        String prepRuleLine;
        int dllCount;
        boolean hasCnFolder;
    }

    static final class PrecheckReport
    {
        int activeCount;
        int installedMatched;
        int missingCount;
        int modsWithAssemblies;
        int preppedV16Count;
        int needPrepCount;
        final List<String> missingIds = new ArrayList<String>();
        final List<String> duplicateIds = new ArrayList<String>();
        final List<String> unpreppedMods = new ArrayList<String>();
    }

    static final class TextureScanResult
    {
        int scannedMods;
        int totalPngs;
        long totalPngBytes;
        int oversizedCount;
        long oversizedBytes;
        int backedUpCount;
        int skippedDdsCount;
        int skippedUnsafeCount;
        int pairedMaskCount;
        long estimatedVramSavedBytes;
        final List<File> oversizedFiles = new ArrayList<File>();
    }

    static final class TextureBackupAudit
    {
        int totalBackedUp;
        int maskMismatchCount;
        int nonMod4Count;
        int ddsConflictCount;
        int unsafePathOrAspectCount;
        int unchangedBackupCount;
        int problemFileCount;
    }

    static final class MissingTranslationEntry
    {
        String scope;      // "Keyed" or "DefInjected/<DefType>"
        String key;        // Keyed tag or "<defName>.label" / "<defName>.description"
        String sourceText;
    }

    static final class ModTranslationStatus
    {
        ModMeta mod;
        int totalSourceEntries;
        int missingEntriesCount;
        int aiFileCount;
        final List<MissingTranslationEntry> missingEntries = new ArrayList<MissingTranslationEntry>();
    }

    static final class EditableTranslationItem
    {
        String modId;
        String modName;
        File modDir;
        String scope;
        String key;
        String sourceText;
        String translatedText;
        File file;
        boolean fromAiFile;
        boolean skipped;
    }

    // ---- Paths ----

    static File extDir(Context c)
    {
        return c.getExternalFilesDir(null);
    }

    static File gameDir(Context c)
    {
        return new File(extDir(c), "game");
    }

    // One installation per Mods directory. A user deletion must stay deleted.
    static synchronized void installBundledTPS(Context c)
    {
        if (LauncherTaskManager.hasExclusiveGameCoreTask() || isGameProcessRunning(c)) return;
        File dir=modsDir(c);
        if (new File(dir,".rimegua-tps-installed-1").exists() &&
            (!new File(dir,"RimeGuaTPS/About").isDirectory() || new File(dir,"RimeGuaTPS/About/Preview.png").exists())) return;
        try (GameFiles guard=new GameFiles(c)) { seedTPS(c); }
        catch (IOException ignored) { } // Game/installer owns this path. Retry on next dashboard refresh.
    }

    private static final String TPS_ID="rimegua.mobile.tps";
    static String bundledTPS(Context c) {
        try(InputStream in=c.getAssets().open("bundled/RimeGuaTPS/About/About.xml")) {
            ModIdentity.Metadata m=ModIdentity.parse(in);
            if(TPS_ID.equals(m.id) && !m.version.isEmpty()) return m.version;
        } catch(IOException ignored) {}
        return "不可用";
    }
    static String installedTPS(Context c) {
        File dir=new File(modsDir(c),"RimeGuaTPS");
        if(!dir.exists()) return "未安装";
        try {
            ModIdentity.Metadata m=ModIdentity.read(dir);
            if(TPS_ID.equals(m.id) && !m.version.isEmpty()) return m.version;
        } catch(IOException ignored) {}
        return "未识别";
    }

    static synchronized void updateTPS(Context c) throws IOException {
        try (GameFiles guard=new GameFiles(c)) {
            File root=modsDir(c), active=new File(root,"RimeGuaTPS");
            if (!root.isDirectory()) throw new IOException("请先导入游戏");
            File[] all=root.listFiles();
            if(all==null) throw new IOException("无法读取模组目录");
            for (File f:all) {
                if(!f.isDirectory() || f.getName().startsWith(".")) continue;
                boolean match=ModIdentity.matches(f,TPS_ID);
                if (f.equals(active) && !match) throw new IOException("目录被其他模组占用，已保留原文件");
                if (!f.equals(active) && match) throw new IOException("已在 "+f.getName()+" 安装独立版本，请从原目录管理");
            }
            File stage=java.nio.file.Files.createTempDirectory(new File(extDir(c),"launcher").toPath(),"tps-next-").toFile();
            VersionMoves tx=new VersionMoves(extDir(c),versionsDir(c));
            try {
                stageTPS(c,stage);
                tx.begin();
                try {
                    if(active.exists()) LaunchProfile.archive(tx,c,active);
                    tx.move(stage,active);
                    tx.finish();
                } catch(IOException e) {tx.recover();throw e;}
                invalidateModIndexCache(c);
            } finally {
                if(!new File(versionsDir(c),".switch-pending").exists() && stage.exists()) deleteRecursive(stage);
            }
        }
    }

    private static void seedTPS(Context c)
    {
        if (extDir(c) == null || !new File(gameDir(c), "Data/Core").isDirectory()) return;
        File root = modsDir(c);
        File done = new File(root, ".rimegua-tps-installed-1");
        if (done.exists()) {
            File about = new File(root,"RimeGuaTPS/About");
            File preview = new File(about,"Preview.png");
            if (!about.isDirectory() || preview.exists()) return;
            try {
                if(!ModIdentity.matches(about.getParentFile(),TPS_ID)) return;
                File part = File.createTempFile(".tps-", ".tmp", about);
                try (java.io.InputStream image = c.getAssets().open("bundled/RimeGuaTPS/About/Preview.png")) {
                    java.nio.file.Files.copy(image, part.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    java.nio.file.Files.move(part.toPath(),preview.toPath());
                } finally { part.delete(); }
            } catch (Exception e) { android.util.Log.w("RimeGua","TPS cover deferred",e); }
            return;
        }
        File temp = null;
        try {
            if (!root.isDirectory() && !root.mkdirs()) return;
            File dest = new File(root, "RimeGuaTPS");
            if (dest.exists()) {done.createNewFile();return;}
            File[] dirs=root.listFiles();
            if(dirs==null) return;
            for(File dir:dirs) {
                if(dir.isDirectory() && !dir.getName().startsWith(".") && ModIdentity.matches(dir,TPS_ID)) {
                    done.createNewFile();
                    return;
                }
            }
            temp = java.nio.file.Files.createTempDirectory(root.toPath(), ".tps-").toFile();
            stageTPS(c,temp);
            if (LauncherTaskManager.hasExclusiveGameCoreTask() || dest.exists()) return;
            if (temp.renameTo(dest)) { temp=null; done.createNewFile(); }
        } catch (Exception e) {
            android.util.Log.w("RimeGua", "TPS installation deferred", e);
        } finally {
            if (temp!=null) deleteRecursive(temp);
        }
    }

    private static void stageTPS(Context c,File temp) throws IOException {
            byte[] buf = new byte[32768];
            for (String name : new String[]{"About/About.xml","About/Preview.png","1.7/Assemblies/RimeGuaTPS.dll"}) {
                File f = new File(temp, name);
                if (!f.getParentFile().isDirectory() && !f.getParentFile().mkdirs()) throw new java.io.IOException("Cannot stage TPS");
                try (java.io.InputStream in = c.getAssets().open("bundled/RimeGuaTPS/"+name);
                     java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                    int n;
                    while ((n=in.read(buf))!=-1) out.write(buf,0,n);
                }
                if (f.length()==0) throw new java.io.IOException("Empty TPS asset");
            }
            ModIdentity.Metadata m=ModIdentity.read(temp);
            if(!TPS_ID.equals(m.id) || m.version.isEmpty()) throw new IOException("内置 TPS+ 信息不完整");
    }

    static File modsDir(Context c)
    {
        return new File(gameDir(c), "Mods");
    }

    static File rwUserDir(Context c)
    {
        return new File(extDir(c), "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios");
    }

    static File modsConfigFile(Context c)
    {
        return new File(rwUserDir(c), "Config/ModsConfig.xml");
    }

    static File savesDir(Context c)
    {
        return new File(rwUserDir(c), "Saves");
    }

    static File rimworldModListsDir(Context c)
    {
        File d = new File(rwUserDir(c), "ModLists");
        d.mkdirs();
        return d;
    }

    static File mobileTxtFile(Context c)
    {
        return new File(gameDir(c), "mobile.txt");
    }

    static File runtimeEnvFile(Context c)
    {
        return new File(gameDir(c), "runtime.env");
    }

    static File vulkanTxtFile(Context c)
    {
        return new File(gameDir(c), "vulkan.txt");
    }

    private static String readBuildPropReflect(String fieldName)
    {
        try
        {
            java.lang.reflect.Field f = Build.class.getField(fieldName);
            Object v = f.get(null);
            return v != null ? String.valueOf(v).trim() : "";
        }
        catch (Throwable ignored)
        {
            return "";
        }
    }

    private static String readSystemProperty(String key)
    {
        try
        {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method m = sp.getMethod("get", String.class, String.class);
            Object v = m.invoke(null, key, "");
            return v != null ? String.valueOf(v).trim() : "";
        }
        catch (Throwable ignored)
        {
            return "";
        }
    }

    static final class DeviceHardwareProfile
    {
        boolean isMediaTek;
        boolean isArmMali;
        boolean isDimensityOrMali;
        boolean isLegacyMali;
        boolean isAllBigCoreDimensity;
        boolean isQualcomm;
        boolean isAdreno;
        boolean isSnapdragonOrAdreno;
        boolean isLegacyAdreno;
        int adrenoModel;
        String socName = "Unknown SoC";
        String gpuName = "";
        String detectSignals = "";
        String tierLabel = "标准机型";
    }

    private static volatile DeviceHardwareProfile cachedHwProfile;
    private static volatile long cachedAuditMtime = -1L;
    private static volatile String cachedEglRenderer;
    private static volatile boolean eglProbed;

    static void clearHardwareProfileCache()
    {
        cachedHwProfile = null;
        cachedAuditMtime = -1L;
        cachedEglRenderer = null;
        eglProbed = false;
    }

    private static String probeEglGpuInfo()
    {
        if (eglProbed) return cachedEglRenderer != null ? cachedEglRenderer : "";
        eglProbed = true;
        String result = "";
        EGLDisplay display = null;
        EGLSurface surface = null;
        EGLContext ctx = null;
        try
        {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (display != null && display != EGL14.EGL_NO_DISPLAY)
            {
                int[] vers = new int[2];
                if (EGL14.eglInitialize(display, vers, 0, vers, 1))
                {
                    int[] cfgAttr = new int[] {
                        EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                        EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                        EGL14.EGL_RED_SIZE, 8,
                        EGL14.EGL_GREEN_SIZE, 8,
                        EGL14.EGL_BLUE_SIZE, 8,
                        EGL14.EGL_NONE
                    };
                    EGLConfig[] cfgs = new EGLConfig[1];
                    int[] numCfg = new int[1];
                    if (EGL14.eglChooseConfig(display, cfgAttr, 0, cfgs, 0, 1, numCfg, 0) && numCfg[0] > 0)
                    {
                        int[] pbAttr = new int[] { EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE };
                        surface = EGL14.eglCreatePbufferSurface(display, cfgs[0], pbAttr, 0);
                        int[] ctxAttr = new int[] { EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE };
                        ctx = EGL14.eglCreateContext(display, cfgs[0], EGL14.EGL_NO_CONTEXT, ctxAttr, 0);
                        if (surface != null && surface != EGL14.EGL_NO_SURFACE
                            && ctx != null && ctx != EGL14.EGL_NO_CONTEXT
                            && EGL14.eglMakeCurrent(display, surface, surface, ctx))
                        {
                            String renderer = GLES20.glGetString(GLES20.GL_RENDERER);
                            String vendor = GLES20.glGetString(GLES20.GL_VENDOR);
                            String r = renderer != null ? renderer.trim() : "";
                            String v = vendor != null ? vendor.trim() : "";
                            if (!r.isEmpty())
                            {
                                result = (!v.isEmpty() && !r.toLowerCase(Locale.US).contains(v.toLowerCase(Locale.US)))
                                    ? (v + " " + r) : r;
                            }
                            else if (!v.isEmpty())
                            {
                                result = v;
                            }
                        }
                    }
                }
            }
        }
        catch (Throwable ignored)
        {
            result = "";
        }
        finally
        {
            try
            {
                if (display != null && display != EGL14.EGL_NO_DISPLAY)
                {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                    if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, ctx);
                    if (surface != null && surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface);
                    EGL14.eglTerminate(display);
                }
            }
            catch (Throwable ignored) {}
        }
        cachedEglRenderer = result;
        return result;
    }

    private static String readProcCpuInfoHardware()
    {
        File f = new File("/proc/cpuinfo");
        if (!f.isFile()) return "";
        BufferedReader br = null;
        try
        {
            br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String line;
            int n = 0;
            while ((line = br.readLine()) != null && n++ < 96)
            {
                String low = line.toLowerCase(Locale.US);
                if (low.startsWith("hardware"))
                {
                    int idx = line.indexOf(':');
                    if (idx >= 0) return line.substring(idx + 1).trim();
                }
            }
        }
        catch (Throwable ignored) {}
        finally
        {
            if (br != null) { try { br.close(); } catch (Throwable ignored) {} }
        }
        return "";
    }

    private static boolean hasMaliDriverLibs()
    {
        String[] libs = new String[] {
            "/vendor/lib64/egl/libGLES_mali.so",
            "/system/vendor/lib64/egl/libGLES_mali.so",
            "/vendor/lib64/hw/vulkan.mali.so",
            "/vendor/lib64/hw/vulkan.mtk.so"
        };
        for (int i = 0; i < libs.length; i++)
        {
            try
            {
                if (new File(libs[i]).exists()) return true;
            }
            catch (Throwable ignored) {}
        }
        try
        {
            File hwDir = new File("/vendor/lib64/hw");
            File[] children = hwDir.isDirectory() ? hwDir.listFiles() : null;
            if (children != null)
            {
                for (int i = 0; i < children.length; i++)
                {
                    File sub = children[i];
                    if (sub != null && sub.isDirectory())
                    {
                        if (new File(sub, "vulkan.mali.so").exists() || new File(sub, "vulkan.mtk.so").exists())
                        {
                            return true;
                        }
                    }
                }
            }
        }
        catch (Throwable ignored) {}
        return false;
    }

    /**
     * Pure classification helper taking raw hardware probe signals (unit-testable on desktop JVM).
     * Distinguishes MediaTek Dimensity, ARM Mali/Immortalis, Legacy Mali (G52/G57/G68/G76/G77/G78),
     * and All-Big-Core Dimensity (9300/9400/8400) even when Build.HARDWARE is masked.
     */
    static DeviceHardwareProfile analyzeHardwareSignals(
        String displaySoc,
        String socBlob,
        String eglGpu,
        String auditGpu,
        boolean hasMaliDriver,
        String cpuinfoHw)
    {
        DeviceHardwareProfile p = new DeviceHardwareProfile();
        p.socName = (displaySoc != null && !displaySoc.trim().isEmpty()) ? displaySoc.trim() : "Unknown SoC";
        String bestGpu = (auditGpu != null && !auditGpu.trim().isEmpty() && !"?".equals(auditGpu.trim()))
            ? auditGpu.trim()
            : (eglGpu != null ? eglGpu.trim() : "");
        p.gpuName = bestGpu;

        String socLow = ((socBlob != null ? socBlob : "") + " " + (cpuinfoHw != null ? cpuinfoHw : "")).toLowerCase(Locale.US);
        String gpuLow = ((eglGpu != null ? eglGpu : "") + " " + (auditGpu != null ? auditGpu : "")).toLowerCase(Locale.US);
        String allLow = socLow + " " + gpuLow;

        List<String> sigs = new ArrayList<String>();
        boolean socMtk = socLow.contains("mediatek") || socLow.contains("dimensity") || socLow.contains("helio")
            || Pattern.compile("(^|[^a-z0-9])(mt6[0-9]{3}|k6[89][0-9]{2})").matcher(socLow).find();
        if (socMtk) sigs.add("SoC属性");

        boolean cpuMtk = cpuinfoHw != null && (cpuinfoHw.toLowerCase(Locale.US).contains("mt6")
            || cpuinfoHw.toLowerCase(Locale.US).contains("mediatek")
            || cpuinfoHw.toLowerCase(Locale.US).contains("dimensity"));
        if (cpuMtk) sigs.add("cpuinfo");

        boolean eglMali = eglGpu != null && (eglGpu.toLowerCase(Locale.US).contains("mali")
            || eglGpu.toLowerCase(Locale.US).contains("immortalis"));
        if (eglMali) sigs.add("EGL");

        boolean auditMali = auditGpu != null && (auditGpu.toLowerCase(Locale.US).contains("mali")
            || auditGpu.toLowerCase(Locale.US).contains("immortalis")
            || auditGpu.toLowerCase(Locale.US).contains("0x13b5"));
        if (auditMali) sigs.add("Vulkan日志");

        if (hasMaliDriver) sigs.add("Mali驱动库");

        boolean propMali = socLow.contains("mali") || socLow.contains("immortalis");
        if (propMali && !eglMali && !auditMali) sigs.add("EGL属性");

        p.isMediaTek = socMtk || cpuMtk;
        p.isArmMali = eglMali || auditMali || hasMaliDriver || propMali;
        p.isDimensityOrMali = p.isMediaTek || p.isArmMali;

        p.isLegacyMali = Pattern.compile("mali[-_\\s]*g(51|52|57|68|71|72|76|77|78)\\b").matcher(allLow).find()
            || Pattern.compile("mt6(7[0-9]{2}|833|853|873|877|885|889|891|893)").matcher(allLow).find()
            || allLow.contains("helio");

        p.isAllBigCoreDimensity = Pattern.compile("mt69(89|91)|mt6899|dimensity\\s*(9300|9400|8400)").matcher(allLow).find()
            || (p.isMediaTek && (allLow.contains("9300") || allLow.contains("9400") || allLow.contains("8400")));

        // Qualcomm Snapdragon / Adreno multi-signal detection (mutually exclusive with MediaTek/Mali)
        if (!p.isDimensityOrMali)
        {
            boolean socQcom = socLow.contains("qualcomm") || socLow.contains("qcom") || socLow.contains("snapdragon")
                || Pattern.compile("(^|[^a-z0-9])(sm[0-9]{4}|sdm[0-9]{3}|msm[0-9]{4}|apq[0-9]{4}|qcs[0-9]{4}|qcm[0-9]{4})").matcher(socLow).find()
                || Pattern.compile("\\b(kona|lahaina|taro|kalama|pineapple|sun|cliffs|crow|bengal|holi|blair|parrot|ravelin|volcano|pitti|kera|waipio|cape|ukee|neo|tuna)\\b").matcher(socLow).find();
            if (socQcom) sigs.add("SoC属性");

            String cpuLow = cpuinfoHw != null ? cpuinfoHw.toLowerCase(Locale.US) : "";
            boolean cpuQcom = !cpuLow.isEmpty() && (cpuLow.contains("qualcomm") || cpuLow.contains("qcom")
                || cpuLow.contains("snapdragon")
                || Pattern.compile("(^|[^a-z0-9])(sm[0-9]{4}|sdm[0-9]{3})").matcher(cpuLow).find());
            if (cpuQcom) sigs.add("cpuinfo");

            boolean eglAdreno = eglGpu != null && eglGpu.toLowerCase(Locale.US).contains("adreno");
            if (eglAdreno) sigs.add("EGL");

            boolean auditAdreno = auditGpu != null && (auditGpu.toLowerCase(Locale.US).contains("adreno")
                || auditGpu.toLowerCase(Locale.US).contains("0x5143"));
            if (auditAdreno) sigs.add("Vulkan日志");

            boolean propAdreno = socLow.contains("adreno");
            if (propAdreno && !eglAdreno && !auditAdreno) sigs.add("EGL属性");

            p.isQualcomm = socQcom || cpuQcom;
            p.isAdreno = eglAdreno || auditAdreno || propAdreno;
            p.isSnapdragonOrAdreno = p.isQualcomm || p.isAdreno;

            if (p.isSnapdragonOrAdreno)
            {
                Pattern adrenoPat = Pattern.compile("adreno\\s*(?:\\(tm\\)|tm)?\\s*[-_]?\\s*([0-9]{3})");
                java.util.regex.Matcher am = adrenoPat.matcher(gpuLow);
                boolean matchedAdreno = am.find();
                if (!matchedAdreno)
                {
                    am = adrenoPat.matcher(allLow);
                    matchedAdreno = am.find();
                }
                if (matchedAdreno)
                {
                    try { p.adrenoModel = Integer.parseInt(am.group(1)); } catch (Throwable ignored) {}
                }
                // Adreno 6xx/7xx (<800) or SM6xxx/SM7xxx/SM81xx..SM86xx (pre-8 Elite) require CPU BC7 atlas encode + verify
                boolean socPre8xx = Pattern.compile("(^|[^a-z0-9])(sm[67][0-9]{3}|sm8[1-6][0-9]{2}|sdm[678][0-9]{2})").matcher(socLow).find();
                p.isLegacyAdreno = (p.adrenoModel > 0 && p.adrenoModel < 800)
                    || (p.adrenoModel == 0 && socPre8xx);
            }
        }

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sigs.size(); i++)
        {
            if (i > 0) sb.append('+');
            sb.append(sigs.get(i));
        }
        p.detectSignals = sb.toString();

        if (p.isDimensityOrMali)
        {
            if (p.isLegacyMali)
            {
                p.tierLabel = "老款 Mali";
            }
            else if (p.isAllBigCoreDimensity)
            {
                p.tierLabel = "全大核天玑";
            }
            else
            {
                p.tierLabel = "天玑 / Mali";
            }
        }
        else if (p.isSnapdragonOrAdreno)
        {
            if (p.adrenoModel > 0)
            {
                p.tierLabel = "Adreno " + p.adrenoModel;
            }
            else if (p.isLegacyAdreno)
            {
                p.tierLabel = "Adreno 6xx/7xx";
            }
            else
            {
                p.tierLabel = "骁龙 / Adreno";
            }
        }
        else
        {
            p.tierLabel = "标准机型";
        }
        return p;
    }

    static DeviceHardwareProfile detectHardwareProfile(Context c)
    {
        File auditFile = (c != null) ? new File(new File(extDir(c), "logs"), "engine_audit.txt") : null;
        long auditMtime = (auditFile != null && auditFile.isFile()) ? auditFile.lastModified() : -1L;
        DeviceHardwareProfile cached = cachedHwProfile;
        if (cached != null)
        {
            // If engine_audit.txt arrived or updated after a pre-game probe that lacked GPU/model info, re-probe once.
            boolean shouldRefresh = auditMtime > 0L && auditMtime != cachedAuditMtime
                && (cached.gpuName == null || cached.gpuName.isEmpty()
                    || (!cached.isDimensityOrMali && !cached.isSnapdragonOrAdreno)
                    || (cached.isSnapdragonOrAdreno && cached.adrenoModel == 0));
            if (!shouldRefresh) return cached;
        }

        String mfg = readBuildPropReflect("SOC_MANUFACTURER");
        String model = readBuildPropReflect("SOC_MODEL");
        String mtkPlat = readSystemProperty("ro.mediatek.platform");
        String vendorMtkPlat = readSystemProperty("ro.vendor.mediatek.platform");
        String boardPlat = readSystemProperty("ro.board.platform");
        String chipName = readSystemProperty("ro.hardware.chipname");
        String socMfgProp = readSystemProperty("ro.soc.manufacturer");
        String socModelProp = readSystemProperty("ro.soc.model");
        String hwEgl = readSystemProperty("ro.hardware.egl");
        String hwVk = readSystemProperty("ro.hardware.vulkan");

        StringBuilder socBlob = new StringBuilder();
        socBlob.append(mfg).append(' ').append(model).append(' ');
        socBlob.append(Build.HARDWARE != null ? Build.HARDWARE : "").append(' ');
        socBlob.append(Build.BOARD != null ? Build.BOARD : "").append(' ');
        socBlob.append(Build.PRODUCT != null ? Build.PRODUCT : "").append(' ');
        socBlob.append(Build.DEVICE != null ? Build.DEVICE : "").append(' ');
        socBlob.append(mtkPlat).append(' ').append(vendorMtkPlat).append(' ');
        socBlob.append(boardPlat).append(' ').append(chipName).append(' ');
        socBlob.append(socMfgProp).append(' ').append(socModelProp).append(' ');
        socBlob.append(hwEgl).append(' ').append(hwVk);

        String displaySoc;
        if (!model.isEmpty()) displaySoc = (mfg.isEmpty() ? "" : (mfg + " ")) + model;
        else if (!socModelProp.isEmpty()) displaySoc = (socMfgProp.isEmpty() ? "" : (socMfgProp + " ")) + socModelProp;
        else if (!mtkPlat.isEmpty()) displaySoc = mtkPlat;
        else if (!boardPlat.isEmpty()) displaySoc = boardPlat;
        else displaySoc = (Build.HARDWARE != null && !Build.HARDWARE.isEmpty()) ? Build.HARDWARE : "Unknown SoC";

        String auditGpu = "";
        if (c != null)
        {
            String audit = readUtf8(new File(new File(extDir(c), "logs"), "engine_audit.txt"));
            if (!audit.isEmpty())
            {
                for (String line : audit.split("\r?\n"))
                {
                    if (line.contains("GPU 设备") && line.contains("="))
                    {
                        auditGpu = line.substring(line.indexOf('=') + 1).trim();
                        break;
                    }
                }
            }
        }
        String eglGpu = probeEglGpuInfo();
        boolean hasMaliLib = hasMaliDriverLibs();
        String cpuHw = readProcCpuInfoHardware();

        DeviceHardwareProfile profile = analyzeHardwareSignals(displaySoc, socBlob.toString(), eglGpu, auditGpu, hasMaliLib, cpuHw);
        cachedAuditMtime = auditMtime;
        cachedHwProfile = profile;
        return profile;
    }

    static boolean isMediaTekOrMaliDevice(Context c)
    {
        return detectHardwareProfile(c).isDimensityOrMali;
    }

    static boolean isSnapdragonOrAdrenoDevice(Context c)
    {
        return detectHardwareProfile(c).isSnapdragonOrAdreno;
    }

    static String describeChipAndGpu(Context c)
    {
        DeviceHardwareProfile hw = detectHardwareProfile(c);
        String base = hw.gpuName.isEmpty() ? hw.socName : (hw.socName + " · " + hw.gpuName);
        if (hw.isDimensityOrMali || hw.isSnapdragonOrAdreno)
        {
            String sig = hw.detectSignals.isEmpty() ? "" : (" [" + hw.detectSignals + "]");
            return base + " · " + hw.tierLabel + sig;
        }
        return base;
    }

    static boolean isHardwareGuardUnlocked(Context c)
    {
        if (c == null) return false;
        File uif = uiConfigFile(c);
        String v = getKv(uif, "chip_guard_unlocked", "");
        if (!v.isEmpty()) return "1".equals(v);
        return "1".equals(getKv(uif, "dimensity_guard_unlocked", "0"));
    }

    static void setHardwareGuardUnlocked(Context c, boolean unlocked, long totalRamMb)
    {
        if (c == null) return;
        File uif = uiConfigFile(c);
        String v = unlocked ? "1" : "0";
        setKv(uif, "chip_guard_unlocked", v);
        setKv(uif, "dimensity_guard_unlocked", v);
        if (!unlocked)
        {
            enforceHardwareGuardIfActive(c, totalRamMb);
        }
    }

    static final String CHIP_MODE_SNAPDRAGON = "snapdragon";
    static final String CHIP_MODE_DIMENSITY = "dimensity";

    static String getRecommendedChipMode(Context c)
    {
        return detectHardwareProfile(c).isDimensityOrMali ? CHIP_MODE_DIMENSITY : CHIP_MODE_SNAPDRAGON;
    }

    static String getActiveChipMode(Context c)
    {
        if (c != null)
        {
            String saved = getKv(uiConfigFile(c), "chip_mode", "");
            if (CHIP_MODE_DIMENSITY.equals(saved)) return CHIP_MODE_DIMENSITY;
            if (CHIP_MODE_SNAPDRAGON.equals(saved)) return CHIP_MODE_SNAPDRAGON;
        }
        return getRecommendedChipMode(c);
    }

    static boolean isDimensityModeActive(Context c)
    {
        return CHIP_MODE_DIMENSITY.equals(getActiveChipMode(c));
    }

    static boolean isSnapdragonModeActive(Context c)
    {
        return CHIP_MODE_SNAPDRAGON.equals(getActiveChipMode(c));
    }

    static String chipModeLabel(String mode)
    {
        return CHIP_MODE_DIMENSITY.equals(mode) ? "天玑模式" : "骁龙模式";
    }

    static String shortChipTag(Context c)
    {
        DeviceHardwareProfile hw = detectHardwareProfile(c);
        if (hw.adrenoModel > 0) return "Adreno " + hw.adrenoModel;
        if (hw.gpuName != null && !hw.gpuName.isEmpty())
        {
            String g = hw.gpuName.replace("Qualcomm ", "").replace("ARM ", "").replace("(TM) ", "").trim();
            if (!g.isEmpty()) return g;
        }
        return hw.socName;
    }

    static void setActiveChipMode(Context c, String mode, long totalRamMb)
    {
        if (c == null) return;
        String norm = CHIP_MODE_DIMENSITY.equals(mode) ? CHIP_MODE_DIMENSITY : CHIP_MODE_SNAPDRAGON;
        File uif = uiConfigFile(c);
        setKv(uif, "chip_mode", norm);
        setKv(uif, "chip_guard_unlocked", "0");
        setKv(uif, "dimensity_guard_unlocked", "0");
        if (CHIP_MODE_DIMENSITY.equals(norm))
        {
            applyDimensityMaliPreset(c, totalRamMb);
        }
        else
        {
            applySnapdragonPreset(c, totalRamMb);
        }
    }

    static void applySnapdragonPreset(Context c, long totalRamMb)
    {
        if (c == null) return;
        File uif = uiConfigFile(c);
        setKv(uif, "chip_mode", CHIP_MODE_SNAPDRAGON);
        setKv(uif, "chip_guard_unlocked", "0");
        setKv(uif, "dimensity_guard_unlocked", "0");

        DeviceHardwareProfile hw = detectHardwareProfile(c);
        DeviceHardwareProfile eff = hw;
        if (!hw.isSnapdragonOrAdreno)
        {
            eff = new DeviceHardwareProfile();
            eff.isSnapdragonOrAdreno = true;
            eff.isQualcomm = true;
            eff.isAdreno = true;
            eff.socName = hw.socName;
            eff.gpuName = hw.gpuName;
        }
        // Clean Dimensity-specific W^X override when switching back to Snapdragon mode
        removeKv(runtimeEnvFile(c), "DOTNET_EnableWriteXorExecute");
        enforceSnapdragonGuardIfProfile(c, eff, totalRamMb);
    }

    static boolean isDimensityGuardUnlocked(Context c)
    {
        return isHardwareGuardUnlocked(c);
    }

    static void setDimensityGuardUnlocked(Context c, boolean unlocked, long totalRamMb)
    {
        setHardwareGuardUnlocked(c, unlocked, totalRamMb);
    }

    static boolean isDimensityGuardActive(Context c)
    {
        return isDimensityModeActive(c) && !isHardwareGuardUnlocked(c);
    }

    static boolean isSnapdragonGuardActive(Context c)
    {
        return isSnapdragonModeActive(c) && !isHardwareGuardUnlocked(c);
    }

    /** Unified hardware safety guardrail entrypoint respecting active chip mode (Snapdragon / Dimensity). */
    static List<String> enforceHardwareGuardIfActive(Context c, long totalRamMb)
    {
        if (c == null || isHardwareGuardUnlocked(c)) return Collections.emptyList();
        DeviceHardwareProfile hw = detectHardwareProfile(c);
        if (isDimensityModeActive(c))
        {
            DeviceHardwareProfile eff = hw;
            if (!hw.isDimensityOrMali)
            {
                eff = new DeviceHardwareProfile();
                eff.isDimensityOrMali = true;
                eff.isMediaTek = true;
                eff.isArmMali = true;
                eff.socName = hw.socName;
                eff.gpuName = hw.gpuName;
            }
            return enforceDimensityGuardIfProfile(c, eff, totalRamMb);
        }
        DeviceHardwareProfile eff = hw;
        if (!hw.isSnapdragonOrAdreno)
        {
            eff = new DeviceHardwareProfile();
            eff.isSnapdragonOrAdreno = true;
            eff.isQualcomm = true;
            eff.isAdreno = true;
            eff.socName = hw.socName;
            eff.gpuName = hw.gpuName;
        }
        return enforceSnapdragonGuardIfProfile(c, eff, totalRamMb);
    }

    /**
     * Automatically sanitizes crash-prone or Mali-only settings on detected Qualcomm Snapdragon / Adreno devices
     * whenever the safety guardrail is active (not explicitly unlocked by a developer).
     */
    static List<String> enforceSnapdragonGuardIfActive(Context c, long totalRamMb)
    {
        if (c == null) return Collections.emptyList();
        return enforceSnapdragonGuardIfProfile(c, detectHardwareProfile(c), totalRamMb);
    }

    static List<String> enforceSnapdragonGuardIfProfile(Context c, DeviceHardwareProfile hw, long totalRamMb)
    {
        List<String> fixed = new ArrayList<String>();
        if (c == null || hw == null || !hw.isSnapdragonOrAdreno || isHardwareGuardUnlocked(c))
        {
            return fixed;
        }

        boolean lowRam8g = totalRamMb > 0L && totalRamMb <= 8500L;

        // 1. Vulkan interposer protection (game/vulkan.txt): prevent Mali-only hacks & keep Adreno pipeline cache
        File vkf = vulkanTxtFile(c);
        if ("1".equals(getKv(vkf, "barriers", "")))
        {
            removeKv(vkf, "barriers");
            fixed.add("barriers=auto");
        }
        if ("1".equals(getKv(vkf, "depth24", "")))
        {
            removeKv(vkf, "depth24");
            fixed.add("depth24=auto");
        }
        if ("0".equals(getKv(vkf, "pipelinecache", "")))
        {
            removeKv(vkf, "pipelinecache");
            fixed.add("pipelinecache=auto");
        }

        // 2. Engine / Atlas / Swap / JIT protection (game/mobile.txt)
        File mob = mobileTxtFile(c);
        if ("1".equals(getKv(mob, "plainIcons", "auto")))
        {
            setKv(mob, "plainIcons", "auto");
            fixed.add("plainIcons=auto");
        }
        // Adreno supports native BC7; clean stale ASTC overrides so config stays tidy
        boolean astcDirty = !getKv(mob, "astc", "").isEmpty()
            || !getKv(mob, "astcQuality", "").isEmpty()
            || !getKv(mob, "astcThreads", "").isEmpty()
            || !getKv(mob, "astcCacheMB", "").isEmpty();
        if (astcDirty)
        {
            removeKv(mob, "astc");
            removeKv(mob, "astcQuality");
            removeKv(mob, "astcThreads");
            removeKv(mob, "astcCacheMB");
            fixed.add("astc=native_bc7");
        }
        if ("0".equals(getKv(mob, "atlasCheck", "1")))
        {
            setKv(mob, "atlasCheck", "1");
            fixed.add("atlasCheck=1");
        }
        if ("1".equals(getKv(mob, "gpuTextureBuild", "auto")))
        {
            setKv(mob, "gpuTextureBuild", "auto");
            fixed.add("gpuTextureBuild=auto");
        }
        if (hw.isLegacyAdreno)
        {
            // Adreno 6xx/7xx (<800) GPU BC7 atlas encoder reads incomplete pages -> keep auto/CPU + verify ON
            if ("0".equals(getKv(mob, "atlasCpuEncode", "auto")))
            {
                setKv(mob, "atlasCpuEncode", "auto");
                fixed.add("atlasCpuEncode=auto(adreno<800)");
            }
            if ("0".equals(getKv(mob, "atlasVerify", "auto")))
            {
                setKv(mob, "atlasVerify", "auto");
                fixed.add("atlasVerify=auto(adreno<800)");
            }
        }
        if ("0".equals(getKv(mob, "trimAfterLoad", "1")))
        {
            setKv(mob, "trimAfterLoad", "1");
            fixed.add("trimAfterLoad=1");
        }
        if ("1".equals(getKv(mob, "multicoreJit", "0")))
        {
            setKv(mob, "multicoreJit", "0");
            fixed.add("multicoreJit=0");
        }
        String rawCold = getKv(mob, "coldTextureMinutes", "10");
        if ("0".equals(rawCold))
        {
            String recCold = lowRam8g ? "5" : "10";
            setKv(mob, "coldTextureMinutes", recCold);
            fixed.add("coldTextureMinutes=" + recCold);
        }
        else if (lowRam8g)
        {
            try
            {
                if (Integer.parseInt(rawCold) > 5)
                {
                    setKv(mob, "coldTextureMinutes", "5");
                    fixed.add("coldTextureMinutes=5");
                }
            }
            catch (Throwable ignored) {}
        }
        int maxSwapLimit = lowRam8g ? 256 : 512;
        String rawSwap = getKv(mob, "trimSwapLimit", "");
        if (!rawSwap.isEmpty())
        {
            try
            {
                if (Integer.parseInt(rawSwap) > maxSwapLimit)
                {
                    setKv(mob, "trimSwapLimit", String.valueOf(maxSwapLimit));
                    fixed.add("trimSwapLimit=" + maxSwapLimit);
                }
            }
            catch (Throwable ignored) {}
        }
        else if (lowRam8g)
        {
            setKv(mob, "trimSwapLimit", "256");
            fixed.add("trimSwapLimit=256");
        }
        int maxTempKeep = lowRam8g ? 16 : (totalRamMb > 12800L ? 64 : 32);
        String rawTemp = getKv(mob, "keepTemporaries", "");
        if (!rawTemp.isEmpty())
        {
            try
            {
                int kt = Integer.parseInt(rawTemp);
                if (kt <= 0 || kt > maxTempKeep)
                {
                    setKv(mob, "keepTemporaries", String.valueOf(maxTempKeep));
                    fixed.add("keepTemporaries=" + maxTempKeep);
                }
            }
            catch (Throwable ignored) {}
        }
        else if (lowRam8g)
        {
            setKv(mob, "keepTemporaries", "16");
            fixed.add("keepTemporaries=16");
        }

        // 3. VRAM budget safety cap (game/vram.txt): block unlimited on all Snapdragon; cap <=4G on <=12.8G (<=3G on <=8.5G)
        String rawVram = readVramBudgetSetting(c);
        if (!"auto".equals(rawVram))
        {
            long vramMb = 0L;
            try { vramMb = Long.parseLong(rawVram); } catch (Throwable ignored) { vramMb = 0L; }
            if (vramMb <= 0L)
            {
                writeVramBudgetSetting(c, "auto");
                fixed.add("vram=auto(no_unlimited)");
            }
            else if (totalRamMb <= 12800L)
            {
                long maxSafeVram = lowRam8g ? 3072L : 4096L;
                if (vramMb > maxSafeVram)
                {
                    writeVramBudgetSetting(c, "auto");
                    fixed.add("vram=auto");
                }
            }
        }

        // 4. CoreCLR GC headroom on <= 8.5 GB Snapdragon devices (game/runtime.env)
        if (lowRam8g)
        {
            File env = runtimeEnvFile(c);
            if ("0x4000000".equalsIgnoreCase(getKv(env, "DOTNET_GCgen0size", "")))
            {
                setKv(env, "DOTNET_GCgen0size", "0x2000000");
                fixed.add("GCgen0size=32M");
            }
            String rawGc = getKv(env, "DOTNET_GCConserveMemory", "");
            if (rawGc.isEmpty() || "0".equals(rawGc) || "5".equals(rawGc))
            {
                setKv(env, "DOTNET_GCConserveMemory", "7");
                fixed.add("GCConserveMemory=7");
            }
        }
        return fixed;
    }

    /**
     * Automatically sanitizes crash-prone settings on detected MediaTek Dimensity / ARM Mali devices
     * whenever the safety guardrail is active (not explicitly unlocked by a developer).
     * Returns a list of sanitized item descriptions for diagnostics/tests.
     */
    static List<String> enforceDimensityGuardIfActive(Context c, long totalRamMb)
    {
        if (c == null) return Collections.emptyList();
        return enforceDimensityGuardIfProfile(c, detectHardwareProfile(c), totalRamMb);
    }

    static List<String> enforceDimensityGuardIfProfile(Context c, DeviceHardwareProfile hw, long totalRamMb)
    {
        List<String> fixed = new ArrayList<String>();
        if (c == null || hw == null || !hw.isDimensityOrMali || isDimensityGuardUnlocked(c))
        {
            return fixed;
        }

        // 1. Vulkan interposer protection (game/vulkan.txt)
        File vkf = vulkanTxtFile(c);
        if (!"0".equals(getKv(vkf, "pipelinecache", "")))
        {
            setKv(vkf, "pipelinecache", "0");
            fixed.add("pipelinecache=0");
        }
        File vkCache = vkPipelineCacheFile(c);
        if (vkCache.isFile()) { vkCache.delete(); fixed.add("purge_vk_cache"); }
        File vkLegacy = new File(gameDir(c), "vk_pipeline_cache.bin");
        if (vkLegacy.isFile()) { vkLegacy.delete(); fixed.add("purge_vk_legacy_cache"); }

        if (!"1".equals(getKv(vkf, "barriers", "")))
        {
            setKv(vkf, "barriers", "1");
            fixed.add("barriers=1");
        }
        String rawD24 = getKv(vkf, "depth24", "");
        if (hw.isLegacyMali)
        {
            if (!"1".equals(rawD24))
            {
                setKv(vkf, "depth24", "1");
                fixed.add("depth24=1(legacy_mali)");
            }
        }
        else if ("0".equals(rawD24))
        {
            removeKv(vkf, "depth24");
            fixed.add("depth24=auto");
        }

        // 2. Engine / ASTC / Scheduler / JIT protection (game/mobile.txt)
        File mob = mobileTxtFile(c);
        if ("0".equals(getKv(mob, "astc", "1")))
        {
            setKv(mob, "astc", "1");
            fixed.add("astc=1");
        }
        String rawAt = getKv(mob, "astcThreads", "");
        if (!rawAt.isEmpty())
        {
            try
            {
                if (Integer.parseInt(rawAt) > 2)
                {
                    setKv(mob, "astcThreads", "2");
                    fixed.add("astcThreads=2");
                }
            }
            catch (Throwable ignored) {}
        }
        String rawAq = getKv(mob, "astcQuality", "");
        if ("98".equals(rawAq) || "85".equals(rawAq))
        {
            setKv(mob, "astcQuality", "10");
            fixed.add("astcQuality=10");
        }
        String rawAc = getKv(mob, "astcCacheMB", "");
        if (!rawAc.isEmpty() && !"auto".equalsIgnoreCase(rawAc))
        {
            try
            {
                long acMb = Long.parseLong(rawAc);
                if (acMb > 0L && acMb < 2048L)
                {
                    removeKv(mob, "astcCacheMB");
                    fixed.add("astcCacheMB=auto");
                }
            }
            catch (Throwable ignored) {}
        }
        if ("1".equals(getKv(mob, "gpuTextureBuild", "auto")))
        {
            setKv(mob, "gpuTextureBuild", "auto");
            fixed.add("gpuTextureBuild=auto");
        }
        if ("0".equals(getKv(mob, "plainIcons", "auto")))
        {
            setKv(mob, "plainIcons", "auto");
            fixed.add("plainIcons=auto");
        }
        if ("0".equals(getKv(mob, "trimAfterLoad", "1")))
        {
            setKv(mob, "trimAfterLoad", "1");
            fixed.add("trimAfterLoad=1");
        }
        // Apply Snapdragon 8 Elite 352-mod lessons (MemTrim swap thrash & RenderTexture burst) to Dimensity/Mali:
        int maxSwapLimit = (totalRamMb > 0L && totalRamMb <= 8500L) ? 256 : 512;
        String rawSwap = getKv(mob, "trimSwapLimit", "");
        if (!rawSwap.isEmpty())
        {
            try
            {
                if (Integer.parseInt(rawSwap) > maxSwapLimit)
                {
                    setKv(mob, "trimSwapLimit", String.valueOf(maxSwapLimit));
                    fixed.add("trimSwapLimit=" + maxSwapLimit);
                }
            }
            catch (Throwable ignored) {}
        }
        else if (totalRamMb > 0L && totalRamMb <= 8500L)
        {
            setKv(mob, "trimSwapLimit", "256");
            fixed.add("trimSwapLimit=256");
        }
        int maxTempKeep = (totalRamMb > 0L && totalRamMb <= 8500L) ? 16 : 32;
        String rawTemp = getKv(mob, "keepTemporaries", "");
        if (!rawTemp.isEmpty())
        {
            try
            {
                int kt = Integer.parseInt(rawTemp);
                if (kt <= 0 || kt > maxTempKeep)
                {
                    setKv(mob, "keepTemporaries", String.valueOf(maxTempKeep));
                    fixed.add("keepTemporaries=" + maxTempKeep);
                }
            }
            catch (Throwable ignored) {}
        }
        else if (totalRamMb > 0L && totalRamMb <= 8500L)
        {
            setKv(mob, "keepTemporaries", "16");
            fixed.add("keepTemporaries=16");
        }
        String rawCold = getKv(mob, "coldTextureMinutes", "10");
        if ("0".equals(rawCold))
        {
            String recCold = (totalRamMb > 0L && totalRamMb <= 8500L) ? "5" : "10";
            setKv(mob, "coldTextureMinutes", recCold);
            fixed.add("coldTextureMinutes=" + recCold);
        }
        else if (totalRamMb > 0L && totalRamMb <= 8500L)
        {
            try
            {
                if (Integer.parseInt(rawCold) > 5)
                {
                    setKv(mob, "coldTextureMinutes", "5");
                    fixed.add("coldTextureMinutes=5");
                }
            }
            catch (Throwable ignored) {}
        }
        if ("1".equals(getKv(mob, "multicoreJit", "0")))
        {
            setKv(mob, "multicoreJit", "0");
            fixed.add("multicoreJit=0");
        }
        boolean badSched = !"0".equals(getKv(mob, "schedPin", "0"))
            || !"0".equals(getKv(mob, "schedClear", "0"))
            || !"sys".equals(getKv(mob, "schedWorkers", "sys"))
            || !"sys".equals(getKv(mob, "schedRender", "sys"))
            || !"0".equals(getKv(mob, "schedHintAuto", "0"))
            || !"0".equals(getKv(mob, "schedHintMs", "0"))
            || !"0".equals(getKv(mob, "schedHintFlags", "0"));
        if (badSched)
        {
            setKv(mob, "schedPin", "0");
            setKv(mob, "schedClear", "0");
            setKv(mob, "schedWorkers", "sys");
            setKv(mob, "schedRender", "sys");
            setKv(mob, "schedHintAuto", "0");
            setKv(mob, "schedHintMs", "0");
            setKv(mob, "schedHintFlags", "0");
            fixed.add("sched=sys");
        }

        // 3. VRAM budget safety cap (game/vram.txt)
        String rawVram = readVramBudgetSetting(c);
        if (!"auto".equals(rawVram))
        {
            long vramMb = 0L;
            try { vramMb = Long.parseLong(rawVram); } catch (Throwable ignored) { vramMb = 0L; }
            long maxSafeVram = (totalRamMb > 0L && totalRamMb <= 8500L) ? 3072L : 4096L;
            if (vramMb <= 0L || vramMb > maxSafeVram)
            {
                writeVramBudgetSetting(c, "auto");
                fixed.add("vram=auto");
            }
        }

        // 4. CoreCLR 39-bit VA W^X & GC memory headroom (game/runtime.env)
        File env = runtimeEnvFile(c);
        if (!"0".equals(getKv(env, "DOTNET_EnableWriteXorExecute", "")))
        {
            setKv(env, "DOTNET_EnableWriteXorExecute", "0");
            fixed.add("EnableWriteXorExecute=0");
        }
        if (totalRamMb <= 12800L && "0x4000000".equalsIgnoreCase(getKv(env, "DOTNET_GCgen0size", "")))
        {
            setKv(env, "DOTNET_GCgen0size", "0x2000000");
            fixed.add("GCgen0size=32M");
        }
        String rawGc = getKv(env, "DOTNET_GCConserveMemory", "");
        if (totalRamMb > 0L && totalRamMb <= 10500L && (rawGc.isEmpty() || "0".equals(rawGc) || "5".equals(rawGc)))
        {
            setKv(env, "DOTNET_GCConserveMemory", "7");
            fixed.add("GCConserveMemory=7");
        }
        else if ((totalRamMb <= 0L || totalRamMb <= 18000L) && (rawGc.isEmpty() || "0".equals(rawGc)))
        {
            setKv(env, "DOTNET_GCConserveMemory", "5");
            fixed.add("GCConserveMemory=5");
        }
        return fixed;
    }

    /** Applies the recommended MediaTek Dimensity / ARM Mali stability profile across vulkan.txt, mobile.txt, and runtime.env. */
    static void applyDimensityMaliPreset(Context c)
    {
        applyDimensityMaliPreset(c, 0L);
    }

    static void applyDimensityMaliPreset(Context c, long totalRamMb)
    {
        applyDimensityMaliPreset(c, detectHardwareProfile(c), totalRamMb);
    }

    static void applyDimensityMaliPreset(Context c, DeviceHardwareProfile hw, long totalRamMb)
    {
        if (hw == null) hw = detectHardwareProfile(c);
        File uif = uiConfigFile(c);
        setKv(uif, "chip_mode", CHIP_MODE_DIMENSITY);
        setKv(uif, "dimensity_guard_unlocked", "0");
        setKv(uif, "chip_guard_unlocked", "0");

        File vkf = vulkanTxtFile(c);
        setKv(vkf, "pipelinecache", "0");
        setKv(vkf, "barriers", "1");
        if (hw.isLegacyMali) setKv(vkf, "depth24", "1");
        else removeKv(vkf, "depth24");

        // Purge any previous VkPipelineCache blob that could crash Mali drivers on load
        File vkCache = vkPipelineCacheFile(c);
        if (vkCache.isFile()) vkCache.delete();
        File vkLegacy = new File(gameDir(c), "vk_pipeline_cache.bin");
        if (vkLegacy.isFile()) vkLegacy.delete();

        boolean lowRam8g = totalRamMb > 0L && totalRamMb <= 8500L;
        // Keep ASTC 4x4 + plainIcons auto + system CPU scheduler (friendly to Dimensity all-big-core & FPSGO)
        File mob = mobileTxtFile(c);
        setKv(mob, "astc", "1");
        setKv(mob, "astcQuality", hw.isLegacyMali ? "0" : "10");
        setKv(mob, "astcThreads", "2");
        removeKv(mob, "astcCacheMB");
        setKv(mob, "gpuTextureBuild", "auto");
        setKv(mob, "plainIcons", "auto");
        setKv(mob, "schedPin", "0");
        setKv(mob, "schedClear", "0");
        setKv(mob, "schedWorkers", "sys");
        setKv(mob, "schedRender", "sys");
        setKv(mob, "schedHintAuto", "0");
        setKv(mob, "schedHintMs", "0");
        setKv(mob, "schedHintFlags", "0");
        setKv(mob, "trimAfterLoad", "1");
        setKv(mob, "trimSwapLimit", lowRam8g ? "256" : "512");
        setKv(mob, "keepTemporaries", lowRam8g ? "16" : "32");
        setKv(mob, "coldTextureMinutes", lowRam8g ? "5" : "10");
        setKv(mob, "multicoreJit", "0");

        // Restore safe VRAM budget (<=4096MB) to prevent Mali unified-RAM LMK kills
        File vf = vramBudgetFile(c);
        if (vf.isFile()) vf.delete();

        // Disable W^X double mapping to avoid CoreCLR init failures on 39-bit VA MediaTek kernels
        File env = runtimeEnvFile(c);
        setKv(env, "DOTNET_EnableWriteXorExecute", "0");
        if (totalRamMb <= 12800L)
        {
            setKv(env, "DOTNET_GCgen0size", "0x2000000");
        }
        if (totalRamMb > 0L && totalRamMb <= 10500L)
        {
            setKv(env, "DOTNET_GCConserveMemory", "7");
        }
        else if (totalRamMb <= 0L || totalRamMb <= 18000L)
        {
            String curGc = getKv(env, "DOTNET_GCConserveMemory", "");
            if (curGc.isEmpty() || "0".equals(curGc)) setKv(env, "DOTNET_GCConserveMemory", "5");
        }
    }

    static final class DimensityCheckItem
    {
        String title;
        String detail;
        boolean ready;

        DimensityCheckItem(String title, String detail, boolean ready)
        {
            this.title = title;
            this.detail = detail;
            this.ready = ready;
        }
    }

    /** Audits current vulkan.txt / mobile.txt / vram.txt / runtime.env against the 5 Dimensity/Mali safety pillars. */
    static List<DimensityCheckItem> auditDimensityReadiness(Context c, long totalRamMb)
    {
        return auditDimensityReadiness(c, detectHardwareProfile(c), totalRamMb);
    }

    static List<DimensityCheckItem> auditDimensityReadiness(Context c, DeviceHardwareProfile hw, long totalRamMb)
    {
        List<DimensityCheckItem> items = new ArrayList<DimensityCheckItem>();
        if (hw == null) hw = detectHardwareProfile(c);
        File vkf = vulkanTxtFile(c);
        File mob = mobileTxtFile(c);
        File env = runtimeEnvFile(c);

        // 1. Vulkan interposer safety
        boolean pcOff = "0".equals(getKv(vkf, "pipelinecache", ""));
        boolean barOn = "1".equals(getKv(vkf, "barriers", ""));
        String d24 = getKv(vkf, "depth24", "");
        boolean d24Ok = hw.isLegacyMali ? "1".equals(d24) : !"0".equals(d24);
        boolean noStaleCache = !vkPipelineCacheFile(c).isFile() && !new File(gameDir(c), "vk_pipeline_cache.bin").isFile();
        boolean vkReady = pcOff && barOn && d24Ok && noStaleCache;
        items.add(new DimensityCheckItem(
            "Vulkan 管线与深度缓冲保护",
            "关闭持久化管线缓存并清旧缓存、开启命令全屏障" + (hw.isLegacyMali ? "、老 Mali 锁定 D24" : "、禁强开 D32"),
            vkReady));

        // 2. CoreCLR W^X & GC memory headroom
        boolean noWx = "0".equals(getKv(env, "DOTNET_EnableWriteXorExecute", ""));
        String gen0 = getKv(env, "DOTNET_GCgen0size", "0x2000000");
        boolean gen0Ok = totalRamMb > 12800L || !"0x4000000".equalsIgnoreCase(gen0);
        String gc = getKv(env, "DOTNET_GCConserveMemory", "");
        boolean gcOk;
        if (totalRamMb > 0L && totalRamMb <= 10500L) gcOk = "7".equals(gc) || "8".equals(gc) || "9".equals(gc);
        else if (totalRamMb <= 0L || totalRamMb <= 18000L) gcOk = !gc.isEmpty() && !"0".equals(gc);
        else gcOk = true;
        items.add(new DimensityCheckItem(
            "CoreCLR 39 位内核与 GC 保护",
            "禁用 W^X 双映射（防启动闪退 -2），预留 Mali ASTC 解码峰值内存",
            noWx && gen0Ok && gcOk));

        // 3. Mali ASTC 4x4 + icons + VRAM budget
        boolean astcOn = !"0".equals(getKv(mob, "astc", "1"));
        int astcT = 2;
        try { astcT = Integer.parseInt(getKv(mob, "astcThreads", "2")); } catch (Throwable ignored) {}
        String astcQ = getKv(mob, "astcQuality", "10");
        boolean astcQOk = !"98".equals(astcQ) && !"85".equals(astcQ);
        String astcC = getKv(mob, "astcCacheMB", "");
        boolean astcCOk = true;
        if (!astcC.isEmpty() && !"auto".equalsIgnoreCase(astcC))
        {
            try { long mb = Long.parseLong(astcC); if (mb > 0L && mb < 2048L) astcCOk = false; } catch (Throwable ignored) {}
        }
        boolean gtbOk = !"1".equals(getKv(mob, "gpuTextureBuild", "auto"));
        boolean plainOk = !"0".equals(getKv(mob, "plainIcons", "auto"));
        String rawVram = readVramBudgetSetting(c);
        boolean vramOk = "auto".equals(rawVram);
        if (!vramOk)
        {
            try
            {
                long vb = Long.parseLong(rawVram);
                long maxSafe = (totalRamMb > 0L && totalRamMb <= 8500L) ? 3072L : 4096L;
                vramOk = vb > 0L && vb <= maxSafe;
            }
            catch (Throwable ignored) { vramOk = false; }
        }
        items.add(new DimensityCheckItem(
            "Mali ASTC 4×4、图标与显存上限",
            "启用 ASTC（≤2 核、禁 98 档、缓存 ≥2G/自动）、列表简化图标防灰块、显存 ≤4G",
            astcOn && astcT <= 2 && astcQOk && astcCOk && gtbOk && plainOk && vramOk));

        // 4. Scheduler + Swap / Temporaries protection
        boolean schedOk = "0".equals(getKv(mob, "schedPin", "0"))
            && "sys".equals(getKv(mob, "schedWorkers", "sys"))
            && "sys".equals(getKv(mob, "schedRender", "sys"))
            && "0".equals(getKv(mob, "schedHintAuto", "0"))
            && "0".equals(getKv(mob, "multicoreJit", "0"));
        boolean trimOn = !"0".equals(getKv(mob, "trimAfterLoad", "1"));
        int maxSwap = (totalRamMb > 0L && totalRamMb <= 8500L) ? 256 : 512;
        int curSwap = 512;
        try { curSwap = Integer.parseInt(getKv(mob, "trimSwapLimit", "512")); } catch (Throwable ignored) {}
        int maxTemp = (totalRamMb > 0L && totalRamMb <= 8500L) ? 16 : 32;
        int curTemp = 32;
        try { curTemp = Integer.parseInt(getKv(mob, "keepTemporaries", "32")); } catch (Throwable ignored) {}
        int curCold = 10;
        try { curCold = Integer.parseInt(getKv(mob, "coldTextureMinutes", "10")); } catch (Throwable ignored) {}
        boolean coldOk = (totalRamMb > 0L && totalRamMb <= 8500L) ? (curCold > 0 && curCold <= 5) : (curCold > 0);
        items.add(new DimensityCheckItem(
            "系统调度与防 Swap 假死策略",
            "保持系统核调度（适配天玑全大核/FPSGO）、限制 Swap 阈值与临时贴图池防卡顿",
            schedOk && trimOn && curSwap <= maxSwap && curTemp > 0 && curTemp <= maxTemp && coldOk));

        // 5. Safety guardrail active
        boolean guardOn = !isDimensityGuardUnlocked(c);
        items.add(new DimensityCheckItem(
            "天玑防误触安全护栏",
            "自动锁定高危选项（启动器与游戏内同步防护），避免误触导致闪退花屏",
            guardOn));

        return items;
    }

    static File uiConfigFile(Context c)
    {
        return new File(extDir(c), "port17_ui.txt");
    }

    static File customWallpaperFile(Context c)
    {
        File d = new File(extDir(c), "launcher");
        d.mkdirs();
        return new File(d, "custom_wallpaper.jpg");
    }

    static boolean hasCustomWallpaper(Context c)
    {
        File f = customWallpaperFile(c);
        return f.isFile() && f.length() > 0;
    }

    static void clearCustomWallpaper(Context c)
    {
        try
        {
            File f = customWallpaperFile(c);
            if (f.exists()) f.delete();
        }
        catch (Throwable ignored) {}
    }

    /**
     * Imports a user-selected image URI into launcher/custom_wallpaper.jpg (normalized max 1920px, EXIF-rotated,
     * atomic tmp+rename) so the wallpaper keeps working even if the original file is moved or permission expires.
     * Returns null on success or a user-facing error message.
     */
    static String saveCustomWallpaper(Context c, Uri uri)
    {
        if (c == null || uri == null) return "未选择图片文件";
        android.graphics.Bitmap decoded = null;
        android.graphics.Bitmap finalBmp = null;
        File dst = customWallpaperFile(c);
        File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp");
        try
        {
            int orientation = android.media.ExifInterface.ORIENTATION_NORMAL;
            if (android.os.Build.VERSION.SDK_INT >= 24)
            {
                InputStream exifIn = null;
                try
                {
                    exifIn = c.getContentResolver().openInputStream(uri);
                    if (exifIn != null)
                    {
                        android.media.ExifInterface exif = new android.media.ExifInterface(exifIn);
                        orientation = exif.getAttributeInt(
                            android.media.ExifInterface.TAG_ORIENTATION,
                            android.media.ExifInterface.ORIENTATION_NORMAL);
                    }
                }
                catch (Throwable ignored) {}
                finally
                {
                    if (exifIn != null) { try { exifIn.close(); } catch (Throwable ignored) {} }
                }
            }

            android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            InputStream in1 = c.getContentResolver().openInputStream(uri);
            if (in1 == null) return "无法读取所选图片";
            try { android.graphics.BitmapFactory.decodeStream(in1, null, bounds); }
            finally { try { in1.close(); } catch (Throwable ignored) {} }

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
            {
                return "所选文件不是有效的图片（支持 JPG / PNG / WebP）";
            }

            int cap = 1920;
            int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (maxSide / (sample * 2) >= cap) sample *= 2;

            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888;
            InputStream in2 = c.getContentResolver().openInputStream(uri);
            if (in2 == null) return "无法重新打开所选图片";
            try { decoded = android.graphics.BitmapFactory.decodeStream(in2, null, opts); }
            finally { try { in2.close(); } catch (Throwable ignored) {} }
            if (decoded == null) return "图片解码失败，请换一张图片重试";

            android.graphics.Matrix m = new android.graphics.Matrix();
            boolean needMatrix = false;
            if (orientation == android.media.ExifInterface.ORIENTATION_ROTATE_90) { m.postRotate(90f); needMatrix = true; }
            else if (orientation == android.media.ExifInterface.ORIENTATION_ROTATE_180) { m.postRotate(180f); needMatrix = true; }
            else if (orientation == android.media.ExifInterface.ORIENTATION_ROTATE_270) { m.postRotate(270f); needMatrix = true; }
            else if (orientation == android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL) { m.postScale(-1f, 1f); needMatrix = true; }
            else if (orientation == android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL) { m.postScale(1f, -1f); needMatrix = true; }
            else if (orientation == android.media.ExifInterface.ORIENTATION_TRANSPOSE) { m.postRotate(90f); m.postScale(-1f, 1f); needMatrix = true; }
            else if (orientation == android.media.ExifInterface.ORIENTATION_TRANSVERSE) { m.postRotate(270f); m.postScale(-1f, 1f); needMatrix = true; }

            int curMax = Math.max(decoded.getWidth(), decoded.getHeight());
            if (curMax > cap)
            {
                float s = (float) cap / (float) curMax;
                m.postScale(s, s);
                needMatrix = true;
            }

            if (needMatrix)
            {
                finalBmp = android.graphics.Bitmap.createBitmap(
                    decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), m, true);
            }
            else
            {
                finalBmp = decoded;
            }

            // Composite onto an opaque neutral canvas if image has alpha so JPEG never turns transparent pixels harsh black.
            if (finalBmp.hasAlpha())
            {
                android.graphics.Bitmap flat = android.graphics.Bitmap.createBitmap(
                    finalBmp.getWidth(), finalBmp.getHeight(), android.graphics.Bitmap.Config.RGB_565);
                android.graphics.Canvas cv = new android.graphics.Canvas(flat);
                cv.drawColor(0xFF151821);
                cv.drawBitmap(finalBmp, 0f, 0f, null);
                if (finalBmp != decoded) finalBmp.recycle();
                finalBmp = flat;
            }

            FileOutputStream fos = new FileOutputStream(tmp);
            boolean ok;
            try
            {
                ok = finalBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, fos);
                fos.getFD().sync();
            }
            finally
            {
                fos.close();
            }
            if (!ok || tmp.length() <= 0)
            {
                tmp.delete();
                return "保存壁纸文件失败";
            }
            if (dst.exists()) dst.delete();
            if (!tmp.renameTo(dst))
            {
                tmp.delete();
                return "写入壁纸目标文件失败";
            }
            return null;
        }
        catch (OutOfMemoryError oom)
        {
            tmp.delete();
            return "图片过大导致内存不足，请裁剪后重试";
        }
        catch (Throwable t)
        {
            tmp.delete();
            return "导入壁纸失败：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
        }
        finally
        {
            if (finalBmp != null && finalBmp != decoded && !finalBmp.isRecycled()) finalBmp.recycle();
            if (decoded != null && !decoded.isRecycled()) decoded.recycle();
        }
    }

    static void syncCrossProcessSplashConfig(Context c, boolean enabled, String style, String text)
    {
        try
        {
            File f = uiConfigFile(c);
            setKv(f, "splash_enabled", enabled ? "1" : "0");
            setKv(f, "splash_style", (style != null && !style.trim().isEmpty()) ? style.trim() : "default");
            setKv(f, "splash_text", (text != null && !text.trim().isEmpty()) ? text.trim() : "请为坠落边缘世界的人类命名");
        }
        catch (Throwable ignored) {}
    }

    static File modpacksDir(Context c)
    {
        File d = new File(extDir(c), "launcher/modpacks");
        d.mkdirs();
        return d;
    }

    static File texBackupDir(Context c)
    {
        File d = new File(extDir(c), "launcher/tex_backup");
        d.mkdirs();
        return d;
    }

    // ---- File / KV Helpers ----

    static String readUtf8(File f)
    {
        if (f == null || !f.isFile()) return "";
        try
        {
            FileInputStream in = new FileInputStream(f);
            try
            {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return new String(out.toByteArray(), "UTF-8");
            }
            finally
            {
                in.close();
            }
        }
        catch (IOException e)
        {
            return "";
        }
    }

    static boolean writeUtf8(File f, String content)
    {
        try
        {
            File parent = f.getParentFile();
            if (parent != null) parent.mkdirs();
            FileOutputStream out = new FileOutputStream(f);
            try
            {
                out.write(content.getBytes("UTF-8"));
            }
            finally
            {
                out.close();
            }
            return true;
        }
        catch (IOException e)
        {
            return false;
        }
    }

    static boolean writeUtf8Atomic(File f, String content)
    {
        if (f == null) return false;
        File tmp = null;
        try
        {
            File parent = f.getAbsoluteFile().getParentFile();
            if (!parent.isDirectory() && !parent.mkdirs()) return false;
            tmp = File.createTempFile(".rg-", ".tmp", parent);
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(content.getBytes("UTF-8"));
                out.getFD().sync();
            }
            java.nio.file.Files.move(tmp.toPath(),f.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return true;
        }
        catch (Exception e) { return false; }
        finally { if (tmp != null && tmp.exists()) tmp.delete(); }
    }

    static void copyFile(File src, File dst) throws IOException
    {
        File parent = dst.getParentFile();
        if (parent != null) parent.mkdirs();
        FileInputStream in = new FileInputStream(src);
        try
        {
            FileOutputStream out = new FileOutputStream(dst);
            try
            {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            finally
            {
                out.close();
            }
        }
        finally
        {
            in.close();
        }
    }

    static long dirSize(File f)
    {
        if (f == null || !f.exists()) return 0L;
        if (f.isFile()) return f.length();
        long sum = 0L;
        File[] children = f.listFiles();
        if (children != null)
        {
            for (File ch : children) sum += dirSize(ch);
        }
        return sum;
    }

    static void deleteRecursive(File f)
    {
        if (f == null || !f.exists()) return;
        if (f.isDirectory())
        {
            File[] children = f.listFiles();
            if (children != null)
            {
                for (File ch : children) deleteRecursive(ch);
            }
        }
        f.delete();
    }

    static String formatBytes(long b)
    {
        if (b < 1024L) return b + " B";
        if (b < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", b / 1024.0);
        if (b < 1024L * 1024L * 1024L) return String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0));
        return String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024.0 * 1024.0));
    }

    /** Reads key=value file preserving order; unknown lines stay intact on write. */
    static LinkedHashMap<String, String> readKv(File f)
    {
        LinkedHashMap<String, String> map = new LinkedHashMap<String, String>();
        String raw = readUtf8(f);
        if (raw.isEmpty()) return map;
        String[] lines = raw.split("\r?\n");
        for (String line : lines)
        {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq > 0)
            {
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                map.put(k, v);
            }
        }
        return map;
    }

    static void setKv(File f, String key, String value)
    {
        LinkedHashMap<String, String> one = new LinkedHashMap<String, String>();
        one.put(key, value);
        setKvs(f, one);
    }

    /** Atomically updates or removes (null value) multiple key=value entries in one read/write pass. */
    static void setKvs(File f, LinkedHashMap<String, String> updates)
    {
        if (updates == null || updates.isEmpty()) return;
        String raw = readUtf8(f);
        List<String> out = new ArrayList<String>();
        java.util.HashSet<String> handled = new java.util.HashSet<String>();
        if (!raw.isEmpty())
        {
            String[] lines = raw.split("\r?\n");
            for (String line : lines)
            {
                int eq = line.indexOf('=');
                if (eq > 0)
                {
                    String k = line.substring(0, eq).trim();
                    if (updates.containsKey(k))
                    {
                        if (handled.add(k))
                        {
                            String v = updates.get(k);
                            if (v != null) out.add(k + "=" + v);
                        }
                        continue;
                    }
                }
                if (!line.trim().isEmpty()) out.add(line);
            }
        }
        for (Map.Entry<String, String> e : updates.entrySet())
        {
            if (!handled.contains(e.getKey()) && e.getValue() != null)
            {
                out.add(e.getKey() + "=" + e.getValue());
            }
        }
        StringBuilder sb = new StringBuilder();
        for (String l : out) sb.append(l).append('\n');
        String updated = sb.toString();
        if (raw.equals(updated)) return;
        if (!writeUtf8Atomic(f, updated)) throw new IllegalStateException("保存失败 " + f.getName());
    }

    static String getKv(File f, String key, String defVal)
    {
        LinkedHashMap<String, String> map = readKv(f);
        String v = map.get(key);
        return (v != null && !v.isEmpty()) ? v : defVal;
    }

    static void removeKv(File f, String key)
    {
        if (f == null || !f.isFile()) return;
        LinkedHashMap<String, String> map = readKv(f);
        if (!map.containsKey(key)) return;
        setKv(f, key, null);
    }

    static File jitProfileFile(Context c)
    {
        return new File(new File(extDir(c), "jit"), "startup.mcj");
    }

    static File vkPipelineCacheFile(Context c)
    {
        return new File(new File(extDir(c), "home"), "port17_vk_pipeline_cache.bin");
    }

    static File shaderCacheDir(Context c)
    {
        return new File(rwUserDir(c), "ShaderCache");
    }

    static File engineAuditFile(Context c)
    {
        return new File(new File(extDir(c), "logs"), "engine_audit.txt");
    }

    static File vramBudgetFile(Context c)
    {
        return new File(gameDir(c), "vram.txt");
    }

    static String readVramBudgetSetting(Context c)
    {
        File vf = vramBudgetFile(c);
        if (!vf.isFile()) return "auto";
        String raw = readUtf8(vf).trim();
        if (raw.isEmpty()) return "0";
        try
        {
            long mb = Long.parseLong(raw);
            return mb <= 0L ? "0" : String.valueOf(mb);
        }
        catch (Throwable ignored)
        {
            return "0";
        }
    }

    static void writeVramBudgetSetting(Context c, String val)
    {
        removeKv(runtimeEnvFile(c), "WAYLITH_VRAM_BUDGET_MB");
        File vf = vramBudgetFile(c);
        if (val == null || val.trim().isEmpty() || "auto".equals(val.trim()))
        {
            if (vf.isFile()) vf.delete();
        }
        else
        {
            writeUtf8Atomic(vf, val.trim() + "\n");
        }
    }

    static boolean hasRememberedSteamLogin(Context c)
    {
        return new File(new File(c.getFilesDir(), "steam"), "login").isFile()
            || new File("/data/data/" + c.getPackageName() + "/files/steam/login").isFile();
    }

    static int countWorkshopOutdated(WorkshopStateSnapshot snap)
    {
        if (snap == null || snap.items == null) return 0;
        int n = 0;
        for (WorkshopItemInfo it : snap.items)
        {
            if ("Outdated".equals(it.state)) n++;
        }
        return n;
    }

    // ---- Dashboard Stats ----

    static boolean gameIsReady(Context c)
    {
        File dir = gameDir(c);
        return new File(dir, "Version.txt").isFile() && new File(dir, "Assembly-CSharp.dll").isFile();
    }

    static DashboardStats collectStartupStats(Context c)
    {
        DashboardStats s = new DashboardStats();
        File verFile = new File(gameDir(c), "Version.txt");
        String ver = readUtf8(verFile).trim();
        int nl = ver.indexOf('\n');
        s.gameVersion = nl > 0 ? ver.substring(0, nl).trim() : (ver.isEmpty() ? "未导入" : ver);
        String setup = readUtf8(new File(gameDir(c), "port-setup.txt")).trim();
        int snl = setup.indexOf('\n');
        s.rulesHash = snl > 0 ? setup.substring(0, snl).trim() : (setup.isEmpty() ? "-" : setup);
        s.gameReady = gameIsReady(c);

        readProcMemInfo(s);
        if (s.totalRamMb <= 0)
        {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null)
            {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                s.availRamMb = mi.availMem >> 20;
                s.totalRamMb = mi.totalMem >> 20;
            }
        }
        s.gameProcessRunning = isGameProcessRunning(c);
        return s;
    }

    static DashboardStats collectStats(Context c)
    {
        DashboardStats s = collectStartupStats(c);
        s.activeModCount = readActiveModIds(modsConfigFile(c)).size();
        File[] modFolders = modsDir(c).listFiles();
        int mCount = 0;
        if (modFolders != null)
        {
            for (File f : modFolders)
            {
                if (f.isDirectory() && !f.getName().startsWith(".")) mCount++;
            }
        }
        s.installedModCount = mCount;

        // The overview and save page use the same snapshot, including upper-case .RWS.
        s.saves = listSaves(c);
        s.saveCount = s.saves.size();
        for (SaveFileInfo save : s.saves) s.saveBytes += save.sizeBytes;
        for (GameVersionInfo version : listGameVersions(c, false))
        {
            if (version.active) { s.activeVersion = version; break; }
        }

        // Own isolated launcher process memory (typically ~20-35 MB)
        try
        {
            android.os.Debug.MemoryInfo selfMi = new android.os.Debug.MemoryInfo();
            android.os.Debug.getMemoryInfo(selfMi);
            s.launcherPssMb = Math.max(1L, selfMi.getTotalPss() / 1024L);
        }
        catch (Throwable ignored)
        {
            s.launcherPssMb = 0L;
        }
        try
        {
            StatFs sf = new StatFs(extDir(c).getAbsolutePath());
            s.freeStorageMb = sf.getAvailableBytes() >> 20;
            s.totalStorageMb = sf.getTotalBytes() >> 20;
        }
        catch (Throwable ignored)
        {
        }

        File rw = rwUserDir(c);
        s.textureCacheBytes = dirSize(new File(rw, "TextureCache"));
        s.shaderCacheBytes = dirSize(new File(rw, "ShaderCache"));
        s.bundleCacheBytes = dirSize(new File(rw, "BundleCache"));
        s.patchCacheBytes = dirSize(new File(rw, "WPP17_PatchCache"));
        File vk = vkPipelineCacheFile(c);
        File vkLegacy = new File(gameDir(c), "vk_pipeline_cache.bin");
        s.vkPipelineBytes = (vk.isFile() ? vk.length() : 0L) + (vkLegacy.isFile() ? vkLegacy.length() : 0L);
        s.lastBootSeconds = readLastBootSeconds(c);
        s.detailsLoaded = true;
        return s;
    }

    private static File gameAlivePidFile(Context c)
    {
        return new File(c.getFilesDir(), "game_alive.pid");
    }

    static void markGameProcessAlive(Context c)
    {
        if (c == null) return;
        try
        {
            writeUtf8(gameAlivePidFile(c), String.valueOf(android.os.Process.myPid()));
        }
        catch (Throwable ignored)
        {
        }
    }

    static void clearGameProcessAlive(Context c)
    {
        if (c == null) return;
        try
        {
            File f = gameAlivePidFile(c);
            if (!f.isFile()) return;
            String raw = readUtf8(f).trim();
            if (raw.isEmpty() || raw.equals(String.valueOf(android.os.Process.myPid())))
            {
                f.delete();
            }
        }
        catch (Throwable ignored)
        {
        }
    }

    static boolean isGameProcessRunning(Context c)
    {
        try
        {
            File pidFile = gameAlivePidFile(c);
            if (!pidFile.isFile()) return false;
            int alivePid = Integer.parseInt(readUtf8(pidFile).trim());
            if (alivePid <= 0) return false;
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return false;
            List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
            if (procs == null) return false;
            String pkg = c.getPackageName();
            for (ActivityManager.RunningAppProcessInfo pi : procs)
            {
                if (pkg.equals(pi.processName)
                    && pi.pid == alivePid
                    && pi.importance < ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED)
                {
                    return true;
                }
            }
        }
        catch (Throwable ignored)
        {
        }
        return false;
    }

    /** Reads the last measured boot time ("main menu XXX.X s") from logs/watch.txt or Logs/Port17.log. */
    static String readLastBootSeconds(Context c)
    {
        File[] candidates = {
            new File(extDir(c), "logs/watch.txt"),
            new File(rwUserDir(c), "Logs/Port17.log")
        };
        for (File log : candidates)
        {
            if (!log.isFile()) continue;
            try
            {
                long len = log.length();
                long skip = Math.max(0L, len - 32768L);
                FileInputStream in = new FileInputStream(log);
                try
                {
                    if (skip > 0) in.skip(skip);
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    String tail = new String(out.toByteArray(), "UTF-8");
                    String[] lines = tail.split("\r?\n");
                    for (int i = lines.length - 1; i >= 0; i--)
                    {
                        int idx = lines[i].indexOf("main menu ");
                        if (idx >= 0)
                        {
                            String rest = lines[i].substring(idx + 10).trim();
                            int sIdx = rest.indexOf(" s");
                            if (sIdx > 0)
                            {
                                String cand = rest.substring(0, sIdx).trim();
                                if (cand.matches("\\d+(\\.\\d+)?"))
                                {
                                    return cand + " 秒";
                                }
                            }
                        }
                    }
                }
                finally { in.close(); }
            }
            catch (Throwable ignored) {}
        }
        return "";
    }

    /** Ensures setup/PortModPrep.dll exists on disk (extracts 10KB entry from APK payload.zip if newly upgraded). */
    static boolean ensurePortModPrepReady(Context c)
    {
        File target = new File(extDir(c), "setup/PortModPrep.dll");
        if (target.isFile() && target.length() > 2048) return true;
        try
        {
            InputStream assetIn = c.getAssets().open("payload.zip");
            try
            {
                java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(assetIn);
                java.util.zip.ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null)
                {
                    if ("setup/PortModPrep.dll".equals(ze.getName()))
                    {
                        target.getParentFile().mkdirs();
                        FileOutputStream fos = new FileOutputStream(target);
                        try
                        {
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = zis.read(buf)) > 0) fos.write(buf, 0, n);
                        }
                        finally { fos.close(); }
                        return target.isFile();
                    }
                }
            }
            finally { assetIn.close(); }
        }
        catch (Throwable ignored) {}
        return target.isFile();
    }

    /** Pre-warms Linux kernel page cache for core game & active mod DLLs across 4 I/O threads before launch. */
    static long warmGamePageCache(Context c)
    {
        final List<File> files = new ArrayList<File>();
        File g = gameDir(c);
        String[] coreNames = {
            "Assembly-CSharp.dll", "Waylith.dll", "Waylith.Windowing.dll", "RimWorld.dll",
            "UnityStubs.dll", "PortHooks.dll", "PortMobile.dll", "0Harmony.dll", "Mono.Cecil.dll"
        };
        for (String name : coreNames)
        {
            File f = new File(g, name);
            if (f.isFile()) files.add(f);
        }
        List<String> active = readActiveModIds(modsConfigFile(c));
        Map<String, ModMeta> installed = scanInstalledMods(c);
        for (String id : active)
        {
            if (id.startsWith("ludeon.rimworld")) continue;
            ModMeta m = installed.get(id);
            if (m == null && id.endsWith("_steam")) m = installed.get(id.substring(0, id.length() - 6));
            if (m == null && !id.endsWith("_steam")) m = installed.get(id + "_steam");
            if (m != null) collectDllsForWarm(m.dir, 0, files);
        }
        final java.util.concurrent.atomic.AtomicInteger idx = new java.util.concurrent.atomic.AtomicInteger(0);
        final java.util.concurrent.atomic.AtomicLong totalBytes = new java.util.concurrent.atomic.AtomicLong(0L);
        int workers = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
        Thread[] threads = new Thread[workers];
        for (int t = 0; t < threads.length; t++)
        {
            threads[t] = new Thread(new Runnable()
            {
                @Override public void run()
                {
                    byte[] buf = new byte[65536];
                    while (true)
                    {
                        int i = idx.getAndIncrement();
                        if (i >= files.size()) break;
                        File f = files.get(i);
                        try
                        {
                            FileInputStream in = new FileInputStream(f);
                            try
                            {
                                int n;
                                while ((n = in.read(buf)) > 0) totalBytes.addAndGet(n);
                            }
                            finally { in.close(); }
                        }
                        catch (Throwable ignored) {}
                    }
                }
            });
            threads[t].start();
        }
        for (Thread th : threads)
        {
            try { th.join(2500); } catch (InterruptedException ignored) {}
        }
        return totalBytes.get();
    }

    private static void collectDllsForWarm(File dir, int depth, List<File> out)
    {
        if (depth > 3 || out.size() > 600) return;
        File[] ch = dir.listFiles();
        if (ch == null) return;
        for (File f : ch)
        {
            if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".dll")) out.add(f);
            else if (f.isDirectory())
            {
                String nm = f.getName().toLowerCase(Locale.US);
                if (nm.equals("assemblies") || nm.equals("1.7") || nm.equals("1.6") || nm.equals("common"))
                {
                    collectDllsForWarm(f, depth + 1, out);
                }
            }
        }
    }

    static long readTotalRamMb(Context c)
    {
        DashboardStats tmp = new DashboardStats();
        readProcMemInfo(tmp);
        if (tmp.totalRamMb > 0L) return tmp.totalRamMb;
        if (c != null)
        {
            try
            {
                ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null)
                {
                    ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                    am.getMemoryInfo(mi);
                    return mi.totalMem >> 20;
                }
            }
            catch (Throwable ignored) {}
        }
        return 0L;
    }

    /** Matches host/host.c effective DOTNET_GCConserveMemory when runtime.env omits it. */
    static String effectiveGcConserveMemory(Context c, long totalRamMb)
    {
        if (c != null)
        {
            String raw = getKv(runtimeEnvFile(c), "DOTNET_GCConserveMemory", "");
            if (!raw.isEmpty()) return raw;
        }
        long ram = totalRamMb > 0L ? totalRamMb : readTotalRamMb(c);
        boolean mtk = c != null && detectHardwareProfile(c).isDimensityOrMali;
        if (mtk)
        {
            if (ram > 0L && ram <= 10500L) return "7";
            if (ram <= 0L || ram <= 18000L) return "5";
            return "0";
        }
        if (ram > 0L && ram <= 8500L) return "7";
        if (ram > 0L && ram <= 12800L) return "5";
        return "0";
    }

    /** Matches host/host.c effective DOTNET_EnableWriteXorExecute=0 fallback semantics. */
    static boolean isEffectiveNoWxEnabled(Context c)
    {
        if (c == null) return false;
        String raw = getKv(runtimeEnvFile(c), "DOTNET_EnableWriteXorExecute", "");
        if ("0".equals(raw)) return true;
        if ("1".equals(raw)) return false;
        return detectHardwareProfile(c).isDimensityOrMali || new File(gameDir(c), ".coreclr-nowx").isFile();
    }

    static String recommendedPerfProfile(long totalRamMb)
    {
        if (totalRamMb <= 0L) return "balanced";
        if (totalRamMb <= 8500L) return "lowmem";
        return "balanced";
    }

    static String recommendedPerfProfile(Context c, long totalRamMb)
    {
        if (totalRamMb <= 0L) return "balanced";
        if (c != null && isDimensityModeActive(c))
        {
            if (totalRamMb <= 10500L) return "lowmem";
            return "balanced";
        }
        return recommendedPerfProfile(totalRamMb);
    }

    static String perfProfileLabel(String profile)
    {
        if ("fast".equals(profile)) return "极速";
        if ("lowmem".equals(profile)) return "省内存";
        return "均衡";
    }

    static void ensureInitialPerfProfileForDevice(Context c, long totalRamMb)
    {
        File env = runtimeEnvFile(c);
        if (!env.isFile())
        {
            applyPerfProfile(c, recommendedPerfProfile(c, totalRamMb), totalRamMb);
        }
        enforceHardwareGuardIfActive(c, totalRamMb);
    }

    /** Applies one of 3 real CoreCLR startup/runtime performance profiles to game/runtime.env. */
    static void applyPerfProfile(Context c, String profile)
    {
        applyPerfProfile(c, profile, readTotalRamMb(c));
    }

    static String recommendedHeapHardLimitHex(long totalRamMb, boolean lowMem)
    {
        if (lowMem)
        {
            if (totalRamMb <= 0L) return "0xA0000000";
            if (totalRamMb <= 8500L) return "0x78000000";
            if (totalRamMb <= 12800L) return "0xA0000000";
            return "0x100000000";
        }
        if (totalRamMb <= 0L) return "0xD0000000";
        if (totalRamMb <= 8500L) return "0x90000000";
        if (totalRamMb <= 12800L) return "0xD0000000";
        return "";
    }

    static String formatHeapLimitLabel(String hex)
    {
        if (hex == null || hex.trim().isEmpty()) return "不限";
        String k = hex.trim().toLowerCase(Locale.US);
        if ("0x78000000".equals(k)) return "1.88G";
        if ("0x90000000".equals(k)) return "2.25G";
        if ("0xa0000000".equals(k)) return "2.5G";
        if ("0xd0000000".equals(k)) return "3.25G";
        if ("0x100000000".equals(k)) return "4G";
        if ("0x140000000".equals(k)) return "5G";
        return hex.trim();
    }

    static String effectiveHeapHardLimitHex(Context c, long totalRamMb)
    {
        File env = runtimeEnvFile(c);
        String raw = getKv(env, "DOTNET_GCHeapHardLimit", "");
        if (!raw.isEmpty()) return raw;
        long totalMb = totalRamMb > 0L ? totalRamMb : readTotalRamMb(c);
        return recommendedHeapHardLimitHex(totalMb, false);
    }

    static void applyPerfProfile(Context c, String profile, long totalRamMb)
    {
        File env = runtimeEnvFile(c);
        File mob = mobileTxtFile(c);
        long totalMb = totalRamMb > 0L ? totalRamMb : readTotalRamMb(c);

        boolean mtkGuard = isDimensityGuardActive(c);
        boolean qcomLowRamGuard = isSnapdragonGuardActive(c) && totalMb > 0L && totalMb <= 8500L;
        String safeGcNonLow;
        if (mtkGuard)
        {
            safeGcNonLow = (totalMb > 0L && totalMb <= 10500L) ? "7" : ((totalMb <= 0L || totalMb <= 18000L) ? "5" : "0");
        }
        else if (qcomLowRamGuard)
        {
            safeGcNonLow = "7";
        }
        else
        {
            safeGcNonLow = (totalMb > 0L && totalMb <= 12800L) ? "5" : "0";
        }
        boolean capGen0 = (mtkGuard && (totalMb <= 0L || totalMb <= 12800L)) || qcomLowRamGuard;
        boolean tightDevice = totalMb > 0L && totalMb <= 8500L;
        String recHeap = recommendedHeapHardLimitHex(totalMb, false);
        LinkedHashMap<String, String> envUpdates = new LinkedHashMap<String, String>();
        LinkedHashMap<String, String> mobUpdates = new LinkedHashMap<String, String>();
        if ("fast".equals(profile))
        {
            envUpdates.put("DOTNET_TieredPGO", "0");
            envUpdates.put("DOTNET_TC_QuickJitForLoops", "1");
            envUpdates.put("DOTNET_GCgen0size", capGen0 ? "0x2000000" : "0x4000000");
            envUpdates.put("DOTNET_GCConserveMemory", safeGcNonLow);
            envUpdates.put("DOTNET_GCHeapHardLimit", recHeap.isEmpty() ? null : recHeap);
            mobUpdates.put("trimAfterLoad", "1");
            mobUpdates.put("trimSwapLimit", tightDevice ? "256" : "512");
            mobUpdates.put("coldTextureMinutes", tightDevice ? "4" : "10");
            mobUpdates.put("keepTemporaries", tightDevice ? "16" : "32");
        }
        else if ("lowmem".equals(profile))
        {
            boolean ultraTight = totalMb > 0L && totalMb <= 6500L;
            envUpdates.put("DOTNET_TieredPGO", "0");
            envUpdates.put("DOTNET_TC_QuickJitForLoops", "1");
            envUpdates.put("DOTNET_GCgen0size", ultraTight ? "0x1800000" : "0x2000000");
            envUpdates.put("DOTNET_GCConserveMemory", ultraTight ? "9" : "7");
            envUpdates.put("DOTNET_GCHeapHardLimit", recommendedHeapHardLimitHex(totalMb, true));
            mobUpdates.put("trimAfterLoad", "1");
            mobUpdates.put("trimSwapLimit", "256");
            mobUpdates.put("coldTextureMinutes", "4");
            mobUpdates.put("keepTemporaries", "16");
        }
        else
        {
            // balanced / late-game throughput
            envUpdates.put("DOTNET_TieredPGO", "1");
            envUpdates.put("DOTNET_TC_QuickJitForLoops", "1");
            envUpdates.put("DOTNET_GCgen0size", capGen0 ? "0x2000000" : "0x4000000");
            envUpdates.put("DOTNET_GCConserveMemory", safeGcNonLow);
            envUpdates.put("DOTNET_GCHeapHardLimit", recHeap.isEmpty() ? null : recHeap);
            mobUpdates.put("trimAfterLoad", "1");
            mobUpdates.put("trimSwapLimit", tightDevice ? "256" : "512");
            mobUpdates.put("coldTextureMinutes", tightDevice ? "4" : "10");
            mobUpdates.put("keepTemporaries", tightDevice ? "16" : "32");
        }
        if (mtkGuard)
        {
            envUpdates.put("DOTNET_EnableWriteXorExecute", "0");
        }
        if (!"fast".equals(profile) && !"balanced".equals(profile) && !"lowmem".equals(profile))
            throw new IllegalArgumentException("未知预设");
        mobUpdates.put("selectedPerfProfile", profile);
        String prevEnv = env.isFile() ? readUtf8(env) : null;
        setKvs(env, envUpdates);
        try
        {
            setKvs(mob, mobUpdates);
        }
        catch (RuntimeException ex)
        {
            if (prevEnv != null) writeUtf8Atomic(env, prevEnv);
            else env.delete();
            throw ex;
        }
    }

    static String currentPerfProfile(Context c)
    {
        // Guard overrides are the effective values, not the user's choice.
        String chosen = getKv(mobileTxtFile(c), "selectedPerfProfile", "");
        if ("fast".equals(chosen) || "lowmem".equals(chosen) || "balanced".equals(chosen)) return chosen;
        LinkedHashMap<String, String> env = readKv(runtimeEnvFile(c));
        String gc = effectiveGcConserveMemory(c, 0L);
        String pgo = env.containsKey("DOTNET_TieredPGO") ? env.get("DOTNET_TieredPGO") : "1";
        if ("1".equals(pgo)) return "balanced";
        if ("7".equals(gc) || "8".equals(gc) || "9".equals(gc)) return "lowmem";
        if ("0".equals(pgo)) return "fast";
        return "balanced";
    }

    static String describeRuntimeShort(Context c)
    {
        File env = runtimeEnvFile(c);
        String pgo = getKv(env, "DOTNET_TieredPGO", "1");
        String gc = effectiveGcConserveMemory(c, 0L);
        String gen0 = getKv(env, "DOTNET_GCgen0size", "0x2000000");
        String genLabel = "0x1800000".equalsIgnoreCase(gen0) ? "24M"
            : ("0x2000000".equalsIgnoreCase(gen0) ? "32M"
            : ("0x4000000".equalsIgnoreCase(gen0) ? "64M" : gen0));
        String heapHex = effectiveHeapHardLimitHex(c, 0L);
        String heapPart = heapHex.isEmpty() ? "堆不限" : ("堆顶" + formatHeapLimitLabel(heapHex));
        return ("0".equals(pgo) ? "热点关" : "热点开") + " · GC" + gc + " · " + genLabel + " · " + heapPart;
    }

    static int countCustomAdvancedOverrides(Context c)
    {
        int count = 0;
        try
        {
            count += readKv(runtimeEnvFile(c)).size();
            count += readKv(mobileTxtFile(c)).size();
            count += readKv(vulkanTxtFile(c)).size();
            if (vramBudgetFile(c).isFile()) count++;
        }
        catch (Throwable ignored) {}
        return count;
    }

    static long clearShaderAndVulkanCache(Context c)
    {
        long freed = 0L;
        File vk = vkPipelineCacheFile(c);
        if (vk.isFile())
        {
            long len = vk.length();
            if (vk.delete()) freed += len;
        }
        File vkLegacy = new File(gameDir(c), "vk_pipeline_cache.bin");
        if (vkLegacy.isFile())
        {
            long len = vkLegacy.length();
            if (vkLegacy.delete()) freed += len;
        }
        File sd = shaderCacheDir(c);
        if (sd.isDirectory())
        {
            long before = dirSize(sd);
            deleteRecursive(sd);
            sd.mkdirs();
            long after = dirSize(sd);
            if (before > after) freed += (before - after);
        }
        return freed;
    }

    static long clearJitProfile(Context c)
    {
        File f = jitProfileFile(c);
        if (f.isFile())
        {
            long len = f.length();
            if (f.delete()) return len;
        }
        return 0L;
    }

    static void resetAdvancedRuntimeDefaults(Context c, long totalRamMb)
    {
        File env = runtimeEnvFile(c);
        if (env.isFile()) env.delete();
        File vf = vramBudgetFile(c);
        if (vf.isFile()) vf.delete();
        File vkf = vulkanTxtFile(c);
        if (vkf.isFile()) vkf.delete();
        File nowx = new File(gameDir(c), ".coreclr-nowx");
        if (nowx.isFile()) nowx.delete();
        applyPerfProfile(c, recommendedPerfProfile(c, totalRamMb), totalRamMb);

        File mob = mobileTxtFile(c);
        if (mob.isFile())
        {
            String[] keys = {
                "multicoreJit", "keepAlive", "frameRate", "schedule",
                "avoidCutout", "trimAfterLoad", "trimSwapLimit", "coldTextureMinutes",
                "schedWorkers", "schedRender", "schedPin", "schedClear", "schedHintAuto", "schedHintMs", "schedHintFlags", "jobBatches",
                "astc", "astcQuality", "astcThreads", "astcCacheMB",
                "winterShadow", "atlasSeams", "plainIcons", "keepTemporaries",
                "inputMode", "gizmoScale", "gizmoRows", "tapAssist", "tapSteady",
                "squadTaps", "keyWheel", "keyWheelMode", "mouseButtons", "rightHudLink", "rightHudBacking",
                "worldConfirm", "listTouch", "searchFocusOnTap",
                "atlasCheck", "atlasVerify", "atlasCpuEncode", "gpuTextureBuild",
                "inlineWatch", "workshopUpdates", "showCounters", "showMemOverlay", "compatMode"
            };
            for (String k : keys) removeKv(mob, k);
        }
        setDimensityGuardUnlocked(c, false, totalRamMb);
    }

    // ---- Duplicate Mod Detector & Safe Cleaner ----

    static List<DuplicateGroup> scanDuplicateMods(Context c, ProgressCallback cb)
    {
        return scanDuplicateMods(c, null, cb);
    }

    static List<DuplicateGroup> scanDuplicateMods(Context c, AtomicBoolean cancel, ProgressCallback cb)
    {
        Map<String, List<ModMeta>> byId = new LinkedHashMap<String, List<ModMeta>>();
        File root = modsDir(c);
        File[] folders = root.listFiles();
        int total = folders != null ? folders.length : 0;
        for (int i = 0; i < total; i++)
        {
            if (cancel != null && cancel.get()) return new ArrayList<DuplicateGroup>();
            File dir = folders[i];
            if (!dir.isDirectory() || dir.getName().startsWith(".")) continue;
            File about = findAboutXml(dir);
            if (about == null) continue;
            ModMeta meta = parseAbout(about, dir);
            if (meta == null || meta.packageId == null || meta.packageId.isEmpty()) continue;
            String key = meta.packageId.toLowerCase(Locale.US);
            List<ModMeta> list = byId.get(key);
            if (list == null)
            {
                list = new ArrayList<ModMeta>();
                byId.put(key, list);
            }
            list.add(meta);
            if (cb != null && (i % 40 == 0 || i + 1 == total))
            {
                cb.onProgress((i * 80) / Math.max(1, total), "正在扫描本地模组目录 " + i + "/" + total + " ...");
            }
        }

        List<DuplicateGroup> groups = new ArrayList<DuplicateGroup>();
        for (Map.Entry<String, List<ModMeta>> e : byId.entrySet())
        {
            if (cancel != null && cancel.get()) return groups;
            List<ModMeta> list = e.getValue();
            if (list.size() < 2) continue;
            DuplicateGroup g = new DuplicateGroup();
            g.packageId = e.getKey();
            g.displayName = list.get(0).name;
            for (ModMeta m : list)
            {
                DuplicateCopy cp = new DuplicateCopy();
                cp.dir = m.dir;
                cp.folderName = m.dir.getName();
                cp.sizeBytes = dirSize(m.dir);
                cp.lastModified = latestModTime(m.dir);
                cp.has17 = new File(m.dir, "1.7").isDirectory() || readUtf8(new File(m.dir, "About/About.xml")).contains("1.7");
                g.copies.add(cp);
            }
            // Sort copies: prefer 1.7 support first, then newest modified, then largest size
            Collections.sort(g.copies, new Comparator<DuplicateCopy>()
            {
                @Override public int compare(DuplicateCopy a, DuplicateCopy b)
                {
                    if (a.has17 != b.has17) return a.has17 ? -1 : 1;
                    int t = Long.compare(b.lastModified, a.lastModified);
                    if (t != 0) return t;
                    return Long.compare(b.sizeBytes, a.sizeBytes);
                }
            });
            g.copies.get(0).keepRecommended = true;
            groups.add(g);
        }
        Collections.sort(groups, new Comparator<DuplicateGroup>()
        {
            @Override public int compare(DuplicateGroup a, DuplicateGroup b)
            {
                return Integer.compare(b.copies.size(), a.copies.size());
            }
        });
        if (cb != null) cb.onProgress(100, "重复模组扫描完成：共检出 " + groups.size() + " 组重复模组。");
        return groups;
    }

    private static long latestModTime(File dir)
    {
        long best = dir.lastModified();
        File about = new File(dir, "About/About.xml");
        if (about.isFile() && about.lastModified() > best) best = about.lastModified();
        return best;
    }

    // ---- Real PC Mod Zip & Folder Importer (handles 1 mod zip or giant multi-mod pack zip!) ----

    // Commit whole roots only. Never mix an incomplete import with a working installation.
    private static void publishImport(Context c,File stage,AtomicBoolean cancel,ModImportResult res) throws IOException {
        File[] folders=stage.listFiles();
        if(folders==null || folders.length==0 || (cancel!=null && cancel.get())) return;
        for(File f:folders) {
            if(findAboutXml(f)==null || f.getName().startsWith(".")) throw new IOException("缺少 About.xml · "+f.getName());
            File target=new File(modsDir(c),f.getName());
            if(target.exists()) {
                if(!ModIdentity.samePackage(target,f))
                    throw new IOException("同名目录属于其他模组 · "+f.getName());
            }
        }
        VersionMoves tx=new VersionMoves(extDir(c),versionsDir(c));
        tx.begin();
        try {
            for(File f:folders) {
                if(cancel!=null && cancel.get()) throw new IOException("导入已取消");
                File target=new File(modsDir(c),f.getName());
                if(target.exists()) LaunchProfile.archive(tx,c,target);
                tx.move(f,target);
            }
            tx.finish();
        } catch(Exception error) {tx.recover(); throw error;}
        for(File f:folders) res.modNames.add(f.getName());
        res.importedMods+=folders.length;
    }

    private static void discardStage(Context c,File stage) {
        if(stage!=null && stage.isDirectory() && !new File(versionsDir(c),".switch-pending").exists())
            deleteRecursive(stage);
    }

    static ModImportResult importModZips(Context c, List<android.net.Uri> uris, AtomicBoolean cancel, ProgressCallback cb)
    {
        ModImportResult res = new ModImportResult();
        File modsRoot = modsDir(c);
        modsRoot.mkdirs();

        for (int u = 0; u < uris.size(); u++)
        {
            if (cancel != null && cancel.get()) break;
            android.net.Uri uri = uris.get(u);
            String zipLabel = uri.getLastPathSegment();
            if (zipLabel != null && zipLabel.contains("/")) zipLabel = zipLabel.substring(zipLabel.lastIndexOf('/') + 1);
            if (zipLabel == null || zipLabel.isEmpty()) zipLabel = "Mod_" + (u + 1);
            String fallbackModFolder = sanitizeName(zipLabel.toLowerCase(Locale.US).endsWith(".zip") ? zipLabel.substring(0, zipLabel.length() - 4) : zipLabel);
            if (fallbackModFolder.isEmpty()) fallbackModFolder = "ImportedMod_" + (System.currentTimeMillis() / 1000L);

            if (cb != null) cb.onProgress(5, "正在分析压缩包结构：" + zipLabel + " ...");

            // Copy URI to a temp file so we can inspect with ZipFile cleanly (handles UTF-8 & GBK & random access!)
            File stage=null;
            File tmpZip = new File(c.getCacheDir(), "import_mod_" + u + ".zip");
            try
            {
                InputStream in = c.getContentResolver().openInputStream(uri);
                if (in == null) continue;
                FileOutputStream fos = new FileOutputStream(tmpZip);
                try
                {
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                }
                finally { fos.close(); in.close(); }

                java.util.zip.ZipFile zf = new java.util.zip.ZipFile(tmpZip, ZipNames.RAW);
                try
                {
                    // Pass 1: locate every mod root prefix containing "About/About.xml"
                    List<String> modPrefixes = new ArrayList<String>();
                    Set<String> prefixSet = new HashSet<String>();
                    java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zf.entries();
                    int totalEntries = 0;
                    while (en.hasMoreElements())
                    {
                        java.util.zip.ZipEntry ze = en.nextElement();
                        totalEntries++;
                        String nm = ZipNames.decode(ze.getName()).replace('\\', '/');
                        while (nm.startsWith("/")) nm = nm.substring(1);
                        String low = nm.toLowerCase(Locale.US);
                        if (low.equals("about/about.xml") || low.endsWith("/about/about.xml"))
                        {
                            String pref = nm.substring(0, nm.length() - "about/about.xml".length());
                            if (prefixSet.add(pref)) modPrefixes.add(pref);
                        }
                    }

                    if (modPrefixes.isEmpty())
                    {
                        if (cb != null) cb.onProgress(100, "跳过 " + zipLabel + "：未在压缩包内找到 About/About.xml。");
                        continue;
                    }

                    // Internal version folders can contain legacy About.xml files.
                    modPrefixes.removeIf(pref -> ModPrepStatus.internalVersion(pref,prefixSet));
                    stage=java.nio.file.Files.createTempDirectory(extDir(c).toPath(),".mod-import-").toFile();
                    Set<String> names=new HashSet<>();
                    Map<String, String> prefixToTargetName = new LinkedHashMap<String, String>();
                    for (String pref : modPrefixes)
                    {
                        String clean = pref.endsWith("/") ? pref.substring(0, pref.length() - 1) : pref;
                        String folder = clean.isEmpty() ? fallbackModFolder : (clean.contains("/") ? clean.substring(clean.lastIndexOf('/') + 1) : clean);
                        folder = sanitizeName(folder);
                        if (folder.isEmpty()) folder = fallbackModFolder;
                        if(folder.startsWith(".") || !names.add(folder.toLowerCase(Locale.ROOT)))
                            throw new IOException("压缩包中目录重复或无效 · "+folder);
                        prefixToTargetName.put(pref, folder);
                    }
                    if (cb != null) cb.onProgress(15, "识别到 " + modPrefixes.size() + " 个模组，开始解压导入...");

                    // Pass 2: extract entries into game/Mods/<targetFolder>/
                    en = zf.entries();
                    int doneEntries = 0;
                    byte[] buf = new byte[32768];
                    while (en.hasMoreElements())
                    {
                        if (cancel != null && cancel.get()) break;
                        java.util.zip.ZipEntry ze = en.nextElement();
                        doneEntries++;
                        if (ze.isDirectory()) continue;
                        String nm = ZipNames.decode(ze.getName()).replace('\\', '/');
                        while (nm.startsWith("/")) nm = nm.substring(1);
                        if (nm.contains("../") || nm.startsWith("..")) continue;

                        String matchedPref=ModPrepStatus.owner(nm,prefixToTargetName.keySet());
                        if (matchedPref == null) continue;
                        String relInside = nm.substring(matchedPref.length());
                        if (relInside.isEmpty()) continue;
                        String targetFolder = prefixToTargetName.get(matchedPref);
                        if(relInside.startsWith("/") || relInside.equals("..") || relInside.endsWith("/..")) throw new IOException("文件路径异常");
                        File outFile = new File(new File(stage, targetFolder), relInside);
                        File parent = outFile.getParentFile();
                        if (parent != null) parent.mkdirs();
                        InputStream zin = zf.getInputStream(ze);
                        FileOutputStream out = new FileOutputStream(outFile);
                        try
                        {
                            int n;
                            while ((n = zin.read(buf)) > 0)
                            {
                                out.write(buf, 0, n);
                                res.extractedBytes += n;
                            }
                            res.extractedFiles++;
                        }
                        finally { out.close(); zin.close(); }

                        if (cb != null && (doneEntries % 120 == 0 || doneEntries == totalEntries))
                        {
                            int pct = 15 + (doneEntries * 85) / Math.max(1, totalEntries);
                            cb.onProgress(pct, "正在解压（" + doneEntries + "/" + totalEntries + " 文件，已写入 " + formatBytes(res.extractedBytes) + "）...");
                        }
                    }
                }
                finally { zf.close(); }
                publishImport(c,stage,cancel,res);
            }
            catch (Exception e)
            {
                res.failure="导入 "+zipLabel+" 失败 · "+e.getMessage();
                if (cb != null) cb.onProgress(100,res.failure);
                break;
            }
            finally
            {
                discardStage(c,stage);
                tmpZip.delete();
            }
        }
        if (res.importedMods > 0) invalidateModIndexCache(c);
        return res;
    }

    /** Imports one or many RimWorld mods from a user-selected SAF folder tree (ACTION_OPEN_DOCUMENT_TREE). */
    static ModImportResult importModTree(Context c, android.net.Uri treeUri, AtomicBoolean cancel, ProgressCallback cb)
    {
        ModImportResult res = new ModImportResult();
        File modsRoot = modsDir(c);
        modsRoot.mkdirs();
        File stage=null;
        try
        {
            stage=java.nio.file.Files.createTempDirectory(extDir(c).toPath(),".mod-import-").toFile();
            String rootDocId = android.provider.DocumentsContract.getTreeDocumentId(treeUri);
            if (cb != null) cb.onProgress(10, "正在遍历所选文件夹中的模组目录...");
            importTreeNode(c, treeUri, rootDocId, sanitizeName(docIdLeaf(rootDocId)), 0, stage, res, cancel, cb);
            publishImport(c,stage,cancel,res);
        }
        catch (Exception e)
        {
            res.failure="文件夹导入出错 · "+e.getMessage();
            if (cb != null) cb.onProgress(100, res.failure);
        } finally { discardStage(c,stage); }
        if (res.importedMods > 0) invalidateModIndexCache(c);
        return res;
    }

    private static String docIdLeaf(String docId)
    {
        if (docId == null) return "ImportedMod";
        int idx = Math.max(docId.lastIndexOf('/'), docId.lastIndexOf(':'));
        return idx >= 0 && idx + 1 < docId.length() ? docId.substring(idx + 1) : docId;
    }

    private static void importTreeNode(Context c, android.net.Uri treeUri, String docId, String dirName, int depth, File modsRoot, ModImportResult res, AtomicBoolean cancel, ProgressCallback cb) throws IOException
    {
        if (depth > 3 || (cancel != null && cancel.get())) return;
        android.net.Uri childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
        List<String[]> childDirs = new ArrayList<String[]>();
        boolean hasAboutDir = false;
        android.database.Cursor cur = c.getContentResolver().query(childrenUri, new String[] {
            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
        }, null, null, null);
        if (cur==null) throw new IOException("无法列出文件夹");
        try
        {
            while (cur.moveToNext())
            {
                String cid = cur.getString(0);
                String cname = cur.getString(1);
                String mime = cur.getString(2);
                if (android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(mime))
                {
                    if ("About".equalsIgnoreCase(cname)) hasAboutDir = true;
                    childDirs.add(new String[] { cid, cname });
                }
            }
        }
        finally { cur.close(); }

        if (hasAboutDir)
        {
            String targetName = sanitizeName(dirName);
            if (targetName.isEmpty()) targetName = "Mod_" + (res.importedMods + 1);
            File dst = new File(modsRoot, targetName);
            if(targetName.startsWith(".") || dst.exists()) throw new IOException("模组目录重复或无效 · "+targetName);
            copyDocumentTreeRecursive(c, treeUri, docId, dst, res, cancel);
            if(cb!=null) cb.onProgress(50,"已准备 "+targetName);
            return;
        }
        for (String[] ch : childDirs)
        {
            importTreeNode(c, treeUri, ch[0], ch[1], depth + 1, modsRoot, res, cancel, cb);
        }
    }

    private static void copyDocumentTreeRecursive(Context c, android.net.Uri treeUri, String docId, File dstDir, ModImportResult res, AtomicBoolean cancel) throws IOException
    {
        if (cancel != null && cancel.get()) return;
        dstDir.mkdirs();
        android.net.Uri childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
        android.database.Cursor cur = c.getContentResolver().query(childrenUri, new String[] {
            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
        }, null, null, null);
        if (cur==null) throw new IOException("无法列出文件夹");
        byte[] buf = new byte[32768];
        try
        {
            while (cur.moveToNext())
            {
                if (cancel != null && cancel.get()) break;
                String cid = cur.getString(0);
                String cname = cur.getString(1);
                String mime = cur.getString(2);
                if (cname == null || cname.equals(".") || cname.equals("..") || cname.contains("/") || cname.contains("\\")) throw new IOException("文件名无效");
                if (android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(mime))
                {
                    copyDocumentTreeRecursive(c, treeUri, cid, new File(dstDir, cname), res, cancel);
                }
                else
                {
                    android.net.Uri fileUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, cid);
                    File outFile = new File(dstDir, cname);
                    try
                    {
                        InputStream in = c.getContentResolver().openInputStream(fileUri);
                        if (in == null) throw new IOException("无法读取 "+cname);
                        FileOutputStream out = new FileOutputStream(outFile);
                        try
                        {
                            int n;
                            while ((n = in.read(buf)) > 0)
                            {
                                out.write(buf, 0, n);
                                res.extractedBytes += n;
                            }
                            res.extractedFiles++;
                        }
                        finally { out.close(); in.close(); }
                    }
                    catch (Exception e) { throw new IOException("复制失败 · "+cname,e); }
                }
            }
        }
        finally { cur.close(); }
    }

    private static void readProcMemInfo(DashboardStats s)
    {
        try
        {
            BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream("/proc/meminfo"), "UTF-8"));
            try
            {
                String line;
                while ((line = br.readLine()) != null)
                {
                    if (line.startsWith("MemTotal:"))
                    {
                        s.totalRamMb = parseKbLineToMb(line);
                    }
                    else if (line.startsWith("MemAvailable:"))
                    {
                        s.availRamMb = parseKbLineToMb(line);
                    }
                    if (s.totalRamMb > 0 && s.availRamMb > 0) break;
                }
            }
            finally
            {
                br.close();
            }
        }
        catch (Throwable ignored)
        {
        }
    }

    private static long parseKbLineToMb(String line)
    {
        String[] parts = line.trim().split("\\s+");
        if (parts.length >= 2)
        {
            try { return Long.parseLong(parts[1]) / 1024L; } catch (NumberFormatException ignored) {}
        }
        return 0L;
    }

    static final class ProcessStatusInfo
    {
        String role;
        String suffix;
        String processName;
        int pid;
        long pssKb;
        boolean running;
        boolean killable;
    }

    static List<ProcessStatusInfo> listAppProcesses(Context c)
    {
        List<ProcessStatusInfo> out = new ArrayList<ProcessStatusInfo>();
        Map<String, ActivityManager.RunningAppProcessInfo> byName = new HashMap<String, ActivityManager.RunningAppProcessInfo>();
        Map<Integer, Long> pssByPid = new HashMap<Integer, Long>();
        String pkg = c.getPackageName();
        try
        {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null)
            {
                List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
                if (procs != null)
                {
                    List<Integer> pids = new ArrayList<Integer>();
                    for (ActivityManager.RunningAppProcessInfo pi : procs)
                    {
                        if (pi.processName != null && (pi.processName.equals(pkg) || pi.processName.startsWith(pkg + ":")))
                        {
                            byName.put(pi.processName, pi);
                            pids.add(pi.pid);
                        }
                    }
                    if (!pids.isEmpty())
                    {
                        int[] arr = new int[pids.size()];
                        for (int i = 0; i < pids.size(); i++) arr[i] = pids.get(i);
                        Debug.MemoryInfo[] mis = am.getProcessMemoryInfo(arr);
                        if (mis != null)
                        {
                            for (int i = 0; i < arr.length && i < mis.length; i++)
                            {
                                if (mis[i] != null) pssByPid.put(arr[i], (long) Math.max(0, mis[i].getTotalPss()));
                            }
                        }
                    }
                }
            }
        }
        catch (Throwable ignored) {}

        String[][] baseRoles = {
            { "", "主游戏进程 (RimWorld)", "1" },
            { ":launcher", "启动器进程 (:launcher)", "0" },
            { ":workshop", "创意工坊进程 (:workshop)", "1" },
            { ":modprep", "离线预编译 (:modprep)", "1" }
        };
        for (String[] spec : baseRoles)
        {
            String pName = pkg + spec[0];
            ActivityManager.RunningAppProcessInfo pi = byName.get(pName);
            ProcessStatusInfo info = new ProcessStatusInfo();
            info.suffix = spec[0];
            info.role = spec[1];
            info.processName = pName;
            info.killable = "1".equals(spec[2]);
            if (pi != null)
            {
                info.running = true;
                info.pid = pi.pid;
                Long kb = pssByPid.get(pi.pid);
                info.pssKb = kb != null ? kb : 0L;
            }
            out.add(info);
        }

        String[][] optRoles = {
            { ":setup", "初始化部署 (:setup)" },
            { ":files", "系统文档服务 (:files)" }
        };
        for (String[] spec : optRoles)
        {
            ActivityManager.RunningAppProcessInfo pi = byName.get(pkg + spec[0]);
            if (pi != null)
            {
                ProcessStatusInfo info = new ProcessStatusInfo();
                info.suffix = spec[0];
                info.role = spec[1];
                info.processName = pkg + spec[0];
                info.killable = true;
                info.running = true;
                info.pid = pi.pid;
                Long kb = pssByPid.get(pi.pid);
                info.pssKb = kb != null ? kb : 0L;
                out.add(info);
            }
        }
        return out;
    }

    static boolean stopSubProcess(Context c, String suffix)
    {
        if (":launcher".equals(suffix)) return false;
        if (suffix == null || suffix.isEmpty())
        {
            stopGameProcess(c);
            return true;
        }
        try
        {
            if (":workshop".equals(suffix)) c.stopService(new Intent(c, WorkshopService.class));
            else if (":modprep".equals(suffix)) c.stopService(new Intent(c, ModPrepService.class));
            else if (":setup".equals(suffix)) c.stopService(new Intent(c, SetupService.class));
        }
        catch (Throwable ignored) {}
        boolean killed = false;
        try
        {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null)
            {
                List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
                if (procs != null)
                {
                    String target = c.getPackageName() + suffix;
                    for (ActivityManager.RunningAppProcessInfo pi : procs)
                    {
                        if (target.equals(pi.processName))
                        {
                            android.os.Process.killProcess(pi.pid);
                            killed = true;
                        }
                    }
                }
            }
        }
        catch (Throwable ignored) {}
        return killed;
    }

    /**
     * Stops an isolated CoreCLR service process (e.g. ":setup", ":modprep") and waits until it has completely exited.
     * Prevents delivering a new Intent to an older live process whose CoreCLR runtime is already initialized (0x80131022).
     */
    static boolean stopIsolatedProcessAndWait(Context c, String suffix, Class<?> serviceClass, long timeoutMs)
    {
        if (c == null || suffix == null || suffix.isEmpty()) return true;
        if (serviceClass != null)
        {
            try { c.stopService(new Intent(c, serviceClass)); } catch (Throwable ignored) {}
        }
        String target = c.getPackageName() + suffix;
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
        long lastKillAt = 0L;
        while (true)
        {
            boolean alive = false;
            try
            {
                ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null)
                {
                    List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
                    if (procs != null)
                    {
                        long now = System.currentTimeMillis();
                        boolean shouldKill = (now - lastKillAt) >= 1000L;
                        for (ActivityManager.RunningAppProcessInfo pi : procs)
                        {
                            if (target.equals(pi.processName))
                            {
                                alive = true;
                                if (shouldKill)
                                {
                                    Diagnostics.trail(c, "ending leftover " + suffix + " process (pid " + pi.pid + ")");
                                    android.os.Process.killProcess(pi.pid);
                                }
                            }
                        }
                        if (alive && shouldKill) lastKillAt = now;
                    }
                }
            }
            catch (Throwable ignored) {}
            if (!alive) return true;
            if (System.currentTimeMillis() >= deadline) return false;
            try { Thread.sleep(150L); }
            catch (InterruptedException ie)
            {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /** Cleanly terminates any background RimWorld game process without touching saves. */
    static void stopGameProcess(Context c)
    {
        try
        {
            c.stopService(new Intent(c, GameService.class));
        }
        catch (Throwable ignored) {}
        try
        {
            File pidFile = gameAlivePidFile(c);
            if (pidFile.isFile()) pidFile.delete();
        }
        catch (Throwable ignored) {}
        try
        {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null)
            {
                List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
                if (procs != null)
                {
                    String pkg = c.getPackageName();
                    for (ActivityManager.RunningAppProcessInfo pi : procs)
                    {
                        if (pkg.equals(pi.processName))
                        {
                            android.os.Process.killProcess(pi.pid);
                        }
                    }
                }
            }
        }
        catch (Throwable ignored)
        {
        }
    }

    // ---- Modlist & Modpack Profiles ----

    static List<String> readActiveModIds(File xmlFile)
    {
        return parseActiveModIds(readUtf8(xmlFile), false);
    }

    private static List<String> parseActiveModIds(String raw, boolean strict)
    {
        List<String> ids = new ArrayList<>();
        if (raw.isEmpty()) return ids;
        if (raw.charAt(0) == '\uFEFF') raw = raw.substring(1);
        try
        {
            XmlPullParserFactory f = XmlPullParserFactory.newInstance();
            XmlPullParser p = f.newPullParser();
            p.setInput(new StringReader(raw));
            boolean inActive = false;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT)
            {
                if (ev == XmlPullParser.START_TAG)
                {
                    String tag = p.getName();
                    if ("activeMods".equals(tag) || "ids".equals(tag))
                    {
                        inActive = true;
                    }
                    else if (inActive && "li".equals(tag))
                    {
                        String txt = p.nextText();
                        if (txt != null)
                        {
                            String id = txt.trim().toLowerCase(Locale.US);
                            if (!id.isEmpty()) ids.add(id);
                        }
                    }
                }
                else if (ev == XmlPullParser.END_TAG)
                {
                    String tag = p.getName();
                    if ("activeMods".equals(tag) || "ids".equals(tag))
                    {
                        inActive = false;
                    }
                }
                ev = p.next();
            }
        }
        catch (Exception ignored)
        {
            if (strict) return new ArrayList<>();
        }
        if (ids.isEmpty())
        {
            ids.addAll(readTagListFromXml(raw, "modIds"));
        }
        return ids;
    }

    private static List<String> readTagListFromXml(String raw, String containerTag)
    {
        List<String> list = new ArrayList<String>();
        try
        {
            XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
            p.setInput(new StringReader(raw));
            boolean inside = false;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT)
            {
                if (ev == XmlPullParser.START_TAG)
                {
                    String tag = p.getName();
                    if (containerTag.equals(tag)) inside = true;
                    else if (inside && "li".equals(tag))
                    {
                        String txt = p.nextText();
                        if (txt != null)
                        {
                            String id = txt.trim().toLowerCase(Locale.US);
                            if (!id.isEmpty()) list.add(id);
                        }
                    }
                }
                else if (ev == XmlPullParser.END_TAG && containerTag.equals(p.getName()))
                {
                    inside = false;
                }
                ev = p.next();
            }
        }
        catch (Throwable ignored) {}
        return list;
    }

    static List<String> readKnownExpansions(File xmlFile)
    {
        List<String> list = new ArrayList<String>();
        String raw = readUtf8(xmlFile);
        if (raw.isEmpty()) return list;
        try
        {
            XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
            p.setInput(new StringReader(raw));
            boolean inKnown = false;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT)
            {
                if (ev == XmlPullParser.START_TAG)
                {
                    if ("knownExpansions".equals(p.getName())) inKnown = true;
                    else if (inKnown && "li".equals(p.getName()))
                    {
                        String txt = p.nextText();
                        if (txt != null && !txt.trim().isEmpty()) list.add(txt.trim());
                    }
                }
                else if (ev == XmlPullParser.END_TAG && "knownExpansions".equals(p.getName()))
                {
                    inKnown = false;
                }
                ev = p.next();
            }
        }
        catch (Throwable ignored)
        {
        }
        return list;
    }

    static boolean writeModsConfigXml(File dst, String version, List<String> activeIds, List<String> knownExpansions)
    {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        sb.append("<ModsConfigData>\n");
        sb.append("  <version>").append(xmlEscape(version != null && !version.isEmpty() ? version : RECOMMENDED_GAME)).append("</version>\n");
        sb.append("  <activeMods>\n");
        for (String id : activeIds)
        {
            sb.append("    <li>").append(xmlEscape(id)).append("</li>\n");
        }
        sb.append("  </activeMods>\n");
        sb.append("  <knownExpansions>\n");
        for (String exp : knownExpansions)
        {
            sb.append("    <li>").append(xmlEscape(exp)).append("</li>\n");
        }
        sb.append("  </knownExpansions>\n");
        sb.append("</ModsConfigData>\n");
        return writeUtf8Atomic(dst, sb.toString());
    }

    static void ensureDefaultModpackSeeded(Context c)
    {
        File dir = modpacksDir(c);
        File[] existing = dir.listFiles();
        if (existing != null && existing.length > 0) return;
        File cur = modsConfigFile(c);
        if (cur.isFile())
        {
            try
            {
                copyFile(cur, new File(dir, "默认当前方案.xml"));
            }
            catch (IOException ignored)
            {
            }
        }
    }

    static List<ModpackInfo> listModpacks(Context c)
    {
        ensureDefaultModpackSeeded(c);
        List<ModpackInfo> out = new ArrayList<ModpackInfo>();
        File[] files = modpacksDir(c).listFiles();
        if (files != null)
        {
            for (File f : files)
            {
                if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".xml"))
                {
                    ModpackInfo info = new ModpackInfo();
                    info.file = f;
                    String fn = f.getName();
                    info.name = fn.substring(0, fn.length() - 4);
                    info.modCount = readActiveModIds(f).size();
                    info.lastModified = f.lastModified();
                    info.isRml = false;
                    out.add(info);
                }
            }
        }
        File rmlDir = rimworldModListsDir(c);
        File[] rmls = rmlDir.listFiles();
        if (rmls != null)
        {
            for (File f : rmls)
            {
                if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".rml"))
                {
                    ModpackInfo info = new ModpackInfo();
                    info.file = f;
                    String fn = f.getName();
                    info.name = fn.substring(0, fn.length() - 4);
                    info.modCount = readActiveModIds(f).size();
                    info.lastModified = f.lastModified();
                    info.isRml = true;
                    out.add(info);
                }
            }
        }
        Collections.sort(out, new Comparator<ModpackInfo>()
        {
            @Override
            public int compare(ModpackInfo a, ModpackInfo b)
            {
                int cmp = Long.compare(b.lastModified, a.lastModified);
                if (cmp != 0) return cmp;
                return Boolean.compare(a.isRml, b.isRml);
            }
        });
        return out;
    }

    static boolean saveCurrentAsModpack(Context c, String name)
    {
        String safe = sanitizeName(name);
        if (safe.isEmpty()) return false;
        File cur = modsConfigFile(c);
        if (!cur.isFile()) return false;
        String xml=readUtf8(cur);
        return !xml.isEmpty() && writeUtf8Atomic(new File(modpacksDir(c),safe+".xml"),xml);
    }

    private static String officialSteamIdForPkg(String norm)
    {
        if ("ludeon.rimworld".equals(norm)) return "0";
        if ("ludeon.rimworld.royalty".equals(norm)) return "1149640";
        if ("ludeon.rimworld.ideology".equals(norm)) return "1392840";
        if ("ludeon.rimworld.biotech".equals(norm)) return "1826140";
        if ("ludeon.rimworld.anomaly".equals(norm)) return "2380740";
        if ("ludeon.rimworld.odyssey".equals(norm)) return "3022790";
        return null;
    }

    private static String officialMetaNameForPkg(String norm)
    {
        if ("ludeon.rimworld".equals(norm)) return "Core";
        if ("ludeon.rimworld.royalty".equals(norm)) return "Royalty";
        if ("ludeon.rimworld.ideology".equals(norm)) return "Ideology";
        if ("ludeon.rimworld.biotech".equals(norm)) return "Biotech";
        if ("ludeon.rimworld.anomaly".equals(norm)) return "Anomaly";
        if ("ludeon.rimworld.odyssey".equals(norm)) return "Odyssey";
        return null;
    }

    /** Generates official RimWorld 1.7 / RimSort / RimArcho compatible .rml (savedModList) XML. */
    static String buildRmlXml(Context c, List<String> activeIds, List<ModInspectItem> modIndex)
    {
        List<String> ids = (activeIds != null && !activeIds.isEmpty())
            ? activeIds
            : readActiveModIds(modsConfigFile(c));
        List<ModInspectItem> idx = (modIndex != null) ? modIndex : loadModIndexCache(c);
        Map<String, ModInspectItem> map = buildModLookupMap(idx);

        String ver = readModsConfigVersion(modsConfigFile(c));
        if (ver.isEmpty())
        {
            ver = readUtf8(new File(gameDir(c), "Version.txt")).trim();
            int nl = ver.indexOf('\n');
            if (nl > 0) ver = ver.substring(0, nl).trim();
        }
        if (ver.isEmpty()) ver = RECOMMENDED_GAME;

        StringBuilder metaIds = new StringBuilder();
        StringBuilder metaSteamIds = new StringBuilder();
        StringBuilder metaNames = new StringBuilder();
        StringBuilder listIds = new StringBuilder();
        StringBuilder listNames = new StringBuilder();

        for (String raw : ids)
        {
            if (raw == null) continue;
            String trimmed = raw.trim().toLowerCase(Locale.US);
            if (trimmed.isEmpty()) continue;
            String norm = normalizePkgId(trimmed);
            ModInspectItem m = map.get(norm);

            String steamId = officialSteamIdForPkg(norm);
            if (steamId == null)
            {
                steamId = (m != null && m.steamId != null && !m.steamId.isEmpty()) ? m.steamId : "0";
            }
            String displayName = (m != null && m.name != null && !m.name.isEmpty()) ? m.name : null;
            String offMeta = officialMetaNameForPkg(norm);
            String metaName = offMeta != null ? offMeta : (displayName != null ? displayName : trimmed);
            String modListName = displayName != null ? displayName : (offMeta != null ? offMeta : trimmed);

            String escId = xmlEscape(trimmed);
            metaIds.append("\t\t\t<li>").append(escId).append("</li>\n");
            metaSteamIds.append("\t\t\t<li>").append(xmlEscape(steamId)).append("</li>\n");
            metaNames.append("\t\t\t<li>").append(xmlEscape(metaName)).append("</li>\n");
            listIds.append("\t\t\t<li>").append(escId).append("</li>\n");
            listNames.append("\t\t\t<li>").append(xmlEscape(modListName)).append("</li>\n");
        }

        StringBuilder sb = new StringBuilder(Math.max(1024, ids.size() * 140));
        sb.append("\uFEFF<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        sb.append("<savedModList>\n");
        sb.append("\t<meta>\n");
        sb.append("\t\t<gameVersion>").append(xmlEscape(ver)).append("</gameVersion>\n");
        sb.append("\t\t<modIds>\n").append(metaIds).append("\t\t</modIds>\n");
        sb.append("\t\t<modSteamIds>\n").append(metaSteamIds).append("\t\t</modSteamIds>\n");
        sb.append("\t\t<modNames>\n").append(metaNames).append("\t\t</modNames>\n");
        sb.append("\t</meta>\n");
        sb.append("\t<modList>\n");
        sb.append("\t\t<ids>\n").append(listIds).append("\t\t</ids>\n");
        sb.append("\t\t<names>\n").append(listNames).append("\t\t</names>\n");
        sb.append("\t</modList>\n");
        sb.append("</savedModList>");
        return sb.toString();
    }

    static File saveRmlToGameModLists(Context c, String name, List<String> activeIds, List<ModInspectItem> modIndex)
    {
        String safe = sanitizeName(name);
        if (safe.isEmpty()) return null;
        if (safe.toLowerCase(Locale.US).endsWith(".rml")) safe = safe.substring(0, safe.length() - 4);
        if (safe.isEmpty()) return null;
        File dst = new File(rimworldModListsDir(c), safe + ".rml");
        String xml = buildRmlXml(c, activeIds, modIndex);
        return writeUtf8Atomic(dst, xml) ? dst : null;
    }

    static String exportRmlToDownloads(Context c, String name, List<String> activeIds, List<ModInspectItem> modIndex)
    {
        String safe = sanitizeName(name);
        if (safe.isEmpty()) safe = "Port17_ModList";
        if (safe.toLowerCase(Locale.US).endsWith(".rml")) safe = safe.substring(0, safe.length() - 4);
        String fileName = safe + ".rml";
        String xml = buildRmlXml(c, activeIds, modIndex);
        try
        {
            byte[] bytes = xml.getBytes("UTF-8");
            if (Build.VERSION.SDK_INT >= 29)
            {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                values.put(MediaStore.MediaColumns.MIME_TYPE, "application/xml");
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Port17");
                ContentResolver resolver = c.getContentResolver();
                Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri != null)
                {
                    OutputStream out = resolver.openOutputStream(uri);
                    if (out != null)
                    {
                        try { out.write(bytes); }
                        finally { out.close(); }
                        return "下载/Port17/" + fileName;
                    }
                }
            }
            File outFile = new File(new File(extDir(c), "exports"), fileName);
            return writeUtf8Atomic(outFile, xml) ? outFile.getAbsolutePath() : null;
        }
        catch (Throwable e)
        {
            return null;
        }
    }

    static boolean exportRmlToUri(Context c, Uri uri, List<String> activeIds, List<ModInspectItem> modIndex)
    {
        if (uri == null) return false;
        String xml = buildRmlXml(c, activeIds, modIndex);
        try
        {
            OutputStream out = c.getContentResolver().openOutputStream(uri, "wt");
            if (out == null) out = c.getContentResolver().openOutputStream(uri);
            if (out == null) return false;
            try { out.write(xml.getBytes("UTF-8")); }
            finally { out.close(); }
            return true;
        }
        catch (Throwable e)
        {
            return false;
        }
    }

    static boolean applyModpack(Context c, ModpackInfo pack)
    {
        if (pack == null || !pack.file.isFile()) return false;
        File cur = modsConfigFile(c);
        List<String> newIds = readActiveModIds(pack.file);
        if (newIds.isEmpty()) return false;
        if (cur.isFile())
        {
            try
            {
                copyFile(cur, new File(cur.getParentFile(), "ModsConfig.xml.bak"));
            }
            catch (IOException ignored)
            {
            }
        }
        String ver = readUtf8(new File(gameDir(c), "Version.txt")).trim();
        int nl = ver.indexOf('\n');
        if (nl > 0) ver = ver.substring(0, nl).trim();
        List<String> known = readKnownExpansions(cur);
        if (known.isEmpty()) known = readKnownExpansions(pack.file);
        return writeModsConfigXml(cur, ver, newIds, known);
    }

    static synchronized ModpackInfo importExternalModlist(Context c, String name, String xmlOrRmlContent)
    {
        String safe = sanitizeName(name);
        if (safe.isEmpty()) safe = "导入方案_" + (System.currentTimeMillis() / 1000L);
        List<String> ids = parseActiveModIds(xmlOrRmlContent, true);
        for (int i=0; i<ids.size(); i++) ids.set(i, ids.get(i).trim().toLowerCase(Locale.US));
        if (ids.isEmpty()) return null;
        String ver = readUtf8(new File(gameDir(c), "Version.txt")).trim();
        int nl = ver.indexOf('\n');
        if (nl > 0) ver = ver.substring(0, nl).trim();
        List<String> known = readKnownExpansions(modsConfigFile(c));
        ModpackInfo result = new ModpackInfo();
        result.name = SaveOrder.availableName(modpacksDir(c), rimworldModListsDir(c), safe);
        result.file = new File(modpacksDir(c), result.name + ".xml");
        try {
            if (!result.file.createNewFile()) return null;
        } catch (IOException e) { return null; }
        if (!writeModsConfigXml(result.file, ver, ids, known)
                || !ids.equals(parseActiveModIds(readUtf8(result.file), true))) {
            result.file.delete();
            return null;
        }
        result.modCount = ids.size();
        result.lastModified = result.file.lastModified();
        return result;
    }

    static String sanitizeName(String s)
    {
        if (s == null) return "";
        return s.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
    }

    // ---- Mod Index & Pre-Check ----

    static Map<String, ModMeta> scanInstalledMods(Context c)
    {
        Map<String, ModMeta> map = new LinkedHashMap<String, ModMeta>();
        // Official Core & DLCs under game/Data/
        File dataDir = new File(gameDir(c), "Data");
        scanModsInRoot(dataDir, map);
        // User mods under game/Mods/
        scanModsInRoot(modsDir(c), map);
        return map;
    }

    private static void scanModsInRoot(File root, Map<String, ModMeta> map)
    {
        File[] folders = root.listFiles();
        if (folders == null) return;
        for (File dir : folders)
        {
            if (!dir.isDirectory() || dir.getName().startsWith(".")) continue;
            File about = findAboutXml(dir);
            if (about == null) continue;
            ModMeta meta = parseAbout(about, dir);
            if (meta != null && meta.packageId != null && !meta.packageId.isEmpty())
            {
                String key = meta.packageId.toLowerCase(Locale.US);
                if (!map.containsKey(key))
                {
                    map.put(key, meta);
                }
            }
        }
    }

    private static File findAboutXml(File dir)
    {
        return ModIdentity.about(dir);
    }

    private static String extractXmlTagFallback(String raw, String tagName)
    {
        try
        {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<" + tagName + "\\s*>\\s*([^<]+?)\\s*</" + tagName + "\\s*>",
                java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL
            ).matcher(raw);
            if (m.find()) return m.group(1).trim();
        }
        catch (Throwable ignored) {}
        return null;
    }

    private static ModMeta parseAbout(File about, File dir)
    {
        String raw = readUtf8(about);
        if (raw.isEmpty()) return null;
        if (raw.charAt(0) == '\uFEFF') raw = raw.substring(1);
        ModMeta m = new ModMeta();
        m.dir = dir;
        try
        {
            XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
            p.setInput(new StringReader(raw));
            int depth = 0;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT)
            {
                if (ev == XmlPullParser.START_TAG)
                {
                    depth++;
                    String tag = p.getName();
                    if (depth == 2 && "packageId".equalsIgnoreCase(tag))
                    {
                        m.packageId = p.nextText().trim();
                        depth--;
                    }
                    else if (depth == 2 && "name".equalsIgnoreCase(tag))
                    {
                        m.name = p.nextText().trim();
                        depth--;
                    }
                }
                else if (ev == XmlPullParser.END_TAG)
                {
                    depth--;
                }
                ev = p.next();
            }
        }
        catch (Throwable ignored)
        {
        }
        if (m.packageId == null || m.packageId.isEmpty())
        {
            m.packageId = extractXmlTagFallback(raw, "packageId");
        }
        if (m.name == null || m.name.isEmpty())
        {
            m.name = extractXmlTagFallback(raw, "name");
        }
        if (m.name == null || m.name.isEmpty()) m.name = dir.getName();
        File stamp = new File(dir, ".port17-prepared");
        if (stamp.isFile())
        {
            String st = readUtf8(stamp).trim();
            m.hasPrepStamp = ModPrepStatus.verified(dir,st);
            int nl = st.indexOf('\n');
            m.prepRuleLine = nl > 0 ? st.substring(0, nl).trim() : st;
        }
        m.dllCount = countDlls(dir, 0);
        m.hasCnFolder = hasChineseFolder(dir);
        return m;
    }

    private static int countDlls(File dir,int depth)
    {
        if (depth>6) return 0;
        File[] files=dir.listFiles();
        if(files==null) return 0;
        int count=0;
        for(File f:files) {
            String n=f.getName().toLowerCase(Locale.ROOT);
            if (n.startsWith(".") || n.equals("textures") || n.equals("languages") || n.equals("sounds")
                || n.equals("defs") || n.equals("patches") || n.equals("source") || n.equals("about")
                || (n.equals("rimunityruntime") && new File(f,"runtime.json").isFile())) continue;
            if(f.isDirectory()) count+=countDlls(f,depth+1);
            else if(ModPrepStatus.assembly(n)) count++;
        }
        return count;
    }

    private static boolean hasChineseFolder(File modDir)
    {
        String[] rels = {
            "Languages/ChineseSimplified",
            "1.7/Languages/ChineseSimplified",
            "1.6/Languages/ChineseSimplified",
            "Common/Languages/ChineseSimplified",
            "Languages/ChineseTraditional",
            "1.7/Languages/ChineseTraditional"
        };
        for (String r : rels)
        {
            File d = new File(modDir, r);
            if (d.isDirectory())
            {
                File[] ch = d.listFiles();
                if (ch != null && ch.length > 0) return true;
            }
        }
        return false;
    }

    static PrecheckReport runModPrecheck(Context c, ProgressCallback cb)
    {
        return runModPrecheck(c, null, cb);
    }

    static PrecheckReport runModPrecheck(Context c, AtomicBoolean cancel, ProgressCallback cb)
    {
        PrecheckReport rep = new PrecheckReport();
        if (cb != null) cb.onProgress(3, "正在读取启用排序...");
        List<String> active = readActiveModIds(modsConfigFile(c));
        rep.activeCount = active.size();

        // Granular scan of Data/ + Mods/ so the progress bar glides smoothly 5% -> 75%
        Map<String, ModMeta> installed = new LinkedHashMap<String, ModMeta>();
        scanModsInRoot(new File(gameDir(c), "Data"), installed);
        File[] folders = modsDir(c).listFiles();
        int totalFolders = folders != null ? folders.length : 0;
        for (int i = 0; i < totalFolders; i++)
        {
            if (cancel != null && cancel.get()) return rep;
            File dir = folders[i];
            if (!dir.isDirectory() || dir.getName().startsWith(".")) continue;
            File about = findAboutXml(dir);
            if (about == null) continue;
            ModMeta m = parseAbout(about, dir);
            if (m != null && m.packageId != null && !m.packageId.isEmpty())
            {
                installed.put(m.packageId.toLowerCase(Locale.US), m);
            }
            if (cb != null && (i % 25 == 0 || i + 1 == totalFolders))
            {
                int pct = 5 + ((i + 1) * 70) / Math.max(1, totalFolders);
                cb.onProgress(pct, "索引本地模组 " + (i + 1) + " / " + totalFolders);
            }
        }

        Set<String> seen = new HashSet<String>();
        int idx = 0;
        for (String id : active)
        {
            if (cancel != null && cancel.get()) return rep;
            idx++;
            if (!seen.add(id))
            {
                rep.duplicateIds.add(id);
            }
            ModMeta m = installed.get(id);
            if (m == null && id.endsWith("_steam")) m = installed.get(id.substring(0, id.length() - 6));
            if (m == null && !id.endsWith("_steam")) m = installed.get(id + "_steam");
            if (m == null)
            {
                rep.missingCount++;
                rep.missingIds.add(id);
            }
            else
            {
                rep.installedMatched++;
                if (m.dllCount > 0 && !id.startsWith("ludeon.rimworld"))
                {
                    rep.modsWithAssemblies++;
                    if (m.hasPrepStamp && ModPrepStatus.current(m.prepRuleLine))
                    {
                        rep.preppedV16Count++;
                    }
                    else
                    {
                        rep.needPrepCount++;
                        rep.unpreppedMods.add(m.name + " (" + m.dllCount + " DLL)");
                    }
                }
            }
            if (cb != null && (idx % 25 == 0 || idx == active.size()))
            {
                int pct = 75 + (idx * 24) / Math.max(1, active.size());
                cb.onProgress(pct, "核验启用列表 " + idx + " / " + active.size());
            }
        }
        if (cb != null) cb.onProgress(100, "预检完成：启用 " + rep.activeCount + " · 缺失 " + rep.missingCount + " · 预编译 " + rep.preppedV16Count + "/" + rep.modsWithAssemblies);
        return rep;
    }

    // ---- Smart Texture Compression (Safe Mod4 Straight-Alpha Optimizer + Audit & Repair) ----

    private static final Set<String> UNSAFE_TEX_TOKENS = new HashSet<String>(Arrays.asList(
        "ui", "icon", "icons", "widget", "widgets", "hud", "cursor", "cursors",
        "font", "fonts", "misc", "badge", "gizmo", "storyteller", "background",
        "splash", "preview", "effect", "effects", "mote", "motes", "vfx",
        "particle", "particles", "shader", "shaders", "mask", "masks",
        "normal", "normals", "bump", "atlas", "linked", "pipe", "pipes",
        "conduit", "conduits", "terrain", "floor", "floors", "water", "snow",
        "sky", "world", "planet", "uncompressed"
    ));

    static boolean isInTexturesTree(File modsRoot, File f)
    {
        if (modsRoot == null || f == null) return false;
        String modsPrefix = modsRoot.getAbsolutePath();
        String abs = f.getAbsolutePath();
        if (!abs.startsWith(modsPrefix)) return false;
        String rel = abs.substring(modsPrefix.length());
        while (rel.startsWith("/") || rel.startsWith("\\")) rel = rel.substring(1);
        String[] parts = rel.split("[/\\\\]+");
        if (parts.length < 3) return false;
        for (int i = 1; i < parts.length - 1; i++)
        {
            if ("textures".equalsIgnoreCase(parts[i])) return true;
        }
        return false;
    }

    private static boolean hasSiblingIgnoreCase(File dir, String targetName)
    {
        if (dir == null || targetName == null) return false;
        String[] names = dir.list();
        if (names == null) return false;
        for (int i = 0; i < names.length; i++)
        {
            if (names[i].equalsIgnoreCase(targetName)) return true;
        }
        return false;
    }

    private static String stemWithoutPng(String name)
    {
        if (name == null || name.length() <= 4) return "";
        return name.substring(0, name.length() - 4);
    }

    private static List<File> findPairedMasks(File pngFile)
    {
        List<File> masks = new ArrayList<File>();
        if (pngFile == null) return masks;
        File parent = pngFile.getParentFile();
        if (parent == null || !parent.isDirectory()) return masks;
        String stem = stemWithoutPng(pngFile.getName());
        if (stem.isEmpty()) return masks;
        String[] names = parent.list();
        if (names == null) return masks;
        String m1 = stem + "m.png";
        String m2 = stem + "_m.png";
        for (int i = 0; i < names.length; i++)
        {
            String n = names[i];
            if (n.equalsIgnoreCase(m1) || n.equalsIgnoreCase(m2))
            {
                File f = new File(parent, n);
                if (f.isFile()) masks.add(f);
            }
        }
        return masks;
    }

    private static File findDiffuseForMaskBackup(File maskModsFile)
    {
        if (maskModsFile == null) return null;
        File parent = maskModsFile.getParentFile();
        if (parent == null) return null;
        String name = maskModsFile.getName();
        String ln = name.toLowerCase(Locale.US);
        String baseStem = null;
        if (ln.endsWith("_m.png") && name.length() > 6)
        {
            baseStem = name.substring(0, name.length() - 6);
        }
        else if (ln.endsWith("m.png") && name.length() > 5)
        {
            baseStem = name.substring(0, name.length() - 5);
        }
        if (baseStem == null || baseStem.isEmpty()) return null;
        String[] names = parent.list();
        if (names == null) return null;
        String target = baseStem + ".png";
        for (int i = 0; i < names.length; i++)
        {
            if (names[i].equalsIgnoreCase(target))
            {
                File f = new File(parent, names[i]);
                if (f.isFile()) return f;
            }
        }
        return null;
    }

    private static void collectNameTokens(String segment, List<String> out)
    {
        if (segment == null || segment.isEmpty()) return;
        String[] rough = segment.split("[_\\-\\s/.]+");
        for (int i = 0; i < rough.length; i++)
        {
            String tok = rough[i];
            if (tok.isEmpty()) continue;
            int start = 0;
            for (int j = 1; j < tok.length(); j++)
            {
                char prev = tok.charAt(j - 1);
                char cur = tok.charAt(j);
                if (Character.isLowerCase(prev) && Character.isUpperCase(cur))
                {
                    out.add(tok.substring(start, j).toLowerCase(Locale.US));
                    start = j;
                }
            }
            out.add(tok.substring(start).toLowerCase(Locale.US));
        }
    }

    private static boolean hasUnsafePathTokens(File modsRoot, File pngFile)
    {
        if (modsRoot == null || pngFile == null) return true;
        String modsPrefix = modsRoot.getAbsolutePath();
        String abs = pngFile.getAbsolutePath();
        if (!abs.startsWith(modsPrefix)) return true;
        String rel = abs.substring(modsPrefix.length());
        while (rel.startsWith("/") || rel.startsWith("\\")) rel = rel.substring(1);
        String[] parts = rel.split("[/\\\\]+");
        if (parts.length < 3) return true;
        int texIdx = -1;
        for (int i = 1; i < parts.length - 1; i++)
        {
            if ("textures".equalsIgnoreCase(parts[i]))
            {
                texIdx = i;
                break;
            }
        }
        if (texIdx < 1) return true;
        List<String> tokens = new ArrayList<String>();
        for (int i = texIdx + 1; i < parts.length - 1; i++)
        {
            collectNameTokens(parts[i], tokens);
        }
        collectNameTokens(stemWithoutPng(parts[parts.length - 1]), tokens);
        for (int i = 0; i < tokens.size(); i++)
        {
            if (UNSAFE_TEX_TOKENS.contains(tokens.get(i))) return true;
        }
        return false;
    }

    static boolean isSafeTextureCandidate(File modsRoot, File pngFile)
    {
        if (modsRoot == null || pngFile == null || !pngFile.isFile()) return false;
        String name = pngFile.getName();
        String ln = name.toLowerCase(Locale.US);
        if (!ln.endsWith(".png")) return false;
        if (ln.endsWith("_m.png") || ln.endsWith("_n.png") || ln.endsWith("_uncompressed.png")) return false;
        if (!isInTexturesTree(modsRoot, pngFile)) return false;
        String stem = stemWithoutPng(name);
        if (stem.isEmpty()) return false;
        File parent = pngFile.getParentFile();
        if (stem.length() > 1 && (stem.endsWith("m") || stem.endsWith("M")))
        {
            String basePng = stem.substring(0, stem.length() - 1) + ".png";
            if (hasSiblingIgnoreCase(parent, basePng)) return false;
        }
        if (hasSiblingIgnoreCase(parent, stem + ".dds")) return false;
        return !hasUnsafePathTokens(modsRoot, pngFile);
    }

    static int[] computeAlignedTargetDim(int w, int h, int maxDim)
    {
        if (w <= 0 || h <= 0 || maxDim < 4) return null;
        if (w <= maxDim && h <= maxDim) return null;
        int minSide = Math.min(w, h);
        int maxSide = Math.max(w, h);
        if (maxSide >= minSide * 3) return null;
        double ratio = Math.min((double) maxDim / (double) w, (double) maxDim / (double) h);
        int nw = (int) ((Math.round(w * ratio) + 2L) / 4L) * 4;
        int nh = (int) ((Math.round(h * ratio) + 2L) / 4L) * 4;
        nw = Math.max(4, Math.min(maxDim, nw));
        nh = Math.max(4, Math.min(maxDim, nh));
        if ((long) nw * (long) nh >= (long) w * (long) h) return null;
        double origAspect = (double) w / (double) h;
        double newAspect = (double) nw / (double) nh;
        if (Math.abs(newAspect / origAspect - 1.0) > 0.025) return null;
        return new int[] { nw, nh };
    }

    static int[] scaleRgbaStraight(int[] src, int sw, int sh, int dw, int dh, boolean isMask)
    {
        int[] dst = new int[dw * dh];
        double scaleX = (double) sw / (double) dw;
        double scaleY = (double) sh / (double) dh;
        for (int dy = 0; dy < dh; dy++)
        {
            double sy0 = dy * scaleY;
            double sy1 = (dy + 1) * scaleY;
            int iy0 = Math.max(0, (int) Math.floor(sy0));
            int iy1 = Math.min(sh - 1, (int) Math.ceil(sy1) - 1);
            for (int dx = 0; dx < dw; dx++)
            {
                double sx0 = dx * scaleX;
                double sx1 = (dx + 1) * scaleX;
                int ix0 = Math.max(0, (int) Math.floor(sx0));
                int ix1 = Math.min(sw - 1, (int) Math.ceil(sx1) - 1);

                double totalArea = 0.0;
                double sumA = 0.0;
                double sumR = 0.0, sumG = 0.0, sumB = 0.0;
                double sumRgbW = 0.0;

                for (int sy = iy0; sy <= iy1; sy++)
                {
                    double wy = Math.min(sy + 1.0, sy1) - Math.max((double) sy, sy0);
                    if (wy <= 0.0) continue;
                    int rowOff = sy * sw;
                    for (int sx = ix0; sx <= ix1; sx++)
                    {
                        double wx = Math.min(sx + 1.0, sx1) - Math.max((double) sx, sx0);
                        if (wx <= 0.0) continue;
                        double area = wx * wy;
                        int argb = src[rowOff + sx];
                        int a = (argb >>> 24) & 0xFF;
                        int r = (argb >>> 16) & 0xFF;
                        int g = (argb >>> 8) & 0xFF;
                        int b = argb & 0xFF;
                        totalArea += area;
                        sumA += area * a;
                        if (isMask)
                        {
                            sumR += area * r;
                            sumG += area * g;
                            sumB += area * b;
                        }
                        else if (a > 0)
                        {
                            double wRgb = area * a;
                            sumRgbW += wRgb;
                            sumR += wRgb * r;
                            sumG += wRgb * g;
                            sumB += wRgb * b;
                        }
                    }
                }

                int outA = totalArea > 0.0 ? clampByte(Math.round(sumA / totalArea)) : 0;
                int outR, outG, outB;
                if (isMask)
                {
                    outR = totalArea > 0.0 ? clampByte(Math.round(sumR / totalArea)) : 0;
                    outG = totalArea > 0.0 ? clampByte(Math.round(sumG / totalArea)) : 0;
                    outB = totalArea > 0.0 ? clampByte(Math.round(sumB / totalArea)) : 0;
                }
                else if (sumRgbW > 0.0)
                {
                    outR = clampByte(Math.round(sumR / sumRgbW));
                    outG = clampByte(Math.round(sumG / sumRgbW));
                    outB = clampByte(Math.round(sumB / sumRgbW));
                }
                else
                {
                    outR = 0;
                    outG = 0;
                    outB = 0;
                }
                dst[dy * dw + dx] = (outA << 24) | (outR << 16) | (outG << 8) | outB;
            }
        }
        return dst;
    }

    private static int clampByte(long v)
    {
        if (v < 0L) return 0;
        if (v > 255L) return 255;
        return (int) v;
    }

    private static int[] readImageBounds(File f)
    {
        if (f == null || !f.isFile()) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null;
        return new int[] { opts.outWidth, opts.outHeight };
    }

    private static boolean downscalePngStraight(File srcFile, File dstTmp, int nw, int nh, boolean isMask)
    {
        int[] bounds = readImageBounds(srcFile);
        if (bounds == null) return false;
        long pixels = (long) bounds[0] * (long) bounds[1];
        if (pixels <= 0L || pixels > 33554432L) return false;

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        opts.inPremultiplied = false;
        opts.inScaled = false;
        // On huge 2K/4K source textures (>4M pixels), pre-subsample 2x during native decode when
        // exact 2x division still stays >= target size: cuts peak 4096^2 decode RAM from ~128 MB to ~32 MB
        // and speeds up downscaling ~4x without sacrificing straight-alpha mod4 quality.
        if (!isMask && pixels > 4000000L
            && (bounds[0] % 2 == 0) && (bounds[1] % 2 == 0)
            && (bounds[0] / 2) >= nw && (bounds[1] / 2) >= nh)
        {
            opts.inSampleSize = 2;
        }
        Bitmap src = BitmapFactory.decodeFile(srcFile.getAbsolutePath(), opts);
        if (src == null) return false;
        int sw = src.getWidth();
        int sh = src.getHeight();
        int[] srcPx;
        try
        {
            if (sw <= 0 || sh <= 0 || (long) sw * (long) sh > 33554432L) return false;
            srcPx = new int[sw * sh];
            src.getPixels(srcPx, 0, sw, 0, 0, sw, sh);
        }
        finally
        {
            src.recycle();
        }

        int[] dstPx = scaleRgbaStraight(srcPx, sw, sh, nw, nh, isMask);
        srcPx = null; // Release large source pixel buffer before allocating output Bitmap
        Bitmap dst = null;
        try
        {
            dst = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888);
            try { dst.setPremultiplied(false); } catch (Throwable ignored) {}
            dst.setPixels(dstPx, 0, nw, 0, 0, nw, nh);
            FileOutputStream out = new FileOutputStream(dstTmp);
            boolean ok;
            try
            {
                ok = dst.compress(Bitmap.CompressFormat.PNG, 100, out);
                out.flush();
            }
            finally
            {
                out.close();
            }
            if (!ok || !dstTmp.isFile() || dstTmp.length() <= 0L) return false;
        }
        catch (Throwable e)
        {
            return false;
        }
        finally
        {
            if (dst != null) dst.recycle();
        }

        int[] check = readImageBounds(dstTmp);
        return check != null && check[0] == nw && check[1] == nh;
    }

    private static void safeReplaceFile(File tmp, File target) throws IOException
    {
        if (!tmp.renameTo(target))
        {
            copyFile(tmp, target);
            tmp.delete();
        }
    }

    private static String relPathUnder(File root, File f)
    {
        String prefix = root.getAbsolutePath();
        String abs = f.getAbsolutePath();
        String rel = abs.startsWith(prefix) ? abs.substring(prefix.length()) : ("/" + f.getName());
        while (rel.startsWith("/") || rel.startsWith("\\")) rel = rel.substring(1);
        return rel;
    }

    static long[] readAstcCacheStats(Context c)
    {
        long count = 0L, bytes = 0L;
        try
        {
            File astcDir = new File(new File(rwUserDir(c), "TextureCache"), "astc1");
            File[] files = astcDir.listFiles();
            if (files != null)
            {
                for (int i = 0; i < files.length; i++)
                {
                    File f = files[i];
                    if (f.isFile() && f.getName().endsWith(".astc"))
                    {
                        count++;
                        bytes += f.length();
                    }
                }
            }
        }
        catch (Throwable ignored) {}
        return new long[] { count, bytes };
    }

    static long invalidateStaleTextureCaches(Context c)
    {
        long freed = 0L;
        try
        {
            File rw = rwUserDir(c);
            File texCache = new File(rw, "TextureCache");
            File atlasChecked = new File(texCache, "atlas-checked2.txt");
            if (atlasChecked.isFile())
            {
                long len = atlasChecked.length();
                if (atlasChecked.delete()) freed += len;
            }
            // Clear ARM Mali / Dimensity ASTC 4x4 cache (TextureCache/astc1) so resized/restored textures
            // never leave stale pre-compression .astc blobs filling the ASTC quota and forcing 4x RGBA fallback.
            File astc1 = new File(texCache, "astc1");
            if (astc1.isDirectory())
            {
                long astcBytes = dirSize(astc1);
                deleteRecursive(astc1);
                astc1.mkdirs();
                freed += astcBytes;
            }
            File v47 = new File(texCache, "v47");
            File[] tiers = v47.listFiles();
            if (tiers != null)
            {
                for (int i = 0; i < tiers.length; i++)
                {
                    File tier = tiers[i];
                    if (!tier.isDirectory()) continue;
                    File[] packs = tier.listFiles();
                    if (packs == null) continue;
                    for (int j = 0; j < packs.length; j++)
                    {
                        File p = packs[j];
                        String n = p.getName();
                        if (n.startsWith("pages.") && (n.endsWith(".zip") || n.endsWith(".zip.lock")))
                        {
                            long len = p.length();
                            if (p.delete()) freed += len;
                        }
                    }
                }
            }
            File gppCache = new File(new File(rw, "Config"), "GppDdsVram_17.txt");
            if (gppCache.isFile())
            {
                long len = gppCache.length();
                if (gppCache.delete()) freed += len;
            }
        }
        catch (Throwable ignored) {}
        return freed;
    }

    private static boolean isMaskBackupFile(File modsFile)
    {
        String ln = modsFile.getName().toLowerCase(Locale.US);
        if (ln.endsWith("_m.png")) return true;
        if (ln.endsWith("m.png") && modsFile.getName().length() > 5)
        {
            return findDiffuseForMaskBackup(modsFile) != null;
        }
        return false;
    }

    private static int classifyBackupIssue(File modsRoot, File bakFile, File modFile)
    {
        // Return bitmask: 1=unchanged, 2=maskMismatch, 4=nonMod4, 8=ddsConflict, 16=unsafePathOrAspect
        if (!modFile.isFile()) return 0;
        int[] bakWh = readImageBounds(bakFile);
        int[] curWh = readImageBounds(modFile);
        if (bakWh == null || curWh == null) return 0;

        if (isMaskBackupFile(modFile))
        {
            File diffuse = findDiffuseForMaskBackup(modFile);
            if (diffuse == null) return 0;
            int flags = 0;
            int[] diffWh = readImageBounds(diffuse);
            if (diffWh != null && (diffWh[0] != curWh[0] || diffWh[1] != curWh[1])) flags |= 2;
            if (curWh[0] % 4 != 0 || curWh[1] % 4 != 0) flags |= 4;
            if (!isSafeTextureCandidate(modsRoot, diffuse))
            {
                String stem = stemWithoutPng(diffuse.getName());
                if (hasSiblingIgnoreCase(diffuse.getParentFile(), stem + ".dds")) flags |= 8;
                else flags |= 16;
            }
            if (flags == 0 && curWh[0] == bakWh[0] && curWh[1] == bakWh[1]) flags |= 1;
            return flags;
        }

        int flags = 0;
        if (!isInTexturesTree(modsRoot, modFile) || hasUnsafePathTokens(modsRoot, modFile))
        {
            flags |= 16;
        }
        else if (Math.max(bakWh[0], bakWh[1]) >= Math.min(bakWh[0], bakWh[1]) * 3)
        {
            flags |= 16;
        }
        String stem = stemWithoutPng(modFile.getName());
        if (hasSiblingIgnoreCase(modFile.getParentFile(), stem + ".dds"))
        {
            flags |= 8;
        }
        if (curWh[0] % 4 != 0 || curWh[1] % 4 != 0)
        {
            flags |= 4;
        }
        List<File> masks = findPairedMasks(modFile);
        for (int i = 0; i < masks.size(); i++)
        {
            int[] mWh = readImageBounds(masks.get(i));
            if (mWh != null && (mWh[0] != curWh[0] || mWh[1] != curWh[1]))
            {
                flags |= 2;
                break;
            }
        }
        if (flags == 0 && curWh[0] == bakWh[0] && curWh[1] == bakWh[1])
        {
            flags |= 1;
        }
        return flags;
    }

    static TextureBackupAudit auditBackedUpTextures(Context c)
    {
        TextureBackupAudit audit = new TextureBackupAudit();
        File backupRoot = texBackupDir(c);
        File modsRoot = modsDir(c);
        List<File> backups = new ArrayList<File>();
        collectFiles(backupRoot, backups);
        audit.totalBackedUp = backups.size();
        for (int i = 0; i < backups.size(); i++)
        {
            File b = backups.get(i);
            String rel = relPathUnder(backupRoot, b);
            if (rel.isEmpty()) continue;
            File modFile = new File(modsRoot, rel);
            int flags = classifyBackupIssue(modsRoot, b, modFile);
            if ((flags & 2) != 0) audit.maskMismatchCount++;
            if ((flags & 4) != 0) audit.nonMod4Count++;
            if ((flags & 8) != 0) audit.ddsConflictCount++;
            if ((flags & 16) != 0) audit.unsafePathOrAspectCount++;
            if ((flags & 1) != 0) audit.unchangedBackupCount++;
            if ((flags & (2 | 4 | 8 | 16)) != 0) audit.problemFileCount++;
        }
        return audit;
    }

    private static void pruneEmptyDirs(File dir, File stopRoot)
    {
        while (dir != null && !dir.equals(stopRoot))
        {
            String[] ch = dir.list();
            if (ch == null || ch.length > 0) break;
            dir.delete();
            dir = dir.getParentFile();
        }
    }

    static String repairLegacyCompressedTextures(Context c, AtomicBoolean cancel, ProgressCallback cb)
    {
        File backupRoot = texBackupDir(c);
        File modsRoot = modsDir(c);
        List<File> backups = new ArrayList<File>();
        collectFiles(backupRoot, backups);
        int restored = 0, droppedUnchanged = 0, healthyKept = 0;
        for (int i = 0; i < backups.size(); i++)
        {
            if (cancel != null && cancel.get()) break;
            File b = backups.get(i);
            String rel = relPathUnder(backupRoot, b);
            if (rel.isEmpty()) continue;
            File modFile = new File(modsRoot, rel);
            int flags = classifyBackupIssue(modsRoot, b, modFile);
            if ((flags & (2 | 4 | 8 | 16)) != 0)
            {
                try
                {
                    File tmp = new File(modFile.getParentFile(), modFile.getName() + ".port17tmp");
                    copyFile(b, tmp);
                    safeReplaceFile(tmp, modFile);
                    b.delete();
                    pruneEmptyDirs(b.getParentFile(), backupRoot);
                    restored++;
                }
                catch (IOException ignored) {}
            }
            else if ((flags & 1) != 0)
            {
                if (b.delete())
                {
                    pruneEmptyDirs(b.getParentFile(), backupRoot);
                    droppedUnchanged++;
                }
            }
            else
            {
                healthyKept++;
            }
            if (cb != null && (i % 15 == 0 || i == backups.size() - 1))
            {
                cb.onProgress(((i + 1) * 95) / Math.max(1, backups.size()),
                    "正在修复异常贴图：已还原问题图 " + restored + " 张，清理冗余备份 " + droppedUnchanged + " 张...");
            }
        }
        long cacheCleared = (restored > 0) ? invalidateStaleTextureCaches(c) : 0L;
        if (cb != null)
        {
            cb.onProgress(100, "修复完成：还原异常贴图 " + restored + " 张");
        }
        return "修复完成：已还原异常贴图 " + restored + " 张，清理未缩放冗余备份 " + droppedUnchanged + " 张，保留健康优化图 " + healthyKept + " 张"
            + (cacheCleared > 0 ? ("，清除旧缓存 " + formatBytes(cacheCleared)) : "") + "。";
    }

    static TextureScanResult scanActiveModTextures(Context c, int maxDim, ProgressCallback cb)
    {
        return scanActiveModTextures(c, maxDim, null, cb);
    }

    static TextureScanResult scanActiveModTextures(Context c, int maxDim, AtomicBoolean cancel, ProgressCallback cb)
    {
        TextureScanResult res = new TextureScanResult();
        List<String> active = readActiveModIds(modsConfigFile(c));
        Map<String, ModMeta> installed = scanInstalledMods(c);
        File modsRoot = modsDir(c);
        File backupRoot = texBackupDir(c);
        res.backedUpCount = countFiles(backupRoot);

        int idx = 0;
        for (String id : active)
        {
            if (cancel != null && cancel.get()) return res;
            idx++;
            if (id.startsWith("ludeon.rimworld")) continue;
            ModMeta m = installed.get(id);
            if (m == null && id.endsWith("_steam")) m = installed.get(id.substring(0, id.length() - 6));
            if (m == null && !id.endsWith("_steam")) m = installed.get(id + "_steam");
            if (m == null || !m.dir.getAbsolutePath().startsWith(modsRoot.getAbsolutePath())) continue;
            res.scannedMods++;
            scanTexturesInDir(modsRoot, m.dir, maxDim, res, cancel);
            if (cb != null && (idx % 15 == 0 || idx == active.size()))
            {
                cb.onProgress((idx * 95) / Math.max(1, active.size()), "扫描贴图进度：" + idx + "/" + active.size() + " 模组，可安全瘦身 " + res.oversizedCount + " 张...");
            }
        }
        if (cb != null) cb.onProgress(100, "扫描完成：共 " + res.totalPngs + " 张 PNG，可安全优化 " + res.oversizedCount + " 张（预计省显存 " + formatBytes(res.estimatedVramSavedBytes) + "）。");
        return res;
    }

    private static void scanTexturesInDir(File modsRoot, File dir, int maxDim, TextureScanResult res, AtomicBoolean cancel)
    {
        if (cancel != null && cancel.get()) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list)
        {
            if (cancel != null && cancel.get()) return;
            if (f.isDirectory())
            {
                String nm = f.getName().toLowerCase(Locale.US);
                if (nm.equals("about") || nm.equals("ui") || nm.equals("languages") || nm.equals("defs") || nm.equals("assemblies") || nm.equals("sounds") || nm.equals("docs") || nm.equals("blueprints"))
                {
                    continue;
                }
                scanTexturesInDir(modsRoot, f, maxDim, res, cancel);
            }
            else if (f.isFile())
            {
                String ln = f.getName().toLowerCase(Locale.US);
                if (!ln.endsWith(".png")) continue;
                res.totalPngs++;
                res.totalPngBytes += f.length();
                if (f.length() < 32 * 1024) continue;
                if (!isSafeTextureCandidate(modsRoot, f))
                {
                    String stem = stemWithoutPng(f.getName());
                    if (hasSiblingIgnoreCase(f.getParentFile(), stem + ".dds")) res.skippedDdsCount++;
                    else res.skippedUnsafeCount++;
                    continue;
                }
                int[] wh = readImageBounds(f);
                if (wh == null) continue;
                int[] target = computeAlignedTargetDim(wh[0], wh[1], maxDim);
                if (target != null)
                {
                    res.oversizedCount++;
                    res.oversizedBytes += f.length();
                    res.oversizedFiles.add(f);
                    List<File> masks = findPairedMasks(f);
                    res.pairedMaskCount += masks.size();
                    long savedPx = ((long) wh[0] * wh[1] - (long) target[0] * target[1]) * (1L + masks.size());
                    if (savedPx > 0L) res.estimatedVramSavedBytes += (savedPx * 4L) / 3L;
                }
                else if (wh[0] > maxDim || wh[1] > maxDim)
                {
                    res.skippedUnsafeCount++;
                }
            }
        }
    }

    static String compressOversizedTextures(Context c, List<File> files, int maxDim, AtomicBoolean cancel, ProgressCallback cb)
    {
        File modsRoot = modsDir(c);
        File backupRoot = texBackupDir(c);
        int done = 0, masksDone = 0, skipped = 0, oomSkipped = 0;
        long bytesBefore = 0L, bytesAfter = 0L, vramSaved = 0L;

        for (int i = 0; i < files.size(); i++)
        {
            if (cancel != null && cancel.get())
            {
                if (cb != null) cb.onProgress((i * 100) / Math.max(1, files.size()), "用户已中止贴图压缩。");
                break;
            }
            File f = files.get(i);
            if (!isSafeTextureCandidate(modsRoot, f)) { skipped++; continue; }
            List<File> createdTmps = new ArrayList<File>();
            try
            {
                int[] wh = readImageBounds(f);
                if (wh == null) { skipped++; continue; }
                int[] target = computeAlignedTargetDim(wh[0], wh[1], maxDim);
                if (target == null) { skipped++; continue; }
                int nw = target[0], nh = target[1];

                List<File> masks = findPairedMasks(f);
                List<File> validMasks = new ArrayList<File>();
                List<File> maskTmps = new ArrayList<File>();
                boolean maskOk = true;
                for (int mi = 0; mi < masks.size(); mi++)
                {
                    File mf = masks.get(mi);
                    int[] mwh = readImageBounds(mf);
                    if (mwh == null || mwh[0] != wh[0] || mwh[1] != wh[1])
                    {
                        maskOk = false;
                        break;
                    }
                    File mTmp = new File(mf.getParentFile(), mf.getName() + ".port17tmp");
                    createdTmps.add(mTmp);
                    if (!downscalePngStraight(mf, mTmp, nw, nh, true))
                    {
                        maskOk = false;
                        break;
                    }
                    validMasks.add(mf);
                    maskTmps.add(mTmp);
                }
                if (!maskOk)
                {
                    for (int ti = 0; ti < createdTmps.size(); ti++) createdTmps.get(ti).delete();
                    skipped++;
                    continue;
                }

                File dTmp = new File(f.getParentFile(), f.getName() + ".port17tmp");
                createdTmps.add(dTmp);
                if (!downscalePngStraight(f, dTmp, nw, nh, false))
                {
                    for (int ti = 0; ti < createdTmps.size(); ti++) createdTmps.get(ti).delete();
                    skipped++;
                    continue;
                }

                // Back up originals only after all tmp outputs succeeded & passed dimension verification
                File dBak = new File(backupRoot, relPathUnder(modsRoot, f));
                if (!dBak.isFile()) copyFile(f, dBak);
                for (int mi = 0; mi < validMasks.size(); mi++)
                {
                    File mf = validMasks.get(mi);
                    File mBak = new File(backupRoot, relPathUnder(modsRoot, mf));
                    if (!mBak.isFile()) copyFile(mf, mBak);
                }

                long origLen = f.length();
                long tmpLen = dTmp.length();
                safeReplaceFile(dTmp, f);
                bytesBefore += origLen;
                bytesAfter += tmpLen;
                done++;
                vramSaved += (((long) wh[0] * wh[1] - (long) nw * nh) * 4L) / 3L;

                for (int mi = 0; mi < validMasks.size(); mi++)
                {
                    File mf = validMasks.get(mi);
                    File mTmp = maskTmps.get(mi);
                    long mOrig = mf.length();
                    long mLen = mTmp.length();
                    safeReplaceFile(mTmp, mf);
                    bytesBefore += mOrig;
                    bytesAfter += mLen;
                    masksDone++;
                    vramSaved += (((long) wh[0] * wh[1] - (long) nw * nh) * 4L) / 3L;
                }
            }
            catch (OutOfMemoryError oom)
            {
                for (int ti = 0; ti < createdTmps.size(); ti++) createdTmps.get(ti).delete();
                skipped++;
                oomSkipped++;
                System.gc();
            }
            catch (Throwable e)
            {
                for (int ti = 0; ti < createdTmps.size(); ti++) createdTmps.get(ti).delete();
                skipped++;
            }
            if (done > 0 && (done % 16 == 0))
            {
                System.gc();
            }
            if (cb != null && (i % 8 == 0 || i == files.size() - 1))
            {
                cb.onProgress(((i + 1) * 100) / Math.max(1, files.size()),
                    "已优化 " + done + "/" + files.size() + " 张（含遮罩 " + masksDone + "，跳过 " + skipped + "），预计省显存 " + formatBytes(vramSaved));
            }
        }
        long cacheCleared = (done > 0) ? invalidateStaleTextureCaches(c) : 0L;
        return "完成：安全优化 " + done + " 张贴图" + (masksDone > 0 ? ("（同步遮罩 " + masksDone + " 张）") : "")
            + "，跳过 " + skipped + " 张"
            + (oomSkipped > 0 ? ("（其中超大解码内存不足跳过 " + oomSkipped + " 张）") : "")
            + "，预计省显存 " + formatBytes(vramSaved)
            + "，磁盘净变化 " + formatBytes(Math.max(0L, bytesBefore - bytesAfter))
            + (cacheCleared > 0 ? ("，已清理旧图集/ASTC 缓存 " + formatBytes(cacheCleared)) : "")
            + "（原图已备份，可随时还原）。";
    }

    static int restoreBackedUpTextures(Context c, ProgressCallback cb)
    {
        return restoreBackedUpTextures(c, null, cb);
    }

    static int restoreBackedUpTextures(Context c, AtomicBoolean cancel, ProgressCallback cb)
    {
        File backupRoot = texBackupDir(c);
        File modsRoot = modsDir(c);
        List<File> backups = new ArrayList<File>();
        collectFiles(backupRoot, backups);
        int restored = 0;
        boolean stopped = false;
        for (int i = 0; i < backups.size(); i++)
        {
            if (cancel != null && cancel.get()) { stopped = true; break; }
            File b = backups.get(i);
            String rel = relPathUnder(backupRoot, b);
            if (rel.isEmpty()) continue;
            File dst = new File(modsRoot, rel);
            try
            {
                File tmp = new File(dst.getParentFile(), dst.getName() + ".port17tmp");
                copyFile(b, tmp);
                safeReplaceFile(tmp, dst);
                b.delete();
                restored++;
            }
            catch (IOException ignored)
            {
            }
            if (cb != null && (i % 10 == 0 || i == backups.size() - 1))
            {
                cb.onProgress(((i + 1) * 100) / Math.max(1, backups.size()), "已还原原图 " + restored + "/" + backups.size() + " 张...");
            }
        }
        if (!stopped)
        {
            deleteRecursive(backupRoot);
            backupRoot.mkdirs();
        }
        if (restored > 0) invalidateStaleTextureCaches(c);
        return restored;
    }

    private static int countFiles(File dir)
    {
        List<File> l = new ArrayList<File>();
        collectFiles(dir, l);
        return l.size();
    }

    private static void collectFiles(File dir, List<File> out)
    {
        if (dir == null || !dir.exists()) return;
        if (dir.isFile()) { out.add(dir); return; }
        File[] ch = dir.listFiles();
        if (ch != null)
        {
            for (File f : ch) collectFiles(f, out);
        }
    }

    // ---- Built-in Launcher AI Translator, Glossary & Workbench (Zero Game Mod Needed) ----

    private static final Pattern PATTERN_SIMPLE_XML_KV = Pattern.compile("<([A-Za-z_][A-Za-z0-9_.\\-:]*)>([^<]*)</\\1>");
    private static final Pattern PATTERN_PLACEHOLDER = Pattern.compile("\\{[^}]{1,48}\\}|%[sd]");

    static File aiGlossaryFile(Context c)
    {
        return new File(new File(extDir(c), "launcher"), "ai_glossary.txt");
    }

    static File aiSkipFile(Context c)
    {
        return new File(new File(extDir(c), "launcher"), "ai_skip_keys.txt");
    }

    static LinkedHashMap<String, String> loadAiGlossary(Context c)
    {
        if (c == null) return new LinkedHashMap<String, String>();
        return readKv(aiGlossaryFile(c));
    }

    static void saveAiGlossaryEntry(Context c, String term, String cn)
    {
        if (c == null || term == null || term.trim().isEmpty() || cn == null || cn.trim().isEmpty()) return;
        setKv(aiGlossaryFile(c), term.trim(), cn.trim());
    }

    static void removeAiGlossaryEntry(Context c, String term)
    {
        if (c == null || term == null || term.trim().isEmpty()) return;
        removeKv(aiGlossaryFile(c), term.trim());
    }

    static Set<String> loadAiSkipSet(Context c)
    {
        Set<String> out = new HashSet<String>();
        if (c == null) return out;
        String raw = readUtf8(aiSkipFile(c));
        if (raw.isEmpty()) return out;
        for (String line : raw.split("\r?\n"))
        {
            String t = line.trim().toLowerCase(Locale.US);
            if (!t.isEmpty() && !t.startsWith("#")) out.add(t);
        }
        return out;
    }

    static void addAiSkipKey(Context c, String scope, String key)
    {
        if (c == null || scope == null || key == null) return;
        String entry = (scope.trim() + "|" + key.trim()).toLowerCase(Locale.US);
        Set<String> cur = loadAiSkipSet(c);
        if (cur.add(entry)) writeAiSkipSet(c, cur);
    }

    static void removeAiSkipKey(Context c, String scope, String key)
    {
        if (c == null || scope == null || key == null) return;
        String entry = (scope.trim() + "|" + key.trim()).toLowerCase(Locale.US);
        Set<String> cur = loadAiSkipSet(c);
        if (cur.remove(entry)) writeAiSkipSet(c, cur);
    }

    private static void writeAiSkipSet(Context c, Set<String> set)
    {
        List<String> sorted = new ArrayList<String>(set);
        Collections.sort(sorted);
        StringBuilder sb = new StringBuilder();
        for (String s : sorted) sb.append(s).append('\n');
        writeUtf8(aiSkipFile(c), sb.toString());
    }

    static boolean isValidXmlTagName(String key)
    {
        if (key == null) return false;
        String k = key.trim();
        if (k.isEmpty()) return false;
        char c0 = k.charAt(0);
        if (!((c0 >= 'a' && c0 <= 'z') || (c0 >= 'A' && c0 <= 'Z') || c0 == '_')) return false;
        for (int i = 1; i < k.length(); i++)
        {
            char ch = k.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
                || (ch >= '0' && ch <= '9') || ch == '_' || ch == '.' || ch == '-';
            if (!ok) return false;
        }
        return true;
    }

    private static List<String> parseLoadFoldersSection(File modDir)
    {
        List<String> folders = new ArrayList<String>();
        File lf = new File(modDir, "LoadFolders.xml");
        if (!lf.isFile()) return folders;
        String raw = readUtf8(lf);
        if (raw.isEmpty()) return folders;
        List<String> v17 = new ArrayList<String>();
        List<String> v16 = new ArrayList<String>();
        List<String> vDef = new ArrayList<String>();
        try
        {
            XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
            p.setInput(new StringReader(raw));
            int depth = 0;
            String curVer = null;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT)
            {
                if (ev == XmlPullParser.START_TAG)
                {
                    depth++;
                    if (depth == 2)
                    {
                        curVer = p.getName();
                    }
                    else if (depth == 3 && "li".equalsIgnoreCase(p.getName()) && curVer != null)
                    {
                        String val = safeReadLeafText(p);
                        depth--;
                        if (val != null)
                        {
                            String clean = val.trim();
                            if ("v1.7".equalsIgnoreCase(curVer)) v17.add(clean);
                            else if ("v1.6".equalsIgnoreCase(curVer)) v16.add(clean);
                            else if ("default".equalsIgnoreCase(curVer)) vDef.add(clean);
                        }
                        ev = p.next();
                        continue;
                    }
                }
                else if (ev == XmlPullParser.END_TAG)
                {
                    if (depth == 2) curVer = null;
                    depth--;
                }
                ev = p.next();
            }
        }
        catch (Throwable ignored) {}
        if (!v17.isEmpty()) return v17;
        if (!v16.isEmpty()) return v16;
        return vDef;
    }

    static List<File> resolveActiveModLoadRoots(File modDir)
    {
        List<File> out = new ArrayList<File>();
        if (modDir == null || !modDir.isDirectory()) return out;
        Set<String> seen = new HashSet<String>();
        List<String> declared = parseLoadFoldersSection(modDir);
        if (!declared.isEmpty())
        {
            for (String rel : declared)
            {
                File target;
                if (rel.isEmpty() || "/".equals(rel) || ".".equals(rel)) target = modDir;
                else
                {
                    String norm = rel.startsWith("/") ? rel.substring(1) : rel;
                    target = new File(modDir, norm);
                }
                if (target.isDirectory() && seen.add(target.getAbsolutePath())) out.add(target);
            }
        }
        if (out.isEmpty())
        {
            if (seen.add(modDir.getAbsolutePath())) out.add(modDir);
            File common = new File(modDir, "Common");
            if (common.isDirectory() && seen.add(common.getAbsolutePath())) out.add(common);
            File d17 = new File(modDir, "1.7");
            if (d17.isDirectory() && seen.add(d17.getAbsolutePath())) out.add(d17);
            else
            {
                File d16 = new File(modDir, "1.6");
                if (d16.isDirectory() && seen.add(d16.getAbsolutePath())) out.add(d16);
            }
        }
        return out;
    }

    static File resolveAiWriteLangDir(File modDir)
    {
        List<String> declared = parseLoadFoldersSection(modDir);
        if (!declared.isEmpty())
        {
            boolean hasRoot = false;
            File firstSub = null;
            for (String rel : declared)
            {
                if (rel.isEmpty() || "/".equals(rel) || ".".equals(rel))
                {
                    hasRoot = true;
                }
                else if (firstSub == null)
                {
                    String norm = rel.startsWith("/") ? rel.substring(1) : rel;
                    File f = new File(modDir, norm);
                    if (f.isDirectory()) firstSub = f;
                }
            }
            if (!hasRoot && firstSub != null)
            {
                return new File(firstSub, "Languages/ChineseSimplified");
            }
        }
        else
        {
            // When root has neither Defs nor Languages/English and only 1.7/ exists, put AI pack under 1.7/
            File rootDefs = new File(modDir, "Defs");
            File rootEn = new File(modDir, "Languages/English");
            File d17 = new File(modDir, "1.7");
            if (!rootDefs.isDirectory() && !rootEn.isDirectory() && d17.isDirectory())
            {
                return new File(d17, "Languages/ChineseSimplified");
            }
        }
        return new File(modDir, "Languages/ChineseSimplified");
    }

    static List<ModTranslationStatus> scanUntranslatedMods(Context c, ProgressCallback cb)
    {
        return scanUntranslatedMods(c, null, cb);
    }

    static List<ModTranslationStatus> scanUntranslatedMods(Context c, AtomicBoolean cancel, ProgressCallback cb)
    {
        List<ModTranslationStatus> results = new ArrayList<ModTranslationStatus>();
        List<String> active = readActiveModIds(modsConfigFile(c));
        Map<String, ModMeta> installed = scanInstalledMods(c);
        File modsRoot = modsDir(c);
        Set<String> skipSet = loadAiSkipSet(c);

        if (cb != null) cb.onProgress(5, "正在汇总已激活中文语言包（含独立汉化与子类映射）...");
        Set<String> globalCnKeyed = new HashSet<String>();
        Set<String> globalCnDefKeys = new HashSet<String>();
        Set<String> globalCnDefByLeaf = new HashSet<String>();
        int total = active.size();
        for (int i = 0; i < total; i++)
        {
            if (cancel != null && cancel.get()) return results;
            String id = active.get(i);
            ModMeta m = resolveActiveModMeta(installed, id);
            if (m == null) continue;
            collectExistingCnKeys(m.dir, globalCnKeyed, globalCnDefKeys, globalCnDefByLeaf);
            if (cb != null && (i % 25 == 0 || i + 1 == total))
            {
                int pct = 5 + ((i + 1) * 15) / Math.max(1, total);
                cb.onProgress(pct, "汇总中文词条：" + (i + 1) + "/" + total);
            }
        }

        for (int i = 0; i < total; i++)
        {
            if (cancel != null && cancel.get()) return results;
            String id = active.get(i);
            if (cb != null && (i % 15 == 0 || i + 1 == total))
            {
                int pct = 20 + ((i + 1) * 78) / Math.max(1, total);
                cb.onProgress(pct, "扫描未汉化模组：" + (i + 1) + "/" + total + "，已检出 " + results.size() + " 个存在缺失词条...");
            }
            if (id.startsWith("ludeon.rimworld")) continue;
            ModMeta m = resolveActiveModMeta(installed, id);
            if (m == null || !m.dir.getAbsolutePath().startsWith(modsRoot.getAbsolutePath())) continue;
            String lowerName = (m.name + " " + id).toLowerCase(Locale.US);
            if (lowerName.contains(".zh") || lowerName.contains("汉化") || lowerName.contains("漢化") || lowerName.contains("chinese"))
            {
                continue;
            }

            ModTranslationStatus st = new ModTranslationStatus();
            st.mod = m;
            st.aiFileCount = countAiFilesInMod(m.dir);
            Set<String> seenModKeys = new HashSet<String>();

            // 1. Active English Keyed XMLs missing from globalCnKeyed / skipSet
            List<File> enKeyedFiles = findVersionedSubfiles(m.dir, "Languages/English/Keyed", ".xml");
            for (File f : enKeyedFiles)
            {
                if (cancel != null && cancel.get()) return results;
                Map<String, String> kv = parseSimpleLanguageData(f);
                for (Map.Entry<String, String> e : kv.entrySet())
                {
                    String k = e.getKey();
                    String val = e.getValue();
                    if (!isValidXmlTagName(k) || "[list]".equals(val) || !needsChineseTranslation(val)) continue;
                    String fullLower = ("Keyed|" + k).toLowerCase(Locale.US);
                    if (!seenModKeys.add(fullLower)) continue;
                    st.totalSourceEntries++;
                    if (!globalCnKeyed.contains(k.toLowerCase(Locale.US)) && !skipSet.contains(fullLower))
                    {
                        MissingTranslationEntry entry = new MissingTranslationEntry();
                        entry.scope = "Keyed";
                        entry.key = k;
                        entry.sourceText = val;
                        st.missingEntries.add(entry);
                    }
                }
            }

            // 2. Active Defs XMLs (<label> & <description>) missing from globalCnDefKeys / globalCnDefByLeaf / skipSet
            List<File> defFiles = findVersionedSubfiles(m.dir, "Defs", ".xml");
            for (File f : defFiles)
            {
                if (cancel != null && cancel.get()) return results;
                List<MissingTranslationEntry> defs = parseDefLabelsAndDescs(f);
                for (MissingTranslationEntry d : defs)
                {
                    if (!isValidXmlTagName(d.key) || !needsChineseTranslation(d.sourceText)) continue;
                    String fullLower = (d.scope + "|" + d.key).toLowerCase(Locale.US);
                    if (!seenModKeys.add(fullLower)) continue;
                    st.totalSourceEntries++;
                    String leafLower = d.key.toLowerCase(Locale.US);
                    if (!globalCnDefKeys.contains(fullLower) && !globalCnDefByLeaf.contains(leafLower) && !skipSet.contains(fullLower))
                    {
                        st.missingEntries.add(d);
                    }
                }
            }

            st.missingEntriesCount = st.missingEntries.size();
            if (st.missingEntriesCount > 0)
            {
                results.add(st);
            }
        }

        Collections.sort(results, new Comparator<ModTranslationStatus>()
        {
            @Override
            public int compare(ModTranslationStatus a, ModTranslationStatus b)
            {
                return Integer.compare(b.missingEntriesCount, a.missingEntriesCount);
            }
        });
        if (cb != null) cb.onProgress(100, "扫描完成：共发现 " + results.size() + " 个启用模组存在未汉化英文词条。");
        return results;
    }

    private static ModMeta resolveActiveModMeta(Map<String, ModMeta> installed, String id)
    {
        if (installed == null || id == null) return null;
        ModMeta m = installed.get(id);
        if (m == null && id.endsWith("_steam")) m = installed.get(id.substring(0, id.length() - 6));
        if (m == null && !id.endsWith("_steam")) m = installed.get(id + "_steam");
        return m;
    }

    private static boolean isChineseLangFolderName(String name)
    {
        if (name == null) return false;
        String low = name.trim().toLowerCase(Locale.US);
        return low.startsWith("chinesesimplified")
            || low.startsWith("chinesetraditional")
            || low.startsWith("zh-cn")
            || low.startsWith("zh_cn")
            || low.equals("chinese");
    }

    private static List<File> collectAllCandidateLangDirs(File modDir)
    {
        List<File> dirs = new ArrayList<File>();
        Set<String> seen = new HashSet<String>();
        List<File> candRoots = new ArrayList<File>();
        candRoots.add(modDir);
        String[] stdSubs = { "Common", "1.7", "1.6", "1.5", "1.4" };
        for (String s : stdSubs) candRoots.add(new File(modDir, s));
        for (File activeRoot : resolveActiveModLoadRoots(modDir)) candRoots.add(activeRoot);

        for (File root : candRoots)
        {
            File langRoot = new File(root, "Languages");
            if (!langRoot.isDirectory()) continue;
            File[] subLangs = langRoot.listFiles();
            if (subLangs == null) continue;
            for (File ld : subLangs)
            {
                if (ld.isDirectory() && isChineseLangFolderName(ld.getName()) && seen.add(ld.getAbsolutePath()))
                {
                    dirs.add(ld);
                }
            }
        }
        return dirs;
    }

    private static void collectExistingCnKeys(File modDir, Set<String> keyedOut, Set<String> defOut, Set<String> leafOut)
    {
        for (File base : collectAllCandidateLangDirs(modDir))
        {
            File keyedDir = new File(base, "Keyed");
            if (keyedDir.isDirectory())
            {
                List<File> fs = new ArrayList<File>();
                collectXmlFiles(keyedDir, fs);
                for (File f : fs)
                {
                    for (String k : parseSimpleLanguageData(f).keySet())
                    {
                        keyedOut.add(k.toLowerCase(Locale.US));
                    }
                }
            }
            File defInjDir = new File(base, "DefInjected");
            if (defInjDir.isDirectory())
            {
                File[] typeDirs = defInjDir.listFiles();
                if (typeDirs != null)
                {
                    for (File td : typeDirs)
                    {
                        if (!td.isDirectory()) continue;
                        String defType = td.getName();
                        List<File> fs = new ArrayList<File>();
                        collectXmlFiles(td, fs);
                        for (File f : fs)
                        {
                            for (String k : parseSimpleLanguageData(f).keySet())
                            {
                                String kLow = k.toLowerCase(Locale.US);
                                defOut.add(("DefInjected/" + defType + "|" + k).toLowerCase(Locale.US));
                                if (leafOut != null) leafOut.add(kLow);
                            }
                        }
                    }
                }
            }
        }
    }

    private static List<File> findVersionedSubfiles(File modDir, String subRel, String ext)
    {
        List<File> out = new ArrayList<File>();
        Set<String> seen = new HashSet<String>();
        for (File root : resolveActiveModLoadRoots(modDir))
        {
            File d = new File(root, subRel);
            if (d.isDirectory())
            {
                List<File> found = new ArrayList<File>();
                collectXmlFiles(d, found);
                for (File f : found)
                {
                    if (f.getName().toLowerCase(Locale.US).endsWith(ext) && seen.add(f.getAbsolutePath()))
                    {
                        out.add(f);
                    }
                }
            }
        }
        return out;
    }

    private static void collectXmlFiles(File dir, List<File> out)
    {
        File[] ch = dir.listFiles();
        if (ch == null) return;
        for (File f : ch)
        {
            if (f.isDirectory()) collectXmlFiles(f, out);
            else if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".xml")) out.add(f);
        }
    }

    private static String safeReadLeafText(XmlPullParser p) throws Exception
    {
        StringBuilder sb = new StringBuilder();
        int subDepth = 1;
        while (subDepth > 0)
        {
            int ev = p.next();
            if (ev == XmlPullParser.END_DOCUMENT) break;
            if (ev == XmlPullParser.START_TAG) subDepth++;
            else if (ev == XmlPullParser.END_TAG) subDepth--;
            else if (ev == XmlPullParser.TEXT && subDepth == 1) sb.append(p.getText());
        }
        return sb.toString().trim();
    }

    private static Map<String, String> parseSimpleLanguageData(File xmlFile)
    {
        Map<String, String> map = new LinkedHashMap<String, String>();
        String raw = readUtf8(xmlFile);
        if (raw.isEmpty()) return map;
        boolean parsedOk = false;
        try
        {
            XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
            p.setInput(new StringReader(raw));
            int depth = 0;
            String curKey = null;
            StringBuilder curLeaf = new StringBuilder();
            boolean hasChild = false;
            int liIdx = 0;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT)
            {
                if (ev == XmlPullParser.START_TAG)
                {
                    depth++;
                    if (depth == 2)
                    {
                        curKey = p.getName();
                        curLeaf.setLength(0);
                        hasChild = false;
                        liIdx = 0;
                    }
                    else if (depth == 3 && curKey != null)
                    {
                        hasChild = true;
                        if ("li".equalsIgnoreCase(p.getName()))
                        {
                            String liVal = safeReadLeafText(p);
                            depth--;
                            if (liVal != null && !liVal.isEmpty())
                            {
                                map.put(curKey.trim() + "." + liIdx, liVal);
                            }
                            liIdx++;
                            ev = p.next();
                            continue;
                        }
                    }
                }
                else if (ev == XmlPullParser.TEXT)
                {
                    if (depth == 2 && curKey != null && !hasChild)
                    {
                        curLeaf.append(p.getText());
                    }
                }
                else if (ev == XmlPullParser.END_TAG)
                {
                    if (depth == 2 && curKey != null)
                    {
                        String kt = curKey.trim();
                        String vt = curLeaf.toString().trim();
                        if (!kt.isEmpty())
                        {
                            if (!hasChild && !vt.isEmpty())
                            {
                                map.put(kt, vt);
                            }
                            else if (hasChild && !map.containsKey(kt))
                            {
                                map.put(kt, "[list]");
                            }
                        }
                        curKey = null;
                    }
                    depth--;
                }
                ev = p.next();
            }
            parsedOk = true;
        }
        catch (Throwable ignored) {}

        if (!parsedOk)
        {
            Matcher m = PATTERN_SIMPLE_XML_KV.matcher(raw);
            while (m.find())
            {
                String k = m.group(1) != null ? m.group(1).trim() : "";
                String v = m.group(2) != null ? xmlUnescape(m.group(2).trim()) : "";
                if (!k.isEmpty() && !v.isEmpty() && !map.containsKey(k))
                {
                    map.put(k, v);
                }
            }
        }
        return map;
    }

    private static List<MissingTranslationEntry> parseDefLabelsAndDescs(File xmlFile)
    {
        List<MissingTranslationEntry> out = new ArrayList<MissingTranslationEntry>();
        String raw = readUtf8(xmlFile);
        if (raw.isEmpty() || !raw.contains("<defName>")) return out;
        try
        {
            XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
            p.setInput(new StringReader(raw));
            int depth = 0;
            String curDefType = null, curDefName = null, curLabel = null, curDesc = null;
            boolean isAbstract = false;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT)
            {
                if (ev == XmlPullParser.START_TAG)
                {
                    depth++;
                    String tag = p.getName();
                    if (depth == 2)
                    {
                        curDefType = tag;
                        curDefName = null;
                        curLabel = null;
                        curDesc = null;
                        String absAttr = p.getAttributeValue(null, "Abstract");
                        isAbstract = "true".equalsIgnoreCase(absAttr);
                    }
                    else if (depth == 3 && !isAbstract && curDefType != null)
                    {
                        if ("defName".equals(tag)) { curDefName = safeReadLeafText(p); depth--; }
                        else if ("label".equals(tag)) { curLabel = safeReadLeafText(p); depth--; }
                        else if ("description".equals(tag)) { curDesc = safeReadLeafText(p); depth--; }
                    }
                }
                else if (ev == XmlPullParser.END_TAG)
                {
                    if (depth == 2 && !isAbstract && curDefType != null && curDefName != null && !curDefName.isEmpty())
                    {
                        if (curLabel != null && !curLabel.isEmpty())
                        {
                            MissingTranslationEntry e = new MissingTranslationEntry();
                            e.scope = "DefInjected/" + curDefType;
                            e.key = curDefName + ".label";
                            e.sourceText = curLabel;
                            out.add(e);
                        }
                        if (curDesc != null && !curDesc.isEmpty())
                        {
                            MissingTranslationEntry e = new MissingTranslationEntry();
                            e.scope = "DefInjected/" + curDefType;
                            e.key = curDefName + ".description";
                            e.sourceText = curDesc;
                            out.add(e);
                        }
                    }
                    depth--;
                }
                ev = p.next();
            }
        }
        catch (Throwable ignored)
        {
        }
        return out;
    }

    /** True when text contains translatable English words and is NOT Chinese, asset path, or pure technical code. */
    private static boolean needsChineseTranslation(String s)
    {
        if (s == null) return false;
        String t = s.trim();
        if (t.length() < 2) return false;
        boolean hasSpace = t.indexOf(' ') >= 0 || t.indexOf('\t') >= 0 || t.indexOf('\n') >= 0;
        if (!hasSpace)
        {
            if (t.indexOf('/') >= 0 || t.indexOf('\\') >= 0) return false;
            String low = t.toLowerCase(Locale.US);
            if (low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg")
                || low.endsWith(".webp") || low.endsWith(".wav") || low.endsWith(".ogg")
                || low.endsWith(".mp3") || low.endsWith(".xml") || low.endsWith(".dds")
                || low.endsWith(".shader") || low.endsWith(".txt") || low.endsWith(".cs") || low.endsWith(".dll"))
            {
                return false;
            }
            if (t.indexOf('_') >= 0) return false;
        }

        int cjk = 0;
        for (int i = 0; i < t.length(); i++)
        {
            char ch = t.charAt(i);
            if (ch >= 0x4E00 && ch <= 0x9FFF) cjk++;
        }
        if (cjk > 0) return false;

        // Strip placeholders & markup tags before counting real English letters
        String stripped = t.replaceAll("\\{[^}]*\\}", " ")
            .replaceAll("<[^>]*>", " ")
            .replaceAll("%[sdif]", " ")
            .replace("\\\\n", " ")
            .trim();
        int asciiLetters = 0;
        for (int i = 0; i < stripped.length(); i++)
        {
            char ch = stripped.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')) asciiLetters++;
        }
        if (asciiLetters < 2) return false;

        // Skip short all-caps technical tokens (EMP, TPS, FPS, DLC, HUD, USB, RGB, HEX)
        if (!stripped.contains(" ") && stripped.length() <= 4 && stripped.equals(stripped.toUpperCase(Locale.US)))
        {
            return false;
        }
        return true;
    }

    static String validateTranslationPlaceholders(String sourceText, String newTranslation)
    {
        if (sourceText == null || sourceText.isEmpty() || newTranslation == null) return "";
        Matcher m = PATTERN_PLACEHOLDER.matcher(sourceText);
        List<String> missing = new ArrayList<String>();
        while (m.find())
        {
            String tok = m.group();
            if (tok != null && !tok.isEmpty() && !newTranslation.contains(tok) && !missing.contains(tok))
            {
                missing.add(tok);
            }
        }
        if (missing.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("提醒：译文中缺少占位符 ");
        for (int i = 0; i < Math.min(3, missing.size()); i++)
        {
            if (i > 0) sb.append("、");
            sb.append(missing.get(i));
        }
        if (missing.size() > 3) sb.append(" 等 ").append(missing.size()).append(" 项");
        return sb.toString();
    }

    static final class AiDetectResult
    {
        String providerName = "自定义接口";
        String normalizedEndpoint = "";
        String recommendedModel = "";
        final List<String> availableModels = new ArrayList<String>();
        boolean modelsFetched = false;
        String message = "";
    }

    static final class TranslateModResult
    {
        int translatedEntries;
        int totalEntries;
        int filesWritten;
        boolean cancelled;
        String error;
        String summary;
    }

    /**
     * Smart API Auto-Recognition:
     *  - Detects provider from API key prefix (when URL is blank) or URL host
     *  - Auto-normalizes bare domain / base path to full /chat/completions endpoint
     *  - Queries GET <base>/models when key is present (or local Ollama) and auto-picks best translation model
     */
    static AiDetectResult detectAndNormalizeAiApi(String rawUrl, String rawKey)
    {
        AiDetectResult res = new AiDetectResult();
        String url = rawUrl != null ? rawUrl.trim() : "";
        String key = rawKey != null ? rawKey.trim() : "";

        // 1. Infer base URL from API key prefix if URL is empty
        if (url.isEmpty() && !key.isEmpty())
        {
            if (key.startsWith("sk-or-v1-") || key.startsWith("sk-or-"))
            {
                url = "https://openrouter.ai/api/v1";
            }
            else if (key.startsWith("AIza"))
            {
                url = "https://generativelanguage.googleapis.com/v1beta/openai";
            }
            else if (key.startsWith("gsk_"))
            {
                url = "https://api.groq.com/openai/v1";
            }
            else if (key.startsWith("xai-"))
            {
                url = "https://api.x.ai/v1";
            }
            else if (key.startsWith("sk-ant-"))
            {
                res.providerName = "Anthropic（需兼容中转）";
                res.message = "检测到 Anthropic 原生密钥，请填写支持 OpenAI 格式的中转地址";
                return res;
            }
            else if (key.startsWith("sk-proj-"))
            {
                url = "https://api.openai.com/v1";
            }
            else if (key.startsWith("sk-"))
            {
                url = "https://api.deepseek.com/v1";
            }
        }

        if (url.isEmpty())
        {
            res.message = "请先粘贴接口域名或密钥，再点击智能识别";
            return res;
        }

        // 2. Ensure scheme
        if (!url.startsWith("http://") && !url.startsWith("https://"))
        {
            boolean isLocal = url.startsWith("127.") || url.startsWith("localhost") || url.startsWith("192.168.") || url.startsWith("10.");
            url = (isLocal ? "http://" : "https://") + url;
        }
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);

        // Strip trailing /models if user pasted models URL
        if (url.endsWith("/models"))
        {
            url = url.substring(0, url.length() - "/models".length());
        }

        String lower = url.toLowerCase(Locale.US);
        String defaultModel = "gpt-4o-mini";

        // 3. Recognize well-known providers & normalize their exact OpenAI-compatible path
        if (lower.contains("deepseek.com"))
        {
            res.providerName = "深度求索 DeepSeek";
            defaultModel = "deepseek-chat";
            url = appendChatPath(url, "/v1/chat/completions");
        }
        else if (lower.contains("siliconflow"))
        {
            res.providerName = "硅基流动";
            defaultModel = "deepseek-ai/DeepSeek-V3";
            url = appendChatPath(url, "/v1/chat/completions");
        }
        else if (lower.contains("openrouter.ai"))
        {
            res.providerName = "OpenRouter";
            defaultModel = "deepseek/deepseek-chat";
            url = appendChatPath(url, "/api/v1/chat/completions");
        }
        else if (lower.contains("generativelanguage.googleapis.com"))
        {
            res.providerName = "Google Gemini";
            defaultModel = "gemini-2.5-flash";
            if (!lower.endsWith("/chat/completions"))
            {
                if (lower.endsWith("/v1beta/openai") || lower.endsWith("/openai")) url += "/chat/completions";
                else url += "/v1beta/openai/chat/completions";
            }
        }
        else if (lower.contains("dashscope.aliyuncs.com"))
        {
            res.providerName = "阿里百炼";
            defaultModel = "qwen-plus";
            if (!lower.endsWith("/chat/completions"))
            {
                if (lower.contains("/compatible-mode/v1")) url += "/chat/completions";
                else url += "/compatible-mode/v1/chat/completions";
            }
        }
        else if (lower.contains("volces.com") || lower.contains("volcengine"))
        {
            res.providerName = "火山引擎豆包";
            defaultModel = "doubao-1-5-lite-32k-250115";
            if (!lower.endsWith("/chat/completions"))
            {
                if (lower.endsWith("/api/v3") || lower.endsWith("/v3")) url += "/chat/completions";
                else url += "/api/v3/chat/completions";
            }
        }
        else if (lower.contains("moonshot.cn") || lower.contains("moonshot.ai"))
        {
            res.providerName = "月之暗面 Kimi";
            defaultModel = "moonshot-v1-8k";
            url = appendChatPath(url, "/v1/chat/completions");
        }
        else if (lower.contains("bigmodel.cn"))
        {
            res.providerName = "智谱清言 GLM";
            defaultModel = "glm-4-flash";
            if (!lower.endsWith("/chat/completions"))
            {
                if (lower.endsWith("/api/paas/v4") || lower.endsWith("/v4")) url += "/chat/completions";
                else url += "/api/paas/v4/chat/completions";
            }
        }
        else if (lower.contains("groq.com"))
        {
            res.providerName = "Groq";
            defaultModel = "llama-3.3-70b-versatile";
            if (!lower.endsWith("/chat/completions"))
            {
                if (lower.endsWith("/openai/v1") || lower.endsWith("/v1")) url += "/chat/completions";
                else url += "/openai/v1/chat/completions";
            }
        }
        else if (lower.contains("api.x.ai"))
        {
            res.providerName = "xAI Grok";
            defaultModel = "grok-2-latest";
            url = appendChatPath(url, "/v1/chat/completions");
        }
        else if (lower.contains("openai.com"))
        {
            res.providerName = "OpenAI";
            defaultModel = "gpt-4o-mini";
            url = appendChatPath(url, "/v1/chat/completions");
        }
        else if (lower.contains(":11434") || lower.contains("ollama"))
        {
            res.providerName = "本地 Ollama";
            defaultModel = "qwen2.5:7b";
            url = appendChatPath(url, "/v1/chat/completions");
        }
        else
        {
            res.providerName = "兼容中转接口";
            defaultModel = "deepseek-chat";
            url = appendChatPath(url, "/v1/chat/completions");
        }

        res.normalizedEndpoint = url;
        res.recommendedModel = defaultModel;

        // 4. Live-probe GET <base>/models if API key is given (or local server)
        boolean isLocalServer = lower.contains("127.0.0.1") || lower.contains("localhost") || lower.contains("192.168.") || lower.contains("10.");
        if (!key.isEmpty() || isLocalServer)
        {
            String modelsUrl = deriveModelsEndpoint(url);
            try
            {
                List<String> discovered = fetchAvailableModels(modelsUrl, key);
                if (!discovered.isEmpty())
                {
                    res.availableModels.addAll(discovered);
                    res.modelsFetched = true;
                    res.recommendedModel = pickRecommendedModel(discovered, defaultModel);
                    res.message = "已识别为「" + res.providerName + "」，拉取到 " + discovered.size() + " 个可用模型，已推荐 " + res.recommendedModel;
                    return res;
                }
            }
            catch (Throwable e)
            {
                String err = e.getMessage();
                if (err != null && err.length() > 70) err = err.substring(0, 70);
                res.message = "已规范地址为「" + res.providerName + "」（未拉取模型列表：" + (err != null ? err : "网络异常") + "）";
                return res;
            }
        }
        res.message = "已识别为「" + res.providerName + "」，推荐模型 " + res.recommendedModel + "（填密钥后再点可拉取可用模型）";
        return res;
    }

    private static String appendChatPath(String url, String defaultSuffix)
    {
        String low = url.toLowerCase(Locale.US);
        if (low.endsWith("/chat/completions")) return url;
        if (low.endsWith("/v1") || low.endsWith("/v2") || low.endsWith("/v3") || low.endsWith("/v4")
            || low.endsWith("/openai") || low.endsWith("/v1beta"))
        {
            return url + "/chat/completions";
        }
        if (low.endsWith("/chat")) return url + "/completions";
        return url + defaultSuffix;
    }

    static String normalizeChatEndpointFast(String rawUrl)
    {
        if (rawUrl == null) return "";
        String u = rawUrl.trim();
        if (u.isEmpty()) return "";
        if (!u.startsWith("http://") && !u.startsWith("https://"))
        {
            boolean isLocal = u.startsWith("127.") || u.startsWith("localhost") || u.startsWith("192.168.") || u.startsWith("10.");
            u = (isLocal ? "http://" : "https://") + u;
        }
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (u.endsWith("/models")) u = u.substring(0, u.length() - "/models".length());
        return appendChatPath(u, "/v1/chat/completions");
    }

    private static String deriveModelsEndpoint(String chatEndpoint)
    {
        if (chatEndpoint.endsWith("/chat/completions"))
        {
            return chatEndpoint.substring(0, chatEndpoint.length() - "/chat/completions".length()) + "/models";
        }
        int lastSlash = chatEndpoint.lastIndexOf('/');
        return (lastSlash > 8 ? chatEndpoint.substring(0, lastSlash) : chatEndpoint) + "/models";
    }

    private static List<String> fetchAvailableModels(String modelsEndpoint, String apiKey) throws Exception
    {
        URL url = new URL(modelsEndpoint);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(12000);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("Accept", "application/json");
        if (apiKey != null && !apiKey.trim().isEmpty())
        {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
        }
        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        String resp = readStream(is);
        conn.disconnect();
        if (code < 200 || code >= 300)
        {
            throw new IOException("HTTP " + code);
        }
        JSONObject root = new JSONObject(resp);
        JSONArray arr = root.optJSONArray("data");
        if (arr == null) arr = root.optJSONArray("models");
        List<String> out = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        if (arr != null)
        {
            for (int i = 0; i < arr.length(); i++)
            {
                JSONObject obj = arr.optJSONObject(i);
                String id = obj != null ? obj.optString("id", obj.optString("name", "")) : arr.optString(i, "");
                if (id == null) continue;
                id = id.trim();
                if (id.startsWith("models/")) id = id.substring("models/".length());
                if (id.isEmpty() || !isChatTranslationModel(id)) continue;
                if (seen.add(id)) out.add(id);
            }
        }
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    private static boolean isChatTranslationModel(String id)
    {
        String l = id.toLowerCase(Locale.US);
        String[] skip = {
            "embedding", "embed", "whisper", "tts", "dall-e", "moderation", "rerank",
            "bge-", "audio", "realtime", "sora", "imagen", "flux", "stable-diffusion",
            "speech", "transcribe", "ocr", "omni-moderation", "text-similarity", "davinci-002", "babbage-002"
        };
        for (String s : skip)
        {
            if (l.contains(s)) return false;
        }
        return true;
    }

    private static String pickRecommendedModel(List<String> models, String fallbackDefault)
    {
        if (models == null || models.isEmpty()) return fallbackDefault;
        String[] preferred = {
            "deepseek-chat", "deepseek-v4", "deepseek-v3", "gemini-2.5-flash", "gemini-2.0-flash",
            "gpt-4o-mini", "gpt-4.1-mini", "qwen-plus", "qwen-turbo", "qwen2.5", "qwen3",
            "glm-4-flash", "glm-4-air", "moonshot-v1-8k", "kimi",
            "claude-3-5-haiku", "claude-haiku", "doubao", "llama-3.3", "grok-2", "gpt-4o"
        };
        for (String p : preferred)
        {
            for (String m : models)
            {
                String ml = m.toLowerCase(Locale.US);
                if (ml.equals(p) || ml.endsWith("/" + p)) return m;
            }
        }
        for (String p : preferred)
        {
            for (String m : models)
            {
                String ml = m.toLowerCase(Locale.US);
                if (ml.contains(p) && !ml.contains("reasoner") && !ml.contains("-r1") && !ml.contains("thinking"))
                {
                    return m;
                }
            }
        }
        return models.get(0);
    }

    static String testAiConnection(String endpoint, String apiKey, String model)
    {
        try
        {
            String norm = normalizeChatEndpointFast(endpoint);
            JSONObject body = new JSONObject();
            body.put("model", model);
            body.put("max_tokens", 16);
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role", "user").put("content", "Reply OK"));
            body.put("messages", msgs);
            String resp = postJson(norm, apiKey, body.toString());
            JSONObject obj = new JSONObject(resp);
            String content = obj.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
            return "连接成功！模型返回：" + content.trim();
        }
        catch (Throwable e)
        {
            return "连接失败：" + e.getMessage();
        }
    }

    static String translateModEntries(ModTranslationStatus modStatus, String endpoint, String apiKey, String model, int batchSize, AtomicBoolean cancel, ProgressCallback cb)
    {
        return translateModEntriesDetailed(null, modStatus, endpoint, apiKey, model, batchSize, cancel, cb).summary;
    }

    static TranslateModResult translateModEntriesDetailed(ModTranslationStatus modStatus, String endpoint, String apiKey, String model, int batchSize, AtomicBoolean cancel, ProgressCallback cb)
    {
        return translateModEntriesDetailed(null, modStatus, endpoint, apiKey, model, batchSize, cancel, cb);
    }

    static TranslateModResult translateModEntriesDetailed(Context c, ModTranslationStatus modStatus, String endpoint, String apiKey, String model, int batchSize, AtomicBoolean cancel, ProgressCallback cb)
    {
        TranslateModResult out = new TranslateModResult();
        List<MissingTranslationEntry> entries = modStatus.missingEntries;
        out.totalEntries = entries.size();
        if (entries.isEmpty())
        {
            out.summary = "该模组没有需要补翻的词条。";
            return out;
        }
        String normEndpoint = normalizeChatEndpointFast(endpoint);
        Map<String, String> glossary = c != null ? loadAiGlossary(c) : null;
        Map<String, LinkedHashMap<String, String>> translatedByScope = new LinkedHashMap<String, LinkedHashMap<String, String>>();
        Set<String> resolvedLower = new HashSet<String>();
        int total = entries.size();
        int done = 0;

        for (int offset = 0; offset < total; offset += batchSize)
        {
            if (cancel != null && cancel.get())
            {
                out.cancelled = true;
                break;
            }
            int end = Math.min(total, offset + batchSize);
            List<MissingTranslationEntry> batch = entries.subList(offset, end);
            try
            {
                Map<String, String> batchOut = callAiBatch(batch, normEndpoint, apiKey, model, glossary);
                for (int j = 0; j < batch.size(); j++)
                {
                    MissingTranslationEntry src = batch.get(j);
                    if (!isValidXmlTagName(src.key)) continue;
                    String tr = batchOut.get(String.valueOf(j));
                    if ((tr == null || tr.trim().isEmpty()) && batchOut.containsKey(src.key))
                    {
                        tr = batchOut.get(src.key);
                    }
                    if (tr != null && !tr.trim().isEmpty())
                    {
                        LinkedHashMap<String, String> scopeMap = translatedByScope.get(src.scope);
                        if (scopeMap == null)
                        {
                            scopeMap = new LinkedHashMap<String, String>();
                            translatedByScope.put(src.scope, scopeMap);
                        }
                        scopeMap.put(src.key, tr.trim());
                        resolvedLower.add((src.scope + "|" + src.key).toLowerCase(Locale.US));
                        done++;
                    }
                }
                if (cb != null)
                {
                    cb.onProgress((end * 100) / Math.max(1, total),
                        "[" + modStatus.mod.name + "] 已翻译 " + done + "/" + total + " 条…");
                }
            }
            catch (Throwable e)
            {
                out.error = e.getMessage();
                if (cb != null) cb.onProgress((offset * 100) / Math.max(1, total), "批次失败：" + e.getMessage());
                break;
            }
        }

        // Atomically write Port17_AI_*.xml into the active LoadFolders root
        int filesWritten = 0;
        if (done > 0)
        {
            File langBase = resolveAiWriteLangDir(modStatus.mod.dir);
            for (Map.Entry<String, LinkedHashMap<String, String>> sc : translatedByScope.entrySet())
            {
                String scope = sc.getKey();
                LinkedHashMap<String, String> kv = sc.getValue();
                if (kv.isEmpty()) continue;
                File outFile;
                if ("Keyed".equals(scope))
                {
                    outFile = new File(langBase, "Keyed/" + AI_FILE_PREFIX + "Keyed.xml");
                }
                else
                {
                    String defType = scope.startsWith("DefInjected/") ? scope.substring("DefInjected/".length()) : scope;
                    outFile = new File(langBase, "DefInjected/" + defType + "/" + AI_FILE_PREFIX + defType + ".xml");
                }
                Map<String, String> merged = parseSimpleLanguageData(outFile);
                mergeCaseInsensitive(merged, kv);
                if (writeLanguageDataXml(outFile, merged)) filesWritten++;
            }
        }
        // Prune translated entries immediately so re-running or refreshing UI stays accurate
        if (!resolvedLower.isEmpty())
        {
            Iterator<MissingTranslationEntry> it = modStatus.missingEntries.iterator();
            while (it.hasNext())
            {
                MissingTranslationEntry e = it.next();
                if (resolvedLower.contains((e.scope + "|" + e.key).toLowerCase(Locale.US)))
                {
                    it.remove();
                }
            }
            modStatus.missingEntriesCount = modStatus.missingEntries.size();
            modStatus.aiFileCount = countAiFilesInMod(modStatus.mod.dir);
        }

        out.translatedEntries = done;
        out.filesWritten = filesWritten;
        if (out.error != null)
        {
            out.summary = modStatus.mod.name + " 部分完成（已落盘 " + done + "/" + total + " 条）：" + out.error;
        }
        else if (out.cancelled)
        {
            out.summary = modStatus.mod.name + " 已中止（已保存 " + done + "/" + total + " 条）";
        }
        else
        {
            out.summary = "完成：" + modStatus.mod.name + " 共写入 " + done + " 条翻译（" + filesWritten + " 个 XML 文件）。";
        }
        return out;
    }

    private static void mergeCaseInsensitive(Map<String, String> base, Map<String, String> incoming)
    {
        Map<String, String> lowerToOrig = new HashMap<String, String>();
        for (String existingKey : base.keySet())
        {
            lowerToOrig.put(existingKey.toLowerCase(Locale.US), existingKey);
        }
        for (Map.Entry<String, String> e : incoming.entrySet())
        {
            String nk = e.getKey();
            if (!isValidXmlTagName(nk)) continue;
            String oldKey = lowerToOrig.get(nk.toLowerCase(Locale.US));
            if (oldKey != null && !oldKey.equals(nk))
            {
                base.remove(oldKey);
            }
            base.put(nk, e.getValue());
            lowerToOrig.put(nk.toLowerCase(Locale.US), nk);
        }
    }

    private static boolean writeLanguageDataXml(File outFile, Map<String, String> kv)
    {
        if (kv == null || kv.isEmpty())
        {
            if (outFile.isFile()) outFile.delete();
            return true;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<LanguageData>\n");
        int count = 0;
        for (Map.Entry<String, String> entry : kv.entrySet())
        {
            String k = entry.getKey();
            String v = entry.getValue();
            if (!isValidXmlTagName(k) || v == null || v.isEmpty() || "[list]".equals(v)) continue;
            sb.append("  <").append(k).append(">")
              .append(xmlEscape(v))
              .append("</").append(k).append(">\n");
            count++;
        }
        sb.append("</LanguageData>\n");
        if (count == 0)
        {
            if (outFile.isFile()) outFile.delete();
            return true;
        }
        return writeUtf8Atomic(outFile, sb.toString());
    }

    // ---- Translation Workbench & Glossary Helpers (Restoring Manual Edit / Override / Retranslate) ----

    static List<ModMeta> listModsWithTranslations(Context c)
    {
        List<ModMeta> out = new ArrayList<ModMeta>();
        List<String> active = readActiveModIds(modsConfigFile(c));
        Map<String, ModMeta> installed = scanInstalledMods(c);
        File modsRoot = modsDir(c);
        Set<String> seen = new HashSet<String>();
        for (String id : active)
        {
            if (id.startsWith("ludeon.rimworld")) continue;
            ModMeta m = resolveActiveModMeta(installed, id);
            if (m == null || !m.dir.getAbsolutePath().startsWith(modsRoot.getAbsolutePath())) continue;
            if (seen.add(m.dir.getAbsolutePath())) out.add(m);
        }
        final Map<File, Integer> aiCounts = new HashMap<File, Integer>();
        for (ModMeta m : out)
        {
            aiCounts.put(m.dir, Integer.valueOf(countAiFilesInMod(m.dir)));
        }
        Collections.sort(out, new Comparator<ModMeta>()
        {
            @Override public int compare(ModMeta a, ModMeta b)
            {
                int aiA = aiCounts.containsKey(a.dir) ? aiCounts.get(a.dir).intValue() : 0;
                int aiB = aiCounts.containsKey(b.dir) ? aiCounts.get(b.dir).intValue() : 0;
                if (aiA != aiB) return Integer.compare(aiB, aiA);
                return String.CASE_INSENSITIVE_ORDER.compare(a.name != null ? a.name : "", b.name != null ? b.name : "");
            }
        });
        return out;
    }

    static List<EditableTranslationItem> loadModTranslationEntries(Context c, File modDir, String modId, String modName, String query, boolean aiOnly, int maxResults)
    {
        return loadModTranslationEntries(c, modDir, modId, modName, query, aiOnly, maxResults, true);
    }

    /**
     * @param withDefSource also index Defs label/description as the English source. Parsing every Defs file of a large
     *                      mod is expensive, so the cross-mod search passes false and only the single-mod view pays it.
     */
    static List<EditableTranslationItem> loadModTranslationEntries(Context c, File modDir, String modId, String modName, String query, boolean aiOnly, int maxResults, boolean withDefSource)
    {
        List<EditableTranslationItem> out = new ArrayList<EditableTranslationItem>();
        if (modDir == null || !modDir.isDirectory() || maxResults <= 0) return out;
        String q = query != null ? query.trim().toLowerCase(Locale.US) : "";
        Set<String> skipSet = loadAiSkipSet(c);

        // 1. Index source English Keyed (cheap) and, when asked, Defs (expensive) for reference comparison
        Map<String, String> sourceMap = new HashMap<String, String>();
        for (File f : findVersionedSubfiles(modDir, "Languages/English/Keyed", ".xml"))
        {
            for (Map.Entry<String, String> e : parseSimpleLanguageData(f).entrySet())
            {
                sourceMap.put(("Keyed|" + e.getKey()).toLowerCase(Locale.US), e.getValue());
            }
        }
        if (withDefSource)
        {
            for (File f : findVersionedSubfiles(modDir, "Defs", ".xml"))
            {
                for (MissingTranslationEntry d : parseDefLabelsAndDescs(f))
                {
                    sourceMap.put((d.scope + "|" + d.key).toLowerCase(Locale.US), d.sourceText);
                }
            }
        }

        // 2. Collect built-in & AI Chinese XMLs (AI entries override built-in entries of same key)
        Map<String, EditableTranslationItem> byId = new LinkedHashMap<String, EditableTranslationItem>();
        for (File langDir : collectAllCandidateLangDirs(modDir))
        {
            File keyedDir = new File(langDir, "Keyed");
            if (keyedDir.isDirectory())
            {
                List<File> fs = new ArrayList<File>();
                collectXmlFiles(keyedDir, fs);
                for (File f : fs)
                {
                    boolean isAi = f.getName().startsWith(AI_FILE_PREFIX);
                    if (aiOnly && !isAi) continue;
                    for (Map.Entry<String, String> e : parseSimpleLanguageData(f).entrySet())
                    {
                        if ("[list]".equals(e.getValue())) continue;
                        String idKey = ("Keyed|" + e.getKey()).toLowerCase(Locale.US);
                        EditableTranslationItem existing = byId.get(idKey);
                        if (existing != null && existing.fromAiFile && !isAi) continue;
                        EditableTranslationItem it = new EditableTranslationItem();
                        it.modId = modId;
                        it.modName = modName;
                        it.modDir = modDir;
                        it.scope = "Keyed";
                        it.key = e.getKey();
                        it.translatedText = e.getValue();
                        it.sourceText = sourceMap.containsKey(idKey) ? sourceMap.get(idKey) : "";
                        it.file = f;
                        it.fromAiFile = isAi;
                        it.skipped = skipSet.contains(idKey);
                        byId.put(idKey, it);
                    }
                }
            }
            File defInjDir = new File(langDir, "DefInjected");
            if (defInjDir.isDirectory())
            {
                File[] typeDirs = defInjDir.listFiles();
                if (typeDirs != null)
                {
                    for (File td : typeDirs)
                    {
                        if (!td.isDirectory()) continue;
                        String scope = "DefInjected/" + td.getName();
                        List<File> fs = new ArrayList<File>();
                        collectXmlFiles(td, fs);
                        for (File f : fs)
                        {
                            boolean isAi = f.getName().startsWith(AI_FILE_PREFIX);
                            if (aiOnly && !isAi) continue;
                            for (Map.Entry<String, String> e : parseSimpleLanguageData(f).entrySet())
                            {
                                if ("[list]".equals(e.getValue())) continue;
                                String idKey = (scope + "|" + e.getKey()).toLowerCase(Locale.US);
                                EditableTranslationItem existing = byId.get(idKey);
                                if (existing != null && existing.fromAiFile && !isAi) continue;
                                EditableTranslationItem it = new EditableTranslationItem();
                                it.modId = modId;
                                it.modName = modName;
                                it.modDir = modDir;
                                it.scope = scope;
                                it.key = e.getKey();
                                it.translatedText = e.getValue();
                                it.sourceText = sourceMap.containsKey(idKey) ? sourceMap.get(idKey) : "";
                                it.file = f;
                                it.fromAiFile = isAi;
                                it.skipped = skipSet.contains(idKey);
                                byId.put(idKey, it);
                            }
                        }
                    }
                }
            }
        }

        for (EditableTranslationItem it : byId.values())
        {
            if (matchesEditorQuery(it, q))
            {
                out.add(it);
                if (out.size() >= maxResults) break;
            }
        }
        return out;
    }

    static List<EditableTranslationItem> searchGlobalAiTranslations(Context c, String query, int maxResults)
    {
        return searchGlobalAiTranslations(c, query, maxResults, null);
    }

    static List<EditableTranslationItem> searchGlobalAiTranslations(Context c, String query, int maxResults, ProgressCallback cb)
    {
        List<EditableTranslationItem> out = new ArrayList<EditableTranslationItem>();
        String q = query != null ? query.trim().toLowerCase(Locale.US) : "";
        List<ModMeta> mods = listModsWithTranslations(c);
        int scanned = 0;
        int total = 0;
        for (ModMeta m : mods)
        {
            if (countAiFilesInMod(m.dir) > 0) total++;
        }
        for (ModMeta m : mods)
        {
            if (countAiFilesInMod(m.dir) <= 0) continue;
            scanned++;
            if (cb != null)
            {
                int pct = total > 0 ? (scanned * 100) / total : 0;
                cb.onProgress(pct, "正在扫描 " + scanned + "/" + total + "：" + (m.name != null ? m.name : m.packageId));
            }
            // The cross-mod search shows only the shortlist: no Defs parsing, and stop as soon as it is full.
            List<EditableTranslationItem> part = loadModTranslationEntries(c, m.dir, m.packageId, m.name, q, true, maxResults - out.size(), false);
            out.addAll(part);
            if (out.size() >= maxResults) break;
        }
        if (cb != null) cb.onProgress(100, "扫描完成");
        return out;
    }

    private static boolean matchesEditorQuery(EditableTranslationItem it, String qLower)
    {
        if (qLower == null || qLower.isEmpty()) return true;
        // Several words narrow the result: every word must appear in one of the fields.
        String[] tokens = qLower.split("\\s+");
        for (String token : tokens)
        {
            if (token.isEmpty()) continue;
            if (!matchesEditorToken(it, token)) return false;
        }
        return true;
    }

    private static boolean matchesEditorToken(EditableTranslationItem it, String token)
    {
        return (it.key != null && it.key.toLowerCase(Locale.US).contains(token))
            || (it.translatedText != null && it.translatedText.toLowerCase(Locale.US).contains(token))
            || (it.sourceText != null && it.sourceText.toLowerCase(Locale.US).contains(token))
            || (it.scope != null && it.scope.toLowerCase(Locale.US).contains(token))
            || (it.modName != null && it.modName.toLowerCase(Locale.US).contains(token));
    }

    static boolean saveManualTranslationOverride(Context c, File modDir, String scope, String key, String newValue)
    {
        if (modDir == null || scope == null || key == null || newValue == null) return false;
        String cleanKey = key.trim();
        String cleanVal = newValue.trim();
        if (!isValidXmlTagName(cleanKey) || cleanVal.isEmpty()) return false;
        File langBase = resolveAiWriteLangDir(modDir);
        File outFile;
        if ("Keyed".equals(scope))
        {
            outFile = new File(langBase, "Keyed/" + AI_FILE_PREFIX + "Keyed.xml");
        }
        else
        {
            String defType = scope.startsWith("DefInjected/") ? scope.substring("DefInjected/".length()) : scope;
            outFile = new File(langBase, "DefInjected/" + defType + "/" + AI_FILE_PREFIX + defType + ".xml");
        }
        Map<String, String> merged = parseSimpleLanguageData(outFile);
        Map<String, String> inc = new LinkedHashMap<String, String>();
        inc.put(cleanKey, cleanVal);
        mergeCaseInsensitive(merged, inc);
        if (c != null) removeAiSkipKey(c, scope, cleanKey);
        return writeLanguageDataXml(outFile, merged);
    }

    static boolean deleteSingleAiTranslation(File modDir, String scope, String key)
    {
        if (modDir == null || scope == null || key == null) return false;
        String kLow = key.trim().toLowerCase(Locale.US);
        boolean modified = false;
        for (File langDir : collectAllCandidateLangDirs(modDir))
        {
            File targetDir;
            if ("Keyed".equals(scope))
            {
                targetDir = new File(langDir, "Keyed");
            }
            else
            {
                String defType = scope.startsWith("DefInjected/") ? scope.substring("DefInjected/".length()) : scope;
                targetDir = new File(langDir, "DefInjected/" + defType);
            }
            if (!targetDir.isDirectory()) continue;
            File[] fs = targetDir.listFiles();
            if (fs == null) continue;
            for (File f : fs)
            {
                if (!f.isFile() || !f.getName().startsWith(AI_FILE_PREFIX)) continue;
                Map<String, String> kv = parseSimpleLanguageData(f);
                boolean hit = false;
                Iterator<Map.Entry<String, String>> it = kv.entrySet().iterator();
                while (it.hasNext())
                {
                    if (it.next().getKey().toLowerCase(Locale.US).equals(kLow))
                    {
                        it.remove();
                        hit = true;
                    }
                }
                if (hit && writeLanguageDataXml(f, kv)) modified = true;
            }
        }
        return modified;
    }

    static String retranslateSingleEntry(Context c, String sourceText, String customHint, String endpoint, String apiKey, String model) throws Exception
    {
        String normEndpoint = normalizeChatEndpointFast(endpoint);
        Map<String, String> glossary = c != null ? loadAiGlossary(c) : null;
        StringBuilder sys = new StringBuilder();
        sys.append("You are a RimWorld 1.7 Simplified Chinese localization expert. ")
           .append("Translate the given RimWorld string accurately and naturally into Simplified Chinese. ")
           .append("STRICTLY preserve all placeholders ({0}, {PAWN_labelShort}, %s, \\n) and XML/color tags (<color=...>). ")
           .append("Return ONLY the translated Simplified Chinese string without quotes or explanations.");
        appendGlossaryToPrompt(sys, glossary);
        if (customHint != null && !customHint.trim().isEmpty())
        {
            sys.append(" User refinement note: ").append(customHint.trim());
        }
        JSONObject req = new JSONObject();
        req.put("model", model);
        req.put("temperature", 0.2);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", sys.toString()));
        msgs.put(new JSONObject().put("role", "user").put("content", sourceText != null ? sourceText : ""));
        req.put("messages", msgs);

        String respText = postJson(normEndpoint, apiKey, req.toString());
        JSONObject root = new JSONObject(respText);
        String out = root.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim();
        if (out.length() >= 2 && ((out.startsWith("\"") && out.endsWith("\"")) || (out.startsWith("「") && out.endsWith("」") && !sourceText.contains("\""))))
        {
            if (out.startsWith("\"")) out = out.substring(1, out.length() - 1).trim();
        }
        return out;
    }

    private static void appendGlossaryToPrompt(StringBuilder sys, Map<String, String> glossary)
    {
        if (glossary == null || glossary.isEmpty()) return;
        sys.append(" Mandatory glossary (use exact Chinese terms): ");
        int count = 0;
        for (Map.Entry<String, String> g : glossary.entrySet())
        {
            if (count > 0) sys.append("; ");
            sys.append(g.getKey()).append(" -> ").append(g.getValue());
            if (++count >= 40) break;
        }
        sys.append(".");
    }

    private static Map<String, String> callAiBatch(List<MissingTranslationEntry> batch, String endpoint, String apiKey, String model, Map<String, String> glossary) throws Exception
    {
        JSONObject inputObj = new JSONObject();
        for (int i = 0; i < batch.size(); i++)
        {
            inputObj.put(String.valueOf(i), batch.get(i).sourceText);
        }
        StringBuilder sysPrompt = new StringBuilder();
        sysPrompt.append("You are a RimWorld 1.7 Simplified Chinese localization expert. ")
            .append("Translate every value in the input JSON object into natural, accurate Simplified Chinese matching RimWorld terminology. ")
            .append("STRICTLY preserve all placeholders ({0}, {PAWN_labelShort}, %s, \\n) and XML/color tags (<color=...>). ")
            .append("Return ONLY a valid JSON object with the exact same numeric keys, no markdown fences or extra text.");
        appendGlossaryToPrompt(sysPrompt, glossary);
        JSONObject req = new JSONObject();
        req.put("model", model);
        req.put("temperature", 0.2);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", sysPrompt.toString()));
        msgs.put(new JSONObject().put("role", "user").put("content", inputObj.toString()));
        req.put("messages", msgs);

        String respText = postJson(endpoint, apiKey, req.toString());
        JSONObject root = new JSONObject(respText);
        String content = root.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim();
        if (content.startsWith("```"))
        {
            int firstNl = content.indexOf('\n');
            if (firstNl > 0) content = content.substring(firstNl + 1);
            if (content.endsWith("```")) content = content.substring(0, content.length() - 3).trim();
        }
        int braceStart = content.indexOf('{');
        int braceEnd = content.lastIndexOf('}');
        if (braceStart >= 0 && braceEnd > braceStart)
        {
            content = content.substring(braceStart, braceEnd + 1);
        }
        JSONObject outJson = new JSONObject(content);
        Map<String, String> map = new HashMap<String, String>();
        for (int i = 0; i < batch.size(); i++)
        {
            String k = String.valueOf(i);
            if (outJson.has(k) && !outJson.isNull(k))
            {
                map.put(k, outJson.optString(k, ""));
            }
            else if (outJson.has(batch.get(i).key) && !outJson.isNull(batch.get(i).key))
            {
                map.put(k, outJson.optString(batch.get(i).key, ""));
            }
        }
        return map;
    }

    private static String postJson(String endpoint, String apiKey, String jsonBody) throws Exception
    {
        URL url = new URL(endpoint);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(90000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        if (apiKey != null && !apiKey.trim().isEmpty())
        {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
        }
        byte[] bytes = jsonBody.getBytes("UTF-8");
        OutputStream os = conn.getOutputStream();
        try
        {
            os.write(bytes);
        }
        finally
        {
            os.close();
        }
        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        String resp = readStream(is);
        conn.disconnect();
        if (code < 200 || code >= 300)
        {
            throw new IOException("HTTP " + code + ": " + (resp.length() > 220 ? resp.substring(0, 220) : resp));
        }
        return resp;
    }

    private static String readStream(InputStream is) throws IOException
    {
        if (is == null) return "";
        BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[4096];
        int n;
        while ((n = br.read(buf)) > 0) sb.append(buf, 0, n);
        br.close();
        return sb.toString();
    }

    static int countAiFiles(File dir)
    {
        int n = 0;
        File[] ch = dir.listFiles();
        if (ch == null) return 0;
        for (File f : ch)
        {
            if (f.isDirectory()) n += countAiFiles(f);
            else if (f.isFile() && f.getName().startsWith(AI_FILE_PREFIX)) n++;
        }
        return n;
    }

    /**
     * Counts the AI files of a mod by looking only where they can be: Languages/ under each load root. The generic
     * {@link #countAiFiles(File)} walks the whole mod (textures, sounds, assemblies) and is far too slow to sort a
     * 100-mod list with.
     */
    static int countAiFilesInMod(File modDir)
    {
        if (modDir == null || !modDir.isDirectory()) return 0;
        Set<String> seen = new HashSet<String>();
        int n = 0;
        List<File> roots = resolveActiveModLoadRoots(modDir);
        if (roots.isEmpty()) roots.add(modDir);
        for (File root : roots)
        {
            File languages = new File(root, "Languages");
            if (languages.isDirectory()) n += countAiFilesHere(languages, seen);
        }
        return n;
    }

    private static int countAiFilesHere(File dir, Set<String> seen)
    {
        if (!seen.add(dir.getAbsolutePath())) return 0;
        int n = 0;
        File[] ch = dir.listFiles();
        if (ch == null) return 0;
        for (File f : ch)
        {
            if (f.isDirectory()) n += countAiFilesHere(f, seen);
            else if (f.isFile() && f.getName().startsWith(AI_FILE_PREFIX)) n++;
        }
        return n;
    }

    static int cleanAllAiTranslations(Context c)
    {
        return deleteAiFilesRecursive(modsDir(c));
    }

    private static int deleteAiFilesRecursive(File dir)
    {
        int removed = 0;
        File[] ch = dir.listFiles();
        if (ch == null) return 0;
        for (File f : ch)
        {
            if (f.isDirectory()) removed += deleteAiFilesRecursive(f);
            else if (f.isFile() && f.getName().startsWith(AI_FILE_PREFIX))
            {
                if (f.delete()) removed++;
            }
        }
        return removed;
    }

    private static String xmlEscape(String s)
    {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static String xmlUnescape(String s)
    {
        if (s == null) return "";
        return s.replace("&quot;", "\"")
                .replace("&gt;", ">")
                .replace("&lt;", "<")
                .replace("&amp;", "&");
    }

    // =========================================================================
    // Game Version Manager, In-Launcher Importer (Zero Black Screen) & Save Importer
    // =========================================================================

    static final class GameVersionInfo
    {
        String id;
        String name;
        String versionText;
        String dlcs;
        String boundModpack;
        boolean isolatedMods;
        boolean active;
        long updatedAt;
    }

    static final class SaveFileInfo
    {
        File file;
        String name;
        long sizeBytes;
        long lastModified;
    }

    static final class SaveImportResult
    {
        int importedCount;
        long totalBytes;
        final List<String> names = new ArrayList<String>();
    }

    static File versionsDir(Context c)
    {
        File d = new File(extDir(c), "versions");
        d.mkdirs();
        return d;
    }

    private static File versionRegistryFile(Context c)
    {
        return new File(versionsDir(c), "registry.json");
    }

    static String detectLiveDlcs(Context c)
    {
        return detectDlcsInDataDir(new File(gameDir(c), "Data"));
    }

    private static String detectDlcsInDataDir(File dataDir)
    {
        if (dataDir == null || !dataDir.isDirectory()) return "无";
        String[] dirs = { "Royalty", "Ideology", "Biotech", "Anomaly", "Odyssey" };
        String[] labels = { "皇权", "文化", "生物科技", "异象", "奥德赛" };
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < dirs.length; i++)
        {
            if (new File(dataDir, dirs[i]).isDirectory())
            {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(labels[i]);
            }
        }
        return sb.length() > 0 ? sb.toString() : "无";
    }

    static String readShortGameVersion(File verFile)
    {
        return readShortGameVersion(readUtf8(verFile));
    }

    private static String readShortGameVersion(String text)
    {
        String raw = text != null ? text.trim() : "";
        int nl = raw.indexOf('\n');
        if (nl > 0) raw = raw.substring(0, nl).trim();
        int sp = raw.indexOf(' ');
        return sp > 0 ? raw.substring(0, sp).trim() : raw;
    }

    static List<GameVersionInfo> listGameVersions(Context c)
    {
        return listGameVersions(c, true);
    }

    // Stats workers must never overwrite a registry while the player edits a binding.
    private static List<GameVersionInfo> listGameVersions(Context c, boolean persist)
    {
        List<GameVersionInfo> list = new ArrayList<GameVersionInfo>();
        File regFile = versionRegistryFile(c);
        String activeId = "";
        if (regFile.isFile())
        {
            try
            {
                JSONObject root = new JSONObject(readUtf8(regFile));
                activeId = root.optString("activeId", "");
                JSONArray arr = root.optJSONArray("versions");
                if (arr != null)
                {
                    for (int i = 0; i < arr.length(); i++)
                    {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        GameVersionInfo v = new GameVersionInfo();
                        v.id = o.optString("id", "");
                        v.name = o.optString("name", v.id);
                        v.versionText = o.optString("versionText", "");
                        v.dlcs = o.optString("dlcs", "无");
                        v.boundModpack = o.optString("boundModpack", "");
                        v.isolatedMods = o.optBoolean("isolatedMods", false);
                        v.updatedAt = o.optLong("updatedAt", System.currentTimeMillis());
                        v.active = v.id.equals(activeId);
                        if (!v.id.isEmpty()) list.add(v);
                    }
                }
            }
            catch (Throwable ignored) {}
        }

        // The live tree may be empty or already hold the incoming build until the journal commits.
        if(new File(versionsDir(c),".switch-pending").exists()) return list;
        // Auto-seed or refresh active game from live game/ directory
        File g = gameDir(c);
        File verFile = new File(g, "Version.txt");
        boolean liveReady = verFile.isFile() && new File(g, "Assets.zip").isFile()
            && (new File(g, "port-setup.txt").isFile() || new File(g, "Assembly-CSharp.dll").isFile());
        if (liveReady)
        {
            String liveFull = readUtf8(verFile).trim();
            int nl = liveFull.indexOf('\n');
            if (nl > 0) liveFull = liveFull.substring(0, nl).trim();
            // liveFull already contains the trimmed first line read above; reuse it instead of reading Version.txt again.
            String liveShort = readShortGameVersion(liveFull);
            if (liveShort.isEmpty()) liveShort = "1.7";
            String liveDlcs = detectDlcsInDataDir(new File(g, "Data"));

            GameVersionInfo act = null;
            for (GameVersionInfo v : list)
            {
                if (v.active) { act = v; break; }
            }
            if (act == null)
            {
                act = new GameVersionInfo();
                act.id = "v_" + sanitizeName(liveShort).replace('.', '_');
                act.name = "RimWorld " + liveShort;
                act.versionText = liveFull;
                act.dlcs = liveDlcs;
                List<ModpackInfo> packs = listModpacks(c);
                act.boundModpack = packs.isEmpty() ? "" : packs.get(0).name;
                act.isolatedMods = false;
                act.active = true;
                act.updatedAt = System.currentTimeMillis();
                list.add(0, act);
                if (persist) saveVersionRegistry(c, list);
            }
            else
            {
                boolean changed = !liveFull.equals(act.versionText) || !liveDlcs.equals(act.dlcs);
                act.versionText = liveFull;
                act.dlcs = liveDlcs;
                if (persist && changed) saveVersionRegistry(c, list);
            }
        }
        return list;
    }

    static GameVersionInfo getActiveGameVersion(Context c)
    {
        for (GameVersionInfo v : listGameVersions(c))
        {
            if (v.active) return v;
        }
        return null;
    }

    private static boolean saveVersionRegistry(Context c, List<GameVersionInfo> list)
    {
        try
        {
            JSONObject root = new JSONObject();
            String activeId = "";
            JSONArray arr = new JSONArray();
            for (GameVersionInfo v : list)
            {
                if (v.active) activeId = v.id;
                JSONObject o = new JSONObject();
                o.put("id", v.id);
                o.put("name", v.name);
                o.put("versionText", v.versionText != null ? v.versionText : "");
                o.put("dlcs", v.dlcs != null ? v.dlcs : "无");
                o.put("boundModpack", v.boundModpack != null ? v.boundModpack : "");
                o.put("isolatedMods", v.isolatedMods);
                o.put("updatedAt", v.updatedAt);
                arr.put(o);
            }
            root.put("activeId", activeId);
            root.put("versions", arr);
            return writeUtf8Atomic(versionRegistryFile(c), root.toString(2));
        }
        catch (Throwable ignored) { return false; }
    }

    static void bindModpackToVersion(Context c, String versionId, String modpackName)
    {
        List<GameVersionInfo> list = listGameVersions(c);
        for (GameVersionInfo v : list)
        {
            if (v.id.equals(versionId))
            {
                v.boundModpack = modpackName != null ? modpackName : "";
                break;
            }
        }
        saveVersionRegistry(c, list);
    }

    static void setVersionIsolatedMods(Context c, String versionId, boolean isolated)
    {
        List<GameVersionInfo> list = listGameVersions(c);
        for (GameVersionInfo v : list)
        {
            if (v.id.equals(versionId))
            {
                v.isolatedMods = isolated;
                break;
            }
        }
        saveVersionRegistry(c, list);
    }

    private static Set<String> buildPortFixedNames(Context c)
    {
        Set<String> keep = new HashSet<String>();
        String[] portOwn = {
            "Mods", "workshop", "PortHooks.dll", "PortMobile.dll", "PortWorkshop.dll",
            "PortWindowing.dll", "PortWorkshopHost.dll",
            "0Harmony.dll", "Mono.Cecil.dll", "Mono.Cecil.Rocks.dll",
            "mobile.txt", "runtime.env", "args.txt", "NotoEmoji.ttf", "ModRules.txt",
            "vk_pipeline_cache.bin", ".port17-runtime-copy"
        };
        for (String s : portOwn) keep.add(s.toLowerCase(Locale.US));
        keep.addAll(Payload.listPayloadGameTopEntries(c));
        File rtDir = new File(extDir(c), "runtime");
        File[] rts = rtDir.listFiles();
        if (rts != null)
        {
            for (File f : rts) keep.add(f.getName().toLowerCase(Locale.US));
        }
        return keep;
    }

    private static boolean isVersionOwnedGameEntry(File entry, Set<String> portFixed)
    {
        String name = entry.getName();
        String low = name.toLowerCase(Locale.US);
        if (portFixed.contains(low)) return false;
        if (low.startsWith("port") && low.endsWith(".dll")) return false;
        if (entry.isDirectory())
        {
            return "data".equals(low) || "rendering".equals(low);
        }
        return "assets.zip".equals(low)
            || "version.txt".equals(low)
            || "port-setup.txt".equals(low)
            || "rimworld.runtimeconfig.json".equals(low)
            || "rimworld.deps.json".equals(low)
            || low.endsWith(".dll");
    }

    static boolean recoverVersionSwitch(Context c)
    {
        if (!new File(versionsDir(c), ".switch-pending").exists() && !new File(LaunchProfile.previous(c),"pending").exists()) return true;
        if (LauncherTaskManager.hasExclusiveGameCoreTask()) return false;
        try (GameFiles guard = new GameFiles(c)) {
            new VersionMoves(extDir(c),versionsDir(c)).recover();
            invalidateModIndexCache(c);
            return true;
        } catch (IOException e) {
            Diagnostics.trail(c,"version recovery: " + e);
            return false;
        }
    }

    static String switchGameVersion(Context c, String targetId, ProgressCallback cb)
    {
        if (isGameProcessRunning(c)) return "请先保存并退出游戏，再切换版本";
        try (GameFiles guard = new GameFiles(c)) {
            File versions=versionsDir(c), game=gameDir(c);
            VersionMoves tx=new VersionMoves(extDir(c),versions);
            tx.recover();
            List<GameVersionInfo> list=listGameVersions(c);
            GameVersionInfo cur=null, target=null;
            for (GameVersionInfo v : list) {
                if (v.active) cur=v;
                if (v.id.equals(targetId)) target=v;
            }
            if (target==null || cur==null) return "版本登记不完整，未切换";
            if (cur.id.equals(target.id)) return null;
            File from=new File(versions,cur.id), to=new File(versions,target.id);
            if (!versions.getCanonicalFile().equals(from.getCanonicalFile().getParentFile())
                || !versions.getCanonicalFile().equals(to.getCanonicalFile().getParentFile()))
                return "版本路径无效";
            File core=new File(to,"core");
            if (findRimWorldRoot(core,0)==null || !readShortGameVersion(new File(core,"Version.txt")).startsWith("1.7.")
                || new File(core,"Assets.zip").length()==0 || new File(core,"Assembly-CSharp.dll").length()==0)
                return "目标版本不完整，请检查本体和 Data/Core";
            String error=Payload.ensure(c);
            if (error!=null) return error;
            Set<String> fixed=buildPortFixedNames(c);
            File[] live=game.listFiles(), incoming=core.listFiles();
            if (live==null || incoming==null) return "无法读取版本目录";
            if (cb!=null) cb.onProgress(15,"检查绑定排序…");
            ModpackInfo bound=null;
            if (target.boundModpack!=null && !target.boundModpack.isEmpty()) {
                for (ModpackInfo p:listModpacks(c)) if (target.boundModpack.equals(p.name)) {bound=p;break;}
                if (bound==null || readActiveModIds(bound.file).isEmpty()) return "目标版本绑定的排序不可用，请先解除绑定";
            }
            if (cur.boundModpack!=null && !cur.boundModpack.isEmpty() && !saveCurrentAsModpack(c,cur.boundModpack))
                return "无法备份当前排序，已取消切换";
            tx.begin();
            try {
                tx.snapshot(versionRegistryFile(c));
                if (bound!=null) tx.snapshot(modsConfigFile(c));
                if (cb!=null) cb.onProgress(35,"归档当前版本…");
                for (File f:live) if (isVersionOwnedGameEntry(f,fixed))
                    tx.move(f,new File(from,"core/"+f.getName()));
                File orig=new File(extDir(c),"setup/original");
                if (orig.exists()) tx.move(orig,new File(from,"original"));
                File mods=modsDir(c), shared=new File(versions,".shared-mods");
                if ((cur.isolatedMods || target.isolatedMods) && mods.exists())
                    tx.move(mods,cur.isolatedMods?new File(from,"Mods"):shared);
                if (cb!=null) cb.onProgress(65,"恢复目标版本…");
                for (File f:incoming) if (isVersionOwnedGameEntry(f,fixed)) tx.move(f,new File(game,f.getName()));
                File source=new File(to,"original");
                if (source.exists()) tx.move(source,orig);
                File modSource=target.isolatedMods?new File(to,"Mods"):shared;
                if ((cur.isolatedMods || target.isolatedMods) && modSource.exists()) tx.move(modSource,mods);
                if (findRimWorldRoot(game,0)==null) throw new IOException("核心文件复核失败");
                if (bound!=null && !applyModpack(c,bound)) throw new IOException("排序应用失败");
                cur.active=false;
                target.active=true;
                target.updatedAt=System.currentTimeMillis();
                if (!saveVersionRegistry(c,list)) throw new IOException("版本登记失败");
                tx.finish();
            } catch (Exception failure) {
                try { tx.recover(); }
                catch (IOException e) { return "切换中断，已保留恢复记录。请重开启动器 · "+e.getMessage(); }
                return "已撤销切换 · "+failure.getMessage();
            }
            invalidateModIndexCache(c);
            vkPipelineCacheFile(c).delete();
            new File(game,"vk_pipeline_cache.bin").delete();
            if (cb!=null) cb.onProgress(100,"已切换至 "+target.name);
            return null;
        } catch (Exception e) { return e.getMessage()==null?"版本切换中断":e.getMessage(); }
    }

    static boolean deleteGameVersion(Context c, String targetId)
    {
        List<GameVersionInfo> list = listGameVersions(c);
        GameVersionInfo toRemove = null;
        for (GameVersionInfo v : list)
        {
            if (v.id.equals(targetId) && !v.active)
            {
                toRemove = v;
                break;
            }
        }
        if (toRemove == null) return false;
        deleteRecursive(new File(versionsDir(c), toRemove.id));
        list.remove(toRemove);
        saveVersionRegistry(c, list);
        return true;
    }

    static String stashActiveVersionForNewImport(Context c) throws IOException
    {
        GameVersionInfo cur = getActiveGameVersion(c);
        if (cur==null || !gameIsReady(c)) return null;
        if (cur.boundModpack!=null && !cur.boundModpack.isEmpty() && !saveCurrentAsModpack(c,cur.boundModpack))
            throw new IOException("无法备份原版本启用配置");
        File versions=versionsDir(c), slot=new File(versions,cur.id);
        if(!versions.getCanonicalFile().equals(slot.getCanonicalFile().getParentFile())) throw new IOException("归档路径错误");
        VersionMoves tx=new VersionMoves(extDir(c),versions);
        tx.begin();
        try {
            tx.snapshot(versionRegistryFile(c));
            tx.snapshot(modsConfigFile(c));
            File[] entries=gameDir(c).listFiles();
            if(entries==null) throw new IOException("无法读取游戏文件");
            Set<String> fixed=buildPortFixedNames(c);
            for(File f:entries) if(isVersionOwnedGameEntry(f,fixed)) tx.move(f,new File(slot,"core/"+f.getName()));
            File original=new File(extDir(c),"setup/original");
            if(original.exists()) tx.move(original,new File(slot,"original"));
            if(cur.isolatedMods && modsDir(c).exists()) tx.move(modsDir(c),new File(slot,"Mods"));
            tx.importStarted();
            return cur.id;
        } catch(IOException e) {tx.recover();throw e;}
    }

    static void rollbackStashedVersion(Context c,String oldId) throws IOException
    {
        if(oldId==null) return;
        try(GameFiles guard=new GameFiles(c)) {new VersionMoves(extDir(c),versionsDir(c)).recover();}
    }

    /**
     * On a freshly imported game (before RimWorld has launched once), ModsConfig.xml does not exist yet.
     * Seeds it with Core + all detected official DLCs in canonical load order so DLCs are immediately active and visible.
     */
    static boolean ensureInitialModsConfigSeeded(Context c)
    {
        File cfg = modsConfigFile(c);
        if (cfg.isFile() && !readActiveModIds(cfg).isEmpty()) return false;
        File dataDir = new File(gameDir(c), "Data");
        if (!new File(dataDir, "Core").isDirectory()) return false;

        List<String> active = new ArrayList<String>();
        List<String> known = new ArrayList<String>();
        active.add("ludeon.rimworld");
        String[] dlcDirs = { "Royalty", "Ideology", "Biotech", "Anomaly", "Odyssey" };
        String[] dlcIds  = {
            "ludeon.rimworld.royalty",
            "ludeon.rimworld.ideology",
            "ludeon.rimworld.biotech",
            "ludeon.rimworld.anomaly",
            "ludeon.rimworld.odyssey"
        };
        for (int i = 0; i < dlcDirs.length; i++)
        {
            if (new File(dataDir, dlcDirs[i]).isDirectory())
            {
                active.add(dlcIds[i]);
                known.add(dlcIds[i]);
            }
        }
        String ver = readUtf8(new File(gameDir(c), "Version.txt")).trim();
        int nl = ver.indexOf('\n');
        if (nl > 0) ver = ver.substring(0, nl).trim();
        File parent = cfg.getParentFile();
        if (parent != null) parent.mkdirs();
        return writeModsConfigXml(cfg, ver, active, known);
    }

    static GameVersionInfo finalizeImportedVersion(Context c, boolean asNewVersion, String oldActiveId)
    {
        File g = gameDir(c);
        String fullVer = readUtf8(new File(g, "Version.txt")).trim();
        int nl = fullVer.indexOf('\n');
        if (nl > 0) fullVer = fullVer.substring(0, nl).trim();
        String shortVer = readShortGameVersion(new File(g, "Version.txt"));
        if (shortVer.isEmpty()) shortVer = "1.7";
        String dlcs = detectDlcsInDataDir(new File(g, "Data"));
        ensureInitialModsConfigSeeded(c);
        invalidateModIndexCache(c);

        List<GameVersionInfo> list = listGameVersions(c);
        if (!asNewVersion)
        {
            GameVersionInfo cur = null;
            for (GameVersionInfo v : list)
            {
                if (v.active) { cur = v; break; }
            }
            if (cur != null)
            {
                cur.name = "RimWorld " + shortVer;
                cur.versionText = fullVer;
                cur.dlcs = dlcs;
                cur.updatedAt = System.currentTimeMillis();
                saveVersionRegistry(c, list);
                return cur;
            }
        }

        for (GameVersionInfo v : list) v.active = false;
        String baseId = "v_" + sanitizeName(shortVer).replace('.', '_');
        String uniqueId = baseId;
        int suffix = 2;
        while (true)
        {
            boolean exists = false;
            for (GameVersionInfo v : list)
            {
                if (v.id.equals(uniqueId)) { exists = true; break; }
            }
            if (!exists) break;
            uniqueId = baseId + "_" + suffix++;
        }

        GameVersionInfo nv = new GameVersionInfo();
        nv.id = uniqueId;
        nv.name = "RimWorld " + shortVer;
        nv.versionText = fullVer;
        nv.dlcs = dlcs;
        List<ModpackInfo> packs = listModpacks(c);
        nv.boundModpack = "";
        nv.isolatedMods = false;
        for(GameVersionInfo v:list) if(v.id.equals(oldActiveId) && v.isolatedMods) nv.isolatedMods=true;
        nv.active = true;
        nv.updatedAt = System.currentTimeMillis();
        list.add(0, nv);
        if (!saveVersionRegistry(c,list)) throw new IllegalStateException("版本登记失败");
        if(oldActiveId!=null) {
            try {new VersionMoves(extDir(c),versionsDir(c)).finish();}
            catch(IOException e) {throw new IllegalStateException("无法提交版本归档",e);}
        }
        return nv;
    }

    /** Finds a valid RimWorld 1.7 root directory inside dir (up to depth 4). */
    static File findRimWorldRoot(File dir, int depth)
    {
        if (dir == null || !dir.isDirectory()) return null;
        if (new File(dir, "Version.txt").isFile()
            && new File(dir, "Assembly-CSharp.dll").isFile()
            && new File(dir, "RimWorld.dll").isFile()
            && new File(dir, "Assets.zip").isFile()
            && new File(dir, "Data/Core").isDirectory())
        {
            return dir;
        }
        if (depth <= 0) return null;
        File[] ch = dir.listFiles();
        if (ch != null)
        {
            for (File f : ch)
            {
                if (f.isDirectory())
                {
                    File found = findRimWorldRoot(f, depth - 1);
                    if (found != null) return found;
                }
            }
        }
        return null;
    }

    /** Unpacks/copies a user-selected RimWorld 1.7 zip or folder into files/import cleanly inside Launcher (zero black screen). */
    static File unpackGameFromZipOrTree(Context c, android.net.Uri uri, boolean isFolder, AtomicBoolean cancel, ProgressCallback cb) throws Exception
    {
        File ext = extDir(c);
        if (ext.getUsableSpace() < (2500L << 20))
        {
            throw new IOException("可用存储不足（需至少 2.5 GB）");
        }
        File importDir = new File(ext, "import");
        deleteRecursive(importDir);
        importDir.mkdirs();

        if (isFolder)
        {
            if (cb != null) cb.onProgress(5, "正在读取游戏文件夹...");
            String rootDocId = android.provider.DocumentsContract.getTreeDocumentId(uri);
            ModImportResult counter = new ModImportResult();
            copyGameTreeWithProgress(c, uri, rootDocId, importDir, counter, cancel, cb);
        }
        else
        {
            if (cb != null) cb.onProgress(4, "正在读取游戏压缩包...");
            long totalZipBytes = 0L;
            try
            {
                android.database.Cursor cur = c.getContentResolver().query(uri, new String[] { android.provider.OpenableColumns.SIZE }, null, null, null);
                if (cur != null)
                {
                    try { if (cur.moveToFirst() && !cur.isNull(0)) totalZipBytes = cur.getLong(0); }
                    finally { cur.close(); }
                }
            }
            catch (Throwable ignored) {}

            // Copy to temp zip or open directly via ZipInputStream with ZipNames.RAW
            InputStream raw = c.getContentResolver().openInputStream(uri);
            if (raw == null) throw new IOException("无法打开所选压缩包");
            java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(raw, ZipNames.RAW);
            String base = importDir.getCanonicalPath() + File.separator;
            byte[] buf = new byte[65536];
            long writtenBytes = 0L;
            int fileCount = 0;
            try
            {
                java.util.zip.ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null)
                {
                    if (cancel != null && cancel.get()) throw new IOException("已取消导入");
                    String name = ZipNames.decode(ze.getName()).replace('\\', '/');
                    while (name.startsWith("/")) name = name.substring(1);
                    if (name.isEmpty() || name.contains("..")) continue;
                    File out = new File(importDir, name);
                    if (!out.getCanonicalPath().startsWith(base)) continue;
                    if (ze.isDirectory() || name.endsWith("/"))
                    {
                        out.mkdirs();
                        continue;
                    }
                    File parent = out.getParentFile();
                    if (parent != null) parent.mkdirs();
                    FileOutputStream fos = new FileOutputStream(out);
                    try
                    {
                        int n;
                        while ((n = zis.read(buf)) > 0)
                        {
                            fos.write(buf, 0, n);
                            writtenBytes += n;
                        }
                    }
                    finally { fos.close(); }
                    fileCount++;
                    if (cb != null && fileCount % 40 == 0)
                    {
                        // Estimated uncompressed ratio ~1.4x zip size
                        long estTotal = totalZipBytes > 0 ? (long) (totalZipBytes * 1.45) : (1200L << 20);
                        int pct = 5 + (int) Math.min(48L, (writtenBytes * 48L) / Math.max(1L, estTotal));
                        cb.onProgress(pct, "正在解压 " + fileCount + " 个文件（" + formatBytes(writtenBytes) + "）");
                    }
                }
            }
            finally { zis.close(); }
        }

        if (cancel != null && cancel.get()) throw new IOException("已取消导入");
        if (cb != null) cb.onProgress(55, "校验游戏本体结构...");
        File found = findRimWorldRoot(importDir, 4);
        if (found == null)
        {
            deleteRecursive(importDir);
            throw new IOException("未在所选文件中找到完整的 RimWorld 1.7 本体（需包含 Version.txt、Assembly-CSharp.dll、Assets.zip 与 Data/Core）");
        }
        String ver = readShortGameVersion(new File(found, "Version.txt"));
        if (!ver.startsWith("1.7."))
        {
            deleteRecursive(importDir);
            throw new IOException("仅支持 RimWorld 1.7，当前所选版本为 " + ver);
        }
        return found;
    }

    private static void copyGameTreeWithProgress(Context c, android.net.Uri treeUri, String docId, File dstDir, ModImportResult res, AtomicBoolean cancel, ProgressCallback cb) throws IOException
    {
        if (cancel != null && cancel.get()) throw new IOException("已取消导入");
        dstDir.mkdirs();
        android.net.Uri childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
        android.database.Cursor cur = c.getContentResolver().query(childrenUri, new String[] {
            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
        }, null, null, null);
        if (cur == null) return;
        byte[] buf = new byte[65536];
        try
        {
            while (cur.moveToNext())
            {
                if (cancel != null && cancel.get()) throw new IOException("已取消导入");
                String cid = cur.getString(0);
                String cname = cur.getString(1);
                String mime = cur.getString(2);
                if (cname == null || cname.contains("..")) continue;
                if (android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(mime))
                {
                    copyGameTreeWithProgress(c, treeUri, cid, new File(dstDir, cname), res, cancel, cb);
                }
                else
                {
                    android.net.Uri fileUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, cid);
                    File outFile = new File(dstDir, cname);
                    InputStream in = c.getContentResolver().openInputStream(fileUri);
                    if (in == null) continue;
                    FileOutputStream out = new FileOutputStream(outFile);
                    try
                    {
                        int n;
                        while ((n = in.read(buf)) > 0)
                        {
                            out.write(buf, 0, n);
                            res.extractedBytes += n;
                        }
                        res.extractedFiles++;
                    }
                    finally { out.close(); in.close(); }
                    if (cb != null && res.extractedFiles % 35 == 0)
                    {
                        int pct = 5 + (int) Math.min(48L, (res.extractedBytes * 48L) / (1100L << 20));
                        cb.onProgress(pct, "正在复制 " + res.extractedFiles + " 个文件（" + formatBytes(res.extractedBytes) + "）");
                    }
                }
            }
        }
        finally { cur.close(); }
    }

    // ---- Save Game List & Importer ----

    static List<SaveFileInfo> listSaves(Context c)
    {
        List<SaveFileInfo> out = new ArrayList<SaveFileInfo>();
        File dir = savesDir(c);
        File[] files = dir.listFiles();
        if (files != null)
        {
            for (File f : files)
            {
                if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".rws"))
                {
                    SaveFileInfo info = new SaveFileInfo();
                    info.file = f;
                    info.name = f.getName();
                    info.sizeBytes = f.length();
                    info.lastModified = f.lastModified();
                    out.add(info);
                }
            }
        }
        Collections.sort(out, new Comparator<SaveFileInfo>()
        {
            @Override public int compare(SaveFileInfo a, SaveFileInfo b)
            {
                return Long.compare(b.lastModified, a.lastModified);
            }
        });
        return out;
    }

    static File backupSaveCopy(Context c, File saveFile) throws IOException
    {
        if (saveFile == null || !saveFile.isFile()) return null;
        String nm = saveFile.getName();
        String base = nm.toLowerCase(Locale.US).endsWith(".rws") ? nm.substring(0, nm.length() - 4) : nm;
        return SaveBackup.create(saveFile, savesDir(c), base);
    }

    static SaveImportResult importSaves(Context c, List<android.net.Uri> uris, ProgressCallback cb)
    {
        SaveImportResult res = new SaveImportResult();
        File dstDir = savesDir(c);
        dstDir.mkdirs();
        byte[] buf = new byte[32768];
        String stamp = new java.text.SimpleDateFormat("HHmmss", Locale.US).format(new java.util.Date());

        for (int i = 0; i < uris.size(); i++)
        {
            android.net.Uri uri = uris.get(i);
            String displayName = resolveDisplayName(c, uri, "save_" + (i + 1) + ".rws");
            if (cb != null) cb.onProgress(10 + (i * 80) / Math.max(1, uris.size()), "正在导入 " + displayName + "...");

            try
            {
                boolean isZip = displayName.toLowerCase(Locale.US).endsWith(".zip");
                if (isZip)
                {
                    File tmp = new File(c.getCacheDir(), "import_save_" + i + ".zip");
                    try
                    {
                        InputStream in = c.getContentResolver().openInputStream(uri);
                        if (in == null) continue;
                        FileOutputStream fos = new FileOutputStream(tmp);
                        try
                        {
                            int n;
                            while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                        }
                        finally { fos.close(); in.close(); }

                        java.util.zip.ZipFile zf = new java.util.zip.ZipFile(tmp, ZipNames.RAW);
                        try
                        {
                            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zf.entries();
                            while (en.hasMoreElements())
                            {
                                java.util.zip.ZipEntry ze = en.nextElement();
                                if (ze.isDirectory()) continue;
                                String nm = ZipNames.decode(ze.getName()).replace('\\', '/');
                                if (!nm.toLowerCase(Locale.US).endsWith(".rws")) continue;
                                String leaf = nm.contains("/") ? nm.substring(nm.lastIndexOf('/') + 1) : nm;
                                leaf = sanitizeName(leaf);
                                if (leaf.isEmpty()) continue;
                                File target = nonClobberSaveFile(dstDir, leaf, stamp);
                                InputStream zin = zf.getInputStream(ze);
                                FileOutputStream out = new FileOutputStream(target);
                                try
                                {
                                    int n;
                                    while ((n = zin.read(buf)) > 0)
                                    {
                                        out.write(buf, 0, n);
                                        res.totalBytes += n;
                                    }
                                    res.importedCount++;
                                    res.names.add(target.getName());
                                }
                                finally { out.close(); zin.close(); }
                            }
                        }
                        finally { zf.close(); }
                    }
                    finally { tmp.delete(); }
                }
                else
                {
                    String leaf = sanitizeName(displayName);
                    if (!leaf.toLowerCase(Locale.US).endsWith(".rws")) leaf = leaf + ".rws";
                    File target = nonClobberSaveFile(dstDir, leaf, stamp);
                    InputStream in = c.getContentResolver().openInputStream(uri);
                    if (in == null) continue;
                    FileOutputStream out = new FileOutputStream(target);
                    try
                    {
                        int n;
                        while ((n = in.read(buf)) > 0)
                        {
                            out.write(buf, 0, n);
                            res.totalBytes += n;
                        }
                        res.importedCount++;
                        res.names.add(target.getName());
                    }
                    finally { out.close(); in.close(); }
                }
            }
            catch (Throwable ignored) {}
        }
        if (cb != null) cb.onProgress(100, "已导入 " + res.importedCount + " 份存档");
        return res;
    }

    private static File nonClobberSaveFile(File dir, String leaf, String stamp)
    {
        File target = new File(dir, leaf);
        if (!target.exists()) return target;
        String base = leaf.toLowerCase(Locale.US).endsWith(".rws") ? leaf.substring(0, leaf.length() - 4) : leaf;
        return new File(dir, base + " (导入 " + stamp + ").rws");
    }

    private static String resolveDisplayName(Context c, android.net.Uri uri, String fallback)
    {
        try
        {
            android.database.Cursor cur = c.getContentResolver().query(uri, new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null, null);
            if (cur != null)
            {
                try
                {
                    if (cur.moveToFirst() && !cur.isNull(0))
                    {
                        String n = cur.getString(0);
                        if (n != null && !n.trim().isEmpty()) return n.trim();
                    }
                }
                finally { cur.close(); }
            }
        }
        catch (Throwable ignored) {}
        String seg = uri.getLastPathSegment();
        if (seg != null)
        {
            if (seg.contains("/")) seg = seg.substring(seg.lastIndexOf('/') + 1);
            if (seg.contains(":")) seg = seg.substring(seg.lastIndexOf(':') + 1);
            if (!seg.trim().isEmpty()) return seg.trim();
        }
        return fallback;
    }

    // ---- Open Source Licenses Reader ----

    static String readLicenseAsset(Context c, String relPath)
    {
        try
        {
            InputStream in = c.getAssets().open(relPath);
            try
            {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return new String(out.toByteArray(), "UTF-8");
            }
            finally { in.close(); }
        }
        catch (Throwable ignored)
        {
            return "";
        }
    }

    static List<String> listLicenseFiles(Context c)
    {
        List<String> out = new ArrayList<String>();
        try
        {
            String[] names = c.getAssets().list("licenses");
            if (names != null)
            {
                for (String n : names)
                {
                    if (!"NOTICE.txt".equals(n)) out.add(n);
                }
            }
            Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        }
        catch (Throwable ignored) {}
        return out;
    }

    // =========================================================================
    // Directory & Storage Explorer Backend (Persistent Disk Cache + Mod/Backup/Quick Inspectors)
    // =========================================================================

    static final class DirShortcut
    {
        String key;
        String title;
        String desc;
        File dir;
        long bytes;
        int itemCount;
        boolean canOpenSystemFiles;
    }

    static final class StorageBreakdown
    {
        long modsBytes;
        long gameCoreBytes;
        long savesBytes;
        long cacheBytes;
        long versionsBytes;
        long otherBytes;
        long totalAppBytes;
        long deviceFreeBytes;
        long scannedAtMs;
        boolean fromCache;
        final List<DirShortcut> shortcuts = new ArrayList<DirShortcut>();
    }

    static final class FileEntry
    {
        File file;
        String name;
        boolean isDir;
        long sizeBytes;
        int childCount;
        long lastModified;
        String extTag;
        Uri contentUri;
        String displayLocation;
    }

    static final class ExportedZipInfo
    {
        String name;
        long sizeBytes;
        long lastModified;
        Uri contentUri;
        File localFile;
        String locationLabel;
        String displayPath;
    }

    static final class ModInspectItem
    {
        String folderName;
        String absPath;
        String name;
        String packageId;
        String author;
        String supportedVersions;
        int dllCount;
        boolean preppedV16;
        boolean hasCnFolder;
        int aiFileCount;
        boolean active;
        int loadOrder; // 1-based if active, -1 if inactive
        long lastModified;
        boolean isOfficial;
        String steamId = "0";
        final List<String> dependencies = new ArrayList<String>();
        final List<String> loadAfter = new ArrayList<String>();
        final List<String> loadBefore = new ArrayList<String>();
        final List<String> forceLoadAfter = new ArrayList<String>();
        final List<String> forceLoadBefore = new ArrayList<String>();
        final List<String> incompatibleWith = new ArrayList<String>();
        final Map<String, List<String>> depAlternatives = new LinkedHashMap<String, List<String>>();
        final Map<String, ModWorkshop.Target> dependencyHints = new LinkedHashMap<>();
    }

    static final class BackupOverview
    {
        final List<SaveFileInfo> saveBackups = new ArrayList<SaveFileInfo>();
        final List<SaveFileInfo> activeSaves = new ArrayList<SaveFileInfo>();
        final List<ModpackInfo> modpacks = new ArrayList<ModpackInfo>();
        final List<GameVersionInfo> archivedVersions = new ArrayList<GameVersionInfo>();
        int texBackupCount;
        long texBackupBytes;
        File texBackupDir;
        int aiTranslatedModCount;
        int aiXmlFileCount;
    }

    static final class QuickFileItem
    {
        String title;
        String desc;
        File file;
        boolean tailPreview;
    }

    private static File storageCacheFile(Context c)
    {
        return new File(new File(extDir(c), "launcher"), "storage_cache.json");
    }

    private static File modsIndexCacheFile(Context c)
    {
        return new File(new File(extDir(c), "launcher"), "mods_index_cache.json");
    }

    /** Instant (<5ms) list of the 10 core directories with live child counts (no deep recursive stat). */
    static List<DirShortcut> listCoreShortcutsFast(Context c)
    {
        return buildShortcutList(c, null);
    }

    private static List<DirShortcut> buildShortcutList(Context c, Map<String, Long> cachedBytesByKey)
    {
        List<DirShortcut> list = new ArrayList<DirShortcut>();
        File ext = extDir(c);
        File game = gameDir(c);
        File mods = modsDir(c);
        File saves = savesDir(c);
        File rwUser = rwUserDir(c);
        File cfg = new File(rwUser, "Config");
        File vers = versionsDir(c);
        File packs = modpacksDir(c);
        File texCache = new File(rwUser, "TextureCache");
        File texBak = texBackupDir(c);
        File logs = new File(ext, "logs");

        addShortcut(list, c, "mods",     "模组目录",     "电脑导入的模组与预编译缓存", mods,     cachedOrNeg(cachedBytesByKey, "mods"));
        addShortcut(list, c, "saves",    "游戏存档",     ".rws 存档与备份副本",       saves,    cachedOrNeg(cachedBytesByKey, "saves"));
        addShortcut(list, c, "config",   "配置与排序",   "ModsConfig.xml 与模组设置", cfg,      cachedOrNeg(cachedBytesByKey, "config"));
        addShortcut(list, c, "game",     "游戏本体",     "Data、Assets 与核心程序集", game,     cachedOrNeg(cachedBytesByKey, "game"));
        addShortcut(list, c, "versions", "多版本归档库", "已归档的备用游戏版本",      vers,     cachedOrNeg(cachedBytesByKey, "versions"));
        addShortcut(list, c, "modpacks", "模组包方案",   "已保存的多套排序配置",      packs,    cachedOrNeg(cachedBytesByKey, "modpacks"));
        addModBackupAndExportShortcuts(list, c);
        if(LaunchProfile.previous(c).isDirectory()) addShortcut(list,c,"workshop-previous","更新前的模组","恢复存档环境需要的旧文件",LaunchProfile.previous(c),-1L);
        addShortcut(list, c, "texbak",   "贴图原图备份", "瘦身压缩前的可还原原图",    texBak,   cachedOrNeg(cachedBytesByKey, "texbak"));
        addShortcut(list, c, "cache",    "贴图缓存",     "ASTC 硬件贴图缓存目录",     texCache, cachedOrNeg(cachedBytesByKey, "cache"));
        addShortcut(list, c, "logs",     "日志与诊断",   "启动耗时与运行错误记录",    logs,     cachedOrNeg(cachedBytesByKey, "logs"));
        addShortcut(list, c, "root",     "应用总目录",   "Port17 全部外部存储根路径", ext,      cachedOrNeg(cachedBytesByKey, "root"));
        return list;
    }

    private static long cachedOrNeg(Map<String, Long> map, String key)
    {
        if (map == null || !map.containsKey(key)) return -1L;
        Long v = map.get(key);
        return v != null ? v : -1L;
    }

    /** Instant (<4ms) load of cached storage sizes from disk — avoids rescanning 250k files every open! */
    static StorageBreakdown loadStorageCache(Context c)
    {
        File cacheFile = storageCacheFile(c);
        if (!cacheFile.isFile()) return null;
        try
        {
            String raw = readUtf8(cacheFile);
            if (raw.isEmpty()) return null;
            JSONObject obj = new JSONObject(raw);
            StorageBreakdown sb = new StorageBreakdown();
            sb.modsBytes = obj.optLong("modsBytes", 0L);
            sb.gameCoreBytes = obj.optLong("gameCoreBytes", 0L);
            sb.savesBytes = obj.optLong("savesBytes", 0L);
            sb.cacheBytes = obj.optLong("cacheBytes", 0L);
            sb.versionsBytes = obj.optLong("versionsBytes", 0L);
            sb.otherBytes = obj.optLong("otherBytes", 0L);
            sb.totalAppBytes = obj.optLong("totalAppBytes", 0L);
            sb.scannedAtMs = obj.optLong("scannedAtMs", cacheFile.lastModified());
            sb.deviceFreeBytes = extDir(c).getUsableSpace();
            sb.fromCache = true;

            Map<String, Long> byKey = new HashMap<String, Long>();
            JSONObject mapObj = obj.optJSONObject("shortcuts");
            if (mapObj != null)
            {
                java.util.Iterator<String> it = mapObj.keys();
                while (it.hasNext())
                {
                    String k = it.next();
                    byKey.put(k, mapObj.optLong(k, -1L));
                }
            }
            sb.shortcuts.addAll(buildShortcutList(c, byKey));
            return sb;
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    static void saveStorageCache(Context c, StorageBreakdown sb)
    {
        if (sb == null) return;
        try
        {
            JSONObject obj = new JSONObject();
            obj.put("modsBytes", sb.modsBytes);
            obj.put("gameCoreBytes", sb.gameCoreBytes);
            obj.put("savesBytes", sb.savesBytes);
            obj.put("cacheBytes", sb.cacheBytes);
            obj.put("versionsBytes", sb.versionsBytes);
            obj.put("otherBytes", sb.otherBytes);
            obj.put("totalAppBytes", sb.totalAppBytes);
            obj.put("scannedAtMs", sb.scannedAtMs);
            JSONObject sc = new JSONObject();
            for (DirShortcut s : sb.shortcuts)
            {
                sc.put(s.key, s.bytes);
            }
            obj.put("shortcuts", sc);
            writeUtf8Atomic(storageCacheFile(c), obj.toString());
        }
        catch (Throwable ignored) {}
    }

    /** Updates cached storage figures in-place when user deletes a file, avoiding a full rescan. */
    static void adjustStorageCacheOnDelete(Context c, StorageBreakdown sb, File deleted, long freedBytes)
    {
        if (sb == null) return;
        long delta = Math.max(0L, freedBytes);
        sb.totalAppBytes = Math.max(0L, sb.totalAppBytes - delta);
        sb.deviceFreeBytes = extDir(c).getUsableSpace();
        String path = deleted != null ? deleted.getAbsolutePath() : "";
        for (DirShortcut s : sb.shortcuts)
        {
            File[] ch = s.dir.isDirectory() ? s.dir.listFiles() : null;
            s.itemCount = ch != null ? ch.length : 0;
            if (!path.isEmpty() && path.startsWith(s.dir.getAbsolutePath()) && s.bytes >= 0L)
            {
                s.bytes = Math.max(0L, s.bytes - delta);
                if ("mods".equals(s.key)) sb.modsBytes = Math.max(0L, sb.modsBytes - delta);
                else if ("saves".equals(s.key)) sb.savesBytes = Math.max(0L, sb.savesBytes - delta);
                else if ("cache".equals(s.key) || "texbak".equals(s.key)) sb.cacheBytes = Math.max(0L, sb.cacheBytes - delta);
                else if ("versions".equals(s.key)) sb.versionsBytes = Math.max(0L, sb.versionsBytes - delta);
            }
        }
        saveStorageCache(c, sb);
    }

    static StorageBreakdown scanStorageBreakdown(Context c)
    {
        StorageBreakdown sb = new StorageBreakdown();
        File ext = extDir(c);
        File game = gameDir(c);
        File mods = modsDir(c);
        File saves = savesDir(c);
        File rwUser = rwUserDir(c);
        File cfg = new File(rwUser, "Config");
        File vers = versionsDir(c);
        File packs = modpacksDir(c);
        File texCache = new File(rwUser, "TextureCache");
        File texBak = texBackupDir(c);
        File logs = new File(ext, "logs");

        sb.deviceFreeBytes = ext.getUsableSpace();
        sb.modsBytes = dirSize(mods);
        sb.gameCoreBytes = dirSizeExcluding(game, mods);
        sb.savesBytes = dirSize(saves);
        long texCacheBytes = dirSize(texCache);
        long texBakBytes = dirSize(texBak);
        sb.cacheBytes = texCacheBytes + dirSize(new File(rwUser, "ShaderCache")) + texBakBytes;
        sb.versionsBytes = dirSize(vers);
        long logsBytes = dirSize(logs);
        long cfgBytes = dirSize(cfg);
        long packsBytes = dirSize(packs);
        long modBackupsBytes = dirSize(new File(ext, "backups")) + dirSize(modExportsDir(c));
        sb.otherBytes = logsBytes + cfgBytes + packsBytes + modBackupsBytes + dirSize(new File(ext, "runtime")) + dirSize(new File(ext, "setup"));
        sb.totalAppBytes = sb.modsBytes + sb.gameCoreBytes + sb.savesBytes + sb.cacheBytes + sb.versionsBytes + sb.otherBytes;
        sb.scannedAtMs = System.currentTimeMillis();
        sb.fromCache = false;

        Map<String, Long> byKey = new HashMap<String, Long>();
        byKey.put("mods", sb.modsBytes);
        byKey.put("saves", sb.savesBytes);
        byKey.put("config", cfgBytes);
        byKey.put("game", sb.gameCoreBytes);
        byKey.put("versions", sb.versionsBytes);
        byKey.put("modpacks", packsBytes);
        byKey.put("texbak", texBakBytes);
        byKey.put("cache", texCacheBytes);
        byKey.put("logs", logsBytes);
        byKey.put("root", sb.totalAppBytes);
        sb.shortcuts.addAll(buildShortcutList(c, byKey));

        saveStorageCache(c, sb);
        return sb;
    }

    private static long dirSizeExcluding(File dir, File excludeDir)
    {
        if (dir == null || !dir.exists()) return 0L;
        if (excludeDir != null && dir.equals(excludeDir)) return 0L;
        if (dir.isFile()) return dir.length();
        File[] ch = dir.listFiles();
        if (ch == null) return 0L;
        long total = 0L;
        for (File f : ch)
        {
            if (excludeDir != null && f.equals(excludeDir)) continue;
            total += f.isDirectory() ? dirSizeExcluding(f, excludeDir) : f.length();
        }
        return total;
    }

    // ---- Disk-Cached Mod Inspector Index v2 (Zero Rescan on Reopen!) ----

    static String normalizePkgId(String id)
    {
        if (id == null) return "";
        String s = id.trim().toLowerCase(Locale.US);
        if (s.endsWith("_steam")) s = s.substring(0, s.length() - 6);
        return s;
    }

    // Run off the UI thread. Updating an existing stamp need not change the mod folder mtime.
    static Map<String, Boolean> readPrepStates(Context c)
    {
        Map<String, Boolean> out = new HashMap<String, Boolean>();
        File[] folders = modsDir(c).listFiles();
        if (folders != null) for (File dir : folders)
        {
            if (dir.getName().startsWith(".")) continue;
            out.put(dir.getAbsolutePath(), ModPrepStatus.verified(dir,readUtf8(new File(dir, ".port17-prepared"))));
        }
        return out;
    }

    static void invalidateModIndexCache(Context c)
    {
        try
        {
            File f = modsIndexCacheFile(c);
            if (f != null && f.isFile()) f.delete();
        }
        catch (Throwable ignored) {}
    }

    /** Fast directory fingerprint of game/Data + game/Mods so any added/removed DLC or Mod invalidates stale cache automatically. */
    static String computeModDirsFingerprint(Context c)
    {
        StringBuilder sb = new StringBuilder();
        appendDirFingerprint(sb, "D", new File(gameDir(c), "Data"), true);
        sb.append('|');
        appendDirFingerprint(sb, "M", modsDir(c), false);
        return sb.toString();
    }

    private static void appendDirFingerprint(StringBuilder sb, String tag, File root, boolean requireAbout)
    {
        List<String> entries = new ArrayList<String>();
        File[] ch = (root != null && root.isDirectory()) ? root.listFiles() : null;
        if (ch != null)
        {
            for (File d : ch)
            {
                if (!d.isDirectory() || d.getName().startsWith(".")) continue;
                if (requireAbout && findAboutXml(d) == null) continue;
                entries.add(d.getName() + "@" + d.lastModified());
            }
        }
        Collections.sort(entries);
        long h = 1125899906842597L;
        for (int i = 0; i < entries.size(); i++)
        {
            String s = entries.get(i);
            for (int j = 0; j < s.length(); j++) h = h * 31L + s.charAt(j);
            h = h * 31L + ';';
        }
        sb.append(tag).append(':').append(entries.size()).append(':').append(Long.toHexString(h));
    }

    static List<ModInspectItem> loadModIndexCache(Context c)
    {
        return loadModIndexCache(c, null);
    }

    static List<ModInspectItem> loadModIndexCache(Context c, String knownLiveFp)
    {
        File cacheFile = modsIndexCacheFile(c);
        if (!cacheFile.isFile()) return null;
        try
        {
            String raw = readUtf8(cacheFile);
            if (raw.isEmpty()) return null;
            JSONObject root = new JSONObject(raw);
            // Schema 8 adds dependency display names and validated Workshop IDs.
            if (root.optInt("schema", 1) != 8) return null;
            String savedFp = root.optString("fp", "");
            String liveFp = (knownLiveFp != null && !knownLiveFp.isEmpty()) ? knownLiveFp : computeModDirsFingerprint(c);
            if (savedFp.isEmpty() || !savedFp.equals(liveFp)) return null;
            JSONArray arr = root.optJSONArray("mods");
            if (arr == null) return null;
            List<ModInspectItem> out = new ArrayList<ModInspectItem>(arr.length());
            for (int i = 0; i < arr.length(); i++)
            {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                ModInspectItem m = new ModInspectItem();
                m.folderName = o.optString("fn", "");
                m.absPath = o.optString("p", "");
                m.name = o.optString("n", m.folderName);
                m.packageId = o.optString("id", "");
                m.author = o.optString("au", "");
                m.supportedVersions = o.optString("v", "");
                m.dllCount = o.optInt("dll", 0);
                File cachedRoot=new File(m.absPath);
                m.preppedV16 = !m.absPath.isEmpty() && ModPrepStatus.verified(cachedRoot,readUtf8(new File(cachedRoot,".port17-prepared")));
                m.hasCnFolder = o.optBoolean("cn", false);
                m.aiFileCount = o.optInt("ai", 0);
                m.lastModified = o.optLong("lm", 0L);
                m.isOfficial = o.optBoolean("off", false);
                m.steamId = o.optString("sid", "0");
                readJsonStrArray(o.optJSONArray("deps"), m.dependencies);
                ModWorkshop.decode(o.optJSONArray("hints"), m.dependencyHints);
                readJsonStrArray(o.optJSONArray("la"), m.loadAfter);
                readJsonStrArray(o.optJSONArray("lb"), m.loadBefore);
                readJsonStrArray(o.optJSONArray("fla"), m.forceLoadAfter);
                readJsonStrArray(o.optJSONArray("flb"), m.forceLoadBefore);
                readJsonStrArray(o.optJSONArray("inc"), m.incompatibleWith);
                JSONObject da = o.optJSONObject("da");
                if (da != null)
                {
                    Iterator<String> it = da.keys();
                    while (it.hasNext())
                    {
                        String k = it.next();
                        List<String> alts = new ArrayList<String>();
                        readJsonStrArray(da.optJSONArray(k), alts);
                        if (!alts.isEmpty()) m.depAlternatives.put(k, alts);
                    }
                }
                out.add(m);
            }
            overlayLiveActiveOrder(c, out);
            return out;
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    private static void readJsonStrArray(JSONArray a, List<String> dst)
    {
        if (a == null) return;
        for (int i = 0; i < a.length(); i++)
        {
            String s = a.optString(i, "");
            if (!s.isEmpty()) dst.add(s);
        }
    }

    static List<ModInspectItem> buildAndCacheModIndex(Context c)
    {
        List<ModInspectItem> out = new ArrayList<ModInspectItem>();
        File[] dataFolders = new File(gameDir(c), "Data").listFiles();
        if (dataFolders != null)
        {
            for (File dir : dataFolders)
            {
                if (!dir.isDirectory() || dir.getName().startsWith(".")) continue;
                if (findAboutXml(dir) == null) continue;
                ModInspectItem item = inspectSingleModFolder(dir, true);
                if (item != null) out.add(item);
            }
        }
        File[] folders = modsDir(c).listFiles();
        if (folders != null)
        {
            for (File dir : folders)
            {
                if (!dir.isDirectory() || dir.getName().startsWith(".")) continue;
                ModInspectItem item = inspectSingleModFolder(dir, false);
                if (item != null) out.add(item);
            }
        }
        overlayLiveActiveOrder(c, out);
        saveModIndexCache(c, out);
        return out;
    }

    private static ModInspectItem inspectSingleModFolder(File dir, boolean isOfficial)
    {
        ModInspectItem item = new ModInspectItem();
        item.folderName = dir.getName();
        item.absPath = dir.getAbsolutePath();
        item.name = dir.getName();
        item.packageId = "";
        item.author = "";
        item.supportedVersions = "";
        item.lastModified = dir.lastModified();
        item.isOfficial = isOfficial;

        File about = findAboutXml(dir);
        if (about != null)
        {
            String raw = readUtf8(about);
            if (!raw.isEmpty())
            {
                if (raw.charAt(0) == '\uFEFF') raw = raw.substring(1);
                List<String> versions = new ArrayList<String>();
                List<String> depsFallback16 = new ArrayList<String>();
                List<String> laFallback16 = new ArrayList<String>();
                List<String> lbFallback16 = new ArrayList<String>();
                List<String> incFallback16 = new ArrayList<String>();
                Map<String, List<String>> depAltsFallback16 = new LinkedHashMap<String, List<String>>();
                Map<String, ModWorkshop.Target> hintsFallback16 = new LinkedHashMap<>();
                boolean hasDeps17 = false, hasLa17 = false, hasLb17 = false, hasInc17 = false;
                String curDepPkg = "", curDepName = "", curDepLink = "";
                List<String> curDepAlts = new ArrayList<String>();

                try
                {
                    XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
                    p.setInput(new StringReader(raw));
                    int depth = 0;
                    String[] stack = new String[20];
                    StringBuilder txt = new StringBuilder();
                    int ev = p.getEventType();
                    while (ev != XmlPullParser.END_DOCUMENT)
                    {
                        if (ev == XmlPullParser.START_TAG)
                        {
                            depth++;
                            if (depth < stack.length)
                            {
                                String nm = p.getName();
                                stack[depth] = nm != null ? nm.toLowerCase(Locale.US) : "";
                            }
                            if ((depth == 3 && "moddependencies".equals(stack[2]) && "li".equals(stack[3]))
                                || (depth == 4 && "moddependenciesbyversion".equals(stack[2]) && "li".equals(stack[4])))
                            {
                                curDepPkg = curDepName = curDepLink = "";
                                curDepAlts.clear();
                            }
                            txt.setLength(0);
                        }
                        else if (ev == XmlPullParser.TEXT)
                        {
                            if (p.getText() != null) txt.append(p.getText());
                        }
                        else if (ev == XmlPullParser.END_TAG)
                        {
                            String cur = (depth >= 0 && depth < stack.length) ? stack[depth] : "";
                            String s2 = (depth >= 2 && stack[2] != null) ? stack[2] : "";
                            String s3 = (depth >= 3 && stack[3] != null) ? stack[3] : "";
                            String s4 = (depth >= 4 && stack[4] != null) ? stack[4] : "";
                            String s5 = (depth >= 5 && stack[5] != null) ? stack[5] : "";
                            String val = txt.toString().trim();

                            if (depth == 2)
                            {
                                if ("packageid".equals(cur) && !val.isEmpty()) item.packageId = val;
                                else if ("name".equals(cur) && !val.isEmpty()) item.name = val;
                                else if ("author".equals(cur) && !val.isEmpty()) item.author = val;
                                else if ("steamworkshopurl".equals(cur)) item.steamId = WorkshopCatalog.itemId(val);
                            }
                            else if (depth == 3 && "supportedversions".equals(s2) && "li".equals(cur) && !val.isEmpty())
                            {
                                versions.add(val);
                            }
                            else if ("moddependencies".equals(s2) || "moddependenciesbyversion".equals(s2))
                            {
                                boolean byVersion = "moddependenciesbyversion".equals(s2);
                                int liDepth = byVersion ? 4 : 3;
                                if (depth == liDepth + 1 && "packageid".equals(cur)) curDepPkg = normalizePkgId(val);
                                else if (depth == liDepth + 1 && "displayname".equals(cur)) curDepName = val;
                                else if (depth == liDepth + 1 && "steamworkshopurl".equals(cur)) curDepLink = val;
                                else if (depth == liDepth + 2 && "alternativepackageids".equals(byVersion ? s5 : s4) && "li".equals(cur))
                                    addUniqueNormId(curDepAlts, val);
                                else if (depth == liDepth && "li".equals(cur))
                                {
                                    String pkg = !curDepPkg.isEmpty() ? curDepPkg : normalizePkgId(val);
                                    boolean fallback = byVersion && "v1.6".equals(s3);
                                    if (!pkg.isEmpty() && (!byVersion || fallback || "v1.7".equals(s3)))
                                    {
                                        if (byVersion && !fallback) hasDeps17 = true;
                                        addUniqueNormId(fallback ? depsFallback16 : item.dependencies, pkg);
                                        if (!curDepAlts.isEmpty()) addDepAlternatives(fallback ? depAltsFallback16 : item.depAlternatives, pkg, curDepAlts);
                                        if (!curDepName.isEmpty() || !curDepLink.isEmpty())
                                            ModWorkshop.merge(fallback ? hintsFallback16 : item.dependencyHints,
                                                new ModWorkshop.Target(pkg, curDepName, curDepLink));
                                    }
                                    curDepPkg = curDepName = curDepLink = "";
                                    curDepAlts.clear();
                                }
                            }
                            else if ("loadafter".equals(s2) && depth == 3 && "li".equals(cur))
                            {
                                addUniqueNormId(item.loadAfter, val);
                            }
                            else if ("forceloadafter".equals(s2) && depth == 3 && "li".equals(cur))
                            {
                                addUniqueNormId(item.forceLoadAfter, val);
                            }
                            else if ("loadafterbyversion".equals(s2) && depth == 4 && "li".equals(cur))
                            {
                                if ("v1.7".equals(s3)) { hasLa17 = true; addUniqueNormId(item.loadAfter, val); }
                                else if ("v1.6".equals(s3)) addUniqueNormId(laFallback16, val);
                            }
                            else if ("loadbefore".equals(s2) && depth == 3 && "li".equals(cur))
                            {
                                addUniqueNormId(item.loadBefore, val);
                            }
                            else if ("forceloadbefore".equals(s2) && depth == 3 && "li".equals(cur))
                            {
                                addUniqueNormId(item.forceLoadBefore, val);
                            }
                            else if ("loadbeforebyversion".equals(s2) && depth == 4 && "li".equals(cur))
                            {
                                if ("v1.7".equals(s3)) { hasLb17 = true; addUniqueNormId(item.loadBefore, val); }
                                else if ("v1.6".equals(s3)) addUniqueNormId(lbFallback16, val);
                            }
                            else if ("incompatiblewith".equals(s2) && depth == 3 && "li".equals(cur))
                            {
                                addUniqueNormId(item.incompatibleWith, val);
                            }
                            else if ("incompatiblewithbyversion".equals(s2) && depth == 4 && "li".equals(cur))
                            {
                                if ("v1.7".equals(s3)) { hasInc17 = true; addUniqueNormId(item.incompatibleWith, val); }
                                else if ("v1.6".equals(s3)) addUniqueNormId(incFallback16, val);
                            }
                            txt.setLength(0);
                            depth--;
                        }
                        ev = p.next();
                    }
                }
                catch (Throwable ignored) {}

                if (!hasDeps17)
                {
                    for (String x : depsFallback16) addUniqueNormId(item.dependencies, x);
                    for (ModWorkshop.Target hint : hintsFallback16.values()) ModWorkshop.merge(item.dependencyHints, hint);
                    for (Map.Entry<String, List<String>> e : depAltsFallback16.entrySet())
                    {
                        addDepAlternatives(item.depAlternatives, e.getKey(), e.getValue());
                    }
                }
                if (!hasLa17) for (String x : laFallback16) addUniqueNormId(item.loadAfter, x);
                if (!hasLb17) for (String x : lbFallback16) addUniqueNormId(item.loadBefore, x);
                if (!hasInc17) for (String x : incFallback16) addUniqueNormId(item.incompatibleWith, x);

                // Regex fallback ONLY if XML was malformed (strips dependency blocks first)
                if (item.packageId.isEmpty() || item.name.equals(dir.getName()))
                {
                    String stripped = raw.replaceAll("(?is)<modDependencies.*?</modDependencies>", "")
                                         .replaceAll("(?is)<modDependenciesByVersion.*?</modDependenciesByVersion>", "");
                    if (item.packageId.isEmpty())
                    {
                        String pid = extractXmlTagFallback(stripped, "packageId");
                        if (pid != null) item.packageId = unescapeXmlBasic(pid);
                    }
                    if (item.name.equals(dir.getName()))
                    {
                        String nm = extractXmlTagFallback(stripped, "name");
                        if (nm != null && !nm.isEmpty()) item.name = unescapeXmlBasic(nm);
                    }
                    if (item.author.isEmpty())
                    {
                        String au = extractXmlTagFallback(stripped, "author");
                        if (au != null) item.author = unescapeXmlBasic(au);
                    }
                }
                if (!versions.isEmpty())
                {
                    StringBuilder sb = new StringBuilder();
                    int start = Math.max(0, versions.size() - 3);
                    for (int i = start; i < versions.size(); i++)
                    {
                        if (sb.length() > 0) sb.append("/");
                        sb.append(versions.get(i));
                    }
                    item.supportedVersions = sb.toString();
                }
                else
                {
                    item.supportedVersions = extractSupportedVersionsSummary(raw);
                }
            }
        }
        if (isOfficial)
        {
            if (item.packageId.isEmpty())
            {
                String fnLow = dir.getName().toLowerCase(Locale.US);
                item.packageId = "core".equals(fnLow) ? "ludeon.rimworld" : ("ludeon.rimworld." + fnLow);
            }
            if (item.author.isEmpty()) item.author = "Ludeon Studios";
            if (item.supportedVersions.isEmpty()) item.supportedVersions = "1.7";
            String osid = officialSteamIdForPkg(normalizePkgId(item.packageId));
            item.steamId = osid != null ? osid : "0";
        }
        else
        {
            String published = readModSteamId(dir);
            if (!"0".equals(published) || item.steamId.isEmpty()) item.steamId = published;
        }
        File stamp = new File(dir, ".port17-prepared");
        if (stamp.isFile())
        {
            String st = readUtf8(stamp).trim();
            item.preppedV16 = ModPrepStatus.verified(dir,st);
        }
        item.dllCount = isOfficial ? 0 : countDlls(dir, 0);
        item.hasCnFolder = hasChineseFolder(dir);
        item.aiFileCount = isOfficial ? 0 : countAiFilesQuick(dir);
        return item;
    }

    private static void addDepAlternatives(Map<String, List<String>> dst, String depPkg, List<String> alts)
    {
        if (depPkg == null || depPkg.isEmpty() || alts == null || alts.isEmpty()) return;
        List<String> list = dst.get(depPkg);
        if (list == null)
        {
            list = new ArrayList<String>();
            dst.put(depPkg, list);
        }
        for (String a : alts) addUniqueNormId(list, a);
    }

    private static String readModSteamId(File dir)
    {
        String[] rels = {
            "About/PublishedFileId.txt", "about/PublishedFileId.txt",
            "About/publishedfileid.txt", "about/publishedfileid.txt"
        };
        for (String r : rels)
        {
            File f = new File(dir, r);
            if (f.isFile())
            {
                String txt = readUtf8(f).trim();
                if (isAllDigits(txt) && txt.length() >= 7) return txt;
            }
        }
        String fn = dir.getName();
        int sp = fn.indexOf(' ');
        String head = sp > 0 ? fn.substring(0, sp) : fn;
        if (isAllDigits(head) && head.length() >= 7) return head;
        return "0";
    }

    private static boolean isAllDigits(String s)
    {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++)
        {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private static void addUniqueNormId(List<String> list, String rawId)
    {
        String n = normalizePkgId(rawId);
        if (!n.isEmpty() && !n.contains(" ") && !list.contains(n)) list.add(n);
    }

    private static String unescapeXmlBasic(String s)
    {
        if (s == null) return "";
        return s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'");
    }

    private static String extractSupportedVersionsSummary(String raw)
    {
        try
        {
            int s = raw.indexOf("<supportedVersions>");
            int e = raw.indexOf("</supportedVersions>");
            if (s >= 0 && e > s)
            {
                String block = raw.substring(s, e);
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("<li>\\s*([^<]+?)\\s*</li>", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(block);
                List<String> vs = new ArrayList<String>();
                while (m.find()) vs.add(m.group(1).trim());
                if (!vs.isEmpty())
                {
                    StringBuilder sb = new StringBuilder();
                    int start = Math.max(0, vs.size() - 3);
                    for (int i = start; i < vs.size(); i++)
                    {
                        if (sb.length() > 0) sb.append("/");
                        sb.append(vs.get(i));
                    }
                    return sb.toString();
                }
            }
        }
        catch (Throwable ignored) {}
        return "";
    }

    private static int countAiFilesQuick(File modDir)
    {
        int n = 0;
        String[] rels = {
            "Languages/ChineseSimplified/Keyed",
            "Languages/ChineseSimplified/DefInjected"
        };
        for (String r : rels)
        {
            File d = new File(modDir, r);
            if (d.isDirectory()) n += countAiFiles(d);
        }
        return n;
    }

    static void overlayLiveActiveOrder(Context c, List<ModInspectItem> items)
    {
        List<String> active = readActiveModIds(modsConfigFile(c));
        Map<String, Integer> orderMap = new HashMap<String, Integer>();
        for (int i = 0; i < active.size(); i++)
        {
            String id = active.get(i);
            if (!orderMap.containsKey(id)) orderMap.put(id, i + 1);
            if (id.endsWith("_steam"))
            {
                String base = id.substring(0, id.length() - 6);
                if (!orderMap.containsKey(base)) orderMap.put(base, i + 1);
            }
            else
            {
                String st = id + "_steam";
                if (!orderMap.containsKey(st)) orderMap.put(st, i + 1);
            }
        }
        for (ModInspectItem m : items)
        {
            String key = m.packageId != null ? m.packageId.toLowerCase(Locale.US) : "";
            Integer ord = !key.isEmpty() ? orderMap.get(key) : null;
            if (ord != null)
            {
                m.active = true;
                m.loadOrder = ord;
            }
            else
            {
                m.active = false;
                m.loadOrder = -1;
            }
        }
        Collections.sort(items, new Comparator<ModInspectItem>()
        {
            @Override public int compare(ModInspectItem a, ModInspectItem b)
            {
                if (a.active != b.active) return a.active ? -1 : 1;
                if (a.active) return Integer.compare(a.loadOrder, b.loadOrder);
                return a.name.compareToIgnoreCase(b.name);
            }
        });
    }

    private static void saveModIndexCache(Context c, List<ModInspectItem> items)
    {
        try
        {
            JSONArray arr = new JSONArray();
            for (ModInspectItem m : items)
            {
                JSONObject o = new JSONObject();
                o.put("fn", m.folderName);
                o.put("p", m.absPath);
                o.put("n", m.name);
                o.put("id", m.packageId);
                o.put("au", m.author);
                o.put("v", m.supportedVersions);
                o.put("dll", m.dllCount);
                o.put("v16", m.preppedV16);
                o.put("cn", m.hasCnFolder);
                o.put("ai", m.aiFileCount);
                o.put("lm", m.lastModified);
                if (m.isOfficial) o.put("off", true);
                if (m.steamId != null && !"0".equals(m.steamId) && !m.steamId.isEmpty()) o.put("sid", m.steamId);
                if (!m.dependencies.isEmpty()) o.put("deps", new JSONArray(m.dependencies));
                if (!m.dependencyHints.isEmpty()) o.put("hints", ModWorkshop.encode(m.dependencyHints));
                if (!m.loadAfter.isEmpty()) o.put("la", new JSONArray(m.loadAfter));
                if (!m.loadBefore.isEmpty()) o.put("lb", new JSONArray(m.loadBefore));
                if (!m.forceLoadAfter.isEmpty()) o.put("fla", new JSONArray(m.forceLoadAfter));
                if (!m.forceLoadBefore.isEmpty()) o.put("flb", new JSONArray(m.forceLoadBefore));
                if (!m.incompatibleWith.isEmpty()) o.put("inc", new JSONArray(m.incompatibleWith));
                if (!m.depAlternatives.isEmpty())
                {
                    JSONObject da = new JSONObject();
                    for (Map.Entry<String, List<String>> e : m.depAlternatives.entrySet())
                    {
                        da.put(e.getKey(), new JSONArray(e.getValue()));
                    }
                    o.put("da", da);
                }
                arr.put(o);
            }
            JSONObject root = new JSONObject();
            root.put("schema", 8);
            root.put("fp", computeModDirsFingerprint(c));
            root.put("updatedAt", System.currentTimeMillis());
            root.put("mods", arr);
            writeUtf8Atomic(modsIndexCacheFile(c), root.toString());
        }
        catch (Throwable ignored) {}
    }

    static final class ModDetailInfo
    {
        File previewFile;
        String description = "";
        final List<String> dependencies = new ArrayList<String>();
        final List<String> loadAfter = new ArrayList<String>();
        final List<String> loadBefore = new ArrayList<String>();
        final List<String> incompatibleWith = new ArrayList<String>();
    }

    static boolean modSupports17(ModInspectItem m)
    {
        if (m == null || m.supportedVersions == null || m.supportedVersions.trim().isEmpty()) return true;
        return m.supportedVersions.contains("1.7");
    }

    static File findModPreviewImage(File modDir)
    {
        if (modDir == null || !modDir.isDirectory()) return null;
        String[] rels = {
            "About/Preview.png", "About/preview.png",
            "about/Preview.png", "about/preview.png",
            "About/Preview.jpg", "About/preview.jpg"
        };
        for (String r : rels)
        {
            File f = new File(modDir, r);
            if (f.isFile() && f.length() > 0L) return f;
        }
        return null;
    }

    static ModDetailInfo readModDetail(ModInspectItem m, Map<String, ModInspectItem> local, List<String> order)
    {
        ModDetailInfo info = new ModDetailInfo();
        File modDir = new File(m.absPath);
        info.previewFile = findModPreviewImage(modDir);
        // Use the same version selection and alternatives as the order checker and the search buttons.
        Set<String> enabled = new HashSet<>();
        if (order != null) for (String id : order) enabled.add(normalizePkgId(id));
        else for (Map.Entry<String, ModInspectItem> entry : local.entrySet())
            if (entry.getValue().active) enabled.add(entry.getKey());
        for (String dep : m.dependencies)
            info.dependencies.add(ModWorkshop.dependencyLabel(m, dep, local, enabled));
        info.loadAfter.addAll(m.loadAfter);
        info.loadBefore.addAll(m.loadBefore);
        info.incompatibleWith.addAll(m.incompatibleWith);
        File about = findAboutXml(modDir);
        if (about == null) return info;
        String raw = readUtf8(about);
        if (raw.isEmpty()) return info;
        if (raw.charAt(0) == '\uFEFF') raw = raw.substring(1);
        try
        {
            XmlPullParser parser = XmlPullParserFactory.newInstance().newPullParser();
            parser.setInput(new StringReader(raw));
            while (parser.next() != XmlPullParser.END_DOCUMENT)
            {
                if (parser.getEventType() == XmlPullParser.START_TAG && parser.getDepth() == 2
                    && "description".equalsIgnoreCase(parser.getName()))
                {
                    String d = parser.nextText().replaceAll("<[^>]+>", "").trim();
                    info.description = d.length() > 900 ? d.substring(0, 900) + "…" : d;
                    break;
                }
            }
        }
        catch (Exception ignored) {}
        if (info.description.isEmpty()) info.description = readModDescription(modDir);
        return info;
    }

    static String readModDescription(File modDir)
    {
        File about = findAboutXml(modDir);
        if (about == null) return "";
        String raw = readUtf8(about);
        if (raw.isEmpty()) return "";
        String desc = extractXmlTagFallback(raw, "description");
        if (desc == null) return "";
        // Strip RimWorld color/size tags lightly for clean reading
        desc = desc.replaceAll("<[^>]+>", "").trim();
        if (desc.length() > 600) desc = desc.substring(0, 600) + "…";
        return desc;
    }

    // ---- Unified Backup Overview & Quick File Inspector (<15ms!) ----

    static BackupOverview collectBackupOverview(Context c, List<ModInspectItem> cachedMods)
    {
        BackupOverview ov = new BackupOverview();
        List<SaveFileInfo> allSaves = listSaves(c);
        for (SaveFileInfo sf : allSaves)
        {
            String low = sf.name.toLowerCase(Locale.US);
            if (low.contains("备份") || low.contains("backup") || low.contains(".orig.") || low.endsWith(".old") || low.contains("导入"))
            {
                ov.saveBackups.add(sf);
            }
            else
            {
                ov.activeSaves.add(sf);
            }
        }
        ov.modpacks.addAll(listModpacks(c));
        for (GameVersionInfo v : listGameVersions(c))
        {
            if (!v.active) ov.archivedVersions.add(v);
        }
        ov.texBackupDir = texBackupDir(c);
        List<File> texFiles = new ArrayList<File>();
        collectFiles(ov.texBackupDir, texFiles);
        ov.texBackupCount = texFiles.size();
        long tb = 0L;
        for (File f : texFiles) tb += f.length();
        ov.texBackupBytes = tb;

        if (cachedMods != null)
        {
            for (ModInspectItem m : cachedMods)
            {
                if (m.aiFileCount > 0)
                {
                    ov.aiTranslatedModCount++;
                    ov.aiXmlFileCount += m.aiFileCount;
                }
            }
        }
        return ov;
    }

    static List<QuickFileItem> listQuickInspectFiles(Context c)
    {
        List<QuickFileItem> out = new ArrayList<QuickFileItem>();
        File ext = extDir(c);
        File rw = rwUserDir(c);
        addQuickFile(out, "ModsConfig.xml", "当前启用的全部模组顺序清单", modsConfigFile(c), false);
        addQuickFile(out, "mobile.txt", "Port17 移动端显示、触控与贴图设置", mobileTxtFile(c), false);
        addQuickFile(out, "runtime.env", "CoreCLR 启动环境变量（极速/均衡/省内存）", runtimeEnvFile(c), false);
        addQuickFile(out, "引擎自检", "上次进入主菜单的运行参数",new File(ext,"logs/engine_audit.txt"),false);
        addQuickFile(out, "watch.txt", "每次启动进主菜单耗时与内存曲线", new File(ext, "logs/watch.txt"), true);
        addQuickFile(out, "Player.log", "Unity / 游戏主运行与红字堆栈日志（末尾 64 KB）", new File(rw, "Logs/Player.log"), true);
        addQuickFile(out, "Port17.log", "Port17 补丁与预编译运行日志（末尾 64 KB）", new File(rw, "Logs/Port17.log"), true);
        addQuickFile(out, "import.txt", "游戏本体导入与后台生命周期轨迹", new File(ext, "logs/import.txt"), true);
        return out;
    }

    private static void addQuickFile(List<QuickFileItem> out, String title, String desc, File f, boolean tail)
    {
        QuickFileItem q = new QuickFileItem();
        q.title = title;
        q.desc = desc;
        q.file = f;
        q.tailPreview = tail;
        out.add(q);
    }

    static boolean isPreviewableImageFile(File f)
    {
        if (f == null || !f.isFile() || f.length() > (16L << 20)) return false;
        String low = f.getName().toLowerCase(Locale.US);
        return low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".webp");
    }

    static String readTailPreviewText(File f, int maxBytes)
    {
        try
        {
            long len = f.length();
            if (len <= maxBytes) return readPreviewText(f, maxBytes);
            InputStream in = new FileInputStream(f);
            try
            {
                long skip = len - maxBytes;
                in.skip(skip);
                byte[] buf = new byte[maxBytes];
                int off = 0;
                while (off < maxBytes)
                {
                    int n = in.read(buf, off, maxBytes - off);
                    if (n <= 0) break;
                    off += n;
                }
                String s = new String(buf, 0, off, "UTF-8");
                int nl = s.indexOf('\n');
                if (nl > 0 && nl < 200) s = s.substring(nl + 1);
                return "…（已略去前 " + formatBytes(skip) + "，以下为最新末尾 " + (maxBytes / 1024) + " KB）\n\n" + s;
            }
            finally { in.close(); }
        }
        catch (Throwable e)
        {
            return "无法读取文件：" + e.getMessage();
        }
    }

    private static void addShortcut(List<DirShortcut> list, Context c, String key, String title, String desc, File dir, long bytes)
    {
        DirShortcut s = new DirShortcut();
        s.key = key;
        s.title = title;
        s.desc = desc;
        s.dir = dir;
        s.bytes = bytes;
        File[] ch = dir.isDirectory() ? dir.listFiles() : null;
        s.itemCount = ch != null ? ch.length : 0;
        s.canOpenSystemFiles = FilesProvider.folderIntent(c, dir) != null;
        list.add(s);
    }

    static List<FileEntry> listDirectoryEntries(File dir, String filterQuery)
    {
        return listDirectoryEntries(dir, filterQuery, true);
    }

    /**
     * Lists directory entries. Passing countChildren=false avoids N expensive FUSE dir.list() calls
     * on folders like game/Mods with 500+ mod subdirectories (childCount is set to -1).
     */
    static List<FileEntry> listDirectoryEntries(File dir, String filterQuery, boolean countChildren)
    {
        List<FileEntry> out = new ArrayList<FileEntry>();
        if (dir == null || !dir.isDirectory()) return out;
        File[] list = dir.listFiles();
        if (list == null) return out;
        String q = filterQuery != null ? filterQuery.trim().toLowerCase(Locale.US) : "";
        for (File f : list)
        {
            String name = f.getName();
            if (!q.isEmpty() && !name.toLowerCase(Locale.US).contains(q)) continue;
            FileEntry e = new FileEntry();
            e.file = f;
            e.name = name;
            e.isDir = f.isDirectory();
            e.lastModified = f.lastModified();
            if (e.isDir)
            {
                if (countChildren)
                {
                    String[] ch = f.list();
                    e.childCount = ch != null ? ch.length : 0;
                }
                else
                {
                    e.childCount = -1;
                }
                e.extTag = "DIR";
            }
            else
            {
                e.sizeBytes = f.length();
                int dot = name.lastIndexOf('.');
                String ext = (dot > 0 && dot + 1 < name.length()) ? name.substring(dot + 1).toUpperCase(Locale.US) : "FILE";
                if (ext.length() > 5) ext = ext.substring(0, 5);
                e.extTag = ext;
            }
            out.add(e);
        }
        Collections.sort(out, new Comparator<FileEntry>()
        {
            @Override public int compare(FileEntry a, FileEntry b)
            {
                if (a.isDir != b.isDir) return a.isDir ? -1 : 1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    static boolean isPreviewableTextFile(File f)
    {
        if (f == null || !f.isFile() || f.length() > (512L << 10)) return false;
        String low = f.getName().toLowerCase(Locale.US);
        return low.endsWith(".xml") || low.endsWith(".txt") || low.endsWith(".log")
            || low.endsWith(".env") || low.endsWith(".json") || low.endsWith(".rml")
            || low.endsWith(".cfg") || low.endsWith(".ini") || low.endsWith(".md")
            || low.startsWith(".port17");
    }

    static String readPreviewText(File f, int maxBytes)
    {
        try
        {
            long len = f.length();
            InputStream in = new FileInputStream(f);
            try
            {
                int toRead = (int) Math.min(len, maxBytes);
                byte[] buf = new byte[toRead];
                int off = 0;
                while (off < toRead)
                {
                    int n = in.read(buf, off, toRead - off);
                    if (n <= 0) break;
                    off += n;
                }
                String s = new String(buf, 0, off, "UTF-8");
                if (len > maxBytes) s += "\n\n…（文件共 " + formatBytes(len) + "，仅预览前 " + (maxBytes / 1024) + " KB）";
                return s;
            }
            finally { in.close(); }
        }
        catch (Throwable e)
        {
            return "无法读取文件：" + e.getMessage();
        }
    }

    static String displayCompactPath(Context c, File f)
    {
        if (f == null) return "";
        String p = f.getPath();
        int idx = p.indexOf("/Android/data/");
        return idx >= 0 ? p.substring(idx + 1) : p;
    }

    private static void addModBackupAndExportShortcuts(List<DirShortcut> list, Context c)
    {
        File bakDir = fileBackupsDir(c);
        List<File> baks = listFileBackupZips(c);
        long bakBytes = 0L;
        for (File f : baks) bakBytes += Math.max(0L, f.length());
        DirShortcut sBak = new DirShortcut();
        sBak.key = "mod_backups";
        sBak.title = "备份模组";
        sBak.desc = "模组与文件 ZIP 备份档案";
        sBak.dir = bakDir;
        sBak.bytes = bakBytes;
        sBak.itemCount = baks.size();
        sBak.canOpenSystemFiles = FilesProvider.folderIntent(c, bakDir) != null;
        list.add(sBak);

        File expDir = modExportsDir(c);
        List<ExportedZipInfo> exps = listExportedModZips(c);
        long expBytes = 0L;
        for (ExportedZipInfo ez : exps) expBytes += Math.max(0L, ez.sizeBytes);
        DirShortcut sExp = new DirShortcut();
        sExp.key = "mod_exports";
        sExp.title = "模组 ZIP 导出";
        sExp.desc = "Download/Port17 导出的模组包";
        sExp.dir = expDir;
        sExp.bytes = expBytes;
        sExp.itemCount = exps.size();
        sExp.canOpenSystemFiles = true;
        list.add(sExp);
    }

    static void refreshBackupExportShortcutsInCache(Context c, StorageBreakdown sb)
    {
        if (sb == null) return;
        List<File> baks = listFileBackupZips(c);
        long bakBytes = 0L;
        for (File f : baks) bakBytes += Math.max(0L, f.length());
        List<ExportedZipInfo> exps = listExportedModZips(c);
        long expBytes = 0L;
        for (ExportedZipInfo ez : exps) expBytes += Math.max(0L, ez.sizeBytes);
        for (DirShortcut s : sb.shortcuts)
        {
            if ("mod_backups".equals(s.key))
            {
                s.itemCount = baks.size();
                s.bytes = bakBytes;
            }
            else if ("mod_exports".equals(s.key))
            {
                s.itemCount = exps.size();
                s.bytes = expBytes;
            }
        }
        saveStorageCache(c, sb);
    }

    static File fileBackupsDir(Context c)
    {
        return new File(new File(extDir(c), "backups"), "files");
    }

    static File modExportsDir(Context c)
    {
        return new File(extDir(c), "exports");
    }

    static boolean isLogOrCrashArchiveName(String name)
    {
        if (name == null) return false;
        String low = name.toLowerCase(Locale.US);
        return low.startsWith("日志-")
            || low.startsWith("崩溃报告-")
            || low.startsWith("port17-log")
            || low.startsWith("crash-");
    }

    private static void cleanStalePartFiles(File dir)
    {
        if (dir == null || !dir.isDirectory()) return;
        File[] ch = dir.listFiles();
        if (ch == null) return;
        long cutoff = System.currentTimeMillis() - 600_000L;
        for (File f : ch)
        {
            if (f != null && f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".part") && f.lastModified() < cutoff)
            {
                f.delete();
            }
        }
    }

    static List<File> listFileBackupZips(Context c)
    {
        List<File> out = new ArrayList<File>();
        File dir = fileBackupsDir(c);
        cleanStalePartFiles(dir);
        File[] ch = dir.isDirectory() ? dir.listFiles() : null;
        if (ch != null)
        {
            for (File f : ch)
            {
                if (f != null && f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".zip"))
                {
                    out.add(f);
                }
            }
        }
        Collections.sort(out, new Comparator<File>()
        {
            @Override public int compare(File a, File b)
            {
                long diff = b.lastModified() - a.lastModified();
                return diff == 0L ? a.getName().compareToIgnoreCase(b.getName()) : (diff > 0L ? 1 : -1);
            }
        });
        return out;
    }

    static List<ExportedZipInfo> listExportedModZips(Context c)
    {
        List<ExportedZipInfo> out = new ArrayList<ExportedZipInfo>();
        HashSet<String> seenNames = new HashSet<String>();
        if (Build.VERSION.SDK_INT >= 29)
        {
            Cursor cur = null;
            try
            {
                ContentResolver resolver = c.getContentResolver();
                String[] proj = new String[] {
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.DATE_MODIFIED,
                    MediaStore.MediaColumns.RELATIVE_PATH
                };
                String sel = MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?";
                String[] args = new String[] { "Download/Port17%" };
                cur = resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, proj, sel, args, null);
                if (cur != null)
                {
                    File pubDir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Port17");
                    while (cur.moveToNext())
                    {
                        long id = cur.getLong(0);
                        String name = cur.getString(1);
                        long size = cur.getLong(2);
                        long modSec = cur.getLong(3);
                        if (name == null || name.isEmpty()) continue;
                        if (!name.toLowerCase(Locale.US).endsWith(".zip")) continue;
                        if (isLogOrCrashArchiveName(name)) continue;
                        if (size <= 0L) continue;
                        ExportedZipInfo ez = new ExportedZipInfo();
                        ez.name = name;
                        ez.sizeBytes = size;
                        ez.lastModified = modSec > 0L ? (modSec * 1000L) : 0L;
                        ez.contentUri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id);
                        ez.localFile = new File(pubDir, name);
                        ez.locationLabel = "下载/Port17";
                        ez.displayPath = "Download/Port17/" + name;
                        if (seenNames.add(name.toLowerCase(Locale.US)))
                        {
                            out.add(ez);
                        }
                    }
                }
            }
            catch (Throwable ignored) {}
            finally
            {
                if (cur != null)
                {
                    try { cur.close(); } catch (Throwable ignored) {}
                }
            }
        }

        File expDir = modExportsDir(c);
        cleanStalePartFiles(expDir);
        File[] ch = expDir.isDirectory() ? expDir.listFiles() : null;
        if (ch != null)
        {
            for (File f : ch)
            {
                if (f == null || !f.isFile()) continue;
                String name = f.getName();
                if (!name.toLowerCase(Locale.US).endsWith(".zip")) continue;
                if (isLogOrCrashArchiveName(name)) continue;
                if (!seenNames.add(name.toLowerCase(Locale.US))) continue;
                ExportedZipInfo ez = new ExportedZipInfo();
                ez.name = name;
                ez.sizeBytes = f.length();
                ez.lastModified = f.lastModified();
                ez.contentUri = null;
                ez.localFile = f;
                ez.locationLabel = "应用目录/exports";
                ez.displayPath = displayCompactPath(c, f);
                out.add(ez);
            }
        }

        Collections.sort(out, new Comparator<ExportedZipInfo>()
        {
            @Override public int compare(ExportedZipInfo a, ExportedZipInfo b)
            {
                long diff = b.lastModified - a.lastModified;
                return diff == 0L ? a.name.compareToIgnoreCase(b.name) : (diff > 0L ? 1 : -1);
            }
        });
        return out;
    }

    static List<FileEntry> listExportedModZipEntries(Context c)
    {
        List<ExportedZipInfo> list = listExportedModZips(c);
        List<FileEntry> out = new ArrayList<FileEntry>(list.size());
        for (ExportedZipInfo ez : list)
        {
            FileEntry e = new FileEntry();
            e.file = ez.localFile;
            e.name = ez.name;
            e.isDir = false;
            e.sizeBytes = ez.sizeBytes;
            e.childCount = 0;
            e.lastModified = ez.lastModified;
            e.extTag = "ZIP";
            e.contentUri = ez.contentUri;
            e.displayLocation = ez.locationLabel;
            out.add(e);
        }
        return out;
    }

    static String inspectModZipSummary(Context c, File localFile, Uri contentUri, Map<String, String> folderNameMap)
    {
        InputStream raw = null;
        ZipInputStream zis = null;
        try
        {
            if (contentUri != null)
            {
                raw = c.getContentResolver().openInputStream(contentUri);
            }
            else if (localFile != null && localFile.isFile())
            {
                raw = new FileInputStream(localFile);
            }
            if (raw == null) return "无法打开该压缩包。";
            zis = new ZipInputStream(new BufferedInputStream(raw, 65536), ZipNames.RAW);
            List<String> modFolders = new ArrayList<String>();
            HashSet<String> modSet = new HashSet<String>();
            List<String> topItems = new ArrayList<String>();
            HashSet<String> topSet = new HashSet<String>();
            int totalFiles = 0;
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null)
            {
                String nm = ZipNames.decode(ze.getName()).replace('\\', '/');
                while (nm.startsWith("/")) nm = nm.substring(1);
                if (nm.isEmpty()) continue;
                int slash = nm.indexOf('/');
                String top = slash >= 0 ? nm.substring(0, slash) : nm;
                if (!top.isEmpty() && topSet.add(top) && topItems.size() < 40)
                {
                    topItems.add(top);
                }
                if (!ze.isDirectory() && !nm.endsWith("/"))
                {
                    totalFiles++;
                    String low = nm.toLowerCase(Locale.US);
                    if (low.endsWith("about/about.xml"))
                    {
                        String pref = nm.substring(0, nm.length() - "about/about.xml".length());
                        String clean = pref.endsWith("/") ? pref.substring(0, pref.length() - 1) : pref;
                        String folder = clean.isEmpty() ? "(根目录模组)" : (clean.contains("/") ? clean.substring(clean.lastIndexOf('/') + 1) : clean);
                        if (modSet.add(folder)) modFolders.add(folder);
                    }
                }
            }
            StringBuilder sb = new StringBuilder();
            if (!modFolders.isEmpty())
            {
                sb.append("识别到 ").append(modFolders.size()).append(" 个模组 · 共 ").append(totalFiles).append(" 个文件\n\n");
                sb.append("【模组列表】\n");
                for (int i = 0; i < modFolders.size(); i++)
                {
                    String fn = modFolders.get(i);
                    String human = folderNameMap != null ? folderNameMap.get(fn) : null;
                    if (human != null && !human.isEmpty() && !human.equals(fn))
                    {
                        sb.append(i + 1).append(". ").append(human).append("  (").append(fn).append(")\n");
                    }
                    else
                    {
                        sb.append(i + 1).append(". ").append(fn).append("\n");
                    }
                }
            }
            else
            {
                sb.append("未检测到 About/About.xml（可能为普通文件备份）\n");
                sb.append("共 ").append(totalFiles).append(" 个文件\n");
            }
            if (!topItems.isEmpty())
            {
                sb.append("\n【顶层目录 / 文件】\n");
                for (int i = 0; i < topItems.size(); i++)
                {
                    sb.append("• ").append(topItems.get(i)).append("\n");
                }
                if (topSet.size() > topItems.size())
                {
                    sb.append("…等其余 ").append(topSet.size() - topItems.size()).append(" 项\n");
                }
            }
            return sb.toString().trim();
        }
        catch (Throwable e)
        {
            return "解析压缩包失败：" + e.getMessage();
        }
        finally
        {
            if (zis != null) { try { zis.close(); } catch (Throwable ignored) {} }
            else if (raw != null) { try { raw.close(); } catch (Throwable ignored) {} }
        }
    }

    static ModImportResult restoreModZip(Context c, File localFile, Uri contentUri, AtomicBoolean cancel, ProgressCallback cb)
    {
        Uri uri = contentUri != null ? contentUri : (localFile != null ? Uri.fromFile(localFile) : null);
        if (uri == null) return new ModImportResult();
        return importModZips(c, Collections.singletonList(uri), cancel, cb);
    }

    static String copyBackupZipToDownloads(Context c, File backupZip)
    {
        return copyBackupZipToDownloads(c, backupZip, backupZip != null ? backupZip.getName() : null);
    }

    static String copyBackupZipToDownloads(Context c, File backupZip, String customFileName)
    {
        if (backupZip == null || !backupZip.isFile()) return null;
        String fileName = normalizeZipFileName(customFileName, backupZip.getName());
        byte[] buf = new byte[65536];
        if (Build.VERSION.SDK_INT >= 29)
        {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Port17");
            ContentResolver resolver = c.getContentResolver();
            Uri uri = null;
            try
            {
                uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri != null)
                {
                    OutputStream os = resolver.openOutputStream(uri);
                    InputStream in = new FileInputStream(backupZip);
                    if (os != null)
                    {
                        try
                        {
                            int n;
                            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                        }
                        finally
                        {
                            in.close();
                            os.close();
                        }
                        return "下载/Port17/" + fileName;
                    }
                    else
                    {
                        in.close();
                    }
                }
            }
            catch (Throwable e)
            {
                if (uri != null)
                {
                    try { resolver.delete(uri, null, null); } catch (Throwable ignored) {}
                }
            }
        }
        File expDir = modExportsDir(c);
        if (!expDir.isDirectory() && !expDir.mkdirs()) return null;
        String outName = uniqueZipNameInDir(expDir, fileName);
        File dst = new File(expDir, outName);
        File part = new File(expDir, outName + ".part");
        try
        {
            InputStream in = new FileInputStream(backupZip);
            OutputStream out = new BufferedOutputStream(new FileOutputStream(part), 65536);
            try
            {
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            finally
            {
                in.close();
                out.close();
            }
            if (dst.exists()) dst.delete();
            if (!part.renameTo(dst)) return null;
            return "应用目录/exports/" + outName;
        }
        catch (Throwable e)
        {
            part.delete();
            return null;
        }
    }

    static String copyExportZipToBackups(Context c, File localFile, Uri contentUri, String fileName)
    {
        File bakDir = fileBackupsDir(c);
        if (!bakDir.isDirectory() && !bakDir.mkdirs()) return null;
        String baseName = (fileName != null && !fileName.isEmpty()) ? sanitizeName(fileName) : (localFile != null ? localFile.getName() : "ModExport.zip");
        if (!baseName.toLowerCase(Locale.US).endsWith(".zip")) baseName += ".zip";
        String outName = uniqueZipNameInDir(bakDir, baseName);
        File dst = new File(bakDir, outName);
        File part = new File(bakDir, outName + ".part");
        InputStream in = null;
        OutputStream out = null;
        byte[] buf = new byte[65536];
        try
        {
            if (contentUri != null) in = c.getContentResolver().openInputStream(contentUri);
            else if (localFile != null && localFile.isFile()) in = new FileInputStream(localFile);
            if (in == null) return null;
            out = new BufferedOutputStream(new FileOutputStream(part), 65536);
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close(); out = null;
            in.close(); in = null;
            if (!part.renameTo(dst)) return null;
            return "应用目录/backups/files/" + outName;
        }
        catch (Throwable e)
        {
            if (out != null) { try { out.close(); } catch (Throwable ignored) {} }
            if (in != null) { try { in.close(); } catch (Throwable ignored) {} }
            part.delete();
            return null;
        }
    }

    static String normalizeZipFileName(String rawName, String fallbackStem)
    {
        String s = rawName != null ? rawName.trim() : "";
        if (s.toLowerCase(Locale.US).endsWith(".zip"))
        {
            s = s.substring(0, s.length() - 4).trim();
        }
        s = sanitizeName(s).replaceAll("^[. ]+|[. ]+$", "");
        if (s.isEmpty())
        {
            String fb = fallbackStem != null ? fallbackStem.trim() : "";
            if (fb.toLowerCase(Locale.US).endsWith(".zip")) fb = fb.substring(0, fb.length() - 4).trim();
            fb = sanitizeName(fb).replaceAll("^[. ]+|[. ]+$", "");
            s = fb.isEmpty() ? "Archive" : fb;
        }
        return s + ".zip";
    }

    static String renameExportedOrLocalZip(Context c, File localFile, Uri contentUri, String newRawName)
    {
        String fallback = localFile != null ? localFile.getName() : "Archive";
        String finalName = normalizeZipFileName(newRawName, fallback);
        if (contentUri != null)
        {
            try
            {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, finalName);
                return c.getContentResolver().update(contentUri, cv, null, null) > 0 ? finalName : null;
            }
            catch (Throwable e)
            {
                return null;
            }
        }
        if (localFile == null || !localFile.isFile()) return null;
        File parent = localFile.getParentFile();
        if (parent == null) return null;
        File dst = new File(parent, finalName);
        if (dst.equals(localFile)) return finalName;
        if (dst.exists()) return null;
        return localFile.renameTo(dst) ? finalName : null;
    }

    static File renameLocalFile(Context c, File target, String newRawName)
    {
        if (target == null || !target.exists() || isProtectedRootDir(c, target)) return null;
        String clean = sanitizeName(newRawName != null ? newRawName.trim() : "");
        if (clean.isEmpty() || clean.equals(".") || clean.equals("..") || clean.contains("/") || clean.contains("\\")) return null;
        File parent = target.getParentFile();
        if (parent == null) return null;
        File dst = new File(parent, clean);
        if (dst.equals(target)) return target;
        if (dst.exists()) return null;
        return target.renameTo(dst) ? dst : null;
    }

    private static String uniqueZipNameInDir(File dir, String name)
    {
        File probe = new File(dir, name);
        if (!probe.exists()) return name;
        String stem = name.toLowerCase(Locale.US).endsWith(".zip") ? name.substring(0, name.length() - 4) : name;
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String cand = stem + "-" + stamp + ".zip";
        int idx = 2;
        while (new File(dir, cand).exists())
        {
            cand = stem + "-" + stamp + "-" + idx + ".zip";
            idx++;
        }
        return cand;
    }

    static boolean deleteExportedOrLocalEntry(Context c, FileEntry fe)
    {
        if (fe == null) return false;
        if (fe.contentUri != null)
        {
            try
            {
                return c.getContentResolver().delete(fe.contentUri, null, null) > 0;
            }
            catch (Throwable e)
            {
                return false;
            }
        }
        if (fe.file == null) return false;
        deleteRecursive(fe.file);
        return !fe.file.exists();
    }

    static boolean deleteExportedZip(Context c, ExportedZipInfo ez)
    {
        if (ez == null) return false;
        if (ez.contentUri != null)
        {
            try
            {
                return c.getContentResolver().delete(ez.contentUri, null, null) > 0;
            }
            catch (Throwable e)
            {
                return false;
            }
        }
        if (ez.localFile == null) return false;
        deleteRecursive(ez.localFile);
        return !ez.localFile.exists();
    }

    /**
     * Streams the selected files/directories into a ZIP archive.
     * - When saveAsBackup == true, saves atomically to <ext>/backups/files/.
     * - Otherwise saves to public Download/Port17/ via MediaStore on Android 10+ (or <ext>/exports/ fallback).
     * Returns a display path on success, or null on failure.
     */
    static String zipFilesBatch(Context c, List<File> items, String labelPrefix, boolean saveAsBackup, ProgressCallback cb)
    {
        return zipFilesBatch(c, items, labelPrefix, saveAsBackup, Deflater.DEFAULT_COMPRESSION, false, cb);
    }

    /**
     * Streams the selected files/directories into a standard UTF-8 DEFLATE ZIP archive.
     * NOTE: Always writes UTF-8 entry names (bit 11 flag) for full compatibility with launcher import, Windows, 7-Zip, and MT Manager.
     */
    static String zipFilesBatch(
        Context c,
        List<File> items,
        String nameInput,
        boolean saveAsBackup,
        int compressionLevel,
        boolean exactName,
        ProgressCallback cb)
    {
        if (items == null || items.isEmpty()) return null;
        int level = (compressionLevel == Deflater.NO_COMPRESSION
            || compressionLevel == Deflater.BEST_SPEED
            || compressionLevel == Deflater.DEFAULT_COMPRESSION)
            ? compressionLevel
            : Deflater.DEFAULT_COMPRESSION;
        String fileName;
        if (exactName)
        {
            fileName = normalizeZipFileName(nameInput, saveAsBackup ? "Backup" : "Export");
        }
        else
        {
            String safePrefix = sanitizeName(nameInput);
            if (safePrefix.isEmpty()) safePrefix = saveAsBackup ? "Backup" : "Export";
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            fileName = safePrefix + "-" + stamp + ".zip";
        }

        List<File> validItems = new ArrayList<File>();
        HashSet<String> seen = new HashSet<String>();
        for (File item : items)
        {
            if (item == null || !item.exists()) continue;
            try
            {
                String cp = item.getCanonicalPath();
                if (seen.add(cp)) validItems.add(item);
            }
            catch (IOException ignored) {}
        }
        if (validItems.isEmpty()) return null;

        if (cb != null) cb.onProgress(5, "统计待打包文件…");
        long[] totalEntriesAndBytes = { 0L, 0L };
        for (File item : validItems)
        {
            countFilesForZip(item, totalEntriesAndBytes);
        }
        long totalBytes = Math.max(1L, totalEntriesAndBytes[1]);
        long[] doneBytes = { 0L };
        byte[] buf = new byte[65536];

        if (saveAsBackup)
        {
            File dir = fileBackupsDir(c);
            if (!dir.isDirectory() && !dir.mkdirs()) return null;
            fileName = uniqueZipNameInDir(dir, fileName);
            File dst = new File(dir, fileName);
            File part = new File(dir, fileName + ".part");
            String skipCanonical = null;
            try { skipCanonical = part.getCanonicalPath(); } catch (IOException ignored) {}
            try
            {
                FileOutputStream fos = new FileOutputStream(part);
                ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(fos, 65536), java.nio.charset.StandardCharsets.UTF_8);
                zos.setLevel(level);
                try
                {
                    writeItemsToZip(zos, validItems, buf, doneBytes, totalBytes, skipCanonical, cb);
                }
                finally
                {
                    zos.close();
                }
                if (dst.exists()) dst.delete();
                if (!part.renameTo(dst)) return null;
                return "应用目录/backups/files/" + fileName;
            }
            catch (Throwable e)
            {
                part.delete();
                return null;
            }
        }

        if (Build.VERSION.SDK_INT >= 29)
        {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Port17");
            ContentResolver resolver = c.getContentResolver();
            Uri uri = null;
            try
            {
                uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri != null)
                {
                    OutputStream os = resolver.openOutputStream(uri);
                    if (os != null)
                    {
                        ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(os, 65536), java.nio.charset.StandardCharsets.UTF_8);
                        zos.setLevel(level);
                        try
                        {
                            writeItemsToZip(zos, validItems, buf, doneBytes, totalBytes, null, cb);
                        }
                        finally
                        {
                            zos.close();
                        }
                        return "下载/Port17/" + fileName;
                    }
                }
            }
            catch (Throwable e)
            {
                if (uri != null)
                {
                    try { resolver.delete(uri, null, null); } catch (Throwable ignored) {}
                }
            }
        }

        File expDir = new File(extDir(c), "exports");
        if (!expDir.isDirectory() && !expDir.mkdirs()) return null;
        fileName = uniqueZipNameInDir(expDir, fileName);
        File dst = new File(expDir, fileName);
        File part = new File(expDir, fileName + ".part");
        String skipCanonical = null;
        try { skipCanonical = part.getCanonicalPath(); } catch (IOException ignored) {}
        try
        {
            FileOutputStream fos = new FileOutputStream(part);
            ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(fos, 65536), java.nio.charset.StandardCharsets.UTF_8);
            zos.setLevel(level);
            try
            {
                writeItemsToZip(zos, validItems, buf, doneBytes, totalBytes, skipCanonical, cb);
            }
            finally
            {
                zos.close();
            }
            if (dst.exists()) dst.delete();
            if (!part.renameTo(dst)) return null;
            return "应用目录/exports/" + fileName;
        }
        catch (Throwable e)
        {
            part.delete();
            return null;
        }
    }

    private static void countFilesForZip(File f, long[] acc)
    {
        if (f == null || !f.exists()) return;
        if (f.isFile())
        {
            acc[0]++;
            acc[1] += Math.max(0L, f.length());
            return;
        }
        File[] ch = f.listFiles();
        if (ch == null) return;
        for (File c : ch) countFilesForZip(c, acc);
    }

    private static void writeItemsToZip(
        ZipOutputStream zos,
        List<File> items,
        byte[] buf,
        long[] doneBytes,
        long totalBytes,
        String skipCanonical,
        ProgressCallback cb
    ) throws IOException
    {
        int lastPct = 5;
        for (File item : items)
        {
            lastPct = writeNodeToZip(zos, item, item.getName(), buf, doneBytes, totalBytes, skipCanonical, lastPct, cb);
        }
        if (cb != null) cb.onProgress(100, "打包完成");
    }

    private static int writeNodeToZip(
        ZipOutputStream zos,
        File node,
        String entryPath,
        byte[] buf,
        long[] doneBytes,
        long totalBytes,
        String skipCanonical,
        int lastPct,
        ProgressCallback cb
    ) throws IOException
    {
        if (node == null || !node.exists()) return lastPct;
        if (skipCanonical != null)
        {
            try
            {
                if (skipCanonical.equals(node.getCanonicalPath())) return lastPct;
            }
            catch (IOException ignored) {}
        }
        String cleanPath = entryPath.replace('\\', '/');
        if (node.isDirectory())
        {
            String dirEntry = cleanPath.endsWith("/") ? cleanPath : (cleanPath + "/");
            zos.putNextEntry(new ZipEntry(dirEntry));
            zos.closeEntry();
            File[] ch = node.listFiles();
            if (ch != null)
            {
                Arrays.sort(ch, new Comparator<File>()
                {
                    @Override public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); }
                });
                for (File child : ch)
                {
                    lastPct = writeNodeToZip(zos, child, dirEntry + child.getName(), buf, doneBytes, totalBytes, skipCanonical, lastPct, cb);
                }
            }
            return lastPct;
        }
        ZipEntry ze = new ZipEntry(cleanPath);
        ze.setTime(node.lastModified());
        zos.putNextEntry(ze);
        FileInputStream fis = new FileInputStream(node);
        try
        {
            int n;
            while ((n = fis.read(buf)) > 0)
            {
                zos.write(buf, 0, n);
                doneBytes[0] += n;
                if (cb != null)
                {
                    int pct = Math.min(99, Math.max(lastPct, (int) (doneBytes[0] * 95L / totalBytes) + 5));
                    if (pct >= lastPct + 8)
                    {
                        lastPct = pct;
                        cb.onProgress(pct, "正在打包 " + node.getName() + "…");
                    }
                }
            }
        }
        finally
        {
            fis.close();
        }
        zos.closeEntry();
        return lastPct;
    }

    private static volatile String cachedProtectedExtKey = "";
    private static volatile HashSet<String> cachedProtectedPaths = null;

    static boolean isProtectedRootDir(Context c, File target)
    {
        if (target == null) return true;
        try
        {
            File ext = extDir(c);
            String extKey = ext != null ? ext.getAbsolutePath() : "";
            HashSet<String> set = cachedProtectedPaths;
            if (set == null || !extKey.equals(cachedProtectedExtKey))
            {
                HashSet<String> built = new HashSet<String>(16);
                File[] protectedDirs = {
                    ext, gameDir(c), modsDir(c), savesDir(c), rwUserDir(c),
                    new File(rwUserDir(c), "Config"), new File(ext, "runtime"), new File(ext, "setup"),
                    new File(ext, "backups"), fileBackupsDir(c), modExportsDir(c)
                };
                for (File p : protectedDirs)
                {
                    if (p == null) continue;
                    built.add(p.getAbsolutePath());
                    try { built.add(p.getCanonicalPath()); } catch (Throwable ignored) {}
                }
                cachedProtectedExtKey = extKey;
                cachedProtectedPaths = built;
                set = built;
            }
            return set.contains(target.getAbsolutePath());
        }
        catch (Throwable ignored) {}
        return false;
    }

    // =========================================================================
    // RimCrow Dual-Pane Mod Manager: Diagnostics, Auto-Sort & Snapshots
    // =========================================================================

    static final class ModIssue
    {
        boolean isError; // true = red error, false = warning/info
        int severity;    // 2 = error, 1 = strong warning, 0 = weak/info
        int currentPos = -1;    // 1-based current slot in active list
        int refPos = -1;        // 1-based current slot of referenced/conflicting mod
        int suggestedPos = -1;  // 1-based recommended slot from RimArcho topological sort
        String packageId;
        String modName;
        String message;
    }

    static final class LoadOrderDiag
    {
        int errorCount;
        int warnCount;
        int infoCount;
        int suggestedMoveCount;
        final Map<String, List<ModIssue>> byPkg = new LinkedHashMap<String, List<ModIssue>>();
        final List<ModIssue> allIssues = new ArrayList<ModIssue>();
    }

    static final class AutoSortResult
    {
        final List<String> sortedIds = new ArrayList<String>();
        int movedCount;
        int removedDuplicates;
        int cycleBreaks;
        int communityEdgesUsed;
        int droppedUnsatisfiable;
        int cycleCount;
        int topAnchorCount;
        int bottomAnchorCount;
        final List<String> notes = new ArrayList<String>();
    }

    static final class OrderSnapshotInfo
    {
        File file;
        String title;
        String reason;
        int modCount;
        long timestamp;
    }

    static Map<String, ModInspectItem> buildModLookupMap(List<ModInspectItem> modIndex)
    {
        Map<String, ModInspectItem> map = new LinkedHashMap<String, ModInspectItem>();
        if (modIndex == null) return map;
        for (ModInspectItem m : modIndex)
        {
            String norm = normalizePkgId(m.packageId);
            if (norm.isEmpty()) continue;
            ModInspectItem prev = map.get(norm);
            if (prev == null)
            {
                map.put(norm, m);
            }
            else if ((m.isOfficial && !prev.isOfficial) || (!prev.isOfficial && modSupports17(m) && !modSupports17(prev)))
            {
                map.put(norm, m);
            }
        }
        return map;
    }

    static LoadOrderDiag diagnoseActiveLoadOrder(Context c, List<String> activeIds, List<ModInspectItem> modIndex)
    {
        return RimArchoOrderEngine.diagnose(c, activeIds, modIndex);
    }

    static LoadOrderDiag diagnoseActiveLoadOrder(List<String> activeIds, List<ModInspectItem> modIndex)
    {
        return RimArchoOrderEngine.diagnose(null, activeIds, modIndex);
    }

    static AutoSortResult autoSortActiveOrder(Context c, List<String> activeIds, List<ModInspectItem> modIndex)
    {
        return RimArchoOrderEngine.sort(c, activeIds, modIndex);
    }

    static AutoSortResult autoSortActiveOrder(List<String> activeIds, List<ModInspectItem> modIndex)
    {
        return RimArchoOrderEngine.sort(null, activeIds, modIndex);
    }

    static File orderSnapshotsDir(Context c)
    {
        File d = new File(extDir(c), "launcher/order_snapshots");
        d.mkdirs();
        return d;
    }

    static String readModsConfigVersion(File xmlFile)
    {
        String raw = readUtf8(xmlFile);
        if (raw.isEmpty()) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<version>\\s*([^<]+?)\\s*</version>", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(raw);
        return m.find() ? m.group(1).trim() : "";
    }

    static File createOrderSnapshot(Context c, String reason)
    {
        File cur = modsConfigFile(c);
        if (!cur.isFile()) return null;
        File dir = orderSnapshotsDir(c);
        File[] existing = dir.listFiles();
        if (existing != null && existing.length > 0)
        {
            File newest = null;
            for (File f : existing)
            {
                if (f != null && f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".xml"))
                {
                    if (newest == null || f.lastModified() > newest.lastModified()) newest = f;
                }
            }
            if (newest != null && newest.length() == cur.length() && readUtf8(newest).equals(readUtf8(cur)))
            {
                return newest;
            }
        }
        String ts = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new java.util.Date());
        String safe = sanitizeName(reason != null && !reason.isEmpty() ? reason : "backup");
        File snap = new File(dir, "ModsConfig_" + ts + "_" + safe + ".xml");
        int n = 2;
        while (snap.exists())
        {
            snap = new File(dir, "ModsConfig_" + ts + "_" + safe + "_" + n + ".xml");
            n++;
        }
        try
        {
            copyFile(cur, snap);
            // Retain newest 30 snapshots cleanly
            File[] all = dir.listFiles();
            if (all != null && all.length > 30)
            {
                Arrays.sort(all, new Comparator<File>()
                {
                    @Override public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); }
                });
                for (int i = 30; i < all.length; i++) all[i].delete();
            }
            return snap;
        }
        catch (IOException e)
        {
            return null;
        }
    }

    static boolean saveActiveModOrderWithSnapshot(Context c, List<String> newActiveIds, String reason)
    {
        if (newActiveIds == null || newActiveIds.isEmpty()) return false;
        File cur = modsConfigFile(c);
        createOrderSnapshot(c, reason);
        String ver = readModsConfigVersion(cur);
        if (ver.isEmpty())
        {
            ver = readUtf8(new File(gameDir(c), "Version.txt")).trim();
            int nl = ver.indexOf('\n');
            if (nl > 0) ver = ver.substring(0, nl).trim();
        }
        List<String> known = readKnownExpansions(cur);
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        sb.append("<ModsConfigData>\n");
        sb.append("  <version>").append(xmlEscape(!ver.isEmpty() ? ver : RECOMMENDED_GAME)).append("</version>\n");
        sb.append("  <activeMods>\n");
        for (String id : newActiveIds)
        {
            sb.append("    <li>").append(xmlEscape(id)).append("</li>\n");
        }
        sb.append("  </activeMods>\n");
        if (!known.isEmpty())
        {
            sb.append("  <knownExpansions>\n");
            for (String exp : known)
            {
                sb.append("    <li>").append(xmlEscape(exp)).append("</li>\n");
            }
            sb.append("  </knownExpansions>\n");
        }
        sb.append("</ModsConfigData>\n");
        return writeUtf8Atomic(cur, sb.toString());
    }

    static List<OrderSnapshotInfo> listOrderSnapshots(Context c)
    {
        List<OrderSnapshotInfo> out = new ArrayList<OrderSnapshotInfo>();
        File[] files = orderSnapshotsDir(c).listFiles();
        if (files == null) return out;
        for (File f : files)
        {
            if (!f.isFile() || !f.getName().endsWith(".xml")) continue;
            OrderSnapshotInfo info = new OrderSnapshotInfo();
            info.file = f;
            info.timestamp = f.lastModified();
            info.modCount = readActiveModIds(f).size();
            String nm = f.getName();
            if (nm.endsWith(".xml")) nm = nm.substring(0, nm.length() - 4);
            // Parse reason from ModsConfig_yyyyMMdd_HHmmss_<reason>
            String[] parts = nm.split("_", 4);
            info.reason = parts.length >= 4 ? parts[3] : "自动备份";
            info.title = new java.text.SimpleDateFormat("MM/dd HH:mm:ss", Locale.US).format(new java.util.Date(info.timestamp))
                + " · " + info.reason;
            out.add(info);
        }
        Collections.sort(out, new Comparator<OrderSnapshotInfo>()
        {
            @Override public int compare(OrderSnapshotInfo a, OrderSnapshotInfo b)
            {
                return Long.compare(b.timestamp, a.timestamp);
            }
        });
        return out;
    }

    static boolean restoreOrderSnapshot(Context c, File snapshotFile)
    {
        if (snapshotFile == null || !snapshotFile.isFile()) return false;
        createOrderSnapshot(c, "回滚前自动备份");
        File cur = modsConfigFile(c);
        try
        {
            copyFile(snapshotFile, cur);
            return true;
        }
        catch (IOException e)
        {
            return false;
        }
    }

    // =========================================================================
    // AI Red-Error Log Scanner & AI Troubleshooter
    // =========================================================================

    static final class LogErrorGroup
    {
        String title;
        String sampleTrace;
        String sourceFile;
        int count;
        String suspectedMod = "";
        String suspectedPkgId = "";
    }

    static final class LogErrorDigest
    {
        int totalErrorLines;
        int uniqueGroups;
        long scannedAtMs;
        String sourcesSummary = "";
        final List<LogErrorGroup> groups = new ArrayList<LogErrorGroup>();
    }

    static LogErrorDigest scanGameLogsForRedErrors(Context c, List<ModInspectItem> modIndex)
    {
        LogErrorDigest digest = new LogErrorDigest();
        digest.scannedAtMs = System.currentTimeMillis();
        File rw = rwUserDir(c);
        File ext = extDir(c);

        File[] logFiles = {
            new File(rw, "Logs/Player.log"),
            new File(rw, "Logs/Port17.log"),
            new File(ext, "logs/record.txt")
        };
        int[] limits = { 1536 * 1024, 512 * 1024, 256 * 1024 };
        String[] labels = { "Player.log", "Port17.log", "record.txt" };

        List<String> readSources = new ArrayList<String>();
        Map<String, LogErrorGroup> grouped = new LinkedHashMap<String, LogErrorGroup>();

        for (int li = 0; li < logFiles.length; li++)
        {
            File f = logFiles[li];
            if (!f.isFile() || f.length() == 0L) continue;
            readSources.add(labels[li]);
            String raw = readTailPreviewText(f, limits[li]);
            String[] lines = raw.split("\r?\n");
            for (int i = 0; i < lines.length; i++)
            {
                String line = lines[i];
                if (line == null) continue;
                String trim = line.trim();
                if (trim.isEmpty() || !isLikelyErrorLine(trim, labels[li])) continue;
                digest.totalErrorLines++;

                StringBuilder trace = new StringBuilder(trim);
                int taken = 0;
                for (int k = i + 1; k < lines.length && taken < 5; k++)
                {
                    String nxt = lines[k];
                    if (nxt == null) break;
                    String nt = nxt.trim();
                    if (nt.isEmpty()) break;
                    if (nt.startsWith("at ") || nt.startsWith("[Ref") || nt.startsWith("--- ") || nxt.startsWith("  ") || nxt.startsWith("\t"))
                    {
                        trace.append('\n').append(nt);
                        taken++;
                        i = k;
                    }
                    else
                    {
                        break;
                    }
                }

                String normKey = normalizeErrorSignature(trim);
                LogErrorGroup g = grouped.get(normKey);
                if (g == null)
                {
                    g = new LogErrorGroup();
                    g.title = trim.length() > 160 ? (trim.substring(0, 160) + "…") : trim;
                    g.sampleTrace = trace.toString();
                    if (g.sampleTrace.length() > 900) g.sampleTrace = g.sampleTrace.substring(0, 900) + "…";
                    g.sourceFile = labels[li];
                    g.count = 1;
                    attributeSuspectedMod(g, g.sampleTrace, modIndex);
                    grouped.put(normKey, g);
                }
                else
                {
                    g.count++;
                }
            }
        }

        List<LogErrorGroup> list = new ArrayList<LogErrorGroup>(grouped.values());
        Collections.sort(list, new Comparator<LogErrorGroup>()
        {
            @Override public int compare(LogErrorGroup a, LogErrorGroup b)
            {
                return Integer.compare(b.count, a.count);
            }
        });
        int cap = Math.min(40, list.size());
        for (int i = 0; i < cap; i++) digest.groups.add(list.get(i));
        digest.uniqueGroups = grouped.size();
        digest.sourcesSummary = readSources.isEmpty() ? "未找到日志文件" : android.text.TextUtils.join(" / ", readSources);
        return digest;
    }

    private static boolean isLikelyErrorLine(String trim, String srcLabel)
    {
        String low = trim.toLowerCase(Locale.US);
        // Filter known harmless Unity / Vulkan port startup messages
        if (low.contains("steamapi.init() failed")) return false;
        if (low.contains("(the engine gets none)")) return false;
        if (low.contains("hugslogpublisher") && low.contains("missing assembly")) return false;
        if (low.contains("types fail with typeloadexception, as on the pc")) return false;
        if ("record.txt".equals(srcLabel))
        {
            return low.contains(" error ");
        }
        return low.contains("[error]") || low.contains(" error ") || low.contains("exception:")
            || low.contains("nullreferenceexception") || low.contains("missingmethodexception")
            || low.contains("typeloadexception") || low.contains("could not resolve")
            || low.contains("could not load") || low.contains("xml error")
            || low.contains("config error") || low.contains("failed to ");
    }

    private static String normalizeErrorSignature(String line)
    {
        // Strip leading timestamps, object hashes, and numeric IDs for clean grouping
        String s = line.replaceAll("^\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?\\s*", "");
        s = s.replaceAll("^\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?\\s*", "");
        s = s.replaceAll("\\b0x[0-9a-fA-F]+\\b", "0x?");
        s = s.replaceAll("\\b\\d{3,}\\b", "#");
        return s.length() > 140 ? s.substring(0, 140) : s;
    }

    private static void attributeSuspectedMod(LogErrorGroup g, String block, List<ModInspectItem> modIndex)
    {
        if (modIndex == null || modIndex.isEmpty() || block == null) return;
        String lowBlock = block.toLowerCase(Locale.US);
        // Check [BracketTag] prefixes first (skipping generic tags)
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\[([^\\]]{3,40})\\]").matcher(block);
        List<String> tags = new ArrayList<String>();
        while (m.find())
        {
            String t = m.group(1).trim().toLowerCase(Locale.US);
            if (!"verse".equals(t) && !"rimworld".equals(t) && !"error".equals(t) && !"port17".equals(t)
                && !"mobile".equals(t) && !t.startsWith("ref "))
            {
                tags.add(t);
            }
        }
        for (ModInspectItem mod : modIndex)
        {
            if (mod.isOfficial) continue;
            String mNameLow = mod.name != null ? mod.name.toLowerCase(Locale.US) : "";
            String mPkgLow = mod.packageId != null ? mod.packageId.toLowerCase(Locale.US) : "";
            for (String tag : tags)
            {
                if ((!mNameLow.isEmpty() && (mNameLow.contains(tag) || tag.contains(mNameLow)))
                    || (!mPkgLow.isEmpty() && mPkgLow.contains(tag)))
                {
                    g.suspectedMod = mod.name;
                    g.suspectedPkgId = mod.packageId;
                    return;
                }
            }
            if (!mPkgLow.isEmpty())
            {
                String[] segs = mPkgLow.split("\\.");
                for (String seg : segs)
                {
                    if (seg.length() >= 6 && !"ludeon".equals(seg) && !"rimworld".equals(seg)
                        && !"expansion".equals(seg) && !"vanilla".equals(seg) && lowBlock.contains(seg))
                    {
                        g.suspectedMod = mod.name;
                        g.suspectedPkgId = mod.packageId;
                        return;
                    }
                }
            }
        }
    }

    static String analyzeLogErrorsWithAi(Context c, LogErrorDigest digest, List<ModInspectItem> modIndex, String endpoint, String apiKey, String model) throws Exception
    {
        if (digest == null || digest.groups.isEmpty())
        {
            return "当前日志中未发现明显红字报错。";
        }
        String normEndpoint = normalizeChatEndpointFast(endpoint);
        StringBuilder userContent = new StringBuilder();
        userContent.append("RimWorld 1.7 (Android Port17 CoreCLR) 游戏日志红字汇总，共 ")
                   .append(digest.uniqueGroups).append(" 类报错（").append(digest.totalErrorLines).append(" 条记录）：\n\n");

        int limit = Math.min(15, digest.groups.size());
        for (int i = 0; i < limit; i++)
        {
            LogErrorGroup g = digest.groups.get(i);
            userContent.append("#").append(i + 1).append(" [x").append(g.count).append("] (")
                       .append(g.sourceFile).append(")");
            if (!g.suspectedMod.isEmpty()) userContent.append(" 疑似模组: ").append(g.suspectedMod);
            userContent.append("\n").append(g.sampleTrace).append("\n\n");
        }

        List<String> active = readActiveModIds(modsConfigFile(c));
        Map<String, ModInspectItem> map = buildModLookupMap(modIndex);
        userContent.append("当前已启用模组共 ").append(active.size()).append(" 个");
        if (!active.isEmpty())
        {
            userContent.append("，其中前40个与疑似冲突项参考：\n");
            int shown = 0;
            for (int i = 0; i < active.size() && shown < 40; i++)
            {
                String raw = active.get(i);
                ModInspectItem m = map.get(normalizePkgId(raw));
                String nm = m != null ? m.name : raw;
                String ver = m != null ? m.supportedVersions : "";
                userContent.append(i + 1).append(". ").append(nm).append(" (").append(raw).append(")");
                if (!ver.isEmpty()) userContent.append(" [").append(ver).append("]");
                userContent.append("\n");
                shown++;
            }
        }

        String sysPrompt = "你是资深 RimWorld 1.7（含 Android Port17 .NET 10 移植版）模组排错专家。"
            + "请根据玩家提交的去重红字堆栈和已启用模组清单，用简洁清晰的中文给出诊断：\n"
            + "1. 【根因定位】：直接指出最可能导致报错的模组或缺失前置/版本不兼容问题。\n"
            + "2. 【严重程度】：区分可忽略的非致命警告与会引发闪退/坏档的致命错误。\n"
            + "3. 【解决步骤】：给出可执行方案（禁用哪个模组、调到谁前/后、补装前置或清理配置）。";

        JSONObject req = new JSONObject();
        req.put("model", model);
        req.put("temperature", 0.25);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", sysPrompt));
        msgs.put(new JSONObject().put("role", "user").put("content", userContent.toString()));
        req.put("messages", msgs);

        String respText = postJson(normEndpoint, apiKey, req.toString());
        JSONObject root = new JSONObject(respText);
        return root.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim();
    }

    // =========================================================================
    // Launcher Steam Workshop Background Service IPC (:workshop)
    // =========================================================================

    static final class WorkshopItemInfo
    {
        String id = "";
        String title = "";
        long sizeBytes;
        String state = "Unknown";
        float progress;
        String error = "";
        boolean selected;
        String requiredBy = "";
        String previewUrl = "";
        String summary = "";
        String tags = "";
        long updatedSec;
        long subscriptions;
        long downloadedBytes;
        long speedBytesPerSec;
    }

    static final class WorkshopStateSnapshot
    {
        boolean valid;
        String sessionState = "Off";
        String account = "";
        String message = "";
        String codePrompt = "";
        String qrUrl = "";
        int qrSize;
        String qrBits = "";
        boolean busy;
        String status = "";
        boolean shuttingDown;
        long updatedAt;
        String connectPhase = "";
        String connectedHost = "";
        int connectedPingMs;
        String cdnHost = "";
        String netMode = "auto";
        int cellId;
        String proxyUrl = "";
        int concurrency = 8;
        int queueDone;
        int queueTotal;
        String activeItemId = "";
        final List<WorkshopItemInfo> items = new ArrayList<WorkshopItemInfo>();
    }

    static File workshopIpcDir(Context c)
    {
        File d = new File(extDir(c), "workshop_ipc");
        d.mkdirs();
        return d;
    }

    private static long wsCmdSeq = 0L;

    static synchronized boolean sendWorkshopCommand(Context c, JSONObject cmd)
    {
        try
        {
            File dir = workshopIpcDir(c);
            wsCmdSeq++;
            String base = String.format(Locale.US, "cmd_%013d_%04d.json", System.currentTimeMillis(), wsCmdSeq % 10000L);
            File tmp = new File(dir, base + ".tmp");
            File dst = new File(dir, base);
            if (!writeUtf8(tmp, cmd.toString())) return false;
            return tmp.renameTo(dst);
        }
        catch (Throwable e)
        {
            return false;
        }
    }

    static WorkshopStateSnapshot readWorkshopState(Context c)
    {
        WorkshopStateSnapshot snap = new WorkshopStateSnapshot();
        File f = new File(workshopIpcDir(c), "state.json");
        if (!f.isFile()) return snap;
        try
        {
            String raw = readUtf8(f);
            if (raw.isEmpty()) return snap;
            JSONObject root = new JSONObject(raw);
            snap.valid = true;
            snap.sessionState = root.optString("sessionState", "Off");
            snap.account = root.optString("account", "");
            snap.message = root.optString("message", "");
            snap.codePrompt = root.optString("codePrompt", "");
            snap.qrUrl = root.optString("qrUrl", "");
            snap.qrSize = root.optInt("qrSize", 0);
            snap.qrBits = root.optString("qrBits", "");
            snap.busy = root.optBoolean("busy", false);
            snap.status = root.optString("status", "");
            snap.shuttingDown = root.optBoolean("shuttingDown", false);
            snap.updatedAt = root.optLong("updatedAt", 0L);
            snap.connectPhase = root.optString("connectPhase", "");
            snap.connectedHost = root.optString("connectedHost", "");
            snap.connectedPingMs = root.optInt("connectedPingMs", 0);
            snap.cdnHost = root.optString("cdnHost", "");
            snap.netMode = root.optString("netMode", "auto");
            if (snap.netMode == null || snap.netMode.isEmpty()) snap.netMode = "auto";
            snap.cellId = root.optInt("cellId", 0);
            snap.proxyUrl = root.optString("proxyUrl", "");
            snap.concurrency = Math.max(2, Math.min(12, root.optInt("concurrency", 8)));
            snap.queueDone = root.optInt("queueDone", 0);
            snap.queueTotal = root.optInt("queueTotal", 0);
            snap.activeItemId = root.optString("activeItemId", "");

            JSONArray arr = root.optJSONArray("items");
            if (arr != null)
            {
                for (int i = 0; i < arr.length(); i++)
                {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    WorkshopItemInfo it = new WorkshopItemInfo();
                    it.id = o.optString("id", "");
                    it.title = o.optString("title", it.id);
                    it.sizeBytes = o.optLong("size", 0L);
                    it.state = o.optString("state", "Unknown");
                    it.progress = (float) o.optDouble("progress", 0.0);
                    it.error = o.optString("error", "");
                    it.selected = o.optBoolean("selected", false);
                    it.requiredBy = o.optString("requiredBy", "");
                    it.previewUrl = o.optString("previewUrl", "");
                    it.summary = o.optString("summary", "");
                    it.tags = o.optString("tags", "");
                    it.updatedSec = o.optLong("updated", 0L);
                    it.subscriptions = o.optLong("subscriptions", 0L);
                    it.downloadedBytes = o.optLong("downloaded", 0L);
                    it.speedBytesPerSec = o.optLong("speed", 0L);
                    snap.items.add(it);
                }
            }
        }
        catch (Throwable ignored) {}
        return snap;
    }

    static Bitmap renderQrMatrixBitmap(int size, String bits, int targetPx)
    {
        if (size <= 0 || bits == null || bits.length() < size * size) return null;
        int quiet = 3;
        int totalModules = size + quiet * 2;
        int scale = Math.max(4, targetPx / totalModules);
        int imgPx = totalModules * scale;
        int[] pixels = new int[imgPx * imgPx];
        Arrays.fill(pixels, 0xFFFFFFFF);
        for (int r = 0; r < size; r++)
        {
            for (int c = 0; c < size; c++)
            {
                if (bits.charAt(r * size + c) != '1') continue;
                int y0 = (r + quiet) * scale;
                int x0 = (c + quiet) * scale;
                for (int dy = 0; dy < scale; dy++)
                {
                    int rowOff = (y0 + dy) * imgPx + x0;
                    Arrays.fill(pixels, rowOff, rowOff + scale, 0xFF0B0F17);
                }
            }
        }
        return Bitmap.createBitmap(pixels, imgPx, imgPx, Bitmap.Config.ARGB_8888);
    }

    static boolean checkAndConsumeModsDirtyFlag(Context c)
    {
        File flag = new File(workshopIpcDir(c), "mods_dirty");
        if (flag.isFile())
        {
            flag.delete();
            return true;
        }
        return false;
    }

    static File workshopNetConfigFile(Context c)
    {
        return new File(workshopIpcDir(c), "net_config.json");
    }

    static String detectAndroidSystemProxy(Context c)
    {
        try
        {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= 23)
            {
                ProxyInfo pi = cm.getDefaultProxy();
                if (pi != null && pi.getHost() != null && !pi.getHost().trim().isEmpty() && pi.getPort() > 0)
                {
                    return "http://" + pi.getHost().trim() + ":" + pi.getPort();
                }
            }
        }
        catch (Throwable ignored) {}
        try
        {
            String host = System.getProperty("http.proxyHost", "");
            String portStr = System.getProperty("http.proxyPort", "");
            if ((host == null || host.trim().isEmpty()))
            {
                host = System.getProperty("https.proxyHost", "");
                portStr = System.getProperty("https.proxyPort", "");
            }
            if (host != null && !host.trim().isEmpty())
            {
                int port = 0;
                try { port = Integer.parseInt(portStr != null ? portStr.trim() : ""); } catch (Throwable ignored) {}
                if (port > 0 && port <= 65535)
                {
                    return "http://" + host.trim() + ":" + port;
                }
            }
        }
        catch (Throwable ignored) {}
        return "";
    }

    static String resolveEffectiveWorkshopProxy(Context c, String proxyMode, String manualProxy)
    {
        if ("none".equals(proxyMode)) return "";
        if ("manual".equals(proxyMode))
        {
            String s = manualProxy != null ? manualProxy.trim() : "";
            if (s.isEmpty()) return "";
            if (!s.contains("://")) s = "http://" + s;
            return buildJavaProxy(s) != null ? s : "";
        }
        return detectAndroidSystemProxy(c);
    }

    static Proxy buildJavaProxy(String proxyUrl)
    {
        if (proxyUrl == null) return null;
        String s = proxyUrl.trim();
        if (s.isEmpty()) return null;
        if (!s.contains("://")) s = "http://" + s;
        try
        {
            Uri uri = Uri.parse(s);
            if (uri == null) return null;
            String host = uri.getHost();
            int port = uri.getPort();
            if (host == null || host.trim().isEmpty() || port <= 0 || port > 65535) return null;
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.US) : "http";
            Proxy.Type type = scheme.startsWith("socks") ? Proxy.Type.SOCKS : Proxy.Type.HTTP;
            return new Proxy(type, new InetSocketAddress(host.trim(), port));
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    static boolean writeWorkshopNetConfig(Context c, String netMode, int cellId, String effectiveProxyUrl, int concurrency)
    {
        try
        {
            JSONObject obj = new JSONObject();
            obj.put("netMode", (netMode == null || netMode.isEmpty()) ? "auto" : netMode);
            obj.put("cellId", Math.max(0, cellId));
            obj.put("proxyUrl", effectiveProxyUrl != null ? effectiveProxyUrl : "");
            obj.put("concurrency", Math.max(2, Math.min(12, concurrency)));
            File dst = workshopNetConfigFile(c);
            File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp");
            if (!writeUtf8(tmp, obj.toString())) return false;
            return tmp.renameTo(dst);
        }
        catch (Throwable e)
        {
            return false;
        }
    }

    static File workshopThumbDir(Context c)
    {
        File d = new File(extDir(c), "launcher/ws_thumbs");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File workshopThumbCacheFile(Context c, String workshopId, boolean large)
    {
        if (workshopId == null) return null;
        String digits = workshopId.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return null;
        return new File(workshopThumbDir(c), digits + (large ? "_lg.jpg" : ".jpg"));
    }

    static String normalizeSteamThumbUrl(String rawUrl, int width, int height)
    {
        if (rawUrl == null) return "";
        String url = rawUrl.trim();
        if (url.isEmpty()) return "";
        if (url.startsWith("http://")) url = "https://" + url.substring(7);
        String lower = url.toLowerCase(Locale.US);
        if ((lower.contains("steamusercontent.com") || lower.contains("akamaihd.net")) && !lower.contains("imw="))
        {
            url += (url.contains("?") ? "&" : "?")
                + "imw=" + width + "&imh=" + height
                + "&ima=fit&impolicy=Letterbox&letterbox=false";
        }
        return url;
    }

    static File fetchAndCacheWorkshopThumb(Context c, String workshopId, String rawUrl, String effectiveProxyUrl, boolean large)
    {
        File dst = workshopThumbCacheFile(c, workshopId, large);
        if (dst == null) return null;
        if (dst.isFile() && dst.length() > 64L) return dst;

        String urlStr = normalizeSteamThumbUrl(rawUrl, large ? 768 : 384, large ? 432 : 216);
        if (urlStr.isEmpty()) return null;

        Proxy proxy = buildJavaProxy(effectiveProxyUrl);
        File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp");
        try
        {
            String current = urlStr;
            for (int hop = 0; hop < 4; hop++)
            {
                URL url = new URL(current);
                HttpURLConnection conn = (HttpURLConnection) (proxy != null ? url.openConnection(proxy) : url.openConnection());
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(8000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                int code = conn.getResponseCode();
                if (code == HttpURLConnection.HTTP_MOVED_TEMP || code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_SEE_OTHER || code == 307 || code == 308)
                {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null || loc.trim().isEmpty()) return null;
                    current = new URL(url, loc.trim()).toString();
                    continue;
                }
                if (code < 200 || code >= 300)
                {
                    conn.disconnect();
                    return null;
                }
                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(tmp))
                {
                    byte[] buf = new byte[16384];
                    long total = 0L;
                    int r;
                    while ((r = in.read(buf)) > 0)
                    {
                        total += r;
                        if (total > 4L * 1024L * 1024L)
                        {
                            out.close();
                            tmp.delete();
                            conn.disconnect();
                            return null;
                        }
                        out.write(buf, 0, r);
                    }
                }
                conn.disconnect();
                if (tmp.isFile() && tmp.length() > 64L && tmp.renameTo(dst))
                {
                    return dst;
                }
                tmp.delete();
                return null;
            }
        }
        catch (Throwable ignored)
        {
            tmp.delete();
        }
        return null;
    }

    static final class WorkshopPublicMeta
    {
        String id = "";
        String title = "";
        String previewUrl = "";
        String summary = "";
        String tags = "";
        long updatedSec;
        long subscriptions;
        long sizeBytes;
    }

    private static final Pattern WS_BBCODE_RE = Pattern.compile("\\[/?[a-zA-Z0-9*=_:\\s\"'-]{1,48}\\]");
    private static final Pattern WS_VER_TAG_RE = Pattern.compile("^\\d+\\.\\d+$");
    private static final Pattern WS_DIGITS_RE = Pattern.compile("^\\d{6,}$");

    static Map<String, WorkshopPublicMeta> fetchWorkshopPublicMetaBatch(List<String> ids, String effectiveProxyUrl)
    {
        Map<String, WorkshopPublicMeta> result = new HashMap<String, WorkshopPublicMeta>();
        if (ids == null || ids.isEmpty()) return result;

        List<String> cleanIds = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (String id : ids)
        {
            if (id == null) continue;
            String d = id.trim();
            if (WS_DIGITS_RE.matcher(d).matches() && seen.add(d))
            {
                cleanIds.add(d);
                if (cleanIds.size() >= 20) break;
            }
        }
        if (cleanIds.isEmpty()) return result;

        HttpURLConnection conn = null;
        try
        {
            StringBuilder body = new StringBuilder();
            body.append("itemcount=").append(cleanIds.size());
            for (int i = 0; i < cleanIds.size(); i++)
            {
                body.append("&publishedfileids[").append(i).append("]=")
                    .append(URLEncoder.encode(cleanIds.get(i), "UTF-8"));
            }
            byte[] payload = body.toString().getBytes("UTF-8");

            URL url = new URL("https://api.steampowered.com/ISteamRemoteStorage/GetPublishedFileDetails/v1/");
            Proxy proxy = buildJavaProxy(effectiveProxyUrl);
            conn = (HttpURLConnection) (proxy != null ? url.openConnection(proxy) : url.openConnection());
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = conn.getOutputStream())
            {
                out.write(payload);
            }
            if (conn.getResponseCode() != 200) return result;

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream())
            {
                byte[] buf = new byte[16384];
                int r;
                while ((r = in.read(buf)) > 0) baos.write(buf, 0, r);
            }
            JSONObject root = new JSONObject(baos.toString("UTF-8"));
            JSONObject resp = root.optJSONObject("response");
            if (resp == null) return result;
            JSONArray details = resp.optJSONArray("publishedfiledetails");
            if (details == null) return result;

            for (int i = 0; i < details.length(); i++)
            {
                JSONObject o = details.optJSONObject(i);
                if (o == null) continue;
                if (o.optInt("result", 1) != 1) continue;
                String id = o.optString("publishedfileid", "");
                if (id.isEmpty()) continue;

                WorkshopPublicMeta meta = new WorkshopPublicMeta();
                meta.id = id;
                meta.title = o.optString("title", "");
                meta.previewUrl = o.optString("preview_url", "");
                meta.updatedSec = o.optLong("time_updated", 0L);
                meta.subscriptions = o.optLong("subscriptions", 0L);
                meta.sizeBytes = o.optLong("file_size", 0L);

                String rawDesc = o.optString("description", "");
                if (!rawDesc.trim().isEmpty())
                {
                    String stripped = WS_BBCODE_RE.matcher(rawDesc).replaceAll(" ").replaceAll("\\s+", " ").trim();
                    meta.summary = stripped.length() > 240 ? (stripped.substring(0, 237).trim() + "…") : stripped;
                }

                JSONArray tagsArr = o.optJSONArray("tags");
                if (tagsArr != null && tagsArr.length() > 0)
                {
                    List<String> vers = new ArrayList<String>();
                    List<String> others = new ArrayList<String>();
                    Set<String> tagSeen = new HashSet<String>();
                    for (int t = 0; t < tagsArr.length(); t++)
                    {
                        JSONObject to = tagsArr.optJSONObject(t);
                        String tn = to != null ? to.optString("tag", "").trim() : "";
                        if (tn.isEmpty() || !tagSeen.add(tn.toLowerCase(Locale.US))) continue;
                        if (WS_VER_TAG_RE.matcher(tn).matches()) vers.add(tn);
                        else others.add(tn);
                    }
                    Collections.sort(vers, new Comparator<String>()
                    {
                        @Override public int compare(String a, String b) { return b.compareTo(a); }
                    });
                    StringBuilder tb = new StringBuilder();
                    int cnt = 0;
                    for (int v = 0; v < Math.min(3, vers.size()); v++)
                    {
                        if (cnt++ > 0) tb.append(',');
                        tb.append(vers.get(v));
                    }
                    for (int k = 0; k < Math.min(3, others.size()); k++)
                    {
                        if (cnt++ > 0) tb.append(',');
                        tb.append(others.get(k));
                    }
                    meta.tags = tb.toString();
                }
                result.put(id, meta);
            }
        }
        catch (Throwable ignored) {}
        finally
        {
            if (conn != null) conn.disconnect();
        }
        return result;
    }

    static Map<String, File> scanInstalledWorkshopDirs(Context c)
    {
        Map<String, File> map = new HashMap<String, File>();
        File dir = modsDir(c);
        if (!dir.isDirectory()) return map;
        File[] children = dir.listFiles();
        if (children == null) return map;
        for (File sub : children)
        {
            if (!sub.isDirectory()) continue;
            String name = sub.getName();
            if (new File(sub,ModBinding.CHOICE).exists() || new File(sub,ModBinding.SOURCE).exists()) {
                JSONObject binding=ModBinding.read(sub);
                if ("steam".equals(binding.optString("kind"))) map.put(binding.optString("steamId"),sub);
                continue;
            }
            if (WS_DIGITS_RE.matcher(name).matches() && !map.containsKey(name))
            {
                map.put(name, sub);
            }
            File wsFile = new File(sub, ".workshop");
            if (wsFile.isFile())
            {
                String raw = readUtf8(wsFile);
                int nl = raw.indexOf('\n');
                String line0 = (nl >= 0 ? raw.substring(0, nl) : raw).trim();
                if (WS_DIGITS_RE.matcher(line0).matches()) map.put(line0, sub);
            }
            File[] subEntries = sub.listFiles();
            if (subEntries != null)
            {
                for (File child : subEntries)
                {
                    if (child.isDirectory() && "About".equalsIgnoreCase(child.getName()))
                    {
                        File[] aboutFiles = child.listFiles();
                        if (aboutFiles != null)
                        {
                            for (File af : aboutFiles)
                            {
                                if (af.isFile() && "PublishedFileId.txt".equalsIgnoreCase(af.getName()))
                                {
                                    String pub = readUtf8(af).trim();
                                    if (WS_DIGITS_RE.matcher(pub).matches() && !map.containsKey(pub))
                                    {
                                        map.put(pub, sub);
                                    }
                                    break;
                                }
                            }
                        }
                        break;
                    }
                }
            }
        }
        return map;
    }

    static String formatSpeed(long bytesPerSec)
    {
        if (bytesPerSec <= 0L) return "";
        if (bytesPerSec < 1024L) return bytesPerSec + " B/s";
        if (bytesPerSec < 1024L * 1024L) return Math.round(bytesPerSec / 1024.0) + " KB/s";
        return String.format(Locale.US, "%.2f MB/s", bytesPerSec / (1024.0 * 1024.0));
    }

    static String formatCompactCount(long n)
    {
        if (n <= 0L) return "";
        if (n >= 1000000L) return String.format(Locale.US, "%.1fM", n / 1000000.0);
        if (n >= 10000L) return String.format(Locale.US, "%.1f万", n / 10000.0);
        if (n >= 1000L) return String.format(Locale.US, "%.1fk", n / 1000.0);
        return String.valueOf(n);
    }

    static String formatUnixYearMonth(long unixSec)
    {
        if (unixSec <= 0L) return "";
        try
        {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(unixSec * 1000L));
        }
        catch (Throwable ignored)
        {
            return "";
        }
    }
}
