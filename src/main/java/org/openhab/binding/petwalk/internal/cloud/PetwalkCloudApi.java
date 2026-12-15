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
package org.openhab.binding.petwalk.internal.cloud;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.api.ContentResponse;
import org.eclipse.jetty.http.HttpMethod;
import org.openhab.binding.petwalk.internal.PetwalkException;
import org.openhab.binding.petwalk.internal.model.CloudDevice;
import org.openhab.binding.petwalk.internal.model.DoorEvent;
import org.openhab.binding.petwalk.internal.model.PetwalkJson;
import org.openhab.binding.petwalk.internal.model.UpdateState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Read-only client for the (undocumented) petWALK cloud REST API used by the official app.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public class PetwalkCloudApi {

    private static final int TIMEOUT_SECONDS = 30;

    private final Logger logger = LoggerFactory.getLogger(PetwalkCloudApi.class);
    private final HttpClient httpClient;
    private final CognitoAuthenticator authenticator;
    private final String baseUrl;
    private final String clientVersion;

    public PetwalkCloudApi(HttpClient httpClient, CognitoAuthenticator authenticator, String baseUrl,
            String clientVersion) {
        this.httpClient = httpClient;
        this.authenticator = authenticator;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
        this.clientVersion = clientVersion;
    }

    /**
     * Logs in (if needed). Used to verify the credentials.
     */
    public void login() throws PetwalkException {
        authenticator.getTokens();
    }

    public List<CloudDevice> getDevices() throws PetwalkException {
        return PetwalkJson.parseDevices(get("devices"));
    }

    public List<UpdateState> getUpdateInfo() throws PetwalkException {
        return PetwalkJson.parseUpdateInfo(get("update_info"));
    }

    public List<DoorEvent> getDoorEvents(long deviceId, int intervalDays) throws PetwalkException {
        return PetwalkJson.parseEvents(get("door_events?deviceID=" + deviceId + "&intervalDays=" + intervalDays));
    }

    private JsonElement get(String path) throws PetwalkException {
        for (int attempt = 0;; attempt++) {
            CognitoAuthenticator.Tokens tokens = authenticator.getTokens();
            ContentResponse response;
            try {
                response = httpClient.newRequest(baseUrl + path).method(HttpMethod.GET)
                        .header("Authorization", tokens.idToken()).header("UserAccess", tokens.accessToken())
                        .header("Client-Version", clientVersion).timeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).send();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new PetwalkException("Interrupted", e);
            } catch (TimeoutException | ExecutionException e) {
                throw new PetwalkException("Cannot reach petWALK cloud: " + e.getMessage(), e);
            }
            String content = new String(response.getContent(), StandardCharsets.UTF_8);
            logger.trace("GET {} -> {} {}", path, response.getStatus(), content);
            int status = response.getStatus();
            if ((status == 401 || status == 403) && attempt == 0) {
                logger.debug("Cloud rejected tokens for {} (HTTP {}), re-authenticating", path, status);
                authenticator.invalidate();
                continue;
            }
            if (status != 200) {
                throw new PetwalkException("Cloud request " + path + " failed: HTTP " + status, status, null);
            }
            try {
                return JsonParser.parseString(content);
            } catch (JsonParseException e) {
                throw new PetwalkException("Invalid JSON from cloud for " + path, e);
            }
        }
    }
}
