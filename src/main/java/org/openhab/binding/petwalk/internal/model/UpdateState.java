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

/**
 * Firmware update information of a door from the cloud.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public record UpdateState(long deviceId, String currentVersion, String targetVersion, String jobStatus) {

    public boolean isUpdateAvailable() {
        return !targetVersion.isBlank() && !currentVersion.isBlank() && !targetVersion.equals(currentVersion);
    }
}
