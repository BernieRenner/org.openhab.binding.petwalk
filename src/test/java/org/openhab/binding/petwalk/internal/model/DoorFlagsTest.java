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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link DoorFlags}.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
class DoorFlagsTest {

    @Test
    void decodesFlagsOfSampleDevice() {
        int flags = 1287; // 0b0101_0000_0111
        assertTrue(DoorFlags.isSet(flags, DoorFlags.OUT));
        assertTrue(DoorFlags.isSet(flags, DoorFlags.IN));
        assertTrue(DoorFlags.isSet(flags, DoorFlags.ACCESS));
        assertFalse(DoorFlags.isSet(flags, DoorFlags.TIME));
        assertFalse(DoorFlags.isSet(flags, DoorFlags.RAIN));
        assertFalse(DoorFlags.isSet(flags, DoorFlags.DARK));
        assertTrue(DoorFlags.isSet(flags, DoorFlags.MUTE));
        assertFalse(DoorFlags.isSet(flags, DoorFlags.PARTIAL_RFID_IN));
        assertTrue(DoorFlags.isSet(flags, DoorFlags.PARTIAL_RFID_OUT));
    }

    @Test
    void setsAndClearsSingleBits() {
        assertEquals(1287 | 16, DoorFlags.with(1287, DoorFlags.RAIN, true));
        assertEquals(1287 & ~256, DoorFlags.with(1287, DoorFlags.MUTE, false));
        assertEquals(1287, DoorFlags.with(1287, DoorFlags.MUTE, true));
    }
}
