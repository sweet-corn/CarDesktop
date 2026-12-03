package com.cardesk.home;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** One bounded, local-only HTTP upload session. Never serves received files. */
final class LanTransferServer implements Closeable {
    static final long MAX_BYTES = 256L * 1024 * 1024;
    private static final int LINE_LIMIT = 4096;
    interface Store { String save(String name, InputStream input, long size) throws IOException; }

    private final ServerSocket listener;
    private final Inet4Address address;
    private final int prefix;
    private final String token;
    private final Store store;
    private final Consumer<String> received;
    private volatile Socket active;
    private volatile boolean closed;
    private final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(10);

    LanTransferServer(Inet4Address address, int prefix, Store store, Consumer<String> received) throws IOException {
        this.address = address; this.prefix = prefix; this.store = store; this.received = received;
        byte[] secret = new byte[24]; new SecureRandom().nextBytes(secret);
        StringBuilder key = new StringBuilder();
        for (byte b : secret) key.append(String.format(Locale.ROOT, "%02x", b & 255));
        token = key.toString();
        listener = new ServerSocket();
        try { listener.bind(new InetSocketAddress(address, 0), 4); listener.setSoTimeout(1000); }
        catch (IOException error) { listener.close(); throw error; }
    }

    String url() { return "http://" + address.getHostAddress() + ":" + listener.getLocalPort() + "/" + token + "/"; }

    void serve() {
        try {
            while (!closed && System.nanoTime() < deadline) {
                try (Socket socket = listener.accept()) {
                    active = socket;
                    if (closed || !sameSubnet(address.getAddress(), socket.getInetAddress().getAddress(), prefix)) continue;
                    socket.setSoTimeout(4000);
                    try { handle(socket); } catch (IOException ignored) { }
                } catch (java.net.SocketTimeoutException ignored) { }
                finally { active = null; }
            }
        } catch (IOException ignored) { }
        finally { close(); }
    }

    private void handle(Socket socket) throws IOException {
        InputStream input = new BufferedInputStream(socket.getInputStream());
        long headerDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        String request = line(input, headerDeadline);
        String[] parts = request.split(" ", -1);
        if (parts.length != 3 || !("HTTP/1.1".equals(parts[2]) || "HTTP/1.0".equals(parts[2]))) { error(socket, 400, "Invalid request"); return; }
        Map<String, String> headers = new HashMap<>();
        int chars = 0;
        while (true) {
            String value = line(input, headerDeadline);
            if (value.isEmpty()) break;
            chars += value.length();
            int colon = value.indexOf(':');
            if (colon < 1 || chars > 16000 || headers.size() >= 48) { error(socket, 400, "Invalid headers"); return; }
            String key = value.substring(0, colon).toLowerCase(Locale.ROOT);
            if (!key.matches("[a-z0-9-]+") || headers.put(key, value.substring(colon + 1).trim()) != null) { error(socket, 400, "Invalid headers"); return; }
        }
        String host = address.getHostAddress() + ":" + listener.getLocalPort();
        if (!host.equals(headers.get("host"))) { error(socket, 400, "Invalid host"); return; }
        String root = "/" + token + "/";
        if ("GET".equals(parts[0]) && root.equals(parts[1])) {
            reply(socket, "200 OK", "text/html; charset=utf-8", PAGE); return;
        }
        if (!"POST".equals(parts[0]) || !(root + "upload").equals(parts[1])) { error(socket, 404, "Session not found"); return; }
        if (!("http://" + host).equals(headers.get("origin")) || headers.containsKey("transfer-encoding")
                || !"application/octet-stream".equals(headers.get("content-type"))) { error(socket, 403, "Upload must come from the transfer page"); return; }
        long size;
        try { size = Long.parseLong(headers.get("content-length")); }
        catch (NumberFormatException error) { error(socket, 411, "Content-Length required"); return; }
        if (size < 0 || size > MAX_BYTES) { error(socket, 413, "Maximum file size: 256 MiB"); return; }
        String name;
        try { name = safeName(java.net.URLDecoder.decode(headers.getOrDefault("x-file-name", ""), "UTF-8")); }
        catch (IllegalArgumentException malformed) { error(socket, 400, "Invalid file name"); return; }
        try {
            String saved = store.save(name, new InputStream() {
                @Override public int read() throws IOException { checkTime(); return input.read(); }
                @Override public int read(byte[] b, int off, int len) throws IOException { checkTime(); return input.read(b, off, len); }
                private void checkTime() throws IOException { if (closed || System.nanoTime() >= deadline) throw new IOException("Session closed"); }
            }, size);
            received.accept(saved);
            reply(socket, "200 OK", "text/plain; charset=utf-8", saved);
        } catch (IOException | SecurityException | IllegalStateException error) {
            error(socket, 500, "Could not save file: check space, connection or session expiration");
        }
    }

