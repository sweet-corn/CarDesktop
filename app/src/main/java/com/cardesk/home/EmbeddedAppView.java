package com.cardesk.home;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/** One private secondary display; never mirrors the primary display. */
final class EmbeddedAppView extends FrameLayout implements TextureView.SurfaceTextureListener {
    interface Listener {
        void ready();
        void failed(String message, boolean incompatible);
    }

    private static final String TAG = "CarDeskSplit";
    private final Activity activity;
    private final Intent intent;
    private final AdbConnectionManager adb;
    private final String host;
    private final int port;
    private final String label;
    private final Listener listener;
    private final TextureView picture;
    private final TextView status;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Surface surface;
    private VirtualDisplay display;
    private int displayId = -1, renderWidth, renderHeight;
    private boolean touchBusy, touchAllowed, validGesture, closed, failed;
    private boolean launchAccepted, frameReceived;
    private Runnable cancelLaunch, cancelGesture;
    private int downX, downY;
    private final Runnable noFrame = this::onStartupTimeout;

    EmbeddedAppView(Activity activity, Intent intent, AdbConnectionManager adb, String host, int port, String label, Listener listener) {
        super(activity);
        this.activity = activity; this.intent = new Intent(intent); this.adb = adb; this.host = host; this.port = port;
        this.label = label; this.listener = listener;
        setBackgroundColor(0xff1c2630);
        picture = new TextureView(activity); picture.setSurfaceTextureListener(this);
        addView(picture, new LayoutParams(-1, -1));
        status = new TextView(activity); status.setTextColor(Color.WHITE); status.setTextSize(14);
        status.setGravity(Gravity.CENTER); status.setPadding(12, 10, 12, 10); status.setBackgroundColor(0xcc1c2630);
        addView(status, new LayoutParams(-1, -2, Gravity.CENTER));
        showStatus("正在准备" + label + "画面…");
        picture.setOnTouchListener((v, event) -> gesture(event));
    }

