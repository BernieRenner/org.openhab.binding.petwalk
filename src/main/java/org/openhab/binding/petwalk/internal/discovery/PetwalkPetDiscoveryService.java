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
package org.openhab.binding.petwalk.internal.discovery;

import static org.openhab.binding.petwalk.internal.PetwalkBindingConstants.*;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.petwalk.internal.handler.PetwalkDoorHandler;
import org.openhab.binding.petwalk.internal.model.PetInfo;
import org.openhab.core.config.discovery.AbstractThingHandlerDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;

/**
 * Discovers the pets known to a door (from the local DeviceInfo or from cloud events).
 *
 * @author Bernhard Renner - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = PetwalkPetDiscoveryService.class)
@NonNullByDefault
public class PetwalkPetDiscoveryService extends AbstractThingHandlerDiscoveryService<PetwalkDoorHandler> {

    private static final int SCAN_TIMEOUT_SECONDS = 5;

    public PetwalkPetDiscoveryService() {
        super(PetwalkDoorHandler.class, Set.of(THING_TYPE_PET), SCAN_TIMEOUT_SECONDS, true);
    }

    @Override
    public void initialize() {
        thingHandler.setPetDiscovery(this);
        super.initialize();
    }

    @Override
    public void dispose() {
        super.dispose();
        thingHandler.setPetDiscovery(null);
    }

    @Override
    protected void startScan() {
        thingHandler.getPets().stream().filter(pet -> !pet.deleted()).forEach(this::petDiscovered);
    }

    public void petDiscovered(PetInfo pet) {
        ThingUID bridgeUID = thingHandler.getThing().getUID();
        ThingUID uid = new ThingUID(THING_TYPE_PET, bridgeUID, pet.id().replaceAll("[^A-Za-z0-9_-]", "_"));
        Map<String, Object> properties = new HashMap<>();
        properties.put(CONFIG_PET_ID, pet.id());
        String species = pet.species();
        if (species != null) {
            properties.put(PROPERTY_SPECIES, species);
        }
        thingDiscovered(DiscoveryResultBuilder.create(uid).withBridge(bridgeUID).withProperties(properties)
                .withRepresentationProperty(PROPERTY_PET_ID).withLabel(pet.name()).build());
    }
}
