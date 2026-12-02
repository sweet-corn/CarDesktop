package com.cardesk.home;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Foreground-only receiver owned by the settings detail pane. */
final class FileTransferPane implements AutoCloseable {
    static final int STORAGE_REQUEST = 315;
    private static final String FOLDER = "CarDesk";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final TextView address, status, start;
    private final Activity activity;
    private final ImageView qr;
    private volatile LanTransferServer session;
    private int generation, received;
    private volatile int completedUploads;
    private boolean closed;

    FileTransferPane(Activity activity, SettingsPanel ui, LinearLayout page) {
        this.activity = activity;
        TextView hint = ui.label("手机与车机连接同一 Wi-Fi，扫码上传。\n仅在可信网络使用，传输不加密。", 14, 0xff52657d);
        hint.setPadding(0, 0, 0, ui.dp(8)); page.addView(hint);
        start = ui.button("开启接收", this::startReceiving); page.addView(start, new LinearLayout.LayoutParams(-2, -2));
        qr = new ImageView(activity); qr.setContentDescription("手机浏览器上传二维码"); qr.setKeepScreenOn(true);
        int size = ui.dp(138);
        page.addView(qr, new LinearLayout.LayoutParams(size, size)); qr.setVisibility(android.view.View.GONE);
        address = ui.label("", 12, 0xff205faa); address.setTextIsSelectable(true); address.setVisibility(android.view.View.GONE); page.addView(address);
        address.setOnLongClickListener(v -> {
            if (session == null) return false;
            android.content.ClipboardManager clipboard = activity.getSystemService(android.content.ClipboardManager.class);
            if (clipboard == null) return false;
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("CarDesk 上传地址", session.url()));
            android.widget.Toast.makeText(activity, "已复制上传地址", android.widget.Toast.LENGTH_SHORT).show();
            return true;
        });
        status = ui.label("保存到：下载 / CarDesk", 13, 0xff52657d); status.setPadding(0, ui.dp(6), 0, 0); page.addView(status);
    }

    private void startReceiving() {
        if (closed) return;
        if (Build.VERSION.SDK_INT < 29 && activity.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, STORAGE_REQUEST); return;
        }
        LinkAddress link = wifiAddress();
        if (link == null) { status.setText("未检测到 Wi-Fi IPv4 地址，请让车机连接手机热点或同一 Wi-Fi。"); return; }
        int request = ++generation; received = 0; completedUploads = 0;
        start.setEnabled(false); status.setText("正在开启接收…");
        worker.execute(() -> {
            try (LanTransferServer server = new LanTransferServer((Inet4Address) link.getAddress(), link.getPrefixLength(), this::save, name -> activity.runOnUiThread(() -> {
                if (generation == request) status.setText("已接收 " + (++received) + " 个文件\n最近：" + name + "\n保存到：下载 / CarDesk");
            }))) {
                Bitmap code = qr(server.url());
                activity.runOnUiThread(() -> {
                    if (generation != request || activity.isFinishing() || activity.isDestroyed()) { code.recycle(); server.close(); return; }
                    session = server; qr.setImageBitmap(code); qr.setVisibility(android.view.View.VISIBLE);
                    address.setText(server.url()); address.setVisibility(android.view.View.VISIBLE);
                    status.setText("等待上传 · 10 分钟内有效\n保存到：下载 / CarDesk");
                    start.setText("停止接收"); start.setEnabled(true); start.setOnClickListener(v -> stopReceiving());
                });
                // An independent deadline also closes slow or abandoned connections.
                activity.runOnUiThread(() -> {
                    if (generation == request) start.postDelayed(expire, 10 * 60 * 1000L);
                    else server.close();
                });
                server.serve();
                activity.runOnUiThread(() -> { if (generation == request) stopReceiving(); });
            } catch (Exception error) {
                activity.runOnUiThread(() -> {
                    if (generation == request) { stopReceiving(); status.setText("无法开启接收，请检查 Wi-Fi 后重试"); }
                });
            }
        });
    }

    private final Runnable expire = () -> stopReceiving();
    void stopReceiving() {
        generation++;
        LanTransferServer old = session; session = null;
        if (old != null) old.close();
        start.removeCallbacks(expire); start.setEnabled(true); start.setText("开启接收"); start.setOnClickListener(v -> startReceiving());
        qr.setImageDrawable(null); qr.setVisibility(android.view.View.GONE); address.setText(""); address.setVisibility(android.view.View.GONE);
        status.setText("接收已停止 · 本次已保存 " + completedUploads + " 个文件\n位置：下载 / CarDesk");
    }

    @Override public void close() { closed = true; stopReceiving(); worker.shutdownNow(); }
    void onStoragePermission(int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startReceiving();
        else status.setText("需要存储权限才能保存到车机下载目录");
    }

    private LinkAddress wifiAddress() {
        ConnectivityManager manager = activity.getSystemService(ConnectivityManager.class);
        if (manager == null) return null;
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
            LinkProperties properties = manager.getLinkProperties(network);
            if (properties == null) continue;
            for (LinkAddress link : properties.getLinkAddresses()) {
                if (link.getAddress() instanceof Inet4Address && !link.getAddress().isLoopbackAddress()
                        && !link.getAddress().isLinkLocalAddress() && link.getPrefixLength() > 0) return link;
            }
        }
        return null;
    }

    private String save(String name, InputStream input, long bytes) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER);
            int dot = name.lastIndexOf('.');
            String mime = dot < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
            values.put(MediaStore.MediaColumns.MIME_TYPE, mime == null ? "application/octet-stream" : mime);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            android.content.ContentResolver resolver = activity.getContentResolver();
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("Could not create download");
            boolean done = false;
            try {
                try (OutputStream out = resolver.openOutputStream(uri, "w")) { copyExactly(input, out, bytes); }
                values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (resolver.update(uri, values, null, null) != 1) throw new IOException("Could not publish download");
                done = true;
                completedUploads++;
                try (android.database.Cursor row = resolver.query(uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                    if (row != null && row.moveToFirst()) return row.getString(0);
                } catch (RuntimeException ignored) { }
                return name;
            } finally { if (!done) resolver.delete(uri, null, null); }
        }
        File directory = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER);
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Could not create download folder");
        File staging = File.createTempFile(".incoming-", ".part", directory);
        try {
            try (FileOutputStream out = new FileOutputStream(staging)) { copyExactly(input, out, bytes); }
            int dot = name.lastIndexOf('.'); String stem = dot < 1 ? name : name.substring(0, dot), extension = dot < 1 ? "" : name.substring(dot);
            File target = new File(directory, name);
            for (int i = 1; !target.createNewFile(); i++) {
                if (i > 9999) throw new IOException("Too many duplicate files");
                target = new File(directory, stem + " (" + i + ")" + extension);
            }
            if (!staging.renameTo(target)) { target.delete(); throw new IOException("Could not publish download"); }
            completedUploads++;
            android.media.MediaScannerConnection.scanFile(activity, new String[]{target.getPath()}, null, null);
            return target.getName();
        } finally { staging.delete(); }
    }

    private static void copyExactly(InputStream in, OutputStream out, long size) throws IOException {
        if (out == null) throw new IOException("Could not open download");
        byte[] buffer = new byte[64 * 1024];
        for (long left = size; left > 0;) {
            int count = in.read(buffer, 0, (int) Math.min(buffer.length, left));
            if (count <= 0) throw new IOException("Incomplete upload");
            out.write(buffer, 0, count); left -= count;
        }
    }

    private Bitmap qr(String value) throws Exception {
        int size = 480;
        com.google.zxing.common.BitMatrix matrix = new QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, size, size);
        int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) pixels[y * size + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }
}
