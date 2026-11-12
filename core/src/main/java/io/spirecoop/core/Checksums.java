package io.spirecoop.core;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Stable state digests; these detect divergence, not malicious peers. */
public final class Checksums {
    private Checksums() { }

    public static String sha256(byte[] bytes) {
        if (bytes == null) { throw new IllegalArgumentException("Canonical bytes cannot be null"); }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            char[] result = new char[digest.length * 2];
            char[] hex = "0123456789abcdef".toCharArray();
            for (int i = 0; i < digest.length; i++) {
                int value = digest[i] & 0xff;
                result[2 * i] = hex[value >>> 4];
                result[2 * i + 1] = hex[value & 15];
            }
            return new String(result);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Java runtime has no SHA-256", impossible);
        }
    }

    public static String sha256(CanonicalState state) {
        if (state == null) { throw new IllegalArgumentException("state cannot be null"); }
        return sha256(state.canonicalBytes());
    }
}
