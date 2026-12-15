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

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * The {@link PetwalkBindingConstants} class defines common constants used across the whole binding.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public class PetwalkBindingConstants {

    public static final String BINDING_ID = "petwalk";

    // Thing types
    public static final ThingTypeUID THING_TYPE_DOOR = new ThingTypeUID(BINDING_ID, "door");
    public static final ThingTypeUID THING_TYPE_PET = new ThingTypeUID(BINDING_ID, "pet");
    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_DOOR, THING_TYPE_PET);

    // Channel groups of the door
    public static final String GROUP_CONTROL = "control";
    public static final String GROUP_MODES = "modes";
    public static final String GROUP_SETTINGS = "settings";
    public static final String GROUP_SCHEDULE = "schedule";
    public static final String GROUP_STATUS = "status";
    public static final String GROUP_EVENTS = "events";

    // control
    public static final String CHANNEL_DOOR = "door";
    public static final String CHANNEL_DOOR_STATE = "door-state";
    public static final String CHANNEL_SYSTEM = "system";
    // modes
    public static final String CHANNEL_MOTION_IN = "motion-in";
    public static final String CHANNEL_MOTION_OUT = "motion-out";
    public static final String CHANNEL_RFID = "rfid";
    public static final String CHANNEL_TIME = "time";
    public static final String CHANNEL_BRIGHTNESS_SENSOR = "brightness-sensor";
    public static final String CHANNEL_RAIN_SENSOR = "rain-sensor";
    public static final String CHANNEL_MUTE = "mute";
    // settings
    public static final String CHANNEL_OPEN_TIME = "open-time";
    public static final String CHANNEL_DOOR_ANGLE = "door-angle";
    public static final String CHANNEL_SENSITIVITY_IN = "sensitivity-in";
    public static final String CHANNEL_SENSITIVITY_OUT = "sensitivity-out";
    public static final String CHANNEL_RAIN_SENSITIVITY = "rain-sensitivity";
    public static final String CHANNEL_BRIGHTNESS_THRESHOLD = "brightness-threshold";
    public static final String CHANNEL_LED_BRIGHTNESS = "led-brightness";
    public static final String CHANNEL_VOLUME = "volume";
    // schedule (names mirror the device keys clb_cfg_time_{in|out}_{on|off})
    public static final String CHANNEL_TIME_IN_ON = "time-in-on";
    public static final String CHANNEL_TIME_IN_OFF = "time-in-off";
    public static final String CHANNEL_TIME_OUT_ON = "time-out-on";
    public static final String CHANNEL_TIME_OUT_OFF = "time-out-off";
    // status
    public static final String CHANNEL_POWER_SOURCE = "power-source";
    public static final String CHANNEL_RAIN_STATE = "rain-state";
    public static final String CHANNEL_ERROR_CODE = "error-code";
    public static final String CHANNEL_ALARM = "alarm";
    public static final String CHANNEL_UPDATE_AVAILABLE = "update-available";
    public static final String CHANNEL_TARGET_FIRMWARE = "target-firmware";
    // events (door) - also used by the pet thing without group
    public static final String CHANNEL_LAST_EVENT = "last-event";
    public static final String CHANNEL_LAST_EVENT_TIME = "last-event-time";
    public static final String CHANNEL_LAST_PET = "last-pet";
    public static final String CHANNEL_LAST_DIRECTION = "last-direction";
    public static final String CHANNEL_PASSAGE = "passage";
    // pet
    public static final String CHANNEL_PRESENCE = "presence";
    public static final String CHANNEL_LAST_PASSAGE = "last-passage";
    public static final String CHANNEL_ACCESS_IN = "access-in";
    public static final String CHANNEL_ACCESS_OUT = "access-out";

    // Thing properties
    public static final String PROPERTY_SERIAL = "serial";
    public static final String PROPERTY_THING_NAME = "thingName";
    public static final String PROPERTY_DEVICE_ID = "deviceId";
    public static final String PROPERTY_WS_VERSION = "webSocketVersion";
    public static final String PROPERTY_IP_ADDRESS = "ipAddress";
    public static final String PROPERTY_PET_ID = "petId";
    public static final String PROPERTY_SPECIES = "species";
    public static final String PROPERTY_NAME = "name";
    public static final String PROPERTY_RFID_INDEX = "rfidIndex";

    // Configuration parameters used by discovery
    public static final String CONFIG_PET_ID = "petId";

    // Local API
    public static final int DEFAULT_REST_PORT = 8080;
    public static final int DEFAULT_WS_PORT = 1234;

    // Cloud API (values used by the official petWALK app, production stage)
    public static final String COGNITO_REGION = "eu-west-1";
    public static final String COGNITO_USER_POOL_ID = "eu-west-1_NaHCncUdX";
    public static final String COGNITO_CLIENT_ID = "2qht0pl3vufdq8dmah5crv2e0o";
    public static final String CLOUD_BASE_URL = "https://caln02rdoj.execute-api.eu-west-1.amazonaws.com/Master/";
    public static final String DEFAULT_CLIENT_VERSION = "1.5.4";

    // Event values
    public static final String DIRECTION_IN = "IN";
    public static final String DIRECTION_OUT = "OUT";
    public static final String EVENT_TYPE_OPEN = "open";
    public static final String UNKNOWN_PET_ID = "unknown";
}
