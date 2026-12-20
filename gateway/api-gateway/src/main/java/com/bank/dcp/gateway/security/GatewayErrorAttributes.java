package com.bank.dcp.gateway.security;

import java.util.Map;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.web.reactive.error.DefaultErrorAttributes;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.ServerRequest;

@Component
public class GatewayErrorAttributes extends DefaultErrorAttributes {
    @Override
    public Map<String, Object> getErrorAttributes(ServerRequest request, ErrorAttributeOptions options) {
        Map<String, Object> attributes = super.getErrorAttributes(request, options);
        String traceId = request.attribute(RequestCorrelationFilter.ATTRIBUTE)
                .filter(String.class::isInstance).map(String.class::cast)
                .orElseGet(() -> RequestCorrelationFilter.normalize(
                        request.headers().firstHeader(RequestCorrelationFilter.HEADER)));
        attributes.put("traceId", traceId);
        return attributes;
    }
}
