package com.bank.dcp.ecology.analytics;

import com.bank.dcp.ecology.analytics.AnalysisModels.*;
import com.bank.dcp.ecology.audit.AuditService;
import com.bank.dcp.ecology.common.PageResponse;
import com.bank.dcp.ecology.common.exception.*;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import java.math.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(readOnly=true)
public class AnalysisService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AuditService audit;
    private static final Set<String> FIELDS=Set.of("name","dataType","category","ownerRef","sizeBytes","recordCount","createdAtSource","modifiedAtSource","lastAccessedAt","retentionUntil","checksumSha256");
    public AnalysisService(JdbcTemplate jdbc,ObjectMapper json,AuditService audit) { this.jdbc=jdbc; this.json=json; this.audit=audit; }
    private JsonNode parse(String text) { try { return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(text); } catch(Exception e) { throw new IllegalStateException("Некорректный сохранённый документ",e); } }
    private static InvalidRequestException invalid() { return new InvalidRequestException("Некорректные параметры анализа"); }
    private static void page(int page,int size) { if(page<0||size<1||size>100) throw invalid(); }
    private ObjectNode node() { return json.createObjectNode(); }
    private <T> PageResponse<T> slice(List<T> values,int page,int size) {
        page(page,size); int from=(int)Math.min((long)page*size,values.size());
        return new PageResponse<>(List.copyOf(values.subList(from,Math.min(from+size,values.size()))),page,size,values.size(),(values.size()+size-1)/size);
    }
    private ObjectNode profile(QualityProfileRequest r) {
        if(r==null||r.name()==null||r.name().strip().isEmpty()||r.name().strip().length()>120||r.maxSizeBytes()!=null&&r.maxSizeBytes()<0) throw invalid();
        var p=node(); p.put("name",r.name().strip());
        putList(p,"requiredFields",r.requiredFields(),true); putList(p,"requiredMetadataKeys",r.requiredMetadataKeys(),false); putList(p,"allowedDataTypes",r.allowedDataTypes(),false);
        if(r.maxSizeBytes()==null) p.putNull("maxSizeBytes"); else p.put("maxSizeBytes",r.maxSizeBytes());
        if(p.path("requiredFields").isEmpty()&&p.path("requiredMetadataKeys").isEmpty()&&p.path("allowedDataTypes").isEmpty()&&r.maxSizeBytes()==null) throw invalid();
        return p;
    }
    private void putList(ObjectNode p,String field,List<String> values,boolean whitelist) {
        var list=p.putArray(field); if(values==null)return;
        if(values.size()>32) throw invalid(); Set<String> seen=new HashSet<>();
        for(String v:values) { if(v==null||v.strip().isEmpty()||v.strip().length()>100||!seen.add(v.strip())||whitelist&&!FIELDS.contains(v.strip())) throw invalid(); list.add(v.strip()); }
    }
    @Transactional
    public JsonNode createProfile(QualityProfileRequest request) {
        var doc=profile(request); UUID id=UUID.randomUUID(); Instant now=Instant.now();
        doc.put("id",id.toString()).put("active",true).put("createdAt",now.toString());
        jdbc.update("insert into quality_profiles(id,name,active,document,created_at) values(?,?,true,?::jsonb,?)",id,doc.path("name").asText(),doc.toString(),Timestamp.from(now));
        audit.recordChange("QUALITY_PROFILE_CREATED","QUALITY_PROFILE",id,null,doc);
        return doc;
    }
    public PageResponse<JsonNode> profiles(int page,int size) {
        page(page,size); long total=jdbc.queryForObject("select count(*) from quality_profiles",Long.class);
        List<JsonNode> docs=jdbc.query("select document::text from quality_profiles order by created_at desc,id asc limit ? offset ?",(rs,i)->parse(rs.getString(1)),size,(long)page*size);
        return new PageResponse<>(docs,page,size,total,(int)((total+size-1)/size));
    }
    public AnalysisSnapshot get(UUID id) {
        return jdbc.query("select id,source_id,created_at,document::text from analysis_runs where id=?",(rs,i)->new AnalysisSnapshot(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getTimestamp(3).toInstant(),parse(rs.getString(4))),id)
            .stream().findFirst().orElseThrow(()->new ResourceNotFoundException("Запуск анализа не найден"));
    }
    public JsonNode summary(AnalysisSnapshot s) {
        var n=node(); n.put("id",s.id().toString()); if(s.sourceId()==null)n.putNull("sourceId");else n.put("sourceId",s.sourceId().toString()); n.put("createdAt",s.createdAt().toString());
        for(String f:List.of("methodVersion","basis","catalogAsOf","objectCount","totalBytes","duplicateBytes","staleBytes","qualityScore","avgAgeDays","maxAgeDays","redundantCopyCount","deduplicationFactor","categoryDuplicateBytes","totalRecords","invalidRecordCount","emptyRecordCount","anomalousRecordCount"))n.set(f,s.document().has(f)?s.document().get(f):NullNode.instance); return n;
    }
    public PageResponse<JsonNode> history(UUID sourceId,int page,int size) {
        page(page,size); String where=" where source_id is not distinct from ?::uuid";
        long total=jdbc.queryForObject("select count(*) from analysis_runs"+where,Long.class,sourceId);
        List<JsonNode> items=jdbc.query("select id,source_id,created_at,document::text from analysis_runs"+where+" order by created_at desc,id asc limit ? offset ?",(rs,i)->summary(new AnalysisSnapshot(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getTimestamp(3).toInstant(),parse(rs.getString(4)))),sourceId,size,(long)page*size);
        return new PageResponse<>(items,page,size,total,(int)((total+size-1)/size));
    }
    public PageResponse<JsonNode> results(UUID runId,String kind,int page,int size,String sort) {
        page(page,size); if(!Set.of("duplicates","versions","darkData","qualityResults").contains(kind))throw invalid();
        var list=new ArrayList<JsonNode>(); get(runId).document().path(kind).forEach(n->list.add(n.deepCopy()));
        String key=kind.equals("duplicates")||kind.equals("versions")?"id":"objectId";
        Comparator<JsonNode> comparator=Comparator.comparing(n->n.path(key).asText());
        if(kind.equals("qualityResults")) {
            for (JsonNode item : list) for(String field:List.of("emptyRecordCount","anomalousRecordCount")) if(!item.has(field)) ((ObjectNode)item).putNull(field);
            String[] parts=(sort==null?"objectId,asc":sort).split(",",-1);
            if(parts.length!=2||!Set.of("objectId","qualityScore").contains(parts[0])||!Set.of("asc","desc").contains(parts[1]))throw invalid();
            if(parts[0].equals("qualityScore")) { Comparator<BigDecimal> values=Comparator.naturalOrder();if(parts[1].equals("desc"))values=values.reversed(); comparator=Comparator.comparing(n->n.path("qualityScore").isNumber()?n.path("qualityScore").decimalValue():null,Comparator.nullsLast(values)); }
            else if(parts[1].equals("desc"))comparator=comparator.reversed();
            comparator=comparator.thenComparing(n->n.path("objectId").asText());
        }
        list.sort(comparator); return slice(list,page,size);
    }
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public AnalysisSnapshot run(AnalysisRequest request) {
        Instant now=Instant.now();
        if(request==null)throw invalid(); int days=request.staleDays()==null?90:request.staleDays(); if(days<1||days>3650)throw invalid();
        if(request.sourceId()!=null) {
            List<String> statuses=jdbc.query("select status from data_sources where id=?",(rs,i)->rs.getString(1),request.sourceId());
            if(statuses.isEmpty())throw new ResourceNotFoundException("Источник не найден");
            if(!statuses.get(0).equals("ACTIVE"))throw new BusinessRuleViolationException("Для анализа требуется активный источник");
        }
        JsonNode profile=null;
        if(request.qualityProfileId()!=null) {
            List<JsonNode> profiles=jdbc.query("select active,document::text from quality_profiles where id=?",(rs,i)->{
                if(!rs.getBoolean(1))throw new BusinessRuleViolationException("Для анализа требуется активный профиль качества");
                return parse(rs.getString(2));
            },request.qualityProfileId());
            if(profiles.isEmpty())throw new ResourceNotFoundException("Профиль качества не найден"); profile=profiles.get(0);
        }
        List<JsonNode> objects=jdbc.query("select jsonb_build_object('id',o.id,'parentObjectId',o.parent_object_id,'versionNo',o.version_no,'name',o.name,'dataType',o.data_type,'category',o.category,'ownerRef',o.owner_ref,'sizeBytes',o.size_bytes,'recordCount',o.record_count,'createdAtSource',o.created_at_source,'modifiedAtSource',o.modified_at_source,'lastAccessedAt',o.last_accessed_at,'retentionUntil',o.retention_until,'checksumSha256',o.checksum_sha256,'metadata',o.metadata)::text from data_objects o join data_sources s on s.id=o.source_id where o.status='ACTIVE' and s.status='ACTIVE' and (?::uuid is null or o.source_id=?::uuid) order by o.id::text limit 5001",(rs,i)->parse(rs.getString(1)),request.sourceId(),request.sourceId());
        if(objects.size()>5000)throw new BusinessRuleViolationException("Лимит анализа — 5000 объектов");
        ObjectNode document=calculate(objects,profile,days,now,contentQuality(request.sourceId()));
        UUID id=UUID.randomUUID(); jdbc.update("insert into analysis_runs(id,source_id,created_at,document) values(?,?,?,?::jsonb)",id,request.sourceId(),Timestamp.from(now),document.toString());
        var result=new AnalysisSnapshot(id,request.sourceId(),now,document);
        audit.recordChange("ANALYSIS_COMPLETED","ANALYSIS_RUN",id,null,summary(result));
        return result;
    }
    private Map<String,ContentQuality> contentQuality(UUID sourceId) {
        Map<String,ContentQuality> results = new HashMap<>();
        jdbc.query(connection -> {
            var statement = connection.prepareStatement("""
                    select o.id::text,d.payload from data_objects o
                    join data_sources s on s.id=o.source_id
                    join inventory_demo_objects d on d.catalog_object_id=o.id and d.source_id=o.source_id
                        and d.external_object_id=o.external_object_id
                    where o.status='ACTIVE' and s.status='ACTIVE' and upper(o.data_type)='TEXT'
                    and d.storage_state='ACTIVE' and octet_length(d.payload)<=1048576
                    and (?::uuid is null or o.source_id=?::uuid)
                    """);
            statement.setObject(1,sourceId);
            statement.setObject(2,sourceId);
            statement.setFetchSize(32);
            return statement;
        }, rs -> { results.put(rs.getString(1),ContentQuality.evaluate(rs.getBytes(2))); });
        return results;
    }
    ObjectNode calculate(List<JsonNode> objects,JsonNode profile,int days,Instant now) {
        return calculate(objects,profile,days,now,Map.of());
    }
    private ObjectNode calculate(List<JsonNode> objects,JsonNode profile,int days,Instant now,Map<String,ContentQuality> content) {
        try { return calculateChecked(objects,profile,days,now,content); } catch(ArithmeticException e) { throw new BusinessRuleViolationException("Объём превышает допустимый диапазон"); }
    }
    private ObjectNode calculateChecked(List<JsonNode> objects,JsonNode profile,int days,Instant now,Map<String,ContentQuality> content) {
        var d=node(); d.put("methodVersion",content.isEmpty()?"metadata-v1":"content-v1").put("basis",content.isEmpty()?"METADATA":"METADATA_AND_CONTENT").put("catalogAsOf",now.toString()).put("staleDays",days).put("objectCount",objects.size());
        d.set("qualityProfileId",profile==null?NullNode.instance:profile.path("id"));
        Map<String,JsonNode> byId=new TreeMap<>(); Map<String,List<JsonNode>> checksums=new TreeMap<>(); Map<String,List<JsonNode>> roots=new TreeMap<>(); Map<String,List<JsonNode>> categories=new TreeMap<>();
        Set<String> duplicate=new TreeSet<>(),stale=new TreeSet<>(),expired=new TreeSet<>(); int unknownSize=0,unknownAccess=0; BigDecimal ageSum=BigDecimal.ZERO,ageMax=null; long ageCount=0,checks=0,defects=0,covered=0;
        ContentQuality totals=null;
        var projections=d.putArray("objects"); var quality=d.putArray("qualityResults");var dark=d.putArray("darkData");var groups=d.putArray("duplicates");var versions=d.putArray("versions");
        for(JsonNode o:objects) byId.put(o.path("id").asText(),o);
        for(JsonNode o:objects) {
            String id=o.path("id").asText(); var projection=node();projection.set("id",o.path("id"));projection.set("sizeBytes",o.path("sizeBytes"));projection.set("category",o.path("category"));projections.add(projection);
            if(!o.path("sizeBytes").isNumber())unknownSize++;
            categories.computeIfAbsent(o.path("category").isNull()?"UNCATEGORIZED":o.path("category").asText(),k->new ArrayList<>()).add(o);
            if(!missing(o.path("checksumSha256"))) checksums.computeIfAbsent(o.path("checksumSha256").asText(),k->new ArrayList<>()).add(o);
            String root=id;Set<String> visited=new HashSet<>(); JsonNode cursor=o;
            while(!missing(cursor.path("parentObjectId"))&&byId.containsKey(cursor.path("parentObjectId").asText())) { if(!visited.add(root))throw new BusinessRuleViolationException("Циклическая связь версий"); root=cursor.path("parentObjectId").asText();cursor=byId.get(root); }
            roots.computeIfAbsent(root,k->new ArrayList<>()).add(o);
            Instant accessed=time(o,"lastAccessedAt");
            if(accessed==null)unknownAccess++; else {
                BigDecimal age=BigDecimal.valueOf(Math.max(0,Duration.between(accessed,now).getSeconds())).divide(BigDecimal.valueOf(86400),6,RoundingMode.HALF_UP); ageSum=ageSum.add(age);ageMax=ageMax==null?age:ageMax.max(age);ageCount++;
                if(accessed.isBefore(now.minus(Duration.ofDays(days)))) { stale.add(id); var c=node(); c.put("objectId",id).put("daysSinceAccess",age.longValue()).put("recommendedAction","REVIEW_ARCHIVE");c.set("sizeBytes",o.path("sizeBytes"));c.putNull("confidence");dark.add(c); }
            }
            Instant retention=time(o,"retentionUntil");if(retention!=null&&retention.isBefore(now))expired.add(id);
            long evaluated=0,bad=0;
            if(profile!=null) {
                for(JsonNode field:profile.path("requiredFields")){evaluated++;if(missing(o.path(field.asText())))bad++;}
                for(JsonNode field:profile.path("requiredMetadataKeys")){evaluated++;if(missing(o.path("metadata").path(field.asText())))bad++;}
                if(!profile.path("allowedDataTypes").isEmpty()){evaluated++;boolean found=false;for(JsonNode t:profile.path("allowedDataTypes"))if(t.asText().equalsIgnoreCase(o.path("dataType").asText()))found=true;if(!found)bad++;}
                Instant created=time(o,"createdAtSource"),modified=time(o,"modifiedAtSource");if(created!=null&&modified!=null){evaluated++;if(created.isAfter(modified))bad++;}
                if(profile.path("maxSizeBytes").isNumber()&&o.path("sizeBytes").isNumber()){evaluated++;if(o.path("sizeBytes").longValue()>profile.path("maxSizeBytes").longValue())bad++;}
            }
            ContentQuality records=content.get(id);
            String basis="METADATA";
            if(records!=null) {
                basis=evaluated>0?"METADATA_AND_CONTENT":"CONTENT";
                evaluated+=records.total(); bad+=records.invalid();
                totals=totals==null?records:totals.plus(records);
            }
            var q=node();q.put("objectId",id).put("basis",basis).put("evaluatedChecks",evaluated).put("defectCount",bad);q.set("qualityScore",score(bad,evaluated));ContentQuality.put(q,records);quality.add(q);
            checks+=evaluated;defects+=bad;if(evaluated>0)covered++;
        }
        for(var entry:checksums.entrySet())if(entry.getValue().size()>1){var members=entry.getValue();var g=node();g.put("id",entry.getKey()).put("checksum",entry.getKey()).put("canonicalObjectId",members.get(0).path("id").asText());var all=g.putArray("memberIds");var dup=g.putArray("duplicateObjectIds");for(int i=0;i<members.size();i++){String id=members.get(i).path("id").asText();all.add(id);if(i>0){dup.add(id);duplicate.add(id);}}g.set("duplicateBytes",sum(members.subList(1,members.size())));groups.add(g);}
        for(var entry:roots.entrySet())if(entry.getValue().size()>1){var v=node();v.put("id",entry.getKey()).put("rootObjectId",entry.getKey());var ids=v.putArray("memberIds");JsonNode current=null;for(JsonNode o:entry.getValue()){ids.add(o.path("id").asText());if(o.path("versionNo").isNumber()&&(current==null||o.path("versionNo").intValue()>current.path("versionNo").intValue()))current=o;}if(current==null)v.putNull("currentObjectId");else v.set("currentObjectId",current.path("id"));versions.add(v);}
        Set<String> reclaim=new TreeSet<>(duplicate);reclaim.addAll(stale);reclaim.addAll(expired);
        d.put("unknownSizeCount",unknownSize).put("unknownAccessCount",unknownAccess);d.set("totalBytes",sum(objects));
        for(var entry:Map.of("duplicate",duplicate,"stale",stale,"expired",expired,"reclaimable",reclaim).entrySet()){var ids=d.putArray(entry.getKey()+"ObjectIds");entry.getValue().forEach(ids::add);d.set(entry.getKey()+"Bytes",sum(entry.getValue().stream().map(byId::get).toList()));}
        for(String field:List.of("duplicate","stale","expired"))d.set(field+"Rate",ratio(d.path(field+"Bytes"),d.path("totalBytes")));
        d.set("qualityScore",score(defects,checks));d.set("qualityCoverage",objects.isEmpty()?NullNode.instance:DecimalNode.valueOf(BigDecimal.valueOf(covered).divide(BigDecimal.valueOf(objects.size()),6,RoundingMode.HALF_UP)));
        d.set("avgAgeDays",ageCount==0?NullNode.instance:DecimalNode.valueOf(ageSum.divide(BigDecimal.valueOf(ageCount),6,RoundingMode.HALF_UP)));d.set("maxAgeDays",ageMax==null?NullNode.instance:DecimalNode.valueOf(ageMax));ContentQuality.put(d,totals);
        d.put("redundantCopyCount", duplicate.size());
        JsonNode total=d.path("totalBytes"), duplicateBytes=d.path("duplicateBytes");
        if(total.isNumber()&&duplicateBytes.isNumber()&&total.longValue()>duplicateBytes.longValue())
            d.put("deduplicationFactor",total.decimalValue().divide(total.decimalValue().subtract(duplicateBytes.decimalValue()),6,RoundingMode.HALF_UP));
        else d.putNull("deduplicationFactor");
        Map<String,List<JsonNode>> duplicateCategories=new TreeMap<>();
        for(String id:duplicate){JsonNode object=byId.get(id);String key=missing(object.path("category"))?"UNCATEGORIZED":object.path("category").asText();duplicateCategories.computeIfAbsent(key,k->new ArrayList<>()).add(object);}
        var duplicateCategory=d.putObject("categoryDuplicateBytes");duplicateCategories.forEach((key,value)->duplicateCategory.set(key,sum(value)));
        var category=d.putObject("categoryBytes");categories.forEach((key,value)->category.set(key,sum(value)));return d;
    }
    private static boolean missing(JsonNode n){return n.isMissingNode()||n.isNull()||n.isTextual()&&n.asText().isBlank();}
    private static Instant time(JsonNode n,String key){return missing(n.path(key))?null:OffsetDateTime.parse(n.path(key).asText()).toInstant();}
    private static JsonNode sum(List<JsonNode> objects){long total=0;for(JsonNode o:objects){if(!o.path("sizeBytes").isNumber())return NullNode.instance;total=Math.addExact(total,o.path("sizeBytes").longValue());}return LongNode.valueOf(total);}
    private static JsonNode score(long bad,long count){return count==0?NullNode.instance:DecimalNode.valueOf(BigDecimal.valueOf(count-bad).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(count),3,RoundingMode.HALF_UP));}
    private static JsonNode ratio(JsonNode a,JsonNode b){return !a.isNumber()||!b.isNumber()||b.longValue()<=0?NullNode.instance:DecimalNode.valueOf(a.decimalValue().divide(b.decimalValue(),6,RoundingMode.HALF_UP));}
}
