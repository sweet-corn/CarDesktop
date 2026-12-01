package com.cardesk.home;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.io.InputStream;

/** Independent implementation based on the observed layout, not the original app's code. */
public class MainActivity extends Activity {
    private static final int PICK_WALLPAPER = 101;
    private SharedPreferences prefs;
    private FrameLayout root;
    private LinearLayout clockBlock;
    private ImageView wallpaper;
    private VideoView videoWallpaper;
    private WallpaperLibrary wallpapers;
    private int wallpaperGeneration;
    private final java.util.concurrent.ExecutorService wallpaperWorker = java.util.concurrent.Executors.newSingleThreadExecutor();
    private java.util.concurrent.Future<?> wallpaperLoad;
    private static final int PICK_VIDEO = 102;
    private static final int INK = 0xff273541;
    private static final String[] CARD_NAMES = {"导航", "音乐", "车辆", "常用应用", "行程", "胎压", "全部应用"};
    private static final String DEFAULT_CARD_ORDER = "导航,音乐,车辆,常用应用,行程,胎压,全部应用";
    private static final int FAVORITE_LIMIT = 4;
    private static final int ACCENT = 0xff245eaa;
    private boolean active;
    private boolean buildingHome;
    private float homeScale = 1f;
    private MusicSession musicSession;
    private ImageView albumArt;
    private ImageView musicAppIcon;
    private TextView musicTitle;
    private TextView playButton;
    private TextView previousButton, nextButton;
    private TextView topMusic;
    private boolean musicAuthorizationPending;
    private boolean musicAutoAuthorizationAttempted;
    private enum MusicCommand { PREVIOUS, PLAY_PAUSE, NEXT }
    private MusicCommand pendingMusicCommand;
    private int musicCommandGeneration;
    private final android.os.Handler musicHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private TextView speedLabel;
    private SpeedMonitor speedMonitor;
    private String speedText = "-- km/h · GPS未连接";
    private String vehicleSpeedProbe = "尚未检查";
    private VehicleBridge vehicleBridge;
    private final TextView[] tyreReadings = new TextView[4];
    private TextView tripDistance, tripElectric, tripFuel, vehicleDataStatus;
    private AdbConnectionManager adbConnection;
    private static final String SPLIT_FULL_MUSIC = "split_full_music";
    private EmbeddedAppView embeddedMap, embeddedMusic;
    private boolean splitOpen;
    private Intent splitTarget, interruptedSplit;
    private boolean splitMapSettled;
    private final android.os.Handler splitHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable releaseStoppedSplit = () -> {
        if (!splitOpen) return;
        // If opening the map sent CarDesk off screen, don't launch that same map again on return.
        interruptedSplit = !splitMapSettled ? splitTarget : null;
        closeEmbeddedMap(); restoreDesktopOnResume = true;
    };
    private boolean restoreDesktopOnResume;
    private TextView climateStatus;
    private final android.content.BroadcastReceiver musicUpdates = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context context, Intent intent) {
            if (active && musicSession != null) musicSession.refresh();
        }
    };
    private boolean musicReceiverRegistered;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        wallpapers = new WallpaperLibrary(prefs);
        musicSession = new MusicSession(this, this::updateMusic);
        vehicleBridge = new VehicleBridge(this::updateVehicleCards);
        adbConnection = new AdbConnectionManager(this, vehicleBridge);
        adbConnection.onAuthenticated(this::maybeAuthorizeMusic);
        speedMonitor = new SpeedMonitor(this, value -> { speedText = value; if (speedLabel != null) speedLabel.setText(formatSpeed(value)); });
        java.util.concurrent.ExecutorService probe = java.util.concurrent.Executors.newSingleThreadExecutor();
        probe.execute(() -> {
            String result = SpeedMonitor.probeVehicleApi(getApplicationContext());
            runOnUiThread(() -> vehicleSpeedProbe = result);
        });
        probe.shutdown();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemBars();
        buildHome();
        // One attempt on launch; the system owns the RSA authorization prompt.
        if (prefs.getBoolean("adb_auto", true)) {
            adbConnection.connectOnLaunch(adbHost(), adbPort());
        }
    }

    private void hideSystemBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        rebuildHome();
    }

    private int dp(float value) { return (int) (value * (buildingHome ? homeScale : getResources().getDisplayMetrics().density) + .5f); }
    private GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    private void widgetSurface(View card, int width) {
        GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{0xfaffffff, 0xe5e9f1fb});
        glass.setCornerRadius(dp(20)); glass.setStroke(Math.max(1, dp(1)), 0xeaffffff);
        card.setBackground(glass); card.setElevation(dp(2));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(width), dp(94));
        params.setMargins(dp(4), 0, dp(4), 0); card.setLayoutParams(params);
    }
    private TextView text(String value, int size, int color) {
        TextView t = new TextView(this); t.setText(value);
        if (buildingHome) t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * homeScale * getResources().getConfiguration().fontScale);
        else t.setTextSize(size);
        t.setTextColor(color); return t;
    }
    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
    private CharSequence formatSpeed(String value) {
        int split = value.indexOf(" km/h");
        if (split < 0) return value;
        String number = value.substring(0, split);
        String suffix = value.substring(split).trim().replace(" · ", "\n");
        android.text.SpannableString result = new android.text.SpannableString(number + "\n" + suffix);
        result.setSpan(new android.text.style.RelativeSizeSpan(.31f), number.length() + 1, result.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        result.setSpan(new android.text.style.StyleSpan(Typeface.NORMAL), number.length() + 1, result.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return result;
    }
    private FrameLayout.LayoutParams position(int width, int height, int gravity, int left, int top, int right, int bottom) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(width < 0 ? width : dp(width), height < 0 ? height : dp(height), gravity);
        p.setMargins(dp(left), dp(top), dp(right), dp(bottom)); return p;
    }

    private void buildHome() {
        climateStatus = null;
        java.util.Arrays.fill(tyreReadings, null);
        tripDistance = null; tripElectric = null; tripFuel = null; vehicleDataStatus = null;
        albumArt = null; musicAppIcon = null; musicTitle = null; playButton = null; previousButton = null; nextButton = null;
        // Use a 1200 x 675 design canvas, independent of the phone/car density.
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        homeScale = Math.min(metrics.widthPixels / 1200f, metrics.heightPixels / 675f);
        buildingHome = true;
        root = new FrameLayout(this);
        root.setBackground(new WallpaperDrawable());
        wallpaper = new ImageView(this); wallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(wallpaper, new FrameLayout.LayoutParams(-1, -1));
        videoWallpaper = new VideoView(this);
        root.addView(videoWallpaper, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        restoreWallpaper();
        View wallpaperGesture = new View(this);
        float[] swipeStart = new float[2];
        boolean[] swipeAllowed = {false};
        android.view.GestureDetector detector = new android.view.GestureDetector(this, new android.view.GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(android.view.MotionEvent event) { return true; }
            @Override public void onLongPress(android.view.MotionEvent event) {
                if (swipeAllowed[0]) { swipeAllowed[0] = false; showSettings(); }
            }
        });
        wallpaperGesture.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                swipeStart[0] = event.getX(); swipeStart[1] = event.getY(); swipeAllowed[0] = true;
            } else if (action == android.view.MotionEvent.ACTION_POINTER_DOWN || action == android.view.MotionEvent.ACTION_CANCEL) {
                swipeAllowed[0] = false;
            }
            detector.onTouchEvent(event);
            if (action == android.view.MotionEvent.ACTION_UP && swipeAllowed[0]) {
                swipeAllowed[0] = false;
                float x = event.getX() - swipeStart[0], y = event.getY() - swipeStart[1];
                if (Math.abs(x) >= dp(64) && Math.abs(x) >= Math.abs(y) * 1.5f) {
                    if (wallpapers.move(x < 0 ? 1 : -1)) {
                        restoreWallpaper(); toast("壁纸 " + (wallpapers.index() + 1) + " / " + wallpapers.size());
                    } else toast("在壁纸设置中添加图片或视频后即可滑动切换");
                }
            }
            return true;
        });
        root.addView(wallpaperGesture, new FrameLayout.LayoutParams(-1, -1));

        clockBlock = new LinearLayout(this); clockBlock.setOrientation(LinearLayout.VERTICAL); clockBlock.setGravity(Gravity.CENTER_HORIZONTAL);
        TextClock clock = new TextClock(this); clock.setFormat12Hour("HH:mm"); clock.setFormat24Hour("HH:mm"); clock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 72 * homeScale); clock.setTextColor(Color.WHITE); clock.setShadowLayer(dp(4), dp(2), dp(2), 0x80000000);
        TextClock date = new TextClock(this); date.setFormat12Hour("yyyy年MM月dd日 EEEE"); date.setFormat24Hour("yyyy年MM月dd日 EEEE"); date.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 18 * homeScale); date.setTextColor(0xccffffff);
        clockBlock.addView(clock); clockBlock.addView(date); clockBlock.setVisibility(prefs.getBoolean("clock", true) ? View.VISIBLE : View.GONE);
        root.addView(clockBlock, position(-2, -2, Gravity.TOP | Gravity.START, 270, 80, 0, 0));

        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL); top.setPadding(dp(12), 0, dp(12), 0);
        TextClock smallClock = new TextClock(this); smallClock.setFormat12Hour("HH:mm"); smallClock.setFormat24Hour("HH:mm"); smallClock.setTextColor(INK); smallClock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 16 * homeScale);
        top.addView(smallClock); topMusic = text("   ♫  音乐未连接", 12, INK); topMusic.setSingleLine(true); topMusic.setEllipsize(android.text.TextUtils.TruncateAt.END); top.addView(topMusic, new LinearLayout.LayoutParams(0, -2, 1));
        TextView status = text("状态栏", 12, INK); status.setOnClickListener(v -> showSettings()); top.addView(status);
        if (prefs.getBoolean("top_bar", true)) root.addView(top, position(-1, 36, Gravity.TOP, 0, 0, 0, 0));
        speedLabel = text(speedText, 44, INK); speedLabel.setGravity(Gravity.CENTER);
        speedLabel.setTypeface(null, Typeface.BOLD);
        speedLabel.setPadding(dp(12), dp(8), dp(12), dp(8));
        speedLabel.setBackground(shape(0xddeff6fc, 16));
        speedLabel.setText(formatSpeed(speedText));
        speedLabel.setOnClickListener(v -> requestSpeedPermission());
        if (prefs.getBoolean("show_speed", true)) root.addView(speedLabel, position(220, 140, Gravity.TOP | Gravity.START, 24, 80, 0, 0));

        HorizontalScrollView scroll = new HorizontalScrollView(this); scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout cards = new LinearLayout(this); cards.setPadding(dp(8), dp(7), dp(8), dp(7)); cards.setGravity(Gravity.CENTER_VERTICAL);
        scroll.addView(cards); root.addView(scroll, position(-1, 108, Gravity.BOTTOM, 0, 0, 0, prefs.getBoolean("bottom_bar", true) ? 48 : 0));
        for (String name : cardOrder()) if (prefs.getBoolean("card_" + name, true)) cards.addView(makeHomeCard(name));
        if (prefs.getBoolean("bottom_bar", true)) root.addView(makeBottomBar(), position(-1, 44, Gravity.BOTTOM, 8, 0, 8, 3));
        setContentView(root);
        buildingHome = false;
        updateMusic();
        updateVehicleCards();
    }

    private List<String> cardOrder() {
        List<String> result = new ArrayList<>();
        boolean hasSavedOrder = prefs.contains("card_order");
        String saved = prefs.getString("card_order", DEFAULT_CARD_ORDER);
        // Older layouts used 常用应用 for the all-apps button, not the new favorites widget.
        if (!prefs.getBoolean("favorite_card_migrated", false)) {
            List<String> order = new ArrayList<>(java.util.Arrays.asList(saved.split(",")));
            if (hasSavedOrder) {
                order.remove("常用应用"); order.remove("全部应用"); order.add("全部应用");
                order.add(Math.min(3, order.size()), "常用应用");
            }
            SharedPreferences.Editor edit = prefs.edit().putBoolean("favorite_card_migrated", true)
                .putString("card_order", android.text.TextUtils.join(",", order));
            if (prefs.contains("card_常用应用")) edit.putBoolean("card_全部应用", prefs.getBoolean("card_常用应用", true)).remove("card_常用应用");
            edit.apply(); saved = prefs.getString("card_order", "");
        }
        for (String name : saved.split(","))
            for (String valid : CARD_NAMES) if (valid.equals(name) && !result.contains(name)) result.add(name);
        for (String name : CARD_NAMES) if (!result.contains(name)) result.add(name);
        return result;
    }

    private View makeHomeCard(String name) {
        switch (name) {
            case "导航": return navigationCard();
            case "音乐": return musicCard();
            case "车辆": return card("vehicle", "车辆", "车控尚未连接", () -> toast("车机接口尚未接入"));
            case "行程": return tripCard();
            case "胎压": return tyreCard();
            case "常用应用": return favoriteCard();
            default: return allAppsCard();
        }
    }

    private LinearLayout dataCard(int width) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(7), dp(12), dp(7)); widgetSurface(box, width);
        box.setOnClickListener(v -> showVehicleBridge());
        box.setOnLongClickListener(v -> { showCardEditor(); return true; }); return box;
    }
    private View tyreCard() {
        LinearLayout box = dataCard(150); box.setOrientation(LinearLayout.HORIZONTAL); box.setGravity(Gravity.CENTER);
        box.setContentDescription("四轮胎压，单位千帕，点击查看诊断");
        for (int side = 0; side < 2; side++) {
            if (side == 1) {
                ImageView car = new ImageView(this); car.setImageDrawable(new CarTopDrawable());
                car.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                box.addView(car, new LinearLayout.LayoutParams(dp(37), dp(70)));
            }
            LinearLayout column = new LinearLayout(this); column.setOrientation(LinearLayout.VERTICAL);
            for (int axle = 0; axle < 2; axle++) {
                TextView value = text("--", 16, ACCENT); value.setGravity(Gravity.CENTER); value.setTypeface(null, Typeface.BOLD);
                value.setSingleLine(true); tyreReadings[axle * 2 + side] = value;
                column.addView(value, new LinearLayout.LayoutParams(-1, 0, 1));
            }
            box.addView(column, new LinearLayout.LayoutParams(0, dp(70), 1));
        }
        return box;
    }
    private View tripCard() {
        LinearLayout box = dataCard(176);
        tripDistance = text("本次里程  -- km", 13, INK); box.addView(tripDistance);
        tripElectric = text("最近电耗  -- kWh/100km", 13, INK); box.addView(tripElectric);
        tripFuel = text("最近油耗  -- L/100km", 13, INK); box.addView(tripFuel);
        vehicleDataStatus = text("未连接", 10, 0xff526472); vehicleDataStatus.setSingleLine(true); box.addView(vehicleDataStatus);
        return box;
    }
    private void updateVehicleCards() {
        org.json.JSONObject data = vehicleBridge.data();
        String[] positions = {"左前", "右前", "左后", "右后"};
        for (int i = 0; i < 4; i++) if (tyreReadings[i] != null) {
            String value = VehicleCards.pressure(data, i + 1);
            tyreReadings[i].setText(value);
            tyreReadings[i].setContentDescription(positions[i] + ("--".equals(value) ? "胎压暂无数据" : "胎压 " + value + " 千帕"));
        }
        String distance = VehicleCards.number(data, "trip_distance_raw", 0, 10000);
        String electric = VehicleCards.number(data, "electric_recent_raw", -99.9, 99.9);
        String fuel = VehicleCards.number(data, "fuel_recent_raw", 0, 51.1);
        if (tripDistance != null) tripDistance.setText("本次里程  " + distance + " km");
        if (tripElectric != null) tripElectric.setText("最近电耗  " + electric + " kWh/100km");
        if (tripFuel != null) tripFuel.setText("最近油耗  " + fuel + " L/100km");
        if (vehicleDataStatus != null) vehicleDataStatus.setText(VehicleCards.permissionDenied(data, "trip_distance_raw") ? "本次里程未授权 · 点击诊断"
            : data == null ? "无快照 · 点击诊断"
            : "--".equals(distance) && "--".equals(electric) && "--".equals(fuel) ? "行程接口无有效值 · 点击诊断" : "车辆行程数据 · 点击诊断");
        if (climateStatus != null) climateStatus.setText("空调  " + climateSummary(data));
    }

    private View navigationCard() {
        LinearLayout group = new LinearLayout(this); group.setGravity(Gravity.CENTER);
        widgetSurface(group, 176);
        String[] icons = {"⌕", "⌂", "P"}; String[] labels = {"搜索", "回家", "停车场"};
        for (int i = 0; i < labels.length; i++) {
            LinearLayout item = new LinearLayout(this); item.setOrientation(LinearLayout.VERTICAL); item.setGravity(Gravity.CENTER);
            TextView icon = text(icons[i], 26, INK); icon.setGravity(Gravity.CENTER); item.addView(icon);
            TextView label = text(labels[i], 12, INK); label.setGravity(Gravity.CENTER); item.addView(label);
            final int index = i;
            item.setOnClickListener(v -> {
                if (index != 0) toast("当前仅打开地图；目的地快捷导航尚未接入");
                chooseNavigation();
            });
            item.setOnLongClickListener(v -> { selectNavigation(); return true; });
            group.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
        }
        TextView split = text("3:7", 14, ACCENT); split.setGravity(Gravity.CENTER);
        split.setContentDescription("打开导航和音乐 3 比 7 分屏"); split.setOnClickListener(v -> openCustomSplit());
        group.addView(split, new LinearLayout.LayoutParams(0, -1, 1));
        group.setOnLongClickListener(v -> { selectNavigation(); return true; });
        return group;
    }

    private View makeBottomBar() {
        LinearLayout bar = new LinearLayout(this); bar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable dock = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xeef7fbff, 0xdde6eef9});
        dock.setCornerRadius(dp(20)); dock.setStroke(Math.max(1, dp(1)), 0xccffffff); bar.setBackground(dock);
        LinearLayout system = new LinearLayout(this); system.setGravity(Gravity.CENTER_VERTICAL);
        String[] systemNames = {"返回", "主页", "多任务", "应用"};
        for (String name : systemNames) {
            FrameLayout button = new FrameLayout(this);
            ImageView icon = new ImageView(this); icon.setImageDrawable(new NavIconDrawable(name));
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            button.addView(icon, new FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER));
            button.setContentDescription(name);
            button.setBackgroundResource(android.R.drawable.list_selector_background);
            button.setOnClickListener(v -> {
                if ("应用".equals(name)) { showApps("所有应用"); return; }
                if ("主页".equals(name)) { toast("已在桌面"); return; }
                if ("多任务".equals(name)) { openSystemRecents(); return; }
                int action = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK;
                if (!NavigationAccessibilityService.navigate(action)) {
                    if (NavigationAccessibilityService.isConnected()) toast("当前系统不支持此导航操作");
                    else requestNavigationAccess();
                }
            });
            system.addView(button, new LinearLayout.LayoutParams(0, -1, 1));
        }
        bar.addView(system, new LinearLayout.LayoutParams(0, -1, .24f));
        climateStatus = text("空调  --", 15, INK); climateStatus.setGravity(Gravity.CENTER);
        climateStatus.setBackgroundResource(android.R.drawable.list_selector_background);
        climateStatus.setOnClickListener(v -> showClimateControls());
        bar.addView(climateStatus, new LinearLayout.LayoutParams(0, -1, .52f));
        LinearLayout shortcuts = new LinearLayout(this); shortcuts.setGravity(Gravity.CENTER_VERTICAL);
        for (String name : navOrder()) {
            if (!prefs.getBoolean("nav_" + name, true)) continue;
            String custom = prefs.getString("nav_app_label_" + name, name);
            LinearLayout button = new LinearLayout(this); button.setGravity(Gravity.CENTER);
            button.setBackgroundResource(android.R.drawable.list_selector_background); button.setContentDescription(custom);
            String component = prefs.getString("nav_app_" + name, "");
            Drawable icon = null;
            android.content.ComponentName target = android.content.ComponentName.unflattenFromString(component);
            if (target != null) try { icon = getPackageManager().getActivityIcon(target); } catch (PackageManager.NameNotFoundException ignored) { }
            if (icon != null) {
                ImageView image = new ImageView(this); image.setImageDrawable(icon);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                button.addView(image, new LinearLayout.LayoutParams(dp(21), dp(21)));
            } else {
                ImageView symbol = new ImageView(this); symbol.setImageDrawable(new NavIconDrawable(name));
                symbol.setScaleType(ImageView.ScaleType.FIT_CENTER);
                button.addView(symbol, new LinearLayout.LayoutParams(dp(21), dp(21)));
            }
            button.setOnLongClickListener(v -> { configureNav(name); return true; });
            button.setOnClickListener(v -> {
                String selected = prefs.getString("nav_app_" + name, "");
                if (!selected.isEmpty()) { launchComponent(selected); return; }
                switch (name) {
                    case "返回": onBackPressed(); break;
                    case "主页": break;
                    case "导航": chooseNavigation(); break;
                    case "音乐": openMusic(); break;
                    case "应用": showApps("全部应用"); break;
                    default: showSettings();
                }
            });
            shortcuts.addView(button, new LinearLayout.LayoutParams(0, -1, 1));
        }
        bar.addView(shortcuts, new LinearLayout.LayoutParams(0, -1, .24f));
        return bar;
    }

    private void requestNavigationAccess() {
        new AlertDialog.Builder(this).setTitle("启用系统导航按键")
            .setMessage("全局返回和多任务需要手动启用“CarDesk 导航按键”无障碍服务。服务不读取屏幕内容，仅执行你点击的导航操作。Home按键返回本桌面，不更改系统默认桌面。")
            .setPositiveButton("前往设置", (d, i) -> { try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); } catch (ActivityNotFoundException e) { toast("系统未提供无障碍设置"); } })
            .setNegativeButton("取消", null).show();
    }
    private String climateSummary(org.json.JSONObject data) {
        if (VehicleCards.permissionDenied(data, "ac_start")) return "车机未授权 · 请用原车空调";
        int power = VehicleCards.code(data, "ac_start", 0, 1), wind = VehicleCards.code(data, "ac_wind", 0, 7);
        return (power < 0 ? "状态未知" : power == 1 ? "开启" : "关闭") + " · 主 " + VehicleCards.temperature(data, 1)
            + " / 副 " + VehicleCards.temperature(data, 2) + " · 风量 " + (wind < 0 ? "--" : wind);
    }
    private void showClimateControls() {
        org.json.JSONObject data = vehicleBridge.data();
        if (VehicleCards.permissionDenied(data, "ac_start")) {
            AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("车机未授权空调接口")
                .setMessage("无线 ADB 已连接，但车机没有授予辅助进程空调权限。CarDesk 不会发送空调指令。请使用原车空调栏。")
                .setNeutralButton("桥接诊断", (d, i) -> showVehicleBridge()).setNegativeButton("关闭", null);
            Intent settings = originalCarSettings();
            if (settings != null) dialog.setPositiveButton("原车设置", (d, i) -> {
                try { startActivity(settings); } catch (RuntimeException error) { toast("原车设置无法打开，请使用原车空调栏"); }
            });
            dialog.show(); return;
        }
        if (VehicleCards.code(data, "ac_start", 0, 1) < 0) { showVehicleBridge(); return; }
        List<ChoicePanel.Item> items = new ArrayList<>();
        items.add(new ChoicePanel.Item("开启空调", "仅停车测试；请求后核对原车状态", null, false, () -> sendClimateCommand("power:1")));
        items.add(new ChoicePanel.Item("关闭空调", "不会自动重试控制指令", null, false, () -> sendClimateCommand("power:0")));
        for (int level = 1; VehicleCards.code(data, "ac_wind", 0, 7) >= 0 && level <= 7; level++) {
            final int value = level;
            items.add(new ChoicePanel.Item("风量 " + level, "参考APK参数，尚待车型验证", null, data.optInt("ac_wind", -1) == level,
                () -> sendClimateCommand("wind:" + value)));
        }
        ChoicePanel.show(this, "空调控制（实验）", climateSummary(data), items);
    }
    private Intent originalCarSettings() {
        String pkg = "com.byd.carsettings";
        try {
            int flags = getPackageManager().getApplicationInfo(pkg, 0).flags;
            if ((flags & (android.content.pm.ApplicationInfo.FLAG_SYSTEM | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0)
                return getPackageManager().getLaunchIntentForPackage(pkg);
        } catch (PackageManager.NameNotFoundException ignored) { }
        return null;
    }
    private void sendClimateCommand(String command) {
        new AlertDialog.Builder(this).setTitle("确认空调操作")
            .setMessage("请停车测试。将向车辆发送一次空调控制请求；返回成功也需核对原车实际状态。")
            .setPositiveButton("执行", (d, i) -> {
                org.json.JSONObject data = vehicleBridge.data();
                if (VehicleCards.code(data, "ac_start", 0, 1) < 0
                        || (command.startsWith("wind:") && VehicleCards.code(data, "ac_wind", 0, 7) < 0)) {
                    toast("空调状态已失效，请重新连接"); return;
                }
                adbConnection.climate(adbHost(), adbPort(), command, output -> {
                    if (isFinishing() || isDestroyed()) return;
                    for (String line : output.split("\\r?\\n")) if (line.startsWith(VehicleBridgeMain.CONTROL_PREFIX)) {
                        try {
                            org.json.JSONObject result = new org.json.JSONObject(line.substring(VehicleBridgeMain.CONTROL_PREFIX.length()));
                            toast(result.optBoolean("accepted", false) ? "车辆接口已接受请求，请核对原车状态"
                                : "空调请求失败：" + result.optString("error", "返回码 " + result.optString("code", "未知")));
                            return;
                        } catch (org.json.JSONException ignored) { break; }
                    }
                    new AlertDialog.Builder(this).setTitle("空调请求结果未知").setMessage(output.isEmpty() ? "无返回信息" : output)
                        .setPositiveButton("关闭", null).show();
                });
            }).setNegativeButton("取消", null).show();
    }

    private void openSystemRecents() {
        if (NavigationAccessibilityService.navigate(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS)) return;
        adbConnection.openRecents(prefs.getString("adb_host", "127.0.0.1"), prefs.getInt("adb_port", 5555), result -> {
            if (isFinishing() || isDestroyed()) return;
            if (!result.contains("CAR_DESK_RECENTS_RESULT:0")) {
                new AlertDialog.Builder(this).setTitle("多任务请求失败")
                    .setMessage(result.isEmpty() ? "ADB没有返回执行结果，请检查连接。" : result)
                    .setPositiveButton("检查ADB", (d, i) -> showAdbConnection())
                    .setNeutralButton("无障碍设置", (d, i) -> requestNavigationAccess())
                    .setNegativeButton("关闭", null).show();
            }
        });
    }

    private List<String> navOrder() {
        String[] defaults = {"导航", "音乐", "设置"};
        List<String> result = new ArrayList<>();
        for (String name : prefs.getString("nav_order", "导航,音乐,设置").split(","))
            for (String valid : defaults) if (valid.equals(name) && !result.contains(name)) result.add(name);
        for (String name : defaults) if (!result.contains(name)) result.add(name);
        return result;
    }
    private void editNavOrder() {
        List<String> order = navOrder();
        String[] labels = new String[order.size()];
        for (int i = 0; i < order.size(); i++) labels[i] = (prefs.getBoolean("nav_" + order.get(i), true) ? "显示  " : "隐藏  ") + order.get(i);
        new AlertDialog.Builder(this).setTitle("右侧自定义按钮").setItems(labels, (dialog, index) -> {
            String name = order.get(index);
            new AlertDialog.Builder(this).setTitle(name).setItems(new String[]{"显示 / 隐藏", "向左移动", "向右移动", "绑定应用 / 恢复默认"}, (d, action) -> {
                if (action == 3) { configureNav(name); return; }
                if (action == 0) prefs.edit().putBoolean("nav_" + name, !prefs.getBoolean("nav_" + name, true)).apply();
                else {
                    int target = index + (action == 1 ? -1 : 1);
                    if (target >= 0 && target < order.size()) Collections.swap(order, index, target);
                    prefs.edit().putString("nav_order", android.text.TextUtils.join(",", order)).apply();
                }
                rebuildHome(); editNavOrder();
            }).setNegativeButton("取消", null).show();
        }).setNegativeButton("完成", null).show();
    }

    private View card(String icon, String title, String subtitle, Runnable action) {
        LinearLayout box = new LinearLayout(this); box.setGravity(Gravity.CENTER_VERTICAL); box.setPadding(dp(10), 0, dp(8), 0);
        widgetSurface(box, 124);
        if ("vehicle".equals(icon)) {
            ImageView symbol = new ImageView(this); symbol.setImageDrawable(new CarIconDrawable());
            symbol.setPadding(dp(8), dp(8), dp(8), dp(8)); symbol.setContentDescription("车辆");
            box.addView(symbol, new LinearLayout.LayoutParams(dp(44), dp(44)));
        } else {
            TextView symbol = text(icon, 28, INK); symbol.setGravity(Gravity.CENTER);
            box.addView(symbol, new LinearLayout.LayoutParams(dp(44), dp(44)));
        }
        LinearLayout labels = new LinearLayout(this); labels.setOrientation(LinearLayout.VERTICAL); labels.setPadding(dp(4), 0, 0, 0);
        TextView heading = text(title, 16, INK); heading.setTypeface(null, Typeface.BOLD);
        TextView detail = text(subtitle, 11, 0xff526472); detail.setSingleLine(true); detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(heading); labels.addView(detail); box.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        box.setContentDescription(title + "，" + subtitle); box.setOnClickListener(v -> action.run());
        box.setOnLongClickListener(v -> { showCardEditor(); return true; }); return box;
    }

    private View allAppsCard() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setGravity(Gravity.CENTER);
        widgetSurface(box, 62);
        ImageView icon = new ImageView(this); icon.setImageDrawable(new NavIconDrawable("应用"));
        box.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView caption = text("应用", 11, INK); caption.setPadding(0, dp(4), 0, 0); box.addView(caption);
        box.setContentDescription("打开全部应用"); box.setOnClickListener(v -> showApps("全部应用"));
        box.setOnLongClickListener(v -> { showCardEditor(); return true; });
        return box;
    }

    private List<String> favoriteApps() {
        List<String> entries = new ArrayList<>();
        for (String value : prefs.getString("favorite_apps", "").split("\\n")) {
            if (entries.size() == FAVORITE_LIMIT) break;
            if (!entries.contains(value) && android.content.ComponentName.unflattenFromString(value) != null) entries.add(value);
        }
        return entries;
    }

    private void saveFavorites(List<String> entries) {
        prefs.edit().putString("favorite_apps", android.text.TextUtils.join("\n", entries)).apply();
        rebuildHome();
    }

    private View favoriteCard() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(8), dp(5), dp(8), dp(5)); widgetSurface(box, 174);
        List<String> favorites = favoriteApps();
        TextView title = text("常用应用", 11, INK); title.setPadding(dp(4), 0, 0, dp(5));
        title.setOnClickListener(v -> chooseFavorite(null)); box.addView(title);
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL); box.addView(row, new LinearLayout.LayoutParams(-1, dp(39)));
        for (String value : favorites) {
            android.content.ComponentName component = android.content.ComponentName.unflattenFromString(value);
            Drawable icon = null; String label = component.getPackageName();
            try {
                android.content.pm.ActivityInfo info = getPackageManager().getActivityInfo(component, 0);
                icon = info.loadIcon(getPackageManager()); label = info.loadLabel(getPackageManager()).toString();
            } catch (PackageManager.NameNotFoundException ignored) { }
            ImageView shortcut = new ImageView(this); shortcut.setScaleType(ImageView.ScaleType.FIT_CENTER);
            shortcut.setPadding(dp(4), dp(4), dp(4), dp(4));
            shortcut.setImageDrawable(icon != null ? icon : getDrawable(android.R.drawable.sym_def_app_icon));
            shortcut.setContentDescription(label); shortcut.setOnClickListener(v -> launchComponent(value));
            shortcut.setOnLongClickListener(v -> { editFavorite(value); return true; });
            row.addView(shortcut, new LinearLayout.LayoutParams(0, -1, 1));
        }
        if (favorites.size() < FAVORITE_LIMIT) {
            TextView add = text(favorites.isEmpty() ? "＋  添加应用" : "＋", favorites.isEmpty() ? 13 : 20, ACCENT);
            add.setGravity(Gravity.CENTER); add.setBackground(shape(0xffe1edff, 12)); add.setContentDescription("添加常用应用");
            add.setOnClickListener(v -> chooseFavorite(null)); add.setOnLongClickListener(v -> { chooseFavorite(null); return true; });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(favorites.isEmpty() ? -1 : 0, -1, favorites.isEmpty() ? 0 : 1);
            row.addView(add, p);
        }
        box.setOnLongClickListener(v -> { chooseFavorite(null); return true; });
        title.setOnLongClickListener(v -> { chooseFavorite(null); return true; });
        return box;
    }

    private void editFavorite(String value) {
        new AlertDialog.Builder(this).setTitle("管理快捷图标")
            .setItems(new String[]{"替换应用", "移除图标"}, (dialog, which) -> {
                if (which == 0) chooseFavorite(value);
                else { List<String> entries = favoriteApps(); entries.remove(value); saveFavorites(entries); }
            }).setNegativeButton("取消", null).show();
    }

    private void chooseFavorite(String replace) {
        List<String> current = favoriteApps();
        if (replace == null && current.size() >= FAVORITE_LIMIT) { toast("已放满，请长按图标替换或移除"); return; }
        List<ChoicePanel.Item> choices = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (ResolveInfo app : launchableApps()) {
            if (getPackageName().equals(app.activityInfo.packageName)) continue;
            String value = new android.content.ComponentName(app.activityInfo.packageName, app.activityInfo.name).flattenToString();
            if (current.contains(value) || !seen.add(value)) continue;
            choices.add(new ChoicePanel.Item(app.loadLabel(getPackageManager()).toString(), "", app.loadIcon(getPackageManager()), false, () -> {
                List<String> entries = favoriteApps();
                if (entries.contains(value)) return;
                int slot = entries.indexOf(replace);
                if (slot >= 0) entries.set(slot, value);
                else if (entries.size() < FAVORITE_LIMIT) entries.add(value);
                else return;
                saveFavorites(entries);
            }));
        }
        ChoicePanel.show(this, "选择常用应用", "最多添加四个图标；点击启动，长按替换或移除。", choices);
    }

    private List<ResolveInfo> launchableApps() {
        Intent query = new Intent(Intent.ACTION_MAIN); query.addCategory(Intent.CATEGORY_LAUNCHER);
        PackageManager pm = getPackageManager();
        List<ResolveInfo> list = new ArrayList<>(pm.queryIntentActivities(query, 0));
        Collections.sort(list, (a, b) -> a.loadLabel(pm).toString().compareToIgnoreCase(b.loadLabel(pm).toString()));
        return list;
    }
    private void showApps(String heading) {
        AppsPanel.show(this, heading, launchableApps());
    }
    private void launch(String packageName) {
        Intent intent = getPackageManager().getLaunchIntentForPackage(packageName);
        if (intent == null) { toast("应用不可启动或当前系统限制了访问"); return; }
        try { startActivity(intent); } catch (RuntimeException e) { toast("启动失败：" + e.getClass().getSimpleName()); }
    }
    private void chooseNavigation() {
        String selected = prefs.getString("navigation_app", "");
        if (!selected.isEmpty() && getPackageManager().getLaunchIntentForPackage(selected) != null) { launch(selected); return; }
        selectNavigation();
    }
    private void selectNavigation() {
        String[] packages = {"com.autonavi.amapauto", "com.autonavi.minimap", "com.baidu.BaiduMap", "com.baidu.navi", "com.tencent.map", "com.tencent.wecarnavi"};
        String[] names = {"高德地图车机版", "高德地图", "百度地图", "百度导航", "腾讯地图", "腾讯车载导航"};
        List<ChoicePanel.Item> choices = new ArrayList<>();
        for (int i = 0; i < packages.length; i++) if (getPackageManager().getLaunchIntentForPackage(packages[i]) != null) {
            String name = packages[i]; Drawable icon = null;
            try { icon = getPackageManager().getApplicationIcon(name); } catch (PackageManager.NameNotFoundException ignored) { }
            choices.add(new ChoicePanel.Item(names[i], "", icon, name.equals(prefs.getString("navigation_app", "")),
                () -> prefs.edit().putString("navigation_app", name).apply()));
        }
        ChoicePanel.show(this, "默认导航", "选择高德、百度或腾讯地图，设置自动保存", choices);
    }

    private View musicCard() {
        LinearLayout box = new LinearLayout(this); box.setGravity(Gravity.CENTER_VERTICAL); box.setPadding(dp(16), dp(8), dp(12), dp(8));
        widgetSurface(box, 225);
        albumArt = new ImageView(this); albumArt.setScaleType(ImageView.ScaleType.CENTER_CROP); albumArt.setContentDescription("打开音乐应用");
        albumArt.setBackground(shape(0x33587896, 8)); albumArt.setClipToOutline(true);
        albumArt.setOnClickListener(v -> openMusic()); box.addView(albumArt, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(10), 0, 0, 0);
        LinearLayout controls = new LinearLayout(this); controls.setGravity(Gravity.CENTER_VERTICAL);
        previousButton = text("|◀", 18, INK); previousButton.setGravity(Gravity.CENTER); previousButton.setContentDescription("上一曲"); previousButton.setOnClickListener(v -> controlMusic(MusicCommand.PREVIOUS));
        playButton = text("▶", 23, INK); playButton.setGravity(Gravity.CENTER); playButton.setOnClickListener(v -> controlMusic(MusicCommand.PLAY_PAUSE));
        nextButton = text("▶|", 18, INK); nextButton.setGravity(Gravity.CENTER); nextButton.setContentDescription("下一曲"); nextButton.setOnClickListener(v -> controlMusic(MusicCommand.NEXT));
        controls.addView(previousButton, new LinearLayout.LayoutParams(0, dp(38), 1));
        controls.addView(playButton, new LinearLayout.LayoutParams(0, dp(38), 1)); controls.addView(nextButton, new LinearLayout.LayoutParams(0, dp(38), 1));
        LinearLayout selector = new LinearLayout(this); selector.setGravity(Gravity.CENTER); selector.setContentDescription("选择音乐应用"); selector.setOnClickListener(v -> selectMusic());
        musicAppIcon = new ImageView(this); selector.addView(musicAppIcon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        selector.addView(text("⌄", 15, INK)); controls.addView(selector, new LinearLayout.LayoutParams(0, dp(38), 1));
        content.addView(controls);
        musicTitle = text("选择音乐应用", 11, INK); musicTitle.setSingleLine(true); musicTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        musicTitle.setOnClickListener(v -> openMusic()); content.addView(musicTitle);
        box.addView(content, new LinearLayout.LayoutParams(0, -2, 1));
        box.setOnLongClickListener(v -> { selectMusic(); return true; }); return box;
    }

    private boolean hasMusicAccess() {
        String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        android.content.ComponentName own = new android.content.ComponentName(this, MusicNotificationListener.class);
        if (enabled != null) for (String item : enabled.split(":")) if (own.equals(android.content.ComponentName.unflattenFromString(item))) return true;
        return false;
    }
    private void requestMusicAccess() {
        requestMusicAccess(true);
    }
    private void maybeAuthorizeMusic() {
        if (!active || musicAutoAuthorizationAttempted || !prefs.getBoolean("adb_auto", true)) return;
        musicAutoAuthorizationAttempted = true;
        requestMusicAccess(false);
    }
    private void requestMusicAccess(boolean interactive) {
        if (hasMusicAccess() || musicAuthorizationPending) return;
        musicAuthorizationPending = true;
        adbConnection.grantMusicAccess(prefs.getString("adb_host", "127.0.0.1"), prefs.getInt("adb_port", 5555), result -> {
                    musicAuthorizationPending = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (hasMusicAccess()) {
                        android.service.notification.NotificationListenerService.requestRebind(new android.content.ComponentName(this, MusicNotificationListener.class));
                        if (active) musicSession.start(prefs.getString("music_app", ""));
                        updateMusic();
                        if (active && pendingMusicCommand != null) awaitMusicController(pendingMusicCommand, musicCommandGeneration, 0);
                    } else {
                        pendingMusicCommand = null;
                         if (!interactive) return;
                         new AlertDialog.Builder(this).setTitle("音乐授权未生效")
                        .setMessage("系统尚未允许通知监听。\n" + (result.isEmpty() ? "命令无输出，请检查ADB连接和系统限制。" : result))
                        .setPositiveButton("关闭", null)
                        .setNeutralButton("检查ADB", (d, i) -> showAdbConnection()).show();
                    }
                 });
    }
    private void selectMusic() {
        List<ChoicePanel.Item> choices = new ArrayList<>(); String selected = prefs.getString("music_app", "");
        choices.add(new ChoicePanel.Item("自动跟随当前播放", "使用当前活跃的媒体会话", null, selected.isEmpty(), () -> setMusicApp("")));
        for (ResolveInfo app : MusicApps.find(this, launchableApps())) {
            String name = app.activityInfo.packageName;
            choices.add(new ChoicePanel.Item(app.loadLabel(getPackageManager()).toString(), "音乐播放器", app.loadIcon(getPackageManager()),
                name.equals(selected), () -> setMusicApp(name)));
        }
        ChoicePanel.show(this, "默认音乐", "仅列出识别到的音频播放器；缺少车机播放器时可使用自动跟随", choices);
    }
    private void setMusicApp(String packageName) {
        prefs.edit().putString("music_app", packageName).apply();
        musicSession.start(packageName);
        if (!hasMusicAccess()) requestMusicAccess();
    }
    private void openMusic() {
        String name = selectedMusicPackage();
        if (name.isEmpty()) selectMusic(); else launch(name);
    }
    private String selectedMusicPackage() {
        String name = prefs.getString("music_app", "");
        android.media.session.MediaController controller = musicSession.controller();
        if (name.isEmpty() && controller != null) name = controller.getPackageName();
        return name;
    }
    private void controlMusic(MusicCommand command) {
        int request = ++musicCommandGeneration;
        pendingMusicCommand = command;
        if (!hasMusicAccess()) { requestMusicAccess(); return; }
        musicSession.start(prefs.getString("music_app", ""));
        awaitMusicController(command, request, 0);
    }
    private void awaitMusicController(MusicCommand command, int request, int attempt) {
        if (!active || request != musicCommandGeneration) return;
        if (musicSession.controller() != null) {
            pendingMusicCommand = null; sendMusicCommand(command, request); return;
        }
        if (attempt >= 8) {
            pendingMusicCommand = null;
            toast("未找到所选播放器的媒体会话，请先播放歌曲或切换为自动跟随");
            return;
        }
        musicHandler.postDelayed(() -> {
            if (!active || request != musicCommandGeneration) return;
            musicSession.start(prefs.getString("music_app", ""));
            awaitMusicController(command, request, attempt + 1);
        }, 400);
    }
    private void sendMusicCommand(MusicCommand command, int request) {
        android.media.session.MediaController controller = musicSession.controller();
        if (controller == null) { toast("音乐会话已断开，请重新播放歌曲"); return; }
        android.media.session.PlaybackState state = controller.getPlaybackState();
        if (state == null && command == MusicCommand.PLAY_PAUSE) { toast("播放器未提供播放状态，请重新播放歌曲"); return; }
        String oldTrack = controller.getMetadata() == null ? null : controller.getMetadata().getString(android.media.MediaMetadata.METADATA_KEY_TITLE);
        boolean playing = state != null && state.getState() == android.media.session.PlaybackState.STATE_PLAYING;
        long action = playing ? android.media.session.PlaybackState.ACTION_PAUSE : android.media.session.PlaybackState.ACTION_PLAY;
        try {
            if (command == MusicCommand.PREVIOUS) controller.getTransportControls().skipToPrevious();
            else if (command == MusicCommand.NEXT) controller.getTransportControls().skipToNext();
            else if (state != null && (state.getActions() & action) == 0 && (state.getActions() & android.media.session.PlaybackState.ACTION_PLAY_PAUSE) != 0) {
                controller.dispatchMediaButtonEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
                controller.dispatchMediaButtonEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
            }
            else if (playing) controller.getTransportControls().pause();
            else controller.getTransportControls().play();
            musicHandler.postDelayed(() -> {
                if (!active || request != musicCommandGeneration) return;
                android.media.session.PlaybackState now = controller.getPlaybackState();
                String track = controller.getMetadata() == null ? null : controller.getMetadata().getString(android.media.MediaMetadata.METADATA_KEY_TITLE);
                boolean restarted = command == MusicCommand.PREVIOUS && state != null && now != null
                    && state.getPosition() - now.getPosition() >= 2000;
                boolean changed = command != MusicCommand.PLAY_PAUSE ? restarted || !java.util.Objects.equals(oldTrack, track)
                    : now != null && (now.getState() == android.media.session.PlaybackState.STATE_PLAYING) != playing;
                if (!changed) toast("播放器未反馈操作结果，请在音乐连接诊断中检查会话");
            }, 2500);
        } catch (RuntimeException e) { toast("音乐控制失败，请重新打开音乐应用"); }
    }
    private void updateMusic() {
        android.media.session.MediaController controller = musicSession.controller();
        android.media.MediaMetadata metadata = controller == null ? null : controller.getMetadata();
        android.media.session.PlaybackState state = controller == null ? null : controller.getPlaybackState();
        String title = hasMusicAccess() ? (controller == null ? "未找到媒体会话，请先播放" : "已连接 · 等待歌曲信息") : "需要开启通知使用权";
        if (metadata != null) {
            String track = metadata.getString(android.media.MediaMetadata.METADATA_KEY_TITLE);
            String artist = metadata.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST);
            if (track != null) title = track + (artist == null || artist.isEmpty() ? "" : " · " + artist);
        }
        if (topMusic != null) topMusic.setText("   ♫  " + title);
        if (musicTitle == null) return;
        musicTitle.setText(title);
        boolean playing = state != null && state.getState() == android.media.session.PlaybackState.STATE_PLAYING;
        playButton.setText(playing ? "Ⅱ" : "▶"); playButton.setContentDescription(playing ? "暂停" : "播放");
        Bitmap cover = metadata == null ? null : metadata.getBitmap(android.media.MediaMetadata.METADATA_KEY_ART);
        if (cover == null && metadata != null) cover = metadata.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART);
        String name = prefs.getString("music_app", ""); if (name.isEmpty() && controller != null) name = controller.getPackageName();
        Drawable icon = getDrawable(android.R.drawable.ic_media_play);
        try { if (!name.isEmpty()) icon = getPackageManager().getApplicationIcon(name); } catch (PackageManager.NameNotFoundException ignored) { }
        musicAppIcon.setImageDrawable(icon);
        if (cover == null) albumArt.setImageDrawable(icon); else albumArt.setImageBitmap(cover);
        nextButton.setAlpha(controller != null ? 1f : .45f);
        previousButton.setAlpha(controller != null ? 1f : .45f);
    }
    private void chooseWallpaper() {
        pickWallpaper(false);
    }
    private void pickWallpaper(boolean video) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT); intent.addCategory(Intent.CATEGORY_OPENABLE); intent.setType(video ? "video/*" : "image/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(intent, video ? PICK_VIDEO : PICK_WALLPAPER); } catch (ActivityNotFoundException e) { toast("系统未提供文件选择器"); }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if ((request != PICK_WALLPAPER && request != PICK_VIDEO) || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            wallpapers.add(uri.toString(), request == PICK_VIDEO);
            restoreWallpaper();
        } catch (SecurityException e) { toast("无法保存文件访问权限，请选择其他文件"); }
    }
    private void restoreWallpaper() {
        if (videoWallpaper == null || wallpaper == null) return;
        int generation = ++wallpaperGeneration;
        if (wallpaperLoad != null) wallpaperLoad.cancel(true);
        videoWallpaper.stopPlayback(); videoWallpaper.setVisibility(View.GONE); wallpaper.setImageDrawable(null);
        WallpaperLibrary.Entry entry = wallpapers.current();
        if (entry == null) return;
        VideoView currentVideo = videoWallpaper;
        ImageView currentImage = wallpaper;
        try {
            Uri uri = Uri.parse(entry.uri);
            if (entry.video) {
                currentVideo.setVisibility(View.VISIBLE);
                currentVideo.setOnPreparedListener(player -> {
                    if (generation != wallpaperGeneration || currentVideo != videoWallpaper) return;
                    player.setLooping(true); player.setVolume(0, 0);
                    if (active) currentVideo.start();
                });
                currentVideo.setOnErrorListener((player, what, extra) -> {
                    if (generation == wallpaperGeneration && currentVideo == videoWallpaper) {
                        currentVideo.setVisibility(View.GONE); toast("视频无法播放，请更换视频或恢复默认壁纸");
                    }
                    return true;
                });
                currentVideo.setVideoURI(uri);
            } else {
                int width = Math.max(1, getResources().getDisplayMetrics().widthPixels);
                int height = Math.max(1, getResources().getDisplayMetrics().heightPixels);
                wallpaperLoad = wallpaperWorker.submit(() -> {
                    Bitmap image = null;
                    try {
                        BitmapFactory.Options options = new BitmapFactory.Options(); options.inJustDecodeBounds = true;
                        try (InputStream input = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(input, null, options); }
                        options.inSampleSize = 1;
                        while (options.outWidth / options.inSampleSize > width * 2 || options.outHeight / options.inSampleSize > height * 2) options.inSampleSize *= 2;
                        options.inJustDecodeBounds = false;
                        try (InputStream input = getContentResolver().openInputStream(uri)) { image = BitmapFactory.decodeStream(input, null, options); }
                    } catch (Exception error) { android.util.Log.w("CarDeskWallpaper", "Image load failed", error); }
                    Bitmap result = image;
                    runOnUiThread(() -> {
                        if (isDestroyed() || generation != wallpaperGeneration || currentImage != wallpaper) { if (result != null) result.recycle(); return; }
                        if (result == null) toast("图片壁纸不可用，请重新选择"); else currentImage.setImageBitmap(result);
                    });
                });
            }
        } catch (Exception e) { videoWallpaper.setVisibility(View.GONE); toast("壁纸不可用，请重新选择"); }
    }
    @Override protected void onResume() {
        super.onResume(); active = true;
        splitHandler.removeCallbacks(releaseStoppedSplit);
        adbConnection.foreground(true);
        if (adbConnection.isAuthenticated()) maybeAuthorizeMusic();
        if (restoreDesktopOnResume) {
            Intent interrupted = interruptedSplit; interruptedSplit = null;
            rebuildHome();
            if (interrupted != null) openSplitForMap(interrupted, true);
        }
        Intent filterIntent = new Intent(MusicNotificationListener.ACTION_CHANGED);
        android.content.IntentFilter filter = new android.content.IntentFilter(filterIntent.getAction());
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(musicUpdates, filter, android.content.Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(musicUpdates, filter);
        musicReceiverRegistered = true;
        musicSession.start(prefs.getString("music_app", ""));
        vehicleBridge.foreground(true);
        if (prefs.getBoolean("show_speed", true)) speedMonitor.start();
        if (videoWallpaper != null && videoWallpaper.getVisibility() == View.VISIBLE) videoWallpaper.start();
    }
    @Override protected void onPause() {
        active = false;
        adbConnection.foreground(false);
        pendingMusicCommand = null; musicCommandGeneration++; musicHandler.removeCallbacksAndMessages(null);
        if (musicReceiverRegistered) { unregisterReceiver(musicUpdates); musicReceiverRegistered = false; }
        musicSession.stop(); if (videoWallpaper != null) videoWallpaper.pause(); super.onPause();
        vehicleBridge.foreground(false);
        speedMonitor.stop();
    }
    @Override protected void onStop() {
        // Some DiLink rejection dialogs briefly cover the Activity. Don't tear down the other pane immediately.
        if (splitOpen) splitHandler.postDelayed(releaseStoppedSplit, 1500);
        super.onStop();
    }
    @Override protected void onDestroy() { wallpaperGeneration++; if (wallpaperLoad != null) wallpaperLoad.cancel(true); wallpaperWorker.shutdownNow(); closeEmbeddedMap(); adbConnection.close(); speedMonitor.stop(); musicSession.stop(); if (videoWallpaper != null) videoWallpaper.stopPlayback(); super.onDestroy(); }
    @Override public void onBackPressed() { if (splitOpen) rebuildHome(); else showSettings(); }

    private void launchComponent(String value) {
        android.content.ComponentName component = android.content.ComponentName.unflattenFromString(value);
        if (component == null) { toast("快捷方式无效，请重新配置"); return; }
        try { startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (RuntimeException e) { toast("应用无法打开，请长按按键重新配置"); }
    }
    private void configureNav(String slot) {
        List<ResolveInfo> apps = launchableApps();
        String[] labels = new String[apps.size() + 1]; labels[0] = "恢复默认功能";
        for (int i = 0; i < apps.size(); i++) labels[i + 1] = apps.get(i).loadLabel(getPackageManager()).toString();
        new AlertDialog.Builder(this).setTitle("配置按键：" + slot).setItems(labels, (dialog, index) -> {
            SharedPreferences.Editor edit = prefs.edit();
            if (index == 0) edit.remove("nav_app_" + slot).remove("nav_app_label_" + slot);
            else {
                ResolveInfo app = apps.get(index - 1);
                edit.putString("nav_app_" + slot, new android.content.ComponentName(app.activityInfo.packageName, app.activityInfo.name).flattenToString());
                edit.putString("nav_app_label_" + slot, labels[index]);
            }
            edit.apply(); rebuildHome();
        }).setNegativeButton("取消", null).show();
    }
    private void rebuildHome() {
        restoreDesktopOnResume = false;
        closeEmbeddedMap();
        if (videoWallpaper != null) videoWallpaper.stopPlayback(); buildHome(); hideSystemBars();
        if (active) { if (prefs.getBoolean("show_speed", true)) speedMonitor.start(); else speedMonitor.stop(); }
    }
    private void requestSpeedPermission() {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            new AlertDialog.Builder(this).setTitle("GPS车速")
                .setMessage("需要精确定位权限和开启GPS。仅在桌面前台获取速度；定位失效时显示 --，不可替代原车仪表。")
                .setPositiveButton("授权", (d, i) -> requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION}, 103))
                .setNegativeButton("取消", null).show();
        } else {
            try { startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); }
            catch (ActivityNotFoundException e) { toast("系统未提供定位设置"); }
        }
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == 103 && active && prefs.getBoolean("show_speed", true)) speedMonitor.start();
    }

    private void showCardEditor() {
        List<String> order = cardOrder();
        String[] labels = new String[order.size()];
        for (int i = 0; i < order.size(); i++) labels[i] = (prefs.getBoolean("card_" + order.get(i), true) ? "显示  " : "隐藏  ") + order.get(i);
        new AlertDialog.Builder(this).setTitle("卡片管理 · 点击配置").setItems(labels, (dialog, index) -> {
            String name = order.get(index);
            new AlertDialog.Builder(this).setTitle(name).setItems(new String[]{"显示 / 隐藏", "向左移动", "向右移动"}, (d, action) -> {
                if (action == 0) prefs.edit().putBoolean("card_" + name, !prefs.getBoolean("card_" + name, true)).apply();
                else {
                    int target = action == 1 ? index - 1 : index + 1;
                    if (target >= 0 && target < order.size()) Collections.swap(order, index, target);
                    prefs.edit().putString("card_order", android.text.TextUtils.join(",", order)).apply();
                }
                rebuildHome(); showCardEditor();
            }).setNegativeButton("取消", null).show();
        }).setNegativeButton("完成", null).show();
    }

    private void showSettings() {
        SettingsPanel panel = new SettingsPanel(this, prefs, this::rebuildHome);
        panel.category("显示设置");
        panel.toggle("桌面大时钟", "默认显示时间与日期；保留已保存的开关", "clock", true);
        panel.toggle("实时车速", "左上角显示GPS速度，仅供辅助参考", "show_speed", true);
        panel.toggle("顶部状态栏", "显示应用提供的时间与音乐信息", "top_bar", true);
        panel.toggle("底部导航栏", "显示应用内的快捷按钮", "bottom_bar", true);
        panel.category("壁纸设置");
        panel.action("添加图片壁纸", "支持多张；桌面空白处左右滑动切换", "选择图片", this::chooseWallpaper);
        panel.action("添加动态壁纸", "本地视频静音循环播放；支持添加多个", "选择视频", () -> pickWallpaper(true));
        panel.action("删除当前壁纸", "仅从列表移除，不删除原文件", "移除", () -> {
            WallpaperLibrary.Entry removed = wallpapers.removeCurrent();
            if (removed == null) { toast("内置壁纸不能删除"); return; }
            try { getContentResolver().releasePersistableUriPermission(Uri.parse(removed.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException ignored) { }
            restoreWallpaper(); toast("已移除当前壁纸");
        });
        panel.action("默认壁纸", "切回内置壁纸，不删除已添加的壁纸", "切换", () -> { wallpapers.selectDefault(); restoreWallpaper(); });
        panel.category("桌面卡片");
        panel.action("卡片管理", "选择显示的卡片并调整顺序", "管理", this::showCardEditor);
        panel.category("按键设置");
        panel.action("右侧功能按钮", "显示、排序并绑定应用；也可长按按键", "管理", this::editNavOrder);
        panel.category("导航与音乐");
        panel.action("音乐 / 导航 3:7", "左侧音乐，右侧虚拟屏导航；仅停车配置", "打开", () -> { panel.dismiss(); openCustomSplit(); });
        panel.toggle("分屏左侧使用完整音乐 App", "实验：复用默认播放器；不兼容则显示音乐卡片", SPLIT_FULL_MUSIC, false);
        panel.action("默认导航应用", "选择高德、百度或腾讯地图", "选择", this::selectNavigation);
        panel.action("默认音乐应用", "指定播放器或跟随当前播放", "选择", this::selectMusic);
        panel.action("音乐通知使用权", "自动ADB授权；可访问通知和媒体信息，不清除通知", "授权", this::requestMusicAccess);
        panel.action("音乐连接诊断", "检查权限和当前媒体会话", "查看", () -> new AlertDialog.Builder(new android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Light_Dialog_Alert)).setTitle("音乐连接诊断")
            .setMessage("通知使用权：" + (hasMusicAccess() ? "已开启" : "未开启") + "\n" + musicSession.diagnostics())
            .setPositiveButton("关闭", null).show());
        panel.category("系统设置");
        panel.action("文件互传", "同一 Wi-Fi，手机浏览器扫码上传到车机", "打开", () -> {
            panel.dismiss(); startActivity(new Intent(this, FileTransferActivity.class));
        });
        panel.toggle("启动时自动连接ADB", "自动尝试本机调试，首次在系统弹窗始终允许", "adb_auto", true);
        panel.action("无线ADB连接", "本机TCP调试连接、密钥授权与辅助进程", "连接", this::showAdbConnection);
        panel.action("车辆只读桥接", "查看辅助进程连接与车辆接口原始数据", "查看", this::showVehicleBridge);
        panel.action("系统导航授权", "启用全局返回与系统多任务，不读取屏幕", "设置", this::requestNavigationAccess);
        panel.action("车速定位权限", "开启精确定位与GPS，点击车速也可设置", "设置", this::requestSpeedPermission);
        panel.action("车辆车速接口检测", "对比应用直读与ADB辅助进程结果", "查看", () -> new AlertDialog.Builder(this).setTitle("车速接口检测")
            .setMessage("应用直接读取：" + vehicleSpeedProbe + "\n\nADB辅助进程：" + (vehicleBridge.data() == null ? "未收到桥接数据" : vehicleBridge.data().optString("speed_raw", vehicleBridge.data().optString("speed_raw_error", "未返回")))
                + "\n\n当前仍使用GPS；原始值需核实单位及实时性。")
            .setPositiveButton("关闭", null).show());
        panel.action("Android 系统设置", "打开设备的系统设置页面", "打开", () -> { try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (ActivityNotFoundException e) { toast("系统设置不可用"); } });
        panel.show();
    }
    private String adbHost() { return prefs.getString("adb_host", "127.0.0.1"); }
    private int adbPort() { return prefs.getInt("adb_port", 5555); }

    private android.widget.Button splitButton(String label, boolean accent) {
        android.widget.Button button = new android.widget.Button(this);
        button.setText(label); button.setAllCaps(false); button.setSingleLine(true); button.setTextSize(14);
        button.setMinWidth(0); button.setMinimumWidth(0);
        button.setPadding(dp(13), 0, dp(13), 0);
        android.content.res.ColorStateList ink = new android.content.res.ColorStateList(
            new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
            new int[]{0xff8995a0, accent ? 0xff185bb2 : INK});
        button.setTextColor(ink);
        button.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x253169a8),
            shape(accent ? 0xffe1eeff : 0xffedf2f7, 12), null));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48));
        p.setMarginStart(dp(8)); button.setLayoutParams(p);
        return button;
    }

    private void openCustomSplit() {
        String map = prefs.getString("navigation_app", "");
        Intent intent = map.isEmpty() ? null : getPackageManager().getLaunchIntentForPackage(map);
        if (intent == null || intent.getComponent() == null) { toast("请先选择已安装的地图"); selectNavigation(); return; }
        openSplitForMap(intent);
    }
    private String splitCompatibilityKey(Intent target) {
        String pkg = target.getComponent().getPackageName();
        try {
            long installed = getPackageManager().getPackageInfo(pkg, 0).lastUpdateTime;
            return "split_rejected_" + target.getComponent().flattenToShortString() + "_" + installed + "_" + android.os.Build.FINGERPRINT;
        } catch (PackageManager.NameNotFoundException ignored) { return ""; }
    }
    private void openSplitForMap(Intent intent) {
        openSplitForMap(intent, false);
    }
    private void openSplitForMap(Intent intent, boolean recover) {
        if (!active || splitOpen || isFinishing() || isDestroyed()) return;
        if (getResources().getConfiguration().orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            toast("请切换到横屏后再打开 3:7 分屏"); return;
        }
        closeEmbeddedMap();
        splitOpen = true; splitTarget = intent; splitMapSettled = false;
        wallpaperGeneration++; if (wallpaperLoad != null) wallpaperLoad.cancel(true);
        if (videoWallpaper != null) { videoWallpaper.stopPlayback(); videoWallpaper = null; }
        topMusic = null; climateStatus = null; speedLabel = null;
        java.util.Arrays.fill(tyreReadings, null);
        tripDistance = tripElectric = tripFuel = vehicleDataStatus = null;
        LinearLayout page = new LinearLayout(this); page.setOrientation(LinearLayout.VERTICAL); page.setBackgroundColor(0xffe9eff5);
        LinearLayout header = new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL); header.setPadding(dp(8), dp(6), dp(16), dp(6));
        header.setBackgroundColor(Color.WHITE);
        android.widget.Button back = splitButton("‹  桌面", false); back.setContentDescription("返回桌面"); back.setOnClickListener(v -> rebuildHome()); header.addView(back);
        TextView title = text("音乐 · 导航", 18, INK); title.setTypeface(null, Typeface.BOLD);
        title.setPaddingRelative(dp(12), 0, 0, 0); title.setSingleLine(true); title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        android.widget.Button swap = splitButton("⇄  交换左右", true); header.addView(swap);
        android.widget.Button musicMode = splitButton("完整音乐", false); musicMode.setEnabled(false); header.addView(musicMode);
        android.widget.Button fullMusic = splitButton("全屏音乐", false);
        fullMusic.setOnClickListener(v -> {
            // Capture the active session's package before leaving the split page.
            String player = selectedMusicPackage();
            rebuildHome();
            if (player.isEmpty()) selectMusic(); else launch(player);
        });
        header.addView(fullMusic);
        String[] currentMap = {intent.getComponent().getPackageName()};
        android.widget.Button full = splitButton("全屏地图", false); full.setOnClickListener(v -> { String pkg = currentMap[0]; rebuildHome(); launch(pkg); }); header.addView(full);
        page.addView(header, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout panes = new LinearLayout(this);
        panes.setPadding(dp(10), dp(10), dp(10), dp(10));
        Runnable setPaneOrder = () -> {
            boolean mapLeft = prefs.getBoolean("split_map_left", false);
            // Reverse placement without removing either view or changing display sizes.
            panes.setLayoutDirection(mapLeft ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            swap.setContentDescription(mapLeft ? "交换左右，当前地图在左、音乐在右" : "交换左右，当前音乐在左、地图在右");
        };
        setPaneOrder.run();
        swap.setOnClickListener(v -> {
            prefs.edit().putBoolean("split_map_left", !prefs.getBoolean("split_map_left", false)).apply();
            setPaneOrder.run();
        });
        FrameLayout musicPane = new FrameLayout(this);
        musicPane.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        musicPane.setBackground(shape(0xfff8fbff, 14)); musicPane.setClipToOutline(true);
        ScrollView music = new ScrollView(this); music.setFillViewport(true);
        LinearLayout left = new LinearLayout(this); left.setOrientation(LinearLayout.VERTICAL); left.setGravity(Gravity.CENTER_VERTICAL); left.setPadding(dp(8), dp(8), dp(8), dp(8));
        TextView heading = text("音乐", 22, INK); heading.setGravity(Gravity.CENTER); left.addView(heading);
        View card = musicCard(); left.addView(card, new LinearLayout.LayoutParams(-1, dp(110)));
        TextView musicNote = text("", 13, INK); musicNote.setGravity(Gravity.CENTER); left.addView(musicNote);
        music.addView(left); musicPane.addView(music, new FrameLayout.LayoutParams(-1, -1));
        panes.addView(musicPane, new LinearLayout.LayoutParams(0, -1, 3f));
        FrameLayout mapPane = new FrameLayout(this);
        mapPane.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        mapPane.setBackground(shape(0xff1c2630, 14)); mapPane.setClipToOutline(true);
        Runnable mapSettled = () -> {
                if (!splitOpen || !musicPane.isAttachedToWindow()) return;
                splitMapSettled = true;
                musicMode.setEnabled(true);
                if (prefs.getBoolean(SPLIT_FULL_MUSIC, false)) {
                    musicPane.post(() -> {
                        if (splitOpen && embeddedMusic == null && musicPane.isAttachedToWindow())
                            openEmbeddedMusic(currentMap[0], musicPane, music, musicNote, musicMode);
                    });
                }
        };
        musicMode.setOnClickListener(v -> {
            if (embeddedMusic != null) {
                closeEmbeddedMusic(); music.setVisibility(View.VISIBLE); musicNote.setText(""); musicMode.setText("完整音乐");
            } else openEmbeddedMusic(currentMap[0], musicPane, music, musicNote, musicMode);
        });
        View gap = new View(this); panes.addView(gap, new LinearLayout.LayoutParams(dp(10), -1));
        panes.addView(mapPane, new LinearLayout.LayoutParams(0, -1, 7f));
        page.addView(panes, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(page); hideSystemBars(); updateMusic();
        if (recover) fallbackSplitMap(currentMap[0], mapPane, mapSettled, currentMap, true, "地图启动被中断");
        else showSplitMap(intent, mapPane, mapSettled, currentMap, true);
    }
    private void showSplitMap(Intent target, FrameLayout pane, Runnable settled, String[] currentMap, boolean allowFallback) {
        String pkg = target.getComponent().getPackageName(), key = splitCompatibilityKey(target);
        currentMap[0] = pkg;
        if (!key.isEmpty() && prefs.getBoolean(key, false)) {
            fallbackSplitMap(pkg, pane, settled, currentMap, allowFallback, "此地图不支持在辅屏显示"); return;
        }
        embeddedMap = new EmbeddedAppView(this, target, adbConnection, adbHost(), adbPort(), "地图", new EmbeddedAppView.Listener() {
            @Override public void ready() {
                prefs.edit().putString("split_last_working_map", pkg).apply();
                settled.run();
            }
            @Override public void failed(String message, boolean incompatible) {
                if (incompatible && !key.isEmpty()) prefs.edit().putBoolean(key, true).apply();
                EmbeddedAppView failed = embeddedMap;
                pane.post(() -> {
                    if (!splitOpen || embeddedMap != failed || failed == null || failed.getParent() != pane) return;
                    embeddedMap = null; failed.close(); pane.removeView(failed);
                    fallbackSplitMap(pkg, pane, settled, currentMap, allowFallback, message);
                });
            }
        });
        pane.addView(embeddedMap, new FrameLayout.LayoutParams(-1, -1));
    }
    private void fallbackSplitMap(String failed, FrameLayout pane, Runnable settled, String[] currentMap, boolean allowFallback, String message) {
        if (allowFallback) {
            String last = prefs.getString("split_last_working_map", "");
            for (String candidate : new String[]{last, "com.autonavi.amapauto"}) {
                if (candidate.isEmpty() || failed.equals(candidate) || candidate.equals(selectedMusicPackage())) continue;
                Intent fallback = getPackageManager().getLaunchIntentForPackage(candidate);
                if (fallback == null || fallback.getComponent() == null || prefs.getBoolean(splitCompatibilityKey(fallback), false)) continue;
                toast("地图无法在分屏中显示，尝试恢复兼容地图");
                showSplitMap(fallback, pane, settled, currentMap, false); return;
            }
        }
        TextView note = text(message + "\n分屏已保留，可使用顶部「全屏地图」", 16, Color.WHITE);
        note.setGravity(Gravity.CENTER); note.setPadding(dp(20), dp(16), dp(20), dp(16));
        pane.addView(note, new FrameLayout.LayoutParams(-1, -1));
        settled.run();
    }
    private void openEmbeddedMusic(String mapPackage, FrameLayout pane, View card, TextView note, android.widget.Button mode) {
        if (!pane.isAttachedToWindow() || !splitOpen || embeddedMusic != null) return;
        String player = selectedMusicPackage();
        Intent target = player.isEmpty() ? null : getPackageManager().getLaunchIntentForPackage(player);
        if (target == null || target.getComponent() == null) {
            note.setText("请在音乐卡片中选择播放器，或先播放歌曲，再点「完整音乐」。"); return;
        }
        if (player.equals(mapPackage) || player.equals(getPackageName())) {
            note.setText("此应用不能同时作为地图和播放器使用。请选择其他播放器。"); return;
        }
        String key = splitCompatibilityKey(target);
        if (!key.isEmpty() && prefs.getBoolean(key, false)) {
            note.setText("此版本播放器不支持辅屏，可使用顶部「全屏音乐」。"); return;
        }
        note.setText("");
        embeddedMusic = new EmbeddedAppView(this, target, adbConnection, adbHost(), adbPort(), "播放器", new EmbeddedAppView.Listener() {
            @Override public void ready() { }
            @Override public void failed(String message, boolean incompatible) {
                if (incompatible && !key.isEmpty()) prefs.edit().putBoolean(key, true).apply();
                EmbeddedAppView failed = embeddedMusic;
                // Texture and display callbacks must finish before removing their view.
                pane.post(() -> {
                    if (failed == null || embeddedMusic != failed || failed.getParent() != pane) return;
                    closeEmbeddedMusic(); card.setVisibility(View.VISIBLE); mode.setText("完整音乐");
                    note.setText(message + "\n已切回音乐卡片");
                });
            }
        });
        card.setVisibility(View.GONE); mode.setText("音乐卡片");
        pane.addView(embeddedMusic, new FrameLayout.LayoutParams(-1, -1));
    }
    private void closeEmbeddedMusic() {
        if (embeddedMusic == null) return;
        EmbeddedAppView old = embeddedMusic; embeddedMusic = null; old.close();
        if (old.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) old.getParent()).removeView(old);
    }
    private void closeEmbeddedMap() {
        splitHandler.removeCallbacks(releaseStoppedSplit);
        splitOpen = false; splitTarget = null; splitMapSettled = false;
        closeEmbeddedMusic();
        if (embeddedMap == null) return;
        EmbeddedAppView old = embeddedMap; embeddedMap = null; old.close();
    }
    private void showVehicleBridge() {
        TextView snapshot = text("", 14, INK);
        snapshot.setTextIsSelectable(true);
        snapshot.setPadding(dp(22), dp(12), dp(22), dp(16));
        ScrollView scroll = new ScrollView(this); scroll.addView(snapshot);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("车辆数据诊断").setView(scroll)
            .setNeutralButton("无线 ADB 设置", (d, i) -> showAdbConnection())
            .setPositiveButton("关闭", null).create();
        Runnable refresh = new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing()) return;
                String value = vehicleDiagnostics();
                if (!android.text.TextUtils.equals(snapshot.getText(), value)) snapshot.setText(value);
                snapshot.postDelayed(this, 2000);
            }
        };
        dialog.setOnDismissListener(d -> snapshot.removeCallbacks(refresh));
        dialog.show(); refresh.run();
    }
    private String vehicleDiagnostics() {
        org.json.JSONObject data = vehicleBridge.data();
        String denied = "";
        if (VehicleCards.permissionDenied(data, "ac_start")) denied += "\n空调：ADB 辅助进程缺少厂商权限";
        if (VehicleCards.permissionDenied(data, "trip_distance_raw")) denied += "\n本次里程：ADB 辅助进程缺少厂商权限";
        return adbConnection.diagnostics() + (denied.isEmpty() ? "" : "\n接口权限：" + denied)
            + "\n\n实时接口值／错误：\n" + vehicleBridge.diagnostics() + "\n\n查看胎压和能耗不需要单独授权。请与原车界面对照数据。";
    }
    private void showAdbConnection() {
        android.content.Context themed = new android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Light_Dialog_Alert);
        LinearLayout content = new LinearLayout(themed); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(20), dp(8), dp(20), dp(12));
        TextView note = new TextView(themed);
        note.setText("首次在系统弹窗勾选“始终允许”即可。后续使用同一密钥自动连接，胎压、能耗无需单独授权。如果车机清除了授权，可在这里手动连接。仅支持本机传统 TCP ADB，不支持配对码/TLS。");
        note.setTextColor(INK); note.setTextSize(13); content.addView(note);
        TextView advanced = new TextView(themed); advanced.setText("高级配置：地址与端口 ▾"); advanced.setTextColor(0xff087bff); advanced.setPadding(0, dp(12), 0, dp(8)); content.addView(advanced);
        LinearLayout advancedFields = new LinearLayout(themed); advancedFields.setOrientation(LinearLayout.VERTICAL); advancedFields.setVisibility(View.GONE); content.addView(advancedFields);
        android.widget.EditText host = new android.widget.EditText(themed); host.setSingleLine(); host.setHint("本机地址");
        host.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        host.setText(prefs.getString("adb_host", "127.0.0.1")); advancedFields.addView(host);
        android.widget.EditText port = new android.widget.EditText(themed); port.setSingleLine(); port.setHint("TCP端口");
        port.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); port.setText(String.valueOf(prefs.getInt("adb_port", 5555))); advancedFields.addView(port);
        advanced.setOnClickListener(v -> advancedFields.setVisibility(advancedFields.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        TextView status = new TextView(themed); status.setTextColor(INK); status.setTextSize(13); status.setPadding(0, dp(12), 0, dp(8)); status.setText(adbConnection.state()); content.addView(status);
        LinearLayout actions = new LinearLayout(themed);
        android.widget.Button connect = new android.widget.Button(themed); connect.setText("连接并启动");
        android.widget.Button disconnect = new android.widget.Button(themed); disconnect.setText("断开ADB");
        actions.addView(connect, new LinearLayout.LayoutParams(0, -2, 1)); actions.addView(disconnect, new LinearLayout.LayoutParams(0, -2, 1)); content.addView(actions);
        connect.setOnClickListener(v -> {
            int number;
            try { number = Integer.parseInt(port.getText().toString().trim()); if (number < 1 || number > 65535) throw new NumberFormatException(); }
            catch (NumberFormatException error) { port.setError("请输入1–65535"); return; }
            String address = host.getText().toString().trim(); if (address.isEmpty()) { host.setError("请输入本机地址"); return; }
            prefs.edit().putString("adb_host", address).putInt("adb_port", number).apply(); adbConnection.connect(address, number);
        });
        disconnect.setOnClickListener(v -> adbConnection.disconnect());
        adbConnection.observe(() -> status.setText(adbConnection.state()));
        ScrollView scroll = new ScrollView(themed); scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(themed).setTitle("应用内无线ADB").setView(scroll)
            .setPositiveButton("关闭页面", null).setNeutralButton("桥接诊断", (d, which) -> showVehicleBridge()).create();
        dialog.setOnDismissListener(d -> adbConnection.observe(null)); dialog.show();
    }
}
