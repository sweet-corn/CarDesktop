package com.cardesk.home;

import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** The built-in background is always slot zero. Entries retain their document URIs. */
final class WallpaperLibrary {
    static final class Entry {
        final String uri;
        final boolean video;
        Entry(String uri, boolean video) { this.uri = uri; this.video = video; }
    }
    private final SharedPreferences prefs;
    private final List<Entry> custom = new ArrayList<>();
    private int index;

    WallpaperLibrary(SharedPreferences prefs) {
        this.prefs = prefs;
        String stored = prefs.getString("wallpaper_library", null);
        if (stored == null) {
            String legacy = prefs.getString("wallpaper", "");
            if (!legacy.isEmpty()) add(legacy, prefs.getBoolean("video_wallpaper", false));
            return;
        }
        try {
            JSONArray entries = new JSONArray(stored);
            for (int i = 0; i < entries.length(); i++) {
                JSONObject item = entries.optJSONObject(i);
                if (item != null && !item.optString("uri").isEmpty())
                    custom.add(new Entry(item.getString("uri"), item.optBoolean("video")));
            }
            index = Math.max(0, Math.min(custom.size(), prefs.getInt("wallpaper_index", 0)));
        } catch (org.json.JSONException ignored) { }
    }
    int size() { return custom.size() + 1; }
    int index() { return index; }
    Entry current() { return index == 0 ? null : custom.get(index - 1); }
    boolean move(int step) {
        if (size() < 2) return false;
        select(Math.floorMod(index + step, size())); return true;
    }
    void selectDefault() { select(0); }
    private void select(int target) { index = target; prefs.edit().putInt("wallpaper_index", index).apply(); }
    void add(String uri, boolean video) {
        for (int i = 0; i < custom.size(); i++) if (custom.get(i).uri.equals(uri)) { select(i + 1); return; }
        custom.add(new Entry(uri, video)); index = custom.size(); save();
    }
    Entry removeCurrent() {
        if (index == 0) return null;
        Entry removed = custom.remove(index - 1);
        index = Math.min(index, custom.size()); save(); return removed;
    }
    private void save() {
        JSONArray entries = new JSONArray();
        try {
            for (Entry item : custom) entries.put(new JSONObject().put("uri", item.uri).put("video", item.video));
        } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
        prefs.edit().putString("wallpaper_library", entries.toString()).putInt("wallpaper_index", index)
            .remove("wallpaper").remove("video_wallpaper").apply();
    }
}
