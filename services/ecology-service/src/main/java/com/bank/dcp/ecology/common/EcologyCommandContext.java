package com.bank.dcp.ecology.common;

import com.bank.dcp.ecology.common.exception.InvalidRequestException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

/** Контекст команды определяется проверенным JWT и транспортом. */
public record EcologyCommandContext(UUID actorUserId, String ip, String traceId) {
    public static EcologyCommandContext from(Jwt jwt, HttpServletRequest request) {
        UUID actor;
        try { actor = UUID.fromString(jwt.getSubject()); }
        catch (RuntimeException exception) { throw new InvalidRequestException("Некорректный идентификатор пользователя"); }
        String trace = request.getHeader("X-Request-Id");
        if (trace == null || !trace.matches("[A-Za-z0-9._:-]{1,128}")) trace = UUID.randomUUID().toString();
        request.setAttribute("dcp.requestId", trace);
        return new EcologyCommandContext(actor, request.getRemoteAddr(), trace);
    }
}
