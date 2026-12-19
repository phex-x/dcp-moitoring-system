package com.bank.dcp.ecology.scoring.controller;
import com.bank.dcp.ecology.scoring.ScoringService;
import com.bank.dcp.ecology.scoring.ScoringModels.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.bank.dcp.ecology.common.PageResponse;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/ecology")
public class ScoringController {
 private final ScoringService service;
 public ScoringController(ScoringService service) { this.service=service; }
 @PostMapping("/recalculate") @ResponseStatus(HttpStatus.CREATED)
 public JsonNode recalculate(@RequestBody RecalculateRequest request) { return service.recalculate(request); }
 @GetMapping("/metrics/current")
 public JsonNode metricsCurrent(@RequestParam(required=false) UUID sourceId) { return service.current(sourceId,"metrics"); }
 @GetMapping("/metrics/history")
 public PageResponse<JsonNode> metricsHistory(@RequestParam(required=false) UUID sourceId,@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) { return service.history(sourceId,"metrics",page,size); }
 @GetMapping("/index/current")
 public JsonNode indexCurrent(@RequestParam(required=false) UUID sourceId) { return service.current(sourceId,"index"); }
 @GetMapping("/index/history")
 public PageResponse<JsonNode> indexHistory(@RequestParam(required=false) UUID sourceId,@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) { return service.history(sourceId,"index",page,size); }
 @GetMapping("/storage-cost-profiles")
 public PageResponse<JsonNode> costProfiles(@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) { return service.costProfiles(page,size); }
 @PostMapping("/storage-cost-profiles") @ResponseStatus(HttpStatus.CREATED)
 public JsonNode createCostProfile(@RequestBody CostProfileRequest request) { return service.createCostProfile(request); }
 @GetMapping("/energy-factors")
 public PageResponse<JsonNode> energyFactors(@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) { return service.energyFactors(page,size); }
 @PostMapping("/energy-factors") @ResponseStatus(HttpStatus.CREATED)
 public JsonNode createEnergyFactor(@RequestBody EnergyFactorRequest request) { return service.createEnergyFactor(request); }
 @GetMapping("/recommendations")
 public PageResponse<JsonNode> recommendations(@RequestParam UUID snapshotId,@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) { return service.recommendations(snapshotId,page,size); }
 @PostMapping("/recommendations/{id}/apply")
 public JsonNode apply(@PathVariable UUID id) { return service.apply(id); }
 @GetMapping("/reports/ecology")
 public JsonNode report(@RequestParam UUID snapshotId) { return service.report(snapshotId); }
}
