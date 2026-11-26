package com.cardesk.home;

import java.util.Locale;

/** Distinguish explicit secondary-display rejection from an ordinary launch failure. */
final class MapLaunchResult {
    private MapLaunchResult() { }
    static boolean unsupported(String result) {
        if (result == null) return false;
        String text = result.toLowerCase(Locale.ROOT);
        return (text.contains("display") && (text.contains("not support") || text.contains("doesn't support")
            || text.contains("unsupported on ")))
            || (text.contains("显示屏") && text.contains("不支持"));
    }
    static boolean accepted(String result) {
        if (result == null || unsupported(result)) return false;
        String output = result.trim();
        if (!output.equals("MAP_RESULT:0") && !output.endsWith("\nMAP_RESULT:0")) return false;
        String text = result.toLowerCase(Locale.ROOT);
        return !text.contains("error") && !text.contains("exception") && !text.contains("permission denial");
    }
}
