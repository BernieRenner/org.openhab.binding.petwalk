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

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.api.ContentResponse;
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
 * Logs in to the AWS Cognito user pool of the petWALK app (USER_SRP_AUTH) and keeps the tokens fresh.
 * Only plain HTTPS/JSON calls are used, no AWS SDK.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public class CognitoAuthenticator {

    /**
     * Tokens returned by Cognito.
     */
    public record Tokens(String idToken, String accessToken, @Nullable String refreshToken, Instant expiresAt) {
        boolean isValid(Instant now) {
            return now.isBefore(expiresAt.minusSeconds(120));
        }
    }

    private static final String TARGET_PREFIX = "AWSCognitoIdentityProviderService.";
    private static final String CONTENT_TYPE = "application/x-amz-json-1.1";
    private static final int TIMEOUT_SECONDS = 30;

    private final Logger logger = LoggerFactory.getLogger(CognitoAuthenticator.class);
    private final HttpClient httpClient;
    private final String endpoint;
    private final String userPoolId;
    private final String clientId;
    private final String username;
    private final String password;

    private @Nullable Tokens tokens;
    private @Nullable String deviceKey;

    public CognitoAuthenticator(HttpClient httpClient, String region, String userPoolId, String clientId,
            String username, String password) {
        this.httpClient = httpClient;
        this.endpoint = "https://cognito-idp." + region + ".amazonaws.com/";
        this.userPoolId = userPoolId;
        this.clientId = clientId;
        this.username = username.trim();
        this.password = password;
    }

    /**
     * @return valid tokens; refreshes or logs in again if needed
     */
    public synchronized Tokens getTokens() throws PetwalkException {
        Tokens current = tokens;
        Instant now = Instant.now();
        if (current != null && current.isValid(now)) {
            return current;
        }
        if (current != null && current.refreshToken() != null) {
            try {
                Tokens refreshed = refresh(current);
                tokens = refreshed;
                return refreshed;
            } catch (PetwalkException e) {
                logger.debug("Token refresh failed ({}), logging in again", e.getMessage());
            }
        }
        Tokens fresh = login();
        tokens = fresh;
        return fresh;
    }

    /**
     * Marks the current tokens as expired, e.g. after the API rejected them.
     */
    public synchronized void invalidate() {
        Tokens current = tokens;
        if (current != null) {
            tokens = new Tokens(current.idToken(), current.accessToken(), current.refreshToken(), Instant.EPOCH);
        }
    }

    private Tokens login() throws PetwalkException {
        logger.debug("Logging in to petWALK cloud as {}", username);
        SrpHelper srp = new SrpHelper(userPoolId);

        JsonObject authParameters = new JsonObject();
        authParameters.addProperty("USERNAME", username);
        authParameters.addProperty("SRP_A", srp.getA().toString(16));
        JsonObject initRequest = new JsonObject();
        initRequest.addProperty("AuthFlow", "USER_SRP_AUTH");
        initRequest.addProperty("ClientId", clientId);
        initRequest.add("AuthParameters", authParameters);
        JsonObject challenge = call("InitiateAuth", initRequest);

        String challengeName = string(challenge, "ChallengeName");
        if (!"PASSWORD_VERIFIER".equals(challengeName)) {
            throw new PetwalkAuthenticationException("Unsupported login challenge: " + challengeName);
        }
        JsonObject params = object(challenge, "ChallengeParameters");
        String userIdForSrp = requireString(params, "USER_ID_FOR_SRP");
        String secretBlock = requireString(params, "SECRET_BLOCK");
        BigInteger largeB = new BigInteger(requireString(params, "SRP_B"), 16);
        BigInteger salt = new BigInteger(requireString(params, "SALT"), 16);

        String timestamp = SrpHelper.timestamp(Instant.now());
        byte[] key = srp.getPasswordAuthenticationKey(userIdForSrp, password, largeB, salt);

        JsonObject challengeResponses = new JsonObject();
        challengeResponses.addProperty("USERNAME", userIdForSrp);
        challengeResponses.addProperty("PASSWORD_CLAIM_SECRET_BLOCK", secretBlock);
        challengeResponses.addProperty("PASSWORD_CLAIM_SIGNATURE",
                srp.signature(key, userIdForSrp, secretBlock, timestamp));
        challengeResponses.addProperty("TIMESTAMP", timestamp);
        JsonObject respondRequest = new JsonObject();
        respondRequest.addProperty("ChallengeName", "PASSWORD_VERIFIER");
        respondRequest.addProperty("ClientId", clientId);
        respondRequest.add("ChallengeResponses", challengeResponses);
        String session = string(challenge, "Session");
        if (session != null) {
            respondRequest.addProperty("Session", session);
        }
        JsonObject result = call("RespondToAuthChallenge", respondRequest);

        String nextChallenge = string(result, "ChallengeName");
        if (nextChallenge != null) {
            throw new PetwalkAuthenticationException("Unsupported login challenge: " + nextChallenge
                    + " (multi-factor authentication or password change is not supported)");
        }
        logger.debug("petWALK cloud login successful");
        return parseResult(result, null);
    }

    private Tokens refresh(Tokens old) throws PetwalkException {
        JsonObject authParameters = new JsonObject();
        authParameters.addProperty("REFRESH_TOKEN", old.refreshToken());
        String currentDeviceKey = deviceKey;
        if (currentDeviceKey != null) {
            authParameters.addProperty("DEVICE_KEY", currentDeviceKey);
        }
        JsonObject request = new JsonObject();
        request.addProperty("AuthFlow", "REFRESH_TOKEN_AUTH");
        request.addProperty("ClientId", clientId);
        request.add("AuthParameters", authParameters);
        logger.debug("Refreshing petWALK cloud tokens");
        return parseResult(call("InitiateAuth", request), old.refreshToken());
    }

    private Tokens parseResult(JsonObject response, @Nullable String previousRefreshToken) throws PetwalkException {
        JsonObject result = object(response, "AuthenticationResult");
        String idToken = requireString(result, "IdToken");
        String accessToken = requireString(result, "AccessToken");
        String refreshToken = string(result, "RefreshToken");
        JsonElement expiresIn = result.get("ExpiresIn");
        long seconds = expiresIn != null && expiresIn.isJsonPrimitive() ? expiresIn.getAsLong() : 3600;
        JsonElement deviceMetadata = result.get("NewDeviceMetadata");
        if (deviceMetadata != null && deviceMetadata.isJsonObject()) {
            deviceKey = string(deviceMetadata.getAsJsonObject(), "DeviceKey");
        }
        return new Tokens(idToken, accessToken, refreshToken != null ? refreshToken : previousRefreshToken,
                Instant.now().plusSeconds(seconds));
    }

    private JsonObject call(String action, JsonObject body) throws PetwalkException {
        ContentResponse response;
        try {
            response = httpClient.newRequest(endpoint).method(HttpMethod.POST)
                    .header("X-Amz-Target", TARGET_PREFIX + action)
                    .content(new StringContentProvider(CONTENT_TYPE, body.toString(), StandardCharsets.UTF_8))
                    .timeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).send();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PetwalkException("Interrupted", e);
        } catch (TimeoutException | ExecutionException e) {
            throw new PetwalkException("Cannot reach AWS Cognito: " + e.getMessage(), e);
        }
        String content = new String(response.getContent(), StandardCharsets.UTF_8);
        JsonObject json;
        try {
            JsonElement element = JsonParser.parseString(content);
            json = element.isJsonObject() ? element.getAsJsonObject() : new JsonObject();
        } catch (JsonParseException e) {
            json = new JsonObject();
        }
        if (response.getStatus() != 200) {
            String type = String.valueOf(string(json, "__type"));
            String message = String.valueOf(string(json, "message"));
            if (type.contains("NotAuthorized") || type.contains("UserNotFound") || type.contains("UserNotConfirmed")
                    || type.contains("PasswordResetRequired")) {
                throw new PetwalkAuthenticationException("Login rejected: " + message);
            }
            throw new PetwalkException("Cognito " + action + " failed: HTTP " + response.getStatus() + " " + type + " "
                    + message, response.getStatus(), null);
        }
        return json;
    }

    private static @Nullable String string(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element == null || element.isJsonNull() ? null : element.getAsString();
    }

    private static String requireString(JsonObject object, String key) throws PetwalkException {
        String value = string(object, key);
        if (value == null) {
            throw new PetwalkException("Missing '" + key + "' in Cognito response");
        }
        return value;
    }

    private static JsonObject object(JsonObject object, String key) throws PetwalkException {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonObject()) {
            throw new PetwalkException("Missing '" + key + "' in Cognito response");
        }
        return element.getAsJsonObject();
    }
}