    private void showStatus(String message) { status.setText(message); status.setVisibility(View.VISIBLE); }
    private void onStartupTimeout() { fail(label + "未在分屏内完成启动，可全屏打开", false); }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!closed && !failed && !touchAllowed) { main.removeCallbacks(noFrame); main.postDelayed(noFrame, 12000); }
    }

    @Override protected void onDetachedFromWindow() { close(); super.onDetachedFromWindow(); }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        if (closed || failed || display != null || width < 1 || height < 1) return;
        try {
            texture.setDefaultBufferSize(width, height);
            surface = new Surface(texture);
            DisplayManager manager = activity.getSystemService(DisplayManager.class);
            display = manager.createVirtualDisplay("CarDesk " + label, width, height,
                activity.getResources().getDisplayMetrics().densityDpi, surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                new VirtualDisplay.Callback() {
                    @Override public void onStopped() {
                        if (!closed && !failed && display != null) fail(label + "虚拟屏已停止", false);
                    }
                }, main);
            if (display == null || display.getDisplay() == null || !display.getDisplay().isValid()) {
                fail("车机未能创建" + label + "虚拟屏", false); return;
            }
            renderWidth = width; renderHeight = height;
            final int id = displayId = display.getDisplay().getDisplayId();
            Log.i(TAG, "Display " + id + " attached for " + intent.getComponent().getPackageName());
            ActivityManager activities = activity.getSystemService(ActivityManager.class);
            if (Build.VERSION.SDK_INT >= 29 && activities != null && activities.isActivityStartAllowedOnDisplay(activity, id, intent)) {
                try {
                    activity.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle());
                    launchAccepted = true;
                    updateReady();
                    return;
                } catch (SecurityException error) {
                    Log.i(TAG, "Direct app start denied", error);
                    if (MapLaunchResult.unsupported(error.getMessage())) { fail(label + "不支持在辅助显示屏运行，可全屏打开", true); return; }
                }
            }
            showStatus("正在请求车机在分屏中打开" + label + "…");
            cancelLaunch = adb.launchOnDisplay(host, port, intent.getComponent(), id, result -> {
                if (closed || failed || displayId != id) return;
                cancelLaunch = null;
                if (MapLaunchResult.unsupported(result)) fail(label + "不支持在辅助显示屏运行，可全屏打开", true);
                else if (!MapLaunchResult.accepted(result)) fail("未能在分屏中启动" + label + "\n" + (result.isEmpty() ? "无返回信息" : result), false);
                else { launchAccepted = true; updateReady(); }
            });
        } catch (RuntimeException error) {
            Log.e(TAG, "Virtual display startup failed", error);
            fail(label + "虚拟屏不可用：" + error.getClass().getSimpleName(), false);
        }
    }

    // Keep the active producer's display size stable; TextureView scales to the current pane.
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) { }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        if (!closed) fail(label + "画面已断开", false);
        return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {
        if (displayId > 0) { frameReceived = true; updateReady(); }
    }
    private void updateReady() {
        if (displayId > 0 && launchAccepted && frameReceived && !touchAllowed) {
            touchAllowed = true;
            main.removeCallbacks(noFrame);
            status.setVisibility(View.GONE);
            listener.ready();
        }
    }

    private boolean gesture(MotionEvent e) {
        if (!touchAllowed || displayId <= 0) return false;
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) validGesture = false;
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_UP) return true;
        int x = axis(e.getX(), picture.getWidth(), renderWidth), y = axis(e.getY(), picture.getHeight(), renderHeight);
        if (action == MotionEvent.ACTION_DOWN) { downX = x; downY = y; validGesture = !touchBusy; return true; }
        if (!validGesture || touchBusy) return true;
        validGesture = false;
        int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
        long elapsed = e.getEventTime() - e.getDownTime();
        int duration = Math.abs(x - downX) <= slop && Math.abs(y - downY) <= slop && elapsed < 400
            ? 0 : (int) Math.max(100, Math.min(600, elapsed));
        int id = displayId;
        touchBusy = true;
        cancelGesture = adb.displayGesture(host, port, id, downX, downY, x, y, duration, result -> {
            if (id != displayId) return;
            cancelGesture = null;
            touchBusy = false;
            if (!result.contains("TOUCH_RESULT:0") || result.contains("Error") || result.contains("Exception"))
                showStatus("车机未确认虚拟屏触控\n" + result);
            else status.setVisibility(View.GONE);
        });
        return true;
    }
    private static int axis(float location, int viewSize, int renderSize) {
        return Math.max(0, Math.min(renderSize - 1, (int) (location * renderSize / Math.max(1, viewSize))));
    }
    void close() { if (!closed) { closed = true; release(); } }
    private void fail(String message, boolean incompatible) {
        if (closed || failed) return;
        failed = true;
        Log.w(TAG, "Display " + displayId + ", " + intent.getComponent().getPackageName() + ": " + message);
        release();
        showStatus(message);
        listener.failed(message, incompatible);
    }
    private void release() {
        main.removeCallbacks(noFrame);
        if (cancelLaunch != null) { cancelLaunch.run(); cancelLaunch = null; }
        if (cancelGesture != null) { cancelGesture.run(); cancelGesture = null; }
        touchAllowed = false; touchBusy = false; validGesture = false; displayId = -1;
        launchAccepted = false; frameReceived = false;
        VirtualDisplay oldDisplay = display; display = null;
        Surface oldSurface = surface; surface = null;
        try { if (oldDisplay != null) oldDisplay.release(); }
        catch (RuntimeException error) { Log.w(TAG, "Virtual display release failed", error); }
        finally {
            try { if (oldSurface != null) oldSurface.release(); }
            catch (RuntimeException error) { Log.w(TAG, "Display surface release failed", error); }
        }
    }
}
