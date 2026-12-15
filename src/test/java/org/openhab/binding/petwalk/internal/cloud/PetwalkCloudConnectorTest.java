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

import static org.junit.jupiter.api.Assertions.*;

import java.net.http.HttpClient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.petwalk.internal.PetwalkException;
import org.openhab.binding.petwalk.internal.model.CloudDevice;
import org.openhab.binding.petwalk.internal.model.DoorEvent;
import org.openhab.binding.petwalk.internal.model.UpdateState;

/**
 * Tests for {@link PetwalkCloudConnector} with a fake cloud API.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
class PetwalkCloudConnectorTest {

    private static final HttpClient HTTP_CLIENT = HttpClient.newHttpClient();

    private static class FakeApi extends PetwalkCloudApi {
        List<CloudDevice> devices = List.of();
        List<UpdateState> updateStates = List.of();
        List<DoorEvent> events = new ArrayList<>();
        final List<String> calls = new ArrayList<>();

        FakeApi() {
            super(HTTP_CLIENT, new CognitoAuthenticator(HTTP_CLIENT, "eu-west-1", "eu-west-1_x", "c", "u", "p"),
                    "https://example.invalid/", "1.0");
        }

        @Override
        public void login() {
        }

        @Override
        public List<CloudDevice> getDevices() {
            return devices;
        }

        @Override
        public List<UpdateState> getUpdateInfo() {
            return updateStates;
        }

        @Override
        public List<DoorEvent> getDoorEvents(long deviceId, int intervalDays) {
            calls.add(deviceId + "/" + intervalDays);
            return List.copyOf(events);
        }
    }

    private static class Recorder implements PetwalkCloudConnector.Listener {
        final List<String> received = new ArrayList<>();
        final List<UpdateState> updates = new ArrayList<>();

        @Override
        public void onCloudEvents(List<DoorEvent> events, boolean history) {
            events.forEach(e -> received.add(e.id() + (history ? "h" : "")));
        }

        @Override
        public void onUpdateState(UpdateState state) {
            updates.add(state);
        }
    }

    private static DoorEvent passage(long id, String direction) {
        return new DoorEvent(id, "open", "DOOR", Instant.ofEpochSecond(id), "pet-1", "Felix", "cat", direction, 1);
    }

    @Test
    void loadsHistoryOnceAndThenOnlyNewEvents() throws PetwalkException {
        FakeApi api = new FakeApi();
        api.updateStates = List.of(new UpdateState(4711, "0.1.48", "0.1.48", "none"));
        api.events.add(passage(1, "OUT"));
        api.events.add(passage(2, "IN"));
        PetwalkCloudConnector connector = new PetwalkCloudConnector(api, 0, 7);
        Recorder recorder = new Recorder();

        connector.poll("pw_clb_v2_x", recorder);
        assertEquals(List.of("1h", "2h"), recorder.received);
        assertEquals(4711, connector.getDeviceId(), "single door of the account");
        assertEquals(1, recorder.updates.size());

        connector.poll("pw_clb_v2_x", recorder);
        assertEquals(List.of("1h", "2h"), recorder.received, "no duplicates");

        api.events.add(passage(3, "OUT"));
        connector.poll("pw_clb_v2_x", recorder);
        assertEquals(List.of("1h", "2h", "3"), recorder.received);
        assertEquals(List.of("4711/7", "4711/1", "4711/1"), api.calls);
    }

    @Test
    void resolvesDeviceIdByThingNameWithSeveralDoors() throws PetwalkException {
        FakeApi api = new FakeApi();
        api.devices = List.of(new CloudDevice("pw_clb_v2_a", "A", 1), new CloudDevice("pw_clb_v2_b", "B", 2));
        api.updateStates = List.of(new UpdateState(1, "", "", ""), new UpdateState(2, "", "", ""));
        PetwalkCloudConnector connector = new PetwalkCloudConnector(api, 0, 7);
        connector.poll("pw_clb_v2_b", new Recorder());
        assertEquals(2, connector.getDeviceId());
    }

    @Test
    void failsWithHelpfulMessageIfDoorCannotBeIdentified() {
        FakeApi api = new FakeApi();
        api.updateStates = List.of(new UpdateState(1, "", "", ""), new UpdateState(2, "", "", ""));
        PetwalkCloudConnector connector = new PetwalkCloudConnector(api, 0, 7);
        PetwalkException e = assertThrows(PetwalkException.class, () -> connector.poll(null, new Recorder()));
        assertTrue(e.getMessage().contains("deviceId"));
    }
}
