/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.petwalk.internal.local;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.petwalk.internal.PetwalkException;
import org.openhab.binding.petwalk.internal.PetwalkHttp;
import org.openhab.binding.petwalk.internal.model.PetwalkJson;
import org.openhab.binding.petwalk.internal.model.PetwalkJson.WsMessage;

import com.google.gson.JsonPrimitive;

/**
 * Tests {@link PetwalkWebSocket} against a minimal WebSocket server standing in for the door.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
class PetwalkWebSocketTest {

    private static final HttpClient CLIENT = PetwalkHttp.createClient();
    private static final String DOOR_OPEN = "{\"responses\":[{\"clb_state_door_pos\":[\"open\"]}]}";

    private final Recorder recorder = new Recorder();
    private final FakeDoor door = new FakeDoor();
    private @Nullable PetwalkWebSocket webSocket;

    private static class Recorder implements PetwalkWebSocket.Listener {
        final BlockingQueue<WsMessage> messages = new LinkedBlockingQueue<>();
        final BlockingQueue<String> disconnects = new LinkedBlockingQueue<>();

        @Override
        public void onWebSocketMessage(WsMessage message) {
            messages.add(message);
        }

        @Override
        public void onWebSocketDisconnected(String reason) {
            disconnects.add(reason);
        }
    }

    @AfterEach
    void tearDown() {
        PetwalkWebSocket ws = webSocket;
        if (ws != null) {
            ws.close();
        }
        door.close();
    }

    private PetwalkWebSocket connect(Duration idleTimeout) throws Exception {
        PetwalkWebSocket ws = new PetwalkWebSocket(CLIENT, "127.0.0.1", door.port(), recorder, idleTimeout);
        webSocket = ws;
        CompletableFuture<Void> accepted = door.acceptAsync();
        ws.connect();
        accepted.get(5, TimeUnit.SECONDS);
        assertTrue(ws.isConnected());
        return ws;
    }

    private PetwalkWebSocket connect() throws Exception {
        return connect(Duration.ofMinutes(15));
    }

    private WsMessage nextMessage() throws InterruptedException {
        WsMessage message = recorder.messages.poll(5, TimeUnit.SECONDS);
        assertNotNull(message, "no message received");
        return message;
    }

    @Test
    void receivesPushedMessages() throws Exception {
        connect();
        door.sendFrame(true, 1, DOOR_OPEN.getBytes(StandardCharsets.UTF_8));
        assertEquals("open", PetwalkJson.asString(nextMessage().updates().get("clb_state_door_pos")));
    }

    @Test
    void assemblesFragmentedAndBinaryMessages() throws Exception {
        connect();
        byte[] bytes = DOOR_OPEN.getBytes(StandardCharsets.UTF_8);
        int half = bytes.length / 2;
        door.sendFrame(false, 1, Arrays.copyOfRange(bytes, 0, half));
        door.sendFrame(true, 0, Arrays.copyOfRange(bytes, half, bytes.length));
        assertEquals("open", PetwalkJson.asString(nextMessage().updates().get("clb_state_door_pos")));

        door.sendFrame(true, 2, bytes);
        assertEquals("open", PetwalkJson.asString(nextMessage().updates().get("clb_state_door_pos")));
    }

    @Test
    void sendsRequestsWithProtocolVersion() throws Exception {
        PetwalkWebSocket ws = connect();
        ws.setProtocolVersion("2.0.0");
        ws.requestDeviceInfo();
        assertEquals("{\"version\":\"2.0.0\",\"requests\":[{\"function\":\"DeviceInfo\",\"params\":[]}]}",
                door.receiveText());
        ws.put("clb_cfg_open_time", new JsonPrimitive(12));
        assertEquals(
                "{\"version\":\"2.0.0\",\"requests\":[{\"function\":\"clb_cfg_open_time\",\"params\":[12],\"method\":\"put\"}]}",
                door.receiveText());
    }

    @Test
    void reportsCloseByTheDoor() throws Exception {
        PetwalkWebSocket ws = connect();
        ByteArrayOutputStream close = new ByteArrayOutputStream();
        close.write(1001 >> 8);
        close.write(1001 & 0xff);
        close.writeBytes("restart".getBytes(StandardCharsets.UTF_8));
        door.sendFrame(true, 8, close.toByteArray());
        assertEquals("closed (1001 restart)", recorder.disconnects.poll(5, TimeUnit.SECONDS));
        assertFalse(ws.isConnected());
        assertThrows(PetwalkException.class, ws::requestDeviceInfo);
    }

    @Test
    void reportsLostConnection() throws Exception {
        PetwalkWebSocket ws = connect();
        door.dropConnection();
        assertNotNull(recorder.disconnects.poll(5, TimeUnit.SECONDS));
        assertFalse(ws.isConnected());
    }

    @Test
    void closeByOpenHabIsNotReported() throws Exception {
        PetwalkWebSocket ws = connect();
        ws.close();
        assertFalse(ws.isConnected());
        assertEquals(FakeDoor.CLOSE, door.receiveText(), "door receives a close frame");
        assertNull(recorder.disconnects.poll(500, TimeUnit.MILLISECONDS));
    }

    @Test
    void replacesSilentConnection() throws Exception {
        PetwalkWebSocket ws = connect(Duration.ofMillis(300));
        door.sendFrame(true, 1, DOOR_OPEN.getBytes(StandardCharsets.UTF_8));
        nextMessage();
        Thread.sleep(500);
        assertFalse(ws.isConnected(), "silent for longer than the idle timeout");

        CompletableFuture<Void> accepted = door.acceptAsync();
        ws.connect();
        accepted.get(5, TimeUnit.SECONDS);
        assertTrue(ws.isConnected(), "new connection");
        ws.requestDeviceInfo();
        assertTrue(door.receiveText().contains("DeviceInfo"));
        assertNull(recorder.disconnects.poll(300, TimeUnit.MILLISECONDS), "replacing is not a disconnect");
    }

    @Test
    void explainsWhyTheDoorIsUnreachable() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        PetwalkWebSocket ws = new PetwalkWebSocket(CLIENT, "127.0.0.1", port, recorder);
        webSocket = ws;
        PetwalkException e = assertThrows(PetwalkException.class, ws::connect);
        String prefix = "Cannot connect to ws://127.0.0.1:" + port + ": ";
        assertTrue(e.getMessage().startsWith(prefix), e.getMessage());
        assertTrue(e.getMessage().length() > prefix.length(), "contains the reason: " + e.getMessage());
        assertFalse(ws.isConnected());
    }

    /**
     * Minimal WebSocket server (RFC 6455): handshake, unmasked frames to the client, masked frames from the client.
     */
    private static class FakeDoor {
        static final String CLOSE = "<close>";

        private final ServerSocket serverSocket;
        private volatile @Nullable Socket socket;
        private volatile @Nullable InputStream in;
        private volatile @Nullable OutputStream out;

        FakeDoor() {
            try {
                serverSocket = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        int port() {
            return serverSocket.getLocalPort();
        }

        /**
         * Accepts the next connection in the background, as the client blocks in connect() until the handshake.
         */
        CompletableFuture<Void> acceptAsync() {
            return CompletableFuture.runAsync(() -> {
                try {
                    accept();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }

        private void accept() throws IOException {
            Socket newSocket = serverSocket.accept();
            newSocket.setSoTimeout(5000);
            InputStream input = new BufferedInputStream(newSocket.getInputStream());
            String key = "";
            for (String line = readLine(input); !line.isEmpty(); line = readLine(input)) {
                int colon = line.indexOf(':');
                if (colon > 0 && "Sec-WebSocket-Key".equalsIgnoreCase(line.substring(0, colon).trim())) {
                    key = line.substring(colon + 1).trim();
                }
            }
            String accept = Base64.getEncoder().encodeToString(sha1(key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"));
            OutputStream output = newSocket.getOutputStream();
            output.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            output.flush();
            socket = newSocket;
            in = input;
            out = output;
        }

        void sendFrame(boolean fin, int opcode, byte[] payload) throws IOException {
            OutputStream output = out;
            assertNotNull(output);
            output.write((fin ? 0x80 : 0) | opcode);
            if (payload.length < 126) {
                output.write(payload.length);
            } else {
                output.write(126);
                output.write(payload.length >> 8);
                output.write(payload.length & 0xff);
            }
            output.write(payload);
            output.flush();
        }

        /**
         * @return the next text message of the client, or {@link #CLOSE} for a close frame
         */
        String receiveText() throws IOException {
            InputStream input = in;
            assertNotNull(input);
            while (true) {
                int b0 = read(input);
                int b1 = read(input);
                int opcode = b0 & 0x0f;
                long length = b1 & 0x7f;
                if (length == 126) {
                    length = (read(input) << 8) | read(input);
                } else if (length == 127) {
                    length = 0;
                    for (int i = 0; i < 8; i++) {
                        length = (length << 8) | read(input);
                    }
                }
                assertTrue((b1 & 0x80) != 0, "client frames must be masked");
                byte[] mask = input.readNBytes(4);
                byte[] payload = input.readNBytes((int) length);
                for (int i = 0; i < payload.length; i++) {
                    payload[i] ^= mask[i % 4];
                }
                if (opcode == 1) {
                    return new String(payload, StandardCharsets.UTF_8);
                }
                if (opcode == 8) {
                    return CLOSE;
                }
            }
        }

        void dropConnection() throws IOException {
            Socket current = socket;
            if (current != null) {
                current.setSoLinger(true, 0);
                current.close();
            }
        }

        void close() {
            try {
                Socket current = socket;
                if (current != null) {
                    current.close();
                }
                serverSocket.close();
            } catch (IOException e) {
                // ignore
            }
        }

        private static int read(InputStream input) throws IOException {
            int b = input.read();
            if (b < 0) {
                throw new EOFException();
            }
            return b;
        }

        private static String readLine(InputStream input) throws IOException {
            StringBuilder line = new StringBuilder();
            for (int b = read(input); b != '\n'; b = read(input)) {
                if (b != '\r') {
                    line.append((char) b);
                }
            }
            return line.toString();
        }

        private static byte[] sha1(String value) {
            try {
                return MessageDigest.getInstance("SHA-1").digest(value.getBytes(StandardCharsets.US_ASCII));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
