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
package org.openhab.binding.petwalk.internal;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * HTTP helpers based on the JDK client ({@code java.net.http}). The binding does not use the Jetty clients of
 * openHAB, so the same JAR runs on openHAB 5.2 (Jetty 9) and 5.3+ (Jetty 12).
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public final class PetwalkHttp {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    private PetwalkHttp() {
    }

    /**
     * Creates the client shared by the local REST API, the local WebSocket and the cloud. HTTP/1.1 only: the JDK
     * default (HTTP/2) would send an h2c upgrade request to the embedded web server of the door.
     */
    public static HttpClient createClient() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL).build();
    }

    /**
     * Sends a request and reads the response body as UTF-8.
     *
     * @param target name of the remote side used in error messages, e.g. the base URL
     */
    public static HttpResponse<String> send(HttpClient client, HttpRequest request, String target)
            throws PetwalkException {
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PetwalkException("Interrupted", e);
        } catch (HttpTimeoutException e) {
            throw new PetwalkException("Timeout connecting to " + target, e);
        } catch (IOException e) {
            throw new PetwalkException("Cannot reach " + target + ": " + describe(e), e);
        }
    }

    /**
     * @return the first message found in the cause chain; the JDK client often wraps the actual reason (e.g.
     *         "Connection refused") in an exception without message
     */
    public static String describe(@Nullable Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null && !message.isBlank()) {
                return message;
            }
        }
        return throwable == null ? "unknown error" : throwable.getClass().getSimpleName();
    }
}
