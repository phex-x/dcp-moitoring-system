package com.bank.dcp.auth.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "auth.rate-limit")
public class AuthRateLimitProperties {
    private Duration window = Duration.ofMinutes(1);
    private long loginLimit = 5;
    private long registerLimit = 20;
    private long refreshLimit = 10;
    private long sensitiveLimit = 60;

    public Duration getWindow() { return window; }
    public void setWindow(Duration window) { this.window = window; }
    public long getLoginLimit() { return loginLimit; }
    public void setLoginLimit(long loginLimit) { this.loginLimit = loginLimit; }
    public long getRegisterLimit() { return registerLimit; }
    public void setRegisterLimit(long registerLimit) { this.registerLimit = registerLimit; }
    public long getRefreshLimit() { return refreshLimit; }
    public void setRefreshLimit(long refreshLimit) { this.refreshLimit = refreshLimit; }
    public long getSensitiveLimit() { return sensitiveLimit; }
    public void setSensitiveLimit(long sensitiveLimit) { this.sensitiveLimit = sensitiveLimit; }
}
