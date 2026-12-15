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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * A pet known to the door.
 *
 * @param id pet UUID
 * @param name pet name
 * @param species "cat", "dog" or null when unknown
 * @param deleted true when the pet was deleted in the app but is still listed by the door
 * @param accessIn access setting for the "in" direction as reported by the door (e.g. "always", "default")
 * @param accessOut access setting for the "out" direction
 * @param rfidIndex RFID memory slot of the pet's chip, from the door components, or null
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public record PetInfo(String id, String name, @Nullable String species, boolean deleted, @Nullable String accessIn,
        @Nullable String accessOut, @Nullable Integer rfidIndex) {

    public PetInfo(String id, String name, @Nullable String species, boolean deleted) {
        this(id, name, species, deleted, null, null, null);
    }

    public PetInfo withRfidIndex(@Nullable Integer index) {
        return new PetInfo(id, name, species, deleted, accessIn, accessOut, index);
    }
}
