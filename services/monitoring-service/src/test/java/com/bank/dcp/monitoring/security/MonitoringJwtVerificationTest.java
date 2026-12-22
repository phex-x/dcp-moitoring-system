package com.bank.dcp.monitoring.security;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import static org.assertj.core.api.Assertions.*;

class MonitoringJwtVerificationTest {
    private static KeyPair trusted;
    private static KeyPair foreign;
    private static JwtDecoder decoder;

    @BeforeAll
    static void keys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        trusted = generator.generateKeyPair();
        foreign = generator.generateKeyPair();
        String pem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(trusted.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
        decoder = new MonitoringSecurityConfiguration().jwtDecoder(
                new ByteArrayResource(pem.getBytes(StandardCharsets.US_ASCII)), "dcp-auth", "dcp-api");
    }

    @Test
    void verifiesRealRs256TokenAndMapsOnlyRoleClaims() throws Exception {
        var jwt = decoder.decode(token(trusted, "dcp-auth", "dcp-api", Instant.now().plusSeconds(900)));
        assertThat(jwt.getSubject()).isEqualTo("00000000-0000-0000-0000-000000000001");
        var authentication = new MonitoringSecurityConfiguration().jwtAuthenticationConverter().convert(jwt);
        // Security 7 adds the bearer authentication factor independently of role claims.
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_AUDITOR", "FACTOR_BEARER");
    }

    @Test
    void rejectsWrongIssuerAudienceExpiryAndSignature() throws Exception {
        for (String token : List.of(token(trusted, "other-issuer", "dcp-api", Instant.now().plusSeconds(900)),
                token(trusted, "dcp-auth", "other-audience", Instant.now().plusSeconds(900)),
                token(trusted, "dcp-auth", "dcp-api", Instant.now().minusSeconds(1)),
                token(trusted, "dcp-auth", "dcp-api", null),
                token(foreign, "dcp-auth", "dcp-api", Instant.now().plusSeconds(900)))) {
            assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
        }
        assertThatThrownBy(() -> decoder.decode("not-a-jwt")).isInstanceOf(JwtException.class);
    }

    private static String token(KeyPair pair, String issuer, String audience, Instant expiresAt) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).build(),
                new JWTClaimsSet.Builder().subject("00000000-0000-0000-0000-000000000001")
                        .issuer(issuer).audience(audience).issueTime(Date.from(Instant.now().minusSeconds(300)))
                        .expirationTime(expiresAt == null ? null : Date.from(expiresAt)).claim("roles", List.of("AUDITOR")).build());
        jwt.sign(new RSASSASigner((RSAPrivateKey) pair.getPrivate()));
        return jwt.serialize();
    }

    @Test
    void rejectsSignedTokenWithoutAudienceAsInvalidJwt() throws Exception {
        String raw = token(trusted, "dcp-auth", null, Instant.now().plusSeconds(900));
        assertThatThrownBy(() -> decoder.decode(raw)).isInstanceOf(JwtException.class);
    }
}
