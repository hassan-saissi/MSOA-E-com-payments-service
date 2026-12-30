package com.msoa.payments.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Reads the RSA public key (PEM, "BEGIN PUBLIC KEY") given by Auth, for example the file mounted
 * from the ConfigMap jwt-public-key (team decision 10).
 *
 * A verifying service must never hold the private key: a file that contains one is refused.
 */
public final class PublicKeyLoader {

    private static final String BEGIN = "-----BEGIN PUBLIC KEY-----";
    private static final String END = "-----END PUBLIC KEY-----";
    private static final int MIN_KEY_BITS = 2048;

    private PublicKeyLoader() {
    }

    public static RSAPublicKey load(Path file) throws IOException, GeneralSecurityException {
        return parse(Files.readString(file, StandardCharsets.UTF_8));
    }

    public static RSAPublicKey parse(String pem) throws GeneralSecurityException {
        if (pem.contains("PRIVATE KEY")) {
            throw new GeneralSecurityException(
                    "A private key was given: a verifying service must only receive the public key");
        }
        if (!pem.contains(BEGIN)) {
            throw new GeneralSecurityException("Not a PEM public key (expected '" + BEGIN + "')");
        }
        String base64 = pem.replace(BEGIN, "").replace(END, "").replaceAll("\\s", "");

        PublicKey key;
        try {
            byte[] der = Base64.getDecoder().decode(base64);
            key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("The public key is not valid base64", e);
        }

        RSAPublicKey rsa = (RSAPublicKey) key;
        if (rsa.getModulus().bitLength() < MIN_KEY_BITS) {
            throw new GeneralSecurityException("RSA key too small (minimum " + MIN_KEY_BITS + " bits)");
        }
        return rsa;
    }
}
