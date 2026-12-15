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
package org.openhab.binding.petwalk.internal.config;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.petwalk.internal.PetwalkBindingConstants;

/**
 * Configuration of a petWALK door.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public class DoorConfiguration {
    // ---- local ----
    /** IP address or host name of the petWALK.control module. Empty = cloud events only. */
    public String host = "";
    /** Use the (undocumented) local WebSocket for live updates and advanced settings. */
    public boolean useWebSocket = true;
    /** Interval in seconds for connection checks / REST polling without WebSocket. */
    public int pollInterval = 15;
    public int restPort = PetwalkBindingConstants.DEFAULT_REST_PORT;
    public int wsPort = PetwalkBindingConstants.DEFAULT_WS_PORT;

    // ---- cloud (optional) ----
    /** User name of the petWALK app account. Empty = no cloud access. */
    public String cloudUsername = "";
    public String cloudPassword = "";
    /** Interval in seconds for polling the cloud event timeline. */
    public int eventInterval = 60;
    /** Days of event history loaded at start-up to restore pet presence. */
    public int historyDays = 7;
    /** Numeric cloud device ID; resolved automatically when 0. */
    public long deviceId = 0;
    /** App version sent in the Client-Version header. */
    public String clientVersion = PetwalkBindingConstants.DEFAULT_CLIENT_VERSION;

    public boolean hasHost() {
        return !host.isBlank();
    }

    public boolean hasCloud() {
        return !cloudUsername.isBlank() && !cloudPassword.isBlank();
    }
}
