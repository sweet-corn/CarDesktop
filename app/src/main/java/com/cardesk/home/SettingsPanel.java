package com.cardesk.home;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Categories, options and inline detail; no grid of setting cards. */
public final class SettingsPanel {
    private static final int INK = 0xff26354a, MUTED = 0xff52657d, BLUE = 0xff205faa;
    private static final class Item {
        final String title;
        final Function<LinearLayout, Runnable> show;
        Item(String title, Function<LinearLayout, Runnable> show) { this.title = title; this.show = show; }
    }
    private final Context context;
    private final Dialog dialog;
    private final SharedPreferences prefs;
    private final Runnable rebuild;
    private final List<String> categories = new ArrayList<>();
    private final List<List<Item>> pages = new ArrayList<>();
    private final List<TextView> tabs = new ArrayList<>(), options = new ArrayList<>();
    private final float scale;
    private LinearLayout menu, detail;
    private ScrollView menuScroll, detailScroll;
    private Runnable cleanup;
    private Runnable dismissed = () -> { };

    public SettingsPanel(Activity activity, SharedPreferences prefs, Runnable rebuild) {
        this.prefs = prefs; this.rebuild = rebuild;
        context = new android.view.ContextThemeWrapper(activity, android.R.style.Theme_Material_Light_NoActionBar);
        dialog = new Dialog(context); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        scale = Math.min(metrics.widthPixels / 1200f, metrics.heightPixels / 675f);
    }
    int dp(float n) { return Math.max(1, Math.round(n * scale)); }
    private GradientDrawable background(int color, int radius) {
        GradientDrawable shape = new GradientDrawable(); shape.setColor(color); shape.setCornerRadius(dp(radius)); return shape;
    }
    TextView label(String value, int size, int color) {
        TextView view = new TextView(context); view.setText(value);
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * scale * context.getResources().getConfiguration().fontScale);
        view.setTextColor(color); return view;
    }
    TextView button(String name, Runnable action) {
        TextView view = label(name, 15, BLUE); view.setGravity(Gravity.CENTER);
        view.setPadding(dp(14), dp(9), dp(14), dp(9)); view.setMinHeight(dp(34));
        view.setBackground(background(0xffe5efff, 9)); view.setOnClickListener(v -> action.run());
        return view;
    }
    public void category(String name) { categories.add(name); pages.add(new ArrayList<>()); }
    void inline(String title, Function<LinearLayout, Runnable> show) { pages.get(pages.size() - 1).add(new Item(title, show)); }
    private void description(LinearLayout parent, String value) {
        TextView view = label(value, 14, MUTED); view.setPadding(0, 0, 0, dp(12)); parent.addView(view);
    }
    public void action(String title, String description, String button, Runnable action) {
        inline(title, parent -> { description(parent, description); parent.addView(button(button, action), new LinearLayout.LayoutParams(-2, -2)); return null; });
    }
    void dismiss() { dialog.dismiss(); }
    void onDismiss(Runnable callback) { dismissed = callback; }
    public void toggle(String title, String description, String key, boolean fallback) {
        inline(title, parent -> {
            description(parent, description);
            Switch control = new Switch(context); control.setShowText(false);
            control.setTextOn("已开启"); control.setTextOff("已关闭");
            control.setText(prefs.getBoolean(key, fallback) ? "已开启" : "已关闭");
            control.setChecked(prefs.getBoolean(key, fallback));
            control.setOnCheckedChangeListener((v, enabled) -> {
                control.setText(enabled ? "已开启" : "已关闭"); prefs.edit().putBoolean(key, enabled).apply(); rebuild.run();
            });
            parent.addView(control, new LinearLayout.LayoutParams(-1, -2)); return null;
        });
    }
    private void clearDetail() {
        if (cleanup != null) { cleanup.run(); cleanup = null; }
        detail.removeAllViews();
    }
    private void highlight(List<TextView> rows, int selection) {
        for (int i = 0; i < rows.size(); i++) {
            TextView row = rows.get(i); row.setSelected(i == selection); row.setTextColor(i == selection ? BLUE : INK);
            row.setBackground(i == selection ? background(0xffe5efff, 8) : null);
        }
    }
    private TextView row(String title) {
        TextView row = label(title, 15, INK); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(9), dp(5), dp(8), dp(5)); row.setMinHeight(dp(34)); return row;
    }
    private void selectCategory(int index) {
        highlight(tabs, index); options.clear(); menu.removeAllViews(); menuScroll.scrollTo(0, 0);
        List<Item> items = pages.get(index);
        for (int i = 0; i < items.size(); i++) {
            final int selection = i;
            TextView row = row(items.get(i).title); menu.addView(row); options.add(row);
            row.setOnClickListener(v -> selectItem(items, selection));
        }
        if (!items.isEmpty()) selectItem(items, 0); else clearDetail();
    }
    private void selectItem(List<Item> items, int index) {
        highlight(options, index); clearDetail(); detailScroll.scrollTo(0, 0);
        Item item = items.get(index);
        TextView heading = label(item.title, 19, INK); heading.setTypeface(null, Typeface.BOLD);
        heading.setPadding(0, 0, 0, dp(9)); detail.addView(heading);
        cleanup = item.show.apply(detail);
    }
    private LinearLayout column(LinearLayout body, float weight, int color) {
        ScrollView scroll = new ScrollView(context); scroll.setFillViewport(true); scroll.setBackgroundColor(color);
        LinearLayout content = new LinearLayout(context); content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(9), dp(8), dp(9), dp(10));
        scroll.addView(content); body.addView(scroll, new LinearLayout.LayoutParams(0, -1, weight)); return content;
    }
    private void divider(LinearLayout body) {
        View line = new View(context); line.setBackgroundColor(0xffdfe6ef); body.addView(line, new LinearLayout.LayoutParams(dp(1), -1));
    }
    public void show() {
        LinearLayout panel = new LinearLayout(context); panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(background(0xfffbfcff, 14)); panel.setClipToOutline(true);
        LinearLayout header = new LinearLayout(context); header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(4), dp(8), dp(4));
        TextView title = label("设置", 20, INK); title.setTypeface(null, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(button("关闭", this::dismiss)); panel.addView(header, new LinearLayout.LayoutParams(-1, -2));
        View separator = new View(context); separator.setBackgroundColor(0xffdfe6ef); panel.addView(separator, new LinearLayout.LayoutParams(-1, dp(1)));
        LinearLayout body = new LinearLayout(context); panel.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout navigation = column(body, 21, 0xffeef3fa);
        for (int i = 0; i < categories.size(); i++) {
            final int index = i;
            TextView row = row(categories.get(i)); navigation.addView(row); tabs.add(row); row.setOnClickListener(v -> selectCategory(index));
        }
        divider(body); menu = column(body, 30, 0xfff5f8fc); menuScroll = (ScrollView) menu.getParent();
        divider(body); detail = column(body, 49, 0xfffbfcff); detailScroll = (ScrollView) detail.getParent();
        detail.setPadding(dp(14), dp(12), dp(14), dp(10));
        dialog.setContentView(panel); selectCategory(0);
        dialog.setOnDismissListener(d -> { clearDetail(); dismissed.run(); }); dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes(); params.dimAmount = .23f;
            android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            boolean wide = metrics.widthPixels >= metrics.heightPixels;
            params.width = Math.round(metrics.widthPixels * (wide ? .60f : .90f));
            params.height = Math.round(metrics.heightPixels * (wide ? .72f : .62f));
            window.setAttributes(params);
        }
    }
}
