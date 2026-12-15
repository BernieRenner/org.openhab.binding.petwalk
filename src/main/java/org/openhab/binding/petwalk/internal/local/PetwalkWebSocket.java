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

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.api.WebSocketListener;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.petwalk.internal.PetwalkException;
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
public class PetwalkWebSocket implements WebSocketListener {

    /**
     * Receives messages and connection state changes.
     */
    public interface Listener {
        void onWebSocketMessage(WsMessage message);

        void onWebSocketDisconnected(String reason);
    }

    private static final int CONNECT_TIMEOUT_SECONDS = 10;
    /** Pushes are rare; the handler re-reads DeviceInfo every 5 min, which keeps the session below this limit. */
    private static final long IDLE_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(15);

    private final Logger logger = LoggerFactory.getLogger(PetwalkWebSocket.class);
    private final WebSocketClient client;
    private final URI uri;
    private final Listener listener;

    private volatile @Nullable Session session;
    private volatile @Nullable String protocolVersion;
    private volatile boolean closing;

    public PetwalkWebSocket(WebSocketClient client, String host, int port, Listener listener) {
        this.client = client;
        String hostPart = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
        this.uri = URI.create("ws://" + hostPart + ":" + port);
        this.listener = listener;
    }

    public synchronized void connect() throws PetwalkException {
        if (isConnected()) {
            return;
        }
        closing = false;
        try {
            logger.debug("Connecting to {}", uri);
            Future<Session> future = client.connect(this, uri);
            Session newSession = future.get(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            newSession.setIdleTimeout(IDLE_TIMEOUT_MILLIS);
            session = newSession;
        } catch (IOException | ExecutionException | TimeoutException e) {
            throw new PetwalkException("Cannot connect to " + uri + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PetwalkException("Interrupted", e);
        }
    }

    public boolean isConnected() {
        Session current = session;
        return current != null && current.isOpen();
    }

    public void close() {
        closing = true;
        Session current = session;
        session = null;
        if (current != null) {
            try {
                current.close(StatusCode.NORMAL, "closed by openHAB");
            } catch (RuntimeException e) {
                logger.debug("Error closing WebSocket: {}", e.getMessage());
            }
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

    private synchronized void send(String text) throws PetwalkException {
        Session current = session;
        if (current == null || !current.isOpen()) {
            throw new PetwalkException("WebSocket " + uri + " is not connected");
        }
        logger.trace("WS send: {}", text);
        try {
            current.getRemote().sendString(text);
        } catch (IOException e) {
            throw new PetwalkException("Sending to " + uri + " failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void onWebSocketConnect(@Nullable Session newSession) {
        logger.debug("WebSocket {} connected", uri);
        session = newSession;
    }

    @Override
    public void onWebSocketText(@Nullable String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        logger.trace("WS received: {}", message);
        try {
            listener.onWebSocketMessage(PetwalkJson.parseWsMessage(message));
        } catch (JsonParseException | IllegalStateException e) {
            logger.debug("Ignoring unparsable WebSocket message '{}': {}", message, e.getMessage());
        }
    }

    @Override
    public void onWebSocketBinary(byte @Nullable [] payload, int offset, int len) {
        if (payload != null) {
            onWebSocketText(new String(payload, offset, len, StandardCharsets.UTF_8));
        }
    }

    @Override
    public void onWebSocketClose(int statusCode, @Nullable String reason) {
        logger.debug("WebSocket {} closed: {} {}", uri, statusCode, reason);
        session = null;
        if (!closing) {
            listener.onWebSocketDisconnected("closed (" + statusCode + (reason == null ? "" : " " + reason) + ")");
        }
    }

    @Override
    public void onWebSocketError(@Nullable Throwable cause) {
        String message = cause == null ? "unknown error" : String.valueOf(cause.getMessage());
        logger.debug("WebSocket {} error: {}", uri, message);
        if (!closing) {
            listener.onWebSocketDisconnected(message);
        }
    }
}
