package com.bank.dcp.ecology.scoring;

import com.bank.dcp.ecology.analytics.AnalysisService;
import com.bank.dcp.ecology.audit.AuditService;
import com.bank.dcp.ecology.analytics.AnalysisModels.AnalysisRequest;
import com.bank.dcp.ecology.common.PageResponse;
import com.bank.dcp.ecology.common.EcologyReadCache;
import com.bank.dcp.ecology.common.exception.*;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import static com.bank.dcp.ecology.scoring.ScoringModels.*;

@Service
public class ScoringService {
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AnalysisService analysis;
    private final AuditService audit;
    private final EcologyReadCache cache;
    public ScoringService(JdbcTemplate jdbc, ObjectMapper json, AnalysisService analysis, AuditService audit, EcologyReadCache cache) {
        this.jdbc = jdbc; this.json = json; this.analysis = analysis; this.audit = audit; this.cache = cache;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public JsonNode recalculate(RecalculateRequest request) {
        validate(request);
        JsonNode cost = selected("storage_cost_profiles", request.costProfileId());
        JsonNode factor = selected("energy_factors", request.energyFactorId());
        covers(cost, request.periodStart(), request.periodEnd());
        covers(factor, request.periodStart(), request.periodEnd());
        var run = analysis.run(new AnalysisRequest(request.sourceId(), request.staleDays(), request.qualityProfileId()));
        JsonNode document = run.document();
        JsonNode previous = latest(request.sourceId(), "metrics", false);
        UUID snapshotId = UUID.randomUUID();
        Instant now = Instant.now();
        ObjectNode metric = json.createObjectNode();
        metric.put("id", snapshotId.toString());
        metric.put("analysisRunId", run.id().toString());
        put(metric, "sourceId", request.sourceId());
        metric.put("createdAt", now.toString());
        metric.put("periodStart", request.periodStart().toString());
        metric.put("periodEnd", request.periodEnd().toString());
        for (String field : List.of("methodVersion", "basis", "catalogAsOf", "totalBytes", "duplicateBytes", "staleBytes",
                "expiredBytes", "reclaimableBytes", "duplicateRate", "staleRate", "expiredRate", "qualityScore", "qualityCoverage",
                "totalRecords", "invalidRecordCount", "emptyRecordCount", "anomalousRecordCount", "categoryBytes", "avgAgeDays", "maxAgeDays", "redundantCopyCount", "deduplicationFactor", "categoryDuplicateBytes")) metric.set(field, document.path(field).deepCopy());
        BigDecimal total = number(document, "totalBytes");
        BigDecimal before = previous == null ? null : number(previous, "totalBytes");
        put(metric, "growthBytes", total == null || before == null ? null : total.subtract(before));
        BigDecimal durationSeconds = BigDecimal.valueOf(Duration.between(request.periodStart(), request.periodEnd()).getSeconds())
                .add(BigDecimal.valueOf(Duration.between(request.periodStart(), request.periodEnd()).getNano(), 9));
        BigDecimal price = cost == null ? null : number(cost, "costPerGbMonth");
        BigDecimal energy = factor == null ? null : number(factor, "energyKwhPerGbMonth");
        put(metric, "estimatedStorageCost", estimate(total, price, durationSeconds));
        put(metric, "estimatedStorageEnergyKwh", estimate(total, energy, durationSeconds));
        put(metric, "duplicateEnergyKwh", estimate(number(document, "duplicateBytes"), energy, durationSeconds));
        put(metric, "potentialSavingsCost", estimate(number(document, "reclaimableBytes"), price, durationSeconds));
        put(metric, "potentialSavingsEnergyKwh", estimate(number(document, "reclaimableBytes"), energy, durationSeconds));
        put(metric, "currency", cost == null ? null : cost.path("currency").asText());
        put(metric, "costProfileId", request.costProfileId()); put(metric, "energyFactorId", request.energyFactorId());
        put(metric, "costProfile", cost); put(metric, "energyFactor", factor);
        ObjectNode index = calculateIndex(document, request.volumeBudgetBytes(), weights(request.weights()));
        index.put("id", UUID.randomUUID().toString()); index.put("snapshotId", snapshotId.toString());
        index.put("analysisRunId", run.id().toString()); put(index, "sourceId", request.sourceId());
        index.put("calculatedAt", now.toString()); index.set("methodVersion", document.path("methodVersion"));
        metric.set("ecologyIndex", index.path("integralIndex"));
        jdbc.update("insert into ecology_metric_snapshots(id,analysis_run_id,source_id,created_at,document) values (?,?,?,?,?::jsonb)",
                snapshotId, run.id(), request.sourceId(), java.sql.Timestamp.from(now), metric.toString());
        jdbc.update("insert into ecology_indexes(id,snapshot_id,document) values (?,?,?::jsonb)", UUID.fromString(index.path("id").asText()), snapshotId, index.toString());
        Set<String> duplicates = ids(document.path("duplicateObjectIds"));
        Set<String> expired = ids(document.path("expiredObjectIds"));
        Map<String, JsonNode> objects = new HashMap<>();
        document.path("objects").forEach(object -> objects.put(object.path("id").asText(), object));
        BigDecimal remainingCost = number(metric, "potentialSavingsCost");
        BigDecimal remainingEnergy = number(metric, "potentialSavingsEnergyKwh");
        for (String id : new TreeSet<>(ids(document.path("reclaimableObjectIds")))) {
            JsonNode object = objects.get(id);
            if (object == null) throw new BusinessRuleViolationException("Некорректный снимок анализа");
            String type = duplicates.contains(id) ? "DUPLICATE_REVIEW" : expired.contains(id) ? "EXPIRED_REVIEW" : "STALE_REVIEW";
            ObjectNode recommendation = json.createObjectNode();
            UUID recommendationId = UUID.randomUUID();
            recommendation.put("id", recommendationId.toString()); recommendation.put("snapshotId", snapshotId.toString());
            recommendation.put("objectId", id); recommendation.put("type", type);
            recommendation.put("title", "Проверить возможность освобождения хранения");
            recommendation.put("description", "Оценка по метаданным. Перед изменением данных требуется проверка владельцем.");
            put(recommendation, "estimatedFreeBytes", number(object, "sizeBytes"));
            // Индивидуальное округление HALF_UP ограничено округлённым бюджетом объединения.
            // Порядок objectId ASC делает распределение остатка воспроизводимым.
            BigDecimal costReduction = allocate(estimate(number(object, "sizeBytes"), price, durationSeconds), remainingCost);
            BigDecimal energyReduction = allocate(estimate(number(object, "sizeBytes"), energy, durationSeconds), remainingEnergy);
            put(recommendation, "estimatedCostReduction", costReduction);
            put(recommendation, "estimatedEnergyKwhReduction", energyReduction);
            if (remainingCost != null && costReduction != null) remainingCost = remainingCost.subtract(costReduction);
            if (remainingEnergy != null && energyReduction != null) remainingEnergy = remainingEnergy.subtract(energyReduction);
            recommendation.put("priority", type.equals("STALE_REVIEW") ? "MEDIUM" : "HIGH");
            recommendation.put("status", "OPEN"); recommendation.put("createdAt", now.toString()); recommendation.putNull("resolvedAt");
            jdbc.update("insert into recommendations(id,snapshot_id,object_id,status,created_at,document) values (?,?,?,'OPEN',?,?::jsonb)",
                    recommendationId, snapshotId, UUID.fromString(id), java.sql.Timestamp.from(now), recommendation.toString());
        }
        audit.recordChange("ECOLOGY_RECALCULATED","METRIC_SNAPSHOT",snapshotId,previous,metric);
        return metric;
    }

    static ObjectNode calculateIndex(JsonNode document, Long budget, Weights weights) {
        ObjectMapper mapper = new ObjectMapper(); ObjectNode result = mapper.createObjectNode();
        BigDecimal total = number(document, "totalBytes");
        BigDecimal volume = total == null || budget == null ? null : HUNDRED.multiply(BigDecimal.ONE.subtract(total.divide(BigDecimal.valueOf(budget), 18, RoundingMode.HALF_UP)));
        BigDecimal redundancy = inverse(number(document, "duplicateRate"));
        BigDecimal freshness = inverse(number(document, "staleRate"));
        BigDecimal quality = number(document, "qualityScore");
        BigDecimal[] scores = {volume, redundancy, freshness, quality};
        BigDecimal[] factors = {weights.volume(), weights.redundancy(), weights.freshness(), weights.quality()};
        String[] fields = {"volume", "redundancy", "freshness", "quality"};
        ObjectNode completeness = result.putObject("completeness");
        BigDecimal integral = BigDecimal.ZERO; boolean complete = document.path("objectCount").asLong() > 0;
        for (int i = 0; i < scores.length; i++) {
            BigDecimal score = scores[i] == null ? null : scores[i].max(BigDecimal.ZERO).min(HUNDRED);
            put(result, fields[i] + "Score", score == null ? null : score.setScale(3, RoundingMode.HALF_UP));
            completeness.put(fields[i], score != null);
            if (factors[i].signum() > 0) {
                if (score == null) complete = false;
                else integral = integral.add(score.multiply(factors[i]));
            }
        }
        put(result, "integralIndex", complete ? integral.setScale(3, RoundingMode.HALF_UP) : null);
        result.set("weights", mapper.valueToTree(weights)); return result;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public JsonNode current(UUID sourceId, String kind) {
        String select = kindSelect(kind);
        UUID version = jdbc.query("select id from ecology_metric_snapshots where source_id is not distinct from ?::uuid order by created_at desc,id desc limit 1",
                (rs,row)->rs.getObject(1,UUID.class), sourceId).stream().findFirst().orElseThrow(ScoringService::missing);
        return cache.get(kind + ":" + (sourceId == null ? "global" : sourceId) + ":" + version,
                Duration.ofSeconds(300), () -> {
                    JsonNode result = jdbc.query(select + " where m.id=?", (rs,row)->read(rs.getString(1)), version)
                            .stream().findFirst().orElseThrow(ScoringService::missing);
                    return kind.equals("metrics") ? publicMetrics(result) : result;
                });
    }
    private JsonNode latest(UUID scope, String kind, boolean required) {
        String select = kindSelect(kind);
        List<JsonNode> rows = jdbc.query(select + " where m.source_id is not distinct from ?::uuid order by m.created_at desc,m.id desc limit 1",
                (rs, row) -> read(rs.getString(1)), scope);
        if (rows.isEmpty()) { if (required) throw missing(); return null; } return kind.equals("metrics")?publicMetrics(rows.getFirst()):rows.getFirst();
    }
    private String kindSelect(String kind) {
        return switch (kind) {
            case "metrics" -> "select m.document from ecology_metric_snapshots m";
            case "index" -> "select i.document from ecology_metric_snapshots m join ecology_indexes i on i.snapshot_id=m.id";
            default -> throw new InvalidRequestException("Неизвестный вид истории");
        };
    }
    @Transactional(readOnly = true)
    public PageResponse<JsonNode> history(UUID sourceId, String kind, int page, int size) {
        page(page, size);
        long count = jdbc.queryForObject("select count(*) from ecology_metric_snapshots where source_id is not distinct from ?::uuid", Long.class, sourceId);
        List<JsonNode> items = jdbc.query(kindSelect(kind) + " where m.source_id is not distinct from ?::uuid order by m.created_at desc,m.id asc limit ? offset ?",
                (rs,row) -> {JsonNode item=read(rs.getString(1));return kind.equals("metrics")?publicMetrics(item):item;}, sourceId, size, (long) page * size);
        return response(items,page,size,count);
    }
    @Transactional
    public JsonNode createCostProfile(CostProfileRequest request) {
        if (request == null) throw invalid();
        String currency = text(request.currency(),3);
        if (!currency.matches("[A-Z]{3}")) throw invalid();
        coefficient(request.costPerGbMonth()); dates(request.validFrom(),request.validTo());
        ObjectNode node = json.createObjectNode();
        node.put("name", text(request.name(),120)); node.put("storageType",text(request.storageType(),32));
        put(node,"costPerGbMonth",request.costPerGbMonth()); node.put("currency",currency);
        return profile("storage_cost_profiles", node, request.sourceReference(), request.validFrom(),request.validTo());
    }
    @Transactional
    public JsonNode createEnergyFactor(EnergyFactorRequest request) {
        if (request == null) throw invalid();
        coefficient(request.energyKwhPerGbMonth()); dates(request.validFrom(),request.validTo());
        ObjectNode node=json.createObjectNode(); node.put("name",text(request.name(),120));
        put(node,"energyKwhPerGbMonth",request.energyKwhPerGbMonth()); node.put("unit","kWh/GB/month");
        return profile("energy_factors",node,request.sourceReference(),request.validFrom(),request.validTo());
    }
    private JsonNode profile(String table,ObjectNode node,String reference,LocalDate from,LocalDate to) {
        UUID id=UUID.randomUUID(); Instant now=Instant.now(); node.put("id",id.toString()); node.put("createdAt",now.toString());
        node.put("sourceReference",text(reference,1000)); node.put("validFrom",from.toString()); put(node,"validTo",to);
        node.put("active",true);
        jdbc.update("insert into " + table + "(id,created_at,document) values (?,?,?::jsonb)",id,java.sql.Timestamp.from(now),node.toString());
        audit.recordChange(table.equals("storage_cost_profiles")?"COST_PROFILE_CREATED":"ENERGY_FACTOR_CREATED",table.equals("storage_cost_profiles")?"STORAGE_COST_PROFILE":"ENERGY_FACTOR",id,null,node);
        return node;
    }
    @Transactional(readOnly=true)
    public PageResponse<JsonNode> costProfiles(int page,int size) { return profileList("storage_cost_profiles",page,size); }
    @Transactional(readOnly=true)
    public PageResponse<JsonNode> energyFactors(int page,int size) { return profileList("energy_factors",page,size); }
    private PageResponse<JsonNode> profileList(String table,int page,int size) {
        page(page,size); long count=jdbc.queryForObject("select count(*) from "+table,Long.class);
        return response(jdbc.query("select document from "+table+" order by created_at desc,id asc limit ? offset ?",(rs,row)->read(rs.getString(1)),size,(long)page*size),page,size,count);
    }
    @Transactional(readOnly=true)
    public PageResponse<JsonNode> recommendations(UUID snapshotId,int page,int size) {
        snapshot(snapshotId); page(page,size);
        long count=jdbc.queryForObject("select count(*) from recommendations where snapshot_id=?",Long.class,snapshotId);
        var rows=jdbc.query("select document from recommendations where snapshot_id=? order by created_at desc,id asc limit ? offset ?",(rs,row)->read(rs.getString(1)),snapshotId,size,(long)page*size);
        return response(rows,page,size,count);
    }
    @Transactional
    public JsonNode apply(UUID id) {
        List<JsonNode> found=jdbc.query("select document from recommendations where id=? for update",(rs,row)->read(rs.getString(1)),id);
        if(found.isEmpty()) throw missing(); ObjectNode result=(ObjectNode)found.getFirst();
        if(result.path("status").asText().equals("APPLIED")) return result;
        JsonNode before=result.deepCopy();
        Instant now=Instant.now(); result.put("status","APPLIED"); result.put("resolvedAt",now.toString());
        jdbc.update("update recommendations set status='APPLIED',resolved_at=?,document=?::jsonb where id=?",java.sql.Timestamp.from(now),result.toString(),id);
        audit.recordChange("RECOMMENDATION_APPLIED","RECOMMENDATION",id,before,result);
        return result;
    }
    @Transactional(readOnly=true)
    public JsonNode report(UUID snapshotId) {
        ObjectNode report=json.createObjectNode(); report.set("metrics",snapshot(snapshotId));
        var index=jdbc.query("select document from ecology_indexes where snapshot_id=?",(rs,row)->read(rs.getString(1)),snapshotId);
        if(index.isEmpty()) throw missing(); report.set("index",index.getFirst());
        long total=jdbc.queryForObject("select count(*) from recommendations where snapshot_id=?",Long.class,snapshotId);
        long applied=jdbc.queryForObject("select count(*) from recommendations where snapshot_id=? and status='APPLIED'",Long.class,snapshotId);
        report.putObject("recommendationsSummary").put("total",total).put("open",total-applied).put("applied",applied);
        report.putArray("limitations").add("Содержимое проверяется только у поддерживаемых демонстрационных TEXT-объектов")
                .add("Энергия и стоимость — оценки по заданным коэффициентам и 30-дневному месяцу")
                .add("Отметка применения рекомендации не выполняет удаление или архивирование"); return report;
    }
    private JsonNode snapshot(UUID id) { if(id==null)throw invalid(); return publicMetrics(selected("ecology_metric_snapshots",id)); }
    private JsonNode selected(String table,UUID id) {
        if(id==null)return null;
        var rows=jdbc.query("select document from "+table+" where id=?",(rs,row)->read(rs.getString(1)),id);
        if(rows.isEmpty())throw missing(); return rows.getFirst();
    }
    private static void validate(RecalculateRequest r) {
        if(r==null||r.periodStart()==null||r.periodEnd()==null||!r.periodStart().isBefore(r.periodEnd())
                ||Duration.between(r.periodStart(),r.periodEnd()).compareTo(Duration.ofDays(366))>0
                ||r.volumeBudgetBytes()!=null&&r.volumeBudgetBytes()<=0)throw invalid();
        weights(r.weights());
    }
    private static Weights weights(Weights input) {
        if(input==null)return new Weights(new BigDecimal(".20"),new BigDecimal(".30"),new BigDecimal(".25"),new BigDecimal(".25"));
        BigDecimal sum=BigDecimal.ZERO;
        for(BigDecimal w:Arrays.asList(input.volume(),input.redundancy(),input.freshness(),input.quality())) {
            if(w==null||w.signum()<0||w.compareTo(BigDecimal.ONE)>0)throw invalid(); sum=sum.add(w);
        }
        if(sum.compareTo(BigDecimal.ONE)!=0)throw invalid(); return input;
    }
    private static void covers(JsonNode profile,Instant from,Instant end) {
        if(profile==null)return;
        LocalDate start=from.atOffset(ZoneOffset.UTC).toLocalDate(); LocalDate last=end.minusNanos(1).atOffset(ZoneOffset.UTC).toLocalDate();
        if(!profile.path("active").asBoolean(true)||LocalDate.parse(profile.path("validFrom").asText()).isAfter(start)
                ||!profile.path("validTo").isNull()&&LocalDate.parse(profile.path("validTo").asText()).isBefore(last))
            throw new BusinessRuleViolationException("Коэффициент не действует на весь период оценки");
    }
    private static void dates(LocalDate from,LocalDate to) { if(from==null||to!=null&&to.isBefore(from))throw invalid(); }
    private static void coefficient(BigDecimal value) { if(value==null||value.signum()<0||value.compareTo(new BigDecimal("1000000000"))>0||value.scale()>8)throw invalid(); }
    private static String text(String value,int max) { if(value==null||value.strip().isEmpty()||value.strip().length()>max)throw invalid(); return value.strip(); }
    private static BigDecimal inverse(BigDecimal rate) { return rate==null?null:HUNDRED.multiply(BigDecimal.ONE.subtract(rate)); }
    private static BigDecimal allocate(BigDecimal estimate, BigDecimal remaining) {
        return estimate == null || remaining == null ? estimate : estimate.min(remaining.max(BigDecimal.ZERO));
    }
    static BigDecimal estimate(BigDecimal bytes,BigDecimal coefficient,BigDecimal durationSeconds) {
        return bytes==null||coefficient==null?null:bytes.multiply(coefficient).multiply(durationSeconds).divide(new BigDecimal("2592000000000000"),6,RoundingMode.HALF_UP);
    }
    private static BigDecimal number(JsonNode node,String field) { JsonNode n=node.path(field); return n.isNumber()?n.decimalValue():null; }
    private static Set<String> ids(JsonNode values) { Set<String> result=new HashSet<>(); values.forEach(v->result.add(v.asText())); return result; }
    private static void put(ObjectNode target,String field,Object value) {
        if(value==null)target.putNull(field); else if(value instanceof JsonNode n)target.set(field,n.deepCopy());
        else if(value instanceof BigDecimal d)target.put(field,d); else target.put(field,value.toString());
    }
    private JsonNode read(String value) { try{return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(value);}catch(Exception e){throw new IllegalStateException("Не удалось прочитать сохранённый снимок",e);} }
    private JsonNode publicMetrics(JsonNode document) {
        ObjectNode result=(ObjectNode)document.deepCopy();
        for(String field:List.of("avgAgeDays","maxAgeDays","redundantCopyCount","deduplicationFactor","categoryDuplicateBytes","emptyRecordCount","anomalousRecordCount"))
            if(!result.has(field))result.putNull(field);
        return result;
    }
    private static void page(int page,int size) {if(page<0||size<1||size>100)throw invalid();}
    private static PageResponse<JsonNode> response(List<JsonNode> items,int page,int size,long count) {return new PageResponse<>(items,page,size,count,(int)((count+size-1)/size));}
    private static InvalidRequestException invalid(){return new InvalidRequestException("Некорректные параметры расчёта Ecology");}
    private static ResourceNotFoundException missing(){return new ResourceNotFoundException("Снимок или профиль Ecology не найден");}
}
