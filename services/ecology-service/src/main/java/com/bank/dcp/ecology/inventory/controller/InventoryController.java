package com.bank.dcp.ecology.inventory.controller;

import com.bank.dcp.ecology.common.EcologyCommandContext;
import com.bank.dcp.ecology.common.PageResponse;
import com.bank.dcp.ecology.inventory.InventoryService;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/ecology")
public class InventoryController {
    private final InventoryService service;
    public InventoryController(InventoryService service) { this.service = service; }
    @PostMapping("/sources/{id}/inventory")
    public ResponseEntity<JsonNode> run(@PathVariable UUID id,
            @RequestHeader(name="Idempotency-Key", required=false) String key,
            @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        var context = EcologyCommandContext.from(jwt, request);
        var result = service.run(id, key, context.actorUserId(), context.ip(), context.traceId());
        return ResponseEntity.status(result.path("replayed").asBoolean() ? 200 : 201).body(result);
    }
    @GetMapping("/inventory/jobs")
    public PageResponse<JsonNode> jobs(@RequestParam(required=false) UUID sourceId,
            @RequestParam(required=false) String status, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size) { return service.jobs(sourceId, status, page, size); }
    @GetMapping("/inventory/jobs/{id}")
    public JsonNode job(@PathVariable UUID id) { return service.job(id); }
}
