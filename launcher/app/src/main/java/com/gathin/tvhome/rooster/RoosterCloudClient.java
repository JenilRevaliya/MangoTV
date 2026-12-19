package com.gathin.tvhome.rooster;

import android.os.SystemClock;
import android.util.Base64;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONObject;

/**
 * Pure-Java zero-dependency HTTPS REST + RFC 6455 TLS wss:// client for direct
 * TV-to-Play-Rooster-Cloud communication (eliminating the separate Mac Controller).
 *
 * Security:
 *  - Enforces HTTPS / WSS in non-localhost environments.
 *  - Uses short-lived Bearer accessToken (15m) refreshed via Keystore-backed refreshCredential.
 *  - Strictly bounds incoming WebSocket frame sizes (<= 256KB) to prevent memory exhaustion.
 */
public class RoosterCloudClient {
    private static final int MAX_WS_FRAME_BYTES = 256 * 1024;
    private static final SecureRandom RNG = new SecureRandom();

    public interface WsListener {
        void onOpen();
        void onMessage(String jsonText);
        void onClose(String reason, int closeCode);
    }

    private volatile Socket wsSocket;
    private volatile OutputStream wsOut;
    private volatile boolean wsRunning = false;
    private volatile long lastInboundElapsedMs = 0L;
    private final Object writeLock = new Object();

    public boolean isConnected() {
        return wsRunning && wsSocket != null && !wsSocket.isClosed();
    }

    public long getLastInboundElapsedMs() {
        return lastInboundElapsedMs;
    }

