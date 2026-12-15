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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.petwalk.internal.PetwalkBindingConstants;

/**
 * An entry of the cloud door event timeline.
 *
 * @param id unique, increasing event id
 * @param type open, close, online, offline, on, off
 * @param source event source, e.g. DOOR
 * @param date event time
 * @param petId pet UUID or null if no pet was identified
 * @param petName pet name or null
 * @param species pet species or null
 * @param direction IN, OUT or null
 * @param rfidIndex RFID slot or null
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public record DoorEvent(long id, String type, String source, Instant date, @Nullable String petId,
        @Nullable String petName, @Nullable String species, @Nullable String direction, @Nullable Integer rfidIndex) {

    /**
     * @return true if this event represents a pet passing the door in a known direction
     */
    public boolean isPassage() {
        return PetwalkBindingConstants.EVENT_TYPE_OPEN.equalsIgnoreCase(type) && direction != null;
    }

    /**
     * @return pet id, or {@link PetwalkBindingConstants#UNKNOWN_PET_ID} if no pet was identified
     */
    public String petIdOrUnknown() {
        String id = petId;
        return id == null || id.isBlank() ? PetwalkBindingConstants.UNKNOWN_PET_ID : id;
    }
}
