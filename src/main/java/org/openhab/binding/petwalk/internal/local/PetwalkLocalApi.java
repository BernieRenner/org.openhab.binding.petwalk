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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.petwalk.internal.PetwalkException;
import org.openhab.binding.petwalk.internal.PetwalkHttp;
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

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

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
        HttpResponse<String> response = send(request(path).GET().build());
        String content = response.body();
        int status = response.statusCode();
        logger.trace("GET {} -> {} {}", path, status, content);
        if (status != 200) {
            throw new PetwalkException("GET " + path + " returned HTTP " + status, status, null);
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
        HttpResponse<String> response = send(request(path).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8)).build());
        int status = response.statusCode();
        logger.debug("PUT {} {} -> HTTP {}", path, json, status);
        // the API documents 202 Accepted, accept any 2xx
        if (status < 200 || status >= 300) {
            throw new PetwalkException("PUT " + path + " " + json + " returned HTTP " + status, status, null);
        }
    }

    private HttpRequest.Builder request(String path) throws PetwalkException {
        try {
            return HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(TIMEOUT);
        } catch (IllegalArgumentException e) {
            throw new PetwalkException("Invalid address " + baseUrl + ": " + e.getMessage(), e);
        }
    }

    private HttpResponse<String> send(HttpRequest request) throws PetwalkException {
        return PetwalkHttp.send(httpClient, request, baseUrl);
    }
}
