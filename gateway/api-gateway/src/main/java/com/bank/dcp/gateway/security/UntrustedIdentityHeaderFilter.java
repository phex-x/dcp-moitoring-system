package com.bank.dcp.gateway.security;

import java.net.InetSocketAddress;
import java.util.Locale;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

import reactor.core.publisher.Mono;

@Component
public class UntrustedIdentityHeaderFilter implements GlobalFilter, Ordered {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String requestId = RequestCorrelationFilter.normalize(
                exchange.getRequest().getHeaders().getFirst(RequestCorrelationFilter.HEADER));
        String clientIp = resolveTcpPeerAddress(exchange);
        exchange.getResponse().getHeaders().set("X-Request-Id", requestId);
        ServerWebExchange sanitizedExchange = exchange.mutate()
                .request(exchange.getRequest().mutate()
                        .headers(headers -> {
                            removeIdentityHeaders(headers);
                            headers.remove("X-Forwarded-For");
                            headers.remove("X-Auth-Client-IP");
                            if (clientIp != null) {
                                headers.set("X-Auth-Client-IP", clientIp);
                            }
                            headers.set("X-Request-Id", requestId);
                        })
                        .build())
                .build();
        return chain.filter(sanitizedExchange);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    private void removeIdentityHeaders(HttpHeaders headers) {
        headers.headerNames().stream()
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith("x-user-"))
                .toList().forEach(headers::remove);
    }

    private String resolveTcpPeerAddress(ServerWebExchange exchange) {
        InetSocketAddress remoteAddress = exchange.getRequest().getRemoteAddress();
        if (remoteAddress == null || remoteAddress.getAddress() == null) {
            return null;
        }
        return remoteAddress.getAddress().getHostAddress();
    }
}
