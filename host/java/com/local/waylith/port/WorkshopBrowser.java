package com.local.waylith.port;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.io.*;
import java.net.Proxy;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import com.local.waylith.port.WorkshopCatalog.Entry;
import com.local.waylith.port.WorkshopCatalog.Page;
import com.local.waylith.port.LauncherBackend.WorkshopItemInfo;
import com.local.waylith.port.LauncherBackend.WorkshopStateSnapshot;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static com.local.waylith.port.LauncherUi.*;

final class WorkshopBrowser {
    private static final String[] SORT = {"热门", "订阅最多", "最新发布", "最近更新", "相关性"};
    private static final String[] WINDOW = {"今日", "本周", "本月", "全部时间"};
    private static final String[] TYPE = {"全部分类", "模组", "汉化", "剧本"};
    private static final String[] VERSION = {"全部版本", "1.7", "1.6", "1.5", "1.4"};
    private static final String[] FILTER = {"全部", "未安装", "已安装", "可更新"};
    private final LauncherActivity a;
    private final Palette p;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final Map<String,WorkshopItemInfo> queue = new HashMap<>();
    private final Set<String> selected = new LinkedHashSet<>();
    private final List<Entry> visible = new ArrayList<>();
    private final LinkedHashMap<String,Entry> results = new LinkedHashMap<>();
    private final Cards cards = new Cards();
    final LinearLayout root;
    private final LinearLayout filters;
    private final LinearLayout modBar, targetButtons;
    private final HorizontalScrollView targetScroll;
    private final EditText search;
    private final GridView grid;
    private final TextView message, next, batch, moreAction, submit, placeholder;
    private String failure = "";
    private final Discovery discovery;

    // Retain the discovery list when switching tabs or rebuilding the layout after rotation.
    static final class Discovery {
        String query = "";
        String subscriber = "";
        final Set<String> subscribed = new HashSet<>();
        int sort, window = 1, type, version, page, scroll;
        boolean more;
        final LinkedHashMap<String,Entry> items = new LinkedHashMap<>();
        final ArrayDeque<Entry> loginPath = new ArrayDeque<>();
        List<ModWorkshop.Target> targets = Collections.emptyList();
        boolean pending, dependencies;
        String bindingPath;
        int targetIndex;

        void beginModSearch(List<ModWorkshop.Target> searches, boolean missing) {
            targets = searches;
            dependencies = missing;
            targetIndex = 0;
            pending = true;
        }

        void clearModSearch() {
            bindingPath = null;
            targets = Collections.emptyList();
            pending = false;
        }
    }
    private final HorizontalScrollView filterScroll;
    private final boolean shortHeight;
    private String mode = "", query = "", account = "", status = "";
    private int sort, window = 1, type, version, filter, page, generation, unavailable;
    private boolean more, online, busy, closed;
    private Future<?> request;
    private Dialog detail;
    private final Runnable delayedSearch = () -> runSearch();

