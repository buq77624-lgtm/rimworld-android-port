package com.local.waylith.port;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import java.util.*;
import static com.local.waylith.port.LauncherUi.*;

/** Search one index, using the same handlers as the original tools. */
final class LauncherSettings {
    private final LauncherActivity host;
    private final Palette p;
    private final Dialog dialog;
    private final LinearLayout body;
    private final ScrollView scroll;
    private final List<Entry> entries = new ArrayList<>();
    private String group;

    private static final class Entry {
        final String group, title, subtitle, search;
        final Runnable open;
        boolean keepOpen;
        Entry(String group, String title, String subtitle, String aliases, Runnable open) {
            this.group=group;
            this.title=title;
            this.subtitle=subtitle;
            this.search=(group+" "+title+" "+subtitle+" "+aliases).toLowerCase(Locale.ROOT);
            this.open=open;
        }
    }

    LauncherSettings(LauncherActivity host, Palette p) {
        this.host=host;
        this.p=p;
        dialog=new Dialog(host);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel=new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundRect(host,p.card | 0xff000000,p.cardBorder,20));
        int pad=dp(host,16);
        panel.setPadding(pad,dp(host,10),pad,dp(host,8));
        LinearLayout heading=row(host);
        heading.addView(text(host,"设置与工具",19,p.label,true),new LinearLayout.LayoutParams(0,-2,1));
        heading.addView(neutralButton(host,p,"关闭",v->dialog.dismiss()));
        panel.addView(heading);
        panel.addView(vGap(host,8));
        EditText search=input(host,p,"搜索功能，如圆角、导入、帧率","",false);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        panel.addView(search);
        body=new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll=new ScrollView(host);
        scroll.addView(body);
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        panel.setFocusableInTouchMode(true);
        panel.requestFocus();
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {}
            public void afterTextChanged(Editable s) { render(s.toString()); }
        });
        dialog.setContentView(panel);
        Window w=dialog.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE |
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
    }
    void group(String name) { group=name; }
    void add(String title,String subtitle,String aliases,Runnable open) {
        entries.add(new Entry(group,title,subtitle,aliases,open));
    }
    void overlay(String title,String subtitle,String aliases,Runnable open) {
        Entry item=new Entry(group,title,subtitle,aliases,open);
        item.keepOpen=true;
        entries.add(item);
    }
    void show() {
        render("");
        dialog.show();
        android.util.DisplayMetrics dm=host.getResources().getDisplayMetrics();
        dialog.getWindow().setLayout(dialogWidthPx(host,560),Math.min(dp(host,760),(int)(dm.heightPixels*.90f)));
    }
    private void render(String query) {
        body.removeAllViews();
        String[] terms=query.trim().toLowerCase(Locale.ROOT).split("\\s+");
        String last="";
        for(Entry e:entries) {
            boolean match=true;
            for(String term:terms) if(!e.search.contains(term)) match=false;
            if(!match) continue;
            if(!last.equals(e.group)) {
                TextView section=text(host,e.group,12,p.accent,true);
                section.setPadding(0,dp(host,16),0,dp(host,4));
                body.addView(section);
                last=e.group;
            } else body.addView(insetDivider(host,p));
            LinearLayout line=row(host);
            line.setPadding(0,dp(host,9),0,dp(host,9));
            LinearLayout label=new LinearLayout(host);
            label.setOrientation(LinearLayout.VERTICAL);
            label.addView(text(host,e.title,14,p.label,true));
            label.addView(text(host,e.subtitle,12,p.secondary,false));
            line.addView(label,new LinearLayout.LayoutParams(0,-2,1));
            line.addView(text(host,"  › ",19,p.secondary,false));
            line.setBackground(tapBg(host,0,p.rowPressed,0,9));
            line.setOnClickListener(v->{
                if (!e.keepOpen) dialog.dismiss();
                else {
                    android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)
                        host.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                    if (ime!=null) ime.hideSoftInputFromWindow(v.getWindowToken(),0);
                    body.setFocusableInTouchMode(true);
                    body.requestFocus();
                }
                e.open.run();
            });
            body.addView(line);
        }
        if(body.getChildCount()==0) {
            body.addView(vGap(host,24));
            body.addView(text(host,"没有找到相关功能，试试更短的关键词。",14,p.secondary,false));
        }
        scroll.scrollTo(0,0);
    }
}
