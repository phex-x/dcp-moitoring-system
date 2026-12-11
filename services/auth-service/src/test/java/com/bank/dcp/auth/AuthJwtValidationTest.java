package com.bank.dcp.auth;

import com.bank.dcp.auth.security.AuthJwtProperties;
import com.bank.dcp.auth.security.AuthSecurityConfiguration;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import static org.assertj.core.api.Assertions.*;

class AuthJwtValidationTest {
    @Test
    void signedExpiredTokenIsRejectedAtExpiryWithoutExtraClockSkew() throws Exception {
        var key = new RSAKeyGenerator(2048).generate();
        var configuration = new AuthSecurityConfiguration();
        var encoder = configuration.jwtEncoder(key);
        var decoder = configuration.jwtDecoder(key, new AuthJwtProperties());
        var now = Instant.now();
        var header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        var claims = JwtClaimsSet.builder().issuer("dcp-auth").audience(List.of("dcp-api"))
                .subject(UUID.randomUUID().toString()).issuedAt(now.minusSeconds(901))
                .expiresAt(now.minusSeconds(1)).build();
        String raw = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        assertThatThrownBy(() -> decoder.decode(raw)).isInstanceOf(JwtValidationException.class);
    }
}
