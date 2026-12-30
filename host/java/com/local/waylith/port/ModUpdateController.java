package com.local.waylith.port;

import android.app.Dialog;
import android.widget.EditText;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import org.json.JSONObject;

/** Source selection and explicit replacement consent. Navigation stays in the launcher. */
final class ModUpdateController {
    private final LauncherActivity activity;
    private final Executor worker;

    ModUpdateController(LauncherActivity activity, Executor worker) {
        this.activity = activity;
        this.worker = worker;
    }

    void show(LauncherUi.Palette pal, LauncherBackend.ModInspectItem m,ModWorkshop.Target target,JSONObject binding,Dialog inspector) {
        boolean steam="steam".equals(binding.optString("kind"));
        boolean pending=steam && binding.optBoolean("pending");
        List<String> options=new ArrayList<>();
        options.add("选择外部模组源");
        options.add("在 Steam 工坊选择条目");
        options.add("输入工坊 ID 或链接");
        options.add("解除绑定，改为本地管理");
        if (steam) options.add(pending ? "从 Steam 备份并替换" : "打开 Steam 更新页");
        LauncherUi.showAppleChoiceListDialog(activity,"更新来源",m.name+"\n"+ModBinding.label(binding),
            options,-1,index->{
                if (index==0) {
                    inspector.dismiss();
                    activity.openModSources(m,java.util.Collections.singletonList(target),false,binding);
                } else if (index==1) {
                    inspector.dismiss();
                    activity.searchFromMods(java.util.Collections.singletonList(target),false,m.absPath);
                } else if (index==2) {
                    EditText input=LauncherUi.input(activity,pal,"工坊 ID 或条目链接",target.steamId,false);
                    input.setSingleLine(true);
                    LauncherUi.showAppleDialog(activity,"绑定 Steam 工坊","核对条目后再确认。",input,"下一步",false,()->{
                        String id=WorkshopCatalog.itemId(input.getText().toString().trim());
                        if (id.isEmpty()) { activity.toast("请输入有效的工坊条目 ID 或链接"); return; }
                        confirmBinding(m,id,"",inspector);
                    },"取消",null);
                } else if (index==3) confirmBinding(m,"","",inspector);
                else {
                    LauncherBackend.WorkshopStateSnapshot snap=LauncherBackend.readWorkshopState(activity);
                    if (!activity.isProcessRunning(":workshop") || !snap.valid || !"Online".equals(snap.sessionState)) {
                        inspector.dismiss();
                        activity.openWorkshopForMod("account",m.absPath);
                        activity.toast("登录后返回此处，再次选择更新操作");
                    } else if (!pending) {
                        inspector.dismiss();
                        activity.openWorkshopForMod("updates",m.absPath);
                    } else if (snap.busy) activity.toast("请先等待当前工坊任务完成");
                    else LauncherUi.showAppleDialog(activity,"备份并替换本地模组？",m.name+"  ·  "+target.pkg+
                        "\nSteam "+target.steamId+"\n\n当前版本未知。将核对 packageId，备份原目录，再替换为工坊版。手动修改和汉化会保存在备份中。",null,
                        "确认替换",true,()->{
                            try {
                                JSONObject cmd=new JSONObject().put("cmd","replace_bound").put("id",target.steamId)
                                    .put("nonce",binding.getString("nonce"));
                                if (LauncherBackend.sendWorkshopCommand(activity,cmd)) {
                                    inspector.dismiss();
                                    activity.openWorkshopForMod("queue",m.absPath);
                                } else activity.toast("提交失败，请重试");
                            } catch (Exception ex) { activity.toast("绑定信息无效，请重新绑定"); }
                        },"取消",null);
                }
            });
    }

    void confirmBinding(LauncherBackend.ModInspectItem m,String id,String title,Dialog dialog) {
        boolean local=id.isEmpty();
        final String version;
        try { version=LaunchProfile.historyContext(activity); }
        catch (Exception ex) { activity.toast("无法核对当前游戏版本"); return; }
        String text=m.name+"  ·  "+m.packageId+"\n"+(local ?
            "停止通过工坊或外部模组源更新，保留文件、启用状态和排序。" :
            "→ "+title+"  ·  Steam "+id+"\n\n停用原更新来源，保留现有文件。首次替换前需在「更新来源」再次确认，并核对下载内容的 packageId。");
        LauncherUi.showAppleDialog(activity,local ? "改为本地管理？" : "绑定 Steam 条目？",text,null,
            local ? "解除绑定" : "确认绑定",false,()->worker.execute(()->{
                try {
                    File dir=new File(m.absPath);
                    JSONObject old=ModBinding.read(dir);
                    if (!local && "steam".equals(old.optString("kind")) && id.equals(old.optString("steamId")))
                        throw new java.io.IOException("已绑定此工坊条目");
                    ModBinding.choose(activity,dir,m.packageId,version,new JSONObject()
                        .put("kind",local ? "local" : "steam").put("steamId",id));
                    activity.runOnUiThread(() -> activity.onModBindingChanged(m,dialog,local));
                } catch (Exception ex) { activity.runOnUiThread(()->activity.toast(SourceLibrary.message(ex))); }
            }),"取消",null);
    }
}
