package com.bank.dcp.gateway.security;

import java.net.InetSocketAddress;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import static org.assertj.core.api.Assertions.*;

class UntrustedIdentityHeaderFilterTest {
    @Test
    void overwritesUntrustedIdentityAndIpButPreservesBearerAndCorrelation() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/auth/login")
                .remoteAddress(new InetSocketAddress("192.0.2.10", 12345))
                .header("X-User-Id", "attacker").header("x-user-roles", "ADMIN")
                .header("X-User-Custom", "spoof").header("X-Forwarded-For", "203.0.113.1")
                .header("X-Auth-Client-IP", "203.0.113.2").header("X-Request-Id", "forged")
                .header("X-Correlation-Id", "correlation-1").header("Authorization", "Bearer signed-token"));
        var captured = new AtomicReference<ServerWebExchange>();
        new UntrustedIdentityHeaderFilter().filter(exchange, filtered -> {
            captured.set(filtered);
            return Mono.empty();
        }).block();
        var headers = captured.get().getRequest().getHeaders();
        assertThat(headers.keySet()).noneMatch(name -> name.toLowerCase(java.util.Locale.ROOT).startsWith("x-user-"));
        assertThat(headers.getFirst("X-Forwarded-For")).isNull();
        assertThat(headers.getFirst("X-Auth-Client-IP")).isEqualTo("192.0.2.10");
        assertThat(headers.getFirst("Authorization")).isEqualTo("Bearer signed-token");
        assertThat(headers.getFirst("X-Correlation-Id")).isEqualTo("correlation-1");
        String requestId = headers.getFirst("X-Request-Id");
        assertThat(UUID.fromString(requestId)).isNotNull();
        assertThat(exchange.getResponse().getHeaders().getFirst("X-Request-Id")).isEqualTo(requestId);
    }

    @Test
    void missingTransportPeerNeverFallsBackToSpoofedIp() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/")
                .header("X-Forwarded-For", "203.0.113.1").header("X-Auth-Client-IP", "203.0.113.2"));
        new UntrustedIdentityHeaderFilter().filter(exchange, filtered -> {
            assertThat(filtered.getRequest().getHeaders().getFirst("X-Auth-Client-IP")).isNull();
            assertThat(filtered.getRequest().getHeaders().getFirst("X-Forwarded-For")).isNull();
            return Mono.empty();
        }).block();
    }
}
