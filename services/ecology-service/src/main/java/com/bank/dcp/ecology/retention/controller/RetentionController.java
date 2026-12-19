package com.bank.dcp.ecology.retention.controller;

import com.bank.dcp.ecology.common.EcologyCommandContext;
import com.bank.dcp.ecology.common.PageResponse;
import com.bank.dcp.ecology.retention.RetentionModels.*;
import com.bank.dcp.ecology.retention.RetentionService;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/ecology")
public class RetentionController {
    private final RetentionService service;
    public RetentionController(RetentionService service) { this.service = service; }
    @GetMapping("/retention-policies")
    public PageResponse<JsonNode> policies(@RequestParam(required=false) UUID sourceId,
            @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) {
        return service.policies(sourceId, page, size);
    }
    @PostMapping("/retention-policies") @ResponseStatus(HttpStatus.CREATED)
    public JsonNode create(@RequestBody PolicyRequest body, @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        var c = EcologyCommandContext.from(jwt, request);
        return service.createPolicy(body, c.actorUserId(), c.ip(), c.traceId());
    }
    @PatchMapping("/retention-policies/{id}")
    public JsonNode patch(@PathVariable UUID id, @RequestBody PolicyPatchRequest body,
            @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        var c = EcologyCommandContext.from(jwt, request);
        return service.patchPolicy(id, body, c.actorUserId(), c.ip(), c.traceId());
    }
    @PostMapping("/retention/evaluate")
    public JsonNode evaluate(@RequestBody EvaluationRequest body, @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        var c = EcologyCommandContext.from(jwt, request);
        return service.evaluate(body, c.actorUserId(), c.ip(), c.traceId());
    }
    @GetMapping("/retention/actions")
    public PageResponse<JsonNode> actions(@RequestParam(required=false) UUID sourceId,
            @RequestParam(required=false) UUID policyId, @RequestParam(required=false) String status,
            @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) {
        return service.actions(sourceId, policyId, status, page, size);
    }
    @PostMapping("/retention/actions/{id}/approve")
    public JsonNode approve(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        var c = EcologyCommandContext.from(jwt, request);
        return service.approve(id, c.actorUserId(), c.ip(), c.traceId());
    }
    @PostMapping("/retention/actions/{id}/execute")
    public JsonNode execute(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        var c = EcologyCommandContext.from(jwt, request);
        return service.execute(id, c.actorUserId(), c.ip(), c.traceId());
    }
}
