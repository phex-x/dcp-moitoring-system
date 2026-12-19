package com.bank.dcp.ecology.scoring;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ScoringCalculationTest {
    private final ObjectMapper json=new ObjectMapper();
    @Test void computesWeightedIndexAndPreservesUnknowns() throws Exception {
        var document=json.readTree("{\"objectCount\":3,\"totalBytes\":100,\"duplicateRate\":0.2,\"staleRate\":0.1,\"qualityScore\":80}");
        var weights=new ScoringModels.Weights(new BigDecimal(".2"),new BigDecimal(".3"),new BigDecimal(".25"),new BigDecimal(".25"));
        assertThat(ScoringService.calculateIndex(document,200L,weights).path("integralIndex").decimalValue()).isEqualByComparingTo("76.500");
        assertThat(ScoringService.calculateIndex(document,null,weights).path("integralIndex").isNull()).isTrue();
        var qualityOnly=new ScoringModels.Weights(BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ONE);
        assertThat(ScoringService.calculateIndex(document,null,qualityOnly).path("integralIndex").decimalValue()).isEqualByComparingTo("80");
        assertThat(ScoringService.calculateIndex(json.readTree("{\"objectCount\":0,\"qualityScore\":100}"),null,qualityOnly).path("integralIndex").isNull()).isTrue();
    }
    @Test void estimatesUseDecimalGbAndRetainUnknownInput() {
        assertThat(ScoringService.estimate(new BigDecimal("1500000000"),new BigDecimal("2"),new BigDecimal("2592000"))).isEqualByComparingTo("3.000000");
        assertThat(ScoringService.estimate(null,BigDecimal.ONE,BigDecimal.ONE)).isNull();
        assertThat(ScoringService.estimate(BigDecimal.ZERO,null,BigDecimal.ONE)).isNull();
    }
    @Test void extremeInputsRoundOnlyAfterDividingExactDuration() {
        assertThat(ScoringService.estimate(BigDecimal.valueOf(Long.MAX_VALUE),new BigDecimal("1000000000"),BigDecimal.ONE))
                .isEqualByComparingTo("3558399705576.688197");
        assertThat(ScoringService.estimate(BigDecimal.valueOf(Long.MAX_VALUE),new BigDecimal("1000000000"),new BigDecimal("1.000000001")))
                .isEqualByComparingTo("3558399709135.087903");
    }

}
