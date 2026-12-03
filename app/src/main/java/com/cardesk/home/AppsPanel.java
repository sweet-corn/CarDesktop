package com.cardesk.home;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/** Paged launch grid; swipe gestures don't steal ordinary app taps. */
public final class AppsPanel {
    public static void show(Activity activity, String title, List<ResolveInfo> apps) {
        android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        boolean wide = metrics.widthPixels >= metrics.heightPixels;
        float scale = Math.min(metrics.widthPixels / (wide ? 1200f : 620f), metrics.heightPixels / 675f);
        int columns = wide ? 6 : 4, rows = 3;
        int capacity = columns * rows;
        List<ResolveInfo> entries = new ArrayList<>();
        for (ResolveInfo info : apps) if (info.activityInfo != null && !activity.getPackageName().equals(info.activityInfo.packageName)) entries.add(info);
        int count = Math.max(1, (entries.size() + capacity - 1) / capacity);
        Context context = new android.view.ContextThemeWrapper(activity, android.R.style.Theme_Material_Light_NoActionBar);
        Dialog dialog = new Dialog(context); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(context); panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(px(20, scale), px(10, scale), px(20, scale), px(10, scale));
        LinearLayout header = new LinearLayout(context); header.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = text(context, title, 22, scale); heading.setTypeface(null, Typeface.BOLD);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = control(context, "关闭", scale); close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close, new LinearLayout.LayoutParams(-2, px(34, scale))); panel.addView(header);
        SwipeGrid viewport = new SwipeGrid(context, px(46, scale));
        LinearLayout grid = new LinearLayout(context); grid.setOrientation(LinearLayout.VERTICAL);
        viewport.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        panel.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout footer = new LinearLayout(context); footer.setGravity(Gravity.CENTER);
        TextView previous = control(context, "‹  上一页", scale), next = control(context, "下一页  ›", scale);
        TextView indicator = text(context, "", 13, scale); indicator.setGravity(Gravity.CENTER);
        footer.addView(previous, new LinearLayout.LayoutParams(px(96, scale), -1));
        footer.addView(indicator, new LinearLayout.LayoutParams(px(105, scale), -1));
        footer.addView(next, new LinearLayout.LayoutParams(px(96, scale), -1));
        panel.addView(footer, new LinearLayout.LayoutParams(-1, px(34, scale)));
        int[] current = {0};
        Runnable render = () -> {
            grid.removeAllViews();
            indicator.setText((current[0] + 1) + " / " + count);
            enabled(previous, current[0] > 0); enabled(next, current[0] < count - 1);
            if (entries.isEmpty()) {
                TextView empty = text(context, "没有找到可启动的应用", 15, scale); empty.setGravity(Gravity.CENTER);
                grid.addView(empty, new LinearLayout.LayoutParams(-1, -1)); return;
            }
            for (int row = 0; row < rows; row++) {
                LinearLayout line = new LinearLayout(context);
                grid.addView(line, new LinearLayout.LayoutParams(-1, 0, 1));
                for (int col = 0; col < columns; col++) {
                    int index = current[0] * capacity + row * columns + col;
                    LinearLayout.LayoutParams tile = new LinearLayout.LayoutParams(0, -1, 1);
                    if (index >= entries.size()) line.addView(new android.view.View(context), tile);
                    else line.addView(appTile(activity, dialog, context, entries.get(index), scale), tile);
                }
            }
        };
        java.util.function.IntConsumer move = step -> {
            int target = Math.max(0, Math.min(count - 1, current[0] + step));
            if (target != current[0]) { current[0] = target; render.run(); }
        };
        previous.setOnClickListener(v -> move.accept(-1)); next.setOnClickListener(v -> move.accept(1)); viewport.move = move;
        if (count == 1) footer.setVisibility(android.view.View.GONE);
        render.run(); dialog.setContentView(panel); dialog.show();
        GlassDialog.style(dialog.getWindow(), panel, Math.round(metrics.widthPixels * (wide ? .73f : .91f)),
            Math.round(metrics.heightPixels * (wide ? .69f : .73f)), px(19, scale));
    }

    private static LinearLayout appTile(Activity activity, Dialog dialog, Context context, ResolveInfo info, float scale) {
        android.content.pm.PackageManager manager = activity.getPackageManager();
        LinearLayout tile = new LinearLayout(context); tile.setOrientation(LinearLayout.VERTICAL); tile.setGravity(Gravity.CENTER);
        tile.setBackgroundResource(android.R.drawable.list_selector_background);
        ImageView icon = new ImageView(context); icon.setImageDrawable(info.loadIcon(manager)); icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setPadding(px(4, scale), px(4, scale), px(4, scale), px(4, scale)); icon.setBackground(chip(0x80ffffff, px(12, scale)));
        tile.addView(icon, new LinearLayout.LayoutParams(px(48, scale), px(48, scale)));
        String name = info.loadLabel(manager).toString();
        TextView label = text(context, name, 14, scale); label.setGravity(Gravity.CENTER); label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END); label.setPadding(px(4, scale), px(4, scale), px(4, scale), 0);
        tile.addView(label, new LinearLayout.LayoutParams(-1, -2)); tile.setContentDescription(name);
        tile.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(info.activityInfo.packageName, info.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            try { activity.startActivity(intent); dialog.dismiss(); }
            catch (RuntimeException e) { Toast.makeText(activity, "启动失败，请检查应用是否可用", Toast.LENGTH_SHORT).show(); }
        });
        return tile;
    }
    private static final class SwipeGrid extends FrameLayout {
        private final int distance;
        private float x, y;
        private boolean valid;
        java.util.function.IntConsumer move;
        SwipeGrid(Context context, int distance) { super(context); this.distance = distance; }
        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) { x = e.getX(); y = e.getY(); valid = true; }
            if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) valid = false;
            return action == MotionEvent.ACTION_MOVE && valid && horizontal(e, distance / 2f);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) valid = false;
            if (action == MotionEvent.ACTION_UP && valid && move != null && horizontal(e, distance)) move.accept(e.getX() < x ? 1 : -1);
            return true;
        }
        private boolean horizontal(MotionEvent e, float min) {
            float dx = Math.abs(e.getX() - x); return dx >= min && dx > 1.5f * Math.abs(e.getY() - y);
        }
    }
    private static void enabled(TextView view, boolean enabled) { view.setEnabled(enabled); view.setAlpha(enabled ? 1f : .45f); }
    private static TextView control(Context context, String value, float scale) {
        TextView view = text(context, value, 14, scale); view.setGravity(Gravity.CENTER); view.setTextColor(0xff205faa);
        view.setPadding(px(12, scale), 0, px(12, scale), 0); view.setBackground(chip(0xb9e2efff, px(10, scale))); return view;
    }
    private static GradientDrawable chip(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable(); drawable.setColor(color); drawable.setCornerRadius(radius); return drawable;
    }
    private static int px(float value, float scale) { return Math.max(1, Math.round(value * scale)); }
    private static TextView text(Context context, String value, int size, float scale) {
        TextView view = new TextView(context); view.setText(value); view.setTextColor(0xff26354a);
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * scale * context.getResources().getConfiguration().fontScale); return view;
    }
}