    WorkshopBrowser(LauncherActivity activity, Palette palette, boolean compact, Discovery state) {
        discovery = state;
        a = activity;
        p = palette;
        shortHeight = compact;
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = row(a);
        search = input(a, p, "搜索模组、工坊 ID 或链接", "", false);
        search.setTextSize(13);
        search.setPadding(d(12),d(6),d(8),d(6));
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setFilters(new android.text.InputFilter[] { new android.text.InputFilter.LengthFilter(250) });
        search.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                submit(); return true;
            }
            return false;
        });
        row.addView(search, new LinearLayout.LayoutParams(0,d(38),1));
        row.addView(hGap(a, 6));
        submit = pill("搜索", v -> submit());
        row.addView(submit);
        row.addView(hGap(a, 5));
        row.addView(pill("刷新", v -> { if ("discover".equals(mode)) submit(); else reload(); }));
        root.addView(row);
        modBar = row(a);
        modBar.setVisibility(View.GONE);
        modBar.setPadding(0,d(4),0,0);
        modBar.addView(pill("‹ 模组", v -> a.returnFromModSearch()));
        modBar.addView(hGap(a, 6));
        targetScroll = new HorizontalScrollView(a);
        targetScroll.setHorizontalScrollBarEnabled(false);
        targetButtons = row(a);
        targetScroll.addView(targetButtons);
        modBar.addView(targetScroll, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        root.addView(modBar);
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {}
            public void afterTextChanged(android.text.Editable s) {
                ui.removeCallbacks(delayedSearch);
                if (closed) return;
                ui.postDelayed(delayedSearch, "discover".equals(mode) ? 480 : 100);
            }
        });
        filters = row(a);
        filterScroll = new HorizontalScrollView(a);
        filterScroll.setHorizontalScrollBarEnabled(false);
        filterScroll.addView(filters);
        if (shortHeight && a.getResources().getConfiguration().screenWidthDp >= 620) {
            row.addView(hGap(a,7));
            row.addView(filterScroll,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1.3f));
        } else root.addView(filterScroll);
        grid = new GridView(a);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(d(shortHeight ? 285 : 155));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(d(9));
        grid.setVerticalSpacing(d(10));
        grid.setClipToPadding(false);
        grid.setPadding(0,d(2),0,d(6));
        grid.setAdapter(cards);
        FrameLayout center = new FrameLayout(a);
        center.addView(grid,new FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT));
        placeholder = text(a,"",14,p.secondary,false);
        placeholder.setLineSpacing(d(5),1);
        placeholder.setGravity(Gravity.CENTER);
        placeholder.setPadding(d(18),0,d(18),0);
        placeholder.setOnClickListener(v -> {
            if (privatePage() && !online) a.showWsPane("account");
            else if (!busy) reload();
        });
        center.addView(placeholder,new FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT));
        root.addView(center,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        LinearLayout bottom = row(a);
        bottom.setPadding(0,d(3),0,0);
        message = text(a,"",11.5f,p.secondary,false);
        message.setMaxLines(2);
        message.setEllipsize(TextUtils.TruncateAt.END);
        message.setOnClickListener(v -> { if (!online && privatePage()) a.showWsPane("account"); else if (!busy) reload(); });
        bottom.addView(message, new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
        moreAction = pill("全选", v -> selectVisible());
        bottom.addView(moreAction);
        bottom.addView(hGap(a, 5));
        batch = pill("加入下载", v -> batch());
        bottom.addView(batch);
        next = pill("加载更多", v -> load(page + 1));
        bottom.addView(next);
        root.addView(bottom);
    }

    private int d(float n) { return dp(a,n); }

    private TextView pill(String label, View.OnClickListener action) {
        TextView v = tintedButton(a,p,label,action);
        v.setTextSize(12);
        v.setSingleLine(true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(d(11), d(shortHeight ? 5 : 8), d(11), d(shortHeight ? 5 : 8));
        return v;
    }

    private void saveDiscovery() {
        if (!"discover".equals(mode)) return;
        discovery.query = query;
        discovery.sort = sort;
        discovery.window = window;
        discovery.type = type;
        discovery.version = version;
        discovery.page = page;
        discovery.more = more;
        discovery.scroll = grid.getFirstVisiblePosition();
        discovery.items.clear();
        discovery.items.putAll(results);
    }

    void close() {
        saveDiscovery();
        closed = true;
        generation++;
        ui.removeCallbacksAndMessages(null);
        io.shutdownNow();
        if (detail != null) detail.dismiss();
    }

    private boolean privatePage() { return "subscriptions".equals(mode) || "updates".equals(mode); }

    void show(String pane, WorkshopStateSnapshot snap, boolean loggedIn) {
        boolean shown = "discover".equals(pane) || "subscriptions".equals(pane) || "updates".equals(pane);
        root.setVisibility(shown ? View.VISIBLE : View.GONE);
        String user = loggedIn ? snap.account : "";
        if (!discovery.subscriber.equals(user)) {
            discovery.subscriber=user;
            discovery.subscribed.clear();
        }
        boolean changed = online != loggedIn || !account.equals(user);
        online = loggedIn;
        account = user;
        String old = status;
        queue.clear();
        StringBuilder pieces = new StringBuilder();
        if (loggedIn) for (WorkshopItemInfo i : snap.items) {
            queue.put(i.id,i);
            pieces.append(i.id).append(i.state);
        }
        status = pieces.toString();
        if (changed && detail != null) detail.dismiss();
        if (!shown) {
            if (changed && privatePage()) { results.clear(); visible.clear(); mode = ""; generation++; }
            return;
        }
        boolean fromMods = discovery.pending && "discover".equals(pane);
        modBar.setVisibility("discover".equals(pane) && !discovery.targets.isEmpty() ? View.VISIBLE : View.GONE);
        if (fromMods || !mode.equals(pane)) {
            if (!fromMods) saveDiscovery();
            mode = pane;
            if (fromMods) {
                discovery.pending = false;
                discovery.query = discovery.targets.get(0).query();
                discovery.sort = 4;
                discovery.window = 1;
                discovery.type = discovery.version = discovery.page = discovery.scroll = 0;
                discovery.items.clear();
                filterScroll.scrollTo(0,0);
            }
            query = privatePage() ? "" : discovery.query;
            search.setText(query);
            query = search.getText().toString();
            ui.removeCallbacks(delayedSearch);
            search.setHint(privatePage() ? "筛选名称、标签或 ID" : "搜索模组、工坊 ID 或链接");
            submit.setText(privatePage() ? "筛选" : "搜索");
            filter = 0;
            if (!privatePage()) {
                buildModBar();
                sort = discovery.sort; type = discovery.type; version = discovery.version; window = discovery.window;
                if (discovery.page > 0) {
                    generation++;
                    if (request != null) request.cancel(true);
                    busy = false; failure = ""; unavailable = 0;
                    selected.clear(); results.clear();
                    results.putAll(discovery.items);
                    page = discovery.page;
                    more = discovery.more;
                    controls(); applyFilter(); grid.setSelection(discovery.scroll);
                    return;
                }
            }
            reload();
        } else if (changed && privatePage()) reload();
        else if (!status.equals(old) || changed) applyFilter();
    }

    void installedChanged() { if (!closed) applyFilter(); }

    boolean clearSelection(String pane) {
        if (!mode.equals(pane) || selected.isEmpty()) return false;
        selected.clear();
        applyFilter();
        return true;
    }

    void restoreDetail(String id) {
        ArrayDeque<Entry> path = discovery.loginPath;
        if (!path.isEmpty() && id.equals(path.peekLast().id)) {
            Entry item = path.removeLast();
            open(item, new ArrayDeque<>(path), false);
            path.clear();
            return;
        }
        Entry entry = results.get(id);
        if (entry != null) open(entry);
    }

    private void buildModBar() {
        targetButtons.removeAllViews();
        if (discovery.targets.isEmpty()) return;
        if (discovery.dependencies) {
            targetButtons.addView(text(a, "缺失前置 " + discovery.targets.size(), 12, p.secondary, true));
            targetButtons.addView(hGap(a,6));
        }
        for (int i = 0; i < discovery.targets.size(); i++) {
            final int index = i;
            ModWorkshop.Target t = discovery.targets.get(i);
            TextView button = pill(t.label(), v -> {
                discovery.targetIndex = index;
                sort = 4;
                type = version = 0;
                search.setText(t.query());
                submit();
                highlightTarget();
            });
            button.setMaxWidth(d(225));
            button.setEllipsize(TextUtils.TruncateAt.END);
            button.setTag(index);
            targetButtons.addView(button);
            targetButtons.addView(hGap(a,6));
        }
        highlightTarget();
    }

    private void highlightTarget() {
        for (int i = 0; i < targetButtons.getChildCount(); i++) {
            View child = targetButtons.getChildAt(i);
            if (!(child.getTag() instanceof Integer)) continue;
            boolean selected = (Integer)child.getTag() == discovery.targetIndex
                && discovery.targets.get(discovery.targetIndex).query().equals(query);
            ((TextView)child).setTextColor(selected ? p.primaryInk : p.accent);
            child.setBackground(roundRect(a, selected ? p.primaryBg : p.accentTint, 0, 12));
            if (selected) targetScroll.post(() -> targetScroll.scrollTo(
                discovery.targetIndex == 0 ? 0 : child.getLeft() - d(6), 0));
        }
    }

    private void submit() {
        ui.removeCallbacks(delayedSearch);
        InputMethodManager keyboard = (InputMethodManager)a.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(search.getWindowToken(),0);
        search.clearFocus();
        if (search.getText().toString().trim().equals(query) && !privatePage()) reload();
        else runSearch();
    }

    private void runSearch() {
        String q = search.getText().toString().trim();
        if (query.equals(q) || closed) return;
        query = q;
        if (privatePage()) { applyFilter(); return; }
        if (!discovery.targets.isEmpty()) highlightTarget();
        sort = q.isEmpty() ? 0 : 4;
        reload();
    }

    private void picker(String title, String[] choices, int index, java.util.function.IntConsumer onPick) {
        TextView v = pill(choices[index] + " ▾", button ->
            showAppleChoiceListDialog(a,title,"",Arrays.asList(choices),index,i -> { if (index != i) onPick.accept(i); }));
        v.setTextColor(index == 0 ? p.secondary : p.accent);
        v.setBackground(roundRect(a, index == 0 ? p.inputBg : p.accentTint,0,10));
        filters.addView(v);
        filters.addView(hGap(a,6));
    }

    private void controls() {
        filters.removeAllViews();
        filterScroll.setVisibility("updates".equals(mode) && online ? View.GONE : View.VISIBLE);
        filters.setPadding(0,d(shortHeight ? 3 : 7),0,d(shortHeight ? 4 : 8));
        if (privatePage()) {
            if ("subscriptions".equals(mode) && online) picker("订阅状态",FILTER,filter,i -> {filter = i; controls(); applyFilter();});
            if (!online) filters.addView(pill("登录 Steam", v -> a.showWsPane("account")));
        } else {
            picker("排序", query.isEmpty() ? Arrays.copyOf(SORT,4) : SORT,sort,i -> {sort = i; reload();});
            if (sort == 0) picker("热门时间",WINDOW,window,i -> {window = i; reload();});
            picker("游戏版本",VERSION,version,i -> {version = i; reload();});
            picker("条目类型",TYPE,type,i -> {type = i; reload();});
        }
    }

    private void reload() {
        generation++;
        if (request != null) request.cancel(true);
        busy = false;
        page = 0;
        more = false;
        unavailable = 0;
        failure = "";
        selected.clear();
        results.clear();
        controls();
        applyFilter();
        if (privatePage() && !online) return;
        load(1);
    }

    private void load(final int number) {
        if (busy || closed) return;
        busy = true;
        failure = "";
        message.setText("updates".equals(mode) ? "正在比对本地版本…" : "正在读取 Steam…");
        actions();
        final int token = generation, order = sort, days = WorkshopCatalog.DAYS[window];
        final String[] tags = {WorkshopCatalog.VERSIONS[version],WorkshopCatalog.TAGS[type]};
        final String text = query, scope = mode, proxy = a.getEffectiveWorkshopProxy();
        final String id = "discover".equals(scope) ? WorkshopCatalog.itemId(text) : "";
        final boolean logged = online;
        request = io.submit(() -> {
            try {
                Page result = fetch(scope,id,text,order,days,number,tags,proxy,logged);
                ui.post(() -> {
                    if (closed || token != generation) return;
                    busy = false;
                    for (Entry e : result.items) results.put(e.id,e);
                    if ("subscriptions".equals(scope)) {
                        discovery.subscribed.clear();
                        discovery.subscribed.addAll(results.keySet());
                    }
                    more = result.more && number < 1000;
                    page = number;
                    unavailable = result.unavailable;
                    applyFilter();
                    if (number == 1) grid.setSelection(0);
                });
            } catch (Exception ex) {
                ui.post(() -> {
                    if (closed || token != generation) return;
                    busy = false;
                    actions();
                    failure = reason(ex);
                    applyFilter();
                });
            }
        });
    }

    private static String reason(Exception e) {
        if (e instanceof java.net.SocketTimeoutException) return "连接超时";
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException) return "无法连接 Steam";
        if (e instanceof JSONException) return "没有识别到工坊数据";
        String s = e.getMessage();
        return s == null || s.length() > 90 || s.contains("://") ? "请检查网络与代理" : s;
    }

    private Page fetch(String scope,String id,String text,int sort,int days,int number,String[] tags,
                       String proxy,boolean logged) throws Exception {
        boolean restricted = !"discover".equals(scope) && !"detail".equals(scope);
        if (logged && (restricted || !id.isEmpty() || sort == 4 || (sort == 0 && days > 0))) {
            try {
                JSONObject cmd = new JSONObject().put("scope",id.isEmpty() ? scope : "detail").put("id",id)
                    .put("query",text).put("sort",sort == 4 ? 12 : 3).put("days",Math.max(0,days)).put("page",number);
                JSONArray valid = new JSONArray();
                for (String tag : tags) if (!tag.isEmpty()) valid.put(tag);
                cmd.put("tags",valid);
                return host(cmd,restricted ? 65000 : 8500);
            } catch (InterruptedException interrupted) { throw interrupted; }
            catch (Exception error) { if (restricted) throw error; }
        }
        if (restricted) throw new IOException("请登录 Steam");
        Proxy route = LauncherBackend.buildJavaProxy(proxy);
        if (!id.isEmpty()) return WorkshopCatalog.publicItem(id,route);
        return WorkshopCatalog.publicPage(WorkshopCatalog.browseUrl(text,sort,days,number,tags),route);
    }

    private Page host(JSONObject command, int timeout) throws Exception {
        String key = UUID.randomUUID().toString().replace("-","");
        File result = new File(LauncherBackend.workshopIpcDir(a),"browse_" + key + ".json");
        if (!LauncherBackend.sendWorkshopCommand(a,command.put("cmd","query_files").put("req",key)))
            throw new IOException("无法提交查询");
        long deadline = SystemClock.elapsedRealtime() + timeout;
        try {
            while (!result.isFile()) {
                if (SystemClock.elapsedRealtime() >= deadline) throw new IOException("查询超时");
                Thread.sleep(100);
            }
            if (result.length() > 16L*1024*1024) throw new IOException("返回记录过多");
            return WorkshopCatalog.parseHost(LauncherBackend.readUtf8(result));
        } finally { result.delete(); }
    }

    private String state(Entry e) {
        WorkshopItemInfo it = queue.get(e.id);
        if (it != null && ("Queued".equals(it.state) || "Downloading".equals(it.state) || "Installing".equals(it.state) ||
            "Done".equals(it.state) || "Failed".equals(it.state))) return it.state;
        if ("Outdated".equals(e.state) || (it != null && "Outdated".equals(it.state))) return "Outdated";
        if (!e.state.isEmpty()) return e.state;
        if (a.wsInstalled(e.id)) return "Installed";
        return it == null ? "" : it.state;
    }

    private boolean canAdd(Entry e) {
        String s = state(e);
        return s.isEmpty() || "Failed".equals(s) || "Outdated".equals(s) || "Unknown".equals(s);
    }

    private void applyFilter() {
        visible.clear();
        for (Entry e : results.values()) {
            String state = state(e);
            if ("updates".equals(mode) && ("Done".equals(state) || "Installed".equals(state))) continue;
            if (privatePage() && !query.isEmpty() && !(e.title + " " + e.id + " " + e.tags).toLowerCase(Locale.ROOT)
                .contains(query.toLowerCase(Locale.ROOT))) continue;
            if ("subscriptions".equals(mode)) {
                boolean installed = "Installed".equals(state) || "Done".equals(state) || "Untracked".equals(state) || "Outdated".equals(state);
                if ((filter == 1 && installed) || (filter == 2 && !installed) || (filter == 3 && !"Outdated".equals(state))) continue;
            }
            visible.add(e);
        }
        selected.removeIf(id -> !results.containsKey(id) || !canAdd(results.get(id)) || !visible.contains(results.get(id)));
        if (!busy) message.setText(visible.isEmpty() ? (privatePage() && !online ? "请先登录 Steam" :
            "updates".equals(mode) && query.isEmpty() ? "暂无可更新项目" : "没有匹配的条目") :
            visible.size() + " 项" + (selected.isEmpty() ? "" : " · 选中 " + selected.size()));
        if (!failure.isEmpty()) message.setText("读取失败，点此重试");
        if (unavailable > 0) message.append(" · " + unavailable + " 项未能检查");
        actions();
        cards.notifyDataSetChanged();
    }

    private void actions() {
        placeholder.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
        message.setVisibility(visible.isEmpty() ? View.GONE : View.VISIBLE);
        if (busy) placeholder.setText("正在读取 Steam 工坊…");
        else if (!failure.isEmpty()) placeholder.setText(failure + "\n请在「账号」中检查网络和代理\n点此重试");
        else if (!online && privatePage()) placeholder.setText("登录 Steam 后可查看" +
            ("updates".equals(mode) ? "模组更新" : "我的订阅") + "\n点此前往账号");
        else placeholder.setText(message.getText());
        next.setVisibility(more && !busy ? View.VISIBLE : View.GONE);
        boolean updates = "updates".equals(mode);
        boolean canSelect = !visible.isEmpty() && (privatePage() || !selected.isEmpty());
        moreAction.setVisibility(canSelect ? View.VISIBLE : View.GONE);
        moreAction.setText(selected.isEmpty() ? "全选" : "清除");
        batch.setVisibility((updates && !visible.isEmpty()) || !selected.isEmpty() ? View.VISIBLE : View.GONE);
        batch.setText(updates ? (selected.isEmpty() ? "全部更新" : "更新已选") : "加入队列");
    }

    private void selectVisible() {
        if (selected.isEmpty()) {
            for (Entry entry : visible) if (canAdd(entry)) selected.add(entry.id);
        } else selected.clear();
        applyFilter();
    }

    private void batch() {
        boolean updates = "updates".equals(mode);
        List<String> ids = new ArrayList<>();
        for (Entry e : visible) if ((selected.isEmpty() || selected.contains(e.id)) && canAdd(e)) ids.add(e.id);
        if (ids.isEmpty()) return;
        Runnable action = () -> { if (enqueue(ids,updates)) { selected.clear(); applyFilter(); a.showWsPane("queue"); } };
        if (updates) showAppleDialog(a,"更新 " + ids.size() + " 个模组","将下载所选版本及缺失前置，替换前保留历史版本。",null,
            "开始更新",false,action,"取消",null);
        else action.run();
    }

    private boolean enqueue(Collection<String> ids, boolean now) {
        if (!online) { a.showWsPane("account"); a.toast("登录后可回到发现页继续下载"); return false; }
        try {
            JSONObject cmd = new JSONObject().put("cmd","enqueue").put("text",TextUtils.join(" ",ids)).put("start",now);
            if (LauncherBackend.sendWorkshopCommand(a,cmd)) {
                a.toast(now ? "已提交下载，正在检查前置" : "已提交到下载队列");
                return true;
            }
        } catch (JSONException ignored) {}
        a.toast("提交失败，请重试");
        return false;
    }

    private WorkshopItemInfo asItem(Entry e) {
        WorkshopItemInfo item = new WorkshopItemInfo();
        item.id = e.id;
        item.title = e.title;
        item.previewUrl = e.preview;
        item.tags = e.tags;
        item.state = state(e);
        item.sizeBytes = e.bytes;
        item.updatedSec = e.updated;
        item.subscriptions = e.subscribers;
        item.summary = e.description;
        return item;
    }

    private final class Cards extends BaseAdapter {
        public int getCount() { return visible.size(); }
        public Object getItem(int i) { return visible.get(i); }
        public long getItemId(int i) { return i; }

        public View getView(int pos,View recycled,ViewGroup parent) {
            Card card = recycled == null ? new Card() : (Card)recycled;
            card.bind(visible.get(pos));
            return card;
        }
    }

    private final class Card extends LinearLayout {
        final TextView title, info, fallback, action, select;
        final ImageView cover;
        Card() {
            super(a);
            setOrientation(shortHeight ? HORIZONTAL : VERTICAL);
            setClipToOutline(true);
            FrameLayout box = new FrameLayout(a);
            box.setBackgroundColor(p.inputBg);
            fallback = text(a,"",20,p.tertiary,true);
            fallback.setGravity(Gravity.CENTER);
            box.addView(fallback,new FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT));
            cover = new ImageView(a);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            box.addView(cover,new FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT));
            select = text(a,"",16,0xffffffff,true);
            select.setGravity(Gravity.CENTER);
            box.addView(select,new FrameLayout.LayoutParams(d(36),d(36),Gravity.TOP|Gravity.END));
            LinearLayout labels = new LinearLayout(a);
            labels.setOrientation(VERTICAL);
            if (shortHeight) {
                addView(box,new LinearLayout.LayoutParams(d(110),d(100)));
                addView(labels,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
            } else {
                addView(box,new LinearLayout.LayoutParams(MATCH_PARENT,d(102)));
                addView(labels,new LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT));
            }
            title = text(a,"",13,p.label,true);
            title.setLines(shortHeight ? 1 : 2);
            if (shortHeight) title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(d(10),d(7),d(10),0);
            labels.addView(title);
            info = text(a,"",11,p.secondary,false);
            info.setSingleLine(true);
            info.setEllipsize(TextUtils.TruncateAt.END);
            info.setPadding(d(10),d(3),d(9),d(6));
            labels.addView(info);
            action = pill("",null);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT);
            lp.setMargins(d(8),0,d(8),d(8));
            labels.addView(action,lp);
        }

        void bind(Entry e) {
            boolean chosen = selected.contains(e.id);
            setBackground(roundRect(a,p.card,chosen ? p.accent : p.cardBorder,14));
            title.setText(e.title);
            fallback.setText(e.collection ? "合集" : "RW");
            a.bindWorkshopThumbnail(cover,fallback,asItem(e),false);
            String prefix = (discovery.subscribed.contains(e.id) && "discover".equals(mode) ? "已订阅  ·  " : "") +
                (Arrays.asList(e.tags.split(",")).contains("1.7") ? "1.7  ·  " : "");
            String size = e.bytes > 0 ? formatBytes(e.bytes) : LauncherBackend.formatUnixYearMonth(e.updated);
            String count = e.subscribers > 0 ? LauncherBackend.formatCompactCount(e.subscribers) + " 订阅" : e.author;
            info.setText(prefix + size + (count.isEmpty() ? "" : "  ·  " + count));
            select.setVisibility(canAdd(e) ? VISIBLE : GONE);
            select.setText(chosen ? "✓" : "＋");
            select.setContentDescription((chosen ? "取消选择 " : "选择 ") + e.title);
            select.setBackground(roundRect(a,chosen ? p.accent : 0x990c1522,0,10));
            select.setOnClickListener(v -> { if (!selected.add(e.id)) selected.remove(e.id); applyFilter(); });
            String state = state(e);
            boolean add = canAdd(e);
            action.setText(add && !online && !e.collection ? "登录下载" : add ? ("Outdated".equals(state) ? "更新" : e.collection ? "查看合集" :
                "Unknown".equals(state) ? "已在队列" : "Failed".equals(state) ? "重试" : "下载") :
                "Done".equals(state) || "Installed".equals(state) ? "已安装" :
                "Untracked".equals(state) ? "本地版本" : "查看下载");
            action.setTextColor(add ? p.accent : p.secondary);
            action.setBackground(roundRect(a,add ? p.accentTint : p.inputBg,0,9));
            action.setOnClickListener(v -> {
                if ("Unknown".equals(state) || "Queued".equals(state) || "Downloading".equals(state) || "Installing".equals(state))
                    a.showWsPane("queue");
                else if (e.collection || !add) open(e);
                else enqueue(Collections.singleton(e.id),true);
            });
            setOnClickListener(v -> open(e));
        }
    }

    private String formatBytes(long bytes) { return LauncherBackend.formatBytes(bytes); }

    private void open(Entry item) {
        open(item, new ArrayDeque<>(), false);
    }

    private void open(Entry item, ArrayDeque<Entry> parents, boolean loaded) {
        if (closed || a.isFinishing()) return;
        if (detail != null) detail.dismiss();
        final Dialog dlg = new Dialog(a);
        detail = dlg;
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.getWindow().setBackgroundDrawable(new ColorDrawable(0));
        LinearLayout sheet = new LinearLayout(a);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(roundRect(a,p.card,p.cardBorder,18));
        ScrollView scroll = new ScrollView(a);
        LinearLayout body = new LinearLayout(a);
        body.setPadding(d(16),d(14),d(16),d(9));
        body.setOrientation(LinearLayout.VERTICAL);
        FrameLayout hero = new FrameLayout(a);
        hero.setBackground(roundRect(a,p.inputBg,0,12));
        hero.setClipToOutline(true);
        TextView fallback = text(a,"RimWorld",18,p.secondary,true);
        fallback.setGravity(Gravity.CENTER);
        ImageView cover = new ImageView(a);
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        hero.addView(fallback,new FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT));
        hero.addView(cover,new FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT));
        a.bindWorkshopThumbnail(cover,fallback,asItem(item),true);
        body.addView(hero,new LinearLayout.LayoutParams(MATCH_PARENT,d(shortHeight ? 118 : 195)));
        body.addView(vGap(a,12));
        body.addView(text(a,item.title,18,p.label,true));
        TextView metadata = text(a,(discovery.subscribed.contains(item.id) ? "已订阅  ·  " : "")+
            (item.author.isEmpty() ? "" : item.author + "  ·  ") + "ID " + item.id +
            (item.bytes > 0 ? "  ·  " + formatBytes(item.bytes) : "") +
            (item.updated > 0 ? "  ·  " + LauncherBackend.formatUnixYearMonth(item.updated) : "") +
            (item.subscribers > 0 ? "  ·  " + LauncherBackend.formatCompactCount(item.subscribers) + " 订阅" : ""),12,p.secondary,false);
        metadata.setPadding(0,d(7),0,d(7));
        body.addView(metadata);
        body.addView(text(a,item.tags.replace(",","   "),12,p.accent,true));
        TextView dependencies = text(a,"正在读取详情…",13,p.secondary,false);
        dependencies.setPadding(0,d(10),0,d(10));
        body.addView(dependencies);
        LinearLayout links = new LinearLayout(a);
        links.setOrientation(LinearLayout.VERTICAL);
        body.addView(links);
        TextView desc = text(a,item.description,13,p.label,false);
        desc.setLineSpacing(d(3),1f);
        desc.setTextIsSelectable(true);
        body.addView(desc);
        scroll.addView(body);
        sheet.addView(scroll,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        sheet.addView(fullDivider(a,p));
        LinearLayout buttons = row(a);
        buttons.setPadding(d(10),d(10),d(10),d(10));
        String localPath=discovery.bindingPath;
        if (localPath!=null && "discover".equals(mode) && !item.collection && parents.isEmpty()) {
            buttons.addView(pill("绑定更新来源",v->a.chooseWorkshopItem(localPath,item.id,item.title,dlg)));
            buttons.addView(hGap(a,5));
        }
        if (online && canAdd(item)) {
            buttons.addView(pill(item.collection ? "加入合集内容" : "加入队列",v -> {
                if (enqueue(Collections.singleton(item.id),false)) dlg.dismiss();
            }));
            buttons.addView(hGap(a,5));
            if (!item.collection) {
                buttons.addView(pill("下载含前置",v -> {
                    if (enqueue(Collections.singleton(item.id),true)) dlg.dismiss();
                }));
                buttons.addView(hGap(a,5));
            }
        } else if (!online) {
            buttons.addView(pill("登录下载",v -> {
                discovery.loginPath.clear();
                discovery.loginPath.addAll(parents);
                discovery.loginPath.addLast(item);
                dlg.dismiss();
                a.loginFromDetail(item.id);
            }));
            buttons.addView(hGap(a,5));
        }
        buttons.addView(pill("Steam 原页",v -> {
            try { a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://steamcommunity.com/sharedfiles/filedetails/?id=" + item.id))); }
            catch (android.content.ActivityNotFoundException e) { a.toast("没有可打开网页的应用"); }
        }));
        buttons.addView(hGap(a,5));
        buttons.addView(pill(parents.isEmpty() ? "关闭" : "‹ 返回",v -> dlg.cancel()));
        if (!parents.isEmpty()) dlg.setOnCancelListener(ignored -> {
            if (!closed && !a.isFinishing()) open(parents.removeLast(), parents, true);
        });
        HorizontalScrollView bar = new HorizontalScrollView(a);
        bar.addView(buttons);
        sheet.addView(bar);
        dlg.setContentView(sheet);
        dlg.show();
        dlg.getWindow().setLayout(dialogWidthPx(a,580),Math.round(a.getResources().getDisplayMetrics().heightPixels * 0.84f));
        final boolean logged = online;
        final String proxy = a.getEffectiveWorkshopProxy();
        Future<?> loading = io.submit(() -> {
            try {
                Entry e = loaded ? item : fetch("detail",item.id,"",0,7,1,new String[0],proxy,logged).items.get(0);
                ui.post(() -> {
                    if (closed || detail != dlg || !dlg.isShowing()) return;
                    if (!e.description.isEmpty()) desc.setText(e.description);
                    dependencies.setText(e.children.isEmpty() ? (logged ? "下载时将再次检查工坊前置" : "登录后可检查工坊前置") :
                        (e.collection ? "合集内容" : "所需前置") + " · " + e.children.size());
                    for (String id : e.children.subList(0,Math.min(e.children.size(),30))) {
                        Entry local = results.get(id);
                        String name = local == null ? "工坊条目 " + id : local.title;
                        TextView link = pill(name + (a.wsInstalled(id) ? " · 已安装" : "") + "  ›",v -> {
                            // Keep the search and scroll position intact while drilling into dependencies.
                            ArrayDeque<Entry> path = new ArrayDeque<>(parents);
                            if (path.size() >= 32) path.removeFirst();
                            path.addLast(e);
                            if (local != null) { open(local, path, false); return; }
                            v.setEnabled(false);
                            io.submit(() -> {
                                try {
                                    Entry child = fetch("detail",id,"",0,7,1,new String[0],proxy,logged).items.get(0);
                                    ui.post(() -> {
                                        if (!closed && detail == dlg && dlg.isShowing()) open(child, path, true);
                                    });
                                } catch (Exception ex) {
                                    ui.post(() -> {
                                        if (closed || detail != dlg || !dlg.isShowing()) return;
                                        v.setEnabled(true);
                                        a.toast("读取工坊条目失败，请重试");
                                    });
                                }
                            });
                        });
                        links.addView(link);
                        links.addView(vGap(a,5));
                    }
                    if (e.children.size() > 30) links.addView(text(a,"仅展示前 30 项，加入队列后可查看全部。",12,p.secondary,false));
                });
            } catch (Exception ex) {
                ui.post(() -> { if (!closed && dlg.isShowing()) dependencies.setText("详情暂不可用，可打开 Steam 原页"); });
            }
        });
        dlg.setOnDismissListener(ignored -> { loading.cancel(true); if (detail == dlg) detail = null; });
    }
}
