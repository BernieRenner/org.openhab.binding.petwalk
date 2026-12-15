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

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * Tolerant parsers for the JSON structures used by the petWALK local WebSocket and the cloud API.
 * All parsers ignore unknown fields so that firmware or app updates do not break the binding.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public final class PetwalkJson {

    public static final String DEVICE_INFO = "DeviceInfo";
    public static final String KEY_PETS = "pets";
    public static final String KEY_COMPONENTS = "components";

    /** Function names of WebSocket commands. Everything else in a response is a device value. */
    public static final Set<String> WS_COMMANDS = Set.of("RFIDStartLearn", "RFIDStopLearn", "RFIDDelete",
            "RFIDDeleteAll", "RFIDDeletePet", "RFIDTagList", "RFIDTagExists", "ZigBeeListDevices",
            "ZigBeeRemoveDevice", "ZigBeeJoinAllowed", "ZigBeeNameDevice", "ZigBeeUpdate", "ZigBeeJoinConfirm",
            DEVICE_INFO, "WifiNetworkList", "WifiNetworkSet", "WifiScan", "TimeSet", "FactoryReset",
            "InitDriveStart", "ErrorCommit");

    private static final Map<Integer, String> SPECIES = Map.of(0, "cat", 1, "dog");

    private PetwalkJson() {
    }

    /**
     * A parsed message received on the local WebSocket.
     *
     * @param deviceInfo device values of a DeviceInfo response (already unwrapped), or null
     * @param commandResponses raw responses to other commands, keyed by function name
     * @param updates device value updates (already unwrapped), keyed by device value name
     * @param errors error responses
     */
    public record WsMessage(@Nullable Map<String, JsonElement> deviceInfo, Map<String, JsonElement> commandResponses,
            Map<String, JsonElement> updates, List<String> errors) {
    }

    public static WsMessage parseWsMessage(String text) throws JsonParseException {
        Map<String, JsonElement> deviceInfo = null;
        Map<String, JsonElement> commands = new LinkedHashMap<>();
        Map<String, JsonElement> updates = new LinkedHashMap<>();
        List<String> errors = new ArrayList<>();

        JsonElement root = JsonParser.parseString(text);
        if (!root.isJsonObject()) {
            return new WsMessage(null, commands, updates, errors);
        }
        JsonObject rootObject = root.getAsJsonObject();

        Map<String, JsonElement> entries = new LinkedHashMap<>();
        JsonElement responses = rootObject.get("responses");
        if (responses != null && responses.isJsonArray()) {
            for (JsonElement response : responses.getAsJsonArray()) {
                if (response.isJsonObject()) {
                    response.getAsJsonObject().entrySet().forEach(e -> entries.put(e.getKey(), e.getValue()));
                }
            }
        } else {
            rootObject.entrySet().stream().filter(e -> !"version".equals(e.getKey()) && !"request-id".equals(e.getKey()))
                    .forEach(e -> entries.put(e.getKey(), e.getValue()));
        }

        for (Map.Entry<String, JsonElement> entry : entries.entrySet()) {
            String key = entry.getKey();
            JsonElement value = entry.getValue();
            if (DEVICE_INFO.equals(key)) {
                JsonElement info = value.isJsonArray() && !value.getAsJsonArray().isEmpty()
                        ? value.getAsJsonArray().get(0)
                        : value;
                if (info.isJsonObject()) {
                    deviceInfo = unwrapAll(info.getAsJsonObject());
                }
            } else if (WS_COMMANDS.contains(key)) {
                commands.put(key, value);
            } else {
                JsonElement unwrapped = unwrap(key, value);
                String error = errorText(unwrapped);
                if (error != null) {
                    errors.add(key + ": " + error);
                } else {
                    updates.put(key, unwrapped);
                }
            }
        }
        return new WsMessage(deviceInfo, commands, updates, errors);
    }

    /**
     * Unwraps all values of a device value object.
     */
    public static Map<String, JsonElement> unwrapAll(JsonObject object) {
        Map<String, JsonElement> result = new LinkedHashMap<>();
        object.entrySet().forEach(e -> result.put(e.getKey(), unwrap(e.getKey(), e.getValue())));
        return result;
    }

    /**
     * Device values arrive in different shapes: plain ({@code 12}), wrapped in an array ({@code [12]}) or as shadow
     * object ({@code {"value":12,"source":"APP"}}). Pets and components are lists and are returned unchanged.
     */
    public static JsonElement unwrap(String key, JsonElement value) {
        if (KEY_PETS.equals(key) || KEY_COMPONENTS.equals(key)) {
            return value;
        }
        if (value.isJsonArray()) {
            JsonArray array = value.getAsJsonArray();
            return array.size() == 1 ? array.get(0) : value;
        }
        if (value.isJsonObject() && value.getAsJsonObject().has("value")) {
            return value.getAsJsonObject().get("value");
        }
        return value;
    }

    private static @Nullable String errorText(JsonElement value) {
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            String text = value.getAsString();
            if (text.toLowerCase(Locale.ROOT).startsWith("error")) {
                return text;
            }
        }
        return null;
    }

    /**
     * Parses the pet list of the DeviceInfo response:
     * {@code [[id, name, species, {"in":"always","out":"always"}, updatedAt, deleted], ...]}.
     * Deleted slots have no name and are skipped. Object entries ({@code {id, name, species, delete}}) are accepted
     * as well. The RFID slot of each pet is taken from the components list (see {@link #parseRfidSlots}).
     */
    public static List<PetInfo> parsePets(@Nullable JsonElement pets, @Nullable JsonElement components) {
        List<PetInfo> result = new ArrayList<>();
        if (pets == null || !pets.isJsonArray()) {
            return result;
        }
        Map<String, Integer> rfidSlots = parseRfidSlots(components);
        for (JsonElement entry : pets.getAsJsonArray()) {
            String id = null;
            String name = null;
            String species = null;
            boolean deleted = false;
            JsonElement settings = null;
            if (entry.isJsonArray()) {
                JsonArray array = entry.getAsJsonArray();
                id = array.size() > 0 ? asString(array.get(0)) : null;
                name = array.size() > 1 ? asString(array.get(1)) : null;
                species = array.size() > 2 ? species(array.get(2)) : null;
                settings = array.size() > 3 ? array.get(3) : null;
                deleted = array.size() > 5 && Boolean.TRUE.equals(asBoolean(array.get(5)));
            } else if (entry.isJsonObject()) {
                JsonObject object = entry.getAsJsonObject();
                id = asString(object.get("id"));
                name = asString(firstOf(object, "name", "Name"));
                species = species(object.get("species"));
                settings = object.get("settings");
                deleted = Boolean.TRUE.equals(asBoolean(firstOf(object, "delete", "deleted")));
            }
            if (id != null && !id.isBlank() && name != null && !name.isBlank()) {
                String accessIn = null;
                String accessOut = null;
                if (settings != null && settings.isJsonObject()) {
                    accessIn = asString(settings.getAsJsonObject().get("in"));
                    accessOut = asString(settings.getAsJsonObject().get("out"));
                }
                result.add(new PetInfo(id, name, species, deleted, accessIn, accessOut, rfidSlots.get(id)));
            }
        }
        return result;
    }

    /**
     * Reads the RFID slot assignment from the DeviceInfo components:
     * {@code [[id, caption, confirmed, manufacturer, type, serial, sw, hw, mountingPosition, mountingType, online,
     * [petId of slot 0, petId of slot 1, ...]], ...]}.
     *
     * @return pet id -> RFID slot index
     */
    public static Map<String, Integer> parseRfidSlots(@Nullable JsonElement components) {
        Map<String, Integer> result = new LinkedHashMap<>();
        if (components == null || !components.isJsonArray()) {
            return result;
        }
        for (JsonElement component : components.getAsJsonArray()) {
            if (!component.isJsonArray() || component.getAsJsonArray().size() < 12) {
                continue;
            }
            JsonElement petIds = component.getAsJsonArray().get(11);
            if (!petIds.isJsonArray()) {
                continue;
            }
            JsonArray slots = petIds.getAsJsonArray();
            for (int i = 0; i < slots.size(); i++) {
                String petId = asString(slots.get(i));
                if (petId != null && !petId.isBlank()) {
                    result.putIfAbsent(petId, i);
                }
            }
        }
        return result;
    }

    /**
     * Parses the cloud timeline ({@code door_events}). Invalid entries are skipped.
     */
    public static List<DoorEvent> parseEvents(JsonElement json) {
        List<DoorEvent> result = new ArrayList<>();
        JsonArray array = listOf(json, "events", "data", "Items");
        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                continue;
            }
            DoorEvent event = parseEvent(element.getAsJsonObject());
            if (event != null) {
                result.add(event);
            }
        }
        return result;
    }

    static @Nullable DoorEvent parseEvent(JsonObject object) {
        Long id = asLong(object.get("id"));
        String type = asString(object.get("event_type"));
        Instant date = parseDate(object.get("date"));
        if (id == null || type == null || date == null) {
            return null;
        }
        String source = asString(object.get("event_source"));

        String petId = null;
        String petName = null;
        String species = null;
        String direction = null;
        Integer rfidIndex = null;

        JsonElement pet = object.get("pet");
        if (pet != null && pet.isJsonObject()) {
            JsonObject petObject = pet.getAsJsonObject();
            petId = asString(petObject.get("id"));
            petName = asString(firstOf(petObject, "name", "Name"));
            species = species(petObject.get("species"));
        }
        JsonElement properties = object.get("properties");
        if (properties != null && properties.isJsonObject()) {
            JsonObject props = properties.getAsJsonObject();
            String dir = asString(props.get("direction"));
            direction = dir == null || dir.isBlank() ? null : dir.toUpperCase(Locale.ROOT);
            rfidIndex = asInt(props.get("rfid_index"));
            JsonElement propPet = props.get("pet");
            if (propPet != null && propPet.isJsonObject()) {
                JsonObject propPetObject = propPet.getAsJsonObject();
                if (petId == null) {
                    petId = asString(propPetObject.get("id"));
                }
                if (petName == null) {
                    petName = asString(firstOf(propPetObject, "name", "Name"));
                }
            }
        }
        if ("None".equals(petId)) {
            petId = null;
        }
        return new DoorEvent(id, type, source == null ? "" : source, date, petId, petName, species, direction,
                rfidIndex);
    }

    /**
     * Parses the cloud {@code devices} response. The exact format is not documented, so several field names are
     * tried.
     */
    public static List<CloudDevice> parseDevices(JsonElement json) {
        List<CloudDevice> result = new ArrayList<>();
        for (JsonElement element : listOf(json, "devices", "data", "Items")) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject object = element.getAsJsonObject();
            String thingName = asString(firstOf(object, "thing_name", "thingName", "device_name"));
            if (thingName == null || thingName.isBlank()) {
                continue;
            }
            String label = asString(firstOf(object, "caption", "Caption", "name", "device_name"));
            Long deviceId = asLong(firstOf(object, "deviceId", "deviceID", "device_id", "id"));
            result.add(new CloudDevice(thingName, label == null || label.isBlank() ? thingName : label,
                    deviceId == null ? 0 : deviceId));
        }
        return result;
    }

    /**
     * Parses the cloud {@code update_info} response.
     */
    public static List<UpdateState> parseUpdateInfo(JsonElement json) {
        List<UpdateState> result = new ArrayList<>();
        for (JsonElement element : listOf(json, "update_states")) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject object = element.getAsJsonObject();
            Long deviceId = asLong(firstOf(object, "deviceId", "deviceID"));
            if (deviceId == null) {
                continue;
            }
            result.add(new UpdateState(deviceId, nonNull(asString(object.get("currentVersion"))),
                    nonNull(asString(object.get("targetVersion"))), nonNull(asString(object.get("jobStatus")))));
        }
        return result;
    }

    // ---- value helpers ----

    public static @Nullable String asString(@Nullable JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (element.isJsonPrimitive()) {
            return element.getAsString();
        }
        return element.toString();
    }

    public static @Nullable Integer asInt(@Nullable JsonElement element) {
        Long value = asLong(element);
        return value == null ? null : value.intValue();
    }

    public static @Nullable Long asLong(@Nullable JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        try {
            if (primitive.isNumber()) {
                return primitive.getAsNumber().longValue();
            }
            if (primitive.isBoolean()) {
                return primitive.getAsBoolean() ? 1L : 0L;
            }
            String text = primitive.getAsString().trim();
            if (text.isEmpty()) {
                return null;
            }
            return (long) Double.parseDouble(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Interprets booleans, numbers and the strings on/off, open/closed/close, true/false.
     */
    public static @Nullable Boolean asBoolean(@Nullable JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (primitive.isBoolean()) {
            return primitive.getAsBoolean();
        }
        if (primitive.isNumber()) {
            return primitive.getAsNumber().doubleValue() != 0;
        }
        return switch (primitive.getAsString().trim().toLowerCase(Locale.ROOT)) {
            case "on", "open", "true", "1", "yes" -> Boolean.TRUE;
            case "off", "closed", "close", "false", "0", "no" -> Boolean.FALSE;
            default -> null;
        };
    }

    /**
     * Converts minutes after midnight to HH:mm.
     */
    public static String minutesToTime(int minutes) {
        int normalized = Math.floorMod(minutes, 24 * 60);
        return String.format(Locale.ROOT, "%02d:%02d", normalized / 60, normalized % 60);
    }

    /**
     * Converts HH:mm (or H:mm, HHmm) to minutes after midnight.
     *
     * @throws IllegalArgumentException if the text is not a valid time of day
     */
    public static int timeToMinutes(String text) {
        String trimmed = text.trim();
        String[] parts = trimmed.contains(":") ? trimmed.split(":") : trimmed.length() == 4
                ? new String[] { trimmed.substring(0, 2), trimmed.substring(2) }
                : new String[0];
        if (parts.length < 2) {
            throw new IllegalArgumentException("Invalid time of day: " + text);
        }
        try {
            int hours = Integer.parseInt(parts[0].trim());
            int minutes = Integer.parseInt(parts[1].trim());
            if (hours < 0 || hours > 23 || minutes < 0 || minutes > 59) {
                throw new IllegalArgumentException("Invalid time of day: " + text);
            }
            return hours * 60 + minutes;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid time of day: " + text, e);
        }
    }

    static @Nullable Instant parseDate(@Nullable JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (primitive.isNumber()) {
            long value = primitive.getAsLong();
            // seconds vs. milliseconds since epoch
            return value > 100_000_000_000L ? Instant.ofEpochMilli(value) : Instant.ofEpochSecond(value);
        }
        String text = primitive.getAsString().trim();
        try {
            // documented format: UTC without zone, e.g. 2023-12-06T19:22:26
            return LocalDateTime.parse(text).toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            // fall through
        }
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (DateTimeParseException e) {
            // fall through
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static @Nullable String species(@Nullable JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return null;
        }
        Integer number = element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber() ? element.getAsInt()
                : null;
        if (number != null) {
            return SPECIES.getOrDefault(number, String.valueOf(number));
        }
        String text = asString(element);
        return text == null ? null : text.toLowerCase(Locale.ROOT);
    }

    private static @Nullable JsonElement firstOf(JsonObject object, String... keys) {
        for (String key : keys) {
            JsonElement element = object.get(key);
            if (element != null && !element.isJsonNull()) {
                return element;
            }
        }
        return null;
    }

    private static JsonArray listOf(JsonElement json, String... wrapperKeys) {
        if (json.isJsonArray()) {
            return json.getAsJsonArray();
        }
        if (json.isJsonObject()) {
            for (String key : wrapperKeys) {
                JsonElement element = json.getAsJsonObject().get(key);
                if (element != null && element.isJsonArray()) {
                    return element.getAsJsonArray();
                }
            }
        }
        return new JsonArray();
    }

    private static String nonNull(@Nullable String value) {
        return value == null ? "" : value;
    }
}
