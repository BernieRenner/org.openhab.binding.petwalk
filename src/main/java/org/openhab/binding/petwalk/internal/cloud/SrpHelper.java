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

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.petwalk.internal.PetwalkException;

/**
 * Client side of the AWS Cognito Secure Remote Password (SRP-6a) protocol as used by the USER_SRP_AUTH flow.
 * Implemented after the public AWS SDK / amazon-cognito-identity-js reference implementations.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
final class SrpHelper {

    /** RFC 3526 / RFC 5054 3072-bit group used by Cognito. */
    static final BigInteger N = new BigInteger("FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74"
            + "020BBEA63B139B22514A08798E3404DDEF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9"
            + "A637ED6B0BFF5CB6F406B7EDEE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A"
            + "69163FA8FD24CF5F83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E46"
            + "2E36CE3BE39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA0510"
            + "15728E5A8AAAC42DAD33170D04507A33A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7DB3970F85A6E1E4C7ABF5AE8C"
            + "DB0933D71E8C94E04A25619DCEE3D2261AD2EE6BF12FFA06D98A0864D87602733EC86A64521F2B18177B200CBBE117577A615D6C"
            + "770988C0BAD946E208E24FA074E5AB3143DB5BFCE0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF", 16);
    static final BigInteger G = BigInteger.valueOf(2);
    static final BigInteger K = new BigInteger(1, sha256(N.toByteArray(), G.toByteArray()));

    private static final String DERIVED_KEY_INFO = "Caldera Derived Key";
    private static final int DERIVED_KEY_SIZE = 16;
    private static final int EPHEMERAL_KEY_BITS = 1024;
    private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter
            .ofPattern("EEE MMM d HH:mm:ss 'UTC' yyyy", Locale.US).withZone(ZoneOffset.UTC);

    private final String poolName;
    private final BigInteger smallA;
    private final BigInteger largeA;

    SrpHelper(String userPoolId) {
        this(userPoolId, randomA(new SecureRandom()));
    }

    /**
     * Constructor with a fixed private ephemeral value, for tests only.
     */
    SrpHelper(String userPoolId, BigInteger smallA) {
        this.poolName = userPoolId.substring(userPoolId.indexOf('_') + 1);
        this.smallA = smallA;
        this.largeA = G.modPow(smallA, N);
    }

    private static BigInteger randomA(SecureRandom random) {
        BigInteger a;
        do {
            a = new BigInteger(EPHEMERAL_KEY_BITS, random).mod(N);
        } while (a.signum() == 0 || G.modPow(a, N).signum() == 0);
        return a;
    }

    /**
     * @return public ephemeral value A, to be sent as SRP_A (hex)
     */
    BigInteger getA() {
        return largeA;
    }

    String getPoolName() {
        return poolName;
    }

    /**
     * Computes the 16 byte password authentication key from the server challenge.
     *
     * @param userIdForSrp USER_ID_FOR_SRP challenge parameter
     * @param password the user's password
     * @param largeB SRP_B challenge parameter
     * @param salt SALT challenge parameter
     */
    byte[] getPasswordAuthenticationKey(String userIdForSrp, String password, BigInteger largeB, BigInteger salt)
            throws PetwalkException {
        if (largeB.mod(N).signum() == 0) {
            throw new PetwalkException("Invalid SRP_B received from server");
        }
        BigInteger u = computeU(largeA, largeB);
        if (u.signum() == 0) {
            throw new PetwalkException("Invalid SRP scrambling parameter");
        }
        BigInteger x = computeX(poolName, userIdForSrp, password, salt);
        BigInteger s = largeB.subtract(K.multiply(G.modPow(x, N))).modPow(smallA.add(u.multiply(x)), N).mod(N);
        return hkdf(s.toByteArray(), u.toByteArray(), DERIVED_KEY_INFO.getBytes(StandardCharsets.UTF_8),
                DERIVED_KEY_SIZE);
    }

    /**
     * Computes PASSWORD_CLAIM_SIGNATURE.
     */
    String signature(byte[] key, String userIdForSrp, String secretBlock, String timestamp) throws PetwalkException {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update(poolName.getBytes(StandardCharsets.UTF_8));
            mac.update(userIdForSrp.getBytes(StandardCharsets.UTF_8));
            mac.update(Base64.getDecoder().decode(secretBlock));
            return Base64.getEncoder().encodeToString(mac.doFinal(timestamp.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new PetwalkException("Cannot compute SRP signature: " + e.getMessage(), e);
        }
    }

    static String timestamp(Instant instant) {
        return TIMESTAMP_FORMAT.format(instant);
    }

    static BigInteger computeU(BigInteger largeA, BigInteger largeB) {
        return new BigInteger(1, sha256(largeA.toByteArray(), largeB.toByteArray()));
    }

    static BigInteger computeX(String poolName, String userIdForSrp, String password, BigInteger salt) {
        byte[] userIdHash = sha256((poolName + userIdForSrp + ":" + password).getBytes(StandardCharsets.UTF_8));
        return new BigInteger(1, sha256(salt.toByteArray(), userIdHash));
    }

    /**
     * HKDF (RFC 5869) with HMAC-SHA256.
     */
    static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int length) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(salt.length == 0 ? new byte[32] : salt, "HmacSHA256"));
            byte[] prk = mac.doFinal(ikm);
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            byte[] result = new byte[length];
            byte[] block = new byte[0];
            int position = 0;
            for (int i = 1; position < length; i++) {
                mac.update(block);
                mac.update(info);
                mac.update((byte) i);
                block = mac.doFinal();
                int count = Math.min(block.length, length - position);
                System.arraycopy(block, 0, result, position, count);
                position += count;
            }
            return result;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 not available", e);
        }
    }

    static byte[] sha256(byte[]... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (byte[] part : parts) {
                digest.update(part);
            }
            return digest.digest();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
