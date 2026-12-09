package com.bank.dcp.auth.security;

import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import org.springframework.stereotype.Component;

@Component
public class AuthJwtKeyLoader {
    public RSAPrivateKey privateKey(String pem) {
        try {
            byte[] encoded = decodePem(pem, "PRIVATE KEY");
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(encoded));
            if (!(key instanceof RSAPrivateKey rsaKey)) {
                throw new IllegalStateException("JWT private key must use RSA");
            }
            return rsaKey;
        } catch (Exception exception) {
            throw new IllegalStateException("AUTH_JWT_PRIVATE_KEY must contain a valid PKCS#8 RSA private key", exception);
        }
    }

    public RSAPublicKey publicKey(String pem) {
        try {
            byte[] encoded = decodePem(pem, "PUBLIC KEY");
            PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(encoded));
            if (!(key instanceof RSAPublicKey rsaKey)) {
                throw new IllegalStateException("JWT public key must use RSA");
            }
            return rsaKey;
        } catch (Exception exception) {
            throw new IllegalStateException("AUTH_JWT_PUBLIC_KEY must contain a valid X.509 RSA public key", exception);
        }
    }

    private byte[] decodePem(String pem, String label) {
        if (pem == null || pem.isBlank()) {
            throw new IllegalStateException("JWT key material is required");
        }
        String normalized = readKeySource(pem).replace("\\n", "\n").trim();
        String body = normalized
                .replace("-----BEGIN " + label + "-----", "")
                .replace("-----END " + label + "-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(body);
    }

    private String readKeySource(String source) {
        if (source.startsWith("-----BEGIN ")) return source;
        try {
            Path path = source.startsWith("file:")
                    ? Path.of(java.net.URI.create(source))
                    : Path.of(source);
            if (Files.isRegularFile(path)) return Files.readString(path);
        } catch (RuntimeException | java.io.IOException exception) {
            // Treat a non-path value as inline PEM; decoding will return a safe configuration error.
        }
        return source;
    }
}
