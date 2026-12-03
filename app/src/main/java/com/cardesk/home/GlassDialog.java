package com.cardesk.home;

import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

/** Uses platform blur where available; older firmware gets a readable glass tint. */
final class GlassDialog {
    private GlassDialog() { }

    static void style(Window window, View panel, int width, int height, int radius) {
        if (window == null) return;
        WindowManager wm = panel.getContext().getSystemService(WindowManager.class);
        boolean blur = Build.VERSION.SDK_INT >= 31 && wm != null && wm.isCrossWindowBlurEnabled();
        window.setBackgroundDrawable(frame(radius, blur ? 0xbff7fbff : 0xecf9fcff, blur ? 0xcbe1edfb : 0xe4e3edf9));
        // The outline clips content without adding a second opaque background.
        panel.setBackground(frame(radius, 0x00ffffff, 0x00ffffff)); panel.setClipToOutline(true);
        if (blur) window.setBackgroundBlurRadius(Math.max(16, radius * 3));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        WindowManager.LayoutParams params = window.getAttributes();
        params.width = width; params.height = height; params.dimAmount = .16f;
        window.setAttributes(params);
    }

    private static GradientDrawable frame(int radius, int start, int end) {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{start, end});
        drawable.setCornerRadius(radius);
        if ((start >>> 24) != 0) drawable.setStroke(1, 0xdfffffff);
        return drawable;
    }
}
