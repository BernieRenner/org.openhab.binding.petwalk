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

import java.util.LinkedHashMap;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Bit mask stored in the device value {@code clb_cfg_flags}. Bit names are taken from the official petWALK app.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public final class DoorFlags {

    public static final String KEY = "clb_cfg_flags";

    /** Exit enabled (motion sensor on the inside). */
    public static final int OUT = 1;
    /** Entry enabled (motion sensor on the outside). */
    public static final int IN = 1 << 1;
    /** RFID access control. */
    public static final int ACCESS = 1 << 2;
    /** Time schedule active. */
    public static final int TIME = 1 << 3;
    /** Rain sensor active. */
    public static final int RAIN = 1 << 4;
    /** Brightness (darkness) sensor active. */
    public static final int DARK = 1 << 5;
    /** Sounds muted. */
    public static final int MUTE = 1 << 8;
    public static final int PARTIAL_RFID_IN = 1 << 9;
    public static final int PARTIAL_RFID_OUT = 1 << 10;
    public static final int DARK_IN_AUTH = 1 << 12;
    public static final int DARK_OUT_AUTH = 1 << 13;
    public static final int RAIN_IN_AUTH = 1 << 14;
    public static final int RAIN_OUT_AUTH = 1 << 15;

    private DoorFlags() {
    }

    public static boolean isSet(int flags, int bit) {
        return (flags & bit) != 0;
    }

    public static int with(int flags, int bit, boolean on) {
        return on ? flags | bit : flags & ~bit;
    }

    /**
     * Human readable representation, used for debug logging.
     */
    public static Map<String, Boolean> describe(int flags) {
        Map<String, Boolean> result = new LinkedHashMap<>();
        result.put("OUT", isSet(flags, OUT));
        result.put("IN", isSet(flags, IN));
        result.put("ACCESS", isSet(flags, ACCESS));
        result.put("TIME", isSet(flags, TIME));
        result.put("RAIN", isSet(flags, RAIN));
        result.put("DARK", isSet(flags, DARK));
        result.put("MUTE", isSet(flags, MUTE));
        result.put("PARTIAL_RFID_IN", isSet(flags, PARTIAL_RFID_IN));
        result.put("PARTIAL_RFID_OUT", isSet(flags, PARTIAL_RFID_OUT));
        result.put("DARK_IN_AUTH", isSet(flags, DARK_IN_AUTH));
        result.put("DARK_OUT_AUTH", isSet(flags, DARK_OUT_AUTH));
        result.put("RAIN_IN_AUTH", isSet(flags, RAIN_IN_AUTH));
        result.put("RAIN_OUT_AUTH", isSet(flags, RAIN_OUT_AUTH));
        return result;
    }
}
