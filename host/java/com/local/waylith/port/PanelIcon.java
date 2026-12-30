package com.local.waylith.port;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** A single 24-unit line family for tabs and dashboard controls. */
final class PanelIcon extends Drawable {
    static final int HOME=0, SAVES=1, MODS=2, WORKSHOP=3, AI=4, FILES=5, MEMORY=6, GRID=7, PLAY=8, SCREEN=9, IMPORT=10, SOURCE=11, TASKS=12, CHECK=13, CLOCK=14, SUN=15, SETTINGS=16;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private int track;
    static PanelIcon gauge(int track, int color, int px, float fraction) {
        PanelIcon icon = new PanelIcon(-1, color, px);
        icon.track = track;
        icon.p.setStrokeWidth(3.3f);
        if (fraction > 0) icon.path.addArc(3, 3, 21, 21, -90, 360 * Math.min(1f, fraction));
        return icon;
    }
    PanelIcon(int id, int color, int px) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.85f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(color);
        setBounds(0,0,px,px);
        switch (id) {
            case HOME:
                line(3,10, 12,3, 21,10, 21,20, 15,20, 15,14, 9,14, 9,20, 3,20);
                path.close();
                break;
            case SAVES:
                line(4,3, 16,3, 21,8, 21,21, 4,21);
                path.close();
                line(8,3, 8,9, 15,9, 15,3);
                line(8,21, 8,14, 17,14, 17,21);
                break;
            case MODS:
                line(2,7, 12,2, 22,7, 12,12); path.close();
                line(2,12, 12,17, 22,12);
                line(2,17, 12,22, 22,17);
                break;
            case WORKSHOP:
                line(12,3, 12,15); line(6,10, 12,16, 18,10);
                line(3,16, 3,21, 21,21, 21,16);
                break;
            case AI:
                path.moveTo(10,3);
                path.quadTo(11,12,19,13); path.quadTo(11,14,10,22);
                path.quadTo(9,14,1.5f,13); path.quadTo(9,12,10,3);
                line(19,2,19,8); line(16,5,22,5);
                break;
            case FILES:
                line(3,5, 10,5, 13,8, 21,8, 21,20, 3,20); path.close();
                line(3,11,21,11);
                break;
            case MEMORY:
                box(5,5,19,19); box(9,9,15,15);
                for(int i=9;i<=15;i+=6) {
                    line(i,2,i,5); line(i,19,i,22); line(2,i,5,i); line(19,i,22,i);
                }
                break;
            case GRID:
                box(3,3,10,10); box(14,3,21,10); box(3,14,10,21); box(14,14,21,21);
                break;
            case SCREEN:
                box(2,4,22,20); line(6,10,6,8,10,8); line(14,16,18,16,18,14); break;
            case IMPORT:
                line(3,14,3,20,21,20,21,14); line(12,16,12,3); line(7,8,12,3,17,8); break;
            case SOURCE:
                path.addCircle(12,12,9,Path.Direction.CW);
                path.addOval(8,3,16,21,Path.Direction.CW); line(3,12,21,12); break;
            case TASKS:
                for(int y=5;y<=19;y+=7) { line(3,y,4,y+1,7,y-2); line(11,y,21,y); } break;
            case CHECK:
                path.addCircle(12,12,9,Path.Direction.CW); line(7,12,11,16,17,9); break;
            case CLOCK:
                path.addCircle(12,12,9,Path.Direction.CW); line(12,6,12,12,16,14); break;
            case SUN:
                path.addCircle(12,12,5,Path.Direction.CW);
                for(int i=0;i<8;i++) {
                    float x=(float)Math.cos(i*Math.PI/4), y=(float)Math.sin(i*Math.PI/4);
                    line(12+8*x,12+8*y,12+10*x,12+10*y);
                } break;
            case SETTINGS:
                line(3,7,6,7); line(11,7,21,7); line(3,17,13,17); line(18,17,21,17);
                path.addCircle(8.5f,7,2.5f,Path.Direction.CW); path.addCircle(15.5f,17,2.5f,Path.Direction.CW); break;
            case PLAY:
                p.setStyle(Paint.Style.FILL_AND_STROKE);
                line(6,4, 19,12, 6,20); path.close();
                break;
        }
    }
    private void line(float... points) {
        path.moveTo(points[0],points[1]);
        for (int i=2;i<points.length;i+=2) path.lineTo(points[i],points[i+1]);
    }
    private void box(float l,float t,float r,float b) { path.addRoundRect(l,t,r,b,1.5f,1.5f,Path.Direction.CW); }
    void color(int color) { if (p.getColor()!=color) { p.setColor(color); invalidateSelf(); } }
    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        canvas.save();
        canvas.translate(b.left,b.top);
        canvas.scale(b.width()/24f,b.height()/24f);
        if (track != 0) {
            int color = p.getColor();
            p.setColor(track);
            canvas.drawCircle(12,12,9,p);
            p.setColor(color);
        }
        canvas.drawPath(path,p);
        canvas.restore();
    }
    @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { p.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
