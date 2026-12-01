package com.cardesk.home;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class WallpaperLibraryTest {
    private SharedPreferences preferences(Map<String, Object> values) {
        SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class[]{SharedPreferences.Editor.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "putString": case "putInt": case "putBoolean": values.put((String) args[0], args[1]); return proxy;
                    case "remove": values.remove(args[0]); return proxy;
                    case "apply": return null;
                    case "commit": return true;
                    default: throw new UnsupportedOperationException(method.getName());
                }
            });
        return (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{SharedPreferences.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getString": case "getBoolean": case "getInt": return values.getOrDefault(args[0], args[1]);
                    case "edit": return editor;
                    default: throw new UnsupportedOperationException(method.getName());
                }
            });
    }
    @Test public void migratesLegacyAndCyclesWithoutDuplicates() {
        Map<String, Object> values = new HashMap<>();
        values.put("wallpaper", "content://old"); values.put("video_wallpaper", true);
        SharedPreferences prefs = preferences(values);
        WallpaperLibrary library = new WallpaperLibrary(prefs);
        assertEquals(2, library.size()); assertTrue(library.current().video);
        library.add("content://image", false); library.add("content://old", true);
        assertEquals(3, library.size()); assertEquals("content://old", library.current().uri);
        assertTrue(library.move(-1)); assertNull(library.current());
        assertTrue(library.move(-1)); assertEquals("content://image", library.current().uri);
        assertEquals("content://image", library.removeCurrent().uri);
        WallpaperLibrary reloaded = new WallpaperLibrary(prefs);
        assertEquals(2, reloaded.size()); assertEquals("content://old", reloaded.current().uri);
    }
    @Test public void builtInWallpaperCannotBeRemoved() {
        WallpaperLibrary library = new WallpaperLibrary(preferences(new HashMap<>()));
        assertFalse(library.move(1)); assertNull(library.removeCurrent());
        library.add("content://picture", false); library.selectDefault();
        assertNull(library.removeCurrent()); assertEquals(2, library.size());
    }
}
