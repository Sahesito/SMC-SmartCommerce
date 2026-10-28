package com.smartcommerce.identity.security;

import org.springframework.core.io.Resource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

public final class RsaKeys {

    private RsaKeys() {
    }

    public static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("RSA no disponible", e);
        }
    }

    public static KeyPair load(Resource privateKey, Resource publicKey) {
        try {
            KeyFactory factory = KeyFactory.getInstance("RSA");
            PrivateKey priv = factory.generatePrivate(
                    new PKCS8EncodedKeySpec(readPem(privateKey, "PRIVATE KEY")));
            PublicKey pub = factory.generatePublic(
                    new X509EncodedKeySpec(readPem(publicKey, "PUBLIC KEY")));
            return new KeyPair(pub, priv);
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException("No se pudieron leer las claves RSA", e);
        }
    }

    private static byte[] readPem(Resource resource, String label) throws IOException {
        String pem = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .replace("-----BEGIN " + label + "-----", "")
                .replace("-----END " + label + "-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(pem);
    }
}