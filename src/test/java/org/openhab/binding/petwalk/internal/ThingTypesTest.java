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

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Checks the thing model against openHAB core rules that are only enforced at runtime.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
class ThingTypesTest {

    private static Document load() throws Exception {
        try (InputStream in = ThingTypesTest.class.getResourceAsStream("/OH-INF/thing/thing-types.xml")) {
            assertNotNull(in);
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            return factory.newDocumentBuilder().parse(in);
        }
    }

    private static Element type(Document document, String tag, String id) {
        NodeList nodes = document.getElementsByTagName(tag);
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            if (id.equals(element.getAttribute("id"))) {
                return element;
            }
        }
        throw new AssertionError(tag + " " + id + " not found");
    }

    /**
     * openHAB core (ThingManagerImpl) rejects things without bridge whose type lists supported bridges
     * ("Configuring a bridge is mandatory."). The door must work stand-alone, so it must not list any.
     */
    @Test
    void doorCanBeCreatedWithoutBridge() throws Exception {
        Element door = type(load(), "bridge-type", "door");
        assertEquals(0, door.getElementsByTagName("supported-bridge-type-refs").getLength());
    }

    @Test
    void petRequiresDoor() throws Exception {
        Element pet = type(load(), "thing-type", "pet");
        NodeList refs = pet.getElementsByTagName("bridge-type-ref");
        assertEquals(1, refs.getLength());
        assertEquals("door", ((Element) refs.item(0)).getAttribute("id"));
    }
}
