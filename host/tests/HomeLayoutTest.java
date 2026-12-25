package com.local.waylith.port;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.*;

public final class HomeLayoutTest {
    static void require(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        Map<String,Object> data=new HashMap<>();
        ClassLoader cl=HomeLayoutTest.class.getClassLoader();
        Object editor=Proxy.newProxyInstance(cl,new Class[]{SharedPreferences.Editor.class},(p,m,a)->{
            if (m.getName().startsWith("put")) data.put((String)a[0],a[1]);
            return p;
        });
        SharedPreferences prefs=(SharedPreferences) Proxy.newProxyInstance(cl,new Class[]{SharedPreferences.class},
            (p,m,a)->m.getName().equals("edit")?editor:data.getOrDefault(a[0],a[1]));
        HomeLayout layout=new HomeLayout(prefs);
        require(Arrays.equals(layout.visible(false),new int[]{0,1,2,3,4,5,6}));
        layout.sections.move(4,0);
        layout.cards.move(3,0);
        layout.wide|=8;
        require(data.isEmpty());
        for(int mask=0;mask<256;mask+=2){
            layout.hidden=mask;
            layout.save(prefs);
            HomeLayout read=new HomeLayout(prefs);
            require(read.sections.idAt(0)==3 && read.cards.idAt(0)==3 && read.full(3));
            for(boolean banner:new boolean[]{false,true}){
                int actual=0;
                for(int id:read.visible(banner))actual|=1<<id;
                require(actual==((banner?255:127)&~mask));
            }
        }
        layout.reset();
        layout.save(prefs);
        require(Arrays.equals(new HomeLayout(prefs).visible(true),new int[]{7,0,1,2,3,4,5,6}));
        System.out.println("PASS 256 visibility combinations, independent ordering, draft, width, reset");
    }
}
