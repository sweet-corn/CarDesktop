package com.cardesk.home;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** Activity-scoped local ADB. The vehicle stream does not expose a second IPC endpoint. */
public final class AdbConnectionManager {
    private final Context context;
    private final VehicleBridge bridge;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile LocalAdbClient client;
    private volatile LocalAdbClient permissionClient;
    private Runnable commandTimeout;
    private final ExecutorService permissions = Executors.newSingleThreadExecutor();
    private boolean granting;
    private int generation;
    private String state = "未连接";
    private String bridgeOutput = "尚无启动输出";
    private boolean sampleSeen;
    private boolean authorizing, foreground, reconnectNeeded, sessionAuthenticated;
    private Runnable authenticated = () -> { };
    private boolean trustedBefore() { return context.getSharedPreferences("adb_identity", Context.MODE_PRIVATE).getBoolean("authenticated", false); }
    private void rememberAuthentication() { context.getSharedPreferences("adb_identity", Context.MODE_PRIVATE).edit().putBoolean("authenticated", true).apply(); }
    private String host;
    private int port;
    private int retryCount;
    private static final int[] RETRY_DELAY_MS = {1000, 2000, 4000, 8000, 15000};
    private final Runnable reconnect = () -> {
        if (foreground && reconnectNeeded && client == null) {
            reconnectNeeded = false;
            startConnection(host, port, false);
        }
    };
    public String diagnostics() { return state + "\n\n辅助进程输出：\n" + bridgeOutput; }
    private Runnable observer = () -> { };
    public AdbConnectionManager(Context context, VehicleBridge bridge) { this.context = context.getApplicationContext(); this.bridge = bridge; }
    public String state() { return state; }
    void onAuthenticated(Runnable callback) { authenticated = callback; }
    boolean isAuthenticated() { return sessionAuthenticated; }
    void foreground(boolean value) {
        foreground = value;
        main.removeCallbacks(reconnect);
        if (value && reconnectNeeded) { retryCount = 0; main.post(reconnect); }
    }
    public void observe(Runnable callback) { observer = callback == null ? () -> { } : callback; }
    private void update(int request, String message) {
        main.post(() -> { if (generation == request) { state = message; observer.run(); } });
    }
    void connectOnLaunch(String host, int port) { connect(host, port, !trustedBefore()); }
    public void connect(String host, int port) { connect(host, port, true); }
    private void connect(String host, int port, boolean allowPrompt) {
        disconnect();
        retryCount = 0;
        startConnection(host, port, allowPrompt);
    }
    private void startConnection(String host, int port, boolean allowPrompt) {
        if (port < 1 || port > 65535) { state = "端口必须为 1–65535"; observer.run(); return; }
        int request = ++generation;
        sampleSeen = false;
        this.host = host; this.port = port;
        authorizing = true;
        bridgeOutput = "尚无启动输出";
        LocalAdbClient current = new LocalAdbClient(context); client = current;
        state = "正在准备ADB连接…"; observer.run();
        worker.execute(() -> {
            boolean authorized = false, authDenied = false;
            try {
                current.connect(host, port, allowPrompt, message -> update(request, message));
                authorized = true;
                rememberAuthentication();
                main.post(() -> {
            if (generation != request) return;
                    authorizing = false;
                    sessionAuthenticated = true;
                    state = "ADB已认证，正在启动只读辅助进程…";
                    observer.run(); authenticated.run();
                });
                main.postDelayed(() -> {
                    if (generation != request || client != current || sampleSeen) return;
                    state = "ADB已认证，但尚未收到车辆快照；请检查桥接诊断";
                    observer.run();
                }, 8000);
                main.postDelayed(() -> {
                    if (generation == request && client == current && !sampleSeen) current.close();
                }, 18000);
                StringBuilder output = new StringBuilder();
                LineBuffer lines = new LineBuffer();
                current.shell(VehicleBridge.startCommand("stream"), 12000, chunk -> lines.append(chunk, line -> {
                    if (line.startsWith(VehicleBridgeMain.SNAPSHOT_PREFIX)) {
                        try {
                            JSONObject sample = new JSONObject(line.substring(VehicleBridgeMain.SNAPSHOT_PREFIX.length()));
                            if (sample.optInt("protocol") == VehicleBridge.PROTOCOL) main.post(() -> {
                                if (generation != request) return;
                                bridge.receive(sample);
                                if (!sampleSeen) { sampleSeen = true; retryCount = 0; state = "ADB已认证，已收到车辆快照；各接口状态见诊断"; observer.run(); }
                            });
                            return;
                        } catch (org.json.JSONException ignored) { line = "BRIDGE_INVALID_SNAPSHOT"; }
                    }
                    output.append(line).append('\n');
                    if (output.length() > 6000) output.delete(0, output.length() - 6000);
                    String report = output.toString();
                    main.post(() -> { if (generation == request) { bridgeOutput = report; observer.run(); } });
                }));
                update(request, "车辆辅助进程已退出，请查看桥接诊断");
            } catch (LocalAdbClient.AuthorizationRequired e) { authDenied = true; update(request, "车机不认可当前ADB密钥；请在无线ADB设置中手动连接并确认一次"); }
            catch (java.net.SocketTimeoutException e) { update(request, "ADB连接超时，请检查车机调试状态及端口"); }
            catch (Exception e) {
                String message = e.getMessage();
                update(request, "ADB连接失败：" + e.getClass().getSimpleName() + (message == null ? "" : " · " + message));
            } finally {
                current.close();
                boolean mayRetry = !authDenied && (authorized || trustedBefore());
                main.post(() -> {
                    if (generation != request) return;
                    client = null; authorizing = false; sessionAuthenticated = false; bridge.clear();
                    if (mayRetry && retryCount < RETRY_DELAY_MS.length) {
                        int delay = RETRY_DELAY_MS[retryCount++]; reconnectNeeded = true;
                        state += " · 将静默重试（" + retryCount + "/" + RETRY_DELAY_MS.length + "）"; observer.run();
                        if (foreground) main.postDelayed(reconnect, delay);
                    }
                });
            }
        });
    }
    public void disconnect() {
        generation++;
        main.removeCallbacks(reconnect);
        authorizing = false; reconnectNeeded = false; sessionAuthenticated = false;
        LocalAdbClient previous = client; client = null;
        if (previous != null) previous.close();
        bridge.clear();
        state = "ADB已断开"; observer.run();
    }
    public void grantMusicAccess(String host, int port, java.util.function.Consumer<String> complete) {
        executeFixedCommand(host, port, "cmd notification allow_listener com.cardesk.home/com.cardesk.home.MusicNotificationListener", complete);
    }
    public void openRecents(String host, int port, java.util.function.Consumer<String> complete) {
        executeFixedCommand(host, port, "input keyevent 187; echo CAR_DESK_RECENTS_RESULT:$?", complete);
    }
    void climate(String host, int port, String command, java.util.function.Consumer<String> complete) {
        if (!VehicleBridge.isClimateCommand(command)) { complete.accept("不支持的空调操作"); return; }
        executeFixedCommand(host, port, VehicleBridge.startCommand(command), 8192, complete);
    }
    Runnable readBatteryHealth(String host, int port, java.util.function.Consumer<String> complete) {
        return executeFixedCommand(host, port, BatteryHealth.command(), 2048, complete);
    }
    Runnable launchOnDisplay(String host, int port, android.content.ComponentName target, int display, java.util.function.Consumer<String> complete) {
        String component = target.flattenToString();
        if (display <= 0 || !component.matches("[a-zA-Z0-9_.$/]+")) { complete.accept("分屏启动参数无效"); return () -> { }; }
        return executeFixedCommand(host, port, "am start --display " + display + " -a android.intent.action.MAIN"
            + " -c android.intent.category.LAUNCHER -n '" + component + "'; echo MAP_RESULT:$?", 2048, complete);
    }
    Runnable displayGesture(String host, int port, int display, int x, int y, int endX, int endY, int duration, java.util.function.Consumer<String> complete) {
        if (display <= 0) { complete.accept("分屏画面已关闭"); return () -> { }; }
        String gesture = duration == 0 ? "tap " + x + " " + y : "swipe " + x + " " + y + " " + endX + " " + endY + " " + duration;
        return executeFixedCommand(host, port, "input touchscreen -d " + display + " " + gesture + "; echo TOUCH_RESULT:$?", 1024, complete);
    }
    private void executeFixedCommand(String host, int port, String command, java.util.function.Consumer<String> complete) {
        executeFixedCommand(host, port, command, 1024, complete);
    }
    private Runnable executeFixedCommand(String host, int port, String command, int limit, java.util.function.Consumer<String> complete) {
        if (authorizing) { complete.accept("无线ADB正在连接，请稍候再试"); return () -> { }; }
        if (granting) { complete.accept("ADB操作正在执行，请稍候"); return () -> { }; }
        granting = true;
        LocalAdbClient connection = new LocalAdbClient(context); permissionClient = connection;
        Runnable timeout = () -> {
            if (permissionClient != connection) return;
            cancelCommand();
            complete.accept("ADB操作超时，结果未知，请检查系统授权及实际状态");
        };
        commandTimeout = timeout;
        main.postDelayed(timeout, 70000);
        permissions.execute(() -> {
            String result;
            try {
                connection.connect(host, port, false, message -> { });
                rememberAuthentication();
                StringBuilder response = new StringBuilder();
                connection.shell(command, chunk -> {
                    response.append(chunk);
                    if (response.length() > limit) response.delete(0, response.length() - limit);
                });
                result = response.toString().trim();
            } catch (LocalAdbClient.AuthorizationRequired error) { result = "车机未接受ADB密钥，请检查无线ADB连接"; }
            catch (Exception error) { result = "ADB操作失败：" + error.getClass().getSimpleName(); }
            finally { connection.close(); }
            String output = result;
            main.post(() -> {
                main.removeCallbacks(timeout);
                if (permissionClient != connection) return;
                cancelCommand(); complete.accept(output);
            });
        });
        return () -> { if (permissionClient == connection) cancelCommand(); };
    }
    private void cancelCommand() {
        if (commandTimeout != null) main.removeCallbacks(commandTimeout);
        commandTimeout = null;
        LocalAdbClient pending = permissionClient; permissionClient = null; granting = false;
        if (pending != null) pending.close();
    }
    public void close() {
        disconnect(); worker.shutdownNow(); observer = () -> { };
        cancelCommand(); permissions.shutdownNow();
    }

    static final class LineBuffer {
        private static final int MAX_LINE = 32768;
        private final StringBuilder line = new StringBuilder();
        private boolean dropping;
        void append(String chunk, java.util.function.Consumer<String> handle) {
            for (int i = 0; i < chunk.length(); i++) {
                char c = chunk.charAt(i);
                if (c == '\n') {
                    if (!dropping) handle.accept(line.toString().trim());
                    line.setLength(0); dropping = false;
                } else if (!dropping) {
                    if (line.length() >= MAX_LINE) { line.setLength(0); dropping = true; }
                    else line.append(c);
                }
            }
        }
    }
}
