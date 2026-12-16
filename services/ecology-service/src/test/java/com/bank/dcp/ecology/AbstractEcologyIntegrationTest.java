package com.bank.dcp.ecology;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;

/** Общая настоящая БД и RSA-пара на JVM; контейнер очищает Testcontainers/Ryuk. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
public abstract class AbstractEcologyIntegrationTest {
    public static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:17-alpine")
            .withDatabaseName("ecology_test");
    protected static final KeyPair KEY_PAIR = keyPair();
    private static final Path PUBLIC_KEY = publicKey();
    static { DATABASE.start(); }

    @Autowired protected MockMvc mvc;
    @Autowired protected ObjectMapper json;

    @DynamicPropertySource
    public static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("auth.jwt.public-key-location", () -> PUBLIC_KEY.toUri().toString());
    }

    public static String token(String... roles) {
        return signedToken("dcp-auth", List.of("dcp-api"), Instant.now().plusSeconds(300), KEY_PAIR.getPrivate(), roles);
    }

    protected static String signedToken(String issuer, List<String> audience, Instant expires,
                                        PrivateKey key, String... roles) {
        try {
            var claims = new JWTClaimsSet.Builder().subject(UUID.randomUUID().toString()).issuer(issuer)
                    .audience(audience).issueTime(new Date()).claim("roles", List.of(roles));
            if (expires != null) claims.expirationTime(Date.from(expires));
            var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (Exception exception) { throw new IllegalStateException(exception); }
    }

    protected static KeyPair keyPair() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception exception) { throw new IllegalStateException(exception); }
    }

    private static Path publicKey() {
        try {
            Path path = Files.createTempFile("ecology-jwt-public-", ".pem");
            Files.writeString(path, "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(KEY_PAIR.getPublic().getEncoded())
                    + "\n-----END PUBLIC KEY-----\n");
            path.toFile().deleteOnExit();
            return path;
        } catch (Exception exception) { throw new IllegalStateException(exception); }
    }
}
