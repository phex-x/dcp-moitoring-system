package com.bank.dcp.ecology.analytics.controller;
import com.bank.dcp.ecology.analytics.AnalysisService;
import com.bank.dcp.ecology.analytics.AnalysisModels.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.bank.dcp.ecology.common.PageResponse;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/ecology")
public class AnalysisController {
 private final AnalysisService service;
 public AnalysisController(AnalysisService service) { this.service=service; }
 @PostMapping({"/analysis/run","/analysis/duplicates/run","/analysis/dark-data/run","/quality/check"})
 @ResponseStatus(HttpStatus.CREATED)
 public JsonNode run(@RequestBody AnalysisRequest request) { return service.summary(service.run(request)); }
 @GetMapping("/analysis/runs")
 public PageResponse<JsonNode> history(@RequestParam(required=false) UUID sourceId,@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) { return service.history(sourceId,page,size); }
 @GetMapping("/analysis/runs/{id}")
 public JsonNode get(@PathVariable UUID id) { return service.summary(service.get(id)); }
 @PostMapping("/quality-profiles") @ResponseStatus(HttpStatus.CREATED)
 public JsonNode createProfile(@RequestBody QualityProfileRequest request) { return service.createProfile(request); }
 @GetMapping("/quality-profiles")
 public PageResponse<JsonNode> profiles(@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) { return service.profiles(page,size); }
 @GetMapping("/duplicates")
 public PageResponse<JsonNode> duplicates(@RequestParam UUID runId, @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) { return service.results(runId,"duplicates",page,size,null); }
 @GetMapping("/versions")
 public PageResponse<JsonNode> versions(@RequestParam UUID runId, @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) { return service.results(runId,"versions",page,size,null); }
 @GetMapping("/dark-data")
 public PageResponse<JsonNode> darkData(@RequestParam UUID runId, @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) { return service.results(runId,"darkData",page,size,null); }
 @GetMapping("/quality/results")
 public PageResponse<JsonNode> qualityResults(@RequestParam UUID runId, @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size, @RequestParam(defaultValue="objectId,asc") String sort) { return service.results(runId,"qualityResults",page,size,sort); }
}
