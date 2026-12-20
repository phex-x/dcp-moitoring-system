package com.bank.dcp.ecology.analytics;

import com.fasterxml.jackson.databind.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import com.bank.dcp.ecology.common.exception.BusinessRuleViolationException;
import static org.assertj.core.api.Assertions.*;

class AnalysisEngineTest {
    private final ObjectMapper json=new ObjectMapper();
    private final AnalysisService engine=new AnalysisService(new JdbcTemplate(),json,null);
    private final Instant now=Instant.parse("2026-12-19T00:00:00Z");
    private JsonNode object(String id,Long size,String checksum,String parent,Integer version,String access,String retention)throws Exception {
        var o=json.createObjectNode();o.put("id",id);if(size==null)o.putNull("sizeBytes");else o.put("sizeBytes",size);
        o.put("checksumSha256",checksum).put("parentObjectId",parent);if(version==null)o.putNull("versionNo");else o.put("versionNo",version);
        o.put("lastAccessedAt",access).put("retentionUntil",retention).put("name","demo").put("dataType","CSV");return o;
    }
    @Test void overlapUsesUnionAndVersionDoesNotImplyDuplicate()throws Exception {
        var a=object("a",100L,"same",null,1,null,null);
        var b=object("b",200L,"same","a",2,"2020-01-01T00:00:00Z","2021-01-01T00:00:00Z");
        var c=object("c",300L,"different","a",3,"2026-12-18T00:00:00Z",null);
        var d=engine.calculate(List.of(a,b,c),null,90,now);
        assertThat(d.path("totalBytes").longValue()).isEqualTo(600);
        assertThat(d.path("duplicateBytes").longValue()).isEqualTo(200);
        assertThat(d.path("reclaimableBytes").longValue()).isEqualTo(200);
        assertThat(d.path("reclaimableObjectIds")).hasSize(1);
        assertThat(d.path("versions").get(0).path("currentObjectId").asText()).isEqualTo("c");
        assertThat(d.path("qualityScore").isNull()).isTrue();
    }
    @Test void unknownSizeAndAccessRemainUnknownAndQualityEvaluatesMetadata()throws Exception {
        var a=object("a",null,"same",null,null,null,null);
        var b=object("b",null,"same",null,null,null,null);
        var profile=json.readTree("{\"id\":\"profile\",\"requiredFields\":[\"ownerRef\"],\"requiredMetadataKeys\":[],\"allowedDataTypes\":[\"CSV\"],\"maxSizeBytes\":100}");
        var d=engine.calculate(List.of(a,b),profile,90,now);
        assertThat(d.path("totalBytes").isNull()).isTrue();assertThat(d.path("duplicateBytes").isNull()).isTrue();
        assertThat(d.path("duplicateRate").isNull()).isTrue();assertThat(d.path("unknownAccessCount").intValue()).isEqualTo(2);
        assertThat(d.path("staleBytes").longValue()).isZero();assertThat(d.path("qualityScore").decimalValue()).isEqualByComparingTo("50");
        assertThat(d.path("qualityResults").get(0).path("totalRecords").isNull()).isTrue();
    }
    @Test void emptyAndOverflowAndCyclesDoNotBecomeSuccessfulScores()throws Exception {
        var empty=engine.calculate(List.of(),null,90,now);assertThat(empty.path("totalBytes").longValue()).isZero();assertThat(empty.path("qualityScore").isNull()).isTrue();
        var a=object("a",Long.MAX_VALUE,null,null,null,null,null);var b=object("b",1L,null,null,null,null,null);
        assertThatThrownBy(()->engine.calculate(List.of(a,b),null,90,now)).isInstanceOf(BusinessRuleViolationException.class);
        var c=object("c",1L,null,"d",1,null,null);var d=object("d",1L,null,"c",2,null,null);
        assertThatThrownBy(()->engine.calculate(List.of(c,d),null,90,now)).isInstanceOf(BusinessRuleViolationException.class);
    }
}
