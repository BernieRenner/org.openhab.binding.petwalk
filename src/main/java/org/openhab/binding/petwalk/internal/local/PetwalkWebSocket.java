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

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.petwalk.internal.PetwalkException;
import org.openhab.binding.petwalk.internal.PetwalkHttp;
import org.openhab.binding.petwalk.internal.model.PetwalkJson;
import org.openhab.binding.petwalk.internal.model.PetwalkJson.WsMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

/**
 * Client for the undocumented local WebSocket of the petWALK.control module (port 1234), which is also used by the
 * official app. Requests look like
 * {@code {"version":"2.0.0","requests":[{"function":"DeviceInfo","params":[]}]}}; device values are written with
 * {@code {"function":"clb_cfg_open_time","params":[12],"method":"put"}}. The connection is kept open, the door pushes
 * value changes.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public class PetwalkWebSocket {

    /**
     * Receives messages and connection state changes.
     */
    public interface Listener {
        void onWebSocketMessage(WsMessage message);

        void onWebSocketDisconnected(String reason);
    }

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final int SEND_TIMEOUT_SECONDS = 10;
    private static final int CLOSE_TIMEOUT_SECONDS = 2;
    /**
     * Pushes are rare, but the handler re-reads DeviceInfo every 5 min and the door answers. A connection without any
     * incoming data for longer than this is considered dead (e.g. the door lost its Wi-Fi without closing the
     * connection) and is replaced on the next {@link #connect()}.
     */
    private static final Duration IDLE_TIMEOUT = Duration.ofMinutes(15);

    private final Logger logger = LoggerFactory.getLogger(PetwalkWebSocket.class);
    private final HttpClient client;
    private final URI uri;
    private final Listener listener;
    private final Duration idleTimeout;

    private volatile @Nullable Connection connection;
    private volatile @Nullable String protocolVersion;

    public PetwalkWebSocket(HttpClient client, String host, int port, Listener listener) {
        this(client, host, port, listener, IDLE_TIMEOUT);
    }

    PetwalkWebSocket(HttpClient client, String host, int port, Listener listener, Duration idleTimeout) {
        this.client = client;
        String hostPart = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
        this.uri = URI.create("ws://" + hostPart + ":" + port);
        this.listener = listener;
        this.idleTimeout = idleTimeout;
    }

    public synchronized void connect() throws PetwalkException {
        Connection current = connection;
        if (current != null) {
            if (current.isOpen()) {
                return;
            }
            if (current.isIdle()) {
                logger.debug("No data from WebSocket {} for {} min, reconnecting", uri, idleTimeout.toMinutes());
            }
            connection = null;
            current.abort();
        }
        Connection newConnection = new Connection();
        connection = newConnection;
        logger.debug("Connecting to {}", uri);
        CompletableFuture<WebSocket> future = client.newWebSocketBuilder().connectTimeout(CONNECT_TIMEOUT)
                .buildAsync(uri, newConnection);
        try {
            WebSocket webSocket = future.get(CONNECT_TIMEOUT.toSeconds() + 5, TimeUnit.SECONDS);
            newConnection.webSocket = webSocket;
            if (connection != newConnection) {
                // closed while connecting
                webSocket.abort();
                throw new PetwalkException("WebSocket " + uri + " was closed while connecting");
            }
        } catch (ExecutionException e) {
            connection = null;
            throw new PetwalkException("Cannot connect to " + uri + ": " + PetwalkHttp.describe(e.getCause()), e);
        } catch (TimeoutException e) {
            connection = null;
            abortWhenDone(future);
            throw new PetwalkException("Timeout connecting to " + uri, e);
        } catch (InterruptedException e) {
            connection = null;
            abortWhenDone(future);
            Thread.currentThread().interrupt();
            throw new PetwalkException("Interrupted", e);
        }
    }

    public boolean isConnected() {
        Connection current = connection;
        return current != null && current.isOpen();
    }

    /**
     * Closes the connection without notifying the listener.
     */
    public void close() {
        Connection current = connection;
        connection = null;
        if (current != null) {
            current.close();
        }
    }

    /**
     * Sets the protocol version announced by the door (DeviceInfo ws_version). It is sent with every request.
     */
    public void setProtocolVersion(@Nullable String version) {
        this.protocolVersion = version;
    }

    public void requestDeviceInfo() throws PetwalkException {
        send(buildRequest(PetwalkJson.DEVICE_INFO, new JsonArray(), null));
    }

    /**
     * Writes a single device value (e.g. clb_cfg_open_time) like the official app does in local mode.
     */
    public void put(String key, JsonElement value) throws PetwalkException {
        JsonArray params = new JsonArray();
        params.add(value);
        send(buildRequest(key, params, "put"));
    }

    String buildRequest(String function, JsonArray params, @Nullable String method) {
        JsonObject request = new JsonObject();
        request.addProperty("function", function);
        request.add("params", params);
        if (method != null) {
            request.addProperty("method", method);
        }
        JsonArray requests = new JsonArray();
        requests.add(request);
        JsonObject root = new JsonObject();
        String version = protocolVersion;
        if (version != null && !version.isBlank()) {
            root.addProperty("version", version);
        }
        root.add("requests", requests);
        return root.toString();
    }

    /**
     * Synchronized: the JDK WebSocket allows only one outstanding send.
     */
    private synchronized void send(String text) throws PetwalkException {
        Connection current = connection;
        WebSocket webSocket = current == null ? null : current.webSocket;
        if (current == null || webSocket == null || !current.isOpen()) {
            throw new PetwalkException("WebSocket " + uri + " is not connected");
        }
        logger.trace("WS send: {}", text);
        try {
            webSocket.sendText(text, true).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw new PetwalkException("Sending to " + uri + " failed: " + PetwalkHttp.describe(e.getCause()), e);
        } catch (TimeoutException e) {
            throw new PetwalkException("Sending to " + uri + " timed out", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PetwalkException("Interrupted", e);
        }
    }

    private void dispatch(String message) {
        if (message.isBlank()) {
            return;
        }
        logger.trace("WS received: {}", message);
        try {
            listener.onWebSocketMessage(PetwalkJson.parseWsMessage(message));
        } catch (JsonParseException | IllegalStateException e) {
            logger.debug("Ignoring unparsable WebSocket message '{}': {}", message, e.getMessage());
        } catch (RuntimeException e) {
            // an exception thrown here would abort the connection
            logger.warn("Error handling WebSocket message '{}': {}", message, e.getMessage(), e);
        }
    }

    private static void abortWhenDone(CompletableFuture<WebSocket> future) {
        future.whenComplete((webSocket, error) -> {
            if (webSocket != null) {
                webSocket.abort();
            }
        });
    }

    /**
     * One WebSocket connection. Callbacks of a replaced or closed connection are not passed to the listener.
     * The JDK calls the methods of a listener one after the other, never concurrently.
     */
    private class Connection implements WebSocket.Listener {
        private final StringBuilder text = new StringBuilder();
        private final ByteArrayOutputStream binary = new ByteArrayOutputStream();
        private volatile @Nullable WebSocket webSocket;
        private volatile Instant lastReceived = Instant.now();
        private volatile boolean closed;

        boolean isOpen() {
            WebSocket current = webSocket;
            return current != null && !closed && !current.isInputClosed() && !current.isOutputClosed() && !isIdle();
        }

        boolean isIdle() {
            return Instant.now().isAfter(lastReceived.plus(idleTimeout));
        }

        void close() {
            closed = true;
            WebSocket current = webSocket;
            if (current != null) {
                // don't wait for the door to confirm the close
                current.sendClose(WebSocket.NORMAL_CLOSURE, "closed by openHAB")
                        .orTimeout(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        .whenComplete((result, error) -> current.abort());
            }
        }

        void abort() {
            closed = true;
            WebSocket current = webSocket;
            if (current != null) {
                current.abort();
            }
        }

        @Override
        public void onOpen(@Nullable WebSocket newWebSocket) {
            logger.debug("WebSocket {} connected", uri);
            webSocket = newWebSocket;
            lastReceived = Instant.now();
            if (newWebSocket != null) {
                newWebSocket.request(1);
            }
        }

        @Override
        public @Nullable CompletionStage<?> onText(@Nullable WebSocket webSocket, @Nullable CharSequence data,
                boolean last) {
            lastReceived = Instant.now();
            text.append(data);
            if (last) {
                String message = text.toString();
                text.setLength(0);
                dispatch(message);
            }
            requestNext(webSocket);
            return null;
        }

        @Override
        public @Nullable CompletionStage<?> onBinary(@Nullable WebSocket webSocket, @Nullable ByteBuffer data,
                boolean last) {
            lastReceived = Instant.now();
            if (data != null) {
                byte[] bytes = new byte[data.remaining()];
                data.get(bytes);
                binary.writeBytes(bytes);
            }
            if (last) {
                String message = binary.toString(StandardCharsets.UTF_8);
                binary.reset();
                dispatch(message);
            }
            requestNext(webSocket);
            return null;
        }

        @Override
        public @Nullable CompletionStage<?> onPing(@Nullable WebSocket webSocket, @Nullable ByteBuffer message) {
            // the JDK answers pings automatically
            lastReceived = Instant.now();
            requestNext(webSocket);
            return null;
        }

        @Override
        public @Nullable CompletionStage<?> onPong(@Nullable WebSocket webSocket, @Nullable ByteBuffer message) {
            lastReceived = Instant.now();
            requestNext(webSocket);
            return null;
        }

        @Override
        public @Nullable CompletionStage<?> onClose(@Nullable WebSocket webSocket, int statusCode,
                @Nullable String reason) {
            logger.debug("WebSocket {} closed: {} {}", uri, statusCode, reason);
            disconnected("closed (" + statusCode + (reason == null || reason.isEmpty() ? "" : " " + reason) + ")");
            return null;
        }

        @Override
        public void onError(@Nullable WebSocket webSocket, @Nullable Throwable error) {
            String message = PetwalkHttp.describe(error);
            logger.debug("WebSocket {} error: {}", uri, message);
            disconnected(message);
        }

        private void disconnected(String reason) {
            boolean wasClosed = closed;
            closed = true;
            if (!wasClosed && connection == this) {
                listener.onWebSocketDisconnected(reason);
            }
        }

        private void requestNext(@Nullable WebSocket webSocket) {
            if (webSocket != null) {
                webSocket.request(1);
            }
        }
    }
}
