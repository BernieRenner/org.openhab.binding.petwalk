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

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.api.ContentResponse;
import org.eclipse.jetty.client.api.Request;
import org.eclipse.jetty.client.util.StringContentProvider;
import org.eclipse.jetty.http.HttpMethod;
import org.openhab.binding.petwalk.internal.PetwalkException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Client for the official petWALK.control local REST API (beta 1.0.0).
 * <ul>
 * <li>GET/PUT /modes: brightnessSensor, motion_in, motion_out, rfid, time (booleans)</li>
 * <li>GET/PUT /states: door (open/closed), system (on/off)</li>
 * </ul>
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public class PetwalkLocalApi {

    public static final String MODE_BRIGHTNESS_SENSOR = "brightnessSensor";
    public static final String MODE_MOTION_IN = "motion_in";
    public static final String MODE_MOTION_OUT = "motion_out";
    public static final String MODE_RFID = "rfid";
    public static final String MODE_TIME = "time";
    public static final String STATE_DOOR = "door";
    public static final String STATE_SYSTEM = "system";

    private static final int TIMEOUT_SECONDS = 10;

    private final Logger logger = LoggerFactory.getLogger(PetwalkLocalApi.class);
    private final HttpClient httpClient;
    private final String baseUrl;

    public PetwalkLocalApi(HttpClient httpClient, String host, int port) {
        this.httpClient = httpClient;
        String hostPart = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
        this.baseUrl = "http://" + hostPart + ":" + port;
    }

    public JsonObject getModes() throws PetwalkException {
        return getObject("/modes");
    }

    public JsonObject getStates() throws PetwalkException {
        return getObject("/states");
    }

    public void setMode(String mode, boolean value) throws PetwalkException {
        JsonObject body = new JsonObject();
        body.addProperty(mode, value);
        put("/modes", body);
    }

    public void setState(String state, String value) throws PetwalkException {
        JsonObject body = new JsonObject();
        body.addProperty(state, value);
        put("/states", body);
    }

    private JsonObject getObject(String path) throws PetwalkException {
        ContentResponse response = send(httpClient.newRequest(baseUrl + path).method(HttpMethod.GET));
        String content = new String(response.getContent(), StandardCharsets.UTF_8);
        logger.trace("GET {} -> {} {}", path, response.getStatus(), content);
        if (response.getStatus() != 200) {
            throw new PetwalkException("GET " + path + " returned HTTP " + response.getStatus(), response.getStatus(),
                    null);
        }
        try {
            JsonElement json = JsonParser.parseString(content);
            if (!json.isJsonObject()) {
                throw new PetwalkException("GET " + path + " returned no JSON object: " + content);
            }
            return json.getAsJsonObject();
        } catch (JsonParseException e) {
            throw new PetwalkException("GET " + path + " returned invalid JSON: " + content, e);
        }
    }

    private void put(String path, JsonObject body) throws PetwalkException {
        String json = body.toString();
        ContentResponse response = send(httpClient.newRequest(baseUrl + path).method(HttpMethod.PUT)
                .content(new StringContentProvider("application/json", json, StandardCharsets.UTF_8)));
        logger.debug("PUT {} {} -> HTTP {}", path, json, response.getStatus());
        // the API documents 202 Accepted, accept any 2xx
        if (response.getStatus() < 200 || response.getStatus() >= 300) {
            throw new PetwalkException("PUT " + path + " " + json + " returned HTTP " + response.getStatus(),
                    response.getStatus(), null);
        }
    }

    private ContentResponse send(Request request) throws PetwalkException {
        try {
            return request.timeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).send();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PetwalkException("Interrupted", e);
        } catch (TimeoutException e) {
            throw new PetwalkException("Timeout connecting to " + baseUrl, e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw new PetwalkException("Cannot reach " + baseUrl + ": " + message(cause), cause);
        }
    }

    private static String message(@Nullable Throwable t) {
        if (t == null) {
            return "unknown error";
        }
        String message = t.getMessage();
        return message == null ? t.getClass().getSimpleName() : message;
    }
}
