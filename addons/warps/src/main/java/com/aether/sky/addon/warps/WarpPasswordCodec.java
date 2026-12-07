package com.aether.sky.addon.warps;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

final class WarpPasswordCodec {
    private static final SecureRandom RANDOM = new SecureRandom();

    private WarpPasswordCodec() {}

    static String encode(String value) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return "v1:" + Base64.getEncoder().encodeToString(salt) + ":"
                + Base64.getEncoder().encodeToString(derive(normalize(value), salt));
    }

    static boolean matches(String value, String encoded) {
        try {
            String[] parts = encoded.split(":", -1);
            if (parts.length != 3 || !parts[0].equals("v1")) return false;
            byte[] salt = Base64.getDecoder().decode(parts[1]);
            byte[] hash = Base64.getDecoder().decode(parts[2]);
            return salt.length == 16 && hash.length == 32
                    && MessageDigest.isEqual(hash, derive(normalize(value), salt));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static String normalize(String value) {
        String password = value.strip();
        if (password.isEmpty() || password.length() > 32
                || password.codePoints().anyMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))) {
            throw new IllegalArgumentException("password-invalid");
        }
        return password;
    }

    private static byte[] derive(String password, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 10_000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("PBKDF2 unavailable", ex);
        } finally {
            spec.clearPassword();
        }
    }
}
