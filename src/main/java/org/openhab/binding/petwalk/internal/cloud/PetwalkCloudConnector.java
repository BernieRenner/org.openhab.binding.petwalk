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

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.petwalk.internal.PetwalkException;
import org.openhab.binding.petwalk.internal.model.CloudDevice;
import org.openhab.binding.petwalk.internal.model.DoorEvent;
import org.openhab.binding.petwalk.internal.model.UpdateState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Polls the cloud event timeline and firmware information for one door.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public class PetwalkCloudConnector {

    /**
     * Receives the results of a cloud poll.
     */
    public interface Listener {
        /**
         * @param events new events
         * @param history true for the initial load after start-up (no trigger channels should fire)
         */
        void onCloudEvents(List<DoorEvent> events, boolean history);

        void onUpdateState(UpdateState state);
    }

    private static final Duration DEVICES_REFRESH = Duration.ofHours(6);
    private static final Duration UPDATE_INFO_REFRESH = Duration.ofHours(1);

    private final Logger logger = LoggerFactory.getLogger(PetwalkCloudConnector.class);
    private final PetwalkCloudApi api;
    private final long configuredDeviceId;
    private final int historyDays;

    private List<CloudDevice> devices = List.of();
    private List<UpdateState> updateStates = List.of();
    private Instant devicesFetched = Instant.EPOCH;
    private Instant updateInfoFetched = Instant.EPOCH;
    private @Nullable Long lastEventId;
    private long deviceId;

    public PetwalkCloudConnector(PetwalkCloudApi api, long configuredDeviceId, int historyDays) {
        this.api = api;
        this.configuredDeviceId = configuredDeviceId;
        this.historyDays = Math.max(1, historyDays);
    }

    /**
     * Polls the cloud once.
     *
     * @param thingName device name reported by the door (pw_clb_v2_...), used to find the door in the account
     * @throws PetwalkAuthenticationException if the login was rejected
     * @throws PetwalkException on communication errors or if the door cannot be identified in the account
     */
    public synchronized void poll(@Nullable String thingName, Listener listener) throws PetwalkException {
        Instant now = Instant.now();
        api.login();
        if (devicesFetched.plus(DEVICES_REFRESH).isBefore(now)) {
            devices = api.getDevices();
            devicesFetched = now;
            logger.debug("petWALK cloud doors: {}", devices);
        }
        if (updateInfoFetched.plus(UPDATE_INFO_REFRESH).isBefore(now)) {
            updateStates = api.getUpdateInfo();
            updateInfoFetched = now;
            logger.debug("petWALK firmware update info: {}", updateStates);
        }

        long id = resolveDeviceId(thingName);
        Long previousId = lastEventId;
        boolean history = previousId == null;
        List<DoorEvent> events = api.getDoorEvents(id, history ? historyDays : 1);
        long maxId = previousId == null ? 0 : previousId;
        List<DoorEvent> newEvents = new ArrayList<>();
        for (DoorEvent event : events) {
            if (history || event.id() > maxId) {
                newEvents.add(event);
            }
        }
        for (DoorEvent event : events) {
            maxId = Math.max(maxId, event.id());
        }
        lastEventId = maxId;
        if (!newEvents.isEmpty()) {
            logger.debug("{} new cloud events for device {} (history={})", newEvents.size(), id, history);
            listener.onCloudEvents(newEvents, history);
        }
        for (UpdateState state : updateStates) {
            if (state.deviceId() == id) {
                listener.onUpdateState(state);
            }
        }
    }

    /**
     * @return the numeric cloud device id, 0 until it was resolved
     */
    public synchronized long getDeviceId() {
        return deviceId;
    }

    private long resolveDeviceId(@Nullable String thingName) throws PetwalkException {
        if (deviceId > 0) {
            return deviceId;
        }
        if (configuredDeviceId > 0) {
            deviceId = configuredDeviceId;
            return deviceId;
        }
        if (thingName != null) {
            for (CloudDevice device : devices) {
                if (device.thingName().equalsIgnoreCase(thingName) && device.deviceId() > 0) {
                    deviceId = device.deviceId();
                    return deviceId;
                }
            }
        }
        if (updateStates.size() == 1) {
            // the account has exactly one door
            deviceId = updateStates.get(0).deviceId();
            return deviceId;
        }
        throw new PetwalkException("Cannot determine the cloud device id of this door, set the 'deviceId' parameter "
                + "(device ids in the account: " + updateStates.stream().map(UpdateState::deviceId).toList() + ")");
    }
}
