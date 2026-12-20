package net.kdt.pojavlaunch.discord;

import android.util.Base64;

import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.UUID;

/**
 * Small RFC 6455 WebSocket client for Discord's local RPC server.
 *
 * <p>Discord exposes Rich Presence on {@code ws://127.0.0.1:6463..6472} on the
 * desktop client, and on Android with the Discord app signed in (Social SDK
 * 1.10+). We speak the JSON RPC dialect directly so no native SDK is needed.
 * No Origin header is sent, which grants the local {@code rpc.local} scope.</p>
 */
final class DiscordRpcClient implements Closeable {

    private static final int MAX_FRAME = 1 << 20;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Socket socket;
    private final InputStream input;
    private final OutputStream output;
    private final int port;
    private final Object writeLock = new Object();
    private volatile boolean open = true;

    private DiscordRpcClient(Socket socket, int port) throws IOException {
        this.socket = socket;
        this.port = port;
        this.input = socket.getInputStream();
        this.output = socket.getOutputStream();
    }

    /**
     * Tries every port in Discord's RPC range and returns the first socket that
     * completes a WebSocket upgrade.
     */
    static DiscordRpcClient connect(String clientId, int connectTimeoutMs) throws IOException {
        IOException lastError = null;
        for (int port = 6463; port <= 6472; port++) {
            Socket socket = new Socket();
            try {
                socket.connect(new InetSocketAddress("127.0.0.1", port),
                        connectTimeoutMs);
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(Math.max(1500, connectTimeoutMs));
                DiscordRpcClient client = new DiscordRpcClient(socket, port);
                client.upgrade(clientId);
                return client;
            } catch (IOException e) {
                lastError = e;
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
            }
        }
        throw lastError != null ? lastError : new IOException("No Discord RPC port answered");
    }

    int getPort() {
        return port;
    }

    private void upgrade(String clientId) throws IOException {
        String key = Base64.encodeToString(randomBytes(16), Base64.NO_WRAP);
        String path = "/?v=1&client_id=" + URLEncoder.encode(clientId, "UTF-8") + "&encoding=json";
        String request = "GET " + path + " HTTP/1.1\r\n"
                + "Host: 127.0.0.1:" + port + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "\r\n";
        synchronized (writeLock) {
            output.write(request.getBytes(StandardCharsets.UTF_8));
            output.flush();
        }
        String status = readHttpStatus();
        if (!status.contains("101")) {
            throw new IOException("Discord RPC refused the upgrade: " + status);
        }
    }

    private String readHttpStatus() throws IOException {
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        int last4 = 0;
        int b;
        while ((b = input.read()) != -1) {
            header.write(b);
            if (header.size() > 16384) {
                throw new IOException("Discord RPC sent an oversized handshake");
            }
            last4 = (last4 << 8) | b;
            if (last4 == 0x0D0A0D0A) {
                break;
            }
        }
        String raw = header.toString("UTF-8");
        int eol = raw.indexOf("\r\n");
        return eol >= 0 ? raw.substring(0, eol) : raw;
    }

