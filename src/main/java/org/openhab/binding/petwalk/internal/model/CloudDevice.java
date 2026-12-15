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
 * A door registered in the petWALK cloud account.
 *
 * @param thingName AWS IoT thing name (e.g. pw_clb_v2_&lt;serial&gt;)
 * @param label caption shown in the app, falls back to the thing name
 * @param deviceId numeric device id used by the event timeline, 0 if not part of the response
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public record CloudDevice(String thingName, String label, long deviceId) {
}
