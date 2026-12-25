package com.local.waylith.port;

import android.app.Activity;
import android.view.*;
import android.widget.*;

/** Home surface and its inline editor share the very same children. */
final class HomeEditor extends ViewGroup {
    private final View[] parts=new View[8];
    private final int[] xx=new int[8], yy=new int[8], origin=new int[2];
    private final HomeLayout model;
    private final ScrollView scroll;
    private final int gap;
    private final boolean wide, banner;
    private final Runnable settled;
    private int moving=-1;
    private float grabX,grabY,rawX,rawY,lastX,lastY;
    private String before;
    private final float density;

    HomeEditor(Activity a,LauncherUi.Palette p,ScrollView parent,HomeLayout layout,View[] panels,
               boolean dual,boolean edit,int spacing,Runnable refresh,Runnable settled) {
        super(a);
        model=layout; scroll=parent; wide=dual; gap=LauncherUi.dp(a,spacing); banner=panels[7]!=null;
        this.settled=settled;
        density=getResources().getDisplayMetrics().density;
        setClipChildren(false);
        for(int id:model.visible(banner)){
            View panel=panels[id];
            if(edit){
                LinearLayout box=new LinearLayout(a);
                box.setOrientation(LinearLayout.VERTICAL);
                LinearLayout row=LauncherUi.row(a);
                TextView handle=LauncherUi.text(a,"⠿  "+HomeLayout.NAMES[id],13,p.accent,true);
                handle.setGravity(Gravity.CENTER_VERTICAL);
                handle.setPadding(gap,0,0,0);
                handle.setContentDescription("拖动 "+HomeLayout.NAMES[id]);
                handle.setOnTouchListener((v,e)->touch(id,e));
                row.addView(handle,new LinearLayout.LayoutParams(0,LauncherUi.dp(a,44),1));
                if(wide)row.addView(LauncherUi.tintedButton(a,p,layout.full(id)?"自动":"整行",v->{
                    layout.wide^=1<<id;refresh.run();
                }));
                if(id!=0)row.addView(LauncherUi.neutralButton(a,p,"隐藏",v->{
                    layout.hidden|=1<<id;refresh.run();
                }));
                box.addView(row);
                box.addView(panel,new LinearLayout.LayoutParams(-1,-2));
                panel=box;
            }
            parts[id]=panel;
            addView(panel,new LayoutParams(-1,-2));
        }
    }
    boolean dragging(){return moving>=0;}

    @Override protected void onMeasure(int ws,int hs){
        int w=MeasureSpec.getSize(ws), half=(w-gap)/2, l=0,r=0;
        for(int id:model.visible(banner)){
            View v=parts[id];
            boolean full=!wide||model.full(id);
            boolean right=!full && l>r;
            xx[id]=right?half+gap:0;
            yy[id]=full?Math.max(l,r):right?r:l;
            v.measure(MeasureSpec.makeMeasureSpec(full?w:half,MeasureSpec.EXACTLY),
                      MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
            int end=yy[id]+v.getMeasuredHeight()+gap;
            if(full||!right)l=end;
            if(full||right)r=end;
        }
        setMeasuredDimension(w,Math.max(l,r));
    }
    @Override protected void onLayout(boolean change,int l,int t,int r,int b){
        for(int id=0;id<parts.length;id++){
            View v=parts[id];if(v==null)continue;
            float x=v.getX(),y=v.getY();
            boolean shift=v.isLaidOut()&&(v.getLeft()!=xx[id]||v.getTop()!=yy[id]);
            v.layout(xx[id],yy[id],xx[id]+v.getMeasuredWidth(),yy[id]+v.getMeasuredHeight());
            if(shift && id!=moving){
                v.animate().cancel();v.setX(x);v.setY(y);
                v.animate().translationX(0).translationY(0).setDuration(180).start();
            }
        }
        if(dragging())position(false);
    }
    private final Runnable pan=new Runnable(){
        public void run(){
            if(!dragging())return;
            scroll.getLocationOnScreen(origin);
            float y=rawY-origin[1];
            int dir=y<48*density?-1:y>scroll.getHeight()-72*density?1:0;
            if(dir!=0 && scroll.canScrollVertically(dir)){
                scroll.scrollBy(0,dir*Math.max(1,(int)(7*density)));
                position(true);
            }
            postOnAnimation(this);
        }
    };
    private void position(boolean hit){
        getLocationOnScreen(origin);
        float x=rawX-origin[0],y=rawY-origin[1];
        View v=parts[moving];
        v.setX(x-grabX);v.setY(y-grabY);
        invalidate();
        if(!hit || Math.abs(x-lastX)+Math.abs(y-lastY)<24*density)return;
        for(int id=0;id<parts.length;id++){
            View target=parts[id];
            if(id==moving||target==null)continue;
            if(x<target.getLeft()||x>target.getRight()||y<target.getTop()||y>target.getBottom())continue;
            lastX=x;lastY=y;
            model.sections.move(model.sections.slotOf(moving),model.sections.slotOf(id));
            requestLayout();
            break;
        }
    }
    private boolean touch(int id,MotionEvent e){
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            if(dragging())return false;
            before=model.sections.encode();
            moving=id;
            getParent().requestDisallowInterceptTouchEvent(true);
            getLocationOnScreen(origin);
            View v=parts[id];
            v.animate().cancel();
            rawX=e.getRawX();rawY=e.getRawY();
            lastX=rawX-origin[0];lastY=rawY-origin[1];
            grabX=lastX-v.getX();grabY=lastY-v.getY();
            v.setTranslationZ(12*density);
            v.setAlpha(.90f);
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            postOnAnimation(pan);
            invalidate();
            return true;
        }
        if(id!=moving)return false;
        if(action==MotionEvent.ACTION_MOVE){
            rawX=e.getRawX();rawY=e.getRawY();position(true);
        }else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_POINTER_DOWN){
            if(action!=MotionEvent.ACTION_UP)model.sections=new DashboardOrder(8,before);
            moving=-1;
            removeCallbacks(pan);
            getParent().requestDisallowInterceptTouchEvent(false);
            parts[id].setAlpha(1f);
            parts[id].animate().translationX(0).translationY(0).translationZ(0).setDuration(200).start();
            requestLayout();invalidate();settled.run();
        }
        return true;
    }
    @Override protected void onDetachedFromWindow(){
        removeCallbacks(pan);
        moving=-1;
        super.onDetachedFromWindow();
    }
}