    public static void assertSecureBaseUrl(String baseUrl) throws IOException {
        URI uri = URI.create(baseUrl);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.US);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.US);
        boolean isLocal = "localhost".equals(host) || "127.0.0.1".equals(host) || host.startsWith("10.") || host.startsWith("192.168.");
        if (!"https".equals(scheme) && !("http".equals(scheme) && isLocal)) {
            throw new IOException("Refusing insecure non-TLS endpoint: " + baseUrl);
        }
    }

    public static JSONObject postJson(String fullUrl, JSONObject body, String bearerToken) throws IOException {
        assertSecureBaseUrl(fullUrl);
        HttpURLConnection conn = (HttpURLConnection) new URL(fullUrl).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(12_000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "application/json");
            if (bearerToken != null && !bearerToken.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
            }
            byte[] payload = (body == null ? "{}" : body.toString()).getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            return readJsonResponse(conn);
        } finally {
            conn.disconnect();
        }
    }

    public static JSONObject getJson(String fullUrl, String bearerToken) throws IOException {
        assertSecureBaseUrl(fullUrl);
        HttpURLConnection conn = (HttpURLConnection) new URL(fullUrl).openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(12_000);
            conn.setRequestProperty("Accept", "application/json");
            if (bearerToken != null && !bearerToken.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
            }
            return readJsonResponse(conn);
        } finally {
            conn.disconnect();
        }
    }

    private static JSONObject readJsonResponse(HttpURLConnection conn) throws IOException {
        int code = conn.getResponseCode();
        InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String text = stream == null ? "{}" : readAllUtf8(stream, MAX_WS_FRAME_BYTES);
        if (code >= 400) {
            throw new IOException("HTTP " + code + ": " + text);
        }
        try {
            return new JSONObject(text);
        } catch (Exception e) {
            throw new IOException("Invalid JSON response from server", e);
        }
    }

    private static String readAllUtf8(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) throw new IOException("Response exceeds max size limit");
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    public void connectWebSocket(String apiBaseUrl, String accessToken, WsListener listener) throws IOException {
        closeWebSocket();
        assertSecureBaseUrl(apiBaseUrl);

        URI base = URI.create(apiBaseUrl);
        boolean isSecure = "https".equalsIgnoreCase(base.getScheme());
        String host = base.getHost();
        int port = base.getPort() > 0 ? base.getPort() : (isSecure ? 443 : 80);
        String wsPath = "/api/v1/devices/ws";

        Socket rawSocket = new Socket();
        rawSocket.setTcpNoDelay(true);
        rawSocket.setKeepAlive(true);
        rawSocket.connect(new InetSocketAddress(host, port), 8_000);
        rawSocket.setSoTimeout(45_000);

        Socket socket;
        if (isSecure) {
            SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(rawSocket, host, port, true);
            ssl.setTcpNoDelay(true);
            ssl.setKeepAlive(true);
            ssl.setSoTimeout(45_000);
            ssl.startHandshake();
            socket = ssl;
        } else {
            socket = rawSocket;
        }

        byte[] keyBytes = new byte[16];
        RNG.nextBytes(keyBytes);
        String wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP);

        OutputStream rawOut = new BufferedOutputStream(socket.getOutputStream());
        InputStream rawIn = new BufferedInputStream(socket.getInputStream());

        String req = "GET " + wsPath + " HTTP/1.1\r\n"
                + "Host: " + host + (base.getPort() > 0 ? ":" + port : "") + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + wsKey + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "Authorization: Bearer " + accessToken + "\r\n"
                + "\r\n";
        rawOut.write(req.getBytes(StandardCharsets.US_ASCII));
        rawOut.flush();

        // Read HTTP 101 Upgrade response headers
        ByteArrayOutputStream headerBuf = new ByteArrayOutputStream();
        int prev = 0, b;
        int matched = 0;
        while ((b = rawIn.read()) != -1) {
            headerBuf.write(b);
            if (headerBuf.size() > 8192) throw new IOException("Upgrade response headers too large");
            if ((matched == 0 || matched == 2) && b == '\r') matched++;
            else if ((matched == 1 || matched == 3) && b == '\n') matched++;
            else matched = (b == '\r') ? 1 : 0;
            if (matched == 4) break;
            prev = b;
        }
        String headers = new String(headerBuf.toByteArray(), StandardCharsets.US_ASCII);
        if (!headers.startsWith("HTTP/1.1 101")) {
            socket.close();
            int code = headers.contains("401") ? 401 : (headers.contains("403") ? 403 : 500);
            throw new IOException("WebSocket upgrade failed (" + code + "): " + headers.split("\r\n")[0]);
        }

        wsSocket = socket;
        wsOut = rawOut;
        wsRunning = true;
        lastInboundElapsedMs = SystemClock.elapsedRealtime();
        listener.onOpen();

        // Read loop on caller's background thread
        int closeCode = 1000;
        String closeReason = "closed";
        try {
            while (wsRunning) {
                int b1 = rawIn.read();
                if (b1 == -1) break;
                int opcode = b1 & 0x0F;
                int b2 = rawIn.read();
                if (b2 == -1) break;
                boolean masked = (b2 & 0x80) != 0;
                long len = b2 & 0x7F;
                if (len == 126) {
                    len = ((rawIn.read() & 0xFF) << 8) | (rawIn.read() & 0xFF);
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) {
                        int v = rawIn.read();
                        if (v == -1) throw new EOFException();
                        len = (len << 8) | (v & 0xFFL);
                    }
                }
                if (len < 0 || len > MAX_WS_FRAME_BYTES) {
                    throw new IOException("WebSocket frame exceeds 256KB limit");
                }
                byte[] maskKey = null;
                if (masked) {
                    maskKey = readExact(rawIn, 4);
                }
                byte[] payload = readExact(rawIn, (int) len);
                if (masked && maskKey != null) {
                    for (int i = 0; i < payload.length; i++) {
                        payload[i] ^= maskKey[i & 3];
                    }
                }

                lastInboundElapsedMs = SystemClock.elapsedRealtime();
                if (opcode == 0x01) { // Text frame
                    listener.onMessage(new String(payload, StandardCharsets.UTF_8));
                } else if (opcode == 0x09) { // Ping -> Pong
                    sendControlFrame(0x0A, payload);
                } else if (opcode == 0x0A) { // Pong received
                    // lastInboundElapsedMs already updated above
                } else if (opcode == 0x08) { // Close
                    if (payload.length >= 2) {
                        closeCode = ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF);
                        if (payload.length > 2) {
                            closeReason = new String(payload, 2, payload.length - 2, StandardCharsets.UTF_8);
                        }
                    }
                    break;
                }
            }
        } catch (IOException e) {
            closeReason = e.getMessage() == null ? "IO error" : e.getMessage();
            closeCode = 1006;
        } finally {
            closeWebSocket();
            listener.onClose(closeReason, closeCode);
        }
    }

    public void sendText(String jsonText) throws IOException {
        sendFrame(0x01, jsonText.getBytes(StandardCharsets.UTF_8));
    }

    private void sendControlFrame(int opcode, byte[] payload) {
        try {
            sendFrame(opcode, payload);
        } catch (IOException ignored) {}
    }

    private void sendFrame(int opcode, byte[] payload) throws IOException {
        OutputStream out = wsOut;
        if (out == null || !wsRunning) throw new IOException("WebSocket not connected");
        byte[] mask = new byte[4];
        RNG.nextBytes(mask);
        synchronized (writeLock) {
            out.write(0x80 | opcode);
            int len = payload.length;
            if (len < 126) {
                out.write(0x80 | len);
            } else if (len <= 65535) {
                out.write(0x80 | 126);
                out.write((len >> 8) & 0xFF);
                out.write(len & 0xFF);
            } else {
                throw new IOException("Outgoing frame too large");
            }
            out.write(mask);
            byte[] masked = new byte[len];
            for (int i = 0; i < len; i++) {
                masked[i] = (byte) (payload[i] ^ mask[i & 3]);
            }
            out.write(masked);
            out.flush();
        }
    }

    public void closeWebSocket() {
        wsRunning = false;
        Socket s = wsSocket;
        wsSocket = null;
        wsOut = null;
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {}
        }
    }

    private static byte[] readExact(InputStream in, int length) throws IOException {
        byte[] buf = new byte[length];
        int offset = 0;
        while (offset < length) {
            int n = in.read(buf, offset, length - offset);
            if (n == -1) throw new EOFException("Unexpected EOF in WebSocket frame");
            offset += n;
        }
        return buf;
    }
}
