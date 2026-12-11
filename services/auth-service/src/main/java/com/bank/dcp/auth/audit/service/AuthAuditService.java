package com.bank.dcp.auth.audit.service;

import com.bank.dcp.auth.audit.dto.AuditEventResponse;
import com.bank.dcp.auth.audit.entity.AuthAuditEventEntity;
import com.bank.dcp.auth.audit.repository.AuthAuditEventRepository;
import com.bank.dcp.auth.common.PageResponse;
import com.bank.dcp.auth.user.entity.UserEntity;
import com.bank.dcp.auth.user.repository.UserRepository;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthAuditService {
    private final AuthAuditEventRepository auditRepository;
    private final UserRepository userRepository;

    public AuthAuditService(AuthAuditEventRepository auditRepository, UserRepository userRepository) {
        this.auditRepository = auditRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public void record(String eventType, String outcome, UUID actorUserId, String username,
                       String ip, Map<String, Object> details) {
        persist(eventType, outcome, actorUserId, username, ip, details);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(String eventType, UUID actorUserId, String username,
                              String ip, Map<String, Object> details) {
        persist(eventType, "FAILURE", actorUserId, username, ip, details);
    }

    private void persist(String eventType, String outcome, UUID actorUserId, String username,
                         String ip, Map<String, Object> details) {
        UserEntity actor = null;
        if (actorUserId != null) {
            actor = userRepository.findById(actorUserId).orElse(null);
        }
        AuthAuditEventEntity event = AuthAuditEventEntity.create(actor, limit(username, 64),
                limit(eventType, 40), limit(outcome, 16), normalizeIp(ip),
                details == null || details.isEmpty() ? null : Map.copyOf(details));
        auditRepository.save(event);
    }

    @Transactional(readOnly = true)
    public PageResponse<AuditEventResponse> list(String eventType, UUID userId, Instant from, Instant to,
                                                  int page, int size, String sort) {
        Pageable pageable = pageable(page, size, sort);
        Specification<AuthAuditEventEntity> specification = (root, query, cb) -> {
            var predicates = cb.conjunction();
            if (eventType != null && !eventType.isBlank()) {
                predicates = cb.and(predicates, cb.equal(root.get("eventType"), eventType));
            }
            if (userId != null) {
                predicates = cb.and(predicates, cb.equal(root.get("actorUser").get("id"), userId));
            }
            if (from != null) {
                predicates = cb.and(predicates, cb.greaterThanOrEqualTo(root.get("occurredAt"), from));
            }
            if (to != null) {
                predicates = cb.and(predicates, cb.lessThan(root.get("occurredAt"), to));
            }
            return predicates;
        };
        Page<AuditEventResponse> result = auditRepository.findAll(specification, pageable).map(event ->
                new AuditEventResponse(event.getId(),
                        event.getActorUser() == null ? null : event.getActorUser().getId(),
                        event.getUsernameSnapshot(), event.getEventType(), event.getOutcome(), event.getIp(),
                        event.getOccurredAt(), event.getDetails()));
        return PageResponse.from(result);
    }

    private Pageable pageable(int page, int size, String sort) {
        if (page < 0 || size < 1 || size > 100) {
            throw new com.bank.dcp.auth.common.AuthException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR", "Invalid pagination parameters");
        }
        String[] parts = sort == null ? new String[] {"occurredAt", "desc"} : sort.split(",", -1);
        if (parts.length != 2 || !java.util.Set.of("occurredAt", "eventType", "outcome").contains(parts[0])) {
            throw new com.bank.dcp.auth.common.AuthException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR", "Unsupported audit sort field");
        }
        Sort.Direction direction;
        try {
            direction = Sort.Direction.fromString(parts[1]);
        } catch (IllegalArgumentException exception) {
            throw new com.bank.dcp.auth.common.AuthException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR", "Invalid audit sort direction");
        }
        return PageRequest.of(page, size, Sort.by(direction, parts[0]));
    }

    private String normalizeIp(String ip) {
        if (ip == null || ip.isBlank()) return null;
        String candidate = ip.trim().split("%", 2)[0];
        if (candidate.matches("(?:25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])(?:\\.(?:25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])){3}")) {
            return candidate;
        }
        if (candidate.contains(":") && candidate.matches("[0-9a-fA-F:]{2,45}")) {
            try {
                return java.net.InetAddress.getByName(candidate).getHostAddress();
            } catch (java.net.UnknownHostException ignored) {
                return null;
            }
        }
        return null;
    }

    private String limit(String value, int length) {
        if (value == null) return null;
        return value.length() > length ? value.substring(0, length) : value;
    }
}
