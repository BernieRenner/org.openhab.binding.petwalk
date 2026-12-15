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

import static org.openhab.binding.petwalk.internal.PetwalkBindingConstants.*;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.petwalk.internal.config.PetConfiguration;
import org.openhab.binding.petwalk.internal.model.DoorEvent;
import org.openhab.binding.petwalk.internal.model.PetInfo;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;

/**
 * Handler of a pet. Presence is derived from the direction of the pet's last passage reported by the cloud timeline.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public class PetwalkPetHandler extends BaseThingHandler {

    private String petId = "";

    public PetwalkPetHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        petId = getConfigAs(PetConfiguration.class).petId.trim();
        if (petId.isEmpty()) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, "Pet ID is missing");
            return;
        }
        Bridge bridge = getBridge();
        if (bridge == null) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "A pet must belong to a petWALK door");
            return;
        }
        updateStatusFromBridge(bridge.getStatus());
        PetwalkDoorHandler door = getDoorHandler();
        if (door != null) {
            door.petHandlerInitialized(this);
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        updateStatusFromBridge(bridgeStatusInfo.getStatus());
    }

    private void updateStatusFromBridge(ThingStatus bridgeStatus) {
        if (bridgeStatus == ThingStatus.ONLINE) {
            updateStatus(ThingStatus.ONLINE);
        } else {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            PetwalkDoorHandler door = getDoorHandler();
            if (door != null) {
                door.petHandlerInitialized(this);
            }
        }
    }

    public String getPetId() {
        return petId;
    }

    void applyPetInfo(PetInfo pet) {
        Map<String, String> properties = editProperties();
        properties.put(PROPERTY_PET_ID, pet.id());
        properties.put(PROPERTY_NAME, pet.name());
        String species = pet.species();
        if (species != null) {
            properties.put(PROPERTY_SPECIES, species);
        }
        Integer rfidIndex = pet.rfidIndex();
        if (rfidIndex != null) {
            properties.put(PROPERTY_RFID_INDEX, String.valueOf(rfidIndex));
        }
        if (!properties.equals(getThing().getProperties())) {
            updateProperties(properties);
        }
        String accessIn = pet.accessIn();
        String accessOut = pet.accessOut();
        updateState(CHANNEL_ACCESS_IN, accessIn == null ? UnDefType.UNDEF : new StringType(accessIn));
        updateState(CHANNEL_ACCESS_OUT, accessOut == null ? UnDefType.UNDEF : new StringType(accessOut));
    }

    void applyPassage(DoorEvent event, boolean live) {
        String direction = event.direction();
        if (direction == null) {
            return;
        }
        updateState(CHANNEL_PRESENCE, OnOffType.from(DIRECTION_IN.equals(direction)));
        updateState(CHANNEL_LAST_DIRECTION, new StringType(direction));
        updateState(CHANNEL_LAST_PASSAGE, new DateTimeType(event.date()));
        if (live) {
            triggerChannel(CHANNEL_PASSAGE, direction);
        }
    }

    private @Nullable PetwalkDoorHandler getDoorHandler() {
        Bridge bridge = getBridge();
        return bridge != null && bridge.getHandler() instanceof PetwalkDoorHandler door ? door : null;
    }
}