    /** Reads frames until Discord dispatches its READY event. */
    boolean awaitReady(int timeoutMs) throws IOException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            int remain = (int) Math.max(250, deadline - System.currentTimeMillis());
            String message = readText(remain);
            if (message.contains("\"READY\"")) {
                return true;
            }
            if (message.contains("\"cmd\":\"ERROR\"") || message.contains("\"cmd\": \"ERROR\"")) {
                throw new IOException("Discord RPC error: " + message);
            }
        }
        return false;
    }

    /** Pushes one Rich Presence activity. */
    void setActivity(String details, String state, long startEpochSeconds) throws IOException {
        JsonObject timestamps = new JsonObject();
        timestamps.addProperty("start", startEpochSeconds);

        JsonObject activity = new JsonObject();
        activity.addProperty("details", details);
        activity.addProperty("state", state);
        activity.add("timestamps", timestamps);
        activity.addProperty("instance", true);

        // The application is the public Horizon app (the ID is baked in), and
        // its only uploaded RPC asset is the "horizon" mark. Discord app
        // metadata is server-side, so the title stays "Horizon"; the activity
        // text and hover caption carry the Evara name instead.
        JsonObject assets = new JsonObject();
        assets.addProperty("large_image", "horizon");
        assets.addProperty("large_text", "Evara Launcher V3 to V3.5");
        activity.add("assets", assets);

        JsonObject args = new JsonObject();
        args.addProperty("pid", android.os.Process.myPid());
        args.add("activity", activity);

        JsonObject payload = new JsonObject();
        payload.addProperty("cmd", "SET_ACTIVITY");
        payload.add("args", args);
        payload.addProperty("nonce", UUID.randomUUID().toString());

        sendText(payload.toString());
    }

    void ping() throws IOException {
        synchronized (writeLock) {
            if (!open) throw new EOFException("RPC socket is closed");
            writeFrame(0x9, new byte[0]);
        }
    }

    String readText(int timeoutMs) throws IOException {
        socket.setSoTimeout(Math.max(250, timeoutMs));
        ByteArrayOutputStream fragments = null;
        while (true) {
            int b0 = readByte();
            int b1 = readByte();
            boolean fin = (b0 & 0x80) != 0;
            int opcode = b0 & 0x0F;
            boolean masked = (b1 & 0x80) != 0;
            long length = b1 & 0x7F;
            if (length == 126) {
                length = (readByte() << 8) | readByte();
            } else if (length == 127) {
                length = 0;
                for (int i = 0; i < 8; i++) {
                    length = (length << 8) | readByte();
                }
            }
            if (length < 0 || length > MAX_FRAME) {
                throw new IOException("Discord RPC frame is too large");
            }
            byte[] mask = masked ? readBytes(4) : null;
            byte[] payload = readBytes((int) length);
            if (mask != null) {
                for (int i = 0; i < payload.length; i++) {
                    payload[i] ^= mask[i & 3];
                }
            }

            if (opcode == 0x8) { // close
                open = false;
                String reason = payload.length > 2
                        ? new String(payload, 2, payload.length - 2, StandardCharsets.UTF_8)
                        : "";
                throw new EOFException("Discord RPC closed" + (reason.isEmpty() ? "" : ": " + reason));
            }
            if (opcode == 0x9) { // ping
                synchronized (writeLock) {
                    writeFrame(0xA, payload);
                }
                continue;
            }
            if (opcode == 0xA) { // pong
                continue;
            }
            if (opcode == 0x0) { // continuation
                if (fragments != null) {
                    fragments.write(payload);
                    if (fin) return fragments.toString("UTF-8");
                }
                continue;
            }
            if (opcode == 0x1) { // text
                if (fin) return new String(payload, StandardCharsets.UTF_8);
                fragments = new ByteArrayOutputStream();
                fragments.write(payload);
            }
            // Binary frames are not part of Discord RPC; ignore them.
        }
    }

    void sendText(String text) throws IOException {
        synchronized (writeLock) {
            if (!open) throw new EOFException("RPC socket is closed");
            writeFrame(0x1, text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void writeFrame(int opcode, byte[] payload) throws IOException {
        int length = payload.length;
        int headerLength = length <= 125 ? 2 : length <= 65535 ? 4 : 10;
        byte[] header = new byte[headerLength + 4];
        header[0] = (byte) (0x80 | opcode);
        if (length <= 125) {
            header[1] = (byte) (0x80 | length);
        } else if (length <= 65535) {
            header[1] = (byte) (0x80 | 126);
            header[2] = (byte) (length >>> 8);
            header[3] = (byte) length;
        } else {
            header[1] = (byte) (0x80 | 127);
            long value = length;
            for (int i = 9; i >= 2; i--) {
                header[i] = (byte) value;
                value >>>= 8;
            }
        }
        byte[] mask = randomBytes(4);
        int maskOffset = headerLength;
        System.arraycopy(mask, 0, header, maskOffset, 4);
        byte[] masked = new byte[length];
        for (int i = 0; i < length; i++) {
            masked[i] = (byte) (payload[i] ^ mask[i & 3]);
        }
        output.write(header);
        output.write(masked);
        output.flush();
    }

    private int readByte() throws IOException {
        int value = input.read();
        if (value == -1) {
            open = false;
            throw new EOFException("Discord RPC disconnected");
        }
        return value;
    }

    private byte[] readBytes(int count) throws IOException {
        byte[] data = new byte[count];
        int offset = 0;
        while (offset < count) {
            int read = input.read(data, offset, count - offset);
            if (read == -1) {
                open = false;
                throw new EOFException("Discord RPC disconnected");
            }
            offset += read;
        }
        return data;
    }

    private static byte[] randomBytes(int count) {
        byte[] bytes = new byte[count];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    @Override
    public void close() {
        open = false;
        try {
            synchronized (writeLock) {
                if (socket.isConnected() && !socket.isClosed()) {
                    byte[] code = new byte[]{0x03, (byte) 0xE8}; // 1000 normal closure
                    writeFrame(0x8, code);
                }
            }
        } catch (IOException ignored) {
        }
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
