package com.bank.dcp.ecology.events.controller;

import com.bank.dcp.ecology.events.MeasurementReadModelService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/ecology/monitoring/server-latest")
public class MonitoringReadModelController {
    private final MeasurementReadModelService service;
    public MonitoringReadModelController(MeasurementReadModelService service) { this.service = service; }
    @GetMapping("/{serverId}")
    public JsonNode latest(@PathVariable UUID serverId) { return service.latest(serverId); }
}
