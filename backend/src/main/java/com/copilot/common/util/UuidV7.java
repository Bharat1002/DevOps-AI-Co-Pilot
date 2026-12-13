package com.copilot.common.util;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;

/**
 * Generates RFC 9562 Version 7 time-ordered UUIDs matching PostgreSQL 18's native uuidv7().
 */
public final class UuidV7 {

    private static final SecureRandom RANDOM = new SecureRandom();

    private UuidV7() {}

    public static UUID generate() {
        long timestampMs = Instant.now().toEpochMilli();
        byte[] rand = new byte[10];
        RANDOM.nextBytes(rand);

        long msb = (timestampMs & 0xFFFF_FFFF_FFFFL) << 16;
        msb |= 0x7000L; // version 7
        msb |= ((rand[0] & 0x0FL) << 8) | (rand[1] & 0xFFL);

        long lsb = ((rand[2] & 0x3FL) | 0x80L) << 56; // RFC 4122 / 9562 variant 10xx
        for (int i = 3; i < 10; i++) {
            lsb |= (rand[i] & 0xFFL) << ((9 - i) * 8);
        }

        return new UUID(msb, lsb);
    }
}
