package com.bank.dcp.gateway.security;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestCorrelationFilter implements WebFilter {
    static final String HEADER = "X-Request-Id";
    static final String ATTRIBUTE = RequestCorrelationFilter.class.getName() + ".traceId";
    private static final Logger log = LoggerFactory.getLogger(RequestCorrelationFilter.class);

    static String normalize(String requestId) {
        return requestId != null && requestId.matches("[A-Za-z0-9._:-]{1,128}")
                ? requestId : UUID.randomUUID().toString();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String requestId = normalize(exchange.getRequest().getHeaders().getFirst(HEADER));
        exchange.getAttributes().put(ATTRIBUTE, requestId);
        ServerWebExchange correlated = exchange.mutate().request(request ->
                request.headers(headers -> headers.set(HEADER, requestId))).build();
        exchange.getResponse().getHeaders().set(HEADER, requestId);
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(HEADER, requestId);
            return Mono.empty();
        });
        long started = System.nanoTime();
        return chain.filter(correlated).doFinally(signal -> log.info(
                "request traceId={} method={} status={} durationMs={} signal={}", requestId,
                exchange.getRequest().getMethod(), exchange.getResponse().getStatusCode(),
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), signal))
                .contextWrite(context -> context.put("traceId", requestId));
    }
}
