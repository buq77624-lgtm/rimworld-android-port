package com.local.waylith.port;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

public final class DisplayPreferencesTest {
    private static void require(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        Map<String,Object> data=new HashMap<>();
        ClassLoader cl=DisplayPreferencesTest.class.getClassLoader();
        Object editor=Proxy.newProxyInstance(cl,new Class[]{SharedPreferences.Editor.class},(p,m,a)->{
            if (m.getName().startsWith("put")) data.put((String)a[0],a[1]);
            if ("remove".equals(m.getName())) data.remove(a[0]);
            return p;
        });
        SharedPreferences prefs=(SharedPreferences)Proxy.newProxyInstance(cl,new Class[]{SharedPreferences.class},
            (p,m,a)->m.getName().equals("edit")?editor:data.getOrDefault(a[0],a[1]));
        data.put("ui_style","ba");
        data.put("dark_theme",true);
        require(ThemeMode.read(prefs));
        ThemeMode.select(prefs,"default");
        require(!ThemeMode.read(prefs));
        ThemeMode.select(prefs,"ba");
        require(ThemeMode.read(prefs));
        ThemeMode.select(prefs,"gemini");
        require(!ThemeMode.read(prefs));
        ThemeMode.save(prefs,"gemini",true);
        ThemeMode.select(prefs,"default");
        require(!ThemeMode.read(prefs));
        ThemeMode.select(prefs,"gemini");
        require(ThemeMode.read(prefs));
        require(GameArea.parse("broken").full());
        require(GameArea.parse("-1,999").encode().equals("0,24"));
        require(GameArea.inner(1600,8)==1472 && GameArea.inner(720,12)==634);
        for(int i=0;i<=GameArea.MAX;i++) {
            GameArea area=new GameArea(i,GameArea.MAX-i);
            require(GameArea.parse(area.encode()).encode().equals(area.encode()));
            for(int size:new int[]{320,720,1081,1440,2400}) {
                int inner=GameArea.inner(size,i);
                require(inner>0 && inner<=size && (size-inner)%2==0);
            }
        }
        System.out.println("PASS independent style preferences, legacy migration and game window bounds");
    }
}
