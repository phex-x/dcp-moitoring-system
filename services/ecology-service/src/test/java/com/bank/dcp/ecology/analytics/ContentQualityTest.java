package com.bank.dcp.ecology.analytics;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import static org.assertj.core.api.Assertions.assertThat;

class ContentQualityTest {
    @Test void countsEmptyAndAnomalousRecordsWithoutDoubleCounting() {
        var result = ContentQuality.evaluate(("good\r\n\t \n" + "x".repeat(4097) + "\n" + "\u0001\n")
                .getBytes(StandardCharsets.UTF_8));
        assertThat(result).isEqualTo(new ContentQuality(4,3,1,2));
    }

    @Test void invalidUtf8AndTrailingNewlineAreHandled() {
        assertThat(ContentQuality.evaluate(new byte[] {(byte)0xFF, '\n', 'x', '\n'}))
                .isEqualTo(new ContentQuality(2,1,0,0));
        assertThat(ContentQuality.evaluate(new byte[0])).isEqualTo(new ContentQuality(0,0,0,0));
    }
}
