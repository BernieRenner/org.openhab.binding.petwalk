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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Exception thrown when communicating with the door or the cloud fails.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public class PetwalkException extends Exception {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;

    public PetwalkException(String message) {
        this(message, 0, null);
    }

    public PetwalkException(String message, @Nullable Throwable cause) {
        this(message, 0, cause);
    }

    public PetwalkException(String message, int httpStatus, @Nullable Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
    }

    /**
     * @return HTTP status code of a failed request or 0 if not applicable
     */
    public int getHttpStatus() {
        return httpStatus;
    }
}