    static boolean sameSubnet(byte[] a, byte[] b, int prefix) {
        if (a.length != 4 || b.length != 4 || prefix < 1 || prefix > 32) return false;
        for (int bit = 0; bit < prefix; bit++) if (((a[bit / 8] ^ b[bit / 8]) & (128 >> (bit % 8))) != 0) return false;
        return true;
    }

    static String safeName(String value) {
        String name = value.replaceAll("[\\p{C}/\\\\:*?\"<>|]", "_").trim().replaceFirst("^[. ]+", "");
        if (name.isEmpty()) return "upload";
        if (name.codePointCount(0, name.length()) <= 56) return name;
        int dot = name.lastIndexOf('.');
        String extension = dot > 0 && name.length() - dot <= 12 && name.substring(dot).matches("\\.[a-zA-Z0-9]+") ? name.substring(dot) : "";
        return name.substring(0, name.offsetByCodePoints(0, 56 - extension.length())) + extension;
    }

    private static String line(InputStream input, long by) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (out.size() <= LINE_LIMIT && System.nanoTime() < by) {
            int b = input.read();
            if (b < 0) break;
            if (b == '\r') { if (input.read() == '\n') return out.toString("ISO-8859-1"); break; }
            if (b == '\n' || b == 0) break;
            out.write(b);
        }
        throw new IOException("Invalid HTTP line");
    }

    private static void error(Socket socket, int code, String message) throws IOException {
        reply(socket, code + " Error", "text/plain; charset=utf-8", message);
    }
    private static void reply(Socket socket, String status, String type, String value) throws IOException {
        byte[] body = value.getBytes(StandardCharsets.UTF_8);
        OutputStream out = socket.getOutputStream();
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
            + "\r\nConnection: close\r\nCache-Control: no-store\r\nReferrer-Policy: same-origin\r\nX-Content-Type-Options: nosniff"
            + "\r\nContent-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(body); out.flush();
    }
    @Override public void close() {
        closed = true;
        try { listener.close(); } catch (IOException ignored) { }
        Socket socket = active;
        if (socket != null) try { socket.close(); } catch (IOException ignored) { }
    }

    private static final String PAGE = "<!doctype html><html lang=zh-CN><meta charset=utf-8><meta name=viewport content=\"width=device-width, initial-scale=1\">"
        + "<title>CarDesk 文件互传</title><style>body{font:16px system-ui;background:#edf3fc;margin:0;color:#20334b}main{max-width:480px;margin:8vh auto;padding:24px;background:white;border-radius:24px}h1{font-size:25px}input,button,progress{display:block;width:100%;margin:16px 0}button{border:0;border-radius:14px;padding:14px;background:#205eb5;color:white;font-size:17px}pre{white-space:pre-wrap;overflow-wrap:anywhere}</style>"
        + "<main><h1>发送到 CarDesk</h1><p>选择照片、视频或其他文件。单个文件最多 256 MiB。</p><input id=f type=file multiple aria-label=选择文件><button id=b disabled>上传到车机</button><progress id=p max=100 value=0></progress><pre id=s aria-live=polite>若按钮一直不可用，请用手机系统浏览器重新打开扫码链接。</pre></main>"
        + "<script>const f=document.getElementById('f'),b=document.getElementById('b'),p=document.getElementById('p'),s=document.getElementById('s');"
        + "const nl=String.fromCharCode(10);"
        + "function failure(status){switch(status){case 403:return '浏览器没有通过上传验证，请用系统浏览器重新扫码';case 404:return '接收已停止或链接过期，请在车机重新开启接收';case 411:return '浏览器没有提供文件大小，请用系统浏览器重试';case 413:return '文件超过 256 MiB';case 500:return '车机未能保存文件，请检查存储空间并确认仍在接收';default:return '上传失败（HTTP '+status+'）'}}"
        + "function send(file){return new Promise((resolve,reject)=>{const x=new XMLHttpRequest();x.open('POST','upload');x.timeout=600000;x.setRequestHeader('Content-Type','application/octet-stream');x.setRequestHeader('X-File-Name',encodeURIComponent(file.name));x.upload.onprogress=e=>{if(e.lengthComputable)p.value=100*e.loaded/e.total};x.onload=()=>x.status===200?resolve(x.responseText):reject(failure(x.status));x.onerror=x.ontimeout=x.onabort=()=>reject('连接中断，请确认仍在同一 Wi-Fi 且车机仍在接收');x.send(file)})}"
        + "b.onclick=async()=>{if(!f.files.length){s.textContent='请先选择文件';return}b.disabled=f.disabled=true;s.textContent='';try{for(const file of Array.from(f.files)){p.value=0;try{if(file.size>268435456)throw '文件超过 256 MiB';s.textContent+='正在发送：'+file.name+nl;const name=await send(file);p.value=100;s.textContent+='已保存：'+name+nl}catch(e){s.textContent+=e+nl}}}finally{b.disabled=f.disabled=false}};"
        + "s.textContent='请选择文件后点上传';b.disabled=false;</script></html>";
}
