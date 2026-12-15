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
package org.openhab.binding.petwalk.internal.handler;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;

/**
 * Tests for the command conversions of {@link PetwalkDoorHandler}.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
class PetwalkDoorHandlerConversionTest {

    @Test
    void convertsBooleans() {
        assertTrue(PetwalkDoorHandler.toBoolean(OnOffType.ON));
        assertFalse(PetwalkDoorHandler.toBoolean(OnOffType.OFF));
        assertTrue(PetwalkDoorHandler.toBoolean(OpenClosedType.OPEN));
        assertFalse(PetwalkDoorHandler.toBoolean(new StringType("closed")));
        assertThrows(IllegalArgumentException.class, () -> PetwalkDoorHandler.toBoolean(new StringType("maybe")));
    }

    @Test
    void convertsNumbers() {
        assertEquals(42, PetwalkDoorHandler.toInt(new PercentType(42)));
        assertEquals(3, PetwalkDoorHandler.toInt(new DecimalType(3)));
        assertEquals(12, PetwalkDoorHandler.toSeconds(new QuantityType<>(12, Units.SECOND)));
        assertEquals(60, PetwalkDoorHandler.toSeconds(new QuantityType<>(1, Units.MINUTE)));
        assertEquals(99, PetwalkDoorHandler.clamp(150, 2, 99));
        assertEquals(2, PetwalkDoorHandler.clamp(0, 2, 99));
    }

    @Test
    void convertsTimes() {
        assertEquals(390, PetwalkDoorHandler.toMinutes(new StringType("06:30")));
    }
}
