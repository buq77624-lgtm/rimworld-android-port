package com.local.waylith.port;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.local.waylith.port.LauncherHistory.Page;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Launcher UI lives in :launcher, isolated from the game runtime. */
public final class LauncherActivity extends Activity
{
    static final String EXTRA_OPEN_TAB = "open_tab";
    static final String EXTRA_PROMPT_IMPORT_GAME = "prompt_import_game";
    static final String EXTRA_FORCE_LAUNCHER = "force_launcher";

    private static final AtomicInteger aliveInstances = new AtomicInteger(0);
    static boolean isAnyInstanceAlive() { return aliveInstances.get() > 0; }

    private boolean countedAlive = false;
    private boolean handedOffToGame = false;

    private static final int TAB_HOME     = 0;
    private static final int TAB_VER      = 1;
    private static final int TAB_MODS     = 2;
    private static final int TAB_WORKSHOP = 3;
    private static final int TAB_AI       = 4;
    private static final int TAB_FILES    = 5;

    private static final int REQ_IMPORT_MODLIST   = 4101;
    private static final int REQ_IMPORT_MOD_ZIPS  = 4102;
    private static final int REQ_IMPORT_MOD_TREE  = 4103;
    private static final int REQ_IMPORT_GAME_ZIP  = 4104;
    private static final int REQ_IMPORT_GAME_TREE = 4105;
    private static final int REQ_IMPORT_SAVES     = 4106;
    private static final int REQ_EXPORT_RML       = 4107;
    private static final int REQ_LAUNCHER_FOLDER = 4108;
    private static final int REQ_PICK_WALLPAPER  = 4109;
    private static final int REQ_MOD_SOURCE      = 4110;

    // 目录管理 → 启动器: the other copies of the launcher found by the last scan, and the folders to scan.
    private static List<LauncherScan.Copy> lastLauncherScan = new ArrayList<LauncherScan.Copy>();
    private static String launcherScanNote = "";
    private static boolean launcherScanBusy = false;
    private static boolean launcherInstallBusy = false;
    private static boolean hasScannedLaunchers = false;
    private static final String PREF_LAUNCHER_FOLDERS = "launcher_scan_folders";

    private List<String> pendingExportRmlIds;
    private String pendingExportRmlName;
    private LauncherBackend.AutoSortResult lastAutoSortResult;

    private static final String PREFS = "port17_launcher";
    private static final String DEFAULT_SPLASH_TEXT = "请为坠落边缘世界的人类命名";
    private static boolean splashPlayedThisProcess = false;

    private static volatile WeakReference<LauncherActivity> activeInstanceRef = new WeakReference<LauncherActivity>(null);
    private static LauncherActivity liveActivity() { return activeInstanceRef.get(); }

    private final ExecutorService statsWorker = Executors.newSingleThreadExecutor();
    private boolean statsInFlight, statsRefreshPending, launcherResumed;
    private boolean skipNextResumeRender = false;
    private static volatile boolean perfProfileEnsured = false;

    private LauncherUi.Palette pal;
    private int activeTab = TAB_HOME;
    private final LauncherHistory history = new LauncherHistory();
    private int restoreFilePosition = -1;
    private LauncherBackend.DashboardStats stats;
    private static LauncherBackend.TextureScanResult lastTexScan;
    private static LauncherBackend.TextureBackupAudit lastTexBackupAudit;
    private boolean texAuditBusy = false;
    private static List<LauncherBackend.DuplicateGroup> lastDupScan = new ArrayList<LauncherBackend.DuplicateGroup>();
    private static boolean hasScannedDups = false;
    private static List<LauncherBackend.ModTranslationStatus> lastAiScan = new ArrayList<LauncherBackend.ModTranslationStatus>();
    private static String lastModStatusSummary = "";
    private boolean pendingImportAsNewVersion = true;
    private int selectedTexMaxDim = 1024;
    private int aiBatchSize = 25;
    private boolean aiPresetJustSwitched = false;
    private String aiPresetNotice = "";
    private String aiDetectedProvider = "";
    private List<String> discoveredAiModels = new ArrayList<String>();
    private boolean showAllAiMods = false;
    private android.graphics.Bitmap colonyArt;
    private String colonyAsset;
    private volatile String loadingColonyAsset;
    private LaunchPanorama currentPanorama;
    private android.graphics.Bitmap geminiAvatarBmp;
    private int geminiPokeIdx = 0;
    private android.graphics.Bitmap baAronaBmp;
    private android.graphics.Bitmap baPlanaBmp;
    private boolean baBmpLoadedDark = false;
    private int baPokeIdx = 0;

    private static final String[] BA_POKE_LINES_ARONA = {
        "老师，什亭之匣已就绪——今天打算开启哪个殖民地存档呢？",
        "晴空高对比界面已加载，模组与排序状态都在掌控之中哦～",
        "点按右侧可切换普拉娜暗色主题。",
        "零报错开局是最棒的汇报！需要重排模组或下载工坊内容随时吩咐～"
    };

    private static final String[] BA_POKE_LINES_PLANA = {
        "老师，夜间低噪护眼配色已启用，系统调度与内存监测待命中。",
        "已同步核心补丁与后台回收策略，大型存档请安心继续调试。",
        "什亭之匣静默监视中。需要高亮度日间界面时，可随时切回阿罗娜。",
        "当前核心运行参数稳定，未检测到异常阻断信号。"
    };

    private static final String[] GEMINI_BOOT_QUOTES = {
        "喵～运行时醒啦，殖民地正在开灯。",
        "棒棒糖含好了，Unity 加载冲鸭！",
        "钩子挂稳啦，小人们不许乱跑哦～",
        "模组排排坐，冲突统统退散喵！",
        "凌晨两点的写码桌，红色报错请勿入内。",
        "红瞳盯日志，金瞳守帧率～"
    };

    private static final String[] GEMINI_POKE_LINES = {
        "再戳就把你流放到冰原地图喵！……开玩笑的，快回来嘛。",
        "别闹，我在给 147 个模组排序呢，排错了你负责哦？",
        "哼，热重载一下就好了，才、才不是被你戳得脸红！",
        "JIT 预热中……你的手指怎么比 CPU 还烫喵！",
        "「Mental break」我翻成「心态崩了喵」，信达雅吧？夸我！",
        "殖民者饿了要吃饭，我饿了要吃棒棒糖——快投喂！",
        "尾巴不许摸！……好吧，就一下，摸完乖乖去开局。",
        "今天零红字报错，奖励你一颗金色星星 ⭐"
    };

    // Live background AI translation UI handles (updated in-place without losing input focus)
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private boolean lastKnownAiBgRunning = false;
    private ProgressBar liveAiProgressBar;
    private TextView liveAiHeadline;
    private TextView liveAiSubline;
    private final Runnable aiPollTicker = new Runnable()
    {
        @Override public void run()
        {
            if (!launcherResumed || isFinishing() || isDestroyed()) return;
            boolean nowRunning = AiTranslateService.running;
            if (AiTranslateService.latestScanResult != null && AiTranslateService.latestScanResult != lastAiScan)
            {
                lastAiScan = AiTranslateService.latestScanResult;
                updateHeaderAndDockMeta();
            }
            if (nowRunning)
            {
                updateLiveAiViewsInPlace();
                updateHeaderTaskPill();
                refreshTaskCenterIfShowing(false);
                if (!lastKnownAiBgRunning)
                {
                    lastKnownAiBgRunning = true;
                    updateHeaderAndDockMeta();
                    if (activeTab == TAB_HOME || activeTab == TAB_AI) renderActiveTab();
                }
                uiHandler.postDelayed(this, 850L);
            }
            else if (lastKnownAiBgRunning)
            {
                lastKnownAiBgRunning = false;
                updateHeaderAndDockMeta();
                updateHeaderTaskPill();
                refreshTaskCenterIfShowing(true);
                if (activeTab == TAB_HOME || activeTab == TAB_AI) renderActiveTab();
            }
        }
    };

    // RimCrow Dual-Pane Mod Manager draft state & real-time diagnostics
    private List<String> draftActiveOrder;
    private boolean modOrderDirty = false;
    private LauncherBackend.LoadOrderDiag lastModDiag;
    private String inactiveSearchQuery = "";
    private String activeSearchQuery = "";
    private String activeFilterMode = "all"; // "all" | "issues" | "dll"
    private boolean showModToolsDrawer = false;
    private boolean modsWorkspaceBuilt = false;
    private boolean inactiveSelectMode = false;
    private boolean activeSelectMode = false;
    private boolean inactiveRangeMode = false;
    private boolean activeRangeMode = false;
    private String inactiveAnchorNorm = null;
    private String activeAnchorNorm = null;
    private final java.util.LinkedHashSet<String> selectedInactiveNorms = new java.util.LinkedHashSet<String>();
    private final java.util.LinkedHashSet<String> selectedActiveNorms = new java.util.LinkedHashSet<String>();
    private final java.util.LinkedHashSet<String> swipeBaseInactiveSnapshot = new java.util.LinkedHashSet<String>();
    private final java.util.LinkedHashSet<String> swipeBaseActiveSnapshot = new java.util.LinkedHashSet<String>();
    private String pickedUpModNorm = null;
    private String recentlyMovedModNorm = null;
    private boolean updatingModFiltersUi = false;
    private String lastActiveSegFingerprint = "";
    private String lastModDirsFingerprint = "";
    private final List<LauncherBackend.ModInspectItem> filteredInactiveList = new ArrayList<LauncherBackend.ModInspectItem>();
    private final List<Integer> filteredActiveSlots = new ArrayList<Integer>();
    private java.util.Map<String, LauncherBackend.ModInspectItem> currentModLookupMap = new java.util.HashMap<String, LauncherBackend.ModInspectItem>();
    private final Runnable clearRecentMoveRunnable = new Runnable()
    {
        @Override public void run()
        {
            recentlyMovedModNorm = null;
            if (!isFinishing() && !isDestroyed() && activeAdapter != null) activeAdapter.notifyDataSetChanged();
        }
    };
    private TextView tvModCountMeta, tvModDirtyTag, tvModDiagBadge, tvMissingDeps;
    private TextView tvInactiveHeaderTitle, tvInactiveEmpty, btnInactiveRefresh, btnInactiveClear, btnInactiveMulti;
    private LinearLayout inactiveBatchBanner, activeBatchBanner;
    private TextView tvInactiveBatchMeta, btnInactiveSelectAll, btnInactiveRange, btnInactiveBatchEnable, btnInactiveEnableAll;
    private TextView tvActiveBatchMeta, btnActiveSelectAll, btnActiveRange, btnActiveBatchDisable, btnActiveMulti;
    private EditText etInactiveFilter;
    private DragReorderListView inactiveListView;
    private InactiveModAdapter inactiveAdapter;
    private TextView tvActiveHeaderTitle, btnActiveDiscard, tvPickupTitle, tvActiveEmpty, btnActiveClear;
    private LinearLayout pickupBanner, activeSegContainer;
    private EditText etActiveFilter;
    private DragReorderListView activeListView;
    private ActiveModAdapter activeAdapter;

    // AI Tools sub-mode ("translate" | "editor" | "logfix")
    private String aiSubMode = "translate";
    private String aiEditorModId = "";
    private String aiEditorQuery = "";
    private boolean aiEditorAiOnly = true;
    private boolean aiEditorDirty = true;
    private boolean aiEditorLoading = false;
    private int aiEditorGen = 0;
    private final ExecutorService aiEditorWorker = Executors.newSingleThreadExecutor();
    private String aiEditorError = "";
    private String aiEditorProgress = "";
    private int aiEditorShowLimit = 80;
    private String aiEditorFallbackFor = "";
    private TextView aiEditorStatusTv;
    private ProgressBar aiEditorProgressBar;
    private int aiEditorProgressPct = -1;
    private final java.util.LinkedHashMap<String, Integer> aiEditorModCounts = new java.util.LinkedHashMap<String, Integer>();
    private List<LauncherBackend.ModMeta> aiEditorModsCache = new ArrayList<LauncherBackend.ModMeta>();
    private List<LauncherBackend.EditableTranslationItem> aiEditorResults = new ArrayList<LauncherBackend.EditableTranslationItem>();
    private static LauncherBackend.LogErrorDigest lastLogDigest;
    private static String lastAiLogDiagnosis = "";
    private static String lastAiLogDiagModel = "";

    // Steam Workshop UI & ":workshop" background polling state
    private LauncherBackend.WorkshopStateSnapshot wsSnapshot = new LauncherBackend.WorkshopStateSnapshot();
    private String lastWsFingerprint = "";
    private String lastWsAuthFingerprint = "";
    private String lastWsAuthState = "";
    private boolean wsPreferCode = true;
    private boolean wsAutoUpdateCheckPending = false;
    private boolean wsServiceKnownRunning = false;
    private String wsDraftLinks = "";
    private String wsDraftAccount = "";
    private String wsDraftPassword = "";
    private String wsDraftCode = "";
    private String wsSearchQuery = "";
    private String wsFilterMode = "all"; // "all" | "updatable" | "installed" | "active" | "selected"
    private boolean wsWorkspaceBuilt = false;
    private boolean wsShortToolsExpanded = false;
    private final List<LauncherBackend.WorkshopItemInfo> wsFilteredItems = new ArrayList<LauncherBackend.WorkshopItemInfo>();
    private final ExecutorService wsThumbLoader = Executors.newFixedThreadPool(3);
    private final ExecutorService wsMetaLoader = Executors.newSingleThreadExecutor();
    private final android.util.LruCache<String, android.graphics.Bitmap> wsThumbCache =
        new android.util.LruCache<String, android.graphics.Bitmap>(8192)
        {
            @Override protected int sizeOf(String key, android.graphics.Bitmap value)
            {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
    private final java.util.Set<String> wsThumbFailedSet =
        java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    private final java.util.Map<String, LauncherBackend.WorkshopPublicMeta> wsHydratedMeta =
        new java.util.concurrent.ConcurrentHashMap<String, LauncherBackend.WorkshopPublicMeta>();
    private final java.util.Set<String> wsMetaQueriedIds =
        java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    private final java.util.LinkedHashSet<String> wsMetaPendingIds = new java.util.LinkedHashSet<String>();
    private boolean wsMetaFlushScheduled = false;
    private volatile java.util.Map<String, File> localModDirBySteamId = new java.util.HashMap<String, File>();
    private volatile boolean scanningWsLocalDirs = false;

    private LinearLayout wsAuthBodySlot, wsNetBodySlot, wsFilterChipRow, wsStatusBarWrap;
    private TextView wsAuthBadge, wsNetBadge, wsQueueTitleTv, wsQueueBusyTag, wsDownloadBtn, wsCancelBtn, wsStatusTv, wsQueueEmptyTv;
    private ProgressBar wsOverallProgressBar;
    private EditText wsLinksEdit, wsSearchEdit;
    private ListView wsQueueListView;
    private WorkshopQueueAdapter wsQueueAdapter;

    private volatile boolean workshopPollInFlight = false;
    private final ExecutorService wsPollWorker = Executors.newSingleThreadExecutor();

    private boolean pendingModRefresh;
    private final Runnable workshopPollTicker = new Runnable()
    {
        @Override public void run()
        {
            if (!launcherResumed || isFinishing() || isDestroyed()) return;
            if (workshopPollInFlight)
            {
                uiHandler.postDelayed(this, 600L);
                return;
            }
            workshopPollInFlight = true;
            final Context appCtx = getApplicationContext();
            final boolean autoPendingSnapshot = wsAutoUpdateCheckPending;
            try
            {
                wsPollWorker.execute(new Runnable()
            {
                @Override public void run()
                {
                    final boolean svcRunning;
                    final boolean dirty;
                    final LauncherBackend.WorkshopStateSnapshot fresh;
                    final String fp;
                    try
                    {
                        svcRunning = isProcessRunning(":workshop");
                        dirty = LauncherBackend.checkAndConsumeModsDirtyFlag(appCtx);
                        fresh = LauncherBackend.readWorkshopState(appCtx);
                        fp = computeWorkshopFingerprint(svcRunning, fresh);
                    }
                    finally
                    {
                        workshopPollInFlight = false;
                    }
                    uiHandler.post(new Runnable()
                    {
                        @Override public void run()
                        {
                            if (isFinishing() || isDestroyed()) return;
                            if (!launcherResumed) {
                                if (dirty) pendingModRefresh = true;
                                return;
                            }
                            if (dirty)
                            {
                                refreshStatsAsync();
                                refreshModIndexAsync(true);
                                refreshLocalWorkshopDirsAsync();
                            }
                            if (svcRunning && fresh != null && fresh.valid)
                            {
                                if (autoPendingSnapshot && wsAutoUpdateCheckPending && "Online".equals(fresh.sessionState) && !fresh.busy)
                                {
                                    wsAutoUpdateCheckPending = false;
                                    try
                                    {
                                        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date());
                                        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("ws_auto_check_day", today).apply();
                                    }
                                    catch (Throwable ignored) {}
                                    sendWsSimpleCmd("check_updates");
                                }
                                else if (autoPendingSnapshot && wsAutoUpdateCheckPending && ("SignedOut".equals(fresh.sessionState) || "Off".equals(fresh.sessionState)))
                                {
                                    wsAutoUpdateCheckPending = false;
                                }
                            }
                            boolean validFresh = fresh != null && fresh.valid;
                            boolean shouldTick = (activeTab == TAB_WORKSHOP) || svcRunning || (validFresh && fresh.busy) || wsAutoUpdateCheckPending;
                            if ((validFresh || wsSnapshot == null || !svcRunning) && (!fp.equals(lastWsFingerprint) || svcRunning != wsServiceKnownRunning))
                            {
                                lastWsFingerprint = fp;
                                wsServiceKnownRunning = svcRunning;
                                if (validFresh || wsSnapshot == null) wsSnapshot = fresh;
                                updateHeaderAndDockMeta();
                                updateHeaderTaskPill();
                                refreshTaskCenterIfShowing(false);
                                if (activeTab == TAB_WORKSHOP)
                                {
                                    if (wsWorkspaceBuilt) updateWorkshopTabInPlace();
                                    else renderActiveTab();
                                }
                                else if (activeTab == TAB_HOME && !(getCurrentFocus() instanceof EditText))
                                {
                                    // Byte counts and transfer rates only affect the header. Do not
                                    // rebuild the overview or interrupt a drag on each download poll.
                                    boolean busy = svcRunning && wsSnapshot != null && wsSnapshot.busy;
                                    String account = wsSnapshot == null ? "" : wsSnapshot.account;
                                    if (homeWorkshopBusy != busy || homeWorkshopOnline != svcRunning ||
                                        !TextUtils.equals(homeWorkshopAccount, account) ||
                                        homeWorkshopUpdates != LauncherBackend.countWorkshopOutdated(wsSnapshot))
                                        renderActiveTab();
                                }
                            }
                            if (shouldTick)
                            {
                                uiHandler.removeCallbacks(workshopPollTicker);
                                uiHandler.postDelayed(workshopPollTicker, svcRunning ? 600L : 1400L);
                            }
                        }
                    });
                }
                });
            }
            catch (Throwable ignored)
            {
                workshopPollInFlight = false;
            }
        }
    };

    // Directory Explorer & Inspector state (disk-cached, zero unwanted rescan!)
    private LauncherBackend.StorageBreakdown storageBreakdown;
    private volatile boolean scanningStorage = false;
    private File currentBrowseDir;
    private String fileFilterQuery = "";
    private boolean showAllBrowseEntries = false;
    private boolean fileMultiSelectMode = false;
    private boolean fileRangeMode = false;
    private String fileAnchorPath = null;
    private volatile boolean fileBatchBusy = false;
    private final java.util.LinkedHashSet<String> selectedFilePaths = new java.util.LinkedHashSet<String>();
    private final java.util.LinkedHashSet<String> fileSwipeBaseSelected = new java.util.LinkedHashSet<String>();
    private String cachedBrowseDirPath = "";
    private List<LauncherBackend.FileEntry> cachedBrowseEntries = null;
    private final List<LauncherBackend.FileEntry> filteredFileEntries = new ArrayList<LauncherBackend.FileEntry>();
    private volatile boolean browseLoading = false;
    private String filesSubView = "browse"; // "browse" | "backups" | "tex" | "quick"
    private boolean filesWorkspaceBuilt = false;
    private String libraryPane = "saves";
    private String compactFilesPane = "browse"; // "browse" | "storage"
    private LinearLayout filesViewportContainer;
    private LinearLayout filesCompactSwitchRow;
    private ScrollView filesLeftScrollRef;
    private LinearLayout filesStorageCardSlot;
    private LinearLayout filesRightPaneRef;
    private TextView btnFileMulti, btnFileUp, btnFileSysOpen;
    private TextView tvFilePathPill, tvFileEmpty;
    private EditText etFileFilter;
    private TextView btnFileFilterClear;
    private LinearLayout fileBatchBanner;
    private TextView tvFileBatchMeta, btnFileSelectAll, btnFileRange, btnFileInvert, btnFileClearSel;
    private TextView btnFileExportZip, btnFileBackupZip, btnFileDeleteBatch;
    private DragReorderListView fileListView;
    private FileBrowserAdapter fileBrowserAdapter;
    private final SimpleDateFormat fileListSdf = new SimpleDateFormat("MM/dd HH:mm", Locale.US);
    private List<LauncherBackend.ModInspectItem> modInspectCache;
    private final java.util.Map<String, String> modFolderNameMap = new java.util.HashMap<String, String>();
    private volatile boolean indexingMods = false;
    private String modFilterMode = "all"; // retained for helper compatibility
    private String modSearchQuery = "";
    private boolean showAllModItems = false;

    // RimCrow Mod Preview Thumbnail Cache (4 MB RGB_565 cap, async 2-thread loader)
    private final ExecutorService thumbLoader = Executors.newFixedThreadPool(2);
    private final android.util.LruCache<String, android.graphics.Bitmap> modThumbCache =
        new android.util.LruCache<String, android.graphics.Bitmap>(4096)
        {
            @Override protected int sizeOf(String key, android.graphics.Bitmap value)
            {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
    private final java.util.Set<String> modNoPreviewSet =
        java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    private FrameLayout rootFrame;
    private GuideSpotlightOverlay guideOverlayRef;
    private View guideTargetTopBar;
    private View guideTargetHero;
    private View guideTargetVerHeader;
    private View guideTargetModsBar;
    private View guideTargetWsCard;
    private View guideTargetAiBar;
    private AmbientBackdropView backdrop;
    private LinearLayout mainShellRef;
    private LinearLayout contentContainer;
    private ScrollView contentScroll;
    private LinearLayout modsViewportContainer;
    private LinearLayout workshopViewportContainer;
    private View dockScrimRef;
    private FrameLayout dockFrameRef;
    private HomeLayout layoutDraft;
    private HomeEditor board;
    private View editStrip;
    private static final String[] CARDS = { "启用模组", "游戏存档", "可用内存", "智能汉化", "创意工坊", "数据目录" };
    private MovableGrid dashboard;
    private TextView homeAiCount, homeAiHint;
    private int homeWorkshopUpdates;
    private boolean homeWorkshopOnline, homeWorkshopBusy;
    private String homeWorkshopAccount = "";
    private boolean homeRefreshDeferred;
    private HorizontalScrollView dockScrollRef;
    private LaunchSplashOverlay splashOverlayRef;

    private int insetLeft = 0, insetTop = 0, insetRight = 0, insetBottom = 0;
    private int lastLayoutWidthDp = 0, lastLayoutHeightDp = 0;
    private float lastLayoutFontScale = 1f;
    private int advancedTabIndex = 0;
    private Dialog activeAdvDialog;
    private Runnable activeAdvRebuild;
    private boolean wsPortraitToolsExpanded = true;
    private String compactModsPane = "active"; // "active" | "inactive"
    private String compactWsPane = "discover";
    private WorkshopBrowser wsBrowser;
    private final ModUpdateController modUpdates = new ModUpdateController(this, statsWorker);
    private final WorkshopBrowser.Discovery wsDiscovery = new WorkshopBrowser.Discovery();
    private static final String[] WS_PANES = {"discover","subscriptions","queue","updates","account"};
    private final TextView[] wsTabs = new TextView[WS_PANES.length];
    private LinearLayout modsLeftPaneRef, modsRightPaneRef, modsCompactSwitchRow;
    private TextView btnCompactModsActive, btnCompactModsInactive;
    private ScrollView wsLeftScrollRef;
    private LinearLayout wsQueueCardRef, wsCompactSwitchRow;


    private TextView headerVersionPill;
    private TextView headerLaunchBtn;
    private LinearLayout headerTaskPill;
    private View headerTaskDot;
    private TextView headerTaskTitle;
    private TextView headerTaskPct;
    private FrameLayout headerTaskBarWrap;
    private View headerTaskBarFill;
    private ValueAnimator headerTaskIndetAnim;
    private float headerTaskBarFraction = 0f;
    private boolean headerTaskBarIndeterminate = false;
    private float headerTaskIndetPhase = 0f;
    private int headerTaskBarColor = 0;
    private Dialog taskCenterDialog;
    private LinearLayout taskCenterBody;
    private TextView taskCenterMeta;
    private long lastTaskCenterRefreshMs = 0L;
    private boolean taskCenterRefreshQueued = false;
    private final Runnable taskCenterQueuedRunnable = new Runnable()
    {
        @Override public void run()
        {
            taskCenterRefreshQueued = false;
            refreshTaskCenterIfShowing(true);
        }
    };
    private final LauncherTaskManager.Listener taskListener = new LauncherTaskManager.Listener()
    {
        @Override public void onTasksChanged()
        {
            if (isFinishing() || isDestroyed()) return;
            if (statsRefreshPending && !LauncherTaskManager.hasExclusiveGameCoreTask()) refreshStatsAsync();
            updateHeaderTaskPill();
            updateHeaderAndDockMeta();
            refreshTaskCenterIfShowing(false);
            if (activeTab == TAB_AI)
            {
                if (!(getCurrentFocus() instanceof EditText))
                {
                    LauncherTaskManager.TaskItem aiScan = LauncherTaskManager.findRunningByKey("ai_scan");
                    if (aiScan != null && !AiTranslateService.running && liveAiProgressBar != null)
                    {
                        LauncherUi.animateProgress(liveAiProgressBar, Math.max(0, Math.min(100, aiScan.progress)));
                        if (liveAiSubline != null && aiScan.status != null) liveAiSubline.setText(aiScan.status);
                    }
                }
            }
        }
    };
    private final LinearLayout[] dockItems = new LinearLayout[6];
    private final TextView[] dockLabels = new TextView[6];
    private final TextView[] dockBadges = new TextView[6];

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        LauncherTaskManager.initStorage(this);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        if (!LauncherBackend.recoverVersionSwitch(this) && !LauncherTaskManager.hasExclusiveGameCoreTask()) {
            android.widget.Toast.makeText(this,"上次切换未完成，已保护原文件。退出其他任务后重试",android.widget.Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        Intent launchIntent = getIntent();
        boolean explicitLauncher = launchIntent != null && (
            launchIntent.getIntExtra(EXTRA_OPEN_TAB, -1) >= 0
            || launchIntent.getBooleanExtra(EXTRA_PROMPT_IMPORT_GAME, false)
            || launchIntent.getBooleanExtra(EXTRA_FORCE_LAUNCHER, false));
        if (!explicitLauncher && LauncherBackend.isGameProcessRunning(this))
        {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
            handedOffToGame = true;
            finish();
            overridePendingTransition(0, 0);
            return;
        }

        aliveInstances.incrementAndGet();
        countedAlive = true;
        activeInstanceRef = new WeakReference<LauncherActivity>(this);

        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        selectedTexMaxDim = sp.getInt("tex_max_dim", 1024);
        aiBatchSize = sp.getInt("ai_batch", 25);
        aiDetectedProvider = sp.getString("ai_provider", "");
        pal = LauncherUi.currentPalette(this);
        try
        {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null && am.getMemoryClass() < 192)
            {
                modThumbCache.resize(2048);
                wsThumbCache.resize(4096);
            }
        }
        catch (Throwable ignored) {}
        if (Build.VERSION.SDK_INT >= 28 && getWindow() != null)
        {
            try
            {
                WindowManager.LayoutParams wlp = getWindow().getAttributes();
                wlp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                getWindow().setAttributes(wlp);
            }
            catch (Throwable ignored) {}
        }
        stats = LauncherBackend.collectStartupStats(this);

        if (getIntent() != null)
        {
            int reqTab = getIntent().getIntExtra(EXTRA_OPEN_TAB, -1);
            if (reqTab >= 0 && reqTab <= TAB_FILES) activeTab = reqTab;
            if (reqTab == TAB_WORKSHOP && launchIntent.getBooleanExtra("workshop_queue",false)) compactWsPane = "queue";
        }

        buildRootView();
        applySystemBarColors();
        if (activeTab == TAB_WORKSHOP) refreshLocalWorkshopDirsAsync();
        renderActiveTab();
        skipNextResumeRender = true;

        boolean openedForImport = getIntent() != null && getIntent().getBooleanExtra(EXTRA_PROMPT_IMPORT_GAME, false);
        if (openedForImport)
        {
            promptImportGameMode(false);
        }
        else if (!splashPlayedThisProcess && sp.getBoolean("splash_enabled", true))
        {
            splashPlayedThisProcess = true;
            showLaunchSplash();
        }
        else
        {
            maybeShowFirstLaunchGuide();
        }
        uiHandler.postDelayed(new Runnable()
        {
            @Override public void run() { maybeTriggerDailyWorkshopUpdateCheck(); }
        }, 2400L);
    }

    @Override
    protected void onNewIntent(Intent intent)
    {
        super.onNewIntent(intent);
        layoutDraft = null;
        setIntent(intent);
        if (intent != null)
        {
            int reqTab = intent.getIntExtra(EXTRA_OPEN_TAB, -1);
            if (reqTab == TAB_WORKSHOP && intent.getBooleanExtra("workshop_queue",false)) compactWsPane = "queue";
            if (reqTab >= 0 && reqTab <= TAB_FILES) switchTab(reqTab);
            if (reqTab == TAB_WORKSHOP && wsWorkspaceBuilt) updateWorkshopTabInPlace();
            if (intent.getBooleanExtra(EXTRA_PROMPT_IMPORT_GAME, false)) promptImportGameMode(false);
        }
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        launcherResumed = true;
        if (activeTab == TAB_HOME && currentPanorama != null) requestColonyArt();
        if (pendingModRefresh) {
            pendingModRefresh = false;
            refreshModIndexAsync(true);
            refreshLocalWorkshopDirsAsync();
        }
        activeInstanceRef = new WeakReference<LauncherActivity>(this);
        LauncherTaskManager.addListener(taskListener);
        refreshStatsAsync();
        lastKnownAiBgRunning = AiTranslateService.running;
        if (AiTranslateService.latestScanResult != null && lastAiScan.isEmpty())
        {
            lastAiScan = AiTranslateService.latestScanResult;
        }
        wsServiceKnownRunning = isProcessRunning(":workshop");
        if (activeTab == TAB_WORKSHOP || wsServiceKnownRunning)
        {
            wsSnapshot = LauncherBackend.readWorkshopState(this);
        }
        updateHeaderAndDockMeta();
        updateHeaderTaskPill();
        refreshTaskCenterIfShowing(true);
        if (activeAdvDialog != null && activeAdvDialog.isShowing() && activeAdvRebuild != null)
        {
            activeAdvRebuild.run();
        }
        if (skipNextResumeRender)
        {
            skipNextResumeRender = false;
        }
        else if (activeTab == TAB_HOME || (activeTab == TAB_FILES && "tex".equals(filesSubView)))
        {
            renderActiveTab();
        }
        if (AiTranslateService.running || lastKnownAiBgRunning)
        {
            uiHandler.removeCallbacks(aiPollTicker);
            uiHandler.postDelayed(aiPollTicker, 350L);
        }
        if (activeTab == TAB_WORKSHOP || wsServiceKnownRunning)
        {
            uiHandler.removeCallbacks(workshopPollTicker);
            uiHandler.postDelayed(workshopPollTicker, 300L);
        }
    }

    @Override
    protected void onPause()
    {
        launcherResumed = false;
        LauncherTaskManager.removeListener(taskListener);
        stopTaskPillIndetAnim();
        uiHandler.removeCallbacks(taskCenterQueuedRunnable);
        taskCenterRefreshQueued = false;
        uiHandler.removeCallbacks(aiPollTicker);
        uiHandler.removeCallbacks(workshopPollTicker);
        super.onPause();
    }

    @Override
    public void onTrimMemory(int level)
    {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN)
        {
            modThumbCache.evictAll();
            wsThumbCache.evictAll();
            if (!launcherResumed) {
                colonyArt = null;
                if (currentPanorama != null) currentPanorama.setImage(null);
            }
        }
    }

    @Override
    protected void onDestroy()
    {
        layoutDraft = null;
        if (countedAlive)
        {
            aliveInstances.decrementAndGet();
            countedAlive = false;
        }
        LauncherTaskManager.removeListener(taskListener);
        stopTaskPillIndetAnim();
        if (taskCenterDialog != null)
        {
            try { if (taskCenterDialog.isShowing()) taskCenterDialog.dismiss(); } catch (Throwable ignored) {}
            taskCenterDialog = null;
        }
        uiHandler.removeCallbacks(taskCenterQueuedRunnable);
        uiHandler.removeCallbacks(aiPollTicker);
        uiHandler.removeCallbacks(workshopPollTicker);
        uiHandler.removeCallbacks(wsMetaFlushRunnable);
        try { wsPollWorker.shutdownNow(); } catch (Throwable ignored) {}
        statsWorker.shutdownNow();
        aiEditorWorker.shutdownNow();
        thumbLoader.shutdownNow();
        if (wsBrowser != null) wsBrowser.close();
        wsThumbLoader.shutdownNow();
        wsMetaLoader.shutdownNow();
        modThumbCache.evictAll();
        wsThumbCache.evictAll();
        if (geminiAvatarBmp != null && !geminiAvatarBmp.isRecycled())
        {
            geminiAvatarBmp.recycle();
            geminiAvatarBmp = null;
        }
        if (baAronaBmp != null && !baAronaBmp.isRecycled())
        {
            baAronaBmp.recycle();
            baAronaBmp = null;
        }
        if (baPlanaBmp != null && !baPlanaBmp.isRecycled())
        {
            baPlanaBmp.recycle();
            baPlanaBmp = null;
        }
        if (rootFrame != null) rootFrame.removeAllViews();
        super.onDestroy();
        if (handedOffToGame && !isAnyInstanceAlive() && !AiTranslateService.running && !LauncherTaskManager.hasRunningTasks())
        {
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable()
            {
                @Override public void run()
                {
                    if (!isAnyInstanceAlive() && !AiTranslateService.running && !LauncherTaskManager.hasRunningTasks())
                    {
                        android.os.Process.killProcess(android.os.Process.myPid());
                    }
                }
            }, 900L);
        }
    }

    private void showLaunchSplash()
    {
        if (rootFrame == null) return;
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        String phrase = sp.getString("splash_text", DEFAULT_SPLASH_TEXT);
        String style = sp.getString("splash_style", LaunchSplashOverlay.STYLE_DEFAULT);
        int barCol = LaunchSplashOverlay.STYLE_DEFAULT.equals(style) ? 0xFF131210
            : (LaunchSplashOverlay.STYLE_SCHALE_SHITTIM.equals(style) ? 0xFF0A1224
            : (LaunchSplashOverlay.STYLE_ORBITAL_DROP.equals(style) ? 0xFF090C11 : 0xFF12132A));
        if (Build.VERSION.SDK_INT >= 21)
        {
            getWindow().setStatusBarColor(barCol);
            getWindow().setNavigationBarColor(barCol);
        }
        if (Build.VERSION.SDK_INT >= 23)
        {
            View decor = getWindow().getDecorView();
            int flags = decor.getSystemUiVisibility();
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decor.setSystemUiVisibility(flags);
        }
        LaunchSplashOverlay overlay = new LaunchSplashOverlay(this, style, phrase, shortVersion(stats != null ? stats.gameVersion : "1.7"), new Runnable()
        {
            @Override public void run()
            {
                splashOverlayRef = null;
                if (!isFinishing() && !isDestroyed())
                {
                    applySystemBarColors();
                    maybeShowFirstLaunchGuide();
                }
            }
        });
        splashOverlayRef = overlay;
        overlay.setPadding(insetLeft, insetTop, insetRight, insetBottom);
        overlay.setElevation(LauncherUi.dp(this, 28f));
        rootFrame.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.start();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig)
    {
        super.onConfigurationChanged(newConfig);

        if (isFinishing() || isDestroyed()) return;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int curW = Math.round(dm.widthPixels / Math.max(0.5f, dm.density));
        int curH = Math.round(dm.heightPixels / Math.max(0.5f, dm.density));
        float curFs = newConfig != null ? newConfig.fontScale : 1f;
        if (Math.abs(curW - lastLayoutWidthDp) >= 24 || Math.abs(curH - lastLayoutHeightDp) >= 24
            || Math.abs(curFs - lastLayoutFontScale) >= 0.05f)
        {
            buildRootView();
            applySystemBarColors();
            if (activeTab == TAB_WORKSHOP) refreshLocalWorkshopDirsAsync();
            renderActiveTab();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus)
    {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && pal != null && !isFinishing() && !isDestroyed())
        {
            applySystemBarColors();
        }
    }

    @SuppressWarnings("deprecation")
    private void applySystemBarColors()
    {
        Window win = getWindow();
        if (win == null || pal == null) return;
        try
        {
            if (Build.VERSION.SDK_INT >= 30)
            {
                win.setDecorFitsSystemWindows(false);
            }
        }
        catch (Throwable ignored) {}
        try
        {
            if (Build.VERSION.SDK_INT >= 21)
            {
                win.setStatusBarColor(0x00000000);
                win.setNavigationBarColor(0x00000000);
            }
        }
        catch (Throwable ignored) {}
        try
        {
            if (Build.VERSION.SDK_INT >= 23)
            {
                View decor = win.getDecorView();
                if (decor != null)
                {
                    int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
                    if (!pal.dark)
                    {
                        flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                        if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                    decor.setSystemUiVisibility(flags);
                }
            }
        }
        catch (Throwable ignored) {}
    }

    private void toggleAppearance(boolean dark)
    {
        ThemeMode.save(getSharedPreferences(PREFS, MODE_PRIVATE),pal.uiStyle,dark);
        pal = LauncherUi.currentPalette(this);
        applySystemBarColors();
        buildRootView();
        if (activeTab == TAB_WORKSHOP) refreshLocalWorkshopDirsAsync();
        renderActiveTab();
    }

    private static String normalizeUiStyle(String style)
    {
        if ("gemini".equals(style)) return "gemini";
        if ("ba".equals(style)) return "ba";
        return "default";
    }

    private static String uiStyleLabel(String style, boolean dark)
    {
        if ("gemini".equals(style)) return "双子星";
        if ("ba".equals(style)) return dark ? "夏莱 · 普拉娜" : "夏莱 · 阿罗娜";
        return "默认极简";
    }

    private static String bgPresetLabel(String preset, boolean dark)
    {
        if ("arona_sky".equals(preset)) return "阿罗娜 · 晴空蚀刻";
        if ("plana_night".equals(preset)) return "普拉娜 · 深夜绯环";
        if ("schale_duo".equals(preset)) return "夏莱 · 双人蚀刻";
        if ("custom".equals(preset)) return "自定义壁纸";
        if ("vector".equals(preset)) return "纯净矢量背景（无背景图）";
        return "跟随界面风格与明暗";
    }

    private void syncBackdropFromPrefs()
    {
        if (backdrop == null || pal == null) return;
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        String preset = sp.getString("ba_bg_style", "auto");
        long stamp = sp.getLong("custom_wallpaper_ver", 0L);
        int opacity = sp.getInt("custom_bg_opacity", 100);
        int dim = sp.getInt("custom_bg_dim", 16);
        String customPath = LauncherBackend.hasCustomWallpaper(this)
            ? LauncherBackend.customWallpaperFile(this).getAbsolutePath() : "";
        backdrop.setTheme(pal.dark, pal.uiStyle, preset, customPath, stamp, opacity, dim);
    }

    private void applyBgPreset(String preset)
    {
        String clean = ("arona_sky".equals(preset) || "plana_night".equals(preset)
            || "schale_duo".equals(preset) || "vector".equals(preset) || "custom".equals(preset)) ? preset : "auto";
        if ("custom".equals(clean) && !LauncherBackend.hasCustomWallpaper(this))
        {
            pickCustomWallpaper();
            return;
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("ba_bg_style", clean).apply();
        syncBackdropFromPrefs();
        renderActiveTab();
        toast("已切换背景：" + bgPresetLabel(clean, pal.dark));
    }

    private void pickCustomWallpaper()
    {
        try
        {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, REQ_PICK_WALLPAPER);
        }
        catch (Throwable e)
        {
            toast("无法打开图片选择器");
        }
    }

    private void importCustomWallpaperFromUri(final Uri uri)
    {
        final Context appCtx = getApplicationContext();
        toast("正在导入自定义壁纸…");
        new Thread(new Runnable()
        {
            @Override public void run()
            {
                final String err = LauncherBackend.saveCustomWallpaper(appCtx, uri);
                runOnUiThread(new Runnable()
                {
                    @Override public void run()
                    {
                        if (isFinishing() || isDestroyed()) return;
                        if (err != null)
                        {
                            toast(err);
                            return;
                        }
                        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
                        sp.edit()
                            .putString("ba_bg_style", "custom")
                            .putLong("custom_wallpaper_ver", System.currentTimeMillis())
                            .apply();
                        syncBackdropFromPrefs();
                        renderActiveTab();
                        toast("自定义壁纸已导入并启用");
                    }
                });
            }
        }, "ImportWallpaper").start();
    }

    private void showCustomWallpaperTuningDialog()
    {
        final SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        final int origOpacity = sp.getInt("custom_bg_opacity", 100);
        final int origDim = sp.getInt("custom_bg_dim", 16);
        final int[] curOpacity = { origOpacity };
        final int[] curDim = { origDim };

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        final TextView opLabel = LauncherUi.text(this, "壁纸不透明度：" + origOpacity + "%", 13.5f, pal.label, true);
        box.addView(opLabel);
        final android.widget.SeekBar opSeek = new android.widget.SeekBar(this);
        opSeek.setMax(80);
        opSeek.setProgress(Math.max(0, Math.min(80, origOpacity - 20)));
        opSeek.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener()
        {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int p, boolean fromUser)
            {
                curOpacity[0] = 20 + p;
                opLabel.setText("壁纸不透明度：" + curOpacity[0] + "%");
                if (backdrop != null) backdrop.setCustomTuning(curOpacity[0], curDim[0]);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {}
        });
        box.addView(opSeek);

        box.addView(LauncherUi.vGap(this, 10));
        final TextView dimLabel = LauncherUi.text(this, "阅读保护遮罩：" + origDim + "%", 13.5f, pal.label, true);
        box.addView(dimLabel);
        final android.widget.SeekBar dimSeek = new android.widget.SeekBar(this);
        dimSeek.setMax(80);
        dimSeek.setProgress(Math.max(0, Math.min(80, origDim)));
        dimSeek.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener()
        {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int p, boolean fromUser)
            {
                curDim[0] = p;
                dimLabel.setText("阅读保护遮罩：" + curDim[0] + "%");
                if (backdrop != null) backdrop.setCustomTuning(curOpacity[0], curDim[0]);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {}
        });
        box.addView(dimSeek);

        box.addView(LauncherUi.vGap(this, 6));
        box.addView(LauncherUi.text(this, "提示：深色模式自动叠压暗幕，浅色模式自动叠柔白遮罩，以保证文字清晰可读。", 12f, pal.secondary, false));

        final boolean[] saved = { false };
        LauncherUi.showAppleDialog(this, "调整自定义壁纸", "拖动滑块实时预览背景效果：", box, "保存", false,
            new Runnable()
            {
                @Override public void run()
                {
                    saved[0] = true;
                    sp.edit()
                        .putInt("custom_bg_opacity", curOpacity[0])
                        .putInt("custom_bg_dim", curDim[0])
                        .apply();
                    syncBackdropFromPrefs();
                    renderActiveTab();
                    toast("壁纸显示参数已保存");
                }
            },
            "取消",
            new Runnable()
            {
                @Override public void run()
                {
                    if (!saved[0] && backdrop != null) backdrop.setCustomTuning(origOpacity, origDim);
                }
            });
    }

    private void showBgPresetPickerDialog()
    {
        final SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        final String cur = sp.getString("ba_bg_style", "auto");
        final boolean hasCustom = LauncherBackend.hasCustomWallpaper(this);
        List<String> labels = new ArrayList<String>();
        final List<String> vals = new ArrayList<String>();
        labels.add("跟随界面风格（夏莱壁纸随明暗切换）"); vals.add("auto");
        labels.add("阿罗娜 · 晴空蚀刻壁纸"); vals.add("arona_sky");
        labels.add("普拉娜 · 深夜绯环壁纸"); vals.add("plana_night");
        labels.add("夏莱 · 双人同屏蚀刻壁纸（随明暗切换）"); vals.add("schale_duo");
        labels.add("纯净矢量蓝图（不加载壁纸图片）"); vals.add("vector");
        labels.add(hasCustom ? "自定义壁纸（使用已导入图片）" : "自定义壁纸（从相册 / 文件选择）"); vals.add("custom");
        if (hasCustom)
        {
            labels.add("重新选择自定义图片…"); vals.add("__pick__");
            labels.add("调整壁纸不透明度与阅读遮罩…"); vals.add("__tune__");
            labels.add("清除已导入的自定义壁纸"); vals.add("__clear__");
        }
        int sel = 0;
        for (int i = 0; i < vals.size(); i++) if (vals.get(i).equals(cur)) { sel = i; break; }
        LauncherUi.showAppleChoiceListDialog(this, "选择启动器背景图", "支持内置蚀刻壁纸与本地 JPG / PNG / WebP 自定义图片", labels, sel, new LauncherUi.ChoiceListener()
        {
            @Override public void onPick(int index)
            {
                if (index < 0 || index >= vals.size()) return;
                String act = vals.get(index);
                if ("__pick__".equals(act)) { pickCustomWallpaper(); return; }
                if ("__tune__".equals(act)) { showCustomWallpaperTuningDialog(); return; }
                if ("__clear__".equals(act))
                {
                    LauncherBackend.clearCustomWallpaper(LauncherActivity.this);
                    if ("custom".equals(sp.getString("ba_bg_style", "auto")))
                    {
                        sp.edit().putString("ba_bg_style", "auto").putLong("custom_wallpaper_ver", 0L).apply();
                    }
                    else
                    {
                        sp.edit().putLong("custom_wallpaper_ver", 0L).apply();
                    }
                    syncBackdropFromPrefs();
                    renderActiveTab();
                    toast("已清除自定义壁纸");
                    return;
                }
                if (!act.equals(cur) || "custom".equals(act))
                {
                    applyBgPreset(act);
                }
            }
        });
    }

    private void toggleUiStyle(String style)
    {
        String clean = normalizeUiStyle(style);
        ThemeMode.select(getSharedPreferences(PREFS, MODE_PRIVATE),clean);
        pal = LauncherUi.currentPalette(this);
        applySystemBarColors();
        buildRootView();
        if (activeTab == TAB_WORKSHOP) refreshLocalWorkshopDirsAsync();
        renderActiveTab();
    }

    private static String splashStyleLabel(String style)
    {
        if (LaunchSplashOverlay.STYLE_SCHALE_SHITTIM.equals(style)) return "夏莱 · 什亭之匣";
        if (LaunchSplashOverlay.STYLE_ORBITAL_DROP.equals(style)) return "轨道空投 · 坠落信标";
        if (LaunchSplashOverlay.STYLE_GEMINI_STARLIGHT.equals(style)) return "双子星 · 异色瞳星芒";
        if (LaunchSplashOverlay.STYLE_GEMINI_DESK.equals(style)) return "双子星 · 深夜写码桌";
        return "默认 · 战术星徽";
    }

    private void showSplashStylePickerDialog()
    {
        final SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        final String[] styles = {
            LaunchSplashOverlay.STYLE_DEFAULT,
            LaunchSplashOverlay.STYLE_SCHALE_SHITTIM,
            LaunchSplashOverlay.STYLE_ORBITAL_DROP,
            LaunchSplashOverlay.STYLE_GEMINI_STARLIGHT,
            LaunchSplashOverlay.STYLE_GEMINI_DESK
        };
        List<String> labels = new ArrayList<String>();
        labels.add("默认 · 战术星徽（极简 3.35s）");
        labels.add("夏莱 · 什亭之匣（双蚀刻光环 3.2s）");
        labels.add("轨道空投 · 坠落信标（科幻矢量 2.8s）");
        labels.add("双子星 · 异色瞳星芒（全画幅 4.2s）");
        labels.add("双子星 · 深夜写码桌（极简快启 2.6s）");
        String cur = sp.getString("splash_style", LaunchSplashOverlay.STYLE_DEFAULT);
        int sel = 0;
        for (int i = 0; i < styles.length; i++)
        {
            if (styles[i].equals(cur)) { sel = i; break; }
        }
        LauncherUi.showAppleChoiceListDialog(this, "选择开机冷启动样式", "全部启动动画均可轻点跳过，且同步至游戏冷启动", labels, sel, new LauncherUi.ChoiceListener()
        {
            @Override public void onPick(int index)
            {
                if (index < 0 || index >= styles.length) return;
                String picked = styles[index];
                sp.edit().putString("splash_style", picked).apply();
                LauncherBackend.syncCrossProcessSplashConfig(
                    LauncherActivity.this,
                    sp.getBoolean("splash_enabled", true),
                    picked,
                    sp.getString("splash_text", DEFAULT_SPLASH_TEXT));
                toast("冷启动样式已切为「" + splashStyleLabel(picked) + "」");
                renderActiveTab();
            }
        });
    }

    // Keep in-tab navigation when switching via the dock, without stacking dock taps.
    private void switchTab(int idx)
    {
        if (idx == activeTab) return;
        history.pause(currentPage());
        wsDiscovery.clearModSearch();
        displayTab(idx);
        history.resume(currentPage());
    }

    private void displayTab(int idx)
    {
        if (activeTab != idx)
        {
            if (layoutDraft != null) {
                layoutDraft.save(getSharedPreferences(PREFS, MODE_PRIVATE));
                layoutDraft = null;
            }
            final int dir = idx > activeTab ? 1 : -1;
            activeTab = idx;
            updateHeaderAndDockMeta();
            if (swipeFrame != null) swipeFrame.resetChildren();
            updateDockSelection();
            if (backdrop != null) backdrop.transitionToTab(idx);
            if (idx == TAB_WORKSHOP)
            {
                wsServiceKnownRunning = isProcessRunning(":workshop");
                wsSnapshot = LauncherBackend.readWorkshopState(this);
                lastWsFingerprint = computeWorkshopFingerprint(wsServiceKnownRunning, wsSnapshot);
                refreshLocalWorkshopDirsAsync();
                uiHandler.removeCallbacks(workshopPollTicker);
                uiHandler.postDelayed(workshopPollTicker, 250L);
            }
            renderActiveTab();
            boolean isModsViewport = (idx == TAB_MODS && !showModToolsDrawer);
            boolean isWsViewport = (idx == TAB_WORKSHOP);
            boolean isFilesViewport = (idx == TAB_FILES && "browse".equals(filesSubView));
            View animTarget = isWsViewport ? workshopViewportContainer
                : (isModsViewport ? modsViewportContainer
                : (isFilesViewport ? filesViewportContainer : contentContainer));
            animTarget.requestFocus();
            if (!isModsViewport && !isWsViewport && !isFilesViewport)
            {
                contentScroll.scrollTo(0, 0);
                contentScroll.post(new Runnable() { @Override public void run() { contentScroll.scrollTo(0, 0); } });
            }
            playPageEntrance(animTarget, dir);
        }
    }

    /**
     * Shot-style spatial page entrance: incoming page arrives from swipe direction with
     * subtle depth lift, scale settle, and staggered cascade across cards & bento tiles.
     */
    private void playPageEntrance(View target, int dir)
    {
        final float shiftX = LauncherUi.dp(this, 32) * dir;
        final float shiftY = LauncherUi.dp(this, 11);
        android.view.animation.Interpolator ease = SwipeTabFrame.easeOut();
        target.animate().cancel();
        target.setTranslationX(0f);
        target.setTranslationY(0f);
        target.setScaleX(1f);
        target.setScaleY(1f);
        target.setAlpha(1f);
        if (target instanceof ViewGroup && target == contentContainer)
        {
            ViewGroup g = (ViewGroup) target;
            int n = g.getChildCount();
            int cardIdx = 0;
            for (int i = 0; i < n; i++)
            {
                View ch = g.getChildAt(i);
                if (ch instanceof LinearLayout && ((LinearLayout) ch).getOrientation() == LinearLayout.HORIZONTAL && ((LinearLayout) ch).getChildCount() >= 2)
                {
                    ViewGroup row = (ViewGroup) ch;
                    row.animate().cancel();
                    row.setAlpha(1f);
                    row.setTranslationX(0f);
                    row.setTranslationY(0f);
                    for (int j = 0; j < row.getChildCount(); j++)
                    {
                        View sub = row.getChildAt(j);
                        if (sub.getVisibility() != View.VISIBLE) continue;
                        sub.animate().cancel();
                        sub.setAlpha(0f);
                        sub.setTranslationX(shiftX * (1f + Math.min(cardIdx, 5) * 0.14f));
                        sub.setTranslationY(shiftY);
                        sub.setScaleX(0.982f);
                        sub.setScaleY(0.982f);
                        sub.animate().alpha(1f).translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
                            .setStartDelay(Math.min(cardIdx, 7) * 32L)
                            .setDuration(360L).setInterpolator(ease).start();
                        cardIdx++;
                    }
                }
                else
                {
                    ch.animate().cancel();
                    ch.setAlpha(0f);
                    ch.setTranslationX(shiftX * (1f + Math.min(cardIdx, 5) * 0.14f));
                    ch.setTranslationY(shiftY);
                    ch.setScaleX(0.985f);
                    ch.setScaleY(0.985f);
                    ch.animate().alpha(1f).translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
                        .setStartDelay(Math.min(cardIdx, 7) * 30L)
                        .setDuration(350L).setInterpolator(ease).start();
                    cardIdx++;
                }
            }
        }
        else
        {
            target.setAlpha(0f);
            target.setTranslationX(shiftX);
            target.setScaleX(0.988f);
            target.setScaleY(0.988f);
            target.animate().alpha(1f).translationX(0f).scaleX(1f).scaleY(1f).setDuration(330L).setInterpolator(ease).start();
        }
    }

    private void refreshStatsAsync()
    {
        if (isFinishing() || isDestroyed()) return;
        if (statsInFlight || !launcherResumed || LauncherTaskManager.hasExclusiveGameCoreTask())
        {
            statsRefreshPending = true;
            return;
        }
        statsInFlight = true;
        statsRefreshPending = false;
        final Context appCtx = getApplicationContext();
        final LauncherBackend.DashboardStats previous = stats;
        final LauncherBackend.WorkshopStateSnapshot previousWs = wsSnapshot;
        statsWorker.execute(new Runnable()
        {
            @Override public void run()
            {
                if (!perfProfileEnsured)
                {
                    try {
                        LauncherBackend.ensureInitialPerfProfileForDevice(appCtx, previous != null ? previous.totalRamMb : 0L);
                    } catch (IllegalStateException e) {
                        // A read-only game folder must not prevent opening the file manager.
                        android.util.Log.w("RimeGua", "Initial profile not saved", e);
                        runOnUiThread(() -> toast("无法保存性能配置，请检查游戏目录的写入权限与剩余空间"));
                    }
                    perfProfileEnsured = true;
                }
                LauncherBackend.DashboardStats result = null;
                try {
                    LauncherBackend.installBundledTPS(appCtx);
                    result = LauncherBackend.collectStats(appCtx);
                }
                catch (RuntimeException e) { android.util.Log.w("RimeGua", "Launcher statistics unavailable", e); }
                final LauncherBackend.WorkshopStateSnapshot wsBg = LauncherBackend.readWorkshopState(appCtx);
                final LauncherBackend.DashboardStats fresh = result;
                runOnUiThread(new Runnable()
                {
                    @Override public void run()
                    {
                        statsInFlight = false;
                        if (isFinishing() || isDestroyed()) return;
                        if (!launcherResumed || LauncherTaskManager.hasExclusiveGameCoreTask())
                        {
                            statsRefreshPending = true;
                            return;
                        }
                        if (wsBg != null && wsSnapshot == previousWs)
                        {
                            wsSnapshot = wsBg;
                            updateHeaderTaskPill();
                        }
                        if (fresh != null && stats == previous && !statsRefreshPending)
                        {
                            stats = fresh;
                            if (!modOrderDirty) draftActiveOrder = null;
                            updateHeaderAndDockMeta();
                            if (activeTab == TAB_MODS && !showModToolsDrawer && modsWorkspaceBuilt)
                            {
                                refreshModWorkspaceInPlace();
                            }
                            else if ((activeTab == TAB_HOME || activeTab == TAB_VER || activeTab == TAB_MODS
                                || (activeTab == TAB_FILES && "tex".equals(filesSubView)))
                                && !(getCurrentFocus() instanceof EditText))
                            {
                                renderActiveTab();
                            }
                        }
                        if (statsRefreshPending) refreshStatsAsync();
                    }
                });
            }
        });
    }

    // =========================================================================
    // SPATIAL EDITORIAL SHELL: Adaptive Backdrop + Top Bar + Full-Width Bento + Floating Glass Dock
    // =========================================================================

    private float windowWidthDp()
    {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return dm.widthPixels / Math.max(0.5f, dm.density);
    }

    private float windowHeightDp()
    {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return dm.heightPixels / Math.max(0.5f, dm.density);
    }

    private float smallestWidthDp() { return Math.min(windowWidthDp(), windowHeightDp()); }
    private boolean isPhoneDevice() { return smallestWidthDp() < 600f; }
    private boolean isPhonePortrait() { return isPhoneDevice() && windowWidthDp() < windowHeightDp(); }
    private boolean isPhoneLandscape() { return isPhoneDevice() && windowWidthDp() >= windowHeightDp(); }

    private boolean isCompactWidth() { return windowWidthDp() < 720f; }
    private boolean isVeryNarrow() { return windowWidthDp() < 460f; }
    private boolean isShortHeight() { return windowHeightDp() < 480f; }
    private float pageSideMarginDp()
    {
        if (isPhonePortrait()) return 14f;
        if (isPhoneLandscape()) return 14f;
        float w = windowWidthDp();
        if (w >= 840f) return 28f;
        if (w >= 600f) return 18f;
        return 12f;
    }

    private void applyWindowInsetsToShell()
    {
        boolean shortH = isShortHeight();
        boolean phonePort = isPhonePortrait();
        boolean phoneLand = isPhoneLandscape();
        if (mainShellRef != null)
        {
            mainShellRef.setPadding(insetLeft, insetTop, insetRight, 0);
        }
        if (dockFrameRef != null && dockFrameRef.getLayoutParams() instanceof FrameLayout.LayoutParams)
        {
            FrameLayout.LayoutParams dlp = (FrameLayout.LayoutParams) dockFrameRef.getLayoutParams();
            int wantBottom = insetBottom + LauncherUi.dp(this, phoneLand ? 5 : (phonePort ? 10 : (shortH ? 8 : 16)));
            int wantSide = LauncherUi.dp(this, phonePort ? 10 : 8);
            if (dlp.bottomMargin != wantBottom || dlp.leftMargin != insetLeft + wantSide || dlp.rightMargin != insetRight + wantSide)
            {
                dlp.bottomMargin = wantBottom;
                dlp.leftMargin = insetLeft + wantSide;
                dlp.rightMargin = insetRight + wantSide;
                dockFrameRef.setLayoutParams(dlp);
            }
        }
        if (dockScrimRef != null && dockScrimRef.getLayoutParams() instanceof FrameLayout.LayoutParams)
        {
            FrameLayout.LayoutParams slp = (FrameLayout.LayoutParams) dockScrimRef.getLayoutParams();
            int wantH = insetBottom + LauncherUi.dp(this, phoneLand ? 58 : 88);
            if (slp.height != wantH)
            {
                slp.height = wantH;
                dockScrimRef.setLayoutParams(slp);
            }
        }
        int sidePx = LauncherUi.dp(this, pageSideMarginDp());
        if (contentContainer != null)
        {
            int botPad = insetBottom + LauncherUi.dp(this, phoneLand ? 58 : (phonePort ? 94 : (shortH ? 74 : 94)));
            contentContainer.setPadding(sidePx, LauncherUi.dp(this, phoneLand ? 4 : 8), sidePx, botPad);
        }
        if (modsViewportContainer != null)
        {
            int botPad = insetBottom + LauncherUi.dp(this, phoneLand ? 54 : (phonePort ? 78 : (shortH ? 66 : 82)));
            modsViewportContainer.setPadding(sidePx, LauncherUi.dp(this, 4), sidePx, botPad);
        }
        if (workshopViewportContainer != null)
        {
            int botPad = insetBottom + LauncherUi.dp(this, phoneLand ? 54 : (phonePort ? 78 : (shortH ? 66 : 82)));
            workshopViewportContainer.setPadding(sidePx, LauncherUi.dp(this, 4), sidePx, botPad);
        }
        if (filesViewportContainer != null)
        {
            int botPad = insetBottom + LauncherUi.dp(this, phoneLand ? 54 : (phonePort ? 78 : (shortH ? 66 : 82)));
            filesViewportContainer.setPadding(sidePx, LauncherUi.dp(this, 4), sidePx, botPad);
        }
        if (splashOverlayRef != null)
        {
            splashOverlayRef.setPadding(insetLeft, insetTop, insetRight, insetBottom);
        }
    }

    private void showDisplayArea() {
        startActivity(new Intent(this,GameAreaActivity.class));
    }

    private void showModImport() {
        LauncherUi.showAppleThreeChoiceDialog(this, "导入本地模组", "可选单个模组、整包 ZIP 或模组文件夹。",
            "选择 ZIP", this::pickModZips, "选择文件夹", this::pickModFolder, "取消", null).setCancelable(true);
    }

    private void chooseDailyUpdates() {
        File mob=LauncherBackend.mobileTxtFile(this);
        String current=LauncherBackend.getKv(mob,"workshopUpdates","1");
        boolean on=!"0".equals(current) && !"false".equalsIgnoreCase(current);
        LauncherUi.showAppleChoiceListDialog(this,"检查工坊更新","登录 Steam 后检查已安装的工坊模组，不会自动替换文件。",
            java.util.Arrays.asList("每天自动检查","仅手动检查"),on?0:1,index->{
                if (index==0 || index==1) LauncherBackend.setKv(mob,"workshopUpdates",index==0?"1":"0");
            });
    }

    private void showSettings() {
        LauncherSettings menu = new LauncherSettings(this,pal);
        menu.group("显示与个性化");
        menu.add("游戏显示区域",GameArea.read(this).summary()+" · 横屏测试四角","黑边 圆角 R角 安全区 边距 裁切 屏幕",this::showDisplayArea);
        menu.add("外观与动画",uiStyleLabel(pal.uiStyle,pal.dark)+" · "+(pal.dark?"深色":"浅色"),"夜间 日间 白天 夜晚 黑暗 明暗 主题 风格 双子星 夏莱 蔚蓝档案 BA 壁纸 背景 启动动画",this::showAppearance);
        menu.add("自定义首页","拖动排序、显示或隐藏模块","主页 布局 恢复默认",this::showLayoutMenu);
        menu.overlay("画面与帧率","帧率上限、挖孔避让、兼容模式","高级功能 FPS 全面屏 摄像头 刘海",()->showEngineSection(0));
        menu.overlay("触控与按键","键鼠、触摸容错和 HUD","高级功能 手势 鼠标 键盘 按钮",()->showEngineSection(4));
        menu.group("游戏与存档");
        menu.add("游戏版本","导入本体、切换版本、绑定模组方案","DLC 覆盖 迁移 ZIP",()->openPage(TAB_VER,"versions"));
        menu.add("其他启动器","查看已安装的启动器与扫描目录","安装包 APK",()->openPage(TAB_VER,"launchers"));
        menu.add("导入存档","选择 .rws 文件或存档包","存档 ZIP",this::pickSaveFiles);
        menu.add("备份管理","检查文件备份和历史记录","恢复 还原",()->showFilesPane("backups"));
        menu.add("文件管理","游戏、配置与模组目录","数据 路径 导出 存储",()->showFilesPane("browse"));
        menu.group("模组与工坊");
        menu.add("导入本地模组","ZIP 压缩包或文件夹","mod 安装",this::showModImport);
        menu.add("模组源","导入列表、安装与更新","providers json git 下载 第三方 外部",this::openModSources);
        menu.add("排序与模组方案","导入导出排序、查重和预编译","RML XML 快照 重复 mod",()->openPage(TAB_MODS,"tools"));
        menu.add("离线预编译","处理已保存的启用列表","mod 加速",()->startOfflineModPrepTask("active",false));
        menu.add("Steam 账号与连接","登录、代理和网络加速","扫码 节点",()->showWsPane("account"));
        menu.add("下载队列","查看下载、重试和续传","Steam 缓存",()->showWsPane("queue"));
        menu.overlay("每日检查更新","设置 Steam 已安装模组的自动检查","工坊 自动 workshopUpdates",this::chooseDailyUpdates);
        menu.add("工坊更新","检查已安装的 Steam 模组","版本",()->showWsPane("updates"));
        menu.group("性能与兼容性");
        menu.overlay("芯片与图形","骁龙、天玑与 Vulkan","高级功能 GPU 保护 护栏",()->showEngineSection(1));
        menu.overlay("贴图与内存","ASTC、显存和内存裁剪","高级功能 VRAM",()->showEngineSection(2));
        menu.overlay("处理器调度","核心绑定与系统调度","高级功能 CPU ADPF 绑核",()->showEngineSection(3));
        menu.overlay("运行时编译","热点重编译与内存回收","高级功能 JIT GC PGO",()->showAdvancedFeaturesDialog(0));
        menu.overlay("进程管理","后台进程与 DLL 预热","高级功能",()->showAdvancedFeaturesDialog(1));
        menu.overlay("缓存配置","管理运行缓存","高级功能 清理",()->showAdvancedFeaturesDialog(3));
        menu.add("贴图优化","处理超大 PNG 与异常贴图","压缩 修复",()->showFilesPane("tex"));
        menu.group("翻译与诊断");
        menu.add("AI 汉化","翻译接口、模型和后台任务","API 密钥 key",()->openPage(TAB_AI,"translate"));
        menu.add("译文编辑","维护译文和术语词典","手动 汉化",()->{aiEditorDirty=true;openPage(TAB_AI,"editor");});
        menu.add("日志排错","扫描红字和模组冲突","AI 错误",()->openPage(TAB_AI,"logfix"));
        menu.add("导出诊断日志","将日志保存到下载目录","闪退 崩溃 报错",this::runExportLogsFlow);
        menu.overlay("设备状态","内存和系统信息","RAM",this::showMemoryStatusDialog);
        menu.add("任务中心","查看后台任务与进度","停止 取消",this::showTaskCenterDialog);
        menu.group("帮助与关于");
        menu.add("使用引导","重新查看启动器教程","新手",()->showInteractiveGuideDialog(0));
        menu.overlay("关于与开源许可",appVersionName(),"版本 版权 GitHub",this::showOpenSourceDialog);
        menu.show();
    }

    private void showAppearance() {
        SharedPreferences prefs = getSharedPreferences(PREFS,MODE_PRIVATE);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(LauncherUi.text(this,"界面风格",13,pal.secondary,true));
        body.addView(LauncherUi.vGap(this,6));
        final Dialog[] sheet = new Dialog[1];
        body.addView(LauncherUi.segmentedControl(this,pal,new String[]{"极简","双子星","夏莱 BA"},
            new String[]{"default","gemini","ba"},pal.uiStyle,true,v->{
                if (v.equals(pal.uiStyle)) return;
                sheet[0].dismiss();
                toggleUiStyle(v);
                showAppearance();
            }));
        body.addView(LauncherUi.vGap(this,14));
        body.addView(LauncherUi.text(this,"明暗模式 · 每个风格单独记忆",13,pal.secondary,true));
        body.addView(LauncherUi.vGap(this,6));
        body.addView(LauncherUi.segmentedControl(this,pal,new String[]{"浅色","深色"},
            new String[]{"light","dark"},pal.dark?"dark":"light",true,v->{
                boolean dark = "dark".equals(v);
                if (dark==pal.dark) return;
                sheet[0].dismiss();
                toggleAppearance(dark);
                showAppearance();
            }));
        body.addView(LauncherUi.vGap(this,12));
        body.addView(LauncherUi.settingRow(this,pal,"壁纸与背景",bgPresetLabel(prefs.getString("ba_bg_style","auto"),pal.dark),
            LauncherUi.tintedButton(this,pal,"选择",v->{sheet[0].dismiss();showBgPresetPickerDialog();})));
        body.addView(LauncherUi.insetDivider(this,pal));
        boolean enabled=prefs.getBoolean("splash_enabled",true);
        body.addView(LauncherUi.settingRow(this,pal,"启动动画",splashStyleLabel(prefs.getString("splash_style",LaunchSplashOverlay.STYLE_DEFAULT)),
            LauncherUi.appleSwitch(this,pal,enabled,()->{toggleSplash(prefs);sheet[0].dismiss();showAppearance();})));
        LinearLayout actions=LauncherUi.row(this);
        actions.addView(LauncherUi.neutralButton(this,pal,"样式",v->{sheet[0].dismiss();showSplashStylePickerDialog();}));
        actions.addView(LauncherUi.hGap(this,5));
        actions.addView(LauncherUi.neutralButton(this,pal,"文案",v->{sheet[0].dismiss();promptEditSplashText();}));
        actions.addView(LauncherUi.hGap(this,5));
        actions.addView(LauncherUi.tintedButton(this,pal,"预览",v->{sheet[0].dismiss();showLaunchSplash();}));
        body.addView(actions);
        sheet[0]=LauncherUi.showAppleDialog(this,"外观与动画","",body,"完成",false,null,null,null);
    }

    private void toggleSplash(SharedPreferences prefs) {
        boolean enabled=!prefs.getBoolean("splash_enabled",true);
        prefs.edit().putBoolean("splash_enabled",enabled).apply();
        LauncherBackend.syncCrossProcessSplashConfig(this,enabled,
            prefs.getString("splash_style",LaunchSplashOverlay.STYLE_DEFAULT),
            prefs.getString("splash_text",DEFAULT_SPLASH_TEXT));
        renderActiveTab();
    }

    private View homeShortcuts(View poster) {
        LinearLayout column=new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(poster);
        LinearLayout head=LauncherUi.row(this);
        head.setPadding(0,LauncherUi.dp(this,10),0,LauncherUi.dp(this,6));
        head.addView(LauncherUi.text(this,"常用操作",16,pal.label,true),new LinearLayout.LayoutParams(0,-2,1));
        head.addView(LauncherUi.neutralButton(this,pal,"编辑首页",v->showLayoutMenu()));
        column.addView(head);
        LinearLayout box=LauncherUi.glassCard(this,pal,6,6);
        String[] names={"导入模组","模组源","下载队列","显示区域","版本管理","导入存档","启动预检","任务中心"};
        int[] icons={PanelIcon.IMPORT,PanelIcon.SOURCE,PanelIcon.WORKSHOP,PanelIcon.SCREEN,
            PanelIcon.MODS,PanelIcon.SAVES,PanelIcon.CHECK,PanelIcon.TASKS};
        Runnable[] open={this::showModImport,this::openModSources,()->showWsPane("queue"),this::showDisplayArea,
            ()->openPage(TAB_VER,"versions"),this::pickSaveFiles,this::startPrecheckTask,this::showTaskCenterDialog};
        LinearLayout line=null;
        for(int i=0;i<names.length;i++) {
            if(i%4==0) {
                if(i>0) box.addView(LauncherUi.insetDivider(this,pal));
                line=LauncherUi.row(this);
                box.addView(line);
            }
            LinearLayout action = new LinearLayout(this);
            action.setOrientation(LinearLayout.VERTICAL);
            action.setGravity(Gravity.CENTER);
            int px=LauncherUi.dp(this,21);
            ImageView icon=new ImageView(this);
            icon.setImageDrawable(new PanelIcon(icons[i],pal.accent,px));
            action.addView(icon,new LinearLayout.LayoutParams(px,px));
            action.addView(LauncherUi.vGap(this,5));
            TextView label=LauncherUi.text(this,names[i],12,pal.label,true);
            label.setSingleLine(true);
            label.setGravity(Gravity.CENTER);
            label.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            action.addView(label,new LinearLayout.LayoutParams(-1,LauncherUi.dp(this,19)));
            action.setBackground(LauncherUi.tapBg(this,0,pal.rowPressed,0,12));
            Runnable go=open[i];
            action.setOnClickListener(v->go.run());
            line.addView(action,new LinearLayout.LayoutParams(0,LauncherUi.dp(this,66),1));
        }
        column.addView(box);
        return column;
    }

    private boolean arranging() { return (dashboard != null && dashboard.isDragging()) || (board != null && board.dragging()); }

    private void showLayoutMenu() {
        if (activeTab != TAB_HOME) switchTab(TAB_HOME);
        layoutDraft = new HomeLayout(getSharedPreferences(PREFS, MODE_PRIVATE));
        renderActiveTab();
    }

    private void finishLayout(boolean save) {
        if (save && layoutDraft != null) layoutDraft.save(getSharedPreferences(PREFS, MODE_PRIVATE));
        layoutDraft = null;
        renderActiveTab();
    }

    private void buildRootView()
    {
        stopTaskPillIndetAnim();
        if (dockAnim != null) { dockAnim.cancel(); dockAnim = null; }
        dashboard = null;
        homeRefreshDeferred = false;
        dockScrimRef = null;
        guideOverlayRef = null;
        guideTargetTopBar = null;
        guideTargetHero = null;
        currentPanorama = null;
        guideTargetVerHeader = null;
        guideTargetModsBar = null;
        guideTargetWsCard = null;
        guideTargetAiBar = null;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        lastLayoutWidthDp = Math.round(dm.widthPixels / Math.max(0.5f, dm.density));
        lastLayoutHeightDp = Math.round(dm.heightPixels / Math.max(0.5f, dm.density));
        lastLayoutFontScale = getResources().getConfiguration().fontScale;
        final boolean compactW = isCompactWidth();
        final boolean veryNarrow = isVeryNarrow();
        final boolean shortH = isShortHeight();
        final boolean phoneDev = isPhoneDevice();
        final boolean phonePort = isPhonePortrait();
        final boolean phoneLand = isPhoneLandscape();
        final int sidePx = LauncherUi.dp(this, pageSideMarginDp());

        modsWorkspaceBuilt = false;
        modsLeftPaneRef = null;
        modsRightPaneRef = null;
        modsCompactSwitchRow = null;
        btnCompactModsActive = null;
        btnCompactModsInactive = null;
        wsWorkspaceBuilt = false;
        filesWorkspaceBuilt = false;
        filesCompactSwitchRow = null;
        filesLeftScrollRef = null;
        filesStorageCardSlot = null;
        filesRightPaneRef = null;
        fileListView = null;
        fileBrowserAdapter = null;
        lastWsAuthFingerprint = "";
        wsAuthBodySlot = null;
        wsNetBodySlot = null;
        wsLeftScrollRef = null;
        wsQueueCardRef = null;
        wsCompactSwitchRow = null;
        if (wsBrowser != null) wsBrowser.close();
        wsBrowser = null;
        java.util.Arrays.fill(wsTabs, null);
        wsQueueAdapter = null;
        wsQueueListView = null;
        wsLinksEdit = null;
        wsSearchEdit = null;
        inactiveListView = null;
        activeListView = null;
        inactiveAdapter = null;
        activeAdapter = null;
        lastActiveSegFingerprint = "";
        rootFrame = new FrameLayout(this);

        // Layer 0: Living atmospheric canvas (frontier slate, Twin Starlight, Schale BA, or custom wallpaper)
        SharedPreferences spBg = getSharedPreferences(PREFS, MODE_PRIVATE);
        String bgPresetInit = spBg.getString("ba_bg_style", "auto");
        long bgStampInit = spBg.getLong("custom_wallpaper_ver", 0L);
        int bgOpInit = spBg.getInt("custom_bg_opacity", 100);
        int bgDimInit = spBg.getInt("custom_bg_dim", 16);
        String customBgInit = LauncherBackend.hasCustomWallpaper(this)
            ? LauncherBackend.customWallpaperFile(this).getAbsolutePath() : "";
        backdrop = new AmbientBackdropView(this, pal.dark, pal.uiStyle, bgPresetInit, customBgInit, bgStampInit, bgOpInit, bgDimInit);
        backdrop.transitionToTab(activeTab);
        rootFrame.addView(backdrop, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Layer 1: Vertical workspace (Adaptive Top Bar + Full-Width Bento / Viewport)
        LinearLayout mainShell = new LinearLayout(this);
        mainShellRef = mainShell;
        mainShell.setOrientation(LinearLayout.VERTICAL);
        mainShell.setFitsSystemWindows(false);

        // Top Bar Components
        FrameLayout iconWrap = new FrameLayout(this);
        iconWrap.setBackground(LauncherUi.roundRect(this, pal.card, pal.cardBorder, 10f));
        iconWrap.setElevation(LauncherUi.dp(this, pal.dark ? 0f : 2f));
        int ip = LauncherUi.dp(this, (phoneDev || veryNarrow) ? 3 : 4);
        iconWrap.setPadding(ip, ip, ip, ip);
        ImageView iconView = new ImageView(this);
        try { iconView.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager())); }
        catch (Throwable ignored) {}
        int iconSz = LauncherUi.dp(this, (phoneDev || veryNarrow) ? 24 : 30);
        iconWrap.addView(iconView, new FrameLayout.LayoutParams(iconSz, iconSz));
        iconWrap.setClickable(true);
        iconWrap.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { switchTab(TAB_HOME); } });
        LauncherUi.attachPressMotion(iconWrap);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout titleLine = LauncherUi.row(this);
        TextView brandTv = LauncherUi.text(this, "环世界", (phoneDev || veryNarrow) ? 15.5f : 18f, pal.label, true);
        if (pal.ba)
        {
            ensureBaAvatars();
            LauncherUi.attachLeadingBitmap(this, brandTv, (phoneDev || veryNarrow) ? 20f : 24f,
                pal.dark ? baPlanaBmp : baAronaBmp, pal.dark);
        }
        else if (pal.gemini)
        {
            LauncherUi.attachLeadingSparkle(this, brandTv, (phoneDev || veryNarrow) ? 13f : 15f, true, false, pal.accent);
        }
        brandTv.setSingleLine(true);
        brandTv.setClickable(true);
        brandTv.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { switchTab(TAB_HOME); } });
        LauncherUi.attachPressMotion(brandTv);
        titleLine.addView(brandTv);
        titleLine.addView(LauncherUi.hGap(this, (phoneDev || veryNarrow) ? 5 : 8));
        headerVersionPill = LauncherUi.goldTag(this, pal, "");
        headerVersionPill.setSingleLine(true);
        if (phonePort)
        {
            headerVersionPill.setTextSize(10.5f);
            headerVersionPill.setPadding(LauncherUi.dp(this, 7), LauncherUi.dp(this, 3), LauncherUi.dp(this, 7), LauncherUi.dp(this, 3));
        }
        headerVersionPill.setClickable(true);
        headerVersionPill.setOnClickListener(v -> openPage(TAB_VER, "versions"));
        LauncherUi.attachPressMotion(headerVersionPill);
        titleLine.addView(headerVersionPill);
        titleCol.addView(titleLine);
        if (!phoneDev && !veryNarrow && !shortH)
        {
            titleCol.addView(LauncherUi.kicker(this, pal,
                pal.ba ? ("夏莱 // " + (pal.dark ? "S.C.H.A.L.E 普拉娜" : "S.C.H.A.L.E 阿罗娜")) : "RIMEGUA // SPATIAL LAUNCHER"));
        }

        // Live Background Task Capsule (top-right on wide screens, second row banner on compact screens)
        headerTaskPill = new LinearLayout(this);
        headerTaskPill.setOrientation(LinearLayout.VERTICAL);
        headerTaskPill.setBackground(LauncherUi.roundRect(this, pal.card, pal.cardBorder, 11f));
        headerTaskPill.setClipToOutline(true);
        if (!pal.dark) headerTaskPill.setElevation(LauncherUi.dp(this, 1.2f));
        headerTaskPill.setClickable(true);
        headerTaskPill.setFocusable(true);
        headerTaskPill.setContentDescription("后台任务与进度中心");
        headerTaskPill.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v) { showTaskCenterDialog(); }
        });
        LauncherUi.attachPressMotion(headerTaskPill);

        LinearLayout pillTopRow = LauncherUi.row(this);
        pillTopRow.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5), LauncherUi.dp(this, 10), LauncherUi.dp(this, 4.5f));
        headerTaskDot = new View(this);
        headerTaskDot.setBackground(LauncherUi.roundRect(this, pal.accent, 0, 99f));
        LinearLayout.LayoutParams tDotLp = new LinearLayout.LayoutParams(LauncherUi.dp(this, 6.5f), LauncherUi.dp(this, 6.5f));
        tDotLp.rightMargin = LauncherUi.dp(this, 6);
        pillTopRow.addView(headerTaskDot, tDotLp);

        headerTaskTitle = LauncherUi.text(this, "后台任务", 11.5f, pal.label, true);
        headerTaskTitle.setSingleLine(true);
        headerTaskTitle.setEllipsize(TextUtils.TruncateAt.END);
        if (compactW)
        {
            pillTopRow.addView(headerTaskTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        else
        {
            headerTaskTitle.setMaxWidth(LauncherUi.dp(this, 138));
            pillTopRow.addView(headerTaskTitle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        headerTaskPct = LauncherUi.text(this, "", 11f, pal.accent, true);
        headerTaskPct.setTypeface(LauncherUi.FONT_MONO);
        headerTaskPct.setPadding(LauncherUi.dp(this, 7), 0, 0, 0);
        pillTopRow.addView(headerTaskPct);
        headerTaskPill.addView(pillTopRow);

        headerTaskBarWrap = new FrameLayout(this)
        {
            @Override protected void onSizeChanged(int w, int h, int oldw, int oldh)
            {
                super.onSizeChanged(w, h, oldw, oldh);
                applyTaskPillBarLayout();
            }
        };
        headerTaskBarWrap.setBackgroundColor(pal.inputBg);
        headerTaskBarFill = new View(this);
        headerTaskBarColor = pal.accent;
        headerTaskBarFill.setBackgroundColor(pal.accent);
        headerTaskBarWrap.addView(headerTaskBarFill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        headerTaskPill.addView(headerTaskBarWrap, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, LauncherUi.dp(this, 3)));
        headerTaskPill.setMinimumWidth(LauncherUi.dp(this, 96));
        headerTaskPill.setVisibility(View.GONE);

        // A single toolbar keeps the same actions in every orientation.
        LinearLayout toolbar=LauncherUi.row(this);
        guideTargetTopBar=toolbar;
        toolbar.setPadding(sidePx,LauncherUi.dp(this,phoneLand?3:7),sidePx,LauncherUi.dp(this,5));
        toolbar.addView(iconWrap);
        toolbar.addView(LauncherUi.hGap(this,7));
        toolbar.addView(titleCol,new LinearLayout.LayoutParams(0,-2,1));
        boolean separateProgress = phonePort || compactW || windowWidthDp()<820;
        if(!separateProgress) {
            toolbar.addView(headerTaskPill);
            toolbar.addView(LauncherUi.hGap(this,8));
        }
        TextView appearanceBtn=LauncherUi.neutralButton(this,pal,"外观",v->showAppearance());
        TextView settingsBtn=LauncherUi.tintedButton(this,pal,"设置",v->showSettings());
        headerLaunchBtn=LauncherUi.primaryButton(this,pal,"启动",v->launchGame());
        if(windowWidthDp()>=400) {
            appearanceBtn.setCompoundDrawables(new PanelIcon(PanelIcon.SUN,pal.label,LauncherUi.dp(this,15)),null,null,null);
            settingsBtn.setCompoundDrawables(new PanelIcon(PanelIcon.SETTINGS,pal.accent,LauncherUi.dp(this,15)),null,null,null);
        }
        for(TextView button:new TextView[]{appearanceBtn,settingsBtn,headerLaunchBtn}) {
            int h=LauncherUi.dp(this,phonePort?10:14);
            button.setPadding(h,0,h,0);
            button.setSingleLine(true);
            button.setTextSize(phoneDev?13:14);
            button.setMinimumHeight(LauncherUi.dp(this,phoneLand?34:39));
            button.setCompoundDrawablePadding(LauncherUi.dp(this,4));
            toolbar.addView(LauncherUi.hGap(this,5));
            toolbar.addView(button);
        }
        mainShell.addView(toolbar);
        if(separateProgress) {
            LinearLayout.LayoutParams progress=new LinearLayout.LayoutParams(-1,-2);
            progress.leftMargin=progress.rightMargin=sidePx;
            progress.bottomMargin=LauncherUi.dp(this,4);
            mainShell.addView(headerTaskPill,progress);
        }

        // Full-Width Body Slot (swipeable left/right between tabs)
        swipeFrame = new SwipeTabFrame(this, new SwipeTabFrame.Host()
        {
            @Override public int currentIndex() { return activeTab; }
            @Override public int pageCount() { return 6; }
            @Override public boolean swipeAllowed() { return layoutDraft == null && pickedUpModNorm == null && !isFinishing(); }
            @Override public void onSwipeProgress(float pos)
            {
                if (backdrop != null) backdrop.setPagePosition(pos);
                setDockIndicatorFromSwipe(pos);
            }
            @Override public void onSwipeCommit(int target, int direction) { switchTab(target); }
            @Override public void onSwipeCancel()
            {
                if (backdrop != null) backdrop.transitionToTab(activeTab);
                animateDockIndicatorTo(activeTab);
            }
        });
        FrameLayout bodySlot = swipeFrame;

        contentScroll = new ScrollView(this);
        contentScroll.setFillViewport(true);
        contentScroll.setVerticalScrollBarEnabled(false);
        contentScroll.setFocusableInTouchMode(true);
        contentScroll.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        contentContainer = new LinearLayout(this);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        contentContainer.setFocusableInTouchMode(true);
        contentContainer.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        contentScroll.addView(contentContainer, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bodySlot.addView(contentScroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        modsViewportContainer = new LinearLayout(this);
        modsViewportContainer.setOrientation(LinearLayout.VERTICAL);
        modsViewportContainer.setFocusableInTouchMode(true);
        modsViewportContainer.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        modsViewportContainer.setVisibility(View.GONE);
        bodySlot.addView(modsViewportContainer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        workshopViewportContainer = new LinearLayout(this);
        workshopViewportContainer.setOrientation(LinearLayout.VERTICAL);
        workshopViewportContainer.setFocusableInTouchMode(true);
        workshopViewportContainer.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        workshopViewportContainer.setVisibility(View.GONE);
        bodySlot.addView(workshopViewportContainer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        filesViewportContainer = new LinearLayout(this);
        filesViewportContainer.setOrientation(LinearLayout.VERTICAL);
        filesViewportContainer.setFocusableInTouchMode(true);
        filesViewportContainer.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        filesViewportContainer.setVisibility(View.GONE);
        bodySlot.addView(filesViewportContainer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mainShell.addView(bodySlot, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        rootFrame.addView(mainShell, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Layer 2: Phone bottom fade scrim + Floating bottom dock
        if (phoneDev)
        {
            View scrim = new View(this);
            scrim.setClickable(false);
            scrim.setFocusable(false);
            scrim.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { 0x00000000, (pal.canvas & 0x00FFFFFF) | 0xD8000000, pal.canvas }));
            dockScrimRef = scrim;
            rootFrame.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                LauncherUi.dp(this, phoneLand ? 58 : 88),
                Gravity.BOTTOM | Gravity.FILL_HORIZONTAL));
        }

        FrameLayout dockFrame = new FrameLayout(this);
        dockFrameRef = dockFrame;
        dockFrame.setBackground(LauncherUi.roundRect(this, pal.dockBg, pal.dockBorder, pal.ba ? 14f : (phonePort ? 22f : 99f)));
        dockFrame.setClipToOutline(true);
        dockFrame.setElevation(LauncherUi.dp(this, 10f));
        if (Build.VERSION.SDK_INT >= 28)
        {
            int sh = pal.dark ? 0xFF000000 : 0xFF5A4A32;
            dockFrame.setOutlineAmbientShadowColor(sh);
            dockFrame.setOutlineSpotShadowColor(sh);
        }

        HorizontalScrollView dockScroll = new HorizontalScrollView(this);
        dockScrollRef = dockScroll;
        dockScroll.setHorizontalScrollBarEnabled(false);
        if (phonePort) dockScroll.setFillViewport(true);

        FrameLayout dockInner = new FrameLayout(this);
        dockIndicator = new DockIndicatorView(this, pal.primaryBg,
            pal.ba ? (pal.dark ? 0x55FF8FA3 : 0xFF2D4C72) : (pal.dark ? 0x33FFFFFF : 0), false);
        dockInner.addView(dockIndicator, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout dock = LauncherUi.row(this);
        dockRow = dock;
        int dockPadH = LauncherUi.dp(this, phonePort ? 4 : (phoneLand ? 6 : (veryNarrow ? 5 : 8)));
        int dockPadV = LauncherUi.dp(this, phoneLand ? 3 : (shortH ? 4 : (phonePort ? 4 : 6)));
        dock.setPadding(dockPadH, dockPadV, dockPadH, dockPadV);
        int innerWMode = phonePort ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;
        dockInner.addView(dock, new FrameLayout.LayoutParams(innerWMode, ViewGroup.LayoutParams.MATCH_PARENT));
        dockScroll.addView(dockInner, new ViewGroup.LayoutParams(innerWMode, ViewGroup.LayoutParams.WRAP_CONTENT));
        dockFrame.addView(dockScroll, new FrameLayout.LayoutParams(innerWMode, ViewGroup.LayoutParams.WRAP_CONTENT));

        String[] labels = phoneDev || veryNarrow
            ? new String[] { "首页", "存档", "模组", "工坊", "翻译", "文件" }
            : new String[] { "首页", "版本与存档", "模组管理", "工坊下载", "翻译排错", "文件管理" };
        int pillPadH = LauncherUi.dp(this, phonePort ? 3 : (phoneLand ? 12 : (veryNarrow ? 10 : (compactW ? 12 : 15))));
        int pillPadV = LauncherUi.dp(this, phoneLand ? 5.5f : (shortH ? 7 : (phonePort ? 8.5f : (veryNarrow ? 8.5f : 10))));
        float pillTextSp = phonePort ? 12f : (phoneLand ? 12f : (veryNarrow ? 12.5f : 13.5f));
        for (int i = 0; i < labels.length; i++)
        {
            final int idx = i;
            LinearLayout pill = LauncherUi.row(this);
            pill.setPadding(pillPadH, pillPadV, pillPadH, pillPadV);
            if (phonePort)
            {
                pill.setGravity(Gravity.CENTER);
                pill.setMinimumHeight(LauncherUi.dp(this, 38));
            }
            pill.setClickable(true);
            pill.setFocusable(true);
            pill.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v) { switchTab(idx); }
            });
            LauncherUi.attachPressMotion(pill);

            TextView tv = LauncherUi.text(this, labels[i], pillTextSp, pal.label, true);
            tv.setSingleLine(true);
            if (phonePort) {
                tv.setGravity(Gravity.CENTER);
                tv.setTextSize(11.5f);
                tv.setCompoundDrawables(null,new PanelIcon(i,i==activeTab?pal.primaryInk:pal.secondary,LauncherUi.dp(this,18)),null,null);
                tv.setCompoundDrawablePadding(LauncherUi.dp(this,2));
                pill.setPadding(0,LauncherUi.dp(this,5),0,LauncherUi.dp(this,5));
            }
            pill.addView(tv);
            TextView badge = LauncherUi.text(this, "", 10.5f, pal.tertiary, true);
            badge.setPadding(LauncherUi.dp(this, 5), 0, 0, 0);
            badge.setVisibility(View.GONE);
            pill.addView(badge);

            dockItems[i] = pill;
            dockLabels[i] = tv;
            dockBadges[i] = badge;

            LinearLayout.LayoutParams plp = phonePort
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (!phonePort && i < labels.length - 1) plp.rightMargin = LauncherUi.dp(this, veryNarrow ? 2 : 4);
            dock.addView(pill, plp);
        }
        dock.addOnLayoutChangeListener(new View.OnLayoutChangeListener()
        {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob)
            {
                if (dockAnim == null || !dockAnim.isRunning())
                {
                    setDockIndicatorPosition(dockPos);
                }
            }
        });

        FrameLayout.LayoutParams dockLp = phonePort
            ? new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
            : new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        rootFrame.addView(dockFrame, dockLp);

        // Keep launcher controls clear of the camera cutout, even with immersive bars.
        rootFrame.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener()
        {
            @Override public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets)
            {
                int l = 0, t = 0, r = 0, b = 0;
                try
                {
                    if (Build.VERSION.SDK_INT >= 30)
                    {
                        android.graphics.Insets ime = insets.getInsets(android.view.WindowInsets.Type.ime());
                        b = ime.bottom;
                    }
                    if (Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout()!=null) {
                        android.view.DisplayCutout cutout=insets.getDisplayCutout();
                        l=cutout.getSafeInsetLeft();
                        r=cutout.getSafeInsetRight();
                        t=cutout.getSafeInsetTop();
                        b=Math.max(b,cutout.getSafeInsetBottom());
                    }
                }
                catch (Throwable ignored) {}
                if (l != insetLeft || t != insetTop || r != insetRight || b != insetBottom)
                {
                    insetLeft = l; insetTop = t; insetRight = r; insetBottom = b;
                    applyWindowInsetsToShell();
                }
                return v.onApplyWindowInsets(insets);
            }
        });

        applyWindowInsetsToShell();
        setContentView(rootFrame);
        rootFrame.requestApplyInsets();
        dockPos = activeTab;
        updateDockSelection();
        updateHeaderAndDockMeta();
        updateHeaderTaskPill();
        dockFrame.post(() -> { if (dock == dockRow) setDockIndicatorPosition(activeTab); });
    }

    // ---- Top-Right Live Progress Capsule & Unified Task Center ----

    private void stopTaskPillIndetAnim()
    {
        if (headerTaskIndetAnim != null)
        {
            try { headerTaskIndetAnim.cancel(); } catch (Throwable ignored) {}
            headerTaskIndetAnim = null;
        }
    }

    private void applyTaskPillBarLayout()
    {
        if (headerTaskBarWrap == null || headerTaskBarFill == null) return;
        int w = headerTaskBarWrap.getWidth();
        if (w <= 0) return;
        ViewGroup.LayoutParams raw = headerTaskBarFill.getLayoutParams();
        if (raw == null) raw = new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT);
        if (headerTaskBarIndeterminate)
        {
            int segW = Math.max(LauncherUi.dp(this, 26), Math.round(w * 0.36f));
            if (raw.width != segW)
            {
                raw.width = segW;
                headerTaskBarFill.setLayoutParams(raw);
            }
            float travel = w + segW;
            headerTaskBarFill.setTranslationX(-segW + travel * headerTaskIndetPhase);
        }
        else
        {
            int fillW = headerTaskBarFraction <= 0f ? 0
                : Math.max(LauncherUi.dp(this, 4), Math.round(w * Math.max(0f, Math.min(1f, headerTaskBarFraction))));
            if (raw.width != fillW)
            {
                raw.width = fillW;
                headerTaskBarFill.setLayoutParams(raw);
            }
            headerTaskBarFill.setTranslationX(0f);
        }
    }

    private void ensureTaskPillIndetAnim()
    {
        if (headerTaskIndetAnim != null)
        {
            if (!headerTaskIndetAnim.isRunning()) headerTaskIndetAnim.start();
            return;
        }
        headerTaskIndetAnim = ValueAnimator.ofFloat(0f, 1f);
        headerTaskIndetAnim.setDuration(1150L);
        headerTaskIndetAnim.setRepeatCount(ValueAnimator.INFINITE);
        headerTaskIndetAnim.setInterpolator(new LinearInterpolator());
        headerTaskIndetAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener()
        {
            @Override public void onAnimationUpdate(ValueAnimator va)
            {
                headerTaskIndetPhase = (Float) va.getAnimatedValue();
                applyTaskPillBarLayout();
            }
        });
        headerTaskIndetAnim.start();
    }

    private static int computeWorkshopOverallPercent(LauncherBackend.WorkshopStateSnapshot snap)
    {
        if (snap == null || snap.items.isEmpty()) return -1;
        if (snap.queueTotal > 0)
        {
            float activeFrac = 0f;
            for (LauncherBackend.WorkshopItemInfo it : snap.items)
            {
                if ((!snap.activeItemId.isEmpty() && snap.activeItemId.equals(it.id))
                    || (snap.activeItemId.isEmpty() && ("Downloading".equals(it.state) || "Installing".equals(it.state))))
                {
                    activeFrac = Math.max(0f, Math.min(1f, it.progress));
                    break;
                }
            }
            float pct = ((snap.queueDone + activeFrac) * 100f) / (float) snap.queueTotal;
            return Math.max(1, Math.min(99, Math.round(pct)));
        }
        int count = 0;
        float sum = 0f;
        for (LauncherBackend.WorkshopItemInfo it : snap.items)
        {
            if ("Done".equals(it.state)) { count++; sum += 100f; }
            else if ("Downloading".equals(it.state) || "Installing".equals(it.state))
            {
                count++;
                sum += Math.max(0f, Math.min(100f, it.progress * 100f));
            }
            else if ("Queued".equals(it.state))
            {
                count++;
            }
        }
        if (count == 0) return -1;
        return Math.max(1, Math.min(99, Math.round(sum / count)));
    }

    private static long computeWorkshopActiveSpeed(LauncherBackend.WorkshopStateSnapshot snap)
    {
        if (snap == null || snap.items.isEmpty()) return 0L;
        for (LauncherBackend.WorkshopItemInfo it : snap.items)
        {
            if ((!snap.activeItemId.isEmpty() && snap.activeItemId.equals(it.id)) || "Downloading".equals(it.state))
            {
                if (it.speedBytesPerSec > 0L) return it.speedBytesPerSec;
            }
        }
        return 0L;
    }

    private void updateHeaderTaskPill()
    {
        if (headerTaskPill == null || headerTaskTitle == null || headerTaskPct == null || headerTaskDot == null) return;

        List<LauncherTaskManager.TaskItem> all = LauncherTaskManager.snapshot();
        List<LauncherTaskManager.TaskItem> running = new ArrayList<LauncherTaskManager.TaskItem>();
        LauncherTaskManager.TaskItem newestUnread = null;
        int unreadCnt = 0;
        for (LauncherTaskManager.TaskItem it : all)
        {
            if (it.isRunning()) running.add(it);
            else if (it.unread)
            {
                unreadCnt++;
                if (newestUnread == null) newestUnread = it;
            }
        }

        boolean aiActive = AiTranslateService.running;
        boolean wsBusyActive = wsServiceKnownRunning && wsSnapshot != null && wsSnapshot.busy;
        int activeTotal = running.size() + (aiActive ? 1 : 0) + (wsBusyActive ? 1 : 0);

        if (activeTotal > 0)
        {
            boolean wasHidden = (headerTaskPill.getVisibility() != View.VISIBLE);
            headerTaskPill.setVisibility(View.VISIBLE);
            if (wasHidden)
            {
                headerTaskPill.setAlpha(0f);
                headerTaskPill.setTranslationY(-LauncherUi.dp(this, 10f));
                headerTaskPill.setScaleX(0.92f);
                headerTaskPill.setScaleY(0.92f);
                headerTaskPill.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                    .setDuration(260L).setInterpolator(new android.view.animation.OvershootInterpolator(1.4f)).start();
            }
            String title;
            int pct;
            String speedStr = "";
            if (!running.isEmpty())
            {
                LauncherTaskManager.TaskItem first = running.get(0);
                title = first.title;
                pct = first.progress;
            }
            else if (aiActive)
            {
                title = AiTranslateService.scanning ? "扫描缺失汉化" : "后台汉化";
                pct = AiTranslateService.overallPercent();
            }
            else
            {
                title = (wsSnapshot != null && wsSnapshot.queueTotal > 0)
                    ? ("工坊 (" + wsSnapshot.queueDone + "/" + wsSnapshot.queueTotal + ")")
                    : "工坊后台";
                pct = computeWorkshopOverallPercent(wsSnapshot);
                speedStr = LauncherBackend.formatSpeed(computeWorkshopActiveSpeed(wsSnapshot));
            }
            if (activeTotal > 1) title = title + " 等" + activeTotal + "项";
            headerTaskTitle.setText(title);
            String pctText = pct >= 0 ? (pct + "%") : "进行中";
            if (!speedStr.isEmpty() && activeTotal == 1) pctText = pct >= 0 ? (pct + "% · " + speedStr) : speedStr;
            headerTaskPct.setText(pctText);
            headerTaskPct.setTextColor(pal.accent);
            headerTaskDot.setBackground(LauncherUi.roundRect(this, pal.accent, 0, 99f));
            LauncherUi.attachBreathPulse(headerTaskDot);
            int borderColor = (pal.accent & 0x00FFFFFF) | 0x7A000000;
            headerTaskPill.setBackground(LauncherUi.roundRect(this, pal.card, borderColor, 11f));

            headerTaskBarWrap.setVisibility(View.VISIBLE);
            if (headerTaskBarColor != pal.accent)
            {
                headerTaskBarColor = pal.accent;
                headerTaskBarFill.setBackgroundColor(pal.accent);
            }
            if (pct < 0)
            {
                headerTaskBarIndeterminate = true;
                ensureTaskPillIndetAnim();
            }
            else
            {
                headerTaskBarIndeterminate = false;
                stopTaskPillIndetAnim();
                headerTaskBarFraction = Math.max(0.02f, Math.min(1f, pct / 100f));
            }
            applyTaskPillBarLayout();
            return;
        }

        stopTaskPillIndetAnim();
        LauncherUi.stopBreathPulse(headerTaskDot);
        headerTaskBarIndeterminate = false;

        if (newestUnread != null)
        {
            boolean wasHidden = (headerTaskPill.getVisibility() != View.VISIBLE);
            String prevText = headerTaskTitle.getText() != null ? headerTaskTitle.getText().toString() : "";
            headerTaskPill.setVisibility(View.VISIBLE);
            boolean isErr = (newestUnread.state == LauncherTaskManager.STATE_ERROR);
            boolean isCan = (newestUnread.state == LauncherTaskManager.STATE_CANCELLED);
            int tone = isErr ? pal.red : (isCan ? pal.orange : pal.green);
            String badge = unreadCnt > 1 ? (unreadCnt + "项") : (isErr ? "失败" : (isCan ? "已停" : "完成"));
            String prefix = isErr ? "! " : (isCan ? "× " : "✓ ");
            String nextTitle = prefix + newestUnread.title;
            headerTaskTitle.setText(nextTitle);
            headerTaskPct.setText(badge);
            headerTaskPct.setTextColor(tone);
            headerTaskDot.setBackground(LauncherUi.roundRect(this, tone, 0, 99f));
            headerTaskPill.setBackground(LauncherUi.roundRect(this, pal.card, (tone & 0x00FFFFFF) | 0x72000000, 11f));
            headerTaskBarWrap.setVisibility(View.VISIBLE);
            if (headerTaskBarColor != tone)
            {
                headerTaskBarColor = tone;
                headerTaskBarFill.setBackgroundColor(tone);
            }
            headerTaskBarFraction = 1f;
            applyTaskPillBarLayout();
            if (wasHidden || !nextTitle.equals(prevText))
            {
                LauncherUi.popBadge(headerTaskPill);
            }
            return;
        }

        if (!all.isEmpty())
        {
            headerTaskPill.setVisibility(View.VISIBLE);
            headerTaskTitle.setText("后台任务");
            headerTaskPct.setText(String.valueOf(all.size()));
            headerTaskPct.setTextColor(pal.secondary);
            headerTaskDot.setBackground(LauncherUi.roundRect(this, pal.tertiary, 0, 99f));
            headerTaskPill.setBackground(LauncherUi.roundRect(this, pal.card, pal.cardBorder, 11f));
            headerTaskBarWrap.setVisibility(View.GONE);
            return;
        }

        headerTaskPill.setVisibility(View.GONE);
    }

    private void showTaskCenterDialog()
    {
        LauncherTaskManager.markAllRead();
        updateHeaderTaskPill();

        if (taskCenterDialog != null && taskCenterDialog.isShowing())
        {
            rebuildTaskCenterBody();
            return;
        }

        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(LauncherUi.roundRect(this, pal.card, pal.dark ? pal.separator : pal.cardBorder, 20f));
        sheet.setPadding(LauncherUi.dp(this, 22), LauncherUi.dp(this, 20), LauncherUi.dp(this, 22), LauncherUi.dp(this, 18));

        LinearLayout top = LauncherUi.row(this);
        top.addView(LauncherUi.text(this, "后台任务与进度中心", 17f, pal.label, true),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        taskCenterMeta = LauncherUi.goldTag(this, pal, "");
        top.addView(taskCenterMeta);
        sheet.addView(top);

        final int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.58f);
        ScrollView sv = new ScrollView(this)
        {
            @Override protected void onMeasure(int wSpec, int hSpec)
            {
                super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
            }
        };
        sv.setBackground(LauncherUi.roundRect(this, pal.dark ? 0xFF100F0D : 0xFFF3F0EA, pal.separator, 12f));
        sv.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 12), LauncherUi.dp(this, 12), LauncherUi.dp(this, 12));

        taskCenterBody = new LinearLayout(this);
        taskCenterBody.setOrientation(LinearLayout.VERTICAL);
        sv.addView(taskCenterBody, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = LauncherUi.dp(this, 12);
        sheet.addView(sv, slp);

        LinearLayout footer = LauncherUi.row(this);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        footer.addView(LauncherUi.neutralButton(this, pal, "清空已结束", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                LauncherTaskManager.clearFinished();
                updateHeaderTaskPill();
                rebuildTaskCenterBody();
            }
        }));
        footer.addView(LauncherUi.flexSpacer(this));
        footer.addView(LauncherUi.primaryButton(this, pal, "关闭", new View.OnClickListener()
        {
            @Override public void onClick(View v) { dlg.dismiss(); }
        }));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = LauncherUi.dp(this, 16);
        sheet.addView(footer, flp);

        dlg.setContentView(sheet);
        Window w = dlg.getWindow();
        if (w != null)
        {
            w.setBackgroundDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            int screenW = getResources().getDisplayMetrics().widthPixels;
            lp.width = Math.min(LauncherUi.dp(this, 560), (int) (screenW * 0.90f));
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.44f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener()
        {
            @Override public void onDismiss(android.content.DialogInterface d)
            {
                taskCenterDialog = null;
                taskCenterBody = null;
                taskCenterMeta = null;
            }
        });
        taskCenterDialog = dlg;
        rebuildTaskCenterBody();
        dlg.show();
        LauncherUi.animateSheetEnter(sheet);
    }

    private void refreshTaskCenterIfShowing(boolean force)
    {
        if (taskCenterDialog == null || !taskCenterDialog.isShowing() || taskCenterBody == null) return;
        long now = SystemClock.uptimeMillis();
        long elapsed = now - lastTaskCenterRefreshMs;
        if (!force && elapsed < 260L)
        {
            if (!taskCenterRefreshQueued)
            {
                taskCenterRefreshQueued = true;
                uiHandler.postDelayed(taskCenterQueuedRunnable, Math.max(40L, 260L - elapsed));
            }
            return;
        }
        lastTaskCenterRefreshMs = now;
        rebuildTaskCenterBody();
    }

    private void rebuildTaskCenterBody()
    {
        if (taskCenterBody == null) return;
        taskCenterBody.removeAllViews();

        List<LauncherTaskManager.TaskItem> items = LauncherTaskManager.snapshot();
        boolean aiActive = AiTranslateService.running;
        boolean wsBusyActive = wsServiceKnownRunning && wsSnapshot != null && wsSnapshot.busy;
        int runningCnt = (aiActive ? 1 : 0) + (wsBusyActive ? 1 : 0);
        for (LauncherTaskManager.TaskItem it : items)
        {
            if (it.isRunning()) runningCnt++;
        }

        if (taskCenterMeta != null)
        {
            taskCenterMeta.setText(runningCnt > 0 ? ("进行中 " + runningCnt + " 项") : ("共 " + items.size() + " 条记录"));
        }

        boolean needGap = false;
        if (aiActive)
        {
            int pct = AiTranslateService.overallPercent();
            String sub = (AiTranslateService.statusLine != null && !AiTranslateService.statusLine.isEmpty())
                ? AiTranslateService.statusLine
                : buildLiveAiHeadline();
            addExternalServiceTaskCard("后台 AI 汉化", pct, sub, TAB_AI, new Runnable()
            {
                @Override public void run()
                {
                    AiTranslateService.requestStop();
                    toast("正在保存已完成词条并停止…");
                }
            });
            needGap = true;
        }
        if (wsBusyActive)
        {
            if (needGap) taskCenterBody.addView(LauncherUi.vGap(this, 8));
            int pct = computeWorkshopOverallPercent(wsSnapshot);
            StringBuilder sub = new StringBuilder(!wsSnapshot.status.isEmpty() ? wsSnapshot.status : "Steam 创意工坊独立后台处理中…");
            String spdStr = LauncherBackend.formatSpeed(computeWorkshopActiveSpeed(wsSnapshot));
            if (!spdStr.isEmpty()) sub.append(" · ").append(spdStr);
            if (!wsSnapshot.cdnHost.isEmpty()) sub.append(" · ").append(wsSnapshot.cdnHost);
            addExternalServiceTaskCard("Steam 创意工坊 (:workshop)", pct, sub.toString(), TAB_WORKSHOP, new Runnable()
            {
                @Override public void run()
                {
                    sendWsSimpleCmd("cancel_downloads");
                    toast("正在取消工坊下载队列…");
                }
            });
            needGap = true;
        }

        if (items.isEmpty() && !needGap)
        {
            TextView empty = LauncherUi.text(this, "暂无后台任务。\n诸如扫描缺失汉化、预检、超大贴图扫描、离线预编译等都会在此显示进度，并可自由切换页面。", 13f, pal.secondary, false);
            empty.setLineSpacing(LauncherUi.dp(this, 3.5f), 1f);
            empty.setPadding(LauncherUi.dp(this, 6), LauncherUi.dp(this, 10), LauncherUi.dp(this, 6), LauncherUi.dp(this, 10));
            taskCenterBody.addView(empty);
            return;
        }

        for (LauncherTaskManager.TaskItem it : items)
        {
            if (needGap) taskCenterBody.addView(LauncherUi.vGap(this, 8));
            addManagerTaskCard(it);
            needGap = true;
        }
    }

    private void addExternalServiceTaskCard(String title, int pct, String statusLine, final int goTab, final Runnable onStop)
    {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(LauncherUi.roundRect(this, pal.card, pal.cardBorder, 12f));
        card.setPadding(LauncherUi.dp(this, 14), LauncherUi.dp(this, 11), LauncherUi.dp(this, 14), LauncherUi.dp(this, 11));

        LinearLayout head = LauncherUi.row(this);
        head.addView(LauncherUi.text(this, title, 14f, pal.label, true),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(LauncherUi.tag(this, pct >= 0 ? (pct + "%") : "运行中", pal.greenTint, pal.green));
        card.addView(head);

        if (pct >= 0)
        {
            ProgressBar pb = LauncherUi.appleProgressBar(this, pal);
            pb.setProgress(Math.max(0, Math.min(100, pct)));
            card.addView(pb);
        }
        else
        {
            card.addView(LauncherUi.vGap(this, 6));
        }

        TextView sub = LauncherUi.text(this, statusLine, 12f, pal.secondary, false);
        sub.setMaxLines(2);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(sub);

        LinearLayout acts = LauncherUi.row(this);
        acts.setGravity(Gravity.END);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = LauncherUi.dp(this, 8);
        boolean hasBtn = false;
        if (onStop != null)
        {
            acts.addView(LauncherUi.destructiveButton(this, pal, "停止", new View.OnClickListener()
            {
                @Override public void onClick(View v) { onStop.run(); }
            }));
            hasBtn = true;
        }
        if (goTab >= 0 && activeTab != goTab)
        {
            if (hasBtn) acts.addView(LauncherUi.hGap(this, 8));
            acts.addView(LauncherUi.tintedButton(this, pal, "前往查看", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (taskCenterDialog != null) taskCenterDialog.dismiss();
                    switchTab(goTab);
                }
            }));
            hasBtn = true;
        }
        if (hasBtn) card.addView(acts, alp);
        taskCenterBody.addView(card);
    }

    private void addManagerTaskCard(final LauncherTaskManager.TaskItem it)
    {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(LauncherUi.roundRect(this, pal.card, pal.cardBorder, 12f));
        card.setPadding(LauncherUi.dp(this, 14), LauncherUi.dp(this, 11), LauncherUi.dp(this, 14), LauncherUi.dp(this, 11));

        LinearLayout head = LauncherUi.row(this);
        head.addView(LauncherUi.text(this, it.title, 14f, pal.label, true),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String stateTxt;
        int tBg, tFg;
        if (it.isRunning())
        {
            stateTxt = it.progress >= 0 ? (it.progress + "%") : "进行中";
            tBg = pal.accentTint;
            tFg = pal.accent;
        }
        else if (it.state == LauncherTaskManager.STATE_ERROR)
        {
            stateTxt = "失败";
            tBg = pal.redTint;
            tFg = pal.red;
        }
        else if (it.state == LauncherTaskManager.STATE_CANCELLED)
        {
            stateTxt = "已停止";
            tBg = pal.orangeTint;
            tFg = pal.orange;
        }
        else
        {
            stateTxt = "已完成";
            tBg = pal.greenTint;
            tFg = pal.green;
        }
        head.addView(LauncherUi.tag(this, stateTxt, tBg, tFg));
        card.addView(head);

        if (it.isRunning())
        {
            if (it.progress >= 0)
            {
                ProgressBar pb = LauncherUi.appleProgressBar(this, pal);
                pb.setProgress(Math.max(0, Math.min(100, it.progress)));
                card.addView(pb);
            }
            else
            {
                LinearLayout spinRow = LauncherUi.row(this);
                spinRow.setPadding(0, LauncherUi.dp(this, 6), 0, LauncherUi.dp(this, 2));
                ProgressBar spin = new ProgressBar(this);
                spinRow.addView(spin, new LinearLayout.LayoutParams(LauncherUi.dp(this, 16), LauncherUi.dp(this, 16)));
                spinRow.addView(LauncherUi.hGap(this, 8));
                long sec = Math.max(0L, (System.currentTimeMillis() - it.startedAt) / 1000L);
                spinRow.addView(LauncherUi.text(this, "后台运行中（已耗时 " + sec + "s），可自由切换页面", 11.5f, pal.tertiary, false));
                card.addView(spinRow);
            }
        }
        else
        {
            card.addView(LauncherUi.vGap(this, 4));
        }

        String line = it.isRunning() ? it.status : it.resultSummary;
        if (line != null && !line.isEmpty())
        {
            TextView sub = LauncherUi.text(this, line, 12.5f, it.state == LauncherTaskManager.STATE_ERROR ? pal.red : pal.secondary, false);
            sub.setMaxLines(3);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sub.setLineSpacing(LauncherUi.dp(this, 2), 1f);
            card.addView(sub);
        }

        LinearLayout acts = LauncherUi.row(this);
        acts.setGravity(Gravity.END);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = LauncherUi.dp(this, 8);
        boolean hasBtn = false;

        if (it.isRunning() && it.cancellable)
        {
            acts.addView(LauncherUi.destructiveButton(this, pal, it.isCancelled() ? "正在停止…" : "停止", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (LauncherTaskManager.cancelTask(it.id)) toast("正在安全中止「" + it.title + "」…");
                }
            }));
            hasBtn = true;
        }
        String det = it.getDetailsSnapshot();
        if (!det.isEmpty())
        {
            if (hasBtn) acts.addView(LauncherUi.hGap(this, 8));
            acts.addView(LauncherUi.neutralButton(this, pal, "查看明细", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    LauncherUi.showAppleScrollDialog(LauncherActivity.this, it.title + " — 详细报告", it.getDetailsSnapshot(), null, null, "关闭");
                }
            }));
            hasBtn = true;
        }
        if (!it.isRunning() && it.actionLabel != null && !it.actionLabel.isEmpty() && it.actionRunnable != null)
        {
            if (hasBtn) acts.addView(LauncherUi.hGap(this, 8));
            acts.addView(LauncherUi.primaryButton(this, pal, it.actionLabel, new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (taskCenterDialog != null) taskCenterDialog.dismiss();
                    it.actionRunnable.run();
                }
            }));
            hasBtn = true;
        }
        if (it.targetTab >= 0 && activeTab != it.targetTab)
        {
            if (hasBtn) acts.addView(LauncherUi.hGap(this, 8));
            acts.addView(LauncherUi.tintedButton(this, pal, "前往页面", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (taskCenterDialog != null) taskCenterDialog.dismiss();
                    switchTab(it.targetTab);
                }
            }));
            hasBtn = true;
        }
        if (hasBtn) card.addView(acts, alp);
        taskCenterBody.addView(card);
    }

    private static void onBackgroundTaskResult(final Context appCtx, final int targetTab, final Runnable applyState, final String toastMsg)
    {
        new Handler(Looper.getMainLooper()).post(new Runnable()
        {
            @Override public void run()
            {
                if (applyState != null) applyState.run();
                LauncherActivity act = liveActivity();
                if (act != null && !act.isFinishing() && !act.isDestroyed())
                {
                    act.updateHeaderAndDockMeta();
                    act.updateHeaderTaskPill();
                    act.refreshTaskCenterIfShowing(true);
                    if (toastMsg != null && !toastMsg.isEmpty())
                    {
                        Toast.makeText(act, toastMsg, Toast.LENGTH_SHORT).show();
                    }
                    if (targetTab >= 0 && act.activeTab == targetTab)
                    {
                        if (targetTab == TAB_MODS && !act.showModToolsDrawer && act.modsWorkspaceBuilt)
                        {
                            act.refreshModWorkspaceInPlace();
                        }
                        else if (!(act.getCurrentFocus() instanceof EditText))
                        {
                            act.renderActiveTab();
                        }
                    }
                }
                else if (toastMsg != null && !toastMsg.isEmpty() && appCtx != null)
                {
                    Toast.makeText(appCtx, toastMsg, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    // ---- Sliding dock indicator ----

    private SwipeTabFrame swipeFrame;
    private DockIndicatorView dockIndicator;
    private LinearLayout dockRow;
    private float dockPos = 0f;
    private int dockHighlighted = -1;
    private android.animation.ValueAnimator dockAnim;

    private void setDockIndicatorFromSwipe(float pos)
    {
        if (dockAnim != null) { dockAnim.cancel(); dockAnim = null; }
        setDockIndicatorPosition(pos);
    }

    private void setDockIndicatorPosition(float pos)
    {
        if (dockIndicator == null || dockRow == null || dockItems[0] == null || dockItems[0].getWidth() == 0) { dockPos = pos; return; }
        dockPos = pos;
        int i0 = Math.max(0, Math.min(dockItems.length - 1, (int) Math.floor(pos)));
        int i1 = Math.min(dockItems.length - 1, i0 + 1);
        float f = Math.max(0f, Math.min(1f, pos - i0));
        float baseX = dockRow.getLeft();
        float l0 = baseX + dockItems[i0].getLeft(), r0 = baseX + dockItems[i0].getRight();
        float l1 = baseX + dockItems[i1].getLeft(), r1 = baseX + dockItems[i1].getRight();
        // Liquid stretch: the leading edge runs ahead, the trailing edge catches up
        float lead = 1f - (1f - f) * (1f - f);
        float trail = f * f;
        float left = l0 + (l1 - l0) * trail;
        float right = r0 + (r1 - r0) * lead;
        float top = dockRow.getTop() + dockItems[i0].getTop();
        float bottom = dockRow.getTop() + dockItems[i0].getBottom();
        dockIndicator.setSpan(left, right, top, bottom);
        int nearest = Math.round(pos);
        if (nearest != dockHighlighted)
        {
            dockHighlighted = nearest;
            for (int i = 0; i < dockLabels.length; i++)
            {
                if (dockLabels[i] == null) continue;
                boolean sel = i == nearest;
                dockLabels[i].setTextColor(sel ? pal.primaryInk : pal.secondary);
                dockBadges[i].setTextColor(sel ? ((pal.primaryInk & 0x00FFFFFF) | 0xBB000000) : pal.tertiary);
                Drawable icon=dockLabels[i].getCompoundDrawables()[1];
                if(icon instanceof PanelIcon) ((PanelIcon)icon).color(sel ? pal.primaryInk : pal.secondary);
            }
        }
    }

    private void animateDockIndicatorTo(int idx)
    {
        if (dockScrollRef != null && dockRow != null && idx >= 0 && idx < dockItems.length && dockItems[idx] != null && dockItems[idx].getWidth() > 0)
        {
            int cx = dockRow.getLeft() + dockItems[idx].getLeft() + dockItems[idx].getWidth() / 2;
            int target = Math.max(0, cx - dockScrollRef.getWidth() / 2);
            dockScrollRef.smoothScrollTo(target, 0);
        }
        if (dockAnim != null) dockAnim.cancel();
        final float from = dockPos;
        final float to = idx;
        if (Math.abs(to - from) < 0.001f) { setDockIndicatorPosition(to); return; }
        dockAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        dockAnim.setDuration(Math.min(560L, 300L + (long) (Math.abs(to - from) * 60)));
        dockAnim.setInterpolator(new android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f));
        dockAnim.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener()
        {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator va)
            {
                float t = (Float) va.getAnimatedValue();
                setDockIndicatorPosition(from + (to - from) * t);
            }
        });
        dockAnim.start();
    }

    private void updateDockSelection()
    {
        for (int i = 0; i < dockItems.length; i++)
        {
            boolean sel = (i == activeTab);
            dockItems[i].setBackground(LauncherUi.tapBg(this, 0x00000000, sel ? 0x00000000 : pal.rowPressed, 0, 99f));
            if (sel && dockItems[i].getWidth() > 0)
            {
                dockItems[i].animate().cancel();
                dockItems[i].setScaleX(0.94f);
                dockItems[i].setScaleY(0.94f);
                dockItems[i].animate().scaleX(1f).scaleY(1f).setDuration(240L)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(2.0f)).start();
            }
        }
        dockHighlighted = -1;
        animateDockIndicatorTo(activeTab);
    }

    private void updateHeaderAndDockMeta()
    {
        if (stats == null) return;
        if (headerVersionPill != null)
        {
            if (stats.gameProcessRunning)
            {
                headerVersionPill.setText("运行中 · " + shortVersion(stats.gameVersion));
                headerVersionPill.setBackground(LauncherUi.roundRect(this, pal.greenTint, 0, 99f));
                headerVersionPill.setTextColor(pal.green);
            }
            else if (stats.gameReady)
            {
                headerVersionPill.setText(shortVersion(stats.gameVersion));
                headerVersionPill.setBackground(LauncherUi.roundRect(this, pal.accentTint, 0, 99f));
                headerVersionPill.setTextColor(pal.accent);
            }
            else
            {
                headerVersionPill.setText("未导入");
                headerVersionPill.setBackground(LauncherUi.roundRect(this, pal.orangeTint, 0, 99f));
                headerVersionPill.setTextColor(pal.orange);
            }
        }
        if (headerLaunchBtn != null)
        {
            boolean shortLaunch = isPhonePortrait() || isVeryNarrow();
            headerLaunchBtn.setText(stats.gameProcessRunning ? (shortLaunch ? "回游戏" : "回到游戏") : (shortLaunch ? "启动" : "开始游戏"));
            headerLaunchBtn.setVisibility(activeTab==TAB_HOME || (!stats.gameReady && !stats.gameProcessRunning) ? View.GONE : View.VISIBLE);
        }
        setDockBadge(TAB_VER, stats.saveCount > 0 ? String.valueOf(stats.saveCount) : "");
        setDockBadge(TAB_MODS, stats.activeModCount > 0 ? String.valueOf(stats.activeModCount) : "");
        boolean wsUp = wsServiceKnownRunning;
        setDockBadge(TAB_WORKSHOP, wsUp ? (wsSnapshot != null && wsSnapshot.busy ? "下载中" : "在线") : "");
        boolean aiScanBusy = LauncherTaskManager.findRunningByKey("ai_scan") != null;
        setDockBadge(TAB_AI, AiTranslateService.running ? "进行中" : (aiScanBusy ? "扫描中" : (lastAiScan.isEmpty() ? "" : String.valueOf(lastAiScan.size()))));
    }

    private void setDockBadge(int idx, String text)
    {
        if (dockBadges[idx] == null) return;
        if (isPhoneDevice() || isVeryNarrow() || text == null || text.isEmpty()) dockBadges[idx].setVisibility(View.GONE);
        else
        {
            CharSequence prev = dockBadges[idx].getText();
            boolean changed = dockBadges[idx].getVisibility() != View.VISIBLE || prev == null || !text.equals(prev.toString());
            dockBadges[idx].setText(text);
            dockBadges[idx].setVisibility(View.VISIBLE);
            if (changed) LauncherUi.popBadge(dockBadges[idx]);
        }
    }

    private static String shortVersion(String v)
    {
        if (v == null || v.trim().isEmpty()) return "未导入";
        int sp = v.indexOf(' ');
        return sp > 0 ? v.substring(0, sp) : v;
    }

    private String nextTicket;
    private void launchGame()
    {
        if (LauncherTaskManager.hasExclusiveGameCoreTask()) { toast("游戏文件正在处理，请稍候"); return; }
        if (!LauncherBackend.recoverVersionSwitch(this)) { toast("版本尚未恢复，暂时无法启动"); return; }
        if (!LauncherBackend.gameIsReady(this))
        {
            openPage(TAB_VER, "versions");
            promptImportGameMode(false);
            return;
        }
        if (!perfProfileEnsured)
        {
            LauncherBackend.ensureInitialPerfProfileForDevice(this, stats != null ? stats.totalRamMb : 0L);
            perfProfileEnsured = true;
        }
        // Check live game process status synchronously (<2ms) so returning to an already-running game never reloads
        boolean gameAlive = LauncherBackend.isGameProcessRunning(this);
        stats.gameProcessRunning = gameAlive;
        if (!gameAlive)
        {
            LauncherBackend.enforceHardwareGuardIfActive(this, stats != null ? stats.totalRamMb : 0L);
        }
        bringGameTaskToFront();
    }

    private void bringGameTaskToFront()
    {
        if (isProcessRunning(":workshop"))
        {
            if (wsSnapshot == null || !wsSnapshot.busy)
            {
                try
                {
                    Intent stopWs = new Intent(this, WorkshopService.class);
                    stopWs.setAction(WorkshopService.ACTION_STOP);
                    startService(stopWs);
                }
                catch (Throwable ignored) {}
            }
            else
            {
                toast("工坊仍在后台下载中");
            }
        }
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean splashOn = sp.getBoolean("splash_enabled", true);
        String splashStyle = sp.getString("splash_style", LaunchSplashOverlay.STYLE_DEFAULT);
        String splashPhrase = sp.getString("splash_text", DEFAULT_SPLASH_TEXT);
        LauncherBackend.syncCrossProcessSplashConfig(this, splashOn, splashStyle, splashPhrase);

        handedOffToGame = true;
        Intent intent = new Intent(this, MainActivity.class);
        if (nextTicket!=null) {intent.putExtra("save_ticket",nextTicket); nextTicket=null;}
        intent.putExtra("splash_enabled", splashOn);
        intent.putExtra("splash_style", splashStyle);
        intent.putExtra("splash_text", splashPhrase);
        intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
        overridePendingTransition(0, 0);
    }

    // ---- Interactive UI Onboarding & Feature Guide ----

    private boolean guideShownThisSession = false;

    private void maybeShowFirstLaunchGuide()
    {
        if (guideShownThisSession || isFinishing() || isDestroyed()) return;
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (sp.getBoolean("guide_seen_v1", false)) return;
        guideShownThisSession = true;
        uiHandler.postDelayed(new Runnable()
        {
            @Override public void run()
            {
                if (!isFinishing() && !isDestroyed())
                {
                    showInteractiveGuideDialog(0);
                }
            }
        }, 260L);
    }

    private void switchChipMode(String targetMode, Runnable onDone)
    {
        long ramMb = stats != null ? stats.totalRamMb : 0L;
        LauncherBackend.setActiveChipMode(this, targetMode, ramMb);
        toast("已切换为" + LauncherBackend.chipModeLabel(targetMode));
        if (onDone != null) onDone.run();
        if (activeTab == TAB_HOME) renderActiveTab();
    }

    private View buildGuideChipModeWidget(final Runnable onSwitched)
    {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(LauncherUi.roundRect(this, pal.inputBg, pal.separator, 12f));
        int pad = LauncherUi.dp(this, 10f);
        box.setPadding(pad, pad, pad, pad);

        String curMode = LauncherBackend.getActiveChipMode(this);
        String recMode = LauncherBackend.getRecommendedChipMode(this);
        String chipTag = LauncherBackend.shortChipTag(this);

        box.addView(LauncherUi.text(this, "本机：" + chipTag + "（推荐" + LauncherBackend.chipModeLabel(recMode) + "）",
            11.5f, pal.label, true));
        box.addView(LauncherUi.vGap(this, 8));

        box.addView(LauncherUi.segmentedControl(this, pal,
            new String[] { "骁龙模式", "天玑模式" },
            new String[] { LauncherBackend.CHIP_MODE_SNAPDRAGON, LauncherBackend.CHIP_MODE_DIMENSITY },
            curMode, true, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    switchChipMode(val, onSwitched);
                }
            }));

        box.addView(LauncherUi.vGap(this, 6));
        String hint = LauncherBackend.CHIP_MODE_DIMENSITY.equals(curMode)
            ? "天玑模式：ASTC 4×4、命令全屏障、禁 W^X，锁定防崩项"
            : "骁龙模式：原生 BC7、保留管线缓存，锁定 Mali 专属项";
        box.addView(LauncherUi.text(this, hint, 11f, pal.secondary, false));
        return box;
    }

    @Override
    public void onBackPressed()
    {
        if (layoutDraft != null) { finishLayout(false); return; }
        if (guideOverlayRef != null)
        {
            guideOverlayRef.dismissAnimated(false);
            return;
        }
        if (activeTab == TAB_MODS && !showModToolsDrawer &&
            (pickedUpModNorm != null || activeSelectMode || inactiveSelectMode))
        {
            pickedUpModNorm = null;
            pickedUpSlotHint = -1;
            clearModBatchSelections();
            refreshModWorkspaceInPlace();
            return;
        }
        if (activeTab == TAB_FILES && "browse".equals(filesSubView) && fileMultiSelectMode)
        {
            exitFileMultiSelectState();
            refreshFilesWorkspaceInPlace();
            return;
        }
        if (activeTab == TAB_WORKSHOP && wsBrowser != null && wsBrowser.clearSelection(compactWsPane)) return;
        if (activeTab != TAB_HOME)
        {
            Page previous;
            while ((previous = history.back()) != null)
            {
                if (previous.dir != null && !previous.dir.isDirectory()) continue;
                if (previous.sameLocation(currentPage()) && previous.detail == null) continue;
                showPage(previous);
                return;
            }
            if (activeTab == TAB_MODS && showModToolsDrawer)
            {
                showModToolsDrawer = false;
                renderActiveTab();
                return;
            }
            switchTab(TAB_HOME);
            return;
        }
        super.onBackPressed();
    }

    private Page currentPage()
    {
        String pane = "";
        File directory = null;
        if (activeTab == TAB_VER) pane = libraryPane;
        else if (activeTab == TAB_WORKSHOP) pane = compactWsPane;
        else if (activeTab == TAB_MODS) pane = showModToolsDrawer ? "tools" : compactModsPane;
        else if (activeTab == TAB_AI) pane = aiSubMode;
        else if (activeTab == TAB_FILES)
        {
            pane = "browse".equals(filesSubView) ? compactFilesPane : filesSubView;
            directory = currentBrowseDir;
        }
        Page page = new Page(activeTab, pane, directory);
        if (activeTab == TAB_FILES)
        {
            page.filter = fileFilterQuery;
            if ("browse".equals(pane) && fileListView != null)
                page.position = fileListView.getFirstVisiblePosition();
        }
        if (contentScroll != null && contentScroll.getVisibility() == View.VISIBLE)
            page.position = contentScroll.getScrollY();
        return page;
    }

    private void openPage(int tab, String pane)
    {
        openPage(new Page(tab, pane, null), null);
    }

    private void openPage(Page next, String sourceDetail)
    {
        Page from = currentPage();
        if (from.sameLocation(next)) return;
        from.detail = sourceDetail;
        if (activeTab != TAB_HOME) history.visit(from, next);
        showPage(next);
    }

    private void showPage(Page page)
    {
        boolean sameTab = activeTab == page.tab;
        if (page.tab != TAB_WORKSHOP && !history.containsTab(TAB_WORKSHOP)) wsDiscovery.clearModSearch();
        if (page.tab == TAB_VER) libraryPane=page.pane;
        else if (page.tab == TAB_WORKSHOP) compactWsPane = page.pane;
        else if (page.tab == TAB_MODS)
        {
            showModToolsDrawer = "tools".equals(page.pane);
            if (!showModToolsDrawer) compactModsPane = page.pane;
        }
        else if (page.tab == TAB_AI) aiSubMode = page.pane;
        else if (page.tab == TAB_FILES)
        {
            exitFileMultiSelectState();
            filesSubView = "storage".equals(page.pane) ? "browse" : page.pane;
            compactFilesPane = "storage".equals(page.pane) ? "storage" : "browse";
            if (page.dir != null) currentBrowseDir = page.dir;
            fileFilterQuery = page.filter;
            showAllBrowseEntries = false;
            restoreFilePosition = "browse".equals(page.pane) ? page.position : -1;
            if (etFileFilter != null && !fileFilterQuery.equals(etFileFilter.getText().toString()))
                etFileFilter.setText(fileFilterQuery);
        }
        if (!sameTab) displayTab(page.tab);
        else if (page.tab == TAB_WORKSHOP) updateWorkshopTabInPlace();
        else renderActiveTab();

        if (contentScroll != null && contentScroll.getVisibility() == View.VISIBLE)
        {
            final ScrollView scroll = contentScroll;
            scroll.post(() -> {
                if (scroll == contentScroll && page.sameLocation(currentPage())) scroll.scrollTo(0, page.position);
            });
        }
        if (page.detail != null && page.tab == TAB_MODS && modInspectCache != null)
        {
            for (LauncherBackend.ModInspectItem item : modInspectCache)
                if (page.detail.equals(item.absPath) && new File(item.absPath).isDirectory())
                {
                    showModDetailDialog(item);
                    break;
                }
        }
        if (page.detail != null && page.tab == TAB_WORKSHOP && wsBrowser != null)
            wsBrowser.restoreDetail(page.detail);
    }

    private void showInteractiveGuideDialog(int initialStep)
    {
        if (rootFrame == null || isFinishing() || isDestroyed()) return;
        if (guideOverlayRef != null)
        {
            guideOverlayRef.dismissAnimated(false);
            guideOverlayRef = null;
        }

        final int totalSteps = 8;
        final GuideSpotlightOverlay.StepSpec[] specs = new GuideSpotlightOverlay.StepSpec[] {
            new GuideSpotlightOverlay.StepSpec(
                "01 // CHIP MODE",
                "芯片模式（骁龙 / 天玑）",
                "按芯片自动匹配兼容配置并防误触，点下方可随时切换。",
                "① 骁龙 / 天玑模式",
                null,
                false
            ),
            new GuideSpotlightOverlay.StepSpec(
                "02 // LAUNCH & PERFORMANCE",
                "主控制台与性能档位",
                "从启动卡进入游戏。下方可切换性能档位，点芯片名称查看保护选项。",
                "② 启动与性能档位",
                new String[] { "立即启动", "极速 / 均衡 / 省内存" },
                false
            ),
            new GuideSpotlightOverlay.StepSpec(
                "03 // DOCK & SWIPE GESTURE",
                "底栏导航与左右滑切页",
                "左右滑动切页。点「编辑首页」可调整模块位置、宽度和显示内容。",
                "③ 底栏导航 & 左右滑动",
                new String[] { "← 左滑 / 右滑 →", "长按拖动" },
                true
            ),
            new GuideSpotlightOverlay.StepSpec(
                "04 // VERSIONS & SAVES",
                "导入本体与存档管理",
                "点「导入新版本」选择 RimWorld 1.7 压缩包或文件夹，支持多版本与存档备份。",
                "④ 本体与版本切换",
                new String[] { "ZIP / 文件夹", "存档备份" },
                false
            ),
            new GuideSpotlightOverlay.StepSpec(
                "05 // RIMARCHO & RML",
                "智能排序与 RML",
                "点「智能排序」自动分析依赖并标出建议位次，支持快照与 .rml 导入导出。",
                "⑤ 智能排序与快照",
                new String[] { "智能排序", ".rml 方案", "离线预编译" },
                false
            ),
            new GuideSpotlightOverlay.StepSpec(
                "06 // WORKSHOP & BOOST",
                "创意工坊与连接加速",
                "在「账号」登录 Steam，需要更换节点或代理时点「连接与加速」。",
                "⑥ 独立工坊服务",
                new String[] { "扫码登录", "合集依赖", "网络加速" },
                false
            ),
            new GuideSpotlightOverlay.StepSpec(
                "07 // AI TRANSLATE & LOGFIX",
                "AI 汉化与红字排错",
                "点「后台全部汉化」可边玩边译。「红字排错」可以分析报错日志。",
                "⑦ AI 汉化 / 红字排错",
                new String[] { "边玩边译", "红字定位" },
                false
            ),
            new GuideSpotlightOverlay.StepSpec(
                "08 // BACKGROUND TASKS",
                "外观、设置与显示区域",
                "「外观」切换主题与明暗。「设置」可搜索功能。点首页「显示区域」测试游戏四角。",
                "⑧ 顶部快捷栏",
                new String[] { "外观", "设置", "显示区域" },
                false
            )
        };

        final int[] stepTabs = new int[] {
            TAB_HOME, TAB_HOME, TAB_HOME, TAB_VER, TAB_MODS, TAB_WORKSHOP, TAB_AI, TAB_HOME
        };

        final GuideSpotlightOverlay overlay = new GuideSpotlightOverlay(this, pal, totalSteps, new GuideSpotlightOverlay.Callback()
        {
            @Override public void onRequestStep(int stepIndex, int direction)
            {
                applyGuideSpotlightStep(stepIndex, direction, specs, stepTabs);
            }

            @Override public void onFinish(boolean completed)
            {
                guideOverlayRef = null;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("guide_seen_v1", true).apply();
                if (completed)
                {
                    toast("引导完成，可在「设置 → 使用引导」再次查看");
                }
            }
        });
        overlay.setSafeInsets(insetLeft, insetTop, insetRight, insetBottom);
        overlay.setElevation(LauncherUi.dp(this, 32f));
        guideOverlayRef = overlay;
        rootFrame.addView(overlay, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        int start = Math.max(0, Math.min(totalSteps - 1, initialStep));
        applyGuideSpotlightStep(start, 1, specs, stepTabs);
    }

    private void applyGuideSpotlightStep(final int stepIndex, final int direction,
                                         final GuideSpotlightOverlay.StepSpec[] specs,
                                         final int[] stepTabs)
    {
        if (guideOverlayRef == null || isFinishing() || isDestroyed()) return;
        int targetTab = stepTabs[stepIndex];
        boolean switched = false;
        if (targetTab == TAB_VER) { libraryPane="versions"; switched=true; }
        if (targetTab == TAB_MODS && showModToolsDrawer)
        {
            showModToolsDrawer = false;
            switched = true;
        }
        if (targetTab == TAB_WORKSHOP && !"account".equals(compactWsPane))
        {
            compactWsPane = "account";
            switched = true;
        }
        if (activeTab != targetTab)
        {
            switchTab(targetTab);
            switched = true;
        }
        else if (switched)
        {
            renderActiveTab();
        }
        if (contentScroll != null && targetTab != TAB_MODS && targetTab != TAB_WORKSHOP)
        {
            contentScroll.scrollTo(0, 0);
        }

        long delay = switched ? 190L : 40L;
        uiHandler.postDelayed(new Runnable()
        {
            @Override public void run()
            {
                if (guideOverlayRef == null || isFinishing() || isDestroyed()) return;
                View target = resolveGuideTargetView(stepIndex);
                android.graphics.RectF rect = measureViewInRoot(target, stepIndex == 2 ? 4f : 6f);
                View extra = null;
                if (stepIndex == 0)
                {
                    extra = buildGuideChipModeWidget(new Runnable()
                    {
                        @Override public void run()
                        {
                            applyGuideSpotlightStep(0, 0, specs, stepTabs);
                        }
                    });
                }
                guideOverlayRef.showStep(stepIndex, direction, specs[stepIndex], rect, extra);
            }
        }, delay);
    }

    private View resolveGuideTargetView(int stepIndex)
    {
        switch (stepIndex)
        {
            case 0: return guideTargetHero;
            case 1: return guideTargetHero;
            case 2: return dockFrameRef;
            case 3: return guideTargetVerHeader;
            case 4: return guideTargetModsBar;
            case 5: return guideTargetWsCard != null && guideTargetWsCard.isShown() ? guideTargetWsCard : wsCompactSwitchRow;
            case 6: return guideTargetAiBar;
            case 7: return guideTargetTopBar;
            default: return guideTargetHero;
        }
    }

    private android.graphics.RectF measureViewInRoot(View target, float padDp)
    {
        if (target == null || rootFrame == null || !target.isShown()) return null;
        int tw = target.getWidth();
        int th = target.getHeight();
        if (tw <= 0 || th <= 0) return null;
        int[] rootLoc = new int[2];
        int[] targetLoc = new int[2];
        rootFrame.getLocationInWindow(rootLoc);
        target.getLocationInWindow(targetLoc);
        float pad = LauncherUi.dp(this, padDp);
        float left = (targetLoc[0] - rootLoc[0]) - pad;
        float top = (targetLoc[1] - rootLoc[1]) - pad;
        float right = left + tw + pad * 2f;
        float bottom = top + th + pad * 2f;
        left = Math.max(insetLeft + LauncherUi.dp(this, 4f), left);
        top = Math.max(insetTop + LauncherUi.dp(this, 4f), top);
        right = Math.min(rootFrame.getWidth() - insetRight - LauncherUi.dp(this, 4f), right);
        bottom = Math.min(rootFrame.getHeight() - insetBottom - LauncherUi.dp(this, 4f), bottom);
        return new android.graphics.RectF(left, top, right, bottom);
    }

    // ---- Open Source Notice & Export Logs ----

    private String appVersionName()
    {
        try
        {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        }
        catch (Throwable ignored)
        {
            return "未知";
        }
    }

    private void showOpenSourceDialog()
    {
        String header = "RimeGua 启动器 v" + appVersionName() + "（适配 RimWorld " + LauncherBackend.RECOMMENDED_GAME + " · 非官方 Fork 分支）\n"
            + "本项目为上游开源项目 samilry/rimworld-android-port（MIT License）的 Fork 与二次定制版本：\n"
            + "https://github.com/samilry/rimworld-android-port\n"
            + "免费开源，不含任何 RimWorld 游戏本体或素材，需导入玩家自购正版 RimWorld 1.7。\n\n"
            + "【Ludeon Studios 声明】\n"
            + "Portions of the materials used to create this content/mod are trademarks and/or copyrighted works of Ludeon Studios Inc. All rights reserved by Ludeon. This content/mod is not official and is not endorsed by Ludeon.\n\n"
            + "【Fork 扩展与借鉴致谢的开源项目】\n"
            + "• samilry/rimworld-android-port (MIT) —— 上游核心移植（CoreCLR / Waylith / Vulkan / PortHooks / PortMobile / PortSetup / PortWorkshop）\n"
            + "• concord-net/FlClash  首页卡片分层和布局编辑交互参考\n  https://github.com/concord-net/FlClash\n"
            + "• ToumanLin/RimArcho —— 模组智能排序、强/弱拓扑约束与日志语料权重表（observed.json）及多版本/排错参考：\n  https://github.com/ToumanLin/RimArcho\n"
            + "• Inky-Feather/RimCrow —— 双栏模组工作台交互、缩略图预览、依赖高亮、快照与贴图/日志诊断设计参考：\n  https://github.com/Inky-Feather/RimCrow\n"
            + "• AI 智能汉化网络 (RimWorld-Auto-AI-Translation-Core) —— 多 AI 供应商兼容、模组词条扫描与后台智能汉化体验参考：\n  https://github.com/as5611198/RimWorld-Auto-AI-Translation-Core\n"
            + "• RimSort & Community-Rules-Database —— 社区模组排序规则库（communityRules.json）：\n  https://github.com/RimSort/Community-Rules-Database\n\n"
            + "【底层与第三方开源组件清单】\n";
        String notice = LauncherBackend.readLicenseAsset(this, "licenses/NOTICE.txt");
        if (notice.isEmpty())
        {
            notice = "• .NET 10 CoreCLR (MIT)\n• Harmony / MonoMod / Iced (MIT)\n• Mono.Cecil (MIT)\n• SteamKit2 (LGPL-2.1)\n• protobuf-net (Apache-2.0) / QRCoder (MIT) / ZstdSharp (MIT)\n• Slang / glslang / SPIRV-Tools (Apache-2.0 / BSD)\n• Dear ImGui / FreeType (MIT / FTL)\n• Vulkan Memory Allocator / KTX / Arm ASTC Encoder (MIT / Apache-2.0)\n• gli / glm (MIT / Happy Bunny) / stb (MIT)\n• miniaudio / Noto Emoji (MIT-0 / OFL-1.1)";
        }
        LauncherUi.showAppleScrollDialog(this, "开源声明与关于", header + notice,
            "查看许可原文", new Runnable()
            {
                @Override public void run() { showLicenseFilesPicker(); }
            }, "关闭");
    }

    private void showLicenseFilesPicker()
    {
        final List<String> files = LauncherBackend.listLicenseFiles(this);
        if (files.isEmpty()) { toast("未找到许可文件"); return; }
        LauncherUi.showAppleChoiceListDialog(this, "开源许可原文", "共 " + files.size() + " 份协议文本", files, -1, new LauncherUi.ChoiceListener()
        {
            @Override public void onPick(int index)
            {
                String name = files.get(index);
                String text = LauncherBackend.readLicenseAsset(LauncherActivity.this, "licenses/" + name);
                LauncherUi.showAppleScrollDialog(LauncherActivity.this, name, text, "返回列表", new Runnable()
                {
                    @Override public void run() { showLicenseFilesPicker(); }
                }, "关闭");
            }
        });
    }

    private void runExportLogsFlow()
    {
        final Context appCtx = getApplicationContext();
        LauncherTaskManager.TaskItem item = LauncherTaskManager.startTask(
            "export_logs", "导出诊断日志", "正在打包运行日志与系统快照…", true, false, false, -1,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final String where = Diagnostics.export(appCtx, null);
                    if (where != null)
                    {
                        item.appendDetail("保存位置：\n" + where);
                        item.complete("已保存至下载目录", null, null);
                        onBackgroundTaskResult(appCtx, -1, null, "日志已保存至下载目录");
                    }
                    else
                    {
                        item.fail("导出失败，请检查存储空间");
                        onBackgroundTaskResult(appCtx, -1, null, "日志导出失败，请检查存储空间");
                    }
                }
            });
        if (item == null) { showTaskCenterDialog(); return; }
        toast("正在后台导出日志，可在「任务中心」查看进度");
    }

    // ---- Tab Router ----

    private void renderActiveTab()
    {
        if (activeTab == TAB_HOME && arranging()) { homeRefreshDeferred = true; return; }
        dashboard = null;
        homeRefreshDeferred = false;
        if (editStrip != null) mainShellRef.removeView(editStrip);
        editStrip = null;
        board = null;
        homeAiCount = homeAiHint = null;
        liveAiProgressBar = null;
        liveAiHeadline = null;
        liveAiSubline = null;
        if (activeTab == TAB_MODS && !showModToolsDrawer)
        {
            if (contentScroll != null) contentScroll.setVisibility(View.GONE);
            if (workshopViewportContainer != null) workshopViewportContainer.setVisibility(View.GONE);
            if (filesViewportContainer != null) filesViewportContainer.setVisibility(View.GONE);
            if (modsViewportContainer != null) modsViewportContainer.setVisibility(View.VISIBLE);
            renderModsTab();
            return;
        }
        if (activeTab == TAB_WORKSHOP)
        {
            if (contentScroll != null) contentScroll.setVisibility(View.GONE);
            if (modsViewportContainer != null) modsViewportContainer.setVisibility(View.GONE);
            if (filesViewportContainer != null) filesViewportContainer.setVisibility(View.GONE);
            if (workshopViewportContainer != null) workshopViewportContainer.setVisibility(View.VISIBLE);
            renderWorkshopTab();
            return;
        }
        if (activeTab == TAB_FILES && "browse".equals(filesSubView) && filesViewportContainer != null)
        {
            if (contentScroll != null) contentScroll.setVisibility(View.GONE);
            if (modsViewportContainer != null) modsViewportContainer.setVisibility(View.GONE);
            if (workshopViewportContainer != null) workshopViewportContainer.setVisibility(View.GONE);
            filesViewportContainer.setVisibility(View.VISIBLE);
            renderFilesBrowseViewport();
            return;
        }
        if (modsViewportContainer != null) modsViewportContainer.setVisibility(View.GONE);
        if (workshopViewportContainer != null) workshopViewportContainer.setVisibility(View.GONE);
        if (filesViewportContainer != null) filesViewportContainer.setVisibility(View.GONE);
        if (contentScroll != null) contentScroll.setVisibility(View.VISIBLE);
        contentContainer.removeAllViews();
        switch (activeTab)
        {
            case TAB_HOME:     renderHomeTab(); break;
            case TAB_VER:      renderVersionSaveTab(); break;
            case TAB_MODS:     renderModsTab(); break;
            case TAB_WORKSHOP: renderWorkshopTab(); break;
            case TAB_AI:       renderAiTab();   break;
            case TAB_FILES:    renderFilesTab(); break;
        }
    }

    private LinearLayout twoColFixedRow(View left, float leftWeight, View right, float rightWeight, float gapDp)
    {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, leftWeight);
        lpL.rightMargin = LauncherUi.dp(this, gapDp);
        r.addView(left, lpL);
        r.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, rightWeight));
        return r;
    }

    private LinearLayout twoColEqualRow(View left, float leftWeight, View right, float rightWeight, float gapDp)
    {
        if (isCompactWidth())
        {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpL.bottomMargin = LauncherUi.dp(this, gapDp);
            col.addView(left, lpL);
            col.addView(right, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return col;
        }
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, leftWeight);
        lpL.rightMargin = LauncherUi.dp(this, gapDp);
        r.addView(left, lpL);
        r.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, rightWeight));
        return r;
    }

    private LinearLayout twoColRow(View left, float leftWeight, View right, float rightWeight, float gapDp)
    {
        if (isCompactWidth())
        {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpL.bottomMargin = LauncherUi.dp(this, gapDp);
            col.addView(left, lpL);
            col.addView(right, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return col;
        }
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, leftWeight);
        lpL.rightMargin = LauncherUi.dp(this, gapDp);
        r.addView(left, lpL);
        r.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, rightWeight));
        return r;
    }

    private View cardHeader(String kickerStr, String titleStr, View rightAccessory)
    {
        boolean phone = isPhoneDevice();
        boolean phonePort = isPhonePortrait();
        boolean stackAcc = phonePort
            && rightAccessory instanceof LinearLayout
            && ((LinearLayout) rightAccessory).getChildCount() >= 2;
        if (stackAcc)
        {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(LauncherUi.dp(this, 14), LauncherUi.dp(this, 10), LauncherUi.dp(this, 14), LauncherUi.dp(this, 8));
            if (pal.ba) col.addView(LauncherUi.kicker(this, pal, kickerStr));
            TextView t = LauncherUi.text(this, titleStr, 15.5f, pal.label, true);
            t.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
            col.addView(t);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = LauncherUi.dp(this, 8);
            col.addView(scrollWrap(rightAccessory), rlp);
            return col;
        }
        LinearLayout wrap = LauncherUi.row(this);
        wrap.setPadding(LauncherUi.dp(this, phone ? 14 : 18), LauncherUi.dp(this, phone ? 10 : 14),
            LauncherUi.dp(this, phone ? 14 : 16), LauncherUi.dp(this, phone ? 7 : 8));
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        if (pal.ba) left.addView(LauncherUi.kicker(this, pal, kickerStr));
        TextView t = LauncherUi.text(this, titleStr, phone ? 15.5f : 17f, pal.label, true);
        t.setPadding(0, LauncherUi.dp(this, phone ? 2 : 3), 0, 0);
        left.addView(t);
        wrap.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (rightAccessory != null) wrap.addView(rightAccessory);
        return wrap;
    }

    // =========================================================================
    // TAB 0: 开始游玩 — Pure Out-of-Game Editorial Hero Bento + Precomp & Background AI
    // =========================================================================

    private View buildGeminiCompanionCard(boolean compact)
    {
        if (geminiAvatarBmp == null || geminiAvatarBmp.isRecycled())
        {
            geminiAvatarBmp = LauncherUi.loadThemeAssetBitmap(this, "gemini_desk.jpg", 256);
        }
        LinearLayout card = LauncherUi.glassCard(this, pal, compact ? 13f : 16f, compact ? 11f : 12f);
        card.setClickable(true);
        card.setFocusable(true);
        LauncherUi.attachPressMotion(card);

        LinearLayout row = LauncherUi.row(this);
        final FrameLayout avRing = new FrameLayout(this);
        avRing.setBackground(LauncherUi.roundRect(this, pal.accentTint, pal.accent, 14f));
        int ringPad = LauncherUi.dp(this, 2);
        avRing.setPadding(ringPad, ringPad, ringPad, ringPad);

        FrameLayout avClip = new FrameLayout(this);
        avClip.setBackground(LauncherUi.roundRect(this, pal.inputBg, 0, 12f));
        avClip.setClipToOutline(true);
        int avSz = LauncherUi.dp(this, compact ? 48 : 54);
        if (geminiAvatarBmp != null && !geminiAvatarBmp.isRecycled())
        {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(geminiAvatarBmp);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            avClip.addView(iv, new FrameLayout.LayoutParams(avSz, avSz));
        }
        else
        {
            TextView tv = LauncherUi.text(this, "✦", 18f, pal.accent, true);
            tv.setGravity(Gravity.CENTER);
            avClip.addView(tv, new FrameLayout.LayoutParams(avSz, avSz));
        }
        avRing.addView(avClip, new FrameLayout.LayoutParams(avSz, avSz));
        row.addView(avRing);
        row.addView(LauncherUi.hGap(this, 12));

        LinearLayout rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout meta = LauncherUi.row(this);
        meta.addView(LauncherUi.text(this, "双子星 · Gemini", compact ? 13f : 14f, pal.label, true));
        meta.addView(LauncherUi.hGap(this, 6));
        meta.addView(LauncherUi.tag(this, "在线 · 舔棒棒糖中", pal.greenTint, pal.green));
        if (!compact)
        {
            meta.addView(LauncherUi.hGap(this, 6));
            meta.addView(LauncherUi.tag(this, "点我互动", pal.accentTint, pal.accent));
        }
        rightCol.addView(meta);
        rightCol.addView(LauncherUi.vGap(this, 5));

        final TextView speechTv = LauncherUi.text(this, GEMINI_POKE_LINES[geminiPokeIdx % GEMINI_POKE_LINES.length], compact ? 12f : 12.5f, pal.label, false);
        speechTv.setBackground(LauncherUi.roundRect(this, pal.inputBg, pal.separator, 10f));
        speechTv.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 7), LauncherUi.dp(this, 10), LauncherUi.dp(this, 7));
        rightCol.addView(speechTv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        row.addView(rightCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row);

        card.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                geminiPokeIdx = (geminiPokeIdx + 1) % GEMINI_POKE_LINES.length;
                speechTv.setText(GEMINI_POKE_LINES[geminiPokeIdx]);
                LauncherUi.popBadge(avRing);
                LauncherUi.popBadge(speechTv);
            }
        });
        return card;
    }

    private void ensureBaAvatars()
    {
        boolean wantDark = pal.dark;
        if (baBmpLoadedDark != wantDark)
        {
            baAronaBmp = null;
            baPlanaBmp = null;
            baBmpLoadedDark = wantDark;
        }
        if (baAronaBmp == null || baAronaBmp.isRecycled())
        {
            baAronaBmp = LauncherUi.loadThemeAssetBitmap(this,
                wantDark ? "ba_arona_etched_dark.png" : "ba_arona_etched_light.png", 256);
        }
        if (baPlanaBmp == null || baPlanaBmp.isRecycled())
        {
            baPlanaBmp = LauncherUi.loadThemeAssetBitmap(this,
                wantDark ? "ba_plana_etched_dark.png" : "ba_plana_etched_light.png", 256);
        }
    }

    private View makeBaAvatarBox(android.graphics.Bitmap bmp, int szPx, int fillCol, int borderCol)
    {
        FrameLayout box = new FrameLayout(this);
        box.setBackground(LauncherUi.roundRect(this, fillCol, borderCol, 10f));
        box.setClipToOutline(true);
        if (bmp != null && !bmp.isRecycled())
        {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bmp);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int pad = LauncherUi.dp(this, 2);
            iv.setPadding(pad, pad, pad, 0);
            box.addView(iv, new FrameLayout.LayoutParams(szPx, szPx));
        }
        else
        {
            View fallback = new View(this);
            fallback.setBackground(new LauncherUi.BaHaloDrawable(pal.dark));
            int inset = LauncherUi.dp(this, 7);
            box.addView(fallback, new FrameLayout.LayoutParams(szPx - inset * 2, szPx - inset * 2, Gravity.CENTER));
        }
        return box;
    }

    private View buildBaCompanionCard(boolean compact)
    {
        ensureBaAvatars();
        FrameLayout cardWrap = new FrameLayout(this);
        cardWrap.setBackground(LauncherUi.baPanelHeaderBg(this, pal));
        cardWrap.setClipToOutline(true);
        cardWrap.setElevation(LauncherUi.dp(this, pal.dark ? 2f : 2.5f));
        cardWrap.setClickable(true);
        cardWrap.setFocusable(true);
        LauncherUi.attachPressMotion(cardWrap);

        // Subtle etched character engraving watermark on the right side of the banner (modeled on Image #5)
        android.graphics.Bitmap wmBmp = pal.dark ? baPlanaBmp : baPlanaBmp;
        if (wmBmp != null && !wmBmp.isRecycled())
        {
            ImageView wmIv = new ImageView(this);
            wmIv.setImageBitmap(wmBmp);
            wmIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            wmIv.setAlpha(pal.dark ? 0.28f : 0.22f);
            int wmW = LauncherUi.dp(this, compact ? 74 : 92);
            int wmH = LauncherUi.dp(this, compact ? 74 : 88);
            FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(wmW, wmH, Gravity.END | Gravity.BOTTOM);
            wlp.rightMargin = LauncherUi.dp(this, compact ? 4 : 112);
            cardWrap.addView(wmIv, wlp);
        }

        LinearLayout row = LauncherUi.row(this);
        row.setPadding(
            LauncherUi.dp(this, compact ? 13f : 16f),
            LauncherUi.dp(this, compact ? 12f : 14f),
            LauncherUi.dp(this, compact ? 13f : 16f),
            LauncherUi.dp(this, compact ? 11f : 13f));

        final LinearLayout avatarCluster = LauncherUi.row(this);
        int avSz = LauncherUi.dp(this, compact ? 42 : 48);
        int boxBg = pal.dark ? 0xFF1F2640 : 0xFFEAF4FF;
        int boxRim = pal.dark ? 0xFF47527A : 0xFF9ACDF2;
        if (pal.dark)
        {
            avatarCluster.addView(makeBaAvatarBox(baPlanaBmp, avSz, boxBg, boxRim), new LinearLayout.LayoutParams(avSz, avSz));
        }
        else
        {
            int duoSz = LauncherUi.dp(this, compact ? 38 : 44);
            avatarCluster.addView(makeBaAvatarBox(baAronaBmp, duoSz, boxBg, boxRim), new LinearLayout.LayoutParams(duoSz, duoSz));
            avatarCluster.addView(LauncherUi.hGap(this, 6));
            avatarCluster.addView(makeBaAvatarBox(baPlanaBmp, duoSz, 0xFFF2F6FC, 0xFFC5D5E8), new LinearLayout.LayoutParams(duoSz, duoSz));
        }
        row.addView(avatarCluster);
        row.addView(LauncherUi.hGap(this, 12));

        LinearLayout midCol = new LinearLayout(this);
        midCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout meta = LauncherUi.row(this);
        String charTitle = pal.dark ? "普拉娜 · P.L.A.N.A" : "阿罗娜 & 普拉娜 · S.C.H.A.L.E";
        meta.addView(LauncherUi.text(this, charTitle, compact ? 13f : 14f, pal.label, true),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        meta.addView(LauncherUi.hGap(this, 6));
        meta.addView(LauncherUi.tag(this, pal.dark ? "暗色模式" : "浅色模式", pal.accentTint, pal.accent));
        if (compact)
        {
            meta.addView(LauncherUi.hGap(this, 5));
            TextView quickMode = LauncherUi.tag(this, pal.dark ? "切阿罗娜 ☀" : "切普拉娜 ☾", pal.gold, pal.goldInk);
            quickMode.setClickable(true);
            quickMode.setFocusable(true);
            quickMode.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v) { toggleAppearance(!pal.dark); }
            });
            LauncherUi.attachPressMotion(quickMode);
            meta.addView(quickMode);
        }
        midCol.addView(meta);
        midCol.addView(LauncherUi.vGap(this, 5));

        final String[] lines = pal.dark ? BA_POKE_LINES_PLANA : BA_POKE_LINES_ARONA;
        final TextView speechTv = LauncherUi.text(this, lines[baPokeIdx % lines.length], compact ? 11.5f : 12.2f, pal.secondary, false);
        speechTv.setLineSpacing(LauncherUi.dp(this, 1.5f), 1f);
        midCol.addView(speechTv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        row.addView(midCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!compact)
        {
            row.addView(LauncherUi.hGap(this, 12));
            TextView switchBtn = LauncherUi.goldButton(this, pal, pal.dark ? "切阿罗娜 ☀" : "切普拉娜 ☾", new View.OnClickListener()
            {
                @Override public void onClick(View v) { toggleAppearance(!pal.dark); }
            });
            row.addView(switchBtn);
        }
        cardWrap.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        cardWrap.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                baPokeIdx = (baPokeIdx + 1) % lines.length;
                speechTv.setText(lines[baPokeIdx]);
                LauncherUi.popBadge(avatarCluster);
                LauncherUi.popBadge(speechTv);
            }
        });
        return cardWrap;
    }

    private TextView singleLine(String value, float size, int color, boolean bold) {
        TextView t = LauncherUi.text(this, value, size, color, bold);
        t.setSingleLine(true);
        t.setHorizontallyScrolling(false);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private String currentColonyAsset() {
        if (pal.ba) return pal.dark ? "colony_plana.png" : "colony_arona.png";
        if (pal.gemini) return pal.dark ? "colony.png" : "colony_prism.png";
        return pal.dark ? "colony_camp.png" : "colony_mineral.png";
    }

    private void requestColonyArt() {
        final String asset = currentColonyAsset();
        if (!asset.equals(colonyAsset)) {
            colonyArt = null;
            colonyAsset = asset;
        }
        if (colonyArt != null || asset.equals(loadingColonyAsset)) return;
        loadingColonyAsset = asset;
        final Context context = getApplicationContext();
        thumbLoader.execute(() -> {
            if (!asset.equals(loadingColonyAsset)) return;
            android.graphics.Bitmap image = LauncherUi.loadThemeAssetBitmap(context, asset, 1024);
            if (image == null && !"colony.png".equals(asset))
                image = LauncherUi.loadThemeAssetBitmap(context, "colony.png", 1024);
            final android.graphics.Bitmap decoded = image;
            uiHandler.post(() -> {
                if (!asset.equals(loadingColonyAsset)) return;
                loadingColonyAsset = null;
                if (isFinishing() || isDestroyed() || !launcherResumed || decoded == null ||
                    !asset.equals(currentColonyAsset())) return;
                colonyArt = decoded;
                if (currentPanorama != null) currentPanorama.setImage(decoded);
            });
        });
    }

    private void addHomeTile(int icon, String value, String hint, int tint, View.OnClickListener action) {
        String name = CARDS[dashboard.getChildCount()];
        boolean narrow = windowWidthDp() < 365;
        int pad = LauncherUi.dp(this, narrow ? 11 : 14);
        LinearLayout card = LauncherUi.glassCard(this, pal, 0, 0);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(pad, LauncherUi.dp(this, 12), pad, LauncherUi.dp(this, 12));
        TextView title = singleLine(name, 12.5f, pal.secondary, true);
        Drawable gauge = null;
        if (!narrow && lastLayoutFontScale <= 1.15f && (icon == PanelIcon.MEMORY || icon == PanelIcon.FILES)) {
            long free = icon == PanelIcon.MEMORY ? stats.availRamMb : stats.freeStorageMb;
            long total = icon == PanelIcon.MEMORY ? stats.totalRamMb : stats.totalStorageMb;
            if (total > 0) gauge = PanelIcon.gauge(pal.separator, tint, LauncherUi.dp(this, 18), (float) free / total);
        }
        title.setCompoundDrawables(new PanelIcon(icon, tint, LauncherUi.dp(this, 17)), null, gauge, null);
        title.setCompoundDrawablePadding(LauncherUi.dp(this, 7));
        card.addView(title);
        card.addView(LauncherUi.vGap(this, 7));
        TextView metric = singleLine(value, 21, pal.label, true);
        metric.setAutoSizeTextTypeUniformWithConfiguration(13, 22, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        metric.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(metric, new LinearLayout.LayoutParams(-1, LauncherUi.dp(this, 29)));
        card.addView(LauncherUi.vGap(this, 3));
        TextView detail = singleLine(hint, 11.5f, pal.secondary, false);
        card.addView(detail);
        if (icon == PanelIcon.AI) {
            homeAiCount = metric;
            homeAiHint = detail;
        }
        card.setContentDescription(name + "，" + value + "，" + hint + "，长按拖动排序");
        card.setOnClickListener(action);
        LauncherUi.attachPressMotion(card);
        dashboard.addTile(card);
    }

    private View buildHomePanel(boolean phone, SharedPreferences prefs, HomeLayout layout, boolean full) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = LauncherUi.row(this);
        head.addView(LauncherUi.text(this, "概览", 17, pal.label, true), new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(head);
        panel.addView(LauncherUi.vGap(this, 9));
        float width = windowWidthDp();
        boolean wide = width >= 1080 || (width >= 550 && (width < 720 || full));
        dashboard = new MovableGrid(this, layout.cards, wide ? 3 : 2, phone ? 9 : 12, pal.accentTint, new MovableGrid.Listener() {
            public void onOrderChanged(String value) {
                if (layoutDraft == null) prefs.edit().putString(HomeLayout.CARDS, value).apply();
            }
            public void onLift(boolean lifted) {
                if (!lifted && homeRefreshDeferred) uiHandler.postDelayed(() -> {
                    if (homeRefreshDeferred && activeTab == TAB_HOME && !isDestroyed() && !isFinishing()) renderActiveTab();
                }, 240);
            }
        });
        boolean loaded = stats.detailsLoaded;
        addHomeTile(PanelIcon.MODS, loaded ? stats.activeModCount + " 个" : "…",
            loaded ? "本地 " + stats.installedModCount + " 个" : "读取中", pal.accent, v -> switchTab(TAB_MODS));
        addHomeTile(PanelIcon.SAVES, loaded ? stats.saveCount + " 份" : "…",
            loaded ? LauncherBackend.formatBytes(stats.saveBytes) : "读取中", pal.accent, v -> openPage(TAB_VER,"saves"));
        addHomeTile(PanelIcon.MEMORY, String.format(Locale.US, "%.1f GB", stats.availRamMb / 1024.0),
            String.format(Locale.US, "共 %.1f GB", stats.totalRamMb / 1024.0), pal.green, v -> showMemoryStatusDialog());
        boolean aiReady = !prefs.getString("ai_key", "").trim().isEmpty();
        addHomeTile(PanelIcon.AI, AiTranslateService.running ? (AiTranslateService.scanning ? "扫描中" :
            AiTranslateService.doneMods + "/" + Math.max(1, AiTranslateService.totalMods))
            : (!lastAiScan.isEmpty() ? "待补 " + lastAiScan.size() : aiReady ? "已配置" : "待配置"),
            AiTranslateService.running ? "已写入 " + AiTranslateService.totalTranslatedEntries + " 条" :
            (aiReady ? "扫描与翻译" : "设置翻译接口"), pal.accent, v -> { aiSubMode = "translate"; switchTab(TAB_AI); });
        int updates = LauncherBackend.countWorkshopOutdated(wsSnapshot);
        homeWorkshopUpdates = updates;
        homeWorkshopBusy = wsServiceKnownRunning && wsSnapshot != null && wsSnapshot.busy;
        homeWorkshopOnline = wsServiceKnownRunning;
        homeWorkshopAccount = wsSnapshot == null ? "" : wsSnapshot.account;
        addHomeTile(PanelIcon.WORKSHOP, homeWorkshopBusy ? "处理中" :
            updates > 0 ? updates + " 项更新" : "浏览", "Steam 创意工坊", pal.accent, v -> switchTab(TAB_WORKSHOP));
        addHomeTile(PanelIcon.FILES, loaded ? LauncherBackend.formatBytes(stats.freeStorageMb << 20) : "…",
            "剩余存储空间", pal.green, v -> { filesSubView = "browse"; switchTab(TAB_FILES); });
        panel.addView(dashboard, new LinearLayout.LayoutParams(-1, -2, 1f));
        return panel;
    }

    private void renderHomeTab()
    {
        final SharedPreferences spHome = getSharedPreferences(PREFS, MODE_PRIVATE);
        LauncherBackend.GameVersionInfo activeVer = stats.activeVersion;
        final boolean phone = isPhoneDevice();
        final boolean phonePort = isPhonePortrait();
        final boolean phoneLand = isPhoneLandscape();
        final String curChipMode = LauncherBackend.getActiveChipMode(this);
        final String curChipModeLabel = LauncherBackend.chipModeLabel(curChipMode);
        final long homeRamMb = stats != null ? stats.totalRamMb : 0L;

        HomeLayout layout = layoutDraft != null ? layoutDraft : new HomeLayout(spHome);
        LinearLayout bar = LauncherUi.row(this);
        if (layoutDraft != null) {
            bar.setPadding(LauncherUi.dp(this,10),0,LauncherUi.dp(this,10),LauncherUi.dp(this,4));
            bar.addView(LauncherUi.neutralButton(this,pal,"取消",v->finishLayout(false)));
            bar.addView(LauncherUi.flexSpacer(this));
            bar.addView(LauncherUi.tintedButton(this,pal,"还原",v->{ layout.reset(); renderActiveTab(); }));
            bar.addView(LauncherUi.hGap(this,6));
            bar.addView(LauncherUi.primaryButton(this,pal,"完成",v->finishLayout(true)));
            editStrip = bar;
            mainShellRef.addView(bar,mainShellRef.indexOfChild(swipeFrame));
            LinearLayout hidden = LauncherUi.row(this);
            for(int id=1;id<8;id++) {
                if(layout.shown(id) || (id==7 && !pal.ba && !pal.gemini)) continue;
                final int module=id;
                hidden.addView(LauncherUi.tintedButton(this,pal,"＋ "+HomeLayout.NAMES[id],v->{
                    layout.hidden &= ~(1<<module);
                    renderActiveTab();
                }));
            }
            if(hidden.getChildCount()>0) contentContainer.addView(scrollWrap(hidden));
            contentContainer.addView(LauncherUi.vGap(this,8));
        }
        View companion = pal.gemini ? buildGeminiCompanionCard(phonePort || isVeryNarrow())
            : pal.ba ? buildBaCompanionCard(phonePort || isVeryNarrow()) : null;

        LinearLayout poster = new LinearLayout(this);
        poster.setOrientation(LinearLayout.VERTICAL);
        requestColonyArt();
        currentPanorama = new LaunchPanorama(pal, getResources().getDisplayMetrics().density, colonyArt);
        poster.setBackground(currentPanorama);
        poster.setClipToOutline(true);
        int inset = LauncherUi.dp(this, phone ? 18 : 22);
        poster.setPadding(inset, inset, inset, inset);
        poster.setMinimumHeight(LauncherUi.dp(this, phoneLand ? 155 : 174));
        String state = stats.gameProcessRunning ? "游戏运行中" : stats.gameReady ? "准备就绪" : "首次设置";
        LinearLayout status = LauncherUi.row(this);
        View dot = new View(this);
        dot.setBackground(LauncherUi.roundRect(this, stats.gameProcessRunning ? pal.green : pal.accent, 0, 99));
        int size = LauncherUi.dp(this, 7);
        status.addView(dot, new LinearLayout.LayoutParams(size, size));
        status.addView(LauncherUi.hGap(this, 7));
        status.addView(singleLine(state, 12, pal.accent, true));
        poster.addView(status);
        poster.addView(LauncherUi.vGap(this, 9));
        TextView version = singleLine(stats.gameReady ? "RimWorld " + shortVersion(stats.gameVersion) : "导入 RimWorld", 25, pal.label, true);
        version.setAutoSizeTextTypeUniformWithConfiguration(14, 27, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        version.setGravity(Gravity.CENTER_VERTICAL);
        version.setOnClickListener(v -> openPage(TAB_VER,"versions"));
        version.setContentDescription(version.getText() + "，管理游戏版本");
        version.setLetterSpacing(-.022f);
        int reserved = LauncherUi.dp(this, windowWidthDp() < 355 ? 68 : phone ? 92 : 100);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-1, LauncherUi.dp(this, 36));
        vlp.rightMargin = reserved;
        poster.addView(version, vlp);
        String pack = activeVer != null && !TextUtils.isEmpty(activeVer.boundModpack) ? activeVer.boundModpack : "当前排序";
        String dlcs = activeVer == null ? "" : activeVer.dlcs;
        String summary = TextUtils.isEmpty(dlcs) || "无".equals(dlcs) ? "" :
            "  ·  " + dlcs.split(" · ").length + " 个 DLC";
        TextView meta = singleLine(stats.gameReady ? pack + summary : "选择正版 PC 游戏目录或 ZIP", 12.5f, pal.secondary, false);
        meta.setOnClickListener(v -> { if (stats.gameReady) switchTab(TAB_MODS); else launchGame(); });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
        mlp.rightMargin = reserved + LauncherUi.dp(this, 10);
        poster.addView(meta, mlp);
        poster.addView(LauncherUi.vGap(this, 18));
        poster.addView(LauncherUi.flexSpacer(this));
        LinearLayout actions = LauncherUi.row(this);
        TextView play = LauncherUi.goldButton(this, pal,
            stats.gameProcessRunning ? "回到游戏" : stats.gameReady ? "立即启动" : "选择本体",
            v -> launchGame());
        play.setTextSize(15);
        play.setSingleLine(true);
        play.setCompoundDrawables(new PanelIcon(PanelIcon.PLAY, pal.goldInk, LauncherUi.dp(this, 16)), null, null, null);
        play.setCompoundDrawablePadding(LauncherUi.dp(this, 7));
        play.setGravity(Gravity.CENTER);
        play.setMinimumHeight(LauncherUi.dp(this, 46));
        play.setPadding(inset,0,inset,0);
        actions.addView(play);
        if (stats.gameProcessRunning) {
            actions.addView(LauncherUi.hGap(this, 10));
            actions.addView(LauncherUi.destructiveButton(this, pal, "结束进程", v ->
                LauncherUi.showAppleDialog(this, "结束后台游戏", "结束前请确认已存档。", null, "结束", true, () -> {
                    LauncherBackend.stopGameProcess(this);
                    refreshStatsAsync();
                }, "取消", null)));
        }
        poster.addView(actions);
        guideTargetHero = poster;
        LinearLayout profile = LauncherUi.glassCard(this, pal, 14, 12);
        LinearLayout tuning = LauncherUi.row(this);
        TextView mode = singleLine("性能模式", 15, pal.label, true);
        mode.setOnClickListener(v -> showEngineSection(1));
        tuning.addView(mode, new LinearLayout.LayoutParams(0,-2,1));
        if (!TextUtils.isEmpty(stats.lastBootSeconds)) {
            TextView bootTag = LauncherUi.goldTag(this, pal, "上次 " + stats.lastBootSeconds);
            bootTag.setOnClickListener(v -> {
                File watch = new File(LauncherBackend.extDir(this), "logs/watch.txt");
                LauncherUi.showAppleScrollDialog(this, "启动耗时", watch.isFile() ?
                    LauncherBackend.readTailPreviewText(watch, 65536) : "暂无记录", "日志目录", () -> {
                    jumpToFolderInBrowser(watch.getParentFile());
                }, "关闭");
            });
            tuning.addView(bootTag);
            tuning.addView(LauncherUi.hGap(this, 6));
        }
        TextView guide = LauncherUi.tag(this, curChipModeLabel+"  ›", pal.accentTint, pal.accent);
        guide.setOnClickListener(v -> showEngineSection(1));
        tuning.addView(guide);
        profile.addView(tuning);
        profile.addView(LauncherUi.vGap(this, 9));
        String curPerf = LauncherBackend.currentPerfProfile(this);
        boolean blockFastBal = (isDimensityGuardLocked() && homeRamMb > 0L && homeRamMb <= 10500L)
            || (isSnapdragonGuardLocked() && homeRamMb > 0L && homeRamMb <= 8500L);
        View perfSeg = LauncherUi.segmentedControl(this, pal,
            new String[] { "极速", "均衡", "省内存" },
            new String[] { "fast", "balanced", "lowmem" },
            curPerf, true, new boolean[] { blockFastBal, blockFastBal, false }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v)
                {
                    applyPerfProfileWithGuardFeedback(v);
                    renderActiveTab();
                }
            });
        profile.addView(perfSeg, new LinearLayout.LayoutParams(-1, -2));
        String perfDescription = blockFastBal ? "设备保护已开启，当前仅可用省内存模式。点右上角查看芯片设置。" : "lowmem".equals(curPerf) ? "降低内存占用，适合模组较多或内存紧张时使用。"
            : "fast".equals(curPerf) ? "优先缩短启动时间，内存占用可能增加。" : "兼顾启动速度和运行时表现。";
        TextView hint=LauncherUi.text(this,perfDescription,12,pal.secondary,false);
        hint.setPadding(0,LauncherUi.dp(this,7),0,0);
        profile.addView(hint);
        View right = buildHomePanel(phone, spHome, layout, layout.full(2));

        // ---- ROW 2: Two Equal Out-of-Game Glass Panels (Core Tools + Background AI & Optimization) ----
        LinearLayout leftCtrl = LauncherUi.groupCard(this, pal);
        leftCtrl.addView(cardHeader("01 // PRECOMPILE & WORKSHOP", "启动与工具", null));
        leftCtrl.addView(LauncherUi.fullDivider(this, pal));

        leftCtrl.addView(LauncherUi.settingRow(this, pal, "芯片模式",
            "骁龙：原生 BC7 · 天玑：ASTC 防崩",
            LauncherUi.segmentedControl(this, pal,
                new String[] { "骁龙模式", "天玑模式" },
                new String[] { LauncherBackend.CHIP_MODE_SNAPDRAGON, LauncherBackend.CHIP_MODE_DIMENSITY },
                curChipMode, false, new LauncherUi.SegmentListener()
                {
                    @Override public void onSelect(String val)
                    {
                        if (!val.equals(curChipMode)) switchChipMode(val, null);
                    }
                })));
        leftCtrl.addView(LauncherUi.insetDivider(this, pal));

        LinearLayout prepBtns = LauncherUi.row(this);
        prepBtns.addView(LauncherUi.neutralButton(this, pal, "预检", new View.OnClickListener()
        {
            @Override public void onClick(View v) { startPrecheckTask(); }
        }));
        prepBtns.addView(LauncherUi.hGap(this, 8));
        prepBtns.addView(LauncherUi.primaryButton(this, pal, "立即预编译", new View.OnClickListener()
        {
            @Override public void onClick(View v) { startOfflineModPrepTask("active", false); }
        }));
        String prepSub = lastModStatusSummary.isEmpty() ? "只处理已保存的启用列表，自动跳过已完成项" : lastModStatusSummary;
        leftCtrl.addView(LauncherUi.settingRow(this, pal, "离线模组预编译", prepSub, prepBtns));
        leftCtrl.addView(LauncherUi.insetDivider(this, pal));

        leftCtrl.addView(LauncherUi.settingRow(this, pal, "高级功能与引擎调优",
            LauncherBackend.describeRuntimeShort(this) + " · 热点重编译 / 进程 / 帧率调度",
            LauncherUi.tintedButton(this, pal, "高级设置 ›", new View.OnClickListener()
            {
                @Override public void onClick(View v) { showAdvancedFeaturesDialog(0); }
            })));
        leftCtrl.addView(LauncherUi.insetDivider(this, pal));

        LinearLayout workshop = LauncherUi.groupCard(this, pal);
        workshop.addView(cardHeader("WORKSHOP", "工坊与诊断", null));
        workshop.addView(LauncherUi.fullDivider(this, pal));
        int outdatedWsCount = homeWorkshopUpdates;
        String wsSub = outdatedWsCount > 0
            ? ("发现 " + outdatedWsCount + " 个已装工坊模组有更新，点击前往一键更新")
            : (wsServiceKnownRunning
                ? ((wsSnapshot != null && !wsSnapshot.account.isEmpty()) ? ("已登录 " + wsSnapshot.account + " · 独立进程运行中") : "独立 :workshop 后台进程运行中")
                : "登录 Steam，浏览合集与下载模组");
        String wsBtnText = outdatedWsCount > 0 ? ("更新 (" + outdatedWsCount + ") ›") : "工坊下载 ›";
        workshop.addView(LauncherUi.settingRow(this, pal, "Steam 创意工坊下载", wsSub,
            outdatedWsCount > 0
                ? LauncherUi.goldButton(this, pal, wsBtnText, new View.OnClickListener()
                {
                    @Override public void onClick(View v) { compactWsPane = "updates"; switchTab(TAB_WORKSHOP); }
                })
                : LauncherUi.tintedButton(this, pal, wsBtnText, new View.OnClickListener()
                {
                    @Override public void onClick(View v) { switchTab(TAB_WORKSHOP); }
                })));
        workshop.addView(LauncherUi.insetDivider(this, pal));

        String logSub = lastLogDigest != null
            ? ("最近扫描：" + lastLogDigest.uniqueGroups + " 类红字（" + lastLogDigest.totalErrorLines + " 次）")
            : "扫描 Player / Port17 日志红字，AI 定位冲突模组";
        workshop.addView(LauncherUi.settingRow(this, pal, "AI 红字日志排错", logSub,
            LauncherUi.neutralButton(this, pal, "一键排错 ›", new View.OnClickListener()
            {
                @Override public void onClick(View v) { aiSubMode = "logfix"; switchTab(TAB_AI); }
            })));
        workshop.addView(LauncherUi.insetDivider(this, pal));

        LinearLayout appearance = LauncherUi.groupCard(this, pal);
        appearance.addView(cardHeader("STYLE", "外观与动画", null));
        appearance.addView(LauncherUi.fullDivider(this, pal));
        appearance.addView(LauncherUi.settingRow(this,pal,"界面风格",uiStyleLabel(pal.uiStyle,pal.dark),
            LauncherUi.tintedButton(this,pal,"外观设置",v->showAppearance())));
        appearance.addView(LauncherUi.settingRow(this,pal,"明暗模式","每个风格单独记忆",
            LauncherUi.segmentedControl(this,pal,new String[]{"浅色","深色"},new String[]{"light","dark"},
                pal.dark?"dark":"light",false,val->toggleAppearance("dark".equals(val)))));

        // Right Panel: Background AI Translation (Works While Playing) + Quick External Tools
        LinearLayout rightCtrl = LauncherUi.groupCard(this, pal);
        rightCtrl.addView(cardHeader("02 // BACKGROUND AI & ASSETS", "翻译与资源",
            AiTranslateService.running ? LauncherUi.tag(this, "后台进行中", pal.greenTint, pal.green) : null));
        rightCtrl.addView(LauncherUi.fullDivider(this, pal));

        if (AiTranslateService.running)
        {
            LinearLayout aiLiveBox = new LinearLayout(this);
            aiLiveBox.setOrientation(LinearLayout.VERTICAL);
            aiLiveBox.setPadding(LauncherUi.dp(this, 18), LauncherUi.dp(this, 12), LauncherUi.dp(this, 16), LauncherUi.dp(this, 12));

            LinearLayout topLine = LauncherUi.row(this);
            liveAiHeadline = LauncherUi.text(this, buildLiveAiHeadline(), 14f, pal.label, true);
            topLine.addView(liveAiHeadline, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            topLine.addView(LauncherUi.tintedButton(this, pal, "详情", new View.OnClickListener()
            {
                @Override public void onClick(View v) { aiSubMode = "translate"; switchTab(TAB_AI); }
            }));
            topLine.addView(LauncherUi.hGap(this, 6));
            topLine.addView(LauncherUi.destructiveButton(this, pal, "停止", new View.OnClickListener()
            {
                @Override public void onClick(View v) { AiTranslateService.requestStop(); toast("正在保存并停止后台汉化…"); }
            }));
            aiLiveBox.addView(topLine);
            aiLiveBox.addView(LauncherUi.vGap(this, 8));

            liveAiProgressBar = LauncherUi.appleProgressBar(this, pal);
            liveAiProgressBar.setProgress(AiTranslateService.overallPercent());
            aiLiveBox.addView(liveAiProgressBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, LauncherUi.dp(this, 6)));
            aiLiveBox.addView(LauncherUi.vGap(this, 6));

            liveAiSubline = LauncherUi.text(this, AiTranslateService.statusLine, 12f, pal.secondary, false);
            liveAiSubline.setSingleLine(true);
            liveAiSubline.setEllipsize(TextUtils.TruncateAt.END);
            aiLiveBox.addView(liveAiSubline);
            rightCtrl.addView(aiLiveBox);
        }
        else
        {
            String lastAi = AiTranslateService.readLastSummary(this);
            String aiSub = !lastAi.isEmpty() ? lastAi : "点击启动后可立刻进游戏，后台持续补全全部英文模组";
            LinearLayout aiBtns = LauncherUi.row(this);
            TextView homeAiBtn = LauncherUi.goldButton(this, pal, "后台全部汉化", new View.OnClickListener()
            {
                @Override public void onClick(View v) { triggerBackgroundAllFromAnywhere(); }
            });
            LauncherUi.attachLeadingSparkle(this, homeAiBtn, 12.5f, false, false, pal.goldInk);
            aiBtns.addView(homeAiBtn);
            aiBtns.addView(LauncherUi.hGap(this, 8));
            aiBtns.addView(LauncherUi.neutralButton(this, pal, "配置", new View.OnClickListener()
            {
                @Override public void onClick(View v) { aiSubMode = "translate"; switchTab(TAB_AI); }
            }));
            rightCtrl.addView(LauncherUi.settingRow(this, pal, "游玩期后台汉化", aiSub, aiBtns));
        }

        rightCtrl.addView(LauncherUi.insetDivider(this, pal));
        rightCtrl.addView(LauncherUi.settingRow(this, pal, "贴图优化与异常修复",
            "安全瘦身超大 PNG（同步遮罩）· 贴图缓存 " + LauncherBackend.formatBytes(stats.textureCacheBytes),
            LauncherUi.tintedButton(this, pal, "前往优化 ›", new View.OnClickListener()
            {
                @Override public void onClick(View v) { filesSubView = "tex"; switchTab(TAB_FILES); }
            })));

        rightCtrl.addView(LauncherUi.insetDivider(this, pal));
        rightCtrl.addView(LauncherUi.settingRow(this, pal, "目录与文件位置", "查看本体、模组、存档与排序快照目录",
            LauncherUi.neutralButton(this, pal, "打开目录", new View.OnClickListener()
            {
                @Override public void onClick(View v) { filesSubView = "browse"; switchTab(TAB_FILES); }
            })));

        View[] panels = {layoutDraft==null ? homeShortcuts(poster) : poster, profile, right, leftCtrl, rightCtrl, workshop, appearance, companion};
        int gap = phone ? 10 : 14;
        board = new HomeEditor(this,pal,contentScroll,layout,panels,!isCompactWidth(),layoutDraft!=null,gap,
            () -> renderActiveTab(), () -> {
                if(homeRefreshDeferred) uiHandler.postDelayed(()->{
                    if(homeRefreshDeferred && activeTab==TAB_HOME && !isDestroyed()) renderActiveTab();
                },240);
            });
        contentContainer.addView(board,new LinearLayout.LayoutParams(-1,-2));
    }

    private void showMemoryStatusDialog()
    {
        String tier = isPhonePortrait() ? "手机竖屏"
            : (isPhoneLandscape() ? "手机横屏"
            : (!isCompactWidth() ? (isShortHeight() ? "横屏紧凑/小平板" : "宽屏平板/桌面")
            : (isVeryNarrow() ? "折叠外屏/窄屏" : "紧凑窗口/折叠分栏")));
        String recPerf = LauncherBackend.perfProfileLabel(LauncherBackend.recommendedPerfProfile(stats.totalRamMb));
        int totalThumbKb = modThumbCache.size() + wsThumbCache.size();
        String thumbTxt = totalThumbKb < 1024 ? (totalThumbKb + " KB") : String.format(Locale.US, "%.2f MB", totalThumbKb / 1024.0);
        String body = "屏幕布局：" + tier + " (" + lastLayoutWidthDp + "×" + lastLayoutHeightDp + " dp)\n"
            + "设备总内存：" + String.format(Locale.US, "%.1f GB", stats.totalRamMb / 1024.0)
            + "（推荐运行档位：" + recPerf + "）\n"
            + "当前可用内存：" + String.format(Locale.US, "%.1f GB", stats.availRamMb / 1024.0) + "\n"
            + "启动器进程 (:launcher)：仅配置时运行，进游戏后自动释放（后台汉化时按需常驻）\n"
            + "主游戏进程：" + (stats.gameProcessRunning ? "后台常驻中（切回零重载）" : "未运行") + "\n"
            + "图片内存缓存：" + thumbTxt + " (模组 + 工坊缩略图)";
        LauncherUi.showAppleDialog(this, "设备与内存状态", body, null,
            "释放图片缓存", false, new Runnable()
            {
                @Override public void run()
                {
                    modThumbCache.evictAll();
                    wsThumbCache.evictAll();
                    System.gc();
                    refreshStatsAsync();
                    toast("已释放启动器图片缓存");
                }
            }, "关闭", null);
    }

    private LinearLayout advSectionCard()
    {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int bgCol = pal.ba
            ? (pal.dark ? 0xFF141827 : 0xFFEAF4FB)
            : (pal.gemini
                ? (pal.dark ? 0xFF161731 : 0xFFF0EEF9)
                : (pal.dark ? 0xFF141310 : 0xFFF3EFE6));
        card.setBackground(LauncherUi.roundRect(this, bgCol, pal.separator, 14f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = LauncherUi.dp(this, 10);
        card.setLayoutParams(lp);
        return card;
    }

    private LinearLayout advSegRow(String title, String subtitle, String[] labels, String[] values, String cur, LauncherUi.SegmentListener listener)
    {
        return advSegRow(title, subtitle, labels, values, cur, null, listener);
    }

    private LinearLayout advSegRow(String title, String subtitle, String[] labels, String[] values, String cur, boolean[] blocked, LauncherUi.SegmentListener listener)
    {
        boolean phone = isPhoneDevice();
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        int hPad = LauncherUi.dp(this, phone ? 13 : 16);
        int vPad = LauncherUi.dp(this, phone ? 10 : 11);
        r.setPadding(hPad, vPad, hPad, vPad);
        r.addView(LauncherUi.text(this, title, phone ? 14f : 14.5f, pal.label, false));
        if (subtitle != null && !subtitle.isEmpty())
        {
            TextView sub = LauncherUi.text(this, subtitle, phone ? 11.5f : 12f, pal.tertiary, false);
            sub.setPadding(0, LauncherUi.dp(this, 3), 0, 0);
            r.addView(sub);
        }
        LinearLayout seg = LauncherUi.segmentedControl(this, pal, labels, values, cur, true, blocked, listener);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = LauncherUi.dp(this, 8);
        r.addView(seg, slp);
        return r;
    }

    private int engineSection;
    private void showEngineSection(int section) {
        engineSection=section;
        showAdvancedFeaturesDialog(2);
    }

    private void showAdvancedFeaturesDialog(int initialTab)
    {
        advancedTabIndex = Math.max(0, Math.min(3, initialTab));
        final boolean phone = isPhoneDevice();
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(true);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(LauncherUi.roundRect(this, pal.card | 0xff000000, pal.cardBorder, 20f));
        int hPad = LauncherUi.dp(this, phone ? 14 : 20);
        sheet.setPadding(hPad, LauncherUi.dp(this, phone ? 14 : 18), hPad, LauncherUi.dp(this, phone ? 12 : 16));

        LinearLayout head = LauncherUi.row(this);
        LinearLayout headLeft = new LinearLayout(this);
        headLeft.setOrientation(LinearLayout.VERTICAL);
        headLeft.addView(LauncherUi.text(this, "高级功能", phone ? 17f : 18.5f, pal.label, true));
        TextView subTv = LauncherUi.text(this, "热点重编译 · 多进程 · 引擎底层调优", 11.5f, pal.secondary, false);
        subTv.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
        headLeft.addView(subTv);
        head.addView(headLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView ovBadge = LauncherUi.tag(this, "", pal.accentTint, pal.accent);
        ovBadge.setVisibility(View.GONE);
        head.addView(ovBadge);
        head.addView(LauncherUi.hGap(this, 6));
        TextView closeX = LauncherUi.neutralButton(this, pal, "×", new View.OnClickListener()
        {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        closeX.setTextSize(15f);
        closeX.setPadding(LauncherUi.dp(this, 11), LauncherUi.dp(this, 4.5f), LauncherUi.dp(this, 11), LauncherUi.dp(this, 4.5f));
        head.addView(closeX);
        sheet.addView(head);

        final LinearLayout segSlot = new LinearLayout(this);
        segSlot.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        segLp.topMargin = LauncherUi.dp(this, 10);
        segLp.bottomMargin = LauncherUi.dp(this, 10);
        sheet.addView(segSlot, segLp);

        final int maxH = Math.round(getResources().getDisplayMetrics().heightPixels * (isShortHeight() ? 0.43f : 0.62f));
        final ScrollView sv = new ScrollView(this)
        {
            @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec)
            {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
            }
        };
        sv.setVerticalScrollBarEnabled(true);
        final LinearLayout bodyBox = new LinearLayout(this);
        bodyBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(bodyBox, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sheet.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout footer = LauncherUi.row(this);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = LauncherUi.dp(this, 12);
        TextView hintTv = LauncherUi.text(this, "显示区域与底层配置在重启游戏后生效", 11f, pal.tertiary, false);
        hintTv.setSingleLine(true);
        hintTv.setEllipsize(TextUtils.TruncateAt.END);
        footer.addView(hintTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        footer.addView(LauncherUi.hGap(this, 8));
        footer.addView(LauncherUi.primaryButton(this, pal, "完成", new View.OnClickListener()
        {
            @Override public void onClick(View v) { dlg.dismiss(); }
        }));
        sheet.addView(footer, flp);

        final boolean[] warmingDlls = { false };
        final String[] warmResultNote = { "" };
        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = new Runnable()
        {
            @Override public void run()
            {
                segSlot.removeAllViews();
                segSlot.addView(LauncherUi.segmentedControl(LauncherActivity.this, pal,
                    new String[] { "热点/JIT", "进程管理", "引擎调优", "缓存配置" },
                    new String[] { "0", "1", "2", "3" },
                    String.valueOf(advancedTabIndex), true, new LauncherUi.SegmentListener()
                    {
                        @Override public void onSelect(String val)
                        {
                            try { advancedTabIndex = Integer.parseInt(val); }
                            catch (Throwable ignored) { advancedTabIndex = 0; }
                            sv.scrollTo(0, 0);
                            rebuild[0].run();
                        }
                    }));

                bodyBox.removeAllViews();
                int ovCount = LauncherBackend.countCustomAdvancedOverrides(LauncherActivity.this);
                if (ovCount > 0)
                {
                    ovBadge.setText("已生效 " + ovCount + " 项");
                    ovBadge.setVisibility(View.VISIBLE);
                }
                else
                {
                    ovBadge.setVisibility(View.GONE);
                }
                if (advancedTabIndex == 0) populateAdvJitTab(bodyBox, rebuild[0]);
                else if (advancedTabIndex == 1) populateAdvProcessTab(bodyBox, dlg, warmingDlls, warmResultNote, rebuild[0]);
                else if (advancedTabIndex == 2) {
                    bodyBox.addView(LauncherUi.segmentedControl(LauncherActivity.this,pal,
                        new String[]{"画面","芯片","内存","调度","触控"},new String[]{"0","1","2","3","4"},
                        String.valueOf(engineSection),true,value->{
                            engineSection=Integer.parseInt(value);
                            sv.scrollTo(0,0);
                            rebuild[0].run();
                        }));
                    populateAdvEngineTab(bodyBox, rebuild[0]);
                }
                else populateAdvCacheTab(bodyBox, dlg, rebuild[0]);
            }
        };
        rebuild[0].run();
        activeAdvDialog = dlg;
        activeAdvRebuild = rebuild[0];
        dlg.setOnDismissListener(new DialogInterface.OnDismissListener()
        {
            @Override public void onDismiss(DialogInterface d)
            {
                if (activeAdvDialog == dlg)
                {
                    activeAdvDialog = null;
                    activeAdvRebuild = null;
                }
            }
        });

        dlg.setContentView(sheet);
        Window w = dlg.getWindow();
        if (w != null)
        {
            w.setBackgroundDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = LauncherUi.dialogWidthPx(this, 560);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.45f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dlg.show();
        LauncherUi.animateSheetEnter(sheet);
    }

    private boolean isDimensityGuardLocked()
    {
        return LauncherBackend.isDimensityGuardActive(this);
    }

    private boolean isSnapdragonGuardLocked()
    {
        return LauncherBackend.isSnapdragonGuardActive(this);
    }

    private void showDimensityGuardBlockedToast(String reason)
    {
        toast("天玑模式已锁定：" + reason + "（引擎调优可解锁）");
    }

    private void showSnapdragonGuardBlockedToast(String reason)
    {
        toast("骁龙模式已锁定：" + reason + "（引擎调优可解锁）");
    }

    private void applyPerfProfileWithGuardFeedback(String pKey)
    {
        boolean guardLocked = isDimensityGuardLocked();
        boolean qcomLocked = isSnapdragonGuardLocked();
        long ramMb = stats != null ? stats.totalRamMb : 0L;
        if (guardLocked && !"lowmem".equals(pKey) && ramMb > 0L && ramMb <= 10500L)
        {
            showDimensityGuardBlockedToast("10G 以下锁定省内存防杀后台");
            return;
        }
        if (qcomLocked && !"lowmem".equals(pKey) && ramMb > 0L && ramMb <= 8500L)
        {
            showSnapdragonGuardBlockedToast("8G 以下锁定省内存防杀后台");
            return;
        }
        LauncherBackend.applyPerfProfile(this, pKey, ramMb);
        if (guardLocked && !"lowmem".equals(pKey) && (ramMb <= 0L || ramMb <= 18000L))
        {
            toast("已切换为" + LauncherBackend.perfProfileLabel(pKey) + "（天玑模式保持安全 GC）");
        }
    }

    private View guardRowIfLocked(View row, boolean locked, final String reason)
    {
        return guardRowIfLocked(row, locked, false, reason);
    }

    /**
     * Protects a locked setting row with a crisp RimWorld-style vector badge (red '!' + green check)
     * placed inline beside the title — never overlapping right-hand switches or segmented controls.
     */
    private View guardRowIfLocked(View row, boolean locked, final boolean forSnapdragon, final String reason)
    {
        if (!locked) return row;
        if (row instanceof LinearLayout)
        {
            LinearLayout ll = (LinearLayout) row;
            LinearLayout titleParent = null;
            if (ll.getChildCount() > 0 && ll.getChildAt(0) instanceof TextView)
            {
                titleParent = ll; // advSegRow
            }
            else if (ll.getChildCount() > 0 && ll.getChildAt(0) instanceof LinearLayout)
            {
                LinearLayout left = (LinearLayout) ll.getChildAt(0);
                if (left.getChildCount() > 0 && left.getChildAt(0) instanceof TextView)
                {
                    titleParent = left; // settingRow
                }
            }
            if (titleParent != null)
            {
                View titleView = titleParent.getChildAt(0);
                titleParent.removeViewAt(0);
                LinearLayout titleRow = LauncherUi.row(this);
                View rimIcon = LauncherUi.rimworldGuardIcon(this, 18f);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    LauncherUi.dp(this, 18f), LauncherUi.dp(this, 18f));
                ilp.rightMargin = LauncherUi.dp(this, 6f);
                titleRow.addView(rimIcon, ilp);
                titleRow.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                titleParent.addView(titleRow, 0);
            }
            if (ll.getChildCount() >= 2)
            {
                ll.getChildAt(ll.getChildCount() - 1).setAlpha(0.48f);
            }
        }
        FrameLayout wrap = new FrameLayout(this);
        wrap.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        View shield = new View(this);
        shield.setClickable(true);
        shield.setFocusable(false);
        shield.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                final String modeLabel = forSnapdragon ? "骁龙模式" : "天玑模式";
                LauncherUi.showAppleDialog(LauncherActivity.this, "该项已被" + modeLabel + "锁定",
                    reason + "。\n\n解锁位置：高级功能 → 引擎调优 → 芯片模式 → 「" + modeLabel + "防误触保护」开关。也可直接在此解锁。", null,
                    "立即解锁", true, new Runnable()
                    {
                        @Override public void run()
                        {
                            long ramMb = stats != null ? stats.totalRamMb : 0L;
                            LauncherBackend.setHardwareGuardUnlocked(LauncherActivity.this, true, ramMb);
                            toast("已临时解锁" + modeLabel + "（可在引擎调优里恢复）");
                            if (activeAdvRebuild != null) activeAdvRebuild.run();
                            if (activeTab == TAB_HOME) renderActiveTab();
                        }
                    }, "取消", null);
            }
        });
        wrap.addView(shield, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return wrap;
    }

    private void populateAdvJitTab(LinearLayout box, final Runnable rebuild)
    {
        final File env = LauncherBackend.runtimeEnvFile(this);
        final File mob = LauncherBackend.mobileTxtFile(this);
        final boolean guardLocked = isDimensityGuardLocked();
        final boolean qcomLocked = isSnapdragonGuardLocked();
        final long curRamMb = stats != null ? stats.totalRamMb : 0L;
        final boolean qcomLowRam8g = qcomLocked && curRamMb > 0L && curRamMb <= 8500L;
        final Runnable syncHomeAndRebuild = new Runnable()
        {
            @Override public void run()
            {
                rebuild.run();
                if (activeTab == TAB_HOME) renderActiveTab();
            }
        };

        if (guardLocked || qcomLocked)
        {
            LinearLayout gBanner = LauncherUi.row(this);
            gBanner.setBackground(LauncherUi.roundRect(this, pal.accentTint, pal.accent, 11f));
            gBanner.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 8), LauncherUi.dp(this, 12), LauncherUi.dp(this, 8));
            String bTxt = guardLocked
                ? "天玑模式已保护 · 引擎调优可切换或解锁"
                : "骁龙模式已保护 · 引擎调优可切换或解锁";
            gBanner.addView(LauncherUi.text(this, bTxt, 11.5f, pal.accent, true));
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            gLp.bottomMargin = LauncherUi.dp(this, 8);
            box.addView(gBanner, gLp);
        }

        String curProf = LauncherBackend.currentPerfProfile(this);
        LinearLayout summaryBox = new LinearLayout(this);
        summaryBox.setOrientation(LinearLayout.VERTICAL);
        summaryBox.setBackground(LauncherUi.roundRect(this, pal.inputBg, 0, 12f));
        summaryBox.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 10), LauncherUi.dp(this, 12), LauncherUi.dp(this, 10));
        summaryBox.addView(LauncherUi.text(this,
            "当前运行配置：" + LauncherBackend.perfProfileLabel(curProf) + "（" + LauncherBackend.describeRuntimeShort(this) + "）",
            12.5f, pal.label, true));
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = LauncherUi.dp(this, 8);
        boolean blockFastBal = (guardLocked && curRamMb > 0L && curRamMb <= 10500L) || qcomLowRam8g;
        View presetSeg = LauncherUi.segmentedControl(this, pal,
            new String[] { "极速进菜单", "均衡热点", "省内存稳定" },
            new String[] { "fast", "balanced", "lowmem" },
            curProf, true, new boolean[] { blockFastBal, blockFastBal, false }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String pKey)
                {
                    applyPerfProfileWithGuardFeedback(pKey);
                    syncHomeAndRebuild.run();
                }
            });
        summaryBox.addView(presetSeg, prLp);
        TextView presetExplain = LauncherUi.text(this,
            "• 极速：关 TieredPGO 加快进菜单；Gen0 64M(低配32M) · 16G+ 堆不限 / ≤12G 封顶3.25G / ≤8G 封顶2.25G · 冷贴图10分\n"
            + "• 均衡（推荐）：开 PGO 保后期 TPS；Gen0 64M(低配32M) · GC0(中低配5/7) · 16G+ 堆不限 / 未知或≤12G 封顶防爆 · 冷贴图10分\n"
            + "• 省内存防杀：关 PGO · GC7~9 强压缩 · Gen0 32M(极低配24M) · 堆顶 1.88G/2.5G/4G · 冷贴图4分 · 临时池16",
            11f, pal.secondary, false);
        presetExplain.setLineSpacing(LauncherUi.dp(this, 2), 1f);
        presetExplain.setPadding(0, LauncherUi.dp(this, 8), 0, 0);
        summaryBox.addView(presetExplain);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.bottomMargin = LauncherUi.dp(this, 10);
        box.addView(summaryBox, sumLp);

        box.addView(LauncherUi.groupLabel(this, pal, "CoreCLR 热点重编译与 JIT（runtime.env）"));
        LinearLayout jitCard = advSectionCard();

        final boolean pgoOn = !"0".equals(LauncherBackend.getKv(env, "DOTNET_TieredPGO", "1"));
        jitCard.addView(LauncherUi.settingRow(this, pal, "热点重编译 (Tiered PGO)",
            "二次优化高频路径，后期 TPS 提升约 9%，首进菜单慢约 5-8 秒",
            LauncherUi.appleSwitch(this, pal, pgoOn, new Runnable()
            {
                @Override public void run()
                {
                    LauncherBackend.setKv(env, "DOTNET_TieredPGO", pgoOn ? "0" : "1");
                    syncHomeAndRebuild.run();
                }
            })));
        jitCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean qjLoopsOn = !"0".equals(LauncherBackend.getKv(env, "DOTNET_TC_QuickJitForLoops", "1"));
        jitCard.addView(LauncherUi.settingRow(this, pal, "循环快速 JIT (QuickJitForLoops)",
            "含循环方法优先快速编译再按需升阶，减轻读档期顿卡",
            LauncherUi.appleSwitch(this, pal, qjLoopsOn, new Runnable()
            {
                @Override public void run()
                {
                    LauncherBackend.setKv(env, "DOTNET_TC_QuickJitForLoops", qjLoopsOn ? "0" : "1");
                    rebuild.run();
                }
            })));
        jitCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean mcJitOn = "1".equals(LauncherBackend.getKv(mob, "multicoreJit", "0"));
        final boolean lockMcJit = guardLocked || qcomLocked;
        jitCard.addView(guardRowIfLocked(LauncherUi.settingRow(this, pal,
            "多核 JIT 预热 (startup.mcj)",
            lockMcJit ? "安卓端无加速，已锁定关闭" : "下次启动利用空余核心提前异步编译",
            LauncherUi.appleSwitch(this, pal, mcJitOn, new Runnable()
            {
                @Override public void run()
                {
                    LauncherBackend.setKv(mob, "multicoreJit", mcJitOn ? "0" : "1");
                    rebuild.run();
                }
            })), lockMcJit, qcomLocked, "多核 JIT 安卓端无加速且增开销"));
        box.addView(jitCard);

        box.addView(LauncherUi.groupLabel(this, pal, "垃圾回收 (GC) 与崩溃符号"));
        LinearLayout gcCard = advSectionCard();

        String rawGc = LauncherBackend.effectiveGcConserveMemory(this, curRamMb);
        String curGc = "8".equals(rawGc) ? "7" : rawGc;
        if (!"0".equals(curGc) && !"5".equals(curGc) && !"7".equals(curGc) && !"9".equals(curGc)) curGc = "0";
        boolean blockGc0 = (guardLocked && (curRamMb <= 0L || curRamMb <= 18000L)) || qcomLowRam8g;
        boolean blockGc5 = (guardLocked && curRamMb > 0L && curRamMb <= 10500L) || qcomLowRam8g;
        gcCard.addView(advSegRow(
            "GC 内存保守级别 (GCConserveMemory)",
            guardLocked ? "16G 以下限 ≥5，10G 以下限 ≥7" : (qcomLowRam8g ? "8G 以下限 ≥7 防杀后台" : "0 更流畅，7~9 更省内存"),
            new String[] { "0 流畅", "5 均衡", "7 省存", "9 极限" },
            new String[] { "0", "5", "7", "9" },
            curGc, new boolean[] { blockGc0, blockGc5, false, false }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if (guardLocked)
                    {
                        long ramMb = stats != null ? stats.totalRamMb : 0L;
                        if (ramMb > 0L && ramMb <= 10500L && ("0".equals(val) || "5".equals(val)))
                        {
                            showDimensityGuardBlockedToast("10G 以下限 GC ≥ 7");
                            rebuild.run();
                            return;
                        }
                        if ((ramMb <= 0L || ramMb <= 18000L) && "0".equals(val))
                        {
                            showDimensityGuardBlockedToast("16G 以下禁 GC=0");
                            rebuild.run();
                            return;
                        }
                    }
                    else if (qcomLowRam8g && ("0".equals(val) || "5".equals(val)))
                    {
                        showSnapdragonGuardBlockedToast("8G 以下限 GC ≥ 7");
                        rebuild.run();
                        return;
                    }
                    LauncherBackend.setKv(env, "DOTNET_GCConserveMemory", val);
                    syncHomeAndRebuild.run();
                }
            }));
        gcCard.addView(LauncherUi.insetDivider(this, pal));

        String rawGen0 = LauncherBackend.getKv(env, "DOTNET_GCgen0size", "0x2000000");
        String curGen0 = ("0x1800000".equalsIgnoreCase(rawGen0) || "0x2000000".equalsIgnoreCase(rawGen0) || "0x4000000".equalsIgnoreCase(rawGen0))
            ? rawGen0.toLowerCase(Locale.US) : "0x2000000";
        boolean blockGen64 = (guardLocked && curRamMb <= 12800L) || qcomLowRam8g;
        gcCard.addView(advSegRow(
            "Gen0 新生代缓冲区 (GCgen0size)",
            guardLocked ? "12G 以下限 ≤32M 防 OOM" : (qcomLowRam8g ? "8G 以下限 ≤32M 防 OOM" : "高配推荐 64M，中低配 24M~32M"),
            new String[] { "24M", "32M", "64M" },
            new String[] { "0x1800000", "0x2000000", "0x4000000" },
            curGen0, new boolean[] { false, false, blockGen64 }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    long ramMb = stats != null ? stats.totalRamMb : 0L;
                    if (guardLocked && ramMb <= 12800L && "0x4000000".equalsIgnoreCase(val))
                    {
                        showDimensityGuardBlockedToast("12G 以下限 Gen0 ≤ 32M");
                        rebuild.run();
                        return;
                    }
                    if (qcomLowRam8g && "0x4000000".equalsIgnoreCase(val))
                    {
                        showSnapdragonGuardBlockedToast("8G 以下限 Gen0 ≤ 32M");
                        rebuild.run();
                        return;
                    }
                    LauncherBackend.setKv(env, "DOTNET_GCgen0size", val);
                    syncHomeAndRebuild.run();
                }
            }));
        gcCard.addView(LauncherUi.insetDivider(this, pal));

        String rawHeap = LauncherBackend.getKv(env, "DOTNET_GCHeapHardLimit", "");
        String curHeap = rawHeap.isEmpty() ? "auto" : rawHeap.toLowerCase(Locale.US);
        if (!"auto".equals(curHeap) && !"0x78000000".equals(curHeap) && !"0x90000000".equals(curHeap)
            && !"0xa0000000".equals(curHeap) && !"0xd0000000".equals(curHeap)
            && !"0x100000000".equals(curHeap) && !"0x140000000".equals(curHeap))
        {
            curHeap = "auto";
        }
        String autoHeapHex = LauncherBackend.recommendedHeapHardLimitHex(curRamMb, false);
        String autoHeapLbl = LauncherBackend.formatHeapLimitLabel(autoHeapHex);
        boolean blockHeap4g = (guardLocked && curRamMb > 0L && curRamMb <= 12800L) || qcomLowRam8g;
        boolean blockHeap3g = qcomLowRam8g || (guardLocked && curRamMb > 0L && curRamMb <= 8500L);
        gcCard.addView(advSegRow(
            "托管堆硬上限 (GCHeapHardLimit)",
            "防止模组托管堆无限膨胀触发 OOM / 杀后台（本机推荐 " + autoHeapLbl + "）",
            new String[] { "自动", "2.25G", "2.5G", "3.25G", "4G" },
            new String[] { "auto", "0x90000000", "0xa0000000", "0xd0000000", "0x100000000" },
            curHeap, new boolean[] { false, false, false, blockHeap3g, blockHeap4g }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if ((guardLocked || qcomLocked) && curRamMb > 0L && curRamMb <= 8500L
                        && ("0xd0000000".equalsIgnoreCase(val) || "0x100000000".equalsIgnoreCase(val)))
                    {
                        String msg = "8G 以下限堆顶 ≤ 2.5G 防杀后台";
                        if (qcomLocked) showSnapdragonGuardBlockedToast(msg);
                        else showDimensityGuardBlockedToast(msg);
                        rebuild.run();
                        return;
                    }
                    if (guardLocked && curRamMb > 0L && curRamMb <= 12800L && "0x100000000".equalsIgnoreCase(val))
                    {
                        showDimensityGuardBlockedToast("12G 以下限堆顶 ≤ 3.25G 防爆内存");
                        rebuild.run();
                        return;
                    }
                    if ("auto".equals(val)) LauncherBackend.removeKv(env, "DOTNET_GCHeapHardLimit");
                    else LauncherBackend.setKv(env, "DOTNET_GCHeapHardLimit", val);
                    syncHomeAndRebuild.run();
                }
            }));
        gcCard.addView(LauncherUi.insetDivider(this, pal));

        final LauncherBackend.DeviceHardwareProfile jitHw = LauncherBackend.detectHardwareProfile(this);
        final boolean noWxOn = LauncherBackend.isEffectiveNoWxEnabled(this);
        gcCard.addView(guardRowIfLocked(LauncherUi.settingRow(this, pal,
            "禁用 W^X 双映射 (39 位内核兼容)",
            "解决联发科 39 位内核 CoreCLR 启动闪退",
            LauncherUi.appleSwitch(this, pal, noWxOn, new Runnable()
            {
                @Override public void run()
                {
                    if (noWxOn)
                    {
                        File nowxMarker = new File(LauncherBackend.gameDir(LauncherActivity.this), ".coreclr-nowx");
                        if (nowxMarker.isFile()) nowxMarker.delete();
                        if (jitHw.isDimensityOrMali) LauncherBackend.setKv(env, "DOTNET_EnableWriteXorExecute", "1");
                        else LauncherBackend.removeKv(env, "DOTNET_EnableWriteXorExecute");
                    }
                    else
                    {
                        LauncherBackend.setKv(env, "DOTNET_EnableWriteXorExecute", "0");
                    }
                    rebuild.run();
                }
            })), guardLocked, "天玑需禁用 W^X 防启动闪退"));
        gcCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean perfMapOn = "3".equals(LauncherBackend.getKv(env, "DOTNET_PerfMapEnabled", "0"))
            || "1".equals(LauncherBackend.getKv(env, "DOTNET_PerfMapEnabled", "0"));
        gcCard.addView(LauncherUi.settingRow(this, pal, "JIT 崩溃符号表 (PerfMapEnabled)",
            "崩溃时输出方法名便于排错（写入 perfmap 目录，增加约 3% 启动耗时）",
            LauncherUi.appleSwitch(this, pal, perfMapOn, new Runnable()
            {
                @Override public void run()
                {
                    if (perfMapOn)
                    {
                        LauncherBackend.setKv(env, "DOTNET_PerfMapEnabled", "0");
                        LauncherBackend.removeKv(env, "DOTNET_PerfMapJitDumpPath");
                    }
                    else
                    {
                        File pmDir = new File(getFilesDir(), "perfmap");
                        pmDir.mkdirs();
                        LauncherBackend.setKv(env, "DOTNET_PerfMapEnabled", "3");
                        LauncherBackend.setKv(env, "DOTNET_PerfMapJitDumpPath", pmDir.getAbsolutePath());
                    }
                    rebuild.run();
                }
            })));
        gcCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean inlineWatchOn = "1".equals(LauncherBackend.getKv(mob, "inlineWatch", "0"));
        gcCard.addView(LauncherUi.settingRow(this, pal, "Harmony 内联风险监测日志 (inlineWatch)",
            "只读诊断日志：记录热编译阶段是否内联了已被补丁的方法（不影响模组兼容）",
            LauncherUi.appleSwitch(this, pal, inlineWatchOn, new Runnable()
            {
                @Override public void run()
                {
                    LauncherBackend.setKv(mob, "inlineWatch", inlineWatchOn ? "0" : "1");
                    rebuild.run();
                }
            })));
        box.addView(gcCard);
    }

    private void populateAdvProcessTab(LinearLayout box, final Dialog dlg, final boolean[] warmingDlls, final String[] warmNote, final Runnable rebuild)
    {
        List<LauncherBackend.ProcessStatusInfo> procs = LauncherBackend.listAppProcesses(this);
        long totalPssKb = 0L;
        for (LauncherBackend.ProcessStatusInfo pi : procs)
        {
            if (pi.running) totalPssKb += pi.pssKb;
        }

        LinearLayout sumBar = new LinearLayout(this);
        sumBar.setOrientation(LinearLayout.VERTICAL);
        sumBar.setBackground(LauncherUi.roundRect(this, pal.inputBg, 0, 12f));
        sumBar.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 10), LauncherUi.dp(this, 12), LauncherUi.dp(this, 10));
        sumBar.addView(LauncherUi.text(this,
            "进程总内存 " + (totalPssKb / 1024L) + " MB · 系统可用 " + String.format(Locale.US, "%.1f GB", stats.availRamMb / 1024.0),
            12.5f, pal.label, true));
        LinearLayout sumActs = LauncherUi.row(this);
        LinearLayout.LayoutParams salp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        salp.topMargin = LauncherUi.dp(this, 8);
        TextView btnRef = LauncherUi.neutralButton(this, pal, "刷新状态", new View.OnClickListener()
        {
            @Override public void onClick(View v) { refreshStatsAsync(); rebuild.run(); }
        });
        TextView btnTrim = LauncherUi.tintedButton(this, pal, "释放闲置进程与缓存", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (isProcessRunning(":workshop") && (wsSnapshot == null || !wsSnapshot.busy))
                {
                    LauncherBackend.stopSubProcess(LauncherActivity.this, ":workshop");
                }
                modThumbCache.evictAll();
                wsThumbCache.evictAll();
                System.gc();
                refreshStatsAsync();
                toast("已清理缩略图缓存并回收闲置后台");
                uiHandler.postDelayed(rebuild, 180L);
            }
        });
        btnRef.setTextSize(12f);
        btnTrim.setTextSize(12f);
        sumActs.addView(btnRef, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f));
        sumActs.addView(LauncherUi.hGap(this, 8));
        sumActs.addView(btnTrim, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));
        sumBar.addView(sumActs, salp);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.bottomMargin = LauncherUi.dp(this, 10);
        box.addView(sumBar, sblp);

        box.addView(LauncherUi.groupLabel(this, pal, "实时进程监控"));
        LinearLayout procCard = advSectionCard();
        for (int i = 0; i < procs.size(); i++)
        {
            final LauncherBackend.ProcessStatusInfo pi = procs.get(i);
            if (i > 0) procCard.addView(LauncherUi.insetDivider(this, pal));
            String pSub = pi.running
                ? ("PID " + pi.pid + " · 实占 " + Math.max(1L, pi.pssKb / 1024L) + " MB")
                : "未运行（按需隔离拉起）";
            View rightAcc;
            if ("".equals(pi.suffix) && pi.running)
            {
                LinearLayout gBtns = LauncherUi.row(this);
                if (stats.gameReady)
                {
                    TextView bGo = LauncherUi.tintedButton(this, pal, "回到", new View.OnClickListener()
                    {
                        @Override public void onClick(View v) { dlg.dismiss(); bringGameTaskToFront(); }
                    });
                    bGo.setTextSize(11.5f);
                    bGo.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5.5f), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5.5f));
                    gBtns.addView(bGo);
                    gBtns.addView(LauncherUi.hGap(this, 6));
                }
                TextView bKill = LauncherUi.destructiveButton(this, pal, "结束", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        LauncherUi.showAppleDialog(LauncherActivity.this, "结束主游戏进程", "结束前请确认已保存存档，此操作将释放游戏内存。", null,
                            "确认结束", true, new Runnable()
                            {
                                @Override public void run()
                                {
                                    LauncherBackend.stopGameProcess(LauncherActivity.this);
                                    refreshStatsAsync();
                                    toast("已结束主游戏进程");
                                    uiHandler.postDelayed(new Runnable()
                                    {
                                        @Override public void run()
                                        {
                                            if (dlg.isShowing()) rebuild.run();
                                            if (activeTab == TAB_HOME) renderActiveTab();
                                        }
                                    }, 160L);
                                }
                            }, "取消", null);
                    }
                });
                bKill.setTextSize(11.5f);
                bKill.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5.5f), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5.5f));
                gBtns.addView(bKill);
                rightAcc = gBtns;
            }
            else if (":launcher".equals(pi.suffix))
            {
                TextView bEvict = LauncherUi.neutralButton(this, pal, "清缓存", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        modThumbCache.evictAll();
                        wsThumbCache.evictAll();
                        System.gc();
                        refreshStatsAsync();
                        toast("已释放图片内存缓存");
                        uiHandler.postDelayed(rebuild, 120L);
                    }
                });
                bEvict.setTextSize(11.5f);
                bEvict.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5.5f), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5.5f));
                rightAcc = bEvict;
            }
            else if (pi.running && pi.killable)
            {
                TextView bStop = LauncherUi.destructiveButton(this, pal, "停止", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        LauncherBackend.stopSubProcess(LauncherActivity.this, pi.suffix);
                        refreshStatsAsync();
                        toast("已停止 " + pi.suffix + " 进程");
                        uiHandler.postDelayed(rebuild, 180L);
                    }
                });
                bStop.setTextSize(11.5f);
                bStop.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5.5f), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5.5f));
                rightAcc = bStop;
            }
            else
            {
                rightAcc = LauncherUi.tag(this, "待机", pal.inputBg, pal.tertiary);
            }
            procCard.addView(LauncherUi.settingRow(this, pal, pi.role, pSub, rightAcc));
        }
        if (AiTranslateService.running)
        {
            procCard.addView(LauncherUi.insetDivider(this, pal));
            TextView bAiStop = LauncherUi.destructiveButton(this, pal, "停止", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    AiTranslateService.requestStop();
                    toast("正在保存进度并停止后台汉化…");
                    uiHandler.postDelayed(rebuild, 220L);
                }
            });
            bAiStop.setTextSize(11.5f);
            bAiStop.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5.5f), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5.5f));
            procCard.addView(LauncherUi.settingRow(this, pal, "后台 AI 汉化任务",
                "总进度 " + AiTranslateService.overallPercent() + "% · " + AiTranslateService.statusLine, bAiStop));
        }
        box.addView(procCard);

        box.addView(LauncherUi.groupLabel(this, pal, "保活与页缓存预热"));
        LinearLayout miscCard = advSectionCard();
        final File mob = LauncherBackend.mobileTxtFile(this);
        final boolean keepAliveOn = !"0".equals(LauncherBackend.getKv(mob, "keepAlive", "1"));
        miscCard.addView(LauncherUi.settingRow(this, pal, "主游戏后台前台保活 (keepAlive)",
            "切出查看启动器或攻略时保护游戏进程不被系统清理",
            LauncherUi.appleSwitch(this, pal, keepAliveOn, new Runnable()
            {
                @Override public void run()
                {
                    LauncherBackend.setKv(mob, "keepAlive", keepAliveOn ? "0" : "1");
                    rebuild.run();
                }
            })));
        miscCard.addView(LauncherUi.insetDivider(this, pal));

        boolean ignoringBat = false;
        if (Build.VERSION.SDK_INT >= 23)
        {
            try
            {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                ignoringBat = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
            }
            catch (Throwable ignored) {}
        }
        TextView batBtn = LauncherUi.tintedButton(this, pal, ignoringBat ? "应用设置 ›" : "去开白名单 ›", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                try
                {
                    Intent it = new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(it);
                }
                catch (Throwable t)
                {
                    try
                    {
                        Intent it = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + getPackageName()));
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(it);
                    }
                    catch (Throwable ignored) {}
                }
            }
        });
        miscCard.addView(LauncherUi.settingRow(this, pal, "系统后台白名单与通知（防 o-stop）",
            ignoringBat ? "已豁免电池优化 · 建议同时在系统开启自启动/完全后台" : "尚未豁免电池优化 · ColorOS/小米切后台易停杀，点右侧去放行",
            batBtn));
        miscCard.addView(LauncherUi.insetDivider(this, pal));

        String warmSub = warmingDlls[0]
            ? "正在多线程预读核心与启用模组 DLL…"
            : (!warmNote[0].isEmpty() ? warmNote[0] : "多线程预读程序集到内核页缓存，加快下次冷启动进菜单速度");
        TextView btnWarm = LauncherUi.tintedButton(this, pal, warmingDlls[0] ? "预热中…" : "立即预热", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (warmingDlls[0]) return;
                warmingDlls[0] = true;
                rebuild.run();
                final long t0 = SystemClock.elapsedRealtime();
                new Thread(new Runnable()
                {
                    @Override public void run()
                    {
                        final long bytes = LauncherBackend.warmGamePageCache(LauncherActivity.this);
                        final long ms = Math.max(1L, SystemClock.elapsedRealtime() - t0);
                        runOnUiThread(new Runnable()
                        {
                            @Override public void run()
                            {
                                warmingDlls[0] = false;
                                String res = "上次预热 " + LauncherBackend.formatBytes(bytes) + String.format(Locale.US, "（耗时 %.1fs）", ms / 1000.0);
                                warmNote[0] = res;
                                toast(res);
                                if (!isFinishing() && !isDestroyed() && dlg.isShowing()) rebuild.run();
                            }
                        });
                    }
                }).start();
            }
        });
        btnWarm.setEnabled(!warmingDlls[0]);
        miscCard.addView(LauncherUi.settingRow(this, pal, "核心 DLL 页缓存预热", warmSub, btnWarm));
        box.addView(miscCard);
    }

    private String readEngineAuditField(String fieldLabel)
    {
        try
        {
            String raw = LauncherBackend.readUtf8(LauncherBackend.engineAuditFile(this));
            if (raw == null || raw.isEmpty()) return "";
            String[] lines = raw.split("\\r?\\n");
            for (int i = 0; i < lines.length; i++)
            {
                String t = lines[i].trim();
                if (t.startsWith(fieldLabel))
                {
                    int eq = t.indexOf('=');
                    if (eq > 0 && eq + 1 < t.length())
                    {
                        return t.substring(eq + 1).trim();
                    }
                }
            }
        }
        catch (Throwable ignored) {}
        return "";
    }

    private void populateAdvEngineTab(LinearLayout box, final Runnable rebuild)
    {
        final File mob = LauncherBackend.mobileTxtFile(this);
        final LauncherBackend.DeviceHardwareProfile hw = LauncherBackend.detectHardwareProfile(this);
        final String curChipMode = LauncherBackend.getActiveChipMode(this);
        final boolean isDimMode = LauncherBackend.CHIP_MODE_DIMENSITY.equals(curChipMode);
        final boolean guardOn = !LauncherBackend.isHardwareGuardUnlocked(this);
        final boolean guardLocked = isDimMode && guardOn;
        final boolean qcomLocked = !isDimMode && guardOn;
        final long engRamMb = stats != null ? stats.totalRamMb : 0L;
        final boolean anyGuard = guardLocked || qcomLocked;
        final boolean low8g = engRamMb > 0L && engRamMb <= 8500L;
        final boolean compatOn = "1".equals(LauncherBackend.getKv(mob, "compatMode", "0"))
            || "true".equalsIgnoreCase(LauncherBackend.getKv(mob, "compatMode", "0"));

        // Card A: Display, FPS & Fullscreen
        if (engineSection==0) box.addView(LauncherUi.groupLabel(this, pal, "画面、帧率与全面屏 (mobile.txt)"));
        LinearLayout dispCard = advSectionCard();
        dispCard.addView(LauncherUi.settingRow(this,pal,"游戏显示区域",GameArea.read(this).summary(),
            LauncherUi.tintedButton(this,pal,"调整四角",v->showDisplayArea())));
        dispCard.addView(LauncherUi.insetDivider(this,pal));

        String rawFps = LauncherBackend.getKv(mob, "frameRate", "60");
        String curFps = ("30".equals(rawFps) || "60".equals(rawFps) || "90".equals(rawFps)
            || "120".equals(rawFps) || "144".equals(rawFps) || "165".equals(rawFps)) ? rawFps : "60";
        dispCard.addView(advSegRow("游戏帧率上限 (frameRate)",
            "手机端推荐 60 帧以控制温控降频，高刷平板与旗舰可选 90~165",
            new String[] { "30", "60", "90", "120", "144", "165" },
            new String[] { "30", "60", "90", "120", "144", "165" },
            curFps, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val) { LauncherBackend.setKv(mob, "frameRate", val); rebuild.run(); }
            }));
        dispCard.addView(LauncherUi.insetDivider(this, pal));

        String rawSched = LauncherBackend.getKv(mob, "schedule", "0");
        String curSched = ("0".equals(rawSched) || "1".equals(rawSched) || "2".equals(rawSched)) ? rawSched : "0";
        dispCard.addView(advSegRow("算力分配策略 (schedule)",
            "高压战斗时优先保画面帧率还是保三倍速逻辑推进",
            new String[] { "默认", "稳帧", "稳倍速" },
            new String[] { "0", "1", "2" },
            curSched, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val) { LauncherBackend.setKv(mob, "schedule", val); rebuild.run(); }
            }));
        dispCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean cutoutOn = "1".equals(LauncherBackend.getKv(mob, "avoidCutout", "0"))
            || "true".equalsIgnoreCase(LauncherBackend.getKv(mob, "avoidCutout", "0"));
        dispCard.addView(LauncherUi.settingRow(this, pal, "游戏内避让挖孔摄像头 (avoidCutout)",
            "在选定显示区域内，自动挪开与挖孔重叠的窗口、资源栏和时间栏"
                + (compatOn ? "（当前已开启兼容模式，此项暂不生效）" : ""),
            LauncherUi.appleSwitch(this, pal, cutoutOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "avoidCutout", cutoutOn ? "0" : "1"); rebuild.run(); }
            })));
        dispCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean winterOn = !"0".equals(LauncherBackend.getKv(mob, "winterShadow", "1"))
            && !"false".equalsIgnoreCase(LauncherBackend.getKv(mob, "winterShadow", "1"));
        dispCard.addView(LauncherUi.settingRow(this, pal, "冬季雪地阴影绘制 (winterShadow)",
            "关闭可减轻冬季大雪地图 GPU 渲染负载",
            LauncherUi.appleSwitch(this, pal, winterOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "winterShadow", winterOn ? "0" : "1"); rebuild.run(); }
            })));
        dispCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean seamsOn = !"0".equals(LauncherBackend.getKv(mob, "atlasSeams", "1"));
        dispCard.addView(LauncherUi.settingRow(this, pal, "图集接缝防渗色 (atlasSeams)",
            "消除贴图缩放与拼接边缘的细微杂线（推荐开启）",
            LauncherUi.appleSwitch(this, pal, seamsOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "atlasSeams", seamsOn ? "0" : "1"); rebuild.run(); }
            })));
        dispCard.addView(LauncherUi.insetDivider(this, pal));

        String rawPlain = LauncherBackend.getKv(mob, "plainIcons", "auto").toLowerCase(Locale.US);
        String curPlain = ("auto".equals(rawPlain) || "0".equals(rawPlain) || "1".equals(rawPlain)) ? rawPlain : "auto";
        dispCard.addView(advSegRow(
            "列表简化图标 (plainIcons)",
            "天玑/Mali 自动开启防灰块，骁龙保持自动保留材质",
            new String[] { "自动", "关闭", "开启" },
            new String[] { "auto", "0", "1" },
            curPlain, new boolean[] { false, guardLocked, qcomLocked }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if (guardLocked && "0".equals(val))
                    {
                        showDimensityGuardBlockedToast("Mali 禁关简化图标防灰块");
                        rebuild.run();
                        return;
                    }
                    if (qcomLocked && "1".equals(val))
                    {
                        showSnapdragonGuardBlockedToast("骁龙无需 Mali 简化图标");
                        rebuild.run();
                        return;
                    }
                    LauncherBackend.setKv(mob, "plainIcons", val);
                    rebuild.run();
                }
            }));
        dispCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean countersOn = "1".equals(LauncherBackend.getKv(mob, "showCounters", "0"))
            || "true".equalsIgnoreCase(LauncherBackend.getKv(mob, "showCounters", "0"));
        dispCard.addView(LauncherUi.settingRow(this, pal, "显示右下角 TPS 和 FPS (showCounters)",
            "同步游戏内「设置 → 界面 → 显示 TPS 和 FPS」，在右下角实时时钟下方显示真实帧率与每秒 tick（若已装性能类 Mod 可关闭避免重复）",
            LauncherUi.appleSwitch(this, pal, countersOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "showCounters", countersOn ? "0" : "1"); rebuild.run(); }
            })));
        dispCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean memOverlayOn = !"0".equals(LauncherBackend.getKv(mob, "showMemOverlay", "1"))
            && !"false".equalsIgnoreCase(LauncherBackend.getKv(mob, "showMemOverlay", "1"));
        dispCard.addView(LauncherUi.settingRow(this, pal, "显示顶部内存悬浮窗 (showMemOverlay)",
            "顶部居中紧凑半透明浮窗，仅显示实时进程内存 (RSS) 与 GPU 显存占用/上限 (VRAM)，不重复显示 FPS/TPS（开开发者模式自动避让）",
            LauncherUi.appleSwitch(this, pal, memOverlayOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "showMemOverlay", memOverlayOn ? "0" : "1"); rebuild.run(); }
            })));
        dispCard.addView(LauncherUi.insetDivider(this, pal));

        dispCard.addView(LauncherUi.settingRow(this, pal, "界面布局兼容模式 (compatMode)",
            "界面与电脑版一致（排查 UI 模组错位）；开启后会停用挖孔避让、指令栏重排与独立 HUD 缩放（需重启生效）",
            LauncherUi.appleSwitch(this, pal, compatOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "compatMode", compatOn ? "0" : "1"); rebuild.run(); }
            })));
        if (engineSection==0) { box.addView(dispCard); return; }

        // Card B0: Chip Mode (Snapdragon / Dimensity) & Vulkan Compatibility (game/vulkan.txt)
        if (engineSection==1) box.addView(LauncherUi.groupLabel(this, pal, "芯片模式（骁龙 / 天玑）"));
        LinearLayout vkCard = advSectionCard();
        final File vkf = LauncherBackend.vulkanTxtFile(this);
        String recMode = LauncherBackend.getRecommendedChipMode(this);
        String modeLabel = LauncherBackend.chipModeLabel(curChipMode);

        LinearLayout chipHeader = LauncherUi.row(this);
        chipHeader.setPadding(LauncherUi.dp(this, 14), LauncherUi.dp(this, 10), LauncherUi.dp(this, 14), LauncherUi.dp(this, 8));
        String chipHeaderTxt = "本机：" + LauncherBackend.shortChipTag(this)
            + " · 推荐" + LauncherBackend.chipModeLabel(recMode)
            + (guardOn ? " · 防误触已开" : " · 已临时解锁");
        chipHeader.addView(LauncherUi.text(this, chipHeaderTxt, 12f, guardOn ? pal.accent : pal.orange, true));
        vkCard.addView(chipHeader);
        vkCard.addView(LauncherUi.insetDivider(this, pal));

        vkCard.addView(advSegRow(
            "切换芯片模式",
            isDimMode ? "天玑：ASTC、全屏障、禁 W^X、防崩护栏" : "骁龙：原生 BC7、保留管线缓存、防误触",
            new String[] { "骁龙模式", "天玑模式" },
            new String[] { LauncherBackend.CHIP_MODE_SNAPDRAGON, LauncherBackend.CHIP_MODE_DIMENSITY },
            curChipMode, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if (!val.equals(curChipMode)) switchChipMode(val, rebuild);
                }
            }));
        vkCard.addView(LauncherUi.insetDivider(this, pal));

        vkCard.addView(LauncherUi.settingRow(this, pal,
            modeLabel + "防误触保护",
            guardOn ? "已锁定高危与跨芯片项（推荐开启）" : "已临时解锁，点此恢复锁定并校准",
            LauncherUi.appleSwitch(this, pal, guardOn, new Runnable()
            {
                @Override public void run()
                {
                    final long ramMb = stats != null ? stats.totalRamMb : 0L;
                    if (guardOn)
                    {
                        String warn = isDimMode
                            ? "解锁后可修改管线缓存、全屏障、ASTC、D24、W^X 与 CPU 绑核，误改易致天玑闪退或花屏。\n\n仅建议排错时临时开启。"
                            : "解锁后可修改 Mali 全屏障、D24、ASTC、图集校验与显存上限，误改易致掉帧、缺块或杀后台。\n\n仅建议排错时临时开启。";
                        LauncherUi.showAppleDialog(LauncherActivity.this, "解锁" + modeLabel + "防误触？", warn, null,
                            "临时解锁", true, new Runnable()
                            {
                                @Override public void run()
                                {
                                    LauncherBackend.setHardwareGuardUnlocked(LauncherActivity.this, true, ramMb);
                                    toast("已临时解锁" + modeLabel);
                                    rebuild.run();
                                    if (activeTab == TAB_HOME) renderActiveTab();
                                }
                            }, "保持锁定", null);
                    }
                    else
                    {
                        LauncherBackend.setHardwareGuardUnlocked(LauncherActivity.this, false, ramMb);
                        toast("已恢复" + modeLabel + "防误触");
                        rebuild.run();
                        if (activeTab == TAB_HOME) renderActiveTab();
                    }
                }
            })));
        vkCard.addView(LauncherUi.insetDivider(this, pal));

        String rawPc = LauncherBackend.getKv(vkf, "pipelinecache", "auto");
        String curPc = ("0".equals(rawPc) || "1".equals(rawPc)) ? rawPc : "auto";
        vkCard.addView(guardRowIfLocked(advSegRow(
            "Vulkan 管线缓存 (pipelinecache)",
            "天玑关闭防并发崩，骁龙开启加速热启动",
            new String[] { "自动", "强制关", "强制开" },
            new String[] { "auto", "0", "1" },
            curPc, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if ("auto".equals(val)) LauncherBackend.removeKv(vkf, "pipelinecache");
                    else LauncherBackend.setKv(vkf, "pipelinecache", val);
                    if ("0".equals(val))
                    {
                        File vkc = LauncherBackend.vkPipelineCacheFile(LauncherActivity.this);
                        if (vkc.isFile()) vkc.delete();
                    }
                    rebuild.run();
                }
            }), guardLocked || qcomLocked, qcomLocked,
            qcomLocked ? "保持开启加速热启动" : "Mali 开启易并发卡死"));
        vkCard.addView(LauncherUi.insetDivider(this, pal));

        String rawBar = LauncherBackend.getKv(vkf, "barriers", "auto");
        String curBar = ("0".equals(rawBar) || "1".equals(rawBar)) ? rawBar : "auto";
        vkCard.addView(guardRowIfLocked(advSegRow(
            "Vulkan 命令全屏障 (barriers)",
            "天玑开启防图标花屏，骁龙禁用防掉帧",
            new String[] { "自动", "强制开", "强制关" },
            new String[] { "auto", "1", "0" },
            curBar, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if ("auto".equals(val)) LauncherBackend.removeKv(vkf, "barriers");
                    else LauncherBackend.setKv(vkf, "barriers", val);
                    rebuild.run();
                }
            }), guardLocked || qcomLocked, qcomLocked,
            qcomLocked ? "Mali 专属，骁龙开启会掉帧" : "Mali 关闭易图标花屏"));
        vkCard.addView(LauncherUi.insetDivider(this, pal));

        String rawD24 = LauncherBackend.getKv(vkf, "depth24", "auto");
        String curD24 = ("0".equals(rawD24) || "1".equals(rawD24)) ? rawD24 : "auto";
        boolean lockD24Row = (guardLocked && hw.isLegacyMali) || qcomLocked;
        vkCard.addView(guardRowIfLocked(advSegRow(
            "深度缓冲 D24 降级 (depth24)",
            "老 Mali 降 D24 防闪退，骁龙保持原生 D32",
            new String[] { "自动", "强制 D24", "强制 D32" },
            new String[] { "auto", "1", "0" },
            curD24, !lockD24Row ? new boolean[] { false, false, guardLocked } : null, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if (guardLocked && "0".equals(val))
                    {
                        showDimensityGuardBlockedToast("Mali 禁强开 D32 防闪退");
                        rebuild.run();
                        return;
                    }
                    if ("auto".equals(val)) LauncherBackend.removeKv(vkf, "depth24");
                    else LauncherBackend.setKv(vkf, "depth24", val);
                    rebuild.run();
                }
            }), lockD24Row, qcomLocked,
            qcomLocked ? "骁龙原生支持 D32" : "老 Mali 需锁定 D24"));
        if (engineSection==1) { box.addView(vkCard); return; }

        // Card B: ASTC Textures & Memory Trim
        if (engineSection==2) box.addView(LauncherUi.groupLabel(this, pal, "ASTC 贴图与内存裁剪"));
        LinearLayout memCard = advSectionCard();
        final String qcomAstcReason = "骁龙原生 BC7，无需 ASTC";

        final boolean astcOn = !"0".equals(LauncherBackend.getKv(mob, "astc", "1"));
        memCard.addView(guardRowIfLocked(LauncherUi.settingRow(this, pal,
            "ASTC 硬件压缩 (astc)",
            "仅天玑/Mali 生效，骁龙原生用 BC7",
            LauncherUi.appleSwitch(this, pal, astcOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "astc", astcOn ? "0" : "1"); rebuild.run(); }
            })), guardLocked || qcomLocked, qcomLocked,
            qcomLocked ? qcomAstcReason : "Mali 关 ASTC 显存暴涨 4 倍"));
        memCard.addView(LauncherUi.insetDivider(this, pal));

        String rawAq = LauncherBackend.getKv(mob, "astcQuality", "10");
        String curAq = ("0".equals(rawAq) || "10".equals(rawAq) || "60".equals(rawAq) || "98".equals(rawAq))
            ? rawAq : ("85".equals(rawAq) ? "98" : "10");
        memCard.addView(guardRowIfLocked(advSegRow(
            "ASTC 编码画质 (astcQuality)",
            "仅天玑/Mali 生效，默认 10（老 Mali 选 0）",
            new String[] { "极速 0", "标准 10", "高清 60", "精细 98" },
            new String[] { "0", "10", "60", "98" },
            curAq, !qcomLocked ? new boolean[] { false, false, false, guardLocked } : null, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if (guardLocked && "98".equals(val))
                    {
                        showDimensityGuardBlockedToast("98 档极慢易退回 4 倍 RGBA");
                        rebuild.run();
                        return;
                    }
                    LauncherBackend.setKv(mob, "astcQuality", val);
                    rebuild.run();
                }
            }), qcomLocked, true, qcomAstcReason));
        memCard.addView(LauncherUi.insetDivider(this, pal));

        String defAt = Runtime.getRuntime().availableProcessors() >= 8 ? "2" : "1";
        String rawAt = LauncherBackend.getKv(mob, "astcThreads", defAt);
        String curAt = ("1".equals(rawAt) || "2".equals(rawAt) || "4".equals(rawAt)) ? rawAt : defAt;
        memCard.addView(guardRowIfLocked(advSegRow(
            "ASTC 并发线程 (astcThreads)",
            "仅天玑/Mali 生效，推荐 ≤2 核",
            new String[] { "1 核", "2 核", "4 核" },
            new String[] { "1", "2", "4" },
            curAt, !qcomLocked ? new boolean[] { false, false, guardLocked } : null, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if (guardLocked && "4".equals(val))
                    {
                        showDimensityGuardBlockedToast("4 核转码易抢核爆内存");
                        rebuild.run();
                        return;
                    }
                    LauncherBackend.setKv(mob, "astcThreads", val);
                    rebuild.run();
                }
            }), qcomLocked, true, qcomAstcReason));
        memCard.addView(LauncherUi.insetDivider(this, pal));

        String rawAc = LauncherBackend.getKv(mob, "astcCacheMB", "auto");
        String curAc = ("2048".equals(rawAc) || "4096".equals(rawAc) || "6144".equals(rawAc)) ? rawAc : "auto";
        memCard.addView(guardRowIfLocked(advSegRow(
            "ASTC 磁盘缓存上限 (astcCacheMB)",
            "仅天玑/Mali 生效，自动按可用空间分配 3G~8G",
            new String[] { "自动", "2G", "4G", "6G" },
            new String[] { "auto", "2048", "4096", "6144" },
            curAc, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if ("auto".equals(val)) LauncherBackend.removeKv(mob, "astcCacheMB");
                    else LauncherBackend.setKv(mob, "astcCacheMB", val);
                    rebuild.run();
                }
            }), qcomLocked, true, qcomAstcReason));
        memCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean trimOn = !"0".equals(LauncherBackend.getKv(mob, "trimAfterLoad", "1"));
        memCard.addView(guardRowIfLocked(LauncherUi.settingRow(this, pal,
            "读档后内存裁剪 (trimAfterLoad)",
            "进图后整理大对象堆并归还空闲页",
            LauncherUi.appleSwitch(this, pal, trimOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "trimAfterLoad", trimOn ? "0" : "1"); rebuild.run(); }
            })), guardLocked || qcomLocked, qcomLocked, "保持读档裁剪防杀后台"));
        memCard.addView(LauncherUi.insetDivider(this, pal));

        String rawSwap = LauncherBackend.getKv(mob, "trimSwapLimit", "512");
        String curSwap = ("256".equals(rawSwap) || "512".equals(rawSwap) || "1024".equals(rawSwap)) ? rawSwap : "512";
        memCard.addView(advSegRow(
            "裁剪 Swap 阈值 (trimSwapLimit)",
            "超阈值跳过全堆遍历防假死（8G 限 256M，其余 512M）",
            new String[] { "256M", "512M", "1024M" },
            new String[] { "256", "512", "1024" },
            curSwap, new boolean[] { false, anyGuard && low8g, anyGuard }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if (guardLocked || qcomLocked)
                    {
                        long ramMb = stats != null ? stats.totalRamMb : 0L;
                        int limit = (ramMb > 0L && ramMb <= 8500L) ? 256 : 512;
                        try
                        {
                            if (Integer.parseInt(val) > limit)
                            {
                                String msg = "Swap 上限 " + limit + "M 防假死";
                                if (qcomLocked) showSnapdragonGuardBlockedToast(msg);
                                else showDimensityGuardBlockedToast(msg);
                                rebuild.run();
                                return;
                            }
                        }
                        catch (Throwable ignored) {}
                    }
                    LauncherBackend.setKv(mob, "trimSwapLimit", val);
                    rebuild.run();
                }
            }));
        memCard.addView(LauncherUi.insetDivider(this, pal));

        String rawCold = LauncherBackend.getKv(mob, "coldTextureMinutes", "10");
        if ("5".equals(rawCold)) rawCold = "4";
        String curCold = ("0".equals(rawCold) || "4".equals(rawCold) || "10".equals(rawCold) || "20".equals(rawCold)) ? rawCold : "10";
        memCard.addView(advSegRow(
            "冷贴图自动卸载 (coldTextureMinutes)",
            "定时卸载闲置贴图省显存（默认 10 分，8G 限 4 分）",
            new String[] { "关闭", "4分", "10分", "20分" },
            new String[] { "0", "4", "10", "20" },
            curCold, new boolean[] { anyGuard, false, anyGuard && low8g, anyGuard && low8g }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    long ramMb = stats != null ? stats.totalRamMb : 0L;
                    if ((guardLocked || qcomLocked) && "0".equals(val))
                    {
                        if (qcomLocked) showSnapdragonGuardBlockedToast("禁关冷贴图卸载防杀后台");
                        else showDimensityGuardBlockedToast("禁关冷贴图卸载防显存溢出");
                        rebuild.run();
                        return;
                    }
                    if ((guardLocked || qcomLocked) && ramMb > 0L && ramMb <= 8500L && !"4".equals(val))
                    {
                        if (qcomLocked) showSnapdragonGuardBlockedToast("8G 以下锁定 4 分钟");
                        else showDimensityGuardBlockedToast("8G 以下锁定 4 分钟");
                        rebuild.run();
                        return;
                    }
                    LauncherBackend.setKv(mob, "coldTextureMinutes", val);
                    rebuild.run();
                }
            }));
        memCard.addView(LauncherUi.insetDivider(this, pal));

        String rawTemp = LauncherBackend.getKv(mob, "keepTemporaries", "32");
        String curTemp = ("16".equals(rawTemp) || "32".equals(rawTemp) || "64".equals(rawTemp)) ? rawTemp : "32";
        boolean blockTemp32 = anyGuard && low8g;
        boolean blockTemp64 = guardLocked || (qcomLocked && engRamMb <= 12800L);
        memCard.addView(advSegRow(
            "临时贴图复用池 (keepTemporaries)",
            "限制单帧临时 RenderTexture 数量防爆 Swap",
            new String[] { "16", "32", "64" },
            new String[] { "16", "32", "64" },
            curTemp, new boolean[] { false, blockTemp32, blockTemp64 }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if (guardLocked || qcomLocked)
                    {
                        long ramMb = stats != null ? stats.totalRamMb : 0L;
                        int limit;
                        if (ramMb > 0L && ramMb <= 8500L) limit = 16;
                        else if (qcomLocked && ramMb > 12800L) limit = 64;
                        else limit = 32;
                        try
                        {
                            if (Integer.parseInt(val) > limit)
                            {
                                String msg = "临时池上限 " + limit + " 防爆 Swap";
                                if (qcomLocked) showSnapdragonGuardBlockedToast(msg);
                                else showDimensityGuardBlockedToast(msg);
                                rebuild.run();
                                return;
                            }
                        }
                        catch (Throwable ignored) {}
                    }
                    LauncherBackend.setKv(mob, "keepTemporaries", val);
                    rebuild.run();
                }
            }));
        memCard.addView(LauncherUi.insetDivider(this, pal));

        final String rawVram = LauncherBackend.readVramBudgetSetting(this);
        final String curVram = ("4096".equals(rawVram) || "6144".equals(rawVram) || "8192".equals(rawVram) || "0".equals(rawVram))
            ? rawVram : "auto";
        final boolean vramRisky = "6144".equals(curVram) || "8192".equals(curVram) || "0".equals(curVram);
        final long vramRamMb = stats != null ? stats.totalRamMb : 0L;
        boolean blockVram4g = anyGuard && low8g;
        boolean blockVram68 = guardLocked || (qcomLocked && vramRamMb <= 12800L);
        boolean blockVramUnl = guardLocked || qcomLocked;
        memCard.addView(advSegRow(
            "引擎显存上限 (vram.txt)",
            "默认自动封顶 4G，16G+ 骁龙可按需调至 6G/8G（重启生效）",
            new String[] { "自动≤4G", "4G", "6G", "8G", "不限" },
            new String[] { "auto", "4096", "6144", "8192", "0" },
            curVram, new boolean[] { false, blockVram4g, blockVram68, blockVram68, blockVramUnl }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(final String val)
                {
                    if (val.equals(curVram)) return;
                    if (anyGuard && low8g && "4096".equals(val))
                    {
                        String msg = "8G 以下自动限制 ≤3G，禁强设 4G";
                        if (qcomLocked) showSnapdragonGuardBlockedToast(msg);
                        else showDimensityGuardBlockedToast(msg);
                        rebuild.run();
                        return;
                    }
                    if (guardLocked && ("6144".equals(val) || "8192".equals(val) || "0".equals(val)))
                    {
                        showDimensityGuardBlockedToast("显存预算封顶 ≤4G 防强杀");
                        rebuild.run();
                        return;
                    }
                    if (qcomLocked)
                    {
                        if ("0".equals(val))
                        {
                            showSnapdragonGuardBlockedToast("禁设「不限」防系统看门狗强杀");
                            rebuild.run();
                            return;
                        }
                        if (vramRamMb <= 12800L && ("6144".equals(val) || "8192".equals(val)))
                        {
                            showSnapdragonGuardBlockedToast("12G 以下限 ≤4G，16G+ 可放宽");
                            rebuild.run();
                            return;
                        }
                    }
                    if ("6144".equals(val) || "8192".equals(val) || "0".equals(val))
                    {
                        String targetLabel = "0".equals(val) ? "解除上限（不限）" : ("提高至 " + (Integer.parseInt(val) / 1024) + " GB");
                        String warnMsg = "确定将引擎显存预算" + targetLabel + "？\n\n"
                            + "【潜在危害】\n"
                            + "1. 系统看门狗强杀闪退：安卓 CPU 与 GPU 共用物理内存，图形内存冲过约 6 GB 时极易被系统判定“内存泄漏”并直接强杀游戏，未保存存档会瞬间丢失；\n"
                            + "2. 爆内存与严重卡顿：推迟冷贴图卸载后，300~500+ 模组下更易触发 zRAM 频繁换出、发热掉帧甚至整机卡死；\n"
                            + "3. 仅推荐 16 GB+ 大内存机型在排查冷贴图重载卡顿时谨慎测试，12 GB 及以下机型切勿放宽。";
                        LauncherUi.showAppleDialog(LauncherActivity.this, "高风险显存设置确认", warnMsg, null,
                            "了解风险并应用", true, new Runnable()
                            {
                                @Override public void run()
                                {
                                    LauncherBackend.writeVramBudgetSetting(LauncherActivity.this, val);
                                    rebuild.run();
                                }
                            }, "保持安全默认", new Runnable()
                            {
                                @Override public void run() { rebuild.run(); }
                            });
                    }
                    else
                    {
                        LauncherBackend.writeVramBudgetSetting(LauncherActivity.this, val);
                        rebuild.run();
                    }
                }
            }));

        LinearLayout vramWarnBox = new LinearLayout(this);
        vramWarnBox.setOrientation(LinearLayout.VERTICAL);
        vramWarnBox.setBackground(LauncherUi.roundRect(this,
            vramRisky ? pal.redTint : pal.orangeTint,
            vramRisky ? pal.red : 0, 10f));
        vramWarnBox.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 8), LauncherUi.dp(this, 12), LauncherUi.dp(this, 8));
        String vramWarnTitle = vramRisky
            ? ("⚠ 当前已放宽显存上限（" + ("0".equals(curVram) ? "不限" : (Integer.parseInt(curVram) / 1024) + " GB") + " · 高风险）")
            : "⚠ 放宽或解除 4096 MB 上限的危害说明";
        vramWarnBox.addView(LauncherUi.text(this, vramWarnTitle, 11.5f, vramRisky ? pal.red : pal.orange, true));
        TextView vramWarnBody = LauncherUi.text(this,
            "• 强杀闪退：安卓共用物理内存，图形内存超过 ~6 GB 易触发系统内存泄漏看门狗无征兆杀进程（存档丢失）；\n"
            + "• 卡顿与发热：推迟冷贴图卸载会显著推高 zRAM 换出与发热；12 GB 及以下设备切勿放宽，日常强烈建议保持「自动≤4G」。",
            11f, pal.secondary, false);
        vramWarnBody.setPadding(0, LauncherUi.dp(this, 3), 0, 0);
        vramWarnBox.addView(vramWarnBody);
        String lastVramAudit = readEngineAuditField("VRAM 显存预算上限");
        if (!lastVramAudit.isEmpty())
        {
            TextView tvAuditVram = LauncherUi.text(this, "上次游戏实测：" + lastVramAudit, 10.5f, pal.tertiary, false);
            tvAuditVram.setPadding(0, LauncherUi.dp(this, 4), 0, 0);
            vramWarnBox.addView(tvAuditVram);
        }
        LinearLayout.LayoutParams vwLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vwLp.leftMargin = LauncherUi.dp(this, 12);
        vwLp.rightMargin = LauncherUi.dp(this, 12);
        vwLp.bottomMargin = LauncherUi.dp(this, 10);
        memCard.addView(vramWarnBox, vwLp);
        if (engineSection==2) { box.addView(memCard); return; }

        // Card C: CPU Affinity & ADPF
        if (engineSection==3) box.addView(LauncherUi.groupLabel(this, pal, "CPU 核心亲和与 ADPF 系统调度"));
        LinearLayout cpuCard = advSectionCard();

        int pinVal = 0;
        try { pinVal = Integer.parseInt(LauncherBackend.getKv(mob, "schedPin", "0").trim()); }
        catch (Throwable ignored) {}
        int hintMsVal = 0;
        try { hintMsVal = Integer.parseInt(LauncherBackend.getKv(mob, "schedHintMs", "0").trim()); }
        catch (Throwable ignored) {}
        final boolean pinOn = pinVal != 0;
        final boolean hintAutoOn = !"0".equals(LauncherBackend.getKv(mob, "schedHintAuto", hintMsVal == 16 ? "1" : "0").trim())
            && !"false".equalsIgnoreCase(LauncherBackend.getKv(mob, "schedHintAuto", hintMsVal == 16 ? "1" : "0").trim());
        String curSchedPreset = (pinOn && (hintAutoOn || hintMsVal > 0)) ? "2" : (pinOn ? "1" : "0");
        final String schedLockReason = "天玑需保持系统调度防掉帧";
        cpuCard.addView(guardRowIfLocked(advSegRow(
            "CPU 调度策略（同步游戏内画面页）",
            "默认由系统均衡调度；大核+ADPF 更易撞温控降频",
            new String[] { "默认 (系统)", "大核专享", "大核+ADPF" },
            new String[] { "0", "1", "2" },
            curSchedPreset, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val)
                {
                    if ("1".equals(val))
                    {
                        LauncherBackend.setKv(mob, "schedPin", "1");
                        LauncherBackend.setKv(mob, "schedClear", "1");
                        LauncherBackend.setKv(mob, "schedWorkers", "big");
                        LauncherBackend.setKv(mob, "schedRender", "sys");
                        LauncherBackend.setKv(mob, "schedHintAuto", "0");
                        LauncherBackend.setKv(mob, "schedHintMs", "0");
                        LauncherBackend.setKv(mob, "schedHintFlags", "0");
                    }
                    else if ("2".equals(val))
                    {
                        LauncherBackend.setKv(mob, "schedPin", "1");
                        LauncherBackend.setKv(mob, "schedClear", "1");
                        LauncherBackend.setKv(mob, "schedWorkers", "big");
                        LauncherBackend.setKv(mob, "schedRender", "sys");
                        LauncherBackend.setKv(mob, "schedHintAuto", "1");
                        LauncherBackend.setKv(mob, "schedHintMs", "-1");
                        LauncherBackend.setKv(mob, "schedHintFlags", "0");
                    }
                    else
                    {
                        LauncherBackend.setKv(mob, "schedPin", "0");
                        LauncherBackend.setKv(mob, "schedClear", "0");
                        LauncherBackend.setKv(mob, "schedWorkers", "sys");
                        LauncherBackend.setKv(mob, "schedRender", "sys");
                        LauncherBackend.setKv(mob, "schedHintAuto", "0");
                        LauncherBackend.setKv(mob, "schedHintMs", "0");
                        LauncherBackend.setKv(mob, "schedHintFlags", "0");
                    }
                    rebuild.run();
                }
            }), guardLocked, schedLockReason));
        cpuCard.addView(LauncherUi.insetDivider(this, pal));

        String rawWorkers = LauncherBackend.getKv(mob, "schedWorkers", "sys");
        String curWorkers = ("sys".equals(rawWorkers) || "nosmall".equals(rawWorkers) || "big".equals(rawWorkers)) ? rawWorkers : "sys";
        cpuCard.addView(guardRowIfLocked(advSegRow(
            "工作线程核心亲和 (schedWorkers)",
            "控制并行 JobWorker 是否避开小核",
            new String[] { "系统", "禁小核", "仅大核" },
            new String[] { "sys", "nosmall", "big" },
            curWorkers, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val) { LauncherBackend.setKv(mob, "schedWorkers", val); rebuild.run(); }
            }), guardLocked, schedLockReason));
        cpuCard.addView(LauncherUi.insetDivider(this, pal));

        String rawRender = LauncherBackend.getKv(mob, "schedRender", "sys");
        String curRender = ("sys".equals(rawRender) || "nosmall".equals(rawRender) || "big".equals(rawRender)) ? rawRender : "sys";
        cpuCard.addView(guardRowIfLocked(advSegRow(
            "渲染线程核心亲和 (schedRender)",
            "指定渲染线程运行的 CPU 核心范围",
            new String[] { "系统", "禁小核", "仅大核" },
            new String[] { "sys", "nosmall", "big" },
            curRender, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val) { LauncherBackend.setKv(mob, "schedRender", val); rebuild.run(); }
            }), guardLocked, schedLockReason));
        cpuCard.addView(LauncherUi.insetDivider(this, pal));

        cpuCard.addView(guardRowIfLocked(LauncherUi.settingRow(this, pal,
            "主线程绑定超大核 (schedPin)",
            "锁定单核最高主频跑主循环（发热更高）",
            LauncherUi.appleSwitch(this, pal, pinOn, new Runnable()
            {
                @Override public void run()
                {
                    LauncherBackend.setKv(mob, "schedPin", pinOn ? "0" : "1");
                    LauncherBackend.setKv(mob, "schedClear", pinOn ? "0" : "1");
                    rebuild.run();
                }
            })), guardLocked, schedLockReason));
        cpuCard.addView(LauncherUi.insetDivider(this, pal));

        cpuCard.addView(guardRowIfLocked(LauncherUi.settingRow(this, pal,
            "ADPF 性能提示会话 (schedHintAuto)",
            "向系统汇报每帧负载以稳住频率",
            LauncherUi.appleSwitch(this, pal, hintAutoOn, new Runnable()
            {
                @Override public void run()
                {
                    LauncherBackend.setKv(mob, "schedHintAuto", hintAutoOn ? "0" : "1");
                    LauncherBackend.setKv(mob, "schedHintMs", hintAutoOn ? "0" : "-1");
                    rebuild.run();
                }
            })), guardLocked, schedLockReason));
        cpuCard.addView(LauncherUi.insetDivider(this, pal));

        String rawBatch = LauncherBackend.getKv(mob, "jobBatches", "8");
        String curBatch = ("0".equals(rawBatch) || "4".equals(rawBatch) || "8".equals(rawBatch) || "12".equals(rawBatch)) ? rawBatch : "8";
        cpuCard.addView(advSegRow("并行任务切片粒度 (jobBatches)",
            "大核小核混合架构下细分工作片可减少木桶效应等待",
            new String[] { "关闭(0)", "4", "8(默认)", "12" },
            new String[] { "0", "4", "8", "12" },
            curBatch, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val) { LauncherBackend.setKv(mob, "jobBatches", val); rebuild.run(); }
            }));
        if (engineSection==3) { box.addView(cpuCard); return; }

        // Card D: Phone Touch & Gameplay Comfort (Zero mod compatibility risk)
        if (engineSection==4) box.addView(LauncherUi.groupLabel(this, pal, "触控、按键与 HUD"));
        LinearLayout touchCard = advSectionCard();

        String mobilePerf = LauncherBackend.getKv(mob, "mobilePerformance", "1");
        final boolean optimizeTouch = !"0".equals(mobilePerf) && !"false".equalsIgnoreCase(mobilePerf);
        touchCard.addView(LauncherUi.settingRow(this, pal, "手机触控优化",
            "复用按键绘制回调，减少空闲视角摇杆计算。游戏内「选项 → 界面」也可切换。",
            LauncherUi.appleSwitch(this, pal, optimizeTouch, () -> {
                LauncherBackend.setKv(mob, "mobilePerformance", optimizeTouch ? "0" : "1");
                rebuild.run();
            })));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        String rawInMode = LauncherBackend.getKv(mob, "inputMode", "auto").toLowerCase(Locale.US);
        String curInMode = ("auto".equals(rawInMode) || "touch".equals(rawInMode) || "mouse".equals(rawInMode)) ? rawInMode : "auto";
        touchCard.addView(advSegRow("交互模式 (inputMode)",
            "外接蓝牙键鼠/手柄或纯手指触摸游玩切换",
            new String[] { "自动", "纯触控", "键鼠" },
            new String[] { "auto", "touch", "mouse" },
            curInMode, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val) { LauncherBackend.setKv(mob, "inputMode", val); rebuild.run(); }
            }));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        String rawGScale = LauncherBackend.getKv(mob, "gizmoScale", "100");
        String curGScale = ("70".equals(rawGScale) || "85".equals(rawGScale) || "100".equals(rawGScale)) ? rawGScale : "100";
        touchCard.addView(advSegRow("底部指令按钮缩放 (gizmoScale)",
            "手机窄屏推荐 85% 或 70% 以免命令栏遮挡地图"
                + (compatOn ? "（当前已开启兼容模式，此项暂不生效）" : ""),
            new String[] { "70%", "85%", "100%" },
            new String[] { "70", "85", "100" },
            curGScale, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val) { LauncherBackend.setKv(mob, "gizmoScale", val); rebuild.run(); }
            }));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        String rawGRows = LauncherBackend.getKv(mob, "gizmoRows", "2");
        String curGRows = ("1".equals(rawGRows) || "2".equals(rawGRows) || "3".equals(rawGRows) || "0".equals(rawGRows)) ? rawGRows : "2";
        touchCard.addView(advSegRow("指令栏最大行数 (gizmoRows)",
            "命令图标超过设定行数时自动缩小（最小 60%）；不限(关) 则按常规多行排布"
                + (compatOn ? "（当前已开启兼容模式，此项暂不生效）" : ""),
            new String[] { "1 行", "2 行", "3 行", "不限(关)" },
            new String[] { "1", "2", "3", "0" },
            curGRows, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val) { LauncherBackend.setKv(mob, "gizmoRows", val); rebuild.run(); }
            }));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean tapAssistOn = !"0".equals(LauncherBackend.getKv(mob, "tapAssist", "1"));
        touchCard.addView(LauncherUi.settingRow(this, pal, "小按钮触控容错辅助 (tapAssist)",
            "自动扩大细小图标与关闭叉号的真实点按热区",
            LauncherUi.appleSwitch(this, pal, tapAssistOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "tapAssist", tapAssistOn ? "0" : "1"); rebuild.run(); }
            })));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean tapSteadyOn = !"0".equals(LauncherBackend.getKv(mob, "tapSteady", "1"));
        touchCard.addView(LauncherUi.settingRow(this, pal, "防手抖点击去误触 (tapSteady)",
            "手指轻微滑动时避免误识别为拖拽",
            LauncherUi.appleSwitch(this, pal, tapSteadyOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "tapSteady", tapSteadyOn ? "0" : "1"); rebuild.run(); }
            })));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean searchTapOn = !"0".equals(LauncherBackend.getKv(mob, "searchFocusOnTap", "1"));
        touchCard.addView(LauncherUi.settingRow(this, pal, "仅点击搜索栏时弹软键盘 (searchFocusOnTap)",
            "防止打开工作台清单或设定窗口时自动顶出手机输入法",
            LauncherUi.appleSwitch(this, pal, searchTapOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "searchFocusOnTap", searchTapOn ? "0" : "1"); rebuild.run(); }
            })));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean worldConfirmOn = !"0".equals(LauncherBackend.getKv(mob, "worldConfirm", "1"))
            && !"false".equalsIgnoreCase(LauncherBackend.getKv(mob, "worldConfirm", "1"));
        touchCard.addView(LauncherUi.settingRow(this, pal, "大地图交互二次确认 (worldConfirm)",
            "减少手机误触派出远行队或错点世界格子",
            LauncherUi.appleSwitch(this, pal, worldConfirmOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "worldConfirm", worldConfirmOn ? "0" : "1"); rebuild.run(); }
            })));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean listTouchOn = !"0".equals(LauncherBackend.getKv(mob, "listTouch", "1"));
        touchCard.addView(LauncherUi.settingRow(this, pal, "游戏内列表触摸惯性滚动 (listTouch)",
            "物品清单与殖民者工作表支持手指直接滑动惯性",
            LauncherUi.appleSwitch(this, pal, listTouchOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "listTouch", listTouchOn ? "0" : "1"); rebuild.run(); }
            })));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean squadOn = "1".equals(LauncherBackend.getKv(mob, "squadTaps", "0"));
        touchCard.addView(LauncherUi.settingRow(this, pal, "编组多选点触增强 (squadTaps)",
            "触屏便捷点选/框选多名征召殖民者",
            LauncherUi.appleSwitch(this, pal, squadOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "squadTaps", squadOn ? "0" : "1"); rebuild.run(); }
            })));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean keyWheelOn = !"0".equals(LauncherBackend.getKv(mob, "keyWheel", "1"))
            && !"false".equalsIgnoreCase(LauncherBackend.getKv(mob, "keyWheel", "1"));
        touchCard.addView(LauncherUi.settingRow(this, pal, "虚拟快捷轮盘 / 键位栏 (keyWheel)",
            "控制游戏内悬浮快捷按键轮盘显示（与 Shift/空格 组合键）",
            LauncherUi.appleSwitch(this, pal, keyWheelOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "keyWheel", keyWheelOn ? "0" : "1"); rebuild.run(); }
            })));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        String rawKwMode = LauncherBackend.getKv(mob, "keyWheelMode", "wheel");
        String curKwMode = "wheel".equals(rawKwMode) ? "wheel" : "flat";
        touchCard.addView(advSegRow("虚拟按键模式 (keyWheelMode)",
            "一级直出平铺所有按键（通过 ⚙ 实时拖动）；二级圆盘为传统按键盘",
            new String[] { "一级直出", "二级圆盘" },
            new String[] { "flat", "wheel" },
            curKwMode, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String val) { LauncherBackend.setKv(mob, "keyWheelMode", val); rebuild.run(); }
            }));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean mouseBtnOn = !"0".equals(LauncherBackend.getKv(mob, "mouseButtons", "1"))
            && !"false".equalsIgnoreCase(LauncherBackend.getKv(mob, "mouseButtons", "1"));
        touchCard.addView(LauncherUi.settingRow(this, pal, "屏幕虚拟鼠标左右键 (mouseButtons)",
            "触屏快捷发送左键点选与右键下令",
            LauncherUi.appleSwitch(this, pal, mouseBtnOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "mouseButtons", mouseBtnOn ? "0" : "1"); rebuild.run(); }
            })));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean rightHudOn = !"0".equals(LauncherBackend.getKv(mob, "rightHudLink", "1"))
            && !"false".equalsIgnoreCase(LauncherBackend.getKv(mob, "rightHudLink", "1"));
        touchCard.addView(LauncherUi.settingRow(this, pal, "右下角 HUD 联动缩放 (rightHudLink)",
            "开启则时间控制与日期/天气/警报栏同步缩放，关闭可分别独立缩放"
                + (compatOn ? "（当前已开启兼容模式，此项暂不生效）" : ""),
            LauncherUi.appleSwitch(this, pal, rightHudOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "rightHudLink", rightHudOn ? "0" : "1"); rebuild.run(); }
            })));
        touchCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean rightBackingOn = !"0".equals(LauncherBackend.getKv(mob, "rightHudBacking", "1"))
            && !"false".equalsIgnoreCase(LauncherBackend.getKv(mob, "rightHudBacking", "1"));
        touchCard.addView(LauncherUi.settingRow(this, pal, "右下角 HUD 暗色衬底板 (rightHudBacking)",
            "在雪地或沙漠等亮色地形上增加半透明底板以提升图标对比度"
                + (compatOn ? "（当前已开启兼容模式，此项暂不生效）" : ""),
            LauncherUi.appleSwitch(this, pal, rightBackingOn, new Runnable()
            {
                @Override public void run() { LauncherBackend.setKv(mob, "rightHudBacking", rightBackingOn ? "0" : "1"); rebuild.run(); }
            })));
        if (engineSection==4) box.addView(touchCard);
    }

    private void populateAdvCacheTab(LinearLayout box, final Dialog dlg, final Runnable rebuild)
    {
        File vkFile = LauncherBackend.vkPipelineCacheFile(this);
        File shDir = LauncherBackend.shaderCacheDir(this);
        long vkAndShaderBytes = (vkFile.isFile() ? vkFile.length() : 0L) + LauncherBackend.dirSize(shDir);
        File jitFile = LauncherBackend.jitProfileFile(this);
        long jitBytes = jitFile.isFile() ? jitFile.length() : 0L;

        box.addView(LauncherUi.groupLabel(this, pal, "引擎与编译缓存管理"));
        LinearLayout cacheCard = advSectionCard();

        TextView btnClearVk = LauncherUi.destructiveButton(this, pal, "清理", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                LauncherUi.showAppleDialog(LauncherActivity.this, "清理着色器与管线缓存",
                    "将删除 port17_vk_pipeline_cache.bin 与 ShaderCache；下次启动会重新按需编译着色器。", null,
                    "确认清理", true, new Runnable()
                    {
                        @Override public void run()
                        {
                            long freed = LauncherBackend.clearShaderAndVulkanCache(LauncherActivity.this);
                            refreshStatsAsync();
                            toast("已清理 " + LauncherBackend.formatBytes(freed));
                            rebuild.run();
                        }
                    }, "取消", null);
            }
        });
        cacheCard.addView(LauncherUi.settingRow(this, pal, "Vulkan 管线与着色器缓存",
            "当前占用 " + LauncherBackend.formatBytes(vkAndShaderBytes) + " · 花屏或更换驱动后可清", btnClearVk));
        cacheCard.addView(LauncherUi.insetDivider(this, pal));

        TextView btnClearJit = LauncherUi.neutralButton(this, pal, "重置", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                long freed = LauncherBackend.clearJitProfile(LauncherActivity.this);
                toast(freed > 0 ? ("已移除 startup.mcj (" + LauncherBackend.formatBytes(freed) + ")") : "尚无多核 JIT 记录文件");
                rebuild.run();
            }
        });
        cacheCard.addView(LauncherUi.settingRow(this, pal, "多核 JIT 预热记录 (startup.mcj)",
            jitFile.isFile() ? ("当前记录体积 " + LauncherBackend.formatBytes(jitBytes)) : "尚未生成（需先启用多核 JIT 并进菜单一次）", btnClearJit));
        cacheCard.addView(LauncherUi.insetDivider(this, pal));

        cacheCard.addView(LauncherUi.settingRow(this, pal, "ASTC 硬件贴图缓存",
            "当前占用 " + LauncherBackend.formatBytes(stats.textureCacheBytes) + " · 在「文件」页的贴图工具中压缩或还原",
            LauncherUi.tintedButton(this, pal, "去优化 ›", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    dlg.dismiss();
                    showFilesPane("tex");
                }
            })));
        box.addView(cacheCard);

        box.addView(LauncherUi.groupLabel(this, pal, "底层配置原文与还原"));
        LinearLayout cfgCard = advSectionCard();

        final File auditFile = LauncherBackend.engineAuditFile(this);
        cfgCard.addView(LauncherUi.settingRow(this, pal, "上次运行引擎生效自检报告",
            auditFile.isFile() ? "可核验 JIT / GC / ASTC / CPU 核绑定 / 热更新模块实测状态" : "启动一次游戏到达主菜单后自动生成实测核验报告",
            LauncherUi.tintedButton(this, pal, "查看", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    String raw = LauncherBackend.readUtf8(LauncherBackend.engineAuditFile(LauncherActivity.this)).trim();
                    LauncherUi.showAppleScrollDialog(LauncherActivity.this, "logs/engine_audit.txt",
                        raw.isEmpty() ? "(尚未生成自检报告：请先启动一次游戏进入主菜单后返回查看)" : raw, null, null, "关闭");
                }
            })));
        cfgCard.addView(LauncherUi.insetDivider(this, pal));

        cfgCard.addView(LauncherUi.settingRow(this, pal, "查看 runtime.env",
            "CoreCLR 运行时环境变量（JIT / PGO / GC 参数）",
            LauncherUi.neutralButton(this, pal, "查看", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    String raw = LauncherBackend.readUtf8(LauncherBackend.runtimeEnvFile(LauncherActivity.this)).trim();
                    LauncherUi.showAppleScrollDialog(LauncherActivity.this, "game/runtime.env",
                        raw.isEmpty() ? "(当前尚未写入自定义项，运行时使用默认环境变量)" : raw, null, null, "关闭");
                }
            })));
        cfgCard.addView(LauncherUi.insetDivider(this, pal));

        cfgCard.addView(LauncherUi.settingRow(this, pal, "查看 mobile.txt",
            "Port17 移动端画面、核心亲和、冷贴图与交互设置",
            LauncherUi.neutralButton(this, pal, "查看", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    String raw = LauncherBackend.readUtf8(LauncherBackend.mobileTxtFile(LauncherActivity.this)).trim();
                    LauncherUi.showAppleScrollDialog(LauncherActivity.this, "game/mobile.txt",
                        raw.isEmpty() ? "(当前尚未写入自定义项，所有引擎参数按默认值生效)" : raw, null, null, "关闭");
                }
            })));
        cfgCard.addView(LauncherUi.insetDivider(this, pal));

        cfgCard.addView(LauncherUi.settingRow(this, pal, "查看 vulkan.txt",
            "Vulkan 管线缓存、命令全屏障与深度缓冲兼容性配置",
            LauncherUi.neutralButton(this, pal, "查看", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    String raw = LauncherBackend.readUtf8(LauncherBackend.vulkanTxtFile(LauncherActivity.this)).trim();
                    LauncherUi.showAppleScrollDialog(LauncherActivity.this, "game/vulkan.txt",
                        raw.isEmpty() ? "(当前尚未写入自定义项，按 GPU 硬件自动适配)" : raw, null, null, "关闭");
                }
            })));
        cfgCard.addView(LauncherUi.insetDivider(this, pal));

        cfgCard.addView(LauncherUi.settingRow(this, pal, "恢复默认性能参数",
            "按本机内存重置 runtime.env，并清除 mobile.txt 实验调优项",
            LauncherUi.destructiveButton(this, pal, "恢复默认", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    LauncherUi.showAppleDialog(LauncherActivity.this, "恢复默认性能参数",
                        "确定重置 runtime.env（按本机内存推荐配置）并恢复 mobile.txt 默认参数？模组与存档不受影响。", null,
                        "确认重置", true, new Runnable()
                        {
                            @Override public void run()
                            {
                                LauncherBackend.resetAdvancedRuntimeDefaults(LauncherActivity.this, stats.totalRamMb);
                                toast("已恢复默认性能参数");
                                rebuild.run();
                                if (activeTab == TAB_HOME) renderActiveTab();
                            }
                        }, "取消", null);
                }
            })));
        box.addView(cfgCard);
    }

    private void promptEditSplashText()
    {
        final SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        final EditText et = LauncherUi.input(this, pal, DEFAULT_SPLASH_TEXT, sp.getString("splash_text", DEFAULT_SPLASH_TEXT), false);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(LauncherUi.vGap(this, 10));
        TextView tip = LauncherUi.text(this, "快捷填充预设短句（点击即可填入）：", 11.5f, pal.tertiary, false);
        box.addView(tip);
        box.addView(LauncherUi.vGap(this, 6));

        LinearLayout presetsCol = new LinearLayout(this);
        presetsCol.setOrientation(LinearLayout.VERTICAL);
        presetsCol.setBackground(LauncherUi.roundRect(this, pal.inputBg, pal.separator, 12f));
        List<String> allQuotes = new ArrayList<String>();
        allQuotes.add(DEFAULT_SPLASH_TEXT);
        for (int i = 0; i < GEMINI_BOOT_QUOTES.length; i++) allQuotes.add(GEMINI_BOOT_QUOTES[i]);
        for (int i = 0; i < allQuotes.size(); i++)
        {
            final String q = allQuotes.get(i);
            if (i > 0) presetsCol.addView(LauncherUi.insetDivider(this, pal));
            TextView qTv = LauncherUi.text(this, (i == 0 ? "默认 · " : "✦ ") + q, 12.5f, pal.secondary, false);
            qTv.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 9), LauncherUi.dp(this, 12), LauncherUi.dp(this, 9));
            qTv.setBackground(LauncherUi.tapBg(this, 0x00000000, pal.rowPressed, 0, 0f));
            qTv.setClickable(true);
            qTv.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    et.setText(q);
                    et.setSelection(q.length());
                }
            });
            presetsCol.addView(qTv);
        }
        box.addView(presetsCol);

        LauncherUi.showAppleDialog(this, "启动动画文字", "冷启动启动器或游戏时显示（留空恢复默认）：", box, "保存", false, new Runnable()
        {
            @Override public void run()
            {
                String txt = et.getText().toString().trim();
                if (txt.isEmpty()) txt = DEFAULT_SPLASH_TEXT;
                sp.edit().putString("splash_text", txt).apply();
                LauncherBackend.syncCrossProcessSplashConfig(
                    LauncherActivity.this,
                    sp.getBoolean("splash_enabled", true),
                    sp.getString("splash_style", LaunchSplashOverlay.STYLE_DEFAULT),
                    txt);
                toast("启动文案已更新");
                renderActiveTab();
            }
        }, "取消", null);
    }

    // =========================================================================
    // TAB 1: 版本与存档 — Clean 2-Column Bento Split
    // =========================================================================

    private void backupSave(File file) {
        Context app = getApplicationContext();
        LauncherTaskManager.TaskItem task = LauncherTaskManager.startTask(
            "save_copy", "备份存档", file.getName(), true, false, false, TAB_VER, item -> {
                try {
                    File dest = LauncherBackend.backupSaveCopy(app, file);
                    if (dest == null) throw new java.io.IOException("源存档不存在");
                    item.complete(dest.getName(), null, null);
                    onBackgroundTaskResult(app, -1, () -> {
                        LauncherActivity a = liveActivity();
                        if (a == null || a.isDestroyed() || a.isFinishing()) return;
                        a.refreshStatsAsync();
                        if (a.activeTab == TAB_FILES && "backups".equals(a.filesSubView)) a.renderActiveTab();
                    }, "已备份 " + dest.getName());
                } catch (Exception e) {
                    item.fail("备份失败 " + e.getMessage());
                    onBackgroundTaskResult(app, -1, null, "备份失败，请查看任务中心");
                }
            });
        if (task == null) showTaskCenterDialog();
    }

    private boolean deleteSave(LauncherBackend.SaveFileInfo save) {
        if (LauncherTaskManager.findRunningByKey("save_copy") != null) {
            toast("正在备份，请稍后再删除");
            return false;
        }
        if (save.file.length() != save.sizeBytes || save.file.lastModified() != save.lastModified || !save.file.delete()) {
            toast("文件已变更或无法删除，请刷新");
            refreshStatsAsync();
            return false;
        }
        return true;
    }

    private boolean checkingSaveOrder;
    private void compareSaveOrder(LauncherBackend.SaveFileInfo save) {
        if(checkingSaveOrder || LauncherTaskManager.hasExclusiveGameCoreTask()) {toast("请等待当前任务完成");return;}
        checkingSaveOrder=true;
        statsWorker.execute(()->{
            try {
                LaunchProfile.Plan plan=LaunchProfile.inspect(this,save==null?null:save.file,false);
                uiHandler.post(()->{
                    checkingSaveOrder=false;
                    if(isFinishing() || isDestroyed() || !launcherResumed || activeTab!=TAB_VER) return;
                    LauncherUi.showAppleScrollDialog(this,save==null?"上次进图的环境":save.name+" · 运行环境",
                        plan.report,plan.action(),plan.action()==null?null:()->{
                            if(modOrderDirty) {toast("请先保存正在编辑的模组列表");return;}
                            if(LauncherBackend.isGameProcessRunning(this)) {toast("请先退出游戏");return;}
                            if(plan.switchTo!=null) {startSwitchVersionTask(plan.switchTo);return;}
                            if(plan.canRestore) {
                                checkingSaveOrder=true;
                                statsWorker.execute(()->{
                                    try {
                                        LaunchProfile.restore(this,plan);
                                        uiHandler.post(()->{
                                            checkingSaveOrder=false;
                                            if(isFinishing()||isDestroyed()) return;
                                            invalidateAndRefreshModsAfterImport(true);
                                            toast("环境已恢复，原配置已备份");
                                            if(save!=null && launcherResumed) compareSaveOrder(save);
                                        });
                                    } catch(Exception e) {uiHandler.post(()->{checkingSaveOrder=false;toast(e.getMessage());});}
                                });
                                return;
                            }
                            nextTicket=plan.ticket;
                            try { launchGame(); } finally { nextTicket=null; }
                        },"关闭");
                });
            } catch(Exception e) {
                uiHandler.post(()->{checkingSaveOrder=false;toast("无法核对存档 · "+e.getMessage());});
            }
        });
    }

    private void renderVersionSaveTab()
    {
        SimpleDateFormat sdf = new SimpleDateFormat("MM/dd HH:mm", Locale.US);

        // Left Column: Game Versions
        LinearLayout verCol = LauncherUi.groupCard(this, pal);
        LinearLayout verBtns = LauncherUi.row(this);
        verBtns.addView(LauncherUi.primaryButton(this, pal, "导入新版本", new View.OnClickListener()
        {
            @Override public void onClick(View v) { promptImportGameMode(true); }
        }));
        verBtns.addView(LauncherUi.hGap(this, 6));
        verBtns.addView(LauncherUi.tintedButton(this, pal, "覆盖当前", new View.OnClickListener()
        {
            @Override public void onClick(View v) { promptImportGameMode(false); }
        }));
        List<LauncherBackend.GameVersionInfo> versions = LauncherBackend.listGameVersions(this);
        View verHdr = cardHeader("01 // VERSIONS", "游戏版本（" + versions.size() + "）", verBtns);
        guideTargetVerHeader = verHdr;
        verCol.addView(verHdr);
        if (LaunchProfile.checkpoint(this).isFile()) {
            verCol.addView(LauncherUi.settingRow(this,pal,"上次进图的环境","检查本体与模组文件 · 恢复前自动备份",
                LauncherUi.neutralButton(this,pal,"检查",v->compareSaveOrder(null))));
        }
        verCol.addView(LauncherUi.fullDivider(this, pal));

        if (versions.isEmpty())
        {
            verCol.addView(LauncherUi.settingRow(this, pal, "尚未导入本体", "选择 RimWorld 1.7 压缩包或文件夹", null));
        }
        else
        {
            for (int i = 0; i < versions.size(); i++)
            {
                final LauncherBackend.GameVersionInfo ver = versions.get(i);
                if (i > 0) verCol.addView(LauncherUi.insetDivider(this, pal));
                LinearLayout actions = LauncherUi.row(this);
                if (ver.active)
                {
                    actions.addView(LauncherUi.goldTag(this, pal, "当前"));
                    actions.addView(LauncherUi.hGap(this, 6));
                }
                actions.addView(LauncherUi.tintedButton(this, pal, "绑定模组", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { showBindModpackDialog(ver); }
                }));
                if (!ver.active)
                {
                    actions.addView(LauncherUi.hGap(this, 6));
                    actions.addView(LauncherUi.primaryButton(this, pal, "切换", new View.OnClickListener()
                    {
                        @Override public void onClick(View v) { startSwitchVersionTask(ver); }
                    }));
                    actions.addView(LauncherUi.hGap(this, 6));
                    actions.addView(LauncherUi.destructiveButton(this, pal, "删", new View.OnClickListener()
                    {
                        @Override public void onClick(View v)
                        {
                            LauncherUi.showAppleDialog(LauncherActivity.this, "删除游戏版本", "确定删除「" + ver.name + "」？存档不受影响。", null, "删除", true, new Runnable()
                            {
                                @Override public void run() { LauncherBackend.deleteGameVersion(LauncherActivity.this, ver.id); toast("已删除 " + ver.name); renderActiveTab(); }
                            }, "取消", null);
                        }
                    }));
                }
                String modBind = (ver.boundModpack != null && !ver.boundModpack.isEmpty()) ? ver.boundModpack : "未绑定";
                verCol.addView(LauncherUi.settingRow(this, pal, ver.name, "方案：" + modBind + " · DLC：" + ver.dlcs, actions));
            }
        }

        // Right Column: Save Library
        LinearLayout saveCol = LauncherUi.groupCard(this, pal);
        List<LauncherBackend.SaveFileInfo> saves = stats.saves;
        saveCol.addView(cardHeader("02 // SAVES", "游戏存档（" + saves.size() + " 份 · " + LauncherBackend.formatBytes(stats.saveBytes) + "）",
            LauncherUi.primaryButton(this, pal, "导入存档", new View.OnClickListener()
            {
                @Override public void onClick(View v) { pickSaveFiles(); }
            })));
        saveCol.addView(LauncherUi.fullDivider(this, pal));

        if (!stats.detailsLoaded) {
            saveCol.addView(LauncherUi.settingRow(this, pal, "正在读取存档…", null, null));
        }
        else if (saves.isEmpty())
        {
            saveCol.addView(LauncherUi.settingRow(this, pal, "暂无存档", "支持导入 .rws 文件或 .zip 存档包", null));
        }
        else
        {
            for (int i = 0; i < saves.size(); i++)
            {
                final LauncherBackend.SaveFileInfo sf = saves.get(i);
                if (i > 0) saveCol.addView(LauncherUi.insetDivider(this, pal));
                LinearLayout acts = LauncherUi.row(this);
                acts.addView(LauncherUi.neutralButton(this, pal, "备份", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        backupSave(sf.file);
                    }
                }));
                acts.addView(LauncherUi.hGap(this, 6));
                acts.addView(LauncherUi.destructiveButton(this, pal, "删除", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        LauncherUi.showAppleDialog(LauncherActivity.this, "删除存档", "永久删除「" + sf.name + "」？", null, "删除", true, new Runnable()
                        {
                            @Override public void run() { if (deleteSave(sf)) { toast("已删除"); refreshStatsAsync(); } }
                        }, "取消", null);
                    }
                }));
                View saveRow = LauncherUi.settingRow(this, pal, sf.name,
                    LauncherBackend.formatBytes(sf.sizeBytes) + " · " + sdf.format(new Date(sf.lastModified))
                    + " · 核对并读档 ›", acts);
                saveRow.setOnClickListener(v -> compareSaveOrder(sf));
                saveCol.addView(saveRow);
            }
        }

        if (isCompactWidth()) {
            contentContainer.addView(LauncherUi.segmentedControl(this,pal,
                new String[]{"游戏存档","游戏版本","启动器"},new String[]{"saves","versions","launchers"},
                libraryPane,true,value->openPage(TAB_VER,value)));
            contentContainer.addView(LauncherUi.vGap(this,9));
            contentContainer.addView("launchers".equals(libraryPane) ? buildLauncherScanCard() :
                "versions".equals(libraryPane) ? verCol : saveCol);
        } else {
            contentContainer.addView(twoColRow(verCol, 0.96f, saveCol, 1.04f, 14f));
            contentContainer.addView(LauncherUi.vGap(this, 14));
            contentContainer.addView(buildLauncherScanCard());
        }
    }

    private void promptImportGameMode(final boolean asNewVersion)
    {
        if (LauncherTaskManager.hasExclusiveGameCoreTask()) { toast("游戏文件正在处理，请稍候"); return; }
        pendingImportAsNewVersion = asNewVersion && stats.gameReady;
        String title = pendingImportAsNewVersion ? "导入新游戏版本" : "导入 / 覆盖游戏本体";
        String msg = pendingImportAsNewVersion
            ? "当前版本将自动归档保留，可随时切换；存档与模组不受影响。"
            : "仅替换当前游戏本体，存档、设置与模组均完整保留。";
        LauncherUi.showAppleThreeChoiceDialog(this, title, msg,
            "选择压缩包 (.zip)", new Runnable() { @Override public void run() { pickGameArchive(false); } },
            "选择游戏文件夹", new Runnable() { @Override public void run() { pickGameArchive(true); } },
            "取消", null);
    }

    private void pickGameArchive(boolean folder)
    {
        try
        {
            Intent i = folder ? new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE) : new Intent(Intent.ACTION_OPEN_DOCUMENT);
            if (!folder) { i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*"); }
            startActivityForResult(i, folder ? REQ_IMPORT_GAME_TREE : REQ_IMPORT_GAME_ZIP);
        }
        catch (Throwable e) { toast("无法打开文件选择器"); }
    }

    private void startInLauncherGameImportTask(final Uri uri, final boolean isFolder, final boolean asNewVersion)
    {
        if (LauncherTaskManager.hasExclusiveGameCoreTask()) { toast("游戏文件正在处理"); return; }
        final Context appCtx = getApplicationContext();
        final String taskTitle = asNewVersion ? "导入新游戏版本" : "导入游戏本体";
        final boolean[] minimized = { false };
        final LauncherUi.ProgressSheet[] sheetRef = new LauncherUi.ProgressSheet[1];
        final LauncherTaskManager.TaskItem[] taskRef = new LauncherTaskManager.TaskItem[1];

        sheetRef[0] = new LauncherUi.ProgressSheet(
            this, taskTitle, "准备读取所选文件…",
            new Runnable()
            {
                @Override public void run()
                {
                    if (taskRef[0] != null) LauncherTaskManager.cancelTask(taskRef[0].id);
                    toast("正在停止…");
                }
            },
            new Runnable()
            {
                @Override public void run()
                {
                    minimized[0] = true;
                    toast("游戏导入已转入后台，可在「任务中心」查看进度");
                }
            });

        taskRef[0] = LauncherTaskManager.startTask(
            "game_import", taskTitle, "准备读取所选文件…", false, true, true, TAB_VER,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    String stashedOldId = null;
                    try (GameFiles guard = new GameFiles(appCtx))
                    {
                        if (LauncherBackend.isGameProcessRunning(appCtx)) throw new java.io.IOException("请先保存并退出游戏");
                        item.update(2, "检查运行环境…");
                        if (!minimized[0])
                        {
                            runOnUiThread(new Runnable() { @Override public void run() { if (sheetRef[0].dialog.isShowing()) sheetRef[0].update(2, "检查运行环境…"); } });
                        }
                        String payloadErr = Payload.ensure(appCtx);
                        if (payloadErr != null) throw new Exception(payloadErr);

                        final File foundRoot = LauncherBackend.unpackGameFromZipOrTree(appCtx, uri, isFolder, item.cancelFlag, new LauncherBackend.ProgressCallback()
                        {
                            @Override public void onProgress(final int pct, final String line)
                            {
                                item.update(pct, line);
                                if (!minimized[0])
                                {
                                    runOnUiThread(new Runnable() { @Override public void run() { if (sheetRef[0].dialog.isShowing()) sheetRef[0].update(pct, line); } });
                                }
                            }
                        });
                        if (asNewVersion)
                        {
                            item.update(58, "归档当前游戏版本…");
                            if (!minimized[0])
                            {
                                runOnUiThread(new Runnable() { @Override public void run() { if (sheetRef[0].dialog.isShowing()) sheetRef[0].update(58, "归档当前游戏版本…"); } });
                            }
                            boolean needsStash=LauncherBackend.gameIsReady(appCtx);
                            stashedOldId = LauncherBackend.stashActiveVersionForNewImport(appCtx);
                            if (needsStash && stashedOldId==null) throw new java.io.IOException("原版本未成功归档，已中止导入");
                        }

                        File ext = LauncherBackend.extDir(appCtx);
                        String[] setupRes = runInLauncherSetup(appCtx, ext, foundRoot.getPath(), item, minimized, sheetRef);
                        String status = setupRes[0];
                        final String detail = setupRes[1];
                        if (!"ok".equals(status))
                        {
                            throw new Exception(detail.isEmpty() ? "处理失败" : detail);
                        }

                        final LauncherBackend.GameVersionInfo nv = LauncherBackend.finalizeImportedVersion(appCtx, asNewVersion, stashedOldId);
                        stashedOldId=null;
                        final LauncherBackend.DashboardStats freshStats = LauncherBackend.collectStats(appCtx);
                        final String doneMsg = (nv != null ? nv.name : "新版游戏") + " 已就绪。" + (detail.isEmpty() ? "" : ("\n" + detail));
                        final Runnable precompileAct = new Runnable()
                        {
                            @Override public void run()
                            {
                                LauncherActivity act = liveActivity();
                                if (act != null && !act.isFinishing() && !act.isDestroyed()) act.startOfflineModPrepTask("active", false);
                            }
                        };
                        item.complete(doneMsg, "离线预编译模组", precompileAct);
                        onBackgroundTaskResult(appCtx, TAB_VER, new Runnable()
                        {
                            @Override public void run()
                            {
                                LauncherActivity act = liveActivity();
                                if (act != null)
                                {
                                    act.stats = freshStats;
                                    act.invalidateAndRefreshModsAfterImport(true);
                                }
                                if (!minimized[0] && sheetRef[0].dialog.isShowing())
                                {
                                    sheetRef[0].finish("导入完成", doneMsg, "离线预编译模组", precompileAct);
                                }
                            }
                        }, minimized[0] ? ("导入完成：" + (nv != null ? nv.name : "新版游戏")) : null);
                    }
                    catch (final Throwable t)
                    {
                        if (stashedOldId != null)
                        {
                            try { LauncherBackend.rollbackStashedVersion(appCtx, stashedOldId); } catch (Throwable ignored) {}
                            stashedOldId = null;
                        }
                        final String err = t.getMessage() != null ? t.getMessage() : "导入失败";
                        if (item.isCancelled()) item.cancelled("导入已取消");
                        else item.fail(err);
                        final LauncherBackend.DashboardStats freshStats = LauncherBackend.collectStats(appCtx);
                        onBackgroundTaskResult(appCtx, TAB_VER, new Runnable()
                        {
                            @Override public void run()
                            {
                                LauncherActivity act = liveActivity();
                                if (act != null) act.stats = freshStats;
                                if (!minimized[0] && sheetRef[0].dialog.isShowing()) sheetRef[0].fail(err);
                            }
                        }, minimized[0] ? ("游戏导入失败：" + err) : null);
                    }
                }
            });
    }

    private String[] runInLauncherSetup(
        final Context appCtx,
        final File ext,
        final String root,
        final LauncherTaskManager.TaskItem item,
        final boolean[] minimized,
        final LauncherUi.ProgressSheet[] sheetRef) throws Exception
    {
        String[] first = runInLauncherSetupOnce(appCtx, ext, root, false, item, minimized, sheetRef);
        if ("error".equals(first[0]) && first[1].startsWith("处理程序没能启动（-2") && !item.isCancelled())
        {
            Diagnostics.trail(appCtx, "launcher setup runtime did not start (" + first[1] + "): retrying with safer settings");
            final String retryMsg = "运行时启动受限，正在清理残留进程并以安全模式重试…";
            item.update(60, retryMsg);
            if (!minimized[0])
            {
                runOnUiThread(new Runnable() { @Override public void run() { if (sheetRef[0].dialog.isShowing()) sheetRef[0].update(60, retryMsg); } });
            }
            LauncherBackend.stopIsolatedProcessAndWait(appCtx, ":setup", SetupService.class, 6000L);
            String[] second = runInLauncherSetupOnce(appCtx, ext, root, true, item, minimized, sheetRef);
            return "ok".equals(second[0]) ? second : new String[] { second[0], second[1] + "（第一次：" + first[1] + "）" };
        }
        return first;
    }

    private String[] runInLauncherSetupOnce(
        final Context appCtx,
        final File ext,
        final String root,
        final boolean safe,
        final LauncherTaskManager.TaskItem item,
        final boolean[] minimized,
        final LauncherUi.ProgressSheet[] sheetRef) throws Exception
    {
        // End any leftover :setup process first (otherwise coreclr_initialize fails with 0x80131022).
        boolean gone = LauncherBackend.stopIsolatedProcessAndWait(appCtx, ":setup", SetupService.class, 6000L);
        if (!gone)
        {
            Diagnostics.trail(appCtx, "launcher setup: previous :setup process still present after kill wait");
        }
        File setupDir = new File(ext, "setup");
        setupDir.mkdirs();
        File resultFile = new File(setupDir, "result.txt");
        File progressFile = new File(setupDir, "progress.txt");
        File initErrorFile = new File(setupDir, "init-error.txt");
        resultFile.delete();
        progressFile.delete();
        initErrorFile.delete();

        final String startMsg = safe ? "正在以安全模式重启独立引擎改写程序集…" : "启动独立引擎改写游戏程序集…";
        item.update(60, startMsg);
        if (!minimized[0])
        {
            runOnUiThread(new Runnable() { @Override public void run() { if (sheetRef[0].dialog.isShowing()) sheetRef[0].update(60, startMsg); } });
        }
        Diagnostics.trail(appCtx, "launcher setup starts on " + root + (safe ? ", safer runtime settings" : ""));

        // Bind with BIND_IMPORTANT (without BIND_AUTO_CREATE) so vivo/OEM schedulers run :setup on fast cores, matching MainActivity.
        android.content.ServiceConnection important = new android.content.ServiceConnection()
        {
            @Override public void onServiceConnected(android.content.ComponentName name, android.os.IBinder service) {}
            @Override public void onServiceDisconnected(android.content.ComponentName name) {}
        };
        boolean bound = false;
        try
        {
            bound = appCtx.bindService(new Intent(appCtx, SetupService.class), important, Context.BIND_IMPORTANT);
        }
        catch (Throwable problem)
        {
            Diagnostics.trail(appCtx, "launcher setup not bound: " + problem);
        }
        try
        {
            Intent svc = new Intent(appCtx, SetupService.class);
            svc.putExtra("root", root);
            svc.putExtra("safe", safe);
            if (Build.VERSION.SDK_INT >= 26) appCtx.startForegroundService(svc);
            else appCtx.startService(svc);

            long started = System.currentTimeMillis();
            int goneChecks = 0;
            int emptyResultChecks = 0;
            String lastStep = "";
            while (true)
            {
                if (resultFile.isFile())
                {
                    if (resultFile.length() > 0 || emptyResultChecks >= 5) break;
                    emptyResultChecks++;
                }
                Thread.sleep(400);
                if (item.isCancelled())
                {
                    LauncherBackend.stopIsolatedProcessAndWait(appCtx, ":setup", SetupService.class, 4000L);
                    throw new Exception("用户已中止导入");
                }
                String step = LauncherBackend.readUtf8(progressFile).trim();
                if (!step.isEmpty() && !step.equals(lastStep))
                {
                    lastStep = step;
                    final int fPct = parseSetupProgressPercent(step);
                    final String fStep = step;
                    item.update(fPct, fStep);
                    if (!minimized[0])
                    {
                        runOnUiThread(new Runnable() { @Override public void run() { if (sheetRef[0].dialog.isShowing()) sheetRef[0].update(fPct, fStep); } });
                    }
                }
                if (System.currentTimeMillis() - started > 6000L)
                {
                    if (!isProcessRunningInApp(appCtx, ":setup"))
                    {
                        goneChecks++;
                        if (goneChecks >= 4 && !resultFile.exists()) throw new Exception("处理进程意外退出，请重试");
                    }
                    else goneChecks = 0;
                }
            }

            String resText = LauncherBackend.readUtf8(resultFile).trim();
            int nl = resText.indexOf('\n');
            String status = nl < 0 ? resText : resText.substring(0, nl).trim();
            String detail = nl < 0 ? "" : resText.substring(nl + 1).trim();
            Diagnostics.trail(appCtx, "launcher setup: " + status + (detail.isEmpty() ? "" : " - " + detail.replace('\n', ' ')));

            // Give :setup a moment to finish exiting cleanly so a follow-up import/retry never collides with a dying process.
            long exitDeadline = System.currentTimeMillis() + 3000L;
            while (isProcessRunningInApp(appCtx, ":setup") && System.currentTimeMillis() < exitDeadline)
            {
                try { Thread.sleep(150L); } catch (InterruptedException ignored) { break; }
            }
            if (isProcessRunningInApp(appCtx, ":setup"))
            {
                LauncherBackend.stopIsolatedProcessAndWait(appCtx, ":setup", SetupService.class, 2000L);
            }
            return new String[] { status, detail };
        }
        finally
        {
            if (bound)
            {
                try { appCtx.unbindService(important); } catch (Throwable ignored) {}
            }
        }
    }

    private static int parseSetupProgressPercent(String step)
    {
        if (step.contains("检查")) return 62;
        if (step.contains("移动")) return 66;
        if (step.contains("挑出")) return 70;
        if (step.contains("转发")) return 95;
        if (step.contains("完成")) return 99;
        int l = step.indexOf('（'), s = step.indexOf('/', l + 1), r = step.indexOf('）', s + 1);
        if (l >= 0 && s > l && r > s)
        {
            try
            {
                int cur = Integer.parseInt(step.substring(l + 1, s).trim());
                int tot = Math.max(1, Integer.parseInt(step.substring(s + 1, r).trim()));
                return 72 + (cur * 22) / tot;
            }
            catch (NumberFormatException ignored) {}
        }
        return 75;
    }

    private void showBindModpackDialog(final LauncherBackend.GameVersionInfo ver)
    {
        final List<LauncherBackend.ModpackInfo> packs = LauncherBackend.listModpacks(this);
        if (packs.isEmpty()) { toast("请先在「模组管理」保存一个模组方案"); return; }
        List<String> labels = new ArrayList<String>();
        int selIdx = -1;
        for (int i = 0; i < packs.size(); i++)
        {
            LauncherBackend.ModpackInfo p = packs.get(i);
            labels.add(p.name + "（" + p.modCount + " 个模组）");
            if (p.name.equals(ver.boundModpack)) selIdx = i;
        }
        LauncherUi.showAppleChoiceListDialog(this, "为 " + ver.name + " 绑定模组方案",
            "切换游戏版本时自动启用对应方案", labels, selIdx, new LauncherUi.ChoiceListener()
            {
                @Override public void onPick(int index)
                {
                    LauncherBackend.ModpackInfo picked = packs.get(index);
                    LauncherBackend.bindModpackToVersion(LauncherActivity.this, ver.id, picked.name);
                    if (ver.active) LauncherBackend.applyModpack(LauncherActivity.this, picked);
                    toast("已绑定「" + picked.name + "」");
                    refreshStatsAsync();
                }
            });
    }

    private void startSwitchVersionTask(final LauncherBackend.GameVersionInfo target)
    {
        if (LauncherTaskManager.hasExclusiveGameCoreTask()) { toast("游戏文件正在处理"); return; }
        final Context appCtx = getApplicationContext();
        final boolean[] minimized = { false };
        final LauncherUi.ProgressSheet sheet = new LauncherUi.ProgressSheet(
            this, "切换至 " + target.name, "正在切换游戏核心与绑定模组…", null,
            new Runnable()
            {
                @Override public void run()
                {
                    minimized[0] = true;
                    toast("版本切换已转入后台，可在「任务中心」查看进度");
                }
            });

        LauncherTaskManager.startTask(
            "switch_version", "切换至 " + target.name, "正在切换游戏核心与绑定模组…", false, false, true, TAB_VER,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final String err = LauncherBackend.switchGameVersion(appCtx, target.id, new LauncherBackend.ProgressCallback()
                    {
                        @Override public void onProgress(final int pct, final String line)
                        {
                            item.update(pct, line);
                            if (!minimized[0])
                            {
                                runOnUiThread(new Runnable() { @Override public void run() { if (sheet.dialog.isShowing()) sheet.update(pct, line); } });
                            }
                        }
                    });
                    final LauncherBackend.DashboardStats freshStats = LauncherBackend.collectStats(appCtx);
                    if (err == null) item.complete("当前已切换至 " + target.name, null, null);
                    else item.fail(err);
                    onBackgroundTaskResult(appCtx, TAB_VER, new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherActivity act = liveActivity();
                            if (act != null)
                            {
                                act.stats = freshStats;
                                if (err == null)
                                {
                                    act.invalidateAndRefreshModsAfterImport(!act.modOrderDirty);
                                }
                                else if (!act.modOrderDirty)
                                {
                                    act.draftActiveOrder = null;
                                }
                            }
                            if (!minimized[0] && sheet.dialog.isShowing())
                            {
                                if (err == null) sheet.finish("切换完成", "当前已切换至 " + target.name, null, null);
                                else sheet.fail(err);
                            }
                        }
                    }, minimized[0] ? (err == null ? ("已切换至 " + target.name) : ("切换失败：" + err)) : null);
                }
            });
    }

    private void pickSaveFiles()
    {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, REQ_IMPORT_SAVES); }
        catch (Throwable e) { toast("无法打开文件选择器"); }
    }

    private void startSaveImportTask(final List<Uri> uris)
    {
        final Context appCtx = getApplicationContext();
        final List<Uri> copy = new ArrayList<Uri>(uris);
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "save_import", "导入存档", "正在写入 " + copy.size() + " 项…", false, false, false, TAB_VER,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final LauncherBackend.SaveImportResult res = LauncherBackend.importSaves(appCtx, copy, new LauncherBackend.ProgressCallback()
                    {
                        @Override public void onProgress(final int pct, final String line) { item.update(pct, line); }
                    });
                    final LauncherBackend.DashboardStats freshStats = LauncherBackend.collectStats(appCtx);
                    String msg = res.importedCount > 0
                        ? ("已导入 " + res.importedCount + " 份存档（" + LauncherBackend.formatBytes(res.totalBytes) + "）")
                        : "未找到有效的 .rws 存档文件";
                    if (res.importedCount > 0) item.complete(msg, null, null);
                    else item.fail(msg);
                    onBackgroundTaskResult(appCtx, TAB_VER, new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherActivity act = liveActivity();
                            if (act != null) act.stats = freshStats;
                        }
                    }, msg);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("已转入后台导入存档，可在「任务中心」查看进度");
    }

    // =========================================================================
    // TAB 2: 模组管理 — RimCrow Interactive Dual-Pane Mod Manager + AutoSort + Snapshots + Tools
    // =========================================================================

    private static boolean isCoreOfficialMod(LauncherBackend.ModInspectItem m)
    {
        if (m == null || !m.isOfficial) return false;
        String n = LauncherBackend.normalizePkgId(m.packageId);
        if ("ludeon.rimworld".equals(n)) return true;
        return n.isEmpty() && "core".equalsIgnoreCase(m.folderName);
    }

    private static int officialDlcRank(LauncherBackend.ModInspectItem m)
    {
        if (m == null || !m.isOfficial) return 99;
        String n = LauncherBackend.normalizePkgId(m.packageId);
        if ("ludeon.rimworld.royalty".equals(n)) return 1;
        if ("ludeon.rimworld.ideology".equals(n)) return 2;
        if ("ludeon.rimworld.biotech".equals(n)) return 3;
        if ("ludeon.rimworld.anomaly".equals(n)) return 4;
        if ("ludeon.rimworld.odyssey".equals(n)) return 5;
        return 10;
    }

    private void invalidateAndRefreshModsAfterImport(boolean resetDraftOrder)
    {
        modInspectCache = null;
        lastModDirsFingerprint = "";
        if (resetDraftOrder)
        {
            draftActiveOrder = null;
            modOrderDirty = false;
            pickedUpModNorm = null;
            pickedUpSlotHint = -1;
            clearModBatchSelections();
        }
        LauncherBackend.invalidateModIndexCache(this);
        updateHeaderAndDockMeta();
        if (activeTab == TAB_MODS && !showModToolsDrawer && modsWorkspaceBuilt)
        {
            ensureDraftOrderLoaded();
            refreshModWorkspaceInPlace();
        }
        refreshModIndexAsync(false);
    }

    private void ensureDraftOrderLoaded()
    {
        if (draftActiveOrder == null)
        {
            List<String> ids = LauncherBackend.readActiveModIds(LauncherBackend.modsConfigFile(this));
            if (ids.isEmpty() && LauncherBackend.ensureInitialModsConfigSeeded(this))
            {
                ids = LauncherBackend.readActiveModIds(LauncherBackend.modsConfigFile(this));
            }
            draftActiveOrder = new ArrayList<String>(ids);
            modOrderDirty = false;
        }
        if (modInspectCache != null)
        {
            lastModDiag = LauncherBackend.diagnoseActiveLoadOrder(this, draftActiveOrder, modInspectCache);
        }
    }

    private void recomputeModDiag()
    {
        if (draftActiveOrder != null && modInspectCache != null)
        {
            lastModDiag = LauncherBackend.diagnoseActiveLoadOrder(this, draftActiveOrder, modInspectCache);
        }
    }

    private void renderModsTab()
    {
        LauncherBackend.GameVersionInfo activeVer = LauncherBackend.getActiveGameVersion(this);
        SimpleDateFormat sdf = new SimpleDateFormat("MM/dd HH:mm", Locale.US);

        String liveFp = LauncherBackend.computeModDirsFingerprint(this);
        if (modInspectCache == null)
        {
            List<LauncherBackend.ModInspectItem> cached = LauncherBackend.loadModIndexCache(this, liveFp);
            if (cached != null)
            {
                applyModInspectCache(cached, liveFp);
            }
            else if (!indexingMods)
            {
                refreshModIndexAsync(false);
            }
        }
        else if (!liveFp.equals(lastModDirsFingerprint) && !indexingMods)
        {
            refreshModIndexAsync(false);
        }
        ensureDraftOrderLoaded();

        if (showModToolsDrawer)
        {
            LinearLayout barCard = LauncherUi.glassCard(this, pal, 18f, 12f);
            LinearLayout topStrip = LauncherUi.row(this);
            LinearLayout leftMeta = new LinearLayout(this);
            leftMeta.setOrientation(LinearLayout.VERTICAL);
            leftMeta.addView(LauncherUi.kicker(this, pal, "RIMCROW MOD MANAGER // TOOLS & MODPACKS"));
            String cnt = "已启用 " + draftActiveOrder.size() + " 个"
                + (modInspectCache != null ? (" · 本地 " + modInspectCache.size()) : "");
            TextView sub = LauncherUi.text(this, cnt, 14.5f, pal.label, true);
            sub.setPadding(0, LauncherUi.dp(this, 4), 0, 0);
            leftMeta.addView(sub);
            topStrip.addView(leftMeta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout actBtns = LauncherUi.row(this);
            actBtns.addView(LauncherUi.goldButton(this, pal, "← 返回双栏排序", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    openPage(TAB_MODS, compactModsPane);
                }
            }));
            topStrip.addView(scrollWrap(actBtns));
            barCard.addView(topStrip);

            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            barLp.bottomMargin = LauncherUi.dp(this, 14);
            contentContainer.addView(barCard, barLp);

            renderModToolsDrawerSection(activeVer, sdf);
            return;
        }

        ensureModsWorkspaceBuilt();
        refreshModWorkspaceInPlace();
    }

    private void styleCompactSwitchPill(TextView tv, boolean active)
    {
        if (tv == null) return;
        tv.setTextColor(active ? pal.primaryInk : pal.secondary);
        tv.setBackground(LauncherUi.roundRect(this, active ? pal.primaryBg : pal.inputBg, active ? 0 : pal.cardBorder, 10f));
    }

    private void ensureModsWorkspaceBuilt()
    {
        if (modsWorkspaceBuilt || modsViewportContainer == null) return;
        modsViewportContainer.removeAllViews();
        final boolean compactW = isCompactWidth();
        final boolean shortH = isShortHeight();
        final boolean phonePort = isPhonePortrait();
        final boolean phoneLand = isPhoneLandscape();

        // ---- 1. PINNED COMPACT ACTION BAR (Smart Sort · Snapshot Rollback · Save Apply · Tools) ----
        LinearLayout barCard = LauncherUi.glassCard(this, pal, compactW ? 12f : 16f, shortH ? 5f : (phonePort ? 8f : 10f));
        guideTargetModsBar = barCard;
        LinearLayout topStrip = LauncherUi.row(this);
        if (compactW) topStrip.setOrientation(LinearLayout.VERTICAL);

        LinearLayout leftMeta = LauncherUi.row(this);
        tvModCountMeta = LauncherUi.text(this, "", compactW ? 13f : 14.5f, pal.label, true);
        tvModCountMeta.setSingleLine(true);
        tvModCountMeta.setEllipsize(TextUtils.TruncateAt.END);
        leftMeta.addView(tvModCountMeta, phonePort
            ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        leftMeta.addView(LauncherUi.hGap(this, 6));
        tvModDirtyTag = LauncherUi.tag(this, phonePort ? "未保存" : "未保存更改", pal.orangeTint, pal.orange);
        tvModDirtyTag.setVisibility(View.GONE);
        LinearLayout.LayoutParams dirtyLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dirtyLp.rightMargin = LauncherUi.dp(this, 6);
        leftMeta.addView(tvModDirtyTag, dirtyLp);
        tvModDiagBadge = LauncherUi.tag(this, "检测中…", pal.accentTint, pal.accent);
        tvModDiagBadge.setSingleLine(true);
        tvModDiagBadge.setClickable(true);
        tvModDiagBadge.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v) { showModIssuesSheet(); }
        });
        LauncherUi.attachPressMotion(tvModDiagBadge);
        leftMeta.addView(tvModDiagBadge);
        tvMissingDeps = LauncherUi.tag(this, "", pal.accentTint, pal.accent);
        tvMissingDeps.setSingleLine(true);
        LauncherUi.attachPressMotion(tvMissingDeps);
        LinearLayout.LayoutParams missingLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        missingLp.leftMargin = LauncherUi.dp(this, 6);
        leftMeta.addView(tvMissingDeps, missingLp);
        if (phonePort)
        {
            topStrip.addView(leftMeta, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        else if (compactW)
        {
            topStrip.addView(scrollWrap(leftMeta), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        else
        {
            topStrip.addView(scrollWrap(leftMeta), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        LinearLayout actBtns = LauncherUi.row(this);
        if (phonePort)
        {
            TextView bSort = LauncherUi.tintedButton(this, pal, "智能排序", new View.OnClickListener()
            {
                @Override public void onClick(View v) { triggerAutoSortInPlace(); }
            });
            TextView bSnap = LauncherUi.neutralButton(this, pal, "快照", new View.OnClickListener()
            {
                @Override public void onClick(View v) { showOrderSnapshotsDialog(); }
            });
            TextView bSave = LauncherUi.goldButton(this, pal, "保存应用", new View.OnClickListener()
            {
                @Override public void onClick(View v) { saveModOrderInPlace(); }
            });
            TextView bTools = LauncherUi.neutralButton(this, pal, "工具 ▾", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    clearModBatchSelections();
                    openPage(TAB_MODS, "tools");
                }
            });
            TextView[] rowBtns = { bSort, bSnap, bSave, bTools };
            for (int bi = 0; bi < rowBtns.length; bi++)
            {
                rowBtns[bi].setTextSize(12f);
                rowBtns[bi].setSingleLine(true);
                rowBtns[bi].setPadding(LauncherUi.dp(this, 4), LauncherUi.dp(this, 8), LauncherUi.dp(this, 4), LauncherUi.dp(this, 8));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (bi < rowBtns.length - 1) blp.rightMargin = LauncherUi.dp(this, 6);
                actBtns.addView(rowBtns[bi], blp);
            }
            LinearLayout.LayoutParams walp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            walp.topMargin = LauncherUi.dp(this, 8);
            topStrip.addView(actBtns, walp);
        }
        else
        {
            actBtns.addView(LauncherUi.tintedButton(this, pal, "智能排序", new View.OnClickListener()
            {
                @Override public void onClick(View v) { triggerAutoSortInPlace(); }
            }));
            actBtns.addView(LauncherUi.hGap(this, 7));
            actBtns.addView(LauncherUi.neutralButton(this, pal, "快照回滚", new View.OnClickListener()
            {
                @Override public void onClick(View v) { showOrderSnapshotsDialog(); }
            }));
            actBtns.addView(LauncherUi.hGap(this, 7));
            actBtns.addView(LauncherUi.goldButton(this, pal, "保存应用", new View.OnClickListener()
            {
                @Override public void onClick(View v) { saveModOrderInPlace(); }
            }));
            actBtns.addView(LauncherUi.hGap(this, 7));
            actBtns.addView(LauncherUi.neutralButton(this, pal, "导出 .rml", new View.OnClickListener()
            {
                @Override public void onClick(View v) { promptExportRml(draftActiveOrder, null); }
            }));
            actBtns.addView(LauncherUi.hGap(this, 7));
            actBtns.addView(LauncherUi.neutralButton(this, pal, "方案与工具 ▾", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    clearModBatchSelections();
                    openPage(TAB_MODS, "tools");
                }
            }));
            View wrappedActs = scrollWrap(actBtns);
            if (compactW)
            {
                LinearLayout.LayoutParams walp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                walp.topMargin = LauncherUi.dp(this, 8);
                topStrip.addView(wrappedActs, walp);
            }
            else
            {
                topStrip.addView(wrappedActs);
            }
        }
        barCard.addView(topStrip);

        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.bottomMargin = LauncherUi.dp(this, (compactW || shortH) ? 6 : 10);
        modsViewportContainer.addView(barCard, barLp);

        if (compactW)
        {
            modsCompactSwitchRow = LauncherUi.row(this);
            btnCompactModsActive = LauncherUi.text(this, "已启用排序", 12.5f, pal.label, true);
            btnCompactModsActive.setGravity(Gravity.CENTER);
            btnCompactModsActive.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 8), LauncherUi.dp(this, 10), LauncherUi.dp(this, 8));
            btnCompactModsActive.setClickable(true);
            btnCompactModsActive.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v) { openPage(TAB_MODS, "active"); }
            });
            btnCompactModsInactive = LauncherUi.text(this, "未启用模组", 12.5f, pal.secondary, true);
            btnCompactModsInactive.setGravity(Gravity.CENTER);
            btnCompactModsInactive.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 8), LauncherUi.dp(this, 10), LauncherUi.dp(this, 8));
            btnCompactModsInactive.setClickable(true);
            btnCompactModsInactive.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v) { openPage(TAB_MODS, "inactive"); }
            });
            LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            p1.rightMargin = LauncherUi.dp(this, 8);
            modsCompactSwitchRow.addView(btnCompactModsActive, p1);
            modsCompactSwitchRow.addView(btnCompactModsInactive, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            swLp.bottomMargin = LauncherUi.dp(this, 7);
            modsViewportContainer.addView(modsCompactSwitchRow, swLp);
        }

        // ---- 2. FULL-HEIGHT VIEWPORT SPLIT WORKSPACE (Left: Inactive ListView | Right: Active DragReorderListView) ----
        // LEFT PANE: Inactive Mods Pool
        LinearLayout leftPane = LauncherUi.groupCard(this, pal);
        modsLeftPaneRef = leftPane;
        leftPane.setClipToOutline(true);

        LinearLayout lHead = LauncherUi.row(this);
        lHead.setPadding(LauncherUi.dp(this, (phonePort || phoneLand) ? 12 : 16), LauncherUi.dp(this, shortH ? 6 : 9),
            LauncherUi.dp(this, (phonePort || phoneLand) ? 12 : 14), LauncherUi.dp(this, shortH ? 5 : 7));
        LinearLayout lTitleCol = new LinearLayout(this);
        lTitleCol.setOrientation(LinearLayout.VERTICAL);
        if (!shortH) lTitleCol.addView(LauncherUi.kicker(this, pal, "INACTIVE POOL"));
        tvInactiveHeaderTitle = LauncherUi.text(this, "未启用模组", (phonePort || phoneLand) ? 14.5f : 16f, pal.label, true);
        if (!shortH) tvInactiveHeaderTitle.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
        lTitleCol.addView(tvInactiveHeaderTitle);
        lHead.addView(lTitleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnInactiveMulti = LauncherUi.neutralButton(this, pal, "多选", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (!inactiveSelectMode)
                {
                    if (modInspectCache == null)
                    {
                        toast("模组索引尚未完成，请稍候");
                        return;
                    }
                    if (countTotalInactiveMods() <= 0)
                    {
                        toast("所有本地模组均已启用");
                        return;
                    }
                    inactiveSelectMode = true;
                }
                else
                {
                    inactiveSelectMode = false;
                    inactiveRangeMode = false;
                    inactiveAnchorNorm = null;
                    selectedInactiveNorms.clear();
                    swipeBaseInactiveSnapshot.clear();
                }
                refreshModWorkspaceInPlace();
            }
        });
        btnInactiveMulti.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 6), LauncherUi.dp(this, 10), LauncherUi.dp(this, 6));
        btnInactiveMulti.setTextSize(12f);
        lHead.addView(btnInactiveMulti);
        lHead.addView(LauncherUi.hGap(this, 6));
        btnInactiveRefresh = LauncherUi.neutralButton(this, pal, "刷新", new View.OnClickListener()
        {
            @Override public void onClick(View v) { refreshModIndexAsync(true); }
        });
        btnInactiveRefresh.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 6), LauncherUi.dp(this, 10), LauncherUi.dp(this, 6));
        btnInactiveRefresh.setTextSize(12f);
        lHead.addView(btnInactiveRefresh);
        leftPane.addView(lHead);
        leftPane.addView(LauncherUi.fullDivider(this, pal));

        LinearLayout lSearchRow = LauncherUi.row(this);
        lSearchRow.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 8), LauncherUi.dp(this, 12), LauncherUi.dp(this, 8));
        etInactiveFilter = LauncherUi.input(this, pal, "实时筛选未启用模组 / ID / 作者…", inactiveSearchQuery, false);
        etInactiveFilter.setTextSize(13f);
        etInactiveFilter.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 7.5f), LauncherUi.dp(this, 12), LauncherUi.dp(this, 7.5f));
        lSearchRow.addView(etInactiveFilter, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnInactiveClear = LauncherUi.neutralButton(this, pal, "清空", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                inactiveSearchQuery = "";
                updatingModFiltersUi = true;
                etInactiveFilter.setText("");
                updatingModFiltersUi = false;
                refreshModWorkspaceInPlace();
            }
        });
        btnInactiveClear.setPadding(LauncherUi.dp(this, 11), LauncherUi.dp(this, 7), LauncherUi.dp(this, 11), LauncherUi.dp(this, 7));
        btnInactiveClear.setTextSize(12f);
        LinearLayout.LayoutParams lClrLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lClrLp.leftMargin = LauncherUi.dp(this, 6);
        btnInactiveClear.setVisibility(inactiveSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        lSearchRow.addView(btnInactiveClear, lClrLp);
        etInactiveFilter.addTextChangedListener(new TextWatcher()
        {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s)
            {
                if (updatingModFiltersUi) return;
                inactiveSearchQuery = s != null ? s.toString().trim() : "";
                btnInactiveClear.setVisibility(inactiveSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                rebuildFilteredModLists();
                updateModBatchBannersUi();
                if (inactiveAdapter != null) inactiveAdapter.notifyDataSetChanged();
                updateEmptyStatesUi();
            }
        });
        leftPane.addView(lSearchRow);

        // Contextual Inactive Multi-Select & One-Tap Enable Bar (hidden unless multi-select mode is active)
        inactiveBatchBanner = new LinearLayout(this);
        inactiveBatchBanner.setOrientation(LinearLayout.VERTICAL);
        inactiveBatchBanner.setBackground(LauncherUi.roundRect(this, pal.accentTint, 0, 0f));
        inactiveBatchBanner.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 7), LauncherUi.dp(this, 12), LauncherUi.dp(this, 8));
        tvInactiveBatchMeta = LauncherUi.text(this, "点击下方模组勾选，或直接一键全启", 11.5f, pal.accent, true);
        tvInactiveBatchMeta.setSingleLine(true);
        tvInactiveBatchMeta.setEllipsize(TextUtils.TruncateAt.END);
        inactiveBatchBanner.addView(tvInactiveBatchMeta);

        LinearLayout inBatchActs = LauncherUi.row(this);
        btnInactiveSelectAll = LauncherUi.neutralButton(this, pal, "全选", new View.OnClickListener()
        {
            @Override public void onClick(View v) { toggleInactiveSelectAll(); }
        });
        btnInactiveSelectAll.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5));
        btnInactiveSelectAll.setTextSize(11.5f);
        inBatchActs.addView(btnInactiveSelectAll);
        inBatchActs.addView(LauncherUi.hGap(this, 6));

        btnInactiveRange = LauncherUi.neutralButton(this, pal, "连选", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                inactiveRangeMode = !inactiveRangeMode;
                if (!inactiveRangeMode) inactiveAnchorNorm = null;
                else toast(inactiveAnchorNorm != null ? "连选已开：点终点即可勾选中间全部模组" : "连选已开：先点起点，再点终点（类 PC Shift 连选）");
                updateModBatchBannersUi();
                if (inactiveAdapter != null) inactiveAdapter.notifyDataSetChanged();
            }
        });
        btnInactiveRange.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5));
        btnInactiveRange.setTextSize(11.5f);
        inBatchActs.addView(btnInactiveRange);
        inBatchActs.addView(LauncherUi.hGap(this, 6));

        btnInactiveBatchEnable = LauncherUi.goldButton(this, pal, "启用已选", new View.OnClickListener()
        {
            @Override public void onClick(View v) { batchEnableSelectedInactiveMods(); }
        });
        btnInactiveBatchEnable.setPadding(LauncherUi.dp(this, 11), LauncherUi.dp(this, 5), LauncherUi.dp(this, 11), LauncherUi.dp(this, 5));
        btnInactiveBatchEnable.setTextSize(11.5f);
        inBatchActs.addView(btnInactiveBatchEnable);
        inBatchActs.addView(LauncherUi.hGap(this, 6));

        btnInactiveEnableAll = LauncherUi.tintedButton(this, pal, "一键全启", new View.OnClickListener()
        {
            @Override public void onClick(View v) { promptEnableAllFilteredInactiveMods(); }
        });
        btnInactiveEnableAll.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5));
        btnInactiveEnableAll.setTextSize(11.5f);
        inBatchActs.addView(btnInactiveEnableAll);

        LinearLayout.LayoutParams ibaLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ibaLp.topMargin = LauncherUi.dp(this, 6);
        inactiveBatchBanner.addView(scrollWrap(inBatchActs), ibaLp);
        inactiveBatchBanner.setVisibility(View.GONE);
        leftPane.addView(inactiveBatchBanner);
        leftPane.addView(LauncherUi.fullDivider(this, pal));

        FrameLayout lListWrap = new FrameLayout(this);
        inactiveListView = new DragReorderListView(this);
        inactiveListView.setDragEnabled(false);
        inactiveListView.setDivider(new ColorDrawable(pal.separator));
        inactiveListView.setDividerHeight(LauncherUi.px1(this));
        inactiveListView.setCacheColorHint(0);
        inactiveListView.setSelector(new ColorDrawable(0x00000000));
        inactiveListView.setVerticalScrollBarEnabled(true);
        inactiveListView.setFastScrollEnabled(false);
        inactiveListView.setClipToPadding(false);
        inactiveListView.setPadding(0, 0, 0, LauncherUi.dp(this, 8));
        inactiveListView.setSwipeSelectListener(new DragReorderListView.SwipeSelectListener()
        {
            @Override public boolean canSwipeSelect(int position)
            {
                if (!inactiveSelectMode || position < 0 || position >= filteredInactiveList.size()) return false;
                LauncherBackend.ModInspectItem m = filteredInactiveList.get(position);
                return m != null && !LauncherBackend.normalizePkgId(m.packageId).isEmpty();
            }

            @Override public boolean isItemSelected(int position)
            {
                if (position < 0 || position >= filteredInactiveList.size()) return false;
                String n = LauncherBackend.normalizePkgId(filteredInactiveList.get(position).packageId);
                return !n.isEmpty() && selectedInactiveNorms.contains(n);
            }

            @Override public void onSwipeSelectStart(int anchorPos, boolean targetChecked)
            {
                swipeBaseInactiveSnapshot.clear();
                swipeBaseInactiveSnapshot.addAll(selectedInactiveNorms);
                onSwipeSelectRange(anchorPos, anchorPos, targetChecked);
            }

            @Override public void onSwipeSelectRange(int anchorPos, int currentPos, boolean targetChecked)
            {
                if (filteredInactiveList.isEmpty()) return;
                selectedInactiveNorms.clear();
                selectedInactiveNorms.addAll(swipeBaseInactiveSnapshot);
                int lo = Math.max(0, Math.min(anchorPos, currentPos));
                int hi = Math.min(filteredInactiveList.size() - 1, Math.max(anchorPos, currentPos));
                for (int i = lo; i <= hi; i++)
                {
                    LauncherBackend.ModInspectItem m = filteredInactiveList.get(i);
                    if (m == null || isCoreOfficialMod(m)) continue;
                    String n = LauncherBackend.normalizePkgId(m.packageId);
                    if (n.isEmpty()) continue;
                    if (targetChecked) selectedInactiveNorms.add(n);
                    else selectedInactiveNorms.remove(n);
                }
                if (currentPos >= 0 && currentPos < filteredInactiveList.size())
                {
                    String curN = LauncherBackend.normalizePkgId(filteredInactiveList.get(currentPos).packageId);
                    if (!curN.isEmpty()) inactiveAnchorNorm = curN;
                }
                updateModBatchBannersUi();
                if (inactiveAdapter != null) inactiveAdapter.notifyDataSetChanged();
            }

            @Override public void onSwipeSelectEnd()
            {
                swipeBaseInactiveSnapshot.clear();
            }
        });
        inactiveAdapter = new InactiveModAdapter();
        inactiveListView.setAdapter(inactiveAdapter);
        lListWrap.addView(inactiveListView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tvInactiveEmpty = LauncherUi.text(this, "", 13f, pal.secondary, false);
        tvInactiveEmpty.setGravity(Gravity.CENTER);
        tvInactiveEmpty.setPadding(LauncherUi.dp(this, 20), LauncherUi.dp(this, 24), LauncherUi.dp(this, 20), LauncherUi.dp(this, 24));
        tvInactiveEmpty.setVisibility(View.GONE);
        lListWrap.addView(tvInactiveEmpty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        leftPane.addView(lListWrap, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // RIGHT PANE: Active Load Order (Drag & Drop + Pick-Up & Place Mode)
        LinearLayout rightPane = LauncherUi.groupCard(this, pal);
        modsRightPaneRef = rightPane;
        rightPane.setClipToOutline(true);

        LinearLayout rHead = LauncherUi.row(this);
        rHead.setPadding(LauncherUi.dp(this, (phonePort || phoneLand) ? 12 : 16), LauncherUi.dp(this, shortH ? 6 : 9),
            LauncherUi.dp(this, (phonePort || phoneLand) ? 12 : 14), LauncherUi.dp(this, shortH ? 5 : 7));
        LinearLayout rTitleCol = new LinearLayout(this);
        rTitleCol.setOrientation(LinearLayout.VERTICAL);
        if (!shortH)
        {
            LinearLayout rKickRow = LauncherUi.row(this);
            rKickRow.addView(LauncherUi.kicker(this, pal, "ACTIVE LOAD ORDER"));
            rKickRow.addView(LauncherUi.hGap(this, 8));
            rKickRow.addView(LauncherUi.text(this, "按住 ≡ 拖动 · 点序号拎起放置", 11f, pal.tertiary, false));
            rTitleCol.addView(rKickRow);
        }
        tvActiveHeaderTitle = LauncherUi.text(this, "已启用排序", (phonePort || phoneLand) ? 14.5f : 16f, pal.label, true);
        if (!shortH) tvActiveHeaderTitle.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
        rTitleCol.addView(tvActiveHeaderTitle);
        rHead.addView(rTitleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnActiveDiscard = LauncherUi.neutralButton(this, pal, "放弃更改", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                draftActiveOrder = null;
                modOrderDirty = false;
                pickedUpModNorm = null;
                recentlyMovedModNorm = null;
                clearModBatchSelections();
                ensureDraftOrderLoaded();
                toast("已还原为当前 ModsConfig.xml 排序");
                refreshModWorkspaceInPlace();
            }
        });
        btnActiveDiscard.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 6), LauncherUi.dp(this, 10), LauncherUi.dp(this, 6));
        btnActiveDiscard.setTextSize(12f);
        btnActiveDiscard.setVisibility(View.GONE);
        LinearLayout.LayoutParams disLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        disLp.rightMargin = LauncherUi.dp(this, 6);
        rHead.addView(btnActiveDiscard, disLp);

        btnActiveMulti = LauncherUi.neutralButton(this, pal, "多选", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (!activeSelectMode)
                {
                    if (countDisableableActiveMods() <= 0)
                    {
                        toast("当前仅启用了核心本体，没有可停用的模组");
                        return;
                    }
                    activeSelectMode = true;
                    pickedUpModNorm = null;
                    pickedUpSlotHint = -1;
                }
                else
                {
                    activeSelectMode = false;
                    activeRangeMode = false;
                    activeAnchorNorm = null;
                    selectedActiveNorms.clear();
                    swipeBaseActiveSnapshot.clear();
                }
                refreshModWorkspaceInPlace();
            }
        });
        btnActiveMulti.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 6), LauncherUi.dp(this, 10), LauncherUi.dp(this, 6));
        btnActiveMulti.setTextSize(12f);
        rHead.addView(btnActiveMulti);
        rightPane.addView(rHead);
        rightPane.addView(LauncherUi.fullDivider(this, pal));

        LinearLayout rCtrlRow = new LinearLayout(this);
        rCtrlRow.setOrientation(compactW ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!compactW) rCtrlRow.setGravity(Gravity.CENTER_VERTICAL);
        rCtrlRow.setPadding(LauncherUi.dp(this, phonePort ? 10 : 12), LauncherUi.dp(this, compactW ? 6 : (shortH ? 5 : 8)),
            LauncherUi.dp(this, phonePort ? 10 : 12), LauncherUi.dp(this, compactW ? 6 : (shortH ? 5 : 8)));
        activeSegContainer = new LinearLayout(this);
        activeSegContainer.setOrientation(LinearLayout.HORIZONTAL);
        if (phonePort)
        {
            rCtrlRow.addView(activeSegContainer,
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        else if (compactW)
        {
            rCtrlRow.addView(scrollWrap(activeSegContainer),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        else
        {
            rCtrlRow.addView(activeSegContainer);
            rCtrlRow.addView(LauncherUi.hGap(this, 8));
        }

        LinearLayout rSearchWrap = LauncherUi.row(this);
        etActiveFilter = LauncherUi.input(this, pal, "筛选已启用 / ID / #序号…", activeSearchQuery, false);
        etActiveFilter.setTextSize(13f);
        etActiveFilter.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 7.5f), LauncherUi.dp(this, 12), LauncherUi.dp(this, 7.5f));
        rSearchWrap.addView(etActiveFilter, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnActiveClear = LauncherUi.neutralButton(this, pal, "清空", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                activeSearchQuery = "";
                updatingModFiltersUi = true;
                etActiveFilter.setText("");
                updatingModFiltersUi = false;
                refreshModWorkspaceInPlace();
            }
        });
        btnActiveClear.setPadding(LauncherUi.dp(this, 11), LauncherUi.dp(this, 7), LauncherUi.dp(this, 11), LauncherUi.dp(this, 7));
        btnActiveClear.setTextSize(12f);
        LinearLayout.LayoutParams rClrLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rClrLp.leftMargin = LauncherUi.dp(this, 6);
        btnActiveClear.setVisibility(activeSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        rSearchWrap.addView(btnActiveClear, rClrLp);
        if (compactW)
        {
            LinearLayout.LayoutParams rswLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rswLp.topMargin = LauncherUi.dp(this, 6);
            rCtrlRow.addView(rSearchWrap, rswLp);
        }
        else
        {
            rCtrlRow.addView(rSearchWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        etActiveFilter.addTextChangedListener(new TextWatcher()
        {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s)
            {
                if (updatingModFiltersUi) return;
                activeSearchQuery = s != null ? s.toString().trim() : "";
                btnActiveClear.setVisibility(activeSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                rebuildFilteredModLists();
                updateModBatchBannersUi();
                updateActiveDragState();
                if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
                updateEmptyStatesUi();
            }
        });
        rightPane.addView(rCtrlRow);

        // Contextual Pick-Up Mode Banner
        pickupBanner = new LinearLayout(this);
        pickupBanner.setOrientation(LinearLayout.VERTICAL);
        pickupBanner.setBackground(LauncherUi.roundRect(this, pal.accentTint, pal.accent, 0f));
        pickupBanner.setPadding(LauncherUi.dp(this, 14), LauncherUi.dp(this, 8), LauncherUi.dp(this, 12), LauncherUi.dp(this, 8));
        LinearLayout pTop = LauncherUi.row(this);
        tvPickupTitle = LauncherUi.text(this, "", 13f, pal.accent, true);
        tvPickupTitle.setSingleLine(true);
        tvPickupTitle.setEllipsize(TextUtils.TruncateAt.END);
        pTop.addView(tvPickupTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pTop.addView(LauncherUi.hGap(this, 6));

        LinearLayout pActs = LauncherUi.row(this);
        TextView btnTop = LauncherUi.tintedButton(this, pal, "置顶", new View.OnClickListener()
        {
            @Override public void onClick(View v) { movePickedUpToGap(0, true); }
        });
        btnTop.setPadding(LauncherUi.dp(this, 9), LauncherUi.dp(this, 4.5f), LauncherUi.dp(this, 9), LauncherUi.dp(this, 4.5f));
        btnTop.setTextSize(11.5f);
        pActs.addView(btnTop);
        pActs.addView(LauncherUi.hGap(this, 5));

        TextView btnDlc = LauncherUi.tintedButton(this, pal, "DLC后", new View.OnClickListener()
        {
            @Override public void onClick(View v) { movePickedUpToGap(findSlotRightAfterOfficialDlcs(), true); }
        });
        btnDlc.setPadding(LauncherUi.dp(this, 9), LauncherUi.dp(this, 4.5f), LauncherUi.dp(this, 9), LauncherUi.dp(this, 4.5f));
        btnDlc.setTextSize(11.5f);
        pActs.addView(btnDlc);
        pActs.addView(LauncherUi.hGap(this, 5));

        TextView btnExact = LauncherUi.neutralButton(this, pal, "指定#", new View.OnClickListener()
        {
            @Override public void onClick(View v) { promptPickedUpExactSlot(); }
        });
        btnExact.setPadding(LauncherUi.dp(this, 9), LauncherUi.dp(this, 4.5f), LauncherUi.dp(this, 9), LauncherUi.dp(this, 4.5f));
        btnExact.setTextSize(11.5f);
        pActs.addView(btnExact);
        pActs.addView(LauncherUi.hGap(this, 5));

        TextView btnBot = LauncherUi.neutralButton(this, pal, "置底", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (draftActiveOrder != null) movePickedUpToGap(draftActiveOrder.size(), true);
            }
        });
        btnBot.setPadding(LauncherUi.dp(this, 9), LauncherUi.dp(this, 4.5f), LauncherUi.dp(this, 9), LauncherUi.dp(this, 4.5f));
        btnBot.setTextSize(11.5f);
        pActs.addView(btnBot);
        pActs.addView(LauncherUi.hGap(this, 5));

        TextView btnCancelPick = LauncherUi.destructiveButton(this, pal, "取消", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                pickedUpModNorm = null;
                refreshModWorkspaceInPlace();
            }
        });
        btnCancelPick.setPadding(LauncherUi.dp(this, 9), LauncherUi.dp(this, 4.5f), LauncherUi.dp(this, 9), LauncherUi.dp(this, 4.5f));
        btnCancelPick.setTextSize(11.5f);
        pActs.addView(btnCancelPick);
        pTop.addView(scrollWrap(pActs));
        pickupBanner.addView(pTop);

        TextView pSub = LauncherUi.text(this, "滚动或搜索目标模组，点击其右侧「放上面 / 放下面」直接插入该模组前后", 11f, pal.secondary, false);
        pSub.setPadding(0, LauncherUi.dp(this, 3), 0, 0);
        pickupBanner.addView(pSub);
        pickupBanner.setVisibility(View.GONE);
        rightPane.addView(pickupBanner);

        // Contextual Active Multi-Select Batch Disable Bar (hidden unless multi-select mode is active)
        activeBatchBanner = new LinearLayout(this);
        activeBatchBanner.setOrientation(LinearLayout.VERTICAL);
        activeBatchBanner.setBackground(LauncherUi.roundRect(this, pal.redTint, 0, 0f));
        activeBatchBanner.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 7), LauncherUi.dp(this, 12), LauncherUi.dp(this, 8));
        tvActiveBatchMeta = LauncherUi.text(this, "点击下方模组勾选以批量停用（核心本体已锁定）", 11.5f, pal.red, true);
        tvActiveBatchMeta.setSingleLine(true);
        tvActiveBatchMeta.setEllipsize(TextUtils.TruncateAt.END);
        activeBatchBanner.addView(tvActiveBatchMeta);

        LinearLayout actBatchActs = LauncherUi.row(this);
        btnActiveSelectAll = LauncherUi.neutralButton(this, pal, "全选", new View.OnClickListener()
        {
            @Override public void onClick(View v) { toggleActiveSelectAll(); }
        });
        btnActiveSelectAll.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5));
        btnActiveSelectAll.setTextSize(11.5f);
        actBatchActs.addView(btnActiveSelectAll);
        actBatchActs.addView(LauncherUi.hGap(this, 6));

        btnActiveRange = LauncherUi.neutralButton(this, pal, "连选", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                activeRangeMode = !activeRangeMode;
                if (!activeRangeMode) activeAnchorNorm = null;
                else toast(activeAnchorNorm != null ? "连选已开：点终点即可勾选中间全部模组" : "连选已开：先点起点，再点终点（类 PC Shift 连选）");
                updateModBatchBannersUi();
                if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
            }
        });
        btnActiveRange.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5));
        btnActiveRange.setTextSize(11.5f);
        actBatchActs.addView(btnActiveRange);
        actBatchActs.addView(LauncherUi.hGap(this, 6));

        btnActiveBatchDisable = LauncherUi.destructiveButton(this, pal, "停用已选", new View.OnClickListener()
        {
            @Override public void onClick(View v) { batchDisableSelectedActiveMods(); }
        });
        btnActiveBatchDisable.setPadding(LauncherUi.dp(this, 11), LauncherUi.dp(this, 5), LauncherUi.dp(this, 11), LauncherUi.dp(this, 5));
        btnActiveBatchDisable.setTextSize(11.5f);
        actBatchActs.addView(btnActiveBatchDisable);

        LinearLayout.LayoutParams abaLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abaLp.topMargin = LauncherUi.dp(this, 6);
        activeBatchBanner.addView(scrollWrap(actBatchActs), abaLp);
        activeBatchBanner.setVisibility(View.GONE);
        rightPane.addView(activeBatchBanner);
        rightPane.addView(LauncherUi.fullDivider(this, pal));

        FrameLayout rListWrap = new FrameLayout(this);
        activeListView = new DragReorderListView(this);
        activeListView.setDivider(new ColorDrawable(pal.separator));
        activeListView.setDividerHeight(LauncherUi.px1(this));
        activeListView.setCacheColorHint(0);
        activeListView.setSelector(new ColorDrawable(0x00000000));
        activeListView.setVerticalScrollBarEnabled(true);
        activeListView.setFastScrollEnabled(false);
        activeListView.setClipToPadding(false);
        activeListView.setPadding(0, 0, 0, LauncherUi.dp(this, 8));
        activeListView.setPaletteColors(
            pal.accent,
            pal.dark ? 0xEE2A2823 : 0xEE1F1D19,
            0xFFFFFFFF,
            pal.card,
            pal.accent);
        activeListView.setSwipeSelectListener(new DragReorderListView.SwipeSelectListener()
        {
            @Override public boolean canSwipeSelect(int position)
            {
                if (!activeSelectMode || pickedUpModNorm != null || draftActiveOrder == null
                    || position < 0 || position >= filteredActiveSlots.size()) return false;
                int slot = filteredActiveSlots.get(position).intValue();
                if (slot < 0 || slot >= draftActiveOrder.size()) return false;
                String n = LauncherBackend.normalizePkgId(draftActiveOrder.get(slot));
                return !n.isEmpty() && !"ludeon.rimworld".equals(n);
            }

            @Override public boolean isItemSelected(int position)
            {
                if (draftActiveOrder == null || position < 0 || position >= filteredActiveSlots.size()) return false;
                int slot = filteredActiveSlots.get(position).intValue();
                if (slot < 0 || slot >= draftActiveOrder.size()) return false;
                String n = LauncherBackend.normalizePkgId(draftActiveOrder.get(slot));
                return !n.isEmpty() && selectedActiveNorms.contains(n);
            }

            @Override public void onSwipeSelectStart(int anchorPos, boolean targetChecked)
            {
                swipeBaseActiveSnapshot.clear();
                swipeBaseActiveSnapshot.addAll(selectedActiveNorms);
                onSwipeSelectRange(anchorPos, anchorPos, targetChecked);
            }

            @Override public void onSwipeSelectRange(int anchorPos, int currentPos, boolean targetChecked)
            {
                if (draftActiveOrder == null || filteredActiveSlots.isEmpty()) return;
                selectedActiveNorms.clear();
                selectedActiveNorms.addAll(swipeBaseActiveSnapshot);
                int lo = Math.max(0, Math.min(anchorPos, currentPos));
                int hi = Math.min(filteredActiveSlots.size() - 1, Math.max(anchorPos, currentPos));
                for (int i = lo; i <= hi; i++)
                {
                    int slot = filteredActiveSlots.get(i).intValue();
                    if (slot < 0 || slot >= draftActiveOrder.size()) continue;
                    String n = LauncherBackend.normalizePkgId(draftActiveOrder.get(slot));
                    if (n.isEmpty() || "ludeon.rimworld".equals(n)) continue;
                    if (targetChecked) selectedActiveNorms.add(n);
                    else selectedActiveNorms.remove(n);
                }
                if (currentPos >= 0 && currentPos < filteredActiveSlots.size())
                {
                    int curSlot = filteredActiveSlots.get(currentPos).intValue();
                    if (curSlot >= 0 && curSlot < draftActiveOrder.size())
                    {
                        String curN = LauncherBackend.normalizePkgId(draftActiveOrder.get(curSlot));
                        if (!curN.isEmpty() && !"ludeon.rimworld".equals(curN)) activeAnchorNorm = curN;
                    }
                }
                updateModBatchBannersUi();
                if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
            }

            @Override public void onSwipeSelectEnd()
            {
                swipeBaseActiveSnapshot.clear();
            }
        });
        activeListView.setDragListener(new DragReorderListView.DragListener()
        {
            @Override public boolean canDragItem(int position)
            {
                return draftActiveOrder != null && position >= 0 && position < filteredActiveSlots.size();
            }

            @Override public String getDragLabel(int fromPos, int insertGap)
            {
                if (draftActiveOrder == null || fromPos < 0 || fromPos >= filteredActiveSlots.size()) return "";
                int fromSlot = filteredActiveSlots.get(fromPos);
                int total = filteredActiveSlots.size();
                int gap = Math.max(0, Math.min(total, insertGap));
                int destPos = (gap > fromPos) ? (gap - 1) : gap;
                destPos = Math.max(0, Math.min(total - 1, destPos));
                if (destPos == fromPos)
                {
                    return "#" + (fromSlot + 1) + " · 保持当前位置";
                }
                if (gap >= total)
                {
                    int lastSlot = filteredActiveSlots.get(total - 1);
                    return "#" + (fromSlot + 1) + " → #" + (lastSlot + 1) + " · 放到列表末尾";
                }
                int targetSlot = filteredActiveSlots.get(gap);
                String tId = draftActiveOrder.get(targetSlot);
                LauncherBackend.ModInspectItem tm = currentModLookupMap.get(LauncherBackend.normalizePkgId(tId));
                String tName = (tm != null && tm.name != null && !tm.name.isEmpty()) ? tm.name : tId;
                if (tName.length() > 16) tName = tName.substring(0, 15) + "…";
                return "#" + (fromSlot + 1) + " → #" + (filteredActiveSlots.get(destPos) + 1) + " · 放到「" + tName + "」上方";
            }

            @Override public void onDrop(int fromPos, int toPos)
            {
                if (draftActiveOrder == null || fromPos < 0 || fromPos >= filteredActiveSlots.size()
                    || toPos < 0 || toPos >= filteredActiveSlots.size()) return;
                int fromSlot = filteredActiveSlots.get(fromPos);
                int toSlot = filteredActiveSlots.get(toPos);
                if (fromSlot == toSlot) return;
                String norm = LauncherBackend.normalizePkgId(draftActiveOrder.get(fromSlot));
                moveDraftSlotInPlace(fromSlot, toSlot, norm, false);
            }
        });
        activeAdapter = new ActiveModAdapter();
        activeListView.setAdapter(activeAdapter);
        rListWrap.addView(activeListView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tvActiveEmpty = LauncherUi.text(this, "", 13f, pal.secondary, false);
        tvActiveEmpty.setGravity(Gravity.CENTER);
        tvActiveEmpty.setPadding(LauncherUi.dp(this, 20), LauncherUi.dp(this, 24), LauncherUi.dp(this, 20), LauncherUi.dp(this, 24));
        tvActiveEmpty.setVisibility(View.GONE);
        rListWrap.addView(tvActiveEmpty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        rightPane.addView(rListWrap, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        if (compactW)
        {
            FrameLayout compactBody = new FrameLayout(this);
            compactBody.addView(leftPane, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            compactBody.addView(rightPane, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            modsViewportContainer.addView(compactBody, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        else
        {
            LinearLayout splitRow = new LinearLayout(this);
            splitRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.85f);
            lpL.rightMargin = LauncherUi.dp(this, 12);
            splitRow.addView(leftPane, lpL);
            splitRow.addView(rightPane, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.15f));
            modsViewportContainer.addView(splitRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        modsWorkspaceBuilt = true;
    }

    private void refreshModWorkspaceInPlace()
    {
        ensureDraftOrderLoaded();
        if (!modsWorkspaceBuilt) return;

        if (pickedUpModNorm != null && findPickedUpSlotIndex() < 0)
        {
            pickedUpModNorm = null;
        }

        rebuildFilteredModLists();

        tvModDirtyTag.setVisibility(modOrderDirty ? View.VISIBLE : View.GONE);
        btnActiveDiscard.setVisibility(modOrderDirty ? View.VISIBLE : View.GONE);
        btnInactiveRefresh.setText(indexingMods ? "索引中…" : "刷新");

        String countTxt = isPhoneDevice()
            ? ("已启用 " + draftActiveOrder.size() + (modInspectCache != null ? (" / " + modInspectCache.size()) : ""))
            : ("已启用 " + draftActiveOrder.size() + " 个" + (modInspectCache != null ? (" · 本地总计 " + modInspectCache.size()) : ""));
        tvModCountMeta.setText(countTxt);
        List<ModWorkshop.Target> missing = ModWorkshop.missingForOrder(draftActiveOrder, currentModLookupMap);
        tvMissingDeps.setVisibility(missing.isEmpty() ? View.GONE : View.VISIBLE);
        tvMissingDeps.setText("搜缺失前置 " + missing.size() + " ›");
        tvMissingDeps.setOnClickListener(v -> searchFromMods(missing, true));

        if (lastModDiag != null)
        {
            boolean phone = isPhoneDevice();
            String diagLabel;
            int diagBg, diagFg;
            if (lastModDiag.errorCount > 0)
            {
                diagLabel = lastModDiag.errorCount + (phone ? " 错" : " 错误")
                    + (lastModDiag.warnCount > 0 ? (" · " + lastModDiag.warnCount + (phone ? " 警" : " 强提醒")) : "") + " ›";
                diagBg = pal.redTint;
                diagFg = pal.red;
            }
            else if (lastModDiag.warnCount > 0)
            {
                diagLabel = lastModDiag.warnCount + (phone ? " 条提醒 ›" : " 条强排序提醒 ›");
                diagBg = pal.orangeTint;
                diagFg = pal.orange;
            }
            else if (lastModDiag.infoCount > 0)
            {
                diagLabel = (phone ? "健康 · " : "排序健康 · ") + lastModDiag.infoCount + (phone ? " ›" : " 参考 ›");
                diagBg = pal.greenTint;
                diagFg = pal.green;
            }
            else
            {
                diagLabel = phone ? "健康 ✓" : "排序健康 ✓";
                diagBg = pal.greenTint;
                diagFg = pal.green;
            }
            tvModDiagBadge.setText(diagLabel);
            tvModDiagBadge.setBackground(LauncherUi.roundRect(this, diagBg, 0, 12f));
            tvModDiagBadge.setTextColor(diagFg);
        }
        else
        {
            tvModDiagBadge.setText(indexingMods ? "正在索引依赖规则…" : "点击扫描依赖");
            tvModDiagBadge.setBackground(LauncherUi.roundRect(this, pal.accentTint, 0, 12f));
            tvModDiagBadge.setTextColor(pal.accent);
        }

        int inactiveTotal = 0;
        if (modInspectCache != null)
        {
            java.util.Set<String> activeNormSet = new java.util.HashSet<String>();
            for (String id : draftActiveOrder)
            {
                String n = LauncherBackend.normalizePkgId(id);
                if (!n.isEmpty()) activeNormSet.add(n);
            }
            for (LauncherBackend.ModInspectItem m : modInspectCache)
            {
                if (isCoreOfficialMod(m)) continue;
                String n = LauncherBackend.normalizePkgId(m.packageId);
                if (n.isEmpty() || !activeNormSet.contains(n)) inactiveTotal++;
            }
        }
        tvInactiveHeaderTitle.setText(modInspectCache != null ? ("未启用模组（" + inactiveTotal + "）") : "未启用模组");
        tvActiveHeaderTitle.setText("已启用排序（#" + draftActiveOrder.size() + "）");
        if (isCompactWidth() && modsLeftPaneRef != null && modsRightPaneRef != null)
        {
            boolean showActive = !"inactive".equals(compactModsPane);
            modsRightPaneRef.setVisibility(showActive ? View.VISIBLE : View.GONE);
            modsLeftPaneRef.setVisibility(showActive ? View.GONE : View.VISIBLE);
            if (btnCompactModsActive != null)
            {
                btnCompactModsActive.setText("已启用 (" + draftActiveOrder.size() + ")");
                styleCompactSwitchPill(btnCompactModsActive, showActive);
            }
            if (btnCompactModsInactive != null)
            {
                btnCompactModsInactive.setText(modInspectCache != null ? ("未启用 (" + inactiveTotal + ")") : "未启用");
                styleCompactSwitchPill(btnCompactModsInactive, !showActive);
            }
        }

        int errCnt = lastModDiag != null ? lastModDiag.errorCount : 0;
        int warnCnt = lastModDiag != null ? lastModDiag.warnCount : 0;
        String segFp = activeFilterMode + "|" + errCnt + "|" + warnCnt + "|" + isPhonePortrait();
        if (!segFp.equals(lastActiveSegFingerprint))
        {
            lastActiveSegFingerprint = segFp;
            String issueTabLabel = (errCnt + warnCnt) > 0 ? ("异常 (" + (errCnt + warnCnt) + ")") : "异常";
            activeSegContainer.removeAllViews();
            activeSegContainer.addView(LauncherUi.segmentedControl(this, pal,
                new String[] { "全部", issueTabLabel, "含DLL" },
                new String[] { "all", "issues", "dll" },
                activeFilterMode, isPhonePortrait(), new LauncherUi.SegmentListener()
                {
                    @Override public void onSelect(String v)
                    {
                        activeFilterMode = v;
                        refreshModWorkspaceInPlace();
                    }
                }));
        }

        int pickedIdx = findPickedUpSlotIndex();
        if (pickedUpModNorm != null && pickedIdx >= 0)
        {
            String rawPicked = draftActiveOrder.get(pickedIdx);
            LauncherBackend.ModInspectItem pm = currentModLookupMap.get(pickedUpModNorm);
            String pName = (pm != null && pm.name != null && !pm.name.isEmpty()) ? pm.name : rawPicked;
            tvPickupTitle.setText("正在移动：#" + (pickedIdx + 1) + " · " + pName);
            pickupBanner.setVisibility(View.VISIBLE);
        }
        else
        {
            pickupBanner.setVisibility(View.GONE);
        }

        btnInactiveClear.setVisibility(inactiveSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        btnActiveClear.setVisibility(activeSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        updateModBatchBannersUi();
        updateActiveDragState();
        updateEmptyStatesUi();

        if (inactiveAdapter != null) inactiveAdapter.notifyDataSetChanged();
        if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
    }

    private void updateActiveDragState()
    {
        if (inactiveListView != null)
        {
            inactiveListView.setDragEnabled(false);
            inactiveListView.setSwipeSelectEnabled(inactiveSelectMode);
        }
        if (activeListView == null) return;
        boolean canDrag = (pickedUpModNorm == null)
            && !activeSelectMode
            && "all".equals(activeFilterMode)
            && activeSearchQuery.isEmpty();
        activeListView.setDragEnabled(canDrag);
        activeListView.setSwipeSelectEnabled(activeSelectMode && pickedUpModNorm == null);
    }

    private void clearModBatchSelections()
    {
        inactiveSelectMode = false;
        activeSelectMode = false;
        inactiveRangeMode = false;
        activeRangeMode = false;
        inactiveAnchorNorm = null;
        activeAnchorNorm = null;
        selectedInactiveNorms.clear();
        selectedActiveNorms.clear();
        swipeBaseInactiveSnapshot.clear();
        swipeBaseActiveSnapshot.clear();
        if (inactiveListView != null) inactiveListView.setSwipeSelectEnabled(false);
        if (activeListView != null) activeListView.setSwipeSelectEnabled(false);
    }

    private int countTotalInactiveMods()
    {
        if (modInspectCache == null) return 0;
        java.util.Set<String> activeNormSet = new java.util.HashSet<String>();
        if (draftActiveOrder != null)
        {
            for (String id : draftActiveOrder)
            {
                String n = LauncherBackend.normalizePkgId(id);
                if (!n.isEmpty()) activeNormSet.add(n);
            }
        }
        int total = 0;
        for (LauncherBackend.ModInspectItem m : modInspectCache)
        {
            if (m == null || isCoreOfficialMod(m)) continue;
            String n = LauncherBackend.normalizePkgId(m.packageId);
            if (n.isEmpty() || !activeNormSet.contains(n)) total++;
        }
        return total;
    }

    private int countDisableableActiveMods()
    {
        if (draftActiveOrder == null) return 0;
        int cnt = 0;
        for (String id : draftActiveOrder)
        {
            String n = LauncherBackend.normalizePkgId(id);
            if (!n.isEmpty() && !"ludeon.rimworld".equals(n)) cnt++;
        }
        return cnt;
    }

    private void styleModCheckBadge(TextView badge, boolean checked, boolean destructive)
    {
        if (badge == null) return;
        if (checked)
        {
            badge.setText("✓");
            int fill = destructive ? pal.red : pal.accent;
            int ink = destructive ? (pal.dark ? pal.primaryInk : 0xFFFFFFFF) : ((pal.ba && !pal.dark) ? 0xFFFFFFFF : pal.goldInk);
            badge.setTextColor(ink);
            badge.setBackground(LauncherUi.roundRect(this, fill, 0, 99f));
        }
        else
        {
            badge.setText("");
            badge.setTextColor(pal.tertiary);
            badge.setBackground(LauncherUi.roundRect(this, pal.inputBg, pal.cardBorder, 99f));
        }
    }

    private void updateModBatchBannersUi()
    {
        java.util.Set<String> activeNormSet = new java.util.HashSet<String>();
        if (draftActiveOrder != null)
        {
            for (String id : draftActiveOrder)
            {
                String n = LauncherBackend.normalizePkgId(id);
                if (!n.isEmpty()) activeNormSet.add(n);
            }
        }

        // Prune stale inactive selections
        java.util.Set<String> validInactiveNorms = new java.util.HashSet<String>();
        if (modInspectCache != null)
        {
            for (LauncherBackend.ModInspectItem m : modInspectCache)
            {
                if (m == null || isCoreOfficialMod(m)) continue;
                String n = LauncherBackend.normalizePkgId(m.packageId);
                if (!n.isEmpty() && !activeNormSet.contains(n)) validInactiveNorms.add(n);
            }
        }
        selectedInactiveNorms.retainAll(validInactiveNorms);
        if (inactiveAnchorNorm != null && !validInactiveNorms.contains(inactiveAnchorNorm))
        {
            inactiveAnchorNorm = null;
        }
        if (inactiveSelectMode && validInactiveNorms.isEmpty() && inactiveSearchQuery.isEmpty())
        {
            inactiveSelectMode = false;
            inactiveRangeMode = false;
            inactiveAnchorNorm = null;
            selectedInactiveNorms.clear();
        }

        // Prune stale active selections (and always lock core)
        java.util.Set<String> validActiveNorms = new java.util.HashSet<String>(activeNormSet);
        validActiveNorms.remove("ludeon.rimworld");
        selectedActiveNorms.retainAll(validActiveNorms);
        if (activeAnchorNorm != null && !validActiveNorms.contains(activeAnchorNorm))
        {
            activeAnchorNorm = null;
        }
        if (activeSelectMode && validActiveNorms.isEmpty())
        {
            activeSelectMode = false;
            activeRangeMode = false;
            activeAnchorNorm = null;
            selectedActiveNorms.clear();
        }

        // Left pane toggle button & contextual batch banner
        if (btnInactiveMulti != null)
        {
            btnInactiveMulti.setText(inactiveSelectMode ? "完成" : "多选");
            btnInactiveMulti.setTextColor(inactiveSelectMode ? pal.goldInk : pal.label);
            btnInactiveMulti.setBackground(inactiveSelectMode
                ? LauncherUi.tapBg(this, pal.accent, pal.accentPressed, 0, 99f)
                : LauncherUi.tapBg(this, pal.inputBg, pal.separator, 0, 99f));
        }
        if (inactiveBatchBanner != null)
        {
            inactiveBatchBanner.setVisibility(inactiveSelectMode ? View.VISIBLE : View.GONE);
            if (inactiveSelectMode)
            {
                int visSelectable = 0;
                int visSelected = 0;
                for (LauncherBackend.ModInspectItem m : filteredInactiveList)
                {
                    if (m == null || isCoreOfficialMod(m)) continue;
                    String n = LauncherBackend.normalizePkgId(m.packageId);
                    if (n.isEmpty()) continue;
                    visSelectable++;
                    if (selectedInactiveNorms.contains(n)) visSelected++;
                }
                int selTotal = selectedInactiveNorms.size();
                boolean hasFilter = !inactiveSearchQuery.isEmpty();
                boolean allVisSelected = visSelectable > 0 && visSelected == visSelectable;

                if (tvInactiveBatchMeta != null)
                {
                    if (inactiveRangeMode)
                    {
                        boolean hasAnchor = findFilteredInactivePos(inactiveAnchorNorm) >= 0;
                        tvInactiveBatchMeta.setText(hasAnchor
                            ? ("区间连选已开（已选 " + selTotal + "）：再点终点即全选中间全部")
                            : "区间连选已开：先点第 1 个起点，再点终点（类 PC Shift 连选）");
                    }
                    else if (selTotal > 0)
                    {
                        tvInactiveBatchMeta.setText("已选 " + selTotal + " 个 · 沿右侧圆圈上下滑扫连选 · 长按另一项=Shift连选");
                    }
                    else
                    {
                        tvInactiveBatchMeta.setText("沿右侧圆圈上下滑扫连续选 · 点「连选」可类 PC Shift 跨页选");
                    }
                }
                if (btnInactiveSelectAll != null)
                {
                    btnInactiveSelectAll.setText(allVisSelected ? "取消全选" : (hasFilter ? "全选结果" : "全选"));
                    btnInactiveSelectAll.setAlpha(visSelectable > 0 ? 1f : 0.45f);
                }
                if (btnInactiveRange != null)
                {
                    btnInactiveRange.setText(inactiveRangeMode ? "连选 ✓" : "连选");
                    btnInactiveRange.setTextColor(inactiveRangeMode ? pal.goldInk : pal.label);
                    btnInactiveRange.setBackground(inactiveRangeMode
                        ? LauncherUi.tapBg(this, pal.accent, pal.accentPressed, 0, 99f)
                        : LauncherUi.tapBg(this, pal.inputBg, pal.separator, 0, 99f));
                }
                if (btnInactiveBatchEnable != null)
                {
                    btnInactiveBatchEnable.setText(selTotal > 0 ? ("启用已选 (" + selTotal + ")") : "启用已选");
                    btnInactiveBatchEnable.setAlpha(selTotal > 0 ? 1f : 0.45f);
                }
                if (btnInactiveEnableAll != null)
                {
                    btnInactiveEnableAll.setText(hasFilter
                        ? ("一键启结果 (" + visSelectable + ")")
                        : ("一键全启 (" + visSelectable + ")"));
                    btnInactiveEnableAll.setAlpha(visSelectable > 0 ? 1f : 0.45f);
                }
            }
        }

        // Right pane toggle button & contextual batch banner
        if (btnActiveMulti != null)
        {
            btnActiveMulti.setText(activeSelectMode ? "完成" : "多选");
            int activeInk = pal.dark ? pal.primaryInk : 0xFFFFFFFF;
            btnActiveMulti.setTextColor(activeSelectMode ? activeInk : pal.label);
            btnActiveMulti.setBackground(activeSelectMode
                ? LauncherUi.tapBg(this, pal.red, pal.red, 0, 99f)
                : LauncherUi.tapBg(this, pal.inputBg, pal.separator, 0, 99f));
        }
        if (activeBatchBanner != null)
        {
            boolean showActBanner = activeSelectMode && (pickedUpModNorm == null);
            activeBatchBanner.setVisibility(showActBanner ? View.VISIBLE : View.GONE);
            if (showActBanner)
            {
                int visDisableable = 0;
                int visSelected = 0;
                if (draftActiveOrder != null)
                {
                    for (Integer slotObj : filteredActiveSlots)
                    {
                        int slot = slotObj.intValue();
                        if (slot < 0 || slot >= draftActiveOrder.size()) continue;
                        String n = LauncherBackend.normalizePkgId(draftActiveOrder.get(slot));
                        if (n.isEmpty() || "ludeon.rimworld".equals(n)) continue;
                        visDisableable++;
                        if (selectedActiveNorms.contains(n)) visSelected++;
                    }
                }
                int selTotal = selectedActiveNorms.size();
                boolean hasFilter = !activeSearchQuery.isEmpty() || !"all".equals(activeFilterMode);
                boolean allVisSelected = visDisableable > 0 && visSelected == visDisableable;
                int activeInk = pal.dark ? pal.primaryInk : 0xFFFFFFFF;

                if (tvActiveBatchMeta != null)
                {
                    if (activeRangeMode)
                    {
                        boolean hasAnchor = findFilteredActivePos(activeAnchorNorm) >= 0;
                        tvActiveBatchMeta.setText(hasAnchor
                            ? ("区间连选已开（已选 " + selTotal + "）：再点终点即连选中间全部（核心已锁）")
                            : "区间连选已开：先点第 1 个起点，再点终点（核心本体已锁定）");
                    }
                    else if (selTotal > 0)
                    {
                        tvActiveBatchMeta.setText("已选 " + selTotal + " 个 · 沿右侧圆圈上下滑扫连选 · 长按另一项=Shift连选");
                    }
                    else
                    {
                        tvActiveBatchMeta.setText("沿右侧圆圈上下滑扫连选 · 点「连选」可跨页选（核心已锁定）");
                    }
                }
                if (btnActiveSelectAll != null)
                {
                    btnActiveSelectAll.setText(allVisSelected ? "取消全选" : (hasFilter ? "全选结果" : "全选"));
                    btnActiveSelectAll.setAlpha(visDisableable > 0 ? 1f : 0.45f);
                }
                if (btnActiveRange != null)
                {
                    btnActiveRange.setText(activeRangeMode ? "连选 ✓" : "连选");
                    btnActiveRange.setTextColor(activeRangeMode ? activeInk : pal.label);
                    btnActiveRange.setBackground(activeRangeMode
                        ? LauncherUi.tapBg(this, pal.red, pal.red, 0, 99f)
                        : LauncherUi.tapBg(this, pal.inputBg, pal.separator, 0, 99f));
                }
                if (btnActiveBatchDisable != null)
                {
                    btnActiveBatchDisable.setText(selTotal > 0 ? ("停用已选 (" + selTotal + ")") : "停用已选");
                    btnActiveBatchDisable.setAlpha(selTotal > 0 ? 1f : 0.45f);
                }
            }
        }
    }

    private int findFilteredInactivePos(String norm)
    {
        if (norm == null || norm.isEmpty()) return -1;
        for (int i = 0; i < filteredInactiveList.size(); i++)
        {
            LauncherBackend.ModInspectItem m = filteredInactiveList.get(i);
            if (m != null && norm.equals(LauncherBackend.normalizePkgId(m.packageId))) return i;
        }
        return -1;
    }

    private int findFilteredActivePos(String norm)
    {
        if (norm == null || norm.isEmpty() || draftActiveOrder == null) return -1;
        for (int i = 0; i < filteredActiveSlots.size(); i++)
        {
            int slot = filteredActiveSlots.get(i).intValue();
            if (slot >= 0 && slot < draftActiveOrder.size()
                && norm.equals(LauncherBackend.normalizePkgId(draftActiveOrder.get(slot))))
            {
                return i;
            }
        }
        return -1;
    }

    private boolean applyInactiveRangeTo(int targetPos, String targetNorm, boolean showToast)
    {
        int anchorPos = findFilteredInactivePos(inactiveAnchorNorm);
        if (anchorPos < 0 || anchorPos == targetPos) return false;
        boolean targetChecked = selectedInactiveNorms.contains(inactiveAnchorNorm);
        int lo = Math.max(0, Math.min(anchorPos, targetPos));
        int hi = Math.min(filteredInactiveList.size() - 1, Math.max(anchorPos, targetPos));
        int touched = 0;
        for (int i = lo; i <= hi; i++)
        {
            LauncherBackend.ModInspectItem item = filteredInactiveList.get(i);
            if (item == null || isCoreOfficialMod(item)) continue;
            String n = LauncherBackend.normalizePkgId(item.packageId);
            if (n.isEmpty()) continue;
            if (targetChecked) selectedInactiveNorms.add(n);
            else selectedInactiveNorms.remove(n);
            touched++;
        }
        inactiveAnchorNorm = targetNorm;
        if (showToast && touched > 0)
        {
            toast("已区间" + (targetChecked ? "勾选 " : "取消 ") + touched + " 个模组");
        }
        return touched > 0;
    }

    private boolean applyActiveRangeTo(int targetPos, String targetNorm, boolean showToast)
    {
        if (draftActiveOrder == null) return false;
        int anchorPos = findFilteredActivePos(activeAnchorNorm);
        if (anchorPos < 0 || anchorPos == targetPos) return false;
        boolean targetChecked = selectedActiveNorms.contains(activeAnchorNorm);
        int lo = Math.max(0, Math.min(anchorPos, targetPos));
        int hi = Math.min(filteredActiveSlots.size() - 1, Math.max(anchorPos, targetPos));
        int touched = 0;
        for (int i = lo; i <= hi; i++)
        {
            int slot = filteredActiveSlots.get(i).intValue();
            if (slot < 0 || slot >= draftActiveOrder.size()) continue;
            String n = LauncherBackend.normalizePkgId(draftActiveOrder.get(slot));
            if (n.isEmpty() || "ludeon.rimworld".equals(n)) continue;
            if (targetChecked) selectedActiveNorms.add(n);
            else selectedActiveNorms.remove(n);
            touched++;
        }
        activeAnchorNorm = targetNorm;
        if (showToast && touched > 0)
        {
            toast("已区间" + (targetChecked ? "勾选 " : "取消 ") + touched + " 个模组");
        }
        return touched > 0;
    }

    private void handleInactiveMultiTap(int pos, String norm)
    {
        if (norm == null || norm.isEmpty())
        {
            toast("此模组缺少 packageId，无法加入排序");
            return;
        }
        if (inactiveRangeMode && applyInactiveRangeTo(pos, norm, true))
        {
            updateModBatchBannersUi();
            if (inactiveAdapter != null) inactiveAdapter.notifyDataSetChanged();
            return;
        }
        if (selectedInactiveNorms.contains(norm)) selectedInactiveNorms.remove(norm);
        else selectedInactiveNorms.add(norm);
        inactiveAnchorNorm = norm;
        updateModBatchBannersUi();
        if (inactiveAdapter != null) inactiveAdapter.notifyDataSetChanged();
    }

    private void handleActiveMultiTap(int pos, String norm)
    {
        if ("ludeon.rimworld".equals(norm))
        {
            toast("核心本体不可停用");
            return;
        }
        if (norm == null || norm.isEmpty()) return;
        if (activeRangeMode && applyActiveRangeTo(pos, norm, true))
        {
            updateModBatchBannersUi();
            if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
            return;
        }
        if (selectedActiveNorms.contains(norm)) selectedActiveNorms.remove(norm);
        else selectedActiveNorms.add(norm);
        activeAnchorNorm = norm;
        updateModBatchBannersUi();
        if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
    }

    private void toggleInactiveSelectAll()
    {
        List<String> visNorms = new ArrayList<String>();
        for (LauncherBackend.ModInspectItem m : filteredInactiveList)
        {
            if (m == null || isCoreOfficialMod(m)) continue;
            String n = LauncherBackend.normalizePkgId(m.packageId);
            if (!n.isEmpty()) visNorms.add(n);
        }
        if (visNorms.isEmpty())
        {
            toast("当前没有可勾选的未启用模组");
            return;
        }
        boolean allSelected = true;
        for (String n : visNorms)
        {
            if (!selectedInactiveNorms.contains(n)) { allSelected = false; break; }
        }
        if (allSelected)
        {
            selectedInactiveNorms.removeAll(visNorms);
        }
        else
        {
            selectedInactiveNorms.addAll(visNorms);
        }
        updateModBatchBannersUi();
        if (inactiveAdapter != null) inactiveAdapter.notifyDataSetChanged();
    }

    private void toggleActiveSelectAll()
    {
        if (draftActiveOrder == null) return;
        List<String> visNorms = new ArrayList<String>();
        for (Integer slotObj : filteredActiveSlots)
        {
            int slot = slotObj.intValue();
            if (slot < 0 || slot >= draftActiveOrder.size()) continue;
            String n = LauncherBackend.normalizePkgId(draftActiveOrder.get(slot));
            if (!n.isEmpty() && !"ludeon.rimworld".equals(n)) visNorms.add(n);
        }
        if (visNorms.isEmpty())
        {
            toast("当前筛选下没有可停用的模组");
            return;
        }
        boolean allSelected = true;
        for (String n : visNorms)
        {
            if (!selectedActiveNorms.contains(n)) { allSelected = false; break; }
        }
        if (allSelected)
        {
            selectedActiveNorms.removeAll(visNorms);
        }
        else
        {
            selectedActiveNorms.addAll(visNorms);
        }
        updateModBatchBannersUi();
        if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
    }

    private void batchEnableSelectedInactiveMods()
    {
        if (selectedInactiveNorms.isEmpty())
        {
            toast("请先点击勾选要启用的模组");
            return;
        }
        List<LauncherBackend.ModInspectItem> targets = new ArrayList<LauncherBackend.ModInspectItem>();
        if (modInspectCache != null)
        {
            for (LauncherBackend.ModInspectItem m : modInspectCache)
            {
                if (m == null || isCoreOfficialMod(m)) continue;
                String n = LauncherBackend.normalizePkgId(m.packageId);
                if (!n.isEmpty() && selectedInactiveNorms.contains(n))
                {
                    targets.add(m);
                }
            }
        }
        batchEnableModItems(targets, "已批量启用");
    }

    private void promptEnableAllFilteredInactiveMods()
    {
        final List<LauncherBackend.ModInspectItem> targets = new ArrayList<LauncherBackend.ModInspectItem>();
        int missingIdCount = 0;
        for (LauncherBackend.ModInspectItem m : filteredInactiveList)
        {
            if (m == null || isCoreOfficialMod(m)) continue;
            if (m.packageId == null || m.packageId.trim().isEmpty())
            {
                missingIdCount++;
                continue;
            }
            targets.add(m);
        }
        if (targets.isEmpty())
        {
            toast(missingIdCount > 0 ? "当前模组均缺少 packageId，无法加入排序" : "当前列表没有可启用的模组");
            return;
        }
        final boolean hasFilter = !inactiveSearchQuery.isEmpty();
        String title = hasFilter
            ? ("一键启用筛选结果（" + targets.size() + " 个）")
            : ("一键启用全部模组（" + targets.size() + " 个）");
        StringBuilder msg = new StringBuilder();
        msg.append("将把当前").append(hasFilter ? "筛选出的 " : "全部未启用的 ")
            .append(targets.size()).append(" 个模组追加到右侧已启用排序末尾，并自动触发依赖检查。");
        if (missingIdCount > 0)
        {
            msg.append("\n（另有 ").append(missingIdCount).append(" 个缺少 packageId 的模组将自动跳过）");
        }
        if (targets.size() >= 25)
        {
            msg.append("\n\n建议：一次性启用较多模组后，点击顶部「智能排序」整理前后依赖，确认无误再点「保存」写入 ModsConfig.xml。");
        }
        else
        {
            msg.append("\n\n修改仅保存在草稿中，确认无误后点击顶部「保存」生效。");
        }
        LauncherUi.showAppleDialog(this, title, msg.toString(), null, "全部启用", false, new Runnable()
        {
            @Override public void run()
            {
                batchEnableModItems(targets, hasFilter ? "已启用筛选模组" : "已一键启用");
            }
        }, "取消", null);
    }

    private void batchEnableModItems(List<LauncherBackend.ModInspectItem> items, String actionLabel)
    {
        ensureDraftOrderLoaded();
        if (draftActiveOrder == null || items == null || items.isEmpty())
        {
            toast("没有可启用的模组");
            return;
        }
        java.util.Set<String> activeNorms = new java.util.HashSet<String>();
        for (String id : draftActiveOrder)
        {
            String n = LauncherBackend.normalizePkgId(id);
            if (!n.isEmpty()) activeNorms.add(n);
        }
        int addedCount = 0;
        int skippedNoId = 0;
        String lastAddedNorm = null;
        for (LauncherBackend.ModInspectItem m : items)
        {
            if (m == null || isCoreOfficialMod(m)) continue;
            if (m.packageId == null || m.packageId.trim().isEmpty())
            {
                skippedNoId++;
                continue;
            }
            String idLower = m.packageId.trim().toLowerCase(Locale.US);
            String norm = LauncherBackend.normalizePkgId(idLower);
            if (norm.isEmpty() || activeNorms.contains(norm)) continue;
            draftActiveOrder.add(idLower);
            activeNorms.add(norm);
            addedCount++;
            lastAddedNorm = norm;
        }
        if (addedCount == 0)
        {
            toast(skippedNoId > 0 ? ("没有可新增启用的模组（" + skippedNoId + " 个缺少 packageId）") : "所选模组均已启用");
            return;
        }
        modOrderDirty = true;
        inactiveSelectMode = false;
        inactiveRangeMode = false;
        inactiveAnchorNorm = null;
        selectedInactiveNorms.clear();
        swipeBaseInactiveSnapshot.clear();
        recomputeModDiag();
        if (lastAddedNorm != null) flashRecentlyMoved(lastAddedNorm);
        String feedback = actionLabel + " " + addedCount + " 个模组（共 " + draftActiveOrder.size() + " 个，点「保存」生效）";
        if (skippedNoId > 0) feedback += "；跳过 " + skippedNoId + " 个缺 ID";
        toast(feedback);
        refreshModWorkspaceInPlace();
    }

    private void batchDisableSelectedActiveMods()
    {
        ensureDraftOrderLoaded();
        if (draftActiveOrder == null || selectedActiveNorms.isEmpty())
        {
            toast("请先点击勾选要停用的模组");
            return;
        }
        int matchCount = 0;
        for (String id : draftActiveOrder)
        {
            String n = LauncherBackend.normalizePkgId(id);
            if (!"ludeon.rimworld".equals(n) && selectedActiveNorms.contains(n)) matchCount++;
        }
        if (matchCount == 0)
        {
            toast("没有可停用的已选模组（核心本体不可停用）");
            return;
        }
        if (matchCount >= 20)
        {
            LauncherUi.showAppleDialog(this, "批量停用 " + matchCount + " 个模组？",
                "将从右侧已启用排序中移除选中的 " + matchCount + " 个模组（核心本体保持启用）。\n\n在点击顶部「保存」之前，仍可随时点「放弃更改」一键还原。",
                null, "确认停用", true, new Runnable()
                {
                    @Override public void run() { performBatchDisableSelectedActiveMods(); }
                }, "取消", null);
            return;
        }
        performBatchDisableSelectedActiveMods();
    }

    private void performBatchDisableSelectedActiveMods()
    {
        if (draftActiveOrder == null) return;
        List<String> kept = new ArrayList<String>(draftActiveOrder.size());
        int removedCount = 0;
        for (String id : draftActiveOrder)
        {
            String n = LauncherBackend.normalizePkgId(id);
            if (!"ludeon.rimworld".equals(n) && selectedActiveNorms.contains(n))
            {
                removedCount++;
                if (pickedUpModNorm != null && pickedUpModNorm.equals(n))
                {
                    pickedUpModNorm = null;
                    pickedUpSlotHint = -1;
                }
            }
            else
            {
                kept.add(id);
            }
        }
        if (removedCount == 0)
        {
            toast("没有可停用的已选模组");
            return;
        }
        draftActiveOrder = kept;
        modOrderDirty = true;
        activeSelectMode = false;
        activeRangeMode = false;
        activeAnchorNorm = null;
        selectedActiveNorms.clear();
        swipeBaseActiveSnapshot.clear();
        recomputeModDiag();
        toast("已停用 " + removedCount + " 个模组（可点「放弃更改」还原，点「保存」生效）");
        refreshModWorkspaceInPlace();
    }

    private void rebuildFilteredModLists()
    {
        filteredInactiveList.clear();
        filteredActiveSlots.clear();
        currentModLookupMap = modInspectCache != null
            ? LauncherBackend.buildModLookupMap(modInspectCache)
            : new java.util.HashMap<String, LauncherBackend.ModInspectItem>();

        if (draftActiveOrder == null) return;

        java.util.Set<String> activeNormSet = new java.util.HashSet<String>();
        for (String id : draftActiveOrder)
        {
            String n = LauncherBackend.normalizePkgId(id);
            if (!n.isEmpty()) activeNormSet.add(n);
        }

        if (modInspectCache != null)
        {
            String iq = inactiveSearchQuery.toLowerCase(Locale.US);
            for (LauncherBackend.ModInspectItem m : modInspectCache)
            {
                if (isCoreOfficialMod(m)) continue;
                String n = LauncherBackend.normalizePkgId(m.packageId);
                if (!n.isEmpty() && activeNormSet.contains(n)) continue;
                if (!iq.isEmpty())
                {
                    boolean hit = (m.name != null && m.name.toLowerCase(Locale.US).contains(iq))
                        || (m.packageId != null && m.packageId.toLowerCase(Locale.US).contains(iq))
                        || (m.author != null && m.author.toLowerCase(Locale.US).contains(iq))
                        || (m.folderName != null && m.folderName.toLowerCase(Locale.US).contains(iq));
                    if (!hit) continue;
                }
                filteredInactiveList.add(m);
            }
            java.util.Collections.sort(filteredInactiveList, new java.util.Comparator<LauncherBackend.ModInspectItem>()
            {
                @Override public int compare(LauncherBackend.ModInspectItem a, LauncherBackend.ModInspectItem b)
                {
                    int ra = officialDlcRank(a);
                    int rb = officialDlcRank(b);
                    if (ra != rb) return ra - rb;
                    String na = (a != null && a.name != null) ? a.name : "";
                    String nb = (b != null && b.name != null) ? b.name : "";
                    return na.compareToIgnoreCase(nb);
                }
            });
        }

        String aq = activeSearchQuery.toLowerCase(Locale.US);
        String aqStripped = aq.startsWith("#") ? aq.substring(1) : aq;
        for (int idx = 0; idx < draftActiveOrder.size(); idx++)
        {
            String rawId = draftActiveOrder.get(idx);
            String norm = LauncherBackend.normalizePkgId(rawId);
            LauncherBackend.ModInspectItem m = currentModLookupMap.get(norm);
            List<LauncherBackend.ModIssue> issues = lastModDiag != null ? lastModDiag.byPkg.get(norm) : null;
            boolean hasActionableIssue = false;
            if (issues != null)
            {
                for (LauncherBackend.ModIssue iss : issues)
                {
                    if (iss.severity >= 1) { hasActionableIssue = true; break; }
                }
            }

            if ("issues".equals(activeFilterMode) && !hasActionableIssue) continue;
            if ("dll".equals(activeFilterMode) && (m == null || m.dllCount <= 0)) continue;
            if (!aq.isEmpty())
            {
                String ordStr = String.valueOf(idx + 1);
                boolean hit = rawId.toLowerCase(Locale.US).contains(aq)
                    || (!aqStripped.isEmpty() && ordStr.equals(aqStripped))
                    || (m != null && ((m.name != null && m.name.toLowerCase(Locale.US).contains(aq))
                        || (m.author != null && m.author.toLowerCase(Locale.US).contains(aq))
                        || (m.folderName != null && m.folderName.toLowerCase(Locale.US).contains(aq))));
                if (!hit) continue;
            }
            filteredActiveSlots.add(idx);
        }
    }

    private void updateEmptyStatesUi()
    {
        if (tvInactiveEmpty != null)
        {
            if (filteredInactiveList.isEmpty())
            {
                if (modInspectCache == null)
                {
                    tvInactiveEmpty.setText("正在构建本地模组索引…\n首次升级扫描完成后将缓存瞬开");
                }
                else
                {
                    tvInactiveEmpty.setText(inactiveSearchQuery.isEmpty() ? "所有本地模组均已启用" : "无匹配的未启用模组\n清空搜索可查看全部");
                }
                tvInactiveEmpty.setVisibility(View.VISIBLE);
            }
            else
            {
                tvInactiveEmpty.setVisibility(View.GONE);
            }
        }
        if (tvActiveEmpty != null)
        {
            if (filteredActiveSlots.isEmpty())
            {
                tvActiveEmpty.setText("issues".equals(activeFilterMode)
                    ? "未检测到任何异常或冲突模组"
                    : "没有匹配的已启用模组\n可切换筛选或从左侧启用");
                tvActiveEmpty.setVisibility(View.VISIBLE);
            }
            else
            {
                tvActiveEmpty.setVisibility(View.GONE);
            }
        }
    }

    private void triggerAutoSortInPlace()
    {
        if (modInspectCache == null) { toast("模组索引尚未就绪，请稍候"); return; }
        pickedUpModNorm = null;
        clearModBatchSelections();
        LauncherBackend.AutoSortResult res = LauncherBackend.autoSortActiveOrder(this, draftActiveOrder, modInspectCache);
        lastAutoSortResult = res;
        draftActiveOrder = new ArrayList<String>(res.sortedIds);
        if (res.movedCount > 0 || res.removedDuplicates > 0) modOrderDirty = true;
        recomputeModDiag();
        if (res.movedCount == 0 && res.removedDuplicates == 0)
        {
            toast("已符合 RimArcho 全部强弱约束" + (res.communityEdgesUsed > 0 ? ("（核验社区规则 " + res.communityEdgesUsed + " 条）") : ""));
        }
        else
        {
            toast("RimArcho 排序完成：调整 " + res.movedCount + " 项"
                + (res.communityEdgesUsed > 0 ? (" · 社区规则 " + res.communityEdgesUsed + " 条") : "")
                + (res.removedDuplicates > 0 ? (" · 去重 " + res.removedDuplicates) : "")
                + "（点保存应用生效）");
        }
        if (activeTab == TAB_MODS && !showModToolsDrawer && modsWorkspaceBuilt) refreshModWorkspaceInPlace();
        else renderActiveTab();
    }

    private void saveModOrderInPlace()
    {
        if (draftActiveOrder == null || draftActiveOrder.isEmpty()) { toast("启用列表不能为空"); return; }
        if (LauncherBackend.saveActiveModOrderWithSnapshot(LauncherActivity.this, draftActiveOrder, "排序调整"))
        {
            modOrderDirty = false;
            pickedUpModNorm = null;
            clearModBatchSelections();
            if (modInspectCache != null) LauncherBackend.overlayLiveActiveOrder(LauncherActivity.this, modInspectCache);
            refreshStatsAsync();
            recomputeModDiag();
            toast("已保存排序（已自动备份恢复快照）");
            if (activeTab == TAB_MODS && !showModToolsDrawer && modsWorkspaceBuilt) refreshModWorkspaceInPlace();
            else renderActiveTab();
        }
        else
        {
            toast("写入 ModsConfig.xml 失败");
        }
    }

    private void openModSources()
    {
        openModSources(null,null,false,null);
    }

    private String sourceReturn, refreshDetail;
    void openModSources(LauncherBackend.ModInspectItem mod,List<ModWorkshop.Target> targets,
        boolean missing,JSONObject binding)
    {
        Intent page = new Intent(this, ModSourceActivity.class);
        page.putExtra("proxy", getEffectiveWorkshopProxy());
        sourceReturn=mod==null ? null : mod.absPath;
        if (targets!=null) {
            ArrayList<String> ids=new ArrayList<>(),labels=new ArrayList<>();
            for (ModWorkshop.Target t:targets) { ids.add(t.pkg); labels.add(t.label()); }
            page.putStringArrayListExtra("packages",ids).putStringArrayListExtra("labels",labels);
            page.putExtra("missing",missing);
            if (!missing && binding!=null) {
                page.putExtra("folder",new File(mod.absPath).getName());
                if ("source".equals(binding.optString("kind"))) {
                    page.putExtra("catalog",binding.optString("listId"));
                    page.putExtra("entry",binding.optString("name"));
                }
            }
        }
        startActivityForResult(page, REQ_MOD_SOURCE);
    }

    private void renderModToolsDrawerSection(LauncherBackend.GameVersionInfo activeVer, SimpleDateFormat sdf)
    {
        LinearLayout leftCard = LauncherUi.groupCard(this, pal);
        LinearLayout importActs = LauncherUi.row(this);
        importActs.addView(LauncherUi.primaryButton(this,pal,"导模组",v->showModImport()));
        importActs.addView(LauncherUi.hGap(this, 6));
        importActs.addView(LauncherUi.tintedButton(this, pal, "导排序", new View.OnClickListener()
        {
            @Override public void onClick(View v) { pickModlistFile(); }
        }));
        importActs.addView(LauncherUi.hGap(this, 6));
        importActs.addView(LauncherUi.neutralButton(this, pal, "存方案", new View.OnClickListener()
        {
            @Override public void onClick(View v) { promptSaveModpack(); }
        }));
        importActs.addView(LauncherUi.hGap(this, 6));
        importActs.addView(LauncherUi.tintedButton(this, pal, "导出 .rml", new View.OnClickListener()
        {
            @Override public void onClick(View v) { promptExportRml(draftActiveOrder, null); }
        }));
        leftCard.addView(cardHeader("01 // MODPACKS & IMPORT", "导入与排序方案", importActs));
        leftCard.addView(LauncherUi.fullDivider(this, pal));
        LinearLayout sources = LauncherUi.settingRow(this,pal,"外部模组源","导入列表，安装和更新 Git / ZIP 模组",
            LauncherUi.tintedButton(this,pal,"打开",v -> openModSources()));
        sources.setOnClickListener(v -> openModSources());
        leftCard.addView(sources);
        leftCard.addView(LauncherUi.fullDivider(this, pal));

        List<LauncherBackend.ModpackInfo> packs = LauncherBackend.listModpacks(this);
        final String curBound = activeVer != null ? activeVer.boundModpack : "";
        final String curVerId = activeVer != null ? activeVer.id : "";
        if (packs.isEmpty())
        {
            leftCard.addView(LauncherUi.settingRow(this, pal, "暂无保存方案", "支持导入/导出 .xml 与 .rml 排序文件", null));
        }
        else
        {
            for (int i = 0; i < packs.size(); i++)
            {
                final LauncherBackend.ModpackInfo pack = packs.get(i);
                if (i > 0) leftCard.addView(LauncherUi.insetDivider(this, pal));
                boolean isBound = !curBound.isEmpty() && pack.name.equals(curBound);
                LinearLayout actions = LauncherUi.row(this);
                if (pack.isRml)
                {
                    actions.addView(LauncherUi.tag(this, "RML", pal.inputBg, pal.secondary));
                    actions.addView(LauncherUi.hGap(this, 6));
                }
                if (isBound) { actions.addView(LauncherUi.goldTag(this, pal, "当前")); actions.addView(LauncherUi.hGap(this, 6)); }
                actions.addView(LauncherUi.tintedButton(this, pal, "启用", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        LauncherBackend.createOrderSnapshot(LauncherActivity.this, "切换方案前");
                        if (LauncherBackend.applyModpack(LauncherActivity.this, pack))
                        {
                            if (!curVerId.isEmpty()) LauncherBackend.bindModpackToVersion(LauncherActivity.this, curVerId, pack.name);
                            draftActiveOrder = null;
                            modOrderDirty = false;
                            pickedUpModNorm = null;
                            recentlyMovedModNorm = null;
                            clearModBatchSelections();
                            if (modInspectCache != null) LauncherBackend.overlayLiveActiveOrder(LauncherActivity.this, modInspectCache);
                            toast("已启用「" + pack.name + "」");
                            refreshStatsAsync();
                            renderActiveTab();
                        }
                    }
                }));
                actions.addView(LauncherUi.hGap(this, 6));
                actions.addView(LauncherUi.neutralButton(this, pal, "导RML", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        List<String> packIds = LauncherBackend.readActiveModIds(pack.file);
                        promptExportRml(packIds, pack.name);
                    }
                }));
                actions.addView(LauncherUi.hGap(this, 6));
                actions.addView(LauncherUi.destructiveButton(this, pal, "删", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        LauncherUi.showAppleDialog(LauncherActivity.this, "删除方案", "仅移除方案记录，不删模组。", null, "删除", true, new Runnable()
                        {
                            @Override public void run() { pack.file.delete(); renderActiveTab(); }
                        }, "取消", null);
                    }
                }));
                String packSub = pack.modCount + " 个模组 · " + sdf.format(new Date(pack.lastModified)) + (pack.isRml ? " · 游戏 ModLists" : "");
                leftCard.addView(LauncherUi.settingRow(this, pal, pack.name, packSub, actions));
            }
        }

        LinearLayout rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout prepCard = LauncherUi.glassCard(this, pal, 20f, 16f);
        LinearLayout pkTop = LauncherUi.row(this);
        pkTop.addView(LauncherUi.kicker(this, pal, "02 // PRECOMPILE & VERIFY"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView verJumpPill = LauncherUi.goldTag(this, pal, (activeVer != null ? activeVer.name : shortVersion(stats.gameVersion)) + " ›");
        verJumpPill.setClickable(true);
        verJumpPill.setOnClickListener(v -> openPage(TAB_VER, "versions"));
        LauncherUi.attachPressMotion(verJumpPill);
        pkTop.addView(verJumpPill);
        prepCard.addView(pkTop);

        TextView prepTitle = LauncherUi.text(this, "离线预编译与体检", 17.5f, pal.label, true);
        prepTitle.setPadding(0, LauncherUi.dp(this, 6), 0, LauncherUi.dp(this, 4));
        prepCard.addView(prepTitle);

        long shaderTotal = stats.shaderCacheBytes + stats.vkPipelineBytes;
        String statusStr = !lastModStatusSummary.isEmpty() ? lastModStatusSummary : ("本地 " + stats.installedModCount + " 个 · 已启用 " + stats.activeModCount + " · 着色器 " + LauncherBackend.formatBytes(shaderTotal));
        TextView prepSub = LauncherUi.text(this, statusStr, 12.5f, pal.secondary, false);
        prepSub.setPadding(0, 0, 0, LauncherUi.dp(this, 12));
        prepCard.addView(prepSub);
        String bundled=LauncherBackend.bundledTPS(this), installed=LauncherBackend.installedTPS(this);
        String loaded=LauncherBackend.readUtf8(new File(LauncherBackend.extDir(this),"launcher/tps-loaded.txt")).trim();
        String action=bundled.equals(installed)?"重装":"安装";
        prepCard.addView(LauncherUi.settingRow(this,pal,"TPS+ · 内置 "+bundled,
            "默认目录 "+installed+" · 上次加载 "+(loaded.isEmpty()?"暂无记录":loaded),
            LauncherUi.neutralButton(this,pal,action,v->LauncherUi.showAppleDialog(this,"独立模组 TPS+ "+bundled,
                "只替换默认目录中的 TPS+，旧文件会备份。是否启用由你决定。请勿与 RimTurbo 或 MP+ 同开。",
                null,action,false,()->{
                    if (LauncherTaskManager.hasExclusiveGameCoreTask()) {toast("请等待当前任务完成");return;}
                    statsWorker.execute(()->{
                        try {
                            LauncherBackend.updateTPS(this);
                            uiHandler.post(()->{ toast("TPS+ 已安装，重新启动游戏后加载");invalidateAndRefreshModsAfterImport(false); });
                        } catch (Exception e) {uiHandler.post(()->toast(e.getMessage()));}
                    });
                },"取消",null))));
        prepCard.addView(LauncherUi.vGap(this,8));

        LinearLayout pRow1 = LauncherUi.row(this);
        pRow1.addView(LauncherUi.goldButton(this, pal, "编译已启用", new View.OnClickListener()
        {
            @Override public void onClick(View v) { startOfflineModPrepTask("active", false); }
        }));
        pRow1.addView(LauncherUi.hGap(this, 8));
        pRow1.addView(LauncherUi.tintedButton(this, pal, "全部预编译", new View.OnClickListener()
        {
            @Override public void onClick(View v) { startOfflineModPrepTask("all", false); }
        }));
        pRow1.addView(LauncherUi.hGap(this, 8));
        pRow1.addView(LauncherUi.tintedButton(this, pal, "模组预检", new View.OnClickListener()
        {
            @Override public void onClick(View v) { startPrecheckTask(); }
        }));
        prepCard.addView(pRow1);
        prepCard.addView(LauncherUi.vGap(this, 8));

        LinearLayout pRow2 = LauncherUi.row(this);
        pRow2.addView(LauncherUi.neutralButton(this, pal, "重复检测", new View.OnClickListener()
        {
            @Override public void onClick(View v) { startDuplicateScanTask(); }
        }));
        pRow2.addView(LauncherUi.hGap(this, 8));
        pRow2.addView(LauncherUi.neutralButton(this, pal, "工坊下载 ›", new View.OnClickListener()
        {
            @Override public void onClick(View v) { openPage(TAB_WORKSHOP, "discover"); }
        }));
        pRow2.addView(LauncherUi.hGap(this, 8));
        pRow2.addView(LauncherUi.neutralButton(this, pal, "重建已启用", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                LauncherUi.showAppleDialog(LauncherActivity.this, "重建预编译缓存", "重新编译所有启用模组程序集？", null, "重建", false, new Runnable()
                {
                    @Override public void run() { startOfflineModPrepTask("active", true); }
                }, "取消", null);
            }
        }));
        prepCard.addView(pRow2);
        rightCol.addView(prepCard);
        rightCol.addView(LauncherUi.vGap(this, 14));

        LinearLayout rulesCard = LauncherUi.groupCard(this, pal);
        RimArchoRules.RulesBundle rulesBundle = RimArchoRules.get(this);
        String rulesSub = "社区规则 " + rulesBundle.communityPkgCount + " 项 · 日志语料库 "
            + (rulesBundle.observedHarmlessCount + rulesBundle.observedHarmfulCount) + " 条"
            + (rulesBundle.communityFromUserCache ? "（已联网更新）" : "（内置最新）");
        rulesCard.addView(LauncherUi.settingRow(this, pal, "RimArcho 智能排序规则库", rulesSub,
            LauncherUi.neutralButton(this, pal, "更新规则", new View.OnClickListener()
            {
                @Override public void onClick(View v) { startUpdateRulesTask(); }
            })));
        rightCol.addView(rulesCard);

        LinearLayout topRow = twoColRow(leftCard, 1.06f, rightCol, 0.94f, 14f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = LauncherUi.dp(this, 14);
        contentContainer.addView(topRow, tlp);

        if (hasScannedDups && !lastDupScan.isEmpty())
        {
            long redundantBytes = 0L;
            int redundantCount = 0;
            for (LauncherBackend.DuplicateGroup g : lastDupScan)
            {
                for (LauncherBackend.DuplicateCopy cp : g.copies)
                {
                    if (!cp.keepRecommended) { redundantCount++; redundantBytes += cp.sizeBytes; }
                }
            }
            LinearLayout dupCard = LauncherUi.groupCard(this, pal);
            final int rc = redundantCount;
            final long rb = redundantBytes;
            dupCard.addView(cardHeader("DUPLICATES", "检出 " + lastDupScan.size() + " 组重复模组（可释放 " + LauncherBackend.formatBytes(redundantBytes) + "）",
                LauncherUi.destructiveButton(this, pal, "一键清理冗余", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { confirmCleanAllDuplicates(rc, rb); }
                })));
            dupCard.addView(LauncherUi.fullDivider(this, pal));
            int maxGroups = Math.min(25, lastDupScan.size());
            for (int gi = 0; gi < maxGroups; gi++)
            {
                final LauncherBackend.DuplicateGroup g = lastDupScan.get(gi);
                if (gi > 0) dupCard.addView(LauncherUi.insetDivider(this, pal));
                LinearLayout gHead = LauncherUi.row(this);
                gHead.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 8), LauncherUi.dp(this, 16), LauncherUi.dp(this, 2));
                gHead.addView(LauncherUi.text(this, g.displayName, 13.5f, pal.label, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                gHead.addView(LauncherUi.tag(this, g.copies.size() + " 份", pal.orangeTint, pal.orange));
                dupCard.addView(gHead);
                for (int ci = 0; ci < g.copies.size(); ci++)
                {
                    final LauncherBackend.DuplicateCopy cp = g.copies.get(ci);
                    LinearLayout cRight = LauncherUi.row(this);
                    if (cp.keepRecommended) { cRight.addView(LauncherUi.goldTag(this, pal, "建议保留")); cRight.addView(LauncherUi.hGap(this, 8)); }
                    cRight.addView(LauncherUi.destructiveButton(this, pal, "删除", new View.OnClickListener()
                    {
                        @Override public void onClick(View v)
                        {
                            LauncherUi.showAppleDialog(LauncherActivity.this, "删除重复副本", "永久删除「" + cp.folderName + "」？", null, "删除", true, new Runnable()
                            {
                                @Override public void run()
                                {
                                    LauncherBackend.deleteRecursive(cp.dir);
                                    g.copies.remove(cp);
                                    if (g.copies.size() < 2) lastDupScan.remove(g);
                                    else
                                    {
                                        boolean anyKeep = false;
                                        for (LauncherBackend.DuplicateCopy x : g.copies) if (x.keepRecommended) anyKeep = true;
                                        if (!anyKeep) g.copies.get(0).keepRecommended = true;
                                    }
                                    toast("已删除 " + cp.folderName);
                                    refreshStatsAsync();
                                    renderActiveTab();
                                }
                            }, "取消", null);
                        }
                    }));
                    dupCard.addView(LauncherUi.settingRow(this, pal, cp.folderName,
                        LauncherBackend.formatBytes(cp.sizeBytes) + " · " + sdf.format(new Date(cp.lastModified)) + (cp.has17 ? " · 1.7" : " · 旧版"), cRight));
                }
            }
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.bottomMargin = LauncherUi.dp(this, 14);
            contentContainer.addView(dupCard, dlp);
        }
    }

    private int pickedUpSlotHint = -1;

    private int findPickedUpSlotIndex()
    {
        if (draftActiveOrder == null || pickedUpModNorm == null) return -1;
        if (pickedUpSlotHint >= 0 && pickedUpSlotHint < draftActiveOrder.size())
        {
            if (pickedUpModNorm.equals(LauncherBackend.normalizePkgId(draftActiveOrder.get(pickedUpSlotHint))))
            {
                return pickedUpSlotHint;
            }
        }
        for (int i = 0; i < draftActiveOrder.size(); i++)
        {
            if (pickedUpModNorm.equals(LauncherBackend.normalizePkgId(draftActiveOrder.get(i))))
            {
                pickedUpSlotHint = i;
                return i;
            }
        }
        return -1;
    }

    private int findSlotRightAfterOfficialDlcs()
    {
        if (draftActiveOrder == null || draftActiveOrder.isEmpty()) return 0;
        int lastOfficial = -1;
        for (int i = 0; i < draftActiveOrder.size(); i++)
        {
            String n = LauncherBackend.normalizePkgId(draftActiveOrder.get(i));
            if (n.startsWith("ludeon.rimworld")) lastOfficial = i;
        }
        return lastOfficial >= 0 ? (lastOfficial + 1) : Math.min(1, draftActiveOrder.size());
    }

    private void enterPickUpMode(int slotIdx)
    {
        if (draftActiveOrder == null || slotIdx < 0 || slotIdx >= draftActiveOrder.size()) return;
        activeSelectMode = false;
        selectedActiveNorms.clear();
        String norm = LauncherBackend.normalizePkgId(draftActiveOrder.get(slotIdx));
        if (pickedUpModNorm != null && pickedUpModNorm.equals(norm) && pickedUpSlotHint == slotIdx)
        {
            pickedUpModNorm = null;
            pickedUpSlotHint = -1;
        }
        else
        {
            pickedUpModNorm = norm;
            pickedUpSlotHint = slotIdx;
        }
        refreshModWorkspaceInPlace();
    }

    private void placePickedUpRelativeTo(int anchorSlotIdx, boolean placeAfter)
    {
        int fromIdx = findPickedUpSlotIndex();
        if (fromIdx < 0 || draftActiveOrder == null)
        {
            pickedUpModNorm = null;
            pickedUpSlotHint = -1;
            refreshModWorkspaceInPlace();
            return;
        }
        int insertGap = placeAfter ? (anchorSlotIdx + 1) : anchorSlotIdx;
        int destIdx = (insertGap > fromIdx) ? (insertGap - 1) : insertGap;
        destIdx = Math.max(0, Math.min(draftActiveOrder.size() - 1, destIdx));
        String movedNorm = pickedUpModNorm;
        pickedUpModNorm = null;
        pickedUpSlotHint = -1;
        if (destIdx == fromIdx)
        {
            toast("位置未改变");
            refreshModWorkspaceInPlace();
            return;
        }
        moveDraftSlotInPlace(fromIdx, destIdx, movedNorm, false);
        LauncherBackend.ModInspectItem pm = currentModLookupMap.get(movedNorm);
        String pName = (pm != null && pm.name != null && !pm.name.isEmpty()) ? pm.name : movedNorm;
        toast("已将「" + pName + "」移至 #" + (destIdx + 1));
    }

    private void movePickedUpToGap(int insertGap, boolean scrollIntoView)
    {
        int fromIdx = findPickedUpSlotIndex();
        if (fromIdx < 0 || draftActiveOrder == null)
        {
            pickedUpModNorm = null;
            pickedUpSlotHint = -1;
            refreshModWorkspaceInPlace();
            return;
        }
        int gap = Math.max(0, Math.min(draftActiveOrder.size(), insertGap));
        int destIdx = (gap > fromIdx) ? (gap - 1) : gap;
        destIdx = Math.max(0, Math.min(draftActiveOrder.size() - 1, destIdx));
        String movedNorm = pickedUpModNorm;
        pickedUpModNorm = null;
        pickedUpSlotHint = -1;
        moveDraftSlotInPlace(fromIdx, destIdx, movedNorm, scrollIntoView);
    }

    private void promptPickedUpExactSlot()
    {
        final int fromIdx = findPickedUpSlotIndex();
        if (fromIdx < 0 || draftActiveOrder == null) return;
        final EditText et = LauncherUi.input(this, pal, "输入 1 ~ " + draftActiveOrder.size(), String.valueOf(fromIdx + 1), false);
        LauncherUi.showAppleDialog(this, "移动到指定序号", "当前位于 #" + (fromIdx + 1) + "，目标范围 1~" + draftActiveOrder.size() + "：",
            et, "移动", false, new Runnable()
            {
                @Override public void run()
                {
                    try
                    {
                        int target1Based = Integer.parseInt(et.getText().toString().trim());
                        int destIdx = Math.max(0, Math.min(draftActiveOrder.size() - 1, target1Based - 1));
                        String movedNorm = pickedUpModNorm;
                        pickedUpModNorm = null;
                        pickedUpSlotHint = -1;
                        moveDraftSlotInPlace(fromIdx, destIdx, movedNorm, true);
                    }
                    catch (NumberFormatException e) { toast("请输入有效数字"); }
                }
            }, "取消", null);
    }

    private void moveDraftSlotInPlace(int fromIdx, int toIdx, String normHint, boolean scrollIntoView)
    {
        if (draftActiveOrder == null || fromIdx < 0 || fromIdx >= draftActiveOrder.size()) return;
        int clamped = Math.max(0, Math.min(draftActiveOrder.size() - 1, toIdx));
        if (clamped == fromIdx) return;
        String item = draftActiveOrder.remove(fromIdx);
        draftActiveOrder.add(clamped, item);
        modOrderDirty = true;
        recomputeModDiag();
        flashRecentlyMoved(normHint != null ? normHint : LauncherBackend.normalizePkgId(item));
        if (activeTab == TAB_MODS && !showModToolsDrawer && modsWorkspaceBuilt)
        {
            refreshModWorkspaceInPlace();
            if (scrollIntoView && activeListView != null)
            {
                int visPos = filteredActiveSlots.indexOf(clamped);
                if (visPos >= 0) activeListView.setSelection(Math.max(0, visPos - 2));
            }
        }
        else
        {
            renderActiveTab();
        }
    }

    private void flashRecentlyMoved(String norm)
    {
        recentlyMovedModNorm = norm;
        uiHandler.removeCallbacks(clearRecentMoveRunnable);
        if (norm != null && !norm.isEmpty())
        {
            uiHandler.postDelayed(clearRecentMoveRunnable, 1250L);
        }
    }

    private LinearLayout createGripHandle()
    {
        LinearLayout grip = new LinearLayout(this);
        grip.setTag("drag_handle");
        grip.setOrientation(LinearLayout.VERTICAL);
        grip.setGravity(Gravity.CENTER);
        grip.setBackground(LauncherUi.tapBg(this, pal.inputBg, pal.separator, pal.cardBorder, 9f));
        grip.setMinimumWidth(LauncherUi.dp(this, 44));
        grip.setMinimumHeight(LauncherUi.dp(this, 32));
        grip.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 7), LauncherUi.dp(this, 10), LauncherUi.dp(this, 7));
        grip.setClickable(true);
        grip.setFocusable(true);
        grip.setContentDescription("按住拖动调整顺序或点击拎起");
        for (int b = 0; b < 3; b++)
        {
            View line = new View(this);
            line.setBackground(LauncherUi.roundRect(this, pal.secondary, 0, 1.5f));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LauncherUi.dp(this, 16), LauncherUi.dp(this, 2));
            if (b > 0) lp.topMargin = LauncherUi.dp(this, 3.2f);
            grip.addView(line, lp);
        }
        return grip;
    }

    private final class InactiveModAdapter extends BaseAdapter
    {
        @Override public int getCount() { return filteredInactiveList.size(); }
        @Override public Object getItem(int position) { return filteredInactiveList.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent)
        {
            final InactiveVH vh;
            if (convertView == null)
            {
                final boolean compactRow = isPhonePortrait();
                LinearLayout row = LauncherUi.row(LauncherActivity.this);
                row.setBackground(LauncherUi.tapBg(LauncherActivity.this, 0x00000000, pal.rowPressed, 0, 0f));
                row.setMinimumHeight(LauncherUi.dp(LauncherActivity.this, compactRow ? 46 : 50));
                row.setPadding(LauncherUi.dp(LauncherActivity.this, compactRow ? 8 : 10), LauncherUi.dp(LauncherActivity.this, compactRow ? 6 : 7),
                    LauncherUi.dp(LauncherActivity.this, compactRow ? 8 : 12), LauncherUi.dp(LauncherActivity.this, compactRow ? 6 : 7));

                FrameLayout thumbBox = new FrameLayout(LauncherActivity.this);
                thumbBox.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.inputBg, pal.cardBorder, 7f));
                thumbBox.setClipToOutline(true);
                TextView fb = LauncherUi.text(LauncherActivity.this, "M", 12f, pal.secondary, true);
                fb.setGravity(Gravity.CENTER);
                thumbBox.addView(fb, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                ImageView iv = new ImageView(LauncherActivity.this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumbBox.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                row.addView(thumbBox, new LinearLayout.LayoutParams(LauncherUi.dp(LauncherActivity.this, compactRow ? 34 : 44), LauncherUi.dp(LauncherActivity.this, compactRow ? 24 : 28)));
                row.addView(LauncherUi.hGap(LauncherActivity.this, compactRow ? 7 : 9));

                LinearLayout info = new LinearLayout(LauncherActivity.this);
                info.setOrientation(LinearLayout.VERTICAL);
                TextView nm = LauncherUi.text(LauncherActivity.this, "", compactRow ? 13f : 13.5f, pal.label, true);
                nm.setSingleLine(true);
                nm.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(nm);
                TextView sub = LauncherUi.text(LauncherActivity.this, "", 11f, pal.secondary, false);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setPadding(0, LauncherUi.dp(LauncherActivity.this, 1.5f), 0, 0);
                info.addView(sub);
                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(LauncherUi.hGap(LauncherActivity.this, compactRow ? 6 : 8));

                vh = new InactiveVH();
                vh.row = row;
                vh.fb = fb;
                vh.iv = iv;
                vh.nm = nm;
                vh.sub = sub;
                vh.btnEnable = LauncherUi.tintedButton(LauncherActivity.this, pal, compactRow ? "启用" : "+ 启用", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        LauncherBackend.ModInspectItem m = vh.boundItem;
                        if (m == null || m.packageId == null || m.packageId.trim().isEmpty())
                        {
                            toast("此模组缺少 packageId，无法加入排序");
                            return;
                        }
                        String idLower = m.packageId.trim().toLowerCase(Locale.US);
                        draftActiveOrder.add(idLower);
                        modOrderDirty = true;
                        recomputeModDiag();
                        flashRecentlyMoved(LauncherBackend.normalizePkgId(idLower));
                        toast("已启用「" + m.name + "」→ #" + draftActiveOrder.size());
                        refreshModWorkspaceInPlace();
                    }
                });
                vh.btnEnable.setPadding(LauncherUi.dp(LauncherActivity.this, compactRow ? 9 : 11), LauncherUi.dp(LauncherActivity.this, compactRow ? 5 : 5.5f),
                    LauncherUi.dp(LauncherActivity.this, compactRow ? 9 : 11), LauncherUi.dp(LauncherActivity.this, compactRow ? 5 : 5.5f));
                vh.btnEnable.setTextSize(12f);
                row.addView(vh.btnEnable);

                vh.checkBadge = LauncherUi.text(LauncherActivity.this, "", 12.5f, pal.goldInk, true);
                vh.checkBadge.setTag("select_handle");
                vh.checkBadge.setGravity(Gravity.CENTER);
                vh.checkBadge.setVisibility(View.GONE);
                row.addView(vh.checkBadge, new LinearLayout.LayoutParams(
                    LauncherUi.dp(LauncherActivity.this, 24), LauncherUi.dp(LauncherActivity.this, 24)));

                row.setClickable(true);
                row.setFocusable(true);
                row.setOnClickListener(new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        LauncherBackend.ModInspectItem m = vh.boundItem;
                        if (m == null) return;
                        if (inactiveSelectMode)
                        {
                            handleInactiveMultiTap(vh.boundPos, LauncherBackend.normalizePkgId(m.packageId));
                            return;
                        }
                        showModDetailDialog(m);
                    }
                });
                row.setOnLongClickListener(new View.OnLongClickListener()
                {
                    @Override public boolean onLongClick(View v)
                    {
                        if (vh.boundItem == null) return false;
                        String n = LauncherBackend.normalizePkgId(vh.boundItem.packageId);
                        if (n.isEmpty())
                        {
                            toast("此模组缺少 packageId，无法多选启用");
                            return true;
                        }
                        if (!inactiveSelectMode)
                        {
                            inactiveSelectMode = true;
                            selectedInactiveNorms.add(n);
                            inactiveAnchorNorm = n;
                            refreshModWorkspaceInPlace();
                            return true;
                        }
                        if (applyInactiveRangeTo(vh.boundPos, n, true))
                        {
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                            updateModBatchBannersUi();
                            notifyDataSetChanged();
                        }
                        else
                        {
                            selectedInactiveNorms.add(n);
                            inactiveAnchorNorm = n;
                            toast("已设连选起点，长按另一项即可像电脑 Shift 区间全选");
                            updateModBatchBannersUi();
                            notifyDataSetChanged();
                        }
                        return true;
                    }
                });
                row.setTag(vh);
                convertView = row;
            }
            else
            {
                vh = (InactiveVH) convertView.getTag();
            }

            LauncherBackend.ModInspectItem m = filteredInactiveList.get(position);
            vh.boundItem = m;
            vh.boundPos = position;
            String norm = LauncherBackend.normalizePkgId(m.packageId);
            boolean canSelect = !norm.isEmpty();
            boolean isSelected = inactiveSelectMode && canSelect && selectedInactiveNorms.contains(norm);
            boolean isAnchor = inactiveSelectMode && inactiveRangeMode && canSelect && norm.equals(inactiveAnchorNorm);
            if (isAnchor)
            {
                vh.row.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.accentTint, pal.accent, 0f));
            }
            else if (isSelected)
            {
                vh.row.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.accentTint, 0, 0f));
            }
            else
            {
                vh.row.setBackground(LauncherUi.tapBg(LauncherActivity.this, 0x00000000, pal.rowPressed, 0, 0f));
            }
            vh.btnEnable.setVisibility(inactiveSelectMode ? View.GONE : View.VISIBLE);
            vh.checkBadge.setVisibility(inactiveSelectMode ? View.VISIBLE : View.GONE);
            if (inactiveSelectMode)
            {
                styleModCheckBadge(vh.checkBadge, isSelected, false);
                vh.checkBadge.setAlpha(canSelect ? 1f : 0.35f);
            }
            vh.nm.setText(m.name != null ? m.name : m.folderName);
            boolean sup17 = m.isOfficial || LauncherBackend.modSupports17(m);
            boolean needPrep = m.active && !m.isOfficial && m.dllCount > 0 && !m.preppedV16;
            String subTxt = (!m.packageId.isEmpty() ? m.packageId : m.folderName)
                + (m.isOfficial ? " · 官方 DLC" : "")
                + (sup17 ? "" : " · 旧版")
                + (needPrep ? " · 待预编译" : "");
            vh.sub.setText(subTxt);
            vh.sub.setTextColor(m.isOfficial ? pal.accent : ((needPrep || !sup17) ? pal.orange : pal.secondary));

            String mono = (m.name != null && !m.name.isEmpty()) ? m.name.substring(0, 1).toUpperCase(Locale.US) : "M";
            vh.fb.setText(mono);
            bindModThumbnail(vh.iv, vh.fb, new File(m.absPath));
            return convertView;
        }
    }

    private static final class InactiveVH
    {
        LinearLayout row;
        TextView fb, nm, sub, btnEnable, checkBadge;
        ImageView iv;
        int boundPos;
        LauncherBackend.ModInspectItem boundItem;
    }

    private final class ActiveModAdapter extends BaseAdapter
    {
        @Override public int getCount() { return filteredActiveSlots.size(); }
        @Override public Object getItem(int position) { return filteredActiveSlots.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent)
        {
            final ActiveVH vh;
            if (convertView == null)
            {
                final boolean compactRow = isPhonePortrait();
                LinearLayout row = LauncherUi.row(LauncherActivity.this);
                row.setMinimumHeight(LauncherUi.dp(LauncherActivity.this, compactRow ? 46 : 52));
                row.setPadding(LauncherUi.dp(LauncherActivity.this, compactRow ? 7 : 10), LauncherUi.dp(LauncherActivity.this, compactRow ? 6 : 7),
                    LauncherUi.dp(LauncherActivity.this, compactRow ? 7 : 10), LauncherUi.dp(LauncherActivity.this, compactRow ? 6 : 7));

                View strip = new View(LauncherActivity.this);
                row.addView(strip, new LinearLayout.LayoutParams(LauncherUi.dp(LauncherActivity.this, compactRow ? 2.5f : 3f), LauncherUi.dp(LauncherActivity.this, compactRow ? 28 : 30)));
                row.addView(LauncherUi.hGap(LauncherActivity.this, compactRow ? 4 : 7));

                TextView ord = LauncherUi.text(LauncherActivity.this, "#001", compactRow ? 10.5f : 11f, pal.label, true);
                ord.setTypeface(LauncherUi.FONT_MONO);
                ord.setGravity(Gravity.CENTER);
                ord.setMinWidth(LauncherUi.dp(LauncherActivity.this, compactRow ? 36 : 44));
                ord.setPadding(LauncherUi.dp(LauncherActivity.this, compactRow ? 4 : 6), LauncherUi.dp(LauncherActivity.this, compactRow ? 4 : 5),
                    LauncherUi.dp(LauncherActivity.this, compactRow ? 4 : 6), LauncherUi.dp(LauncherActivity.this, compactRow ? 4 : 5));
                ord.setClickable(true);
                ord.setFocusable(true);
                LauncherUi.attachPressMotion(ord);
                row.addView(ord);
                row.addView(LauncherUi.hGap(LauncherActivity.this, compactRow ? 5 : 7));

                FrameLayout thumbBox = new FrameLayout(LauncherActivity.this);
                thumbBox.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.inputBg, pal.cardBorder, 7f));
                thumbBox.setClipToOutline(true);
                TextView fb = LauncherUi.text(LauncherActivity.this, "M", 12f, pal.secondary, true);
                fb.setGravity(Gravity.CENTER);
                thumbBox.addView(fb, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                ImageView iv = new ImageView(LauncherActivity.this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumbBox.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                row.addView(thumbBox, new LinearLayout.LayoutParams(LauncherUi.dp(LauncherActivity.this, compactRow ? 30 : 42), LauncherUi.dp(LauncherActivity.this, compactRow ? 22 : 26)));
                row.addView(LauncherUi.hGap(LauncherActivity.this, compactRow ? 6 : 8));

                LinearLayout info = new LinearLayout(LauncherActivity.this);
                info.setOrientation(LinearLayout.VERTICAL);
                TextView nm = LauncherUi.text(LauncherActivity.this, "", compactRow ? 13f : 13.5f, pal.label, true);
                nm.setSingleLine(true);
                nm.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(nm);
                TextView sub = LauncherUi.text(LauncherActivity.this, "", 11f, pal.secondary, false);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setPadding(0, LauncherUi.dp(LauncherActivity.this, 1.5f), 0, 0);
                info.addView(sub);
                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(LauncherUi.hGap(LauncherActivity.this, compactRow ? 4 : 6));

                LinearLayout ctrl = LauncherUi.row(LauncherActivity.this);
                vh = new ActiveVH();
                vh.row = row;
                vh.strip = strip;
                vh.ord = ord;
                vh.thumbBox = thumbBox;
                vh.fb = fb;
                vh.iv = iv;
                vh.nm = nm;
                vh.sub = sub;

                vh.btnDisable = LauncherUi.destructiveButton(LauncherActivity.this, pal, "×", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        int s = vh.boundSlotIdx;
                        if (draftActiveOrder != null && s >= 0 && s < draftActiveOrder.size())
                        {
                            String removedNorm = LauncherBackend.normalizePkgId(draftActiveOrder.get(s));
                            draftActiveOrder.remove(s);
                            if (pickedUpModNorm != null && pickedUpModNorm.equals(removedNorm))
                            {
                                pickedUpModNorm = null;
                                pickedUpSlotHint = -1;
                            }
                            modOrderDirty = true;
                            recomputeModDiag();
                            refreshModWorkspaceInPlace();
                        }
                    }
                });
                vh.btnDisable.setPadding(LauncherUi.dp(LauncherActivity.this, compactRow ? 7 : 9), LauncherUi.dp(LauncherActivity.this, compactRow ? 4 : 5),
                    LauncherUi.dp(LauncherActivity.this, compactRow ? 7 : 9), LauncherUi.dp(LauncherActivity.this, compactRow ? 4 : 5));
                vh.btnDisable.setTextSize(12.5f);
                ctrl.addView(vh.btnDisable);

                vh.coreTag = LauncherUi.tag(LauncherActivity.this, "核心", pal.inputBg, pal.tertiary);
                ctrl.addView(vh.coreTag);

                vh.gapCtrl = LauncherUi.hGap(LauncherActivity.this, compactRow ? 4 : 5);
                ctrl.addView(vh.gapCtrl);

                vh.gripHandle = createGripHandle();
                if (compactRow)
                {
                    vh.gripHandle.setMinimumWidth(LauncherUi.dp(LauncherActivity.this, 34));
                    vh.gripHandle.setPadding(LauncherUi.dp(LauncherActivity.this, 7), LauncherUi.dp(LauncherActivity.this, 6),
                        LauncherUi.dp(LauncherActivity.this, 7), LauncherUi.dp(LauncherActivity.this, 6));
                }
                vh.gripHandle.setOnClickListener(new View.OnClickListener()
                {
                    @Override public void onClick(View v) { enterPickUpMode(vh.boundSlotIdx); }
                });
                ctrl.addView(vh.gripHandle);

                vh.btnPickChip = LauncherUi.tintedButton(LauncherActivity.this, pal, "拎起", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { enterPickUpMode(vh.boundSlotIdx); }
                });
                vh.btnPickChip.setPadding(LauncherUi.dp(LauncherActivity.this, 9), LauncherUi.dp(LauncherActivity.this, 5), LauncherUi.dp(LauncherActivity.this, 9), LauncherUi.dp(LauncherActivity.this, 5));
                vh.btnPickChip.setTextSize(11.5f);
                ctrl.addView(vh.btnPickChip);

                vh.pickingTag = LauncherUi.goldTag(LauncherActivity.this, pal, "移动中");
                ctrl.addView(vh.pickingTag);

                vh.btnPlaceAbove = LauncherUi.tintedButton(LauncherActivity.this, pal, "放上面", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { placePickedUpRelativeTo(vh.boundSlotIdx, false); }
                });
                vh.btnPlaceAbove.setPadding(LauncherUi.dp(LauncherActivity.this, 8), LauncherUi.dp(LauncherActivity.this, 5), LauncherUi.dp(LauncherActivity.this, 8), LauncherUi.dp(LauncherActivity.this, 5));
                vh.btnPlaceAbove.setTextSize(11.5f);
                ctrl.addView(vh.btnPlaceAbove);

                vh.gapPlace = LauncherUi.hGap(LauncherActivity.this, 5);
                ctrl.addView(vh.gapPlace);

                vh.btnPlaceBelow = LauncherUi.neutralButton(LauncherActivity.this, pal, "放下面", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        if (vh.boundIsSelfPicked)
                        {
                            pickedUpModNorm = null;
                            pickedUpSlotHint = -1;
                            refreshModWorkspaceInPlace();
                        }
                        else
                        {
                            placePickedUpRelativeTo(vh.boundSlotIdx, true);
                        }
                    }
                });
                vh.btnPlaceBelow.setPadding(LauncherUi.dp(LauncherActivity.this, 8), LauncherUi.dp(LauncherActivity.this, 5), LauncherUi.dp(LauncherActivity.this, 8), LauncherUi.dp(LauncherActivity.this, 5));
                vh.btnPlaceBelow.setTextSize(11.5f);
                ctrl.addView(vh.btnPlaceBelow);

                vh.checkBadge = LauncherUi.text(LauncherActivity.this, "", 12.5f, 0xFFFFFFFF, true);
                vh.checkBadge.setTag("select_handle");
                vh.checkBadge.setGravity(Gravity.CENTER);
                vh.checkBadge.setVisibility(View.GONE);
                ctrl.addView(vh.checkBadge, new LinearLayout.LayoutParams(
                    LauncherUi.dp(LauncherActivity.this, 24), LauncherUi.dp(LauncherActivity.this, 24)));

                row.addView(ctrl);

                vh.ord.setOnClickListener(new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        if (activeSelectMode)
                        {
                            handleActiveMultiTap(vh.boundPos, vh.boundNorm);
                            return;
                        }
                        enterPickUpMode(vh.boundSlotIdx);
                    }
                });
                vh.ord.setOnLongClickListener(new View.OnLongClickListener()
                {
                    @Override public boolean onLongClick(View v)
                    {
                        if (activeSelectMode)
                        {
                            if ("ludeon.rimworld".equals(vh.boundNorm))
                            {
                                toast("核心本体不可停用");
                                return true;
                            }
                            if (applyActiveRangeTo(vh.boundPos, vh.boundNorm, true))
                            {
                                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                                updateModBatchBannersUi();
                                notifyDataSetChanged();
                            }
                            return true;
                        }
                        showSlotJumpDialog(vh.boundSlotIdx, vh.boundRawId, vh.boundDisplayName);
                        return true;
                    }
                });

                row.setClickable(true);
                row.setFocusable(true);
                row.setOnClickListener(new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        if (activeSelectMode)
                        {
                            handleActiveMultiTap(vh.boundPos, vh.boundNorm);
                            return;
                        }
                        if (vh.boundItem != null) showModDetailDialog(vh.boundItem);
                        else if (ModWorkshop.official(vh.boundNorm)) toast("请先导入游戏本体或对应的官方 DLC");
                        else searchFromMods(java.util.Collections.singletonList(
                            new ModWorkshop.Target(vh.boundRawId, "", "")), false);
                    }
                });
                row.setOnLongClickListener(new View.OnLongClickListener()
                {
                    @Override public boolean onLongClick(View v)
                    {
                        if (pickedUpModNorm != null) return false;
                        if ("ludeon.rimworld".equals(vh.boundNorm))
                        {
                            toast("核心本体不可停用");
                            return true;
                        }
                        if (vh.boundNorm == null || vh.boundNorm.isEmpty()) return false;
                        if (!activeSelectMode)
                        {
                            activeSelectMode = true;
                            selectedActiveNorms.add(vh.boundNorm);
                            activeAnchorNorm = vh.boundNorm;
                            refreshModWorkspaceInPlace();
                            return true;
                        }
                        if (applyActiveRangeTo(vh.boundPos, vh.boundNorm, true))
                        {
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                            updateModBatchBannersUi();
                            notifyDataSetChanged();
                        }
                        else
                        {
                            selectedActiveNorms.add(vh.boundNorm);
                            activeAnchorNorm = vh.boundNorm;
                            toast("已设连选起点，长按另一项即可像电脑 Shift 区间全选");
                            updateModBatchBannersUi();
                            notifyDataSetChanged();
                        }
                        return true;
                    }
                });

                row.setTag(vh);
                convertView = row;
            }
            else
            {
                vh = (ActiveVH) convertView.getTag();
            }

            int slotIdx = filteredActiveSlots.get(position);
            String rawId = draftActiveOrder.get(slotIdx);
            String norm = LauncherBackend.normalizePkgId(rawId);
            LauncherBackend.ModInspectItem m = currentModLookupMap.get(norm);
            List<LauncherBackend.ModIssue> issues = lastModDiag != null ? lastModDiag.byPkg.get(norm) : null;

            boolean hasErr = false, hasWarn = false;
            LauncherBackend.ModIssue primaryIssue = null;
            int actionableCount = 0;
            if (issues != null)
            {
                for (LauncherBackend.ModIssue iss : issues)
                {
                    if (iss.severity >= 2) hasErr = true;
                    else if (iss.severity == 1) hasWarn = true;
                    if (iss.severity >= 1) actionableCount++;
                    if (primaryIssue == null || iss.severity > primaryIssue.severity)
                    {
                        primaryIssue = iss;
                    }
                }
            }
            int barColor = hasErr ? pal.red : (hasWarn ? pal.orange : pal.green);
            String displayName = (m != null && m.name != null && !m.name.isEmpty()) ? m.name : rawId;
            boolean isCore = "ludeon.rimworld".equals(norm);
            int pickedIdx = findPickedUpSlotIndex();
            boolean inPickMode = (pickedUpModNorm != null && pickedIdx >= 0);
            boolean isPickedSelf = inPickMode && (slotIdx == pickedIdx);
            boolean inSelectMode = activeSelectMode && !inPickMode;
            boolean isSelected = inSelectMode && !isCore && selectedActiveNorms.contains(norm);
            boolean isAnchor = inSelectMode && activeRangeMode && !isCore && norm.equals(activeAnchorNorm);
            boolean isRecent = (recentlyMovedModNorm != null && recentlyMovedModNorm.equals(norm));

            vh.boundPos = position;
            vh.boundSlotIdx = slotIdx;
            vh.boundRawId = rawId;
            vh.boundNorm = norm;
            vh.boundDisplayName = displayName;
            vh.boundItem = m;
            vh.boundIsSelfPicked = isPickedSelf;

            if (isPickedSelf)
            {
                vh.row.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.accentTint, pal.accent, 0f));
            }
            else if (isAnchor)
            {
                vh.row.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.redTint, pal.red, 0f));
            }
            else if (isSelected)
            {
                vh.row.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.redTint, 0, 0f));
            }
            else if (isRecent)
            {
                vh.row.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.greenTint, 0, 0f));
            }
            else
            {
                vh.row.setBackground(LauncherUi.tapBg(LauncherActivity.this, 0x00000000, pal.rowPressed, 0, 0f));
            }

            vh.strip.setBackground(LauncherUi.roundRect(LauncherActivity.this, barColor, 0, 2f));
            vh.ord.setText(String.format(Locale.US, "#%03d", slotIdx + 1));
            vh.ord.setContentDescription("槽位 #" + (slotIdx + 1) + "，点击拎起或长按跳转");
            vh.ord.setTextColor(isPickedSelf ? pal.primaryInk : (hasErr ? pal.red : (hasWarn ? pal.orange : pal.label)));
            vh.ord.setBackground(LauncherUi.roundRect(LauncherActivity.this,
                isPickedSelf ? pal.accent : (hasErr ? pal.redTint : (hasWarn ? pal.orangeTint : pal.inputBg)), 0, 6f));

            if (m != null)
            {
                vh.thumbBox.setVisibility(View.VISIBLE);
                String mono = !displayName.isEmpty() ? displayName.substring(0, 1).toUpperCase(Locale.US) : "M";
                vh.fb.setText(mono);
                bindModThumbnail(vh.iv, vh.fb, new File(m.absPath));
            }
            else
            {
                vh.iv.setTag(null);
                vh.iv.setImageDrawable(null);
                vh.thumbBox.setVisibility(View.GONE);
            }

            vh.nm.setText(displayName);
            if ((hasErr || hasWarn) && primaryIssue != null)
            {
                vh.sub.setText(primaryIssue.message + (actionableCount > 1 ? (" (+" + (actionableCount - 1) + ")") : ""));
                vh.sub.setTextColor(hasErr ? pal.red : pal.orange);
            }
            else
            {
                String extra = (m != null && m.isOfficial) ? " · 官方扩展"
                    : (primaryIssue != null ? (" · " + primaryIssue.message) : "");
                vh.sub.setText(rawId + extra);
                vh.sub.setTextColor(pal.secondary);
            }

            if (inPickMode)
            {
                vh.btnDisable.setVisibility(View.GONE);
                vh.coreTag.setVisibility(View.GONE);
                vh.gapCtrl.setVisibility(View.GONE);
                vh.gripHandle.setVisibility(View.GONE);
                vh.btnPickChip.setVisibility(View.GONE);
                vh.checkBadge.setVisibility(View.GONE);
                if (isPickedSelf)
                {
                    vh.pickingTag.setVisibility(View.VISIBLE);
                    vh.btnPlaceAbove.setVisibility(View.GONE);
                    vh.gapPlace.setVisibility(View.VISIBLE);
                    vh.btnPlaceBelow.setVisibility(View.VISIBLE);
                    vh.btnPlaceBelow.setText("取消");
                }
                else
                {
                    vh.pickingTag.setVisibility(View.GONE);
                    vh.btnPlaceAbove.setVisibility(View.VISIBLE);
                    vh.gapPlace.setVisibility(View.VISIBLE);
                    vh.btnPlaceBelow.setVisibility(View.VISIBLE);
                    vh.btnPlaceBelow.setText("放下面");
                }
            }
            else if (inSelectMode)
            {
                vh.pickingTag.setVisibility(View.GONE);
                vh.btnPlaceAbove.setVisibility(View.GONE);
                vh.gapPlace.setVisibility(View.GONE);
                vh.btnPlaceBelow.setVisibility(View.GONE);
                vh.btnDisable.setVisibility(View.GONE);
                vh.gapCtrl.setVisibility(View.GONE);
                vh.gripHandle.setVisibility(View.GONE);
                vh.btnPickChip.setVisibility(View.GONE);
                vh.coreTag.setVisibility(isCore ? View.VISIBLE : View.GONE);
                vh.checkBadge.setVisibility(isCore ? View.GONE : View.VISIBLE);
                if (!isCore)
                {
                    styleModCheckBadge(vh.checkBadge, isSelected, true);
                }
            }
            else
            {
                vh.pickingTag.setVisibility(View.GONE);
                vh.btnPlaceAbove.setVisibility(View.GONE);
                vh.gapPlace.setVisibility(View.GONE);
                vh.btnPlaceBelow.setVisibility(View.GONE);
                vh.checkBadge.setVisibility(View.GONE);
                vh.btnDisable.setVisibility(isCore ? View.GONE : View.VISIBLE);
                vh.coreTag.setVisibility(isCore ? View.VISIBLE : View.GONE);
                vh.gapCtrl.setVisibility(View.VISIBLE);
                boolean canDrag = "all".equals(activeFilterMode) && activeSearchQuery.isEmpty();
                vh.gripHandle.setVisibility(canDrag ? View.VISIBLE : View.GONE);
                vh.btnPickChip.setVisibility(canDrag ? View.GONE : View.VISIBLE);
            }
            return convertView;
        }
    }

    private static final class ActiveVH
    {
        LinearLayout row;
        View strip, gapCtrl, gapPlace;
        FrameLayout thumbBox;
        ImageView iv;
        TextView ord, fb, nm, sub;
        TextView btnDisable, coreTag, btnPickChip, pickingTag, btnPlaceAbove, btnPlaceBelow, checkBadge;
        LinearLayout gripHandle;
        int boundPos, boundSlotIdx;
        String boundRawId, boundNorm, boundDisplayName;
        LauncherBackend.ModInspectItem boundItem;
        boolean boundIsSelfPicked;
    }

    private void showSlotJumpDialog(final int slotIdx, final String rawId, final String displayName)
    {
        final String norm = LauncherBackend.normalizePkgId(rawId);
        int suggestedPos = -1;
        List<LauncherBackend.ModIssue> issues = lastModDiag != null ? lastModDiag.byPkg.get(norm) : null;
        if (issues != null)
        {
            int bestSev = -1;
            for (LauncherBackend.ModIssue iss : issues)
            {
                if (iss.suggestedPos > 0 && iss.suggestedPos != (slotIdx + 1) && iss.severity >= bestSev)
                {
                    bestSev = iss.severity;
                    suggestedPos = iss.suggestedPos;
                }
            }
        }

        final List<String> opts = new ArrayList<String>();
        final List<String> actions = new ArrayList<String>();
        if (suggestedPos > 0)
        {
            opts.add("移到建议位置 (第 " + suggestedPos + " 位)");
            actions.add("suggested");
        }
        opts.add("移到最顶部 (#1)"); actions.add("top");
        opts.add("移到官方 DLC 之后"); actions.add("after_dlc");
        opts.add("移到最底部 (#" + draftActiveOrder.size() + ")"); actions.add("bottom");
        opts.add("向上移动 10 位"); actions.add("up10");
        opts.add("向下移动 10 位"); actions.add("down10");
        opts.add("跳至指定序号 #…"); actions.add("custom");
        final boolean isCore = "ludeon.rimworld".equals(norm);
        if (!isCore) { opts.add("禁用此模组"); actions.add("disable"); }

        final int fSuggestedPos = suggestedPos;
        LauncherUi.showAppleChoiceListDialog(this, "#" + (slotIdx + 1) + " · " + displayName, rawId, opts, -1, new LauncherUi.ChoiceListener()
        {
            @Override public void onPick(int index)
            {
                if (index < 0 || index >= actions.size()) return;
                String act = actions.get(index);
                if ("suggested".equals(act)) moveDraftSlotInPlace(slotIdx, fSuggestedPos - 1, norm, true);
                else if ("top".equals(act)) moveDraftSlotInPlace(slotIdx, 0, norm, true);
                else if ("after_dlc".equals(act))
                {
                    int gap = findSlotRightAfterOfficialDlcs();
                    int dest = (gap > slotIdx) ? (gap - 1) : gap;
                    moveDraftSlotInPlace(slotIdx, dest, norm, true);
                }
                else if ("bottom".equals(act)) moveDraftSlotInPlace(slotIdx, draftActiveOrder.size() - 1, norm, true);
                else if ("up10".equals(act)) moveDraftSlotInPlace(slotIdx, slotIdx - 10, norm, true);
                else if ("down10".equals(act)) moveDraftSlotInPlace(slotIdx, slotIdx + 10, norm, true);
                else if ("custom".equals(act))
                {
                    final EditText et = LauncherUi.input(LauncherActivity.this, pal, "输入 1 ~ " + draftActiveOrder.size(), String.valueOf(slotIdx + 1), false);
                    LauncherUi.showAppleDialog(LauncherActivity.this, "移动到指定位置", "当前位于 #" + (slotIdx + 1) + "，目标范围 1~" + draftActiveOrder.size() + "：",
                        et, "移动", false, new Runnable()
                        {
                            @Override public void run()
                            {
                                try
                                {
                                    int target1Based = Integer.parseInt(et.getText().toString().trim());
                                    moveDraftSlotInPlace(slotIdx, target1Based - 1, norm, true);
                                }
                                catch (NumberFormatException e) { toast("请输入有效数字"); }
                            }
                        }, "取消", null);
                }
                else if ("disable".equals(act) && !isCore && draftActiveOrder != null && slotIdx >= 0 && slotIdx < draftActiveOrder.size())
                {
                    draftActiveOrder.remove(slotIdx);
                    modOrderDirty = true;
                    recomputeModDiag();
                    if (activeTab == TAB_MODS && !showModToolsDrawer && modsWorkspaceBuilt) refreshModWorkspaceInPlace();
                    else renderActiveTab();
                }
            }
        });
    }

    private void showModIssuesSheet()
    {
        boolean noDiagIssues = (lastModDiag == null || lastModDiag.allIssues.isEmpty());
        boolean noSortNotes = (lastAutoSortResult == null || lastAutoSortResult.notes.isEmpty());
        if (noDiagIssues && noSortNotes)
        {
            LauncherUi.showAppleDialog(this, "RimArcho 依赖与排序诊断", "当前已启用的 " + draftActiveOrder.size() + " 个模组已满足所有前置、冲突与社区排序约束。", null, "好", false, null, null, null);
            return;
        }
        StringBuilder sb = new StringBuilder();
        if (lastModDiag != null)
        {
            sb.append("错误 ").append(lastModDiag.errorCount)
              .append(" 条 · 强约束提醒 ").append(lastModDiag.warnCount)
              .append(" 条 · 弱建议/兼容参考 ").append(lastModDiag.infoCount).append(" 条");
            if (lastModDiag.suggestedMoveCount > 0)
            {
                sb.append(" · RimArcho 预计调整 ").append(lastModDiag.suggestedMoveCount).append(" 项");
            }
            sb.append('\n');
            appendIssuesSection(sb, lastModDiag.allIssues, 2, "【错误（必须处理）】", 40);
            appendIssuesSection(sb, lastModDiag.allIssues, 1, "【强约束提醒（影响加载与依赖）】", 40);
            appendIssuesSection(sb, lastModDiag.allIssues, 0, "【弱建议 / 兼容参考（通常无害）】", 30);
        }
        if (!noSortNotes)
        {
            sb.append("\n【最近一次 RimArcho 排序说明】\n");
            int cap = Math.min(20, lastAutoSortResult.notes.size());
            for (int i = 0; i < cap; i++) sb.append("• ").append(lastAutoSortResult.notes.get(i)).append('\n');
        }
        LauncherUi.showAppleScrollDialog(this, "RimArcho 依赖与排序诊断", sb.toString().trim(),
            "RimArcho 智能排序", new Runnable()
            {
                @Override public void run() { triggerAutoSortInPlace(); }
            }, "关闭");
    }

    private static void appendIssuesSection(StringBuilder sb, List<LauncherBackend.ModIssue> all, int targetSev, String header, int limit)
    {
        int shown = 0, total = 0;
        for (LauncherBackend.ModIssue iss : all)
        {
            if (iss.severity == targetSev)
            {
                total++;
                if (shown == 0) sb.append('\n').append(header).append('\n');
                if (shown < limit)
                {
                    String posPrefix = iss.currentPos > 0 ? String.format(Locale.US, "#%03d ", iss.currentPos) : "";
                    sb.append("• ").append(posPrefix).append(iss.modName).append(" — ").append(iss.message).append('\n');
                    shown++;
                }
            }
        }
        if (total > shown) sb.append("…另有 ").append(total - shown).append(" 条\n");
    }

    private void showOrderSnapshotsDialog()
    {
        final List<LauncherBackend.OrderSnapshotInfo> snaps = LauncherBackend.listOrderSnapshots(this);
        if (snaps.isEmpty())
        {
            LauncherUi.showAppleDialog(this, "排序快照回滚", "暂无自动快照记录。\n每次「保存应用」或启用方案前都会自动留存一份可恢复快照。",
                null, "立即备份当前", false, new Runnable()
                {
                    @Override public void run()
                    {
                        File f = LauncherBackend.createOrderSnapshot(LauncherActivity.this, "手动备份");
                        toast(f != null ? "已创建排序快照" : "备份失败");
                    }
                }, "关闭", null);
            return;
        }
        List<String> labels = new ArrayList<String>();
        for (LauncherBackend.OrderSnapshotInfo s : snaps)
        {
            labels.add(s.title + "（" + s.modCount + " 模组）");
        }
        LauncherUi.showAppleChoiceListDialog(this, "选择要恢复的排序快照",
            "回滚前会自动保存一份当前排序作为兜底（共 " + snaps.size() + " 份）", labels, -1, new LauncherUi.ChoiceListener()
            {
                @Override public void onPick(int index)
                {
                    final LauncherBackend.OrderSnapshotInfo picked = snaps.get(index);
                    LauncherUi.showAppleDialog(LauncherActivity.this, "确认回滚排序",
                        "将恢复至：\n" + picked.title + "\n共 " + picked.modCount + " 个模组？",
                        null, "确认恢复", false, new Runnable()
                        {
                            @Override public void run()
                            {
                                if (LauncherBackend.restoreOrderSnapshot(LauncherActivity.this, picked.file))
                                {
                                    draftActiveOrder = null;
                                    modOrderDirty = false;
                                    pickedUpModNorm = null;
                                    pickedUpSlotHint = -1;
                                    recentlyMovedModNorm = null;
                                    if (modInspectCache != null) LauncherBackend.overlayLiveActiveOrder(LauncherActivity.this, modInspectCache);
                                    refreshStatsAsync();
                                    toast("已回滚至快照");
                                    if (activeTab == TAB_MODS && !showModToolsDrawer && modsWorkspaceBuilt) refreshModWorkspaceInPlace();
                                    else renderActiveTab();
                                }
                                else toast("恢复失败");
                            }
                        }, "取消", null);
                }
            });
    }

    private void promptSaveModpack()
    {
        final EditText et = LauncherUi.input(this, pal, "例如：525多种族主力包", "", false);
        LauncherUi.showAppleDialog(this, "保存模组方案",
            "保存当前 " + (draftActiveOrder != null ? draftActiveOrder.size() : stats.activeModCount) + " 个模组排序（支持启动器方案或通用 .rml）：",
            et, "保存为方案 (.xml)", false, new Runnable()
            {
                @Override public void run()
                {
                    String name = et.getText().toString().trim();
                    if (LauncherBackend.saveCurrentAsModpack(LauncherActivity.this, name)) { toast("已保存方案「" + name + "」"); renderActiveTab(); }
                    else toast("请输入方案名称");
                }
            }, "保存为 .rml", new Runnable()
            {
                @Override public void run()
                {
                    String name = et.getText().toString().trim();
                    List<String> ids = (draftActiveOrder != null && !draftActiveOrder.isEmpty())
                        ? draftActiveOrder : LauncherBackend.readActiveModIds(LauncherBackend.modsConfigFile(LauncherActivity.this));
                    if (name.isEmpty()) { toast("请输入方案名称"); return; }
                    File rmlFile = LauncherBackend.saveRmlToGameModLists(LauncherActivity.this, name, ids, modInspectCache);
                    if (rmlFile != null) { toast("已保存到游戏 ModLists：" + rmlFile.getName()); renderActiveTab(); }
                    else toast("保存 .rml 失败");
                }
            });
    }

    private void promptExportRml(final List<String> sourceIds, final String suggestedName)
    {
        final List<String> ids = (sourceIds != null && !sourceIds.isEmpty())
            ? sourceIds
            : LauncherBackend.readActiveModIds(LauncherBackend.modsConfigFile(this));
        if (ids.isEmpty()) { toast("当前排序为空，无法导出 .rml"); return; }

        String defName = (suggestedName != null && !suggestedName.trim().isEmpty())
            ? suggestedName.trim()
            : ("Port17_" + new SimpleDateFormat("MMdd_HHmm", Locale.US).format(new Date()));
        final EditText et = LauncherUi.input(this, pal, "输入文件名（不含扩展名）", defName, false);
        LauncherUi.showAppleDialog(this, "导出 / 保存为 .rml 排序文件",
            "生成与游戏本体、RimSort 及 RimArcho 完全兼容的 .rml 清单（含 " + ids.size() + " 个模组、Steam ID 与名称）：",
            et, "下一步选择位置", false, new Runnable()
            {
                @Override public void run()
                {
                    final String raw = et.getText().toString().trim();
                    final String safe = LauncherBackend.sanitizeName(raw.isEmpty() ? defName : raw);
                    List<String> dests = new ArrayList<String>();
                    dests.add("保存到游戏 ModLists 目录（可在方案列表中直接启用）");
                    dests.add("导出到系统 下载/Port17/ 目录（方便分享或传回电脑）");
                    dests.add("通过系统文件选择器另存为 .rml …");
                    LauncherUi.showAppleChoiceListDialog(LauncherActivity.this,
                        "选择保存位置 · " + safe + ".rml", "共 " + ids.size() + " 个模组",
                        dests, 0, new LauncherUi.ChoiceListener()
                        {
                            @Override public void onPick(int index)
                            {
                                if (index == 0)
                                {
                                    File out = LauncherBackend.saveRmlToGameModLists(LauncherActivity.this, safe, ids, modInspectCache);
                                    if (out != null)
                                    {
                                        toast("已保存 .rml 至 ModLists/" + out.getName());
                                        if (showModToolsDrawer) renderActiveTab();
                                    }
                                    else toast("保存 .rml 失败");
                                }
                                else if (index == 1)
                                {
                                    String where = LauncherBackend.exportRmlToDownloads(LauncherActivity.this, safe, ids, modInspectCache);
                                    if (where != null) toast("已导出：" + where);
                                    else toast("导出 .rml 失败，请检查存储权限");
                                }
                                else if (index == 2)
                                {
                                    pendingExportRmlIds = new ArrayList<String>(ids);
                                    pendingExportRmlName = safe;
                                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                                    intent.setType("application/octet-stream");
                                    intent.putExtra(Intent.EXTRA_TITLE, safe + ".rml");
                                    try { startActivityForResult(intent, REQ_EXPORT_RML); }
                                    catch (Throwable e) { toast("无法打开系统保存对话框"); }
                                }
                            }
                        });
                }
            }, "取消", null);
    }

    private void startUpdateRulesTask()
    {
        final Context appCtx = getApplicationContext();
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "rules_update", "更新 RimArcho 社区规则", "正在连接 GitHub 获取最新 communityRules.json…", true, false, false, TAB_MODS,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(LauncherTaskManager.TaskItem item)
                {
                    final String msg = RimArchoRules.updateCommunityRulesOnline(appCtx);
                    if (msg != null && (msg.contains("失败") || msg.contains("异常") || msg.contains("超时"))) item.fail(msg);
                    else item.complete(msg, null, null);
                    onBackgroundTaskResult(appCtx, TAB_MODS, new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherActivity act = liveActivity();
                            if (act != null) act.recomputeModDiag();
                        }
                    }, msg);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台更新社区排序规则，可在「任务中心」查看进度");
    }

    private void pickModZips()
    {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, REQ_IMPORT_MOD_ZIPS); }
        catch (Throwable e) { toast("无法打开文件选择器"); }
    }

    private void pickModFolder()
    {
        try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_IMPORT_MOD_TREE); }
        catch (Throwable e) { toast("无法打开文件夹选择器"); }
    }

    private void pickModlistFile()
    {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try { startActivityForResult(i, REQ_IMPORT_MODLIST); }
        catch (Throwable e) { toast("无法打开文件选择器"); }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data)
    {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_MOD_SOURCE) {
            refreshDetail=sourceReturn;
            sourceReturn=null;
            if (resultCode == RESULT_OK) {
                invalidateAndRefreshModsAfterImport(false);
                refreshLocalWorkshopDirsAsync();
            } else restoreSourceDetail();
            return;
        }
        if (resultCode != RESULT_OK || data == null) return;

        if (requestCode == REQ_PICK_WALLPAPER && data.getData() != null)
        {
            importCustomWallpaperFromUri(data.getData());
            return;
        }

        if (requestCode == REQ_LAUNCHER_FOLDER && data.getData() != null)
        {
            Uri folder = data.getData();
            try { getContentResolver().takePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (Throwable ignored) { }
            addLauncherFolder(folder.toString());
            return;
        }

        if (requestCode == REQ_IMPORT_GAME_ZIP && data.getData() != null) { startInLauncherGameImportTask(data.getData(), false, pendingImportAsNewVersion); return; }
        if (requestCode == REQ_IMPORT_GAME_TREE && data.getData() != null) { startInLauncherGameImportTask(data.getData(), true, pendingImportAsNewVersion); return; }
        if (requestCode == REQ_IMPORT_SAVES) { List<Uri> u = extractUris(data); if (!u.isEmpty()) startSaveImportTask(u); return; }
        if (requestCode == REQ_IMPORT_MOD_ZIPS) { List<Uri> u = extractUris(data); if (!u.isEmpty()) startModZipImportTask(u); return; }
        if (requestCode == REQ_IMPORT_MOD_TREE && data.getData() != null) { startModTreeImportTask(data.getData()); return; }
        if (requestCode == REQ_EXPORT_RML && data.getData() != null)
        {
            boolean ok = LauncherBackend.exportRmlToUri(this, data.getData(), pendingExportRmlIds, modInspectCache);
            toast(ok ? ("已另存为 " + (pendingExportRmlName != null ? pendingExportRmlName : "modlist") + ".rml") : "写入 .rml 失败");
            pendingExportRmlIds = null;
            return;
        }

        if (requestCode == REQ_IMPORT_MODLIST && data.getData() != null)
        {
            Uri uri = data.getData();
            try
            {
                InputStream is = getContentResolver().openInputStream(uri);
                if (is == null) return;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
                is.close();
                String content = new String(out.toByteArray(), "UTF-8");
                String rawName = uri.getLastPathSegment();
                if (rawName != null && rawName.contains("/")) rawName = rawName.substring(rawName.lastIndexOf('/') + 1);
                if (rawName != null && rawName.contains(":")) rawName = rawName.substring(rawName.lastIndexOf(':') + 1);
                if (rawName != null && rawName.contains(".")) rawName = rawName.substring(0, rawName.lastIndexOf('.'));
                final LauncherBackend.ModpackInfo imported = LauncherBackend.importExternalModlist(this, rawName, content);
                if (imported != null)
                {
                    renderActiveTab();
                    LauncherUi.showAppleDialog(this, "导入排序成功",
                        "方案「" + imported.name + "」（" + imported.modCount + " 个模组），是否立即启用并绑定当前版本？",
                        null, "立即启用", false, new Runnable()
                        {
                            @Override public void run()
                            {
                                LauncherBackend.createOrderSnapshot(LauncherActivity.this, "导入排序前");
                                if (LauncherBackend.applyModpack(LauncherActivity.this, imported))
                                {
                                    draftActiveOrder = null;
                                    modOrderDirty = false;
                                    pickedUpModNorm = null;
                                    pickedUpSlotHint = -1;
                                    recentlyMovedModNorm = null;
                                    LauncherBackend.GameVersionInfo av = LauncherBackend.getActiveGameVersion(LauncherActivity.this);
                                    if (av != null) LauncherBackend.bindModpackToVersion(LauncherActivity.this, av.id, imported.name);
                                    toast("已启用「" + imported.name + "」");
                                    refreshStatsAsync();
                                    renderActiveTab();
                                } else toast("启用失败，请检查方案文件");
                            }
                        }, "仅保存", null);
                }
                else toast("排序文件无效或方案无法保存");
            }
            catch (Throwable e) { toast("读取失败：" + e.getMessage()); }
        }
    }

    private static List<Uri> extractUris(Intent data)
    {
        List<Uri> uris = new ArrayList<Uri>();
        ClipData clip = data.getClipData();
        if (clip != null && clip.getItemCount() > 0)
        {
            for (int i = 0; i < clip.getItemCount(); i++) { Uri u = clip.getItemAt(i).getUri(); if (u != null) uris.add(u); }
        }
        else if (data.getData() != null) uris.add(data.getData());
        return uris;
    }

    private void startModZipImportTask(final List<Uri> uris)
    {
        final Context appCtx = getApplicationContext();
        final List<Uri> copy = new ArrayList<Uri>(uris);
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "mod_zip_import", "导入模组压缩包", "正在解析 " + copy.size() + " 个压缩包…", false, true, false, TAB_MODS,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final LauncherBackend.ModImportResult res = LauncherBackend.importModZips(appCtx, copy, item.cancelFlag, new LauncherBackend.ProgressCallback()
                    {
                        @Override public void onProgress(final int pct, final String line) { item.update(pct, line); }
                    });
                    final LauncherBackend.DashboardStats freshStats = LauncherBackend.collectStats(appCtx);
                    String msg = res.importedMods > 0
                        ? ("成功导入 " + res.importedMods + " 个模组（" + LauncherBackend.formatBytes(res.extractedBytes) + "）")
                        : (item.isCancelled() ? "已中止导入模组" : "未在压缩包内找到有效模组");
                    if (!res.failure.isEmpty() && !item.isCancelled()) {msg=res.failure;item.fail(msg);}
                    else if (item.isCancelled()) item.cancelled(msg);
                    else if (res.importedMods > 0) item.complete(msg, "立即离线预编译", new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherActivity act = liveActivity();
                            if (act != null && !act.isFinishing() && !act.isDestroyed()) act.startOfflineModPrepTask("all", false);
                        }
                    });
                    else item.fail(msg);
                    onBackgroundTaskResult(appCtx, TAB_MODS, new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherActivity act = liveActivity();
                            if (act != null)
                            {
                                act.stats = freshStats;
                                if (res.importedMods > 0) act.invalidateAndRefreshModsAfterImport(false);
                            }
                        }
                    }, msg);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台导入模组压缩包，可在「任务中心」查看进度");
    }

    private void startModTreeImportTask(final Uri treeUri)
    {
        final Context appCtx = getApplicationContext();
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "mod_tree_import", "导入模组文件夹", "正在复制模组文件…", false, true, false, TAB_MODS,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final LauncherBackend.ModImportResult res = LauncherBackend.importModTree(appCtx, treeUri, item.cancelFlag, new LauncherBackend.ProgressCallback()
                    {
                        @Override public void onProgress(final int pct, final String line) { item.update(pct, line); }
                    });
                    final LauncherBackend.DashboardStats freshStats = LauncherBackend.collectStats(appCtx);
                    String msg = res.importedMods > 0
                        ? ("成功导入 " + res.importedMods + " 个模组（" + LauncherBackend.formatBytes(res.extractedBytes) + "）")
                        : (item.isCancelled() ? "已中止导入文件夹" : "文件夹中未找到有效模组");
                    if (!res.failure.isEmpty() && !item.isCancelled()) {msg=res.failure;item.fail(msg);}
                    else if (item.isCancelled()) item.cancelled(msg);
                    else if (res.importedMods > 0) item.complete(msg, "立即离线预编译", new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherActivity act = liveActivity();
                            if (act != null && !act.isFinishing() && !act.isDestroyed()) act.startOfflineModPrepTask("all", false);
                        }
                    });
                    else item.fail(msg);
                    onBackgroundTaskResult(appCtx, TAB_MODS, new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherActivity act = liveActivity();
                            if (act != null)
                            {
                                act.stats = freshStats;
                                if (res.importedMods > 0) act.invalidateAndRefreshModsAfterImport(false);
                            }
                        }
                    }, msg);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台导入模组文件夹，可在「任务中心」查看进度");
    }

    private void startDuplicateScanTask()
    {
        final Context appCtx = getApplicationContext();
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "dup_scan", "重复模组检测", "正在扫描本地 Mods 目录…", false, true, false, TAB_MODS,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final List<LauncherBackend.DuplicateGroup> found = LauncherBackend.scanDuplicateMods(appCtx, item.cancelFlag, new LauncherBackend.ProgressCallback()
                    {
                        @Override public void onProgress(final int pct, final String line) { item.update(pct, line); }
                    });
                    if (item.isCancelled())
                    {
                        item.cancelled("已中止重复模组检测");
                        onBackgroundTaskResult(appCtx, TAB_MODS, null, "已中止重复模组检测");
                        return;
                    }
                    for (int i = 0; i < Math.min(25, found.size()); i++)
                    {
                        LauncherBackend.DuplicateGroup g = found.get(i);
                        item.appendDetail("• " + g.displayName + " (" + g.copies.size() + " 份)");
                    }
                    final String msg = found.isEmpty()
                        ? "未发现重复模组副本"
                        : ("检出 " + found.size() + " 组重复模组，已在模组管理工具抽屉展开");
                    item.complete(msg, null, null);
                    onBackgroundTaskResult(appCtx, TAB_MODS, new Runnable()
                    {
                        @Override public void run()
                        {
                            lastDupScan = found;
                            hasScannedDups = true;
                        }
                    }, msg);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台检测重复模组，可在「任务中心」查看进度");
    }

    private void confirmCleanAllDuplicates(int redundantCount, long redundantBytes)
    {
        LauncherUi.showAppleDialog(this, "清理全部冗余副本",
            "保留每组最新 1.7 版本，删除其余 " + redundantCount + " 个副本（释放 " + LauncherBackend.formatBytes(redundantBytes) + "）？",
            null, "清理", true, new Runnable()
            {
                @Override public void run()
                {
                    int deleted = 0;
                    for (LauncherBackend.DuplicateGroup g : lastDupScan)
                    {
                        for (LauncherBackend.DuplicateCopy cp : g.copies)
                        {
                            if (!cp.keepRecommended) { LauncherBackend.deleteRecursive(cp.dir); deleted++; }
                        }
                    }
                    lastDupScan = new ArrayList<LauncherBackend.DuplicateGroup>();
                    hasScannedDups = true;
                    toast("已清理 " + deleted + " 个冗余副本");
                    refreshStatsAsync();
                    renderActiveTab();
                }
            }, "取消", null);
    }

    private static void syncPrepResult(final Context appCtx, final String summary, final String notice)
    {
        LauncherBackend.invalidateModIndexCache(appCtx);
        final java.util.Map<String, Boolean> states = LauncherBackend.readPrepStates(appCtx);
        onBackgroundTaskResult(appCtx, TAB_MODS, new Runnable()
        {
            @Override public void run()
            {
                lastModStatusSummary = summary;
                LauncherActivity act = liveActivity();
                if (act == null || act.modInspectCache == null) return;
                for (LauncherBackend.ModInspectItem m : act.modInspectCache)
                {
                    Boolean ready = states.get(m.absPath);
                    if (!m.isOfficial && ready != null) m.preppedV16 = ready;
                }
                act.recomputeModDiag();
            }
        }, notice);
    }

    private void startOfflineModPrepTask(final String mode, final boolean force)
    {
        final Context appCtx = getApplicationContext();
        if ("active".equals(mode) && modOrderDirty)
        {
            LauncherUi.showAppleDialog(this, "排序尚未保存", "要按新排序处理，请先保存。也可以直接处理全部本地模组，不会改变启用列表。",
                null, "全部预编译", false, new Runnable() {
                    @Override public void run() { startOfflineModPrepTask("all", false); }
                }, "返回", null);
            return;
        }
        final String title = force ? "重建已启用模组" : ("all".equals(mode) ? "全部预编译" : "预编译已启用模组");
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "modprep", title, "正在启动独立预编译引擎…", false, true, true, TAB_MODS,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    try (GameFiles guard = new GameFiles(appCtx))
                    {
                        if (LauncherBackend.isGameProcessRunning(appCtx)) { item.fail("请先退出游戏再预编译"); return; }
                        if (!LauncherBackend.ensurePortModPrepReady(appCtx))
                        {
                            item.fail("缺少 setup/PortModPrep.dll 组件");
                            onBackgroundTaskResult(appCtx, TAB_MODS, null, "缺少 setup/PortModPrep.dll 组件");
                            return;
                        }
                        File setupDir = new File(LauncherBackend.extDir(appCtx), "setup");
                        setupDir.mkdirs();
                        File progressFile = new File(setupDir, "modprep-progress.txt");
                        File resultFile = new File(setupDir, "modprep-result.txt");
                        final File cancelFile = new File(setupDir, "modprep-cancel");
                        LauncherBackend.stopIsolatedProcessAndWait(appCtx, ":modprep", ModPrepService.class, 5000L);
                        progressFile.delete();
                        resultFile.delete();
                        cancelFile.delete();

                        item.onCancelExtra = new Runnable()
                        {
                            @Override public void run() { LauncherBackend.writeUtf8(cancelFile, "1"); }
                        };


                        boolean startSafe = LauncherBackend.isMediaTekOrMaliDevice(appCtx);
                        boolean retriedSafe = startSafe;
                        if (startSafe)
                        {
                            item.update(3, "检测到天玑/Mali：已自动启用安全模式（1.5G 堆 + GC7 + 防息屏）…");
                        }
                        Intent svc = new Intent(appCtx, ModPrepService.class);
                        svc.putExtra("mode", mode);
                        svc.putExtra("force", force);
                        svc.putExtra("safe", startSafe);
                        if (Build.VERSION.SDK_INT >= 26) appCtx.startForegroundService(svc);
                        else appCtx.startService(svc);

                        String lastShown = "";
                        boolean cancelWritten = false;
                        int missingProcChecks = 0;
                        long startedMs = System.currentTimeMillis();

                        for (;;)
                        {
                            Thread.sleep(300);
                            if (item.isCancelled() && !cancelWritten) { LauncherBackend.writeUtf8(cancelFile, "1"); cancelWritten = true; }
                            if (progressFile.isFile())
                            {
                                String raw = LauncherBackend.readUtf8(progressFile).trim();
                                if (!raw.isEmpty() && !raw.equals(lastShown))
                                {
                                    lastShown = raw;
                                    String[] parts = raw.split("\\|");
                                    int pct = 8;
                                    String msg = raw;
                                    if (parts.length >= 2)
                                    {
                                        String[] frac = parts[0].split("/");
                                        if (frac.length == 2)
                                        {
                                            try { pct = Math.max(3, Math.min(99, (Integer.parseInt(frac[0].trim()) * 100) / Math.max(1, Integer.parseInt(frac[1].trim())))); }
                                            catch (NumberFormatException ignored) {}
                                        }
                                        String tail = parts.length >= 4 ? ("（新编 " + parts[2] + " · 命中 " + parts[3] + "）") : "";
                                        msg = parts[1] + " " + tail;
                                    }
                                    item.update(pct, msg);
                                }
                            }
                            if (resultFile.isFile() && resultFile.length() > 0)
                            {
                                String rawRes = LauncherBackend.readUtf8(resultFile).trim();
                                int nl = rawRes.indexOf('\n');
                                String head = (nl >= 0 ? rawRes.substring(0, nl) : rawRes).trim().toLowerCase(Locale.US);
                                final String body = nl >= 0 ? rawRes.substring(nl + 1).trim() : rawRes;
                                if ("retry_safe".equals(head) && !retriedSafe && !item.isCancelled())
                                {
                                    retriedSafe = true;
                                    resultFile.delete();
                                    progressFile.delete();
                                    missingProcChecks = 0;
                                    startedMs = System.currentTimeMillis();
                                    item.update(5, "CoreCLR 内存受限，正在自动切换天玑安全模式重试…");
                                    LauncherBackend.stopIsolatedProcessAndWait(appCtx, ":modprep", ModPrepService.class, 5000L);
                                    Intent safeSvc = new Intent(appCtx, ModPrepService.class);
                                    safeSvc.putExtra("mode", mode);
                                    safeSvc.putExtra("force", force);
                                    safeSvc.putExtra("safe", true);
                                    if (Build.VERSION.SDK_INT >= 26) appCtx.startForegroundService(safeSvc);
                                    else appCtx.startService(safeSvc);
                                    continue;
                                }
                                item.appendDetail(body);
                                final boolean cancelled = item.isCancelled();
                                final boolean success = "ok".equals(head) && !cancelled;
                                final String notice = cancelled ? "预编译已中止" : success ? "预编译完成"
                                    : "partial".equals(head) ? "部分模组未完成，详情见任务中心" : "预编译失败，详情见任务中心";
                                item.update(99, "正在同步模组状态…");
                                syncPrepResult(appCtx, body, notice);
                                if (cancelled) item.cancelled(body);
                                else if (!success) item.fail(body);
                                else item.complete(body, null, null);
                                break;
                            }
                            if (System.currentTimeMillis() - startedMs > 6000L)
                            {
                                if (!isProcessRunningInApp(appCtx, ":modprep"))
                                {
                                    missingProcChecks++;
                                    if (missingProcChecks >= 3 && resultFile.length() == 0)
                                    {
                                        String err = LauncherBackend.readUtf8(new File(LauncherBackend.extDir(appCtx), "logs/modprep-stderr.txt")).trim();
                                        String finalErr = (err.isEmpty() ? "预编译进程被系统提前结束" : err)
                                            + "\n（已完成模组均已落盘保存缓存，直接再次点击预编译即可断点续编）";
                                        item.fail(finalErr);
                                        syncPrepResult(appCtx, finalErr, "预编译中断（可断点续编）");
                                        break;
                                    }
                                }
                                else missingProcChecks = 0;
                            }
                        }
                    }
                    catch (final Throwable t)
                    {
                        String msg = t.getMessage() != null ? t.getMessage() : "预编译失败";
                        item.fail(msg);
                        onBackgroundTaskResult(appCtx, TAB_MODS, null, "预编译失败：" + msg);
                    }
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("已开启后台离线预编译，可在「任务中心」查看进度");
    }

    private void startPrecheckTask()
    {
        final Context appCtx = getApplicationContext();
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "precheck", "模组完整性预检", "准备扫描本地模组…", false, true, false, TAB_MODS,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final LauncherBackend.PrecheckReport rep = LauncherBackend.runModPrecheck(appCtx, item.cancelFlag, new LauncherBackend.ProgressCallback()
                    {
                        @Override public void onProgress(final int pct, final String line) { item.update(pct, line); }
                    });
                    if (item.isCancelled())
                    {
                        item.cancelled("已中止模组预检");
                        onBackgroundTaskResult(appCtx, TAB_MODS, null, "已中止模组预检");
                        return;
                    }
                    final String summary = "启用 " + rep.activeCount + " · 匹配 " + rep.installedMatched + " · 缺失 " + rep.missingCount
                        + " · 预编译 " + rep.preppedV16Count + "/" + rep.modsWithAssemblies;
                    if (!rep.missingIds.isEmpty()) item.appendDetail("缺失：\n" + TextUtils.join("、", rep.missingIds));
                    if (!rep.duplicateIds.isEmpty()) item.appendDetail("排序重复：\n" + TextUtils.join("、", rep.duplicateIds));
                    if (!rep.unpreppedMods.isEmpty()) item.appendDetail("待预编译：\n" + TextUtils.join("、", rep.unpreppedMods));

                    if (rep.needPrepCount > 0)
                    {
                        item.complete(summary, "立即离线预编译", new Runnable()
                        {
                            @Override public void run()
                            {
                                LauncherActivity act = liveActivity();
                                if (act != null && !act.isFinishing() && !act.isDestroyed()) act.startOfflineModPrepTask("active", false);
                            }
                        });
                    }
                    else
                    {
                        item.complete(summary + (rep.missingCount == 0 ? "（状态健康）" : "（存在未安装项）"), null, null);
                    }
                    onBackgroundTaskResult(appCtx, TAB_MODS, new Runnable()
                    {
                        @Override public void run() { lastModStatusSummary = summary; }
                    }, "预检完成：" + summary);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台预检模组，可在「任务中心」查看进度");
    }

    boolean isProcessRunning(String suffix)
    {
        return isProcessRunningInApp(this, suffix);
    }

    private static boolean isProcessRunningInApp(Context c, String suffix)
    {
        try
        {
            ActivityManager am = (ActivityManager) c.getSystemService(ACTIVITY_SERVICE);
            if (am == null) return false;
            List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
            if (procs == null) return false;
            String target = c.getPackageName() + suffix;
            for (ActivityManager.RunningAppProcessInfo pi : procs) { if (target.equals(pi.processName)) return true; }
        }
        catch (Throwable ignored) {}
        return false;
    }

    // =========================================================================
    // TAB 3: Steam 创意工坊 — Viewport Workspace (Connection Optimization + Thumbnail Queue + Detail Modal)
    // =========================================================================

    private String getWsNetModePref()
    {
        String v = getSharedPreferences(PREFS, MODE_PRIVATE).getString("ws_net_mode", "auto");
        return ("ws".equals(v) || "all".equals(v)) ? v : "auto";
    }

    private int getWsCellIdPref()
    {
        return Math.max(0, getSharedPreferences(PREFS, MODE_PRIVATE).getInt("ws_cell_id", 0));
    }

    private String getWsProxyModePref()
    {
        String v = getSharedPreferences(PREFS, MODE_PRIVATE).getString("ws_proxy_mode", "auto");
        return ("none".equals(v) || "manual".equals(v)) ? v : "auto";
    }

    private String getWsManualProxyPref()
    {
        String v = getSharedPreferences(PREFS, MODE_PRIVATE).getString("ws_manual_proxy", "");
        return v != null ? v.trim() : "";
    }

    private int getWsConcurrencyPref()
    {
        int c = getSharedPreferences(PREFS, MODE_PRIVATE).getInt("ws_concurrency", 8);
        return Math.max(2, Math.min(12, c));
    }

    /** The one switch the Steam page shows: on = connect with the strategy below, off = direct, nothing else applied. */
    private boolean getWsAccelPref()
    {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("ws_accel", false);
    }

    String getEffectiveWorkshopProxy()
    {
        if (!getWsAccelPref()) return "";
        return LauncherBackend.resolveEffectiveWorkshopProxy(this, getWsProxyModePref(), getWsManualProxyPref());
    }

    private void syncWorkshopNetConfigToDisk()
    {
        boolean accel = getWsAccelPref();
        LauncherBackend.writeWorkshopNetConfig(
            this,
            accel ? getWsNetModePref() : "off",
            accel ? getWsCellIdPref() : 0,
            getEffectiveWorkshopProxy(),
            accel ? getWsConcurrencyPref() : 8
        );
    }

    private static String wsNetModeLabel(String mode)
    {
        if ("off".equals(mode)) return "直连（不加速）";
        if ("ws".equals(mode)) return "仅 WS-443";
        if ("all".equals(mode)) return "WS + TCP";
        return "WS-443 优先";
    }

    private static String wsCellIdLabel(int cellId)
    {
        switch (cellId)
        {
            case 0:   return "自动最近";
            case 140: return "上海";
            case 141: return "北京";
            case 142: return "广州";
            case 46:  return "香港";
            case 32:  return "东京";
            case 29:  return "新加坡";
            case 62:  return "洛杉矶";
            default:  return "区域 #" + cellId;
        }
    }

    private void refreshLocalWorkshopDirsAsync()
    {
        if (scanningWsLocalDirs) return;
        scanningWsLocalDirs = true;
        final Context appCtx = getApplicationContext();
        wsMetaLoader.execute(new Runnable()
        {
            @Override public void run()
            {
                try
                {
                    final java.util.Map<String, File> scanned = LauncherBackend.scanInstalledWorkshopDirs(appCtx);
                    localModDirBySteamId = scanned;
                    uiHandler.post(new Runnable()
                    {
                        @Override public void run()
                        {
                            if (!isFinishing() && !isDestroyed() && activeTab == TAB_WORKSHOP && wsQueueAdapter != null)
                            {
                                wsQueueAdapter.notifyDataSetChanged();
                                if (wsBrowser != null) wsBrowser.installedChanged();
                            }
                        }
                    });
                }
                finally
                {
                    scanningWsLocalDirs = false;
                }
            }
        });
    }

    private final Runnable wsMetaFlushRunnable = new Runnable()
    {
        @Override public void run()
        {
            wsMetaFlushScheduled = false;
            final List<String> batch = new ArrayList<String>(20);
            synchronized (wsMetaPendingIds)
            {
                java.util.Iterator<String> it = wsMetaPendingIds.iterator();
                while (it.hasNext() && batch.size() < 20)
                {
                    batch.add(it.next());
                    it.remove();
                }
                if (!wsMetaPendingIds.isEmpty())
                {
                    wsMetaFlushScheduled = true;
                    uiHandler.postDelayed(this, 280L);
                }
            }
            if (batch.isEmpty()) return;
            final String proxyUrl = getEffectiveWorkshopProxy();
            wsMetaLoader.execute(new Runnable()
            {
                @Override public void run()
                {
                    final java.util.Map<String, LauncherBackend.WorkshopPublicMeta> fetched =
                        LauncherBackend.fetchWorkshopPublicMetaBatch(batch, proxyUrl);
                    if (fetched == null || fetched.isEmpty()) return;
                    wsHydratedMeta.putAll(fetched);
                    uiHandler.post(new Runnable()
                    {
                        @Override public void run()
                        {
                            if (!isFinishing() && !isDestroyed() && activeTab == TAB_WORKSHOP)
                            {
                                if (wsQueueAdapter != null) wsQueueAdapter.notifyDataSetChanged();
                            }
                        }
                    });
                }
            });
        }
    };

    private void scheduleWorkshopMetaHydration(String id)
    {
        if (id == null || id.isEmpty() || wsHydratedMeta.containsKey(id) || !wsMetaQueriedIds.add(id)) return;
        synchronized (wsMetaPendingIds)
        {
            wsMetaPendingIds.add(id);
            if (!wsMetaFlushScheduled)
            {
                wsMetaFlushScheduled = true;
                uiHandler.postDelayed(wsMetaFlushRunnable, 200L);
            }
        }
    }

    private String mergedWsTitle(LauncherBackend.WorkshopItemInfo it)
    {
        LauncherBackend.WorkshopPublicMeta pub = wsHydratedMeta.get(it.id);
        if (it.title != null && !it.title.isEmpty() && !it.title.equals(it.id)) return it.title;
        if (pub != null && !pub.title.isEmpty()) return pub.title;
        return !it.title.isEmpty() ? it.title : it.id;
    }

    private String mergedWsPreviewUrl(LauncherBackend.WorkshopItemInfo it)
    {
        if (it.previewUrl != null && !it.previewUrl.isEmpty()) return it.previewUrl;
        LauncherBackend.WorkshopPublicMeta pub = wsHydratedMeta.get(it.id);
        return pub != null ? pub.previewUrl : "";
    }

    private String mergedWsTags(LauncherBackend.WorkshopItemInfo it)
    {
        if (it.tags != null && !it.tags.isEmpty()) return it.tags;
        LauncherBackend.WorkshopPublicMeta pub = wsHydratedMeta.get(it.id);
        return pub != null ? pub.tags : "";
    }

    private String mergedWsSummary(LauncherBackend.WorkshopItemInfo it)
    {
        if (it.summary != null && !it.summary.isEmpty()) return it.summary;
        LauncherBackend.WorkshopPublicMeta pub = wsHydratedMeta.get(it.id);
        return pub != null ? pub.summary : "";
    }

    private long mergedWsSize(LauncherBackend.WorkshopItemInfo it)
    {
        if (it.sizeBytes > 0L) return it.sizeBytes;
        LauncherBackend.WorkshopPublicMeta pub = wsHydratedMeta.get(it.id);
        return pub != null ? pub.sizeBytes : 0L;
    }

    private long mergedWsUpdated(LauncherBackend.WorkshopItemInfo it)
    {
        if (it.updatedSec > 0L) return it.updatedSec;
        LauncherBackend.WorkshopPublicMeta pub = wsHydratedMeta.get(it.id);
        return pub != null ? pub.updatedSec : 0L;
    }

    private long mergedWsSubs(LauncherBackend.WorkshopItemInfo it)
    {
        if (it.subscriptions > 0L) return it.subscriptions;
        LauncherBackend.WorkshopPublicMeta pub = wsHydratedMeta.get(it.id);
        return pub != null ? pub.subscriptions : 0L;
    }

    private static boolean isNumericVersionTag(String tag)
    {
        if (tag == null) return false;
        String s = tag.trim();
        int dot = s.indexOf('.');
        if (dot <= 0 || dot >= s.length() - 1) return false;
        for (int i = 0; i < s.length(); i++)
        {
            char c = s.charAt(i);
            if (i != dot && (c < '0' || c > '9')) return false;
        }
        return true;
    }

    private static String extractPrimaryVerTag(String tagsCsv)
    {
        if (tagsCsv == null || tagsCsv.isEmpty()) return "";
        String[] parts = tagsCsv.split(",");
        boolean hasVer = false;
        for (String p : parts)
        {
            String t = p.trim();
            if ("1.7".equals(t)) return "1.7";
            if (isNumericVersionTag(t)) hasVer = true;
        }
        return hasVer ? "old" : "";
    }

    boolean wsInstalled(String id) { return localModDirBySteamId.containsKey(id); }

    void showWsPane(String pane)
    {
        openPage(TAB_WORKSHOP, pane);
    }

    void loginFromDetail(String id)
    {
        openPage(new Page(TAB_WORKSHOP, "account", null), id);
    }

    private void renderWorkshopTab()
    {
        if (workshopViewportContainer == null) return;
        if (!wsWorkspaceBuilt)
        {
            buildWorkshopWorkspaceOnce();
        }
        updateWorkshopTabInPlace();
    }

    private void buildWorkshopWorkspaceOnce()
    {
        workshopViewportContainer.removeAllViews();
        final boolean phoneDev = isPhoneDevice();
        final boolean phonePort = isPhonePortrait();
        wsCompactSwitchRow = LauncherUi.row(this);
        String[] names = {"发现", "订阅", "下载", "更新", "账号"};
        for (int i = 0; i < names.length; ++i)
        {
            final String key = WS_PANES[i];
            TextView tab = wsTabs[i] = LauncherUi.text(this, names[i], 12.5f, pal.secondary, true);
            tab.setGravity(Gravity.CENTER);
            tab.setSingleLine(true);
            tab.setOnClickListener(v -> showWsPane(key));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,LauncherUi.dp(this, isShortHeight() ? 32 : 39),1f);
            if (i > 0) lp.leftMargin = LauncherUi.dp(this,4);
            wsCompactSwitchRow.addView(tab,lp);
        }
        TextView sources = LauncherUi.text(this,"模组源",12f,pal.accent,true);
        sources.setGravity(Gravity.CENTER);
        sources.setSingleLine(true);
        sources.setOnClickListener(v -> openModSources());
        wsCompactSwitchRow.addView(sources,new LinearLayout.LayoutParams(0,LauncherUi.dp(this,isShortHeight() ? 32 : 39),1.2f));
        workshopViewportContainer.addView(wsCompactSwitchRow);
        workshopViewportContainer.addView(LauncherUi.vGap(this,isShortHeight() ? 4 : 8));
        wsBrowser = new WorkshopBrowser(this,pal,isShortHeight(),wsDiscovery);

        // Account and network settings are scrollable independently of the queue.
        ScrollView leftScroll = new ScrollView(this);
        wsLeftScrollRef = leftScroll;
        leftScroll.setVerticalScrollBarEnabled(false);
        leftScroll.setFillViewport(true);
        LinearLayout leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout authCard = LauncherUi.groupCard(this, pal);
        guideTargetWsCard = authCard;
        wsAuthBadge = LauncherUi.tag(this, "未启动", pal.inputBg, pal.secondary);
        authCard.addView(cardHeader("01 // STEAM WORKSHOP SERVICE", "创意工坊服务", wsAuthBadge));
        authCard.addView(LauncherUi.fullDivider(this, pal));
        wsAuthBodySlot = new LinearLayout(this);
        wsAuthBodySlot.setOrientation(LinearLayout.VERTICAL);
        wsAuthBodySlot.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 14), LauncherUi.dp(this, 16), LauncherUi.dp(this, 14));
        authCard.addView(wsAuthBodySlot);
        leftCol.addView(authCard);
        leftCol.addView(LauncherUi.vGap(this, 12));

        LinearLayout netCard = LauncherUi.groupCard(this, pal);
        wsNetBadge = LauncherUi.tag(this, "待连接", pal.inputBg, pal.secondary);
        netCard.addView(cardHeader("02 // STEAM CONNECTION", "连接与加速", wsNetBadge));
        netCard.addView(LauncherUi.fullDivider(this, pal));
        wsNetBodySlot = new LinearLayout(this);
        wsNetBodySlot.setOrientation(LinearLayout.VERTICAL);
        wsNetBodySlot.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 12), LauncherUi.dp(this, 16), LauncherUi.dp(this, 14));
        netCard.addView(wsNetBodySlot);
        leftCol.addView(netCard);
        leftCol.addView(LauncherUi.vGap(this, 12));

        leftScroll.addView(leftCol, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // The download pane retains local filtering and the original install actions.
        final boolean shortH = isShortHeight();
        LinearLayout queueCard = LauncherUi.groupCard(this, pal);
        wsQueueCardRef = queueCard;
        wsQueueBusyTag = LauncherUi.tag(this, "处理中…", pal.greenTint, pal.green);
        wsQueueBusyTag.setVisibility(View.GONE);
        LinearLayout qHead = LauncherUi.row(this);
        qHead.setPadding(LauncherUi.dp(this, (shortH || phonePort) ? 14 : 18), LauncherUi.dp(this, shortH ? 6 : (phonePort ? 9 : 12)),
            LauncherUi.dp(this, (shortH || phonePort) ? 12 : 16), LauncherUi.dp(this, shortH ? 6 : (phonePort ? 7 : 8)));
        LinearLayout qHeadLeft = new LinearLayout(this);
        qHeadLeft.setOrientation(LinearLayout.VERTICAL);
        if (!shortH) qHeadLeft.addView(LauncherUi.kicker(this, pal, "03 // DOWNLOAD QUEUE"));
        wsQueueTitleTv = LauncherUi.text(this, "工坊队列 (0)", (shortH || phonePort) ? 15f : 16.5f, pal.label, true);
        if (!shortH) wsQueueTitleTv.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
        qHeadLeft.addView(wsQueueTitleTv);
        qHead.addView(qHeadLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        qHead.addView(wsQueueBusyTag);

        final LinearLayout wsToolsGroup = new LinearLayout(this);
        wsToolsGroup.setOrientation(LinearLayout.VERTICAL);
        final boolean toolsShown = phonePort ? wsPortraitToolsExpanded : (!shortH || wsShortToolsExpanded);
        if (phoneDev || shortH)
        {
            final boolean isPortToggle = phonePort;
            final TextView toggleToolsBtn = LauncherUi.neutralButton(this, pal, toolsShown ? "收起工具 ▴" : "链接/工具 ▾", null);
            toggleToolsBtn.setTextSize(11.5f);
            toggleToolsBtn.setPadding(LauncherUi.dp(this, 9), LauncherUi.dp(this, 4.5f), LauncherUi.dp(this, 9), LauncherUi.dp(this, 4.5f));
            toggleToolsBtn.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    boolean nowShown;
                    if (isPortToggle)
                    {
                        wsPortraitToolsExpanded = !wsPortraitToolsExpanded;
                        nowShown = wsPortraitToolsExpanded;
                    }
                    else
                    {
                        wsShortToolsExpanded = !wsShortToolsExpanded;
                        nowShown = wsShortToolsExpanded;
                    }
                    wsToolsGroup.setVisibility(nowShown ? View.VISIBLE : View.GONE);
                    toggleToolsBtn.setText(nowShown ? "收起工具 ▴" : "链接/工具 ▾");
                }
            });
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = LauncherUi.dp(this, 6);
            qHead.addView(toggleToolsBtn, tlp);
        }
        queueCard.addView(qHead);
        queueCard.addView(LauncherUi.fullDivider(this, pal));

        LinearLayout qPad = new LinearLayout(this);
        qPad.setOrientation(LinearLayout.VERTICAL);
        qPad.setPadding(LauncherUi.dp(this, (shortH || phonePort) ? 10 : 14), LauncherUi.dp(this, shortH ? 6 : (phonePort ? 8 : 10)),
            LauncherUi.dp(this, (shortH || phonePort) ? 10 : 14), LauncherUi.dp(this, shortH ? 5 : (phonePort ? 7 : 8)));

        // Link Paste + Parse Row + Action Toolbar (collapsible on phones to keep queue ListView tall)
        wsLinksEdit = LauncherUi.input(this, pal, phonePort ? "粘贴工坊模组链接、合集或数字 ID…" : "粘贴工坊模组链接、合集链接或数字 ID…", wsDraftLinks, false);
        attachDraftWatcher(wsLinksEdit, new DraftSink()
        {
            @Override public void accept(String v) { wsDraftLinks = v; }
        });
        TextView btnWsPaste = LauncherUi.neutralButton(this, pal, "粘贴", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                try
                {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0)
                    {
                        CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(LauncherActivity.this);
                        if (cs != null && wsLinksEdit != null) wsLinksEdit.setText(cs.toString());
                    }
                }
                catch (Throwable ignored) {}
            }
        });
        TextView btnWsParse = LauncherUi.primaryButton(this, pal, "解析添加", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                String txt = wsLinksEdit != null ? wsLinksEdit.getText().toString().trim() : "";
                if (txt.isEmpty()) { toast("请粘贴工坊链接或数字 ID"); return; }
                String curSt = (isProcessRunning(":workshop") && wsSnapshot != null && wsSnapshot.valid) ? wsSnapshot.sessionState : "";
                if (!"Online".equals(curSt))
                {
                    toast("请先在「账号」启动服务并登录 Steam");
                    return;
                }
                try
                {
                    org.json.JSONObject o = new org.json.JSONObject();
                    o.put("cmd", "add_links");
                    o.put("text", txt);
                    if (!LauncherBackend.sendWorkshopCommand(LauncherActivity.this, o)) { toast("提交失败，请重试"); return; }
                    wsDraftLinks = "";
                    if (wsLinksEdit != null) wsLinksEdit.setText("");
                }
                catch (Throwable ignored) {}
            }
        });
        if (phonePort)
        {
            wsLinksEdit.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f);
            wsLinksEdit.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 8), LauncherUi.dp(this, 12), LauncherUi.dp(this, 8));
            wsToolsGroup.addView(wsLinksEdit, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout addBtnsRow = LauncherUi.row(this);
            btnWsPaste.setTextSize(12.5f);
            btnWsPaste.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 7.5f), LauncherUi.dp(this, 10), LauncherUi.dp(this, 7.5f));
            btnWsParse.setTextSize(12.5f);
            btnWsParse.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 7.5f), LauncherUi.dp(this, 12), LauncherUi.dp(this, 7.5f));
            addBtnsRow.addView(btnWsPaste, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f));
            addBtnsRow.addView(LauncherUi.hGap(this, 8));
            addBtnsRow.addView(btnWsParse, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));
            LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            abLp.topMargin = LauncherUi.dp(this, 7);
            wsToolsGroup.addView(addBtnsRow, abLp);
        }
        else
        {
            LinearLayout addRow = LauncherUi.row(this);
            addRow.addView(wsLinksEdit, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            addRow.addView(LauncherUi.hGap(this, 6));
            addRow.addView(btnWsPaste);
            addRow.addView(LauncherUi.hGap(this, 6));
            addRow.addView(btnWsParse);
            wsToolsGroup.addView(addRow);
        }
        wsToolsGroup.addView(LauncherUi.vGap(this, (shortH || phonePort) ? 6 : 8));

        // Action Toolbar
        LinearLayout qToolRow = LauncherUi.row(this);
        wsDownloadBtn = LauncherUi.goldButton(this, pal, "下载已选 (0)", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                String curSt = (isProcessRunning(":workshop") && wsSnapshot != null && wsSnapshot.valid) ? wsSnapshot.sessionState : "";
                if (!"Online".equals(curSt)) { toast("请先登录 Steam"); return; }
                sendWsSimpleCmd("download_selected");
            }
        });
        wsCancelBtn = LauncherUi.destructiveButton(this, pal, "取消下载", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                sendWsSimpleCmd("cancel_downloads");
                toast("正在取消下载队列…");
            }
        });
        wsCancelBtn.setVisibility(View.GONE);
        TextView wsSelAllBtn = LauncherUi.neutralButton(this, pal, "全选/反选", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (!isProcessRunning(":workshop")) { toast("请先启动工坊服务"); return; }
                boolean anyUnselected = false;
                if (wsSnapshot != null)
                {
                    for (LauncherBackend.WorkshopItemInfo it : wsSnapshot.items)
                    {
                        if (!it.selected) { anyUnselected = true; break; }
                    }
                }
                try
                {
                    org.json.JSONObject o = new org.json.JSONObject();
                    o.put("cmd", "select_all");
                    o.put("selected", anyUnselected);
                    LauncherBackend.sendWorkshopCommand(LauncherActivity.this, o);
                }
                catch (Throwable ignored) {}
            }
        });
        TextView wsSelUpdBtn = LauncherUi.neutralButton(this, pal, "仅选可更", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (!isProcessRunning(":workshop")) { toast("请先启动工坊服务"); return; }
                sendWsSimpleCmd("select_updatable");
                toast("已勾选所有待装与有更新项");
            }
        });
        TextView wsClearIdleBtn = LauncherUi.neutralButton(this, pal, phoneDev ? "清闲置" : "清空闲置", new View.OnClickListener()
        {
            @Override public void onClick(View v) { sendWsSimpleCmd("clear_list"); }
        });
        TextView wsGoModsBtn = LauncherUi.tintedButton(this, pal, phoneDev ? "去排序 ›" : "去启用排序 ›", new View.OnClickListener()
        {
            @Override public void onClick(View v) { openPage(TAB_MODS, "active"); }
        });
        if (phoneDev)
        {
            TextView[] wsBarBtns = { wsDownloadBtn, wsCancelBtn, wsSelAllBtn, wsSelUpdBtn, wsClearIdleBtn, wsGoModsBtn };
            for (TextView b : wsBarBtns)
            {
                b.setTextSize(12f);
                b.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 6.5f), LauncherUi.dp(this, 10), LauncherUi.dp(this, 6.5f));
            }
        }
        qToolRow.addView(wsDownloadBtn);
        qToolRow.addView(LauncherUi.hGap(this, 6));
        qToolRow.addView(wsCancelBtn);
        qToolRow.addView(LauncherUi.hGap(this, 6));
        qToolRow.addView(wsSelAllBtn);
        qToolRow.addView(LauncherUi.hGap(this, 6));
        qToolRow.addView(wsSelUpdBtn);
        qToolRow.addView(LauncherUi.hGap(this, 6));
        qToolRow.addView(wsClearIdleBtn);
        qToolRow.addView(LauncherUi.hGap(this, 6));
        qToolRow.addView(wsGoModsBtn);
        qToolRow.addView(LauncherUi.hGap(this,6));
        qToolRow.addView(LauncherUi.neutralButton(this,pal,"清理续传缓存",v ->
            LauncherUi.showAppleDialog(this,"清理当前账号的续传缓存？",
                "中断的 Steam 分块下载可在重试时复用已校验的文件块。清理后要重新下载，不影响已安装的模组。",
                null,"清理",true,()->sendWsSimpleCmd("clear_resume"),"取消",null)));
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            qToolRow.addView(LauncherUi.hGap(this,6));
            qToolRow.addView(LauncherUi.neutralButton(this,pal,"开启下载通知",v -> {
                if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED)
                    toast("已开启下载通知");
                else requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 773);
            }));
        }
        wsToolsGroup.addView(scrollWrap(qToolRow));
        wsToolsGroup.addView(LauncherUi.vGap(this, (shortH || phonePort) ? 6 : 8));
        wsToolsGroup.setVisibility(toolsShown ? View.VISIBLE : View.GONE);
        qPad.addView(wsToolsGroup);

        // Search + Filter Chips Row
        LinearLayout searchRow = LauncherUi.row(this);
        wsSearchEdit = LauncherUi.input(this, pal, "搜索队列模组名 / ID / 标签…", wsSearchQuery, false);
        wsSearchEdit.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
        wsSearchEdit.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, shortH ? 4.5f : 6),
            LauncherUi.dp(this, 10), LauncherUi.dp(this, shortH ? 4.5f : 6));
        wsSearchEdit.addTextChangedListener(new TextWatcher()
        {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s)
            {
                String q = s != null ? s.toString() : "";
                if (!q.equals(wsSearchQuery))
                {
                    wsSearchQuery = q;
                    rebuildWorkshopFilteredList();
                }
            }
        });
        searchRow.addView(wsSearchEdit, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        searchRow.addView(LauncherUi.hGap(this, 6));
        searchRow.addView(LauncherUi.neutralButton(this, pal, "清空", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                wsSearchQuery = "";
                if (wsSearchEdit != null) wsSearchEdit.setText("");
                rebuildWorkshopFilteredList();
            }
        }));
        qPad.addView(searchRow);
        qPad.addView(LauncherUi.vGap(this, shortH ? 4 : 6));

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        wsFilterChipRow = LauncherUi.row(this);
        chipScroll.addView(wsFilterChipRow, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        qPad.addView(chipScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Live Status + Overall Queue Bar
        wsStatusBarWrap = new LinearLayout(this);
        wsStatusBarWrap.setOrientation(LinearLayout.VERTICAL);
        wsStatusBarWrap.setPadding(0, LauncherUi.dp(this, 7), 0, LauncherUi.dp(this, 2));
        wsStatusTv = LauncherUi.text(this, "", 12f, pal.accent, true);
        wsStatusTv.setSingleLine(true);
        wsStatusTv.setEllipsize(TextUtils.TruncateAt.END);
        wsStatusBarWrap.addView(wsStatusTv);
        wsOverallProgressBar = LauncherUi.appleProgressBar(this, pal);
        wsStatusBarWrap.addView(wsOverallProgressBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, LauncherUi.dp(this, 4)));
        wsStatusBarWrap.setVisibility(View.GONE);
        qPad.addView(wsStatusBarWrap);

        queueCard.addView(qPad);
        queueCard.addView(LauncherUi.fullDivider(this, pal));

        // Viewport-locked ListView Area (no 80-item cap!)
        FrameLayout listHost = new FrameLayout(this);
        wsQueueListView = new ListView(this);
        wsQueueListView.setDivider(null);
        wsQueueListView.setDividerHeight(0);
        wsQueueListView.setCacheColorHint(0);
        wsQueueListView.setScrollingCacheEnabled(false);
        wsQueueListView.setVerticalScrollBarEnabled(true);
        wsQueueListView.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        wsQueueAdapter = new WorkshopQueueAdapter();
        wsQueueListView.setAdapter(wsQueueAdapter);
        listHost.addView(wsQueueListView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        wsQueueEmptyTv = LauncherUi.text(this,
            "当前筛选下暂无模组。\n登录后可读取全部 Steam 订阅、粘贴工坊/合集链接或检查更新。",
            12.5f, pal.secondary, false);
        wsQueueEmptyTv.setGravity(Gravity.CENTER);
        wsQueueEmptyTv.setLineSpacing(LauncherUi.dp(this, 4), 1f);
        wsQueueEmptyTv.setPadding(LauncherUi.dp(this, 24), LauncherUi.dp(this, 28), LauncherUi.dp(this, 24), LauncherUi.dp(this, 28));
        listHost.addView(wsQueueEmptyTv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        queueCard.addView(listHost, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout host = new FrameLayout(this);
        host.addView(wsBrowser.root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        host.addView(leftScroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        host.addView(queueCard, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        workshopViewportContainer.addView(host, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        wsWorkspaceBuilt = true;
        lastWsAuthFingerprint = "";
        lastWsAuthState = "";
    }

    private static boolean isViewDescendantOf(View v, View root)
    {
        if (v == null || root == null) return false;
        android.view.ViewParent p = v.getParent();
        while (p instanceof View)
        {
            if (p == root) return true;
            p = p.getParent();
        }
        return false;
    }

    private void clearFocusAndHideKeyboard(View anchor)
    {
        View target = getCurrentFocus();
        if (target == null) target = anchor;
        if (target != null)
        {
            target.clearFocus();
            try
            {
                android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(target.getWindowToken(), 0);
            }
            catch (Throwable ignored) {}
        }
        if (anchor != null && anchor != target) anchor.clearFocus();
    }

    private void openSteamAuthenticatorApp()
    {
        try
        {
            Intent i = getPackageManager().getLaunchIntentForPackage("com.valvesoftware.android.steam.community");
            if (i != null)
            {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            }
        }
        catch (Throwable ignored) {}
        toast("未检测到官方 Steam 手机 App，请先安装或手动打开查看令牌码");
    }

    private void openQrUrlDirectly(String url)
    {
        if (url == null || !url.startsWith("https://"))
        {
            toast("扫码直链暂未就绪");
            return;
        }
        try
        {
            Intent steamIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            steamIntent.setPackage("com.valvesoftware.android.steam.community");
            steamIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(steamIntent);
            return;
        }
        catch (Throwable ignored) {}
        try
        {
            Intent webIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            webIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(webIntent);
            return;
        }
        catch (Throwable ignored) {}
        copyToClipboard(url);
        toast("未找到可直接打开的应用，已复制扫码链接");
    }

    private void updateWorkshopTabInPlace()
    {
        if (!wsWorkspaceBuilt) return;
        boolean svcRunning = isProcessRunning(":workshop");
        LauncherBackend.WorkshopStateSnapshot snap = wsSnapshot != null ? wsSnapshot : LauncherBackend.readWorkshopState(this);
        String st = (svcRunning && snap.valid) ? snap.sessionState : (svcRunning ? "Connecting" : "Off");

        // The account form must not be rebuilt during a download progress tick.
        String badgeTxt;
        int badgeBg, badgeFg;
        if (!svcRunning) { badgeTxt = "未启动"; badgeBg = pal.inputBg; badgeFg = pal.secondary; }
        else if ("Online".equals(st)) { badgeTxt = "已登录"; badgeBg = pal.greenTint; badgeFg = pal.green; }
        else if ("NeedCode".equals(st) || "WaitingApproval".equals(st)) { badgeTxt = "需验证"; badgeBg = pal.orangeTint; badgeFg = pal.orange; }
        else if ("Authenticating".equals(st)) { badgeTxt = "验证中"; badgeBg = pal.accentTint; badgeFg = pal.accent; }
        else if ("LoggingOn".equals(st)) { badgeTxt = "登录中"; badgeBg = pal.accentTint; badgeFg = pal.accent; }
        else if ("SignedOut".equals(st)) { badgeTxt = "待登录"; badgeBg = pal.accentTint; badgeFg = pal.accent; }
        else { badgeTxt = "连接中"; badgeBg = pal.accentTint; badgeFg = pal.accent; }

        if (wsAuthBadge != null)
        {
            wsAuthBadge.setText(badgeTxt);
            wsAuthBadge.setTextColor(badgeFg);
            wsAuthBadge.setBackground(LauncherUi.roundRect(this, badgeBg, 0, 99f));
        }

        String authFp = svcRunning + "|" + st + "|" + snap.account + "|" + snap.qrUrl + "|"
            + snap.codePrompt + "|" + snap.connectPhase + "|" + snap.message;
        boolean editingAuth = (getCurrentFocus() instanceof EditText) && isViewDescendantOf(getCurrentFocus(), wsAuthBodySlot);
        boolean stateChanged = !st.equals(lastWsAuthState);
        if ("account".equals(compactWsPane) && wsAuthBodySlot != null && !authFp.equals(lastWsAuthFingerprint) && (stateChanged || !editingAuth))
        {
            lastWsAuthFingerprint = authFp;
            lastWsAuthState = st;
            populateWorkshopAuthBody(wsAuthBodySlot, svcRunning, snap, st);
        }

        // 2. Connection Card & Telemetry
        if ("account".equals(compactWsPane)) populateWorkshopNetBody(svcRunning, snap, st);

        boolean showQueue = "queue".equals(compactWsPane);
        wsLeftScrollRef.setVisibility("account".equals(compactWsPane) ? View.VISIBLE : View.GONE);
        wsQueueCardRef.setVisibility(showQueue ? View.VISIBLE : View.GONE);
        for (int i = 0; i < WS_PANES.length; i++) styleCompactSwitchPill(wsTabs[i], WS_PANES[i].equals(compactWsPane));
        int pending = 0;
        for (LauncherBackend.WorkshopItemInfo it : snap.items)
            if ("Queued".equals(it.state) || "Downloading".equals(it.state) || "Installing".equals(it.state)) pending++;
        wsTabs[2].setText(pending > 0 && svcRunning ? "下载 " + Math.min(pending,99) : "下载");
        int updates = LauncherBackend.countWorkshopOutdated(snap);
        wsTabs[3].setText(updates > 0 && svcRunning ? "更新 " + Math.min(updates,99) : "更新");
        wsTabs[4].setText("Online".equals(st) ? "账号 ●" : "NeedCode".equals(st) ? "验证" : "账号");
        wsBrowser.show(compactWsPane, snap, "Online".equals(st));
        if (!showQueue) return;

        // 4. Queue Header / Toolbar / Filter Chips / Status / ListView
        updateWorkshopQueueHeaderAndToolbar(snap, svcRunning, st);
        rebuildWorkshopFilterChips(snap);
        rebuildWorkshopFilteredList();
    }

    private void populateWorkshopAuthBody(LinearLayout authBody, boolean svcRunning, LauncherBackend.WorkshopStateSnapshot snap, String st)
    {
        authBody.removeAllViews();
        if (!svcRunning)
        {
            TextView intro = LauncherUi.text(this,
                "Steam 创意工坊独立后台进程 (:workshop)：\n• 支持手机 Steam 扫码 / 账密 + 5 位离线令牌码登录（记住登录态）\n• 支持显示模组 16:9 缩略图、简介、版本标签与单选重试\n• 内置 WS-443 直连优化、区域节点与系统/手动代理切换\n• 下载完自动运行 ModPrep v16 预编译并刷新模组库",
                12f, pal.secondary, false);
            intro.setLineSpacing(LauncherUi.dp(this, 3.5f), 1f);
            authBody.addView(intro);
            authBody.addView(LauncherUi.vGap(this, 12));
            authBody.addView(LauncherUi.goldButton(this, pal, "启动工坊服务并连接 Steam", new View.OnClickListener()
            {
                @Override public void onClick(View v) { startWorkshopService(); }
            }));
            if (snap.valid && !snap.message.isEmpty())
            {
                authBody.addView(LauncherUi.vGap(this, 8));
                authBody.addView(LauncherUi.text(this, "上次状态：" + snap.message, 11.5f, pal.orange, false));
            }
        }
        else if ("Online".equals(st))
        {
            authBody.addView(LauncherUi.text(this, "当前账号：" + (!snap.account.isEmpty() ? snap.account : "Steam 用户"), 14f, pal.label, true));
            TextView onlineHint = LauncherUi.text(this, "凭据已加密保存；支持一键读取全量订阅与检查已装更新。", 11.5f, pal.secondary, false);
            onlineHint.setPadding(0, LauncherUi.dp(this, 4), 0, LauncherUi.dp(this, 10));
            authBody.addView(onlineHint);

            LinearLayout r1 = LauncherUi.row(this);
            r1.addView(LauncherUi.tintedButton(this, pal, "读取我的订阅", new View.OnClickListener()
            {
                @Override public void onClick(View v) { showWsPane("subscriptions"); }
            }));
            r1.addView(LauncherUi.hGap(this, 6));
            r1.addView(LauncherUi.primaryButton(this, pal, "检查已装更新", new View.OnClickListener()
            {
                @Override public void onClick(View v) { showWsPane("updates"); }
            }));
            authBody.addView(scrollWrap(r1));
            authBody.addView(LauncherUi.vGap(this, 8));

            LinearLayout r2 = LauncherUi.row(this);
            r2.addView(LauncherUi.neutralButton(this, pal, "退出登录", new View.OnClickListener()
            {
                @Override public void onClick(View v) { sendWsSimpleCmd("sign_out"); toast("已注销 Steam 登录态"); }
            }));
            r2.addView(LauncherUi.hGap(this, 6));
            r2.addView(LauncherUi.destructiveButton(this, pal, "关闭后台服务", new View.OnClickListener()
            {
                @Override public void onClick(View v) { stopWorkshopService(); }
            }));
            authBody.addView(scrollWrap(r2));
        }
        else if ("NeedCode".equals(st))
        {
            authBody.addView(LauncherUi.text(this, !snap.codePrompt.isEmpty() ? snap.codePrompt : "请输入 Steam Guard 令牌验证码：", 13f, pal.label, true));
            TextView codeTip = LauncherUi.text(this,
                "单手机用法：点下方「打开 Steam App」→ 令牌 →「显示 Steam 令牌代码」，记住或复制 5 位动态码切回输入（离线可用，不依赖推送）。",
                11.5f, pal.secondary, false);
            codeTip.setLineSpacing(LauncherUi.dp(this, 3f), 1f);
            codeTip.setPadding(0, LauncherUi.dp(this, 5), 0, LauncherUi.dp(this, 8));
            authBody.addView(codeTip);

            final EditText etCode = LauncherUi.input(this, pal, "5 位令牌或邮箱验证码", wsDraftCode, false);
            etCode.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
            attachDraftWatcher(etCode, new DraftSink()
            {
                @Override public void accept(String v) { wsDraftCode = v; }
            });
            authBody.addView(etCode, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            authBody.addView(LauncherUi.vGap(this, 10));
            LinearLayout cr = LauncherUi.row(this);
            cr.addView(LauncherUi.goldButton(this, pal, "提交验证码", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    String c = etCode.getText().toString().trim();
                    if (c.isEmpty()) { toast("请输入验证码"); return; }
                    clearFocusAndHideKeyboard(etCode);
                    try
                    {
                        org.json.JSONObject o = new org.json.JSONObject();
                        o.put("cmd", "submit_code");
                        o.put("code", c);
                        LauncherBackend.sendWorkshopCommand(LauncherActivity.this, o);
                        wsDraftCode = "";
                        toast("正在校验令牌验证码…");
                    }
                    catch (Throwable ignored) {}
                }
            }));
            cr.addView(LauncherUi.hGap(this, 6));
            cr.addView(LauncherUi.tintedButton(this, pal, "打开 Steam App", new View.OnClickListener()
            {
                @Override public void onClick(View v) { openSteamAuthenticatorApp(); }
            }));
            cr.addView(LauncherUi.hGap(this, 6));
            cr.addView(LauncherUi.neutralButton(this, pal, "返回", new View.OnClickListener()
            {
                @Override public void onClick(View v) { clearFocusAndHideKeyboard(etCode); sendWsSimpleCmd("restart_auth"); }
            }));
            authBody.addView(scrollWrap(cr));
        }
        else if ("WaitingApproval".equals(st))
        {
            authBody.addView(LauncherUi.text(this, "等待手机 Steam App 确认登录…", 14f, pal.label, true));
            TextView wHint = LauncherUi.text(this,
                "请在手机 Steam App 中点击批准；若一直收不到推送弹窗，可直接点「改输 5 位动态码」。",
                12f, pal.secondary, false);
            wHint.setLineSpacing(LauncherUi.dp(this, 3f), 1f);
            wHint.setPadding(0, LauncherUi.dp(this, 6), 0, LauncherUi.dp(this, 10));
            authBody.addView(wHint);
            LinearLayout wr = LauncherUi.row(this);
            wr.addView(LauncherUi.tintedButton(this, pal, "打开 Steam App", new View.OnClickListener()
            {
                @Override public void onClick(View v) { openSteamAuthenticatorApp(); }
            }));
            wr.addView(LauncherUi.hGap(this, 6));
            wr.addView(LauncherUi.goldButton(this, pal, "改输 5 位动态码", new View.OnClickListener()
            {
                @Override public void onClick(View v) { sendWsSimpleCmd("switch_to_code"); toast("正在切换为 5 位动态码验证…"); }
            }));
            wr.addView(LauncherUi.hGap(this, 6));
            wr.addView(LauncherUi.neutralButton(this, pal, "取消返回", new View.OnClickListener()
            {
                @Override public void onClick(View v) { sendWsSimpleCmd("restart_auth"); }
            }));
            authBody.addView(scrollWrap(wr));
        }
        else if ("Authenticating".equals(st))
        {
            String authPhase = !snap.connectPhase.isEmpty() ? snap.connectPhase : "正在向 Steam 验证账号密码…";
            authBody.addView(LauncherUi.text(this, authPhase, 13.5f, pal.label, true));
            TextView authSub = LauncherUi.text(this,
                "验证通过后会自动进入令牌验证；若 15 秒无响应会自动超时并标记异常节点。",
                11.5f, pal.secondary, false);
            authSub.setLineSpacing(LauncherUi.dp(this, 3f), 1f);
            authSub.setPadding(0, LauncherUi.dp(this, 6), 0, LauncherUi.dp(this, 10));
            authBody.addView(authSub);
            LinearLayout ar = LauncherUi.row(this);
            ar.addView(LauncherUi.neutralButton(this, pal, "取消返回", new View.OnClickListener()
            {
                @Override public void onClick(View v) { sendWsSimpleCmd("restart_auth"); }
            }));
            ar.addView(LauncherUi.hGap(this, 8));
            ar.addView(LauncherUi.tintedButton(this, pal, getWsAccelPref() ? "换节点重连" : "重新连接", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    sendWsSimpleCmd("switch_node");
                    toast(getWsAccelPref() ? "正在切换至下一个高速节点…" : "正在重新连接 Steam（未启用加速）…");
                }
            }));
            authBody.addView(scrollWrap(ar));
        }
        else if ("SignedOut".equals(st))
        {
            android.graphics.Bitmap qrBmp = (snap.qrSize > 0 && !snap.qrBits.isEmpty())
                ? LauncherBackend.renderQrMatrixBitmap(snap.qrSize, snap.qrBits, LauncherUi.dp(this, 168))
                : null;
            LinearLayout qrBox = new LinearLayout(this);
            qrBox.setOrientation(LinearLayout.VERTICAL);
            qrBox.setGravity(Gravity.CENTER_HORIZONTAL);
            qrBox.setBackground(LauncherUi.roundRect(this, pal.inputBg, pal.cardBorder, 12f));
            qrBox.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 12), LauncherUi.dp(this, 12), LauncherUi.dp(this, 10));

            if (qrBmp != null)
            {
                ImageView qrIv = new ImageView(this);
                qrIv.setImageBitmap(qrBmp);
                qrIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                FrameLayout qrFrame = new FrameLayout(this);
                qrFrame.setBackground(LauncherUi.roundRect(this, 0xFFFFFFFF, 0, 10f));
                qrFrame.setPadding(LauncherUi.dp(this, 6), LauncherUi.dp(this, 6), LauncherUi.dp(this, 6), LauncherUi.dp(this, 6));
                qrFrame.addView(qrIv, new FrameLayout.LayoutParams(LauncherUi.dp(this, 152), LauncherUi.dp(this, 152)));
                LinearLayout.LayoutParams qflp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                qflp.gravity = Gravity.CENTER_HORIZONTAL;
                qrBox.addView(qrFrame, qflp);
                TextView qrCap = LauncherUi.text(this, "另一台手机打开 Steam App → 令牌 → 扫码登录", 11.5f, pal.label, true);
                qrCap.setPadding(0, LauncherUi.dp(this, 8), 0, 0);
                qrBox.addView(qrCap);
                if (!snap.qrUrl.isEmpty())
                {
                    final String qrChallenge = snap.qrUrl;
                    LinearLayout qAct = LauncherUi.row(this);
                    qAct.setGravity(Gravity.CENTER_HORIZONTAL);
                    qAct.addView(LauncherUi.tintedButton(this, pal, "本机直链打开", new View.OnClickListener()
                    {
                        @Override public void onClick(View v) { openQrUrlDirectly(qrChallenge); }
                    }));
                    qAct.addView(LauncherUi.hGap(this, 6));
                    qAct.addView(LauncherUi.neutralButton(this, pal, "复制扫码链接", new View.OnClickListener()
                    {
                        @Override public void onClick(View v) { copyToClipboard(qrChallenge); toast("已复制扫码直链"); }
                    }));
                    qrBox.addView(LauncherUi.vGap(this, 6));
                    qrBox.addView(scrollWrap(qAct));
                }
            }
            else
            {
                qrBox.addView(LauncherUi.text(this, "正在向 Steam 请求登录二维码…", 12.5f, pal.secondary, true));
            }
            authBody.addView(qrBox);
            authBody.addView(LauncherUi.vGap(this, 10));

            authBody.addView(LauncherUi.text(this, "单手机推荐 · Steam 账号密码登录：", 12f, pal.secondary, true));
            authBody.addView(LauncherUi.vGap(this, 6));
            final EditText etUser = LauncherUi.input(this, pal, "Steam 账号名", wsDraftAccount, false);
            attachDraftWatcher(etUser, new DraftSink()
            {
                @Override public void accept(String v) { wsDraftAccount = v; }
            });
            authBody.addView(etUser, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            authBody.addView(LauncherUi.vGap(this, 8));

            final EditText etPass = LauncherUi.input(this, pal, "Steam 密码（仅本次使用，不落盘）", wsDraftPassword, true);
            attachDraftWatcher(etPass, new DraftSink()
            {
                @Override public void accept(String v) { wsDraftPassword = v; }
            });
            authBody.addView(etPass, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            authBody.addView(LauncherUi.vGap(this, 8));

            authBody.addView(LauncherUi.text(this, "令牌验证方式：", 11.5f, pal.secondary, true));
            authBody.addView(LauncherUi.vGap(this, 4));
            LinearLayout modeSeg = LauncherUi.segmentedControl(
                this,
                pal,
                new String[] { "5 位动态码(单机推荐)", "App 一键批准" },
                new String[] { "code", "approve" },
                wsPreferCode ? "code" : "approve",
                true,
                new LauncherUi.SegmentListener()
                {
                    @Override public void onSelect(String value)
                    {
                        wsPreferCode = "code".equals(value);
                    }
                }
            );
            authBody.addView(modeSeg, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            authBody.addView(LauncherUi.vGap(this, 10));

            LinearLayout pr = LauncherUi.row(this);
            pr.addView(LauncherUi.primaryButton(this, pal, "账密登录", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    String u = etUser.getText().toString().trim();
                    String pw = etPass.getText().toString();
                    if (u.isEmpty() || pw.isEmpty()) { toast("请输入账号与密码"); return; }
                    clearFocusAndHideKeyboard(etPass);
                    try
                    {
                        org.json.JSONObject o = new org.json.JSONObject();
                        o.put("cmd", "login_password");
                        o.put("account", u);
                        o.put("password", pw);
                        o.put("preferCode", wsPreferCode);
                        LauncherBackend.sendWorkshopCommand(LauncherActivity.this, o);
                        wsDraftPassword = "";
                        toast(wsPreferCode ? "正在验证账号，稍后输入 5 位令牌码…" : "正在验证账号，请在 Steam App 中批准…");
                    }
                    catch (Throwable ignored) {}
                }
            }));
            pr.addView(LauncherUi.hGap(this, 6));
            pr.addView(LauncherUi.neutralButton(this, pal, "刷新二维码", new View.OnClickListener()
            {
                @Override public void onClick(View v) { clearFocusAndHideKeyboard(etPass); sendWsSimpleCmd("restart_auth"); }
            }));
            pr.addView(LauncherUi.hGap(this, 6));
            pr.addView(LauncherUi.destructiveButton(this, pal, "停止", new View.OnClickListener()
            {
                @Override public void onClick(View v) { stopWorkshopService(); }
            }));
            authBody.addView(scrollWrap(pr));
        }
        else
        {
            String phaseTxt = !snap.connectPhase.isEmpty() ? snap.connectPhase : ("LoggingOn".equals(st)
                ? ("正在使用已保存凭据登录 " + snap.account + "…")
                : (getWsAccelPref() ? "正在竞速测速并连接最优 Steam WS-443 节点…" : "正在连接 Steam（未启用加速，不做节点测速）…"));
            authBody.addView(LauncherUi.text(this, phaseTxt, 13f, pal.label, true));
            authBody.addView(LauncherUi.vGap(this, 10));
            LinearLayout cr = LauncherUi.row(this);
            cr.addView(LauncherUi.tintedButton(this, pal, getWsAccelPref() ? "换节点重连" : "重新连接", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    sendWsSimpleCmd("switch_node");
                    toast(getWsAccelPref() ? "正在切换至下一个高速节点…" : "正在重新连接 Steam（未启用加速）…");
                }
            }));
            cr.addView(LauncherUi.hGap(this, 8));
            cr.addView(LauncherUi.destructiveButton(this, pal, "停止服务", new View.OnClickListener()
            {
                @Override public void onClick(View v) { stopWorkshopService(); }
            }));
            authBody.addView(cr);
        }

        if (svcRunning && !snap.message.isEmpty())
        {
            TextView mTv = LauncherUi.text(this, snap.message, 11.5f, pal.orange, false);
            mTv.setPadding(0, LauncherUi.dp(this, 8), 0, 0);
            authBody.addView(mTv);
        }
    }

    private void populateWorkshopNetBody(final boolean svcRunning, LauncherBackend.WorkshopStateSnapshot snap, String st)
    {
        if (wsNetBodySlot == null) return;
        final boolean accelOn = getWsAccelPref();
        String activeMode = accelOn ? getWsNetModePref() : "off";
        int activeCell = accelOn ? getWsCellIdPref() : 0;
        int activeConc = accelOn ? getWsConcurrencyPref() : 8;
        String effProxy = getEffectiveWorkshopProxy();

        if (wsNetBadge != null)
        {
            String bTxt;
            int bBg, bFg;
            if (svcRunning && snap.valid && !snap.connectedHost.isEmpty())
            {
                bTxt = snap.connectedPingMs > 0 ? (snap.connectedPingMs + " ms") : "已连 CM";
                if (snap.connectedPingMs > 0 && snap.connectedPingMs <= 160)
                {
                    bBg = pal.greenTint; bFg = pal.green;
                }
                else
                {
                    bBg = pal.accentTint; bFg = pal.accent;
                }
            }
            else if (svcRunning)
            {
                bTxt = getWsAccelPref() ? "测速中" : "连接中"; bBg = pal.orangeTint; bFg = pal.orange;
            }
            else
            {
                bTxt = getWsAccelPref() ? ("加速 · " + wsNetModeLabel(activeMode)) : "加速关 · 直连";
                bBg = pal.inputBg; bFg = pal.secondary;
            }
            wsNetBadge.setText(bTxt);
            wsNetBadge.setTextColor(bFg);
            wsNetBadge.setBackground(LauncherUi.roundRect(this, bBg, 0, 99f));
        }

        wsNetBodySlot.removeAllViews();
        String cmLine;
        if (svcRunning && snap.valid && !snap.connectedHost.isEmpty())
        {
            cmLine = "CM 节点：" + snap.connectedHost + (snap.connectedPingMs > 0 ? (" (" + snap.connectedPingMs + " ms)") : "");
        }
        else if (svcRunning && snap.valid && !snap.connectPhase.isEmpty())
        {
            cmLine = "状态：" + snap.connectPhase;
        }
        else
        {
            cmLine = getWsAccelPref()
                ? "CM 节点：等待连接（多节点 TCP 测速优选）"
                : "CM 节点：直连 Steam（未启用加速，不测速选节点）";
        }
        if (svcRunning && snap.valid && !snap.cdnHost.isEmpty())
        {
            cmLine += "\nCDN 分发：" + snap.cdnHost;
        }
        TextView nodeTv = LauncherUi.text(this, cmLine, 12f, pal.label, true);
        nodeTv.setLineSpacing(LauncherUi.dp(this, 3), 1f);
        wsNetBodySlot.addView(nodeTv);

        String proxyDesc = getWsAccelPref() ? (effProxy.isEmpty() ? "直连" : effProxy) : "直连（加速关闭）";
        String cfgLine = "加速：" + (getWsAccelPref() ? "开" : "关")
            + " · 策略：" + wsNetModeLabel(activeMode)
            + " · 区域：" + wsCellIdLabel(activeCell)
            + " · " + activeConc + " 并发"
            + "\n网络：" + proxyDesc;
        TextView cfgTv = LauncherUi.text(this, cfgLine, 11.5f, pal.secondary, false);
        cfgTv.setLineSpacing(LauncherUi.dp(this, 3), 1f);
        cfgTv.setPadding(0, LauncherUi.dp(this, 6), 0, LauncherUi.dp(this, 10));
        wsNetBodySlot.addView(cfgTv);

        final boolean accelNow = getWsAccelPref();
        LinearLayout accelRow = LauncherUi.row(this);
        accelRow.setPadding(0, 0, 0, LauncherUi.dp(this, 10));
        accelRow.addView(LauncherUi.tintedButton(this, pal,
            accelNow ? "Steam 加速：已启用 · 点此关闭" : "Steam 加速：已关闭 · 点此启用",
            new View.OnClickListener()
            {
                @Override public void onClick(View v) { toggleWsAccel(!accelNow); }
            }));
        wsNetBodySlot.addView(accelRow);

        LinearLayout btnRow = LauncherUi.row(this);
        btnRow.addView(LauncherUi.tintedButton(this, pal,
            !svcRunning ? "立即连接" : (getWsAccelPref() ? "换节点重连" : "重新连接"),
            new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (!svcRunning)
                {
                    startWorkshopService();
                }
                else
                {
                    sendWsSimpleCmd("switch_node");
                    toast(getWsAccelPref() ? "正在切换 Steam CM 节点并测速重连…" : "正在重新连接 Steam（未启用加速）…");
                }
            }
        }));
        btnRow.addView(LauncherUi.hGap(this, 8));
        btnRow.addView(LauncherUi.neutralButton(this, pal, "连接优化", new View.OnClickListener()
        {
            @Override public void onClick(View v) { showWorkshopNetConfigDialog(); }
        }));
        wsNetBodySlot.addView(btnRow);
    }

    private void updateWorkshopQueueHeaderAndToolbar(LauncherBackend.WorkshopStateSnapshot snap, boolean svcRunning, String st)
    {
        int total = snap.items.size();
        int chosen = 0;
        for (LauncherBackend.WorkshopItemInfo it : snap.items)
        {
            if (it.selected) chosen++;
        }
        if (wsQueueTitleTv != null) wsQueueTitleTv.setText("工坊队列（" + total + "）");
        if (wsDownloadBtn != null) wsDownloadBtn.setText("下载已选 (" + chosen + ")");
        if (wsCancelBtn != null) wsCancelBtn.setVisibility((svcRunning && snap.busy) ? View.VISIBLE : View.GONE);
        if (wsQueueBusyTag != null)
        {
            if (svcRunning && snap.busy)
            {
                long spd = computeWorkshopActiveSpeed(snap);
                String spdStr = LauncherBackend.formatSpeed(spd);
                wsQueueBusyTag.setText(!spdStr.isEmpty() ? spdStr : "处理中…");
                wsQueueBusyTag.setVisibility(View.VISIBLE);
            }
            else
            {
                wsQueueBusyTag.setVisibility(View.GONE);
            }
        }
        if (wsStatusBarWrap != null && wsStatusTv != null && wsOverallProgressBar != null)
        {
            boolean hasStatus = !snap.status.isEmpty() || (svcRunning && snap.busy);
            if (hasStatus)
            {
                wsStatusBarWrap.setVisibility(View.VISIBLE);
                StringBuilder sb = new StringBuilder();
                if (!snap.status.isEmpty()) sb.append(snap.status);
                else sb.append("后台下载队列运行中…");
                if (snap.queueTotal > 0) sb.append(" · ").append(snap.queueDone).append('/').append(snap.queueTotal);
                String spdStr = LauncherBackend.formatSpeed(computeWorkshopActiveSpeed(snap));
                if (!spdStr.isEmpty()) sb.append(" · ").append(spdStr);
                wsStatusTv.setText(sb.toString());

                int pct = computeWorkshopOverallPercent(snap);
                if (svcRunning && snap.busy)
                {
                    wsOverallProgressBar.setVisibility(View.VISIBLE);
                    wsOverallProgressBar.setProgress(pct >= 0 ? pct : 6);
                }
                else
                {
                    wsOverallProgressBar.setVisibility(View.GONE);
                }
            }
            else
            {
                wsStatusBarWrap.setVisibility(View.GONE);
            }
        }
    }

    private void rebuildWorkshopFilterChips(LauncherBackend.WorkshopStateSnapshot snap)
    {
        if (wsFilterChipRow == null) return;
        wsFilterChipRow.removeAllViews();
        int allCnt = snap.items.size();
        int updCnt = 0, instCnt = 0, actCnt = 0, selCnt = 0;
        for (LauncherBackend.WorkshopItemInfo it : snap.items)
        {
            if ("Unknown".equals(it.state) || "Outdated".equals(it.state) || "Failed".equals(it.state)) updCnt++;
            if ("Installed".equals(it.state) || "Done".equals(it.state)) instCnt++;
            if ("Downloading".equals(it.state) || "Installing".equals(it.state) || "Queued".equals(it.state)) actCnt++;
            if (it.selected) selCnt++;
        }

        boolean phone = isPhoneDevice();
        String[] keys = { "all", "updatable", "installed", "active", "selected" };
        String[] labels = phone ? new String[] {
            "全部(" + allCnt + ")",
            "待更(" + updCnt + ")",
            "已装(" + instCnt + ")",
            "下载(" + actCnt + ")",
            "已选(" + selCnt + ")"
        } : new String[] {
            "全部 (" + allCnt + ")",
            "待装/更新 (" + updCnt + ")",
            "已安装 (" + instCnt + ")",
            "下载中 (" + actCnt + ")",
            "已选 (" + selCnt + ")"
        };
        for (int i = 0; i < keys.length; i++)
        {
            final String mode = keys[i];
            boolean on = mode.equals(wsFilterMode);
            TextView chip = LauncherUi.text(this, labels[i], phone ? 11f : 11.5f, on ? 0xFFFFFFFF : pal.secondary, true);
            chip.setBackground(LauncherUi.roundRect(this, on ? pal.accent : pal.inputBg, on ? 0 : pal.cardBorder, 99f));
            chip.setPadding(LauncherUi.dp(this, phone ? 8 : 10), LauncherUi.dp(this, phone ? 4.5f : 5), LauncherUi.dp(this, phone ? 8 : 10), LauncherUi.dp(this, phone ? 4.5f : 5));
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (!mode.equals(wsFilterMode))
                    {
                        wsFilterMode = mode;
                        rebuildWorkshopFilterChips(wsSnapshot != null ? wsSnapshot : LauncherBackend.readWorkshopState(LauncherActivity.this));
                        rebuildWorkshopFilteredList();
                    }
                }
            });
            wsFilterChipRow.addView(chip);
            if (i < keys.length - 1) wsFilterChipRow.addView(LauncherUi.hGap(this, phone ? 4 : 6));
        }
    }

    private void rebuildWorkshopFilteredList()
    {
        wsFilteredItems.clear();
        LauncherBackend.WorkshopStateSnapshot snap = wsSnapshot != null ? wsSnapshot : new LauncherBackend.WorkshopStateSnapshot();
        String q = wsSearchQuery != null ? wsSearchQuery.trim().toLowerCase(Locale.US) : "";
        for (LauncherBackend.WorkshopItemInfo it : snap.items)
        {
            if ("updatable".equals(wsFilterMode))
            {
                if (!("Unknown".equals(it.state) || "Outdated".equals(it.state) || "Failed".equals(it.state))) continue;
            }
            else if ("installed".equals(wsFilterMode))
            {
                if (!("Installed".equals(it.state) || "Done".equals(it.state))) continue;
            }
            else if ("active".equals(wsFilterMode))
            {
                if (!("Downloading".equals(it.state) || "Installing".equals(it.state) || "Queued".equals(it.state))) continue;
            }
            else if ("selected".equals(wsFilterMode))
            {
                if (!it.selected) continue;
            }
            if (!q.isEmpty())
            {
                String t = mergedWsTitle(it).toLowerCase(Locale.US);
                String idL = it.id != null ? it.id.toLowerCase(Locale.US) : "";
                String tagsL = mergedWsTags(it).toLowerCase(Locale.US);
                if (!t.contains(q) && !idL.contains(q) && !tagsL.contains(q)) continue;
            }
            wsFilteredItems.add(it);
        }
        if (wsQueueAdapter != null) wsQueueAdapter.notifyDataSetChanged();
        if (wsQueueEmptyTv != null)
        {
            wsQueueEmptyTv.setVisibility(wsFilteredItems.isEmpty() ? View.VISIBLE : View.GONE);
        }
        if (wsQueueListView != null)
        {
            wsQueueListView.setVisibility(wsFilteredItems.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    private static final class WorkshopRowHolder
    {
        TextView chk;
        ImageView thumbIv;
        TextView thumbFallback;
        TextView titleTv;
        TextView verBadge;
        TextView reqBadge;
        TextView metaTv;
        TextView subTv;
        ProgressBar pb;
        TextView stateTag;
        TextView quickBtn;
    }

    private final class WorkshopQueueAdapter extends BaseAdapter
    {
        @Override public int getCount() { return wsFilteredItems.size(); }
        @Override public LauncherBackend.WorkshopItemInfo getItem(int position) { return wsFilteredItems.get(position); }
        @Override public long getItemId(int position)
        {
            String id = wsFilteredItems.get(position).id;
            return id != null ? (long) id.hashCode() : (long) position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent)
        {
            final LauncherBackend.WorkshopItemInfo it = getItem(position);
            LinearLayout root;
            WorkshopRowHolder h;
            if (convertView instanceof LinearLayout && convertView.getTag() instanceof WorkshopRowHolder)
            {
                root = (LinearLayout) convertView;
                h = (WorkshopRowHolder) convertView.getTag();
            }
            else
            {
                root = new LinearLayout(LauncherActivity.this);
                root.setOrientation(LinearLayout.VERTICAL);
                root.setBackground(LauncherUi.tapBg(LauncherActivity.this, 0x00000000, pal.rowPressed, 0, 0f));

                h = new WorkshopRowHolder();
                boolean veryNarrow = isVeryNarrow();
                LinearLayout row = LauncherUi.row(LauncherActivity.this);
                row.setPadding(LauncherUi.dp(LauncherActivity.this, veryNarrow ? 8 : 12), LauncherUi.dp(LauncherActivity.this, 9),
                    LauncherUi.dp(LauncherActivity.this, veryNarrow ? 8 : 12), LauncherUi.dp(LauncherActivity.this, 9));

                h.chk = LauncherUi.text(LauncherActivity.this, "", 12f, 0xFFFFFFFF, true);
                h.chk.setGravity(Gravity.CENTER);
                h.chk.setClickable(true);
                h.chk.setFocusable(false);
                row.addView(h.chk, new LinearLayout.LayoutParams(LauncherUi.dp(LauncherActivity.this, 22), LauncherUi.dp(LauncherActivity.this, 22)));
                row.addView(LauncherUi.hGap(LauncherActivity.this, veryNarrow ? 7 : 10));

                FrameLayout thumbBox = new FrameLayout(LauncherActivity.this);
                thumbBox.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.inputBg, pal.cardBorder, 8f));
                thumbBox.setClipToOutline(true);
                h.thumbFallback = LauncherUi.text(LauncherActivity.this, "RW", veryNarrow ? 11f : 12f, pal.secondary, true);
                h.thumbFallback.setGravity(Gravity.CENTER);
                thumbBox.addView(h.thumbFallback, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                h.thumbIv = new ImageView(LauncherActivity.this);
                h.thumbIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumbBox.addView(h.thumbIv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                int tw = LauncherUi.dp(LauncherActivity.this, veryNarrow ? 68 : 88);
                int th = LauncherUi.dp(LauncherActivity.this, veryNarrow ? 38 : 50);
                row.addView(thumbBox, new LinearLayout.LayoutParams(tw, th));
                row.addView(LauncherUi.hGap(LauncherActivity.this, veryNarrow ? 8 : 11));

                LinearLayout info = new LinearLayout(LauncherActivity.this);
                info.setOrientation(LinearLayout.VERTICAL);

                LinearLayout titleRow = LauncherUi.row(LauncherActivity.this);
                h.titleTv = LauncherUi.text(LauncherActivity.this, "", 13.5f, pal.label, true);
                h.titleTv.setSingleLine(true);
                h.titleTv.setEllipsize(TextUtils.TruncateAt.END);
                titleRow.addView(h.titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                h.verBadge = LauncherUi.tag(LauncherActivity.this, "", pal.greenTint, pal.green);
                h.verBadge.setVisibility(View.GONE);
                LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                vlp.leftMargin = LauncherUi.dp(LauncherActivity.this, 5);
                titleRow.addView(h.verBadge, vlp);
                h.reqBadge = LauncherUi.tag(LauncherActivity.this, "前置", pal.accentTint, pal.accent);
                h.reqBadge.setVisibility(View.GONE);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.leftMargin = LauncherUi.dp(LauncherActivity.this, 5);
                titleRow.addView(h.reqBadge, rlp);
                info.addView(titleRow);

                h.metaTv = LauncherUi.text(LauncherActivity.this, "", 11f, pal.secondary, false);
                h.metaTv.setSingleLine(true);
                h.metaTv.setEllipsize(TextUtils.TruncateAt.END);
                h.metaTv.setPadding(0, LauncherUi.dp(LauncherActivity.this, 2), 0, 0);
                info.addView(h.metaTv);

                h.subTv = LauncherUi.text(LauncherActivity.this, "", 11f, pal.tertiary, false);
                h.subTv.setSingleLine(true);
                h.subTv.setEllipsize(TextUtils.TruncateAt.END);
                h.subTv.setPadding(0, LauncherUi.dp(LauncherActivity.this, 2), 0, 0);
                info.addView(h.subTv);

                h.pb = LauncherUi.appleProgressBar(LauncherActivity.this, pal);
                LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, LauncherUi.dp(LauncherActivity.this, 4));
                pblp.topMargin = LauncherUi.dp(LauncherActivity.this, 5);
                h.pb.setVisibility(View.GONE);
                info.addView(h.pb, pblp);

                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(LauncherUi.hGap(LauncherActivity.this, 8));

                h.quickBtn = LauncherUi.text(LauncherActivity.this, "", 11f, pal.accent, true);
                h.quickBtn.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.accentTint, 0, 8f));
                h.quickBtn.setPadding(LauncherUi.dp(LauncherActivity.this, 8), LauncherUi.dp(LauncherActivity.this, 4),
                    LauncherUi.dp(LauncherActivity.this, 8), LauncherUi.dp(LauncherActivity.this, 4));
                h.quickBtn.setClickable(true);
                h.quickBtn.setFocusable(false);
                LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                qlp.rightMargin = LauncherUi.dp(LauncherActivity.this, 6);
                row.addView(h.quickBtn, qlp);

                h.stateTag = LauncherUi.tag(LauncherActivity.this, "", pal.inputBg, pal.secondary);
                row.addView(h.stateTag);

                root.addView(row);
                root.addView(LauncherUi.insetDivider(LauncherActivity.this, pal));
                root.setTag(h);
            }

            final boolean isBusyItem = "Downloading".equals(it.state) || "Installing".equals(it.state) || "Queued".equals(it.state);
            final boolean svcOnline = isProcessRunning(":workshop") && wsSnapshot != null && wsSnapshot.valid && "Online".equals(wsSnapshot.sessionState);
            final boolean daemonBusy = wsSnapshot != null && wsSnapshot.busy;

            h.chk.setText(it.selected ? "✓" : "");
            h.chk.setBackground(LauncherUi.roundRect(LauncherActivity.this, it.selected ? pal.accent : pal.inputBg, it.selected ? 0 : pal.cardBorder, 6f));
            h.chk.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (daemonBusy && isBusyItem) return;
                    boolean next = !it.selected;
                    it.selected = next;
                    try
                    {
                        org.json.JSONObject o = new org.json.JSONObject();
                        o.put("cmd", "toggle_select");
                        o.put("id", it.id);
                        o.put("selected", next);
                        LauncherBackend.sendWorkshopCommand(LauncherActivity.this, o);
                        notifyDataSetChanged();
                        if (wsSnapshot != null)
                        {
                            updateWorkshopQueueHeaderAndToolbar(wsSnapshot, isProcessRunning(":workshop"), wsSnapshot.sessionState);
                            rebuildWorkshopFilterChips(wsSnapshot);
                        }
                    }
                    catch (Throwable ignored) {}
                }
            });

            String title = mergedWsTitle(it);
            h.titleTv.setText(title);
            h.thumbFallback.setText(!title.isEmpty() ? title.substring(0, 1).toUpperCase(Locale.US) : "W");
            bindWorkshopThumbnail(h.thumbIv, h.thumbFallback, it, false);

            String tagsStr = mergedWsTags(it);
            String verFlag = extractPrimaryVerTag(tagsStr);
            if ("1.7".equals(verFlag))
            {
                h.verBadge.setText("1.7");
                h.verBadge.setTextColor(pal.green);
                h.verBadge.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.greenTint, 0, 99f));
                h.verBadge.setVisibility(View.VISIBLE);
            }
            else if ("old".equals(verFlag))
            {
                h.verBadge.setText("旧版");
                h.verBadge.setTextColor(pal.orange);
                h.verBadge.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.orangeTint, 0, 99f));
                h.verBadge.setVisibility(View.VISIBLE);
            }
            else
            {
                h.verBadge.setVisibility(View.GONE);
            }
            h.reqBadge.setVisibility(!it.requiredBy.isEmpty() ? View.VISIBLE : View.GONE);

            long sz = mergedWsSize(it);
            long upd = mergedWsUpdated(it);
            long subs = mergedWsSubs(it);
            StringBuilder meta = new StringBuilder("ID ").append(it.id);
            if (sz > 0L) meta.append(" · ").append(LauncherBackend.formatBytes(sz));
            String updStr = LauncherBackend.formatUnixYearMonth(upd);
            if (!updStr.isEmpty()) meta.append(" · ").append(updStr);
            String subCnt = LauncherBackend.formatCompactCount(subs);
            if (!subCnt.isEmpty()) meta.append(" · ").append(subCnt).append("订阅");
            h.metaTv.setText(meta.toString());

            if ("Downloading".equals(it.state) || "Installing".equals(it.state))
            {
                String spd = LauncherBackend.formatSpeed(it.speedBytesPerSec);
                String dlTxt = it.downloadedBytes > 0L && sz > 0L
                    ? (LauncherBackend.formatBytes(it.downloadedBytes) + " / " + LauncherBackend.formatBytes(sz))
                    : workshopStateLabel(it);
                h.subTv.setText(spd.isEmpty() ? dlTxt : (dlTxt + " · " + spd));
                h.subTv.setTextColor(pal.accent);
                h.subTv.setVisibility(View.VISIBLE);
                h.pb.setVisibility(View.VISIBLE);
                h.pb.setProgress(Math.max(2, Math.min(100, Math.round(it.progress * 100f))));
            }
            else if (!it.error.isEmpty())
            {
                h.subTv.setText(it.error);
                h.subTv.setTextColor("Failed".equals(it.state) ? pal.red : pal.orange);
                h.subTv.setVisibility(View.VISIBLE);
                h.pb.setVisibility(View.GONE);
            }
            else
            {
                String summary = mergedWsSummary(it);
                if (!summary.isEmpty())
                {
                    h.subTv.setText(summary);
                    h.subTv.setTextColor(pal.tertiary);
                    h.subTv.setVisibility(View.VISIBLE);
                }
                else
                {
                    h.subTv.setVisibility(View.GONE);
                }
                h.pb.setVisibility(View.GONE);
            }

            String sLbl = workshopStateLabel(it);
            int sBg = pal.inputBg, sFg = pal.secondary;
            if ("Done".equals(it.state) || "Installed".equals(it.state)) { sBg = pal.greenTint; sFg = pal.green; }
            else if (isBusyItem) { sBg = pal.accentTint; sFg = pal.accent; }
            else if ("Outdated".equals(it.state)) { sBg = pal.orangeTint; sFg = pal.orange; }
            else if ("Failed".equals(it.state)) { sBg = pal.redTint; sFg = pal.red; }
            h.stateTag.setText(sLbl);
            h.stateTag.setTextColor(sFg);
            h.stateTag.setBackground(LauncherUi.roundRect(LauncherActivity.this, sBg, 0, 99f));

            if (svcOnline && isBusyItem && !"Installing".equals(it.state))
            {
                h.quickBtn.setVisibility(View.VISIBLE);
                h.quickBtn.setText("取消");
                h.quickBtn.setOnClickListener(v -> {
                    try {
                        LauncherBackend.sendWorkshopCommand(LauncherActivity.this,
                            new org.json.JSONObject().put("cmd","cancel_one").put("id",it.id));
                    } catch (org.json.JSONException ignored) {}
                });
            }
            else if (svcOnline && !isBusyItem)
            {
                h.quickBtn.setVisibility(View.VISIBLE);
                h.quickBtn.setText("Failed".equals(it.state) ? "重试" : ("Outdated".equals(it.state) ? "更新" : "下载"));
                h.quickBtn.setOnClickListener(new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        try
                        {
                            org.json.JSONObject o = new org.json.JSONObject();
                            o.put("cmd", "download_one");
                            o.put("id", it.id);
                            LauncherBackend.sendWorkshopCommand(LauncherActivity.this, o);
                            toast("开始下载 " + mergedWsTitle(it));
                        }
                        catch (Throwable ignored) {}
                    }
                });
            }
            else
            {
                h.quickBtn.setVisibility(View.GONE);
                h.quickBtn.setOnClickListener(null);
            }

            root.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v) { showWorkshopItemDetailDialog(it); }
            });
            return root;
        }
    }

    void bindWorkshopThumbnail(final ImageView iv, final TextView fallbackTv, final LauncherBackend.WorkshopItemInfo item, final boolean large)
    {
        if (item == null || item.id == null || item.id.isEmpty()) return;
        final String previewUrl = mergedWsPreviewUrl(item);
        final boolean hasUrl = !previewUrl.isEmpty();
        final String cacheKey = (large ? "L:" : "S:") + item.id;
        final String tagKey = cacheKey + (hasUrl ? ":U" : ":N");
        iv.setTag(tagKey);

        android.graphics.Bitmap mem = wsThumbCache.get(cacheKey);
        if (mem != null && !mem.isRecycled())
        {
            iv.setImageBitmap(mem);
            iv.setVisibility(View.VISIBLE);
            fallbackTv.setVisibility(View.GONE);
            return;
        }

        iv.setImageDrawable(null);
        iv.setVisibility(View.GONE);
        fallbackTv.setVisibility(View.VISIBLE);

        if (!hasUrl)
        {
            scheduleWorkshopMetaHydration(item.id);
        }
        if (wsThumbFailedSet.contains(tagKey)) return;

        final Context appCtx = getApplicationContext();
        final String proxyUrl = getEffectiveWorkshopProxy();
        final int targetW = large ? 880 : 420;
        final int targetH = large ? 540 : 256;

        wsThumbLoader.execute(new Runnable()
        {
            @Override public void run()
            {
                if (isFinishing() || isDestroyed() || !tagKey.equals(iv.getTag())) return;
                File src = LauncherBackend.workshopThumbCacheFile(appCtx, item.id, large);
                if (src == null || !src.isFile() || src.length() <= 64L)
                {
                    if (!large)
                    {
                        File largeFile = LauncherBackend.workshopThumbCacheFile(appCtx, item.id, true);
                        if (largeFile != null && largeFile.isFile() && largeFile.length() > 64L) src = largeFile;
                    }
                }
                if (src == null || !src.isFile() || src.length() <= 64L)
                {
                    File localDir = localModDirBySteamId.get(item.id);
                    if (localDir != null)
                    {
                        File preview = LauncherBackend.findModPreviewImage(localDir);
                        if (preview != null && preview.isFile() && preview.length() > 64L) src = preview;
                    }
                }
                if ((src == null || !src.isFile() || src.length() <= 64L) && hasUrl)
                {
                    src = LauncherBackend.fetchAndCacheWorkshopThumb(appCtx, item.id, previewUrl, proxyUrl, large);
                }
                if (src == null || !src.isFile())
                {
                    if (hasUrl) wsThumbFailedSet.add(tagKey);
                    return;
                }

                android.graphics.Bitmap decoded = null;
                try
                {
                    android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeFile(src.getAbsolutePath(), o);
                    if (o.outWidth > 0 && o.outHeight > 0)
                    {
                        int sample = 1;
                        while ((o.outWidth / sample) > targetW || (o.outHeight / sample) > targetH) sample *= 2;
                        android.graphics.BitmapFactory.Options dec = new android.graphics.BitmapFactory.Options();
                        dec.inSampleSize = sample;
                        dec.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565;
                        decoded = android.graphics.BitmapFactory.decodeFile(src.getAbsolutePath(), dec);
                    }
                }
                catch (Throwable ignored) {}
                if (decoded == null)
                {
                    if (hasUrl) wsThumbFailedSet.add(tagKey);
                    return;
                }
                wsThumbCache.put(cacheKey, decoded);
                final android.graphics.Bitmap finalBmp = decoded;
                uiHandler.post(new Runnable()
                {
                    @Override public void run()
                    {
                        if (!isFinishing() && !isDestroyed() && tagKey.equals(iv.getTag()))
                        {
                            iv.setImageBitmap(finalBmp);
                            iv.setAlpha(0f);
                            iv.setVisibility(View.VISIBLE);
                            fallbackTv.setVisibility(View.GONE);
                            iv.animate().alpha(1f).setDuration(180L).start();
                        }
                    }
                });
            }
        });
    }

    private void showWorkshopItemDetailDialog(final LauncherBackend.WorkshopItemInfo item)
    {
        if (item == null) return;
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new ColorDrawable(0));

        int screenH = getResources().getDisplayMetrics().heightPixels;
        int maxW = LauncherUi.dialogWidthPx(this, 560);
        final int maxBodyH = Math.round(screenH * (isShortHeight() ? 0.56f : 0.66f));
        int heroH = Math.min(LauncherUi.dp(this, 200), Math.max(LauncherUi.dp(this, 108), Math.round(screenH * 0.28f)));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(LauncherUi.roundRect(this, pal.card, pal.cardBorder, 16f));

        ScrollView sv = new ScrollView(this)
        {
            @Override protected void onMeasure(int wSpec, int hSpec)
            {
                super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(maxBodyH, View.MeasureSpec.AT_MOST));
            }
        };
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int bPad = LauncherUi.dp(this, isVeryNarrow() ? 14 : 18);
        body.setPadding(bPad, bPad, bPad, LauncherUi.dp(this, 14));

        // Large 16:9 Preview Banner
        FrameLayout hero = new FrameLayout(this);
        hero.setBackground(LauncherUi.roundRect(this, pal.inputBg, pal.cardBorder, 12f));
        hero.setClipToOutline(true);
        String title = mergedWsTitle(item);
        TextView heroFallback = LauncherUi.text(this, !title.isEmpty() ? title.substring(0, 1).toUpperCase(Locale.US) : "RW", 24f, pal.secondary, true);
        heroFallback.setGravity(Gravity.CENTER);
        hero.addView(heroFallback, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageView heroIv = new ImageView(this);
        heroIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.addView(heroIv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        bindWorkshopThumbnail(heroIv, heroFallback, item, true);
        body.addView(hero, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heroH));
        body.addView(LauncherUi.vGap(this, 12));

        LinearLayout titleRow = LauncherUi.row(this);
        titleRow.addView(LauncherUi.text(this, title, 16.5f, pal.label, true),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleRow.addView(LauncherUi.hGap(this, 8));
        titleRow.addView(LauncherUi.tag(this, workshopStateLabel(item), pal.accentTint, pal.accent));
        body.addView(titleRow);

        String tagsCsv = mergedWsTags(item);
        if (!tagsCsv.isEmpty())
        {
            HorizontalScrollView tsv = new HorizontalScrollView(this);
            tsv.setHorizontalScrollBarEnabled(false);
            LinearLayout trow = LauncherUi.row(this);
            trow.setPadding(0, LauncherUi.dp(this, 8), 0, 0);
            String[] parts = tagsCsv.split(",");
            for (int i = 0; i < parts.length; i++)
            {
                String t = parts[i].trim();
                if (t.isEmpty()) continue;
                boolean is17 = "1.7".equals(t);
                trow.addView(LauncherUi.tag(this, t, is17 ? pal.greenTint : pal.inputBg, is17 ? pal.green : pal.secondary));
                if (i < parts.length - 1) trow.addView(LauncherUi.hGap(this, 5));
            }
            tsv.addView(trow);
            body.addView(tsv);
        }

        long sz = mergedWsSize(item);
        long upd = mergedWsUpdated(item);
        long subs = mergedWsSubs(item);
        StringBuilder meta = new StringBuilder("Steam ID: ").append(item.id);
        if (sz > 0L) meta.append("  ·  大小: ").append(LauncherBackend.formatBytes(sz));
        String updStr = LauncherBackend.formatUnixYearMonth(upd);
        if (!updStr.isEmpty()) meta.append("  ·  更新: ").append(updStr);
        String subCnt = LauncherBackend.formatCompactCount(subs);
        if (!subCnt.isEmpty()) meta.append("  ·  订阅: ").append(subCnt);
        TextView mTv = LauncherUi.text(this, meta.toString(), 12f, pal.secondary, false);
        mTv.setPadding(0, LauncherUi.dp(this, 8), 0, 0);
        body.addView(mTv);

        if (!item.requiredBy.isEmpty())
        {
            TextView reqTv = LauncherUi.text(this, "依赖来源：前置需求自工坊物品 " + item.requiredBy, 12f, pal.accent, true);
            reqTv.setPadding(0, LauncherUi.dp(this, 6), 0, 0);
            body.addView(reqTv);
        }

        String summary = mergedWsSummary(item);
        if (!summary.isEmpty())
        {
            TextView sumTv = LauncherUi.text(this, summary, 12.5f, pal.label, false);
            sumTv.setLineSpacing(LauncherUi.dp(this, 4), 1f);
            sumTv.setBackground(LauncherUi.roundRect(this, pal.inputBg, 0, 10f));
            sumTv.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 10), LauncherUi.dp(this, 12), LauncherUi.dp(this, 10));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = LauncherUi.dp(this, 10);
            body.addView(sumTv, slp);
        }

        if (!item.error.isEmpty())
        {
            boolean failed = "Failed".equals(item.state);
            TextView errTv = LauncherUi.text(this, item.error, 12f, failed ? pal.red : pal.orange, false);
            errTv.setBackground(LauncherUi.roundRect(this, failed ? pal.redTint : pal.orangeTint, 0, 10f));
            errTv.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 9), LauncherUi.dp(this, 12), LauncherUi.dp(this, 9));
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            elp.topMargin = LauncherUi.dp(this, 10);
            body.addView(errTv, elp);
        }

        sv.addView(body);
        card.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(LauncherUi.fullDivider(this, pal));

        LinearLayout footer = LauncherUi.row(this);
        footer.setPadding(LauncherUi.dp(this, 14), LauncherUi.dp(this, 10), LauncherUi.dp(this, 14), LauncherUi.dp(this, 10));
        final boolean svcOnline = isProcessRunning(":workshop") && wsSnapshot != null && wsSnapshot.valid && "Online".equals(wsSnapshot.sessionState);
        final boolean isBusyItem = "Downloading".equals(item.state) || "Installing".equals(item.state) || "Queued".equals(item.state);
        if (svcOnline && !isBusyItem)
        {
            footer.addView(LauncherUi.goldButton(this, pal, "Failed".equals(item.state) ? "重试下载" : "立即下载", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    try
                    {
                        org.json.JSONObject o = new org.json.JSONObject();
                        o.put("cmd", "download_one");
                        o.put("id", item.id);
                        LauncherBackend.sendWorkshopCommand(LauncherActivity.this, o);
                        d.dismiss();
                        toast("开始下载 " + mergedWsTitle(item));
                    }
                    catch (Throwable ignored) {}
                }
            }));
            footer.addView(LauncherUi.hGap(this, 8));
        }
        if (!isBusyItem && isProcessRunning(":workshop"))
        {
            footer.addView(LauncherUi.neutralButton(this, pal, "移除队列", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    try
                    {
                        org.json.JSONObject o = new org.json.JSONObject();
                        o.put("cmd", "remove_item");
                        o.put("id", item.id);
                        LauncherBackend.sendWorkshopCommand(LauncherActivity.this, o);
                        d.dismiss();
                    }
                    catch (Throwable ignored) {}
                }
            }));
            footer.addView(LauncherUi.hGap(this, 8));
        }
        footer.addView(LauncherUi.tintedButton(this, pal, "复制链接", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                copyToClipboard("https://steamcommunity.com/sharedfiles/filedetails/?id=" + item.id);
                toast("已复制 Steam 工坊链接");
            }
        }));
        footer.addView(LauncherUi.flexSpacer(this));
        footer.addView(LauncherUi.neutralButton(this, pal, "关闭", new View.OnClickListener()
        {
            @Override public void onClick(View v) { d.dismiss(); }
        }));
        card.addView(scrollWrap(footer));

        d.setContentView(card);
        if (d.getWindow() != null)
        {
            d.getWindow().setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        LauncherUi.animateSheetEnter(card);
        d.show();
    }

    private LinearLayout buildNetChoiceWrapRow(final String[] labels, final String[] values, final String[] selectedHolder, final Runnable onPicked)
    {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        final LinearLayout row = LauncherUi.row(this);
        final TextView[] btns = new TextView[values.length];
        for (int i = 0; i < values.length; i++)
        {
            final int idx = i;
            TextView tv = LauncherUi.text(this, labels[i], 12f, pal.label, true);
            tv.setClickable(true);
            tv.setFocusable(true);
            tv.setPadding(LauncherUi.dp(this, 11), LauncherUi.dp(this, 6), LauncherUi.dp(this, 11), LauncherUi.dp(this, 6));
            btns[i] = tv;
            tv.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    selectedHolder[0] = values[idx];
                    for (int k = 0; k < btns.length; k++)
                    {
                        boolean on = values[k].equals(selectedHolder[0]);
                        btns[k].setTextColor(on ? 0xFFFFFFFF : pal.secondary);
                        btns[k].setBackground(LauncherUi.roundRect(LauncherActivity.this, on ? pal.accent : pal.inputBg, on ? 0 : pal.cardBorder, 99f));
                    }
                    if (onPicked != null) onPicked.run();
                }
            });
            boolean initOn = values[i].equals(selectedHolder[0]);
            tv.setTextColor(initOn ? 0xFFFFFFFF : pal.secondary);
            tv.setBackground(LauncherUi.roundRect(LauncherActivity.this, initOn ? pal.accent : pal.inputBg, initOn ? 0 : pal.cardBorder, 99f));
            row.addView(tv);
            if (i < values.length - 1) row.addView(LauncherUi.hGap(this, 6));
        }
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        hsv.addView(row);
        wrap.addView(hsv);
        return wrap;
    }

    private void showWorkshopNetConfigDialog()
    {
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new ColorDrawable(0));

        int screenH = getResources().getDisplayMetrics().heightPixels;
        int maxW = LauncherUi.dialogWidthPx(this, 560);
        final int maxNetBodyH = Math.round(screenH * (isShortHeight() ? 0.56f : 0.66f));
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(LauncherUi.roundRect(this, pal.card, pal.cardBorder, 16f));

        ScrollView sv = new ScrollView(this)
        {
            @Override protected void onMeasure(int wSpec, int hSpec)
            {
                super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(maxNetBodyH, View.MeasureSpec.AT_MOST));
            }
        };
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int bPad = LauncherUi.dp(this, isVeryNarrow() ? 14 : 18);
        body.setPadding(bPad, LauncherUi.dp(this, 16), bPad, LauncherUi.dp(this, 14));

        body.addView(LauncherUi.kicker(this, pal, "NETWORK & CDN ACCELERATION"));
        body.addView(LauncherUi.text(this, "Steam 连接与下载加速设置", 17f, pal.label, true));
        String sysProxy = LauncherBackend.detectAndroidSystemProxy(this);
        TextView sysTv = LauncherUi.text(this,
            "已检测到系统代理：" + (sysProxy.isEmpty() ? "未检测到（直连模式）" : sysProxy),
            11.5f, pal.secondary, false);
        sysTv.setPadding(0, LauncherUi.dp(this, 4), 0, LauncherUi.dp(this, 12));
        body.addView(sysTv);

        final String[] selMode = { getWsNetModePref() };
        final String[] selCell = { String.valueOf(getWsCellIdPref()) };
        final String[] selConc = { String.valueOf(getWsConcurrencyPref()) };
        final String[] selProxyMode = { getWsProxyModePref() };
        final boolean[] selAccel = { getWsAccelPref() };

        // The one switch this feature needs: on = connect with the strategy below, off = direct, nothing applied.
        final LinearLayout optionsBox = new LinearLayout(this);
        optionsBox.setOrientation(LinearLayout.VERTICAL);
        final TextView accelHint = LauncherUi.text(this,
            "加速已关闭：直连 Steam，不走代理、不指定区域节点、不调整并发（下面的策略暂不生效）。",
            11.5f, pal.secondary, false);
        accelHint.setPadding(0, LauncherUi.dp(this, 4), 0, LauncherUi.dp(this, 10));
        final TextView[] accelBtnHolder = new TextView[1];
        accelBtnHolder[0] = LauncherUi.neutralButton(this, pal,
            selAccel[0] ? "加速：已启用（点此关闭）" : "加速：已关闭（点此启用）",
            new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    selAccel[0] = !selAccel[0];
                    if (accelBtnHolder[0] != null)
                    {
                        accelBtnHolder[0].setText(selAccel[0] ? "加速：已启用（点此关闭）" : "加速：已关闭（点此启用）");
                    }
                    optionsBox.setVisibility(selAccel[0] ? View.VISIBLE : View.GONE);
                    accelHint.setVisibility(selAccel[0] ? View.GONE : View.VISIBLE);
                }
            });
        body.addView(accelBtnHolder[0]);
        body.addView(LauncherUi.vGap(this, 8));
        body.addView(accelHint);
        body.addView(optionsBox);
        optionsBox.setVisibility(selAccel[0] ? View.VISIBLE : View.GONE);
        accelHint.setVisibility(selAccel[0] ? View.GONE : View.VISIBLE);

        optionsBox.addView(LauncherUi.text(this, "1. 连接协议策略（推荐国内优先 WS-443 端口）", 12.5f, pal.label, true));
        optionsBox.addView(LauncherUi.vGap(this, 6));
        optionsBox.addView(buildNetChoiceWrapRow(
            new String[] { "WS-443 优先", "仅 WS-443", "WS + TCP" },
            new String[] { "auto", "ws", "all" },
            selMode, null
        ));
        optionsBox.addView(LauncherUi.vGap(this, 12));

        optionsBox.addView(LauncherUi.text(this, "2. 下载区域节点偏好（CellID）", 12.5f, pal.label, true));
        optionsBox.addView(LauncherUi.vGap(this, 6));
        optionsBox.addView(buildNetChoiceWrapRow(
            new String[] { "自动最近", "上海", "北京", "广州", "香港", "东京", "新加坡", "洛杉矶" },
            new String[] { "0", "140", "141", "142", "46", "32", "29", "62" },
            selCell, null
        ));
        optionsBox.addView(LauncherUi.vGap(this, 12));

        optionsBox.addView(LauncherUi.text(this, "3. 分块下载并发线程", 12.5f, pal.label, true));
        optionsBox.addView(LauncherUi.vGap(this, 6));
        optionsBox.addView(buildNetChoiceWrapRow(
            new String[] { "4 线程", "6 线程", "8 线程", "12 线程" },
            new String[] { "4", "6", "8", "12" },
            selConc, null
        ));
        optionsBox.addView(LauncherUi.vGap(this, 12));

        optionsBox.addView(LauncherUi.text(this, "4. HTTP / SOCKS5 代理设置", 12.5f, pal.label, true));
        optionsBox.addView(LauncherUi.vGap(this, 6));
        final EditText etManualProxy = LauncherUi.input(this, pal, "http://127.0.0.1:7890 或 socks5://127.0.0.1:7891", getWsManualProxyPref(), false);
        etManualProxy.setVisibility("manual".equals(selProxyMode[0]) ? View.VISIBLE : View.GONE);
        optionsBox.addView(buildNetChoiceWrapRow(
            new String[] { "跟随系统代理", "强制直连", "手动指定" },
            new String[] { "auto", "none", "manual" },
            selProxyMode,
            new Runnable()
            {
                @Override public void run()
                {
                    etManualProxy.setVisibility("manual".equals(selProxyMode[0]) ? View.VISIBLE : View.GONE);
                }
            }
        ));
        LinearLayout.LayoutParams mplp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mplp.topMargin = LauncherUi.dp(this, 8);
        optionsBox.addView(etManualProxy, mplp);

        sv.addView(body);
        card.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(LauncherUi.fullDivider(this, pal));

        LinearLayout footer = LauncherUi.row(this);
        footer.setPadding(LauncherUi.dp(this, 14), LauncherUi.dp(this, 10), LauncherUi.dp(this, 14), LauncherUi.dp(this, 10));
        footer.addView(LauncherUi.neutralButton(this, pal, "恢复默认", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                applyAndSaveWorkshopNetPrefs("auto", 0, "auto", "", 8, selAccel[0], d);
            }
        }));
        footer.addView(LauncherUi.flexSpacer(this));
        footer.addView(LauncherUi.neutralButton(this, pal, "取消", new View.OnClickListener()
        {
            @Override public void onClick(View v) { d.dismiss(); }
        }));
        footer.addView(LauncherUi.hGap(this, 8));
        footer.addView(LauncherUi.goldButton(this, pal, "保存并应用", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                int cellVal = 0;
                int concVal = 8;
                try { cellVal = Integer.parseInt(selCell[0]); } catch (Throwable ignored) {}
                try { concVal = Integer.parseInt(selConc[0]); } catch (Throwable ignored) {}
                String manual = etManualProxy.getText().toString().trim();
                if ("manual".equals(selProxyMode[0]) && !manual.isEmpty()
                    && LauncherBackend.buildJavaProxy(manual) == null)
                {
                    toast("代理格式无效，示例：http://127.0.0.1:7890");
                    return;
                }
                applyAndSaveWorkshopNetPrefs(selMode[0], cellVal, selProxyMode[0], manual, concVal, selAccel[0], d);
            }
        }));
        card.addView(scrollWrap(footer));

        d.setContentView(card);
        if (d.getWindow() != null)
        {
            d.getWindow().setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        LauncherUi.animateSheetEnter(card);
        d.show();
    }

    private void applyAndSaveWorkshopNetPrefs(String netMode, int cellId, String proxyMode, String manualProxy, int concurrency, boolean accelEnabled, Dialog dialog)
    {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString("ws_net_mode", netMode)
            .putInt("ws_cell_id", cellId)
            .putString("ws_proxy_mode", proxyMode)
            .putString("ws_manual_proxy", manualProxy)
            .putInt("ws_concurrency", concurrency)
            .putBoolean("ws_accel", accelEnabled)
            .apply();
        String appliedMode = accelEnabled ? netMode : "off";
        int appliedCell = accelEnabled ? cellId : 0;
        int appliedConc = accelEnabled ? concurrency : 8;
        String effectiveProxy = accelEnabled
            ? LauncherBackend.resolveEffectiveWorkshopProxy(this, proxyMode, manualProxy) : "";
        LauncherBackend.writeWorkshopNetConfig(this, appliedMode, appliedCell, effectiveProxy, appliedConc);
        wsThumbFailedSet.clear();
        if (isProcessRunning(":workshop"))
        {
            try
            {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("cmd", "apply_net_config");
                o.put("netMode", appliedMode);
                o.put("cellId", appliedCell);
                o.put("proxyUrl", effectiveProxy);
                o.put("concurrency", appliedConc);
                o.put("reconnect", true);
                LauncherBackend.sendWorkshopCommand(this, o);
            }
            catch (Throwable ignored) {}
            toast(accelEnabled ? "已应用网络配置，后台服务正在重连…" : "已关闭加速：直连 Steam，后台服务正在重连…");
        }
        else
        {
            toast(accelEnabled ? "已保存连接优化配置" : "已保存：加速关闭，直连 Steam");
        }
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
        updateWorkshopTabInPlace();
    }

    /** Applies the stored preferences as they are now (the page's one acceleration switch uses this). */
    private void applyWorkshopNetPrefsNow()
    {
        boolean accel = getWsAccelPref();
        String appliedMode = accel ? getWsNetModePref() : "off";
        int appliedCell = accel ? getWsCellIdPref() : 0;
        int appliedConc = accel ? getWsConcurrencyPref() : 8;
        String effectiveProxy = getEffectiveWorkshopProxy();
        LauncherBackend.writeWorkshopNetConfig(this, appliedMode, appliedCell, effectiveProxy, appliedConc);
        wsThumbFailedSet.clear();
        if (isProcessRunning(":workshop"))
        {
            try
            {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("cmd", "apply_net_config");
                o.put("netMode", appliedMode);
                o.put("cellId", appliedCell);
                o.put("proxyUrl", effectiveProxy);
                o.put("concurrency", appliedConc);
                o.put("reconnect", true);
                LauncherBackend.sendWorkshopCommand(this, o);
            }
            catch (Throwable ignored) {}
        }
        updateWorkshopTabInPlace();
    }

    private void toggleWsAccel(boolean enable)
    {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("ws_accel", enable).apply();
        applyWorkshopNetPrefsNow();
        toast(enable ? "已启用 Steam 加速：按下面的策略连接" : "已关闭加速：直连 Steam，不做任何加速");
    }

    private static String workshopStateLabel(LauncherBackend.WorkshopItemInfo it)
    {
        if ("Unknown".equals(it.state)) return "待安装";
        if ("Installed".equals(it.state)) return "已最新";
        if ("Outdated".equals(it.state)) return "有更新";
        if ("Untracked".equals(it.state)) return "未知版";
        if ("Queued".equals(it.state)) return "排队中";
        if ("Downloading".equals(it.state)) return Math.round(it.progress * 100f) + "%";
        if ("Installing".equals(it.state)) return "安装中";
        if ("Done".equals(it.state)) return "已装好";
        if ("Failed".equals(it.state)) return "失败";
        return it.state;
    }

    private interface DraftSink { void accept(String value); }

    private void attachDraftWatcher(EditText et, final DraftSink sink)
    {
        et.addTextChangedListener(new android.text.TextWatcher()
        {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) { sink.accept(s != null ? s.toString() : ""); }
        });
    }

    private void sendWsSimpleCmd(String cmd)
    {
        try
        {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("cmd", cmd);
            LauncherBackend.sendWorkshopCommand(this, o);
        }
        catch (Throwable ignored) {}
    }

    private void startWorkshopService()
    {
        startWorkshopServiceInternal(false);
    }

    private void startWorkshopServiceInternal(boolean silent)
    {
        try
        {
            syncWorkshopNetConfigToDisk();
            Intent i = new Intent(this, WorkshopService.class);
            i.setAction(WorkshopService.ACTION_START);
            i.putExtra("safe", LauncherBackend.isMediaTekOrMaliDevice(this));
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
            if (!silent) toast("正在启动独立工坊服务 (:workshop)…");
            uiHandler.removeCallbacks(workshopPollTicker);
            uiHandler.postDelayed(workshopPollTicker, 400L);
            if (!silent)
            {
                if (activeTab == TAB_WORKSHOP && wsWorkspaceBuilt) updateWorkshopTabInPlace();
                else renderActiveTab();
            }
        }
        catch (Throwable e)
        {
            if (!silent) toast("无法启动工坊服务：" + e.getMessage());
        }
    }

    private void maybeTriggerDailyWorkshopUpdateCheck()
    {
        try
        {
            if (isFinishing() || isDestroyed() || handedOffToGame) return;
            File mob = LauncherBackend.mobileTxtFile(this);
            String val = LauncherBackend.getKv(mob, "workshopUpdates", "1");
            if ("0".equals(val) || "false".equalsIgnoreCase(val)) return;
            if (!LauncherBackend.hasRememberedSteamLogin(this)) return;
            String today = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date());
            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            if (today.equals(sp.getString("ws_auto_check_day", ""))) return;
            wsAutoUpdateCheckPending = true;
            if (!isProcessRunning(":workshop"))
            {
                startWorkshopServiceInternal(true);
            }
            else
            {
                uiHandler.removeCallbacks(workshopPollTicker);
                uiHandler.postDelayed(workshopPollTicker, 300L);
            }
        }
        catch (Throwable ignored) {}
    }

    private void stopWorkshopService()
    {
        try
        {
            Intent i = new Intent(this, WorkshopService.class);
            i.setAction(WorkshopService.ACTION_STOP);
            startService(i);
            toast("正在关闭后台工坊服务…");
        }
        catch (Throwable ignored) {}
    }

    private static String computeWorkshopFingerprint(boolean running, LauncherBackend.WorkshopStateSnapshot s)
    {
        if (s == null || !s.valid) return running + "|invalid";
        StringBuilder sb = new StringBuilder();
        sb.append(running).append('|').append(s.sessionState).append('|').append(s.account)
          .append('|').append(s.message).append('|').append(s.codePrompt)
          .append('|').append(s.qrUrl).append('|').append(s.busy).append('|').append(s.status)
          .append('|').append(s.connectPhase).append('|').append(s.connectedHost)
          .append('|').append(s.connectedPingMs).append('|').append(s.cdnHost)
          .append('|').append(s.netMode).append('|').append(s.cellId).append('|').append(s.concurrency)
          .append('|').append(s.queueDone).append('|').append(s.queueTotal).append('|').append(s.activeItemId)
          .append('|').append(s.items.size());
        for (LauncherBackend.WorkshopItemInfo it : s.items)
        {
            sb.append(';').append(it.id).append(':').append(it.state).append(':').append(it.selected)
              .append(':').append(Math.round(it.progress * 100f))
              .append(':').append(it.previewUrl != null ? it.previewUrl.length() : 0)
              .append(':').append(it.speedBytesPerSec / 8192L)
              .append(':').append(it.downloadedBytes / 65536L);
        }
        return sb.toString();
    }

    private String detectGpuPipelineHint()
    {
        try
        {
            LauncherBackend.DeviceHardwareProfile hw = LauncherBackend.detectHardwareProfile(this);
            boolean dimMode = LauncherBackend.isDimensityModeActive(this);
            boolean guardOn = !LauncherBackend.isHardwareGuardUnlocked(this);
            String guardTxt = guardOn ? "防误触已开启" : "已临时解锁";
            String gpu = hw.gpuName != null ? hw.gpuName.trim() : "";
            String chipName = (!gpu.isEmpty() && !"?".equals(gpu)) ? gpu : hw.socName;
            if (dimMode)
            {
                return chipName + " · 天玑模式（ASTC 4×4 · " + guardTxt + "）";
            }
            if (hw.isAdreno || hw.isSnapdragonOrAdreno || (!gpu.isEmpty() && gpu.toLowerCase(Locale.US).contains("adreno")))
            {
                String extra = hw.isLegacyAdreno ? " · Adreno <800 CPU图集护航" : " · 原生 BC7";
                return chipName + " · 骁龙模式（" + guardTxt + extra + "）";
            }
            if (chipName != null && !chipName.isEmpty() && !"Unknown SoC".equals(chipName))
            {
                return chipName + " · 骁龙模式（" + guardTxt + "）";
            }
        }
        catch (Throwable ignored) {}
        return "首次进游戏后自动识别 GPU（Adreno 用原生 BC7，Mali 用 ASTC）";
    }

    private void triggerTexBackupAuditAsync()
    {
        if (texAuditBusy) return;
        texAuditBusy = true;
        final Context appCtx = getApplicationContext();
        statsWorker.execute(new Runnable()
        {
            @Override public void run()
            {
                final LauncherBackend.TextureBackupAudit res = LauncherBackend.auditBackedUpTextures(appCtx);
                uiHandler.post(new Runnable()
                {
                    @Override public void run()
                    {
                        texAuditBusy = false;
                        lastTexBackupAudit = res;
                        if (!isFinishing() && !isDestroyed() && activeTab == TAB_FILES && "tex".equals(filesSubView))
                        {
                            renderActiveTab();
                        }
                    }
                });
            }
        });
    }

    // Embedded into 目录管理 -> 贴图优化 (never deleted, zero Dock crowding)
    private void populateTexOptimizerView(LinearLayout rightCol)
    {
        final File mobileFile = LauncherBackend.mobileTxtFile(this);
        LinkedHashMap<String, String> mob = LauncherBackend.readKv(mobileFile);

        if (lastTexBackupAudit == null && !texAuditBusy)
        {
            triggerTexBackupAuditAsync();
        }

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(LauncherUi.dp(this, 14), LauncherUi.dp(this, 12), LauncherUi.dp(this, 14), LauncherUi.dp(this, 14));

        LinearLayout gpuCard = LauncherUi.groupCard(this, pal);
        TextView texTag = LauncherUi.goldTag(this, pal, LauncherBackend.formatBytes(stats.textureCacheBytes) + " ›");
        texTag.setClickable(true);
        texTag.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v) { jumpToFolderInBrowser(new File(LauncherBackend.rwUserDir(LauncherActivity.this), "TextureCache")); }
        });
        LauncherUi.attachPressMotion(texTag);
        gpuCard.addView(cardHeader("01 // GPU TEXTURE PIPELINE", "显卡贴图管线与图集保护", texTag));
        gpuCard.addView(LauncherUi.fullDivider(this, pal));

        final LauncherBackend.DeviceHardwareProfile texHw = LauncherBackend.detectHardwareProfile(this);
        final boolean texDimMode = LauncherBackend.isDimensityModeActive(this);
        final boolean texGuardLocked = isDimensityGuardLocked();
        final boolean texQcomLocked = isSnapdragonGuardLocked();
        final String texQcomAstcReason = "骁龙原生 BC7，无需 ASTC";
        String gpuBannerText = detectGpuPipelineHint();
        if (texDimMode)
        {
            long[] astcStats = LauncherBackend.readAstcCacheStats(this);
            gpuBannerText = gpuBannerText + "\nASTC 缓存 (astc1)：" + astcStats[0] + " 项 · "
                + LauncherBackend.formatBytes(astcStats[1]);
        }
        TextView gpuInfo = LauncherUi.text(this, gpuBannerText, 11.5f,
            (texDimMode || texQcomLocked) ? pal.accent : pal.secondary, false);
        gpuInfo.setPadding(LauncherUi.dp(this, 14), LauncherUi.dp(this, 8), LauncherUi.dp(this, 14), LauncherUi.dp(this, 6));
        gpuCard.addView(gpuInfo);
        gpuCard.addView(LauncherUi.insetDivider(this, pal));

        final boolean atlasCheckOn = !"0".equals(mob.get("atlasCheck"));
        gpuCard.addView(guardRowIfLocked(LauncherUi.settingRow(this, pal,
            "静态图集启动自检 (atlasCheck)",
            "进主菜单核验图集，损坏时自动重建",
            LauncherUi.appleSwitch(this, pal, atlasCheckOn, new Runnable()
            {
                @Override public void run()
                {
                    boolean cur = !"0".equals(LauncherBackend.readKv(mobileFile).get("atlasCheck"));
                    LauncherBackend.setKv(mobileFile, "atlasCheck", cur ? "0" : "1");
                    renderActiveTab();
                }
            })), texGuardLocked || texQcomLocked, texQcomLocked, "保持图集自检防贴图错乱"));
        gpuCard.addView(LauncherUi.insetDivider(this, pal));

        String rawVerify = mob.containsKey("atlasVerify") ? mob.get("atlasVerify") : "auto";
        String curVerify = ("0".equals(rawVerify) || "1".equals(rawVerify)) ? rawVerify : "auto";
        final boolean lockVerifyOff = (texQcomLocked && texHw.isLegacyAdreno) || (texGuardLocked && texHw.isLegacyMali);
        gpuCard.addView(LauncherUi.settingRow(this, pal,
            "图集缓存逐块校验 (atlasVerify)",
            lockVerifyOff ? "Adreno 6xx/7xx 与老 Mali 禁关防缺块" : "排查贴图黑块或错乱时可强制开启",
            LauncherUi.segmentedControl(this, pal,
                new String[] { "自动", "关闭", "开启" },
                new String[] { "auto", "0", "1" },
                curVerify, false, new boolean[] { false, lockVerifyOff, false }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v)
                {
                    if (lockVerifyOff && "0".equals(v))
                    {
                        if (texQcomLocked) showSnapdragonGuardBlockedToast("Adreno 6xx/7xx 禁关逐块校验");
                        else showDimensityGuardBlockedToast("老 Mali 禁关逐块校验");
                        renderActiveTab();
                        return;
                    }
                    LauncherBackend.setKv(mobileFile, "atlasVerify", v);
                    renderActiveTab();
                }
            })));
        gpuCard.addView(LauncherUi.insetDivider(this, pal));

        String rawAtlasCpu = mob.containsKey("atlasCpuEncode") ? mob.get("atlasCpuEncode") : "auto";
        String curAtlasCpu = ("0".equals(rawAtlasCpu) || "1".equals(rawAtlasCpu)) ? rawAtlasCpu : "auto";
        final boolean lockAtlasGpu = texQcomLocked && texHw.isLegacyAdreno;
        gpuCard.addView(LauncherUi.settingRow(this, pal,
            "图集编码方式 (atlasCpuEncode)",
            lockAtlasGpu ? "Adreno 6xx/7xx 禁切 GPU 防缺块" : "图集编码异常时可切 CPU（重启生效）",
            LauncherUi.segmentedControl(this, pal,
                new String[] { "自动", "GPU", "CPU" },
                new String[] { "auto", "0", "1" },
                curAtlasCpu, false, new boolean[] { false, lockAtlasGpu, false }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v)
                {
                    if (lockAtlasGpu && "0".equals(v))
                    {
                        showSnapdragonGuardBlockedToast("Adreno 6xx/7xx 禁切 GPU 图集编码");
                        renderActiveTab();
                        return;
                    }
                    LauncherBackend.setKv(mobileFile, "atlasCpuEncode", v);
                    renderActiveTab();
                }
            })));
        gpuCard.addView(LauncherUi.insetDivider(this, pal));

        String rawTexBuild = mob.containsKey("gpuTextureBuild") ? mob.get("gpuTextureBuild") : "auto";
        String curTexBuild = ("0".equals(rawTexBuild) || "1".equals(rawTexBuild)) ? rawTexBuild : "auto";
        gpuCard.addView(LauncherUi.settingRow(this, pal,
            "散图加载编码器 (gpuTextureBuild)",
            "花图/黑叉可切 CPU，禁强 GPU 以保留安全回退",
            LauncherUi.segmentedControl(this, pal,
                new String[] { "自动", "CPU 最稳", "GPU 加速" },
                new String[] { "auto", "0", "1" },
                curTexBuild, false, new boolean[] { false, false, texGuardLocked || texQcomLocked }, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v)
                {
                    if ((texGuardLocked || texQcomLocked) && "1".equals(v))
                    {
                        if (texQcomLocked) showSnapdragonGuardBlockedToast("禁强 GPU 以保留 DEVICE_LOST 回退");
                        else showDimensityGuardBlockedToast("禁强 GPU 以保留 DEVICE_LOST 回退");
                        renderActiveTab();
                        return;
                    }
                    LauncherBackend.setKv(mobileFile, "gpuTextureBuild", v);
                    renderActiveTab();
                }
            })));
        gpuCard.addView(LauncherUi.insetDivider(this, pal));

        boolean astcOn = !"0".equals(mob.get("astc"));
        gpuCard.addView(guardRowIfLocked(LauncherUi.settingRow(this, pal,
            "ASTC 硬件压缩 (astc)",
            "仅天玑/Mali 生效，骁龙原生用 BC7",
            LauncherUi.appleSwitch(this, pal, astcOn, new Runnable()
            {
                @Override public void run()
                {
                    boolean cur = !"0".equals(LauncherBackend.readKv(mobileFile).get("astc"));
                    LauncherBackend.setKv(mobileFile, "astc", cur ? "0" : "1");
                    renderActiveTab();
                }
            })), texGuardLocked || texQcomLocked, texQcomLocked,
            texQcomLocked ? texQcomAstcReason : "Mali 关 ASTC 显存暴涨 4 倍"));
        gpuCard.addView(LauncherUi.insetDivider(this, pal));

        String rawFileAq = mob.containsKey("astcQuality") ? mob.get("astcQuality") : "10";
        String curQual = ("0".equals(rawFileAq) || "10".equals(rawFileAq) || "60".equals(rawFileAq) || "98".equals(rawFileAq))
            ? rawFileAq : ("85".equals(rawFileAq) ? "98" : "10");
        gpuCard.addView(guardRowIfLocked(LauncherUi.settingRow(this, pal,
            "ASTC 编码画质",
            "仅天玑/Mali 生效（推荐 10，老 Mali 选 0）",
            LauncherUi.segmentedControl(this, pal,
                new String[] { "极速 0", "标准 10", "高清 60", "精细 98" },
                new String[] { "0", "10", "60", "98" },
                curQual, false, !texQcomLocked ? new boolean[] { false, false, false, texGuardLocked } : null, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v)
                {
                    if (texGuardLocked && "98".equals(v))
                    {
                        showDimensityGuardBlockedToast("98 档极慢易退回 4 倍 RGBA");
                        renderActiveTab();
                        return;
                    }
                    LauncherBackend.setKv(mobileFile, "astcQuality", v);
                    renderActiveTab();
                }
            })), texQcomLocked, true, texQcomAstcReason));
        gpuCard.addView(LauncherUi.insetDivider(this, pal));

        String rawFileMb = mob.containsKey("astcCacheMB") ? mob.get("astcCacheMB") : "auto";
        String curMb = ("2048".equals(rawFileMb) || "4096".equals(rawFileMb) || "6144".equals(rawFileMb)) ? rawFileMb : "auto";
        gpuCard.addView(guardRowIfLocked(LauncherUi.settingRow(this, pal,
            "ASTC 磁盘缓存上限",
            "仅天玑/Mali 生效，自动分配 3G~8G",
            LauncherUi.segmentedControl(this, pal, new String[] { "自动", "2G", "4G", "6G" }, new String[] { "auto", "2048", "4096", "6144" }, curMb, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v)
                {
                    if ("auto".equals(v)) LauncherBackend.removeKv(mobileFile, "astcCacheMB");
                    else LauncherBackend.setKv(mobileFile, "astcCacheMB", v);
                    renderActiveTab();
                }
            })), texQcomLocked, true, texQcomAstcReason));
        gpuCard.addView(LauncherUi.insetDivider(this, pal));

        gpuCard.addView(LauncherUi.settingRow(this, pal, "清空已生成贴图与图集缓存",
            "重置 TextureCache 与图集记录，下次启动会重新生成干净缓存",
            LauncherUi.neutralButton(this, pal, "清空", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    LauncherUi.showAppleDialog(LauncherActivity.this, "清空贴图与图集缓存",
                        "清空 " + LauncherBackend.formatBytes(stats.textureCacheBytes) + " 贴图缓存及图集/DDS旧记录？", null, "清空", false, new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherBackend.deleteRecursive(new File(LauncherBackend.rwUserDir(LauncherActivity.this), "TextureCache"));
                            LauncherBackend.invalidateStaleTextureCaches(LauncherActivity.this);
                            refreshStatsAsync();
                            toast("已清空贴图与图集缓存");
                        }
                    }, "取消", null);
                }
            })));
        inner.addView(gpuCard);
        inner.addView(LauncherUi.vGap(this, 12));

        LinearLayout pngCard = LauncherUi.groupCard(this, pal);
        pngCard.addView(cardHeader("02 // OFFLINE DOWNSCALE", "超大贴图安全瘦身 v2", null));
        pngCard.addView(LauncherUi.fullDivider(this, pal));

        if (texDimMode)
        {
            final int recDim = (stats != null && stats.totalRamMb > 0L && stats.totalRamMb <= 8500L) ? 512 : 1024;
            pngCard.addView(LauncherUi.settingRow(this, pal,
                "天玑模式贴图瘦身推荐（" + recDim + "px）",
                "将 2K/4K 大图缩至 " + recDim + "px，提速 ASTC 转码并自动清旧缓存",
                LauncherUi.goldButton(this, pal, "按 " + recDim + " 扫描", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        selectedTexMaxDim = recDim;
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("tex_max_dim", selectedTexMaxDim).apply();
                        lastTexScan = null;
                        renderActiveTab();
                        startTexScanTask();
                    }
                })));
            pngCard.addView(LauncherUi.insetDivider(this, pal));
        }

        pngCard.addView(LauncherUi.settingRow(this, pal, "单边上限",
            "仅处理 Textures/ 普通贴图 · 自动4倍对齐 · 同步缩放遮罩 · 跳过UI/特效/DDS/精灵表",
            LauncherUi.segmentedControl(this, pal, new String[] { "512", "1024", "2048" }, new String[] { "512", "1024", "2048" },
                String.valueOf(selectedTexMaxDim), new LauncherUi.SegmentListener()
                {
                    @Override public void onSelect(String v)
                    {
                        selectedTexMaxDim = Integer.parseInt(v);
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("tex_max_dim", selectedTexMaxDim).apply();
                        lastTexScan = null;
                        renderActiveTab();
                    }
                })));

        if (texAuditBusy)
        {
            pngCard.addView(LauncherUi.insetDivider(this, pal));
            pngCard.addView(LauncherUi.settingRow(this, pal, "已有贴图备份体检", "正在核对遮罩一致性、4 倍对齐与 DDS 冲突…",
                LauncherUi.tag(this, "检测中", pal.inputBg, pal.tertiary)));
        }
        else if (lastTexBackupAudit != null && lastTexBackupAudit.totalBackedUp > 0)
        {
            pngCard.addView(LauncherUi.insetDivider(this, pal));
            if (lastTexBackupAudit.problemFileCount > 0 || lastTexBackupAudit.unchangedBackupCount > 0)
            {
                List<String> parts = new ArrayList<String>();
                if (lastTexBackupAudit.maskMismatchCount > 0) parts.add("遮罩错位 " + lastTexBackupAudit.maskMismatchCount);
                if (lastTexBackupAudit.nonMod4Count > 0) parts.add("非4倍对齐 " + lastTexBackupAudit.nonMod4Count);
                if (lastTexBackupAudit.ddsConflictCount > 0) parts.add("DDS冲突 " + lastTexBackupAudit.ddsConflictCount);
                if (lastTexBackupAudit.unsafePathOrAspectCount > 0) parts.add("非贴图/UI误压 " + lastTexBackupAudit.unsafePathOrAspectCount);
                if (lastTexBackupAudit.unchangedBackupCount > 0) parts.add("冗余备份 " + lastTexBackupAudit.unchangedBackupCount);
                StringBuilder sb = new StringBuilder("检出旧版遗留问题（备份共 " + lastTexBackupAudit.totalBackedUp + " 张）：");
                for (int pi = 0; pi < parts.size(); pi++)
                {
                    if (pi > 0) sb.append(" · ");
                    sb.append(parts.get(pi));
                }
                pngCard.addView(LauncherUi.settingRow(this, pal, "旧备份异常体检", sb.toString(),
                    LauncherUi.goldButton(this, pal, "一键修复异常并清缓存", new View.OnClickListener()
                    {
                        @Override public void onClick(View v) { startTexRepairTask(); }
                    })));
            }
            else
            {
                pngCard.addView(LauncherUi.settingRow(this, pal, "已有贴图备份体检",
                    "已备份 " + lastTexBackupAudit.totalBackedUp + " 张（全部符合 4 倍对齐与遮罩一致规则）",
                    LauncherUi.neutralButton(this, pal, "复检", new View.OnClickListener()
                    {
                        @Override public void onClick(View v) { lastTexBackupAudit = null; renderActiveTab(); }
                    })));
            }
        }
        pngCard.addView(LauncherUi.insetDivider(this, pal));

        LinearLayout pngBtns = LauncherUi.row(this);
        pngBtns.addView(LauncherUi.neutralButton(this, pal, "扫描", new View.OnClickListener() { @Override public void onClick(View v) { startTexScanTask(); } }));
        pngBtns.addView(LauncherUi.hGap(this, 8));
        pngBtns.addView(LauncherUi.primaryButton(this, pal, "压缩", new View.OnClickListener() { @Override public void onClick(View v) { startTexCompressTask(); } }));
        pngBtns.addView(LauncherUi.hGap(this, 8));
        pngBtns.addView(LauncherUi.tintedButton(this, pal, "还原", new View.OnClickListener() { @Override public void onClick(View v) { startTexRestoreTask(); } }));
        String scanHint = lastTexScan == null
            ? "点击扫描安全排查超限贴图"
            : ("可安全压缩 " + lastTexScan.oversizedCount + " 张（同步遮罩 " + lastTexScan.pairedMaskCount
                + " · 预计省显存 " + LauncherBackend.formatBytes(lastTexScan.estimatedVramSavedBytes)
                + " · 跳过DDS " + lastTexScan.skippedDdsCount + "/不安全 " + lastTexScan.skippedUnsafeCount + "）");
        pngCard.addView(LauncherUi.settingRow(this, pal, "批量处理", scanHint, pngBtns));
        inner.addView(pngCard);

        rightCol.addView(inner);
    }

    private void startTexRepairTask()
    {
        final Context appCtx = getApplicationContext();
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "tex_repair", "修复异常贴图", "正在按备份体检并还原异常贴图…", false, true, false, TAB_FILES,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final String summary = LauncherBackend.repairLegacyCompressedTextures(appCtx, item.cancelFlag, new LauncherBackend.ProgressCallback()
                    {
                        @Override public void onProgress(final int pct, final String line) { item.update(pct, line); }
                    });
                    final LauncherBackend.TextureBackupAudit refreshed = LauncherBackend.auditBackedUpTextures(appCtx);
                    if (item.isCancelled()) item.cancelled(summary);
                    else item.complete(summary, null, null);
                    onBackgroundTaskResult(appCtx, TAB_FILES, new Runnable()
                    {
                        @Override public void run()
                        {
                            lastTexBackupAudit = refreshed;
                            lastTexScan = null;
                        }
                    }, summary);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台修复异常贴图并清理旧缓存，可在「任务中心」查看进度");
    }

    private void startTexScanTask()
    {
        final Context appCtx = getApplicationContext();
        final int maxDim = selectedTexMaxDim;
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "tex_scan", "扫描超大贴图", "正在安全扫描启用模组贴图 (>" + maxDim + "px)…", false, true, false, TAB_FILES,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final LauncherBackend.TextureScanResult res = LauncherBackend.scanActiveModTextures(appCtx, maxDim, item.cancelFlag, new LauncherBackend.ProgressCallback()
                    {
                        @Override public void onProgress(final int pct, final String line) { item.update(pct, line); }
                    });
                    final LauncherBackend.TextureBackupAudit audit = LauncherBackend.auditBackedUpTextures(appCtx);
                    if (item.isCancelled())
                    {
                        item.cancelled("已中止超大贴图扫描");
                        onBackgroundTaskResult(appCtx, TAB_FILES, null, "已中止超大贴图扫描");
                        return;
                    }
                    final String msg = "可安全压缩 " + res.oversizedCount + " 张（同步遮罩 " + res.pairedMaskCount
                        + " 张），预计省显存 " + LauncherBackend.formatBytes(res.estimatedVramSavedBytes)
                        + "；已跳过 DDS " + res.skippedDdsCount + " / 非安全贴图 " + res.skippedUnsafeCount
                        + "（已有备份 " + res.backedUpCount + " 张）";
                    if (res.oversizedCount > 0)
                    {
                        for (int i = 0; i < Math.min(30, res.oversizedFiles.size()); i++)
                        {
                            item.appendDetail("• " + res.oversizedFiles.get(i).getName());
                        }
                        item.complete(msg, "立即压缩", new Runnable()
                        {
                            @Override public void run()
                            {
                                LauncherActivity act = liveActivity();
                                if (act != null && !act.isFinishing() && !act.isDestroyed()) act.startTexCompressTask();
                            }
                        });
                    }
                    else
                    {
                        item.complete(msg, null, null);
                    }
                    onBackgroundTaskResult(appCtx, TAB_FILES, new Runnable()
                    {
                        @Override public void run()
                        {
                            lastTexScan = res;
                            lastTexBackupAudit = audit;
                        }
                    }, "贴图扫描完成：" + msg);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台扫描超大贴图，可在「任务中心」查看进度");
    }

    private void startTexCompressTask()
    {
        if (lastTexScan == null || lastTexScan.oversizedFiles.isEmpty()) { toast("请先扫描"); return; }
        final Context appCtx = getApplicationContext();
        final List<File> targets = new ArrayList<File>(lastTexScan.oversizedFiles);
        final int maxDim = selectedTexMaxDim;
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "tex_compress", "安全压缩超大贴图", "共 " + targets.size() + " 张（>" + maxDim + "px）…", false, true, false, TAB_FILES,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final String summary = LauncherBackend.compressOversizedTextures(appCtx, targets, maxDim, item.cancelFlag, new LauncherBackend.ProgressCallback()
                    {
                        @Override public void onProgress(final int pct, final String line) { item.update(pct, line); }
                    });
                    final LauncherBackend.TextureBackupAudit audit = LauncherBackend.auditBackedUpTextures(appCtx);
                    if (item.isCancelled()) item.cancelled(summary);
                    else item.complete(summary, null, null);
                    onBackgroundTaskResult(appCtx, TAB_FILES, new Runnable()
                    {
                        @Override public void run()
                        {
                            lastTexBackupAudit = audit;
                            lastTexScan = null;
                        }
                    }, summary);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台压缩贴图，可在「任务中心」查看进度");
    }

    private void startTexRestoreTask()
    {
        final Context appCtx = getApplicationContext();
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "tex_restore", "还原原始贴图", "正在还原备份贴图并清理旧缓存…", false, true, false, TAB_FILES,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final int n = LauncherBackend.restoreBackedUpTextures(appCtx, item.cancelFlag, new LauncherBackend.ProgressCallback()
                    {
                        @Override public void onProgress(final int pct, final String line) { item.update(pct, line); }
                    });
                    final LauncherBackend.TextureBackupAudit audit = LauncherBackend.auditBackedUpTextures(appCtx);
                    String msg = item.isCancelled()
                        ? ("已中止还原（已还原 " + n + " 张）")
                        : ("已还原 " + n + " 张原始贴图并清理旧缓存");
                    if (item.isCancelled()) item.cancelled(msg);
                    else item.complete(msg, null, null);
                    onBackgroundTaskResult(appCtx, TAB_FILES, new Runnable()
                    {
                        @Override public void run()
                        {
                            lastTexBackupAudit = audit;
                            lastTexScan = null;
                        }
                    }, msg);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台还原原始贴图，可在「任务中心」查看进度");
    }

    // =========================================================================
    // TAB 4: AI 工具 — Segmented Switch: 智能汉化 | AI 日志红字排错
    // =========================================================================

    private void renderAiTab()
    {
        boolean phonePort = isPhonePortrait();
        boolean compactW = isCompactWidth();
        LinearLayout swBar = new LinearLayout(this);
        swBar.setOrientation((phonePort || compactW) ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!phonePort && !compactW) swBar.setGravity(Gravity.CENTER_VERTICAL);
        guideTargetAiBar = swBar;
        swBar.setPadding(0, 0, 0, LauncherUi.dp(this, (phonePort || compactW) ? 10 : 12));
        View aiModeSeg = LauncherUi.segmentedControl(this, pal,
            (phonePort || compactW) ? new String[] { "智能汉化", "译文编辑", "红字排错" } : new String[] { "智能汉化", "译文精修·词典", "日志红字排错" },
            new String[] { "translate", "editor", "logfix" },
            aiSubMode, phonePort || compactW, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v)
                {
                    if ("editor".equals(v)) aiEditorDirty = true;
                    openPage(TAB_AI, v);
                }
            });
        swBar.addView(aiModeSeg);
        String aiTopNote = "logfix".equals(aiSubMode)
            ? "自动提取 Player / Port17 日志红字并 AI 定位故障模组"
            : ("editor".equals(aiSubMode)
                ? "手动修改 / 撤回已生成译文、重译单条与维护术语词典"
                : "智能识别接口与可用模型 · 后台生成 Port17_AI_*.xml 译文");
        if (phonePort || compactW)
        {
            TextView noteTv = LauncherUi.text(this, aiTopNote, 11.5f, pal.secondary, false);
            noteTv.setPadding(LauncherUi.dp(this, 4), LauncherUi.dp(this, 6), 0, 0);
            swBar.addView(noteTv);
        }
        else
        {
            swBar.addView(LauncherUi.flexSpacer(this));
            swBar.addView(LauncherUi.text(this, aiTopNote, 12f, pal.secondary, false));
        }
        contentContainer.addView(swBar);

        if ("editor".equals(aiSubMode))
        {
            renderAiWorkbenchView();
            return;
        }
        if ("logfix".equals(aiSubMode))
        {
            renderAiLogTroubleshooterView();
            return;
        }

        final SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        String savedEndpoint = sp.getString("ai_endpoint", "https://api.deepseek.com/v1/chat/completions");
        String savedModel = sp.getString("ai_model", "deepseek-chat");
        String savedKey = sp.getString("ai_key", "");

        String curPreset = savedEndpoint.contains("deepseek.com") ? "ds"
            : savedEndpoint.contains("siliconflow") ? "sf"
            : savedEndpoint.contains("openai.com") ? "oai" : "custom";
        String providerBadge = !aiDetectedProvider.isEmpty() ? aiDetectedProvider
            : ("ds".equals(curPreset) ? "深度求索"
            : "sf".equals(curPreset) ? "硅基流动"
            : "oai".equals(curPreset) ? "OpenAI" : "自定义");
        String subHint = !aiPresetNotice.isEmpty() ? aiPresetNotice : "支持只填域名，识别可自动拉取模型";

        // Left Column: Smart API Endpoint Recognition & Model Selector
        LinearLayout cfgCard = LauncherUi.groupCard(this, pal);
        cfgCard.addView(cardHeader("01 // AI ENDPOINT", "智能接口识别", LauncherUi.goldTag(this, pal, providerBadge)));
        cfgCard.addView(LauncherUi.fullDivider(this, pal));

        final EditText etEndpoint = LauncherUi.input(this, pal, "接口地址（可只填域名，如 api.deepseek.com）", savedEndpoint, false);
        final EditText etModel = LauncherUi.input(this, pal, "模型名称（点击智能识别可自动推荐）", savedModel, false);
        final EditText etKey = LauncherUi.input(this, pal, "访问密钥（仅存本地，可先填密钥再识别）", savedKey, true);

        cfgCard.addView(LauncherUi.settingRow(this, pal, "常用预设", subHint,
            LauncherUi.segmentedControl(this, pal, new String[] { "深度求索", "硅基流动", "通用接口" }, new String[] { "ds", "sf", "oai" }, curPreset, isPhonePortrait(), new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v)
                {
                    String newEp, newMd, label;
                    if ("ds".equals(v)) { newEp = "https://api.deepseek.com/v1/chat/completions"; newMd = "deepseek-chat"; label = "深度求索"; }
                    else if ("sf".equals(v)) { newEp = "https://api.siliconflow.cn/v1/chat/completions"; newMd = "deepseek-ai/DeepSeek-V3"; label = "硅基流动"; }
                    else { newEp = "https://api.openai.com/v1/chat/completions"; newMd = "gpt-4o-mini"; label = "OpenAI"; }
                    aiDetectedProvider = label;
                    discoveredAiModels.clear();
                    sp.edit().putString("ai_endpoint", newEp).putString("ai_model", newMd)
                        .putString("ai_provider", label)
                        .putString("ai_key", etKey.getText().toString().trim()).apply();
                    aiPresetJustSwitched = true;
                    aiPresetNotice = "已切至「" + label + "」（" + newMd + "）";
                    toast("已切换为 " + label);
                    renderActiveTab();
                }
            })));
        cfgCard.addView(LauncherUi.insetDivider(this, pal));

        LinearLayout formPad = new LinearLayout(this);
        formPad.setOrientation(LinearLayout.VERTICAL);
        formPad.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 12), LauncherUi.dp(this, 16), LauncherUi.dp(this, 14));
        formPad.addView(etEndpoint, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        formPad.addView(LauncherUi.vGap(this, 10));
        formPad.addView(etModel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        formPad.addView(LauncherUi.vGap(this, 10));
        formPad.addView(etKey, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        formPad.addView(LauncherUi.vGap(this, 12));

        if (aiPresetJustSwitched)
        {
            aiPresetJustSwitched = false;
            LauncherUi.flashInputHighlight(etEndpoint, this, pal);
            LauncherUi.flashInputHighlight(etModel, this, pal);
        }

        // Row 1: Smart Auto-Recognition + Model Picker
        LinearLayout smartRow = LauncherUi.row(this);
        TextView btnSmartDetect = LauncherUi.goldButton(this, pal, "智能识别接口", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                runSmartAiDetect(etEndpoint.getText().toString().trim(), etKey.getText().toString().trim(), etModel.getText().toString().trim());
            }
        });
        LauncherUi.attachLeadingSparkle(this, btnSmartDetect, 12.5f, false, false, pal.goldInk);
        smartRow.addView(btnSmartDetect);
        if (!discoveredAiModels.isEmpty())
        {
            smartRow.addView(LauncherUi.hGap(this, 8));
            smartRow.addView(LauncherUi.tintedButton(this, pal, "选模型 (" + discoveredAiModels.size() + ")", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    showAiModelPickerDialog(etEndpoint.getText().toString().trim(), etKey.getText().toString().trim(), etModel.getText().toString().trim());
                }
            }));
        }
        smartRow.addView(LauncherUi.flexSpacer(this));
        smartRow.addView(LauncherUi.neutralButton(this, pal, "术语词典", new View.OnClickListener()
        {
            @Override public void onClick(View v) { showAiGlossaryDialog(); }
        }));
        smartRow.addView(LauncherUi.hGap(this, 6));
        smartRow.addView(LauncherUi.neutralButton(this, pal, "测试", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                final String ep = LauncherBackend.normalizeChatEndpointFast(etEndpoint.getText().toString().trim());
                final String md = etModel.getText().toString().trim();
                final String ky = etKey.getText().toString().trim();
                if (ep.isEmpty() || ky.isEmpty()) { toast("请填写地址和密钥"); return; }
                sp.edit().putString("ai_endpoint", ep).putString("ai_model", md).putString("ai_key", ky).apply();
                startAiTestTask(ep, md, ky);
            }
        }));
        formPad.addView(smartRow);
        formPad.addView(LauncherUi.vGap(this, 10));

        // Row 2: Save + Batch Size
        LinearLayout cfgBtns = LauncherUi.row(this);
        cfgBtns.addView(LauncherUi.primaryButton(this, pal, "保存配置", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                String ep = LauncherBackend.normalizeChatEndpointFast(etEndpoint.getText().toString().trim());
                String md = etModel.getText().toString().trim();
                sp.edit().putString("ai_endpoint", ep).putString("ai_model", md).putString("ai_key", etKey.getText().toString().trim()).apply();
                aiPresetNotice = "已保存（" + md + "）";
                toast("翻译设置已保存");
                renderActiveTab();
            }
        }));
        cfgBtns.addView(LauncherUi.flexSpacer(this));
        cfgBtns.addView(LauncherUi.text(this, "每批", 11.5f, pal.tertiary, false));
        cfgBtns.addView(LauncherUi.hGap(this, 6));
        cfgBtns.addView(LauncherUi.segmentedControl(this, pal, new String[] { "15", "25", "40" }, new String[] { "15", "25", "40" },
            String.valueOf(aiBatchSize), new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v) { aiBatchSize = Integer.parseInt(v); sp.edit().putInt("ai_batch", aiBatchSize).apply(); renderActiveTab(); }
            }));
        formPad.addView(cfgBtns);
        cfgCard.addView(formPad);

        // Right Column: Background Translate All (Runs While Playing!) + Mod List
        LinearLayout scanCard = LauncherUi.groupCard(this, pal);
        LinearLayout scanBtns = LauncherUi.row(this);
        if (AiTranslateService.running)
        {
            scanBtns.addView(LauncherUi.destructiveButton(this, pal, "停止后台汉化", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    AiTranslateService.requestStop();
                    toast("正在保存已完成词条并停止…");
                    updateLiveAiViewsInPlace();
                }
            }));
        }
        else
        {
            TextView btnBgAll = LauncherUi.goldButton(this, pal, "后台全部汉化", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    saveAiInputsAndStartAll(etEndpoint.getText().toString().trim(), etModel.getText().toString().trim(), etKey.getText().toString().trim());
                }
            });
            LauncherUi.attachLeadingSparkle(this, btnBgAll, 12.5f, false, false, pal.goldInk);
            scanBtns.addView(btnBgAll);
            scanBtns.addView(LauncherUi.hGap(this, 6));
            final LauncherTaskManager.TaskItem activeAiScan = LauncherTaskManager.findRunningByKey("ai_scan");
            if (activeAiScan != null)
            {
                scanBtns.addView(LauncherUi.tintedButton(this, pal, "扫描中 " + Math.max(0, activeAiScan.progress) + "%", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { showTaskCenterDialog(); }
                }));
            }
            else
            {
                scanBtns.addView(LauncherUi.neutralButton(this, pal, "扫描缺失", new View.OnClickListener() { @Override public void onClick(View v) { startAiScanTask(); } }));
            }
            scanBtns.addView(LauncherUi.hGap(this, 6));
            scanBtns.addView(LauncherUi.destructiveButton(this, pal, "清除", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    LauncherUi.showAppleDialog(LauncherActivity.this, "清除补充汉化", "仅删除启动器生成的 Port17_AI_*.xml 译文文件。", null, "清除", true, new Runnable()
                    {
                        @Override public void run()
                        {
                            int removed = LauncherBackend.cleanAllAiTranslations(LauncherActivity.this);
                            aiEditorDirty = true;
                            aiEditorResults = new ArrayList<LauncherBackend.EditableTranslationItem>();
                            toast("已清除 " + removed + " 个文件");
                            renderActiveTab();
                        }
                    }, "取消", null);
                }
            }));
        }
        scanCard.addView(cardHeader("02 // BACKGROUND TRANSLATE", "后台全部汉化" + (lastAiScan.isEmpty() ? "" : ("（" + lastAiScan.size() + "）")), scanBtns));
        scanCard.addView(LauncherUi.fullDivider(this, pal));

        // Live Background Progress / Status Strip (always visible!)
        LinearLayout bgStrip = new LinearLayout(this);
        bgStrip.setOrientation(LinearLayout.VERTICAL);
        bgStrip.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 12), LauncherUi.dp(this, 16), LauncherUi.dp(this, 12));
        LauncherTaskManager.TaskItem runningScan = !AiTranslateService.running ? LauncherTaskManager.findRunningByKey("ai_scan") : null;
        if (AiTranslateService.running)
        {
            bgStrip.setBackground(LauncherUi.roundRect(this, pal.dark ? 0x1A30D158 : 0x16248A3D, 0, 0f));
            LinearLayout hRow = LauncherUi.row(this);
            liveAiHeadline = LauncherUi.text(this, buildLiveAiHeadline(), 13.5f, pal.label, true);
            hRow.addView(liveAiHeadline, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            hRow.addView(LauncherUi.tag(this, "边玩边译", pal.greenTint, pal.green));
            bgStrip.addView(hRow);
            bgStrip.addView(LauncherUi.vGap(this, 8));

            liveAiProgressBar = LauncherUi.appleProgressBar(this, pal);
            liveAiProgressBar.setProgress(AiTranslateService.overallPercent());
            bgStrip.addView(liveAiProgressBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, LauncherUi.dp(this, 6)));
            bgStrip.addView(LauncherUi.vGap(this, 6));

            liveAiSubline = LauncherUi.text(this, AiTranslateService.statusLine, 11.5f, pal.secondary, false);
            liveAiSubline.setSingleLine(true);
            liveAiSubline.setEllipsize(TextUtils.TruncateAt.END);
            bgStrip.addView(liveAiSubline);
        }
        else if (runningScan != null)
        {
            bgStrip.setBackground(LauncherUi.roundRect(this, pal.accentTint, 0, 0f));
            LinearLayout hRow = LauncherUi.row(this);
            liveAiHeadline = LauncherUi.text(this, "后台正在扫描未汉化模组 · 可自由切换页面", 13.5f, pal.label, true);
            hRow.addView(liveAiHeadline, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            hRow.addView(LauncherUi.tag(this, "进行中", pal.card, pal.accent));
            bgStrip.addView(hRow);
            bgStrip.addView(LauncherUi.vGap(this, 8));

            liveAiProgressBar = LauncherUi.appleProgressBar(this, pal);
            liveAiProgressBar.setProgress(Math.max(0, Math.min(100, runningScan.progress)));
            bgStrip.addView(liveAiProgressBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, LauncherUi.dp(this, 6)));
            bgStrip.addView(LauncherUi.vGap(this, 6));

            liveAiSubline = LauncherUi.text(this, runningScan.status, 11.5f, pal.secondary, false);
            liveAiSubline.setSingleLine(true);
            liveAiSubline.setEllipsize(TextUtils.TruncateAt.END);
            bgStrip.addView(liveAiSubline);
        }
        else
        {
            String lastSum = AiTranslateService.readLastSummary(this);
            String titleLine = !lastSum.isEmpty() ? lastSum : "支持游玩时在后台持续全部汉化";
            bgStrip.addView(LauncherUi.text(this, titleLine, 12.5f, pal.label, true));
            TextView tip = LauncherUi.text(this, "点「后台全部汉化」后可以启动游戏。每译完一个模组会自动保存，重启游戏后生效。", 11.5f, pal.tertiary, false);
            tip.setPadding(0, LauncherUi.dp(this, 3), 0, 0);
            bgStrip.addView(tip);
        }
        scanCard.addView(bgStrip);
        scanCard.addView(LauncherUi.fullDivider(this, pal));

        if (lastAiScan.isEmpty())
        {
            scanCard.addView(LauncherUi.settingRow(this, pal, "尚未扫描明细列表", "可直接点「后台全部汉化」自动扫描并逐个翻译，或先点「扫描缺失」预览列表", null));
        }
        else
        {
            int limit = showAllAiMods ? lastAiScan.size() : Math.min(30, lastAiScan.size());
            for (int i = 0; i < limit; i++)
            {
                final LauncherBackend.ModTranslationStatus st = lastAiScan.get(i);
                if (i > 0) scanCard.addView(LauncherUi.insetDivider(this, pal));
                LinearLayout right = LauncherUi.row(this);
                right.addView(LauncherUi.tag(this, "缺 " + st.missingEntriesCount, pal.orangeTint, pal.orange));
                right.addView(LauncherUi.hGap(this, 6));
                TextView btnEditMod = LauncherUi.neutralButton(this, pal, "编辑", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        aiEditorModId = st.mod.packageId != null ? st.mod.packageId : "";
                        aiEditorQuery = "";
                        aiEditorAiOnly = true;
                        aiEditorDirty = true;
                        openPage(TAB_AI, "editor");
                    }
                });
                btnEditMod.setTextSize(11.5f);
                btnEditMod.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5.5f), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5.5f));
                right.addView(btnEditMod);
                right.addView(LauncherUi.hGap(this, 6));
                right.addView(LauncherUi.tintedButton(this, pal, "后台补全", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        saveAiInputsAndStartSingle(st, etEndpoint.getText().toString().trim(), etModel.getText().toString().trim(), etKey.getText().toString().trim());
                    }
                }));
                scanCard.addView(LauncherUi.settingRow(this, pal, st.mod.name, "英文 " + st.totalSourceEntries + " · 待补 " + st.missingEntriesCount, right));
            }
            if (lastAiScan.size() > limit)
            {
                scanCard.addView(LauncherUi.insetDivider(this, pal));
                scanCard.addView(LauncherUi.settingRow(this, pal, "还有 " + (lastAiScan.size() - limit) + " 个待汉化模组",
                    "「后台全部汉化」会自动涵盖全部 " + lastAiScan.size() + " 个模组",
                    LauncherUi.neutralButton(this, pal, "展开全部", new View.OnClickListener()
                    {
                        @Override public void onClick(View v) { showAllAiMods = true; renderActiveTab(); }
                    })));
            }
        }

        contentContainer.addView(twoColRow(cfgCard, 0.94f, scanCard, 1.06f, 14f));
    }

    private void triggerRefreshAiEditorResults()
    {
        aiEditorDirty = false;
        aiEditorLoading = true;
        aiEditorError = "";
        aiEditorProgress = "";
        aiEditorProgressPct = -1;
        final int gen = ++aiEditorGen;
        final String targetModId = aiEditorModId != null ? aiEditorModId : "";
        final String query = aiEditorQuery != null ? aiEditorQuery : "";
        final boolean aiOnly = aiEditorAiOnly;
        final Context appCtx = getApplicationContext();
        aiEditorWorker.execute(new Runnable()
        {
            @Override public void run()
            {
                try
                {
                    final List<LauncherBackend.ModMeta> mods = LauncherBackend.listModsWithTranslations(appCtx);
                    final java.util.LinkedHashMap<String, Integer> counts = new java.util.LinkedHashMap<String, Integer>();
                    for (int i = 0; i < mods.size(); i++)
                    {
                        LauncherBackend.ModMeta m = mods.get(i);
                        String pid = m.packageId != null ? m.packageId : "";
                        counts.put(pid, Integer.valueOf(LauncherBackend.countAiFilesInMod(m.dir)));
                    }
                    LauncherBackend.ModMeta matched = null;
                    if (!targetModId.isEmpty())
                    {
                        for (int i = 0; i < mods.size(); i++)
                        {
                            LauncherBackend.ModMeta m = mods.get(i);
                            if (m.packageId != null && m.packageId.equalsIgnoreCase(targetModId))
                            {
                                matched = m;
                                break;
                            }
                        }
                    }
                    final String nextModId = matched != null && matched.packageId != null ? matched.packageId : "";
                    final List<LauncherBackend.EditableTranslationItem> items;
                    if (matched != null)
                    {
                        // The single-mod view also indexes Defs, so its rows can show the English source.
                        items = LauncherBackend.loadModTranslationEntries(
                            appCtx, matched.dir, matched.packageId, matched.name, query, aiOnly, 240, true);
                    }
                    else
                    {
                        items = LauncherBackend.searchGlobalAiTranslations(appCtx, query, 240, new LauncherBackend.ProgressCallback()
                        {
                            @Override public void onProgress(final int percent, String logLine)
                            {
                                final String line = logLine != null ? logLine : "";
                                uiHandler.post(new Runnable()
                                {
                                    @Override public void run()
                                    {
                                        if (gen != aiEditorGen) return;
                                        aiEditorProgress = line;
                                        aiEditorProgressPct = Math.max(0, Math.min(100, percent));
                                        if (aiEditorStatusTv != null) aiEditorStatusTv.setText(buildAiEditorStatusLine());
                                        if (aiEditorProgressBar != null)
                                        {
                                            aiEditorProgressBar.setIndeterminate(false);
                                            aiEditorProgressBar.setProgress(aiEditorProgressPct);
                                        }
                                    }
                                });
                            }
                        });
                    }

                    uiHandler.post(new Runnable()
                    {
                        @Override public void run()
                        {
                            if (isFinishing() || isDestroyed() || gen != aiEditorGen) return;
                            aiEditorLoading = false;
                            aiEditorProgress = "";
                            aiEditorProgressPct = -1;
                            aiEditorModsCache = mods;
                            aiEditorModCounts.clear();
                            aiEditorModCounts.putAll(counts);
                            aiEditorModId = nextModId;
                            aiEditorResults = items;
                            autoIncludeBuiltInIfEmpty();
                            if (activeTab == TAB_AI && "editor".equals(aiSubMode)) renderActiveTab();
                        }
                    });
                }
                catch (final Throwable t)
                {
                    uiHandler.post(new Runnable()
                    {
                        @Override public void run()
                        {
                            if (isFinishing() || isDestroyed() || gen != aiEditorGen) return;
                            aiEditorLoading = false;
                            aiEditorProgress = "";
                            aiEditorProgressPct = -1;
                            String message = t.getMessage();
                            aiEditorError = (message != null && !message.isEmpty()) ? message : t.getClass().getSimpleName();
                            if (activeTab == TAB_AI && "editor".equals(aiSubMode)) renderActiveTab();
                        }
                    });
                }
            }
        });
    }

    /** When the AI-only view is empty for a chosen mod, show its built-in Chinese instead of an empty page. */
    private void autoIncludeBuiltInIfEmpty()
    {
        if (!aiEditorAiOnly || aiEditorLoading || !aiEditorResults.isEmpty()) return;
        if (aiEditorModId == null || aiEditorModId.isEmpty()) return;
        if (aiEditorModId.equals(aiEditorFallbackFor)) return;
        aiEditorFallbackFor = aiEditorModId;
        aiEditorAiOnly = false;
        aiEditorDirty = true;
    }

    private String buildAiEditorStatusLine()
    {
        if (aiEditorError != null && !aiEditorError.isEmpty())
        {
            return "检索失败：" + aiEditorError;
        }
        if (aiEditorLoading)
        {
            return aiEditorProgress != null && !aiEditorProgress.isEmpty()
                ? ("正在检索… · " + aiEditorProgress)
                : "正在检索汉化 XML 词条…（模组多时首次会稍久）";
        }
        String scope = aiEditorModId == null || aiEditorModId.isEmpty() ? "跨模组" : "当前模组";
        return "已找到 " + aiEditorResults.size() + (aiEditorResults.size() >= aiEditorShowLimit ? "+" : "")
            + " 条 · " + scope + " · " + (aiEditorAiOnly ? "仅 AI 补充" : "含内置中文")
            + (aiEditorQuery != null && !aiEditorQuery.isEmpty() ? (" · 关键词：" + aiEditorQuery) : "");
    }

    private void renderAiWorkbenchView()
    {
        if (aiEditorDirty && !aiEditorLoading)
        {
            triggerRefreshAiEditorResults();
        }

        final LinkedHashMap<String, String> glossary = LauncherBackend.loadAiGlossary(this);
        LauncherBackend.ModMeta selectedMod = null;
        for (int i = 0; i < aiEditorModsCache.size(); i++)
        {
            LauncherBackend.ModMeta m = aiEditorModsCache.get(i);
            if (m.packageId != null && m.packageId.equalsIgnoreCase(aiEditorModId))
            {
                selectedMod = m;
                break;
            }
        }
        if (!aiEditorModId.isEmpty() && selectedMod == null && !aiEditorLoading)
        {
            aiEditorModId = "";
        }

        // Left / Top Card: Workbench Controls & Glossary
        LinearLayout ctrlCard = LauncherUi.groupCard(this, pal);
        TextView btnGlossary = LauncherUi.tintedButton(this, pal, "术语词典 (" + glossary.size() + ")", new View.OnClickListener()
        {
            @Override public void onClick(View v) { showAiGlossaryDialog(); }
        });
        btnGlossary.setTextSize(11.5f);
        ctrlCard.addView(cardHeader("01 // WORKBENCH", "译文精修与术语", btnGlossary));
        ctrlCard.addView(LauncherUi.fullDivider(this, pal));
        aiEditorStatusTv = LauncherUi.text(this, buildAiEditorStatusLine(), 11.5f, pal.secondary, false);
        aiEditorStatusTv.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 8), LauncherUi.dp(this, 16), LauncherUi.dp(this, 2));
        ctrlCard.addView(aiEditorStatusTv);
        if (aiEditorLoading)
        {
            aiEditorProgressBar = LauncherUi.appleProgressBar(this, pal);
            if (aiEditorProgressPct >= 0)
            {
                aiEditorProgressBar.setIndeterminate(false);
                aiEditorProgressBar.setProgress(aiEditorProgressPct);
            }
            else
            {
                aiEditorProgressBar.setIndeterminate(true);
            }
            LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pbLp.leftMargin = LauncherUi.dp(this, 16);
            pbLp.rightMargin = LauncherUi.dp(this, 16);
            ctrlCard.addView(aiEditorProgressBar, pbLp);
        }
        else
        {
            aiEditorProgressBar = null;
        }

        String scopeLabel = selectedMod != null
            ? selectedMod.name
            : ("跨模组检索（全部 Port17_AI_*.xml · 可选定单模组共 " + aiEditorModsCache.size() + " 个）");
        ctrlCard.addView(LauncherUi.settingRow(this, pal, "筛选模组", scopeLabel,
            LauncherUi.tintedButton(this, pal, selectedMod != null ? "切换模组" : "选定模组", new View.OnClickListener()
            {
                @Override public void onClick(View v) { showAiModPickerDialog(); }
            })));

        if (selectedMod != null)
        {
            ctrlCard.addView(LauncherUi.insetDivider(this, pal));
            ctrlCard.addView(LauncherUi.settingRow(this, pal, "条目来源过滤",
                aiEditorAiOnly ? "当前仅看启动器 AI / 手动补充词条" : "当前包含模组自带内置中文 + AI 词条（可覆写任意条）",
                LauncherUi.segmentedControl(this, pal,
                    new String[] { "仅 AI 补充", "含内置中文" },
                    new String[] { "ai", "all" },
                    aiEditorAiOnly ? "ai" : "all", false, new LauncherUi.SegmentListener()
                    {
                        @Override public void onSelect(String val)
                        {
                            boolean next = "ai".equals(val);
                            if (next != aiEditorAiOnly)
                            {
                                aiEditorAiOnly = next;
                                aiEditorFallbackFor = "";
                                aiEditorShowLimit = 80;
                                aiEditorDirty = true;
                                renderActiveTab();
                            }
                        }
                    })));
        }

        ctrlCard.addView(LauncherUi.insetDivider(this, pal));
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.VERTICAL);
        searchBox.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 12), LauncherUi.dp(this, 16), LauncherUi.dp(this, 14));
        final EditText etQuery = LauncherUi.input(this, pal, "搜 Key / 中文译文 / 英文原文 / 模组名，多个词用空格（例：weapon 武器）", aiEditorQuery, false);
        searchBox.addView(etQuery, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        searchBox.addView(LauncherUi.vGap(this, 10));

        LinearLayout sBtns = LauncherUi.row(this);
        sBtns.addView(LauncherUi.primaryButton(this, pal, "检索词条", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                aiEditorQuery = etQuery.getText().toString().trim();
                aiEditorFallbackFor = "";
                aiEditorShowLimit = 80;
                aiEditorDirty = true;
                renderActiveTab();
            }
        }));
        sBtns.addView(LauncherUi.hGap(this, 6));
        sBtns.addView(LauncherUi.neutralButton(this, pal, "清空", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                aiEditorQuery = "";
                aiEditorModId = "";
                aiEditorFallbackFor = "";
                aiEditorShowLimit = 80;
                aiEditorDirty = true;
                renderActiveTab();
            }
        }));
        sBtns.addView(LauncherUi.flexSpacer(this));
        sBtns.addView(LauncherUi.goldButton(this, pal, "+ 手动词条", new View.OnClickListener()
        {
            @Override public void onClick(View v) { showAddManualTranslationDialog(); }
        }));
        searchBox.addView(sBtns);
        ctrlCard.addView(searchBox);

        ctrlCard.addView(LauncherUi.insetDivider(this, pal));
        LinearLayout tipPad = new LinearLayout(this);
        tipPad.setOrientation(LinearLayout.VERTICAL);
        tipPad.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 10), LauncherUi.dp(this, 16), LauncherUi.dp(this, 12));
        tipPad.addView(LauncherUi.text(this, "词汇规范：" + (glossary.isEmpty() ? "暂未设置术语，建议加入固定专有名词" : ("已启用 " + glossary.size() + " 条术语词典（自动注入后续 AI 翻译与重译提示词）")),
            11.5f, pal.secondary, false));
        ctrlCard.addView(tipPad);

        // Right / Bottom Card: Matched Entries List
        LinearLayout listCard = LauncherUi.groupCard(this, pal);
        TextView btnRef = LauncherUi.neutralButton(this, pal, "刷新", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                aiEditorDirty = true;
                renderActiveTab();
            }
        });
        btnRef.setTextSize(11.5f);
        String entriesTitle = aiEditorLoading
            ? "正在检索…"
            : ("匹配词条（" + aiEditorResults.size() + (aiEditorResults.size() >= aiEditorShowLimit ? "+" : "") + "）");
        listCard.addView(cardHeader("02 // ENTRIES", entriesTitle, btnRef));
        listCard.addView(LauncherUi.fullDivider(this, pal));

        if (aiEditorLoading)
        {
            String progress = aiEditorProgress != null && !aiEditorProgress.isEmpty()
                ? aiEditorProgress
                : "首次扫描会索引启用模组的语言与 Defs 文件，模组多时需要一点时间";
            listCard.addView(LauncherUi.settingRow(this, pal, "正在检索汉化 XML 词条…", progress, null));
        }
        else if (aiEditorError != null && !aiEditorError.isEmpty())
        {
            listCard.addView(LauncherUi.settingRow(this, pal, "检索失败", aiEditorError,
                LauncherUi.tintedButton(this, pal, "重试", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        aiEditorDirty = true;
                        renderActiveTab();
                    }
                })));
        }
        else if (aiEditorResults.isEmpty())
        {
            String emptyTitle = aiEditorModId.isEmpty() && aiEditorQuery.isEmpty()
                ? "暂未检测到 Port17_AI_*.xml 译文"
                : "当前条件下未找到匹配词条";
            String emptySub = selectedMod != null && aiEditorAiOnly
                ? "该模组主要含内置中文，可切到「含内置中文」查看全部条目，或新增手动词条。"
                : "请先在「智能汉化」页执行一次模组补全，或换一个模组 / 关键词重试。";
            LinearLayout emptyActs = LauncherUi.row(this);
            if (selectedMod != null && aiEditorAiOnly)
            {
                emptyActs.addView(LauncherUi.tintedButton(this, pal, "切到含内置中文", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        aiEditorAiOnly = false;
                        aiEditorFallbackFor = "";
                        aiEditorShowLimit = 80;
                        aiEditorDirty = true;
                        renderActiveTab();
                    }
                }));
                emptyActs.addView(LauncherUi.hGap(this, 8));
            }
            emptyActs.addView(LauncherUi.neutralButton(this, pal, "重试", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    aiEditorDirty = true;
                    renderActiveTab();
                }
            }));
            emptyActs.addView(LauncherUi.hGap(this, 8));
            emptyActs.addView(LauncherUi.goldButton(this, pal, "+ 新增词条", new View.OnClickListener()
            {
                @Override public void onClick(View v) { showAddManualTranslationDialog(); }
            }));
            listCard.addView(LauncherUi.settingRow(this, pal, emptyTitle, emptySub, emptyActs));
        }
        else
        {
            int maxShow = Math.min(aiEditorShowLimit, aiEditorResults.size());
            for (int i = 0; i < maxShow; i++)
            {
                final LauncherBackend.EditableTranslationItem item = aiEditorResults.get(i);
                if (i > 0) listCard.addView(LauncherUi.insetDivider(this, pal));

                LinearLayout rowBox = new LinearLayout(this);
                rowBox.setOrientation(LinearLayout.VERTICAL);
                rowBox.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 11), LauncherUi.dp(this, 16), LauncherUi.dp(this, 11));
                rowBox.setBackground(LauncherUi.tapBg(this, 0x00000000, pal.inputBg, 0, 0f));
                rowBox.setClickable(true);
                rowBox.setFocusable(true);
                rowBox.setOnClickListener(new View.OnClickListener()
                {
                    @Override public void onClick(View v) { showEditTranslationEntryDialog(item); }
                });

                LinearLayout top = LauncherUi.row(this);
                TextView tvKey = LauncherUi.text(this, item.key, 13f, pal.label, true);
                tvKey.setSingleLine(true);
                tvKey.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                top.addView(tvKey, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                top.addView(LauncherUi.hGap(this, 6));
                if (item.skipped)
                {
                    top.addView(LauncherUi.tag(this, "已保留英文", pal.orangeTint, pal.orange));
                    top.addView(LauncherUi.hGap(this, 4));
                }
                top.addView(item.fromAiFile
                    ? LauncherUi.tag(this, "AI 译文", pal.accentTint, pal.accent)
                    : LauncherUi.tag(this, "内置中文", pal.greenTint, pal.green));
                rowBox.addView(top);

                String metaText = (item.modName != null && !item.modName.isEmpty() ? (item.modName + " · ") : "")
                    + item.scope;
                TextView tvMeta = LauncherUi.text(this, metaText, 11f, pal.tertiary, false);
                tvMeta.setSingleLine(true);
                tvMeta.setEllipsize(TextUtils.TruncateAt.END);
                tvMeta.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
                rowBox.addView(tvMeta);

                String cnPreview = item.translatedText != null ? item.translatedText : "";
                TextView tvCn = LauncherUi.text(this, cnPreview, 13f, pal.secondary, false);
                tvCn.setMaxLines(2);
                tvCn.setEllipsize(TextUtils.TruncateAt.END);
                tvCn.setPadding(0, LauncherUi.dp(this, 4), 0, 0);
                rowBox.addView(tvCn);

                if (item.sourceText != null && !item.sourceText.isEmpty())
                {
                    TextView tvEn = LauncherUi.text(this, "EN: " + item.sourceText, 11.5f, pal.tertiary, false);
                    tvEn.setMaxLines(2);
                    tvEn.setEllipsize(TextUtils.TruncateAt.END);
                    tvEn.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
                    rowBox.addView(tvEn);
                }

                listCard.addView(rowBox);
            }
            if (aiEditorResults.size() > maxShow)
            {
                listCard.addView(LauncherUi.insetDivider(this, pal));
                listCard.addView(LauncherUi.settingRow(this, pal,
                    "已显示 " + maxShow + " / " + aiEditorResults.size() + " 条",
                    "可继续加载，或用关键词 / 选定单个模组缩小范围",
                    LauncherUi.tintedButton(this, pal, "再显示 80 条", new View.OnClickListener()
                    {
                        @Override public void onClick(View v)
                        {
                            aiEditorShowLimit += 80;
                            renderActiveTab();
                        }
                    })));
            }
        }

        contentContainer.addView(twoColRow(ctrlCard, 0.90f, listCard, 1.10f, 14f));
    }

    /**
     * The mod picker: search as you type over name / packageId, the AI file count on each row, the current choice
     * marked, and "all mods" first. The old plain list needed scrolling through a hundred entries.
     */
    private void showAiModPickerDialog()
    {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(true);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(LauncherUi.roundRect(this, pal.card | 0xff000000, pal.cardBorder, 20f));
        int hPad = LauncherUi.dp(this, isPhoneDevice() ? 14 : 20);
        sheet.setPadding(hPad, LauncherUi.dp(this, 16), hPad, LauncherUi.dp(this, 14));

        sheet.addView(LauncherUi.text(this, "选择要查看的模组", 17f, pal.label, true));
        TextView sub = LauncherUi.text(this,
            "输入关键词即时筛选（模组名或 packageId）；右侧数字是该模组的 AI 译文文件数", 11.5f, pal.secondary, false);
        sub.setPadding(0, LauncherUi.dp(this, 2), 0, LauncherUi.dp(this, 8));
        sheet.addView(sub);

        final EditText filter = LauncherUi.input(this, pal, "搜索模组，例：Vanilla / 中文名 / 作者包名", "", false);
        sheet.addView(filter, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final int maxH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.52f);
        final ScrollView sv = new ScrollView(this)
        {
            @Override protected void onMeasure(int wSpec, int hSpec)
            {
                super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
            }
        };
        sv.setVerticalScrollBarEnabled(true);
        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        svLp.topMargin = LauncherUi.dp(this, 10);
        sheet.addView(sv, svLp);

        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = new Runnable()
        {
            @Override public void run()
            {
                listBox.removeAllViews();
                String q = filter.getText().toString().trim().toLowerCase(Locale.US);
                boolean hasQuery = !q.isEmpty();
                addAiModPickerRow(listBox, "全部 AI 译文（跨模组）", "跨所有启用模组检索最新 AI 译文", "",
                    aiEditorModId == null || aiEditorModId.isEmpty(), dlg);
                int shown = 0;
                for (int i = 0; i < aiEditorModsCache.size(); i++)
                {
                    LauncherBackend.ModMeta m = aiEditorModsCache.get(i);
                    String pid = m.packageId != null ? m.packageId : "";
                    String name = m.name != null && !m.name.isEmpty() ? m.name : pid;
                    if (hasQuery
                        && !name.toLowerCase(Locale.US).contains(q)
                        && !pid.toLowerCase(Locale.US).contains(q))
                    {
                        continue;
                    }
                    int aiFiles = aiEditorModCounts.containsKey(pid) ? aiEditorModCounts.get(pid).intValue() : 0;
                    String rowSub = (pid.isEmpty() ? "" : pid)
                        + (aiFiles > 0 ? (" · AI " + aiFiles + " 个文件") : " · 暂无 AI 译文（可看内置中文）");
                    addAiModPickerRow(listBox, name, rowSub, pid, pid.equalsIgnoreCase(aiEditorModId), dlg);
                    shown++;
                }
                if (shown == 0 && aiEditorModsCache.isEmpty())
                {
                    TextView none = LauncherUi.text(LauncherActivity.this,
                        "还没有可选的启用模组：请先在「模组」页启用模组并启动过一次游戏。", 12f, pal.tertiary, false);
                    none.setPadding(0, LauncherUi.dp(LauncherActivity.this, 10), 0, LauncherUi.dp(LauncherActivity.this, 6));
                    listBox.addView(none);
                }
                else if (shown == 0)
                {
                    TextView none = LauncherUi.text(LauncherActivity.this,
                        "没有匹配「" + filter.getText().toString().trim() + "」的模组", 12f, pal.tertiary, false);
                    none.setPadding(0, LauncherUi.dp(LauncherActivity.this, 10), 0, LauncherUi.dp(LauncherActivity.this, 6));
                    listBox.addView(none);
                }
            }
        };
        filter.addTextChangedListener(new TextWatcher()
        {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { rebuild[0].run(); }
        });
        rebuild[0].run();

        LinearLayout footer = LauncherUi.row(this);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        footer.setPadding(0, LauncherUi.dp(this, 12), 0, 0);
        footer.addView(LauncherUi.neutralButton(this, pal, "关闭", new View.OnClickListener()
        {
            @Override public void onClick(View v) { dlg.dismiss(); }
        }));
        sheet.addView(footer);

        dlg.setContentView(sheet);
        Window w = dlg.getWindow();
        if (w != null)
        {
            w.setBackgroundDrawable(new ColorDrawable(0));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = (int) (getResources().getDisplayMetrics().widthPixels * (isPhonePortrait() ? 0.94f : 0.72f));
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.42f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dlg.show();
        LauncherUi.animateSheetEnter(sheet);
    }

    private void addAiModPickerRow(LinearLayout parent, String title, String subtitle, final String modId,
                                   boolean selected, final Dialog dlg)
    {
        if (parent.getChildCount() > 0) parent.addView(LauncherUi.insetDivider(this, pal));
        LinearLayout row = LauncherUi.row(this);
        row.setBackground(LauncherUi.tapBg(this, selected ? pal.accentTint : 0x00000000, pal.inputBg, 0, 0f));
        row.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 10), LauncherUi.dp(this, 12), LauncherUi.dp(this, 10));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                aiEditorModId = modId;
                aiEditorFallbackFor = "";
                aiEditorShowLimit = 80;
                aiEditorDirty = true;
                dlg.dismiss();
                renderActiveTab();
            }
        });
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView tvTitle = LauncherUi.text(this, title, 13.5f, selected ? pal.accent : pal.label, selected);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(tvTitle);
        if (subtitle != null && !subtitle.isEmpty())
        {
            TextView tvSub = LauncherUi.text(this, subtitle, 10.5f, pal.tertiary, false);
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(TextUtils.TruncateAt.END);
            tvSub.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
            col.addView(tvSub);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(LauncherUi.text(this, selected ? "当前" : "选择 ›", 11.5f, selected ? pal.accent : pal.secondary, true));
        parent.addView(row);
    }

    private void showEditTranslationEntryDialog(final LauncherBackend.EditableTranslationItem item)
    {
        if (item == null || item.modDir == null) return;
        final boolean phone = isPhoneDevice();
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(true);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(LauncherUi.roundRect(this, pal.card | 0xff000000, pal.cardBorder, 20f));
        int hPad = LauncherUi.dp(this, phone ? 14 : 20);
        sheet.setPadding(hPad, LauncherUi.dp(this, 16), hPad, LauncherUi.dp(this, 14));

        LinearLayout head = LauncherUi.row(this);
        LinearLayout headL = new LinearLayout(this);
        headL.setOrientation(LinearLayout.VERTICAL);
        headL.addView(LauncherUi.text(this, "编辑译文词条", 17f, pal.label, true));
        TextView subTv = LauncherUi.text(this, (item.modName != null ? item.modName : "") + " · " + item.scope, 11.5f, pal.secondary, false);
        subTv.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
        headL.addView(subTv);
        head.addView(headL, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(item.fromAiFile
            ? LauncherUi.tag(this, "Port17_AI", pal.accentTint, pal.accent)
            : LauncherUi.tag(this, "覆写内置", pal.greenTint, pal.green));
        sheet.addView(head);

        final int maxH = Math.round(getResources().getDisplayMetrics().heightPixels * (isShortHeight() ? 0.56f : 0.64f));
        ScrollView sv = new ScrollView(this)
        {
            @Override protected void onMeasure(int wSpec, int hSpec)
            {
                super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
            }
        };
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        TextView keyTv = LauncherUi.text(this, "XML Key：" + item.key, 12f, pal.secondary, true);
        keyTv.setPadding(0, LauncherUi.dp(this, 10), 0, LauncherUi.dp(this, 6));
        body.addView(keyTv);

        final boolean hasSource = item.sourceText != null && !item.sourceText.trim().isEmpty();
        if (hasSource)
        {
            LinearLayout srcBox = new LinearLayout(this);
            srcBox.setOrientation(LinearLayout.VERTICAL);
            srcBox.setBackground(LauncherUi.roundRect(this, pal.inputBg, pal.separator, 12f));
            srcBox.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 10), LauncherUi.dp(this, 12), LauncherUi.dp(this, 10));
            srcBox.setClickable(true);
            srcBox.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    copyToClipboard(item.sourceText);
                    toast("已复制英文源文本");
                }
            });
            srcBox.addView(LauncherUi.text(this, "英文源文本（点击复制）", 11f, pal.tertiary, false));
            TextView srcVal = LauncherUi.text(this, item.sourceText, 12.5f, pal.label, false);
            srcVal.setPadding(0, LauncherUi.dp(this, 4), 0, 0);
            srcBox.addView(srcVal);
            body.addView(srcBox);
            body.addView(LauncherUi.vGap(this, 10));
        }

        body.addView(LauncherUi.text(this, "中文译文内容", 12f, pal.secondary, true));
        body.addView(LauncherUi.vGap(this, 6));
        final EditText etTrans = LauncherUi.input(this, pal, "输入中文译文", item.translatedText != null ? item.translatedText : "", false);
        etTrans.setSingleLine(false);
        etTrans.setMinLines(3);
        etTrans.setMaxLines(6);
        etTrans.setGravity(Gravity.TOP | Gravity.START);
        body.addView(etTrans, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView tvWarn = LauncherUi.text(this, "", 11.5f, pal.orange, false);
        tvWarn.setPadding(LauncherUi.dp(this, 4), LauncherUi.dp(this, 6), 0, 0);
        String initWarn = hasSource ? LauncherBackend.validateTranslationPlaceholders(item.sourceText, etTrans.getText().toString()) : "";
        tvWarn.setText(initWarn);
        tvWarn.setVisibility(initWarn.isEmpty() ? View.GONE : View.VISIBLE);
        body.addView(tvWarn);

        etTrans.addTextChangedListener(new TextWatcher()
        {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s)
            {
                if (!hasSource) return;
                String wMsg = LauncherBackend.validateTranslationPlaceholders(item.sourceText, s != null ? s.toString() : "");
                tvWarn.setText(wMsg);
                tvWarn.setVisibility(wMsg.isEmpty() ? View.GONE : View.VISIBLE);
            }
        });

        body.addView(LauncherUi.vGap(this, 10));
        final EditText etHint = LauncherUi.input(this, pal, "AI 重译微调说明（可选，如：偏军事译法 / 更简短）", "", false);
        body.addView(etHint, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        body.addView(LauncherUi.vGap(this, 10));
        LinearLayout toolsRow = LauncherUi.row(this);
        final TextView btnRetrans = LauncherUi.tintedButton(this, pal, "AI 重译", null);
        LauncherUi.attachLeadingSparkle(this, btnRetrans, 12f, pal.gemini, false, pal.accent);
        btnRetrans.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                final String srcInput = hasSource ? item.sourceText : etTrans.getText().toString().trim();
                if (srcInput.isEmpty()) { toast("缺少可重译的源文本"); return; }
                SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
                final String ep = sp.getString("ai_endpoint", "").trim();
                final String md = sp.getString("ai_model", "").trim();
                final String ky = sp.getString("ai_key", "").trim();
                if (ep.isEmpty() || ky.isEmpty())
                {
                    toast("请先在「智能汉化」页填写接口地址与密钥");
                    return;
                }
                final String customHint = etHint.getText().toString().trim();
                btnRetrans.setEnabled(false);
                btnRetrans.setText("重译中…");
                statsWorker.execute(new Runnable()
                {
                    @Override public void run()
                    {
                        try
                        {
                            final String out = LauncherBackend.retranslateSingleEntry(
                                getApplicationContext(), srcInput, customHint, ep, ky, md.isEmpty() ? "deepseek-chat" : md);
                            uiHandler.post(new Runnable()
                            {
                                @Override public void run()
                                {
                                    if (!dlg.isShowing()) return;
                                    btnRetrans.setEnabled(true);
                                    btnRetrans.setText("AI 重译");
                                    if (out != null && !out.trim().isEmpty())
                                    {
                                        etTrans.setText(out.trim());
                                        etTrans.setSelection(etTrans.getText().length());
                                        toast("已生成新译文，请确认后保存");
                                    }
                                    else
                                    {
                                        toast("AI 返回内容为空");
                                    }
                                }
                            });
                        }
                        catch (final Exception ex)
                        {
                            uiHandler.post(new Runnable()
                            {
                                @Override public void run()
                                {
                                    if (!dlg.isShowing()) return;
                                    btnRetrans.setEnabled(true);
                                    btnRetrans.setText("AI 重译");
                                    toast("重译失败：" + ex.getMessage());
                                }
                            });
                        }
                    }
                });
            }
        });
        toolsRow.addView(btnRetrans);
        toolsRow.addView(LauncherUi.hGap(this, 6));
        toolsRow.addView(LauncherUi.neutralButton(this, pal, "保留英文(跳过)", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (item.fromAiFile) LauncherBackend.deleteSingleAiTranslation(item.modDir, item.scope, item.key);
                LauncherBackend.addAiSkipKey(LauncherActivity.this, item.scope, item.key);
                dlg.dismiss();
                aiEditorDirty = true;
                toast("已设为保留英文并在后续扫描中跳过");
                renderActiveTab();
            }
        }));
        if (item.fromAiFile)
        {
            toolsRow.addView(LauncherUi.hGap(this, 6));
            toolsRow.addView(LauncherUi.destructiveButton(this, pal, "删AI条", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    boolean ok = LauncherBackend.deleteSingleAiTranslation(item.modDir, item.scope, item.key);
                    dlg.dismiss();
                    aiEditorDirty = true;
                    toast(ok ? "已删除该 AI 译文词条" : "未找到可删除的 AI 词条");
                    renderActiveTab();
                }
            }));
        }
        body.addView(scrollWrap(toolsRow));

        sv.addView(body, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sheet.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout footer = LauncherUi.row(this);
        footer.setGravity(Gravity.END);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = LauncherUi.dp(this, 12);
        footer.addView(LauncherUi.neutralButton(this, pal, "取消", new View.OnClickListener()
        {
            @Override public void onClick(View v) { dlg.dismiss(); }
        }));
        footer.addView(LauncherUi.hGap(this, 8));
        footer.addView(LauncherUi.primaryButton(this, pal, "保存修改", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                String val = etTrans.getText().toString().trim();
                if (val.isEmpty()) { toast("译文不能为空；若需保留英文请点「保留英文(跳过)」"); return; }
                boolean ok = LauncherBackend.saveManualTranslationOverride(
                    LauncherActivity.this, item.modDir, item.scope, item.key, val);
                if (ok)
                {
                    dlg.dismiss();
                    aiEditorDirty = true;
                    toast("已写入 Port17_AI 译文，下次启动游戏生效");
                    renderActiveTab();
                }
                else
                {
                    toast("保存失败：Key 含非法 XML 字符或目录不可写");
                }
            }
        }));
        sheet.addView(footer, flp);

        dlg.setContentView(sheet);
        Window w = dlg.getWindow();
        if (w != null)
        {
            w.setBackgroundDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = LauncherUi.dialogWidthPx(this, 520);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.45f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dlg.show();
        LauncherUi.animateSheetEnter(sheet);
    }

    private void showAddManualTranslationDialog()
    {
        if (aiEditorModsCache.isEmpty())
        {
            aiEditorModsCache = LauncherBackend.listModsWithTranslations(this);
        }
        if (aiEditorModsCache.isEmpty())
        {
            toast("未检测到可用模组，请先导入或安装模组");
            return;
        }
        final LauncherBackend.ModMeta[] pickedMod = { aiEditorModsCache.get(0) };
        for (int i = 0; i < aiEditorModsCache.size(); i++)
        {
            LauncherBackend.ModMeta m = aiEditorModsCache.get(i);
            if (!aiEditorModId.isEmpty() && m.packageId != null && m.packageId.equalsIgnoreCase(aiEditorModId))
            {
                pickedMod[0] = m;
                break;
            }
        }
        final String[] pickedScope = { "Keyed" };

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);

        final TextView tvModBtn = LauncherUi.tintedButton(this, pal, "模组：" + pickedMod[0].name, null);
        tvModBtn.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                List<String> names = new ArrayList<String>();
                int sel = 0;
                for (int i = 0; i < aiEditorModsCache.size(); i++)
                {
                    LauncherBackend.ModMeta m = aiEditorModsCache.get(i);
                    names.add(m.name);
                    if (m == pickedMod[0]) sel = i;
                }
                LauncherUi.showAppleChoiceListDialog(LauncherActivity.this, "选择目标模组", "补充词条将写入该模组有效语言目录", names, sel, new LauncherUi.ChoiceListener()
                {
                    @Override public void onPick(int idx)
                    {
                        if (idx < 0 || idx >= aiEditorModsCache.size()) return;
                        pickedMod[0] = aiEditorModsCache.get(idx);
                        tvModBtn.setText("模组：" + pickedMod[0].name);
                    }
                });
            }
        });
        form.addView(tvModBtn);
        form.addView(LauncherUi.vGap(this, 8));

        final EditText etScope = LauncherUi.input(this, pal, "作用域，如 Keyed 或 DefInjected/ThingDef", pickedScope[0], false);
        form.addView(LauncherUi.segmentedControl(this, pal,
            new String[] { "Keyed", "ThingDef", "HediffDef", "Research" },
            new String[] { "Keyed", "DefInjected/ThingDef", "DefInjected/HediffDef", "DefInjected/ResearchProjectDef" },
            pickedScope[0], false, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v)
                {
                    pickedScope[0] = v;
                    etScope.setText(v);
                }
            }));
        form.addView(LauncherUi.vGap(this, 8));
        form.addView(etScope, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        form.addView(LauncherUi.vGap(this, 8));
        final EditText etKey = LauncherUi.input(this, pal, "XML 键名（如 MyMod.Title 或 Gun_Laser.label）", "", false);
        form.addView(etKey, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        form.addView(LauncherUi.vGap(this, 8));
        final EditText etVal = LauncherUi.input(this, pal, "中文译文内容", "", false);
        etVal.setSingleLine(false);
        etVal.setMinLines(2);
        etVal.setMaxLines(5);
        form.addView(etVal, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LauncherUi.showAppleDialog(this, "手动添加 / 覆写汉化词条", "保存后自动写入对应模组的 Port17_AI_*.xml。", form,
            "写入词条", false, new Runnable()
            {
                @Override public void run()
                {
                    String sc = etScope.getText().toString().trim();
                    String k = etKey.getText().toString().trim();
                    String v = etVal.getText().toString().trim();
                    if (sc.isEmpty() || !LauncherBackend.isValidXmlTagName(k) || v.isEmpty())
                    {
                        toast("请检查作用域、合法 XML Key 与译文内容");
                        return;
                    }
                    if (LauncherBackend.saveManualTranslationOverride(LauncherActivity.this, pickedMod[0].dir, sc, k, v))
                    {
                        aiEditorModId = pickedMod[0].packageId != null ? pickedMod[0].packageId : "";
                        aiEditorDirty = true;
                        toast("已保存词条「" + k + "」");
                        renderActiveTab();
                    }
                    else
                    {
                        toast("写入失败，请确认模组目录可写");
                    }
                }
            }, "取消", null);
    }

    private void showAiGlossaryDialog()
    {
        final boolean phone = isPhoneDevice();
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(true);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(LauncherUi.roundRect(this, pal.card | 0xff000000, pal.cardBorder, 20f));
        int hPad = LauncherUi.dp(this, phone ? 14 : 20);
        sheet.setPadding(hPad, LauncherUi.dp(this, 16), hPad, LauncherUi.dp(this, 14));

        LinearLayout head = LauncherUi.row(this);
        LinearLayout headL = new LinearLayout(this);
        headL.setOrientation(LinearLayout.VERTICAL);
        headL.addView(LauncherUi.text(this, "AI 汉化术语词典", 17f, pal.label, true));
        TextView sub = LauncherUi.text(this, "自动约束批量翻译与单条重译，保证专有名词一致", 11.5f, pal.secondary, false);
        sub.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
        headL.addView(sub);
        head.addView(headL, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sheet.addView(head);

        final int maxH = Math.round(getResources().getDisplayMetrics().heightPixels * (isShortHeight() ? 0.50f : 0.58f));
        final ScrollView sv = new ScrollView(this)
        {
            @Override protected void onMeasure(int wSpec, int hSpec)
            {
                super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
            }
        };
        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        svLp.topMargin = LauncherUi.dp(this, 10);
        sv.addView(listBox, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sheet.addView(sv, svLp);

        final Runnable[] rebuildGlossary = new Runnable[1];
        rebuildGlossary[0] = new Runnable()
        {
            @Override public void run()
            {
                listBox.removeAllViews();
                LinkedHashMap<String, String> map = LauncherBackend.loadAiGlossary(LauncherActivity.this);
                if (map.isEmpty())
                {
                    LinearLayout emptyBox = new LinearLayout(LauncherActivity.this);
                    emptyBox.setOrientation(LinearLayout.VERTICAL);
                    emptyBox.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.inputBg, pal.separator, 12f));
                    emptyBox.setPadding(LauncherUi.dp(LauncherActivity.this, 14), LauncherUi.dp(LauncherActivity.this, 14),
                        LauncherUi.dp(LauncherActivity.this, 14), LauncherUi.dp(LauncherActivity.this, 14));
                    emptyBox.addView(LauncherUi.text(LauncherActivity.this, "术语词典为空", 13.5f, pal.label, true));
                    emptyBox.addView(LauncherUi.text(LauncherActivity.this, "例：Plasteel -> 玻璃钢 · Mechanoid -> 机械族 · Archotech -> 远古科技",
                        12f, pal.secondary, false));
                    listBox.addView(emptyBox);
                    return;
                }

                LinearLayout card = new LinearLayout(LauncherActivity.this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.inputBg, pal.separator, 12f));
                boolean first = true;
                for (java.util.Map.Entry<String, String> e : map.entrySet())
                {
                    if (!first) card.addView(LauncherUi.insetDivider(LauncherActivity.this, pal));
                    first = false;
                    final String k = e.getKey();
                    final String v = e.getValue();
                    LinearLayout r = LauncherUi.row(LauncherActivity.this);
                    r.setPadding(LauncherUi.dp(LauncherActivity.this, 12), LauncherUi.dp(LauncherActivity.this, 10),
                        LauncherUi.dp(LauncherActivity.this, 12), LauncherUi.dp(LauncherActivity.this, 10));
                    LinearLayout txtL = new LinearLayout(LauncherActivity.this);
                    txtL.setOrientation(LinearLayout.VERTICAL);
                    txtL.addView(LauncherUi.text(LauncherActivity.this, k + "  ->  " + v, 13.5f, pal.label, true));
                    r.addView(txtL, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    TextView bDel = LauncherUi.destructiveButton(LauncherActivity.this, pal, "删除", new View.OnClickListener()
                    {
                        @Override public void onClick(View btn)
                        {
                            LauncherBackend.removeAiGlossaryEntry(LauncherActivity.this, k);
                            rebuildGlossary[0].run();
                            if (activeTab == TAB_AI && "editor".equals(aiSubMode)) renderActiveTab();
                        }
                    });
                    bDel.setTextSize(11.5f);
                    bDel.setPadding(LauncherUi.dp(LauncherActivity.this, 10), LauncherUi.dp(LauncherActivity.this, 5f),
                        LauncherUi.dp(LauncherActivity.this, 10), LauncherUi.dp(LauncherActivity.this, 5f));
                    r.addView(bDel);
                    card.addView(r);
                }
                listBox.addView(card);
            }
        };
        rebuildGlossary[0].run();

        LinearLayout footer = LauncherUi.row(this);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = LauncherUi.dp(this, 12);
        footer.addView(LauncherUi.goldButton(this, pal, "+ 添加术语", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                LinearLayout box = new LinearLayout(LauncherActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);
                final EditText etTerm = LauncherUi.input(LauncherActivity.this, pal, "英文术语（如 Plasteel）", "", false);
                final EditText etCn = LauncherUi.input(LauncherActivity.this, pal, "固定中文译名（如 玻璃钢）", "", false);
                box.addView(etTerm, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                box.addView(LauncherUi.vGap(LauncherActivity.this, 8));
                box.addView(etCn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                LauncherUi.showAppleDialog(LauncherActivity.this, "新增术语规范", "AI 翻译与重译会严格优先使用这里指定的中文译名。", box,
                    "保存术语", false, new Runnable()
                    {
                        @Override public void run()
                        {
                            String t = etTerm.getText().toString().trim();
                            String c = etCn.getText().toString().trim();
                            if (t.isEmpty() || c.isEmpty()) { toast("英文与中文译名均不能为空"); return; }
                            LauncherBackend.saveAiGlossaryEntry(LauncherActivity.this, t, c);
                            rebuildGlossary[0].run();
                            if (activeTab == TAB_AI && "editor".equals(aiSubMode)) renderActiveTab();
                            toast("已添加术语：" + t + " -> " + c);
                        }
                    }, "取消", null);
            }
        }));
        footer.addView(LauncherUi.flexSpacer(this));
        footer.addView(LauncherUi.primaryButton(this, pal, "关闭", new View.OnClickListener()
        {
            @Override public void onClick(View v) { dlg.dismiss(); }
        }));
        sheet.addView(footer, flp);

        dlg.setContentView(sheet);
        Window w = dlg.getWindow();
        if (w != null)
        {
            w.setBackgroundDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = LauncherUi.dialogWidthPx(this, 500);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.45f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dlg.show();
        LauncherUi.animateSheetEnter(sheet);
    }

    private void renderAiLogTroubleshooterView()
    {
        final SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        final String ep = sp.getString("ai_endpoint", "").trim();
        final String md = sp.getString("ai_model", "").trim();
        final String ky = sp.getString("ai_key", "").trim();

        // Left Column: Deduplicated Red-Error Log Scanner
        LinearLayout errCard = LauncherUi.groupCard(this, pal);
        errCard.addView(cardHeader("01 // LOG ERROR SCANNER", "游戏日志红字提取",
            LauncherUi.primaryButton(this, pal, "扫描最新日志", new View.OnClickListener()
            {
                @Override public void onClick(View v) { startRedErrorLogScan(); }
            })));
        errCard.addView(LauncherUi.fullDivider(this, pal));

        if (lastLogDigest == null)
        {
            errCard.addView(LauncherUi.settingRow(this, pal, "尚未扫描运行日志",
                "点击右上「扫描最新日志」，自动抓取 Player.log、Port17.log 与 record.txt 的异常并去重汇总", null));
        }
        else
        {
            String sum = "扫描来源：" + lastLogDigest.sourcesSummary
                + " · 捕获 " + lastLogDigest.totalErrorLines + " 次异常 · 去重后 " + lastLogDigest.uniqueGroups + " 类";
            errCard.addView(LauncherUi.settingRow(this, pal,
                lastLogDigest.groups.isEmpty() ? "未发现明显红字报错" : ("共检出 " + lastLogDigest.uniqueGroups + " 类红字（点行看完整堆栈）"),
                sum,
                LauncherUi.tag(this, lastLogDigest.groups.isEmpty() ? "健康" : (lastLogDigest.groups.size() + " 条汇总"),
                    lastLogDigest.groups.isEmpty() ? pal.greenTint : pal.redTint,
                    lastLogDigest.groups.isEmpty() ? pal.green : pal.red)));

            int showCap = Math.min(24, lastLogDigest.groups.size());
            for (int i = 0; i < showCap; i++)
            {
                final LauncherBackend.LogErrorGroup g = lastLogDigest.groups.get(i);
                errCard.addView(LauncherUi.insetDivider(this, pal));
                LinearLayout row = LauncherUi.row(this);
                row.setBackground(LauncherUi.tapBg(this, 0x00000000, pal.rowPressed, 0, 0f));
                row.setPadding(LauncherUi.dp(this, 14), LauncherUi.dp(this, 9.5f), LauncherUi.dp(this, 14), LauncherUi.dp(this, 9.5f));
                row.setClickable(true);
                row.setFocusable(true);
                row.setOnClickListener(new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        String body = "来源日志：" + g.sourceFile + "\n触发次数：" + g.count + " 次\n"
                            + (!g.suspectedMod.isEmpty() ? ("本地疑似模组：" + g.suspectedMod + " (" + g.suspectedPkgId + ")\n") : "")
                            + "\n【异常详情与堆栈】\n" + g.sampleTrace;
                        LauncherUi.showAppleScrollDialog(LauncherActivity.this, "红字堆栈详情", body,
                            "复制堆栈", new Runnable() { @Override public void run() { copyToClipboard(g.sampleTrace); toast("已复制报错堆栈"); } }, "关闭");
                    }
                });

                View bar = new View(this);
                bar.setBackground(LauncherUi.roundRect(this, pal.red, 0, 2f));
                row.addView(bar, new LinearLayout.LayoutParams(LauncherUi.dp(this, 3), LauncherUi.dp(this, 30)));
                row.addView(LauncherUi.hGap(this, 10));

                LinearLayout info = new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);
                TextView ttl = LauncherUi.text(this, g.title, 12.5f, pal.label, true);
                ttl.setMaxLines(2);
                ttl.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(ttl);

                String sub = g.sourceFile + (!g.suspectedMod.isEmpty() ? (" · 疑似：" + g.suspectedMod) : "");
                TextView subTv = LauncherUi.text(this, sub, 11f, !g.suspectedMod.isEmpty() ? pal.orange : pal.secondary, false);
                subTv.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
                info.addView(subTv);
                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(LauncherUi.hGap(this, 8));
                row.addView(LauncherUi.tag(this, "×" + g.count, pal.redTint, pal.red));
                errCard.addView(row);
            }
        }

        // Right Column: AI Diagnosis Report
        LinearLayout aiCard = LauncherUi.groupCard(this, pal);
        LinearLayout aiAct = LauncherUi.row(this);
        boolean apiReady = !ep.isEmpty() && !ky.isEmpty() && !md.isEmpty();
        TextView btnAiDiag = LauncherUi.goldButton(this, pal, "AI 智能诊断", new View.OnClickListener()
        {
            @Override public void onClick(View v) { startAiLogDiagnosis(); }
        });
        LauncherUi.attachLeadingSparkle(this, btnAiDiag, 12.5f, false, false, pal.goldInk);
        aiAct.addView(btnAiDiag);
        aiAct.addView(LauncherUi.hGap(this, 6));
        aiAct.addView(LauncherUi.neutralButton(this, pal, "配置接口", new View.OnClickListener()
        {
            @Override public void onClick(View v) { openPage(TAB_AI, "translate"); }
        }));
        aiCard.addView(cardHeader("02 // AI ROOT CAUSE", "AI 排错与解决建议", aiAct));
        aiCard.addView(LauncherUi.fullDivider(this, pal));

        String apiInfo = apiReady
            ? ("使用已配置模型：" + md + " · 将发送去重 Top15 红字 + 当前启用模组对照")
            : "尚未配置 AI 访问密钥或模型，请先点「配置接口」完成智能识别";
        aiCard.addView(LauncherUi.settingRow(this, pal, "诊断引擎", apiInfo,
            LauncherUi.tag(this, apiReady ? "已就绪" : "待配置", apiReady ? pal.greenTint : pal.orangeTint, apiReady ? pal.green : pal.orange)));
        aiCard.addView(LauncherUi.fullDivider(this, pal));

        LinearLayout repPad = new LinearLayout(this);
        repPad.setOrientation(LinearLayout.VERTICAL);
        repPad.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 14), LauncherUi.dp(this, 16), LauncherUi.dp(this, 16));
        if (lastAiLogDiagnosis.isEmpty())
        {
            repPad.addView(LauncherUi.text(this, "点击右上「AI 智能诊断」后，这里会生成：\n• 最可能引起报错的具体模组 / 缺失前置 / 版本冲突\n• 是否属于致命报错或无害警告\n• 可在「模组管理」直接执行禁用或调序的步骤", 12.5f, pal.secondary, false));
        }
        else
        {
            TextView rTv = LauncherUi.text(this, lastAiLogDiagnosis, 13f, pal.label, false);
            rTv.setLineSpacing(LauncherUi.dp(this, 4), 1f);
            repPad.addView(rTv);
            repPad.addView(LauncherUi.vGap(this, 12));
            LinearLayout bRow = LauncherUi.row(this);
            bRow.addView(LauncherUi.neutralButton(this, pal, "复制诊断报告", new View.OnClickListener()
            {
                @Override public void onClick(View v) { copyToClipboard(lastAiLogDiagnosis); toast("已复制 AI 诊断结果"); }
            }));
            bRow.addView(LauncherUi.hGap(this, 8));
            bRow.addView(LauncherUi.tintedButton(this, pal, "前往模组管理 ›", new View.OnClickListener()
            {
                @Override public void onClick(View v) { activeFilterMode = "issues"; openPage(TAB_MODS, "active"); }
            }));
            repPad.addView(bRow);
        }
        aiCard.addView(repPad);

        contentContainer.addView(twoColRow(errCard, 1.0f, aiCard, 1.0f, 14f));
    }

    private void startAiTestTask(final String ep, final String md, final String ky)
    {
        final Context appCtx = getApplicationContext();
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "ai_test", "测试 AI 连接", "正在请求 " + (md.isEmpty() ? "默认模型" : md) + "…", true, false, false, TAB_AI,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(LauncherTaskManager.TaskItem item)
                {
                    final String res = LauncherBackend.testAiConnection(ep, ky, md);
                    item.appendDetail("接口：" + ep + "\n模型：" + md + "\n结果：" + res);
                    if (res != null && (res.contains("失败") || res.contains("错误") || res.contains("HTTP 4") || res.contains("HTTP 5"))) item.fail(res);
                    else item.complete(res, null, null);
                    onBackgroundTaskResult(appCtx, -1, null, res);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台测试 AI 接口，可在「任务中心」查看进度");
    }

    private void startRedErrorLogScan()
    {
        final Context appCtx = getApplicationContext();
        final List<LauncherBackend.ModInspectItem> modSnapshot = modInspectCache;
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "log_scan", "扫描游戏红字", "正在分析 Player.log 与 Port17.log…", true, false, false, TAB_AI,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(LauncherTaskManager.TaskItem item)
                {
                    List<LauncherBackend.ModInspectItem> idx = modSnapshot;
                    if (idx == null) idx = LauncherBackend.loadModIndexCache(appCtx);
                    final LauncherBackend.LogErrorDigest digest = LauncherBackend.scanGameLogsForRedErrors(appCtx, idx);
                    final String msg = "检出 " + digest.uniqueGroups + " 类红字（共 " + digest.totalErrorLines + " 次）";
                    item.complete(msg, null, null);
                    onBackgroundTaskResult(appCtx, TAB_AI, new Runnable()
                    {
                        @Override public void run()
                        {
                            lastLogDigest = digest;
                            lastAiLogDiagnosis = "";
                        }
                    }, "日志扫描完成：" + msg);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台扫描游戏红字，可在「任务中心」查看进度");
    }

    private void startAiLogDiagnosis()
    {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        final String ep = sp.getString("ai_endpoint", "").trim();
        final String md = sp.getString("ai_model", "").trim();
        final String ky = sp.getString("ai_key", "").trim();
        if (ep.isEmpty() || ky.isEmpty() || md.isEmpty())
        {
            toast("请先配置 AI 接口与密钥");
            openPage(TAB_AI, "translate");
            return;
        }
        final Context appCtx = getApplicationContext();
        final List<LauncherBackend.ModInspectItem> modSnapshot = modInspectCache;
        final LauncherBackend.LogErrorDigest digestSnapshot = lastLogDigest;
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "ai_diag", "AI 红字智能诊断", "正在整理异常堆栈并请求 " + md + " 分析…", true, false, false, TAB_AI,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(LauncherTaskManager.TaskItem item)
                {
                    try
                    {
                        List<LauncherBackend.ModInspectItem> idx = modSnapshot;
                        if (idx == null) idx = LauncherBackend.loadModIndexCache(appCtx);
                        final LauncherBackend.LogErrorDigest usedDigest = (digestSnapshot != null)
                            ? digestSnapshot
                            : LauncherBackend.scanGameLogsForRedErrors(appCtx, idx);
                        final String reply = LauncherBackend.analyzeLogErrorsWithAi(appCtx, usedDigest, idx, ep, ky, md);
                        item.appendDetail(reply);
                        item.complete("诊断完成（" + md + "），报告已生成", null, null);
                        onBackgroundTaskResult(appCtx, TAB_AI, new Runnable()
                        {
                            @Override public void run()
                            {
                                lastLogDigest = usedDigest;
                                lastAiLogDiagnosis = reply;
                                lastAiLogDiagModel = md;
                            }
                        }, "AI 红字诊断完成");
                    }
                    catch (final Throwable e)
                    {
                        String err = e.getMessage() != null ? e.getMessage() : "请求失败";
                        item.fail(err);
                        onBackgroundTaskResult(appCtx, -1, null, "AI 诊断失败：" + err);
                    }
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台运行 AI 红字诊断，可随时切换页面");
    }

    private String buildLiveAiHeadline()
    {
        if (AiTranslateService.scanning) return "后台扫描未汉化模组… " + AiTranslateService.overallPercent() + "%";
        return "后台汉化 " + AiTranslateService.doneMods + "/" + Math.max(1, AiTranslateService.totalMods)
            + " 模组 · 已写入 " + AiTranslateService.totalTranslatedEntries + " 条（" + AiTranslateService.overallPercent() + "%）";
    }

    private void updateLiveAiViewsInPlace()
    {
        if (activeTab == TAB_HOME && homeAiCount != null && AiTranslateService.running) {
            String progress = AiTranslateService.scanning ? "扫描中" :
                AiTranslateService.doneMods + "/" + Math.max(1, AiTranslateService.totalMods);
            String hint = "已写入 " + AiTranslateService.totalTranslatedEntries + " 条";
            if (!TextUtils.equals(progress, homeAiCount.getText()) || !TextUtils.equals(hint, homeAiHint.getText())) {
                homeAiCount.setText(progress);
                homeAiHint.setText(hint);
                ((View) homeAiCount.getParent()).setContentDescription("智能汉化，" + progress + "，" + hint + "，长按拖动排序");
            }
        }
        if (liveAiProgressBar != null) liveAiProgressBar.setProgress(AiTranslateService.overallPercent());
        if (liveAiHeadline != null) liveAiHeadline.setText(buildLiveAiHeadline());
        if (liveAiSubline != null && AiTranslateService.statusLine != null) liveAiSubline.setText(AiTranslateService.statusLine);
    }

    private void runSmartAiDetect(final String rawUrl, final String rawKey, final String curModel)
    {
        if (rawUrl.isEmpty() && rawKey.isEmpty())
        {
            toast("请先粘贴接口域名或访问密钥");
            return;
        }
        final Context appCtx = getApplicationContext();
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "ai_detect", "智能识别 AI 接口", "正在规范地址并拉取可用模型列表…", true, false, false, TAB_AI,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(LauncherTaskManager.TaskItem item)
                {
                    final LauncherBackend.AiDetectResult res = LauncherBackend.detectAndNormalizeAiApi(rawUrl, rawKey);
                    if (!res.normalizedEndpoint.isEmpty())
                    {
                        SharedPreferences sp = appCtx.getSharedPreferences(PREFS, MODE_PRIVATE);
                        boolean curModelValid = curModel != null && !curModel.isEmpty() && res.availableModels.contains(curModel);
                        final String finalModel = curModelValid ? curModel : (!res.recommendedModel.isEmpty() ? res.recommendedModel : curModel);
                        sp.edit()
                            .putString("ai_endpoint", res.normalizedEndpoint)
                            .putString("ai_model", finalModel)
                            .putString("ai_provider", res.providerName)
                            .putString("ai_key", rawKey)
                            .apply();
                        item.appendDetail("接口：" + res.normalizedEndpoint + "\n模型数量：" + res.availableModels.size() + "\n推荐模型：" + finalModel);
                        item.complete(res.message, null, null);
                    }
                    else
                    {
                        item.fail(res.message);
                    }
                    onBackgroundTaskResult(appCtx, TAB_AI, new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherActivity act = liveActivity();
                            if (act == null) return;
                            if (!res.normalizedEndpoint.isEmpty())
                            {
                                act.aiDetectedProvider = res.providerName;
                                act.discoveredAiModels.clear();
                                act.discoveredAiModels.addAll(res.availableModels);
                                act.aiPresetJustSwitched = true;
                            }
                            act.aiPresetNotice = res.message;
                        }
                    }, res.message);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        toast("正在后台识别接口与模型，可在「任务中心」查看进度");
    }

    private void showAiModelPickerDialog(final String ep, final String key, final String curModel)
    {
        if (discoveredAiModels.isEmpty()) { toast("请先点击「智能识别接口」拉取模型"); return; }
        int sel = discoveredAiModels.indexOf(curModel);
        LauncherUi.showAppleChoiceListDialog(this, "选择翻译模型", "共拉取到 " + discoveredAiModels.size() + " 个对话模型", discoveredAiModels, sel, new LauncherUi.ChoiceListener()
        {
            @Override public void onPick(int index)
            {
                String picked = discoveredAiModels.get(index);
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString("ai_endpoint", LauncherBackend.normalizeChatEndpointFast(ep))
                    .putString("ai_model", picked)
                    .putString("ai_key", key)
                    .apply();
                aiPresetJustSwitched = true;
                aiPresetNotice = "已选模型：" + picked;
                toast("已切换模型：" + picked);
                renderActiveTab();
            }
        });
    }

    private void triggerBackgroundAllFromAnywhere()
    {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        String ep = sp.getString("ai_endpoint", "").trim();
        String md = sp.getString("ai_model", "").trim();
        String ky = sp.getString("ai_key", "").trim();
        if (ep.isEmpty() || ky.isEmpty() || md.isEmpty())
        {
            openPage(TAB_AI, "translate");
            toast("请先填写或智能识别 AI 接口与密钥");
            return;
        }
        saveAiInputsAndStartAll(ep, md, ky);
    }

    private void saveAiInputsAndStartAll(String rawEp, String md, String ky)
    {
        if (AiTranslateService.running) { toast("后台汉化正在进行中"); return; }
        String ep = LauncherBackend.normalizeChatEndpointFast(rawEp);
        if (ep.isEmpty() || md.isEmpty() || ky.isEmpty())
        {
            toast("请先填写接口、模型与密钥（或点智能识别）");
            return;
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString("ai_endpoint", ep).putString("ai_model", md).putString("ai_key", ky).apply();
        AiTranslateService.startAll(this, ep, ky, md, aiBatchSize, lastAiScan.isEmpty() ? null : lastAiScan);
        lastKnownAiBgRunning = true;
        updateHeaderAndDockMeta();
        updateHeaderTaskPill();
        renderActiveTab();
        uiHandler.removeCallbacks(aiPollTicker);
        uiHandler.postDelayed(aiPollTicker, 500L);
        toast("已开启后台全部汉化，现在可点「开始游戏」边玩边译");
    }

    private void saveAiInputsAndStartSingle(LauncherBackend.ModTranslationStatus singleMod, String rawEp, String md, String ky)
    {
        if (AiTranslateService.running) { toast("已有后台汉化任务进行中"); return; }
        String ep = LauncherBackend.normalizeChatEndpointFast(rawEp);
        if (ep.isEmpty() || md.isEmpty() || ky.isEmpty())
        {
            toast("请先填写接口、模型与密钥");
            return;
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString("ai_endpoint", ep).putString("ai_model", md).putString("ai_key", ky).apply();
        AiTranslateService.startSingle(this, singleMod, ep, ky, md, aiBatchSize);
        lastKnownAiBgRunning = true;
        updateHeaderAndDockMeta();
        updateHeaderTaskPill();
        renderActiveTab();
        uiHandler.removeCallbacks(aiPollTicker);
        uiHandler.postDelayed(aiPollTicker, 500L);
        toast("已转入后台翻译「" + singleMod.mod.name + "」");
    }

    private void startAiScanTask()
    {
        final Context appCtx = getApplicationContext();
        LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
            "ai_scan", "扫描缺失汉化", "正在汇总已激活中文语言包…", false, true, false, TAB_AI,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final List<LauncherBackend.ModTranslationStatus> found = LauncherBackend.scanUntranslatedMods(
                        appCtx, item.cancelFlag, new LauncherBackend.ProgressCallback()
                        {
                            @Override public void onProgress(final int pct, final String line) { item.update(pct, line); }
                        });
                    if (item.isCancelled())
                    {
                        item.cancelled("已中止汉化扫描");
                        onBackgroundTaskResult(appCtx, TAB_AI, null, "已中止缺失汉化扫描");
                        return;
                    }
                    int cap = Math.min(30, found.size());
                    for (int i = 0; i < cap; i++)
                    {
                        LauncherBackend.ModTranslationStatus st = found.get(i);
                        item.appendDetail("• " + st.mod.name + "（缺 " + st.missingEntriesCount + " 条）");
                    }
                    if (found.size() > cap) item.appendDetail("…另有 " + (found.size() - cap) + " 个模组");
                    String msg = "检出 " + found.size() + " 个模组存在待补全词条";
                    String actLbl = (!found.isEmpty() && !AiTranslateService.running) ? "后台全部汉化" : null;
                    Runnable actRun = actLbl != null ? new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherActivity act = liveActivity();
                            if (act != null && !act.isFinishing() && !act.isDestroyed()) act.triggerBackgroundAllFromAnywhere();
                        }
                    } : null;
                    item.complete(msg, actLbl, actRun);
                    onBackgroundTaskResult(appCtx, TAB_AI, new Runnable()
                    {
                        @Override public void run()
                        {
                            lastAiScan = found;
                            LauncherActivity act = liveActivity();
                            if (act != null) act.showAllAiMods = false;
                        }
                    }, "缺失汉化扫描完成：" + msg);
                }
            });
        if (it == null) { showTaskCenterDialog(); return; }
        renderActiveTab();
        toast("已转入后台扫描缺失汉化，可自由切换页面");
    }

    // =========================================================================
    // TAB 5: 目录管理 — 高对比简洁目录栏 + 持久化零重扫缓存 + RimCrow 模组展示与备份查看
    // =========================================================================

    private void renderFilesBrowseViewport()
    {
        final File extRoot = LauncherBackend.extDir(this);
        if (currentBrowseDir == null || !currentBrowseDir.exists())
        {
            currentBrowseDir = LauncherBackend.modsDir(this);
            if (!currentBrowseDir.exists()) currentBrowseDir = extRoot;
        }
        if (storageBreakdown == null)
        {
            storageBreakdown = LauncherBackend.loadStorageCache(this);
            if (storageBreakdown == null && !scanningStorage)
            {
                refreshStorageAsync(false);
            }
        }
        // Never block UI thread parsing 500+ mod JSON on tab switch; populate modFolderNameMap asynchronously
        if (modInspectCache == null && !indexingMods)
        {
            refreshModIndexAsync(false);
        }
        ensureFilesWorkspaceBuilt();
        refreshFilesWorkspaceInPlace();
    }

    private View fileTabs(String current) {
        return LauncherUi.segmentedControl(this,pal,new String[]{"文件","备份","贴图","快捷","存储"},
            new String[]{"browse","backups","tex","quick","storage"},current,true,this::showFilesPane);
    }

    private void ensureFilesWorkspaceBuilt()
    {
        if (filesWorkspaceBuilt || filesViewportContainer == null) return;
        filesViewportContainer.removeAllViews();
        final boolean compactW = isCompactWidth();
        final boolean phonePort = isPhonePortrait();
        final boolean phoneLand = isPhoneLandscape();
        final boolean shortH = isShortHeight();

        if (compactW)
        {
            filesCompactSwitchRow = LauncherUi.row(this);
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            swLp.bottomMargin = LauncherUi.dp(this, 7);
            filesViewportContainer.addView(filesCompactSwitchRow, swLp);
        }

        // Left Pane: Scrollable Storage & Directory Shortcuts
        filesLeftScrollRef = new ScrollView(this);
        filesLeftScrollRef.setFillViewport(false);
        filesLeftScrollRef.setVerticalScrollBarEnabled(false);
        filesStorageCardSlot = new LinearLayout(this);
        filesStorageCardSlot.setOrientation(LinearLayout.VERTICAL);
        filesLeftScrollRef.addView(filesStorageCardSlot, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Right Pane: Full-Height Virtualized File Browser (DragReorderListView + BaseAdapter, matching Mod Manager)
        LinearLayout rightPane = LauncherUi.groupCard(this, pal);
        filesRightPaneRef = rightPane;
        rightPane.setClipToOutline(true);

        // 1. Sub-tab segmented bar + Multi-select / Up / Open buttons
        LinearLayout modeBarWrap = new LinearLayout(this);
        modeBarWrap.setOrientation((phonePort || compactW) ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!phonePort && !compactW) modeBarWrap.setGravity(Gravity.CENTER_VERTICAL);
        modeBarWrap.setPadding(LauncherUi.dp(this, (phonePort || compactW) ? 12 : 14), LauncherUi.dp(this, shortH ? 6 : 9),
            LauncherUi.dp(this, (phonePort || compactW) ? 12 : 14), LauncherUi.dp(this, shortH ? 6 : 9));

        View filesSeg = LauncherUi.segmentedControl(this, pal,
            phonePort ? new String[] { "文件", "备份", "贴图", "快捷" } : new String[] { "文件浏览", "备份查看", "贴图优化", "快捷查看" },
            new String[] { "browse", "backups", "tex", "quick" },
            "browse", phonePort || compactW, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v)
                {
                    showFilesPane(v);
                }
            });
        if (!compactW) {
            modeBarWrap.addView(filesSeg);
            modeBarWrap.addView(LauncherUi.flexSpacer(this));
        }

        LinearLayout browseActs = LauncherUi.row(this);
        browseActs.setGravity(Gravity.CENTER_VERTICAL);
        btnFileMulti = LauncherUi.neutralButton(this, pal, "多选", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (!fileMultiSelectMode)
                {
                    fileMultiSelectMode = true;
                    fileRangeMode = false;
                    fileAnchorPath = null;
                    selectedFilePaths.clear();
                    fileSwipeBaseSelected.clear();
                }
                else
                {
                    exitFileMultiSelectState();
                }
                refreshFilesWorkspaceInPlace();
            }
        });
        btnFileMulti.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 6), LauncherUi.dp(this, 10), LauncherUi.dp(this, 6));
        btnFileMulti.setTextSize(12f);
        browseActs.addView(btnFileMulti);
        browseActs.addView(LauncherUi.hGap(this, 6));

        btnFileUp = LauncherUi.neutralButton(this, pal, "上级", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                File extRoot = LauncherBackend.extDir(LauncherActivity.this);
                if (canNavigateUp(currentBrowseDir, extRoot))
                {
                    File parent = currentBrowseDir.getParentFile();
                    if (parent != null)
                    {
                        navigateFilesDir(parent);
                    }
                }
            }
        });
        btnFileUp.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 6), LauncherUi.dp(this, 10), LauncherUi.dp(this, 6));
        btnFileUp.setTextSize(12f);
        browseActs.addView(btnFileUp);
        browseActs.addView(LauncherUi.hGap(this, 6));

        btnFileSysOpen = LauncherUi.tintedButton(this, pal, "系统打开", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                Intent sysIntent = FilesProvider.folderIntent(LauncherActivity.this, currentBrowseDir);
                if (sysIntent == null && isBrowsingModExportsDir())
                {
                    sysIntent = new Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS);
                }
                if (sysIntent == null) { toast("系统文件应用暂不支持直开此目录"); return; }
                try { startActivity(sysIntent); }
                catch (Throwable e) { toast("系统文件应用暂不支持直开此目录"); }
            }
        });
        btnFileSysOpen.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 6), LauncherUi.dp(this, 10), LauncherUi.dp(this, 6));
        btnFileSysOpen.setTextSize(12f);
        browseActs.addView(btnFileSysOpen);

        if (phonePort || compactW)
        {
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            modeBarWrap.addView(scrollWrap(browseActs), blp);
        }
        else
        {
            modeBarWrap.addView(browseActs);
        }
        rightPane.addView(modeBarWrap);
        rightPane.addView(LauncherUi.fullDivider(this, pal));

        // 2. Compact Path Pill + Live Filter Input (TextWatcher: zero-lag in-memory filtering)
        LinearLayout filterPad = new LinearLayout(this);
        filterPad.setOrientation(LinearLayout.VERTICAL);
        filterPad.setPadding(LauncherUi.dp(this, (phonePort || compactW) ? 12 : 14), LauncherUi.dp(this, 7),
            LauncherUi.dp(this, (phonePort || compactW) ? 12 : 14), LauncherUi.dp(this, 7));

        LinearLayout pathPill = LauncherUi.row(this);
        pathPill.setBackground(LauncherUi.roundRect(this, pal.inputBg, 0, 9f));
        pathPill.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 6), LauncherUi.dp(this, 10), LauncherUi.dp(this, 6));
        pathPill.setClickable(true);
        pathPill.setFocusable(true);
        pathPill.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (isBrowsingModExportsDir())
                {
                    copyToClipboard("/storage/emulated/0/Download/Port17");
                    toast("已复制导出目录路径：Download/Port17");
                }
                else if (currentBrowseDir != null)
                {
                    copyToClipboard(currentBrowseDir.getPath());
                    toast("已复制完整路径");
                }
            }
        });
        tvFilePathPill = LauncherUi.text(this, "", 11f, pal.secondary, false);
        tvFilePathPill.setTypeface(LauncherUi.FONT_MONO);
        tvFilePathPill.setSingleLine(true);
        tvFilePathPill.setEllipsize(TextUtils.TruncateAt.START);
        pathPill.addView(tvFilePathPill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pathPill.addView(LauncherUi.hGap(this, 8));
        pathPill.addView(LauncherUi.text(this, "点按复制", 10.5f, pal.accent, true));
        filterPad.addView(pathPill);
        filterPad.addView(LauncherUi.vGap(this, 6));

        LinearLayout searchRow = LauncherUi.row(this);
        etFileFilter = LauncherUi.input(this, pal, "实时筛选文件名或模组名…", fileFilterQuery, false);
        etFileFilter.setTextSize(12.5f);
        etFileFilter.setPadding(LauncherUi.dp(this, 11), LauncherUi.dp(this, 7), LauncherUi.dp(this, 11), LauncherUi.dp(this, 7));
        searchRow.addView(etFileFilter, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnFileFilterClear = LauncherUi.neutralButton(this, pal, "清空", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                fileFilterQuery = "";
                if (etFileFilter != null) etFileFilter.setText("");
            }
        });
        btnFileFilterClear.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 6), LauncherUi.dp(this, 10), LauncherUi.dp(this, 6));
        btnFileFilterClear.setTextSize(11.5f);
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clrLp.leftMargin = LauncherUi.dp(this, 6);
        searchRow.addView(btnFileFilterClear, clrLp);
        etFileFilter.addTextChangedListener(new android.text.TextWatcher()
        {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s)
            {
                fileFilterQuery = s != null ? s.toString().trim() : "";
                if (btnFileFilterClear != null) btnFileFilterClear.setVisibility(fileFilterQuery.isEmpty() ? View.GONE : View.VISIBLE);
                rebuildFilteredFileEntries();
                updateFileBatchBannerUi();
                if (fileBrowserAdapter != null) fileBrowserAdapter.notifyDataSetChanged();
                updateFileEmptyStateUi();
            }
        });
        filterPad.addView(searchRow);
        rightPane.addView(filterPad);

        // 3. Mod-Manager-Style Contextual Multi-Select Banner (Range Shift + Right-Rail Swipe + Export/Backup/Delete)
        fileBatchBanner = new LinearLayout(this);
        fileBatchBanner.setOrientation(LinearLayout.VERTICAL);
        fileBatchBanner.setBackground(LauncherUi.roundRect(this, pal.accentTint, 0, 0f));
        fileBatchBanner.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 7), LauncherUi.dp(this, 12), LauncherUi.dp(this, 8));

        tvFileBatchMeta = LauncherUi.text(this, "沿右侧圆圈上下滑扫连选 · 点「连选」可类 PC Shift 跨页选", 11.5f, pal.accent, true);
        tvFileBatchMeta.setSingleLine(true);
        tvFileBatchMeta.setEllipsize(TextUtils.TruncateAt.END);
        fileBatchBanner.addView(tvFileBatchMeta);

        LinearLayout selActs = LauncherUi.row(this);
        btnFileSelectAll = LauncherUi.neutralButton(this, pal, "全选", new View.OnClickListener()
        {
            @Override public void onClick(View v) { toggleFileSelectAll(); }
        });
        btnFileSelectAll.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5));
        btnFileSelectAll.setTextSize(11.5f);
        selActs.addView(btnFileSelectAll);
        selActs.addView(LauncherUi.hGap(this, 6));

        btnFileRange = LauncherUi.neutralButton(this, pal, "连选", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (fileBatchBusy) return;
                fileRangeMode = !fileRangeMode;
                if (!fileRangeMode) fileAnchorPath = null;
                else toast(fileAnchorPath != null ? "连选已开：点终点即可勾选中间全部项目" : "连选已开：先点起点，再点终点（类 PC Shift 连选）");
                updateFileBatchBannerUi();
                if (fileBrowserAdapter != null) fileBrowserAdapter.notifyDataSetChanged();
            }
        });
        btnFileRange.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5));
        btnFileRange.setTextSize(11.5f);
        selActs.addView(btnFileRange);
        selActs.addView(LauncherUi.hGap(this, 6));

        btnFileInvert = LauncherUi.neutralButton(this, pal, "反选", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (fileBatchBusy) return;
                for (LauncherBackend.FileEntry fe : filteredFileEntries)
                {
                    if (LauncherBackend.isProtectedRootDir(LauncherActivity.this, fe.file)) continue;
                    String p = fe.file.getAbsolutePath();
                    if (selectedFilePaths.contains(p)) selectedFilePaths.remove(p);
                    else selectedFilePaths.add(p);
                }
                updateFileBatchBannerUi();
                if (fileBrowserAdapter != null) fileBrowserAdapter.notifyDataSetChanged();
            }
        });
        btnFileInvert.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5));
        btnFileInvert.setTextSize(11.5f);
        selActs.addView(btnFileInvert);
        selActs.addView(LauncherUi.hGap(this, 6));

        btnFileClearSel = LauncherUi.neutralButton(this, pal, "清空", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (fileBatchBusy) return;
                selectedFilePaths.clear();
                fileAnchorPath = null;
                updateFileBatchBannerUi();
                if (fileBrowserAdapter != null) fileBrowserAdapter.notifyDataSetChanged();
            }
        });
        btnFileClearSel.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 5), LauncherUi.dp(this, 10), LauncherUi.dp(this, 5));
        btnFileClearSel.setTextSize(11.5f);
        selActs.addView(btnFileClearSel);

        LinearLayout.LayoutParams sRowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sRowLp.topMargin = LauncherUi.dp(this, 6);
        fileBatchBanner.addView(scrollWrap(selActs), sRowLp);

        LinearLayout opActs = LauncherUi.row(this);
        btnFileExportZip = LauncherUi.tintedButton(this, pal, "导出ZIP", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (fileBatchBusy) { toast("正在处理上一个任务，请稍候"); return; }
                List<LauncherBackend.FileEntry> picked = collectSelectedFileEntries();
                if (picked.isEmpty()) { toast("请先勾选要导出的项目"); return; }
                promptFileBatchZip(picked, false);
            }
        });
        btnFileExportZip.setTextSize(12f);
        btnFileBackupZip = LauncherUi.neutralButton(this, pal, "备份", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (fileBatchBusy) { toast("正在处理上一个任务，请稍候"); return; }
                List<LauncherBackend.FileEntry> picked = collectSelectedFileEntries();
                if (picked.isEmpty()) { toast("请先勾选要备份的项目"); return; }
                promptFileBatchZip(picked, true);
            }
        });
        btnFileBackupZip.setTextSize(12f);
        btnFileDeleteBatch = LauncherUi.neutralButton(this, pal, "删除", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (fileBatchBusy) { toast("正在处理上一个任务，请稍候"); return; }
                List<LauncherBackend.FileEntry> picked = collectSelectedFileEntries();
                if (picked.isEmpty()) { toast("请先勾选要删除的项目"); return; }
                confirmFileBatchDelete(picked);
            }
        });
        btnFileDeleteBatch.setTextSize(12f);
        btnFileDeleteBatch.setTextColor(pal.red);

        if (phonePort || compactW)
        {
            LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            b1.rightMargin = LauncherUi.dp(this, 6);
            LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            b2.rightMargin = LauncherUi.dp(this, 6);
            LinearLayout.LayoutParams b3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            opActs.addView(btnFileExportZip, b1);
            opActs.addView(btnFileBackupZip, b2);
            opActs.addView(btnFileDeleteBatch, b3);
        }
        else
        {
            opActs.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            opActs.addView(btnFileExportZip);
            opActs.addView(LauncherUi.hGap(this, 8));
            opActs.addView(btnFileBackupZip);
            opActs.addView(LauncherUi.hGap(this, 8));
            opActs.addView(btnFileDeleteBatch);
        }
        LinearLayout.LayoutParams opLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        opLp.topMargin = LauncherUi.dp(this, 7);
        fileBatchBanner.addView(opActs, opLp);
        fileBatchBanner.setVisibility(View.GONE);
        rightPane.addView(fileBatchBanner);
        rightPane.addView(LauncherUi.fullDivider(this, pal));

        // 4. Virtualized 120fps DragReorderListView (identical swipe-select + edge auto-scroll engine as Mod Manager)
        FrameLayout listHost = new FrameLayout(this);
        fileListView = new DragReorderListView(this);
        fileListView.setDragEnabled(false);
        fileListView.setDivider(new ColorDrawable(pal.separator));
        fileListView.setDividerHeight(LauncherUi.px1(this));
        fileListView.setCacheColorHint(0);
        fileListView.setSelector(new ColorDrawable(0x00000000));
        fileListView.setVerticalScrollBarEnabled(true);
        fileListView.setFastScrollEnabled(false);
        fileListView.setClipToPadding(false);
        fileListView.setPadding(0, 0, 0, LauncherUi.dp(this, 8));
        fileListView.setSwipeSelectListener(new DragReorderListView.SwipeSelectListener()
        {
            @Override public boolean canSwipeSelect(int position)
            {
                if (!fileMultiSelectMode || fileBatchBusy || position < 0 || position >= filteredFileEntries.size()) return false;
                return !LauncherBackend.isProtectedRootDir(LauncherActivity.this, filteredFileEntries.get(position).file);
            }

            @Override public boolean isItemSelected(int position)
            {
                if (position < 0 || position >= filteredFileEntries.size()) return false;
                return selectedFilePaths.contains(filteredFileEntries.get(position).file.getAbsolutePath());
            }

            @Override public void onSwipeSelectStart(int anchorPos, boolean targetChecked)
            {
                fileSwipeBaseSelected.clear();
                fileSwipeBaseSelected.addAll(selectedFilePaths);
                onSwipeSelectRange(anchorPos, anchorPos, targetChecked);
            }

            @Override public void onSwipeSelectRange(int anchorPos, int currentPos, boolean targetChecked)
            {
                if (filteredFileEntries.isEmpty()) return;
                selectedFilePaths.clear();
                selectedFilePaths.addAll(fileSwipeBaseSelected);
                int lo = Math.max(0, Math.min(anchorPos, currentPos));
                int hi = Math.min(filteredFileEntries.size() - 1, Math.max(anchorPos, currentPos));
                for (int i = lo; i <= hi; i++)
                {
                    LauncherBackend.FileEntry fe = filteredFileEntries.get(i);
                    if (LauncherBackend.isProtectedRootDir(LauncherActivity.this, fe.file)) continue;
                    String pk = fe.file.getAbsolutePath();
                    if (targetChecked) selectedFilePaths.add(pk);
                    else selectedFilePaths.remove(pk);
                }
                if (currentPos >= 0 && currentPos < filteredFileEntries.size())
                {
                    LauncherBackend.FileEntry curFe = filteredFileEntries.get(currentPos);
                    if (!LauncherBackend.isProtectedRootDir(LauncherActivity.this, curFe.file))
                    {
                        fileAnchorPath = curFe.file.getAbsolutePath();
                    }
                }
                updateFileBatchBannerUi();
                if (fileBrowserAdapter != null) fileBrowserAdapter.notifyDataSetChanged();
            }

            @Override public void onSwipeSelectEnd()
            {
                fileSwipeBaseSelected.clear();
            }
        });
        fileBrowserAdapter = new FileBrowserAdapter();
        fileListView.setAdapter(fileBrowserAdapter);
        listHost.addView(fileListView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tvFileEmpty = LauncherUi.text(this, "正在读取目录…", 13f, pal.secondary, false);
        tvFileEmpty.setGravity(Gravity.CENTER);
        tvFileEmpty.setPadding(LauncherUi.dp(this, 24), LauncherUi.dp(this, 24), LauncherUi.dp(this, 24), LauncherUi.dp(this, 24));
        tvFileEmpty.setVisibility(View.GONE);
        listHost.addView(tvFileEmpty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        rightPane.addView(listHost, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        if (compactW)
        {
            FrameLayout compactHost = new FrameLayout(this);
            compactHost.addView(filesLeftScrollRef, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            compactHost.addView(rightPane, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            filesViewportContainer.addView(compactHost, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        else
        {
            LinearLayout splitRow = new LinearLayout(this);
            splitRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.68f);
            lLp.rightMargin = LauncherUi.dp(this, 14);
            splitRow.addView(filesLeftScrollRef, lLp);
            splitRow.addView(rightPane, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.32f));
            filesViewportContainer.addView(splitRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }

        filesWorkspaceBuilt = true;
    }

    private void exitFileMultiSelectState()
    {
        fileMultiSelectMode = false;
        fileRangeMode = false;
        fileAnchorPath = null;
        selectedFilePaths.clear();
        fileSwipeBaseSelected.clear();
        if (fileListView != null) fileListView.setSwipeSelectEnabled(false);
    }

    private boolean isBrowsingModExportsDir()
    {
        return currentBrowseDir != null && currentBrowseDir.equals(LauncherBackend.modExportsDir(this));
    }

    private boolean isBrowsingModBackupsDir()
    {
        return currentBrowseDir != null && currentBrowseDir.equals(LauncherBackend.fileBackupsDir(this));
    }

    private void navigateFilesDir(File target)
    {
        if (target == null) return;
        openPage(new Page(TAB_FILES, "browse", target), null);
    }

    private void showFilesPane(String pane)
    {
        Page next = new Page(TAB_FILES, pane, currentBrowseDir);
        next.filter = fileFilterQuery;
        openPage(next, null);
    }

    private void rebuildFilesStorageCard()
    {
        if (filesStorageCardSlot == null) return;
        filesStorageCardSlot.removeAllViews();
        filesStorageCardSlot.addView(buildStorageSummaryCard());
    }

    private LinearLayout buildStorageSummaryCard()
    {
        LinearLayout leftCol = LauncherUi.groupCard(this, pal);
        String freeStr = storageBreakdown != null ? ("可用 " + LauncherBackend.formatBytes(storageBreakdown.deviceFreeBytes)) : "统计中…";
        String rescanLabel = scanningStorage ? "统计中" : "刷新";
        leftCol.addView(cardHeader("01 // STORAGE", "存储与目录",
            LauncherUi.neutralButton(this, pal, rescanLabel, new View.OnClickListener()
            {
                @Override public void onClick(View v) { refreshStorageAsync(true); }
            })));
        leftCol.addView(LauncherUi.fullDivider(this, pal));

        LinearLayout barPad = new LinearLayout(this);
        barPad.setOrientation(LinearLayout.VERTICAL);
        barPad.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 12), LauncherUi.dp(this, 16), LauncherUi.dp(this, 12));

        LinearLayout statHead = LauncherUi.row(this);
        String totalStr = storageBreakdown != null ? LauncherBackend.formatBytes(storageBreakdown.totalAppBytes) : "统计中…";
        statHead.addView(LauncherUi.text(this, totalStr, 17.5f, pal.label, true),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        statHead.addView(LauncherUi.tag(this, freeStr, pal.greenTint, pal.green));
        barPad.addView(statHead);
        barPad.addView(LauncherUi.vGap(this, 8));

        if (storageBreakdown != null)
        {
            int cMods   = pal.accent;
            int cCore   = pal.dark ? 0xFF64748B : 0xFF334155;
            int cCache  = pal.orange;
            int cSaves  = pal.green;
            int cOther  = pal.separator;
            barPad.addView(LauncherUi.storageBar(this, pal,
                new long[] { storageBreakdown.modsBytes, storageBreakdown.gameCoreBytes, storageBreakdown.cacheBytes, storageBreakdown.savesBytes, storageBreakdown.versionsBytes + storageBreakdown.otherBytes },
                new int[]  { cMods, cCore, cCache, cSaves, cOther }));
            barPad.addView(LauncherUi.vGap(this, 8));

            LinearLayout legend = LauncherUi.row(this);
            addLegendItem(legend, cMods,  "模组 " + LauncherBackend.formatBytes(storageBreakdown.modsBytes));
            addLegendItem(legend, cCore,  "本体 " + LauncherBackend.formatBytes(storageBreakdown.gameCoreBytes));
            addLegendItem(legend, cCache, "缓存 " + LauncherBackend.formatBytes(storageBreakdown.cacheBytes));
            addLegendItem(legend, cSaves, "存档 " + LauncherBackend.formatBytes(storageBreakdown.savesBytes));
            barPad.addView(scrollWrap(legend));
        }
        else
        {
            barPad.addView(LauncherUi.text(this, "首次正在建立体积缓存，后续瞬开无需重扫…", 11.5f, pal.secondary, false));
        }
        leftCol.addView(barPad);

        List<LauncherBackend.DirShortcut> shortcuts = (storageBreakdown != null)
            ? storageBreakdown.shortcuts
            : LauncherBackend.listCoreShortcutsFast(this);
        for (final LauncherBackend.DirShortcut sc : shortcuts)
        {
            if ("mods".equals(sc.key) || "mod_backups".equals(sc.key) || "cache".equals(sc.key))
            {
                String secLabel = "mods".equals(sc.key) ? "核心目录"
                    : ("mod_backups".equals(sc.key) ? "备份与导出" : "缓存与诊断");
                TextView secTv = LauncherUi.text(this, secLabel, 11f, pal.tertiary, true);
                secTv.setBackground(LauncherUi.roundRect(this, pal.inputBg, 0, 0f));
                secTv.setPadding(LauncherUi.dp(this, 14), LauncherUi.dp(this, 6), LauncherUi.dp(this, 14), LauncherUi.dp(this, 6));
                leftCol.addView(LauncherUi.fullDivider(this, pal));
                leftCol.addView(secTv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                leftCol.addView(LauncherUi.fullDivider(this, pal));
            }
            else
            {
                leftCol.addView(LauncherUi.insetDivider(this, pal));
            }
            boolean isCur = "browse".equals(filesSubView) && currentBrowseDir != null && currentBrowseDir.equals(sc.dir);
            boolean isHighlightZip = ("mod_backups".equals(sc.key) || "mod_exports".equals(sc.key)) && sc.itemCount > 0;
            LinearLayout row = LauncherUi.row(this);
            row.setBackground(isCur
                ? LauncherUi.roundRect(this, pal.accentTint, 0, 0f)
                : LauncherUi.tapBg(this, 0x00000000, pal.rowPressed, 0, 0f));
            row.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 10), LauncherUi.dp(this, 14), LauncherUi.dp(this, 10));
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    sc.dir.mkdirs();
                    navigateFilesDir(sc.dir);
                }
            });

            View indicator = new View(this);
            indicator.setBackground(LauncherUi.roundRect(this, isCur ? pal.accent : 0x00000000, 0, 2f));
            row.addView(indicator, new LinearLayout.LayoutParams(LauncherUi.dp(this, 3), LauncherUi.dp(this, 18)));
            row.addView(LauncherUi.hGap(this, 9));

            TextView scTitle = LauncherUi.text(this, sc.title, 13.5f, isCur ? pal.accent : pal.label, isCur || isHighlightZip);
            scTitle.setSingleLine(true);
            scTitle.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(scTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(LauncherUi.hGap(this, 6));

            row.addView(LauncherUi.text(this, sc.itemCount + " 项", 11.5f, isHighlightZip ? pal.accent : pal.tertiary, isHighlightZip));
            row.addView(LauncherUi.hGap(this, 10));
            String sizeLabel = sc.bytes >= 0L ? LauncherBackend.formatBytes(sc.bytes) : "…";
            row.addView(LauncherUi.text(this, sizeLabel, 12.5f, isCur ? pal.label : pal.secondary, true));
            leftCol.addView(row);
        }
        return leftCol;
    }

    private void ensureBrowseDirLoadedAsync()
    {
        if (currentBrowseDir == null) return;
        final String dirKey = currentBrowseDir.getAbsolutePath();
        if (dirKey.equals(cachedBrowseDirPath) && cachedBrowseEntries != null) return;
        cachedBrowseDirPath = dirKey;
        cachedBrowseEntries = null;
        if (browseLoading) return;
        browseLoading = true;
        final File targetDir = currentBrowseDir;
        final Context appCtx = getApplicationContext();
        statsWorker.execute(new Runnable()
        {
            @Override public void run()
            {
                final List<LauncherBackend.FileEntry> loaded = targetDir.equals(LauncherBackend.modExportsDir(appCtx))
                    ? LauncherBackend.listExportedModZipEntries(appCtx)
                    : LauncherBackend.listDirectoryEntries(targetDir, "", false);
                uiHandler.post(new Runnable()
                {
                    @Override public void run()
                    {
                        browseLoading = false;
                        if (isFinishing() || isDestroyed()) return;
                        if (currentBrowseDir != null && dirKey.equals(currentBrowseDir.getAbsolutePath()))
                        {
                            cachedBrowseDirPath = dirKey;
                            cachedBrowseEntries = loaded;
                            if (activeTab == TAB_FILES && "browse".equals(filesSubView) && filesWorkspaceBuilt)
                            {
                                refreshFilesWorkspaceInPlace();
                            }
                        }
                        else if (activeTab == TAB_FILES && "browse".equals(filesSubView))
                        {
                            // Back may have changed the folder while the old scan was still running.
                            ensureBrowseDirLoadedAsync();
                        }
                    }
                });
            }
        });
    }

    private void rebuildFilteredFileEntries()
    {
        filteredFileEntries.clear();
        if (cachedBrowseEntries == null) return;
        boolean insideModsRoot = currentBrowseDir != null && currentBrowseDir.equals(LauncherBackend.modsDir(this));
        String qLow = fileFilterQuery.trim().toLowerCase(Locale.US);
        for (LauncherBackend.FileEntry fe : cachedBrowseEntries)
        {
            if (qLow.isEmpty())
            {
                filteredFileEntries.add(fe);
                continue;
            }
            String resolved = insideModsRoot ? modFolderNameMap.get(fe.name) : null;
            if (fe.name.toLowerCase(Locale.US).contains(qLow)
                || (resolved != null && resolved.toLowerCase(Locale.US).contains(qLow)))
            {
                filteredFileEntries.add(fe);
            }
        }
    }

    private List<LauncherBackend.FileEntry> collectSelectedFileEntries()
    {
        List<LauncherBackend.FileEntry> out = new ArrayList<LauncherBackend.FileEntry>();
        if (cachedBrowseEntries == null || selectedFilePaths.isEmpty()) return out;
        for (LauncherBackend.FileEntry fe : cachedBrowseEntries)
        {
            if (!LauncherBackend.isProtectedRootDir(this, fe.file) && selectedFilePaths.contains(fe.file.getAbsolutePath()))
            {
                out.add(fe);
            }
        }
        return out;
    }

    private int findFilteredFilePos(String pathKey)
    {
        if (pathKey == null || pathKey.isEmpty()) return -1;
        for (int i = 0; i < filteredFileEntries.size(); i++)
        {
            if (pathKey.equals(filteredFileEntries.get(i).file.getAbsolutePath())) return i;
        }
        return -1;
    }

    private boolean applyFileRangeTo(int endPos, String endPath, boolean selectValue)
    {
        if (endPos < 0 || endPos >= filteredFileEntries.size()) return false;
        int startPos = findFilteredFilePos(fileAnchorPath);
        if (startPos < 0 || startPos == endPos) return false;
        int lo = Math.min(startPos, endPos);
        int hi = Math.max(startPos, endPos);
        for (int i = lo; i <= hi; i++)
        {
            LauncherBackend.FileEntry fe = filteredFileEntries.get(i);
            if (LauncherBackend.isProtectedRootDir(this, fe.file)) continue;
            String pk = fe.file.getAbsolutePath();
            if (selectValue) selectedFilePaths.add(pk);
            else selectedFilePaths.remove(pk);
        }
        fileAnchorPath = endPath;
        return true;
    }

    private void handleFileMultiTap(int pos, String pathKey)
    {
        if (fileBatchBusy || pos < 0 || pos >= filteredFileEntries.size()) return;
        if (LauncherBackend.isProtectedRootDir(this, filteredFileEntries.get(pos).file))
        {
            toast("系统关键目录已受保护，不支持批量操作");
            return;
        }
        if (fileRangeMode)
        {
            int anchorPos = findFilteredFilePos(fileAnchorPath);
            if (anchorPos < 0)
            {
                selectedFilePaths.add(pathKey);
                fileAnchorPath = pathKey;
                toast("已设起点，再点终点即可全选中间全部");
            }
            else if (anchorPos == pos)
            {
                if (selectedFilePaths.contains(pathKey)) selectedFilePaths.remove(pathKey);
                else selectedFilePaths.add(pathKey);
                fileAnchorPath = null;
            }
            else
            {
                applyFileRangeTo(pos, pathKey, true);
                fileAnchorPath = null;
            }
        }
        else
        {
            if (selectedFilePaths.contains(pathKey)) selectedFilePaths.remove(pathKey);
            else selectedFilePaths.add(pathKey);
            fileAnchorPath = pathKey;
        }
        updateFileBatchBannerUi();
        if (fileBrowserAdapter != null) fileBrowserAdapter.notifyDataSetChanged();
    }

    private void toggleFileSelectAll()
    {
        if (fileBatchBusy) return;
        int selectable = 0, selected = 0;
        for (LauncherBackend.FileEntry fe : filteredFileEntries)
        {
            if (LauncherBackend.isProtectedRootDir(this, fe.file)) continue;
            selectable++;
            if (selectedFilePaths.contains(fe.file.getAbsolutePath())) selected++;
        }
        boolean selectAll = (selected < selectable);
        for (LauncherBackend.FileEntry fe : filteredFileEntries)
        {
            if (LauncherBackend.isProtectedRootDir(this, fe.file)) continue;
            String pk = fe.file.getAbsolutePath();
            if (selectAll) selectedFilePaths.add(pk);
            else selectedFilePaths.remove(pk);
        }
        updateFileBatchBannerUi();
        if (fileBrowserAdapter != null) fileBrowserAdapter.notifyDataSetChanged();
    }

    private void updateFileBatchBannerUi()
    {
        if (btnFileMulti != null)
        {
            btnFileMulti.setText(fileMultiSelectMode ? "完成" : "多选");
            int activeInk = pal.dark ? pal.primaryInk : 0xFFFFFFFF;
            btnFileMulti.setTextColor(fileMultiSelectMode ? activeInk : pal.label);
            btnFileMulti.setBackground(fileMultiSelectMode
                ? LauncherUi.tapBg(this, pal.red, pal.red, 0, 99f)
                : LauncherUi.tapBg(this, pal.inputBg, pal.separator, 0, 99f));
        }
        if (fileListView != null)
        {
            fileListView.setSwipeSelectEnabled(fileMultiSelectMode && !fileBatchBusy);
        }
        if (fileBatchBanner == null) return;
        fileBatchBanner.setVisibility(fileMultiSelectMode ? View.VISIBLE : View.GONE);
        if (!fileMultiSelectMode) return;

        int visSelectable = 0, visSelected = 0;
        for (LauncherBackend.FileEntry fe : filteredFileEntries)
        {
            if (LauncherBackend.isProtectedRootDir(this, fe.file)) continue;
            visSelectable++;
            if (selectedFilePaths.contains(fe.file.getAbsolutePath())) visSelected++;
        }
        int selTotal = selectedFilePaths.size();
        boolean allVisSelected = visSelectable > 0 && visSelected == visSelectable;
        if (tvFileBatchMeta != null)
        {
            if (fileBatchBusy)
            {
                tvFileBatchMeta.setText("正在后台处理批量任务…");
            }
            else if (fileRangeMode)
            {
                boolean hasAnchor = findFilteredFilePos(fileAnchorPath) >= 0;
                tvFileBatchMeta.setText(hasAnchor
                    ? ("区间连选已开（已选 " + selTotal + "）：再点终点即全选中间全部")
                    : "区间连选已开：先点起点，再点终点（类 PC Shift 连选）");
            }
            else if (selTotal > 0)
            {
                tvFileBatchMeta.setText("已选 " + selTotal + " 项 · 沿右侧圆圈上下滑扫连选 · 长按另一项=Shift连选");
            }
            else
            {
                tvFileBatchMeta.setText("沿右侧圆圈上下滑扫连续选 · 点「连选」可类 PC Shift 跨页选");
            }
        }
        if (btnFileSelectAll != null)
        {
            btnFileSelectAll.setText(allVisSelected ? "取消全选" : (fileFilterQuery.isEmpty() ? "全选" : "全选结果"));
            btnFileSelectAll.setAlpha(visSelectable > 0 ? 1f : 0.45f);
        }
        if (btnFileRange != null)
        {
            btnFileRange.setText(fileRangeMode ? "连选 ✓" : "连选");
            btnFileRange.setTextColor(fileRangeMode ? pal.goldInk : pal.label);
            btnFileRange.setBackground(fileRangeMode
                ? LauncherUi.tapBg(this, pal.accent, pal.accentPressed, 0, 99f)
                : LauncherUi.tapBg(this, pal.inputBg, pal.separator, 0, 99f));
        }
        float opAlpha = (selTotal > 0 && !fileBatchBusy) ? 1f : 0.48f;
        boolean inExports = isBrowsingModExportsDir();
        boolean inBackups = isBrowsingModBackupsDir();
        if (btnFileExportZip != null)
        {
            btnFileExportZip.setVisibility(inExports ? View.GONE : View.VISIBLE);
            String expLbl = inBackups ? "导出下载" : "导出ZIP";
            btnFileExportZip.setText(selTotal > 0 ? (expLbl + " (" + selTotal + ")") : expLbl);
            btnFileExportZip.setAlpha(opAlpha);
        }
        if (btnFileBackupZip != null)
        {
            btnFileBackupZip.setVisibility(inBackups ? View.GONE : View.VISIBLE);
            String bakLbl = inExports ? "转存备份" : "备份";
            btnFileBackupZip.setText(selTotal > 0 ? (bakLbl + " (" + selTotal + ")") : bakLbl);
            btnFileBackupZip.setAlpha(opAlpha);
        }
        if (btnFileDeleteBatch != null)
        {
            btnFileDeleteBatch.setText(selTotal > 0 ? ("删除 (" + selTotal + ")") : "删除");
            btnFileDeleteBatch.setAlpha(opAlpha);
        }
    }

    private void updateFileEmptyStateUi()
    {
        if (tvFileEmpty == null) return;
        if (cachedBrowseEntries == null)
        {
            tvFileEmpty.setText("正在后台读取目录…");
            tvFileEmpty.setVisibility(View.VISIBLE);
        }
        else if (filteredFileEntries.isEmpty())
        {
            tvFileEmpty.setText(fileFilterQuery.isEmpty() ? "该目录下暂无文件" : ("未找到包含「" + fileFilterQuery + "」的项目"));
            tvFileEmpty.setVisibility(View.VISIBLE);
        }
        else
        {
            tvFileEmpty.setVisibility(View.GONE);
        }
    }

    private void refreshFilesWorkspaceInPlace()
    {
        if (!filesWorkspaceBuilt) return;
        ensureBrowseDirLoadedAsync();
        rebuildFilteredFileEntries();

        if (isCompactWidth() && filesCompactSwitchRow != null)
        {
            boolean showBrowse = !"storage".equals(compactFilesPane);
            if (!compactFilesPane.equals(filesCompactSwitchRow.getTag())) {
                filesCompactSwitchRow.removeAllViews();
                filesCompactSwitchRow.addView(fileTabs(compactFilesPane),new LinearLayout.LayoutParams(-1,-2));
                filesCompactSwitchRow.setTag(compactFilesPane);
            }
            if (filesRightPaneRef != null) filesRightPaneRef.setVisibility(showBrowse ? View.VISIBLE : View.GONE);
            if (filesLeftScrollRef != null) filesLeftScrollRef.setVisibility(!showBrowse ? View.VISIBLE : View.GONE);
        }
        else
        {
            if (filesRightPaneRef != null) filesRightPaneRef.setVisibility(View.VISIBLE);
            if (filesLeftScrollRef != null) filesLeftScrollRef.setVisibility(View.VISIBLE);
        }

        if (!isCompactWidth() || "storage".equals(compactFilesPane))
        {
            rebuildFilesStorageCard();
        }
        if (tvFilePathPill != null && currentBrowseDir != null)
        {
            tvFilePathPill.setText(isBrowsingModExportsDir()
                ? "下载/Port17  ·  模组 ZIP 导出"
                : LauncherBackend.displayCompactPath(this, currentBrowseDir));
        }
        if (btnFileUp != null)
        {
            btnFileUp.setVisibility((!isBrowsingModExportsDir() && canNavigateUp(currentBrowseDir, LauncherBackend.extDir(this)))
                ? View.VISIBLE : View.GONE);
        }
        if (btnFileFilterClear != null)
        {
            btnFileFilterClear.setVisibility(fileFilterQuery.isEmpty() ? View.GONE : View.VISIBLE);
        }
        updateFileBatchBannerUi();
        if (fileBrowserAdapter != null) fileBrowserAdapter.notifyDataSetChanged();
        if (restoreFilePosition >= 0 && cachedBrowseEntries != null && fileListView != null)
        {
            fileListView.setSelection(Math.min(restoreFilePosition, Math.max(0, filteredFileEntries.size() - 1)));
            restoreFilePosition = -1;
        }
        updateFileEmptyStateUi();
    }

    private static final class FileRowVH
    {
        LinearLayout row;
        FrameLayout thumbWrap;
        ImageView thumbIv;
        TextView thumbFallback;
        TextView extBadge;
        TextView title;
        TextView subtitle;
        TextView btnMore;
        TextView chevron;
        TextView checkBadge;
        LauncherBackend.FileEntry boundEntry;
        int boundPos;
    }

    private final class FileBrowserAdapter extends android.widget.BaseAdapter
    {
        @Override public int getCount() { return filteredFileEntries.size(); }
        @Override public Object getItem(int position) { return filteredFileEntries.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent)
        {
            final FileRowVH vh;
            boolean compactRow = isPhonePortrait() || isCompactWidth();
            if (convertView == null)
            {
                vh = new FileRowVH();
                LinearLayout row = LauncherUi.row(LauncherActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(LauncherUi.dp(LauncherActivity.this, compactRow ? 12 : 14), LauncherUi.dp(LauncherActivity.this, 8.5f),
                    LauncherUi.dp(LauncherActivity.this, compactRow ? 12 : 14), LauncherUi.dp(LauncherActivity.this, 8.5f));
                vh.row = row;

                int thumbW = LauncherUi.dp(LauncherActivity.this, compactRow ? 52 : 60);
                int thumbH = LauncherUi.dp(LauncherActivity.this, compactRow ? 34 : 38);
                vh.thumbWrap = new FrameLayout(LauncherActivity.this);
                vh.thumbWrap.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.inputBg, pal.separator, 8f));
                vh.thumbWrap.setClipToOutline(true);

                vh.thumbFallback = new TextView(LauncherActivity.this);
                vh.thumbFallback.setText("DIR");
                vh.thumbFallback.setTextSize(10f);
                vh.thumbFallback.setTypeface(LauncherUi.FONT_MONO, android.graphics.Typeface.BOLD);
                vh.thumbFallback.setTextColor(pal.accent);
                vh.thumbFallback.setGravity(Gravity.CENTER);
                vh.thumbFallback.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.accentTint, 0, 8f));

                vh.thumbIv = new ImageView(LauncherActivity.this);
                vh.thumbIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                vh.thumbIv.setVisibility(View.GONE);

                vh.thumbWrap.addView(vh.thumbFallback, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                vh.thumbWrap.addView(vh.thumbIv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                LinearLayout.LayoutParams twLp = new LinearLayout.LayoutParams(thumbW, thumbH);
                twLp.rightMargin = LauncherUi.dp(LauncherActivity.this, 10);
                row.addView(vh.thumbWrap, twLp);

                vh.extBadge = LauncherUi.extBadge(LauncherActivity.this, pal, "FILE", false);
                LinearLayout.LayoutParams ebLp = new LinearLayout.LayoutParams(LauncherUi.dp(LauncherActivity.this, 44), LauncherUi.dp(LauncherActivity.this, 24));
                ebLp.rightMargin = LauncherUi.dp(LauncherActivity.this, 10);
                row.addView(vh.extBadge, ebLp);

                LinearLayout info = new LinearLayout(LauncherActivity.this);
                info.setOrientation(LinearLayout.VERTICAL);
                vh.title = LauncherUi.text(LauncherActivity.this, "", 13.5f, pal.label, false);
                vh.title.setSingleLine(true);
                vh.title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                info.addView(vh.title);
                vh.subtitle = LauncherUi.text(LauncherActivity.this, "", 11.5f, pal.secondary, false);
                vh.subtitle.setSingleLine(true);
                vh.subtitle.setEllipsize(TextUtils.TruncateAt.END);
                vh.subtitle.setPadding(0, LauncherUi.dp(LauncherActivity.this, 2), 0, 0);
                info.addView(vh.subtitle);
                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                vh.btnMore = LauncherUi.neutralButton(LauncherActivity.this, pal, "···", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        if (vh.boundEntry != null) showFileEntryActions(vh.boundEntry);
                    }
                });
                LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                mLp.leftMargin = LauncherUi.dp(LauncherActivity.this, 8);
                row.addView(vh.btnMore, mLp);

                vh.chevron = LauncherUi.text(LauncherActivity.this, "›", 16f, pal.tertiary, false);
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cLp.leftMargin = LauncherUi.dp(LauncherActivity.this, 8);
                row.addView(vh.chevron, cLp);

                // Prominent RIGHT-SIDE select_handle (28dp circle) — plugs straight into DragReorderListView swipe-select!
                vh.checkBadge = LauncherUi.text(LauncherActivity.this, "", 15f, 0xFFFFFFFF, true);
                vh.checkBadge.setTag("select_handle");
                vh.checkBadge.setGravity(Gravity.CENTER);
                vh.checkBadge.setVisibility(View.GONE);
                LinearLayout.LayoutParams chkLp = new LinearLayout.LayoutParams(
                    LauncherUi.dp(LauncherActivity.this, 28), LauncherUi.dp(LauncherActivity.this, 28));
                chkLp.leftMargin = LauncherUi.dp(LauncherActivity.this, 10);
                row.addView(vh.checkBadge, chkLp);

                row.setClickable(true);
                row.setFocusable(true);
                row.setOnClickListener(new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        if (vh.boundEntry == null) return;
                        if (fileMultiSelectMode)
                        {
                            handleFileMultiTap(vh.boundPos, vh.boundEntry.file.getAbsolutePath());
                        }
                        else
                        {
                            openFileEntry(vh.boundEntry);
                        }
                    }
                });
                row.setOnLongClickListener(new View.OnLongClickListener()
                {
                    @Override public boolean onLongClick(View v)
                    {
                        if (vh.boundEntry == null || fileBatchBusy) return false;
                        if (LauncherBackend.isProtectedRootDir(LauncherActivity.this, vh.boundEntry.file))
                        {
                            toast("系统关键目录已受保护，不支持批量操作");
                            return true;
                        }
                        String pk = vh.boundEntry.file.getAbsolutePath();
                        if (!fileMultiSelectMode)
                        {
                            fileMultiSelectMode = true;
                            fileRangeMode = false;
                            selectedFilePaths.clear();
                            selectedFilePaths.add(pk);
                            fileAnchorPath = pk;
                            refreshFilesWorkspaceInPlace();
                            return true;
                        }
                        if (applyFileRangeTo(vh.boundPos, pk, true))
                        {
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                            updateFileBatchBannerUi();
                            notifyDataSetChanged();
                        }
                        else
                        {
                            selectedFilePaths.add(pk);
                            fileAnchorPath = pk;
                            toast("已设连选起点，长按另一项即可像电脑 Shift 区间全选");
                            updateFileBatchBannerUi();
                            notifyDataSetChanged();
                        }
                        return true;
                    }
                });
                row.setTag(vh);
                convertView = row;
            }
            else
            {
                vh = (FileRowVH) convertView.getTag();
            }

            LauncherBackend.FileEntry fe = filteredFileEntries.get(position);
            vh.boundEntry = fe;
            vh.boundPos = position;

            boolean insideModsRoot = currentBrowseDir != null && currentBrowseDir.equals(LauncherBackend.modsDir(LauncherActivity.this));
            boolean insideDataRoot = currentBrowseDir != null && currentBrowseDir.equals(new File(LauncherBackend.gameDir(LauncherActivity.this), "Data"));
            boolean showThumb = (insideModsRoot || insideDataRoot) && fe.isDir;
            boolean isProtected = LauncherBackend.isProtectedRootDir(LauncherActivity.this, fe.file);
            String pk = fe.file.getAbsolutePath();
            boolean isSelected = fileMultiSelectMode && !isProtected && selectedFilePaths.contains(pk);
            boolean isAnchor = fileMultiSelectMode && fileRangeMode && !isProtected && pk.equals(fileAnchorPath);

            if (isAnchor)
            {
                vh.row.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.accentTint, pal.accent, 0f));
            }
            else if (isSelected)
            {
                vh.row.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.accentTint, 0, 0f));
            }
            else
            {
                vh.row.setBackground(LauncherUi.tapBg(LauncherActivity.this, 0x00000000, pal.rowPressed, 0, 0f));
            }

            if (showThumb)
            {
                vh.thumbWrap.setVisibility(View.VISIBLE);
                vh.extBadge.setVisibility(View.GONE);
                bindModThumbnail(vh.thumbIv, vh.thumbFallback, fe.file);
            }
            else
            {
                vh.thumbWrap.setVisibility(View.GONE);
                vh.thumbIv.setTag(null);
                vh.extBadge.setVisibility(View.VISIBLE);
                vh.extBadge.setText(fe.extTag);
                boolean accentBadge = fe.isDir || "ZIP".equals(fe.extTag);
                vh.extBadge.setTextColor(accentBadge ? pal.accent : pal.secondary);
                vh.extBadge.setBackground(LauncherUi.roundRect(LauncherActivity.this, accentBadge ? pal.accentTint : pal.inputBg, 0, 7f));
            }

            String modDisplayName = (insideModsRoot && fe.isDir) ? modFolderNameMap.get(fe.name) : null;
            String titleStr = (modDisplayName != null && !modDisplayName.equals(fe.name))
                ? (modDisplayName + "  (" + fe.name + ")")
                : fe.name;
            vh.title.setText(titleStr);
            vh.title.setTypeface(null, fe.isDir ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);

            String meta = fe.isDir
                ? ((fe.childCount >= 0 ? ("文件夹 · " + fe.childCount + " 项 · ") : "文件夹 · ") + fileListSdf.format(new Date(fe.lastModified)))
                : (LauncherBackend.formatBytes(fe.sizeBytes) + " · " + fileListSdf.format(new Date(fe.lastModified))
                    + ((fe.displayLocation != null && !fe.displayLocation.isEmpty()) ? (" · " + fe.displayLocation) : ""));
            vh.subtitle.setText(meta);

            if (fileMultiSelectMode)
            {
                vh.btnMore.setVisibility(View.GONE);
                vh.chevron.setVisibility(View.GONE);
                vh.checkBadge.setVisibility(View.VISIBLE);
                if (isProtected)
                {
                    vh.checkBadge.setText("—");
                    vh.checkBadge.setTextColor(pal.tertiary);
                    vh.checkBadge.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.inputBg, pal.separator, 14f));
                }
                else if (isSelected)
                {
                    vh.checkBadge.setText("✓");
                    vh.checkBadge.setTextColor(0xFFFFFFFF);
                    android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
                    gd.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                    gd.setCornerRadius(LauncherUi.dp(LauncherActivity.this, 14f));
                    gd.setColor(pal.accent);
                    gd.setStroke(LauncherUi.dp(LauncherActivity.this, 2f), pal.accent);
                    vh.checkBadge.setBackground(gd);
                }
                else
                {
                    vh.checkBadge.setText("");
                    android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
                    gd.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                    gd.setCornerRadius(LauncherUi.dp(LauncherActivity.this, 14f));
                    gd.setColor(pal.inputBg);
                    gd.setStroke(LauncherUi.dp(LauncherActivity.this, 2f), pal.accent);
                    vh.checkBadge.setBackground(gd);
                }
            }
            else
            {
                vh.checkBadge.setVisibility(View.GONE);
                vh.btnMore.setVisibility(isProtected ? View.GONE : View.VISIBLE);
                vh.chevron.setVisibility(isProtected ? View.VISIBLE : View.GONE);
            }
            return convertView;
        }
    }

    private void renderFilesTab()
    {
        final File extRoot = LauncherBackend.extDir(this);
        if (currentBrowseDir == null || !currentBrowseDir.exists())
        {
            currentBrowseDir = LauncherBackend.modsDir(this);
            if (!currentBrowseDir.exists()) currentBrowseDir = extRoot;
        }
        // Instant (<4ms) disk cache load — NEVER auto-rescans on every open once cached!
        if (storageBreakdown == null)
        {
            storageBreakdown = LauncherBackend.loadStorageCache(this);
            if (storageBreakdown == null && !scanningStorage)
            {
                refreshStorageAsync(false);
            }
        }
        if (modInspectCache == null && !indexingMods)
        {
            refreshModIndexAsync(false);
        }

        SimpleDateFormat sdf = new SimpleDateFormat("MM/dd HH:mm", Locale.US);
        LinearLayout leftCol = isCompactWidth() ? null : buildStorageSummaryCard();

        // ---- RIGHT COLUMN: Clean 4-Mode Inspector (文件浏览 | 备份查看 | 贴图优化 | 快捷查看) ----
        if ("mods".equals(filesSubView)) filesSubView = "browse";
        LinearLayout rightCol = LauncherUi.groupCard(this, pal);
        boolean phonePort = isPhonePortrait();
        boolean compactW = isCompactWidth();

        LinearLayout modeBarWrap = new LinearLayout(this);
        modeBarWrap.setOrientation((phonePort || compactW) ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!phonePort && !compactW) modeBarWrap.setGravity(Gravity.CENTER_VERTICAL);
        modeBarWrap.setPadding(LauncherUi.dp(this, (phonePort || compactW) ? 12 : 16), LauncherUi.dp(this, (phonePort || compactW) ? 10 : 12),
            LauncherUi.dp(this, (phonePort || compactW) ? 12 : 14), LauncherUi.dp(this, (phonePort || compactW) ? 10 : 12));
        View filesSeg = LauncherUi.segmentedControl(this, pal,
            phonePort ? new String[] { "文件", "备份", "贴图", "快捷" } : new String[] { "文件浏览", "备份查看", "贴图优化", "快捷查看" },
            new String[] { "browse", "backups", "tex", "quick" },
            filesSubView, phonePort || compactW, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v)
                {
                    showFilesPane(v);
                }
            });
        if (!compactW) {
            modeBarWrap.addView(filesSeg);
            modeBarWrap.addView(LauncherUi.flexSpacer(this));
        }

        if ("browse".equals(filesSubView))
        {
            LinearLayout browseActs = LauncherUi.row(this);
            browseActs.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            if (!fileMultiSelectMode)
            {
                browseActs.addView(LauncherUi.neutralButton(this, pal, "多选", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        fileMultiSelectMode = true;
                        selectedFilePaths.clear();
                        renderActiveTab();
                    }
                }));
            }
            else
            {
                browseActs.addView(LauncherUi.tintedButton(this, pal, "退出多选", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        fileMultiSelectMode = false;
                        selectedFilePaths.clear();
                        renderActiveTab();
                    }
                }));
            }
            if (canNavigateUp(currentBrowseDir, extRoot))
            {
                if (browseActs.getChildCount() > 0) browseActs.addView(LauncherUi.hGap(this, 6));
                browseActs.addView(LauncherUi.neutralButton(this, pal, "上级", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        File parent = currentBrowseDir.getParentFile();
                        if (parent != null)
                        {
                            navigateFilesDir(parent);
                        }
                    }
                }));
            }
            final Intent sysFolderIntent = FilesProvider.folderIntent(this, currentBrowseDir);
            if (sysFolderIntent != null)
            {
                if (browseActs.getChildCount() > 0) browseActs.addView(LauncherUi.hGap(this, 6));
                browseActs.addView(LauncherUi.tintedButton(this, pal, "系统打开", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        try { startActivity(sysFolderIntent); }
                        catch (Throwable e) { toast("系统文件应用暂不支持直开此目录"); }
                    }
                }));
            }
            if (browseActs.getChildCount() > 0)
            {
                if (phonePort || compactW)
                {
                    browseActs.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    HorizontalScrollView actScroll = new HorizontalScrollView(this);
                    actScroll.setHorizontalScrollBarEnabled(false);
                    actScroll.addView(browseActs);
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    blp.topMargin = LauncherUi.dp(this, 8);
                    modeBarWrap.addView(actScroll, blp);
                }
                else
                {
                    modeBarWrap.addView(browseActs);
                }
            }
        }

        if (compactW) {
            contentContainer.addView(fileTabs(filesSubView));
            contentContainer.addView(LauncherUi.vGap(this,7));
        } else {
            rightCol.addView(modeBarWrap);
            rightCol.addView(LauncherUi.fullDivider(this, pal));
        }

        if ("backups".equals(filesSubView))
        {
            populateBackupInspectorView(rightCol, sdf);
        }
        else if ("tex".equals(filesSubView))
        {
            populateTexOptimizerView(rightCol);
        }
        else if ("quick".equals(filesSubView))
        {
            populateQuickInspectView(rightCol, sdf);
        }
        else
        {
            populateFileBrowserView(rightCol, extRoot, sdf);
        }

        contentContainer.addView(compactW ? rightCol : twoColRow(leftCol, 0.68f, rightCol, 1.32f, 14f));
    }

    // ---- 目录管理 → 启动器: the other copies of the launcher, installed or lying in a folder ----

    private List<String> launcherFolders()
    {
        String raw = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_LAUNCHER_FOLDERS, "");
        List<String> folders = new ArrayList<String>();
        if (raw == null || raw.isEmpty()) return folders;
        for (String line : raw.split("\n"))
        {
            if (line != null && !line.trim().isEmpty()) folders.add(line.trim());
        }
        return folders;
    }

    private void saveLauncherFolders(List<String> folders)
    {
        StringBuilder raw = new StringBuilder();
        for (String folder : folders)
        {
            if (raw.length() > 0) raw.append('\n');
            raw.append(folder);
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_LAUNCHER_FOLDERS, raw.toString()).apply();
    }

    private static String folderLabel(String uri)
    {
        try
        {
            String id = DocumentsContract.getTreeDocumentId(Uri.parse(uri));
            return id == null || id.isEmpty() ? uri : id.replace(':', '/');
        }
        catch (Throwable e)
        {
            return uri;
        }
    }

    private void pickLauncherFolder()
    {
        try
        {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, REQ_LAUNCHER_FOLDER);
        }
        catch (Throwable e)
        {
            toast("系统没有可用的文件夹选择器");
        }
    }

    private void addLauncherFolder(String uri)
    {
        List<String> folders = launcherFolders();
        if (folders.contains(uri))
        {
            toast("这个文件夹已经在列表里");
            return;
        }
        folders.add(uri);
        saveLauncherFolders(folders);
        toast("已添加，正在扫描…");
        startLauncherScanTask();
    }

    private void removeLauncherFolder(String uri)
    {
        List<String> folders = launcherFolders();
        folders.remove(uri);
        saveLauncherFolders(folders);
        renderActiveTab();
    }

    private static boolean isSelfInstalledCopy(LauncherScan.Copy copy)
    {
        return copy != null && copy.self && !copy.isFile;
    }

    private void startLauncherScanTask()
    {
        if (launcherScanBusy)
        {
            toast("正在扫描…");
            return;
        }
        launcherScanBusy = true;
        final Context appCtx = getApplicationContext();
        final List<String> folders = launcherFolders();
        statsWorker.execute(new Runnable()
        {
            @Override public void run()
            {
                final List<LauncherScan.Copy> found = new ArrayList<LauncherScan.Copy>();
                String note = "";
                try
                {
                    found.addAll(LauncherScan.installed(appCtx, null));
                    found.addAll(LauncherScan.inFolder(appCtx, LauncherBackend.extDir(appCtx), null, null));
                    for (String folder : folders)
                    {
                        found.addAll(LauncherScan.inTree(appCtx, Uri.parse(folder), null, null));
                    }
                }
                catch (Throwable e)
                {
                    note = "扫描出错：" + e.getMessage();
                }
                final List<LauncherScan.Copy> deduped = LauncherScan.deduplicateAndSort(found);
                int otherCount = 0;
                for (LauncherScan.Copy c : deduped)
                {
                    if (c != null && !isSelfInstalledCopy(c)) otherCount++;
                }
                final String finalNote = note;
                final String doneMsg = otherCount == 0
                    ? "扫描完成：未找到其它版本启动器"
                    : ("扫描完成：找到 " + otherCount + " 个其它版本");
                onBackgroundTaskResult(appCtx, TAB_VER, new Runnable()
                {
                    @Override public void run()
                    {
                        launcherScanBusy = false;
                        hasScannedLaunchers = true;
                        lastLauncherScan = deduped;
                        launcherScanNote = finalNote;
                    }
                }, doneMsg);
            }
        });
        renderActiveTab();
    }

    private void startLauncherCopy(LauncherScan.Copy copy)
    {
        try
        {
            startActivity(LauncherScan.launchIntent(this, copy.pkg));
        }
        catch (Throwable e)
        {
            toast("无法启动 " + copy.pkg + "：" + e.getMessage());
        }
    }

    private void installLauncherCopy(final LauncherScan.Copy copy)
    {
        if (copy == null) return;
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls())
        {
            toast("请先允许本启动器安装未知应用，授权后返回再点安装");
            try
            {
                Intent perm = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
                startActivity(perm);
            }
            catch (Throwable ignored) { }
            return;
        }
        if (launcherInstallBusy)
        {
            toast("正在准备安装包，请稍候…");
            return;
        }
        launcherInstallBusy = true;
        toast("正在准备安装包…");
        final Context appCtx = getApplicationContext();
        statsWorker.execute(new Runnable()
        {
            @Override public void run()
            {
                final Intent intent = LauncherScan.installIntent(appCtx, copy);
                uiHandler.post(new Runnable()
                {
                    @Override public void run()
                    {
                        launcherInstallBusy = false;
                        LauncherActivity act = liveActivity();
                        if (act == null || act.isFinishing() || act.isDestroyed()) return;
                        if (intent == null)
                        {
                            act.toast("无法读取这个安装包");
                            return;
                        }
                        try
                        {
                            act.startActivity(intent);
                        }
                        catch (Throwable e)
                        {
                            act.toast("无法打开系统安装器：" + e.getMessage());
                        }
                    }
                });
            }
        });
    }

    /** What a row says about itself at the end of its name: 本机 / 已安装 / 安装包. */
    private static String launcherSuffix(LauncherScan.Copy copy)
    {
        if (!copy.isFile) return copy.self ? "本机" : "已安装";
        if (copy.self) return "安装包 · 同包名";
        return copy.installed ? "安装包 · 同名已装" : "安装包";
    }

    /** 版本与存档 → 其它启动器版本: the copies of the launcher this scan found, each with 启动 or 安装. */
    private LinearLayout buildLauncherScanCard()
    {
        LinearLayout card = LauncherUi.groupCard(this, pal);

        LinearLayout acts = LauncherUi.row(this);
        acts.addView(LauncherUi.primaryButton(this, pal, launcherScanBusy ? "扫描中…" : "扫描", new View.OnClickListener()
        {
            @Override public void onClick(View v) { startLauncherScanTask(); }
        }));
        acts.addView(LauncherUi.hGap(this, 8));
        acts.addView(LauncherUi.tintedButton(this, pal, "添加目录…", new View.OnClickListener()
        {
            @Override public void onClick(View v) { pickLauncherFolder(); }
        }));
        card.addView(cardHeader("03 // LAUNCHERS", "其它启动器版本", acts));
        card.addView(LauncherUi.fullDivider(this, pal));

        // This very app, told apart from the others at once: its own row with a gold tag, and it is never among them.
        String meLabel = String.valueOf(getApplicationInfo().loadLabel(getPackageManager()));
        String meVersion = appVersionName();
        LinearLayout meTag = LauncherUi.row(this);
        meTag.addView(LauncherUi.goldTag(this, pal, "本机"));
        card.addView(LauncherUi.settingRow(this, pal,
            meLabel + (meVersion == null || meVersion.isEmpty() ? "" : "  v" + meVersion),
            getPackageName() + " · 正在用的这个", meTag));
        card.addView(LauncherUi.fullDivider(this, pal));

        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 10), LauncherUi.dp(this, 16), LauncherUi.dp(this, 6));
        pad.addView(LauncherUi.text(this,
            "扫描手机上其它版本的启动器：已安装的直接启动，目录里的安装包可以安装后再启动。「添加目录」可以把任意文件夹加进来。",
            12.5f, pal.secondary, false));
        card.addView(pad);

        List<String> folders = launcherFolders();
        if (!folders.isEmpty())
        {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 4), LauncherUi.dp(this, 16), LauncherUi.dp(this, 6));
            col.addView(LauncherUi.groupLabel(this, pal, "扫描的文件夹"));
            for (int i = 0; i < folders.size(); i++)
            {
                final String folder = folders.get(i);
                if (i > 0) col.addView(LauncherUi.insetDivider(this, pal));
                LinearLayout actions = LauncherUi.row(this);
                actions.addView(LauncherUi.destructiveButton(this, pal, "移除", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { removeLauncherFolder(folder); }
                }));
                col.addView(LauncherUi.settingRow(this, pal, folderLabel(folder) + "  · 文件夹", folder, actions));
            }
            card.addView(col);
            card.addView(LauncherUi.fullDivider(this, pal));
        }

        // The others: installed copies other than self, plus all APK packages (including same-pkg APKs to upgrade/downgrade).
        List<LauncherScan.Copy> others = new ArrayList<LauncherScan.Copy>();
        for (LauncherScan.Copy copy : lastLauncherScan)
        {
            if (copy != null && !isSelfInstalledCopy(copy)) others.add(copy);
        }
        if (others.isEmpty())
        {
            card.addView(LauncherUi.settingRow(this, pal,
                launcherScanBusy ? "正在扫描…" : (!hasScannedLaunchers ? "还没有扫描过" : "没有找到其它版本"),
                launcherScanBusy || !hasScannedLaunchers ? "点上面的「扫描」开始" : "可以「添加目录」把别的文件夹加进来", null));
        }
        for (int i = 0; i < others.size(); i++)
        {
            final LauncherScan.Copy copy = others.get(i);
            if (i > 0) card.addView(LauncherUi.insetDivider(this, pal));
            LinearLayout actions = LauncherUi.row(this);
            if (copy.installed && !copy.self)
            {
                actions.addView(LauncherUi.primaryButton(this, pal, "启动", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { startLauncherCopy(copy); }
                }));
            }
            if (copy.isFile)
            {
                if (actions.getChildCount() > 0) actions.addView(LauncherUi.hGap(this, 6));
                actions.addView(LauncherUi.tintedButton(this, pal, "安装", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { installLauncherCopy(copy); }
                }));
            }
            String title = copy.label
                + (copy.versionName == null || copy.versionName.isEmpty() ? "" : "  v" + copy.versionName)
                + "  · " + launcherSuffix(copy);
            StringBuilder sub = new StringBuilder(copy.pkg);
            if (copy.isFile) sub.append(" · ").append(LauncherBackend.formatBytes(copy.size));
            if (copy.where != null && !copy.where.isEmpty()) sub.append(" · ").append(copy.where);
            card.addView(LauncherUi.settingRow(this, pal, title, sub.toString(), actions));
        }
        if (launcherScanNote != null && !launcherScanNote.isEmpty())
        {
            LinearLayout note = new LinearLayout(this);
            note.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 8), LauncherUi.dp(this, 16), LauncherUi.dp(this, 12));
            note.addView(LauncherUi.text(this, launcherScanNote, 12f, pal.orange, false));
            card.addView(note);
        }
        return card;
    }

    private void populateFileBrowserView(LinearLayout rightCol, final File extRoot, SimpleDateFormat sdf)
    {
        LinearLayout barPad = new LinearLayout(this);
        barPad.setOrientation(LinearLayout.VERTICAL);
        barPad.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 10), LauncherUi.dp(this, 16), LauncherUi.dp(this, 10));

        // Tap-to-copy compact breadcrumb pill (no extra button needed!)
        LinearLayout pathPill = LauncherUi.row(this);
        pathPill.setBackground(LauncherUi.roundRect(this, pal.inputBg, 0, 10f));
        pathPill.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 7.5f), LauncherUi.dp(this, 12), LauncherUi.dp(this, 7.5f));
        pathPill.setClickable(true);
        pathPill.setFocusable(true);
        pathPill.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                copyToClipboard(currentBrowseDir.getPath());
                toast("已复制完整路径");
            }
        });
        TextView pathTv = LauncherUi.text(this, LauncherBackend.displayCompactPath(this, currentBrowseDir), 11.5f, pal.secondary, false);
        pathTv.setTypeface(LauncherUi.FONT_MONO);
        pathTv.setSingleLine(true);
        pathTv.setEllipsize(TextUtils.TruncateAt.START);
        pathPill.addView(pathTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pathPill.addView(LauncherUi.hGap(this, 8));
        pathPill.addView(LauncherUi.text(this, "点按复制", 11f, pal.accent, true));
        barPad.addView(pathPill);
        barPad.addView(LauncherUi.vGap(this, 8));

        LinearLayout searchBar = LauncherUi.row(this);
        final EditText etFilter = LauncherUi.input(this, pal, "筛选文件名或模组名…", fileFilterQuery, false);
        searchBar.addView(etFilter, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        searchBar.addView(LauncherUi.hGap(this, 8));
        searchBar.addView(LauncherUi.neutralButton(this, pal, "筛选", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                fileFilterQuery = etFilter.getText().toString().trim();
                showAllBrowseEntries = true;
                renderActiveTab();
            }
        }));
        if (!fileFilterQuery.isEmpty())
        {
            searchBar.addView(LauncherUi.hGap(this, 6));
            searchBar.addView(LauncherUi.neutralButton(this, pal, "清空", new View.OnClickListener()
            {
                @Override public void onClick(View v) { fileFilterQuery = ""; renderActiveTab(); }
            }));
        }
        barPad.addView(searchBar);
        rightCol.addView(barPad);
        rightCol.addView(LauncherUi.fullDivider(this, pal));

        boolean phonePort = isPhonePortrait();
        boolean compactW = isCompactWidth();
        boolean insideModsRoot = currentBrowseDir.equals(LauncherBackend.modsDir(this));
        File gameDataDir = new File(LauncherBackend.gameDir(this), "Data");
        boolean insideDataRoot = currentBrowseDir.equals(gameDataDir);
        boolean showModThumbs = insideModsRoot || insideDataRoot;

        final String dirKey = currentBrowseDir.getAbsolutePath();
        if (!dirKey.equals(cachedBrowseDirPath) || cachedBrowseEntries == null)
        {
            cachedBrowseDirPath = dirKey;
            cachedBrowseEntries = null;
            if (!browseLoading)
            {
                browseLoading = true;
                final File targetDir = currentBrowseDir;
                statsWorker.execute(new Runnable()
                {
                    @Override public void run()
                    {
                        final List<LauncherBackend.FileEntry> loaded = LauncherBackend.listDirectoryEntries(targetDir, "", false);
                        uiHandler.post(new Runnable()
                        {
                            @Override public void run()
                            {
                                browseLoading = false;
                                if (isFinishing() || isDestroyed()) return;
                                if (currentBrowseDir != null && dirKey.equals(currentBrowseDir.getAbsolutePath()))
                                {
                                    cachedBrowseDirPath = dirKey;
                                    cachedBrowseEntries = loaded;
                                    if (activeTab == TAB_FILES && "browse".equals(filesSubView))
                                    {
                                        renderActiveTab();
                                    }
                                }
                            }
                        });
                    }
                });
            }
            rightCol.addView(LauncherUi.settingRow(this, pal, "正在读取目录…",
                "后台异步加载中，避免 500+ 模组目录卡顿", null));
            return;
        }

        List<LauncherBackend.FileEntry> rawEntries = cachedBrowseEntries;
        List<LauncherBackend.FileEntry> entries = new ArrayList<LauncherBackend.FileEntry>();
        String qLow = fileFilterQuery.trim().toLowerCase(Locale.US);
        for (LauncherBackend.FileEntry fe : rawEntries)
        {
            if (qLow.isEmpty()) { entries.add(fe); continue; }
            String resolved = insideModsRoot ? modFolderNameMap.get(fe.name) : null;
            if (fe.name.toLowerCase(Locale.US).contains(qLow)
                || (resolved != null && resolved.toLowerCase(Locale.US).contains(qLow)))
            {
                entries.add(fe);
            }
        }

        // Collect selectable (non-protected) entries matching current filter
        final List<LauncherBackend.FileEntry> selectableEntries = new ArrayList<LauncherBackend.FileEntry>();
        java.util.HashSet<String> validSelectablePaths = new java.util.HashSet<String>();
        for (LauncherBackend.FileEntry fe : entries)
        {
            if (!LauncherBackend.isProtectedRootDir(this, fe.file))
            {
                selectableEntries.add(fe);
                validSelectablePaths.add(fe.file.getAbsolutePath());
            }
        }

        // Holders for zero-cost in-place multi-select & drag-select updates (no renderActiveTab(), zero disk I/O!)
        final TextView[] batchCountRef = new TextView[1];
        final View[] batchBtnRefs = new View[3]; // export, backup, delete
        final List<LauncherBackend.FileEntry> selectedItemsRef = new ArrayList<LauncherBackend.FileEntry>();
        final List<LinearLayout> rowViews = new ArrayList<LinearLayout>();
        final List<TextView> chkViews = new ArrayList<TextView>();
        final List<String> rowPaths = new ArrayList<String>();
        final List<Boolean> rowProtected = new ArrayList<Boolean>();

        final Runnable applyChkStyle = new Runnable()
        {
            @Override public void run()
            {
                for (int idx = 0; idx < rowViews.size(); idx++)
                {
                    boolean prot = rowProtected.get(idx);
                    boolean sel = !prot && selectedFilePaths.contains(rowPaths.get(idx));
                    LinearLayout rv = rowViews.get(idx);
                    rv.setBackground(LauncherUi.tapBg(LauncherActivity.this, sel ? pal.accentTint : 0x00000000, pal.rowPressed, 0, 0f));
                    if (idx < chkViews.size())
                    {
                        TextView chk = chkViews.get(idx);
                        if (prot)
                        {
                            chk.setText("—");
                            chk.setTextColor(pal.tertiary);
                            chk.setBackground(LauncherUi.roundRect(LauncherActivity.this, pal.inputBg, pal.separator, 14f));
                        }
                        else if (sel)
                        {
                            chk.setText("✓");
                            chk.setTextColor(0xFFFFFFFF);
                            android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
                            gd.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                            gd.setCornerRadius(LauncherUi.dp(LauncherActivity.this, 14f));
                            gd.setColor(pal.accent);
                            gd.setStroke(LauncherUi.dp(LauncherActivity.this, 2f), pal.accent);
                            chk.setBackground(gd);
                        }
                        else
                        {
                            chk.setText("");
                            android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
                            gd.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                            gd.setCornerRadius(LauncherUi.dp(LauncherActivity.this, 14f));
                            gd.setColor(pal.inputBg);
                            gd.setStroke(LauncherUi.dp(LauncherActivity.this, 2f), pal.accent);
                            chk.setBackground(gd);
                        }
                    }
                }
            }
        };

        final Runnable refreshBatchUiInPlace = new Runnable()
        {
            @Override public void run()
            {
                selectedItemsRef.clear();
                for (LauncherBackend.FileEntry fe : selectableEntries)
                {
                    if (selectedFilePaths.contains(fe.file.getAbsolutePath()))
                    {
                        selectedItemsRef.add(fe);
                    }
                }
                if (batchCountRef[0] != null)
                {
                    String label = fileBatchBusy
                        ? "正在执行批量操作…"
                        : ("已选 " + selectedItemsRef.size() + " / " + selectableEntries.size() + " 项 · 沿右侧勾选框拖动连选");
                    batchCountRef[0].setText(label);
                }
                float alpha = (selectedItemsRef.isEmpty() || fileBatchBusy) ? 0.55f : 1f;
                for (int b = 0; b < 3; b++)
                {
                    if (batchBtnRefs[b] != null) batchBtnRefs[b].setAlpha(alpha);
                }
                applyChkStyle.run();
            }
        };

        if (fileMultiSelectMode)
        {
            selectedFilePaths.retainAll(validSelectablePaths);
            for (LauncherBackend.FileEntry fe : selectableEntries)
            {
                if (selectedFilePaths.contains(fe.file.getAbsolutePath()))
                {
                    selectedItemsRef.add(fe);
                }
            }
            LinearLayout batchBar = new LinearLayout(this);
            batchBar.setOrientation(LinearLayout.VERTICAL);
            batchBar.setBackground(LauncherUi.roundRect(this, pal.accentTint, pal.separator, 12f));
            int bPadH = LauncherUi.dp(this, (phonePort || compactW) ? 10 : 12);
            int bPadV = LauncherUi.dp(this, 9);
            batchBar.setPadding(bPadH, bPadV, bPadH, bPadV);

            LinearLayout selTop = LauncherUi.row(this);
            selTop.setGravity(Gravity.CENTER_VERTICAL);
            String countLabel = fileBatchBusy
                ? "正在执行批量操作…"
                : ("已选 " + selectedItemsRef.size() + " / " + selectableEntries.size() + " 项 · 沿右侧勾选框拖动连选");
            TextView cntTv = LauncherUi.text(this, countLabel, 11.5f, pal.label, true);
            cntTv.setSingleLine(true);
            cntTv.setEllipsize(TextUtils.TruncateAt.END);
            batchCountRef[0] = cntTv;
            selTop.addView(cntTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            selTop.addView(LauncherUi.hGap(this, 6));
            selTop.addView(LauncherUi.neutralButton(this, pal, "全选", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (fileBatchBusy) return;
                    for (LauncherBackend.FileEntry fe : selectableEntries)
                    {
                        selectedFilePaths.add(fe.file.getAbsolutePath());
                    }
                    refreshBatchUiInPlace.run();
                }
            }));
            selTop.addView(LauncherUi.hGap(this, 6));
            selTop.addView(LauncherUi.neutralButton(this, pal, "反选", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (fileBatchBusy) return;
                    for (LauncherBackend.FileEntry fe : selectableEntries)
                    {
                        String p = fe.file.getAbsolutePath();
                        if (selectedFilePaths.contains(p)) selectedFilePaths.remove(p);
                        else selectedFilePaths.add(p);
                    }
                    refreshBatchUiInPlace.run();
                }
            }));
            selTop.addView(LauncherUi.hGap(this, 6));
            selTop.addView(LauncherUi.neutralButton(this, pal, "清空", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (fileBatchBusy) return;
                    selectedFilePaths.clear();
                    refreshBatchUiInPlace.run();
                }
            }));
            batchBar.addView(selTop);
            batchBar.addView(LauncherUi.vGap(this, 8));

            LinearLayout batchBtns = LauncherUi.row(this);
            View btnExport = LauncherUi.tintedButton(this, pal, "导出ZIP", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (fileBatchBusy) { toast("正在处理上一个任务，请稍候"); return; }
                    if (selectedItemsRef.isEmpty()) { toast("请先勾选要导出的项目"); return; }
                    promptFileBatchZip(new ArrayList<LauncherBackend.FileEntry>(selectedItemsRef), false);
                }
            });
            View btnBackup = LauncherUi.neutralButton(this, pal, "备份", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (fileBatchBusy) { toast("正在处理上一个任务，请稍候"); return; }
                    if (selectedItemsRef.isEmpty()) { toast("请先勾选要备份的项目"); return; }
                    promptFileBatchZip(new ArrayList<LauncherBackend.FileEntry>(selectedItemsRef), true);
                }
            });
            View btnDelete = LauncherUi.neutralButton(this, pal, "删除", new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (fileBatchBusy) { toast("正在处理上一个任务，请稍候"); return; }
                    if (selectedItemsRef.isEmpty()) { toast("请先勾选要删除的项目"); return; }
                    confirmFileBatchDelete(new ArrayList<LauncherBackend.FileEntry>(selectedItemsRef));
                }
            });
            if (btnDelete instanceof TextView)
            {
                ((TextView) btnDelete).setTextColor(pal.red);
            }
            batchBtnRefs[0] = btnExport;
            batchBtnRefs[1] = btnBackup;
            batchBtnRefs[2] = btnDelete;
            if (selectedItemsRef.isEmpty() || fileBatchBusy)
            {
                btnExport.setAlpha(0.55f);
                btnBackup.setAlpha(0.55f);
                btnDelete.setAlpha(0.55f);
            }
            if (phonePort || compactW)
            {
                LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp1.rightMargin = LauncherUi.dp(this, 6);
                LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp2.rightMargin = LauncherUi.dp(this, 6);
                LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                batchBtns.addView(btnExport, lp1);
                batchBtns.addView(btnBackup, lp2);
                batchBtns.addView(btnDelete, lp3);
            }
            else
            {
                batchBtns.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                batchBtns.addView(btnExport);
                batchBtns.addView(LauncherUi.hGap(this, 8));
                batchBtns.addView(btnBackup);
                batchBtns.addView(LauncherUi.hGap(this, 8));
                batchBtns.addView(btnDelete);
            }
            batchBar.addView(batchBtns);

            LinearLayout barOuter = new LinearLayout(this);
            barOuter.setOrientation(LinearLayout.VERTICAL);
            barOuter.setPadding(LauncherUi.dp(this, (phonePort || compactW) ? 12 : 16), LauncherUi.dp(this, 8),
                LauncherUi.dp(this, (phonePort || compactW) ? 12 : 16), LauncherUi.dp(this, 8));
            barOuter.addView(batchBar);
            rightCol.addView(barOuter);
            rightCol.addView(LauncherUi.fullDivider(this, pal));
        }

        if (entries.isEmpty())
        {
            rightCol.addView(LauncherUi.settingRow(this, pal, fileFilterQuery.isEmpty() ? "空目录" : "无匹配项",
                fileFilterQuery.isEmpty() ? "该目录下暂无文件" : ("未找到包含「" + fileFilterQuery + "」的文件"), null));
            return;
        }

        int limit = showAllBrowseEntries ? Math.min(400, entries.size()) : Math.min(60, entries.size());
        int padH = LauncherUi.dp(this, (phonePort || compactW) ? 12 : 16);
        int padR = LauncherUi.dp(this, (phonePort || compactW) ? 12 : 16);
        int thumbW = LauncherUi.dp(this, (phonePort || compactW) ? 50 : 60);
        int thumbH = LauncherUi.dp(this, (phonePort || compactW) ? 32 : 38);

        final LinearLayout listWrap = new LinearLayout(this);
        listWrap.setOrientation(LinearLayout.VERTICAL);

        for (int i = 0; i < limit; i++)
        {
            final LauncherBackend.FileEntry fe = entries.get(i);
            if (i > 0) listWrap.addView(LauncherUi.insetDivider(this, pal));

            final boolean isProtected = LauncherBackend.isProtectedRootDir(this, fe.file);
            final String pathKey = fe.file.getAbsolutePath();
            final String modDisplayName = (insideModsRoot && fe.isDir) ? modFolderNameMap.get(fe.name) : null;

            LinearLayout row = LauncherUi.row(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(padH, LauncherUi.dp(this, 9), padR, LauncherUi.dp(this, 9));
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (fileMultiSelectMode)
                    {
                        if (isProtected)
                        {
                            toast("系统关键目录已受保护，不支持批量操作");
                            return;
                        }
                        if (selectedFilePaths.contains(pathKey)) selectedFilePaths.remove(pathKey);
                        else selectedFilePaths.add(pathKey);
                        refreshBatchUiInPlace.run();
                    }
                    else
                    {
                        openFileEntry(fe);
                    }
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener()
            {
                @Override public boolean onLongClick(View v)
                {
                    if (!fileMultiSelectMode && !isProtected)
                    {
                        fileMultiSelectMode = true;
                        selectedFilePaths.clear();
                        selectedFilePaths.add(pathKey);
                        renderActiveTab();
                        return true;
                    }
                    return false;
                }
            });

            rowViews.add(row);
            rowPaths.add(pathKey);
            rowProtected.add(isProtected);

            if (showModThumbs && fe.isDir)
            {
                FrameLayout thumbWrap = new FrameLayout(this);
                thumbWrap.setBackground(LauncherUi.roundRect(this, pal.inputBg, pal.separator, 8f));
                thumbWrap.setClipToOutline(true);

                ImageView iv = new ImageView(this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setVisibility(View.GONE);

                TextView fallback = new TextView(this);
                fallback.setText("DIR");
                fallback.setTextSize(10f);
                fallback.setTypeface(LauncherUi.FONT_MONO, android.graphics.Typeface.BOLD);
                fallback.setTextColor(pal.accent);
                fallback.setGravity(Gravity.CENTER);
                fallback.setBackground(LauncherUi.roundRect(this, pal.accentTint, 0, 8f));

                thumbWrap.addView(fallback, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                thumbWrap.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                bindModThumbnail(iv, fallback, fe.file);
                row.addView(thumbWrap, new LinearLayout.LayoutParams(thumbW, thumbH));
                row.addView(LauncherUi.hGap(this, 10));
            }
            else
            {
                row.addView(LauncherUi.extBadge(this, pal, fe.extTag, fe.isDir));
                row.addView(LauncherUi.hGap(this, 12));
            }

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            String titleStr = (modDisplayName != null && !modDisplayName.equals(fe.name))
                ? (modDisplayName + "  (" + fe.name + ")")
                : fe.name;
            TextView nm = LauncherUi.text(this, titleStr, 13.5f, pal.label, fe.isDir);
            nm.setSingleLine(true);
            nm.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            info.addView(nm);
            String meta = fe.isDir
                ? ((fe.childCount >= 0 ? ("文件夹 · " + fe.childCount + " 项 · ") : "文件夹 · ") + sdf.format(new Date(fe.lastModified)))
                : (LauncherBackend.formatBytes(fe.sizeBytes) + " · " + sdf.format(new Date(fe.lastModified)));
            TextView sub = LauncherUi.text(this, meta, 11.5f, pal.secondary, false);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sub.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
            info.addView(sub);
            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (fileMultiSelectMode)
            {
                row.addView(LauncherUi.hGap(this, 10));
                TextView chk = new TextView(this);
                int chkSz = LauncherUi.dp(this, 28);
                chk.setGravity(Gravity.CENTER);
                chk.setTextSize(15f);
                chk.setTypeface(null, android.graphics.Typeface.BOLD);
                chkViews.add(chk);
                row.addView(chk, new LinearLayout.LayoutParams(chkSz, chkSz));
            }
            else if (!isProtected)
            {
                row.addView(LauncherUi.hGap(this, 8));
                row.addView(LauncherUi.neutralButton(this, pal, "···", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { showFileEntryActions(fe); }
                }));
            }
            else
            {
                row.addView(LauncherUi.text(this, "›", 16f, pal.tertiary, false));
            }
            listWrap.addView(row);
        }

        // Apply initial highlight/checkbox styles in one clean pass
        applyChkStyle.run();

        // Smooth drag-to-multi-select along the RIGHT checkbox rail (zero view rebuild, zero disk I/O!)
        if (fileMultiSelectMode && !rowViews.isEmpty())
        {
            final int rightRailPx = padR + LauncherUi.dp(this, 68);
            final int slopPx = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
            final int[] dragState = { -1, -1, 0, 0 }; // anchorIdx, lastIdx, active(0/1), targetChecked(0/1)
            final float[] downXY = new float[2];
            listWrap.setOnTouchListener(new View.OnTouchListener()
            {
                private int hitRow(float y)
                {
                    for (int idx = 0; idx < rowViews.size(); idx++)
                    {
                        View rv = rowViews.get(idx);
                        if (y >= rv.getTop() && y <= rv.getBottom()) return idx;
                    }
                    if (!rowViews.isEmpty() && y < rowViews.get(0).getTop()) return 0;
                    if (!rowViews.isEmpty() && y > rowViews.get(rowViews.size() - 1).getBottom()) return rowViews.size() - 1;
                    return -1;
                }

                @Override public boolean onTouch(View v, android.view.MotionEvent ev)
                {
                    if (fileBatchBusy) return false;
                    int action = ev.getActionMasked();
                    if (action == android.view.MotionEvent.ACTION_DOWN)
                    {
                        if (ev.getX() >= v.getWidth() - rightRailPx)
                        {
                            int idx = hitRow(ev.getY());
                            if (idx >= 0 && !rowProtected.get(idx))
                            {
                                dragState[0] = idx;
                                dragState[1] = idx;
                                dragState[2] = 0;
                                dragState[3] = selectedFilePaths.contains(rowPaths.get(idx)) ? 0 : 1;
                                downXY[0] = ev.getX();
                                downXY[1] = ev.getY();
                            }
                        }
                        return false;
                    }
                    if (action == android.view.MotionEvent.ACTION_MOVE && dragState[0] >= 0)
                    {
                        float dy = Math.abs(ev.getY() - downXY[1]);
                        if (dragState[2] == 0 && dy > slopPx)
                        {
                            dragState[2] = 1;
                            fileSwipeBaseSelected.clear();
                            fileSwipeBaseSelected.addAll(selectedFilePaths);
                            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                        }
                        if (dragState[2] == 1)
                        {
                            int cur = hitRow(ev.getY());
                            if (cur >= 0 && cur != dragState[1])
                            {
                                dragState[1] = cur;
                                selectedFilePaths.clear();
                                selectedFilePaths.addAll(fileSwipeBaseSelected);
                                int lo = Math.min(dragState[0], cur);
                                int hi = Math.max(dragState[0], cur);
                                boolean check = dragState[3] == 1;
                                for (int k = lo; k <= hi; k++)
                                {
                                    if (rowProtected.get(k)) continue;
                                    String pk = rowPaths.get(k);
                                    if (check) selectedFilePaths.add(pk);
                                    else selectedFilePaths.remove(pk);
                                }
                                v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                                refreshBatchUiInPlace.run();
                            }
                            return true;
                        }
                    }
                    if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL)
                    {
                        boolean wasActive = dragState[2] == 1;
                        if (wasActive && v.getParent() != null)
                        {
                            v.getParent().requestDisallowInterceptTouchEvent(false);
                        }
                        dragState[0] = -1;
                        dragState[1] = -1;
                        dragState[2] = 0;
                        fileSwipeBaseSelected.clear();
                        return wasActive;
                    }
                    return false;
                }
            });
        }
        rightCol.addView(listWrap);
        if (entries.size() > limit)
        {
            rightCol.addView(LauncherUi.insetDivider(this, pal));
            rightCol.addView(LauncherUi.settingRow(this, pal, "还有 " + (entries.size() - limit) + " 项未展开",
                "可用上方筛选框快速查找",
                LauncherUi.tintedButton(this, pal, "展开更多", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { showAllBrowseEntries = true; renderActiveTab(); }
                })));
        }
    }

    private void openFileEntry(final LauncherBackend.FileEntry fe)
    {
        if (fe.isDir)
        {
            navigateFilesDir(fe.file);
        }
        else if (fe.name.toLowerCase(Locale.US).endsWith(".zip")
            && (isBrowsingModBackupsDir() || isBrowsingModExportsDir() || fe.contentUri != null))
        {
            showModZipActionsDialog(fe.name, fe.file, fe.contentUri, fe.sizeBytes, fe.lastModified,
                isBrowsingModBackupsDir(), fe.displayLocation);
        }
        else if (LauncherBackend.isPreviewableImageFile(fe.file))
        {
            LauncherUi.showImagePreviewDialog(this, fe.name,
                LauncherBackend.formatBytes(fe.sizeBytes) + " · " + LauncherBackend.displayCompactPath(this, fe.file),
                fe.file, "复制路径", new Runnable()
                {
                    @Override public void run() { copyToClipboard(fe.file.getPath()); toast("已复制路径"); }
                });
        }
        else if (LauncherBackend.isPreviewableTextFile(fe.file))
        {
            boolean isLog = fe.name.toLowerCase(Locale.US).endsWith(".log");
            String preview = isLog ? LauncherBackend.readTailPreviewText(fe.file, 65536) : LauncherBackend.readPreviewText(fe.file, 65536);
            LauncherUi.showAppleScrollDialog(this, fe.name, preview,
                "复制路径", new Runnable()
                {
                    @Override public void run() { copyToClipboard(fe.file.getPath()); toast("已复制路径"); }
                }, "关闭");
        }
        else
        {
            LauncherUi.showAppleDialog(this, fe.name,
                "路径：" + LauncherBackend.displayCompactPath(this, fe.file)
                    + "\n大小：" + LauncherBackend.formatBytes(fe.sizeBytes),
                null, "复制路径", false, new Runnable()
                {
                    @Override public void run() { copyToClipboard(fe.file.getPath()); toast("已复制路径"); }
                }, "关闭", null);
        }
    }

    private void promptFileBatchZip(final List<LauncherBackend.FileEntry> items, final boolean saveAsBackup)
    {
        if (items == null || items.isEmpty()) return;
        final boolean inExports = isBrowsingModExportsDir();
        final boolean inBackups = isBrowsingModBackupsDir();
        if (inExports && !saveAsBackup)
        {
            toast("当前已在导出目录，可点单条进行分享或导入到 Mods");
            return;
        }
        final boolean copyMode = (inExports && saveAsBackup) || (inBackups && !saveAsBackup);
        if (copyMode && items.size() > 1)
        {
            executeFileBatchCopy(items, saveAsBackup, null);
            return;
        }
        if (copyMode && items.size() == 1)
        {
            final LauncherBackend.FileEntry only = items.get(0);
            promptCopyZipWithName(only.name, only.file, only.contentUri, saveAsBackup);
            return;
        }

        final String stampShort = new SimpleDateFormat("MMdd_HHmm", Locale.US).format(new Date());
        final String defaultStem;
        if (items.size() == 1)
        {
            LauncherBackend.FileEntry only = items.get(0);
            boolean insideModsRoot = currentBrowseDir != null && currentBrowseDir.equals(LauncherBackend.modsDir(this));
            String resolved = (insideModsRoot && only.isDir) ? modFolderNameMap.get(only.name) : null;
            String base = (resolved != null && !resolved.trim().isEmpty()) ? resolved.trim() : only.name;
            if (base.toLowerCase(Locale.US).endsWith(".zip")) base = base.substring(0, base.length() - 4);
            defaultStem = LauncherBackend.sanitizeName(base);
        }
        else
        {
            String dirLbl = currentBrowseDir != null ? currentBrowseDir.getName() : "Mods";
            defaultStem = LauncherBackend.sanitizeName(dirLbl + "-" + items.size() + "项-" + stampShort);
        }

        final boolean[] chosenBackup = { saveAsBackup };

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);

        form.addView(LauncherUi.text(this, "压缩包名称", 12f, pal.secondary, true));
        form.addView(LauncherUi.vGap(this, 6));
        final EditText etName = LauncherUi.input(this, pal, "输入名称（无需写 .zip）", defaultStem, false);
        etName.setSelection(etName.getText().length());
        form.addView(etName);
        form.addView(LauncherUi.vGap(this, 7));

        LinearLayout chips = LauncherUi.row(this);
        chips.addView(LauncherUi.neutralButton(this, pal, "+ 时间戳", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                String cur = etName.getText().toString().trim();
                String next = cur.isEmpty() ? stampShort : (cur + "_" + stampShort);
                etName.setText(next);
                etName.setSelection(next.length());
            }
        }));
        chips.addView(LauncherUi.hGap(this, 6));
        chips.addView(LauncherUi.neutralButton(this, pal, "+ 项数", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                String cur = etName.getText().toString().trim();
                String suffix = items.size() + "项";
                String next = cur.isEmpty() ? suffix : (cur + "_" + suffix);
                etName.setText(next);
                etName.setSelection(next.length());
            }
        }));
        chips.addView(LauncherUi.hGap(this, 6));
        chips.addView(LauncherUi.neutralButton(this, pal, "清空", new View.OnClickListener()
        {
            @Override public void onClick(View v) { etName.setText(""); }
        }));
        form.addView(scrollWrap(chips));
        form.addView(LauncherUi.vGap(this, 10));

        final TextView tvPreview = LauncherUi.text(this, "", 11.5f, pal.accent, false);
        tvPreview.setTypeface(LauncherUi.FONT_MONO);
        tvPreview.setBackground(LauncherUi.roundRect(this, pal.accentTint, 0, 8f));
        tvPreview.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 7), LauncherUi.dp(this, 10), LauncherUi.dp(this, 7));
        final Runnable refreshPreview = new Runnable()
        {
            @Override public void run()
            {
                String fn = LauncherBackend.normalizeZipFileName(etName.getText().toString(), defaultStem);
                String dir = chosenBackup[0] ? "应用目录/backups/files/" : "下载/Port17/";
                tvPreview.setText("保存至：" + dir + fn);
            }
        };
        etName.addTextChangedListener(new android.text.TextWatcher()
        {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) { refreshPreview.run(); }
        });
        form.addView(tvPreview);
        form.addView(LauncherUi.vGap(this, 12));

        form.addView(LauncherUi.text(this, "保存位置", 12f, pal.secondary, true));
        form.addView(LauncherUi.vGap(this, 6));

        LinearLayout destTrack = new LinearLayout(this);
        destTrack.setOrientation(LinearLayout.HORIZONTAL);
        destTrack.setBackground(LauncherUi.roundRect(this, pal.inputBg, pal.separator, 11f));
        int tPad = LauncherUi.dp(this, 3f);
        destTrack.setPadding(tPad, tPad, tPad, tPad);

        final TextView btnDestExport = LauncherUi.text(this, "导出到下载", 12.5f, pal.secondary, false);
        btnDestExport.setGravity(Gravity.CENTER);
        btnDestExport.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 8), LauncherUi.dp(this, 10), LauncherUi.dp(this, 8));
        btnDestExport.setSingleLine(true);
        btnDestExport.setClickable(true);
        btnDestExport.setFocusable(true);

        final TextView btnDestBackup = LauncherUi.text(this, "存到备份模组", 12.5f, pal.secondary, false);
        btnDestBackup.setGravity(Gravity.CENTER);
        btnDestBackup.setPadding(LauncherUi.dp(this, 10), LauncherUi.dp(this, 8), LauncherUi.dp(this, 10), LauncherUi.dp(this, 8));
        btnDestBackup.setSingleLine(true);
        btnDestBackup.setClickable(true);
        btnDestBackup.setFocusable(true);

        final int activeInk = pal.dark ? pal.primaryInk : 0xFFFFFFFF;
        final Runnable refreshDestUi = new Runnable()
        {
            @Override public void run()
            {
                boolean bak = chosenBackup[0];
                btnDestExport.setBackground(!bak ? LauncherUi.roundRect(LauncherActivity.this, pal.accent, 0, 9f) : null);
                btnDestExport.setTextColor(!bak ? activeInk : pal.secondary);
                btnDestExport.setTypeface(null, !bak ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                btnDestBackup.setBackground(bak ? LauncherUi.roundRect(LauncherActivity.this, pal.accent, 0, 9f) : null);
                btnDestBackup.setTextColor(bak ? activeInk : pal.secondary);
                btnDestBackup.setTypeface(null, bak ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                refreshPreview.run();
            }
        };
        btnDestExport.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                chosenBackup[0] = false;
                refreshDestUi.run();
            }
        });
        btnDestBackup.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                chosenBackup[0] = true;
                refreshDestUi.run();
            }
        });

        destTrack.addView(btnDestExport, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        destTrack.addView(btnDestBackup, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        form.addView(destTrack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        refreshDestUi.run();
        LauncherUi.showAppleDialog(this,
            "打包为 ZIP 压缩包（共 " + items.size() + " 项）",
            "标准 ZIP 格式，可直接重新导入启动器或分享至电脑；同名文件自动加后缀防覆盖。",
            form,
            "开始打包",
            false,
            new Runnable()
            {
                @Override public void run()
                {
                    String finalName = LauncherBackend.normalizeZipFileName(etName.getText().toString(), defaultStem);
                    executeFileBatchZip(items, chosenBackup[0], finalName, java.util.zip.Deflater.DEFAULT_COMPRESSION);
                }
            },
            "取消", null);
    }

    private void executeFileBatchCopy(final List<LauncherBackend.FileEntry> items, final boolean saveAsBackup, final String singleCustomName)
    {
        final String opName = saveAsBackup ? "转存到备份" : "导出副本到下载";
        final List<LauncherBackend.FileEntry> snapshot = new ArrayList<LauncherBackend.FileEntry>(items);
        fileBatchBusy = true;
        if (filesWorkspaceBuilt && activeTab == TAB_FILES && "browse".equals(filesSubView)) updateFileBatchBannerUi();
        else renderActiveTab();
        toast("正在后台" + opName + "（" + snapshot.size() + " 项）…");
        final Context appCtx = getApplicationContext();
        statsWorker.execute(new Runnable()
        {
            @Override public void run()
            {
                int ok = 0;
                String lastOut = null;
                for (LauncherBackend.FileEntry fe : snapshot)
                {
                    String useName = (snapshot.size() == 1 && singleCustomName != null && !singleCustomName.isEmpty())
                        ? singleCustomName : fe.name;
                    String r = saveAsBackup
                        ? LauncherBackend.copyExportZipToBackups(appCtx, fe.file, fe.contentUri, useName)
                        : LauncherBackend.copyBackupZipToDownloads(appCtx, fe.file, useName);
                    if (r != null) { ok++; lastOut = r; }
                }
                final String outPath = ok == 0 ? null : (ok == 1 ? lastOut : ("已处理 " + ok + "/" + snapshot.size() + " 项，最新：" + lastOut));
                if (outPath != null && storageBreakdown != null)
                {
                    LauncherBackend.refreshBackupExportShortcutsInCache(appCtx, storageBreakdown);
                }
                onBackgroundTaskResult(appCtx, TAB_FILES, new Runnable()
                {
                    @Override public void run()
                    {
                        fileBatchBusy = false;
                        if (outPath != null)
                        {
                            exitFileMultiSelectState();
                            if (isBrowsingModBackupsDir() || isBrowsingModExportsDir()) cachedBrowseEntries = null;
                            if (activeTab == TAB_FILES && "browse".equals(filesSubView) && filesWorkspaceBuilt) refreshFilesWorkspaceInPlace();
                            else renderActiveTab();
                            LauncherUi.showAppleDialog(LauncherActivity.this, opName + "成功", "已保存至：\n" + outPath,
                                null, "复制路径", false, new Runnable()
                                {
                                    @Override public void run() { copyToClipboard(outPath); toast("已复制路径"); }
                                }, "好的", null);
                        }
                    }
                }, outPath != null ? (opName + "完成：" + outPath) : (opName + "失败，请检查存储空间"));
            }
        });
    }

    private void executeFileBatchZip(
        final List<LauncherBackend.FileEntry> items,
        final boolean saveAsBackup,
        final String customZipName,
        final int compressionLevel)
    {
        if (items == null || items.isEmpty()) return;
        final String opName = saveAsBackup ? "备份 ZIP" : "导出 ZIP";
        final List<File> files = new ArrayList<File>(items.size());
        for (LauncherBackend.FileEntry fe : items) files.add(fe.file);
        fileBatchBusy = true;
        if (filesWorkspaceBuilt && activeTab == TAB_FILES && "browse".equals(filesSubView)) updateFileBatchBannerUi();
        else renderActiveTab();

        final Context appCtx = getApplicationContext();
        LauncherTaskManager.TaskItem task = LauncherTaskManager.startTask(
            "file_zip",
            opName,
            "正在准备打包 " + customZipName + "…",
            true, false, false, TAB_FILES,
            new LauncherTaskManager.TaskBody()
            {
                @Override public void run(final LauncherTaskManager.TaskItem item)
                {
                    final String outPath = LauncherBackend.zipFilesBatch(
                        appCtx, files, customZipName, saveAsBackup, compressionLevel, true,
                        new LauncherBackend.ProgressCallback()
                        {
                            @Override public void onProgress(int percent, String logLine)
                            {
                                item.update(percent, logLine);
                            }
                        });
                    if (outPath != null && storageBreakdown != null)
                    {
                        LauncherBackend.refreshBackupExportShortcutsInCache(appCtx, storageBreakdown);
                    }
                    item.complete(outPath != null ? ("已完成：" + outPath) : (opName + "失败"), null, null);
                    onBackgroundTaskResult(appCtx, TAB_FILES, new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherActivity act = liveActivity();
                            if (act == null) return;
                            act.fileBatchBusy = false;
                            if (outPath != null)
                            {
                                act.exitFileMultiSelectState();
                                if (act.isBrowsingModBackupsDir() || act.isBrowsingModExportsDir())
                                {
                                    act.cachedBrowseEntries = null;
                                }
                                if (act.activeTab == TAB_FILES && "browse".equals(act.filesSubView) && act.filesWorkspaceBuilt)
                                {
                                    act.refreshFilesWorkspaceInPlace();
                                }
                                else if (act.activeTab == TAB_FILES)
                                {
                                    act.renderActiveTab();
                                }
                                LauncherUi.showAppleDialog(act,
                                    opName + "成功",
                                    "已保存至：\n" + outPath,
                                    null, "复制路径", false, new Runnable()
                                    {
                                        @Override public void run() { act.copyToClipboard(outPath); act.toast("已复制路径"); }
                                    }, "好的", null);
                            }
                            else
                            {
                                act.updateFileBatchBannerUi();
                            }
                        }
                    }, outPath != null ? (opName + "完成：" + outPath) : (opName + "失败，请检查存储空间"));
                }
            });
        if (task != null)
        {
            toast("正在后台" + opName + "，可在「任务中心」查看进度");
        }
        else
        {
            fileBatchBusy = false;
            if (filesWorkspaceBuilt && activeTab == TAB_FILES && "browse".equals(filesSubView)) updateFileBatchBannerUi();
            toast("已有打包任务正在进行，请稍候");
        }
    }

    private void promptCopyZipWithName(final String origName, final File localFile, final android.net.Uri contentUri, final boolean toBackup)
    {
        final String stem = origName.toLowerCase(Locale.US).endsWith(".zip")
            ? origName.substring(0, origName.length() - 4) : origName;
        final EditText et = LauncherUi.input(this, pal, "输入目标文件名（无需写 .zip）", stem, false);
        et.setSelection(et.getText().length());
        String title = toBackup ? "转存到「备份模组」" : "导出副本到 下载/Port17";
        String msg = toBackup ? "将直拷副本到应用目录/backups/files/（不重新压缩）：" : "将直拷副本到系统 下载/Port17/（不重新压缩）：";
        LauncherUi.showAppleDialog(this, title, msg, et, toBackup ? "转存" : "导出", false, new Runnable()
        {
            @Override public void run()
            {
                final String finalName = LauncherBackend.normalizeZipFileName(et.getText().toString(), stem);
                LauncherBackend.FileEntry tmp = new LauncherBackend.FileEntry();
                tmp.file = localFile;
                tmp.contentUri = contentUri;
                tmp.name = origName;
                executeFileBatchCopy(java.util.Collections.singletonList(tmp), toBackup, finalName);
            }
        }, "取消", null);
    }

    private void promptRenameModZip(final String origName, final File localFile, final android.net.Uri contentUri)
    {
        final String stem = origName.toLowerCase(Locale.US).endsWith(".zip")
            ? origName.substring(0, origName.length() - 4) : origName;
        final EditText et = LauncherUi.input(this, pal, "输入新名称（无需写 .zip）", stem, false);
        et.setSelection(et.getText().length());
        LauncherUi.showAppleDialog(this, "重命名压缩包", "原文件名：" + origName, et, "重命名", false, new Runnable()
        {
            @Override public void run()
            {
                final String raw = et.getText().toString().trim();
                if (raw.isEmpty()) { toast("名称不能为空"); return; }
                final Context appCtx = getApplicationContext();
                statsWorker.execute(new Runnable()
                {
                    @Override public void run()
                    {
                        final String renamed = LauncherBackend.renameExportedOrLocalZip(appCtx, localFile, contentUri, raw);
                        if (renamed != null && storageBreakdown != null)
                        {
                            LauncherBackend.refreshBackupExportShortcutsInCache(appCtx, storageBreakdown);
                        }
                        onBackgroundTaskResult(appCtx, TAB_FILES, new Runnable()
                        {
                            @Override public void run()
                            {
                                if (renamed != null)
                                {
                                    cachedBrowseEntries = null;
                                    if (activeTab == TAB_FILES && "browse".equals(filesSubView) && filesWorkspaceBuilt) refreshFilesWorkspaceInPlace();
                                    else renderActiveTab();
                                }
                            }
                        }, renamed != null ? ("已重命名为：" + renamed) : "重命名失败（可能已有同名文件或无权限）");
                    }
                });
            }
        }, "取消", null);
    }

    private void promptRenameLocalEntry(final LauncherBackend.FileEntry fe)
    {
        if (fe == null || fe.file == null) return;
        final EditText et = LauncherUi.input(this, pal, "输入新名称", fe.name, false);
        et.setSelection(et.getText().length());
        LauncherUi.showAppleDialog(this, "重命名" + (fe.isDir ? "文件夹" : "文件"), "原名称：" + fe.name, et, "重命名", false, new Runnable()
        {
            @Override public void run()
            {
                String raw = et.getText().toString().trim();
                if (raw.isEmpty()) { toast("名称不能为空"); return; }
                File res = LauncherBackend.renameLocalFile(LauncherActivity.this, fe.file, raw);
                if (res != null)
                {
                    toast("已重命名为：" + res.getName());
                    cachedBrowseEntries = null;
                    refreshModIndexAsync(false);
                    if (activeTab == TAB_FILES && "browse".equals(filesSubView) && filesWorkspaceBuilt) refreshFilesWorkspaceInPlace();
                    else renderActiveTab();
                }
                else
                {
                    toast("重命名失败（可能已有同名项目或受保护）");
                }
            }
        }, "取消", null);
    }

    private void confirmFileBatchDelete(final List<LauncherBackend.FileEntry> items)
    {
        StringBuilder preview = new StringBuilder();
        preview.append("确定永久删除选中的 ").append(items.size()).append(" 个项目？此操作无法撤销。\n\n");
        int showMax = Math.min(8, items.size());
        for (int i = 0; i < showMax; i++)
        {
            preview.append("• ").append(items.get(i).name).append("\n");
        }
        if (items.size() > showMax)
        {
            preview.append("…等其余 ").append(items.size() - showMax).append(" 项");
        }
        LauncherUi.showAppleDialog(this, "批量删除确认", preview.toString(), null, "永久删除", true, new Runnable()
        {
            @Override public void run()
            {
                fileBatchBusy = true;
                if (filesWorkspaceBuilt && activeTab == TAB_FILES && "browse".equals(filesSubView)) updateFileBatchBannerUi();
                else renderActiveTab();
                final Context appCtx = getApplicationContext();
                final List<LauncherBackend.FileEntry> snapshot = new ArrayList<LauncherBackend.FileEntry>(items);
                statsWorker.execute(new Runnable()
                {
                    @Override public void run()
                    {
                        int deleted = 0;
                        for (LauncherBackend.FileEntry fe : snapshot)
                        {
                            if (fe.contentUri == null && LauncherBackend.isProtectedRootDir(appCtx, fe.file)) continue;
                            long freed = fe.isDir ? 0L : fe.sizeBytes;
                            boolean removed = LauncherBackend.deleteExportedOrLocalEntry(appCtx, fe);
                            if (removed) deleted++;
                            if (removed && fe.contentUri == null && storageBreakdown != null)
                            {
                                LauncherBackend.adjustStorageCacheOnDelete(appCtx, storageBreakdown, fe.file, freed);
                            }
                        }
                        if (storageBreakdown != null)
                        {
                            LauncherBackend.refreshBackupExportShortcutsInCache(appCtx, storageBreakdown);
                        }
                        final int finalDeleted = deleted;
                        onBackgroundTaskResult(appCtx, TAB_FILES, new Runnable()
                        {
                            @Override public void run()
                            {
                                fileBatchBusy = false;
                                exitFileMultiSelectState();
                                cachedBrowseEntries = null;
                                refreshStatsAsync();
                                refreshModIndexAsync(false);
                            }
                        }, "已删除 " + finalDeleted + " 项");
                    }
                });
            }
        }, "取消", null);
    }

    private void showFileEntryActions(final LauncherBackend.FileEntry fe)
    {
        if (!fe.isDir && fe.name.toLowerCase(Locale.US).endsWith(".zip")
            && (isBrowsingModBackupsDir() || isBrowsingModExportsDir() || fe.contentUri != null))
        {
            showModZipActionsDialog(fe.name, fe.file, fe.contentUri, fe.sizeBytes, fe.lastModified,
                isBrowsingModBackupsDir(), fe.displayLocation);
            return;
        }
        List<String> choices = new ArrayList<String>();
        choices.add(fe.isDir ? "打开文件夹" : "预览 / 查看详情");
        choices.add("导出为 ZIP 压缩包…");
        choices.add("备份到「备份模组」…");
        choices.add("重命名");
        choices.add("复制完整路径");
        choices.add("删除" + (fe.isDir ? "此文件夹" : "此文件"));
        LauncherUi.showAppleChoiceListDialog(this, fe.name, LauncherBackend.displayCompactPath(this, fe.file),
            choices, -1, new LauncherUi.ChoiceListener()
            {
                @Override public void onPick(int index)
                {
                    if (index == 0) openFileEntry(fe);
                    else if (index == 1) promptFileBatchZip(java.util.Collections.singletonList(fe), false);
                    else if (index == 2) promptFileBatchZip(java.util.Collections.singletonList(fe), true);
                    else if (index == 3) promptRenameLocalEntry(fe);
                    else if (index == 4) { copyToClipboard(fe.file.getPath()); toast("已复制路径"); }
                    else if (index == 5)
                    {
                        LauncherUi.showAppleDialog(LauncherActivity.this, "删除" + (fe.isDir ? "文件夹" : "文件"),
                            "确定永久删除？\n" + LauncherBackend.displayCompactPath(LauncherActivity.this, fe.file),
                            null, "删除", true, new Runnable()
                            {
                                @Override public void run()
                                {
                                    long freed = fe.isDir ? 0L : fe.sizeBytes;
                                    LauncherBackend.deleteRecursive(fe.file);
                                    if (storageBreakdown != null)
                                    {
                                        LauncherBackend.adjustStorageCacheOnDelete(LauncherActivity.this, storageBreakdown, fe.file, freed);
                                    }
                                    toast("已删除 " + fe.name);
                                    cachedBrowseEntries = null;
                                    refreshStatsAsync();
                                    if (activeTab == TAB_FILES && "browse".equals(filesSubView) && filesWorkspaceBuilt) refreshFilesWorkspaceInPlace();
                                    else renderActiveTab();
                                }
                            }, "取消", null);
                    }
                }
            });
    }

    // ---- RimCrow-Inspired Mod Inspector View (Thumbnails + Status Strip + Semantic Badges + Issue Filter) ----

    private void populateModInspectorView(LinearLayout rightCol, SimpleDateFormat sdf)
    {
        if (modInspectCache == null)
        {
            rightCol.addView(LauncherUi.settingRow(this, pal, "首次正在建立模组索引缓存…", "建完后会保存在本地，下次进入瞬开不重扫", null));
            return;
        }

        int totalN = modInspectCache.size(), activeN = 0, inactiveN = 0, issuesN = 0;
        for (LauncherBackend.ModInspectItem m : modInspectCache)
        {
            if (m.active) activeN++;
            else inactiveN++;
            if (m.active && ((m.dllCount > 0 && !m.preppedV16) || !LauncherBackend.modSupports17(m))) issuesN++;
        }

        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 12), LauncherUi.dp(this, 16), LauncherUi.dp(this, 10));

        // 1. RimCrow Summary Metrics Strip (Interactive 1-tap filter chips!)
        LinearLayout strip = LauncherUi.row(this);
        strip.addView(rimStatChipFilter("全部模组", String.valueOf(totalN), pal.label, "all"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        strip.addView(LauncherUi.hGap(this, 8));
        strip.addView(rimStatChipFilter("已启用", String.valueOf(activeN), pal.green, "active"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        strip.addView(LauncherUi.hGap(this, 8));
        strip.addView(rimStatChipFilter("未启用", String.valueOf(inactiveN), pal.secondary, "inactive"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        strip.addView(LauncherUi.hGap(this, 8));
        strip.addView(rimStatChipFilter("需关注", String.valueOf(issuesN), issuesN > 0 ? pal.orange : pal.secondary, "issues"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pad.addView(strip);
        pad.addView(LauncherUi.vGap(this, 10));

        // 2. Clean Filter Pills + Search Box
        pad.addView(scrollWrap(LauncherUi.segmentedControl(this, pal,
            new String[] { "全部", "已启用", "未启用", "含 DLL", "含汉化", "需关注" },
            new String[] { "all", "active", "inactive", "dll", "cn", "issues" },
            modFilterMode, new LauncherUi.SegmentListener()
            {
                @Override public void onSelect(String v)
                {
                    modFilterMode = v;
                    showAllModItems = false;
                    renderActiveTab();
                }
            })));
        pad.addView(LauncherUi.vGap(this, 8));

        LinearLayout searchBar = LauncherUi.row(this);
        final EditText etModQ = LauncherUi.input(this, pal, "搜索模组名 / PackageId / 作者 / 目录ID…", modSearchQuery, false);
        searchBar.addView(etModQ, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        searchBar.addView(LauncherUi.hGap(this, 8));
        searchBar.addView(LauncherUi.neutralButton(this, pal, "搜索", new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                modSearchQuery = etModQ.getText().toString().trim();
                showAllModItems = true;
                renderActiveTab();
            }
        }));
        if (!modSearchQuery.isEmpty())
        {
            searchBar.addView(LauncherUi.hGap(this, 6));
            searchBar.addView(LauncherUi.neutralButton(this, pal, "清空", new View.OnClickListener()
            {
                @Override public void onClick(View v) { modSearchQuery = ""; renderActiveTab(); }
            }));
        }
        pad.addView(searchBar);
        rightCol.addView(pad);
        rightCol.addView(LauncherUi.fullDivider(this, pal));

        List<LauncherBackend.ModInspectItem> filtered = new ArrayList<LauncherBackend.ModInspectItem>();
        String q = modSearchQuery.toLowerCase(Locale.US);
        for (LauncherBackend.ModInspectItem m : modInspectCache)
        {
            boolean sup17 = LauncherBackend.modSupports17(m);
            boolean needPrep = m.dllCount > 0 && !m.preppedV16;
            boolean hasIssue = m.active && (needPrep || !sup17);
            if ("active".equals(modFilterMode) && !m.active) continue;
            if ("inactive".equals(modFilterMode) && m.active) continue;
            if ("dll".equals(modFilterMode) && m.dllCount <= 0) continue;
            if ("cn".equals(modFilterMode) && !(m.hasCnFolder || m.aiFileCount > 0)) continue;
            if ("issues".equals(modFilterMode) && !hasIssue) continue;
            if (!q.isEmpty())
            {
                boolean hit = (m.name != null && m.name.toLowerCase(Locale.US).contains(q))
                    || (m.packageId != null && m.packageId.toLowerCase(Locale.US).contains(q))
                    || (m.author != null && m.author.toLowerCase(Locale.US).contains(q))
                    || (m.folderName != null && m.folderName.toLowerCase(Locale.US).contains(q));
                if (!hit) continue;
            }
            filtered.add(m);
        }

        if (filtered.isEmpty())
        {
            rightCol.addView(LauncherUi.settingRow(this, pal, "没有符合条件的模组", "可切换筛选标签或清空搜索词", null));
            return;
        }

        int limit = showAllModItems ? Math.min(400, filtered.size()) : Math.min(60, filtered.size());
        for (int i = 0; i < limit; i++)
        {
            if (i > 0) rightCol.addView(LauncherUi.insetDivider(this, pal));
            rightCol.addView(buildRimCrowModRow(filtered.get(i), false));
        }

        if (filtered.size() > limit)
        {
            rightCol.addView(LauncherUi.insetDivider(this, pal));
            rightCol.addView(LauncherUi.settingRow(this, pal, "还有 " + (filtered.size() - limit) + " 个模组未展开",
                "共匹配 " + filtered.size() + " 个模组",
                LauncherUi.tintedButton(this, pal, "展开更多", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { showAllModItems = true; renderActiveTab(); }
                })));
        }
    }

    private LinearLayout rimStatChipFilter(String title, String value, int valueColor, final String filterKey)
    {
        boolean sel = filterKey.equals(modFilterMode);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(LauncherUi.roundRect(this, sel ? pal.accentTint : pal.inputBg, sel ? pal.accent : 0, 12f));
        box.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, 8), LauncherUi.dp(this, 12), LauncherUi.dp(this, 8));
        box.setClickable(true);
        box.setFocusable(true);
        box.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                modFilterMode = filterKey;
                showAllModItems = false;
                renderActiveTab();
            }
        });
        LauncherUi.attachPressMotion(box);
        box.addView(LauncherUi.text(this, title, 11f, sel ? pal.accent : pal.secondary, sel));
        TextView val = LauncherUi.text(this, value, 16.5f, valueColor, true);
        val.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
        box.addView(val);
        return box;
    }

    /** RimCrow-inspired Mod Row: Left status accent bar + Preview.png thumbnail + Order/Title/PackageId/Author + 3 semantic badges. */
    private LinearLayout buildRimCrowModRow(final LauncherBackend.ModInspectItem m, boolean compact)
    {
        boolean sup17 = LauncherBackend.modSupports17(m);
        boolean needPrep = m.dllCount > 0 && !m.preppedV16;
        int statusColor = m.active ? ((needPrep || !sup17) ? pal.orange : pal.green) : pal.tertiary;

        LinearLayout row = LauncherUi.row(this);
        row.setBackground(LauncherUi.tapBg(this, 0x00000000, pal.rowPressed, 0, 0f));
        row.setPadding(LauncherUi.dp(this, 12), LauncherUi.dp(this, compact ? 8.5f : 10f), LauncherUi.dp(this, 14), LauncherUi.dp(this, compact ? 8.5f : 10f));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v) { showModDetailDialog(m); }
        });

        // 1. Left Status Accent Strip
        View strip = new View(this);
        strip.setBackground(LauncherUi.roundRect(this, statusColor, 0, 2f));
        row.addView(strip, new LinearLayout.LayoutParams(LauncherUi.dp(this, 3), LauncherUi.dp(this, compact ? 28 : 34)));
        row.addView(LauncherUi.hGap(this, 10));

        // 2. Preview.png Thumbnail Frame (with sleek monogram fallback)
        if (!compact)
        {
            FrameLayout thumbBox = new FrameLayout(this);
            thumbBox.setBackground(LauncherUi.roundRect(this, pal.inputBg, pal.cardBorder, 8f));
            thumbBox.setClipToOutline(true);

            String mono = (m.name != null && !m.name.isEmpty()) ? m.name.substring(0, 1).toUpperCase(Locale.US) : "M";
            TextView fallbackTv = LauncherUi.text(this, mono, 13f, pal.secondary, true);
            fallbackTv.setGravity(Gravity.CENTER);
            thumbBox.addView(fallbackTv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbBox.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            bindModThumbnail(iv, fallbackTv, new File(m.absPath));

            row.addView(thumbBox, new LinearLayout.LayoutParams(LauncherUi.dp(this, 56), LauncherUi.dp(this, 34)));
            row.addView(LauncherUi.hGap(this, 12));
        }

        // 3. Center Title + Metadata
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleLine = LauncherUi.row(this);
        if (m.active && m.loadOrder > 0)
        {
            TextView ord = LauncherUi.text(this, String.format(Locale.US, "#%03d", m.loadOrder), 10.5f, pal.label, true);
            ord.setTypeface(LauncherUi.FONT_MONO);
            ord.setBackground(LauncherUi.roundRect(this, pal.inputBg, 0, 5f));
            ord.setPadding(LauncherUi.dp(this, 5), LauncherUi.dp(this, 1.5f), LauncherUi.dp(this, 5), LauncherUi.dp(this, 1.5f));
            titleLine.addView(ord);
            titleLine.addView(LauncherUi.hGap(this, 7));
        }
        TextView nameTv = LauncherUi.text(this, m.name, compact ? 13f : 14f, pal.label, m.active);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        titleLine.addView(nameTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        info.addView(titleLine);

        String pkgPart = (m.packageId != null && !m.packageId.isEmpty()) ? m.packageId : m.folderName;
        String auPart = (m.author != null && !m.author.isEmpty()) ? (" · " + m.author) : "";
        TextView subTv = LauncherUi.text(this, pkgPart + auPart, 11.5f, pal.secondary, false);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        subTv.setPadding(0, LauncherUi.dp(this, 3), 0, 0);
        info.addView(subTv);
        row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 4. Right Semantic Badges (max 3 concise badges)
        LinearLayout tags = LauncherUi.row(this);
        if (!compact)
        {
            if (sup17)
            {
                tags.addView(LauncherUi.tag(this, "1.7", pal.inputBg, pal.secondary));
            }
            else
            {
                tags.addView(LauncherUi.tag(this, "旧版", pal.orangeTint, pal.orange));
            }
            tags.addView(LauncherUi.hGap(this, 4));
        }
        if (m.dllCount > 0)
        {
            tags.addView(LauncherUi.tag(this, m.preppedV16 ? "已处理" : (m.active ? "待编" : "未启用"),
                m.preppedV16 ? pal.accentTint : pal.orangeTint,
                m.preppedV16 ? pal.accent : pal.orange));
        }
        else if (!compact)
        {
            tags.addView(LauncherUi.tag(this, "XML", pal.inputBg, pal.tertiary));
        }
        if (m.aiFileCount > 0)
        {
            tags.addView(LauncherUi.hGap(this, 4));
            tags.addView(LauncherUi.tag(this, "AI", pal.accentTint, pal.accent));
        }
        else if (m.hasCnFolder && !compact)
        {
            tags.addView(LauncherUi.hGap(this, 4));
            tags.addView(LauncherUi.tag(this, "中", pal.greenTint, pal.green));
        }
        row.addView(LauncherUi.hGap(this, 8));
        row.addView(tags);
        return row;
    }

    private void bindModThumbnail(final ImageView iv, final TextView fallbackTv, final File modDir)
    {
        final String key = modDir.getAbsolutePath();
        iv.setTag(key);
        android.graphics.Bitmap cached = modThumbCache.get(key);
        if (cached != null && !cached.isRecycled())
        {
            iv.setImageBitmap(cached);
            iv.setVisibility(View.VISIBLE);
            fallbackTv.setVisibility(View.GONE);
            return;
        }
        iv.setImageDrawable(null);
        iv.setVisibility(View.GONE);
        fallbackTv.setVisibility(View.VISIBLE);
        if (modNoPreviewSet.contains(key)) return;

        thumbLoader.execute(new Runnable()
        {
            @Override public void run()
            {
                if (isFinishing() || isDestroyed() || !key.equals(iv.getTag())) return;
                File preview = LauncherBackend.findModPreviewImage(modDir);
                if (preview == null)
                {
                    modNoPreviewSet.add(key);
                    return;
                }
                android.graphics.Bitmap decoded = null;
                try
                {
                    android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeFile(preview.getAbsolutePath(), o);
                    int sample = 1;
                    while (o.outWidth / sample > 180 || o.outHeight / sample > 110) sample *= 2;
                    android.graphics.BitmapFactory.Options dec = new android.graphics.BitmapFactory.Options();
                    dec.inSampleSize = sample;
                    dec.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565;
                    decoded = android.graphics.BitmapFactory.decodeFile(preview.getAbsolutePath(), dec);
                }
                catch (Throwable ignored) {}
                if (decoded == null)
                {
                    modNoPreviewSet.add(key);
                    return;
                }
                modThumbCache.put(key, decoded);
                final android.graphics.Bitmap finalBmp = decoded;
                uiHandler.post(new Runnable()
                {
                    @Override public void run()
                    {
                        if (!isFinishing() && !isDestroyed() && key.equals(iv.getTag()))
                        {
                            iv.setImageBitmap(finalBmp);
                            iv.setVisibility(View.VISIBLE);
                            fallbackTv.setVisibility(View.GONE);
                        }
                    }
                });
            }
        });
    }

    private void searchFromMods(List<ModWorkshop.Target> targets, boolean dependencies)
    {
        searchFromMods(targets, dependencies, null);
    }

    void searchFromMods(List<ModWorkshop.Target> targets, boolean dependencies, String detail)
    {
        if (targets.isEmpty() || targets.get(0).query().isEmpty()) { toast("没有可搜索的模组信息"); return; }
        wsDiscovery.beginModSearch(targets, dependencies);
        wsDiscovery.bindingPath=dependencies ? null : detail;
        openPage(new Page(TAB_WORKSHOP, "discover", null), detail);
    }

    void returnFromModSearch()
    {
        Page previous = history.back();
        while (previous != null && previous.tab == TAB_WORKSHOP) previous = history.back();
        if (previous != null && previous.tab == TAB_MODS)
        {
            previous.detail = null;
            showPage(previous);
        }
        else switchTab(TAB_MODS);
        wsDiscovery.clearModSearch();
    }

    void openWorkshopForMod(String section, String path) {
        openPage(new Page(TAB_WORKSHOP, section, null), path);
    }

    void onModBindingChanged(LauncherBackend.ModInspectItem m, Dialog dialog, boolean local) {
        if (isFinishing() || isDestroyed()) return;
        refreshLocalWorkshopDirsAsync();
        toast(local ? "已改为本地管理" : "已绑定，尚未替换本地文件");
        if (!dialog.isShowing()) return;
        dialog.dismiss();
        if (activeTab==TAB_WORKSHOP) onBackPressed();
        else showModDetailDialog(m);
    }

    void chooseWorkshopItem(String path,String id,String title,Dialog detail) {
        if (modInspectCache!=null) for (LauncherBackend.ModInspectItem m:modInspectCache)
            if (path.equals(m.absPath)) { modUpdates.confirmBinding(m,id,title,detail); return; }
        toast("本地列表已变化，请重新打开模组详情");
    }

    private void restoreSourceDetail() {
        if (refreshDetail==null || modInspectCache==null) return;
        String path=refreshDetail;
        refreshDetail=null;
        if (isFinishing() || isDestroyed()) return;
        for (LauncherBackend.ModInspectItem m:modInspectCache)
            if (path.equals(m.absPath)) { showModDetailDialog(m); break; }
    }

    private void showModDetailDialog(final LauncherBackend.ModInspectItem m)
    {
        final File modDir = new File(m.absPath);
        final java.util.Map<String, LauncherBackend.ModInspectItem> local = LauncherBackend.buildModLookupMap(modInspectCache);
        final LauncherBackend.ModDetailInfo detail = LauncherBackend.readModDetail(m, local, draftActiveOrder);
        final ModWorkshop.Target localTarget = ModWorkshop.mod(m);
        boolean writable=localTarget!=null && !localTarget.pkg.isEmpty() && LauncherBackend.modsDir(this).equals(modDir.getParentFile());
        final JSONObject binding=writable ? ModBinding.read(modDir) : null;
        final ModWorkshop.Target target = writable && "steam".equals(binding.optString("kind")) ?
            new ModWorkshop.Target(m.packageId,m.name,binding.optString("steamId")) : localTarget;
        final List<ModWorkshop.Target> missing = ModWorkshop.missingForMod(m, local);
        LauncherUi.showModInspectorSheet(this, m, detail,
            target == null ? null : () -> searchFromMods(java.util.Collections.singletonList(target), false, m.absPath),
            missing.size(), () -> searchFromMods(missing, true, m.absPath),
            target==null ? null : () -> openModSources(m,java.util.Collections.singletonList(target),false,binding),
            () -> openModSources(m,missing,true,null),
            writable ? ModBinding.label(binding) : "",
            writable ? inspector -> modUpdates.show(pal,m,target,binding,inspector) : null,
            () -> openPage(new Page(TAB_FILES, "browse", modDir), m.absPath),
            new Runnable()
            {
                @Override public void run()
                {
                    File about = new File(modDir, "About/About.xml");
                    if (!about.isFile()) about = new File(modDir, "about/about.xml");
                    if (!about.isFile()) { toast("未找到 About.xml"); return; }
                    LauncherUi.showAppleScrollDialog(LauncherActivity.this, m.name + " · About.xml",
                        LauncherBackend.readPreviewText(about, 65536), "复制路径", new Runnable()
                        {
                            @Override public void run() { copyToClipboard(modDir.getPath()); toast("已复制路径"); }
                        }, "关闭");
                }
            },
            new Runnable()
            {
                @Override public void run()
                {
                    String id = (m.packageId != null && !m.packageId.isEmpty()) ? m.packageId : m.folderName;
                    copyToClipboard(id);
                    toast("已复制：" + id);
                }
            }, m.isOfficial || !LauncherBackend.modsDir(this).equals(modDir.getParentFile()) ? null :
                inspector -> showModHistory(m,modDir,inspector));
    }

    private void showModHistory(LauncherBackend.ModInspectItem m,File dir,Dialog inspector) {
        statsWorker.execute(()->{
            try {
                String historyContext=LaunchProfile.historyContext(this);
                List<ModHistory.Item> items=ModHistory.list(LaunchProfile.previous(this),dir,m.packageId);
                SimpleDateFormat date=new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.ROOT);
                List<String> labels=new ArrayList<>();
                for(ModHistory.Item item:items) labels.add(date.format(new Date(item.date))+
                    (item.version.isEmpty()?"  ·  本地备份":"  ·  "+item.version));
                uiHandler.post(()->{
                    if(isFinishing() || isDestroyed() || !launcherResumed || !inspector.isShowing()) return;
                    if(items.isEmpty()) { toast("暂无匹配的更新备份"); return; }
                    LauncherUi.showAppleChoiceListDialog(this,m.name+" · 历史版本","按本地备份时间排列",labels,-1,index->{
                        if(index<0 || index>=items.size()) return;
                        LauncherUi.showAppleDialog(this,"恢复这个版本？",m.name+"\n"+labels.get(index)+
                            "\n当前版本会先备份。启用状态和排序不变。",null,"恢复",false,()->{
                                if(modOrderDirty) {toast("请先保存正在编辑的模组列表");return;}
                                if(LauncherTaskManager.hasExclusiveGameCoreTask() || LauncherBackend.isGameProcessRunning(this)) {
                                    toast("请先退出游戏并等待文件任务结束");return;
                                }
                                statsWorker.execute(()->{
                                    try {
                                        LaunchProfile.rollback(this,dir,items.get(index),historyContext);
                                        uiHandler.post(()->{
                                            if(isDestroyed() || isFinishing()) return;
                                            inspector.dismiss();
                                            invalidateAndRefreshModsAfterImport(false);
                                            toast("模组已恢复，原版本已备份");
                                        });
                                    } catch(Exception e) {uiHandler.post(()->toast("恢复失败 · "+e.getMessage()));}
                                });
                            },"取消",null);
                    });
                });
            } catch(Exception e) {uiHandler.post(()->toast("无法读取备份 · "+e.getMessage()));}
        });
    }

    private void showModZipActionsDialog(
        final String name,
        final File localFile,
        final android.net.Uri contentUri,
        final long sizeBytes,
        final long lastModified,
        final boolean isBackupDir,
        final String locationLabel)
    {
        SimpleDateFormat sdf = new SimpleDateFormat("MM/dd HH:mm", Locale.US);
        String loc = (locationLabel != null && !locationLabel.isEmpty())
            ? locationLabel
            : (isBackupDir ? "应用目录/backups/files" : "下载/Port17");
        String subtitle = LauncherBackend.formatBytes(sizeBytes)
            + (lastModified > 0L ? (" · " + sdf.format(new Date(lastModified))) : "")
            + " · " + loc;

        final List<String> choices = new ArrayList<String>();
        final List<Integer> codes = new ArrayList<Integer>();
        choices.add("查看压缩包内模组"); codes.add(1);
        choices.add("还原 / 导入到 Mods 目录"); codes.add(2);
        if (isBackupDir)
        {
            choices.add("导出副本到 下载/Port17"); codes.add(3);
        }
        else
        {
            choices.add("转存副本到「备份模组」"); codes.add(4);
            if (contentUri != null)
            {
                choices.add("系统分享 / 发送给其他应用"); codes.add(5);
            }
        }
        choices.add("重命名"); codes.add(8);
        choices.add("复制路径"); codes.add(6);
        choices.add("永久删除"); codes.add(7);

        LauncherUi.showAppleChoiceListDialog(this, name, subtitle, choices, -1, new LauncherUi.ChoiceListener()
        {
            @Override public void onPick(int index)
            {
                if (index < 0 || index >= codes.size()) return;
                int code = codes.get(index);
                if (code == 1)
                {
                    toast("正在读取压缩包清单…");
                    final Context appCtx = getApplicationContext();
                    final java.util.Map<String, String> nameSnap = new java.util.HashMap<String, String>(modFolderNameMap);
                    statsWorker.execute(new Runnable()
                    {
                        @Override public void run()
                        {
                            final String summary = LauncherBackend.inspectModZipSummary(appCtx, localFile, contentUri, nameSnap);
                            uiHandler.post(new Runnable()
                            {
                                @Override public void run()
                                {
                                    if (isFinishing() || isDestroyed()) return;
                                    LauncherUi.showAppleScrollDialog(LauncherActivity.this, name, summary,
                                        "导入到 Mods", new Runnable()
                                        {
                                            @Override public void run() { confirmRestoreModZip(name, localFile, contentUri); }
                                        }, "关闭");
                                }
                            });
                        }
                    });
                }
                else if (code == 2)
                {
                    confirmRestoreModZip(name, localFile, contentUri);
                }
                else if (code == 3)
                {
                    promptCopyZipWithName(name, localFile, contentUri, false);
                }
                else if (code == 4)
                {
                    promptCopyZipWithName(name, localFile, contentUri, true);
                }
                else if (code == 8)
                {
                    promptRenameModZip(name, localFile, contentUri);
                }
                else if (code == 5 && contentUri != null)
                {
                    try
                    {
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType("application/zip");
                        share.putExtra(Intent.EXTRA_STREAM, contentUri);
                        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(share, "分享 " + name));
                    }
                    catch (Throwable e)
                    {
                        toast("无法调用系统分享：" + e.getMessage());
                    }
                }
                else if (code == 6)
                {
                    String copyPath = localFile != null ? localFile.getPath() : ("Download/Port17/" + name);
                    copyToClipboard(copyPath);
                    toast("已复制路径");
                }
                else if (code == 7)
                {
                    LauncherUi.showAppleDialog(LauncherActivity.this, "永久删除压缩包",
                        "确定永久删除？此操作无法撤销。\n" + name + "\n位置：" + loc,
                        null, "删除", true, new Runnable()
                        {
                            @Override public void run()
                            {
                                final Context appCtx = getApplicationContext();
                                LauncherBackend.FileEntry tmp = new LauncherBackend.FileEntry();
                                tmp.file = localFile;
                                tmp.contentUri = contentUri;
                                boolean ok = LauncherBackend.deleteExportedOrLocalEntry(appCtx, tmp);
                                if (ok)
                                {
                                    if (contentUri == null && storageBreakdown != null && localFile != null)
                                    {
                                        LauncherBackend.adjustStorageCacheOnDelete(appCtx, storageBreakdown, localFile, sizeBytes);
                                    }
                                    if (storageBreakdown != null)
                                    {
                                        LauncherBackend.refreshBackupExportShortcutsInCache(appCtx, storageBreakdown);
                                    }
                                    toast("已删除 " + name);
                                    cachedBrowseEntries = null;
                                    if (activeTab == TAB_FILES && "browse".equals(filesSubView) && filesWorkspaceBuilt) refreshFilesWorkspaceInPlace();
                                    else renderActiveTab();
                                }
                                else
                                {
                                    toast("删除失败，文件可能已被移走或无权限");
                                }
                            }
                        }, "取消", null);
                }
            }
        });
    }

    private void confirmRestoreModZip(final String name, final File localFile, final android.net.Uri contentUri)
    {
        LauncherUi.showAppleDialog(this, "还原 / 导入模组 ZIP",
            "将把「" + name + "」中的全部模组解压到 game/Mods 目录（同名文件会覆盖，不会删除其他模组）。\n确定继续？",
            null, "开始导入", false, new Runnable()
            {
                @Override public void run()
                {
                    final Context appCtx = getApplicationContext();
                    LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
                        "restore_mod_zip",
                        "导入模组 ZIP",
                        "正在准备解压 " + name + "…",
                        true, false, true, TAB_MODS,
                        new LauncherTaskManager.TaskBody()
                        {
                            @Override public void run(final LauncherTaskManager.TaskItem item)
                            {
                                LauncherBackend.ModImportResult res = LauncherBackend.restoreModZip(
                                    appCtx, localFile, contentUri, item.cancelFlag, new LauncherBackend.ProgressCallback()
                                    {
                                        @Override public void onProgress(int percent, String logLine)
                                        {
                                            item.update(percent, logLine);
                                        }
                                    });
                                String msg = res.importedMods > 0
                                    ? ("已导入 " + res.importedMods + " 个模组（" + res.extractedFiles + " 个文件）")
                                    : "未在压缩包中找到 About/About.xml";
                                item.complete(msg, null, null);
                                onBackgroundTaskResult(appCtx, TAB_MODS, new Runnable()
                                {
                                    @Override public void run()
                                    {
                                        LauncherActivity act = liveActivity();
                                        if (act != null)
                                        {
                                            act.refreshStatsAsync();
                                            act.refreshModIndexAsync(false);
                                        }
                                    }
                                }, msg);
                            }
                        });
                    if (it != null) toast("正在后台导入模组，可在「任务中心」查看进度");
                }
            }, "取消", null);
    }

    // ---- Unified Backup Center View (Mod Backups / Mod ZIP Exports / Saves / Modpacks / Texture Originals / Versions / AI XMLs) ----

    private void populateBackupInspectorView(LinearLayout rightCol, SimpleDateFormat sdf)
    {
        final LauncherBackend.BackupOverview ov = LauncherBackend.collectBackupOverview(this, modInspectCache);
        final List<File> modBackups = LauncherBackend.listFileBackupZips(this);
        final List<LauncherBackend.ExportedZipInfo> modExports = LauncherBackend.listExportedModZips(this);
        long modBakBytes = 0L;
        for (File bf : modBackups) modBakBytes += Math.max(0L, bf.length());
        long modExpBytes = 0L;
        for (LauncherBackend.ExportedZipInfo ez : modExports) modExpBytes += Math.max(0L, ez.sizeBytes);
        final boolean compactAct = isPhonePortrait() || isCompactWidth();

        LinearLayout headPad = new LinearLayout(this);
        headPad.setOrientation(LinearLayout.VERTICAL);
        headPad.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 12), LauncherUi.dp(this, 16), LauncherUi.dp(this, 12));
        headPad.addView(LauncherUi.text(this, "备份总览中心", 16.5f, pal.label, true));
        TextView hint = LauncherUi.text(this, "集中管理备份模组 ZIP、已导出的模组 ZIP、存档副本、模组包排序备份、贴图原图与历史版本。", 11.5f, pal.tertiary, false);
        hint.setPadding(0, LauncherUi.dp(this, 4), 0, 0);
        headPad.addView(hint);
        headPad.addView(LauncherUi.vGap(this, 10));

        LinearLayout metricsRow = LauncherUi.row(this);
        metricsRow.addView(backupMetricCard("备份模组", String.valueOf(modBackups.size()), LauncherBackend.formatBytes(modBakBytes), true, new View.OnClickListener()
        {
            @Override public void onClick(View v) { jumpToFolderInBrowser(LauncherBackend.fileBackupsDir(LauncherActivity.this)); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        metricsRow.addView(LauncherUi.hGap(this, 8));
        metricsRow.addView(backupMetricCard("导出ZIP", String.valueOf(modExports.size()), LauncherBackend.formatBytes(modExpBytes), true, new View.OnClickListener()
        {
            @Override public void onClick(View v) { jumpToFolderInBrowser(LauncherBackend.modExportsDir(LauncherActivity.this)); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        metricsRow.addView(LauncherUi.hGap(this, 8));
        metricsRow.addView(backupMetricCard("存档", String.valueOf(ov.saveBackups.size() + ov.activeSaves.size()), ov.saveBackups.size() + " 份副本", false, new View.OnClickListener()
        {
            @Override public void onClick(View v) { jumpToFolderInBrowser(LauncherBackend.savesDir(LauncherActivity.this)); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        metricsRow.addView(LauncherUi.hGap(this, 8));
        metricsRow.addView(backupMetricCard("排序方案", String.valueOf(ov.modpacks.size()), "点按定位", false, new View.OnClickListener()
        {
            @Override public void onClick(View v) { jumpToFolderInBrowser(LauncherBackend.modpacksDir(LauncherActivity.this)); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        headPad.addView(metricsRow);
        rightCol.addView(headPad);
        rightCol.addView(LauncherUi.fullDivider(this, pal));

        // 0A. Mod Backup ZIPs (backups/files)
        addBackupSectionHeader(rightCol, "备份模组（" + modBackups.size() + " 份 · " + LauncherBackend.formatBytes(modBakBytes) + "）",
            LauncherUi.tintedButton(this, pal, "定位目录", new View.OnClickListener()
            {
                @Override public void onClick(View v) { jumpToFolderInBrowser(LauncherBackend.fileBackupsDir(LauncherActivity.this)); }
            }));
        if (modBackups.isEmpty())
        {
            rightCol.addView(LauncherUi.settingRow(this, pal, "暂无备份模组 ZIP", "在「文件」页多选模组后点「备份」生成 ZIP", null));
        }
        else
        {
            int maxB = Math.min(16, modBackups.size());
            for (int i = 0; i < maxB; i++)
            {
                final File bf = modBackups.get(i);
                final long bLen = bf.length();
                final long bMod = bf.lastModified();
                rightCol.addView(LauncherUi.insetDivider(this, pal));
                LinearLayout acts = LauncherUi.row(this);
                if (!compactAct)
                {
                    acts.addView(LauncherUi.tintedButton(this, pal, "还原", new View.OnClickListener()
                    {
                        @Override public void onClick(View v) { confirmRestoreModZip(bf.getName(), bf, null); }
                    }));
                    acts.addView(LauncherUi.hGap(this, 6));
                    acts.addView(LauncherUi.neutralButton(this, pal, "管理", new View.OnClickListener()
                    {
                        @Override public void onClick(View v)
                        {
                            showModZipActionsDialog(bf.getName(), bf, null, bLen, bMod, true, "应用目录/backups/files");
                        }
                    }));
                }
                else
                {
                    acts.addView(LauncherUi.tintedButton(this, pal, "管理", new View.OnClickListener()
                    {
                        @Override public void onClick(View v)
                        {
                            showModZipActionsDialog(bf.getName(), bf, null, bLen, bMod, true, "应用目录/backups/files");
                        }
                    }));
                }
                rightCol.addView(LauncherUi.settingRow(this, pal, bf.getName(),
                    LauncherBackend.formatBytes(bLen) + " · " + sdf.format(new Date(bMod)), acts));
            }
        }

        // 0B. Exported Mod ZIPs (Download/Port17 via MediaStore + <ext>/exports)
        rightCol.addView(LauncherUi.fullDivider(this, pal));
        addBackupSectionHeader(rightCol, "模组 ZIP 导出（" + modExports.size() + " 份 · " + LauncherBackend.formatBytes(modExpBytes) + "）",
            LauncherUi.tintedButton(this, pal, "定位目录", new View.OnClickListener()
            {
                @Override public void onClick(View v) { jumpToFolderInBrowser(LauncherBackend.modExportsDir(LauncherActivity.this)); }
            }));
        if (modExports.isEmpty())
        {
            rightCol.addView(LauncherUi.settingRow(this, pal, "暂无已导出的模组 ZIP", "在「文件」页多选模组后点「导出ZIP」保存到 下载/Port17", null));
        }
        else
        {
            int maxE = Math.min(16, modExports.size());
            for (int i = 0; i < maxE; i++)
            {
                final LauncherBackend.ExportedZipInfo ez = modExports.get(i);
                rightCol.addView(LauncherUi.insetDivider(this, pal));
                LinearLayout acts = LauncherUi.row(this);
                if (!compactAct)
                {
                    acts.addView(LauncherUi.tintedButton(this, pal, "导入Mods", new View.OnClickListener()
                    {
                        @Override public void onClick(View v) { confirmRestoreModZip(ez.name, ez.localFile, ez.contentUri); }
                    }));
                    acts.addView(LauncherUi.hGap(this, 6));
                    acts.addView(LauncherUi.neutralButton(this, pal, "管理", new View.OnClickListener()
                    {
                        @Override public void onClick(View v)
                        {
                            showModZipActionsDialog(ez.name, ez.localFile, ez.contentUri, ez.sizeBytes, ez.lastModified, false, ez.locationLabel);
                        }
                    }));
                }
                else
                {
                    acts.addView(LauncherUi.tintedButton(this, pal, "管理", new View.OnClickListener()
                    {
                        @Override public void onClick(View v)
                        {
                            showModZipActionsDialog(ez.name, ez.localFile, ez.contentUri, ez.sizeBytes, ez.lastModified, false, ez.locationLabel);
                        }
                    }));
                }
                String meta = LauncherBackend.formatBytes(ez.sizeBytes)
                    + (ez.lastModified > 0L ? (" · " + sdf.format(new Date(ez.lastModified))) : "")
                    + " · " + ez.locationLabel;
                rightCol.addView(LauncherUi.settingRow(this, pal, ez.name, meta, acts));
            }
        }

        // 1. Save Backups & Active Saves
        rightCol.addView(LauncherUi.fullDivider(this, pal));
        addBackupSectionHeader(rightCol, "存档与副本（" + ov.saveBackups.size() + " 份备份 · " + ov.activeSaves.size() + " 份存档）",
            LauncherUi.tintedButton(this, pal, "定位目录", new View.OnClickListener()
            {
                @Override public void onClick(View v) { jumpToFolderInBrowser(LauncherBackend.savesDir(LauncherActivity.this)); }
            }));
        List<LauncherBackend.SaveFileInfo> showSaves = new ArrayList<LauncherBackend.SaveFileInfo>();
        showSaves.addAll(ov.saveBackups);
        showSaves.addAll(ov.activeSaves);
        if (showSaves.isEmpty())
        {
            rightCol.addView(LauncherUi.settingRow(this, pal, "暂无存档", "可在首页点「导入存档」选择 .rws 文件", null));
        }
        else
        {
            int maxS = Math.min(12, showSaves.size());
            for (int i = 0; i < maxS; i++)
            {
                final LauncherBackend.SaveFileInfo sf = showSaves.get(i);
                final boolean isBak = i < ov.saveBackups.size();
                rightCol.addView(LauncherUi.insetDivider(this, pal));
                LinearLayout acts = LauncherUi.row(this);
                if (isBak)
                {
                    acts.addView(LauncherUi.goldTag(this, pal, "备份"));
                    acts.addView(LauncherUi.hGap(this, 6));
                }
                else
                {
                    acts.addView(LauncherUi.neutralButton(this, pal, "备份一份", new View.OnClickListener()
                    {
                        @Override public void onClick(View v)
                        {
                            backupSave(sf.file);
                        }
                    }));
                    acts.addView(LauncherUi.hGap(this, 6));
                }
                acts.addView(LauncherUi.destructiveButton(this, pal, "删", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        LauncherUi.showAppleDialog(LauncherActivity.this, "删除存档文件", "确定删除「" + sf.name + "」？", null, "删除", true, new Runnable()
                        {
                            @Override public void run()
                            {
                                long sz = sf.sizeBytes;
                                if (!deleteSave(sf)) return;
                                if (storageBreakdown != null) LauncherBackend.adjustStorageCacheOnDelete(LauncherActivity.this, storageBreakdown, sf.file, sz);
                                toast("已删除");
                                refreshStatsAsync();
                                renderActiveTab();
                            }
                        }, "取消", null);
                    }
                }));
                rightCol.addView(LauncherUi.settingRow(this, pal, sf.name,
                    LauncherBackend.formatBytes(sf.sizeBytes) + " · " + sdf.format(new Date(sf.lastModified)), acts));
            }
        }

        // 2. Modpack Backups
        rightCol.addView(LauncherUi.fullDivider(this, pal));
        addBackupSectionHeader(rightCol, "模组包排序备份（" + ov.modpacks.size() + " 套）",
            LauncherUi.tintedButton(this, pal, "定位目录", new View.OnClickListener()
            {
                @Override public void onClick(View v) { jumpToFolderInBrowser(LauncherBackend.modpacksDir(LauncherActivity.this)); }
            }));
        if (ov.modpacks.isEmpty())
        {
            rightCol.addView(LauncherUi.settingRow(this, pal, "暂无已保存模组包", "可在「模组管理」中保存当前排序快照", null));
        }
        else
        {
            for (final LauncherBackend.ModpackInfo mp : ov.modpacks)
            {
                rightCol.addView(LauncherUi.insetDivider(this, pal));
                LinearLayout acts = LauncherUi.row(this);
                acts.addView(LauncherUi.neutralButton(this, pal, "预览清单", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        List<String> ids = LauncherBackend.readActiveModIds(mp.file);
                        StringBuilder sb = new StringBuilder();
                        sb.append("共包含 ").append(ids.size()).append(" 个模组：\n\n");
                        for (int k = 0; k < ids.size(); k++)
                        {
                            sb.append(k + 1).append(". ").append(ids.get(k)).append("\n");
                        }
                        LauncherUi.showAppleScrollDialog(LauncherActivity.this, "模组包 · " + mp.name, sb.toString(),
                            "复制路径", new Runnable()
                            {
                                @Override public void run() { copyToClipboard(mp.file.getPath()); toast("已复制路径"); }
                            }, "关闭");
                    }
                }));
                rightCol.addView(LauncherUi.settingRow(this, pal, mp.name,
                    mp.modCount + " 个模组 · " + sdf.format(new Date(mp.lastModified)), acts));
            }
        }

        // 3. Texture Original Backups
        rightCol.addView(LauncherUi.fullDivider(this, pal));
        LinearLayout texActs = LauncherUi.row(this);
        texActs.addView(LauncherUi.neutralButton(this, pal, "查看目录", new View.OnClickListener()
        {
            @Override public void onClick(View v) { jumpToFolderInBrowser(ov.texBackupDir); }
        }));
        if (ov.texBackupCount > 0)
        {
            texActs.addView(LauncherUi.hGap(this, 6));
            texActs.addView(LauncherUi.tintedButton(this, pal, "还原原图", new View.OnClickListener()
            {
                @Override public void onClick(View v) { startTexRestoreTask(); }
            }));
        }
        rightCol.addView(LauncherUi.settingRow(this, pal, "贴图瘦身原图备份",
            ov.texBackupCount > 0 ? ("已备份 " + ov.texBackupCount + " 张原图（" + LauncherBackend.formatBytes(ov.texBackupBytes) + "）") : "暂无已备份原图（未执行过超大贴图压缩）",
            texActs));

        // 4. Archived Game Versions
        rightCol.addView(LauncherUi.insetDivider(this, pal));
        rightCol.addView(LauncherUi.settingRow(this, pal, "历史游戏版本归档（" + ov.archivedVersions.size() + "）",
            ov.archivedVersions.isEmpty() ? "当前仅保留一个活动版本" : ("包含 " + ov.archivedVersions.get(0).name + (ov.archivedVersions.size() > 1 ? " 等" : "")),
            LauncherUi.neutralButton(this, pal, "查看目录", new View.OnClickListener()
            {
                @Override public void onClick(View v) { jumpToFolderInBrowser(LauncherBackend.versionsDir(LauncherActivity.this)); }
            })));

        // 5. AI Translation Sidecar Files
        rightCol.addView(LauncherUi.insetDivider(this, pal));
        rightCol.addView(LauncherUi.settingRow(this, pal, "启动器 AI 补充汉化文件",
            ov.aiXmlFileCount > 0
                ? ("覆盖 " + ov.aiTranslatedModCount + " 个模组 · 共 " + ov.aiXmlFileCount + " 个 Port17_AI_*.xml 文件")
                : "暂未生成 AI 汉化文件（可在「翻译」页生成）",
            LauncherUi.tintedButton(this, pal, "前往模组管理", new View.OnClickListener()
            {
                @Override public void onClick(View v) { openPage(TAB_MODS, "active"); }
            })));

        // 6. ModsConfig Order Snapshots
        List<LauncherBackend.OrderSnapshotInfo> orderSnaps = LauncherBackend.listOrderSnapshots(this);
        rightCol.addView(LauncherUi.insetDivider(this, pal));
        rightCol.addView(LauncherUi.settingRow(this, pal, "模组排序自动快照（" + orderSnaps.size() + " 份）",
            orderSnaps.isEmpty() ? "每次在「模组管理」保存或智能排序前自动生成快照" : ("最新：" + orderSnaps.get(0).title),
            LauncherUi.tintedButton(this, pal, "回滚管理", new View.OnClickListener()
            {
                @Override public void onClick(View v) { showOrderSnapshotsDialog(); }
            })));
    }

    private View backupMetricCard(String label, String value, String sub, boolean accent, View.OnClickListener onClick)
    {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(LauncherUi.dp(this, 6), LauncherUi.dp(this, 9), LauncherUi.dp(this, 6), LauncherUi.dp(this, 9));
        box.setBackground(LauncherUi.tapBg(this, accent ? pal.accentTint : pal.inputBg, pal.rowPressed, pal.separator, 10f));
        box.setClickable(true);
        box.setFocusable(true);
        box.setOnClickListener(onClick);
        box.addView(LauncherUi.text(this, value, 16f, accent ? pal.accent : pal.label, true));
        TextView lbl = LauncherUi.text(this, label, 11f, pal.secondary, true);
        lbl.setSingleLine(true);
        lbl.setPadding(0, LauncherUi.dp(this, 2), 0, 0);
        box.addView(lbl);
        TextView subTv = LauncherUi.text(this, sub, 9.5f, pal.tertiary, false);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        subTv.setPadding(0, LauncherUi.dp(this, 1), 0, 0);
        box.addView(subTv);
        return box;
    }

    private void addBackupSectionHeader(LinearLayout parent, String title, View rightAction)
    {
        LinearLayout r = LauncherUi.row(this);
        r.setBackground(LauncherUi.roundRect(this, pal.inputBg, 0, 0f));
        r.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 8), LauncherUi.dp(this, 14), LauncherUi.dp(this, 8));
        r.addView(LauncherUi.text(this, title, 12.5f, pal.secondary, true),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (rightAction != null) r.addView(rightAction);
        parent.addView(r);
    }

    // ---- Quick Config & Log Inspector View ----

    private void populateQuickInspectView(LinearLayout rightCol, SimpleDateFormat sdf)
    {
        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setPadding(LauncherUi.dp(this, 16), LauncherUi.dp(this, 12), LauncherUi.dp(this, 16), LauncherUi.dp(this, 10));
        pad.addView(LauncherUi.text(this, "关键配置与日志直达", 16.5f, pal.label, true));
        TextView hint = LauncherUi.text(this, "无需层层翻找目录，一键预览 ModsConfig 排序、启动参数与最新运行日志。", 11.5f, pal.tertiary, false);
        hint.setPadding(0, LauncherUi.dp(this, 4), 0, 0);
        pad.addView(hint);
        rightCol.addView(pad);
        rightCol.addView(LauncherUi.fullDivider(this, pal));

        List<LauncherBackend.QuickFileItem> list = LauncherBackend.listQuickInspectFiles(this);
        for (int i = 0; i < list.size(); i++)
        {
            final LauncherBackend.QuickFileItem q = list.get(i);
            if (i > 0) rightCol.addView(LauncherUi.insetDivider(this, pal));
            boolean exists = q.file != null && q.file.isFile();
            String meta = q.desc + " · " + (exists
                ? (LauncherBackend.formatBytes(q.file.length()) + " · " + sdf.format(new Date(q.file.lastModified())))
                : "尚未生成");

            LinearLayout acts = LauncherUi.row(this);
            if (exists)
            {
                acts.addView(LauncherUi.neutralButton(this, pal, "定位", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        File parent = q.file.getParentFile();
                        if (parent != null) jumpToFolderInBrowser(parent);
                    }
                }));
                acts.addView(LauncherUi.hGap(this, 6));
                acts.addView(LauncherUi.primaryButton(this, pal, "查看", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        String txt = q.tailPreview
                            ? LauncherBackend.readTailPreviewText(q.file, 65536)
                            : LauncherBackend.readPreviewText(q.file, 65536);
                        LauncherUi.showAppleScrollDialog(LauncherActivity.this, q.title, txt,
                            "复制路径", new Runnable()
                            {
                                @Override public void run() { copyToClipboard(q.file.getPath()); toast("已复制路径"); }
                            }, "关闭");
                    }
                }));
            }
            else
            {
                acts.addView(LauncherUi.tag(this, "未生成", pal.inputBg, pal.tertiary));
            }
            rightCol.addView(LauncherUi.settingRow(this, pal, q.title, meta, acts));
        }
    }

    private void jumpToFolderInBrowser(File dir)
    {
        if (dir == null) return;
        dir.mkdirs();
        navigateFilesDir(dir);
    }

    private void applyModInspectCache(List<LauncherBackend.ModInspectItem> list)
    {
        applyModInspectCache(list, null);
    }

    private void applyModInspectCache(List<LauncherBackend.ModInspectItem> list, String knownLiveFp)
    {
        modInspectCache = list;
        restoreSourceDetail();
        lastModDirsFingerprint = (knownLiveFp != null && !knownLiveFp.isEmpty())
            ? knownLiveFp : LauncherBackend.computeModDirsFingerprint(this);
        modFolderNameMap.clear();
        if (list != null)
        {
            for (LauncherBackend.ModInspectItem m : list)
            {
                if (!m.isOfficial && m.folderName != null && m.name != null)
                {
                    modFolderNameMap.put(m.folderName, m.name);
                }
            }
        }
        recomputeModDiag();
        refreshLocalWorkshopDirsAsync();
    }

    private void refreshModIndexAsync(final boolean notifyToast)
    {
        if (indexingMods) return;
        final Context appCtx = getApplicationContext();
        if (notifyToast)
        {
            LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
                "mod_index", "刷新模组索引", "正在扫描本地模组 About.xml 与规则标签…", true, false, false, TAB_MODS,
                new LauncherTaskManager.TaskBody()
                {
                    @Override public void run(LauncherTaskManager.TaskItem item)
                    {
                        indexingMods = true;
                        try
                        {
                            final List<LauncherBackend.ModInspectItem> fresh = LauncherBackend.buildAndCacheModIndex(appCtx);
                            item.complete("已更新并缓存 " + fresh.size() + " 个模组索引", null, null);
                            onBackgroundTaskResult(appCtx, TAB_MODS, new Runnable()
                            {
                                @Override public void run()
                                {
                                    LauncherActivity act = liveActivity();
                                    if (act != null) act.applyModInspectCache(fresh);
                                }
                            }, "已缓存 " + fresh.size() + " 个模组索引");
                        }
                        finally { indexingMods = false; }
                    }
                });
            if (it != null) toast("正在后台刷新模组索引，可在「任务中心」查看进度");
            return;
        }
        indexingMods = true;
        statsWorker.execute(new Runnable()
        {
            @Override public void run()
            {
                try
                {
                    final List<LauncherBackend.ModInspectItem> fresh = LauncherBackend.buildAndCacheModIndex(appCtx);
                    onBackgroundTaskResult(appCtx, -1, new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherActivity act = liveActivity();
                            if (act != null)
                            {
                                act.applyModInspectCache(fresh);
                                if (act.activeTab == TAB_MODS && !act.showModToolsDrawer && act.modsWorkspaceBuilt) act.refreshModWorkspaceInPlace();
                                else if (act.activeTab == TAB_FILES && "browse".equals(act.filesSubView) && act.filesWorkspaceBuilt) act.refreshFilesWorkspaceInPlace();
                                else if (act.activeTab == TAB_FILES || act.activeTab == TAB_MODS) act.renderActiveTab();
                            }
                        }
                    }, null);
                }
                finally { indexingMods = false; }
            }
        });
    }

    private void addLegendItem(LinearLayout parent, int dotColor, String label)
    {
        LinearLayout item = LauncherUi.row(this);
        View dot = new View(this);
        dot.setBackground(LauncherUi.roundRect(this, dotColor, 0, 4f));
        item.addView(dot, new LinearLayout.LayoutParams(LauncherUi.dp(this, 8), LauncherUi.dp(this, 8)));
        item.addView(LauncherUi.hGap(this, 5));
        item.addView(LauncherUi.text(this, label, 11f, pal.secondary, false));
        item.addView(LauncherUi.hGap(this, 12));
        parent.addView(item);
    }

    private boolean canNavigateUp(File cur, File root)
    {
        try
        {
            if (cur == null || root == null) return false;
            String cPath = cur.getCanonicalPath();
            String rPath = root.getCanonicalPath();
            return cPath.length() > rPath.length() && cPath.startsWith(rPath);
        }
        catch (Throwable ignored) { return false; }
    }

    private void refreshStorageAsync(final boolean userTriggered)
    {
        if (scanningStorage) return;
        final Context appCtx = getApplicationContext();
        if (userTriggered)
        {
            LauncherTaskManager.TaskItem it = LauncherTaskManager.startTask(
                "storage_scan", "统计存储体积", "正在遍历本体、模组、存档与缓存目录…", true, false, false, TAB_FILES,
                new LauncherTaskManager.TaskBody()
                {
                    @Override public void run(LauncherTaskManager.TaskItem item)
                    {
                        scanningStorage = true;
                        try
                        {
                            final LauncherBackend.StorageBreakdown fresh = LauncherBackend.scanStorageBreakdown(appCtx);
                            String sum = "总计 " + LauncherBackend.formatBytes(fresh.totalAppBytes) + " · 模组 " + LauncherBackend.formatBytes(fresh.modsBytes);
                            item.complete(sum, null, null);
                            onBackgroundTaskResult(appCtx, TAB_FILES, new Runnable()
                            {
                                @Override public void run()
                                {
                                    LauncherActivity act = liveActivity();
                                    if (act != null) act.storageBreakdown = fresh;
                                }
                            }, "存储统计已更新：" + sum);
                        }
                        finally { scanningStorage = false; }
                    }
                });
            if (it != null)
            {
                toast("正在后台统计磁盘体积，可在「任务中心」查看进度");
                if (activeTab == TAB_FILES) renderActiveTab();
            }
            return;
        }
        scanningStorage = true;
        statsWorker.execute(new Runnable()
        {
            @Override public void run()
            {
                try
                {
                    final LauncherBackend.StorageBreakdown fresh = LauncherBackend.scanStorageBreakdown(appCtx);
                    onBackgroundTaskResult(appCtx, -1, new Runnable()
                    {
                        @Override public void run()
                        {
                            LauncherActivity act = liveActivity();
                            if (act != null)
                            {
                                act.storageBreakdown = fresh;
                                if (act.activeTab == TAB_MODS && !act.showModToolsDrawer && act.modsWorkspaceBuilt) act.refreshModWorkspaceInPlace();
                                else if (act.activeTab == TAB_FILES && "browse".equals(act.filesSubView) && act.filesWorkspaceBuilt) act.refreshFilesWorkspaceInPlace();
                                else if (act.activeTab == TAB_FILES || act.activeTab == TAB_MODS) act.renderActiveTab();
                            }
                        }
                    }, null);
                }
                finally { scanningStorage = false; }
            }
        });
    }

    private void copyToClipboard(String text)
    {
        try
        {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("path", text));
        }
        catch (Throwable ignored) {}
    }

    private View scrollWrap(View child)
    {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setFillViewport(true);
        hsv.addView(child);
        return hsv;
    }

    void toast(String msg)
    {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
