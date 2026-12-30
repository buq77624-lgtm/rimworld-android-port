package com.local.waylith.port;

import android.app.Activity;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;
import com.local.waylith.port.ModSources.Entry;
import static com.local.waylith.port.LauncherUi.*;
import static android.view.ViewGroup.LayoutParams.*;

public final class ModSourceActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final List<Entry> visible=new ArrayList<>();
    private final List<Entry> updatable=new ArrayList<>();
    private final Cards cards=new Cards();
    private volatile SourceNetwork task;
    private SourceLibrary library;
    private Palette p;
    private LinearLayout root, body, filters, header, controls;
    private HorizontalScrollView bar;
    private ScrollView welcome;
    private TextView status, cancel, current, empty, bulk;
    private EditText search;
    private ListView list;
    private int filter;
    private boolean only17, changed;
    private String category="";
    private final List<ModWorkshop.Target> targets=new ArrayList<>();
    private int targetIndex;
    private String folder, bindingPkg, preferredEntry;
    private HorizontalScrollView targetBar;
    private LinearLayout chips;
    private boolean initialSearch=true;
    private String autoQuery="";

    private void targets() {
        Intent intent=getIntent();
        ArrayList<String> ids=intent.getStringArrayListExtra("packages");
        ArrayList<String> names=intent.getStringArrayListExtra("labels");
        if (ids==null || names==null || ids.size()!=names.size() || ids.isEmpty()) return;
        for (int i=0;i<ids.size();i++) targets.add(new ModWorkshop.Target(ids.get(i),names.get(i),""));
        folder=intent.getStringExtra("folder");
        preferredEntry=intent.getStringExtra("entry");
        bindingPkg=targets.get(0).pkg;
        targetBar=new HorizontalScrollView(this);
        targetBar.setHorizontalScrollBarEnabled(false);
        chips=row(this);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        targetBar.addView(chips);
        body.addView(targetBar);
    }

    private void selectTarget(int index) {
        if (targets.isEmpty()) return;
        targetIndex=index;
        ModWorkshop.Target t=targets.get(index);
        chips.removeAllViews();
        chips.addView(text(this, getIntent().getBooleanExtra("missing",false) ? "缺失前置 "+targets.size() :
            folder!=null ? "本地模组" : "模组搜索",12,p.secondary,true));
        for (int i=0;i<targets.size();i++) {
            int n=i;
            ModWorkshop.Target entry=targets.get(i);
            chips.addView(hGap(this,6));
            TextView chip=button(entry.label(),v->selectTarget(n));
            chip.setMaxWidth(d(185));
            chip.setEllipsize(TextUtils.TruncateAt.END);
            if (n==index) {
                chip.setBackground(roundRect(this,p.accent,0,18));
                chip.setTextColor(0xffffffff);
            }
            chips.addView(chip);
        }
        category=""; filter=0; only17=false;
        drawFilters();
        String query=t.label();
        for (Entry e:library.source.entries.values())
            if (!t.pkg.isEmpty() && t.pkg.equals(e.modId)) { query=t.pkg; break; }
        if (preferredEntry!=null && library.source.entries.containsKey(preferredEntry) &&
            library.active.equals(getIntent().getStringExtra("catalog"))) query=preferredEntry;
        autoQuery=query.toLowerCase(Locale.ROOT);
        search.setText(query);
        search.setSelection(search.length());
        list.setSelection(0);
    }
    private static final String[] MODES={"全部状态","已安装","可更新","未安装"};
    private int d(int n) { return dp(this,n); }
    private LinearLayout col() {
        LinearLayout v=new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }
    private TextView button(String s,View.OnClickListener onClick) {
        TextView v=tintedButton(this,p,s,onClick);
        v.setTextSize(13);
        v.setPadding(d(12),d(9),d(12),d(9));
        v.setSingleLine(true);
        return v;
    }
    private void weight(LinearLayout parent,View child) {
        parent.addView(child,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
    }
    private void action(LinearLayout line,String s,View.OnClickListener click) {
        line.addView(button(s,v->{ if (task==null) click.onClick(v); }));
        line.addView(hGap(this,6));
    }
    private void notice(String title,String message) {
        showAppleDialog(this,title,message,null,"知道了",false,null,null,null);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p=currentPalette(this);
        getWindow().setStatusBarColor(p.canvas);
        getWindow().setNavigationBarColor(p.canvas);
        if (!p.dark) getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        root=col();
        root.setBackgroundColor(p.canvas);
        root.setPadding(d(14),d(10),d(14),d(8));
        LinearLayout top=row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(button("‹ 返回",v->onBackPressed()));
        TextView title=text(this,"模组源",19,p.label,true);
        title.setGravity(Gravity.CENTER);
        weight(top,title);
        action(top,"添加",v->add());
        root.addView(top);
        root.addView(vGap(this,8));
        LinearLayout foot=row(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        status=text(this,"正在读取源列表…",12,p.secondary,false);
        status.setMaxLines(2);
        status.setOnClickListener(v->{
            if (task!=null || library==null || library.source==null || library.source.disabled==0) return;
            notice("源列表停用的 "+library.source.disabled+" 项",
                "这些条目在 providers.json 中被标为 disabled: true，未参与搜索、安装或更新。未注明原因的条目请向列表维护者核实。\n\n"+
                TextUtils.join("\n\n",library.source.disabledNames));
        });
        status.setEllipsize(TextUtils.TruncateAt.END);
        weight(foot,status);
        cancel=button("取消",v->cancelTask());
        foot.addView(cancel);
        body=col();
        root.addView(body,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        root.addView(foot);
        setContentView(root);

        controls=col();
        body.addView(controls);
        header=row(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        current=button("",v->{ if (task==null) pickList(); });
        current.setEllipsize(TextUtils.TruncateAt.END);
        weight(header,current);
        header.addView(hGap(this,6));
        action(header,"管理",v->manage());
        action(header,"检查更新",v->check());
        search=input(this,p,"搜索名称、作者、标签或 ID","",false);
        search.setSingleLine(true);
        search.setTextSize(14);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
            public void onTextChanged(CharSequence s,int a,int b,int c) {}
            public void afterTextChanged(Editable s) { filter(); }
        });
        bar=new HorizontalScrollView(this);
        bar.setHorizontalScrollBarEnabled(false);
        filters=row(this);
        filters.setPadding(0,d(7),0,d(7));
        bar.addView(filters);
        layoutControls();
        targets();
        list=new ListView(this);
        list.setDivider(null);
        list.setAdapter(cards);
        list.setOnItemClickListener((parent,v,index,id)->{ if (task==null) detail(visible.get(index)); });
        empty=text(this,"没有匹配项",14,p.secondary,false);
        empty.setGravity(Gravity.CENTER);
        body.addView(list,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        body.addView(empty,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        list.setEmptyView(empty);
        bulk=button("",v->{ if (task==null) confirm(new ArrayList<>(updatable)); });
        body.addView(bulk);
        body.setVisibility(View.GONE);
        String catalog=getIntent().getStringExtra("catalog");
        load(catalog==null ? getPreferences(0).getString("list","") : catalog);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        layoutControls();
    }
    private void layoutControls() {
        if (controls==null || bar==null) return;
        boolean wide=getResources().getConfiguration().screenWidthDp>=700;
        controls.removeAllViews();
        controls.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        if (wide) {
            controls.addView(header,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1.45f));
            controls.addView(search,new LinearLayout.LayoutParams(0,d(41),1));
            controls.addView(hGap(this,6));
            controls.addView(bar,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1.25f));
        } else {
            controls.addView(header,new LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT));
            controls.addView(vGap(this,7));
            controls.addView(search,new LinearLayout.LayoutParams(MATCH_PARENT,d(41)));
            controls.addView(bar,new LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT));
        }
    }

    private void render() {
        boolean ready=library!=null && library.source!=null;
        if (welcome!=null) { root.removeView(welcome); welcome=null; }
        body.setVisibility(ready ? View.VISIBLE : View.GONE);
        if (!ready) {
            welcome=new ScrollView(this);
            welcome.setFillViewport(true);
            LinearLayout start=col();
            start.setGravity(Gravity.CENTER);
            start.setPadding(d(12),d(18),d(12),d(18));
            start.addView(text(this,"添加第一个模组源",21,p.label,true));
            if (!targets.isEmpty()) start.addView(text(this,"导入后继续搜索 · "+targets.get(targetIndex).label(),13,p.accent,true));
            start.addView(vGap(this,10));
            TextView desc=text(this,"从本地文件或 HTTPS 链接导入 providers.json。可浏览 Git 和 ZIP 模组，按需安装并检查更新。",14,p.secondary,false);
            desc.setGravity(Gravity.CENTER);
            desc.setLineSpacing(d(3),1f);
            start.addView(desc);
            start.addView(vGap(this,20));
            start.addView(primaryButton(this,p,"选择 JSON 文件",v->{ if (task==null) pick(); }),new LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT));
            start.addView(vGap(this,9));
            start.addView(button("粘贴列表链接",v->{ if (task==null) url(); }),new LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT));
            start.addView(vGap(this,14));
            start.addView(text(this,"仅导入可信来源。列表可能包含成人内容，模组可能包含可执行代码。",12,p.secondary,false));
            welcome.addView(start);
            root.addView(welcome,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
            status.setText("");
            return;
        }
        getPreferences(0).edit().putString("list",library.active).apply();
        current.setText(library.catalogs.get(library.active).optString("label")+"  ▾");
        if (initialSearch) { initialSearch=false; selectTarget(targetIndex); }
        drawFilters();
        filter();
    }

    private void drawFilters() {
        filters.removeAllViews();
        action(filters,MODES[filter]+" ▾",v->showAppleChoiceListDialog(this,"筛选安装状态","",Arrays.asList(MODES),filter,
            i->{filter=i;drawFilters();filter();}));
        action(filters,only17 ? "✓ 仅 1.7" : "仅 1.7",v->{only17=!only17;drawFilters();filter();});
        action(filters,(category.isEmpty() ? "全部分类" : category)+" ▾",v->{
            Set<String> names=new TreeSet<>();
            for (Entry e:library.source.entries.values()) names.add(e.category);
            List<String> labels=new ArrayList<>(names);
            labels.add(0,"全部分类");
            showAppleChoiceListDialog(this,"选择分类","",labels,Math.max(0,labels.indexOf(category)),
                i->{category=i==0 ? "" : labels.get(i);drawFilters();filter();});
        });
    }

    private void filter() {
        if (library==null || library.source==null) return;
        String q=search.getText().toString().trim().toLowerCase(Locale.ROOT);
        boolean auto=!targets.isEmpty() && q.equals(autoQuery) && !q.isEmpty();
        String intended=auto ? targets.get(targetIndex).pkg : "";
        empty.setText(auto ? "当前源没有匹配条目\n可切换源列表或修改关键词" : "没有匹配项");
        visible.clear(); updatable.clear();
        for (Entry e:library.source.entries.values()) {
            if (auto && !e.matchesTarget(intended,q,preferredEntry)) continue;
            String state=library.state(e);
            if ((only17 && !e.supports17()) || (!category.isEmpty() && !category.equals(e.category)) ||
                (!q.isEmpty() && !e.search.contains(q))) continue;
            if ((filter==1 && "未安装".equals(state)) || (filter==2 && !"可更新".equals(state)) ||
                (filter==3 && !"未安装".equals(state))) continue;
            if (!q.isEmpty() && (q.equals(e.modId) || q.equals(e.name))) visible.add(0,e);
            else visible.add(e);
            if ("可更新".equals(state)) updatable.add(e);
        }
        cards.notifyDataSetChanged();
        bulk.setVisibility(updatable.isEmpty() ? View.GONE : View.VISIBLE);
        bulk.setText("更新筛选结果中的 "+updatable.size()+" 项");
        if (task==null) status.setText(visible.size()+" / "+library.source.entries.size()+" 项"+
            (library.source.disabled>0 ? "  ·  源列表停用 "+library.source.disabled+" 项  ›" : ""));
    }

    private final class Cards extends BaseAdapter {
        public int getCount() { return visible.size(); }
        public Entry getItem(int i) { return visible.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i,View view,ViewGroup parent) {
            if (view==null) {
                LinearLayout panel=col();
                panel.setPadding(0,0,0,d(7));
                LinearLayout inside=col();
                inside.setPadding(d(13),d(11),d(13),d(11));
                inside.setBackground(roundRect(ModSourceActivity.this,p.card,p.cardBorder,13));
                LinearLayout line=row(ModSourceActivity.this);
                line.setGravity(Gravity.CENTER_VERTICAL);
                TextView name=text(ModSourceActivity.this,"",15,p.label,true);
                name.setMaxLines(2);
                name.setEllipsize(TextUtils.TruncateAt.END);
                weight(line,name);
                TextView tag=text(ModSourceActivity.this,"",12,p.accent,true);
                tag.setPadding(d(7),0,0,0);
                line.addView(tag);
                inside.addView(line);
                TextView meta=text(ModSourceActivity.this,"",12,p.secondary,false);
                meta.setSingleLine(true);
                meta.setEllipsize(TextUtils.TruncateAt.END);
                meta.setPadding(0,d(5),0,0);
                inside.addView(meta);
                TextView desc=text(ModSourceActivity.this,"",12,p.secondary,false);
                desc.setMaxLines(2);
                desc.setEllipsize(TextUtils.TruncateAt.END);
                desc.setPadding(0,d(4),0,0);
                inside.addView(desc);
                panel.addView(inside);
                panel.setTag(new TextView[]{name,tag,meta,desc});
                view=panel;
            }
            Entry e=getItem(i);
            String state=library.state(e);
            TextView[] t=(TextView[])view.getTag();
            t[0].setText(e.title);
            t[1].setText(state.startsWith("检查失败") ? "检查失败" : state);
            t[1].setTextColor(state.equals("可更新") ? p.accent : state.startsWith("检查失败") ? p.red : p.secondary);
            t[2].setText((e.supports17() ? "1.7" : e.versions.isEmpty() ? "未声明版本" : "未声明 1.7")+
                "  ·  "+(e.pinned ? "固定提交" : e.type.toUpperCase(Locale.ROOT))+"  ·  "+Uri.parse(e.url).getHost()+"  ·  "+e.category);
            t[2].setTextColor(e.supports17() ? p.green : p.orange);
            t[3].setText(e.description);
            t[3].setVisibility(e.description.isEmpty() ? View.GONE : View.VISIBLE);
            return view;
        }
    }

    private void detail(Entry e) {
        String state=library.state(e);
        JSONObject old=library.owned.get(e.name);
        String note=state+"  ·  "+e.category+"\n"+e.url+
            (e.git ? "\n"+(e.pinned ? "固定提交 " : "分支 ")+(e.ref.isEmpty() ? "默认" : e.ref) : "")+
            (old!=null && !old.optString("commit").isEmpty() ? "\n本地提交 "+old.optString("commit") : "")+
            "\n游戏版本  "+(e.versions.isEmpty() ? "未声明" : TextUtils.join(" / ",e.versions))+
            (e.authors.isEmpty() ? "" : "\n作者  "+TextUtils.join("、",e.authors))+
            (e.modId.isEmpty() ? "" : "\nID  "+e.modId)+
            (e.depends.isEmpty() ? "" : "\n前置  "+TextUtils.join("、",e.depends))+"\n\n"+e.description;
        LinearLayout extras=col();
        if (!e.info.isEmpty()) {
            try {
                ModSources.https(e.info);
                extras.addView(button("在浏览器查看介绍",v->{
                    try { startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(e.info))); }
                    catch (ActivityNotFoundException ex) { notice("无法打开链接","未找到浏览器"); }
                }));
            } catch (Exception ignored) {}
        }
        boolean pending=old!=null && old.optBoolean("pending");
        boolean different="来源变更".equals(state);
        String label=state.equals("其他来源") || different ? null : old==null ? "安装" :
            pending ? "备份并替换" : state.equals("可更新") ? "更新" : "重新安装";
        if (pending) note+="\n\n当前版本未知。首次替换会备份整个目录，包括本地修改。";
        if (different) note+="\n\n列表信息已变化，请从本地模组详情重新选择更新来源。";
        if (folder!=null && (old==null || different || !folder.equals(library.destination(e).getName()))) {
            label=null;
            if (!e.modId.isEmpty() && !bindingPkg.equals(e.modId)) {
                note+="\n\n与本地模组的 packageId 不符，无法绑定。";
            } else if (old!=null && !folder.equals(library.destination(e).getName())) {
                note+="\n\n此条目已绑定到其他目录。";
            } else label="绑定更新来源";
        }
        boolean bind="绑定更新来源".equals(label);
        List<ModHistory.Item> backups=library.backups.get(e.name);
        TextView history=null;
        if (backups!=null && !backups.isEmpty()) {
            history=button("历史版本 · "+backups.size(),null);
            extras.addView(history);
        }
        android.app.Dialog dialog=showAppleDialog(this,e.title,note,extras.getChildCount()==0 ? null : extras,
            label,false,()->{ if (bind) bind(e); else confirm(Collections.singletonList(e)); },"关闭",null);
        if (history!=null) history.setOnClickListener(v->{ dialog.dismiss(); history(e,backups); });
    }

    private void bind(Entry e) {
        String note=targets.get(0).label()+"  ·  "+bindingPkg+"\n→ "+e.title+"\n"+e.url+
            (e.modId.isEmpty() ? "\n列表未声明 packageId，替换前将核对下载内容。" : "")+
            "\n\n将停用原更新来源，保留本地文件。版本未知时请再次打开条目，手动确认替换。";
        showAppleDialog(this,"绑定此模组源？",note,null,"确认绑定",false,()->run("保存更新来源…",net->{
            ModBinding.choose(this,new java.io.File(LauncherBackend.modsDir(this),folder),
                bindingPkg,library.version,ModBinding.source(e,library.active));
            changed=true;
            return "已绑定 "+e.title+"，尚未替换本地文件。";
        }),"取消",null);
    }

    private void history(Entry e,List<ModHistory.Item> backups) {
        List<String> labels=new ArrayList<>();
        java.text.SimpleDateFormat fmt=new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.getDefault());
        for (ModHistory.Item item:backups) labels.add(fmt.format(new Date(item.date))+
            (item.version.isEmpty() ? "" : "  ·  "+item.version));
        showAppleChoiceListDialog(this,e.title,"按备份时间选择版本",labels,-1,i->
            showAppleDialog(this,"恢复此版本？",labels.get(i)+"\n将备份当前版本，并恢复所选版本及其来源记录。",
                null,"恢复",false,()->run("正在恢复…",net->{
                    net.check();
                    LaunchProfile.rollback(this,library.destination(e),backups.get(i),library.version);
                    changed=true;
                    return "已恢复 "+e.title+"。请重新检查依赖与排序。";
                }),"取消",null));
    }

    private void confirm(List<Entry> roots) {
        try {
            ModSources.Plan plan=library.source.plan(roots,library.installed,library.owned.keySet());
            List<String> titles=new ArrayList<>();
            boolean replace=false;
            Set<String> hosts=new TreeSet<>();
            for (Entry e:plan.order) {
                replace|=library.owned.containsKey(e.name);
                hosts.add(Uri.parse(e.url).getHost());
                titles.add(e.title+(roots.contains(e) ? "" : "  ·  前置")+(e.supports17() ? "" : "  ·  未声明 1.7"));
            }
            String missing=plan.missing.isEmpty() ? "" : "\n需另行安装或核实的前置\n"+TextUtils.join("、",plan.missing)+"\n";
            if (replace && !plan.missing.isEmpty() && roots.size()==1) {
                notice("更新前请先补齐前置",missing+"已保留当前版本。"); return;
            }
            String text=TextUtils.join("\n",titles)+"\n"+missing+"\n来自 "+TextUtils.join("、",hosts)+
                "。模组可能包含可执行代码，请确认信任来源。"+
                (replace ? "\n旧版会保存到历史版本。缺少前置的更新会跳过。" : "")+
                "\n安装后请到模组管理检查、启用和排序。";
            showAppleDialog(this,"确认安装 "+titles.size()+" 项",text,null,"继续安装",false,
                ()->install(roots),"取消",null);
        } catch (Exception ex) { notice("无法解析前置",SourceLibrary.message(ex)); }
    }

    private void install(List<Entry> roots) {
        run("正在准备安装…",net->{
            List<String> failures=new ArrayList<>();
            Set<Entry> completed=new HashSet<>();
            for (Entry root:roots) {
                net.check();
                try {
                    ModSources.Plan plan=library.source.plan(Collections.singletonList(root),library.installed,library.owned.keySet());
                    if (library.owned.containsKey(root.name) && !plan.missing.isEmpty())
                        throw new java.io.IOException("缺少前置 "+TextUtils.join("、",plan.missing));
                    for (Entry e:plan.order) {
                        if (completed.contains(e)) continue;
                        progress("正在下载 · "+e.title);
                        library.install(e,net,this::progress);
                        completed.add(e);
                        changed=true;
                    }
                } catch (CancellationException ex) { throw ex; }
                catch (Exception ex) { failures.add(root.title+" · "+SourceLibrary.message(ex)); }
            }
            return (completed.isEmpty() ? "未安装任何模组。" : "已安装 "+completed.size()+" 项。请在模组管理中检查前置、启用和排序。")+
                (failures.isEmpty() ? "" : "\n\n以下项目未完成\n"+TextUtils.join("\n",failures));
        });
    }

    private void add() {
        showAppleThreeChoiceDialog(this,"添加模组源","仅导入可信的 providers.json。列表可能含成人内容。",
            "选择本地文件",this::pick,"粘贴 HTTPS 链接",this::url,"取消",null);
    }
    private void pick() {
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try { startActivityForResult(i,1); }
        catch (ActivityNotFoundException ex) { notice("无法打开文件","请使用系统文件管理器"); }
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=1 || result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri uri=data.getData();
        run("读取本地列表…",net->{
            String name="providers.json";
            try (Cursor cursor=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
                if (cursor!=null && cursor.moveToFirst() && !cursor.isNull(0)) name=cursor.getString(0);
            }
            SourceNetwork.Result file=net.local(getContentResolver().openInputStream(uri));
            preferred=library.save(SourceLibrary.id(uri.toString()),name,"",file);
            return "";
        });
    }
    private void url() {
        EditText field=input(this,p,"https://…/providers.json","",false);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        showAppleDialog(this,"从链接导入","使用 HTTPS 直链。列表刷新不会自动安装或更新。",field,"读取列表",false,
            ()->downloadList(field.getText().toString().trim()),"取消",null);
    }
    private void downloadList(String url) {
        run("读取远程列表…",net->{
            String label=ModSources.https(url).getHost(), key=SourceLibrary.id(url);
            SourceNetwork.Result file=net.fetch(url,library.catalogs.get(key),false,null,ModSources.LIST_LIMIT);
            preferred=library.save(key,label,url,file);
            return file.same ? "列表已是最新" : "";
        });
    }
    private void pickList() {
        List<String> labels=new ArrayList<>(), keys=new ArrayList<>(library.catalogs.keySet());
        for (String id:keys) {
            JSONObject obj=library.catalogs.get(id);
            labels.add(obj.optString("label")+"  ·  "+obj.optInt("count")+" 项  ·  "+id.substring(0,6));
        }
        showAppleChoiceListDialog(this,"选择模组源","",labels,keys.indexOf(library.active),i->load(keys.get(i)));
    }
    private void manage() {
        JSONObject meta=library.catalogs.get(library.active);
        String url=meta.optString("url");
        String info=(url.isEmpty() ? "本地文件 · 重新选择同一文件可刷新" : url)+"\n"+
            new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.getDefault()).format(new Date(meta.optLong("checked")))+
            "  ·  "+meta.optInt("count")+" 项\n刷新只改变列表，移除列表也会保留已安装的模组。";
        TextView remove=destructiveButton(this,p,"移除列表",null);
        android.app.Dialog dialog=showAppleDialog(this,meta.optString("label"),info,remove,
            url.isEmpty() ? "重新选择" : "刷新列表",false,()->{if (url.isEmpty()) pick(); else downloadList(url);},"关闭",null);
        View.OnClickListener confirm=v->showAppleDialog(this,"移除当前列表？","已安装的模组和历史版本会保留。",null,"移除",true,
            ()->{dialog.dismiss();run("正在移除…",net->{library.remove(library.active); preferred="";return "";});},"取消",null);
        remove.setOnClickListener(confirm);
    }

    private String preferred="";
    private void load(String key) {
        run("读取模组源…",net->{preferred=key;return "";},true);
    }
    private void check() { run("正在检查更新…",net->library.updates(net,true,this::progress)); }
    private void progress(String line) {
        runOnUiThread(()->{ if (task!=null && !isDestroyed()) status.setText(line); });
    }
    private interface Job { String execute(SourceNetwork net) throws Exception; }
    private void run(String title,Job job) {
        run(title,job,false);
    }
    private void run(String title,Job job,boolean checkOnOpen) {
        if (task!=null) return;
        if (library==null) library=new SourceLibrary(this);
        preferred=library.active;
        SourceNetwork net=new SourceNetwork(LauncherBackend.buildJavaProxy(getIntent().getStringExtra("proxy")),this::progress);
        task=net;
        cancel.setVisibility(View.VISIBLE);
        status.setText(title);
        list.setEnabled(false);
        worker.execute(()->{
            String msg="", error="";
            SourceLibrary fresh=new SourceLibrary(this);
            try { msg=job.execute(net); }
            catch (Exception e) { error=SourceLibrary.message(e); }
            try { fresh.open(preferred); }
            catch (Exception e) { error=SourceLibrary.message(e); fresh=null; }
            if (checkOnOpen && fresh!=null && !fresh.owned.isEmpty()) {
                try { fresh.updates(net,false,this::progress); }
                catch (Exception e) { error=SourceLibrary.message(e); }
            }
            final SourceLibrary result=fresh;
            final String feedback=error.isEmpty() ? msg : error;
            final boolean failed=!error.isEmpty();
            runOnUiThread(()->{
                if (isDestroyed() || isFinishing()) return;
                task=null;
                list.setEnabled(true);
                cancel.setVisibility(View.GONE);
                if (changed) setResult(RESULT_OK);
                if (result!=null) {
                    if (!result.active.equals(library.active)) {
                        category=""; filter=0; only17=false; search.setText(""); initialSearch=true;
                    }
                    library=result;
                }
                render();
                if (!feedback.isEmpty()) notice(failed ? "操作未完成" : "处理结果",feedback);
            });
        });
    }
    private void cancelTask() {
        if (task!=null) { task.cancel(); status.setText("正在取消，请等待当前文件操作结束…"); }
    }
    @Override public void onBackPressed() {
        if (task==null) finish();
        else showAppleDialog(this,"取消当前任务？","已完成的项目会保留。",null,"取消任务",true,this::cancelTask,"继续等待",null);
    }
    @Override protected void onDestroy() {
        if (task!=null) task.cancel();
        worker.shutdown();
        super.onDestroy();
    }
}
