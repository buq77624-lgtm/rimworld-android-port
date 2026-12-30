package com.local.waylith.port;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import static com.local.waylith.port.LauncherUi.*;

/** Landscape calibration uses the same window sizing as the game, without starting the game process. */
public final class GameAreaActivity extends Activity {
    private GameArea area;
    private final TextView[] corners = new TextView[4];
    private final SeekBar[] sliders = new SeekBar[2];
    private final TextView[] values = new TextView[2];
    private TextView status;
    private Palette p;
    private int hits;
    private FrameLayout frame;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        p = currentPalette(this);
        area = state == null ? GameArea.read(this) : GameArea.parse(state.getString("area","0,0"));
        Window w = getWindow();
        WindowManager.LayoutParams lp = w.getAttributes();
        if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30 ?
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS :
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        w.setAttributes(lp);
        w.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        immersive();
        frame = new FrameLayout(this);
        frame.setBackground(roundRect(this,0xff102827,0xff80dcc5,0));
        for (int i=0;i<4;i++) {
            int index = i;
            TextView corner = text(this,"",18,Color.WHITE,true);
            corner.setGravity(Gravity.CENTER);
            corner.setContentDescription(new String[]{"左上角","右上角","左下角","右下角"}[i]);
            corner.setOnClickListener(v -> { hits |= 1 << index; updateStatus(); });
            int edge = dp(this,44);
            int gravity = (i%2==0 ? Gravity.LEFT : Gravity.RIGHT) | (i<2 ? Gravity.TOP : Gravity.BOTTOM);
            frame.addView(corner,new FrameLayout.LayoutParams(edge,edge,gravity));
            corners[i] = corner;
        }
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundRect(this,p.card | 0xff000000,p.cardBorder,18));
        panel.setPadding(dp(this,16),dp(this,12),dp(this,16),dp(this,10));
        LinearLayout title = row(this);
        title.addView(text(this,"游戏显示区域",17,p.label,true),new LinearLayout.LayoutParams(0,-2,1));
        title.addView(neutralButton(this,p,"取消",v->finish()));
        title.addView(hGap(this,6));
        title.addView(primaryButton(this,p,"保存",v->save()));
        panel.addView(title);
        status = text(this,"",12,p.secondary,false);
        status.setPadding(0,dp(this,6),0,dp(this,6));
        panel.addView(status);
        LinearLayout presets = row(this);
        String[] names = {"全屏","小圆角","大圆角"};
        for(int i=0;i<3;i++) {
            int preset=i;
            if (i>0) presets.addView(hGap(this,6));
            presets.addView(tintedButton(this,p,names[i],v->{
                sliders[0].setProgress(preset*4);
                sliders[1].setProgress(preset*6);
            }),new LinearLayout.LayoutParams(0,-2,1));
        }
        panel.addView(presets);
        for(int i=0;i<2;i++) {
            LinearLayout line = row(this);
            line.addView(text(this,i==0?"左右各":"上下各",13,p.label,true));
            SeekBar slider = new SeekBar(this);
            slider.setContentDescription(i==0?"左右每侧留边":"上下每侧留边");
            slider.setMax(GameArea.MAX);
            slider.setProgress(i==0?area.x:area.y);
            slider.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(p.tertiary));
            slider.setProgressTintList(android.content.res.ColorStateList.valueOf(p.accent));
            slider.setThumbTintList(android.content.res.ColorStateList.valueOf(p.accent));
            line.addView(slider,new LinearLayout.LayoutParams(0,dp(this,42),1));
            values[i]=text(this,"",13,p.accent,true);
            values[i].setGravity(Gravity.END);
            line.addView(values[i],new LinearLayout.LayoutParams(dp(this,50),-2));
            sliders[i]=slider;
            panel.addView(line);
        }
        panel.addView(text(this,"黑边内是游戏区域。完整退出游戏后，下次启动生效。",11.5f,p.secondary,false));
        for (SeekBar slider:sliders) slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int progress,boolean user) {
                area = new GameArea(sliders[0].getProgress(),sliders[1].getProgress());
                hits=0;
                updateStatus();
                if (!user) area.apply(GameAreaActivity.this);
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) { area.apply(GameAreaActivity.this); }
        });
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        frame.addView(scroll,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        frame.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int width = Math.max(1,Math.min(dp(this,510),r-l-dp(this,96)));
            ViewGroup.LayoutParams layout = scroll.getLayoutParams();
            if(layout.width!=width) { layout.width=width; scroll.setLayoutParams(layout); }
            updateStatus();
        });
        setContentView(frame);
        area.apply(this);
        updateStatus();
    }
    private void updateStatus() {
        for(int i=0;i<4;i++) {
            boolean ok=(hits & (1<<i))!=0;
            corners[i].setText(ok?"✓":String.valueOf(i+1));
            corners[i].setBackground(roundRect(this,ok?0xff18745e:0xff244b48,0xff91dac6,6));
        }
        status.setText((hits==15?"四角均可点击":"点击四角  "+Integer.bitCount(hits)+"/4")+
            "    ·    "+frame.getWidth()+" × "+frame.getHeight()+" px");
        values[0].setText(GameArea.label(area.x));
        values[1].setText(GameArea.label(area.y));
    }
    private void save() {
        LauncherBackend.setKv(LauncherBackend.uiConfigFile(this),GameArea.KEY,area.encode());
        if (!GameArea.read(this).encode().equals(area.encode())) {
            Toast.makeText(this,"保存失败，请检查存储空间",Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this,"已保存 · "+area.summary(),Toast.LENGTH_SHORT).show();
        finish();
    }
    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("area",area.encode());
        super.onSaveInstanceState(out);
    }
}
