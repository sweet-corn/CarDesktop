package com.cardesk.home;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.*;

public class LanTransferServerTest {
    @Test public void namesAndSubnetAreBounded() throws Exception {
        assertEquals("音乐.mp3", LanTransferServer.safeName("音乐.mp3"));
        assertEquals("_.._a_b.txt", LanTransferServer.safeName("../../a\\b.txt"));
        assertTrue(LanTransferServer.sameSubnet(new byte[]{10, 0, 0, 1}, new byte[]{10, 0, 0, 62}, 26));
        assertFalse(LanTransferServer.sameSubnet(new byte[]{10, 0, 0, 1}, new byte[]{10, 0, 0, 65}, 26));
    }

    @Test(timeout = 8000) public void sessionRequiresTokenAndOriginAndAcceptsFile() throws Exception {
        Inet4Address local = (Inet4Address) InetAddress.getByName("127.0.0.1");
        AtomicReference<String> saved = new AtomicReference<>();
        try (LanTransferServer server = new LanTransferServer(local, 8, (name, input, size) -> {
            if (size != 3 || input.read() != 'a' || input.read() != 'b' || input.read() != 'c') throw new IOException();
            saved.set(name); return name;
        }, name -> { })) {
            Thread worker = new Thread(server::serve); worker.setDaemon(true); worker.start();
            URI url = URI.create(server.url());
            String host = url.getRawAuthority();
            assertTrue(request(url, "GET / HTTP/1.1\r\nHost: " + host + "\r\n\r\n").startsWith("HTTP/1.1 404"));
            String page = request(url, "GET " + url.getPath() + " HTTP/1.1\r\nHost: " + host + "\r\n\r\n");
            assertTrue(page.contains("Referrer-Policy: same-origin")); // Keep the same-origin POST Origin header usable.
            assertTrue(page.contains("id=b disabled>上传到车机"));
            assertTrue(page.contains("b.onclick=async"));
            assertTrue(page.contains("String.fromCharCode(10)"));
            assertTrue(page.contains("b.disabled=false;</script>"));
            String post = "POST " + url.getPath() + "upload HTTP/1.1\r\nHost: " + host + "\r\nContent-Type: application/octet-stream\r\n";
            assertTrue(request(url, post + "Origin: http://invalid\r\nContent-Length: 3\r\n\r\nabc").startsWith("HTTP/1.1 403"));
            String authorized = post + "Origin: http://" + host + "\r\n";
            assertTrue(request(url, authorized + "Content-Length: 268435457\r\n\r\n").startsWith("HTTP/1.1 413"));
            assertTrue(request(url, authorized + "Content-Length: 3\r\nX-File-Name: %E9%9F%B3%E4%B9%90.mp3\r\n\r\nabc").startsWith("HTTP/1.1 200"));
            assertEquals("音乐.mp3", saved.get());
            server.close(); worker.join(1500); assertFalse(worker.isAlive());
        }
    }

    private static String request(URI url, String raw) throws IOException {
        try (Socket socket = new Socket(url.getHost(), url.getPort())) {
            socket.setSoTimeout(2000);
            socket.getOutputStream().write(raw.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            for (int n; (n = socket.getInputStream().read(buffer)) != -1; ) data.write(buffer, 0, n);
            return data.toString("UTF-8");
        }
    }
}
