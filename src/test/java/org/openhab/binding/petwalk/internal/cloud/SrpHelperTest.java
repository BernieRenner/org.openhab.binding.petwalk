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
package org.openhab.binding.petwalk.internal.cloud;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.petwalk.internal.PetwalkException;

/**
 * Tests for {@link SrpHelper}.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
class SrpHelperTest {

    private static final String POOL_ID = "eu-west-1_NaHCncUdX";

    @Test
    void groupParametersAreValid() {
        assertEquals(3072, SrpHelper.N.bitLength());
        assertTrue(SrpHelper.N.isProbablePrime(64));
        assertTrue(SrpHelper.N.subtract(BigInteger.ONE).shiftRight(1).isProbablePrime(64), "N must be a safe prime");
    }

    @Test
    void hkdfMatchesRfc5869TestCase1() {
        HexFormat hex = HexFormat.of();
        byte[] okm = SrpHelper.hkdf(hex.parseHex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"),
                hex.parseHex("000102030405060708090a0b0c"), hex.parseHex("f0f1f2f3f4f5f6f7f8f9"), 42);
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
                hex.formatHex(okm));
    }

    @Test
    void timestampHasCognitoFormat() {
        assertEquals("Sun Nov 8 07:05:09 UTC 2026", SrpHelper.timestamp(Instant.parse("2026-11-08T07:05:09Z")));
    }

    @Test
    void poolNameIsPartAfterRegion() {
        assertEquals("NaHCncUdX", new SrpHelper(POOL_ID).getPoolName());
    }

    /**
     * Simulates the Cognito server side of SRP-6a and checks that client and server derive the same key.
     */
    @Test
    void clientAndSimulatedServerDeriveSameKey() throws PetwalkException {
        SecureRandom random = new SecureRandom();
        String userId = "c0ffee00-1234-5678-9abc-def012345678";
        String password = "S3cret-Pässword!";
        BigInteger salt = new BigInteger(128, random);

        SrpHelper client = new SrpHelper(POOL_ID);

        // server: verifier and ephemeral key
        BigInteger x = SrpHelper.computeX("NaHCncUdX", userId, password, salt);
        BigInteger v = SrpHelper.G.modPow(x, SrpHelper.N);
        BigInteger b = new BigInteger(1024, random).mod(SrpHelper.N);
        BigInteger largeB = SrpHelper.K.multiply(v).add(SrpHelper.G.modPow(b, SrpHelper.N)).mod(SrpHelper.N);

        byte[] clientKey = client.getPasswordAuthenticationKey(userId, password, largeB, salt);

        BigInteger u = SrpHelper.computeU(client.getA(), largeB);
        BigInteger serverS = client.getA().multiply(v.modPow(u, SrpHelper.N)).modPow(b, SrpHelper.N);
        byte[] serverKey = SrpHelper.hkdf(serverS.toByteArray(), u.toByteArray(),
                "Caldera Derived Key".getBytes(StandardCharsets.UTF_8), 16);

        assertArrayEquals(serverKey, clientKey);

        // a wrong password must lead to a different key
        byte[] wrongKey = client.getPasswordAuthenticationKey(userId, "wrong", largeB, salt);
        assertFalse(java.util.Arrays.equals(serverKey, wrongKey));
    }

    /**
     * Fixed vector computed with the independent Python implementation in tools/petwalk_probe.py
     * (amazon-cognito-identity-js style hex padding). Salt has the high bit set to cover sign padding.
     */
    @Test
    void matchesPythonReferenceVector() throws PetwalkException {
        SrpHelper helper = new SrpHelper(POOL_ID, new BigInteger("1234567890ABCDEF1234567890ABCDEF", 16));
        BigInteger largeB = SrpHelper.G.modPow(BigInteger.valueOf(0xDEADBEEFL), SrpHelper.N)
                .add(BigInteger.valueOf(77));
        BigInteger salt = new BigInteger("8F3A5C7E9B1D2F4A6C8E0B2D4F6A8C0E", 16);
        byte[] key = helper.getPasswordAuthenticationKey("c0ffee00-1234", "S3cret-Pässword!", largeB, salt);
        assertEquals("4367d73be0135381256e0ad571b3545f", HexFormat.of().formatHex(key));
    }

    @Test
    void signatureIsBase64HmacOfFixedInput() throws PetwalkException {
        SrpHelper helper = new SrpHelper(POOL_ID, BigInteger.valueOf(12345));
        String signature = helper.signature(new byte[16], "user", Base64.getEncoder().encodeToString(new byte[] { 1, 2 }),
                "Sun Nov 8 07:05:09 UTC 2026");
        assertEquals(32, Base64.getDecoder().decode(signature).length);
        assertEquals(signature, helper.signature(new byte[16], "user",
                Base64.getEncoder().encodeToString(new byte[] { 1, 2 }), "Sun Nov 8 07:05:09 UTC 2026"));
    }

    @Test
    void rejectsInvalidServerValue() {
        SrpHelper helper = new SrpHelper(POOL_ID);
        assertThrows(PetwalkException.class,
                () -> helper.getPasswordAuthenticationKey("user", "pw", SrpHelper.N, BigInteger.ONE));
    }
}
