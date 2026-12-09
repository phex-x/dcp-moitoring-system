package com.bank.dcp.auth.security;

import com.bank.dcp.auth.user.entity.UserEntity;
import com.bank.dcp.auth.user.service.AuthUserMapper;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.stereotype.Service;

@Service
public class AuthTokenService {
    private final JwtEncoder jwtEncoder;
    private final AuthJwtProperties properties;
    private final AuthUserMapper userMapper;

    public AuthTokenService(JwtEncoder jwtEncoder, AuthJwtProperties properties, AuthUserMapper userMapper) {
        this.jwtEncoder = jwtEncoder;
        this.properties = properties;
        this.userMapper = userMapper;
    }

    public String issueAccessToken(UserEntity user) {
        Instant issuedAt = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.getIssuer())
                .audience(java.util.List.of(properties.getAudience()))
                .subject(user.getId().toString())
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plus(properties.getAccessTtl()))
                .id(UUID.randomUUID().toString())
                .claim("preferred_username", user.getUsername())
                .claim("roles", userMapper.roleCodes(user))
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    public long accessExpiresInSeconds() {
        return properties.getAccessTtl().toSeconds();
    }
}
