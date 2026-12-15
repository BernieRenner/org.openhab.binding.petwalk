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

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.petwalk.internal.PetwalkException;
import org.openhab.binding.petwalk.internal.PetwalkHttp;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;

/**
 * Tests {@link PetwalkLocalApi} against a local HTTP server.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
class PetwalkLocalApiTest {

    private static final HttpClient CLIENT = PetwalkHttp.createClient();

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String responseBody = "";
    private HttpServer server = createServer();

    private HttpServer createServer() {
        try {
            HttpServer httpServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            httpServer.createContext("/", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " type="
                        + exchange.getRequestHeaders().getFirst("Content-Type") + " body=" + body + " upgrade="
                        + exchange.getRequestHeaders().getFirst("Upgrade"));
                byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            return httpServer;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void start() {
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private PetwalkLocalApi api() {
        return new PetwalkLocalApi(CLIENT, "127.0.0.1", server.getAddress().getPort());
    }

    @Test
    void readsStatesWithPlainHttp11() throws PetwalkException {
        responseBody = "{\"door\":\"closed\",\"system\":\"on\"}";
        JsonObject states = api().getStates();
        assertEquals("closed", states.get("door").getAsString());
        assertEquals(List.of("GET /states type=null body= upgrade=null"), requests, "no h2c upgrade request");
    }

    @Test
    void writesModeAsJsonPut() throws PetwalkException {
        status = 202;
        api().setMode(PetwalkLocalApi.MODE_MOTION_IN, false);
        assertEquals(List.of("PUT /modes type=application/json body={\"motion_in\":false} upgrade=null"), requests);
    }

    @Test
    void reportsHttpErrors() {
        status = 500;
        PetwalkException e = assertThrows(PetwalkException.class, () -> api().getModes());
        assertEquals(500, e.getHttpStatus());
    }

    @Test
    void reportsInvalidJson() {
        responseBody = "not json";
        assertThrows(PetwalkException.class, () -> api().getStates());
    }

    @Test
    void explainsWhyTheDoorIsUnreachable() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        int closedPort = port;
        PetwalkException e = assertThrows(PetwalkException.class,
                () -> new PetwalkLocalApi(CLIENT, "127.0.0.1", closedPort).getStates());
        String prefix = "Cannot reach http://127.0.0.1:" + closedPort + ": ";
        assertTrue(e.getMessage().startsWith(prefix), e.getMessage());
        assertTrue(e.getMessage().length() > prefix.length(), "contains the reason: " + e.getMessage());
    }
}
