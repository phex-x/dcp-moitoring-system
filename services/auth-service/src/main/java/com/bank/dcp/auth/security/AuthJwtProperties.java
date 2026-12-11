package com.bank.dcp.auth.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@org.springframework.validation.annotation.Validated
@ConfigurationProperties(prefix = "auth.jwt")
public class AuthJwtProperties {
    @jakarta.validation.constraints.NotBlank
    private String issuer = "dcp-auth";
    @jakarta.validation.constraints.NotBlank
    private String audience = "dcp-api";
    private Duration accessTtl = Duration.ofMinutes(15);
    private Duration refreshTtl = Duration.ofDays(7);
    @jakarta.validation.constraints.NotBlank
    private String privateKey;
    @jakarta.validation.constraints.NotBlank
    private String publicKey;

    public String getIssuer() { return issuer; }
    public void setIssuer(String issuer) { this.issuer = issuer; }
    public String getAudience() { return audience; }
    public void setAudience(String audience) { this.audience = audience; }
    public Duration getAccessTtl() { return accessTtl; }
    public void setAccessTtl(Duration accessTtl) { this.accessTtl = accessTtl; }
    public Duration getRefreshTtl() { return refreshTtl; }
    public void setRefreshTtl(Duration refreshTtl) { this.refreshTtl = refreshTtl; }
    public String getPrivateKey() { return privateKey; }
    public void setPrivateKey(String privateKey) { this.privateKey = privateKey; }
    public String getPublicKey() { return publicKey; }
    public void setPublicKey(String publicKey) { this.publicKey = publicKey; }
    @jakarta.validation.constraints.AssertTrue(message = "Access TTL must be positive and no longer than 15 minutes")
    public boolean isAccessTtlValid() {
        return accessTtl != null && !accessTtl.isNegative() && !accessTtl.isZero()
                && accessTtl.compareTo(Duration.ofMinutes(15)) <= 0;
    }

    @jakarta.validation.constraints.AssertTrue(message = "Refresh TTL must be positive")
    public boolean isRefreshTtlValid() {
        return refreshTtl != null && !refreshTtl.isNegative() && !refreshTtl.isZero();
    }
}
