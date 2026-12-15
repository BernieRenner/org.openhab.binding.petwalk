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
package org.openhab.binding.petwalk.internal.model;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.petwalk.internal.model.PetwalkJson.WsMessage;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

/**
 * Tests for {@link PetwalkJson}.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
class PetwalkJsonTest {

    private static String resource(String name) throws IOException {
        try (InputStream in = PetwalkJsonTest.class
                .getResourceAsStream("/org/openhab/binding/petwalk/internal/" + name)) {
            assertNotNull(in, name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void parsesDeviceInfo() throws IOException {
        WsMessage message = PetwalkJson.parseWsMessage(resource("deviceinfo.json"));
        Map<String, JsonElement> info = message.deviceInfo();
        assertNotNull(info);
        assertEquals("12345A67B8900000", PetwalkJson.asString(info.get("serial")));
        assertEquals("pw_clb_v2_12345A67B8900000", PetwalkJson.asString(info.get("device_name")));
        assertEquals(1287, PetwalkJson.asInt(info.get(DoorFlags.KEY)));
        assertEquals("closed", PetwalkJson.asString(info.get("clb_state_door_pos")));
        assertTrue(message.updates().isEmpty());

        List<PetInfo> pets = PetwalkJson.parsePets(info.get("pets"), info.get("components"));
        assertEquals(2, pets.size(), "empty slot must be skipped");
        assertEquals(new PetInfo("d1c87845-c3f3-421e-9937-132744b6a801", "Garfield", "cat", false, "default",
                "default", null), pets.get(0));
        assertTrue(pets.get(1).deleted());
    }

    /**
     * Real DeviceInfo of firmware 0.1.48 / ws_version 2.0.0 (anonymised): deleted pet slots, pet access settings and
     * RFID slot assignment in the components.
     */
    @Test
    void parsesRealDeviceInfoOfFirmware0148() throws IOException {
        WsMessage message = PetwalkJson.parseWsMessage(resource("deviceinfo-fw0148.json"));
        Map<String, JsonElement> info = message.deviceInfo();
        assertNotNull(info);
        assertEquals("2.0.0", PetwalkJson.asString(info.get("ws_version")));
        assertEquals("pw_clb_v2_00000X00P0000000", PetwalkJson.asString(info.get("device_name")));
        int flags = PetwalkJson.asInt(info.get(DoorFlags.KEY));
        assertEquals(259, flags);
        // REST /modes of the same door: motion_in=true, motion_out=true, rfid=false, time=false, brightness=false
        assertTrue(DoorFlags.isSet(flags, DoorFlags.IN));
        assertTrue(DoorFlags.isSet(flags, DoorFlags.OUT));
        assertFalse(DoorFlags.isSet(flags, DoorFlags.ACCESS));
        assertFalse(DoorFlags.isSet(flags, DoorFlags.TIME));
        assertFalse(DoorFlags.isSet(flags, DoorFlags.DARK));
        assertTrue(DoorFlags.isSet(flags, DoorFlags.MUTE));

        List<PetInfo> pets = PetwalkJson.parsePets(info.get("pets"), info.get("components"));
        assertEquals(List.of(new PetInfo("00000000-0000-4000-8000-000000000002", "Mimi", "cat", false, "always",
                "always", 1)), pets);
    }

    @Test
    void parsesPushedUpdatesInArrayForm() {
        WsMessage message = PetwalkJson.parseWsMessage(
                "{\"responses\":[{\"clb_state_door_pos\":[\"Open\"]},{\"clb_cfg_open_time\":[12]}],\"version\":\"2.0.0\"}");
        assertNull(message.deviceInfo());
        assertEquals("Open", PetwalkJson.asString(message.updates().get("clb_state_door_pos")));
        assertEquals(12, PetwalkJson.asInt(message.updates().get("clb_cfg_open_time")));
    }

    /**
     * Messages pushed by a real door (firmware 0.1.48) while the door was opened/closed via app and REST and the
     * open time was changed in the app. Pushes carry no request-id and exactly one value each.
     */
    @Test
    void parsesRealPushesOfFirmware0148() throws IOException {
        List<String> lines = resource("pushes-fw0148.jsonl").lines().filter(l -> !l.isBlank()).toList();
        assertEquals(7, lines.size());
        List<String> values = new java.util.ArrayList<>();
        for (String line : lines) {
            WsMessage message = PetwalkJson.parseWsMessage(line);
            assertNull(message.deviceInfo());
            assertTrue(message.errors().isEmpty());
            assertEquals(1, message.updates().size());
            message.updates().forEach((k, v) -> values.add(k + "=" + PetwalkJson.asString(v)));
        }
        assertEquals(List.of("clb_state_door_pos=open", "clb_state_door_pos=closed", "clb_cfg_open_time=29",
                "clb_cfg_open_time=30", "clb_cfg_open_time=24", "clb_state_door_pos=open",
                "clb_state_door_pos=closed"), values);
    }

    @Test
    void parsesUpdatesWithoutResponsesWrapperAndShadowObjects() {
        WsMessage message = PetwalkJson
                .parseWsMessage("{\"version\":\"2.0.0\",\"clb_state_opmode\":{\"source\":\"APP\",\"value\":\"off\"}}");
        assertEquals(1, message.updates().size());
        assertEquals(Boolean.FALSE, PetwalkJson.asBoolean(message.updates().get("clb_state_opmode")));
    }

    @Test
    void separatesErrorsAndCommandResponses() {
        WsMessage message = PetwalkJson.parseWsMessage(
                "{\"responses\":[{\"clb_cfg_volume\":[\"error: invalid value\"]},{\"RFIDTagList\":[[1,2]]}]}");
        assertTrue(message.updates().isEmpty());
        assertEquals(1, message.errors().size());
        assertTrue(message.commandResponses().containsKey("RFIDTagList"));
    }

    @Test
    void parsesTimeline() throws IOException {
        List<DoorEvent> events = PetwalkJson.parseEvents(JsonParser.parseString(resource("timeline.json")));
        assertEquals(4, events.size(), "entries without id or valid date must be skipped");

        DoorEvent out = events.get(0);
        assertTrue(out.isPassage());
        assertEquals("OUT", out.direction());
        assertEquals("e64226a5-a435-4fbe-98f3-83258041e4ea", out.petId());
        assertEquals("Cat1", out.petName());
        assertEquals("cat", out.species());
        assertEquals(0, out.rfidIndex());
        assertEquals(Instant.parse("2023-12-06T19:22:26Z"), out.date());

        DoorEvent close = events.get(1);
        assertFalse(close.isPassage());
        assertNull(close.petId());

        DoorEvent in = events.get(2);
        assertEquals("IN", in.direction(), "direction must be normalized to upper case");
        assertEquals("dog", in.species());

        DoorEvent unknown = events.get(3);
        assertTrue(unknown.isPassage());
        assertEquals("unknown", unknown.petIdOrUnknown());
    }

    @Test
    void parsesUpdateInfo() {
        List<UpdateState> states = PetwalkJson.parseUpdateInfo(JsonParser.parseString(
                "{\"update_states\":[{\"deviceId\":1234,\"componentUpdates\":[],\"currentVersion\":\"0.1.20\","
                        + "\"targetVersion\":\"0.1.21\",\"description\":{},\"jobStatus\":\"none\"}],"
                        + "\"component_update_states\":null}"));
        assertEquals(1, states.size());
        assertEquals(1234, states.get(0).deviceId());
        assertTrue(states.get(0).isUpdateAvailable());
    }

    @Test
    void parsesDevicesWithDifferentFieldNames() {
        List<CloudDevice> devices = PetwalkJson.parseDevices(JsonParser.parseString(
                "[{\"thing_name\":\"pw_clb_v2_1\",\"Caption\":\"Terrace\",\"deviceID\":\"42\"},{\"thing_name\":\"pw_clb_v2_2\"},{\"x\":1}]"));
        assertEquals(List.of(new CloudDevice("pw_clb_v2_1", "Terrace", 42), new CloudDevice("pw_clb_v2_2", "pw_clb_v2_2", 0)),
                devices);
    }

    @Test
    void convertsTimes() {
        assertEquals("06:30", PetwalkJson.minutesToTime(390));
        assertEquals("19:45", PetwalkJson.minutesToTime(1185));
        assertEquals("00:00", PetwalkJson.minutesToTime(1440));
        assertEquals(390, PetwalkJson.timeToMinutes("06:30"));
        assertEquals(390, PetwalkJson.timeToMinutes("6:30"));
        assertEquals(1185, PetwalkJson.timeToMinutes("1945"));
        assertThrows(IllegalArgumentException.class, () -> PetwalkJson.timeToMinutes("25:00"));
        assertThrows(IllegalArgumentException.class, () -> PetwalkJson.timeToMinutes("noon"));
    }

    @Test
    void interpretsBooleans() {
        assertEquals(Boolean.TRUE, PetwalkJson.asBoolean(JsonParser.parseString("\"open\"")));
        assertEquals(Boolean.FALSE, PetwalkJson.asBoolean(JsonParser.parseString("\"closed\"")));
        assertEquals(Boolean.FALSE, PetwalkJson.asBoolean(JsonParser.parseString("\"close\"")));
        assertEquals(Boolean.TRUE, PetwalkJson.asBoolean(JsonParser.parseString("true")));
        assertEquals(Boolean.TRUE, PetwalkJson.asBoolean(JsonParser.parseString("1")));
        assertNull(PetwalkJson.asBoolean(JsonParser.parseString("\"opening\"")));
    }
}
